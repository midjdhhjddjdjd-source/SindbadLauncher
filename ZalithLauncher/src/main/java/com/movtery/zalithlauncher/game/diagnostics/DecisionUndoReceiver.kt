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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "DecisionUndo"

/**
 * 通知上那个撤销按钮。
 *
 * 按下之后找到那个版本、把旧值写回去、把记录变成“不再提”，
 * 也就是把这个设置交还给用户。找不到版本（进程刚起来、版本列表还没载入）时
 * 什么都不做，只留一条日志，不会崩。
 */
class DecisionUndoReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val versionName = intent.getStringExtra(EXTRA_VERSION) ?: return
        val key = intent.getStringExtra(EXTRA_KEY) ?: return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val version = VersionsManager.versions.value
                    .firstOrNull { it.getVersionName() == versionName }
                if (version == null) {
                    Logger.warning(TAG, "Version $versionName is not loaded; undo skipped")
                    return@launch
                }
                val decision = DecisionStore.forVersion(context, versionName)
                    .firstOrNull { it.key == key && it.state == Decision.State.APPLIED }
                if (decision == null) {
                    Logger.warning(TAG, "No applied change $key on $versionName")
                    return@launch
                }
                val undone = DecisionApplier.undo(context, version, decision)
                Logger.info(TAG, "Undo of $key on $versionName: $undone")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_VERSION = "version"
        const val EXTRA_KEY = "key"
    }
}
