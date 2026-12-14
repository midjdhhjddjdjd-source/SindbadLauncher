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

import com.movtery.zalithlauncher.importer.MigrationPreview.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MigrationPreviewTest {

    private fun plan(
        paths: List<String>,
        sizes: Map<String, Long> = emptyMap(),
        instances: Set<String> = emptySet(),
        worlds: Set<String> = emptySet(),
        existing: Set<String> = emptySet()
    ) = MigrationPreview.plan(paths, sizes, instances, worlds, existing)

    @Test
    fun aNewWorldIsListedWithItsFilesAndSize() {
        val p = plan(
            listOf("saves/Home/level.dat", "saves/Home/region/r.0.0.mca"),
            sizes = mapOf("saves/Home/level.dat" to 100L, "saves/Home/region/r.0.0.mca" to 900L)
        )
        assertEquals(1, p.worlds.size)
        val w = p.worlds.single()
        assertEquals("Home", w.name)
        assertEquals(Status.NEW, w.status)
        assertEquals(2, w.files)
        assertEquals(1000L, w.bytes)
        assertFalse(w.incomplete)
        assertEquals(1000L, p.bytesToCopy)
    }

    @Test
    fun aWorldThatAlreadyExistsIsNeverCountedForCopying() {
        val p = plan(
            listOf("saves/Home/level.dat", "saves/Other/level.dat"),
            sizes = mapOf("saves/Home/level.dat" to 500L, "saves/Other/level.dat" to 7L),
            worlds = setOf("Home")
        )
        assertEquals(1, p.newWorlds)
        assertEquals(1, p.skippedWorlds)
        assertEquals(Status.EXISTS, p.worlds.first { it.name == "Home" }.status)
        assertEquals(7L, p.bytesToCopy)
    }

    @Test
    fun aWorldWithoutLevelDatIsFlaggedIncomplete() {
        val p = plan(listOf("saves/Broken/region/r.0.0.mca"))
        assertTrue(p.worlds.single().incomplete)
        assertEquals(1, p.incompleteItems)
    }

    @Test
    fun anExistingIncompleteWorldIsNotReportedAsAProblem() {
        val p = plan(listOf("saves/Broken/region/r.0.0.mca"), worlds = setOf("Broken"))
        assertTrue(p.worlds.single().incomplete)
        assertEquals(0, p.incompleteItems)
    }

    @Test
    fun anInstanceIsCompleteOnlyWithItsOwnJson() {
        val p = plan(
            listOf(
                "versions/1.20.1/1.20.1.json", "versions/1.20.1/1.20.1.jar",
                "versions/Odd/readme.txt"
            )
        )
        assertFalse(p.instances.first { it.name == "1.20.1" }.incomplete)
        assertTrue(p.instances.first { it.name == "Odd" }.incomplete)
    }

    @Test
    fun existingInstancesAreSkippedAndReported() {
        val p = plan(listOf("versions/A/A.json", "versions/B/B.json"), instances = setOf("A"))
        assertEquals(1, p.newInstances)
        assertEquals(1, p.skippedInstances)
    }

    @Test
    fun sharedContentFollowsTheSharedContentRules() {
        val p = plan(
            listOf("mods/a.jar", "mods/b.jar", "config/x.toml", "logs/latest.log"),
            sizes = mapOf("mods/a.jar" to 10L, "mods/b.jar" to 20L, "config/x.toml" to 1L),
            existing = setOf("mods/a.jar")
        )
        assertEquals(listOf("mods/b.jar", "config/x.toml"), p.shared.copy)
        assertEquals(listOf("mods/a.jar"), p.shared.skipped)
        assertEquals(21L, p.sharedBytes)
        assertEquals(1, p.ignoredFiles)
    }

    @Test
    fun anEmptyFolderHasNothingToCopy() {
        val p = plan(emptyList())
        assertTrue(p.nothingToCopy)
        assertEquals(0L, p.bytesToCopy)
    }

    @Test
    fun whenEverythingExistsNothingIsCopied() {
        val p = plan(
            listOf("saves/Home/level.dat", "versions/A/A.json", "mods/a.jar"),
            instances = setOf("A"), worlds = setOf("Home"), existing = setOf("mods/a.jar")
        )
        assertTrue(p.nothingToCopy)
    }

    @Test
    fun backslashesAndLeadingSlashesAreNormalised() {
        val p = plan(listOf("\\saves\\Home\\level.dat"))
        assertEquals("Home", p.worlds.single().name)
        assertFalse(p.worlds.single().incomplete)
    }

    @Test
    fun aFileDirectlyUnderSavesIsNotAWorld() {
        val p = plan(listOf("saves/notes.txt"))
        assertTrue(p.worlds.isEmpty())
        assertEquals(1, p.ignoredFiles)
    }
}
