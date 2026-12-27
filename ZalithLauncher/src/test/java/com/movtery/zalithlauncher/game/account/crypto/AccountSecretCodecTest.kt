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

package com.movtery.zalithlauncher.game.account.crypto

import com.movtery.zalithlauncher.game.account.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 账号行的封装：秘密字段进库前封上、出库后还原，用户名和 UUID 保持可读，
 * 迁移期间的老明文行仍然能读，且能被识别为"还没迁移"。
 */
class AccountSecretCodecTest {

    private fun key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** 一把钥匙一个 codec：keyProvider 每次调用都会重新取密钥，不能在里面新生成 */
    private fun codec(key: SecretKey = key()): AccountSecretCodec =
        AccountSecretCodec(SecretBox(keyProvider = { key }))

    private fun account() = Account(
        uniqueUUID = "uuid-1",
        accessToken = "access-token",
        clientToken = "client-token",
        username = "Steve",
        profileId = "profile-1",
        refreshToken = "refresh-token",
        otherPassword = "hunter2"
    )

    @Test
    fun secretsAreSealedAndReadBack() {
        val codec = codec()
        val stored = codec.sealForStorage(account())

        assertTrue(SecretBox.isSealed(stored.accessToken))
        assertTrue(SecretBox.isSealed(stored.refreshToken))
        assertTrue(SecretBox.isSealed(stored.otherPassword))
        //可读字段不动
        assertEquals("Steve", stored.username)
        assertEquals("profile-1", stored.profileId)
        assertEquals("uuid-1", stored.uniqueUUID)

        val read = codec.readFromStorage(stored)
        assertEquals("access-token", read.accessToken)
        assertEquals("client-token", read.clientToken)
        assertEquals("refresh-token", read.refreshToken)
        assertEquals("hunter2", read.otherPassword)
    }

    @Test
    fun sealingTwiceDoesNotDoubleWrap() {
        val codec = codec()
        val once = codec.sealForStorage(account())
        val twice = codec.sealForStorage(once)
        assertEquals(once.accessToken, twice.accessToken)
        assertEquals("access-token", codec.readFromStorage(twice).accessToken)
    }

    @Test
    fun legacyPlaintextRowsAreReadableAndFlaggedForMigration() {
        val codec = codec()
        val legacy = account()
        assertTrue(codec.needsMigration(legacy))
        assertEquals("access-token", codec.readFromStorage(legacy).accessToken)
        assertFalse(codec.needsMigration(codec.sealForStorage(legacy)))
    }

    @Test
    fun readRestoresSealedRowsAndSaysTheyAreSealed() {
        val codec = codec()
        val read = codec.read(codec.sealForStorage(account()))
        assertTrue(read is AccountSecretRead.Ok)
        read as AccountSecretRead.Ok
        assertTrue(read.sealed)
        assertEquals("access-token", read.account.accessToken)
        assertEquals("hunter2", read.account.otherPassword)
    }

    @Test
    fun readPassesLegacyPlaintextRowsThrough() {
        val read = codec().read(account())
        assertTrue(read is AccountSecretRead.Ok)
        read as AccountSecretRead.Ok
        assertFalse(read.sealed)
        assertEquals("access-token", read.account.accessToken)
    }

    /**
     * 回滚版本和“钥匙没了”两种情况下唯一的读法：解不开的行不抛异常，
     * 秘密字段清空，可读字段留下，而且说得出是哪几个字段没解开。
     */
    @Test
    fun readBlanksSecretsWhenTheKeyDoesNotFit() {
        val sealedRow = codec().sealForStorage(account())
        val read = codec().read(sealedRow)
        assertTrue(read is AccountSecretRead.Unreadable)
        read as AccountSecretRead.Unreadable
        assertTrue(read.fields.contains("accessToken"))
        assertTrue(read.fields.contains("refreshToken"))
        assertEquals("", read.account.accessToken)
        assertEquals("", read.account.clientToken)
        assertEquals("", read.account.refreshToken)
        assertNull(read.account.otherPassword)
        //可读字段还在：账号还能列出来，只是要重新登录
        assertEquals("Steve", read.account.username)
        assertEquals("uuid-1", read.account.uniqueUUID)
        assertEquals("profile-1", read.account.profileId)
    }
}
