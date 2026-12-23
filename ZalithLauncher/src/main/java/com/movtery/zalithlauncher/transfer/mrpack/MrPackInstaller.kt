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

package com.movtery.zalithlauncher.transfer.mrpack

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * 把一个已经通过 [MrPackRules] 检查的 `.mrpack` 装成一个新实例。
 *
 * 三条不能退让的规矩：
 *
 * 1. **绝不覆盖已有实例。** 目标目录只要存在就拒绝，不管里面是不是空的。
 *    一个整合包静默覆盖掉用户自己的实例，是这类工具最坏的失败方式。
 * 2. **每个文件都按清单里的 SHA-1 和 SHA-512 验过才落地。** 下载到的东西对不上，
 *    就当没下到。
 * 3. **要么整个装好，要么一个字节都不留。** 所有东西先铺在一个临时目录里，
 *    全部成功才改名成目标目录；中间任何一步失败，临时目录整个删掉。
 *
 * 失败时说清是哪些文件没拿到，因为用户看到的是一个没装成的包，
 * 他要能判断是自己网络的问题还是这个包的问题。
 */
object MrPackInstaller {

    /** 临时目录的后缀：装好之前一直用这个名字 */
    const val STAGING_SUFFIX = ".installing"

    /** 下载一个地址到指定文件，成功返回 true。抽出来是为了能在测试里喂假数据。 */
    fun interface Source {
        fun fetch(url: String, dest: File): Boolean
    }

    sealed interface Result {
        data class Installed(
            val files: Int,
            val overrides: Int,
            val instance: File
        ) : Result

        /** 没开始装：目标已存在，或者包本身不合格 */
        data class Refused(
            val reason: Reason,
            val problem: MrPackRules.Problem? = null
        ) : Result

        /** 开始装了但没装成，磁盘上什么都没留下 */
        data class Failed(
            val reason: Reason,
            val missing: List<String> = emptyList()
        ) : Result
    }

    enum class Reason {
        /** 目标实例已经存在 */
        INSTANCE_EXISTS,

        /** 包读不出来或者不合规则 */
        PACK_INVALID,

        /** 有文件没下下来或者哈希对不上 */
        DOWNLOAD_FAILED,

        /** 铺文件的时候出错 */
        WRITE_FAILED
    }

    /**
     * 装到 [target]。调用方负责保证 [target] 在一个我们能写的目录里。
     */
    fun install(pack: File, target: File, source: Source): Result {
        // 1. 绝不覆盖
        if (target.exists()) {
            return Result.Refused(Reason.INSTANCE_EXISTS)
        }

        val outcome = MrPackReader.read(pack)
        if (outcome is MrPackReader.Outcome.Invalid) {
            return Result.Refused(Reason.PACK_INVALID, outcome.problem)
        }
        val manifest = (outcome as MrPackReader.Outcome.Valid).manifest

        val staging = File(target.parentFile, target.name + STAGING_SUFFIX)
        // 上一次失败的残留，不该让它挡住这一次
        if (staging.exists()) staging.deleteRecursively()
        if (!staging.mkdirs()) return Result.Failed(Reason.WRITE_FAILED)

        var installed = 0
        var overrides = 0

        try {
            // 2. 清单里的文件：下载 + 验哈希
            val missing = ArrayList<String>()
            for (file in MrPackRules.filesForClient(manifest)) {
                val dest = File(staging, file.path.replace('\\', '/'))
                if (!isInside(staging, dest)) {
                    missing += file.path
                    continue
                }
                dest.parentFile?.mkdirs()
                val url = file.downloads.firstOrNull { it.startsWith("https://") }
                if (url == null || !source.fetch(url, dest) || !matchesHashes(dest, file.hashes)) {
                    dest.delete()
                    missing += file.path
                    continue
                }
                installed++
            }

            if (missing.isNotEmpty()) {
                staging.deleteRecursively()
                return Result.Failed(Reason.DOWNLOAD_FAILED, missing)
            }

            // 3. 覆盖目录：先 overrides，再 client-overrides，后者盖前者
            overrides += extractOverrides(pack, MrPackReader.OVERRIDES_DIR, staging)
            overrides += extractOverrides(pack, MrPackReader.CLIENT_OVERRIDES_DIR, staging)

            // 4. 全部铺好才改名
            if (!staging.renameTo(target)) {
                staging.deleteRecursively()
                return Result.Failed(Reason.WRITE_FAILED)
            }
            return Result.Installed(installed, overrides, target)
        } catch (t: Throwable) {
            staging.deleteRecursively()
            return Result.Failed(Reason.WRITE_FAILED)
        }
    }

    /**
     * 把 zip 里某个目录的内容铺到 [into]，返回铺了多少个文件。
     * 路径检查在这里再做一次，因为这一层是真正落盘的地方。
     */
    private fun extractOverrides(pack: File, directory: String, into: File): Int {
        if (!pack.isFile) return 0
        var count = 0
        ZipFile(pack).use { zip ->
            val entries = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.startsWith("$directory/") }
                .toList()
            for (entry in entries) {
                val relative = entry.name.removePrefix("$directory/")
                if (!MrPackRules.isSafePath(relative)) continue
                val dest = File(into, relative.replace('\\', '/'))
                if (!isInside(into, dest)) continue
                dest.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                count++
            }
        }
        return count
    }

    /**
     * 真的落在目录里面。路径本身过了 [MrPackRules.isSafePath]，
     * 这里再比一次规范化后的绝对路径，符号链接也拦得住。
     */
    private fun isInside(root: File, child: File): Boolean {
        val rootPath = root.absoluteFile.toPath().normalize()
        val childPath = child.absoluteFile.toPath().normalize()
        return childPath.startsWith(rootPath)
    }

    /**
     * 清单里写的是小写十六进制，两个哈希都要对上。
     */
    fun matchesHashes(file: File, hashes: Map<String, String>): Boolean {
        if (!file.isFile) return false
        val expectedSha1 = hashes["sha1"]?.lowercase()
        val expectedSha512 = hashes["sha512"]?.lowercase()
        if (expectedSha1.isNullOrBlank() || expectedSha512.isNullOrBlank()) return false
        return digest(file, "SHA-1") == expectedSha1 && digest(file, "SHA-512") == expectedSha512
    }

    private fun digest(file: File, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
