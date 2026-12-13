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
import androidx.annotation.StringRes
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.renderer.renderers.MobileGluesRenderer
import com.movtery.zalithlauncher.game.renderer.renderers.NGGL4ESRenderer
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.utils.device.GpuFamily
import com.movtery.zalithlauncher.utils.device.GpuIdentity
import com.movtery.zalithlauncher.utils.logging.Logger
import com.movtery.zalithlauncher.utils.platform.bytesToMB
import com.movtery.zalithlauncher.utils.platform.getTotalMemory

private const val TAG = "RendererRecommendation"

/** 一次性推荐是否已经处理过的标记键 */
private const val RENDERER_RECOMMENDATION_APPLIED_KEY = "rendererRecommendationApplied"

/** 低内存设备的物理内存上限（MB），和低内存默认配置用同一条线 */
private const val LOW_RAM_MAX_MB = 3584.0

/**
 * 这台设备适合用哪个渲染器，以及为什么。
 * @param renderer 推荐使用的渲染器
 * @param reason 给用户看的理由
 * @param gpuName 探测到的显卡名字，探测失败为 null
 */
data class RendererRecommendation(
    val renderer: RendererInterface,
    @StringRes val reason: Int,
    val gpuName: String?
)

/**
 * 按显卡家族和内存大小挑默认渲染器。
 *
 * 规则表故意保守：只有确定的组合才换掉默认的 Krypton Wrapper，
 * 换错了游戏可能直接起不来，所以拿不准就留在 Krypton。
 * 无论选哪个，用户都可以在设置里改回来。
 */
object RendererRecommendationTable {
    fun recommend(context: Context): RendererRecommendation? {
        Renderers.init()

        val gpu = runCatching { GpuIdentity.get() }.getOrElse {
            Logger.warning(TAG, "GPU probe failed, using the safe default", it)
            GpuIdentity(null, null, GpuFamily.UNKNOWN)
        }
        val ramMb = runCatching { getTotalMemory(context).bytesToMB() }.getOrNull()

        val pick: Pair<RendererInterface, Int> = when {
            //内存少的时候，轻的那条路比什么都要紧
            ramMb != null && ramMb <= LOW_RAM_MAX_MB ->
                NGGL4ESRenderer to R.string.settings_renderer_recommend_low_ram
            //Mali 的 GLES 驱动跑不了高版本 OpenGL，MobileGlues 负责翻译
            gpu.family == GpuFamily.MALI ->
                MobileGluesRenderer to R.string.settings_renderer_recommend_mali
            else ->
                NGGL4ESRenderer to R.string.settings_renderer_recommend_default
        }

        val (renderer, reason) = pick
        val available = Renderers.getRenderers()
            .find { it.getUniqueIdentifier() == renderer.getUniqueIdentifier() }
            ?: return null

        Logger.info(TAG, "Recommended renderer: ${available.getRendererName()} (family=${gpu.family}, ramMb=$ramMb)")
        return RendererRecommendation(
            renderer = available,
            reason = reason,
            gpuName = gpu.displayName()
        )
    }

    /**
     * 首次启动时把推荐值写进设置，只写一次。
     *
     * 用户自己选过渲染器就不动，所以这条只在从未设置过渲染器时生效。
     */
    fun applyIfNeeded(context: Context) {
        val mmkv = launcherMMKV()
        if (mmkv.containsKey(RENDERER_RECOMMENDATION_APPLIED_KEY)) return
        if (!mmkv.containsKey(RendererSettings.renderer.key)) {
            runCatching { recommend(context) }.getOrNull()?.let { recommendation ->
                val id = recommendation.renderer.getUniqueIdentifier()
                RendererSettings.renderer.save(id)
                RendererAutoFallback.rememberAutoPick(id)
                Logger.info(TAG, "Applied the recommended renderer: ${recommendation.renderer.getRendererName()}")
            }
        }
        mmkv.putBoolean(RENDERER_RECOMMENDATION_APPLIED_KEY, true)
    }
}
