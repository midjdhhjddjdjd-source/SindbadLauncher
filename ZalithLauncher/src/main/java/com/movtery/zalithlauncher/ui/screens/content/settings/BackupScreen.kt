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

package com.movtery.zalithlauncher.ui.screens.content.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.movtery.zalithlauncher.transfer.BackupManager
import com.movtery.zalithlauncher.transfer.ImportResult
import com.movtery.zalithlauncher.transfer.NotABackupException
import com.movtery.zalithlauncher.transfer.UnsupportedBackupException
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "BackupScreen"

/**
 * 备份与恢复：把设置、账号、皮肤和披风导出成一个文件，或者从文件恢复回来
 */
@Composable
fun BackupScreen(
    key: NestedNavKey.Settings,
    settingsScreenKey: TitledNavKey?,
    mainScreenKey: TitledNavKey?
) {
    BaseScreen(
        Triple(key, mainScreenKey, false),
        Triple(NormalNavKey.Settings.Backup, settingsScreenKey, false)
    ) { isVisible ->
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        var running by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var details by remember { mutableStateOf<String?>(null) }

        //协程里不能调用 @Composable，先把要用的文案取出来
        val unsupportedText = stringResource(R.string.backup_unsupported)
        val notBackupText = stringResource(R.string.backup_not_a_backup)
        val describe: (Throwable) -> String = remember(unsupportedText, notBackupText) {
            { error ->
                when (error) {
                    is UnsupportedBackupException -> unsupportedText
                    is NotABackupException -> notBackupText
                    else -> error.message ?: error.javaClass.simpleName
                }
            }
        }

        val exportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            running = true
            scope.launch {
                val outcome = runCatching { BackupManager.exportTo(context, uri) }
                running = false
                message = outcome.fold(
                    onSuccess = { manifest ->
                        context.getString(
                            R.string.backup_export_done,
                            manifest.settings,
                            manifest.accounts
                        )
                    },
                    onFailure = { error ->
                        Logger.error(TAG, "Could not export the backup", error)
                        context.getString(R.string.backup_failed, describe(error))
                    }
                )
            }
        }

        val importLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            running = true
            scope.launch {
                val outcome = runCatching { BackupManager.importFrom(context, uri) }
                running = false
                outcome.fold(
                    onSuccess = { result: ImportResult ->
                        message = context.getString(
                            R.string.backup_import_done,
                            result.settings.applied,
                            result.accounts.added + result.accounts.updated
                        )
                        details = context.getString(
                            R.string.backup_import_result_details,
                            result.settings.skipped,
                            result.settings.unknown.size,
                            result.accounts.skins,
                            result.accounts.capes
                        )
                    },
                    onFailure = { error ->
                        Logger.error(TAG, "Could not import the backup", error)
                        message = context.getString(R.string.backup_failed, describe(error))
                    }
                )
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
                        position = CardPosition.Top,
                        title = stringResource(R.string.backup_export_title),
                        summary = stringResource(R.string.backup_export_summary),
                        enabled = !running,
                        onClick = {
                            exportLauncher.launch(defaultFileName())
                        }
                    )
                    SettingsCard(
                        position = CardPosition.Bottom,
                        title = stringResource(R.string.backup_import_title),
                        summary = stringResource(R.string.backup_import_summary),
                        enabled = !running,
                        onClick = {
                            //不限定 MIME，各家文件管理器对 zip 的标注不一致，内容由我们自己校验
                            importLauncher.launch(arrayOf("*/*"))
                        }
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
                            text = stringResource(R.string.backup_in_progress),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            animatedItem { ctx ->
                Text(
                    modifier = Modifier
                        .animated(ctx)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    text = stringResource(R.string.backup_warning),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        val shown = message
        if (shown != null) {
            AlertDialog(
                onDismissRequest = {
                    message = null
                    details = null
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            message = null
                            details = null
                        }
                    ) {
                        Text(text = stringResource(R.string.generic_done))
                    }
                },
                title = {
                    Text(text = stringResource(R.string.backup_title))
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = shown)
                        details?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            )
        }
    }
}

private fun defaultFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    return "zalith-backup-$stamp.zip"
}
