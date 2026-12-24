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

package com.movtery.zalithlauncher.utils.file

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 真的解压一个 zip，而不是只测规则本身。
 *
 * 正常包必须照旧装出来；带穿越条目的包必须被拒绝，而且磁盘上不能多出任何东西。
 */
class ZipTraversalTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    private fun zipWith(entries: Map<String, String>): File {
        val zip = File.createTempFile("traversal", ".zip").apply { deleteOnExit() }
        ZipOutputStream(zip.outputStream()).use { out ->
            entries.forEach { (name, body) ->
                out.putNextEntry(ZipEntry(name))
                out.write(body.toByteArray(Charsets.UTF_8))
                out.closeEntry()
            }
        }
        return zip
    }

    @Test
    fun `a normal archive is extracted as before`() = runBlocking {
        val outputDir = tempDir("zip-normal")
        val zip = zipWith(
            mapOf(
                "mods/example-1.0.jar" to "jar-bytes",
                "config/example.json" to "{\"key\":1}"
            )
        )

        ZipFile(zip).use { it.extractFromZip("", outputDir) }

        assertEquals("jar-bytes", File(outputDir, "mods/example-1.0.jar").readText())
        assertEquals("{\"key\":1}", File(outputDir, "config/example.json").readText())
    }

    @Test
    fun `an entry climbing out of the output directory is refused`() = runBlocking {
        val outputDir = tempDir("zip-hostile")
        val escaped = File(outputDir.parentFile, "escaped.txt")
        escaped.delete()
        val zip = zipWith(mapOf("../../escaped.txt" to "payload"))

        var refused = false
        try {
            ZipFile(zip).use { it.extractFromZip("", outputDir) }
        } catch (e: SecurityException) {
            refused = true
        }

        assertTrue("a hostile entry must be refused, not silently extracted", refused)
        assertFalse("nothing may be written outside the output directory", escaped.exists())
    }

    @Test
    fun `an entry writing through a symlink out of the output directory is refused`() = runBlocking {
        val outputDir = tempDir("zip-link")
        val outside = tempDir("zip-link-outside")
        Files.createSymbolicLink(File(outputDir, "link").toPath(), outside.toPath())
        val zip = zipWith(mapOf("link/payload.txt" to "payload"))

        var refused = false
        try {
            ZipFile(zip).use { it.extractFromZip("", outputDir) }
        } catch (e: SecurityException) {
            refused = true
        }

        assertTrue("a path that resolves outside through a symlink must be refused", refused)
        assertFalse("nothing may land outside", File(outside, "payload.txt").exists())
    }
}
