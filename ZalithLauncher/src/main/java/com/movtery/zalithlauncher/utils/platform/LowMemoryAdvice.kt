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

import kotlin.math.min

/**
 * 低内存手机上"这个内存分配是不是太高了"的建议。
 *
 * 只给建议，不改任何东西：用户选的分配值原样保留，界面把建议和理由摆出来，由用户决定。
 * （和直接把上限压低、启动时悄悄截断的做法不同：那样用户设置的值会被无声改掉。）
 *
 * 纯逻辑，不依赖 Android，所以能在 JVM 上测；总内存由调用方传进来。
 * 阈值沿用现有的 [getMaxMemoryForSettings] 的分档，只是在 2 GB 到 3 GB 多一道 1536 MB 的建议线。
 */
object LowMemoryAdvice {

    /** 不到这个总内存（MB）算"紧"：安卓自己和启动器要占掉不少 */
    const val TIGHT_BELOW_MB = 3064.0

    /** 紧的手机上建议的堆上限（MB） */
    const val TIGHT_SUGGESTED_MAX_MB = 1536

    /** 给安卓和启动器留的（MB） */
    const val RESERVE_MB = 1024.0

    enum class Level {
        /** 没什么要说的 */
        NONE,

        /** 用户的值高于建议线：只提示，值不变 */
        ABOVE_SUGGESTION
    }

    data class Advice(
        val level: Level,
        /** 建议的上限；没有建议线时为 null */
        val suggestedMaxMb: Int?,
        /** 用户当前的值，原样带回，没被改过 */
        val userMb: Int?
    )

    /**
     * 界面要显示的三个数：保存的值、实际生效的值、建议线。三个分开说，不混在一起。
     *
     * @property savedMb 用户保存的值（原样，没被改）；没设过为 null
     * @property effectiveMb 启动时实际用的值：保存的值不超过这台手机的上限就是它自己，超过就是上限（现有规则，这里只是把它说出来）
     * @property clamped 实际生效的值比保存的值小
     * @property suggestedMaxMb 建议线（只是建议）；没有为 null
     * @property aboveSuggestion 生效的值高于建议线
     */
    data class Notice(
        val savedMb: Int?,
        val effectiveMb: Int?,
        val clamped: Boolean,
        val suggestedMaxMb: Int?,
        val aboveSuggestion: Boolean
    ) {
        /** 有什么值得告诉用户的 */
        val hasSomethingToSay: Boolean get() = clamped || aboveSuggestion
    }

    /**
     * @param maxAllowedMb 现有规则算出来的上限（[getMaxMemoryForSettings] 的结果）；不改它，只用它判断有没有被截
     */
    fun notice(totalRamMb: Double, is32Bit: Boolean, savedMb: Int?, maxAllowedMb: Int): Notice {
        val effective = savedMb?.let { min(it, maxAllowedMb) }
        val clamped = savedMb != null && effective != null && effective < savedMb
        val suggested = advise(totalRamMb, is32Bit, null).suggestedMaxMb
        val above = suggested != null && effective != null && effective > suggested
        return Notice(savedMb, effective, clamped, suggested, above)
    }

    /**
     * @param totalRamMb 安卓报告的总内存
     * @param userAllocationMb 用户自己设的分配值；没设过传 null（用的是默认值，不提示）
     */
    fun advise(totalRamMb: Double, is32Bit: Boolean, userAllocationMb: Int?): Advice {
        val suggested: Int? = when {
            is32Bit || totalRamMb < 2048 -> null // 现有逻辑已经封在 1024，这里不重复
            totalRamMb < TIGHT_BELOW_MB -> min(TIGHT_SUGGESTED_MAX_MB.toDouble(), totalRamMb - RESERVE_MB).toInt()
            else -> null
        }
        val above = suggested != null && userAllocationMb != null && userAllocationMb > suggested
        return Advice(
            level = if (above) Level.ABOVE_SUGGESTION else Level.NONE,
            suggestedMaxMb = suggested,
            userMb = userAllocationMb
        )
    }
}
