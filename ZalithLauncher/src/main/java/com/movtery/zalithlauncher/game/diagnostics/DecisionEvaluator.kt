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

import android.content.Context
import com.movtery.zalithlauncher.game.options.GameVideoOptions
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.mod.check.ModCrashAnalyzer
import java.io.File

/**
 * 决策层的只读一半。
 *
 * 它读这个版本的启动记录和采样汇总，最多给出一条建议，**什么都不改**。
 * 规则写在 docs/4.0-decision-layer.md 里，这里只实现能被证据支持的那几条：
 *
 * - 两局崩溃点到同一个模组，或者一局崩溃点名了模组、而那一局又是被系统杀掉的：
 *   建议把这个模组停掉。
 * - 连续三局都慢，而且是撞到了自己的内存上限：建议把内存加一档。
 * - 连续三局都慢，但不是内存的问题：先建议把分辨率降一档，降到底了才建议套低配方案。
 *
 * 只碰这个版本自己的东西。用户亲手设过的值不动，充电和发烫的那几局不算证据。
 * 什么都不做的时候，它把理由记下来，让界面上有一句话可说，而不是一片空白。
 */
object DecisionEvaluator {

    const val KIND_DISABLE_MOD = "disable_mod"
    const val KIND_RAISE_MEMORY = "raise_memory"
    const val KIND_LOWER_RESOLUTION = "lower_resolution"
    const val KIND_LOW_END = "low_end"

    /** 连续几局都慢才算数 */
    private const val SLOW_LAUNCHES = 3
    /** 内存可调范围，和文档里写的默认带一致 */
    private const val MEMORY_BAND_MIN_MB = 1024
    private const val MEMORY_BAND_MAX_MB = 4096
    private const val MEMORY_STEP_MB = 512
    /** 系统可用内存低于这个值，说明整机在挨饿，加内存没用 */
    private const val STARVED_SYSTEM_MB = 400
    /** 本进程峰值到分配量的这个比例，才算撞到自己的上限 */
    private const val PEAK_RATIO = 0.9
    /** 分辨率一档降多少，以及降到多少就不再降 */
    private const val RESOLUTION_STEP = 10
    private const val RESOLUTION_FLOOR = 50

    /**
     * 一条建议。只描述，不执行。
     */
    sealed interface Suggestion {
        /** 稳定的标识，用来记住这条建议已经被按掉过 */
        val key: String
        /** 种类，界面用它挑句子 */
        val kind: String
        /** 支撑这条建议的启动记录 */
        val recordIds: List<String>
        /** 句子里的数字，顺序和界面上的占位符一致 */
        val numbers: List<Int>
        /** 被点名的对象，没有就是空 */
        val subject: String

        data class DisableMod(
            val modTitle: String,
            val jarName: String,
            override val recordIds: List<String>
        ) : Suggestion {
            override val key: String get() = "$KIND_DISABLE_MOD:$jarName"
            override val kind: String get() = KIND_DISABLE_MOD
            override val numbers: List<Int> get() = emptyList()
            override val subject: String get() = modTitle
        }

        data class RaiseMemory(
            val currentMb: Int,
            val proposedMb: Int,
            val fpsAvg: Int,
            val launches: Int,
            override val recordIds: List<String>
        ) : Suggestion {
            override val key: String get() = KIND_RAISE_MEMORY
            override val kind: String get() = KIND_RAISE_MEMORY
            override val numbers: List<Int> get() = listOf(currentMb, proposedMb, launches, fpsAvg)
            override val subject: String get() = currentMb.toString()
        }

        data class LowerResolution(
            val currentPercent: Int,
            val proposedPercent: Int,
            val fpsAvg: Int,
            val launches: Int,
            override val recordIds: List<String>
        ) : Suggestion {
            override val key: String get() = KIND_LOWER_RESOLUTION
            override val kind: String get() = KIND_LOWER_RESOLUTION
            override val numbers: List<Int>
                get() = listOf(currentPercent, proposedPercent, launches, fpsAvg)
            override val subject: String get() = currentPercent.toString()
        }

        data class LowEnd(
            val fpsAvg: Int,
            val worstFps: Int,
            val launches: Int,
            override val recordIds: List<String>
        ) : Suggestion {
            override val key: String get() = KIND_LOW_END
            override val kind: String get() = KIND_LOW_END
            override val numbers: List<Int> get() = listOf(launches, fpsAvg, worstFps)
            override val subject: String get() = ""
        }
    }

    /**
     * 一次评估的结论：要么动手，要么沉默，沉默必须带理由。
     */
    private sealed interface Outcome {
        data class Act(val suggestion: Suggestion) : Outcome
        data class Silent(val reason: Decision.Reason) : Outcome
        /** 这条建议已经按掉过，或者已经做过，没什么可说的 */
        data object Nothing : Outcome
    }

    /**
     * 读记录，给建议。没有把握就返回 null，并把理由记下来。
     */
    fun evaluate(context: Context, version: Version): Suggestion? {
        val versionName = version.getVersionName()
        val records = LaunchRecord.all(context).filter { it.versionName == versionName }
        val handled = DecisionStore.handledKeys(context, versionName)

        val crash = crashOutcome(version, records, handled)
        val slow = slowOutcome(version, records, handled)

        //能动手就动手；两边都不动手时，崩溃那边的话更值得记下来
        val outcome = when {
            crash is Outcome.Act -> crash
            slow is Outcome.Act -> slow
            crash is Outcome.Silent -> crash
            slow is Outcome.Silent -> slow
            else -> Outcome.Silent(Decision.Reason.TOO_FEW_LAUNCHES)
        }

        return when (outcome) {
            is Outcome.Act -> outcome.suggestion
            is Outcome.Silent -> {
                DecisionStore.decline(context, versionName, outcome.reason)
                null
            }
            Outcome.Nothing -> null
        }
    }

    /**
     * 崩溃那一半的规则。
     *
     * 一局崩溃不够：要么两局点到同一个模组，要么一局点名加上系统侧的佐证。
     * 只有名字在错误日志里出现过，永远不够。
     */
    private fun crashOutcome(
        version: Version,
        records: List<LaunchRecord.Record>,
        handled: Set<String>
    ): Outcome {
        val crashes = records.filter { it.recoveredFromCrash }
        if (crashes.isEmpty()) return Outcome.Nothing

        val named = crashes.mapNotNull { crash ->
            namedSuspect(version, crash)?.let { crash to it }
        }
        if (named.isEmpty()) return Outcome.Silent(Decision.Reason.NO_NAMED_SUSPECT)

        //两局崩溃点到同一个模组：够了
        val repeated = named.groupBy { it.second.jar.name }
            .entries
            .firstOrNull { it.value.size >= 2 }
        if (repeated != null) {
            val suspect = repeated.value.first().second
            val suggestion = Suggestion.DisableMod(
                modTitle = suspect.title,
                jarName = suspect.jar.name,
                recordIds = repeated.value.map { it.first.id }
            )
            return if (suggestion.key in handled) Outcome.Nothing else Outcome.Act(suggestion)
        }

        //只有一局：得看系统有没有在日志结尾把它杀掉
        val corroborated = named.firstOrNull { CrashEvidence.systemKilled(it.first.logTail) }
        if (corroborated != null) {
            val suspect = corroborated.second
            val suggestion = Suggestion.DisableMod(
                modTitle = suspect.title,
                jarName = suspect.jar.name,
                recordIds = listOf(corroborated.first.id)
            )
            return if (suggestion.key in handled) Outcome.Nothing else Outcome.Act(suggestion)
        }

        return Outcome.Silent(Decision.Reason.ONE_CRASH_NO_CORROBORATION)
    }

    /**
     * 这一局崩溃里点名的模组，只收够格的证据。
     */
    private fun namedSuspect(
        version: Version,
        crash: LaunchRecord.Record
    ): ModCrashAnalyzer.Suspect? {
        val report = runCatching {
            ModCrashAnalyzer.analyze(version.getGameDir(), File(crash.logPath))
        }.getOrNull() ?: return null

        return report.suspects.firstOrNull {
            CrashEvidence.qualifies(strengthOf(it.evidence))
        }
    }

    private fun strengthOf(evidence: ModCrashAnalyzer.Evidence): CrashEvidence.Strength =
        when (evidence) {
            ModCrashAnalyzer.Evidence.NAMED -> CrashEvidence.Strength.REPORT_NAMED
            ModCrashAnalyzer.Evidence.CLASS -> CrashEvidence.Strength.CLASS_IN_JAR
            ModCrashAnalyzer.Evidence.FILE -> CrashEvidence.Strength.MENTIONED
        }

    /**
     * 连续三局都慢，而且慢得是同一个原因。
     */
    private fun slowOutcome(
        version: Version,
        records: List<LaunchRecord.Record>,
        handled: Set<String>
    ): Outcome {
        val finished = records.filter { !it.recoveredFromCrash && it.session != null }
        //充电和发烫的局不算证据：那种慢是环境造成的，不是设置太高
        val usable = finished.filter { !isExcluded(it.session!!) }

        if (usable.size < SLOW_LAUNCHES) {
            val reason = if (finished.size >= SLOW_LAUNCHES) {
                Decision.Reason.CHARGING_OR_HOT
            } else {
                Decision.Reason.TOO_FEW_LAUNCHES
            }
            return Outcome.Silent(reason)
        }

        val recent = usable.take(SLOW_LAUNCHES)
        val summaries = recent.mapNotNull { it.session }
        if (summaries.any { !isSlow(it) }) return Outcome.Silent(Decision.Reason.MIXED_CAUSES)

        val recordIds = recent.map { it.id }
        val launches = recent.size
        val fpsAvg = summaries.map { it.fpsAvg }.average().toInt()
        val worstFps = summaries.minOf { it.fpsP5 }

        val allocationMb = version.getRamAllocation()
        val starved = summaries.count { isStarved(it) } >= 2
        val memoryChosenByHand = version.getVersionConfig().ramAllocation >= 256

        //撞到自己的内存上限，而且整机还有余量：加一档内存
        if (!starved && !memoryChosenByHand &&
            allocationMb >= MEMORY_BAND_MIN_MB &&
            allocationMb + MEMORY_STEP_MB <= MEMORY_BAND_MAX_MB
        ) {
            val atCeiling = summaries.count {
                it.peakAppMemoryMb >= allocationMb * PEAK_RATIO
            }
            if (atCeiling >= 2) {
                val suggestion = Suggestion.RaiseMemory(
                    currentMb = allocationMb,
                    proposedMb = allocationMb + MEMORY_STEP_MB,
                    fpsAvg = fpsAvg,
                    launches = launches,
                    recordIds = recordIds
                )
                if (suggestion.key !in handled) return Outcome.Act(suggestion)
            }
        }

        //不是内存的问题，那就是画质压得太高：
        //先只降这个版本自己的分辨率一档，比整套低配轻得多
        val ratioChosenByHand = version.getVersionConfig().resolutionRatio > 0
        val currentRatio = version.getResolutionRatio()
        val canLower = !ratioChosenByHand && currentRatio - RESOLUTION_STEP >= RESOLUTION_FLOOR
        if (canLower) {
            val suggestion = Suggestion.LowerResolution(
                currentPercent = currentRatio,
                proposedPercent = currentRatio - RESOLUTION_STEP,
                fpsAvg = fpsAvg,
                launches = launches,
                recordIds = recordIds
            )
            if (suggestion.key !in handled) return Outcome.Act(suggestion)
        }

        //分辨率已经到底了：套低配方案
        if (!GameVideoOptions.hasBackup(version)) {
            val suggestion = Suggestion.LowEnd(
                fpsAvg = fpsAvg,
                worstFps = worstFps,
                launches = launches,
                recordIds = recordIds
            )
            if (suggestion.key !in handled) return Outcome.Act(suggestion)
        }

        //能做的都做过了，或者这些设置本来就是用户自己的
        val reason = if (memoryChosenByHand || ratioChosenByHand) {
            Decision.Reason.OWNED_BY_PERSON
        } else {
            Decision.Reason.ALREADY_AT_THE_FLOOR
        }
        return Outcome.Silent(reason)
    }

    private fun isSlow(summary: LaunchRecord.Session): Boolean =
        SessionVerdict.isSlow(summary.samples, summary.fpsAvg, summary.slowSeconds)

    private fun isStarved(summary: LaunchRecord.Session): Boolean =
        summary.lowMemoryEvents > 0 ||
            summary.minSystemAvailableMb in 1..STARVED_SYSTEM_MB

    /**
     * 这一局是不是在充电或者发烫，超过一半时间就算。
     */
    private fun isExcluded(summary: LaunchRecord.Session): Boolean =
        SessionVerdict.isExcluded(summary.samples, summary.chargingSamples, summary.hotSamples)
}
