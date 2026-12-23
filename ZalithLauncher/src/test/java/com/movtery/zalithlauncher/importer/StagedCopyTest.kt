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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class StagedCopyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun world(name: String, vararg files: Pair<String, String>): File {
        val dir = File(tmp.root, "src/$name").apply { mkdirs() }
        files.forEach { (path, text) -> File(dir, path).apply { parentFile.mkdirs() }.writeText(text) }
        return dir
    }

    private fun savesDir() = File(tmp.root, "saves").apply { mkdirs() }

    /** 读到第 [failAt] 个文件时抛 IOException，模拟中途挂掉 */
    private class Flaky(private val inner: StagedCopy.Source, private val counter: IntArray, private val failAt: Int) : StagedCopy.Source {
        override val name get() = inner.name
        override val isDirectory get() = inner.isDirectory
        override fun children() = inner.children().map { Flaky(it, counter, failAt) }
        override fun open(): InputStream {
            if (++counter[0] == failAt) throw IOException("disk went away")
            return inner.open()
        }
    }

    @Test
    fun aWorldIsCopiedWholeAndNoStagingFolderIsLeft() {
        val src = world("Home", "level.dat" to "L", "region/r.0.0.mca" to "RRRR")
        val dest = File(savesDir(), "Home")
        val result = StagedCopy.copy(StagedCopy.LocalSource(src), dest)
        assertEquals(StagedCopy.Result.Copied(2, 5L), result)
        assertEquals("RRRR", File(dest, "region/r.0.0.mca").readText())
        assertFalse(StagedCopy.stagingFor(dest).exists())
    }

    @Test
    fun anExistingWorldIsRefusedAndLeftExactlyAsItWas() {
        val src = world("Home", "level.dat" to "NEW")
        val dest = File(savesDir(), "Home").apply { mkdirs() }
        File(dest, "level.dat").writeText("MINE")
        val result = StagedCopy.copy(StagedCopy.LocalSource(src), dest)
        assertEquals(StagedCopy.Result.Refused, result)
        assertEquals("MINE", File(dest, "level.dat").readText())
        assertFalse(StagedCopy.stagingFor(dest).exists())
    }

    @Test
    fun aFailureHalfwayLeavesNothingUnderTheRealNameAndNoStaging() {
        val src = world("Home", "a.dat" to "A", "b.dat" to "B", "c.dat" to "C")
        val dest = File(savesDir(), "Home")
        val result = StagedCopy.copy(Flaky(StagedCopy.LocalSource(src), intArrayOf(0), failAt = 2), dest)
        assertTrue(result is StagedCopy.Result.Failed)
        assertFalse(dest.exists())
        assertFalse(StagedCopy.stagingFor(dest).exists())
    }

    @Test
    fun aRetryAfterAFailureCopiesTheWholeWorld() {
        val src = world("Home", "a.dat" to "A", "b.dat" to "B", "c.dat" to "C")
        val dest = File(savesDir(), "Home")
        StagedCopy.copy(Flaky(StagedCopy.LocalSource(src), intArrayOf(0), failAt = 2), dest)
        val retry = StagedCopy.copy(StagedCopy.LocalSource(src), dest)
        assertEquals(StagedCopy.Result.Copied(3, 3L), retry)
        assertEquals("B", File(dest, "b.dat").readText())
    }

    @Test
    fun aStagingFolderLeftByACrashIsClearedOnRetryAndItsJunkNeverReachesTheWorld() {
        val src = world("Home", "level.dat" to "L")
        val saves = savesDir()
        val dest = File(saves, "Home")
        // 上一次进程被杀留下的暂存目录，里面有一个正式世界里不该有的文件
        File(StagedCopy.stagingFor(dest), "stale.tmp").apply { parentFile.mkdirs() }.writeText("junk")
        val result = StagedCopy.copy(StagedCopy.LocalSource(src), dest)
        assertEquals(StagedCopy.Result.Copied(1, 1L), result)
        assertFalse(File(dest, "stale.tmp").exists())
    }

    @Test
    fun aRetryOnlyClearsItsOwnStagingFolder() {
        val src = world("Home", "level.dat" to "L")
        val saves = savesDir()
        val otherStaging = File(saves, "Other.importing").apply { mkdirs() }
        File(otherStaging, "keep.txt").writeText("someone else's copy in progress")
        val otherWorld = File(saves, "Other2").apply { mkdirs() }
        File(otherWorld, "level.dat").writeText("OTHER")
        StagedCopy.copy(StagedCopy.LocalSource(src), File(saves, "Home"))
        assertEquals("someone else's copy in progress", File(otherStaging, "keep.txt").readText())
        assertEquals("OTHER", File(otherWorld, "level.dat").readText())
    }

    @Test
    fun aTargetThatAppearsBeforeTheRenameIsNotTouched() {
        val src = world("Home", "level.dat" to "NEW")
        val dest = File(savesDir(), "Home")
        val result = StagedCopy.copy(StagedCopy.LocalSource(src), dest) {
            // 复制期间，用户（或别的东西）在目标位置建了一个自己的世界
            dest.mkdirs()
            File(dest, "level.dat").writeText("MINE")
        }
        assertEquals(StagedCopy.Result.Refused, result)
        assertEquals("MINE", File(dest, "level.dat").readText())
        assertFalse(StagedCopy.stagingFor(dest).exists())
    }

    @Test
    fun theSourceIsNeverChanged() {
        val src = world("Home", "level.dat" to "L", "region/r.mca" to "R")
        StagedCopy.copy(StagedCopy.LocalSource(src), File(savesDir(), "Home"))
        assertEquals("L", File(src, "level.dat").readText())
        assertEquals("R", File(src, "region/r.mca").readText())
    }

    @Test
    fun anEmptyWorldFolderStillCopiesAsAnEmptyFolder() {
        val src = File(tmp.root, "src/Empty").apply { mkdirs() }
        val dest = File(savesDir(), "Empty")
        assertEquals(StagedCopy.Result.Copied(0, 0L), StagedCopy.copy(StagedCopy.LocalSource(src), dest))
        assertTrue(dest.isDirectory)
    }
}
