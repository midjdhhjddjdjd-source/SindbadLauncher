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

package com.movtery.zalithlauncher.components.jre

import java.util.concurrent.CancellationException

/**
 * 下载编排层的 Java 关口：在真正的游戏文件请求之前跑一次。
 *
 * 和 [JavaFirstPolicy] 分开，是为了能在不碰 Android、不联网的情况下测到编排行为：
 * 谁先谁后、失败长什么样、取消怎么传、用户自己选的运行时会不会被动。
 */
object JavaFirstGate {
    sealed class Outcome {
        /** 已经有合适的运行时，或者离线版不需要额外动作 */
        object Skipped : Outcome()

        /** 先装了这个运行时，然后才去下游戏文件 */
        data class Installed(val runtimeName: String, val majorVersion: Int) : Outcome()

        /** 需要 Java，但没有内置运行时能提供 */
        data class Unavailable(val requiredMajor: Int) : Outcome()
    }

    /**
     * @param requiredMajors 版本元数据里要求的 Java 大版本（可能不止一个，比如加载器）
     * @param installed 已安装的运行时（名字 + 大版本）
     * @param bundled 离线版：运行时都在 APK 里
     * @param available 内置运行时（名字 + 大版本）
     * @param install 真正去装的回调；失败请抛异常，取消请抛 [CancellationException]
     */
    suspend fun run(
        requiredMajors: List<Int>,
        installed: List<Pair<String, Int>>,
        bundled: Boolean,
        available: List<Pair<String, Int>>,
        install: suspend (runtimeName: String) -> Unit
    ): Outcome {
        val required = requiredMajors.maxOrNull() ?: return Outcome.Skipped
        val decision = JavaFirstPolicy.decide(required, installed, bundled, available)
        return when (decision) {
            is JavaFirstDecision.NothingToDo -> Outcome.Skipped
            is JavaFirstDecision.Unavailable -> Outcome.Unavailable(decision.requiredMajor)
            is JavaFirstDecision.InstallFirst -> {
                try {
                    install(decision.runtimeName)
                } catch (e: CancellationException) {
                    // 取消原样往上抛，别当成安装失败
                    throw e
                }
                Outcome.Installed(decision.runtimeName, decision.majorVersion)
            }
        }
    }
}
