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

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.notification.NotificationChannelData
import com.movtery.zalithlauncher.notification.NotificationManager
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "DecisionNotification"

/** 提醒的 id：同一个版本反复提醒没有意义，一个版本只响一次 */
private const val NOTIFICATION_ID_DECISION = 1005

/**
 * 决策层第一次为某个版本动手时的提醒。
 *
 * 只响第一次：之后同一个版本的改动照样记录，但不再打扰。
 * 通知权限被拒绝时直接跳过，不报错也不挡启动——权限是权限，改动照样记下来了。
 */
object DecisionNotification {

    fun notifyFirstChange(context: Context, version: Version, decision: Decision) {
        val versionName = version.getVersionName()
        val applied = DecisionStore.forVersion(context, versionName)
            .count { it.state == Decision.State.APPLIED }
        //只有第一次动手才提醒
        if (applied != 1) return

        if (!NotificationManager.checkNotificationEnabled(context)) {
            Logger.info(TAG, "No notification permission; the change is recorded anyway")
            return
        }

        runCatching {
            val data = NotificationChannelData.DECISION_CHANNEL
            val undo = Intent(context, DecisionUndoReceiver::class.java).apply {
                putExtra(DecisionUndoReceiver.EXTRA_VERSION, versionName)
                putExtra(DecisionUndoReceiver.EXTRA_KEY, decision.key)
            }
            val undoIntent = PendingIntent.getBroadcast(
                context,
                decision.key.hashCode(),
                undo,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, data.channelId)
                .setContentTitle(context.getString(R.string.decision_notification_title))
                .setContentText(
                    context.getString(R.string.decision_notification_text, versionName)
                )
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true)
                .setSmallIcon(R.mipmap.ic_launcher)
                .addAction(
                    0,
                    context.getString(R.string.decision_notification_undo),
                    undoIntent
                )
                .build()

            androidx.core.app.NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_ID_DECISION, notification)
        }.onFailure {
            Logger.warning(TAG, "Could not post the change notification", it)
        }
    }
}
