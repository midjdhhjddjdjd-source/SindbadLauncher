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
import java.util.zip.ZipFile

/**
 * 打开一个 `.mrpack`，把 `modrinth.index.json` 读出来，然后按 [MrPackRules] 判一遍。
 *
 * 只读，不装。装不装、装哪里是 [MrPackInstaller] 的事，这样规则可以被测试，
 * 而解压那一步只负责执行一个已经通过检查的清单。
 */
object MrPackReader {

    /** 清单在 zip 根目录，名字固定 */
    const val MANIFEST_NAME = "modrinth.index.json"

    /** 覆盖目录：装完之后把这些内容铺到实例根目录 */
    const val OVERRIDES_DIR = "overrides"

    /** 只在客户端铺的覆盖目录，后铺，覆盖前面的 */
    const val CLIENT_OVERRIDES_DIR = "client-overrides"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    sealed interface Outcome {
        data class Valid(val manifest: MrPackManifest) : Outcome
        data class Invalid(val problem: MrPackRules.Problem) : Outcome
    }

    /**
     * 读并检查。任何一步不满足，返回带理由的拒绝，而不是半个清单。
     */
    fun read(file: File): Outcome {
        if (!file.isFile) return Outcome.Invalid(MrPackRules.Problem.UNREADABLE_MANIFEST)

        val text = runCatching {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry(MANIFEST_NAME)
                    ?: return Outcome.Invalid(MrPackRules.Problem.UNREADABLE_MANIFEST)
                zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        }.getOrElse {
            return Outcome.Invalid(MrPackRules.Problem.UNREADABLE_MANIFEST)
        }

        val manifest = runCatching {
            json.decodeFromString(MrPackManifest.serializer(), text)
        }.getOrElse {
            return Outcome.Invalid(MrPackRules.Problem.UNREADABLE_MANIFEST)
        }

        val problem = MrPackRules.check(manifest)
        return if (problem == null) Outcome.Valid(manifest) else Outcome.Invalid(problem)
    }

    /**
     * zip 里覆盖目录的条目，已经去掉目录本身和目录条目。
     *
     * 路径同样要过安全检查：一个整合包不该能往实例目录外面写文件。
     */
    fun overrides(file: File, directory: String = OVERRIDES_DIR): List<MrPackOverride> {
        if (!file.isFile) return emptyList()
        return runCatching {
            ZipFile(file).use { zip ->
                zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.startsWith("$directory/") }
                    .mapNotNull { entry ->
                        val relative = entry.name.removePrefix("$directory/")
                        if (!MrPackRules.isSafePath(relative)) null
                        else MrPackOverride(relative, entry.size)
                    }
                    .toList()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 覆盖目录里的一个文件：相对实例根目录的路径和它的字节数
     */
    data class MrPackOverride(
        val path: String,
        val size: Long
    )
}
