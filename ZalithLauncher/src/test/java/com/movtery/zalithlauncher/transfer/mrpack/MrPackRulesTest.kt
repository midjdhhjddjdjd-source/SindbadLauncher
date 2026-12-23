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

/**
 * `.mrpack` 的规矩：整个装，或者一个都不装。
 * 每一条拒绝的理由都有自己的测试，尤其是路径那一条。
 */
class MrPackRulesTest {

    private fun file(
        path: String = "mods/example.jar",
        downloads: List<String> = listOf("https://cdn.modrinth.com/data/x/example.jar"),
        sha1: String = "a",
        sha512: String = "b",
        env: MrPackEnv? = null
    ) = MrPackFile(
        path = path,
        hashes = buildMap {
            if (sha1.isNotEmpty()) put("sha1", sha1)
            if (sha512.isNotEmpty()) put("sha512", sha512)
        },
        downloads = downloads,
        env = env
    )

    private fun manifest(
        formatVersion: Int = 1,
        game: String = "minecraft",
        files: List<MrPackFile> = listOf(file()),
        dependencies: Map<String, String> = mapOf("minecraft" to "1.21.4", "fabric-loader" to "0.16.9")
    ) = MrPackManifest(
        formatVersion = formatVersion,
        game = game,
        versionId = "1.0.0",
        name = "Test pack",
        files = files,
        dependencies = dependencies
    )

    @Test
    fun aPlainPackIsAccepted() {
        assertNull(MrPackRules.check(manifest()))
    }

    @Test
    fun aPackWithoutALoaderIsAccepted() {
        assertNull(MrPackRules.check(manifest(dependencies = mapOf("minecraft" to "1.21.4"))))
    }

    @Test
    fun aNewerFormatVersionIsRefused() {
        assertEquals(
            MrPackRules.Problem.UNSUPPORTED_FORMAT_VERSION,
            MrPackRules.check(manifest(formatVersion = 2))
        )
    }

    @Test
    fun anotherGameIsRefused() {
        assertEquals(
            MrPackRules.Problem.NOT_MINECRAFT,
            MrPackRules.check(manifest(game = "terraria"))
        )
    }

    @Test
    fun aPackWithoutAMinecraftVersionIsRefused() {
        assertEquals(
            MrPackRules.Problem.MISSING_MINECRAFT_VERSION,
            MrPackRules.check(manifest(dependencies = mapOf("fabric-loader" to "0.16.9")))
        )
    }

    @Test
    fun aLoaderWeCannotInstallIsRefused() {
        assertEquals(
            MrPackRules.Problem.UNSUPPORTED_LOADER,
            MrPackRules.check(
                manifest(
                    dependencies = mapOf(
                        "minecraft" to "1.21.4",
                        "liteloader" to "1.12.2"
                    )
                )
            )
        )
    }

    @Test
    fun anEmptyPackIsRefused() {
        assertEquals(
            MrPackRules.Problem.EMPTY_PACK,
            MrPackRules.check(manifest(files = emptyList()))
        )
    }

    @Test
    fun aFileWithoutBothHashesIsRefused() {
        assertEquals(
            MrPackRules.Problem.MISSING_HASHES,
            MrPackRules.check(manifest(files = listOf(file(sha512 = ""))))
        )
    }

    @Test
    fun aFileWithoutADownloadIsRefused() {
        assertEquals(
            MrPackRules.Problem.NO_DOWNLOAD_URL,
            MrPackRules.check(manifest(files = listOf(file(downloads = emptyList()))))
        )
    }

    @Test
    fun aPlainHttpDownloadIsRefused() {
        assertEquals(
            MrPackRules.Problem.NO_DOWNLOAD_URL,
            MrPackRules.check(
                manifest(files = listOf(file(downloads = listOf("http://example.invalid/x.jar"))))
            )
        )
    }

    @Test
    fun aPathThatClimbsOutIsRefused() {
        assertEquals(
            MrPackRules.Problem.UNSAFE_PATH,
            MrPackRules.check(manifest(files = listOf(file(path = "mods/../../../databases/app.db"))))
        )
    }

    @Test
    fun anAbsolutePathIsRefused() {
        assertEquals(
            MrPackRules.Problem.UNSAFE_PATH,
            MrPackRules.check(manifest(files = listOf(file(path = "/data/local/tmp/x.jar"))))
        )
    }

    @Test
    fun aWindowsAbsolutePathIsRefused() {
        assertEquals(
            MrPackRules.Problem.UNSAFE_PATH,
            MrPackRules.check(manifest(files = listOf(file(path = "C:\\Windows\\x.jar"))))
        )
    }

    @Test
    fun aBackslashClimbOutIsRefused() {
        assertEquals(
            MrPackRules.Problem.UNSAFE_PATH,
            MrPackRules.check(manifest(files = listOf(file(path = "mods\\..\\..\\x.jar"))))
        )
    }

    @Test
    fun aNormalNestedPathIsSafe() {
        assertTrue(MrPackRules.isSafePath("config/sodium-options.json"))
        assertTrue(MrPackRules.isSafePath("mods/1.21/sodium.jar"))
        assertFalse(MrPackRules.isSafePath(""))
        assertFalse(MrPackRules.isSafePath(".."))
    }

    @Test
    fun serverOnlyFilesAreSkippedOnTheClient() {
        val clientOnly = file(path = "mods/a.jar")
        val serverOnly = file(path = "mods/b.jar", env = MrPackEnv(client = "unsupported"))
        val optional = file(path = "mods/c.jar", env = MrPackEnv(client = "optional"))

        val picked = MrPackRules.filesForClient(
            manifest(files = listOf(clientOnly, serverOnly, optional))
        )
        assertEquals(listOf("mods/a.jar", "mods/c.jar"), picked.map { it.path })
    }

    @Test
    fun onlyTheFourListedHostsAreAllowedInTheManifest() {
        assertTrue(MrPackRules.isAllowedDownload("https://cdn.modrinth.com/data/x/mod.jar"))
        assertTrue(MrPackRules.isAllowedDownload("https://github.com/a/b/releases/download/v1/mod.jar"))
        assertTrue(MrPackRules.isAllowedDownload("https://raw.githubusercontent.com/a/b/main/mod.jar"))
        assertTrue(MrPackRules.isAllowedDownload("https://gitlab.com/a/b/-/raw/main/mod.jar"))

        // 这个正是 4.0.0 里被写进清单的那一类地址
        assertFalse(MrPackRules.isAllowedDownload("https://edge.forgecdn.net/files/1/2/mod.jar"))
        assertFalse(MrPackRules.isAllowedDownload("https://www.curseforge.com/minecraft/mc-mods/x/download/123"))
        assertFalse(MrPackRules.isAllowedDownload("http://cdn.modrinth.com/data/x/mod.jar"))
        // 名字像但不是同一个主机
        assertFalse(MrPackRules.isAllowedDownload("https://cdn.modrinth.com.evil.test/mod.jar"))
        assertNull(MrPackRules.hostOf("not a url"))
    }
}
