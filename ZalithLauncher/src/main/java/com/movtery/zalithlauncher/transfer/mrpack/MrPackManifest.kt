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

import kotlinx.serialization.Serializable

/**
 * Modrinth 的整合包格式，`.mrpack` 里那个 `modrinth.index.json`。
 *
 * 字段按官方规范写（formatVersion 1）：路径是相对实例目录的，哈希必须同时有 SHA-1 和
 * SHA-512，下载地址只能是 https，依赖是一个 id 到版本号的对象。
 * 规范里明说以后可能加新的依赖 id，所以这里用 Map 而不是固定字段。
 */
@Serializable
data class MrPackManifest(
    val formatVersion: Int = 0,
    val game: String = "",
    val versionId: String = "",
    val name: String = "",
    val summary: String? = null,
    val files: List<MrPackFile> = emptyList(),
    val dependencies: Map<String, String> = emptyMap()
)

@Serializable
data class MrPackFile(
    /** 相对实例目录的路径，例如 mods/Whatever.jar */
    val path: String = "",
    /** 必须带 sha1 和 sha512 */
    val hashes: Map<String, String> = emptyMap(),
    val downloads: List<String> = emptyList(),
    val fileSize: Long? = null,
    /** 只在某一侧需要的文件；不写就是两边都要 */
    val env: MrPackEnv? = null
)

@Serializable
data class MrPackEnv(
    val client: String? = null,
    val server: String? = null
) {
    /** 客户端明确说不要的文件，安装时跳过 */
    val unsupportedOnClient: Boolean
        get() = client.equals("unsupported", ignoreCase = true)

    /** 可选文件：装上，但界面里应该能看出来它是可选的 */
    val optionalOnClient: Boolean
        get() = client.equals("optional", ignoreCase = true)
}
