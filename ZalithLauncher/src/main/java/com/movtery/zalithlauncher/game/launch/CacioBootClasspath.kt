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

package com.movtery.zalithlauncher.game.launch

import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "CacioBootClasspath"

/** 10.8.0 记下的"这个 runtime 带着 -Xbootclasspath/a 起不来"标记的前缀 */
private const val LEGACY_PREFIX = "cacioBootClasspathUnconfirmed"

/**
 * 10.8.0 在这里按 runtime 记过一个标记：带着 -Xbootclasspath/a 启动、但没能把 JVM 起起来，
 * 下一次就不带这个开关。
 *
 * 那个判断从一开始就是错的。它把"没写出窗口路标"当成"开关害死了 JVM"，可是写出路标要等到
 * 窗口出现，而任何在窗口出现之前死掉的启动（真机上第一次是 LWJGL 的 libffi 崩溃）都会留下
 * 标记；标记一旦留下就是单向的：下一次启动不带开关、却照样传 -javaagent，premain 在
 * CTCToolkit 上必然失败，JVM 根本起不来，于是再也走不到 confirm()，标记永远清不掉。
 * 真机上就是这样从"一个能启动的 launcher"变成"每次启动都死在 premain"的。
 *
 * 现在开关默认就带着，不再根据历史猜，这个对象只负责把旧版本留下的标记清掉：升级后第一次
 * 启动就能恢复，用户不需要清数据。
 */
object CacioBootClasspath {
    /** 清掉 10.8.0 留下的标记；没有就什么都不做 */
    fun clearLegacyState() {
        val mmkv = launcherMMKV()
        val stale = mmkv.allKeys()?.filter { it.startsWith(LEGACY_PREFIX) }.orEmpty()
        if (stale.isEmpty()) return
        stale.forEach { mmkv.removeValueForKey(it) }
        Logger.info(TAG, "cleared " + stale.size + " stale cacio bootclasspath marker(s)")
    }
}
