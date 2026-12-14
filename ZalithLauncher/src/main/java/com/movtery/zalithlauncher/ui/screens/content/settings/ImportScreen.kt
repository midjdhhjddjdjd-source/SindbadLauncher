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

package com.movtery.zalithlauncher.ui.screens.content.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import com.movtery.zalithlauncher.importer.ImportSummary
import com.movtery.zalithlauncher.importer.MigrationPreview
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.importer.LauncherImport
import com.movtery.zalithlauncher.ui.base.BaseScreen
import com.movtery.zalithlauncher.ui.components.AnimatedLazyColumn
import com.movtery.zalithlauncher.ui.components.animated
import com.movtery.zalithlauncher.ui.screens.NestedNavKey
import com.movtery.zalithlauncher.ui.screens.NormalNavKey
import com.movtery.zalithlauncher.ui.screens.TitledNavKey
import com.movtery.zalithlauncher.ui.screens.content.settings.layouts.CardPosition
import com.movtery.zalithlauncher.ui.screens.content.settings.layouts.SettingsCard
import com.movtery.zalithlauncher.ui.screens.content.settings.layouts.SettingsCardColumn
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.launch

private const val TAG = "ImportScreen"

/**
 * 从别的启动器导入：账号、版本目录、存档，以及本启动器格式的控制布局。
 *
 * Android 13 起读不到别的应用的数据目录，所以整条路径都走系统文件选择器，
 * 用户自己选那个文件夹交给我们。
 */
@Composable
fun ImportScreen(
    key: NestedNavKey.Settings,
    settingsScreenKey: TitledNavKey?,
    mainScreenKey: TitledNavKey?
) {
    BaseScreen(
        Triple(key, mainScreenKey, false),
        Triple(NormalNavKey.Settings.Import, settingsScreenKey, false)
    ) { isVisible ->
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var running by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var summary by remember { mutableStateOf<ImportSummary.Summary?>(null) }

        var pending by remember { mutableStateOf<Pair<Uri, MigrationPreview.Preview>?>(null) }

        fun runImport(uri: Uri) {
            running = true
            scope.launch {
                val outcome = runCatching { LauncherImport.importFrom(context, uri) }
                running = false
                outcome.fold(
                    onSuccess = { result ->
                        val imported = ImportSummary.of(
                            accounts = result.accounts,
                            versions = result.instances.size,
                            worlds = result.worlds,
                            layouts = result.layouts,
                            sharedFiles = result.sharedContent,
                            notImported = result.skipped
                        )
                        message = if (imported.nothingCopied) {
                            context.getString(R.string.import_summary_none)
                        } else {
                            context.getString(
                                R.string.import_summary_copied,
                                imported.accounts,
                                imported.versions,
                                imported.worlds,
                                imported.layouts,
                                imported.sharedFiles
                            )
                        }
                        summary = imported
                    },
                    onFailure = { error ->
                        Logger.error(TAG, "Import failed", error)
                        message = context.getString(
                            R.string.import_failed,
                            error.message ?: error.javaClass.simpleName
                        )
                        summary = null
                    }
                )
            }
        }

        val picker = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            running = true
            scope.launch {
                // 先只读地看一遍：用户看到会复制什么、跳过什么之后再决定，预览本身什么都不写
                val preview = runCatching { LauncherImport.preview(context, uri) }
                    .onFailure { Logger.error(TAG, "Preview failed", it) }
                    .getOrNull()
                running = false
                if (preview == null) {
                    // 读不出预览（没有 versions 文件夹等）：照旧直接导入，账号和布局可能还在
                    runImport(uri)
                } else {
                    pending = uri to preview
                }
            }
        }

        AnimatedLazyColumn(
            modifier = Modifier.fillMaxSize(),
            isVisible = isVisible,
            contentPadding = PaddingValues(all = 12.dp)
        ) {
            animatedItem { ctx ->
                SettingsCardColumn(modifier = Modifier.animated(ctx)) {
                    SettingsCard(
                        modifier = Modifier.fillMaxWidth(),
                        position = CardPosition.Single
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.import_guide_title),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = stringResource(R.string.import_guide_step1),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.import_guide_step2),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.import_guide_step3),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            animatedItem { ctx ->
                SettingsCardColumn(modifier = Modifier.animated(ctx)) {
                    SettingsCard(
                        position = CardPosition.Single,
                        title = stringResource(R.string.import_pick_title),
                        summary = stringResource(R.string.import_pick_summary),
                        enabled = !running,
                        onClick = { picker.launch(null) }
                    )
                }
            }

            if (running) {
                animatedItem { ctx ->
                    Row(
                        modifier = Modifier
                            .animated(ctx)
                            .fillMaxWidth()
                            .padding(all = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Text(
                            text = stringResource(R.string.import_in_progress),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            animatedItem { ctx ->
                Column(
                    modifier = Modifier
                        .animated(ctx)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.import_what_title),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = stringResource(R.string.import_what_body),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        pending?.let { (uri, preview) ->
            val size = android.text.format.Formatter.formatFileSize(context, preview.bytesToCopy)
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(text = stringResource(R.string.import_preview_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (preview.nothingToCopy) {
                            Text(text = stringResource(R.string.import_preview_nothing))
                        } else {
                            Text(
                                text = stringResource(
                                    R.string.import_preview_new,
                                    preview.newInstances,
                                    preview.newWorlds,
                                    preview.shared.copy.size,
                                    size
                                )
                            )
                        }
                        if (preview.skippedInstances + preview.skippedWorlds + preview.shared.skipped.size > 0) {
                            Text(
                                text = stringResource(
                                    R.string.import_preview_skipped,
                                    preview.skippedInstances,
                                    preview.skippedWorlds,
                                    preview.shared.skipped.size
                                ),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (preview.incompleteItems > 0) {
                            Text(
                                text = stringResource(R.string.import_preview_incomplete, preview.incompleteItems),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Text(
                            text = stringResource(R.string.import_preview_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pending = null
                            runImport(uri)
                        }
                    ) {
                        Text(text = stringResource(R.string.import_preview_start))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pending = null }) {
                        Text(text = stringResource(R.string.generic_cancel))
                    }
                }
            )
        }

        val shown = message
        if (shown != null) {
            AlertDialog(
                onDismissRequest = {
                    message = null
                    summary = null
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            message = null
                            summary = null
                        }
                    ) {
                        Text(text = stringResource(R.string.generic_done))
                    }
                },
                title = { Text(text = stringResource(R.string.import_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = shown)
                        summary?.let { result ->
                            if (result.skipped.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.import_summary_skipped, result.skipped.size) +
                                        "\n" + result.skipped.take(5).joinToString("\n"),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            if (result.failed.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.import_summary_failed, result.failed.size) +
                                        "\n" + result.failed.take(5).joinToString("\n"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            )
        }
    }
}
