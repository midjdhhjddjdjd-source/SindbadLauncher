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

/**
 * `.mrpack` 的检查规则，全部是纯函数，好在测试里逐条盯住。
 *
 * 这里的原则是“要么整个装，要么一个都不装”：读不懂的清单、装不了的加载器、
 * 会跑到实例目录外面的路径，任何一条不满足就整包拒绝，并说清是哪一条。
 * 半装一个实例比不装糟得多，因为坏掉的样子看起来像是模组的问题。
 */
object MrPackRules {

    /** 这个格式我们只认第 1 版 */
    const val SUPPORTED_FORMAT_VERSION = 1

    /** 唯一支持的依赖 id 是 minecraft；加载器按我们装得上的来 */
    const val DEPENDENCY_MINECRAFT = "minecraft"

    /** 我们装得上并且知道怎么装的加载器 */
    val SUPPORTED_LOADERS = setOf(
        "fabric-loader",
        "quilt-loader",
        "forge",
        "neoforge"
    )

    /**
     * 拒绝的理由。存代号，界面按语言拼句子。
     */
    enum class Problem {
        /** 清单本身读不出来 */
        UNREADABLE_MANIFEST,

        /** 格式版本不是我们认识的那个 */
        UNSUPPORTED_FORMAT_VERSION,

        /** 不是 Minecraft 的包 */
        NOT_MINECRAFT,

        /** 没说自己是哪个 Minecraft 版本 */
        MISSING_MINECRAFT_VERSION,

        /** 依赖里点了我们装不上的加载器 */
        UNSUPPORTED_LOADER,

        /** 文件路径会跑到实例目录外面 */
        UNSAFE_PATH,

        /** 文件缺少必需的哈希 */
        MISSING_HASHES,

        /** 有文件但没有 https 下载地址 */
        NO_DOWNLOAD_URL,

        /** 一个文件都没有 */
        EMPTY_PACK
    }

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

    /** 取主机名；不是 https 就当作不可用，因为规范只认 https */
    fun hostOf(url: String): String? {
        if (!url.startsWith("https://", ignoreCase = true)) return null
        return runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
    }

    /** 这个地址能不能写进 `files[]` */
    fun isAllowedDownload(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return host in ALLOWED_HOSTS
    }

    /**
     * 路径安不安全。
     *
     * 规范自己就提醒过这件事：`..`、开头的斜杠、盘符，任何一个都能把文件写到实例目录外面去。
     * 这是解压时的经典漏洞，所以放在第一道。
     */
    fun isSafePath(path: String): Boolean {
        if (path.isBlank()) return false
        val normalized = path.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(normalized)) return false
        if (normalized.split('/').any { it == ".." }) return false
        return true
    }

    /**
     * 清单能不能装。返回第一条不满足的规则，全部满足返回 null。
     */
    fun check(manifest: MrPackManifest): Problem? {
        if (manifest.formatVersion != SUPPORTED_FORMAT_VERSION) {
            return Problem.UNSUPPORTED_FORMAT_VERSION
        }
        if (!manifest.game.equals("minecraft", ignoreCase = true)) {
            return Problem.NOT_MINECRAFT
        }
        if (manifest.dependencies[DEPENDENCY_MINECRAFT].isNullOrBlank()) {
            return Problem.MISSING_MINECRAFT_VERSION
        }
        val loader = manifest.dependencies.keys.firstOrNull { it != DEPENDENCY_MINECRAFT }
        if (loader != null && loader !in SUPPORTED_LOADERS) {
            return Problem.UNSUPPORTED_LOADER
        }
        if (manifest.files.isEmpty()) {
            return Problem.EMPTY_PACK
        }
        manifest.files.forEach { file ->
            if (!isSafePath(file.path)) return Problem.UNSAFE_PATH
            if (file.hashes["sha1"].isNullOrBlank() || file.hashes["sha512"].isNullOrBlank()) {
                return Problem.MISSING_HASHES
            }
            if (file.downloads.isEmpty() || file.downloads.none { it.startsWith("https://") }) {
                return Problem.NO_DOWNLOAD_URL
            }
        }
        return null
    }

    /**
     * 要装的那些文件：客户端明确不要的跳过，其余都要
     */
    fun filesForClient(manifest: MrPackManifest): List<MrPackFile> =
        manifest.files.filterNot { it.env?.unsupportedOnClient == true }
}
