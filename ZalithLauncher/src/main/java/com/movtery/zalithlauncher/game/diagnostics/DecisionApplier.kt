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
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File

private const val TAG = "DecisionApplier"

/**
 * 决策层动手的那一半。
 *
 * 每一条改动都先写进 [DecisionStore] 再返回，所以“改了什么、改之前是什么”永远有据可查，
 * 撤销就是把那个旧值写回去。四种改动各自的写回方式不一样，都收在这里，
 * 别的地方不要再自己改设置，否则撤销就对不上了。
 *
 * 现在还没有任何地方自动调用它：它要接在启动之前，那一步单独做。
 */
object DecisionApplier {

    /**
     * 按一条建议改一个设置，并把这件事记下来。
     * @return 记下来的那条决定；什么都没改成就返回 null
     */
    fun apply(
        context: Context,
        version: Version,
        suggestion: DecisionEvaluator.Suggestion
    ): Decision? {
        val versionName = version.getVersionName()
        val config = version.getVersionConfig()

        val applied: Pair<String, String>? = when (suggestion) {
            is DecisionEvaluator.Suggestion.RaiseMemory -> {
                val from = config.ramAllocation
                config.ramAllocation = suggestion.proposedMb
                if (!saveConfig(version)) return null
                from.toString() to suggestion.proposedMb.toString()
            }

            is DecisionEvaluator.Suggestion.LowerResolution -> {
                val from = config.resolutionRatio
                config.resolutionRatio = suggestion.proposedPercent
                if (!saveConfig(version)) return null
                from.toString() to suggestion.proposedPercent.toString()
            }

            is DecisionEvaluator.Suggestion.DisableMod -> {
                val jar = File(File(version.getGameDir(), "mods"), suggestion.jarName)
                val target = ModCrashAnalyzer.disableAndGetTarget(jar) ?: return null
                jar.name to target.name
            }

            is DecisionEvaluator.Suggestion.LowEnd -> {
                val result = runCatching { GameVideoOptions.applyLowEnd(context, version) }
                    .onFailure { Logger.error(TAG, "Could not apply the low-end profile", it) }
                    .getOrNull() ?: return null
                //低配的撤销靠 options.txt 的备份，不靠一个数字
                "" to result.changedKeys.toString()
            }
        }

        return DecisionStore.applied(
            context,
            Decision(
                key = suggestion.key,
                versionName = versionName,
                kind = suggestion.kind,
                subject = suggestion.subject,
                numbers = suggestion.numbers,
                fromValue = applied.first,
                toValue = applied.second
            )
        )
    }

    /**
     * 撤销一条已经做过的改动：把旧值写回去，并且把这条记录变成“不再提”，
     * 也就是把这个设置标记成用户自己的，决策层以后不会再碰它。
     * @return 是否真的撤销了
     */
    fun undo(context: Context, version: Version, decision: Decision): Boolean {
        val done = when (decision.kind) {
            DecisionEvaluator.KIND_RAISE_MEMORY -> {
                val config = version.getVersionConfig()
                config.ramAllocation = decision.fromValue.toIntOrNull() ?: -1
                saveConfig(version)
            }

            DecisionEvaluator.KIND_LOWER_RESOLUTION -> {
                val config = version.getVersionConfig()
                config.resolutionRatio = decision.fromValue.toIntOrNull() ?: 0
                saveConfig(version)
            }

            DecisionEvaluator.KIND_DISABLE_MOD -> {
                val mods = File(version.getGameDir(), "mods")
                val disabled = File(mods, decision.toValue)
                val original = File(mods, decision.fromValue)
                runCatching { disabled.isFile && disabled.renameTo(original) }
                    .getOrDefault(false)
            }

            DecisionEvaluator.KIND_LOW_END -> GameVideoOptions.restore(version)

            else -> false
        }

        if (done) {
            DecisionStore.undo(context, decision.key, version.getVersionName())
        }
        return done
    }

    private fun saveConfig(version: Version): Boolean = runCatching {
        version.getVersionConfig().saveWithThrowable()
        true
    }.onFailure {
        Logger.error(TAG, "Could not save the version configuration", it)
    }.getOrDefault(false)
}
