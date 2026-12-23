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
import junit.framework.TestCase.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 装一个整合包：不许覆盖、哈希要对、覆盖目录的顺序要对、失败之后磁盘上不能留东西。
 */
class MrPackInstallerTest {

    private fun sha(file: File, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun shaOf(text: String, algorithm: String): String {
        val file = File.createTempFile("mrpack-hash-", ".bin")
        file.deleteOnExit()
        file.writeText(text)
        return sha(file, algorithm)
    }

    /** 一个内容已知的文件条目，哈希按真实内容算 */
    private fun entry(path: String, content: String, client: String? = null): String {
        val env = if (client == null) "" else """,
            "env": {"client": "$client"}"""
        return """
            {
              "path": "$path",
              "hashes": {"sha1": "${shaOf(content, "SHA-1")}", "sha512": "${shaOf(content, "SHA-512")}"},
              "downloads": ["https://cdn.modrinth.com/data/x/${path.substringAfterLast('/')}"]$env
            }
        """.trimIndent()
    }

    private fun pack(entries: List<String>, overrides: Map<String, String> = emptyMap()): File {
        val file = File.createTempFile("mrpack-install-", ".mrpack")
        file.deleteOnExit()
        val manifest = """
            {
              "formatVersion": 1,
              "game": "minecraft",
              "versionId": "1.0.0",
              "name": "Test pack",
              "files": [${entries.joinToString(",")}],
              "dependencies": {"minecraft": "1.21.4", "fabric-loader": "0.16.9"}
            }
        """.trimIndent()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(MrPackReader.MANIFEST_NAME))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
            overrides.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    /** 假下载器：按文件名给内容，这样测试里不用碰网络 */
    private fun source(vararg files: Pair<String, String>): MrPackInstaller.Source {
        val map = files.associate { (name, content) -> name to content }
        return MrPackInstaller.Source { url, dest ->
            val content = map[url.substringAfterLast('/')]
            if (content == null) {
                false
            } else {
                dest.parentFile?.mkdirs()
                dest.writeText(content)
                true
            }
        }
    }

    private fun tempTarget(): File {
        val parent = File.createTempFile("mrpack-target-", "")
        parent.delete()
        parent.mkdirs()
        val target = File(parent, "instance")
        parent.deleteOnExit()
        return target
    }

    @Test
    fun aPackInstallsWithVerifiedFiles() {
        val target = tempTarget()
        val result = MrPackInstaller.install(
            pack(listOf(entry("mods/example.jar", "mod-bytes"))),
            target,
            source("example.jar" to "mod-bytes")
        )
        assertTrue(result is MrPackInstaller.Result.Installed)
        assertEquals("mod-bytes", File(target, "mods/example.jar").readText())
        // 装好之后不该留下临时目录
        assertFalse(File(target.parentFile, target.name + MrPackInstaller.STAGING_SUFFIX).exists())
    }

    @Test
    fun anExistingInstanceIsNeverOverwritten() {
        val target = tempTarget()
        target.mkdirs()
        File(target, "options.txt").writeText("mine")

        val result = MrPackInstaller.install(
            pack(listOf(entry("mods/example.jar", "mod-bytes"))),
            target,
            source("example.jar" to "mod-bytes")
        )
        assertTrue(result is MrPackInstaller.Result.Refused)
        assertEquals(MrPackInstaller.Reason.INSTANCE_EXISTS, (result as MrPackInstaller.Result.Refused).reason)
        // 用户的东西一个字节都没动
        assertEquals("mine", File(target, "options.txt").readText())
    }

    @Test
    fun aWrongHashIsAFailureAndLeavesNothingBehind() {
        val target = tempTarget()
        val result = MrPackInstaller.install(
            pack(listOf(entry("mods/example.jar", "mod-bytes"))),
            target,
            // 下下来的是别的内容
            source("example.jar" to "something-else")
        )
        assertTrue(result is MrPackInstaller.Result.Failed)
        val failed = result as MrPackInstaller.Result.Failed
        assertEquals(MrPackInstaller.Reason.DOWNLOAD_FAILED, failed.reason)
        assertEquals(listOf("mods/example.jar"), failed.missing)
        assertFalse(target.exists())
        assertFalse(File(target.parentFile, target.name + MrPackInstaller.STAGING_SUFFIX).exists())
    }

    @Test
    fun aFileTheSourceCannotFetchIsNamedInTheFailure() {
        val target = tempTarget()
        val result = MrPackInstaller.install(
            pack(listOf(entry("mods/example.jar", "mod-bytes"), entry("mods/other.jar", "other"))),
            target,
            source("example.jar" to "mod-bytes")
        )
        val failed = result as MrPackInstaller.Result.Failed
        assertEquals(listOf("mods/other.jar"), failed.missing)
        assertFalse(target.exists())
    }

    @Test
    fun clientOverridesWinOverOverridesAndOverDownloadedFiles() {
        val target = tempTarget()
        val result = MrPackInstaller.install(
            pack(
                listOf(entry("config/settings.json", "from-pack")),
                overrides = mapOf(
                    "overrides/config/settings.json" to "from-overrides",
                    "overrides/options.txt" to "pack-options",
                    "client-overrides/options.txt" to "client-options"
                )
            ),
            target,
            source("settings.json" to "from-pack")
        )
        assertTrue(result is MrPackInstaller.Result.Installed)
        assertEquals("from-overrides", File(target, "config/settings.json").readText())
        assertEquals("client-options", File(target, "options.txt").readText())
    }

    @Test
    fun anOverrideThatEscapesTheInstanceIsIgnored() {
        val target = tempTarget()
        val result = MrPackInstaller.install(
            pack(
                listOf(entry("mods/example.jar", "mod-bytes")),
                overrides = mapOf(
                    "overrides/../../escaped.txt" to "bad",
                    "overrides/mods/example.jar" to "still-fine"
                )
            ),
            target,
            source("example.jar" to "mod-bytes")
        )
        assertTrue(result is MrPackInstaller.Result.Installed)
        assertFalse(File(target.parentFile.parentFile, "escaped.txt").exists())
        assertFalse(File(target.parentFile, "escaped.txt").exists())
        assertEquals("still-fine", File(target, "mods/example.jar").readText())
    }

    @Test
    fun aServerOnlyFileIsNotInstalledOnTheClient() {
        val target = tempTarget()
        val result = MrPackInstaller.install(
            pack(listOf(entry("mods/example.jar", "mod-bytes"), entry("mods/server.jar", "server", client = "unsupported"))),
            target,
            source("example.jar" to "mod-bytes")
        )
        assertTrue(result is MrPackInstaller.Result.Installed)
        assertTrue(File(target, "mods/example.jar").exists())
        assertFalse(File(target, "mods/server.jar").exists())
    }
}
