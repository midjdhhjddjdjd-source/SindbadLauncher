package com.movtery.zalithlauncher.components.jre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下载顺序的判定：先装 Java 再下游戏文件，已经有合适的运行时就不动网络。
 * 纯函数测试，不联网、不碰真实运行时。
 */
class JavaFirstPolicyTest {

    private val available = listOf("Internal-8" to 8, "Internal-17" to 17, "Internal-21" to 21, "Internal-25" to 25)

    @Test
    fun installsTheNearestRuntimeBeforeGameFilesWhenNoneIsInstalled() {
        val decision = JavaFirstPolicy.decide(17, emptyList(), bundledRuntimes = false, available = available)
        assertEquals(JavaFirstDecision.InstallFirst("Internal-17", 17), decision)
    }

    @Test
    fun picksTheNextRuntimeUpWhenTheExactOneIsNotAvailable() {
        val only = listOf("Internal-8" to 8, "Internal-21" to 21)
        val decision = JavaFirstPolicy.decide(17, emptyList(), bundledRuntimes = false, available = only)
        assertEquals(JavaFirstDecision.InstallFirst("Internal-21", 21), decision)
    }

    @Test
    fun doesNothingWhenASuitableRuntimeIsAlreadyInstalled() {
        val installed = listOf("Internal-21" to 21)
        assertEquals(
            JavaFirstDecision.NothingToDo,
            JavaFirstPolicy.decide(17, installed, bundledRuntimes = false, available = available)
        )
    }

    @Test
    fun doesNothingInABundledBuild() {
        assertEquals(
            JavaFirstDecision.NothingToDo,
            JavaFirstPolicy.decide(17, emptyList(), bundledRuntimes = true, available = available)
        )
    }

    @Test
    fun reportsUnavailableWhenNothingIsOldEnough() {
        val old = listOf("Internal-8" to 8)
        val decision = JavaFirstPolicy.decide(21, emptyList(), bundledRuntimes = false, available = old)
        assertTrue(decision is JavaFirstDecision.Unavailable)
        assertEquals(21, (decision as JavaFirstDecision.Unavailable).requiredMajor)
    }
}
