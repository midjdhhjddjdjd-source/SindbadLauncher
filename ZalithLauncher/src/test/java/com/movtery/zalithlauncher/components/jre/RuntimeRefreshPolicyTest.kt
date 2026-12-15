package com.movtery.zalithlauncher.components.jre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 移植自 MojoLauncher 的刷新规则测试：三天内不重复检查，版本不一致就重装。
 * 用临时目录和非生产数据，不联网。
 */
class RuntimeRefreshPolicyTest {

    @Test
    fun missingCheckTimeMeansRecheck() {
        assertTrue(RuntimeRefreshPolicy.shouldRecheck(-1L, 1_000_000L))
    }

    @Test
    fun freshCheckSkipsRecheck() {
        val now = 1_000_000L
        assertFalse(RuntimeRefreshPolicy.shouldRecheck(now - 60L, now))
        assertFalse(RuntimeRefreshPolicy.shouldRecheck(now - RuntimeRefreshPolicy.RECHECK_INTERVAL_SECONDS + 1, now))
    }

    @Test
    fun staleCheckRechecks() {
        val now = 1_000_000L
        assertTrue(RuntimeRefreshPolicy.shouldRecheck(now - RuntimeRefreshPolicy.RECHECK_INTERVAL_SECONDS, now))
    }

    @Test
    fun nothingToDoWhenVersionMatchesAndCheckIsFresh() {
        val now = 1_000_000L
        assertFalse(RuntimeRefreshPolicy.needsInstall("17.0.21.1", "17.0.21.1", now - 10, now))
    }

    @Test
    fun installsWhenNotInstalledOrVersionChanged() {
        val now = 1_000_000L
        assertTrue(RuntimeRefreshPolicy.needsInstall(null, "17.0.21.1", now - 10, now))
        assertTrue(RuntimeRefreshPolicy.needsInstall("17.0.20.0", "17.0.21.1", now - 10, now))
    }

    @Test
    fun staleCheckWithMatchingVersionTriggersOneMoreLook() {
        val now = 1_000_000L
        assertTrue(
            RuntimeRefreshPolicy.needsInstall(
                "17.0.21.1",
                "17.0.21.1",
                now - RuntimeRefreshPolicy.RECHECK_INTERVAL_SECONDS - 1,
                now
            )
        )
    }

    @Test
    fun checkStoreRoundTripsAndDefaultsToMissing() {
        val dir = File.createTempFile("runtime-store-", "").let { it.delete(); it.mkdirs(); it }
        try {
            val store = RuntimeCheckStore(dir)
            assertEquals(-1L, store.read("Internal-17"))
            store.write("Internal-17", 12345L)
            assertEquals(12345L, store.read("Internal-17"))
            // 另一个运行时互不影响
            assertEquals(-1L, store.read("Internal-21"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun matchingInstalledRuntimeDoesNothingEvenWithAnExpiredTimestamp() {
        val now = 1_000_000L
        val stale = now - RuntimeRefreshPolicy.RECHECK_INTERVAL_SECONDS * 10
        assertEquals(
            LaunchDecision.NOTHING_TO_DO,
            RuntimeRefreshPolicy.decide("17.0.21.1", "17.0.21.1", stale, now)
        )
        // 没有时间戳也一样：已装的版本就是清单版本，不需要任何网络动作
        assertEquals(
            LaunchDecision.NOTHING_TO_DO,
            RuntimeRefreshPolicy.decide("17.0.21.1", "17.0.21.1", -1L, now)
        )
    }

    @Test
    fun installsWhenNothingIsInstalledOrThePinnedVersionDiffers() {
        val now = 1_000_000L
        assertEquals(LaunchDecision.INSTALL, RuntimeRefreshPolicy.decide(null, "17.0.21.1", now, now))
        assertEquals(LaunchDecision.INSTALL, RuntimeRefreshPolicy.decide("17.0.20.0", "17.0.21.1", now, now))
    }
}
