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

package com.movtery.zalithlauncher.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.platform.LowMemoryAdvice
import com.movtery.zalithlauncher.utils.platform.bytesToMB
import com.movtery.zalithlauncher.utils.platform.getMaxMemoryForSettings
import com.movtery.zalithlauncher.utils.platform.getTotalMemory

/**
 * 内存滑块下面的说明：只说，不改。
 *
 * - 生效值比保存值小（现有规则把值压到这台手机的上限）时，说出两个数；
 * - 生效值高于建议线时，说出建议线和用户当前的值。
 * 保存的值、生效规则都不动；用户想改自己去滑。
 */
@Composable
fun RamNotice(savedMb: Int?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val notice = remember(savedMb) {
        LowMemoryAdvice.notice(
            totalRamMb = getTotalMemory(context).bytesToMB(),
            is32Bit = Architecture.is32BitsDevice,
            savedMb = savedMb?.takeIf { it >= 256 },
            maxAllowedMb = getMaxMemoryForSettings(context)
        )
    }
    if (!notice.hasSomethingToSay) return
    val saved = notice.savedMb ?: return
    val effective = notice.effectiveMb ?: return

    Column(modifier = modifier.padding(start = 2.dp, end = 8.dp, top = 4.dp)) {
        if (notice.clamped) {
            Text(
                text = stringResource(R.string.ram_notice_clamped, saved, effective),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        val suggested = notice.suggestedMaxMb
        if (notice.aboveSuggestion && suggested != null) {
            Text(
                text = stringResource(R.string.ram_notice_suggestion, suggested, effective),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
