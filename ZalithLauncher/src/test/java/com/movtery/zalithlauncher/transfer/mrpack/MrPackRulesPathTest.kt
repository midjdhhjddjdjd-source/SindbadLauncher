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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `.mrpack` 清单里的文件路径是第一道闸：字符串层面就该把明显越界的东西挡掉，
 * 之后再由 resolveInside 用真实路径复核一遍。这里钉住第一道闸的行为。
 */
class MrPackRulesPathTest {

    @Test
    fun `ordinary mod paths are accepted`() {
        assertTrue(MrPackRules.isSafePath("mods/example-1.0.jar"))
        assertTrue(MrPackRules.isSafePath("config/sub dir/settings.json"))
        assertTrue(MrPackRules.isSafePath("a..b.jar"))
    }

    @Test
    fun `parent traversal is rejected`() {
        assertFalse(MrPackRules.isSafePath("../escape.jar"))
        assertFalse(MrPackRules.isSafePath("mods/../../escape.jar"))
        assertFalse(MrPackRules.isSafePath("mods\\..\\..\\escape.jar"))
    }

    @Test
    fun `absolute and drive-qualified paths are rejected`() {
        assertFalse(MrPackRules.isSafePath("/etc/passwd"))
        assertFalse(MrPackRules.isSafePath("C:/Windows/system32"))
    }

    @Test
    fun `blank paths are rejected`() {
        assertFalse(MrPackRules.isSafePath(""))
        assertFalse(MrPackRules.isSafePath("   "))
    }
}
