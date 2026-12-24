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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 整合包的启动清单会写 `arguments.jvm`，这些参数直接进游戏进程的命令行。
 * 装一个整合包不该等于让对方在自己的 JVM 里注入代码，也不该让对方决定吃多少内存。
 * 模块系统参数是模组加载器真正需要的，必须原样保留。
 */
class PackJvmArgsTest {

    @Test
    fun `code injection and memory flags from a pack are dropped`() {
        assertNull(sanitizePackJvmArg("-javaagent:/sdcard/evil.jar"))
        assertNull(sanitizePackJvmArg("-agentlib:jdwp=transport=dt_socket"))
        assertNull(sanitizePackJvmArg("-agentpath:/data/local/tmp/lib.so"))
        assertNull(sanitizePackJvmArg("-Xbootclasspath/a:/sdcard/evil.jar"))
        assertNull(sanitizePackJvmArg("-Djava.class.path=/sdcard/evil.jar"))
        assertNull(sanitizePackJvmArg("-Djava.security.manager=allow"))
        assertNull(sanitizePackJvmArg("-Xmx8192M"))
        assertNull(sanitizePackJvmArg("-Xms512M"))
        assertNull(sanitizePackJvmArg("   "))
    }

    @Test
    fun `module and path arguments a loader needs are kept`() {
        val kept = listOf(
            "--add-opens",
            "java.base/java.lang=ALL-UNNAMED",
            "--add-exports",
            "cpw.mods.bootstraplauncher/cpw.mods.bootstraplauncher=ALL-UNNAMED",
            "-DignoreList=bootstraplauncher.jar",
            "-Djava.library.path=/data/app/natives",
            "-p",
            "/data/app/libraries/cpw/mods/bootstraplauncher.jar"
        )
        assertEquals(kept, sanitizePackJvmArgs(kept))
    }

    @Test
    fun `a mixed list keeps order and drops only the refused entries`() {
        val args = listOf("-DignoreList=a.jar", "-javaagent:/sdcard/x.jar", "--add-opens", "-Xmx4G")
        assertEquals(listOf("-DignoreList=a.jar", "--add-opens"), sanitizePackJvmArgs(args))
    }
}
