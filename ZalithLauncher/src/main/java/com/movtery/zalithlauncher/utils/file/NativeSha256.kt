package com.movtery.zalithlauncher.utils.file

import java.io.File

/**
 * 运行库包的本地 SHA-256 实现（`rust/fmhash`）。
 *
 * 一次 mmap 直接算完整个文件；Kotlin 版本要把文件读进 64 KiB 缓冲区再逐块喂给
 * MessageDigest，多一次拷贝。库没打进当前 ABI、加载失败或读不了文件时，
 * 调用方一律退回 Kotlin 实现，校验结论不受影响。
 */
object NativeSha256 {
    private const val LIB_NAME = "fmhash"
    private const val RESULT_SIZE = 32

    /**
     * 默认不开：本地实现现在只用于测量，正式校验还走 Kotlin。
     * 等拿到正确的对比数据和真机结果再由上层决定是否默认启用。
     */
    fun isEnabled(): Boolean = System.getProperty(ENABLE_PROPERTY) == "true"

    private const val ENABLE_PROPERTY = "sindbad.native.sha256"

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
     * 计算一个文件的 SHA-256
     * @return 库不可用、或文件读不了时返回 null，调用方需要退回 Kotlin 实现
     */
    fun sha256(file: File): String? {
        if (!isAvailable()) return null

        val out = ByteArray(RESULT_SIZE)
        val ok = runCatching { hash(file.absolutePath, out) }.getOrDefault(false)
        if (!ok) return null

        return buildString(RESULT_SIZE * 2) {
            for (byte in out) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }

    private val HEX = "0123456789abcdef".toCharArray()

    private external fun hash(path: String, out: ByteArray): Boolean
}
