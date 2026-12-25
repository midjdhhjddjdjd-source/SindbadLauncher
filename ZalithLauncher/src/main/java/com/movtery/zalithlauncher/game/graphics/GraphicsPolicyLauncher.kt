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

package com.movtery.zalithlauncher.game.graphics

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import com.movtery.zalithlauncher.game.diagnostics.LaunchRecord
import com.movtery.zalithlauncher.game.renderer.RendererAutoFallback
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.renderer.loadRenderer
import com.movtery.zalithlauncher.game.version.installed.RESOLUTION_RATIO_MAX
import com.movtery.zalithlauncher.game.version.installed.RESOLUTION_RATIO_MIN
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.utils.isBiggerVer
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.setting.LOW_END_RESOLUTION_RATIO
import com.movtery.zalithlauncher.setting.MiscSettings
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.utils.device.GpuFamily
import com.movtery.zalithlauncher.utils.device.GpuIdentity
import com.movtery.zalithlauncher.utils.device.checkVulkanSupport
import com.movtery.zalithlauncher.utils.getRealScreenSize
import com.movtery.zalithlauncher.utils.logging.Logger
import com.movtery.zalithlauncher.utils.platform.bytesToMB
import com.movtery.zalithlauncher.utils.platform.getTotalMemory

private const val TAG = "GraphicsPolicyLauncher"

/** 上一次自动写进去的渲染器、驱动、分辨率，用来认"这个值还是我写的" */
private const val LAST_RENDERER_KEY = "graphicsPolicyLastRenderer"
private const val LAST_DRIVER_KEY = "graphicsPolicyLastDriver"
private const val LAST_RESOLUTION_KEY = "graphicsPolicyLastResolution"

/** 自动设置动手之前，用户自己设的分辨率 */
private const val RESOLUTION_BASELINE_KEY = "graphicsPolicyResolutionBaseline"

/** 低内存设备的物理内存上限（MB），和 SettingsInitializer 里那条线一样 */
private const val LOW_END_DEVICE_MAX_RAM_MB = 3584.0

/** 没有热状态 API 的机器上，电池到这个温度（0.1 摄氏度）就算中等过热，和 SessionSampler 同一条线 */
private const val HOT_BATTERY_TENTHS = 380

/** 读不到刷新率时按 60 算，宁可少扣一次惩罚 */
private const val DEFAULT_REFRESH_HZ = 60f

/**
 * 每次启动前跑一遍 [GraphicsPolicy]，把它算出来的东西写进设置。
 *
 * 这个文件只做三件事：读设备、读设置归属、写设置。规则本身一行都不在这里。
 *
 * 几条边界：
 * - 用户亲手改过的字段不碰，改一次就永久归用户（[FieldSnapshot.mayAutoTune]）。
 * - 一个版本自己钉住了渲染器/驱动/分辨率，这个版本就整个跳过对应的字段。
 * - 自动挑的渲染器照旧走 [RendererAutoFallback] 的 90 秒崩溃回退。
 *   崩过一次之后回退写下的 Krypton 算用户的，策略从此不再碰渲染器。
 * - 开关跟决策层共用 [MiscSettings.decisionLayerEnabled]：关掉之后这里什么都不读。
 */
object GraphicsPolicyLauncher {

    /**
     * 启动前跑一次。任何失败都不该挡住启动，调用方把整个包在 runCatching 里。
     * @return 这次真的写了什么就返回那条建议，否则 null
     */
    fun beforeLaunch(context: Context, version: Version): GraphicsRecommendation? {
        if (!MiscSettings.decisionLayerEnabled.getValue()) return null

        val profile = readProfile(context, version)
        val recommendation = GraphicsPolicy.decide(profile)
        Logger.info(TAG, recommendation.logLine)

        if (recommendation.isEmpty) return null
        apply(recommendation)
        Logger.info(
            TAG,
            "Applied the graphics policy to ${version.getVersionName()}: " +
                    "renderer=${recommendation.rendererId ?: "keep"} " +
                    "driver=${recommendation.driverId ?: "keep"} " +
                    "resolution=${recommendation.resolutionPercent ?: "keep"}"
        )
        return recommendation
    }

    /**
     * 读一遍这台机器和这个版本，拼成决策函数的输入。
     */
    private fun readProfile(context: Context, version: Version): GraphicsDeviceProfile {
        Renderers.init()
        val gpu = runCatching { GpuIdentity.get() }.getOrElse {
            Logger.warning(TAG, "GPU probe failed, the policy treats the device as unknown", it)
            GpuIdentity(null, null, GpuFamily.UNKNOWN)
        }
        val ramMb = runCatching { getTotalMemory(context).bytesToMB().toInt() }.getOrDefault(0)
        val screen = getRealScreenSize(context)
        val mcVersion = version.getVersionInfo()?.minecraftVersion ?: version.getVersionName()
        val config = version.getVersionConfig()

        val rendererOwnership = readRendererOwnership()
        val driverOwnership = readDriverOwnership()
        val resolutionOwnership = readResolutionOwnership(ramMb)

        return GraphicsDeviceProfile(
            gpuFamily = gpu.family,
            gpuName = gpu.displayName(),
            totalRamMb = ramMb,
            screenPixels = screen.width.toLong() * screen.height.toLong(),
            refreshRateHz = refreshRate(context),
            vulkanAvailable = runCatching { checkVulkanSupport(context.packageManager) }
                .getOrDefault(false),
            mcVersion = mcVersion,
            candidates = candidatesFor(version, mcVersion),
            rendererField = rendererOwnership,
            driverField = driverOwnership,
            resolutionField = resolutionOwnership,
            resolutionBaselinePercent = readResolutionBaseline(resolutionOwnership),
            thermal = thermalState(context),
            batterySaver = runCatching {
                context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            }.getOrDefault(false),
            slowSession = slowSession(context, version),
            rendererPinnedForVersion = config.renderer.isNotEmpty(),
            driverPinnedForVersion = config.driver.isNotEmpty(),
            resolutionPinnedForVersion =
                config.resolutionRatio in RESOLUTION_RATIO_MIN..RESOLUTION_RATIO_MAX
        )
    }

    /**
     * 这个构建里的全部渲染器，以及它们对目标版本可不可用。
     *
     * 可用 = 渲染器已经加载（内置或插件）+ 版本号在它声明的兼容范围内，
     * 和 GameLaunchFlow.checkRendererSupport 用的是同一对边界。
     */
    private fun candidatesFor(version: Version, mcVersion: String): List<RendererCandidate> =
        Renderers.getRenderers().map { renderer ->
            val loaded = runCatching { loadRenderer(renderer, version) }.getOrNull()
            val min = loaded?.getMinMCVersion()
            val max = loaded?.getMaxMCVersion()
            val inRange = (min == null || !mcVersion.isLowerVer(min)) &&
                    (max == null || !mcVersion.isBiggerVer(max))
            RendererCandidate(
                rendererId = renderer.getRendererId(),
                uniqueIdentifier = renderer.getUniqueIdentifier(),
                available = loaded != null && inRange
            )
        }

    /**
     * 全局渲染器设置归谁。首次推荐写的那个也算启动器的，不算用户的。
     */
    private fun readRendererOwnership(): FieldSnapshot<String> {
        val mmkv = launcherMMKV()
        val current = RendererSettings.renderer.getValue()
        val field = FieldSnapshot(
            current = current,
            defaultValue = RendererSettings.renderer.defaultValue,
            lastAutomatic = mmkv.getString(LAST_RENDERER_KEY, null),
            launcherOwned = !mmkv.containsKey(RendererSettings.renderer.key) ||
                    RendererAutoFallback.isAutoPicked(current)
        )
        //用户自己换过渲染器，就把我们记的自动值丢掉，以后不再碰
        if (!field.mayAutoTune) mmkv.removeValueForKey(LAST_RENDERER_KEY)
        return field
    }

    /**
     * 全局驱动设置归谁。默认就是内置 Turnip，所以正常情况下这条永远不用改。
     */
    private fun readDriverOwnership(): FieldSnapshot<String> {
        val mmkv = launcherMMKV()
        val field = FieldSnapshot(
            current = RendererSettings.vulkanDriver.getValue(),
            defaultValue = RendererSettings.vulkanDriver.defaultValue,
            lastAutomatic = mmkv.getString(LAST_DRIVER_KEY, null),
            launcherOwned = !mmkv.containsKey(RendererSettings.vulkanDriver.key)
        )
        if (!field.mayAutoTune) mmkv.removeValueForKey(LAST_DRIVER_KEY)
        return field
    }

    /**
     * 全局分辨率归谁。
     *
     * 低内存设备首次启动时，SettingsInitializer 会自己写 80，那是启动器的值不是用户的，
     * 所以在这条内存线以下、值正好是 80 的，照样算启动器所有。
     */
    private fun readResolutionOwnership(ramMb: Int): FieldSnapshot<Int> {
        val mmkv = launcherMMKV()
        val current = RendererSettings.resolutionRatio.getValue()
        val field = FieldSnapshot(
            current = current,
            defaultValue = RendererSettings.resolutionRatio.defaultValue,
            lastAutomatic = if (mmkv.containsKey(LAST_RESOLUTION_KEY)) {
                mmkv.getInt(LAST_RESOLUTION_KEY, current)
            } else null,
            launcherOwned = !mmkv.containsKey(RendererSettings.resolutionRatio.key) ||
                    (ramMb <= LOW_END_DEVICE_MAX_RAM_MB && current == LOW_END_RESOLUTION_RATIO)
        )
        if (!field.mayAutoTune) {
            mmkv.removeValueForKey(LAST_RESOLUTION_KEY)
            mmkv.removeValueForKey(RESOLUTION_BASELINE_KEY)
        }
        return field
    }

    /** 自动设置之前用户自己的分辨率；没记过就是现在的值 */
    private fun readResolutionBaseline(field: FieldSnapshot<Int>): Int =
        launcherMMKV().getInt(RESOLUTION_BASELINE_KEY, field.current)

    /**
     * 这个版本上一局的采样。按版本名匹配，和 DecisionEvaluator 认记录的方式一样。
     */
    private fun slowSession(context: Context, version: Version): SessionSignal? {
        val versionName = version.getVersionName()
        val session = LaunchRecord.all(context)
            .firstOrNull { it.finished && it.session != null && it.versionName == versionName }
            ?.session
            ?: return null
        return SessionSignal(
            samples = session.samples,
            fpsAvg = session.fpsAvg,
            slowSeconds = session.slowSeconds,
            chargingSamples = session.chargingSamples,
            hotSamples = session.hotSamples
        )
    }

    /**
     * 这一刻机器热到什么程度。
     *
     * 安卓 10 起有平台给的热状态；更老的版本只能读电池温度，而 38 度在打游戏时很常见，
     * 所以那种情况只记成中等过热，不压分辨率——宁可漏判，也不白白把画面压下去。
     */
    private fun thermalState(context: Context): ThermalState {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val status = context.getSystemService(PowerManager::class.java)
                ?.currentThermalStatus
                ?: PowerManager.THERMAL_STATUS_NONE
            return when {
                status >= PowerManager.THERMAL_STATUS_SEVERE -> ThermalState.SEVERE
                status >= PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.MODERATE
                else -> ThermalState.NONE
            }
        }
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return ThermalState.NONE
        val tenths = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (tenths != Int.MIN_VALUE && tenths >= HOT_BATTERY_TENTHS) {
            ThermalState.MODERATE
        } else ThermalState.NONE
    }

    /** 这块屏幕当前的刷新率 */
    private fun refreshRate(context: Context): Float {
        val manager = context.getSystemService(DisplayManager::class.java) ?: return DEFAULT_REFRESH_HZ
        val display = manager.getDisplay(Display.DEFAULT_DISPLAY) ?: return DEFAULT_REFRESH_HZ
        return display.mode?.refreshRate ?: DEFAULT_REFRESH_HZ
    }

    /**
     * 把算出来的值写进设置，并且记下这是自动写的。
     */
    private fun apply(recommendation: GraphicsRecommendation) {
        val mmkv = launcherMMKV()

        recommendation.rendererUniqueIdentifier?.let { id ->
            mmkv.putString(LAST_RENDERER_KEY, id)
            //照旧交给崩溃回退：自动挑的渲染器 90 秒内起不来画面就退回 Krypton
            RendererAutoFallback.rememberAutoPick(id)
            RendererSettings.renderer.save(id)
        }

        recommendation.driverId?.let { id ->
            mmkv.putString(LAST_DRIVER_KEY, id)
            RendererSettings.vulkanDriver.save(id)
        }

        recommendation.resolutionPercent?.let { percent ->
            if (!mmkv.containsKey(RESOLUTION_BASELINE_KEY)) {
                mmkv.putInt(RESOLUTION_BASELINE_KEY, RendererSettings.resolutionRatio.getValue())
            }
            mmkv.putInt(LAST_RESOLUTION_KEY, percent)
            RendererSettings.resolutionRatio.save(percent)
        }
    }
}
