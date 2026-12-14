package com.movtery.zalithlauncher.utils.file

import com.movtery.zalithlauncher.game.version.mod.ModFingerprints
import java.io.File
import java.nio.ByteBuffer

/**
 * 模组指纹的本地实现（`rust/fmhash`）。
 *
 * 一次 mmap 同时算出 SHA-1 和 CurseForge 的 MurmurHash2；Kotlin 版本要读两遍文件，
 * 并且对每个字节各跑一遍循环。库没打进当前 ABI 或加载失败时，调用方会退回 Kotlin 实现。
 */
object NativeFmHash {
    private const val LIB_NAME = "fmhash"

    /** 20 字节 SHA-1 + 8 字节大端 MurmurHash2 */
    private const val RESULT_SIZE = 28

    @Volatile
    private var available: Boolean? = null

    fun isAvailable(): Boolean {
        available?.let { return it }
        synchronized(this) {
            available?.let { return it }
            val loaded = runCatching { System.loadLibrary(LIB_NAME) }.isSuccess
            available = loaded
            return loaded
        }
    }

    /** 仅供 JVM 单元测试使用：直接加载指定路径的 libfmhash.so */
    fun loadFrom(path: String): Boolean = synchronized(this) {
        val loaded = runCatching { System.load(path) }.isSuccess
        available = loaded
        loaded
    }

    /**
     * 计算一个文件的指纹
     * @return 库不可用、或文件读不了时返回 null，调用方需要退回 Kotlin 实现
     */
    fun fingerprints(file: File): ModFingerprints? {
        if (!isAvailable()) return null

        val out = ByteArray(RESULT_SIZE)
        val ok = runCatching { compute(file.absolutePath, out) }.getOrDefault(false)
        if (!ok) return null

        val sha1 = buildString(40) {
            for (index in 0 until 20) {
                append("%02x".format(out[index]))
            }
        }
        val murmur2 = ByteBuffer.wrap(out, 20, 8).long and 0xFFFFFFFFL
        return ModFingerprints(sha1 = sha1, murmur2 = murmur2)
    }

    private external fun compute(path: String, out: ByteArray): Boolean
}
