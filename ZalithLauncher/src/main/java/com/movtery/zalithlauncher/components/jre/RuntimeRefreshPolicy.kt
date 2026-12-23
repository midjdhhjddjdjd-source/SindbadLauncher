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
 *
 * 这一部分的规则移植自 MojoLauncher（LGPL-3.0）：
 *   https://github.com/MojoLauncher/MojoLauncher
 *   分支 v3_openjdk，提交 0a8e7042231e4fd45a08fb38d56b48a7655a94c7
 *   源文件 app_mojo/src/main/java/git/artdeell/mojo/NewJREUtil.java
 *     - checkLastUpdateTime / writeLastUpdateTime：安装过的运行时三天内不重新检查远端版本
 *     - RUNTIME_STATE_* 三种失败状态：缺运行时、选择失败、安装失败
 * 已修改：改成不依赖 Android 的纯 Kotlin；远端版本改为对照 APK 里固定的清单版本；
 * 不再读取任何远端签名包，摘要校验仍由 RuntimeDigest 按清单完成。
 */

package com.movtery.zalithlauncher.components.jre

import java.io.File
import java.io.IOException

/**
 * 什么时候需要再去问一次远端版本。
 *
 * 规则来自 MojoLauncher 的 NewJREUtil：装好的运行时三天内不再重新检查，
 * 免得每次启动都打一次网络。时间按秒记。
 */
object RuntimeRefreshPolicy {
    /** 三天，和 MojoLauncher 的 259200 秒一致 */
    const val RECHECK_INTERVAL_SECONDS: Long = 259_200L

    /**
     * @param lastCheckedSeconds 上次检查的时间（秒），没有记录时传 -1
     * @param nowSeconds 现在（秒）
     */
    fun shouldRecheck(lastCheckedSeconds: Long, nowSeconds: Long): Boolean {
        if (lastCheckedSeconds < 0L) return true
        return nowSeconds - lastCheckedSeconds >= RECHECK_INTERVAL_SECONDS
    }

    /**
     * 启动前该做什么。
     *
     * 装好的版本和 APK 里固定的清单版本一致，就什么都不用做：
     * 时间戳过期、或者根本没有网络，都不该让它重新下一次一模一样的包。
     * 只有版本对不上、或者根本没装，才去装。
     */
    fun decide(
        installedVersion: String?,
        pinnedVersion: String,
        lastCheckedSeconds: Long,
        nowSeconds: Long
    ): LaunchDecision {
        if (installedVersion != null && installedVersion == pinnedVersion) {
            return LaunchDecision.NOTHING_TO_DO
        }
        return LaunchDecision.INSTALL
    }

    /**
     * 已装的版本和清单一致、而且刚检查过，就什么都不用做。
     * 保留给以后带签名清单的远端检查用；APK 里清单是固定的，启动时走 [decide]。
     */
    fun needsInstall(
        installedVersion: String?,
        manifestVersion: String,
        lastCheckedSeconds: Long,
        nowSeconds: Long
    ): Boolean {
        if (installedVersion == null) return true
        if (installedVersion != manifestVersion) return true
        return shouldRecheck(lastCheckedSeconds, nowSeconds)
    }
}

/** 启动前的决定：什么都不用做，或者去装 */
enum class LaunchDecision { NOTHING_TO_DO, INSTALL }

/**
 * 每个运行时上次检查的时间，存在运行时目录旁边的一个小文件里。
 * 对应 MojoLauncher 的 MultiRTUtils.readLastUpdateTime / writeLastUpdateTime。
 */
class RuntimeCheckStore(private val directory: File) {
    private fun fileFor(runtimeName: String) = File(directory, ".$runtimeName.last-check")

    fun read(runtimeName: String): Long {
        val file = fileFor(runtimeName)
        if (!file.isFile) return -1L
        return try {
            file.readText().trim().toLongOrNull() ?: -1L
        } catch (_: IOException) {
            -1L
        }
    }

    fun write(runtimeName: String, seconds: Long) {
        try {
            if (!directory.isDirectory) directory.mkdirs()
            fileFor(runtimeName).writeText(seconds.toString())
        } catch (_: IOException) {
            // 记不住时间不影响正确性，下次会再检查一遍
        }
    }
}

/**
 * 运行时安装失败的原因，界面据此说清楚是哪一步出的问题。
 * 对应 MojoLauncher 的 RuntimeSelectionException.RUNTIME_STATE_*。
 */
enum class RuntimeInstallFailure {
    /** 需要的运行时不存在，也没装成 */
    RUNTIME_MISSING,

    /** 挑不出合适的运行时 */
    SELECTION_FAILED,

    /** 下载或解包失败 */
    INSTALLATION_FAILED
}
