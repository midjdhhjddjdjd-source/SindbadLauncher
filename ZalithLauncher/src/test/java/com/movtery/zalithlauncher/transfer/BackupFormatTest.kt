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

import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.auth_server.data.AuthServer
import com.movtery.zalithlauncher.game.account.wardrobe.SkinModelType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.serialization.json.JsonPrimitive

/**
 * 备份包的格式必须能自己读完自己写出的东西，并且拒绝更新的格式版本。
 */
class BackupFormatTest {

    private fun tempFile(suffix: String): File {
        val file = File.createTempFile("zalith-backup-test-", suffix)
        file.deleteOnExit()
        return file
    }

    @Test
    fun manifestSurvivesRoundTrip() {
        val manifest = BackupManifest(
            appVersion = "2.9.3",
            createdAt = 1_700_000_000_000L,
            settings = 120,
            accounts = 3,
            authServers = 1,
            skins = 2,
            capes = 1
        )
        val text = BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest)
        val back = BackupFormat.json.decodeFromString(BackupManifest.serializer(), text)
        assertEquals(manifest, back)
        back.checkSupported()
    }

    @Test
    fun newerFormatIsRejected() {
        val manifest = BackupManifest(format = BackupFormat.FORMAT_VERSION + 1)
        val failed = runCatching { manifest.checkSupported() }.exceptionOrNull()
        assertTrue("a newer format must be rejected", failed is UnsupportedBackupException)
    }

    @Test
    fun settingsSnapshotKeepsTypesAndIgnoresUnknownKeys() {
        val snapshot = SettingsSnapshot(
            values = mapOf(
                "aBoolean" to JsonPrimitive(true),
                "anInt" to JsonPrimitive(70),
                "aFloat" to JsonPrimitive(1.5f),
                "aString" to JsonPrimitive("hello"),
                "anEnum" to JsonPrimitive("STEVE")
            )
        )
        val text = BackupFormat.json.encodeToString(SettingsSnapshot.serializer(), snapshot)
        val back = BackupFormat.json.decodeFromString(SettingsSnapshot.serializer(), text)
        assertEquals(snapshot.values.size, back.values.size)
        assertEquals(snapshot.values["aFloat"], back.values["aFloat"])

        //更新的版本多写出来的键不能让整个文件读不出来
        val withExtra = """{"values":{"anInt":70},"somethingNew":true}"""
        val tolerant = BackupFormat.json.decodeFromString(SettingsSnapshot.serializer(), withExtra)
        assertEquals(1, tolerant.values.size)
    }

    @Test
    fun archiveRoundTripKeepsTextAndImageBytes() {
        val skin = ByteArray(4096) { (it % 251).toByte() }
        val cape = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val file = tempFile(".zip")

        file.outputStream().use { out ->
            ArchiveBuilder(out).use { archive ->
                archive.addText(BackupFormat.MANIFEST_ENTRY, """{"format":1}""")
                archive.addText(BackupFormat.SETTINGS_ENTRY, """{"values":{}}""")
                archive.addBytes("${BackupFormat.SKIN_DIR}uuid-1.png", skin)
                archive.addBytes("${BackupFormat.CAPE_DIR}uuid-1.png", cape)
            }
        }

        val entries = readArchive(file)
        assertEquals(4, entries.size)
        assertEquals("""{"format":1}""", entries.textEntry(BackupFormat.MANIFEST_ENTRY))
        assertArrayEquals(skin, entries["${BackupFormat.SKIN_DIR}uuid-1.png"])
        assertArrayEquals(cape, entries["${BackupFormat.CAPE_DIR}uuid-1.png"])
        assertNull(entries.textEntry("nope.json"))
    }

    @Test
    fun archiveRejectsOversizedEntries() {
        val file = tempFile(".zip")
        file.outputStream().use { out ->
            ArchiveBuilder(out).use { archive ->
                archive.addBytes("big.bin", ByteArray(2048))
            }
        }
        val failed = runCatching { readArchive(file, maxEntryBytes = 1024) }.exceptionOrNull()
        assertTrue("an oversized entry must be refused", failed is NotABackupException)
    }

    @Test
    fun archiveRejectsFilesThatAreNotZips() {
        val file = tempFile(".zip")
        file.writeText("this is not a zip")
        val failed = runCatching { readArchive(file) }.exceptionOrNull()
        assertTrue("a random file must be refused", failed is NotABackupException)
    }

    @Test
    fun imageEntriesOnlyKeepAccountsThatExistInTheBackup() {
        val entries = mapOf(
            "${BackupFormat.SKIN_DIR}known.png" to byteArrayOf(1),
            "${BackupFormat.SKIN_DIR}stray.png" to byteArrayOf(2),
            "${BackupFormat.CAPE_DIR}known.png" to byteArrayOf(3),
            "${BackupFormat.SKIN_DIR}notes.txt" to byteArrayOf(4)
        )
        val skins = entries.imageEntries(BackupFormat.SKIN_DIR, setOf("known"))
        assertEquals(setOf("known"), skins.keys)
        assertArrayEquals(byteArrayOf(1), skins["known"])
    }

    @Test
    fun accountSurvivesRoundTripThroughSnapshot() {
        val account = Account(
            uniqueUUID = "11111111-2222-3333-4444-555555555555",
            accessToken = "access",
            expiresAt = 1234L,
            clientToken = "client",
            username = "Moza",
            profileId = "profile",
            refreshToken = "refresh",
            xUid = "x-uid",
            otherBaseUrl = "https://example.invalid/auth",
            otherAccount = "moza@example.invalid",
            otherPassword = "secret",
            accountType = "authlib-injector",
            skinModelType = SkinModelType.STEVE
        )
        val snapshot = account.toSnapshot()
        assertEquals(account, snapshot.toAccount())

        //皮肤模型写的是名字，未知名字退回 NONE 而不是崩掉
        assertEquals(SkinModelType.NONE, snapshot.copy(skinModelType = "SOMETHING_ELSE").toAccount().skinModelType)
    }

    @Test
    fun authServerSurvivesRoundTripThroughSnapshot() {
        val server = AuthServer(
            baseUrl = "https://example.invalid/auth",
            serverName = "Example",
            register = "https://example.invalid/register"
        )
        assertEquals(server, server.toSnapshot().toAuthServer())
        assertNotNull(server.toSnapshot().toAuthServer().register)
    }
}
