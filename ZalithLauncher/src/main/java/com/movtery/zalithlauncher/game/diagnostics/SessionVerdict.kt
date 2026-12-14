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

/**
 * 一局采样算不算慢、算不算数，这两条判断单独拿出来，好在测试里盯住。
 *
 * 充电和发烫的那几局要排除，是因为那种慢是环境造成的：
 * 把它算成证据，决策层就会为了一次边充边玩的卡顿去改设置。
 */
object SessionVerdict {

    /** 采样太少的一局不算数，刚进游戏那几秒没有参考价值 */
    const val MIN_SAMPLES = 5

    /** 平均帧低于它，或者两成以上的时间在 20 帧以下，这一局就算慢 */
    const val SLOW_FPS_AVG = 25
    const val SLOW_FPS = 20

    fun isSlow(samples: Int, fpsAvg: Int, slowSeconds: Int): Boolean =
        samples >= MIN_SAMPLES && (fpsAvg < SLOW_FPS_AVG || slowSeconds * 5 > samples)

    /**
     * 超过一半的时间在充电或者发烫，这一局就不算证据。
     */
    fun isExcluded(samples: Int, chargingSamples: Int, hotSamples: Int): Boolean {
        if (samples <= 0) return false
        val half = samples / 2
        return chargingSamples > half || hotSamples > half
    }
}
