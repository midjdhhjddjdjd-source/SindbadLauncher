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

package com.movtery.zalithlauncher.game.renderer

import android.content.Context
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.renderer.renderers.NGGL4ESRenderer
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "RendererAutoFallback"

/** 启动器自己挑的渲染器，用户没动过 */
private const val AUTO_PICKED_KEY = "rendererAutoPicked"

/** 待展示的回退说明 */
private const val FALLBACK_NOTICE_KEY = "rendererFallbackNotice"

/** 判定"没起画面"的时间上限（毫秒），超过这个时间的崩溃不算渲染器的问题 */
private const val EARLY_FAILURE_LIMIT_MS = 90_000L

/**
 * 自动挑的渲染器起不了画面时，自己退回 Krypton Wrapper。
 *
 * 只对启动器自己挑的那个渲染器生效：用户自己选的渲染器无论怎么崩都不动。
 * 判断信号很粗：非正常退出，而且从按下启动到退出不到 [EARLY_FAILURE_LIMIT_MS]。
 * 回退后在下一次打开启动器时说一句，用户随时可以再换回去。
 */
object RendererAutoFallback {
    /**
     * 记下这次是启动器自己挑的渲染器
     */
    fun rememberAutoPick(uniqueIdentifier: String) {
        launcherMMKV().putString(AUTO_PICKED_KEY, uniqueIdentifier)
    }

    /**
     * 用户自己选过渲染器了，之前自动挑的标记作废
     */
    fun forgetAutoPick() {
        runCatching { launcherMMKV().removeValueForKey(AUTO_PICKED_KEY) }
    }

    /**
     * 当前在用的渲染器是不是启动器自己挑的那个
     */
    fun isAutoPicked(uniqueIdentifier: String): Boolean {
        val autoPicked = launcherMMKV().getString(AUTO_PICKED_KEY, null) ?: return false
        return autoPicked == uniqueIdentifier &&
                RendererSettings.renderer.getValue() == uniqueIdentifier
    }

    /**
     * 游戏进程异常退出时调用。
     * @param uniqueIdentifier 这次实际使用的渲染器
     * @param elapsedMs 从启动到退出的耗时
     * @return 是否真的回退了
     */
    fun onLaunchFailed(uniqueIdentifier: String, elapsedMs: Long): Boolean {
        if (elapsedMs > EARLY_FAILURE_LIMIT_MS) return false
        if (!isAutoPicked(uniqueIdentifier)) return false

        val failedName = Renderers.getRenderers()
            .find { it.getUniqueIdentifier() == uniqueIdentifier }
            ?.getRendererName()
            ?: uniqueIdentifier
        val fallbackId = NGGL4ESRenderer.getUniqueIdentifier()
        if (uniqueIdentifier == fallbackId) {
            //挑的就是 Krypton，没有更保守的选择了
            return false
        }

        RendererSettings.renderer.save(fallbackId)
        val mmkv = launcherMMKV()
        mmkv.removeValueForKey(AUTO_PICKED_KEY)
        mmkv.putString(FALLBACK_NOTICE_KEY, failedName)
        Logger.warning(
            TAG,
            "Renderer $failedName exited after ${elapsedMs}ms without a game window, falling back to Krypton Wrapper"
        )
        return true
    }

    /**
     * 取出并清掉待展示的回退说明，没有就返回 null
     */
    fun consumeNotice(context: Context): String? {
        val mmkv = launcherMMKV()
        val failedName = mmkv.getString(FALLBACK_NOTICE_KEY, null) ?: return null
        mmkv.removeValueForKey(FALLBACK_NOTICE_KEY)
        return context.getString(R.string.renderer_fallback_notice, failedName)
    }
}
