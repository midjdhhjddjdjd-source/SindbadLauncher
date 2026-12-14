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

package com.movtery.zalithlauncher.transfer.instance

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 把一整个实例目录导出成一个普通的 zip，让 Pojav、Amethyst 这类只认目录的启动器也能用。
 *
 * 这里刻意不发明私有格式：包解开就是实例本身，`mods/`、`config/`、`saves/` 都在原来的
 * 位置上。额外只多放一个 [MARKER_ENTRY]，记下实例叫什么、哪个版本、什么加载器；
 * 别的启动器会把它当成一个不相干的文件忽略掉，我们自己读的时候能拿回这几项。
 *
 * 导入那半边和 `.mrpack` 的规矩一样：路径不许跑出目录，已经存在的实例绝不覆盖，
 * 失败要说清是什么没进来。
 */
object InstanceFolderTransfer {

    /** 我们自己加的那一个文件，别的启动器会忽略它 */
    const val MARKER_ENTRY = "sindbad-instance.json"

    /** 一个条目的上限 */
    const val MAX_ENTRY_BYTES = 256L * 1024 * 1024

    /** 整个包解开后的上限 */
    const val MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    @Serializable
    data class Marker(
        val name: String = "",
        val minecraftVersion: String = "",
        val loader: String = "",
        val loaderVersion: String = "",
        val formatVersion: Int = 1
    )

    sealed interface ExportResult {
        data class Exported(val file: File, val files: Int, val bytes: Long) : ExportResult
        data class Failed(val reason: Reason) : ExportResult
    }

    sealed interface ImportResult {
        data class Imported(
            val instance: File,
            val files: Int,
            /** 标记文件不在：按普通目录导入，名字用文件名 */
            val markerMissing: Boolean
        ) : ImportResult

        data class Refused(val reason: Reason, val problem: String? = null) : ImportResult
    }

    enum class Reason {
        /** 源目录不存在或者不是目录 */
        SOURCE_MISSING,

        /** 目标实例已经存在 */
        INSTANCE_EXISTS,

        /** 包读不出来 */
        UNREADABLE_ARCHIVE,

        /** 路径会跑到实例目录外面 */
        UNSAFE_PATH,

        /** 解压时出错，什么都没留下 */
        WRITE_FAILED
    }

    /**
     * 导出 [instanceDir] 到 [out]。
     *
     * 目录里的东西原样放在包根上，`sindbad-instance.json` 最后写。
     */
    fun export(instanceDir: File, out: File, marker: Marker): ExportResult {
        if (!instanceDir.isDirectory) return ExportResult.Failed(Reason.SOURCE_MISSING)

        var files = 0
        var bytes = 0L
        try {
            out.parentFile?.mkdirs()
            ZipOutputStream(out.outputStream()).use { zip ->
                // 标记先写，这样即使后面复制中断，包也能被认出来是我们导出的
                zip.putNextEntry(ZipEntry(MARKER_ENTRY))
                zip.write(json.encodeToString(Marker.serializer(), marker).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                instanceDir.walkTopDown()
                    .filter { it.isFile }
                    .forEach { file ->
                        val relative = file.relativeTo(instanceDir).invariantSeparatorsPath
                        if (relative == MARKER_ENTRY) return@forEach
                        zip.putNextEntry(ZipEntry(relative))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        files++
                        bytes += file.length()
                    }
            }
            return ExportResult.Exported(out, files, bytes)
        } catch (t: Throwable) {
            out.delete()
            return ExportResult.Failed(Reason.WRITE_FAILED)
        }
    }

    /**
     * 把 [archive] 解到一个新目录 [target]。
     *
     * 目标存在就拒绝，不管里面有没有东西。所有内容先解到临时目录，全部成功才改名，
     * 所以失败之后磁盘上不会留一个半截实例。
     */
    fun import(archive: File, target: File): ImportResult {
        if (target.exists()) return ImportResult.Refused(Reason.INSTANCE_EXISTS)
        if (!archive.isFile) return ImportResult.Refused(Reason.UNREADABLE_ARCHIVE)

        val staging = File(target.parentFile, target.name + ".importing")
        if (staging.exists()) staging.deleteRecursively()
        if (!staging.mkdirs()) return ImportResult.Refused(Reason.WRITE_FAILED)

        var files = 0
        var total = 0L
        var marker: Marker? = null

        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                for (entry in entries) {
                    val name = entry.name.replace('\\', '/')
                    if (!isSafePath(name)) {
                        staging.deleteRecursively()
                        return ImportResult.Refused(Reason.UNSAFE_PATH, name)
                    }
                    if (entry.size > MAX_ENTRY_BYTES) {
                        staging.deleteRecursively()
                        return ImportResult.Refused(Reason.UNREADABLE_ARCHIVE, name)
                    }
                    total += entry.size
                    if (total > MAX_TOTAL_BYTES) {
                        staging.deleteRecursively()
                        return ImportResult.Refused(Reason.UNREADABLE_ARCHIVE, name)
                    }

                    val dest = File(staging, name)
                    if (!dest.absoluteFile.toPath().normalize()
                            .startsWith(staging.absoluteFile.toPath().normalize())
                    ) {
                        staging.deleteRecursively()
                        return ImportResult.Refused(Reason.UNSAFE_PATH, name)
                    }
                    dest.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (name == MARKER_ENTRY) {
                        marker = runCatching {
                            json.decodeFromString(Marker.serializer(), dest.readText())
                        }.getOrNull()
                    } else {
                        files++
                    }
                }
            }

            if (!staging.renameTo(target)) {
                staging.deleteRecursively()
                return ImportResult.Refused(Reason.WRITE_FAILED)
            }
            return ImportResult.Imported(target, files, markerMissing = marker == null)
        } catch (t: Throwable) {
            staging.deleteRecursively()
            return ImportResult.Refused(Reason.WRITE_FAILED)
        }
    }

    /**
     * 读一个包里我们写的标记，没有就返回 null。界面用它来给实例起名。
     */
    fun readMarker(archive: File): Marker? {
        if (!archive.isFile) return null
        return runCatching {
            ZipFile(archive).use { zip ->
                val entry = zip.getEntry(MARKER_ENTRY) ?: return null
                zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use {
                    json.decodeFromString(Marker.serializer(), it.readText())
                }
            }
        }.getOrNull()
    }

    /** 路径不能是绝对路径、不能带盘符、不能有 `..` */
    fun isSafePath(path: String): Boolean {
        if (path.isBlank()) return false
        val normalized = path.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(normalized)) return false
        if (normalized.split('/').any { it == ".." }) return false
        return true
    }
}
