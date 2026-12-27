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

package com.movtery.zalithlauncher.game.performance

import android.content.Context
import android.os.Build
import com.movtery.zalithlauncher.bridge.NativeLibraryLoader
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.utils.logging.Logger
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 告诉 Android 这个进程正在持续画帧（ADPF，Android 12 起）。
 *
 * 不是提频开关，也不是绕过系统的调度：它把"每帧实际花了多久"报给平台，
 * 平台据此判断该给多少 CPU，目的是稳住频率、少一点提前降频。
 *
 * 渲染线程不是我们的线程（它在游戏自己的 JVM 里），所以这里不去回调它：
 * native 侧每交换一帧记一次时间，这个对象每 [POLL_MS] 读一次增量并上报一次。
 * 一秒钟两次 JNI 调用，不在帧路径上加任何东西。
 *
 * 走反射而不是直接引用 PerformanceHintManager：那是 API 31 的类，而这个模块的
 * compileSdk 是一个预览版，直接引用会在编译期就失败。反射在这里也更诚实：
 * 类不存在、方法不存在、平台拒绝，都落到同一条"静默 no-op 加一行日志"上。
 */
object AdpfHints {
    private const val TAG = "AdpfHints"
    private const val POLL_MS = 500L

    /** Context.PERFORMANCE_HINT_SERVICE，API 31 才有，所以写字面量 */
    private const val SERVICE_NAME = "performance_hint"

    private val running = AtomicBoolean(false)

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var session: Any? = null

    @Volatile
    private var reportMethod: java.lang.reflect.Method? = null

    @Volatile
    private var hintsConfirmed = false

    init {
        NativeLibraryLoader.loadPojavLib()
    }

    private external fun nativeFrameStats(): LongArray

    private external fun nativeRenderTid(): Int

    /**
     * 游戏进程起来之前调用。低于 Android 12 直接返回。
     * @param targetFrameNanos 期望的单帧时长（按屏幕刷新率算）
     */
    fun start(context: Context, targetFrameNanos: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!running.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        worker = Thread({
            try {
                while (running.get()) {
                    Thread.sleep(POLL_MS)
                    val stats = runCatching { nativeFrameStats() }.getOrNull() ?: continue
                    val frames = stats.getOrNull(0) ?: 0L
                    val totalNs = stats.getOrNull(1) ?: 0L
                    if (frames <= 0L || totalNs <= 0L) continue
                    if (session == null && !createSession(appContext, targetFrameNanos)) continue
                    val reported = runCatching { reportMethod?.invoke(session, totalNs / frames) }
                    if (!hintsConfirmed) {
                        hintsConfirmed = true
                        val line = if (reported.isSuccess) {
                            "ADPF-SESSION hints=accepted frames=$frames avg_ms=${(totalNs / frames) / 1_000_000}"
                        } else {
                            "ADPF-SESSION hints=refused reason=${reported.exceptionOrNull()?.javaClass?.simpleName}"
                        }
                        LoggerBridge.appendInfo(line)
                    }
                }
            } catch (t: InterruptedException) {
                //收工
            } catch (t: Throwable) {
                Logger.warning(TAG, "ADPF-INACTIVE reason=${t.javaClass.simpleName}: ${t.message}")
            }
        }, "adpf-hints")
        worker?.isDaemon = true
        worker?.start()
    }

    /** 游戏结束后调用 */
    fun stop() {
        if (!running.getAndSet(false)) return
        worker?.interrupt()
        worker = null
        val current = session
        session = null
        reportMethod = null
        hintsConfirmed = false
        if (current != null) {
            runCatching { current.javaClass.getMethod("close").invoke(current) }
        }
    }

    /**
     * 建会话。成功返回 true，并把要用的上报方法存下来。
     */
    private fun createSession(context: Context, targetFrameNanos: Long): Boolean {
        val tid = runCatching { nativeRenderTid() }.getOrDefault(0)
        if (tid <= 0) return false
        return runCatching {
            val manager = context.getSystemService(SERVICE_NAME)
                ?: throw IllegalStateException("no $SERVICE_NAME service on this device")
            val create = manager.javaClass.getMethod(
                "createHintSession",
                IntArray::class.java,
                Long::class.javaPrimitiveType,
            )
            val created = create.invoke(manager, intArrayOf(tid), targetFrameNanos)
                ?: throw IllegalStateException("createHintSession returned null")
            val report = created.javaClass.getMethod(
                "reportActualWorkDuration",
                Long::class.javaPrimitiveType,
            )
            session = created
            reportMethod = report
            Logger.info(
                TAG,
                "ADPF-SESSION active=true tid=$tid target_ms=${targetFrameNanos / 1_000_000}"
            )
            //这一行也要进用户会复制的那份游戏日志：真机上它就是唯一证据
            LoggerBridge.appendInfo(
                "ADPF-SESSION active=true tid=$tid target_ms=${targetFrameNanos / 1_000_000}"
            )
            true
        }.getOrElse {
            Logger.warning(
                TAG,
                "ADPF-SESSION active=false reason=${it.javaClass.simpleName}: ${it.message}"
            )
            running.set(false)
            false
        }
    }
}
