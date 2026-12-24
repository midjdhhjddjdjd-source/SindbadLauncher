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

import com.movtery.zalithlauncher.importer.SharedContentPlan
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
 * 10.6.1 的落点检查。
 *
 * 三件事分开盯：提取函数的落点由 root 决定，单个名字由 safeSegment 收窄，
 * 导入计划在拼路径之前就把 ".." 丢掉。
 */
class ExtractionContainmentTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    private fun zipWith(entries: Map<String, String>): File {
        val zip = File.createTempFile("containment", ".zip").apply { deleteOnExit() }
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
    fun `extractEntryToFile writes inside its root`() {
        val root = tempDir("extract-root")
        val zip = zipWith(mapOf("maven/com/example/a.jar" to "bytes"))

        ZipFile(zip).use { it.extractEntryToFile("maven/com/example/a.jar", root, "com/example/a.jar") }

        assertEquals("bytes", File(root, "com/example/a.jar").readText())
    }

    @Test
    fun `extractEntryToFile refuses a relative path that leaves the root`() {
        val root = tempDir("extract-hostile-root")
        val instance = File(root, "instance").apply { mkdirs() }
        val escaped = File(root, "escaped.txt")
        escaped.delete()
        val zip = zipWith(mapOf("maven/../../escaped.txt" to "payload"))

        var refused = false
        try {
            ZipFile(zip).use { it.extractEntryToFile("maven/../../escaped.txt", instance, "../../escaped.txt") }
        } catch (e: SecurityException) {
            refused = true
        }

        assertTrue("a path that leaves the root must be refused", refused)
        assertFalse("nothing may be written outside the root", escaped.exists())
    }

    @Test
    fun `safeSegment accepts ordinary names`() {
        assertEquals("icon", safeSegment("icon"))
        assertEquals("1.20.1", safeSegment("1.20.1"))
        assertEquals("a b.jar", safeSegment("  a b.jar  "))
        assertEquals("uuid-1234", safeSegment("uuid-1234"))
    }

    @Test
    fun `safeSegment refuses anything that could become a path`() {
        for (bad in listOf("..", ".", "", "   ", "a/b", "a\\b", "../x", "/etc/passwd")) {
            var refused = false
            try {
                safeSegment(bad)
            } catch (e: SecurityException) {
                refused = true
            }
            assertTrue("safeSegment must refuse [$bad]", refused)
        }
    }

    @Test
    fun `the import plan drops traversal paths before they are joined`() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf(
                "mods/good.jar",
                "mods/../../evil.jar",
                "config/./weird.json",
                "notafolder/file.txt"
            ),
            existingPaths = emptySet()
        )

        assertEquals(listOf("mods/good.jar"), decision.copy)
        assertTrue("traversal paths are ignored, not copied", decision.ignored.contains("mods/../../evil.jar"))
        assertTrue("dot segments are ignored too", decision.ignored.contains("config/./weird.json"))
    }
}
