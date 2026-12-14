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

import com.movtery.zalithlauncher.game.coop.CoopMods.Comparison
import com.movtery.zalithlauncher.game.coop.CoopMods.Entry
import com.movtery.zalithlauncher.game.coop.CoopMods.Fingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoopModsTest {

    private fun known(vararg pairs: Pair<String, String>): Fingerprint =
        CoopMods.fingerprint(pairs.map { Entry(it.first, it.second) })

    @Test
    fun theSameSetGivesTheSameFingerprintRegardlessOfOrder() {
        val a = known("fabric-api" to "0.90.0", "sodium" to "0.5.8", "lithium" to "0.12.1")
        val b = known("lithium" to "0.12.1", "fabric-api" to "0.90.0", "sodium" to "0.5.8")
        assertTrue(a is Fingerprint.Known)
        assertEquals(a, b)
    }

    @Test
    fun caseAndSpacingDoNotChangeTheFingerprint() {
        assertEquals(known("Sodium" to "0.5.8"), known(" sodium " to " 0.5.8 "))
    }

    @Test
    fun aDifferentVersionMakesADifferentFingerprint() {
        val a = known("sodium" to "0.5.8")
        val b = known("sodium" to "0.5.9")
        assertTrue(a is Fingerprint.Known && b is Fingerprint.Known)
        assertFalse(a == b)
    }

    @Test
    fun anEmptyModSetIsKnownAndCountsAsZero() {
        val empty = CoopMods.fingerprint(emptyList())
        assertTrue(empty is Fingerprint.Known)
        assertEquals(0, (empty as Fingerprint.Known).count)
    }

    @Test
    fun aMissingIdOrVersionMakesTheWholeSetUnknown() {
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(listOf(Entry("sodium", ""))))
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(listOf(Entry("", "0.5.8"))))
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(listOf(Entry("sodium", "0.5.8"), null)))
    }

    @Test
    fun anUnreadableScanIsUnknown() {
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(listOf(Entry("sodium", "0.5.8")), readable = false))
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(null))
    }

    @Test
    fun aHugeModListIsTreatedAsUnreadableRatherThanHashed() {
        val many = (0..CoopMods.MAX_MODS).map { Entry("mod$it", "1.0") }
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(many))
    }

    @Test
    fun aFileThatCouldNotBeReadMakesTheSetUnknown() {
        // 扫描器把读不出来的文件标成 notMod；这里模拟"目录里有 3 个，只读到 2 个"
        val entries = listOf(Entry("sodium", "0.5.8"), Entry("lithium", "0.12.1"))
        assertEquals(Fingerprint.Unknown, CoopMods.fingerprint(entries, enabledFiles = 3))
        assertTrue(CoopMods.fingerprint(entries, enabledFiles = 2) is Fingerprint.Known)
    }

    @Test
    fun theHashIsTwelveLowercaseHexCharacters() {
        val fp = known("sodium" to "0.5.8") as Fingerprint.Known
        assertTrue(Regex("^[0-9a-f]{12}$").matches(fp.hash))
    }

    @Test
    fun onlyKnownFingerprintsProduceInviteParameters() {
        val fp = known("sodium" to "0.5.8")
        assertTrue(CoopMods.countParam(fp).isNotEmpty())
        assertTrue(CoopMods.hashParam(fp).isNotEmpty())
        assertEquals("", CoopMods.countParam(Fingerprint.Unknown))
        assertEquals("", CoopMods.hashParam(Fingerprint.Unknown))
    }

    @Test
    fun badParametersReadBackAsUnknown() {
        val good = known("sodium" to "0.5.8") as Fingerprint.Known
        assertEquals(Fingerprint.Unknown, CoopMods.parse(null, good.hash))
        assertEquals(Fingerprint.Unknown, CoopMods.parse(good.count.toString(), null))
        assertEquals(Fingerprint.Unknown, CoopMods.parse("-1", good.hash))
        assertEquals(Fingerprint.Unknown, CoopMods.parse("abc", good.hash))
        assertEquals(Fingerprint.Unknown, CoopMods.parse(good.count.toString(), "not-a-hash"))
        assertEquals(Fingerprint.Unknown, CoopMods.parse(good.count.toString(), "ABCDEF1234567890"))
    }

    @Test
    fun goodParametersReadBackAsTheSameFingerprint() {
        val good = known("sodium" to "0.5.8", "lithium" to "0.12.1") as Fingerprint.Known
        assertEquals(good, CoopMods.parse(good.count.toString(), good.hash))
        assertEquals(good, CoopMods.parse(" ${good.count} ", good.hash.uppercase()))
    }

    @Test
    fun comparisonOnlyEverSaysSameDifferentOrUnknown() {
        val a = known("sodium" to "0.5.8")
        val b = known("sodium" to "0.5.8")
        val c = known("sodium" to "0.5.9")
        assertEquals(Comparison.SAME, CoopMods.compare(a, b))
        assertEquals(Comparison.DIFFERENT, CoopMods.compare(a, c))
        assertEquals(Comparison.UNKNOWN, CoopMods.compare(a, Fingerprint.Unknown))
        assertEquals(Comparison.UNKNOWN, CoopMods.compare(Fingerprint.Unknown, Fingerprint.Unknown))
    }

    @Test
    fun anInviteWithoutTheFingerprintIsStillValidAndReadsAsUnknown() {
        val old = CoopInvite.parse("sindbad://coop?v=1&room=ROOM&port=25565&name=Host&mc=1.20.1&loader=fabric")!!
        assertFalse(old.hasModFingerprint)
        assertEquals(Fingerprint.Unknown, CoopMods.parse(old.mods, old.modHash))
        assertTrue(old.isValid)
    }

    @Test
    fun aFingerprintSurvivesTheRoundTripThroughTheInvite() {
        val fp = known("sodium" to "0.5.8", "lithium" to "0.12.1") as Fingerprint.Known
        val invite = CoopInvite(
            room = "ROOM-1234",
            minecraft = "1.20.1",
            loader = "fabric",
            loaderVersion = "0.15.0",
            mods = CoopMods.countParam(fp),
            modHash = CoopMods.hashParam(fp)
        )
        val parsed = CoopInvite.parse(invite.toUri())!!
        assertTrue(parsed.hasModFingerprint)
        assertEquals(fp, CoopMods.parse(parsed.mods, parsed.modHash))
    }

    @Test
    fun theInviteCarriesNothingButTheCountAndTheFingerprint() {
        val fp = known("sodium" to "0.5.8", "some_mod_with_a_long_name" to "1.0.0") as Fingerprint.Known
        val uri = CoopInvite(
            room = "ROOM",
            minecraft = "1.20.1",
            loader = "fabric",
            mods = CoopMods.countParam(fp),
            modHash = CoopMods.hashParam(fp)
        ).toUri()
        // 不出现文件名、路径、模组名
        assertFalse(uri.contains(".jar"))
        val query = uri.substringAfter("?", "")
        assertFalse("query carries a path: $query", query.contains("/"))
        assertFalse(uri.contains("sodium"))
        assertFalse(uri.contains("some_mod_with_a_long_name"))
        assertTrue(uri.contains("mods=2"))
        assertTrue(uri.contains("mh=" + fp.hash))
    }

    @Test
    fun theDefaultOffRouteSendsNeitherField() {
        val uri = CoopInvite(
            room = "ROOM",
            minecraft = "1.20.1",
            loader = "fabric",
            mods = "",
            modHash = ""
        ).toUri()
        assertFalse(uri.contains("mods="))
        assertFalse(uri.contains("mh="))
        assertFalse(CoopInvite.parse(uri)!!.hasModFingerprint)
    }

    @Test
    fun aFullInviteStaysSmall() {
        val fp = known("sodium" to "0.5.8") as Fingerprint.Known
        val uri = CoopInvite(
            room = "A".repeat(CoopInvite.MAX_ROOM_LENGTH),
            hostName = "H".repeat(64),
            minecraft = "1.20.1",
            loader = "neoforge",
            loaderVersion = "21.1.80",
            mods = CoopMods.countParam(fp),
            modHash = CoopMods.hashParam(fp)
        ).toUri()
        assertTrue("invite is ${uri.length} chars", uri.length < 512)
    }

    @Test
    fun aJunkFingerprintInAnInviteIsDroppedInsteadOfFailingTheJoin() {
        val invite = CoopInvite.parse(
            "sindbad://coop?v=1&room=ROOM&port=25565&name=Host&mods=999999&mh=zzzzzzzzzzzz"
        )!!
        assertFalse(invite.hasModFingerprint)
        assertTrue(invite.isValid)
        assertEquals("", invite.mods)
        assertEquals("", invite.modHash)
    }

    @Test
    fun compatibilityReportsModsAsDifferentWithoutClaimingToKnowWhich() {
        val fp = known("sodium" to "0.5.8") as Fingerprint.Known
        val other = known("sodium" to "0.5.9") as Fingerprint.Known
        val invite = CoopInvite(
            room = "ROOM",
            minecraft = "1.20.1",
            loader = "fabric",
            loaderVersion = "0.15.0",
            mods = CoopMods.countParam(fp),
            modHash = CoopMods.hashParam(fp)
        )
        val report = CoopCompatibility.check(
            invite,
            CoopCompatibility.Local("1.20.1", "fabric", "0.15.0"),
            other
        )
        assertEquals(Comparison.DIFFERENT, report.mods)
        // 模组不一致只提醒，不当成进不去
        assertEquals(CoopCompatibility.Level.OK, report.level)
        assertFalse(report.notCompared.contains("mods"))
    }

    @Test
    fun compatibilityLeavesModsUnknownWhenTheInviteHasNoFingerprint() {
        val invite = CoopInvite(room = "ROOM", minecraft = "1.20.1", loader = "fabric", loaderVersion = "0.15.0")
        val report = CoopCompatibility.check(
            invite,
            CoopCompatibility.Local("1.20.1", "fabric", "0.15.0"),
            known("sodium" to "0.5.8")
        )
        assertEquals(Comparison.UNKNOWN, report.mods)
        assertTrue(report.notCompared.contains("mods"))
        assertEquals(CoopCompatibility.Level.OK, report.level)
    }

    @Test
    fun compatibilitySaysSameWhenBothSidesMatch() {
        val fp = known("sodium" to "0.5.8") as Fingerprint.Known
        val invite = CoopInvite(
            room = "ROOM",
            mods = CoopMods.countParam(fp),
            modHash = CoopMods.hashParam(fp)
        )
        val report = CoopCompatibility.check(invite, null, fp)
        assertEquals(Comparison.SAME, report.mods)
        assertFalse(report.notCompared.contains("mods"))
    }
}
