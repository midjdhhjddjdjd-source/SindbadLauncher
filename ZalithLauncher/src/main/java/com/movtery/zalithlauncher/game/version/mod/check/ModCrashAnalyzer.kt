/*
 * Zalith Launcher 2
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

import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

private const val TAG = "ModCrashAnalyzer"

/** 只读日志尾部这么多字节，崩溃日志通常几十 KB，读太多没意义还慢 */
private const val TAIL_BYTES = 512 * 1024

/** 最多报几个可疑模组，再多用户也看不过来 */
private const val MAX_SUSPECTS = 3

/**
 * 游戏崩溃之后，从崩溃报告和日志里找出是哪个模组的问题。
 *
 * 只认三种硬证据，宁可漏报也不乱报：
 * - 崩溃报告直接点名：Forge / NeoForge 的 `Suspected Mods:` 一行。
 * - 报错的那几行里出现了模组的 jar 文件名，或者 mixin 配置名里的模组 id。
 * - 报错的异常是 `NoClassDefFoundError` 这类，涉及的类真的存在于某个模组的 jar 里。
 *
 * 找不到证据就返回空列表，界面照旧显示普通崩溃页面。
 */
object ModCrashAnalyzer {

    /** 证据强度，决定界面上的解释文字 */
    enum class Evidence {
        /** 崩溃报告点名 */
        NAMED,
        /** 日志里出现了这个 jar */
        FILE,
        /** 崩溃的类在这个 jar 里 */
        CLASS
    }

    data class Suspect(
        val title: String,
        val jar: File,
        val evidence: Evidence
    )

    enum class Source {
        /** 读了游戏写的崩溃报告 */
        CRASH_REPORT,
        /** 只有启动器自己的日志 */
        LOG,
        /** 没东西可读 */
        NONE
    }

    data class Report(
        val suspects: List<Suspect> = emptyList(),
        val description: String? = null,
        val source: Source = Source.NONE
    ) {
        val hasSuspects: Boolean get() = suspects.isNotEmpty()
    }

    private data class ModFile(
        val file: File,
        val ids: Set<String>,
        val name: String
    )

    /**
     * 分析一次崩溃
     * @param gameDir 版本的游戏目录，模组在它下面的 mods 里
     * @param logFile 启动器写的游戏日志
     */
    fun analyze(gameDir: File?, logFile: File?): Report {
        val root = gameDir ?: return Report()
        val modsDir = File(root, "mods")
        if (!modsDir.isDirectory) return Report()

        val mods = indexMods(modsDir)
        if (mods.isEmpty()) return Report()

        val crashReport = newestCrashReport(root)
        val reportText = crashReport?.let { readTail(it) }.orEmpty()
        val logText = logFile?.let { readTail(it) }.orEmpty()
        if (reportText.isEmpty() && logText.isEmpty()) return Report()

        val source = when {
            reportText.isNotEmpty() -> Source.CRASH_REPORT
            else -> Source.LOG
        }

        val description = Regex("(?m)^Description:\\s*(.+)$")
            .find(reportText)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

        //崩溃报告点名：Suspected Mods: id (Name), id2 (Name2)
        val named = mutableSetOf<String>()
        Regex("(?m)^Suspected Mods:\\s*(.+)$").findAll(reportText).forEach { match ->
            match.groupValues[1].split(',').forEach { part ->
                val id = part.substringBefore('(').trim().lowercase()
                if (id.isNotEmpty() && id != "none" && id != "unknown") named.add(id)
            }
        }

        //只在真正报错的行里找线索，免得把加载列表里的几百个模组全算上
        val errorText = (reportText + "\n" + logText)
            .lineSequence()
            .filter { line -> isErrorLine(line) }
            .joinToString("\n")

        val jarNames = Regex("[\\w.\\-]+\\.jar", RegexOption.IGNORE_CASE)
            .findAll(errorText)
            .map { it.value.lowercase() }
            .toSet()

        //mixin 配置名里带的模组 id，例如 examplemod.mixins.json
        Regex("([\\w.\\-]+?)\\.mixins\\.json", RegexOption.IGNORE_CASE).findAll(errorText).forEach { match ->
            val raw = match.groupValues[1].lowercase()
            named.add(raw)
            named.add(raw.substringAfterLast('.'))
        }
        Regex("from mod ([\\w.\\-]+)", RegexOption.IGNORE_CASE).findAll(errorText).forEach { match ->
            named.add(match.groupValues[1].lowercase())
        }

        //崩在模组自己的类上：NoClassDefFoundError 之类
        val classEntries = Regex(
            "(?:NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|IllegalAccessError|AbstractMethodError|IncompatibleClassChangeError|LinkageError):\\s*([\\w.$/]+)"
        ).findAll(errorText)
            .map { it.groupValues[1] }
            .map { it.replace('.', '/') }
            .filter { it.contains('/') }
            .toSet()

        val suspects = mods.mapNotNull { mod ->
            when {
                mod.ids.any { it in named } -> Suspect(mod.name, mod.file, Evidence.NAMED)
                jarNames.contains(mod.file.name.lowercase()) -> Suspect(mod.name, mod.file, Evidence.FILE)
                classEntries.isNotEmpty() && containsAnyClass(mod.file, classEntries) ->
                    Suspect(mod.name, mod.file, Evidence.CLASS)
                else -> null
            }
        }.sortedBy { it.evidence.ordinal }.take(MAX_SUSPECTS)

        if (suspects.isNotEmpty()) {
            Logger.warning(
                TAG,
                "Crash suspects: " + suspects.joinToString { "${it.title}(${it.jar.name}, ${it.evidence})" }
            )
        }
        return Report(suspects = suspects, description = description, source = source)
    }

    /**
     * 把模组改名停用，不删文件，用户想恢复把后缀去掉就行
     * @return 是否改名成功
     */
    fun disable(jar: File): Boolean = disableAndGetTarget(jar) != null

    /**
     * 同 [disable]，但把改名之后的文件返回：撤销要用它才知道改回了什么
     */
    fun disableAndGetTarget(jar: File): File? {
        if (!jar.isFile) return null
        var target = File(jar.parentFile, jar.name + ".disabled")
        if (target.exists()) {
            target = File(jar.parentFile, jar.name + ".disabled-" + System.currentTimeMillis())
        }
        return runCatching { jar.renameTo(target) }
            .onFailure { Logger.error(TAG, "Could not disable ${jar.name}", it) }
            .getOrDefault(false)
            .let { if (it) target else null }
    }

    private fun isErrorLine(line: String): Boolean {
        if (line.startsWith("\tat ") || line.startsWith("at ")) return true
        return line.contains("Exception") ||
            line.contains("Error") ||
            line.contains("Caused by") ||
            line.contains("failed") ||
            line.contains("Failed") ||
            line.contains("Mixin apply") ||
            line.contains("Suspected Mods")
    }

    /**
     * 这些类名里有没有一个真的在 jar 里
     * 只在类的全路径上查，不做模糊匹配，避免误报
     */
    private fun containsAnyClass(jar: File, classEntries: Set<String>): Boolean {
        return runCatching {
            ZipFile(jar).use { zip ->
                classEntries.any { path ->
                    zip.getEntry("$path.class") != null || zip.getEntry(path) != null
                }
            }
        }.getOrDefault(false)
    }

    private fun newestCrashReport(gameDir: File): File? {
        val dir = File(gameDir, "crash-reports")
        if (!dir.isDirectory) return null
        val reports = dir.listFiles { file -> file.isFile && file.name.endsWith(".txt", true) }
            ?: return null
        return reports.maxByOrNull { it.lastModified() }
    }

    private fun readTail(file: File): String {
        if (!file.isFile) return ""
        return runCatching {
            val length = file.length()
            if (length <= 0L) return ""
            val start = (length - TAIL_BYTES).coerceAtLeast(0L)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val size = (length - start).toInt()
                val bytes = ByteArray(size)
                raf.readFully(bytes)
                String(bytes, Charsets.UTF_8)
            }
        }.onFailure {
            Logger.warning(TAG, "Could not read ${file.absolutePath}", it)
        }.getOrDefault("")
    }

    /**
     * 给 mods 目录里的每个 jar 建索引：模组 id 和显示名
     * 只读 jar 里的小元数据文件，不解压整个包
     */
    private fun indexMods(modsDir: File): List<ModFile> {
        val jars = modsDir.listFiles { file -> file.isFile && file.name.endsWith(".jar", true) }
            ?: return emptyList()
        return jars.mapNotNull { jar ->
            runCatching {
                ZipFile(jar).use { zip ->
                    val ids = mutableSetOf(jar.nameWithoutExtension.lowercase())
                    var name = jar.nameWithoutExtension

                    zip.getEntry("fabric.mod.json")?.let { entry ->
                        val text = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                        Regex("\"id\"\\s*:\\s*\"([^\"]+)\"")
                            .find(text)?.groupValues?.get(1)?.let { ids.add(it.lowercase()) }
                        Regex("\"name\"\\s*:\\s*\"([^\"]+)\"")
                            .find(text)?.groupValues?.get(1)?.let { name = it }
                    }

                    listOf("META-INF/mods.toml", "META-INF/neoforge.mods.toml").forEach { path ->
                        zip.getEntry(path)?.let { entry ->
                            val text = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                            Regex("modId\\s*=\\s*\"([^\"]+)\"")
                                .findAll(text).forEach { ids.add(it.groupValues[1].lowercase()) }
                            Regex("displayName\\s*=\\s*\"([^\"]+)\"")
                                .find(text)?.groupValues?.get(1)?.let { name = it }
                        }
                    }

                    ModFile(jar, ids, name)
                }
            }.onFailure {
                Logger.warning(TAG, "Could not read the metadata of ${jar.name}", it)
            }.getOrNull()
        }
    }
}
