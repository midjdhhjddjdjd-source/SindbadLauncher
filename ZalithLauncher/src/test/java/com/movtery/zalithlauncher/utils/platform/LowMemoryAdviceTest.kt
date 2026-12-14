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

package com.movtery.zalithlauncher.utils.platform

import com.movtery.zalithlauncher.utils.platform.LowMemoryAdvice.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LowMemoryAdviceTest {

    @Test
    fun aThreeGigabytePhoneGetsA1536Suggestion() {
        val a = LowMemoryAdvice.advise(2816.0, false, 2000)
        assertEquals(1536, a.suggestedMaxMb)
        assertEquals(Level.ABOVE_SUGGESTION, a.level)
    }

    @Test
    fun theUsersValueIsReturnedUnchanged() {
        val a = LowMemoryAdvice.advise(2816.0, false, 2000)
        assertEquals(2000, a.userMb)
    }

    @Test
    fun aValueAtOrBelowTheSuggestionIsNotFlagged() {
        assertEquals(Level.NONE, LowMemoryAdvice.advise(2816.0, false, 1536).level)
        assertEquals(Level.NONE, LowMemoryAdvice.advise(2816.0, false, 936).level)
    }

    @Test
    fun noUserValueMeansTheDefaultIsInUseAndNothingIsFlagged() {
        val a = LowMemoryAdvice.advise(2816.0, false, null)
        assertEquals(Level.NONE, a.level)
        assertNull(a.userMb)
    }

    @Test
    fun aRoomierPhoneGetsNoSuggestion() {
        val a = LowMemoryAdvice.advise(3072.0, false, 2048)
        assertNull(a.suggestedMaxMb)
        assertEquals(Level.NONE, a.level)
    }

    @Test
    fun thirtyTwoBitAndTinyPhonesAreLeftToTheExistingCap() {
        assertNull(LowMemoryAdvice.advise(2816.0, true, 2000).suggestedMaxMb)
        assertNull(LowMemoryAdvice.advise(1536.0, false, 1400).suggestedMaxMb)
    }

    @Test
    fun theSuggestionNeverLeavesLessThanTheReserve() {
        // 2100 MB 总内存：2100 - 1024 = 1076 < 1536，建议取 1076
        assertEquals(1076, LowMemoryAdvice.advise(2100.0, false, 1500).suggestedMaxMb)
    }

    @Test
    fun aSavedValueAboveThePhonesLimitIsReportedAsClampedAndTheSavedValueIsKept() {
        val n = LowMemoryAdvice.notice(2816.0, false, savedMb = 3000, maxAllowedMb = 2016)
        assertEquals(3000, n.savedMb)
        assertEquals(2016, n.effectiveMb)
        assertEquals(true, n.clamped)
    }

    @Test
    fun aSavedValueWithinTheLimitIsNotClamped() {
        val n = LowMemoryAdvice.notice(2816.0, false, savedMb = 1200, maxAllowedMb = 2016)
        assertEquals(1200, n.effectiveMb)
        assertEquals(false, n.clamped)
        assertEquals(false, n.hasSomethingToSay)
    }

    @Test
    fun theSuggestionAndTheEffectiveValueAreReportedSeparately() {
        val n = LowMemoryAdvice.notice(2816.0, false, savedMb = 2000, maxAllowedMb = 2016)
        assertEquals(2000, n.effectiveMb)
        assertEquals(1536, n.suggestedMaxMb)
        assertEquals(true, n.aboveSuggestion)
        assertEquals(false, n.clamped)
    }

    @Test
    fun theClampAndTheSuggestionCanBothApplyAndNeitherChangesTheSavedValue() {
        val n = LowMemoryAdvice.notice(2816.0, false, savedMb = 3000, maxAllowedMb = 2016)
        assertEquals(true, n.clamped)
        assertEquals(true, n.aboveSuggestion)
        assertEquals(3000, n.savedMb)
    }

    @Test
    fun noSavedValueMeansNothingToSay() {
        val n = LowMemoryAdvice.notice(2816.0, false, savedMb = null, maxAllowedMb = 2016)
        assertNull(n.effectiveMb)
        assertEquals(false, n.hasSomethingToSay)
    }

    @Test
    fun aRoomierPhoneWithinItsLimitHasNothingToSay() {
        assertEquals(false, LowMemoryAdvice.notice(4096.0, false, savedMb = 3000, maxAllowedMb = 3072).hasSomethingToSay)
    }
}
