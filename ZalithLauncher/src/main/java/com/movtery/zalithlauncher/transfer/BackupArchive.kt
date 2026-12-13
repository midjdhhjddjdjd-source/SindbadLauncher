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

package com.movtery.zalithlauncher.transfer

import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 备份包的写入端，纯 JVM 实现，不依赖 Android，方便单元测试
 */
class ArchiveBuilder(out: OutputStream) : AutoCloseable {
    private val zip = ZipOutputStream(BufferedOutputStream(out))

    fun addText(name: String, text: String) = addBytes(name, text.toByteArray(Charsets.UTF_8))

    fun addBytes(name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    override fun close() {
        zip.close()
    }
}

/**
 * 读出整个备份包。
 *
 * 每个条目和整个包都有大小上限，异常文件不会把内存吃光。
 *
 * @throws NotABackupException 文件不是合法的 zip，或某个条目超过上限
 */
fun readArchive(
    file: File,
    maxEntryBytes: Long = BackupFormat.MAX_ENTRY_BYTES,
    maxTotalBytes: Long = BackupFormat.MAX_TOTAL_BYTES
): Map<String, ByteArray> {
    val result = LinkedHashMap<String, ByteArray>()
    var total = 0L
    val zip = try {
        ZipFile(file)
    } catch (e: Exception) {
        throw NotABackupException("not a zip file: ${e.message}")
    }
    zip.use {
        val entries = it.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            if (entry.size > maxEntryBytes) throw NotABackupException("entry too large: ${entry.name}")
            val bytes = it.getInputStream(entry).use { input -> input.readBytes() }
            if (bytes.size > maxEntryBytes) throw NotABackupException("entry too large: ${entry.name}")
            total += bytes.size
            if (total > maxTotalBytes) throw NotABackupException("archive too large")
            result[entry.name] = bytes
        }
    }
    return result
}

/**
 * @return 条目内容按 UTF-8 解出的文本，不存在时返回 null
 */
fun Map<String, ByteArray>.textEntry(name: String): String? = this[name]?.toString(Charsets.UTF_8)

/**
 * 取出某个目录下的图片条目，只保留备份里真实存在的账号。
 * 条目名形如 `skins/<uuid>.png`。
 */
fun Map<String, ByteArray>.imageEntries(dir: String, allowedIds: Set<String>): Map<String, ByteArray> {
    val prefix = dir.removeSuffix("/") + "/"
    return buildMap {
        this@imageEntries.forEach { (name, bytes) ->
            if (!name.startsWith(prefix)) return@forEach
            val id = name.removePrefix(prefix).removeSuffix(".png")
            if (id in allowedIds && name.endsWith(".png")) put(id, bytes)
        }
    }
}
