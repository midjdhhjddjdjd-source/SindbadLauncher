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

package com.movtery.zalithlauncher.filemanager.viewmodel.controllers

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.filemanager.logic.task.RunResult
import com.movtery.zalithlauncher.filemanager.logic.task.TaskKind
import com.movtery.zalithlauncher.filemanager.logic.task.TaskManager
import com.movtery.zalithlauncher.filemanager.os.FmLog
import com.movtery.zalithlauncher.filemanager.viewmodel.FmSnackbar
import com.movtery.zalithlauncher.filemanager.viewmodel.DialogIntent
import com.movtery.zalithlauncher.filemanager.viewmodel.FmStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.coroutineContext

private const val TAG = "FmExport"

/**
 * SAF 导出控制器：把选中的文件或整个文件夹复制到用户挑的外部目录。
 *
 * 导入走的是"先落到临时目录，再走粘贴"，导出没法这么做，因为目标在 SAF 那一侧，
 * 只能一边读一边写；目录用递归建 DocumentFile 的方式铺出来。
 */
class ExportController(
    private val context: Context,
    private val taskManager: TaskManager,
    private val store: FmStateStore,
    private val coroutineScope: CoroutineScope
) {
    /** 选好目标前先记下要导出的路径 */
    private var pendingSources: List<Path> = emptyList()

    /**
     * 导出当前选中的条目：先把路径记下来，再让界面去要目标目录
     */
    fun exportSelected() {
        store.dismissDialog()
        val paths = store.selectedEntries().map { it.path }
        if (paths.isEmpty()) return
        pendingSources = paths
        store.updateState {
            it.copy(dialogIntent = DialogIntent.ExportOutputPick)
        }
    }

    fun onExportCancelled() {
        pendingSources = emptyList()
        store.dismissDialog()
    }

    /**
     * 用户挑好了目标目录，开始复制
     */
    fun onExportOutputPicked(treeUri: Uri) {
        val sources = pendingSources
        pendingSources = emptyList()
        if (sources.isEmpty()) {
            store.dismissDialog()
            return
        }

        coroutineScope.launch(Dispatchers.IO) {
            val tree = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
            if (tree == null || !tree.canWrite()) {
                store.emitSnackbar(FmSnackbar(store.stringResolver(R.string.fm_export_no_target)))
                store.dismissDialog()
                return@launch
            }

            val total = sources.sumOf { countFiles(it) }
            var copied = 0
            var failed = 0

            val result = taskManager.run(TaskKind.EXPORT) {
                report(total = total, completed = 0)
                for (source in sources) {
                    coroutineContext.ensureActive()
                    val done = runCatching {
                        copyInto(source, tree) { name ->
                            copied++
                            report(completed = copied, currentName = name)
                        }
                    }.onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        FmLog.error(TAG, "Could not export ${source.fileName}", it)
                        failed++
                    }.getOrDefault(0)
                    if (done == 0 && failed == 0) failed++
                }
            }

            store.dismissDialog()
            when (result) {
                is RunResult.Ok -> {
                    val message = if (failed == 0) {
                        context.getString(R.string.fm_export_done, copied)
                    } else {
                        context.getString(R.string.fm_export_partial, copied, failed)
                    }
                    store.emitSnackbar(FmSnackbar(message))
                }
                is RunResult.Failed -> store.emitSnackbar(
                    FmSnackbar(
                        result.error.message?.takeIf { it.isNotBlank() }
                            ?: store.stringResolver(R.string.fm_export_failed)
                    )
                )
                RunResult.Cancelled -> Unit
                is RunResult.Rejected -> store.emitSnackbar(
                    FmSnackbar(store.stringResolver(R.string.fm_task_busy))
                )
            }
        }
    }

    /**
     * 递归复制一个条目到目标目录，返回写成功的文件数
     */
    private suspend fun copyInto(
        source: Path,
        parent: DocumentFile,
        onFile: (String) -> Unit
    ): Int {
        coroutineContext.ensureActive()
        val name = source.fileName?.toString() ?: return 0

        if (Files.isDirectory(source)) {
            val dir = parent.findFile(name)?.takeIf { it.isDirectory }
                ?: parent.createDirectory(name)
                ?: return 0
            var count = 0
            Files.newDirectoryStream(source).use { stream ->
                for (child in stream) {
                    count += copyInto(child, dir, onFile)
                }
            }
            return count
        }

        val target = parent.createFile(mimeTypeOf(name), name)
            ?: parent.findFile(name)
            ?: return 0
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
            Files.newInputStream(source).use { input ->
                input.copyTo(output)
            }
        } ?: return 0
        onFile(name)
        return 1
    }

    /** 估算文件数量，给进度条用 */
    private fun countFiles(source: Path): Int {
        return runCatching {
            if (Files.isDirectory(source)) {
                Files.walk(source).use { stream ->
                    stream.filter { Files.isRegularFile(it) }.count().toInt()
                }
            } else 1
        }.getOrDefault(1)
    }

    private fun mimeTypeOf(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }
}
