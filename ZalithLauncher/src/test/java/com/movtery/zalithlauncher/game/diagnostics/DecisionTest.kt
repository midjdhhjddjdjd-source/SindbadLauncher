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

package com.movtery.zalithlauncher.game.diagnostics

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertTrue
import org.junit.Test

/**
 * 决策记录本身的规则，不碰文件也不碰 Android。
 *
 * 撤销是自动修改上线前必须先有的东西，所以它先有自己的测试：
 * 一条已经应用的决定撤销之后，必须带着改之前的值、变回“不再提”，
 * 并且不会被当成又一条待办的建议。
 */
class DecisionTest {

    private fun applied() = Decision(
        key = DecisionEvaluator.KIND_RAISE_MEMORY,
        versionName = "1.21.4",
        kind = DecisionEvaluator.KIND_RAISE_MEMORY,
        subject = "1024",
        numbers = listOf(1024, 1536, 3, 18),
        fromValue = "1024",
        toValue = "1536",
        state = Decision.State.APPLIED
    )

    @Test
    fun undoKeepsTheValueItChanged() {
        val undone = applied().undone(at = 1234L)

        assertEquals(Decision.State.DISMISSED, undone.state)
        assertEquals("1024", undone.fromValue)
        assertEquals("1536", undone.toValue)
        assertEquals(1234L, undone.atMs)
    }

    @Test
    fun undoStaysTheSameDecision() {
        val original = applied()
        val undone = original.undone(at = 1234L)

        assertEquals(original.key, undone.key)
        assertEquals(original.versionName, undone.versionName)
        assertEquals(original.kind, undone.kind)
        assertEquals(original.numbers, undone.numbers)
    }

    @Test
    fun aDismissedSuggestionHasNothingToRestore() {
        val dismissed = Decision(
            key = DecisionEvaluator.KIND_LOW_END,
            versionName = "1.21.4",
            kind = DecisionEvaluator.KIND_LOW_END,
            numbers = listOf(3, 18, 12)
        )

        assertTrue(dismissed.fromValue.isEmpty())
        assertEquals(Decision.State.DISMISSED, dismissed.state)
        assertFalse(dismissed.state == Decision.State.APPLIED)
    }
}
