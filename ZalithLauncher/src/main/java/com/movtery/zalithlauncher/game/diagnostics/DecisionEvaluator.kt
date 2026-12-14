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
 * - 有一局崩了，而且崩溃报告点名了某个模组：建议把这个模组停掉。
 * - 连续三局都慢，而且是撞到了自己的内存上限：建议把内存加一档。
 * - 连续三局都慢，但不是内存的问题：建议套用低配方案。
 *
 * 只碰这个版本自己的东西：模组文件、这个版本的内存分配、这个版本的 options.txt。
 * 用户亲手设过的内存（版本配置里写了具体值）和已经套过低配的版本，都不再提。
 * 记录对不上唯一原因时返回 null，界面上什么都不显示。
 */
object DecisionEvaluator {

    const val KIND_DISABLE_MOD = "disable_mod"
    const val KIND_RAISE_MEMORY = "raise_memory"
    const val KIND_LOWER_RESOLUTION = "lower_resolution"
    const val KIND_LOW_END = "low_end"

    /** 连续几局都慢才算数 */
    private const val SLOW_LAUNCHES = 3
    /** 平均帧低于它，或者两成以上的时间在 20 帧以下，这一局就算慢 */
    private const val SLOW_FPS_AVG = 25
    private const val SLOW_FPS = 20
    /** 采样太少的一局不算数，刚进游戏那几秒没有参考价值 */
    private const val MIN_SAMPLES = 5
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
     * 读记录，给建议。没有把握就返回 null。
     */
    fun evaluate(context: Context, version: Version): Suggestion? {
        val versionName = version.getVersionName()
        val records = LaunchRecord.all(context).filter { it.versionName == versionName }
        if (records.isEmpty()) return null
        val handled = DecisionStore.handledKeys(context, versionName)

        crashSuggestion(version, records, handled)?.let { return it }
        return slowSuggestion(version, records, handled)
    }

    /**
     * 一局崩了，而且崩溃报告点名了某个模组。
     * 只有点名级别的证据才算数：日志里出现过 jar 名字还不够。
     */
    private fun crashSuggestion(
        version: Version,
        records: List<LaunchRecord.Record>,
        handled: Set<String>
    ): Suggestion? {
        val crash = records.firstOrNull { it.recoveredFromCrash } ?: return null
        val report = runCatching {
            ModCrashAnalyzer.analyze(version.getGameDir(), File(crash.logPath))
        }.getOrNull() ?: return null

        val suspect = report.suspects.firstOrNull {
            it.evidence == ModCrashAnalyzer.Evidence.NAMED
        } ?: return null

        val suggestion = Suggestion.DisableMod(
            modTitle = suspect.title,
            jarName = suspect.jar.name,
            recordIds = listOf(crash.id)
        )
        return suggestion.takeIf { it.key !in handled }
    }

    /**
     * 连续三局都慢，而且慢得是同一个原因。
     */
    private fun slowSuggestion(
        version: Version,
        records: List<LaunchRecord.Record>,
        handled: Set<String>
    ): Suggestion? {
        val finished = records.filter { !it.recoveredFromCrash && it.session != null }
        if (finished.size < SLOW_LAUNCHES) return null

        val recent = finished.take(SLOW_LAUNCHES)
        val summaries = recent.mapNotNull { it.session }
        if (summaries.size < SLOW_LAUNCHES) return null
        if (summaries.any { !isSlow(it) }) return null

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
                if (suggestion.key !in handled) return suggestion
                return null
            }
        }

        //不是内存的问题，那就是画质压得太高：
        //先只降这个版本自己的分辨率一档，比整套低配轻得多
        val ratioChosenByHand = version.getVersionConfig().resolutionRatio > 0
        val currentRatio = version.getResolutionRatio()
        if (!ratioChosenByHand && currentRatio - RESOLUTION_STEP >= RESOLUTION_FLOOR) {
            val suggestion = Suggestion.LowerResolution(
                currentPercent = currentRatio,
                proposedPercent = currentRatio - RESOLUTION_STEP,
                fpsAvg = fpsAvg,
                launches = launches,
                recordIds = recordIds
            )
            if (suggestion.key !in handled) return suggestion
            return null
        }

        //分辨率已经到底了：套低配方案
        if (GameVideoOptions.hasBackup(version)) return null

        val suggestion = Suggestion.LowEnd(
            fpsAvg = fpsAvg,
            worstFps = worstFps,
            launches = launches,
            recordIds = recordIds
        )
        return suggestion.takeIf { it.key !in handled }
    }

    private fun isSlow(summary: LaunchRecord.Session): Boolean =
        summary.samples >= MIN_SAMPLES && (
            summary.fpsAvg < SLOW_FPS_AVG || summary.slowSeconds * 5 > summary.samples
        )

    private fun isStarved(summary: LaunchRecord.Session): Boolean =
        summary.lowMemoryEvents > 0 ||
            summary.minSystemAvailableMb in 1..STARVED_SYSTEM_MB
}
