/*
 * Sindbad Launcher
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.importer

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.movtery.zalithlauncher.database.AppDatabase
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.layer_controller.utils.saveToFile
import com.movtery.zalithlauncher.game.imports.control.FclControlConverter
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import com.movtery.zalithlauncher.utils.file.safeSegment
import com.movtery.zalithlauncher.utils.file.resolveInside

private const val TAG = "LauncherImport"

/**
 * 从别的启动器导入数据。
 *
 * 只读用户通过系统文件选择器交给我们的目录（Android 13 上没法直接读别的应用的目录），
 * 所以这里全程走 SAF，不申请存储权限。
 */
object LauncherImport {

    /**
     * @param accounts 导入的账号数
     * @param instances 复制过来的版本目录名
     * @param worlds 复制过来的存档数
     * @param layouts 复制过来的控制布局数
     * @param skipped 没能导入的项目，附原因
     */
    data class Result(
        val accounts: Int = 0,
        val instances: List<String> = emptyList(),
        val worlds: Int = 0,
        val layouts: Int = 0,
        /** 游戏根目录下的共用内容（mods、config、资源包、光影）复制过来的文件数 */
        val sharedContent: Int = 0,
        val skipped: List<String> = emptyList()
    ) {
        val total: Int get() = accounts + instances.size + worlds + layouts + sharedContent
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun importFrom(context: Context, treeUri: Uri): Result = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext Result(skipped = listOf("Could not open the selected folder"))

        val skipped = mutableListOf<String>()
        val accounts = importAccounts(context, root, skipped)
        val gameDir = findChildRecursively(root, "versions")?.parentFile
        val instances = gameDir?.let { copyInstances(context, it, skipped) } ?: emptyList()
        val worlds = gameDir?.let { copyWorlds(context, it, skipped) } ?: 0
        val shared = gameDir?.let { copySharedContent(context, it, skipped) } ?: 0
        val layouts = importLayouts(context, root, skipped)

        if (accounts > 0) {
            AccountsManager.reloadAccounts()
            AccountsManager.refreshWardrobe()
        }

        Result(
            accounts = accounts,
            instances = instances,
            worlds = worlds,
            layouts = layouts,
            sharedContent = shared,
            skipped = skipped
        )
    }

    // ---- 账号 ----

    private suspend fun importAccounts(context: Context, root: DocumentFile, skipped: MutableList<String>): Int {
        val file = findChildRecursively(root, "accounts.json") ?: run {
            skipped.add("accounts.json")
            return 0
        }
        val text = runCatching {
            context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: run {
            skipped.add("accounts.json (unreadable)")
            return 0
        }

        val entries = runCatching { parseAccounts(text) }.getOrElse {
            skipped.add("accounts.json (unexpected format)")
            return 0
        }

        val dao = AppDatabase.getInstance(context).accountDao()
        val existing = dao.getAllAccounts().map { it.uniqueUUID }.toSet()
        var imported = 0
        entries.forEach { account ->
            runCatching {
                dao.saveAccount(account)
                imported++
            }.onFailure { Logger.error(TAG, "Could not save imported account", it) }
        }
        Logger.info(TAG, "Imported $imported accounts, ${existing.size} were already present")
        return imported
    }

    /**
     * Pojav、FCL、Amethyst 都把这个文件写成账号数组；有的版本外面再包一层对象。
     */
    private fun parseAccounts(text: String): List<Account> {
        val element = json.parseToJsonElement(text)
        val array: JsonArray = when (element) {
            is JsonArray -> element
            is JsonObject -> (element["accounts"] as? JsonArray) ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            fun str(key: String): String? = obj[key]?.jsonPrimitive?.contentOrNullSafe()
            val username = str("username") ?: str("name") ?: return@mapNotNull null
            val microsoft = obj["isMicrosoft"]?.jsonPrimitive?.booleanOrNull ?: false
            Account(
                accessToken = str("accessToken") ?: "0",
                clientToken = str("clientToken") ?: "0",
                username = username,
                profileId = str("profileId") ?: str("uuid") ?: "",
                refreshToken = str("msaRefreshToken") ?: str("refreshToken") ?: "0",
                xUid = str("xuid") ?: str("xUid"),
                accountType = when {
                    microsoft -> "microsoft"
                    str("otherBaseUrl") != null -> "authlib-injector"
                    else -> "offline"
                }
            )
        }
    }

    // ---- 版本与存档 ----

    private fun copyInstances(context: Context, gameDir: DocumentFile, skipped: MutableList<String>): List<String> {
        val versions = gameDir.findFile("versions") ?: return emptyList()
        val target = File(PathManager.DIR_GAME, "versions")
        val copied = mutableListOf<String>()
        versions.listFiles().forEach { version ->
            if (!version.isDirectory) return@forEach
            val dest = File(target, version.name ?: return@forEach)
            if (dest.exists()) {
                skipped.add("version ${version.name} (already installed)")
                return@forEach
            }
            runCatching {
                copyStaged(context, version, dest)
                copied.add(version.name ?: "")
            }.onFailure {
                StagedCopy.stagingFor(dest).deleteRecursively()
                skipped.add("version ${version.name} (copy failed)")
                Logger.error(TAG, "Could not copy ${version.name}", it)
            }
        }
        return copied
    }

    private fun copyWorlds(context: Context, gameDir: DocumentFile, skipped: MutableList<String>): Int {
        val saves = gameDir.findFile("saves") ?: return 0
        val target = File(PathManager.DIR_GAME, "saves")
        var copied = 0
        saves.listFiles().forEach { world ->
            if (!world.isDirectory) return@forEach
            val dest = File(target, world.name ?: return@forEach)
            if (dest.exists()) {
                skipped.add("world ${world.name} (already there)")
                return@forEach
            }
            runCatching {
                copyStaged(context, world, dest)
                copied++
            }.onFailure {
                StagedCopy.stagingFor(dest).deleteRecursively()
                skipped.add("world ${world.name} (copy failed)")
                Logger.error(TAG, "Could not copy world ${world.name}", it)
            }
        }
        return copied
    }

    /** SAF 的 DocumentFile 包成 [StagedCopy.Source]；暂存、数文件、改名的规矩都在 StagedCopy 里，那边有 JVM 测试 */
    private class SafSource(private val context: Context, private val doc: DocumentFile) : StagedCopy.Source {
        override val name: String get() = doc.name ?: ""
        override val isDirectory: Boolean get() = doc.isDirectory
        override fun children(): List<StagedCopy.Source> = doc.listFiles().filter { it.name != null }.map { SafSource(context, it) }
        override fun open() = context.contentResolver.openInputStream(doc.uri)
            ?: throw IllegalStateException("cannot read ${doc.uri}")
    }

    /** @throws IllegalStateException 复制失败；目标已存在时也抛，调用方在这之前已经检查过，这里是兜底 */
    private fun copyStaged(context: Context, source: DocumentFile, dest: File) {
        when (val result = StagedCopy.copy(SafSource(context, source), dest)) {
            is StagedCopy.Result.Copied -> Unit
            StagedCopy.Result.Refused -> throw IllegalStateException("${dest.name} already exists")
            is StagedCopy.Result.Failed -> throw IllegalStateException(result.reason)
        }
    }

    // ---- 预览（只读，什么都不写）----

    /**
     * 看一眼选中的文件夹，告诉用户导入会复制什么、跳过什么。
     * 规矩和 [importFrom] 一致：目标里已经有的版本、存档、文件都不会被动。
     */
    suspend fun preview(context: Context, treeUri: Uri): MigrationPreview.Preview? = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext null
        val gameDir = findChildRecursively(root, "versions")?.parentFile ?: return@withContext null
        val files = LinkedHashMap<String, DocumentFile>()
        (listOf("versions", "saves") + SharedContentPlan.FOLDERS).forEach { folder ->
            val dir = gameDir.findFile(folder) ?: return@forEach
            if (dir.isDirectory) collectFiles(dir, folder, files)
        }
        fun names(folder: String): Set<String> =
            File(PathManager.DIR_GAME, folder).list()?.toSet() ?: emptySet()
        val existingShared = files.keys
            .filter { File(PathManager.DIR_GAME, it).exists() }
            .toSet()
        MigrationPreview.plan(
            sourcePaths = files.keys.toList(),
            sizes = files.mapValues { it.value.length() },
            existingInstances = names("versions"),
            existingWorlds = names("saves"),
            existingPaths = existingShared
        )
    }

    private fun copyTree(context: Context, source: DocumentFile, target: File) {
        if (source.isDirectory) {
            if (!target.exists() && !target.mkdirs()) throw IllegalStateException("mkdirs failed: $target")
            source.listFiles().forEach { child -> copyTree(context, child, File(target, child.name ?: return@forEach)) }
        } else {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            context.contentResolver.openInputStream(source.uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("cannot read ${source.uri}")
        }
    }

    // ---- 根目录下的共用内容 ----

    /**
     * 有的启动器把 mods、config、资源包和光影放在游戏根目录下共用，而不是每个版本一份。
     * 不搬的话用户会觉得模组没导进来；直接盖过去又会悄悄改掉他现在用的东西。
     * 所以按 [SharedContentPlan] 的规则来：只补缺的，同名的跳过并报出来。
     */
    private fun copySharedContent(
        context: Context,
        gameDir: DocumentFile,
        skipped: MutableList<String>
    ): Int {
        val target = PathManager.DIR_GAME
        val sources = LinkedHashMap<String, DocumentFile>()

        SharedContentPlan.FOLDERS.forEach { folder ->
            val dir = gameDir.findFile(folder) ?: return@forEach
            if (!dir.isDirectory) return@forEach
            collectFiles(dir, folder, sources)
        }

        if (sources.isEmpty()) return 0

        val existing = sources.keys
            .filter { File(target, it).exists() }
            .toSet()
        val decision = SharedContentPlan.plan(sources.keys.toList(), existing)

        decision.skipped.forEach { path ->
            skipped.add("$path (already in the game folder)")
        }

        var copied = 0
        decision.copy.forEach { path ->
            val source = sources[path] ?: return@forEach
            // 计划阶段已经挡掉 ".."，这里再确认落点仍在目标目录内
            val dest = File(target, path).resolveInside(target) ?: return@forEach
            runCatching {
                copyTree(context, source, dest)
                copied++
            }.onFailure {
                skipped.add("$path (copy failed)")
                Logger.error(TAG, "Could not copy shared content $path", it)
            }
        }
        return copied
    }

    /** 把 SAF 目录里的文件摊平成 "相对路径 -> 文件"，目录本身不进结果 */
    private fun collectFiles(dir: DocumentFile, prefix: String, into: MutableMap<String, DocumentFile>) {
        dir.listFiles().forEach { child ->
            val name = child.name ?: return@forEach
            val path = "$prefix/$name"
            if (child.isDirectory) {
                collectFiles(child, path, into)
            } else {
                into[path] = child
            }
        }
    }

    // ---- 控制布局 ----

    /**
     * 本启动器格式的布局直接复制；FCL 的控制器 JSON 走 [FclControlConverter] 转换后再存。
     * Pojav 的布局格式还没接，遇到会记进 skipped，不会塞一个坏文件进去。
     */
    private suspend fun importLayouts(context: Context, root: DocumentFile, skipped: MutableList<String>): Int {
        val dir = root.findFile("control_layouts") ?: return 0
        if (!PathManager.DIR_CONTROL_LAYOUTS.exists()) PathManager.DIR_CONTROL_LAYOUTS.mkdirs()
        var copied = 0
        dir.listFiles().filter { it.name?.endsWith(".json") == true }.forEach { file ->
            val name = file.name ?: return@forEach
            val text = runCatching {
                context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull() ?: return@forEach
            val looksLikeOurs = runCatching {
                val obj = json.parseToJsonElement(text) as? JsonObject ?: return@runCatching false
                obj.containsKey("editorVersion") && obj.containsKey("layers")
            }.getOrDefault(false)
            if (!looksLikeOurs) {
                //FCL 的控制器 JSON 转成启动器的布局
                val converted = runCatching {
                    FclControlConverter.convert(
                        json = text,
                        fallbackName = name.removeSuffix(".json"),
                        screenWidthDp = context.resources.configuration.screenWidthDp,
                        screenHeightDp = context.resources.configuration.screenHeightDp
                    )
                }.getOrNull()

                if (converted == null || converted.buttonCount == 0) {
                    skipped.add("layout $name (not a Sindbad, Zalith or FCL layout)")
                    return@forEach
                }

                runCatching {
                    val target = File(PathManager.DIR_CONTROL_LAYOUTS, FclControlConverter.newFileName())
                    converted.layout.saveToFile(target)
                    copied++
                    if (converted.skippedKeycodes > 0) {
                        Logger.warning(
                            TAG,
                            "Converted FCL layout $name, skipped ${converted.skippedKeycodes} unknown keycode(s)"
                        )
                    }
                }.onFailure { Logger.error(TAG, "Could not convert FCL layout $name", it) }
                return@forEach
            }
            runCatching {
                File(PathManager.DIR_CONTROL_LAYOUTS, safeSegment(name)).writeText(text)
                copied++
            }.onFailure { Logger.error(TAG, "Could not import layout $name", it) }
        }
        return copied
    }

    // ---- 工具 ----

    private fun findChildRecursively(root: DocumentFile, name: String, depth: Int = 0): DocumentFile? {
        if (depth > 3) return null
        root.findFile(name)?.let { return it }
        root.listFiles().forEach { child ->
            if (child.isDirectory) {
                findChildRecursively(child, name, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        if (this is kotlinx.serialization.json.JsonNull) null else content
}
