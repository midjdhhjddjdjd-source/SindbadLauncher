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

package com.movtery.zalithlauncher.game.coop

import com.movtery.zalithlauncher.game.coop.CoopCompatibility.Issue
import com.movtery.zalithlauncher.game.coop.CoopCompatibility.Level
import com.movtery.zalithlauncher.game.coop.CoopCompatibility.Local
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoopCompatibilityTest {

    private fun invite(mc: String = "", loader: String = "", lv: String = "") =
        CoopInvite(room = "ROOM", minecraft = mc, loader = loader, loaderVersion = lv)

    @Test
    fun anOldInviteWithoutVersionInfoIsUnknownNotAMismatch() {
        val old = CoopInvite.parse("sindbad://coop?v=1&room=ROOM&port=25565&name=Host")!!
        assertFalse(old.hasMetadata)
        val report = CoopCompatibility.check(old, Local("1.20.1", "fabric", "0.15.0"))
        assertEquals(Level.UNKNOWN, report.level)
        assertTrue(report.issues.isEmpty())
        assertEquals(listOf("minecraft", "loader", "mods"), report.notCompared)
    }

    @Test
    fun noLocalVersionInfoIsUnknownToo() {
        assertEquals(Level.UNKNOWN, CoopCompatibility.check(invite("1.20.1", "fabric"), null).level)
        assertEquals(Level.UNKNOWN, CoopCompatibility.check(invite("1.20.1", "fabric"), Local()).level)
    }

    @Test
    fun theSameVersionAndLoaderIsOk() {
        val r = CoopCompatibility.check(invite("1.20.1", "fabric", "0.15.0"), Local("1.20.1", "Fabric", "0.15.0"))
        assertEquals(Level.OK, r.level)
        assertTrue(r.issues.isEmpty())
    }

    @Test
    fun aDifferentMinecraftVersionIsAMismatch() {
        val r = CoopCompatibility.check(invite("1.20.1", "fabric"), Local("1.20.4", "fabric"))
        assertEquals(Level.MISMATCH, r.level)
        assertEquals(listOf<Issue>(Issue.Minecraft("1.20.1", "1.20.4")), r.issues)
    }

    @Test
    fun aModdedHostAndADifferentLoaderIsAMismatch() {
        val r = CoopCompatibility.check(invite("1.20.1", "forge"), Local("1.20.1", "fabric"))
        assertEquals(Level.MISMATCH, r.level)
        assertEquals(listOf<Issue>(Issue.Loader("forge", "fabric")), r.issues)
    }

    @Test
    fun aModdedHostAndAVanillaGuestIsAMismatch() {
        val r = CoopCompatibility.check(invite("1.20.1", "fabric"), Local("1.20.1", "vanilla"))
        assertEquals(Level.MISMATCH, r.level)
    }

    @Test
    fun aVanillaHostAndAModdedGuestIsOnlyANote() {
        val r = CoopCompatibility.check(invite("1.20.1", "vanilla"), Local("1.20.1", "fabric"))
        assertEquals(Level.NOTE, r.level)
        assertEquals(listOf<Issue>(Issue.ExtraLoader("fabric")), r.issues)
    }

    @Test
    fun aDifferentLoaderVersionIsOnlyANote() {
        val r = CoopCompatibility.check(invite("1.20.1", "fabric", "0.15.0"), Local("1.20.1", "fabric", "0.14.9"))
        assertEquals(Level.NOTE, r.level)
        assertEquals(listOf<Issue>(Issue.LoaderVersion("0.15.0", "0.14.9")), r.issues)
    }

    @Test
    fun aMissingLoaderVersionOnEitherSideIsNotADifference() {
        assertEquals(Level.OK, CoopCompatibility.check(invite("1.20.1", "fabric", "0.15.0"), Local("1.20.1", "fabric", "")).level)
        assertEquals(Level.OK, CoopCompatibility.check(invite("1.20.1", "fabric", ""), Local("1.20.1", "fabric", "0.15.0")).level)
    }

    @Test
    fun whenOnlyMinecraftIsKnownItIsComparedAndTheLoaderIsReportedAsNotCompared() {
        val r = CoopCompatibility.check(invite("1.20.1", ""), Local("1.20.1", "fabric"))
        assertEquals(Level.OK, r.level)
        assertEquals(listOf("loader", "mods"), r.notCompared)
        val bad = CoopCompatibility.check(invite("1.20.1", ""), Local("1.19.4", "fabric"))
        assertEquals(Level.MISMATCH, bad.level)
    }

    @Test
    fun comparisonIgnoresCaseAndSpaces() {
        val r = CoopCompatibility.check(invite("1.20.1", "NeoForge"), Local(" 1.20.1 ", "neoforge"))
        assertEquals(Level.OK, r.level)
    }

    @Test
    fun versionInfoSurvivesTheInviteRoundTrip() {
        val back = CoopInvite.parse(invite("1.20.1", "fabric", "0.15.0").toUri())
        assertNotNull(back)
        assertEquals("1.20.1", back!!.minecraft)
        assertEquals("fabric", back.loader)
        assertEquals("0.15.0", back.loaderVersion)
        assertTrue(back.hasMetadata)
    }

    @Test
    fun anInviteWithoutVersionInfoProducesTheOldLinkShape() {
        val uri = CoopInvite(room = "ROOM", port = 25565, hostName = "H").toUri()
        assertFalse(uri.contains("mc="))
        assertFalse(uri.contains("loader="))
        assertFalse(uri.contains("lv="))
    }

    @Test
    fun theLinkCarriesOnlyVersionLoaderAndRoomDetails() {
        val uri = invite("1.20.1", "fabric", "0.15.0").toUri()
        val keys = uri.substringAfter('?').split('&').map { it.substringBefore('=') }.toSet()
        assertEquals(setOf("v", "room", "port", "name", "mc", "loader", "lv"), keys)
    }

    @Test
    fun junkInVersionFieldsIsDroppedAndTheInviteStillWorks() {
        val back = CoopInvite.parse("sindbad://coop?v=1&room=ROOM&mc=%3Cscript%3E&loader=C%3A%5Cgames&lv=" + "9".repeat(80))
        assertNotNull(back)
        assertEquals("", back!!.minecraft)
        assertEquals("", back.loader)
        assertEquals("", back.loaderVersion)
        assertTrue(back.isValid)
    }

    @Test
    fun anInviteWithVersionInfoStillParsesWithTheOldReadersKnownKeys() {
        // 旧版本只认 v、room、port、name：多出来的 mc、loader、lv 不能让它们读不出邀请
        val uri = invite("1.20.1", "fabric", "0.15.0").toUri()
        val params = uri.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals("1", params["v"])
        assertEquals("ROOM", params["room"])
        assertEquals("25565", params["port"])
    }
}
