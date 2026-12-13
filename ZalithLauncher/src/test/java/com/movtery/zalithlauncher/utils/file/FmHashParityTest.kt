package com.movtery.zalithlauncher.utils.file

import com.movtery.zalithlauncher.game.version.mod.computeModFingerprintsKotlin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * 本地实现（`libfmhash.so`）与 Kotlin 实现必须对同一个文件给出完全相同的指纹。
 *
 * 由 CI 在构建前用宿主机的 `cargo build --release` 编出 .so，再用 `FMHASH_LIB` 指过去；
 * 没设这个变量时跳过，方便本地没有 Rust 的人跑其它测试。
 */
class FmHashParityTest {

    @Test
    fun nativeAndKotlinAgreeOnCorpus(): Unit = runBlocking {
        val libPath = System.getenv("FMHASH_LIB")
        if (System.getenv("CI") == "true") {
            // CI 里绝不允许静默跳过：没给库路径就是构建配置错了
            assertTrue("FMHASH_LIB must be set in CI", !libPath.isNullOrBlank())
        } else {
            assumeTrue("FMHASH_LIB is not set, skipping the native parity check", !libPath.isNullOrBlank())
        }
        assertTrue("libfmhash could not be loaded from $libPath", NativeFmHash.loadFrom(libPath!!))

        val dir = File(System.getProperty("java.io.tmpdir"), "fmhash-parity-${System.nanoTime()}")
        assertTrue("could not create the corpus directory", dir.mkdirs())
        try {
            for ((name, bytes) in corpus()) {
                val file = File(dir, name).apply { writeBytes(bytes) }

                val expected = computeModFingerprintsKotlin(file)
                val actual = NativeFmHash.fingerprints(file)
                    ?: throw AssertionError("the native path returned nothing for $name")

                assertEquals("sha1 mismatch for $name", expected.sha1, actual.sha1)
                assertEquals("murmur2 mismatch for $name", expected.murmur2, actual.murmur2)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun corpus(): List<Pair<String, ByteArray>> {
        val random = Random(20261213L)
        val mixed = ByteArray(1 shl 20).also { random.nextBytes(it) }
        // 撒一些空白字节进去，确保跳过逻辑被覆盖到
        for (index in mixed.indices step 97) {
            mixed[index] = " \t\n\r"[index % 4].code.toByte()
        }

        return listOf(
            "empty.bin" to ByteArray(0),
            "whitespace-only.bin" to " \t\n\r  \n\t  ".toByteArray(),
            "ff.bin" to ByteArray(7) { 0xFF.toByte() },
            "one-byte.bin" to byteArrayOf(0x41),
            "three-bytes.bin" to byteArrayOf(0x41, 0x42, 0x43),
            "four-bytes.bin" to byteArrayOf(0x00, 0x01, 0x02, 0x03),
            "fifty-six.bin" to ByteArray(56) { 0x61 },
            "sixty-four.bin" to ByteArray(64) { 0x62 },
            "trailing-whitespace.bin" to "abc   ".toByteArray(),
            "leading-whitespace.bin" to "\n\n\tabc".toByteArray(),
            "all-skip-then-data.bin" to " \t\r\n\u0000\u0001\u0002\u0003".toByteArray(),
            "mixed-1mib.bin" to mixed
        )
    }
}
