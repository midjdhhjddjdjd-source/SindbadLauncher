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
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.setting.MiscSettings
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "DecisionLayer"

/**
 * 决策层在启动之前跑的那一次。
 *
 * 三件事，按顺序：看记录、最多改一个设置、第一次动手时提醒一次。
 * 它自己的任何失败都不该影响启动，所以调用方总是把整个包在 runCatching 里。
 *
 * 开关默认关着（[MiscSettings.decisionLayerEnabled]）：采样和启动记录得先在真机上
 * 被看过，确认它们记的是真的，才轮到它动手。关着的时候它连记录都不读。
 */
object DecisionLayer {

    /**
     * 在游戏窗口打开之前看一遍这个版本的记录。
     * @return 这次真的改了什么就返回那条决定，否则 null
     */
    fun beforeLaunch(context: Context, version: Version): Decision? {
        if (!MiscSettings.decisionLayerEnabled.getValue()) return null

        val suggestion = runCatching { DecisionEvaluator.evaluate(context, version) }
            .onFailure { Logger.warning(TAG, "Could not evaluate the launch records", it) }
            .getOrNull() ?: return null

        val decision = runCatching { DecisionApplier.apply(context, version, suggestion) }
            .onFailure { Logger.error(TAG, "Could not apply ${suggestion.kind}", it) }
            .getOrNull() ?: return null

        Logger.info(TAG, "Applied ${decision.kind} to ${decision.versionName}")
        DecisionNotification.notifyFirstChange(context, version, decision)
        return decision
    }
}
