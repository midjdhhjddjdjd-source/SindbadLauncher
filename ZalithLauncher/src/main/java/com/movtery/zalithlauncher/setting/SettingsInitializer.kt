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

package com.movtery.zalithlauncher.setting

import android.content.Context
import com.movtery.zalithlauncher.game.renderer.RendererRecommendationTable
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.platform.bytesToMB
import com.movtery.zalithlauncher.utils.platform.getTotalMemory
import com.movtery.zalithlauncher.utils.string.splitPreservingQuotes

private const val LWJGL_LIB_NAME_ARG = "-Dorg.lwjgl.opengl.libname="

/**
 * 低内存设备默认配置是否已经执行过的标记键
 */
private const val LOW_END_PROFILE_APPLIED_KEY = "lowEndProfileApplied"

/**
 * 判定为低内存设备的物理内存上限（MB），约 3 GB 及以下
 */
private const val LOW_END_DEVICE_MAX_RAM_MB = 3584.0

/**
 * 全部设置注册表，设置导出/导入按这个顺序遍历
 */
val ALL_SETTINGS_REGISTRIES: List<SettingsRegistry> = listOf(
    RendererSettings,
    GameSettings,
    ControlSettings,
    LauncherSettings,
    GameUiSettings,
    MiscSettings
)

/**
 * 低内存设备默认渲染分辨率百分比
 */
internal const val LOW_END_RESOLUTION_RATIO = 80

/**
 * 初始化处理所有设置项
 * @param reloadAll 是否仅刷新已物化设置项，而不执行一次性初始化
 */
fun loadAllSettings(context: Context, reloadAll: Boolean = false) {
    if (reloadAll) {
        ALL_SETTINGS_REGISTRIES.forEach { it.reloadAll() }
        return
    }

    if (GameSettings.ramAllocation.getValue() == null) {
        val ram = findBestRAMAllocation(context)
        GameSettings.ramAllocation.save(ram)
    }
    applyLowEndProfileIfNeeded(context)
    RendererRecommendationTable.applyIfNeeded(context)
    val jvmArgs = GameSettings.jvmArgs.getValue()
    jvmArgs.splitPreservingQuotes().find { it.startsWith(LWJGL_LIB_NAME_ARG) }?.let { arg ->
        GameSettings.jvmArgs.save(jvmArgs.replace(arg, ""))
    }
}

/**
 * This functions aims at finding the best default RAM amount,
 * according to the RAM amount of the physical device.
 * Put not enough RAM ? Minecraft will lag and crash.
 * Put too much RAM ?
 * The GC will lag, android won't be able to breathe properly.
 * [Modified from PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher/blob/5de6822/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/prefs/LauncherPreferences.java#L142-L154)
 * @param context Context needed to get the total memory of the device.
 * @return The best default value found.
 */
fun findBestRAMAllocation(context: Context): Int {
    if (Architecture.is32BitsDevice) return 696

    val deviceRam = getTotalMemory(context).bytesToMB()
    return when {
        deviceRam < 1024 -> 296
        deviceRam < 1536 -> 448
        deviceRam < 2048 -> 656
        deviceRam < 3064 -> 936
        deviceRam < 4096 -> 1144
        deviceRam < 6144 -> 1536
        else -> 2048 //Default RAM allocation for 64 bits
    }
}

/**
 * 首次启动时为低内存设备应用更轻量的默认渲染配置。
 *
 * 仅在用户从未写入过对应设置项时生效，且整个流程只执行一次，
 * 因此不会覆盖用户自己的选择，也不会影响之后任何一次启动。
 * @param context Context needed to get the total memory of the device.
 */
fun applyLowEndProfileIfNeeded(context: Context) {
    val mmkv = launcherMMKV()
    if (mmkv.containsKey(LOW_END_PROFILE_APPLIED_KEY)) return

    if (getTotalMemory(context).bytesToMB() <= LOW_END_DEVICE_MAX_RAM_MB) {
        if (!mmkv.containsKey(RendererSettings.resolutionRatio.key)) {
            RendererSettings.resolutionRatio.save(LOW_END_RESOLUTION_RATIO)
        }
        if (!mmkv.containsKey(RendererSettings.sustainedPerformance.key)) {
            RendererSettings.sustainedPerformance.save(true)
        }
    }

    mmkv.putBoolean(LOW_END_PROFILE_APPLIED_KEY, true)
}