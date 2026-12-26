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

import com.movtery.zalithlauncher.utils.device.GpuFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [GraphicsPolicy] 的规则测试，纯 JVM，不碰 Android。
 */
class GraphicsPolicyTest {

    // ---- 显卡家族 ----

    @Test
    fun `adreno with vulkan prefers freedreno`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.ADRENO, vulkan = true)
        )

        assertEquals(GraphicsRendererIds.FREEDRENO, decision.rendererId)
        assertEquals(uid(GraphicsRendererIds.FREEDRENO), decision.rendererUniqueIdentifier)
    }

    @Test
    fun `adreno without vulkan falls back to mobileglues`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.ADRENO, vulkan = false)
        )

        assertEquals(GraphicsRendererIds.MOBILEGLUES, decision.rendererId)
    }

    @Test
    fun `adreno without vulkan or mobileglues falls back to kopper zink`() {
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = false,
                available = allRendererIds - GraphicsRendererIds.MOBILEGLUES
            )
        )

        assertEquals(GraphicsRendererIds.KOPPER_ZINK, decision.rendererId)
    }

    @Test
    fun `mali with vulkan prefers kopper zink`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.MALI, vulkan = true)
        )

        assertEquals(GraphicsRendererIds.KOPPER_ZINK, decision.rendererId)
    }

    @Test
    fun `mali without vulkan falls back to mobileglues`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.MALI, vulkan = false)
        )

        assertEquals(GraphicsRendererIds.MOBILEGLUES, decision.rendererId)
    }

    @Test
    fun `powervr prefers mobileglues`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.POWERVR, vulkan = true)
        )

        assertEquals(GraphicsRendererIds.MOBILEGLUES, decision.rendererId)
    }

    @Test
    fun `xclipse with vulkan prefers kopper zink`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.XCLIPSE, vulkan = true)
        )

        assertEquals(GraphicsRendererIds.KOPPER_ZINK, decision.rendererId)
    }

    @Test
    fun `xclipse without vulkan falls back to mobileglues`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.XCLIPSE, vulkan = false)
        )

        assertEquals(GraphicsRendererIds.MOBILEGLUES, decision.rendererId)
    }

    @Test
    fun `unknown family without vulkan never guesses`() {
        for (family in arrayOf(GpuFamily.UNKNOWN, GpuFamily.OTHER)) {
            val decision = GraphicsPolicy.decide(profile(family = family, vulkan = false))
            assertNull(decision.rendererId)
        }
    }

    @Test
    fun `unknown family never guesses, with or without vulkan`() {
        // 真机证据：模拟器 family=UNKNOWN + vulkan=true 时旧规则选了 Zink，JVM 退出 -1；
        // 同一版本不开策略能进主菜单。认不出显卡就保持用户当前渲染器。
        for (family in arrayOf(GpuFamily.UNKNOWN, GpuFamily.OTHER)) {
            for (vulkan in arrayOf(true, false)) {
                val decision = GraphicsPolicy.decide(profile(family = family, vulkan = vulkan))
                assertNull(decision.rendererId)
            }
        }
    }

    // ---- 可用性 ----

    @Test
    fun `no usable renderer leaves the user choice alone`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.ADRENO, vulkan = true, available = emptySet())
        )

        assertNull(decision.rendererId)
        assertNull(decision.rendererUniqueIdentifier)
    }

    @Test
    fun `a renderer outside its version range is skipped for the next one`() {
        //26.4 超出了 Freedreno 声明的最高版本，调用方会把它标成不可用，规则往下走一个
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = true,
                available = allRendererIds - GraphicsRendererIds.FREEDRENO
            )
        )

        assertEquals(GraphicsRendererIds.MOBILEGLUES, decision.rendererId)
    }

    // ---- 热与省电 ----

    @Test
    fun `severe thermal caps resolution at 70 percent`() {
        val decision = GraphicsPolicy.decide(
            profile(ramMb = 8192, thermal = ThermalState.SEVERE)
        )

        assertEquals(70, decision.resolutionPercent)
    }

    @Test
    fun `moderate thermal changes nothing`() {
        val decision = GraphicsPolicy.decide(
            profile(ramMb = 8192, thermal = ThermalState.MODERATE)
        )

        assertNull(decision.resolutionPercent)
    }

    @Test
    fun `no thermal signal changes nothing`() {
        val decision = GraphicsPolicy.decide(
            profile(ramMb = 8192, thermal = ThermalState.NONE)
        )

        assertNull(decision.resolutionPercent)
    }

    @Test
    fun `battery saver returns 60 percent before anything else`() {
        val decision = GraphicsPolicy.decide(
            profile(ramMb = 8192, batterySaver = true, thermal = ThermalState.SEVERE)
        )

        assertEquals(60, decision.resolutionPercent)
    }

    @Test
    fun `battery saver beats a high tier and a small screen`() {
        val decision = GraphicsPolicy.decide(
            profile(ramMb = 8192, screenPixels = 2_073_600L, refreshRateHz = 60f, batterySaver = true)
        )

        assertEquals(60, decision.resolutionPercent)
    }

    // ---- 档位 ----

    @Test
    fun `ram tiers use the 3072 and 6144 boundaries`() {
        assertEquals(GraphicsTier.UNKNOWN, GraphicsPolicy.tierFromRam(0))
        assertEquals(GraphicsTier.LOW, GraphicsPolicy.tierFromRam(3071))
        assertEquals(GraphicsTier.MID, GraphicsPolicy.tierFromRam(3072))
        assertEquals(GraphicsTier.MID, GraphicsPolicy.tierFromRam(6143))
        assertEquals(GraphicsTier.HIGH, GraphicsPolicy.tierFromRam(6144))
    }

    @Test
    fun `score tiers use the 150 and 600 boundaries`() {
        assertEquals(GraphicsTier.LOW, GraphicsPolicy.tierFromScore(149))
        assertEquals(GraphicsTier.MID, GraphicsPolicy.tierFromScore(150))
        assertEquals(GraphicsTier.MID, GraphicsPolicy.tierFromScore(599))
        assertEquals(GraphicsTier.HIGH, GraphicsPolicy.tierFromScore(600))
    }

    @Test
    fun `a stored score wins over the ram tier`() {
        val decision = GraphicsPolicy.decide(
            profile(ramMb = 2048, benchmarkScore = 900)
        )

        assertEquals(GraphicsTier.HIGH, decision.tier)
        assertEquals(TierSource.BENCHMARK, decision.tierSource)
    }

    @Test
    fun `without a score the ram tier decides`() {
        val decision = GraphicsPolicy.decide(profile(ramMb = 4096))

        assertEquals(GraphicsTier.MID, decision.tier)
        assertEquals(TierSource.RAM, decision.tierSource)
    }

    @Test
    fun `dropping one tier stops at low`() {
        assertEquals(GraphicsTier.MID, GraphicsPolicy.dropOneTier(GraphicsTier.HIGH))
        assertEquals(GraphicsTier.LOW, GraphicsPolicy.dropOneTier(GraphicsTier.MID))
        assertEquals(GraphicsTier.LOW, GraphicsPolicy.dropOneTier(GraphicsTier.LOW))
        assertEquals(GraphicsTier.LOW, GraphicsPolicy.dropOneTier(GraphicsTier.UNKNOWN))
    }

    // ---- 分辨率 ----

    @Test
    fun `low tier starts at 70 mid at 85 and high at 100`() {
        assertEquals(70, GraphicsPolicy.decide(profile(ramMb = 2048)).resolutionPercent)
        assertEquals(85, GraphicsPolicy.decide(profile(ramMb = 4096)).resolutionPercent)
        assertNull(GraphicsPolicy.decide(profile(ramMb = 8192)).resolutionPercent)
    }

    @Test
    fun `a large screen costs ten points and a medium one five`() {
        assertEquals(
            75,
            GraphicsPolicy.decide(profile(ramMb = 4096, screenPixels = 4_000_000L))
                .resolutionPercent
        )
        assertEquals(
            80,
            GraphicsPolicy.decide(profile(ramMb = 4096, screenPixels = 2_500_000L))
                .resolutionPercent
        )
    }

    @Test
    fun `a high refresh screen costs five points below the high tier`() {
        assertEquals(
            80,
            GraphicsPolicy.decide(profile(ramMb = 4096, refreshRateHz = 120f)).resolutionPercent
        )
        assertNull(
            GraphicsPolicy.decide(profile(ramMb = 8192, refreshRateHz = 120f)).resolutionPercent
        )
    }

    @Test
    fun `penalties never push the result below 60`() {
        assertEquals(
            60,
            GraphicsPolicy.decide(
                profile(ramMb = 2048, screenPixels = 4_000_000L, refreshRateHz = 144f)
            ).resolutionPercent
        )
    }

    @Test
    fun `the automatic value never exceeds the user baseline`() {
        //低内存机器首次启动写的 80 是启动器自己的值，可以往下调，但不能被拉到 100
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 8192,
                resolution = FieldSnapshot(
                    current = 80,
                    defaultValue = 100,
                    launcherOwned = true
                ),
                baseline = 80
            )
        )

        assertNull(decision.resolutionPercent)
    }

    @Test
    fun `a low tier may still go below the launcher baseline`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 2048,
                resolution = FieldSnapshot(
                    current = 80,
                    defaultValue = 100,
                    launcherOwned = true
                ),
                baseline = 80
            )
        )

        assertEquals(70, decision.resolutionPercent)
    }

    @Test
    fun `resolution goes back up to the baseline once the reason is gone`() {
        //省电模式那一局写到 60，这次不省电了，应该回到用户自己的 100 以下那一档
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 4096,
                resolution = FieldSnapshot(
                    current = 60,
                    defaultValue = 100,
                    lastAutomatic = 60
                ),
                baseline = 100
            )
        )

        assertEquals(85, decision.resolutionPercent)
    }

    // ---- 归属 ----

    @Test
    fun `a renderer the user changed is never overwritten`() {
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = true,
                renderer = FieldSnapshot(
                    current = uid(GraphicsRendererIds.KOPPER_ZINK),
                    defaultValue = "",
                    launcherOwned = false
                )
            )
        )

        assertNull(decision.rendererUniqueIdentifier)
    }

    @Test
    fun `a resolution the user changed is never overwritten`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 2048,
                resolution = FieldSnapshot(
                    current = 90,
                    defaultValue = 100,
                    launcherOwned = false
                )
            )
        )

        assertNull(decision.resolutionPercent)
    }

    @Test
    fun `a field pinned for this version is left alone`() {
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = true,
                ramMb = 2048,
                rendererPinned = true,
                resolutionPinned = true
            )
        )

        assertNull(decision.rendererUniqueIdentifier)
        assertNull(decision.resolutionPercent)
    }

    @Test
    fun `a value the policy wrote itself may be changed again`() {
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = false,
                renderer = FieldSnapshot(
                    current = uid(GraphicsRendererIds.KOPPER_ZINK),
                    defaultValue = "",
                    lastAutomatic = uid(GraphicsRendererIds.KOPPER_ZINK)
                )
            )
        )

        assertEquals(GraphicsRendererIds.MOBILEGLUES, decision.rendererId)
    }

    // ---- 上一局慢 ----

    @Test
    fun `a slow session drops one tier for the next launch`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 4096,
                slow = SessionSignal(samples = 60, fpsAvg = 18, slowSeconds = 20)
            )
        )

        assertEquals(GraphicsTier.LOW, decision.tier)
        assertEquals(TierSource.SESSION_DROP, decision.tierSource)
        assertEquals(70, decision.resolutionPercent)
    }

    @Test
    fun `a slow session caused by charging or heat is not evidence`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 4096,
                slow = SessionSignal(
                    samples = 60,
                    fpsAvg = 18,
                    slowSeconds = 20,
                    chargingSamples = 40
                )
            )
        )

        assertEquals(GraphicsTier.MID, decision.tier)
        assertEquals(TierSource.RAM, decision.tierSource)
        assertEquals(85, decision.resolutionPercent)
    }

    @Test
    fun `a session with too few samples is not evidence`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 4096,
                slow = SessionSignal(samples = 3, fpsAvg = 12, slowSeconds = 3)
            )
        )

        assertEquals(GraphicsTier.MID, decision.tier)
    }

    @Test
    fun `a good session keeps the tier`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 4096,
                slow = SessionSignal(samples = 60, fpsAvg = 55, slowSeconds = 0)
            )
        )

        assertEquals(GraphicsTier.MID, decision.tier)
    }

    @Test
    fun `the tier never drops twice`() {
        val decision = GraphicsPolicy.decide(
            profile(
                ramMb = 2048,
                slow = SessionSignal(samples = 60, fpsAvg = 10, slowSeconds = 50)
            )
        )

        assertEquals(GraphicsTier.LOW, decision.tier)
        assertEquals(70, decision.resolutionPercent)
    }

    // ---- 驱动 ----

    @Test
    fun `freedreno on vulkan asks for the built-in turnip driver`() {
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = true,
                driver = FieldSnapshot(
                    current = "com.example.driver",
                    defaultValue = GraphicsPolicy.TURNIP_DRIVER_ID,
                    launcherOwned = true
                )
            )
        )

        assertEquals(GraphicsPolicy.TURNIP_DRIVER_ID, decision.driverId)
    }

    @Test
    fun `other renderers leave the driver alone`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.MALI, vulkan = true)
        )

        assertNull(decision.driverId)
    }

    @Test
    fun `a driver the user picked is never overwritten`() {
        val decision = GraphicsPolicy.decide(
            profile(
                family = GpuFamily.ADRENO,
                vulkan = true,
                driver = FieldSnapshot(
                    current = "com.example.driver",
                    defaultValue = GraphicsPolicy.TURNIP_DRIVER_ID,
                    launcherOwned = false
                )
            )
        )

        assertNull(decision.driverId)
    }

    @Test
    fun `the log line names the family the tier and every field it touches`() {
        val decision = GraphicsPolicy.decide(
            profile(family = GpuFamily.ADRENO, vulkan = true, ramMb = 2048)
        )

        assertTrue(decision.logLine.contains("family=ADRENO"))
        assertTrue(decision.logLine.contains("tier=LOW"))
        assertTrue(decision.logLine.contains("renderer=${GraphicsRendererIds.FREEDRENO}"))
        assertTrue(decision.logLine.contains("resolution=70"))
        assertFalse(decision.isEmpty)
    }

    // ---- 测试脚手架 ----

    private fun uid(rendererId: String): String = "uid:$rendererId"

    private val allRendererIds: Set<String> = setOf(
        GraphicsRendererIds.OPENGLES3,
        GraphicsRendererIds.OPENGLES2,
        GraphicsRendererIds.KOPPER_ZINK,
        GraphicsRendererIds.MOBILEGLUES,
        GraphicsRendererIds.VIRGL,
        GraphicsRendererIds.FREEDRENO,
        GraphicsRendererIds.PANFROST
    )

    private fun profile(
        family: GpuFamily = GpuFamily.ADRENO,
        vulkan: Boolean = true,
        ramMb: Int = 4096,
        screenPixels: Long = 2_073_600L,
        refreshRateHz: Float = 60f,
        thermal: ThermalState = ThermalState.NONE,
        batterySaver: Boolean = false,
        benchmarkScore: Int? = null,
        available: Set<String> = allRendererIds,
        renderer: FieldSnapshot<String> = FieldSnapshot(
            current = "",
            defaultValue = "",
            launcherOwned = true
        ),
        driver: FieldSnapshot<String> = FieldSnapshot(
            current = GraphicsPolicy.TURNIP_DRIVER_ID,
            defaultValue = GraphicsPolicy.TURNIP_DRIVER_ID,
            launcherOwned = true
        ),
        resolution: FieldSnapshot<Int> = FieldSnapshot(
            current = 100,
            defaultValue = 100,
            launcherOwned = true
        ),
        baseline: Int = 100,
        slow: SessionSignal? = null,
        rendererPinned: Boolean = false,
        driverPinned: Boolean = false,
        resolutionPinned: Boolean = false
    ): GraphicsDeviceProfile = GraphicsDeviceProfile(
        gpuFamily = family,
        gpuName = "Test GPU",
        totalRamMb = ramMb,
        screenPixels = screenPixels,
        refreshRateHz = refreshRateHz,
        vulkanAvailable = vulkan,
        mcVersion = "26.2",
        candidates = allRendererIds.map {
            RendererCandidate(rendererId = it, uniqueIdentifier = uid(it), available = it in available)
        },
        rendererField = renderer,
        driverField = driver,
        resolutionField = resolution,
        resolutionBaselinePercent = baseline,
        thermal = thermal,
        batterySaver = batterySaver,
        benchmarkScore = benchmarkScore,
        slowSession = slow,
        rendererPinnedForVersion = rendererPinned,
        driverPinnedForVersion = driverPinned,
        resolutionPinnedForVersion = resolutionPinned
    )
}
