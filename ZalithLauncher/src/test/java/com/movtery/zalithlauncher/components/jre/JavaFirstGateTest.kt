package com.movtery.zalithlauncher.components.jre

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下载编排边界的测试：Java 一定要在游戏文件之前装好，
 * 装不上要在请求内容之前就明确失败，取消要原样传上去。
 */
class JavaFirstGateTest {

    private val available = listOf("Internal-8" to 8, "Internal-17" to 17, "Internal-21" to 21, "Internal-25" to 25)

    /** 只依赖标准库的 runBlocking，测试不需要把协程库拖进来 */
    private fun <T> runSuspending(block: suspend () -> T): T {
        var outcome: Result<T>? = null
        val latch = CountDownLatch(1)
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
            outcome = result
            latch.countDown()
        })
        latch.await()
        return outcome!!.getOrThrow()
    }


    @Test
    fun installsBeforeAnyContentRequest() = runSuspending {
        val events = mutableListOf<String>()
        val outcome = JavaFirstGate.run(
            requiredMajors = listOf(17),
            installed = emptyList(),
            bundled = false,
            available = available,
            install = { name -> events += "install:$name" }
        )
        events += "content"
        assertEquals(JavaFirstGate.Outcome.Installed("Internal-17", 17), outcome)
        assertEquals(listOf("install:Internal-17", "content"), events)
    }

    @Test
    fun failsBeforeContentWhenTheAbiHasNoRuntimeForTheRequiredJava() = runSuspending {
        // x86 上没有 Java 25 的包，内置列表里就只有 8/17/21
        val x86Available = listOf("Internal-8" to 8, "Internal-17" to 17, "Internal-21" to 21)
        val events = mutableListOf<String>()
        val outcome = JavaFirstGate.run(
            requiredMajors = listOf(25),
            installed = emptyList(),
            bundled = false,
            available = x86Available,
            install = { name -> events += "install:$name" }
        )
        events += "content"
        assertEquals(JavaFirstGate.Outcome.Unavailable(25), outcome)
        assertEquals(listOf("content"), events)
    }

    @Test
    fun aFailedInstallNeverReachesContent() = runSuspending {
        val events = mutableListOf<String>()
        var thrown: Throwable? = null
        try {
            JavaFirstGate.run(
                requiredMajors = listOf(17),
                installed = emptyList(),
                bundled = false,
                available = available,
                install = { throw IllegalStateException("verification failed") }
            )
            events += "content"
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue(thrown is IllegalStateException)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun cancellationPropagatesUnchangedAndStopsContent() = runSuspending {
        var thrown: Throwable? = null
        var contentReached = false
        try {
            JavaFirstGate.run(
                requiredMajors = listOf(17),
                installed = emptyList(),
                bundled = false,
                available = available,
                install = { throw CancellationException("user left the screen") }
            )
            contentReached = true
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue(thrown is CancellationException)
        assertTrue(!contentReached)
    }

    @Test
    fun anInstalledExplicitRuntimeIsLeftAlone() = runSuspending {
        var installed = false
        val outcome = JavaFirstGate.run(
            requiredMajors = listOf(17),
            installed = listOf("MyOwnJre" to 21),
            bundled = false,
            available = available,
            install = { installed = true }
        )
        assertEquals(JavaFirstGate.Outcome.Skipped, outcome)
        assertTrue(!installed)
    }

    @Test
    fun offlineBuildsNeverInstall() = runSuspending {
        var installed = false
        val outcome = JavaFirstGate.run(
            requiredMajors = listOf(21),
            installed = emptyList(),
            bundled = true,
            available = available,
            install = { installed = true }
        )
        assertEquals(JavaFirstGate.Outcome.Skipped, outcome)
        assertTrue(!installed)
    }

    @Test
    fun noJavaRequirementSkipsTheGate() = runSuspending {
        val outcome = JavaFirstGate.run(
            requiredMajors = emptyList(),
            installed = emptyList(),
            bundled = false,
            available = available,
            install = { throw AssertionError("must not install") }
        )
        assertEquals(JavaFirstGate.Outcome.Skipped, outcome)
    }
}
