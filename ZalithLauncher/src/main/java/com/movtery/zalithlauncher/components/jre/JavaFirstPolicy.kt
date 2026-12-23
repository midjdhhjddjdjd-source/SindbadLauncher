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
 * 下载顺序照 MojoLauncher（LGPL-3.0）的做法：
 *   https://github.com/MojoLauncher/MojoLauncher
 *   分支 v3_openjdk，提交 0a8e7042231e4fd45a08fb38d56b48a7655a94c7
 *   源文件 app_mojo/src/main/java/git/artdeell/mojo/tasks/mojson/MoJsonDownloader.java
 *   以及 app_mojo/src/main/java/git/artdeell/mojo/NewJREUtil.java
 * 他们的顺序是：先取版本元数据，再装这台机器需要的 Java，然后才下资源、客户端和库。
 * 这里只照这个顺序，装 Java 的具体步骤仍然用 sndbad 自己的实现（固定清单 + 摘要校验 + 分阶段安装）。
 */

package com.movtery.zalithlauncher.components.jre

/** 下载游戏前对 Java 的处理结果 */
sealed class JavaFirstDecision {
    /** 什么都不用做：离线版把运行时装在 APK 里，或者已经有合适的运行时 */
    object NothingToDo : JavaFirstDecision()

    /** 先装这个内置运行时，再去下游戏文件 */
    data class InstallFirst(val runtimeName: String, val majorVersion: Int) : JavaFirstDecision()

    /** 需要 Java，但没有可用的内置运行时可选 */
    data class Unavailable(val requiredMajor: Int) : JavaFirstDecision()
}

object JavaFirstPolicy {
    /**
     * 决定在下载游戏内容之前要不要先装 Java。
     *
     * @param requiredMajor 版本 JSON 要求的 Java 大版本
     * @param installed 已安装的运行时（名字 + Java 大版本）
     * @param bundledRuntimes 是否是离线版（运行时都在 APK 里）
     * @param available 内置运行时（名字 + Java 大版本），按版本升序
     */
    fun decide(
        requiredMajor: Int,
        installed: List<Pair<String, Int>>,
        bundledRuntimes: Boolean,
        available: List<Pair<String, Int>>
    ): JavaFirstDecision {
        // 已经有满足要求的运行时，就不用为这次下载再动网络
        if (installed.any { it.second >= requiredMajor }) return JavaFirstDecision.NothingToDo
        // 离线版运行时都在 APK 里，开机时就装好了；这里没有可下载的东西
        if (bundledRuntimes) return JavaFirstDecision.NothingToDo

        val candidate = available
            .filter { it.second >= requiredMajor }
            .minByOrNull { it.second }
            ?: return JavaFirstDecision.Unavailable(requiredMajor)

        return JavaFirstDecision.InstallFirst(candidate.first, candidate.second)
    }
}
