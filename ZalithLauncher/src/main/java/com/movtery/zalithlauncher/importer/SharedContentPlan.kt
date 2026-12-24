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
 * 从别的启动器导入时，"放在游戏根目录下的东西"该怎么办。
 *
 * 有的启动器把 mods、config、resourcepacks、shaderpacks 放在版本目录里，那样
 * 复制版本目录就带过来了；也有的放在游戏根目录下共用。后者如果不管，用户会
 * 觉得"模组没导进来"，而如果直接盖过去，又会悄悄改掉他现在用的东西。
 *
 * 所以规则是：只复制目标里没有的文件，同名的一律跳过并报出来。
 * 这一层是纯逻辑，好让"哪些复制、哪些跳过"能被测试盯住，而不是埋在 SAF 的循环里。
 */
object SharedContentPlan {

    /** 根目录下跟着实例一起走的东西 */
    val FOLDERS = listOf("mods", "config", "resourcepacks", "shaderpacks")

    data class Decision(
        /** 要复制的相对路径 */
        val copy: List<String> = emptyList(),
        /** 目标里已经有了，跳过 */
        val skipped: List<String> = emptyList(),
        /** 不在 [FOLDERS] 里，压根不看 */
        val ignored: List<String> = emptyList()
    ) {
        val total: Int get() = copy.size
    }

    /**
     * @param sourcePaths 源目录里找到的相对路径（用 `/` 分隔，例如 `mods/a.jar`）
     * @param existingPaths 目标目录里已经有的相对路径
     */
    fun plan(sourcePaths: List<String>, existingPaths: Set<String>): Decision {
        val copy = ArrayList<String>()
        val skipped = ArrayList<String>()
        val ignored = ArrayList<String>()

        for (raw in sourcePaths) {
            val path = raw.replace('\\', '/').trimStart('/')
            if (path.isEmpty()) continue
            // ".." 会让拼出来的落点跑出目标目录，直接在计划阶段就丢掉
            if (path.split('/').any { it == ".." || it == "." }) {
                ignored += path
                continue
            }
            val folder = path.substringBefore('/')
            if (folder !in FOLDERS) {
                ignored += path
                continue
            }
            // 目录本身不算文件：既包括只有一层名字的（"mods"），
            // 也包括带尾斜杠的（"config/"）
            if (!path.contains('/') || path.endsWith("/")) {
                ignored += path
                continue
            }
            if (path in existingPaths) skipped += path else copy += path
        }

        return Decision(copy = copy, skipped = skipped, ignored = ignored)
    }
}
