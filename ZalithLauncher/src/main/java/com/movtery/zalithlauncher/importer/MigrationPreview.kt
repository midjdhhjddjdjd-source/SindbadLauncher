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

package com.movtery.zalithlauncher.importer

/**
 * 导入之前的"预览"：这个文件夹里有什么，哪些会被复制，哪些因为已经存在而跳过。
 *
 * 和 [SharedContentPlan] 一样是纯逻辑，只看路径列表，不碰 SAF，所以能在 JVM 上测。
 * 规矩和真正的导入一致：已经存在的版本、存档、文件一律不动，只报出来；预览本身什么都不写。
 *
 * 路径都是相对游戏根目录、用 `/` 分隔，例如 `versions/1.20.1/1.20.1.json`、
 * `saves/MyWorld/level.dat`、`mods/a.jar`。
 */
object MigrationPreview {

    enum class Status {
        /** 目标里没有，会复制 */
        NEW,

        /** 目标里已经有同名的，不会动它 */
        EXISTS
    }

    data class Item(
        val name: String,
        val status: Status,
        val files: Int,
        val bytes: Long,
        /** 存档里没有 level.dat，或版本目录里没有同名 json：复制过来可能打不开 */
        val incomplete: Boolean
    )

    data class Preview(
        val instances: List<Item>,
        val worlds: List<Item>,
        val shared: SharedContentPlan.Decision,
        val sharedBytes: Long,
        /** 源目录里完全不认识的东西的数量（不在 versions、saves 和共用目录里） */
        val ignoredFiles: Int
    ) {
        val newInstances: Int get() = instances.count { it.status == Status.NEW }
        val newWorlds: Int get() = worlds.count { it.status == Status.NEW }
        val skippedInstances: Int get() = instances.count { it.status == Status.EXISTS }
        val skippedWorlds: Int get() = worlds.count { it.status == Status.EXISTS }
        val incompleteItems: Int get() = (instances + worlds).count { it.incomplete && it.status == Status.NEW }

        /** 会写进游戏目录的总字节数（只数 NEW 的和要复制的共用文件） */
        val bytesToCopy: Long
            get() = (instances + worlds).filter { it.status == Status.NEW }.sumOf { it.bytes } + sharedBytes

        /** 什么都不会复制 */
        val nothingToCopy: Boolean
            get() = newInstances == 0 && newWorlds == 0 && shared.copy.isEmpty()
    }

    /**
     * @param sourcePaths 源文件夹里的所有文件（不含目录）
     * @param sizes 文件大小，路径 -> 字节；没有的当 0
     * @param existingInstances 目标里已有的版本名
     * @param existingWorlds 目标里已有的存档名
     * @param existingPaths 目标里已有的共用文件路径
     */
    fun plan(
        sourcePaths: List<String>,
        sizes: Map<String, Long> = emptyMap(),
        existingInstances: Set<String>,
        existingWorlds: Set<String>,
        existingPaths: Set<String>
    ): Preview {
        val clean = sourcePaths.map { it.replace('\\', '/').trimStart('/') }.filter { it.isNotEmpty() }
        fun size(path: String) = sizes[path] ?: 0L

        val byInstance = LinkedHashMap<String, MutableList<String>>()
        val byWorld = LinkedHashMap<String, MutableList<String>>()
        val rest = ArrayList<String>()

        for (path in clean) {
            val parts = path.split('/')
            when {
                parts.size >= 3 && parts[0] == "versions" && parts[1].isNotEmpty() ->
                    byInstance.getOrPut(parts[1]) { ArrayList() } += path
                parts.size >= 3 && parts[0] == "saves" && parts[1].isNotEmpty() ->
                    byWorld.getOrPut(parts[1]) { ArrayList() } += path
                else -> rest += path
            }
        }

        val instances = byInstance.map { (name, files) ->
            Item(
                name = name,
                status = if (name in existingInstances) Status.EXISTS else Status.NEW,
                files = files.size,
                bytes = files.sumOf { size(it) },
                incomplete = "versions/$name/$name.json" !in files
            )
        }
        val worlds = byWorld.map { (name, files) ->
            Item(
                name = name,
                status = if (name in existingWorlds) Status.EXISTS else Status.NEW,
                files = files.size,
                bytes = files.sumOf { size(it) },
                incomplete = "saves/$name/level.dat" !in files
            )
        }

        val shared = SharedContentPlan.plan(rest, existingPaths)

        return Preview(
            instances = instances,
            worlds = worlds,
            shared = shared,
            sharedBytes = shared.copy.sumOf { size(it) },
            ignoredFiles = shared.ignored.size
        )
    }
}
