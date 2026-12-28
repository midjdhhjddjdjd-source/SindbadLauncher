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

import android.os.SystemClock
import com.movtery.zalithlauncher.bridge.LoggerBridge.appendTitle
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File

private const val TAG = "LaunchWatch"

/**
 * 启动之后盯着游戏进程自己写下的三块路标：窗口建好了、GL 上下文建好了、第一帧画出来了。
 *
 * 启动器看不到游戏进程里的画面，判断在游戏进程里做（见 jni/frame_marker.c），结论以文件的
 * 形式留在 [markerDir] 里，这里只负责读和等。
 *
 * 三种结局分开处理，顺序不能换：
 *  1. 进程没了 —— 崩溃那条路在 VMActivity 里，这里直接停，什么都不多说；
 *  2. 进程活着，但等满 [CONTEXT_BUDGET_MS] 也没有窗口也没有上下文 —— 是上下文没建起来，
 *     渲染器自己已经写了 RENDERER-CONTEXT-FAILED，这里只补一行说等了多久；
 *  3. 窗口和上下文都有，但 [FRAME_BUDGET_MS] 内没有画出一帧 —— 这才是"没画面"：
 *     写 RENDERER-NO-FRAME，然后问用户换渲染器还是继续等。
 *
 * 这里不换渲染器，也不重启游戏：换不换、等不等，是用户按的按钮说了算。
 */
class LaunchWatch(
    private val markerDir: File,
    private val rendererName: String,
    /** JVM 起来了（窗口或上下文出现了）：开关有没有被认下来，就看这一步 */
    private val onJvmStarted: () -> Unit = {},
    private val onNoFrame: (waitedSeconds: Int) -> Unit,
) {
    companion object {
        const val MARKER_WINDOW = "window-created"
        const val MARKER_CONTEXT = "context-created"
        const val MARKER_FIRST_FRAME = "first-frame"

        /**
         * 游戏进程真的在换帧了（交换链在推进）。像素探针只取窗口正中一块 64x36 的样本，
         * 在某些渲染路径上它两次读到的是同一张图（模拟器上实测 hash 相同、colours=30），
         * 于是 first-frame 永远不写。这个路标用的是帧计数，和启动器显示的那个帧率同源。
         */
        const val MARKER_FRAMES = "frames-presented"

        /** 从进程起来到窗口/上下文出现：给足时间，冷启动加驱动初始化并不快 */
        private const val CONTEXT_BUDGET_MS = 180_000L

        /** 从窗口/上下文出现到第一帧：短预算，这段时间里本该已经在画了 */
        private const val FRAME_BUDGET_MS = 60_000L

        private const val POLL_MS = 500L

        /** 问过用户之后等回答的上限；没回答就当作继续等 */
        private const val ANSWER_TIMEOUT_MS = 600_000L

        /** 游戏进程写路标的目录，和 SINDBAD_LAUNCH_MARKERS 指的是同一个 */
        fun directory(): File = File(PathManager.DIR_CACHE, "launch-markers")

        /**
         * 每次启动前清空：上一次留下的路标不能替这一次作证
         */
        fun prepare(): File {
            val dir = directory()
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            return dir
        }
    }

    private val answerLock = Object()
    private var answer: Boolean? = null
    private var waitedSeconds = 0

    @Volatile
    private var stopped = false

    private var thread: Thread? = null

    fun start() {
        if (thread != null) return
        val t = Thread({ watch() }, "SindbadLaunchWatch")
        t.isDaemon = true
        t.priority = Thread.MIN_PRIORITY
        thread = t
        t.start()
    }

    /** 游戏进程结束了（正常退出或崩溃），这里立刻停手，不再打扰任何人 */
    fun stop() {
        stopped = true
        synchronized(answerLock) { answerLock.notifyAll() }
    }

    /**
     * 对话框的回答：true = 继续等，false = 去换渲染器
     */
    fun submitAnswer(keepWaiting: Boolean) {
        synchronized(answerLock) {
            answer = keepWaiting
            answerLock.notifyAll()
        }
    }

    private fun markerExists(name: String): Boolean = File(markerDir, name).exists()

    private fun secondsSince(startedAt: Long, now: Long): Int =
        ((now - startedAt) / 1000L).toInt()

    private fun watch() {
        val startedAt = SystemClock.elapsedRealtime()
        var milestoneAt = -1L
        var frameDeadline = 0L
        var contextTimeoutReported = false

        while (!stopped) {
            try {
                Thread.sleep(POLL_MS)
            } catch (interrupted: InterruptedException) {
                return
            }
            if (stopped) return

            val now = SystemClock.elapsedRealtime()

            if (markerExists(MARKER_FIRST_FRAME)) {
                if (milestoneAt >= 0) {
                    Logger.info(TAG, "First frame drawn, nothing to watch for any more")
                }
                return
            }

            if (milestoneAt < 0) {
                val hasWindow = markerExists(MARKER_WINDOW)
                val hasContext = markerExists(MARKER_CONTEXT)
                if (hasWindow || hasContext) {
                    milestoneAt = now
                    frameDeadline = now + FRAME_BUDGET_MS
                    val which = if (hasWindow) MARKER_WINDOW else MARKER_CONTEXT
                    appendTitle("RENDERER-MILESTONE $which after=${secondsSince(startedAt, now)}s")
                    onJvmStarted()
                    continue
                }

                if (!contextTimeoutReported && now - startedAt >= CONTEXT_BUDGET_MS) {
                    contextTimeoutReported = true
                    // 没窗口也没上下文：渲染器自己已经写了 RENDERER-CONTEXT-FAILED，
                    // 这里只补一句"是谁、等了多久"，然后安静退出
                    appendTitle(
                        "RENDERER-NO-CONTEXT renderer=$rendererName " +
                                "after=${secondsSince(startedAt, now)}s"
                    )
                    return
                }
                continue
            }

            if (now < frameDeadline) continue

            // 帧在换，只是像素探针没认出来：这是探针的局限，不是"没画面"，不该问用户换渲染器
            if (markerExists(MARKER_FRAMES)) {
                appendTitle(
                    "RENDERER-FRAMES-NO-PIXEL-PROOF renderer=$rendererName " +
                            "frames-presented after=${secondsSince(milestoneAt, now)}s " +
                            "(the game is presenting frames; the centre-of-window probe did not " +
                            "confirm a drawn frame, so no renderer dialog is shown)"
                )
                return
            }

            waitedSeconds = secondsSince(milestoneAt, now)
            appendTitle(
                "RENDERER-NO-FRAME renderer=$rendererName " +
                        "context-after=${secondsSince(startedAt, milestoneAt)}s " +
                        "no-frame-after=${waitedSeconds}s"
            )

            synchronized(answerLock) { answer = null }
            onNoFrame(waitedSeconds)

            val keepWaiting = awaitAnswer()
            if (!keepWaiting) {
                Logger.info(TAG, "The user is going to pick another renderer")
                return
            }
            // 用户选择继续等：再给一个同样的窗口，还没画面就再问一次
            frameDeadline = SystemClock.elapsedRealtime() + FRAME_BUDGET_MS
        }
    }

    /** true = 继续等（包括没回答的情况），false = 去换渲染器 */
    private fun awaitAnswer(): Boolean {
        val deadline = SystemClock.elapsedRealtime() + ANSWER_TIMEOUT_MS
        synchronized(answerLock) {
            while (answer == null && !stopped) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) return true
                try {
                    answerLock.wait(remaining)
                } catch (interrupted: InterruptedException) {
                    return true
                }
            }
            return answer ?: true
        }
    }
}
