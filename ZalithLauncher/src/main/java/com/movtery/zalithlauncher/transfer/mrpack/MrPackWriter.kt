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

package com.movtery.zalithlauncher.transfer.mrpack

import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 把一个已经装好的实例写成一个 `.mrpack`，好让 Prism、Modrinth App、Fold Craft 这些
 * 启动器能直接导入。
 *
 * 这里唯一一条不能商量的规矩是**下载地址的主机**：`files[]` 里的地址只允许出现在
 * 格式规范列出的那几个主机上。别的地址写进去，导入方要么拒绝整个包，要么去下一个
 * 不受信任的地方拿文件。所以：
 *
 * - 地址在允许的主机上：进 `files[]`，导入方自己下载。
 * - 只有 CurseForge 的地址，或者根本没有地址（用户自己放的模组）：
 *   把文件本体放进 `overrides/mods/`，导入方解压就有，不需要联网。
 *
 * 哪些模组走了哪条路，全部记在 [Plan] 里，报告要按这个说清楚。
 */
object MrPackWriter {

    /**
     * 规范允许出现在 `files[].downloads` 里的主机。
     * 精确匹配，不做子域放行：多放一个子域就是多一个别人能控制的下载源。
     */
    val ALLOWED_HOSTS = setOf(
        "cdn.modrinth.com",
        "github.com",
        "raw.githubusercontent.com",
        "gitlab.com"
    )

    /** 覆盖目录里的模组都放这里 */
    const val MODS_DIR = "mods"

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /** 写进包里的一个模组：实例里的路径、我们能查到的下载地址、哈希 */
    data class ModInput(
        /** 相对实例根目录，例如 mods/example.jar */
        val path: String,
        val urls: List<String> = emptyList(),
        val sha1: String = "",
        val sha512: String = "",
        val fileSize: Long? = null
    )

    /** 一个模组最后去了哪里 */
    data class Placed(
        val path: String,
        /** true 表示进了 files[]，false 表示放进了 overrides/ */
        val inFiles: Boolean,
        /** 进 overrides 的原因，进 files 时为 null */
        val reason: Reason? = null
    )

    enum class Reason {
        /** 只有 CurseForge 的地址，不能写进 files[] */
        ONLY_CURSEFORGE,

        /** 没有任何可用的 https 地址 */
        NO_ALLOWED_HOST,

        /** 该进 overrides，但实例里找不到这个文件 */
        LOCAL_FILE_MISSING
    }

    data class Plan(
        val manifest: MrPackManifest,
        /** 进 overrides/ 的路径 */
        val overrides: List<String>,
        /** 每个模组的去向，按输入顺序 */
        val placed: List<Placed>,
        /** 想放进去但实例里没有的路径 */
        val dropped: List<Placed>
    ) {
        /** 真的会进包的文件数：files[] 加 overrides */
        val fileCount: Int get() = manifest.files.size + overrides.size
    }

    /**
     * 这个地址能不能写进 `files[]`。
     */
    fun isAllowedDownload(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return host in ALLOWED_HOSTS
    }

    /**
     * 取主机名；不是 https 就当作不可用，因为规范只认 https。
     */
    fun hostOf(url: String): String? {
        if (!url.startsWith("https://", ignoreCase = true)) return null
        return runCatching { URI(url).host?.lowercase() }.getOrNull()
    }

    /**
     * 决定每个模组去哪。纯函数，只看输入和实例目录里有没有这个文件。
     */
    fun plan(
        name: String,
        versionId: String,
        summary: String?,
        dependencies: Map<String, String>,
        mods: List<ModInput>,
        instanceDir: File?
    ): Plan {
        val files = ArrayList<MrPackFile>()
        val overrides = ArrayList<String>()
        val placed = ArrayList<Placed>()
        val dropped = ArrayList<Placed>()

        for (mod in mods) {
            val allowed = mod.urls.firstOrNull { isAllowedDownload(it) }
            if (allowed != null) {
                files += MrPackFile(
                    path = mod.path,
                    hashes = mapOf("sha1" to mod.sha1, "sha512" to mod.sha512),
                    downloads = listOf(allowed),
                    fileSize = mod.fileSize
                )
                placed += Placed(mod.path, inFiles = true)
                continue
            }

            val reason = when {
                mod.urls.any { hostOf(it)?.contains("curseforge") == true } -> Reason.ONLY_CURSEFORGE
                else -> Reason.NO_ALLOWED_HOST
            }
            val local = instanceDir?.let { File(it, mod.path) }
            if (local == null || !local.isFile) {
                dropped += Placed(mod.path, inFiles = false, reason = Reason.LOCAL_FILE_MISSING)
                continue
            }
            overrides += mod.path
            placed += Placed(mod.path, inFiles = false, reason = reason)
        }

        val manifest = MrPackManifest(
            formatVersion = MrPackRules.SUPPORTED_FORMAT_VERSION,
            game = "minecraft",
            versionId = versionId,
            name = name,
            summary = summary,
            files = files,
            dependencies = dependencies
        )
        return Plan(manifest, overrides, placed, dropped)
    }

    /**
     * 把 [plan] 写成一个 `.mrpack`。
     *
     * `overrides/` 里的文件从 [instanceDir] 原样复制，所以调用方要保证 plan 里的路径
     * 在实例里确实存在（[plan] 已经滤过一遍）。
     */
    fun write(plan: Plan, instanceDir: File, out: File): File {
        val text = json.encodeToString(MrPackManifest.serializer(), plan.manifest)
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(MrPackReader.MANIFEST_NAME))
            zip.write(text.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            for (path in plan.overrides) {
                if (!MrPackRules.isSafePath(path)) continue
                val source = File(instanceDir, path)
                if (!source.isFile) continue
                zip.putNextEntry(ZipEntry("${MrPackReader.OVERRIDES_DIR}/$path"))
                source.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return out
    }
}
