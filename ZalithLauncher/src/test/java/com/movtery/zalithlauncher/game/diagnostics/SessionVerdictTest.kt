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
 * 什么时候一局算慢，什么时候一局不算证据。
 */
class SessionVerdictTest {

    @Test
    fun aLowAverageIsSlow() {
        assertTrue(SessionVerdict.isSlow(samples = 300, fpsAvg = 18, slowSeconds = 40))
    }

    @Test
    fun aGoodAverageWithALongSlowTailIsSlow() {
        //平均 30 帧看起来还行，但三百秒里有八十秒在 20 帧以下
        assertTrue(SessionVerdict.isSlow(samples = 300, fpsAvg = 30, slowSeconds = 80))
    }

    @Test
    fun aShortBlipIsNotSlow() {
        assertFalse(SessionVerdict.isSlow(samples = 300, fpsAvg = 58, slowSeconds = 6))
    }

    @Test
    fun aSessionWithAlmostNoSamplesIsNotSlow() {
        assertFalse(SessionVerdict.isSlow(samples = 2, fpsAvg = 5, slowSeconds = 2))
    }

    @Test
    fun aChargingSessionIsExcluded() {
        assertTrue(SessionVerdict.isExcluded(samples = 300, chargingSamples = 200, hotSamples = 0))
    }

    @Test
    fun aHotSessionIsExcluded() {
        assertTrue(SessionVerdict.isExcluded(samples = 300, chargingSamples = 0, hotSamples = 180))
    }

    @Test
    fun aShortChargingStretchIsNotExcluded() {
        //充了一会儿电，但大部分时间是电池在跑：这一局还算数
        assertFalse(SessionVerdict.isExcluded(samples = 300, chargingSamples = 60, hotSamples = 0))
    }

    @Test
    fun aNormalSessionIsNotExcluded() {
        assertFalse(SessionVerdict.isExcluded(samples = 300, chargingSamples = 0, hotSamples = 0))
    }
}
