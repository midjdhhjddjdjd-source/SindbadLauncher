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

package com.movtery.zalithlauncher.game.version.mod

import com.movtery.zalithlauncher.game.version.mod.reader.FabricModMetadataReader
import com.movtery.zalithlauncher.game.version.mod.reader.ForgeNewModMetadataReader
import com.movtery.zalithlauncher.game.version.mod.reader.ForgeOldModMetadataReader
import com.movtery.zalithlauncher.game.version.mod.reader.LiteModMetadataReader
import com.movtery.zalithlauncher.game.version.mod.reader.OptiFineModReader
import com.movtery.zalithlauncher.game.version.mod.reader.PackMcMetadataReader
import com.movtery.zalithlauncher.game.version.mod.reader.QuiltModMetadataReader
import java.io.File

interface ModMetadataReader {
    /**
     * 该解析器能够识别的压缩包内标记文件，任意一个存在时解析器才有可能解析成功。
     *
     * 标记文件是解析成功的必要条件：标记缺失时解析器必然失败并把机会交给下一个解析器，
     * 因此调用方可以据此跳过不可能成功的解析器，避免为同一个压缩包反复打开、反复解析中央目录。
     */
    val markerEntries: List<String>

    /**
     * @param readIcon 是否读取模组图标。只需要元数据时（例如启动前扫描模组列表）可以关闭，
     * 避免为每个模组读取并驻留图标字节
     */
    suspend fun fromLocal(modFile: File, readIcon: Boolean = true): LocalMod
}

private val NORMAL_READERS = arrayOf(
    OptiFineModReader,
    ForgeOldModMetadataReader,
    ForgeNewModMetadataReader,
    FabricModMetadataReader,
    QuiltModMetadataReader,
    PackMcMetadataReader
)

val MOD_READERS = mapOf<String, Array<ModMetadataReader>>(
    "zip" to NORMAL_READERS,
    "jar" to NORMAL_READERS,
    "litemod" to arrayOf(
        LiteModMetadataReader
    )
)

/**
 * 所有解析器依赖的标记文件，一次打开压缩包即可判定哪些解析器值得尝试
 */
val MOD_MARKER_ENTRIES: List<String> = buildList<String> {
    for (readers in MOD_READERS.values) {
        for (reader in readers) {
            addAll(reader.markerEntries)
        }
    }
}.distinct()

/**
 * 只保留标记文件确实存在的解析器，并保持解析器原有的先后顺序
 */
fun Array<ModMetadataReader>.filterByPresentMarkers(present: Set<String>): List<ModMetadataReader> =
    filter { reader -> reader.markerEntries.any { it in present } }
