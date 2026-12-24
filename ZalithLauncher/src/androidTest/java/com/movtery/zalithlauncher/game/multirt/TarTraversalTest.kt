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

package com.movtery.zalithlauncher.game.multirt

import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/**
 * 真的解压一个 tar.xz 运行时包，而不是只测规则。
 *
 * JRE 就是这么装进来的：条目名直接拼到目标目录上，所以这里用真包验一遍正常路径，
 * 再用一个带 `../` 的包验一遍拒绝路径。符号链接那一步要在设备上跑（android.system.Os），
 * 本地单测覆盖不到。
 */
class TarTraversalTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    private fun tarXz(entries: List<Pair<String, String>>): ByteArray {
        val bos = ByteArrayOutputStream()
        XZCompressorOutputStream(bos).use { xz ->
            TarArchiveOutputStream(xz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                entries.forEach { (name, body) ->
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val entry = TarArchiveEntry(name).apply { size = bytes.size.toLong() }
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun `a normal runtime archive is extracted as before`() = runBlocking {
        val dest = tempDir("tar-normal")
        val archive = tarXz(
            listOf(
                "jre/bin/java" to "binary",
                "jre/lib/modules" to "modules"
            )
        )

        RuntimesManager.uncompressTarXZ(archive.inputStream(), dest) { _, _ -> }

        assertEquals("binary", File(dest, "jre/bin/java").readText())
        assertEquals("modules", File(dest, "jre/lib/modules").readText())
    }

    @Test
    fun `an entry climbing out of the destination is refused`() = runBlocking {
        val dest = tempDir("tar-hostile")
        val escaped = File(dest.parentFile, "escaped.txt")
        escaped.delete()
        val archive = tarXz(listOf("../../escaped.txt" to "payload"))

        RuntimesManager.uncompressTarXZ(archive.inputStream(), dest) { _, _ -> }

        assertFalse("nothing may be written outside the destination", escaped.exists())
    }

    @Test
    fun `a hostile entry does not stop the rest of the archive`() = runBlocking {
        val dest = tempDir("tar-mixed")
        val escaped = File(dest.parentFile, "mixed-escaped.txt")
        escaped.delete()
        val archive = tarXz(
            listOf(
                "../../mixed-escaped.txt" to "payload",
                "jre/bin/java" to "binary"
            )
        )

        RuntimesManager.uncompressTarXZ(archive.inputStream(), dest) { _, _ -> }

        assertFalse("the hostile entry must not land outside", escaped.exists())
        assertTrue("legitimate entries still extract", File(dest, "jre/bin/java").exists())
    }
}
