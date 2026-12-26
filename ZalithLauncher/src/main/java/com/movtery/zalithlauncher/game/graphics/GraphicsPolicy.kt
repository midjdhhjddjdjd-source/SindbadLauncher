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

import com.movtery.zalithlauncher.game.diagnostics.SessionVerdict
import com.movtery.zalithlauncher.utils.device.GpuFamily

/**
 * 每次启动前，按这台机器和这个版本决定用哪个渲染器、哪个驱动、多高的分辨率。
 *
 * 整个文件是纯函数：输入是一个 [GraphicsDeviceProfile]，输出是一个 [GraphicsRecommendation]，
 * 不碰 Android、不读设置、不写设置。设备读数、渲染器是否可用、设置归谁所有，
 * 全部由调用方（[GraphicsPolicyLauncher]）填进 profile 里，这样规则本身能在本地单测里盯住。
 *
 * 规则出处是 TurtleLauncher 的 GraphicsTuning（逐行核对过，见
 * docs/auto-graphics-picker.md），换成我们自己的渲染器和两条改动：
 * 分辨率不超过用户自己设的值，以及一局打完之后按记录降一档。
 */
object GraphicsPolicy {
    /** 自动设置的分辨率下限和上限（百分比） */
    const val MIN_RESOLUTION_PERCENT = 60
    const val MAX_RESOLUTION_PERCENT = 100

    /** 严重过热时分辨率的上限 */
    const val SEVERE_THERMAL_CAP_PERCENT = 70

    /** 省电模式下直接给这个值，别的规则都不看了 */
    const val BATTERY_SAVER_PERCENT = 60

    /** 内置 Turnip 驱动的 id，和 RendererSettings.vulkanDriver 的默认值同一个字符串 */
    const val TURNIP_DRIVER_ID = "default turnip"

    /** 跑分档位分界线：低于 150 是低档，低于 600 是中档，再高是高挡 */
    private const val LOW_SCORE = 150
    private const val MID_SCORE = 600

    /** 没有跑分时按物理内存分档：3072 MB 和 6144 MB 两条线 */
    private const val LOW_RAM_MB = 3072
    private const val MID_RAM_MB = 6144

    /** 屏幕像素和刷新率的惩罚线 */
    private const val LARGE_SCREEN_PIXELS = 3_700_000L
    private const val MEDIUM_SCREEN_PIXELS = 2_100_000L
    private const val HIGH_REFRESH_HZ = 120f
    private const val LARGE_SCREEN_PENALTY = 10
    private const val MEDIUM_SCREEN_PENALTY = 5
    private const val HIGH_REFRESH_PENALTY = 5

    /**
     * 按显卡家族给出的渲染器顺序，前面能用就用前面。
     *
     * 只写内置渲染器的 id（[GraphicsRendererIds]）；插件渲染器没有固定 id，
     * 所以永远不会被自动推荐，用户自己选了也不会被换掉。
     * @param vulkan 设备有没有 Vulkan
     */
    fun rendererPreference(family: GpuFamily, vulkan: Boolean): List<String> = when (family) {
        GpuFamily.ADRENO -> if (vulkan) {
            listOf(
                GraphicsRendererIds.FREEDRENO,
                GraphicsRendererIds.MOBILEGLUES,
                GraphicsRendererIds.KOPPER_ZINK
            )
        } else {
            listOf(GraphicsRendererIds.MOBILEGLUES, GraphicsRendererIds.KOPPER_ZINK)
        }

        GpuFamily.MALI -> if (vulkan) {
            listOf(GraphicsRendererIds.KOPPER_ZINK, GraphicsRendererIds.MOBILEGLUES)
        } else {
            listOf(GraphicsRendererIds.MOBILEGLUES)
        }

        GpuFamily.POWERVR -> listOf(
            GraphicsRendererIds.MOBILEGLUES,
            GraphicsRendererIds.KOPPER_ZINK
        )

        GpuFamily.XCLIPSE -> if (vulkan) {
            listOf(GraphicsRendererIds.KOPPER_ZINK, GraphicsRendererIds.MOBILEGLUES)
        } else {
            listOf(GraphicsRendererIds.MOBILEGLUES)
        }

        //OTHER 和 UNKNOWN 一样保守：认不出显卡就完全不猜，有没有 Vulkan 都一样。
        //证据：模拟器上 family=UNKNOWN、vulkan=true 时这条规则选了 Zink，JVM 直接退出
        //（run 51933219689），而同一个版本不开策略能正常进主菜单（run 51937422101）。
        //认不出来的时候保持用户当前的渲染器，比换到一个翻译层上安全。
        GpuFamily.OTHER, GpuFamily.UNKNOWN -> emptyList()
    }

    /**
     * 按显卡家族挑第一个装得上、又在这个版本兼容范围内的渲染器。
     * @return 没有能用的就返回 null，调用方保持用户原来的选择
     */
    fun chooseRenderer(profile: GraphicsDeviceProfile): RendererCandidate? {
        val byId = profile.candidates.associateBy { it.rendererId }
        return rendererPreference(profile.gpuFamily, profile.vulkanAvailable)
            .firstNotNullOfOrNull { id -> byId[id]?.takeIf { it.available } }
    }

    /**
     * 驱动的规则只有一条：Freedreno 配上 Vulkan 就用内置 Turnip，别的组合不动驱动。
     */
    fun driverFor(profile: GraphicsDeviceProfile, renderer: RendererCandidate?): String? =
        if (renderer?.rendererId == GraphicsRendererIds.FREEDRENO && profile.vulkanAvailable) {
            TURNIP_DRIVER_ID
        } else null

    /** 跑分档位 */
    fun tierFromScore(score: Int): GraphicsTier = when {
        score < LOW_SCORE -> GraphicsTier.LOW
        score < MID_SCORE -> GraphicsTier.MID
        else -> GraphicsTier.HIGH
    }

    /** 没有跑分时的内存档位 */
    fun tierFromRam(totalRamMb: Int): GraphicsTier = when {
        totalRamMb <= 0 -> GraphicsTier.UNKNOWN
        totalRamMb < LOW_RAM_MB -> GraphicsTier.LOW
        totalRamMb < MID_RAM_MB -> GraphicsTier.MID
        else -> GraphicsTier.HIGH
    }

    /** 降一档，最低到低档为止 */
    fun dropOneTier(tier: GraphicsTier): GraphicsTier = when (tier) {
        GraphicsTier.HIGH -> GraphicsTier.MID
        GraphicsTier.MID, GraphicsTier.UNKNOWN -> GraphicsTier.LOW
        GraphicsTier.LOW -> GraphicsTier.LOW
    }

    /** 档位对应的基础分辨率 */
    fun basePercent(tier: GraphicsTier): Int = when (tier) {
        GraphicsTier.LOW -> 70
        GraphicsTier.MID -> 85
        GraphicsTier.HIGH, GraphicsTier.UNKNOWN -> 100
    }

    /**
     * 这次的档位，以及它是从哪来的。
     *
     * 有跑分用跑分，没有就按内存；上一局慢得算数的话，再降一档。
     */
    fun tierOf(profile: GraphicsDeviceProfile): Pair<GraphicsTier, TierSource> {
        val score = profile.benchmarkScore
        val (tier, source) = if (score != null) {
            tierFromScore(score) to TierSource.BENCHMARK
        } else {
            tierFromRam(profile.totalRamMb) to TierSource.RAM
        }
        return if (profile.slowSession?.isSlowEvidence == true) {
            dropOneTier(tier) to TierSource.SESSION_DROP
        } else {
            tier to source
        }
    }

    /**
     * 这一局该给多少分辨率。
     *
     * 顺序和 Turtle 一致：省电模式先返回，然后档位、屏幕、刷新率、过热，最后夹到 60..100。
     * 和 Turtle 不同的地方：结果不超过用户自己设的值（[GraphicsDeviceProfile.resolutionBaselinePercent]），
     * 所以自动这条路只会往下走，不会把用户的 80 拉到 100。
     */
    fun resolutionPercentFor(profile: GraphicsDeviceProfile, tier: GraphicsTier): Int {
        if (profile.batterySaver) return BATTERY_SAVER_PERCENT

        val base = basePercent(tier)
        val screenPenalty = when {
            profile.screenPixels > LARGE_SCREEN_PIXELS -> LARGE_SCREEN_PENALTY
            profile.screenPixels > MEDIUM_SCREEN_PIXELS -> MEDIUM_SCREEN_PENALTY
            else -> 0
        }
        //高挡不扣刷新率：机器够快，高刷是它应得的
        val refreshPenalty =
            if (profile.refreshRateHz >= HIGH_REFRESH_HZ && tier != GraphicsTier.HIGH) {
                HIGH_REFRESH_PENALTY
            } else 0
        val thermalCap =
            if (profile.thermal == ThermalState.SEVERE) SEVERE_THERMAL_CAP_PERCENT
            else MAX_RESOLUTION_PERCENT

        val raw = minOf(base - screenPenalty - refreshPenalty, thermalCap)
            .coerceIn(MIN_RESOLUTION_PERCENT, MAX_RESOLUTION_PERCENT)
        return minOf(raw, profile.resolutionBaselinePercent)
            .coerceIn(MIN_RESOLUTION_PERCENT, MAX_RESOLUTION_PERCENT)
    }

    /**
     * 算出这一次要改什么。每个字段单独判断，用户自己动过的字段不碰。
     */
    fun decide(profile: GraphicsDeviceProfile): GraphicsRecommendation {
        val (tier, source) = tierOf(profile)

        val renderer = chooseRenderer(profile)
        val rendererToApply = renderer
            ?.takeIf { !profile.rendererPinnedForVersion }
            ?.takeIf { profile.rendererField.mayAutoTune }
            ?.takeIf { it.uniqueIdentifier != profile.rendererField.current }

        val driver = driverFor(profile, renderer)
        val driverToApply = driver
            ?.takeIf { !profile.driverPinnedForVersion }
            ?.takeIf { profile.driverField.mayAutoTune }
            ?.takeIf { it != profile.driverField.current }

        val resolution = resolutionPercentFor(profile, tier)
        val resolutionToApply = resolution
            .takeIf { !profile.resolutionPinnedForVersion }
            .takeIf { profile.resolutionField.mayAutoTune }
            ?.takeIf { it != profile.resolutionField.current }

        return GraphicsRecommendation(
            rendererId = rendererToApply?.rendererId,
            rendererUniqueIdentifier = rendererToApply?.uniqueIdentifier,
            driverId = driverToApply,
            resolutionPercent = resolutionToApply,
            tier = tier,
            tierSource = source,
            logLine = logLine(profile, tier, source, rendererToApply, driverToApply, resolutionToApply)
        )
    }

    private fun logLine(
        profile: GraphicsDeviceProfile,
        tier: GraphicsTier,
        source: TierSource,
        renderer: RendererCandidate?,
        driver: String?,
        resolution: Int?
    ): String = buildString {
        append("graphics policy: family=").append(profile.gpuFamily)
        append(" gpu=").append(profile.gpuName ?: "unknown")
        append(" vulkan=").append(profile.vulkanAvailable)
        append(" ramMb=").append(profile.totalRamMb)
        append(" pixels=").append(profile.screenPixels)
        append(" refresh=").append(profile.refreshRateHz)
        append(" thermal=").append(profile.thermal)
        append(" batterySaver=").append(profile.batterySaver)
        append(" mc=").append(profile.mcVersion)
        append(" tier=").append(tier).append('(').append(source).append(')')
        append(" renderer=").append(renderer?.rendererId ?: "keep")
        append(" driver=").append(driver ?: "keep")
        append(" resolution=").append(resolution ?: "keep")
    }
}

/** 内置渲染器的 id，和 RendererInterface.getRendererId() 一致 */
object GraphicsRendererIds {
    const val OPENGLES3 = "opengles3"
    const val OPENGLES2 = "opengles2"
    const val KOPPER_ZINK = "opengles3_desktopgl_zink_kopper"
    const val MOBILEGLUES = "opengles3_mobileglues"
    const val VIRGL = "gallium_virgl"
    const val FREEDRENO = "gallium_freedreno"
    const val PANFROST = "gallium_panfrost"
}

/**
 * 机器现在的热状态。中等过热只记下来，不影响分辨率；严重过热才压到 70。
 */
enum class ThermalState {
    NONE,
    MODERATE,
    SEVERE
}

/** 跑分/内存档位 */
enum class GraphicsTier {
    LOW,
    MID,
    HIGH,
    UNKNOWN
}

/** 这次的档位是从哪来的 */
enum class TierSource {
    BENCHMARK,
    RAM,
    SESSION_DROP
}

/**
 * 一个能用的渲染器
 * @param rendererId RendererInterface.getRendererId()，规则表按它匹配
 * @param uniqueIdentifier RendererInterface.getUniqueIdentifier()，写进设置的就是它
 * @param available 这个构建里装上了，而且目标版本在它的兼容范围内
 */
data class RendererCandidate(
    val rendererId: String,
    val uniqueIdentifier: String,
    val available: Boolean
)

/**
 * 一个设置项归谁所有。
 *
 * 只有还是默认值、还是启动器自己写的值，才允许自动改；用户亲手设过的值永远不动。
 * @param current 现在存着的值
 * @param lastAutomatic 上一次自动写进去的值，没写过就是 null
 * @param defaultValue 这个设置项的默认值
 * @param launcherOwned 现在的值是启动器自己写的（首次推荐、上次自动设置），不是用户写的
 */
data class FieldSnapshot<V>(
    val current: V,
    val defaultValue: V,
    val lastAutomatic: V? = null,
    val launcherOwned: Boolean = false
) {
    /** 这个字段能不能自动改 */
    val mayAutoTune: Boolean
        get() = launcherOwned || current == defaultValue ||
                (lastAutomatic != null && current == lastAutomatic)
}

/**
 * 上一局的采样汇总里跟判断有关的那几项
 */
data class SessionSignal(
    val samples: Int,
    val fpsAvg: Int,
    val slowSeconds: Int,
    val chargingSamples: Int = 0,
    val hotSamples: Int = 0
) {
    /** 这一局慢得算数：慢，而且不是边充电/发烫造成的 */
    val isSlowEvidence: Boolean
        get() = SessionVerdict.isSlow(samples, fpsAvg, slowSeconds) &&
                !SessionVerdict.isExcluded(samples, chargingSamples, hotSamples)
}

/**
 * 一次决策的全部输入
 * @param mcVersion 目标版本的版本号，只用来写日志
 * @param candidates 这个构建里的渲染器，以及它们对这个版本是否可用
 * @param rendererField 全局渲染器设置
 * @param driverField 全局 Vulkan 驱动设置
 * @param resolutionField 全局分辨率设置
 * @param resolutionBaselinePercent 用户自己设的分辨率，自动设置不会超过它
 * @param slowSession 这个版本上一局的采样，没有就是 null
 * @param rendererPinnedForVersion 这个版本自己钉住了渲染器
 */
data class GraphicsDeviceProfile(
    val gpuFamily: GpuFamily,
    val gpuName: String?,
    val totalRamMb: Int,
    val screenPixels: Long,
    val refreshRateHz: Float,
    val vulkanAvailable: Boolean,
    val mcVersion: String,
    val candidates: List<RendererCandidate>,
    val rendererField: FieldSnapshot<String>,
    val driverField: FieldSnapshot<String>,
    val resolutionField: FieldSnapshot<Int>,
    val resolutionBaselinePercent: Int,
    val thermal: ThermalState = ThermalState.NONE,
    val batterySaver: Boolean = false,
    val benchmarkScore: Int? = null,
    val slowSession: SessionSignal? = null,
    val rendererPinnedForVersion: Boolean = false,
    val driverPinnedForVersion: Boolean = false,
    val resolutionPinnedForVersion: Boolean = false
)

/**
 * 这一次要写进设置的值。null 表示这个字段不动。
 */
data class GraphicsRecommendation(
    val rendererId: String?,
    val rendererUniqueIdentifier: String?,
    val driverId: String?,
    val resolutionPercent: Int?,
    val tier: GraphicsTier,
    val tierSource: TierSource,
    val logLine: String
) {
    /** 三个字段一个都不用改 */
    val isEmpty: Boolean
        get() = rendererUniqueIdentifier == null && driverId == null && resolutionPercent == null
}
