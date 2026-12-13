package com.movtery.zalithlauncher.debug

import com.movtery.zalithlauncher.game.version.mod.ModFingerprints
import com.movtery.zalithlauncher.game.version.mod.computeModFingerprintsKotlin
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.file.NativeFmHash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Random

/**
 * 只有调试版才有的基准测试。
 *
 * 同一个 APK、同一台设备、同一批文件，先跑 Kotlin 路径再跑本地路径，
 * 这样比较的是实现本身，而不是设备或文件差异。
 */
object FmHashBench {
    private const val CORPUS_FILES = 24
    private const val CORPUS_FILE_BYTES = 4 * 1024 * 1024
    private const val MAX_REAL_MODS = 200

    suspend fun run(onProgress: suspend (String) -> Unit = {}): List<String> = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        val nativeAvailable = NativeFmHash.isAvailable()
        lines += if (nativeAvailable) "libfmhash: loaded" else "libfmhash: NOT available, Kotlin path only"
        onProgress(lines.joinToString("\n"))

        val corpus = buildCorpus()
        val totalBytes = corpus.sumOf { it.length() }
        lines += "corpus: ${corpus.size} files, ${totalBytes / (1024L * 1024L)} MiB"
        onProgress(lines.joinToString("\n"))

        // 预热页缓存，别让第一个跑的吃亏
        corpus.forEach { computeModFingerprintsKotlin(it) }

        val kotlinFingerprints = corpus.map { computeModFingerprintsKotlin(it) }
        val kotlinNs = measure { corpus.forEach { computeModFingerprintsKotlin(it) } }
        lines += "kotlin: ${formatMs(kotlinNs)} (${throughput(totalBytes, kotlinNs)})"
        onProgress(lines.joinToString("\n"))

        if (!nativeAvailable) return@withContext lines

        val nativeFingerprints = corpus.mapNotNull { NativeFmHash.fingerprints(it) }
        val nativeNs = measure { corpus.forEach { NativeFmHash.fingerprints(it) } }
        lines += "native: ${formatMs(nativeNs)} (${throughput(totalBytes, nativeNs)})"
        lines += "speedup: %.2fx".format(kotlinNs.toDouble() / nativeNs.toDouble().coerceAtLeast(1.0))
        lines += "identical output: ${sameFingerprints(kotlinFingerprints, nativeFingerprints)}"
        onProgress(lines.joinToString("\n"))
        lines
    }

    private fun sameFingerprints(
        kotlin: List<ModFingerprints>,
        native: List<ModFingerprints>
    ): Boolean {
        if (kotlin.size != native.size) return false
        return kotlin.indices.all { index ->
            kotlin[index].sha1 == native[index].sha1 && kotlin[index].murmur2 == native[index].murmur2
        }
    }

    private inline fun measure(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return System.nanoTime() - start
    }

    private fun formatMs(nanos: Long): String = "%.0f ms".format(nanos / 1_000_000.0)

    private fun throughput(bytes: Long, nanos: Long): String {
        val seconds = nanos / 1_000_000_000.0
        if (seconds <= 0.0) return "n/a"
        return "%.1f MiB/s".format(bytes / (1024.0 * 1024.0) / seconds)
    }

    /**
     * 有真实模组就用真实的（最接近用户实际场景），没有就生成一份固定的合成语料。
     */
    private fun buildCorpus(): List<File> {
        realModFiles().takeIf { it.isNotEmpty() }?.let { return it }

        val dir = File(PathManager.DIR_CACHE, "fmhash-bench").apply { if (!exists()) mkdirs() }
        val existing = dir.listFiles()?.filter { it.isFile }.orEmpty()
        if (existing.size >= CORPUS_FILES) return existing

        val random = Random(20261213L)
        val buffer = ByteArray(CORPUS_FILE_BYTES)
        repeat(CORPUS_FILES) { index ->
            random.nextBytes(buffer)
            for (position in buffer.indices step 131) {
                buffer[position] = " \t\n\r"[position % 4].code.toByte()
            }
            File(dir, "bench-$index.bin").writeBytes(buffer)
        }
        return dir.listFiles()?.filter { it.isFile }.orEmpty()
    }

    private fun realModFiles(): List<File> {
        val versions = File(PathManager.DIR_GAME, "versions")
        if (!versions.isDirectory) return emptyList()

        return versions.listFiles().orEmpty()
            .map { File(it, "mods") }
            .filter { it.isDirectory }
            .flatMap { mods ->
                mods.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".jar") }
            }
            .take(MAX_REAL_MODS)
    }
}
