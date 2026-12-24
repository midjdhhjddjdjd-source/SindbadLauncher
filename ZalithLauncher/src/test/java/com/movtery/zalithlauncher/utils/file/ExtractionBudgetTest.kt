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

package com.movtery.zalithlauncher.utils.file

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 压缩包可以把很小的字节展开成任意大的数据。预算在这里把条目数和解压后的字节数都记上账，
 * 超了就拒绝整个压缩包，而不是把设备写满。
 */
class ExtractionBudgetTest {

    @Test
    fun `an archive with too many entries is refused`() {
        val budget = ExtractionBudget(maxEntries = 2, maxTotalBytes = 1024, maxEntryBytes = 1024)
        budget.beginEntry("a")
        budget.beginEntry("b")
        assertThrows(SecurityException::class.java) { budget.beginEntry("c") }
    }

    @Test
    fun `an archive that expands past the total budget is refused`() {
        val budget = ExtractionBudget(maxEntries = 10, maxTotalBytes = 100, maxEntryBytes = 100)
        budget.beginEntry("a")
        budget.accountBytes("a", 60)
        assertThrows(SecurityException::class.java) { budget.accountBytes("a", 60) }
    }

    @Test
    fun `the shipped limits are far above any real archive`() {
        assertTrue(ExtractionLimits.MAX_ENTRIES >= 100_000)
        assertTrue(ExtractionLimits.MAX_TOTAL_BYTES >= 4L * 1024 * 1024 * 1024)
        assertTrue(ExtractionLimits.MAX_ENTRY_BYTES >= 1024L * 1024 * 1024)
        val budget = ExtractionBudget()
        assertEquals(ExtractionLimits.MAX_ENTRY_BYTES, budget.maxEntryBytes)
    }
}
