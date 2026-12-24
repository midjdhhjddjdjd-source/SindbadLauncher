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

package com.movtery.zalithlauncher.game.launch

import java.util.Locale

/**
 * 启动清单（可能来自整合包）自带的 JVM 参数不能拥有启动器级别的权力。
 *
 * 整合包里的 version json 可以写 `arguments.jvm`，这些参数会直接进游戏进程的命令行。
 * 装一个整合包不该等于让对方在自己的 JVM 里注入代码，也不该让对方决定吃多少内存。
 * 模块系统的参数（--add-opens、--add-exports、-p）是模组加载器真正需要的，保留。
 *
 * @return 可以保留的参数，null 表示丢弃
 */
internal fun sanitizePackJvmArg(argument: String): String? {
    val trimmed = argument.trim()
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase(Locale.ROOT)
    return when {
        //在游戏 JVM 里执行对方指定的代码
        lower.startsWith("-javaagent:") -> null
        lower.startsWith("-agentlib:") -> null
        lower.startsWith("-agentpath:") -> null
        lower.startsWith("-xbootclasspath") -> null
        lower.startsWith("-djava.class.path=") -> null
        lower.startsWith("-djava.security.manager") -> null
        //内存上限由启动器设置决定，整合包不能自己加码
        lower.startsWith("-xmx") -> null
        lower.startsWith("-xms") -> null
        else -> trimmed
    }
}

/** 过滤整份参数列表，保持顺序 */
internal fun sanitizePackJvmArgs(arguments: List<String>): List<String> =
    arguments.mapNotNull { sanitizePackJvmArg(it) }
