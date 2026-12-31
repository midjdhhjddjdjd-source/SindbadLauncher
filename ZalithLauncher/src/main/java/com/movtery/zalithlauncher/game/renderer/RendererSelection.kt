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

import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.utils.isBiggerVer
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.setting.launcherMMKV

/**
 * 谁挑的渲染器，以及还有没有能用的。
 *
 * 规则只有一条：渲染器自己声明的版本范围（getMinMCVersion / getMaxMCVersion）说了算。
 * 启动器自己写进去的渲染器不算用户的选择，否则自动选择就会把自己上一次的决定当成用户的，
 * 然后一直停在一个声明不支持当前版本的渲染器上。
 */
object RendererSelection {
    /** 和 GraphicsPolicyLauncher 里同一个键：上一次自动写进去的渲染器 */
    private const val LAST_AUTOMATIC_RENDERER_KEY = "graphicsPolicyLastRenderer"

    /**
     * 这个版本的渲染器是用户亲手钉住的吗。
     * 启动器自动写的（图形策略、崩溃回退）都不算。
     */
    fun isPinnedByUser(version: Version): Boolean {
        val pinned = version.getVersionConfig().renderer
        if (pinned.isEmpty()) return false
        if (RendererAutoFallback.isAutoPicked(pinned)) return false
        val lastAutomatic = runCatching {
            launcherMMKV().getString(LAST_AUTOMATIC_RENDERER_KEY, null)
        }.getOrNull()
        return pinned != lastAutomatic
    }

    /**
     * 把启动器自己挑的渲染器写进这个版本的配置，并记成"自动挑的"。
     * 写进去是为了下一次启动不用重新猜；记成自动的，是为了不把它当成用户的选择。
     */
    fun rememberAutomaticChoice(version: Version, uniqueIdentifier: String) {
        runCatching {
            val config = version.getVersionConfig()
            config.renderer = uniqueIdentifier
            config.save()
        }
        runCatching { launcherMMKV().putString(LAST_AUTOMATIC_RENDERER_KEY, uniqueIdentifier) }
        RendererAutoFallback.rememberAutoPick(uniqueIdentifier)
    }

    /**
     * 用户在启动前的对话框里亲手选了渲染器：写进版本配置，并且从这一刻起算用户的选择，
     * 后面的自动选择不会再把它换掉。
     */
    fun rememberUserChoice(version: Version, uniqueIdentifier: String) {
        runCatching {
            val config = version.getVersionConfig()
            config.renderer = uniqueIdentifier
            config.save()
        }
        runCatching {
            val mmkv = launcherMMKV()
            if (mmkv.getString(LAST_AUTOMATIC_RENDERER_KEY, null) == uniqueIdentifier) {
                mmkv.removeValueForKey(LAST_AUTOMATIC_RENDERER_KEY)
            }
        }
        RendererAutoFallback.forgetAutoPick()
    }

    /**
     * 当前构建里第一个声明支持这个版本的渲染器，找不到返回 null。
     * @param excludeIdentifier 跳过这个唯一标识（通常是当前选中的那个）
     */
    fun findCompatible(
        version: Version,
        mcVersion: String,
        excludeIdentifier: String? = null
    ): RendererInterface? = Renderers.getRenderers().firstOrNull { candidate ->
        if (excludeIdentifier != null && candidate.getUniqueIdentifier() == excludeIdentifier) {
            return@firstOrNull false
        }
        val loaded = runCatching { loadRenderer(candidate, version) }.getOrNull()
            ?: return@firstOrNull false
        val min = loaded.getMinMCVersion()
        val max = loaded.getMaxMCVersion()
        (min == null || !mcVersion.isLowerVer(min)) && (max == null || !mcVersion.isBiggerVer(max))
    }
}
