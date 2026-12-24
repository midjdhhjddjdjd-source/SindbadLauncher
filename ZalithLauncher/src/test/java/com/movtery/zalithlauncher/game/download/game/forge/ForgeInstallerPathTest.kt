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

package com.movtery.zalithlauncher.game.download.game.forge

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 用真实的安装器 jar 验证 Forge 安装的落点检查。
 *
 * `install_profile.json` 里的 `downloads.artifact.path` 是安装器自带的、不可信的字符串，
 * 安装时会直接拼到 `libraries/` 下面。正常安装器必须照旧装出来，带 `../` 的必须被拒绝，
 * 而且磁盘上不能多出任何东西。这一步不需要网络，也不需要下载器。
 */
class ForgeInstallerPathTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    /** 在 root 下面找所有名叫 name 的文件，用来断言"外面一个都没写出来" */
    private fun findByName(root: File, name: String): List<File> =
        root.walkTopDown().filter { it.isFile && it.name == name }.toList()

    private fun installerJar(profile: String, extraEntries: Map<String, String>): File {
        val jar = File.createTempFile("forge-installer", ".jar").apply { deleteOnExit() }
        ZipOutputStream(jar.outputStream()).use { out ->
            fun put(name: String, body: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(body.toByteArray(Charsets.UTF_8))
                out.closeEntry()
            }
            put("install_profile.json", profile)
            put("version.json", "{}")
            extraEntries.forEach { (name, body) -> put(name, body) }
        }
        return jar
    }

    @Test
    fun `a normal installer extracts its library into libraries`() = runBlocking {
        val minecraftDir = tempDir("forge-normal")
        val profile = """
            {
              "libraries": [
                {
                  "name": "com.example:evil:1.0",
                  "downloads": { "artifact": { "path": "com/example/example/1.0/example-1.0.jar" } }
                }
              ],
              "path": "com.example:normal:1.0"
            }
        """.trimIndent()
        val jar = installerJar(
            profile,
            mapOf(
                "maven/com/example/example/1.0/example-1.0.jar" to "library-bytes",
                "maven/com/example/normal/1.0/normal-1.0.jar" to "installer-bytes"
            )
        )

        readInstallerProfile(jar, minecraftDir)

        assertEquals(
            "library-bytes",
            File(minecraftDir, "libraries/com/example/example/1.0/example-1.0.jar").readText()
        )
        assertEquals(
            "installer-bytes",
            File(minecraftDir, "libraries/com/example/normal/1.0/normal-1.0.jar").readText()
        )
    }

    @Test
    fun `a profile path climbing out of libraries is refused`() = runBlocking {
        val root = tempDir("forge-hostile-root")
        val minecraftDir = File(root, "instance").apply { mkdirs() }
        val profile = """
            {
              "libraries": [
                {
                  "name": "com.example:evil:1.0",
                  "downloads": { "artifact": { "path": "../../escaped.txt" } }
                }
              ]
            }
        """.trimIndent()
        val jar = installerJar(profile, mapOf("maven/../../escaped.txt" to "payload"))

        readInstallerProfile(jar, minecraftDir)

        assertTrue(
            "nothing may be written outside the libraries folder",
            findByName(root, "escaped.txt").isEmpty()
        )
    }

    @Test
    fun `a hostile library does not stop the legitimate ones`() = runBlocking {
        val root = tempDir("forge-mixed-root")
        val minecraftDir = File(root, "instance").apply { mkdirs() }
        val profile = """
            {
              "libraries": [
                {
                  "name": "com.example:evil:1.0",
                  "downloads": { "artifact": { "path": "../../mixed-escaped.txt" } }
                }
              ],
              "path": "com.example:good:1.0"
            }
        """.trimIndent()
        val jar = installerJar(
            profile,
            mapOf(
                "maven/../../mixed-escaped.txt" to "payload",
                "maven/com/example/good/1.0/good-1.0.jar" to "good-bytes"
            )
        )

        readInstallerProfile(jar, minecraftDir)

        assertTrue(
            "the hostile entry must not land outside",
            findByName(root, "mixed-escaped.txt").isEmpty()
        )
        assertTrue(
            "legitimate installer entries still extract",
            File(minecraftDir, "libraries/com/example/good/1.0/good-1.0.jar").exists()
        )
    }
}
