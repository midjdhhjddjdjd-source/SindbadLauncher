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
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.movtery.zalithlauncher.utils.logging.Logger
import org.lwjgl.glfw.CallbackBridge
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
 * 没有热状态 API 的安卓版本上，用电池温度当替代：到了这个温度就算热。
 * 充电时手机发热很常见，而这正是最容易被误认为“这一局很慢”的情况。
 */
private const val HOT_BATTERY_TENTHS = 380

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
        val lowMemory: Boolean,
        /** 这一刻是不是在充电 */
        val charging: Boolean = false,
        /** 这一刻平台是不是在说机器热（或者温度已经高到那个程度） */
        val hot: Boolean = false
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
        val lowMemoryEvents: Int,
        /** 在充电的秒数：充电时的慢不能算到设置头上 */
        val chargingSamples: Int = 0,
        /** 机器发烫的秒数：同上 */
        val hotSamples: Int = 0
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
    private var batteryManager: BatteryManager? = null
    private var powerManager: PowerManager? = null
    private var thermalSupported = false

    /** 采样是否在跑 */
    val isRunning: Boolean get() = job?.isActive == true

    fun start(context: Context) {
        if (isRunning) return
        samples.clear()
        startedAt = SystemClock.elapsedRealtime()

        val activityManager = context.getSystemService(ActivityManager::class.java)
        memoryInfo = ActivityManager.MemoryInfo()
        batteryManager = context.getSystemService(BatteryManager::class.java)
        powerManager = context.getSystemService(PowerManager::class.java)
        thermalSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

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
                        lowMemory = lowMemory,
                        charging = runCatching { batteryManager?.isCharging == true }
                            .getOrDefault(false),
                        hot = runCatching { isHot(context) }.getOrDefault(false)
                    )
                )
                delay(SAMPLE_INTERVAL_MS)
            }
            Logger.info(TAG, "Sampling stopped after reaching the sample cap")
        }
    }

    /**
     * 这一刻机器算不算热。
     *
     * 安卓 10 起有平台自己给的热状态；更老的版本只能读电池温度。
     * 两个都没有就当不热，宁可漏判也不把一局普通的慢算成热。
     */
    private fun isHot(context: Context): Boolean {
        if (thermalSupported) {
            val status = powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            if (status >= PowerManager.THERMAL_STATUS_MODERATE) return true
        }
        val sticky = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ) ?: return false
        val tenths = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return tenths != Int.MIN_VALUE && tenths >= HOT_BATTERY_TENTHS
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
            lowMemoryEvents = taken.count { it.lowMemory },
            chargingSamples = taken.count { it.charging },
            hotSamples = taken.count { it.hot }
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
