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
 * 什么算证据，写死成规则，让测试能盯着它。
 *
 * 这一段之所以单独拿出来，是因为“日志里出现过这个 jar 的名字”这种证据太弱了：
 * 一个模组可能只是被加载了，就被当成崩溃的原因停掉。所以三种形式算数，
 * 其余一律不算，而边界就在这里，不在实现里。
 */
object CrashEvidence {

    /** 三种算数的形式，加上唯一不算的那一种 */
    enum class Strength {
        /** 崩溃报告点名：Suspected Mods 里有它，或者 mixin 配置名对上了它 */
        REPORT_NAMED,

        /** 崩的那个类在这个 jar 里面 */
        CLASS_IN_JAR,

        /** 加载器自己写的 from mod <id> */
        LOADER_NAMED,

        /** 只是名字在某行错误日志里出现过：不算证据 */
        MENTIONED
    }

    /**
     * 这个强度够不够停掉一个模组
     */
    fun qualifies(strength: Strength): Boolean = strength != Strength.MENTIONED

    /**
     * 系统侧的佐证：这一局的日志结尾是平台自己下的手，而不是游戏自己报的错。
     *
     * 内存不够被杀、被信号打死、被系统判为无响应，这些都不是模组写错了代码，
     * 但它们能说明“这一局是真的没跑起来”，配合一个点名的模组才够动手。
     */
    fun systemKilled(logTail: List<String>): Boolean =
        logTail.any { line -> KILL_MARKERS.any { it.containsMatchIn(line) } }

    private val KILL_MARKERS = listOf(
        Regex("lowmemorykiller", RegexOption.IGNORE_CASE),
        Regex("\\blmkd\\b", RegexOption.IGNORE_CASE),
        Regex("killed process", RegexOption.IGNORE_CASE),
        Regex("has died", RegexOption.IGNORE_CASE),
        Regex("outofmemoryerror", RegexOption.IGNORE_CASE),
        Regex("out of memory", RegexOption.IGNORE_CASE),
        Regex("fatal signal", RegexOption.IGNORE_CASE),
        Regex("\\bSIGKILL\\b"),
        Regex("\\bSIGSEGV\\b"),
        Regex("ANR in", RegexOption.IGNORE_CASE),
        Regex("force.?stopping", RegexOption.IGNORE_CASE)
    )
}
