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

package com.movtery.zalithlauncher.game.options

import android.content.Context
import com.movtery.zalithlauncher.context.copyAssetFile
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File

private const val TAG = "GameVideoOptions"

/** 原文件备份的名字，放在同一个目录里 */
private const val BACKUP_NAME = "options.txt.sindbad-backup"

/**
 * 直接改游戏自己的 options.txt。
 *
 * 和启动器里的 [com.movtery.zalithlauncher.game.launch.MCOptions] 不同，这里不需要先启动游戏，
 * 也不依赖任何运行中的状态，所以设置页点一下就能生效。
 * 只动自己负责的那些键，其它行原样保留，改之前先留一份备份。
 */
object GameVideoOptions {
    /**
     * 一次写入的结果
     * @param optionsFile 被改的文件
     * @param backupFile 备份文件，本来就有备份时为 null
     * @param changedKeys 实际改掉的键数量
     */
    data class ApplyResult(
        val optionsFile: File,
        val backupFile: File?,
        val changedKeys: Int
    )

    fun optionsFile(version: Version): File = File(version.getGameDir(), "options.txt")

    fun backupFile(version: Version): File = File(version.getGameDir(), BACKUP_NAME)

    fun hasBackup(version: Version): Boolean = backupFile(version).isFile

    /**
     * 把低配画质写进这个版本的 options.txt。
     *
     * 文件不存在时先用启动器自带的那份默认文件铺底，避免写出一个缺键的半成品。
     */
    fun applyLowEnd(context: Context, version: Version): ApplyResult {
        val file = optionsFile(version)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        if (!file.exists()) {
            runCatching {
                context.copyAssetFile("game/options.txt", parent?.absolutePath ?: "", false)
            }.onFailure {
                Logger.warning(TAG, "Failed to create options.txt from the bundled default", it)
            }
        }

        val backup = if (file.isFile && !backupFile(version).exists()) {
            runCatching { file.copyTo(backupFile(version), overwrite = false) }
                .onFailure { Logger.warning(TAG, "Failed to back up options.txt", it) }
                .getOrNull()
        } else null

        val lines = if (file.isFile) file.readLines() else emptyList()
        val wanted = wantedKeys(version)
        val entries = LinkedHashMap<String, String>()
        val otherLines = mutableListOf<String>()

        lines.forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                entries[line.substring(0, idx)] = line.substring(idx + 1)
            } else if (line.isNotBlank()) {
                otherLines.add(line)
            }
        }

        var changed = 0
        wanted.forEach { (key, value) ->
            if (entries[key] != value) {
                entries[key] = value
                changed++
            }
        }

        writeAtomically(file, entries, otherLines)
        Logger.info(TAG, "Low-end video options written to ${file.absolutePath}: $changed keys")
        return ApplyResult(optionsFile = file, backupFile = backup, changedKeys = changed)
    }

    /**
     * 用备份把 options.txt 还原回去，备份用完就删掉
     */
    fun restore(version: Version): Boolean {
        val backup = backupFile(version)
        if (!backup.isFile) return false
        val target = optionsFile(version)
        val ok = runCatching {
            backup.copyTo(target, overwrite = true)
            backup.delete()
            true
        }.getOrElse {
            Logger.warning(TAG, "Failed to restore options.txt from the backup", it)
            false
        }
        return ok
    }

    /**
     * 低配该写哪些键。
     *
     * 键名跟着游戏版本走：1.16 起用 graphicsMode，更早的版本只有 fancyGraphics。
     * 版本号读不出来时按新版本处理，多写的键游戏自己会丢掉。
     */
    private fun wantedKeys(version: Version): Map<String, String> = buildMap {
        val mc = version.getVersionInfo()?.minecraftVersion.orEmpty()
        val parts = mc.split('.', '-').mapNotNull { it.toIntOrNull() }
        val major = parts.getOrNull(0) ?: 1
        val minor = parts.getOrNull(1) ?: 99

        put("renderDistance", "6")
        put("maxFps", "60")
        put("particles", "2")
        put("mipmapLevels", "0")
        put("enableVsync", "true")
        put("renderClouds", "false")

        if (major > 1 || minor >= 16) {
            put("graphicsMode", "0")
        } else {
            put("fancyGraphics", "false")
        }
        if (major > 1 || minor >= 18) put("simulationDistance", "5")
        if (major > 1 || minor >= 17) put("entityDistanceScaling", "0.5")
        if (major > 1 || minor >= 15) {
            put("biomeBlendRadius", "0")
            put("entityShadows", "false")
        }
        if (major > 1 || minor >= 12) put("ao", "false")
    }

    private fun writeAtomically(
        target: File,
        entries: Map<String, String>,
        otherLines: List<String>
    ) {
        val temp = File(target.parent, "${target.name}.tmp")
        val text = buildString {
            entries.forEach { (key, value) -> append(key).append(':').append(value).append('\n') }
            otherLines.forEach { append(it).append('\n') }
        }
        runCatching {
            temp.writeText(text)
            if (!temp.renameTo(target)) {
                target.writeText(text)
                temp.delete()
            }
        }.onFailure {
            Logger.error(TAG, "Failed to write ${target.absolutePath}", it)
            temp.delete()
        }.getOrThrow()
    }
}
