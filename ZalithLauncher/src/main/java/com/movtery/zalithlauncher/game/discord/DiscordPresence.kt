/*
 * Zalith Launcher 2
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

package com.movtery.zalithlauncher.game.discord

import android.content.Context
import com.movtery.zalithlauncher.setting.MiscSettings
import com.movtery.zalithlauncher.utils.logging.Logger
import night.milkyway.antisocialcord.DiscordRpcClient
import night.milkyway.antisocialcord.model.Activity
import night.milkyway.antisocialcord.model.ActivityTimestamps
import night.milkyway.antisocialcord.model.ActivityType

private const val TAG = "DiscordPresence"

/**
 * Discord 应用 ID。
 *
 * 这不是密钥，只是 Discord 开发者门户里一个应用的数字 ID，用来告诉 Discord
 * 这条状态属于哪个应用。填 0 表示还没配置，此时整个功能对用户不可见。
 */
private const val APPLICATION_ID = 0L

/**
 * 把正在玩的版本显示到 Discord 状态上。
 *
 * 走的是手机上的 Discord 应用：用 antisocialcord（MIT）通过和 Discord 官方 Social SDK
 * 相同的 binder 通道跟已安装的 Discord 客户端通信，**不需要账号令牌**，也不会登录用户的
 * Discord 账号。代价是这条通道是别人从官方 SDK 逆出来的，Discord 哪天改了协议它就可能失效，
 * 所以默认关闭，设置里也写清楚了这一点。
 *
 * 用账号令牌直接连网关的做法（KizzyRPC 那一类）违反 Discord 条款，会危及用户账号，这里不做。
 */
object DiscordPresence {

    private var client: DiscordRpcClient? = null
    private var connected = false

    /** 是否已经配置了应用 ID */
    val isConfigured: Boolean get() = APPLICATION_ID != 0L

    /**
     * 手机上有没有能对接的 Discord 客户端
     */
    fun isDiscordInstalled(context: Context): Boolean {
        return runCatching {
            val probe = client ?: DiscordRpcClient(context.applicationContext).also { client = it }
            probe.isDiscordInstalled()
        }.onFailure {
            Logger.warning(TAG, "Could not check whether Discord is installed", it)
        }.getOrDefault(false)
    }

    /**
     * 开始显示状态
     * @param details 第一行，通常是版本名
     * @param state 第二行，通常是加载器或账号名
     */
    fun start(context: Context, details: String, state: String?) {
        if (!isConfigured) return
        if (!MiscSettings.discordPresence.getValue()) return

        runCatching {
            val rpc = client ?: DiscordRpcClient(context.applicationContext).also { client = it }
            if (!rpc.isDiscordInstalled()) {
                Logger.info(TAG, "Discord is not installed, presence stays off")
                return
            }
            if (!connected) {
                rpc.connect(APPLICATION_ID)
                connected = true
            }
            rpc.setActivity(
                Activity(
                    applicationId = APPLICATION_ID,
                    name = "Sindbad Launcher",
                    details = details,
                    state = state,
                    activityType = ActivityType.PLAYING,
                    timestamps = ActivityTimestamps(start = System.currentTimeMillis())
                )
            ) { result ->
                result.exceptionOrNull()?.let {
                    Logger.warning(TAG, "Discord rejected the activity update", it)
                }
            }
        }.onFailure {
            Logger.warning(TAG, "Could not publish the Discord presence", it)
        }
    }

    /**
     * 游戏结束或界面销毁时清掉状态
     */
    fun stop() {
        val rpc = client ?: return
        runCatching {
            rpc.clearActivity()
            if (connected) rpc.disconnect()
        }.onFailure {
            Logger.warning(TAG, "Could not clear the Discord presence", it)
        }
        connected = false
    }
}
