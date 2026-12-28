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

package com.movtery.zalithlauncher.components.jre

import java.io.File
import java.security.MessageDigest

/**
 * 一个可下载的运行时包，以及解包前必须核对的大小和 SHA-256。
 */
data class RuntimePack(
    val fileName: String,
    val size: Long,
    val sha256: String
)

/**
 * 清单里的一个运行时。
 */
data class RuntimeEntry(
    val name: String,
    val assetPath: String,
    val version: String,
    val packs: Map<String, RuntimePack>
) {
    fun pack(fileName: String): RuntimePack? = packs[fileName]
}

/**
 * 按设备 ABI 匹配清单的结果。
 */
sealed class RuntimeResolution {
    data class Ready(
        val entry: RuntimeEntry,
        val universal: RuntimePack,
        val platform: RuntimePack
    ) : RuntimeResolution()

    data class Failure(
        val reason: Reason,
        val detail: String
    ) : RuntimeResolution()

    enum class Reason {
        /** 清单里没有这个运行时 */
        RUNTIME_NOT_IN_MANIFEST,

        /** 这个 ABI 我们根本发不了包（未知架构） */
        ARCH_NOT_SUPPORTED,

        /** 架构认识，但这个运行时没有为该架构发布包，例如 x86 没有 Java 25 */
        PACK_NOT_PUBLISHED
    }
}

/**
 * 固定清单的解析器。
 *
 * 格式（每行一条，`#` 开头是注释）：
 * ```
 * runtime <运行时名> <资源目录> <版本>
 * file <文件名> <字节数> <sha256>
 * ```
 * 只依赖标准库，方便在普通 JVM 单元测试里直接跑。
 */
object RuntimeManifest {
    const val UNIVERSAL: String = "universal.tar.xz"

    private const val RUNTIME_PREFIX = "runtime"
    private const val FILE_PREFIX = "file"

    fun parse(text: String): List<RuntimeEntry> {
        val entries = ArrayList<RuntimeEntry>()
        var name: String? = null
        var assetPath: String? = null
        var version: String? = null
        var packs = LinkedHashMap<String, RuntimePack>()

        fun flush() {
            val currentName = name ?: return
            entries.add(
                RuntimeEntry(
                    name = currentName,
                    assetPath = assetPath.orEmpty(),
                    version = version.orEmpty(),
                    packs = packs
                )
            )
            name = null
            assetPath = null
            version = null
            packs = LinkedHashMap()
        }

        text.lineSequence().forEachIndexed { index, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val parts = line.split(Regex("\\s+"))
            when (parts.first()) {
                RUNTIME_PREFIX -> {
                    require(parts.size == 4) { "manifest line ${index + 1}: runtime needs 4 fields" }
                    flush()
                    name = parts[1]
                    assetPath = parts[2]
                    version = parts[3]
                }

                FILE_PREFIX -> {
                    require(parts.size == 4) { "manifest line ${index + 1}: file needs 4 fields" }
                    require(name != null) { "manifest line ${index + 1}: file before any runtime" }
                    val pack = RuntimePack(
                        fileName = parts[1],
                        size = parts[2].toLongOrNull()
                            ?: throw IllegalArgumentException("manifest line ${index + 1}: bad size"),
                        sha256 = parts[3].lowercase()
                    )
                    require(pack.sha256.length == 64) { "manifest line ${index + 1}: sha256 must be 64 hex chars" }
                    packs[pack.fileName] = pack
                }

                else -> throw IllegalArgumentException("manifest line ${index + 1}: unknown record ${parts.first()}")
            }
        }
        flush()
        return entries
    }
}

/**
 * 设备 ABI 与包文件名的对应关系。
 *
 * 这里以前把 [Architecture.archAsString] 的短名（arm64）直接和设备 ABI（arm64-v8a）比较，
 * 两者永远不相等，下载模式因此一个运行时都装不上。ABI 只在这一处转换。
 */
object RuntimeAbi {
    fun packFileName(abi: String): String? = when (abi.trim().lowercase()) {
        "arm64-v8a", "arm64", "aarch64" -> "bin-arm64.tar.xz"
        "armeabi-v7a", "armeabi", "arm", "armv7", "armv7l" -> "bin-arm.tar.xz"
        "x86_64", "x86-64", "amd64" -> "bin-x86_64.tar.xz"
        "x86", "i386", "i686" -> "bin-x86.tar.xz"
        else -> null
    }
}

/**
 * 从清单里挑出某个运行时在本机架构上需要下载的两个包。
 */
object RuntimeResolver {
    /**
     * 清单里这个运行时有没有该 ABI 的包。
     *
     * 架构不认识时返回 false。下载模式以前只看设备 ABI 在不在 Build.SUPPORTED_ABIS 里，
     * 于是 x86 上把没有 bin-x86 包的 Java 25 当成可安装，一直下到 404 才失败。
     */
    fun supportsAbi(entry: RuntimeEntry, abi: String): Boolean {
        val packName = RuntimeAbi.packFileName(abi) ?: return false
        return entry.packs.containsKey(packName)
    }

    fun resolve(
        entries: List<RuntimeEntry>,
        runtimeName: String,
        abi: String
    ): RuntimeResolution {
        val entry = entries.firstOrNull { it.name == runtimeName }
            ?: return RuntimeResolution.Failure(
                RuntimeResolution.Reason.RUNTIME_NOT_IN_MANIFEST,
                runtimeName
            )
        val packName = RuntimeAbi.packFileName(abi)
            ?: return RuntimeResolution.Failure(
                RuntimeResolution.Reason.ARCH_NOT_SUPPORTED,
                abi
            )
        val universal = entry.packs[RuntimeManifest.UNIVERSAL]
            ?: return RuntimeResolution.Failure(
                RuntimeResolution.Reason.PACK_NOT_PUBLISHED,
                "${entry.name}/${RuntimeManifest.UNIVERSAL}"
            )
        val platform = entry.packs[packName]
            ?: return RuntimeResolution.Failure(
                RuntimeResolution.Reason.PACK_NOT_PUBLISHED,
                "${entry.name}/$packName"
            )
        return RuntimeResolution.Ready(entry, universal, platform)
    }
}

/**
 * 解包前对下载文件的核对结果。
 */
sealed class PackCheck {
    object Ok : PackCheck()
    data class SizeMismatch(val actual: Long, val expected: Long) : PackCheck()
    data class DigestMismatch(val actual: String, val expected: String) : PackCheck()
}

/**
 * 本地文件的 SHA-256 计算与核对。只依赖 java.security，可以在普通 JVM 测试里跑。
 */
object RuntimeDigest {
    private const val BUFFER = 64 * 1024

    /**
     * 先走本地实现（`rust/fmhash`，一次 mmap），库不可用或读失败时退回 Kotlin。
     * 两条路算的是同一份字节，核对结论不会因为走哪条路而变。
     */
    fun sha256(file: File): String {
        val native = com.movtery.zalithlauncher.utils.file.NativeSha256
        if (native.isEnabled()) {
            native.sha256(file)?.let { return it }
        }
        return sha256Kotlin(file)
    }

    fun sha256Kotlin(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun check(file: File, pack: RuntimePack): PackCheck {
        if (!file.isFile) return PackCheck.SizeMismatch(0L, pack.size)
        if (file.length() != pack.size) return PackCheck.SizeMismatch(file.length(), pack.size)
        val actual = sha256(file)
        return if (actual.equals(pack.sha256, ignoreCase = true)) {
            PackCheck.Ok
        } else {
            PackCheck.DigestMismatch(actual, pack.sha256)
        }
    }
}

/**
 * 什么时候需要安装：没装过，或者装的和清单里的版本不一样。
 */
object RuntimeInstallPolicy {
    fun needsInstall(installedVersion: String?, manifestVersion: String): Boolean {
        return installedVersion == null || installedVersion != manifestVersion
    }
}
