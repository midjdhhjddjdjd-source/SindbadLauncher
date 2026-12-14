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

package com.movtery.zalithlauncher.ui.screens.content.versions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.diagnostics.Decision
import com.movtery.zalithlauncher.game.diagnostics.DecisionEvaluator
import com.movtery.zalithlauncher.game.diagnostics.DecisionApplier
import com.movtery.zalithlauncher.game.diagnostics.DecisionStore
import com.movtery.zalithlauncher.game.diagnostics.LaunchRecord
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.ui.base.BaseScreen
import com.movtery.zalithlauncher.ui.components.AnimatedColumn
import com.movtery.zalithlauncher.ui.components.SimpleAlertDialog
import com.movtery.zalithlauncher.ui.components.animated
import com.movtery.zalithlauncher.ui.components.verticalScrollWithBar
import com.movtery.zalithlauncher.ui.screens.NestedNavKey
import com.movtery.zalithlauncher.ui.screens.NormalNavKey
import com.movtery.zalithlauncher.ui.screens.TitledNavKey
import com.movtery.zalithlauncher.ui.screens.content.versions.layouts.VersionChunkBackground
import com.movtery.zalithlauncher.utils.formatDate
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "LaunchRecords"

/** 记录里的时间显示成分钟就够，秒没人看 */
private const val MS_PER_MINUTE = 60_000L

/**
 * 这个版本的启动记录。
 *
 * 三块：决策层当前的一条建议（如果它够确定）、这个版本上做过的决定、以及每一局的记录。
 * 建议只是建议：这个界面不会替用户改任何设置，按掉之后就记下来，同一个建议不再提。
 */
@Composable
fun LaunchRecordScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    version: Version,
    backToMainScreen: () -> Unit
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val context = LocalContext.current
    var revision by remember { mutableStateOf(0) }
    var records by remember(version) { mutableStateOf(emptyList<LaunchRecord.Record>()) }
    var decisions by remember(version) { mutableStateOf(emptyList<Decision>()) }
    var suggestion by remember(version) { mutableStateOf<DecisionEvaluator.Suggestion?>(null) }
    var logTail by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(version, revision) {
        withContext(Dispatchers.IO) {
            val versionName = version.getVersionName()
            records = LaunchRecord.all(context).filter { it.versionName == versionName }
            decisions = DecisionStore.forVersion(context, versionName)
            suggestion = runCatching {
                DecisionEvaluator.evaluate(context, version)
            }.onFailure {
                Logger.warning(TAG, "Could not evaluate the launch records", it)
            }.getOrNull()
        }
    }

    BaseScreen(
        levels1 = listOf(Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)),
        Triple(NormalNavKey.Versions.LaunchRecords, versionsScreenKey, false)
    ) { isVisible ->
        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScrollWithBar(state = rememberScrollState())
                .padding(all = 12.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                SuggestionCard(
                    modifier = Modifier.animated(ctx),
                    suggestion = suggestion,
                    onDismiss = { current ->
                        DecisionStore.dismiss(
                            context,
                            Decision(
                                key = current.key,
                                versionName = version.getVersionName(),
                                kind = current.kind,
                                subject = current.subject,
                                numbers = current.numbers
                            )
                        )
                        revision++
                    }
                )
            }

            AnimatedItem { ctx ->
                DecisionsCard(
                    modifier = Modifier.animated(ctx),
                    decisions = decisions,
                    onUndo = { decision ->
                        DecisionApplier.undo(context, version, decision)
                        revision++
                    },
                    onRelease = { key ->
                        DecisionStore.release(context, key, version.getVersionName())
                        revision++
                    }
                )
            }

            AnimatedItem { ctx ->
                RecordsCard(
                    modifier = Modifier.animated(ctx),
                    records = records,
                    onShowLogTail = { tail -> logTail = tail }
                )
            }
        }

        logTail?.let { tail ->
            SimpleAlertDialog(
                title = stringResource(R.string.launch_records_tail_title),
                text = tail.joinToString("\n"),
                onDismiss = { logTail = null }
            )
        }
    }
}

@Composable
private fun SuggestionCard(
    modifier: Modifier = Modifier,
    suggestion: DecisionEvaluator.Suggestion?,
    onDismiss: (DecisionEvaluator.Suggestion) -> Unit
) {
    VersionChunkBackground(
        modifier = modifier,
        paddingValues = PaddingValues(all = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                text = stringResource(R.string.launch_records_suggestion_title),
                style = MaterialTheme.typography.labelLarge
            )

            if (suggestion == null) {
                Text(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    text = stringResource(R.string.launch_records_suggestion_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    text = suggestionSentence(suggestion.kind, suggestion.subject, suggestion.numbers),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    text = stringResource(R.string.launch_records_suggestion_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.padding(end = 12.dp),
                        onClick = { onDismiss(suggestion) }
                    ) {
                        Text(text = stringResource(R.string.launch_records_suggestion_dismiss))
                    }
                }
            }
        }
    }
}

@Composable
private fun DecisionsCard(
    modifier: Modifier = Modifier,
    decisions: List<Decision>,
    onUndo: (Decision) -> Unit,
    onRelease: (String) -> Unit
) {
    VersionChunkBackground(
        modifier = modifier,
        paddingValues = PaddingValues(all = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                text = stringResource(R.string.launch_records_decisions_title),
                style = MaterialTheme.typography.labelLarge
            )

            if (decisions.isEmpty()) {
                Text(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    text = stringResource(R.string.launch_records_decisions_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                decisions.forEach { decision ->
                    if (decision.state == Decision.State.DECLINED) {
                        //看过，没动手：一句话说清为什么
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text = declineSentence(decision.reason),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text(
                                text = suggestionSentence(
                                    decision.kind,
                                    decision.subject,
                                    decision.numbers
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = stringResource(
                                    when (decision.state) {
                                        Decision.State.APPLIED -> R.string.launch_records_decision_applied
                                        else -> R.string.launch_records_decision_dismissed
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (decision.state == Decision.State.APPLIED) {
                                //一按就回到改之前的值，并且把这个设置交给用户
                                OutlinedButton(
                                    modifier = Modifier.padding(top = 4.dp),
                                    onClick = { onUndo(decision) }
                                ) {
                                    Text(text = stringResource(R.string.launch_records_decision_undo))
                                }
                            }
                            if (decision.state == Decision.State.DISMISSED) {
                                //锁上就得能解开，否则这个设置就永远没人管了
                                OutlinedButton(
                                    modifier = Modifier.padding(top = 4.dp),
                                    onClick = { onRelease(decision.key) }
                                ) {
                                    Text(text = stringResource(R.string.launch_records_decision_release))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordsCard(
    modifier: Modifier = Modifier,
    records: List<LaunchRecord.Record>,
    onShowLogTail: (List<String>) -> Unit
) {
    VersionChunkBackground(
        modifier = modifier,
        paddingValues = PaddingValues(all = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Text(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                text = stringResource(R.string.launch_records_records_title),
                style = MaterialTheme.typography.labelLarge
            )

            if (records.isEmpty()) {
                Text(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    text = stringResource(R.string.launch_records_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                records.forEach { record ->
                    RecordRow(record = record, onShowLogTail = onShowLogTail)
                }
            }
        }
    }
}

@Composable
private fun RecordRow(
    record: LaunchRecord.Record,
    onShowLogTail: (List<String>) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val endedAt = if (record.endedAt > 0) record.endedAt else record.startedAt
        Text(
            text = formatDate(endedAt, "MM-dd HH:mm"),
            style = MaterialTheme.typography.bodyMedium
        )

        val session = record.session
        if (session != null) {
            Text(
                text = stringResource(
                    R.string.launch_records_line_fps,
                    session.fpsAvg,
                    session.fpsP5,
                    session.fpsMin,
                    session.slowSeconds
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(
                    R.string.launch_records_line_memory,
                    session.peakAppMemoryMb,
                    session.minSystemAvailableMb,
                    session.lowMemoryEvents
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(
                    R.string.launch_records_line_duration,
                    (session.durationMs / MS_PER_MINUTE).toInt(),
                    session.samples
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = stringResource(R.string.launch_records_no_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (record.recoveredFromCrash) {
            Text(
                text = stringResource(R.string.launch_records_crash_badge),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            if (record.logTail.isNotEmpty()) {
                OutlinedButton(
                    modifier = Modifier.padding(top = 4.dp),
                    onClick = { onShowLogTail(record.logTail) }
                ) {
                    Text(text = stringResource(R.string.launch_records_view_tail))
                }
            }
        }
    }
}

/**
 * 沉默的理由，用一句话说清。
 */
@Composable
private fun declineSentence(reason: Decision.Reason?): String = when (reason) {
    Decision.Reason.TOO_FEW_LAUNCHES -> stringResource(R.string.launch_records_reason_too_few)
    Decision.Reason.MIXED_CAUSES -> stringResource(R.string.launch_records_reason_mixed)
    Decision.Reason.NO_NAMED_SUSPECT -> stringResource(R.string.launch_records_reason_no_suspect)
    Decision.Reason.ONE_CRASH_NO_CORROBORATION -> stringResource(R.string.launch_records_reason_one_crash)
    Decision.Reason.CHARGING_OR_HOT -> stringResource(R.string.launch_records_reason_charging)
    Decision.Reason.OWNED_BY_PERSON -> stringResource(R.string.launch_records_reason_owned)
    Decision.Reason.ALREADY_AT_THE_FLOOR -> stringResource(R.string.launch_records_reason_floor)
    null -> stringResource(R.string.launch_records_reason_too_few)
}

/**
 * 把一条建议拼成一句话。存下来的决定也走这里，所以界面上的说法始终一致。
 */
@Composable
private fun suggestionSentence(
    kind: String,
    subject: String,
    numbers: List<Int>
): String = when (kind) {
    DecisionEvaluator.KIND_DISABLE_MOD -> stringResource(
        R.string.launch_records_suggestion_disable_mod,
        subject
    )
    DecisionEvaluator.KIND_RAISE_MEMORY -> stringResource(
        R.string.launch_records_suggestion_raise_memory,
        numbers.getOrElse(0) { 0 },
        numbers.getOrElse(1) { 0 },
        numbers.getOrElse(2) { 0 },
        numbers.getOrElse(3) { 0 }
    )
    DecisionEvaluator.KIND_LOWER_RESOLUTION -> stringResource(
        R.string.launch_records_suggestion_lower_resolution,
        numbers.getOrElse(0) { 0 },
        numbers.getOrElse(1) { 0 },
        numbers.getOrElse(2) { 0 },
        numbers.getOrElse(3) { 0 }
    )
    DecisionEvaluator.KIND_LOW_END -> stringResource(
        R.string.launch_records_suggestion_low_end,
        numbers.getOrElse(0) { 0 },
        numbers.getOrElse(1) { 0 },
        numbers.getOrElse(2) { 0 }
    )
    else -> ""
}
