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

/** 按 runtime 版本记的"带着开关但 JVM 没起来"标记 */
private const val KEY_PREFIX = "cacioBootClasspathUnconfirmed"

/**
 * 记着 cacio 的 -Xbootclasspath/a 在某个 runtime 上到底行不行。
 *
 * 一个 keep 规则可以写漏，一个 JVM 参数也一样：同一条参数在不同的 JVM 上，有的认、有的
 * 直接不启动。这里不猜，只看上一次带着它有没有真的把 JVM 起起来：
 * - 启动前 [markAttempt]：带着开关了，等一个"JVM 起来了"的证据；
 * - 起来了 [confirm]：清掉标记，下次照旧带着；
 * - 没起来（进程在 JLI_Launch 之前就死了）：标记留着，同一个 runtime 的下一次启动
 *   [isUnconfirmed] 为 true，[getCacioJavaArgs] 就不再带这个开关，并记一行日志。
 */
object CacioBootClasspath {
    private fun key(javaVersion: Int) = KEY_PREFIX + "-" + javaVersion

    /** 这个 runtime 上一次带着开关没能把 JVM 起起来 */
    fun isUnconfirmed(javaVersion: Int): Boolean {
        if (javaVersion <= 0) return false
        return launcherMMKV().getBoolean(key(javaVersion), false)
    }

    /** 这次带着开关启动，等一个"JVM 起来了"的证据 */
    fun markAttempt(javaVersion: Int) {
        if (javaVersion <= 0) return
        if (isUnconfirmed(javaVersion)) return
        launcherMMKV().putBoolean(key(javaVersion), true)
    }

    /** JVM 起来了：开关没问题，清掉标记 */
    fun confirm(javaVersion: Int) {
        if (javaVersion <= 0) return
        if (!isUnconfirmed(javaVersion)) return
        launcherMMKV().putBoolean(key(javaVersion), false)
        Logger.info(TAG, "runtime " + javaVersion + " started with -Xbootclasspath/a; keeping it")
    }
}
