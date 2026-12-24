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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

/**
 * 账号令牌的封装格式：同样的明文每次封出来都不一样（有随机 iv），
 * 换一把密钥就打不开，改一个字节就打不开，迁移期间老明文也能照读。
 */
class SecretBoxTest {

    private fun newKey(): javax.crypto.SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** 同一个 box 必须始终用同一把钥匙：keyProvider 每次调用都会重新取密钥 */
    private fun boxWithKey(key: javax.crypto.SecretKey = newKey()): SecretBox =
        SecretBox(keyProvider = { key })

    @Test
    fun roundTripsAndNeverRepeatsTheSameCiphertext() {
        val box = boxWithKey()
        val token = "eyJhbGciOiJub25lIn0.access.token"
        val first = box.seal(token)
        val second = box.seal(token)
        assertNotEquals(first, second)
        assertEquals(token, box.open(first))
        assertEquals(token, box.open(second))
        assertTrue(SecretBox.isSealed(first))
    }

    @Test
    fun anotherKeyCannotOpenIt() {
        val sealed = boxWithKey().seal("secret")
        assertThrows(AEADBadTagException::class.java) {
            boxWithKey().open(sealed)
        }
    }

    @Test
    fun aChangedByteIsRejected() {
        val box = boxWithKey()
        val sealed = box.seal("secret")
        val flipped = sealed.dropLast(2) + if (sealed.last() == 'A') "B=" else "A="
        assertThrows(Exception::class.java) { box.open(flipped) }
    }

    @Test
    fun legacyPlaintextStillReadsDuringMigration() {
        val box = boxWithKey()
        assertFalse(SecretBox.isSealed("plain-old-token"))
        assertEquals("plain-old-token", box.openOrPlain("plain-old-token"))
        assertEquals("secret", box.openOrPlain(box.seal("secret")))
    }
}
