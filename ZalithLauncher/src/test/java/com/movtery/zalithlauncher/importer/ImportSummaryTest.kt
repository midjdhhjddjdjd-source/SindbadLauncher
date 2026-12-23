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
import org.junit.Test

class ImportSummaryTest {

    @Test
    fun alreadyExistingItemsAreSkippedAndCopyFailuresAreFailed() {
        val s = ImportSummary.of(
            accounts = 1, versions = 2, worlds = 3, layouts = 1, sharedFiles = 40,
            notImported = listOf(
                "version 1.20.1 (already installed)",
                "world MyWorld (already there)",
                "version 1.19.4 (copy failed)",
                "accounts.json (unreadable)"
            )
        )
        assertEquals(1, s.accounts)
        assertEquals(2, s.versions)
        assertEquals(47, s.copiedTotal)
        assertEquals(listOf("version 1.20.1 (already installed)", "world MyWorld (already there)"), s.skipped)
        assertEquals(listOf("version 1.19.4 (copy failed)", "accounts.json (unreadable)"), s.failed)
        assertFalse(s.nothingCopied)
    }

    @Test
    fun anEmptyImportSaysNothingWasCopied() {
        val s = ImportSummary.of(0, 0, 0, 0, 0, emptyList())
        assertTrue(s.nothingCopied)
        assertTrue(s.skipped.isEmpty())
        assertTrue(s.failed.isEmpty())
    }

    @Test
    fun theFolderCouldNotBeOpenedCountsAsAFailure() {
        val s = ImportSummary.of(0, 0, 0, 0, 0, listOf("Could not open the selected folder"))
        assertEquals(1, s.failed.size)
        assertTrue(s.skipped.isEmpty())
    }

    @Test
    fun failureDetectionIgnoresCase() {
        assertTrue(ImportSummary.isFailure("version 1.20 (COPY FAILED)"))
        assertFalse(ImportSummary.isFailure("world A (already there)"))
    }

    @Test
    fun aFolderWithOnlySkippedItemsCopiedNothingNew() {
        val s = ImportSummary.of(0, 0, 0, 0, 0, listOf("world A (already there)"))
        assertTrue(s.nothingCopied)
        assertEquals(1, s.skipped.size)
    }
}
