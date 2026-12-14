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
import junit.framework.TestCase.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 读一个真实的 zip：清单读不出来要拒绝，规则不过也要拒绝，覆盖目录里的路径同样要检查。
 */
class MrPackReaderTest {

    private fun pack(
        manifest: String?,
        extra: Map<String, String> = emptyMap()
    ): File {
        val file = File.createTempFile("mrpack-test-", ".mrpack")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { zip ->
            if (manifest != null) {
                zip.putNextEntry(ZipEntry(MrPackReader.MANIFEST_NAME))
                zip.write(manifest.toByteArray())
                zip.closeEntry()
            }
            extra.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun validManifest(
        formatVersion: Int = 1,
        game: String = "minecraft",
        path: String = "mods/example.jar"
    ) = """
        {
          "formatVersion": $formatVersion,
          "game": "$game",
          "versionId": "1.0.0",
          "name": "Test pack",
          "files": [
            {
              "path": "$path",
              "hashes": {"sha1": "aaaa", "sha512": "bbbb"},
              "downloads": ["https://cdn.modrinth.com/data/x/example.jar"],
              "fileSize": 1234
            }
          ],
          "dependencies": {"minecraft": "1.21.4", "fabric-loader": "0.16.9"}
        }
    """.trimIndent()

    @Test
    fun aValidPackIsRead() {
        val outcome = MrPackReader.read(pack(validManifest()))
        assertTrue(outcome is MrPackReader.Outcome.Valid)
        val manifest = (outcome as MrPackReader.Outcome.Valid).manifest
        assertEquals("Test pack", manifest.name)
        assertEquals("1.21.4", manifest.dependencies["minecraft"])
        assertEquals(1, manifest.files.size)
    }

    @Test
    fun aZipWithoutAManifestIsRefused() {
        val outcome = MrPackReader.read(pack(null, mapOf("overrides/options.txt" to "x")))
        assertEquals(
            MrPackRules.Problem.UNREADABLE_MANIFEST,
            (outcome as MrPackReader.Outcome.Invalid).problem
        )
    }

    @Test
    fun aBrokenManifestIsRefused() {
        val outcome = MrPackReader.read(pack("{ not json"))
        assertEquals(
            MrPackRules.Problem.UNREADABLE_MANIFEST,
            (outcome as MrPackReader.Outcome.Invalid).problem
        )
    }

    @Test
    fun aNewerFormatIsRefusedAtTheReader() {
        val outcome = MrPackReader.read(pack(validManifest(formatVersion = 3)))
        assertEquals(
            MrPackRules.Problem.UNSUPPORTED_FORMAT_VERSION,
            (outcome as MrPackReader.Outcome.Invalid).problem
        )
    }

    @Test
    fun aClimbingPathIsRefusedAtTheReader() {
        val outcome = MrPackReader.read(pack(validManifest(path = "../../databases/app.db")))
        assertEquals(
            MrPackRules.Problem.UNSAFE_PATH,
            (outcome as MrPackReader.Outcome.Invalid).problem
        )
    }

    @Test
    fun overridesAreListedWithoutTheDirectory() {
        val file = pack(
            validManifest(),
            mapOf(
                "overrides/options.txt" to "fov:0.5",
                "overrides/config/sodium.json" to "{}",
                "mods/not-an-override.jar" to "x"
            )
        )
        val overrides = MrPackReader.overrides(file)
        // 比的是排序后的列表，所以期望值也要排好：zip 里的顺序是写入顺序，
        // 拿它当断言条件，等于在测压缩实现
        assertEquals(
            listOf("config/sodium.json", "options.txt"),
            overrides.map { it.path }.sorted()
        )
    }

    @Test
    fun anOverrideThatClimbsOutIsDropped() {
        val file = pack(validManifest(), mapOf("overrides/../../escape.txt" to "x"))
        assertTrue(MrPackReader.overrides(file).isEmpty())
    }
}
