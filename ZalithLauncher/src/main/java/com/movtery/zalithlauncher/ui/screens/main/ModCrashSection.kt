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

package com.movtery.zalithlauncher.ui.screens.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.version.mod.check.ModCrashAnalyzer

/**
 * 崩溃页面里指出是哪个模组出的问题，并让用户就地停用它。
 *
 * 停用只是把 jar 改名成 `.disabled`，文件还在 mods 目录里，
 * 用户想恢复把后缀去掉即可，不会丢东西。
 */
@Composable
fun ModCrashSection(
    report: ModCrashAnalyzer.Report,
    onRestart: () -> Unit,
    modifier: Modifier = Modifier
) {
    var disabled by remember { mutableStateOf<Set<String>>(emptySet()) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.crash_mod_title),
            style = MaterialTheme.typography.titleSmall
        )

        report.description?.let { description ->
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall
            )
        }

        report.suspects.forEach { suspect ->
            val isDisabled = suspect.jar.name in disabled
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = suspect.title,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = suspect.jar.name,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = evidenceText(suspect.evidence),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (isDisabled) {
                    Text(
                        text = stringResource(R.string.crash_mod_disabled),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                } else {
                    TextButton(
                        onClick = {
                            if (ModCrashAnalyzer.disable(suspect.jar)) {
                                disabled = disabled + suspect.jar.name
                            }
                        }
                    ) {
                        Text(text = stringResource(R.string.crash_mod_disable))
                    }
                }
            }
        }

        if (disabled.isNotEmpty()) {
            Text(
                text = stringResource(R.string.crash_mod_disabled_hint),
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = onRestart) {
                Text(text = stringResource(R.string.crash_mod_restart))
            }
        }
    }
}

@Composable
private fun evidenceText(evidence: ModCrashAnalyzer.Evidence): String = when (evidence) {
    ModCrashAnalyzer.Evidence.NAMED -> stringResource(R.string.crash_mod_evidence_named)
    ModCrashAnalyzer.Evidence.FILE -> stringResource(R.string.crash_mod_evidence_file)
    ModCrashAnalyzer.Evidence.CLASS -> stringResource(R.string.crash_mod_evidence_class)
}
