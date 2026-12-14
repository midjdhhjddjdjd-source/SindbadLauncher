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

package com.movtery.zalithlauncher.game.version.mod.check

import android.content.Context
import android.os.Build
import com.google.gson.annotations.SerializedName
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.VersionFolders
import com.movtery.zalithlauncher.utils.GSON
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File
import java.util.zip.ZipFile

private const val TAG = "ModCompatibilityCheck"

/** 内置黑名单文件名 */
private const val BLOCKLIST_ASSET = "mod_blocklist.json"

/**
 * 启动前检查模组能不能在这台手机上跑。
 *
 * 两类问题：
 * - 黑名单：已知在 Android 上必炸的模组，按文件名匹配，理由分几类，用字符串资源说明。
 * - 架构不符：模组里带的 .so 没有一个对得上手机的 ABI，装上去就是崩。
 *
 * 这里只负责找问题，不负责拦截：要不要继续启动由用户决定。
 */
object ModCompatibilityCheck {
    enum class Kind {
        /** 在黑名单里 */
        BLOCKED,
        /** 模组里的原生库架构和手机不符 */
        WRONG_ABI
    }

    /**
     * 一条问题
     * @param fileName 出问题的模组文件名
     * @param title 模组名字，黑名单里有就用黑名单的名字
     * @param kind 问题类型
     * @param detail 补充信息，架构不符时是模组里的架构列表
     * @param reason 黑名单的理由键，用于取字符串资源
     */
    data class Finding(
        val fileName: String,
        val title: String,
        val kind: Kind,
        val detail: String? = null,
        val reason: String? = null
    )

    private data class BlocklistEntry(
        @SerializedName("match") val match: String = "",
        @SerializedName("title") val title: String = "",
        @SerializedName("reason") val reason: String = ""
    )

    private data class Blocklist(
        @SerializedName("mods") val mods: List<BlocklistEntry> = emptyList()
    )

    @Volatile
    private var blocklist: List<BlocklistEntry>? = null

    /**
     * 检查这个版本的全部模组
     * @return 空列表表示没发现问题
     */
    fun check(context: Context, version: Version): List<Finding> {
        val modsDir = VersionFolders.MOD.getDir(version.getGameDir())
        if (!modsDir.isDirectory) return emptyList()

        val jars = modsDir.listFiles { file -> file.isFile && file.name.endsWith(".jar", true) }
            ?.sortedBy { it.name.lowercase() }
            ?: return emptyList()

        val list = loadBlocklist(context)
        val deviceAbis = Build.SUPPORTED_ABIS?.toSet().orEmpty()
        val findings = mutableListOf<Finding>()

        jars.forEach { jar ->
            val lowerName = jar.name.lowercase()
            val blocked = list.firstOrNull { lowerName.contains(it.match.lowercase()) }
            if (blocked != null) {
                findings.add(
                    Finding(
                        fileName = jar.name,
                        title = blocked.title.ifEmpty { jar.name },
                        kind = Kind.BLOCKED,
                        reason = blocked.reason
                    )
                )
            } else {
                //黑名单里的模组不再重复报架构问题
                val machines = readElfMachines(jar)
                if (machines.isNotEmpty() && deviceAbis.isNotEmpty() && machines.none { it in deviceAbis }) {
                    findings.add(
                        Finding(
                            fileName = jar.name,
                            title = jar.name,
                            kind = Kind.WRONG_ABI,
                            detail = machines.sorted().joinToString(", ")
                        )
                    )
                }
            }
        }

        if (findings.isNotEmpty()) {
            Logger.warning(TAG, "Mod check found ${findings.size} problem(s) in ${modsDir.absolutePath}")
        }
        return findings
    }

    private fun loadBlocklist(context: Context): List<BlocklistEntry> {
        blocklist?.let { return it }
        val loaded = runCatching {
            context.assets.open(BLOCKLIST_ASSET).bufferedReader().use { reader ->
                GSON.fromJson(reader, Blocklist::class.java)
            }.mods
        }.getOrElse {
            Logger.warning(TAG, "Failed to read the bundled mod blocklist", it)
            emptyList()
        }
        blocklist = loaded
        return loaded
    }

    /**
     * 读出 jar 里所有 .so 的目标架构，按 Android ABI 名字返回。
     * 一个原生库都没有的纯 Java 模组返回空列表，说明不用检查。
     */
    private fun readElfMachines(jar: File): Set<String> {
        val machines = mutableSetOf<String>()
        runCatching {
            ZipFile(jar).use { zip ->
                zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.endsWith(".so", true) }
                    .take(32)
                    .forEach { entry ->
                        zip.getInputStream(entry).use { input ->
                            val header = ByteArray(20)
                            var read = 0
                            while (read < header.size) {
                                val n = input.read(header, read, header.size - read)
                                if (n <= 0) break
                                read += n
                            }
                            if (read == header.size) {
                                elfMachineToAbi(header)?.let { machines.add(it) }
                            }
                        }
                    }
            }
        }.onFailure {
            Logger.warning(TAG, "Failed to read the native libraries of ${jar.name}", it)
        }
        return machines
    }

    /**
     * 从 ELF 头读出目标架构
     * 偏移：0x00 魔数，0x04 位数，0x12 机器类型（小端）
     */
    private fun elfMachineToAbi(header: ByteArray): String? {
        if (header.size < 20) return null
        val magic = header[0].toInt() and 0xFF
        val elf = header[1].toInt() and 0xFF
        val lf = header[2].toInt() and 0xFF
        if (magic != 0x7F || elf != 'E'.code || lf != 'L'.code || header[3].toInt() != 'F'.code) return null

        val littleEndian = header[5].toInt() == 1
        val machine = if (littleEndian) {
            (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
        } else {
            ((header[18].toInt() and 0xFF) shl 8) or (header[19].toInt() and 0xFF)
        }
        return when (machine) {
            183 -> "arm64-v8a"
            40 -> "armeabi-v7a"
            3 -> "x86"
            62 -> "x86_64"
            else -> null
        }
    }
}
