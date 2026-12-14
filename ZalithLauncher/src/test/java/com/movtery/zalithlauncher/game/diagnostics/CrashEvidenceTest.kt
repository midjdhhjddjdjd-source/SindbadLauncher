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

package com.movtery.zalithlauncher.game.diagnostics

import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertTrue
import org.junit.Test

/**
 * 证据的边界就在这里：三种形式算数，其余不算。
 * 这个测试的存在意义是，以后有人想把“日志里出现过 jar 名字”也当成证据时，它会红。
 */
class CrashEvidenceTest {

    @Test
    fun reportNamedQualifies() {
        assertTrue(CrashEvidence.qualifies(CrashEvidence.Strength.REPORT_NAMED))
    }

    @Test
    fun classInsideTheJarQualifies() {
        assertTrue(CrashEvidence.qualifies(CrashEvidence.Strength.CLASS_IN_JAR))
    }

    @Test
    fun loaderNamedQualifies() {
        assertTrue(CrashEvidence.qualifies(CrashEvidence.Strength.LOADER_NAMED))
    }

    @Test
    fun merelyMentionedDoesNotQualify() {
        assertFalse(CrashEvidence.qualifies(CrashEvidence.Strength.MENTIONED))
    }

    @Test
    fun aLowMemoryKillIsSystemEvidence() {
        val tail = listOf(
            "I/minecraft: loading 214 mods",
            "I/lowmemorykiller: Killing 'com.movtery.zalithlauncher' (12345), adj 0, to free 89000kB",
            "I/ActivityManager: Process com.movtery.zalithlauncher (pid 12345) has died"
        )
        assertTrue(CrashEvidence.systemKilled(tail))
    }

    @Test
    fun anOrdinaryErrorIsNotSystemEvidence() {
        val tail = listOf(
            "E/minecraft: java.lang.NullPointerException at net.minecraft.client.Main.run",
            "E/minecraft: Mod loading failed: some_mod",
            "I/minecraft: Stopping!"
        )
        assertFalse(CrashEvidence.systemKilled(tail))
    }

    @Test
    fun anEmptyTailIsNotEvidence() {
        assertFalse(CrashEvidence.systemKilled(emptyList()))
    }
}
