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

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import org.junit.Test

/**
 * 根目录下的共用内容：只补缺的，同名的一个都不盖。
 */
class SharedContentPlanTest {

    @Test
    fun aNewModIsCopied() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf("mods/sodium.jar"),
            existingPaths = emptySet()
        )
        assertEquals(listOf("mods/sodium.jar"), decision.copy)
        assertTrue(decision.skipped.isEmpty())
    }

    @Test
    fun anExistingModIsSkippedRatherThanOverwritten() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf("mods/sodium.jar"),
            existingPaths = setOf("mods/sodium.jar")
        )
        assertTrue(decision.copy.isEmpty())
        assertEquals(listOf("mods/sodium.jar"), decision.skipped)
    }

    @Test
    fun onlyTheFourSharedFoldersAreConsidered() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf(
                "mods/a.jar",
                "config/settings.json",
                "resourcepacks/pack.zip",
                "shaderpacks/shader.zip",
                "saves/world/level.dat",
                "options.txt",
                "logs/latest.log"
            ),
            existingPaths = emptySet()
        )
        assertEquals(
            listOf("mods/a.jar", "config/settings.json", "resourcepacks/pack.zip", "shaderpacks/shader.zip"),
            decision.copy
        )
        assertEquals(listOf("saves/world/level.dat", "options.txt", "logs/latest.log"), decision.ignored)
    }

    @Test
    fun aNestedConfigPathKeepsItsShape() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf("config/sodium/options.json"),
            existingPaths = emptySet()
        )
        assertEquals(listOf("config/sodium/options.json"), decision.copy)
    }

    @Test
    fun windowsSeparatorsAndLeadingSlashesAreNormalised() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf("\\mods\\a.jar", "/config/b.json"),
            existingPaths = emptySet()
        )
        assertEquals(listOf("mods/a.jar", "config/b.json"), decision.copy)
    }

    @Test
    fun aFolderNameOnItsOwnIsNotAFile() {
        val decision = SharedContentPlan.plan(
            sourcePaths = listOf("mods", "config/"),
            existingPaths = emptySet()
        )
        assertTrue(decision.copy.isEmpty())
    }

    @Test
    fun anEmptySourceIsAnEmptyPlan() {
        val decision = SharedContentPlan.plan(emptyList(), emptySet())
        assertEquals(0, decision.total)
        assertTrue(decision.skipped.isEmpty())
    }
}
