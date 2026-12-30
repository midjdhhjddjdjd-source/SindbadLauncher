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

package com.movtery.zalithlauncher.game.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * cacio 的 bootclasspath 和它的 agent 必须同进同退。10.8.0 在一个真机上证明了反过来会发生
 * 什么：只传 -javaagent 不传 bootclasspath，premain 找不到 CTCToolkit，JVM 直接不启动。
 */
class CacioBootClasspathArgTest {

    @Test
    fun `modern runtime gets the append flag with every jar in order`() {
        assertEquals(
            "-Xbootclasspath/a:/components/cacio/cacio-agent.jar:/components/cacio/cacio-shared.jar",
            cacioBootClasspathArg(25, listOf("/components/cacio/cacio-agent.jar", "/components/cacio/cacio-shared.jar"))
        )
    }

    @Test
    fun `java 8 keeps the prepend flag`() {
        assertEquals(
            "-Xbootclasspath/p:/components/cacio/cacio.jar",
            cacioBootClasspathArg(8, listOf("/components/cacio/cacio.jar"))
        )
    }

    @Test
    fun `no jars means no bootclasspath so the agent is dropped too`() {
        assertNull(cacioBootClasspathArg(25, emptyList()))
        assertNull(cacioBootClasspathArg(8, emptyList()))
    }

    @Test
    fun `the JVM's own unrecognized-option line is the only thing that disables cacio`() {
        assertTrue(
            jvmRejectedBootclasspath(
                "Unrecognized option: -Xbootclasspath/a\nError: Could not create the Java Virtual Machine."
            )
        )
        assertTrue(jvmRejectedBootclasspath("Unrecognized option: -Xbootclasspath/p"))
        assertFalse(jvmRejectedBootclasspath("Unrecognized option: -XX:+UseZGC"))
        assertFalse(jvmRejectedBootclasspath(""))
    }

    @Test
    fun `tonight's premain failure is not read as a rejected flag`() {
        // 10.8.0 真机上的那一份：agent 找不到 CTCToolkit，JVM 死在 premain。
        // 这不是"JVM 不认这个开关"，重来一次也不会好，所以不能被当成 fallback 的触发条件。
        val log = """
            java.lang.NoClassDefFoundError: com/github/caciocavallosilano/cacio/ctc/CTCToolkit
            Caused by: java.lang.ClassNotFoundException: com/github/caciocavallosilano/cacio/ctc/CTCToolkit
            FATAL ERROR in native method: processing of -javaagent failed, processJavaStart failed
        """.trimIndent()
        assertFalse(jvmRejectedBootclasspath(log))
    }
}
