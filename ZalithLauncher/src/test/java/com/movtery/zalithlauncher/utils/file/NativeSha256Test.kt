package com.movtery.zalithlauncher.utils.file

import com.movtery.zalithlauncher.components.jre.RuntimeDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Random

/**
 * 本地 SHA-256（`libfmhash.so`）与 Kotlin 实现的一致性、退回路径，以及两者的耗时对比。
 *
 * 跟 FmHashParityTest 一样由 CI 用宿主机的 `cargo build --release` 编出 .so 并通过
 * `FMHASH_LIB` 指过来；没设这个变量时跳过。
 */
class NativeSha256Test {

    private fun loadNativeOrSkip(): File {
        val libPath = System.getenv("FMHASH_LIB")
        if (System.getenv("CI") == "true") {
            assertTrue("FMHASH_LIB must be set in CI", !libPath.isNullOrBlank())
        } else {
            assumeTrue("FMHASH_LIB is not set, skipping the native check", !libPath.isNullOrBlank())
        }
        assertTrue("libfmhash could not be loaded from $libPath", NativeSha256.loadFrom(libPath!!))
        return File(libPath)
    }

    private fun tempFile(bytes: ByteArray): File {
        val file = File.createTempFile("sha256-parity-", ".bin")
        file.writeBytes(bytes)
        file.deleteOnExit()
        return file
    }

    @Test
    fun nativeAndKotlinAgree() {
        loadNativeOrSkip()
        val random = Random(20260901L)
        for (size in intArrayOf(0, 1, 63, 64, 65, 4096, 1 shl 20)) {
            val bytes = ByteArray(size).also { random.nextBytes(it) }
            val file = tempFile(bytes)
            val expected = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val native = NativeSha256.sha256(file)
                ?: throw AssertionError("the native path returned nothing for $size bytes")
            assertEquals("native and Kotlin disagree at $size bytes", expected, native)

            // 默认走 Kotlin；打开开关后必须给出同一个值
            assertEquals("RuntimeDigest must report the same value", expected, RuntimeDigest.sha256(file))
            System.setProperty("sindbad.native.sha256", "true")
            try {
                assertEquals("the opt-in native path must agree too", expected, RuntimeDigest.sha256(file))
            } finally {
                System.clearProperty("sindbad.native.sha256")
            }
        }
    }

    @Test
    fun unreadableFileFallsBackToNull() {
        loadNativeOrSkip()
        val missing = File(System.getProperty("java.io.tmpdir"), "sha256-missing-${System.nanoTime()}.bin")
        assertNull("a missing file must return null so the caller uses the Kotlin path", NativeSha256.sha256(missing))
    }

    @Test
    fun nativeIsOffByDefault() {
        assertTrue("native must stay opt-in until it is evidenced", !NativeSha256.isEnabled())
    }

    /**
     * 冷/热分开记：CI 的页缓存没法真正清掉，所以“冷”只是文件刚写完的第一次读取，
     * 只能说明 JNI + 读文件的开销量级；真机的冷缓存数字要在设备上量。
     * 吞吐量只做诊断，不当门槛——CI 是共享机器，门槛会让噪声决定构建结果。
     */
    @Test
    fun benchmarkAgainstKotlin() {
        val lib = loadNativeOrSkip()
        val size = 32 * 1024 * 1024
        val bytes = ByteArray(size).also { Random(7L).nextBytes(it) }
        val file = tempFile(bytes)
        val mb = size / (1024.0 * 1024.0)

        val coldKotlin = time { RuntimeDigest.sha256Kotlin(file) }
        val coldNative = time { NativeSha256.sha256(file) }
        val warmKotlin = (1..5).map { time { RuntimeDigest.sha256Kotlin(file) } }.sorted()
        val warmNative = (1..5).map { time { NativeSha256.sha256(file) } }.sorted()

        println(
            "[sha256-bench] lib=$lib size=${size / (1024 * 1024)}MiB " +
                "cold: kotlin=${"%.1f".format(mb / coldKotlin * 1000)}MB/s (${coldKotlin}ms) " +
                "native=${"%.1f".format(mb / coldNative * 1000)}MB/s (${coldNative}ms); " +
                "warm median: kotlin=${warmKotlin[2]}ms native=${warmNative[2]}ms"
        )
    }

    private fun time(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }
}
