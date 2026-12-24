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

package com.movtery.zalithlauncher.utils.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 认证服务器的密码只会发往 https，或者本机回环上的明文地址。
 * 这里钉住这条规则本身，因为发密码的调用点有好几个，规则只能有一个。
 */
class SecureEndpointsTest {

    @Test
    fun `plaintext http is only allowed on loopback`() {
        assertTrue(isLoopbackHost("localhost"))
        assertTrue(isLoopbackHost("127.0.0.1"))
        assertTrue(isLoopbackHost("127.0.0.53"))
        assertTrue(isLoopbackHost("[::1]"))
        assertFalse(isLoopbackHost("auth.example.com"))
        assertFalse(isLoopbackHost("192.168.1.10"))
        assertFalse(isLoopbackHost(null))
    }

    @Test
    fun `a remote plaintext auth server is refused before the password is sent`() {
        assertThrows(IllegalArgumentException::class.java) {
            requireSecureEndpoint("http://auth.example.com/authserver/authenticate", "Auth server")
        }
        assertEquals(
            "http://127.0.0.1:25565/authserver/authenticate",
            requireSecureEndpoint("http://127.0.0.1:25565/authserver/authenticate", "Auth server")
        )
        assertEquals(
            "https://auth.example.com/authserver/authenticate",
            requireSecureEndpoint("https://auth.example.com/authserver/authenticate", "Auth server")
        )
    }

    @Test
    fun `a stored plaintext address is upgraded to https`() {
        assertEquals("https://auth.example.com/", upgradeToHttpsIfPlaintext("http://auth.example.com/"))
        assertEquals("http://127.0.0.1:25565/", upgradeToHttpsIfPlaintext("http://127.0.0.1:25565/"))
        assertEquals("https://auth.example.com/", upgradeToHttpsIfPlaintext("https://auth.example.com/"))
    }
}
