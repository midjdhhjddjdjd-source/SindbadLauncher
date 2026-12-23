/*
 * Zalith Launcher 2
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

package com.movtery.zalithlauncher.game.version.export.platform

import android.content.Context
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.coroutine.TitledTask
import com.movtery.zalithlauncher.coroutine.addTask
import com.movtery.zalithlauncher.game.addons.modloader.ModLoader
import com.movtery.zalithlauncher.game.download.addon.platform.curseforge.models.fixedFileUrl
import com.movtery.zalithlauncher.game.download.addon.platform.mirroredCurseForgeSource
import com.movtery.zalithlauncher.game.download.addon.platform.mirroredModrinthSource
import com.movtery.zalithlauncher.game.download.addon.platform.mirroredPlatformSearcher
import com.movtery.zalithlauncher.game.download.addon.platform.modrinth.models.getPrimary
import com.movtery.zalithlauncher.game.download.modpack.platform.modrinth.ModrinthManifest
import com.movtery.zalithlauncher.game.version.export.AbstractExporter
import com.movtery.zalithlauncher.game.version.export.ExportInfo
import com.movtery.zalithlauncher.game.version.export.PackType
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.transfer.mrpack.MrPackRules
import com.movtery.zalithlauncher.game.version.mod.enabledMod
import com.movtery.zalithlauncher.game.version.mod.isDisabled
import com.movtery.zalithlauncher.ui.androidText
import com.movtery.zalithlauncher.utils.GSON
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.jackhuang.hmcl.util.DigestUtils
import java.io.File
import java.nio.file.Files

private const val TAG = "ModrinthPackExporter"

/**
 * Modrinth 整合包导出工具
 */
class ModrinthPackExporter: AbstractExporter(
    type = PackType.Modrinth
) {
    private val files = mutableListOf<ModrinthManifest.ManifestFile>()
    private val filesInManifest = mutableListOf<File>()

    override fun MutableList<TitledTask>.buildTasks(
        context: Context,
        version: Version,
        info: ExportInfo,
        tempPath: File
    ) {
        if (info.packModrinth) {
            addTask(
                id = "ModrinthPackExporter.FetchRemote",
                title = androidText(R.string.versions_export_task_fetch_remote),
                icon = R.drawable.ic_search
            ) { task ->
                //获取远端数据
                packRemote(
                    packCurseForge = info.packCurseForge,
                    gamePath = info.gamePath,
                    selectedFiles = info.selectedFiles,
                    onProgress = { file ->
                        if (file != null) {
                            task.updateMessage(androidText(file.nameWithoutExtension))
                        } else {
                            task.updateMessage(null)
                        }
                    }
                )
            }
        }

        addTask(
            id = "ModrinthPackExporter.PackManifest",
            title = androidText(R.string.versions_export_task_pack_manifest),
            icon = R.drawable.ic_build_filled
        ) {
            val gameName = info.gamePath.name
            val blackList = listOf(
                File(info.gamePath, "$gameName.json"),
                File(info.gamePath, "$gameName.jar")
            )

            val override = File(tempPath, "client-overrides")
            info.selectedFiles.forEach { file ->
                if (file !in filesInManifest && file !in blackList) {
                    val targetFile = generateTargetRoot(
                        file = file,
                        rootPath = info.gamePath.absolutePath,
                        targetPath = override.absolutePath
                    )
                    file.copyTo(targetFile)
                }
            }

            // 不写一个没有 minecraft 版本的清单：按规范那是不合格的包，
            // 别人导入时会被拒绝（我们自己的导入器现在也会拒绝）。
            // 与其导出一个打不开的包，不如在这里失败并说清楚。
            if (info.mcVersion.isBlank()) {
                throw IllegalStateException("Refusing to export a Modrinth pack without a Minecraft version")
            }

            val dependencies = buildMap {
                put("minecraft", info.mcVersion)

                info.loader?.let { loader ->
                    val identifier = when (loader.loader) {
                        ModLoader.FORGE -> "forge"
                        ModLoader.NEOFORGE -> "neoforge"
                        ModLoader.FABRIC -> "fabric-loader"
                        ModLoader.QUILT -> "quilt-loader"
                        else -> null
                    } ?: return@let
                    put(identifier, loader.version)
                }
            }

            val manifest = ModrinthManifest(
                game = "minecraft",
                formatVersion = 1,
                versionId = info.version,
                name = info.name,
                summary = info.summary,
                files = files.toTypedArray(),
                dependencies = dependencies
            )

            val index = File(tempPath, "modrinth.index.json")
            val jsonString = GSON.toJson(manifest)
            //写入整合包清单信息
            index.writeText(jsonString)
        }
    }

    private suspend fun packRemote(
        packCurseForge: Boolean,
        gamePath: File,
        selectedFiles: List<File>,
        onProgress: (File?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        for (dir in listOf("resourcepacks", "shaderpacks", "mods")) {
            val resourceDir = File(gamePath, dir)
            if (resourceDir.exists()) {
                resourceDir.listFiles()?.forEach { file ->
                    if (file in selectedFiles) {
                        onProgress(file)

                        val inManifest = runCatching {
                            val path = file.toPath()

                            val sha1 = DigestUtils.digestToString("SHA-1", path)
                            val sha512 = DigestUtils.digestToString("SHA-512", path)

                            val modrinthDeferred = async(Dispatchers.IO) {
                                val version = runCatching {
                                    mirroredPlatformSearcher(
                                        searchers = mirroredModrinthSource()
                                    ) { searcher ->
                                        searcher.getVersionByLocalFile(file, sha1)
                                    }
                                }.onFailure {
                                    if (it is CancellationException) throw it
                                }.getOrNull() ?: return@async null

                                val modrinthFile = version.files.getPrimary() ?: return@async null
                                modrinthFile.url
                            }

                            val curseForgeDeferred = async(Dispatchers.IO) {
                                val version = runCatching {
                                    mirroredPlatformSearcher(
                                        searchers = mirroredCurseForgeSource()
                                    ) { searcher ->
                                        searcher.getVersionByLocalFile(file, sha1)
                                    }
                                }.onFailure {
                                    if (it is CancellationException) throw it
                                }.getOrNull() ?: return@async null

                                version.fixedFileUrl() ?: return@async null
                            }

                            // 清单里的下载地址只能是格式规范列出的那几个主机。
                            // CurseForge 的地址（edge.forgecdn.net 之类）不在其中，
                            // 写进去导入方要么整包拒绝，要么去一个不受信任的地方拿文件。
                            // 所以查还是照查，但只有允许的主机才进 files[]；
                            // 只剩 CurseForge 地址的模组，下面会因为不在清单里而被放进
                            // client-overrides，跟着包一起走，不需要联网。
                            val links = listOfNotNull(
                                modrinthDeferred,
                                curseForgeDeferred.takeIf { packCurseForge }
                            ).awaitAll().filterNotNull()
                                .filter { MrPackRules.isAllowedDownload(it) }
                                .takeIf { it.isNotEmpty() }
                                ?: return@runCatching false

                            val resourceFile = ModrinthManifest.ManifestFile(
                                path = relativePath(
                                    file = enabledMod(file),
                                    rootPath = gamePath.absolutePath
                                ),
                                hashes = ModrinthManifest.ManifestFile.Hashes(sha1, sha512),
                                env = if (file.isDisabled()) {
                                    ModrinthManifest.ManifestFile.Env(client = "optional")
                                } else null,
                                downloads = links.toTypedArray(),
                                fileSize = Files.size(path)
                            )

                            files.add(resourceFile)
                            true
                        }.onFailure {
                            if (it is CancellationException) throw it
                            Logger.warning(TAG, "Failed to obtain remote data for ${file.name}!", it)
                        }.getOrDefault(false)

                        if (inManifest) {
                            filesInManifest.add(file)
                        }
                    }

                    onProgress(null)
                }
            }
        }
    }
}