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

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import org.junit.Test
import java.io.File

/**
 * 写一个 `.mrpack`：允许的主机才进 files[]，其余进 overrides，路径和数量都要对。
 */
class MrPackWriterTest {

    private fun instance(vararg files: Pair<String, String>): File {
        val dir = File.createTempFile("mrpack-instance-", "")
        dir.delete()
        dir.mkdirs()
        dir.deleteOnExit()
        files.forEach { (path, content) ->
            val file = File(dir, path)
            file.parentFile?.mkdirs()
            file.writeText(content)
            file.deleteOnExit()
        }
        return dir
    }

    private fun mod(path: String, vararg urls: String) =
        MrPackWriter.ModInput(
            path = path,
            urls = urls.toList(),
            sha1 = "aaaa",
            sha512 = "bbbb",
            fileSize = 10L
        )

    @Test
    fun onlyAllowlistedHostsCountAsDownloadable() {
        assertTrue(MrPackWriter.isAllowedDownload("https://cdn.modrinth.com/data/x/mod.jar"))
        assertTrue(MrPackWriter.isAllowedDownload("https://github.com/a/b/releases/download/v1/mod.jar"))
        assertTrue(MrPackWriter.isAllowedDownload("https://raw.githubusercontent.com/a/b/main/mod.jar"))
        assertTrue(MrPackWriter.isAllowedDownload("https://gitlab.com/a/b/-/raw/main/mod.jar"))

        assertFalse(MrPackWriter.isAllowedDownload("https://www.curseforge.com/minecraft/mc-mods/x/download/123"))
        assertFalse(MrPackWriter.isAllowedDownload("https://edge.forgecdn.net/files/1/2/mod.jar"))
        assertFalse(MrPackWriter.isAllowedDownload("https://example.com/mod.jar"))
        // 不是 https 的一律不算
        assertFalse(MrPackWriter.isAllowedDownload("http://cdn.modrinth.com/data/x/mod.jar"))
        // 相似名字的子域不是同一个主机
        assertFalse(MrPackWriter.isAllowedDownload("https://cdn.modrinth.com.evil.test/mod.jar"))
        assertNull(MrPackWriter.hostOf("not a url"))
    }

    @Test
    fun aModrinthModGoesIntoFiles() {
        val dir = instance("mods/modrinth.jar" to "a")
        val plan = MrPackWriter.plan(
            name = "Pack",
            versionId = "1.0.0",
            summary = null,
            dependencies = mapOf("minecraft" to "1.21.4", "fabric-loader" to "0.16.9"),
            mods = listOf(mod("mods/modrinth.jar", "https://cdn.modrinth.com/data/x/modrinth.jar")),
            instanceDir = dir
        )
        assertEquals(1, plan.manifest.files.size)
        assertEquals("mods/modrinth.jar", plan.manifest.files[0].path)
        assertEquals(listOf("https://cdn.modrinth.com/data/x/modrinth.jar"), plan.manifest.files[0].downloads)
        assertTrue(plan.overrides.isEmpty())
        assertTrue(plan.placed[0].inFiles)
    }

    @Test
    fun aCurseforgeOnlyModGoesIntoOverridesWithItsReason() {
        val dir = instance("mods/cf.jar" to "curseforge-bytes")
        val plan = MrPackWriter.plan(
            name = "Pack",
            versionId = "1.0.0",
            summary = null,
            dependencies = mapOf("minecraft" to "1.21.4"),
            mods = listOf(
                mod(
                    "mods/cf.jar",
                    "https://www.curseforge.com/minecraft/mc-mods/x/download/123",
                    "https://edge.forgecdn.net/files/1/2/cf.jar"
                )
            ),
            instanceDir = dir
        )
        assertTrue(plan.manifest.files.isEmpty())
        assertEquals(listOf("mods/cf.jar"), plan.overrides)
        assertEquals(MrPackWriter.Reason.ONLY_CURSEFORGE, plan.placed[0].reason)
        assertFalse(plan.placed[0].inFiles)
    }

    @Test
    fun anAllowedHostWinsWhenBothExist() {
        val dir = instance("mods/both.jar" to "bytes")
        val plan = MrPackWriter.plan(
            name = "Pack",
            versionId = "1.0.0",
            summary = null,
            dependencies = mapOf("minecraft" to "1.21.4"),
            mods = listOf(
                mod(
                    "mods/both.jar",
                    "https://www.curseforge.com/minecraft/mc-mods/x/download/123",
                    "https://cdn.modrinth.com/data/x/both.jar"
                )
            ),
            instanceDir = dir
        )
        assertEquals(1, plan.manifest.files.size)
        assertEquals(listOf("https://cdn.modrinth.com/data/x/both.jar"), plan.manifest.files[0].downloads)
        assertTrue(plan.overrides.isEmpty())
    }

    @Test
    fun aLocalModWithNoUrlGoesIntoOverrides() {
        val dir = instance("mods/local.jar" to "mine")
        val plan = MrPackWriter.plan(
            name = "Pack",
            versionId = "1.0.0",
            summary = null,
            dependencies = mapOf("minecraft" to "1.21.4"),
            mods = listOf(mod("mods/local.jar")),
            instanceDir = dir
        )
        assertEquals(listOf("mods/local.jar"), plan.overrides)
        assertEquals(MrPackWriter.Reason.NO_ALLOWED_HOST, plan.placed[0].reason)
    }

    @Test
    fun aMissingLocalFileIsDroppedAndNamed() {
        val dir = instance()
        val plan = MrPackWriter.plan(
            name = "Pack",
            versionId = "1.0.0",
            summary = null,
            dependencies = mapOf("minecraft" to "1.21.4"),
            mods = listOf(mod("mods/gone.jar")),
            instanceDir = dir
        )
        assertTrue(plan.overrides.isEmpty())
        assertTrue(plan.manifest.files.isEmpty())
        assertEquals(listOf("mods/gone.jar"), plan.dropped.map { it.path })
        assertEquals(MrPackWriter.Reason.LOCAL_FILE_MISSING, plan.dropped[0].reason)
    }

    @Test
    fun aWrittenPackReadsBackAndCarriesItsOverrides() {
        val dir = instance(
            "mods/modrinth.jar" to "downloaded",
            "mods/cf.jar" to "curseforge-bytes"
        )
        val plan = MrPackWriter.plan(
            name = "Sindbad test pack",
            versionId = "1.0.0",
            summary = "written by the launcher",
            dependencies = mapOf("minecraft" to "1.21.4", "fabric-loader" to "0.16.9"),
            mods = listOf(
                mod("mods/modrinth.jar", "https://cdn.modrinth.com/data/x/modrinth.jar"),
                mod("mods/cf.jar", "https://www.curseforge.com/minecraft/mc-mods/x/download/123")
            ),
            instanceDir = dir
        )
        val out = File.createTempFile("mrpack-written-", ".mrpack")
        out.deleteOnExit()
        MrPackWriter.write(plan, dir, out)

        val read = MrPackReader.read(out)
        assertTrue(read is MrPackReader.Outcome.Valid)
        val manifest = (read as MrPackReader.Outcome.Valid).manifest
        assertEquals("Sindbad test pack", manifest.name)
        assertEquals(1, manifest.files.size)
        assertEquals("mods/modrinth.jar", manifest.files[0].path)

        val overrides = MrPackReader.overrides(out)
        assertEquals(listOf("mods/cf.jar"), overrides.map { it.path })
        // 覆盖目录里放的是真的文件内容，不是一条链接
        assertEquals("curseforge-bytes".toByteArray().size.toLong(), overrides[0].size)
    }
}
