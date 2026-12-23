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

package com.movtery.zalithlauncher.importer

/**
 * 导入结束后给人看的小结：复制了什么、哪些因为已经存在而没动、哪些真的失败了。
 *
 * [LauncherImport] 把"没导入的"统一放进 skipped，并附上原因；这里只按原因把它们分开，
 * 不猜、不改导入行为。纯逻辑，不依赖 Android。
 */
object ImportSummary {

    data class Summary(
        val accounts: Int = 0,
        val versions: Int = 0,
        val worlds: Int = 0,
        val layouts: Int = 0,
        val sharedFiles: Int = 0,
        /** 因为这边已经有了而没动的项 */
        val skipped: List<String> = emptyList(),
        /** 真的没复制成功的项 */
        val failed: List<String> = emptyList()
    ) {
        val copiedTotal: Int get() = accounts + versions + worlds + layouts + sharedFiles
        val nothingCopied: Boolean get() = copiedTotal == 0
    }

    /** 这些字样说明是失败，而不是"已经有了所以没动" */
    private val FAILURE_MARKERS = listOf(
        "copy failed",
        "unreadable",
        "unexpected format",
        "could not open"
    )

    fun isFailure(entry: String): Boolean =
        FAILURE_MARKERS.any { entry.contains(it, ignoreCase = true) }

    fun of(
        accounts: Int,
        versions: Int,
        worlds: Int,
        layouts: Int,
        sharedFiles: Int,
        notImported: List<String>
    ): Summary {
        val skipped = ArrayList<String>(notImported.size)
        val failed = ArrayList<String>()
        for (entry in notImported) {
            if (isFailure(entry)) failed.add(entry) else skipped.add(entry)
        }
        return Summary(
            accounts = accounts,
            versions = versions,
            worlds = worlds,
            layouts = layouts,
            sharedFiles = sharedFiles,
            skipped = skipped,
            failed = failed
        )
    }
}
