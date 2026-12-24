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

package com.movtery.zalithlauncher.game.account.offline

import com.movtery.zalithlauncher.utils.network.isLoopbackHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 离线皮肤服务器只服务本机游戏进程。绑定在 0.0.0.0 上会让同一网络里的人都能读到
 * 角色信息，而这个服务器没有任何理由需要被外部访问。
 */
class OfflineYggdrasilBindTest {

    @Test
    fun `the offline skin server binds loopback only`() {
        assertEquals("127.0.0.1", OFFLINE_YGGDRASIL_BIND_HOST)
        assertTrue(isLoopbackHost(OFFLINE_YGGDRASIL_BIND_HOST))
        assertNotEquals("0.0.0.0", OFFLINE_YGGDRASIL_BIND_HOST)
    }
}
