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

package com.movtery.zalithlauncher.game.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.movtery.zalithlauncher.bridge.CallbackBridge
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "SessionSampler"

/** 采样间隔：一秒一次足够看出掉帧和内存爬升，又不会自己变成负担 */
private const val SAMPLE_INTERVAL_MS = 1000L

/** 最长采样时长，防止忘了停导致内存里堆一辈子数据 */
private const val MAX_SAMPLES = 3 * 60 * 60

/**
 * 一局游戏跑下来，每秒记一条：帧率、本进程占用、系统可用内存。
 *
 * 只读数，不改任何设置。采样结果交给 [LaunchRecord] 存进这一局的记录里，
 * 将来由决策层去读，而不是在这里直接动配置。
 */
object SessionSampler {

    /** 单次采样 */
    data class Sample(
        val atMs: Long,
        val fps: Int,
        val appMemoryMb: Int,
        val systemAvailableMb: Int,
        val lowMemory: Boolean
    )

    /**
     * 一局的采样汇总
     * @param fpsAvg 平均帧率
     * @param fpsP5 最差 5% 的平均帧率，比最小值更能说明卡顿
     * @param fpsMin 最低帧率
     * @param slowSeconds 低于 20 帧的秒数
     * @param peakAppMemoryMb 本进程占用峰值
     * @param minSystemAvailableMb 系统可用内存最低值
     * @param lowMemoryEvents 系统上报内存吃紧的次数
     */
    data class Summary(
        val durationMs: Long,
        val samples: Int,
        val fpsAvg: Int,
        val fpsP5: Int,
        val fpsMin: Int,
        val slowSeconds: Int,
        val peakAppMemoryMb: Int,
        val minSystemAvailableMb: Int,
        val lowMemoryEvents: Int
    ) {
        /** 这一局是不是明显卡：平均帧低于 25，或者有两成以上的时间在 20 帧以下 */
        val feelsSlow: Boolean
            get() = samples > 5 && (fpsAvg < 25 || slowSeconds * 5 > samples)
    }

    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private val samples = ArrayList<Sample>(256)
    private var startedAt = 0L
    private var memoryInfo: ActivityManager.MemoryInfo? = null

    /** 采样是否在跑 */
    val isRunning: Boolean get() = job?.isActive == true

    fun start(context: Context) {
        if (isRunning) return
        samples.clear()
        startedAt = SystemClock.elapsedRealtime()

        val activityManager = context.getSystemService(ActivityManager::class.java)
        memoryInfo = ActivityManager.MemoryInfo()

        val samplerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = samplerScope
        job = samplerScope.launch {
            while (samples.size < MAX_SAMPLES) {
                val fps = runCatching { CallbackBridge.getCurrentFps() }.getOrDefault(0)
                val runtime = Runtime.getRuntime()
                val appMemoryMb = ((runtime.totalMemory() - runtime.freeMemory()) / 1024L / 1024L).toInt()

                var availableMb = 0
                var lowMemory = false
                val info = memoryInfo
                if (activityManager != null && info != null) {
                    runCatching {
                        activityManager.getMemoryInfo(info)
                        availableMb = (info.availMem / 1024L / 1024L).toInt()
                        lowMemory = info.lowMemory
                    }
                }

                samples.add(
                    Sample(
                        atMs = SystemClock.elapsedRealtime(),
                        fps = fps,
                        appMemoryMb = appMemoryMb,
                        systemAvailableMb = availableMb,
                        lowMemory = lowMemory
                    )
                )
                delay(SAMPLE_INTERVAL_MS)
            }
            Logger.info(TAG, "Sampling stopped after reaching the sample cap")
        }
    }

    /**
     * 停止采样并给出这一局的汇总；没采到数据就返回 null
     */
    suspend fun stop(): Summary? = withContext(Dispatchers.IO) {
        job?.cancel()
        job = null
        scope = null

        val taken = synchronized(samples) { samples.toList() }
        if (taken.isEmpty()) return@withContext null

        val fpsValues = taken.map { it.fps }.filter { it > 0 }.sorted()
        val duration = (taken.last().atMs - startedAt).coerceAtLeast(0L)

        val fpsAvg = if (fpsValues.isEmpty()) 0 else fpsValues.average().toInt()
        val worstCount = (fpsValues.size * 5 / 100).coerceAtLeast(1)
        val fpsP5 = if (fpsValues.isEmpty()) 0 else
            fpsValues.take(worstCount).average().toInt()
        val fpsMin = fpsValues.firstOrNull() ?: 0
        val slowSeconds = fpsValues.count { it < 20 }

        Summary(
            durationMs = duration,
            samples = taken.size,
            fpsAvg = fpsAvg,
            fpsP5 = fpsP5,
            fpsMin = fpsMin,
            slowSeconds = slowSeconds,
            peakAppMemoryMb = taken.maxOf { it.appMemoryMb },
            minSystemAvailableMb = taken.filter { it.systemAvailableMb > 0 }
                .minOfOrNull { it.systemAvailableMb } ?: 0,
            lowMemoryEvents = taken.count { it.lowMemory }
        )
    }

    /** 丢弃当前采样，不产生汇总（例如启动失败） */
    fun discard() {
        job?.cancel()
        job = null
        scope = null
        samples.clear()
    }
}
