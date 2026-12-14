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

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.context.copyLocalFile
import com.movtery.zalithlauncher.context.writeLocalFile
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.transfer.HttpSource
import com.movtery.zalithlauncher.transfer.TransferCoordinator
import com.movtery.zalithlauncher.transfer.instance.InstanceFolderTransfer
import com.movtery.zalithlauncher.ui.base.BaseScreen
import com.movtery.zalithlauncher.ui.components.AnimatedColumn
import com.movtery.zalithlauncher.ui.components.animated
import com.movtery.zalithlauncher.ui.components.verticalScrollWithBar
import com.movtery.zalithlauncher.ui.screens.NestedNavKey
import com.movtery.zalithlauncher.ui.screens.NormalNavKey
import com.movtery.zalithlauncher.ui.screens.TitledNavKey
import com.movtery.zalithlauncher.ui.screens.content.versions.layouts.VersionChunkBackground
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "VersionTransfer"

/**
 * 把一个实例搬进来，或者搬出去。
 *
 * 这一页只做三件事：选文件、显示"正在做"、把结果说清楚。认格式、起名字、拼错误
 * 句子都在 [TransferCoordinator] 里，这样界面不持有规则。
 *
 * 导出 `.mrpack` 不在这里：那个走已有的导出流程（`PackType.Modrinth`），
 * 这边只负责普通目录压缩包，也就是 Pojav、Amethyst 那种只认目录的启动器要的形状。
 */
@Composable
fun TransferScreen(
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
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    /** 用户选中的文件叫什么；认扩展名要用它，缓存里的临时名不算数 */
    fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    fun report(outcome: TransferCoordinator.Outcome) {
        message = when (outcome) {
            is TransferCoordinator.Outcome.Imported ->
                context.getString(R.string.transfer_import_done, outcome.name, outcome.files)

            is TransferCoordinator.Outcome.Exported ->
                context.getString(R.string.transfer_export_done, outcome.files)

            is TransferCoordinator.Outcome.Failed -> {
                val base = context.getString(messageFor(outcome.messageKey))
                val detail = outcome.detail
                if (detail.isNullOrBlank()) base else "$base ($detail)"
            }
        }
        busy = false
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        message = null
        val pickedName = displayName(uri) ?: "instance.zip"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(context.cacheDir, "transfer-import-${System.currentTimeMillis()}-$pickedName")
                    context.copyLocalFile(uri, temp)
                    val versionsHome = File(version.getVersionsFolder())
                    val result = TransferCoordinator.importFrom(temp, versionsHome, HttpSource)
                    temp.delete()
                    result
                }.onFailure {
                    Logger.warning(TAG, "Import failed", it)
                }.getOrNull() ?: TransferCoordinator.Outcome.Failed("transfer_error_unreadable")
            }
            report(outcome)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        message = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(context.cacheDir, "transfer-export-${System.currentTimeMillis()}.zip")
                    val marker = InstanceFolderTransfer.Marker(
                        name = version.getVersionName()
                    )
                    val result = TransferCoordinator.exportInstance(
                        instance = version.getVersionPath(),
                        out = temp,
                        marker = marker
                    )
                    if (result is TransferCoordinator.Outcome.Exported) {
                        context.writeLocalFile(temp, uri)
                    }
                    temp.delete()
                    result
                }.onFailure {
                    Logger.warning(TAG, "Export failed", it)
                }.getOrNull() ?: TransferCoordinator.Outcome.Failed("transfer_error_write_failed")
            }
            report(outcome)
        }
    }

    BaseScreen(
        levels1 = listOf(Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)),
        Triple(NormalNavKey.Versions.Transfer, versionsScreenKey, false)
    ) { isVisible ->
        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScrollWithBar(state = rememberScrollState())
                .padding(all = 12.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                VersionChunkBackground(
                    modifier = Modifier.animated(ctx),
                    paddingValues = PaddingValues(all = 8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text = stringResource(R.string.transfer_import_title),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            text = stringResource(R.string.transfer_import_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            enabled = !busy,
                            onClick = { importLauncher.launch("*/*") }
                        ) {
                            Text(text = stringResource(R.string.transfer_import_pick))
                        }
                    }
                }
            }

            AnimatedItem { ctx ->
                VersionChunkBackground(
                    modifier = Modifier.animated(ctx),
                    paddingValues = PaddingValues(all = 8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text = stringResource(R.string.transfer_export_title),
                            style = MaterialTheme.typography.labelLarge
                        )
                        OutlinedButton(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            enabled = !busy,
                            onClick = {
                                exportLauncher.launch("${version.getVersionName()}.zip")
                            }
                        ) {
                            Text(text = stringResource(R.string.transfer_export_as_folder))
                        }
                    }
                }
            }

            AnimatedItem { ctx ->
                Column(
                    modifier = Modifier
                        .animated(ctx)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                    }
                    message?.let { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}

/**
 * 把失败理由的键名翻成资源 id。
 *
 * 写成 when 而不是 `getIdentifier`：编译期就能发现漏了一个键。
 */
private fun messageFor(key: String): Int = when (key) {
    "transfer_error_instance_exists" -> R.string.transfer_error_instance_exists
    "transfer_error_unreadable" -> R.string.transfer_error_unreadable
    "transfer_error_unsafe_path" -> R.string.transfer_error_unsafe_path
    "transfer_error_unsupported_version" -> R.string.transfer_error_unsupported_version
    "transfer_error_not_minecraft" -> R.string.transfer_error_not_minecraft
    "transfer_error_missing_game_version" -> R.string.transfer_error_missing_game_version
    "transfer_error_unsupported_loader" -> R.string.transfer_error_unsupported_loader
    "transfer_error_missing_hashes" -> R.string.transfer_error_missing_hashes
    "transfer_error_no_download" -> R.string.transfer_error_no_download
    "transfer_error_empty_pack" -> R.string.transfer_error_empty_pack
    "transfer_error_download_failed" -> R.string.transfer_error_download_failed
    else -> R.string.transfer_error_write_failed
}
