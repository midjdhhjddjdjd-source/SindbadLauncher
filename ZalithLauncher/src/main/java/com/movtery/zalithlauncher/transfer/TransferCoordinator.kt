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

package com.movtery.zalithlauncher.transfer

import com.movtery.zalithlauncher.transfer.instance.InstanceFolderTransfer
import java.io.File

/**
 * 普通目录压缩包的进出，界面只跟这里打交道。
 *
 * 整合包（`.mrpack`）不在这里：那条路是启动器自己的导入流程
 * （`ModpackImporter` → `PackParser` → `ModPackInstaller`），规则由 `MrPackRules` 把关。
 * 这里只做那套流程没有的一件事——把一个实例导成 Pojav、Amethyst 那种只认目录的启动器
 * 能直接放进去的压缩包，以及把它再读回来。
 */
object TransferCoordinator {

    sealed interface Outcome {
        data class Imported(
            val name: String,
            val files: Int,
            /** 包里没有我们写的标记，名字是按文件名起的 */
            val markerMissing: Boolean
        ) : Outcome

        data class Exported(
            val file: File,
            val files: Int
        ) : Outcome

        data class Failed(
            /** `strings.xml` 里的键名 */
            val messageKey: String,
            /** 具体是哪个文件、哪一条路径，界面把它填进 %1$s */
            val detail: String? = null
        ) : Outcome
    }

    /**
     * 在一个 [versionsHome] 里挑一个还没被占用的名字。
     *
     * 重名不是错误，只是需要另一个名字：`1.21.4` 之后是 `1.21.4 (2)`。
     */
    fun uniqueName(base: String, versionsHome: File): String {
        val cleaned = base.trim().ifBlank { "instance" }
            // 目录名里不能出现路径分隔符，别的符号留着，用户起的名字要认得出
            .replace('/', '_')
            .replace('\\', '_')
        if (!File(versionsHome, cleaned).exists()) return cleaned
        var index = 2
        while (true) {
            val candidate = "$cleaned ($index)"
            if (!File(versionsHome, candidate).exists()) return candidate
            index++
            if (index > 999) return "$cleaned (${System.currentTimeMillis()})"
        }
    }

    /**
     * 把一个目录压缩包装成一个新实例。[versionsHome] 是 `versions/` 目录。
     */
    fun importFrom(picked: File, versionsHome: File): Outcome {
        if (!versionsHome.isDirectory && !versionsHome.mkdirs()) {
            return Outcome.Failed("transfer_error_write_failed")
        }

        val marker = InstanceFolderTransfer.readMarker(picked)
        val name = uniqueName(
            marker?.name?.ifBlank { picked.nameWithoutExtension() }
                ?: picked.nameWithoutExtension(),
            versionsHome
        )
        val target = File(versionsHome, name)

        return when (val result = InstanceFolderTransfer.import(picked, target)) {
            is InstanceFolderTransfer.ImportResult.Imported ->
                Outcome.Imported(name, result.files, result.markerMissing)

            is InstanceFolderTransfer.ImportResult.Refused -> when (result.reason) {
                InstanceFolderTransfer.Reason.INSTANCE_EXISTS ->
                    Outcome.Failed("transfer_error_instance_exists")

                InstanceFolderTransfer.Reason.UNSAFE_PATH ->
                    Outcome.Failed("transfer_error_unsafe_path", result.problem)

                InstanceFolderTransfer.Reason.UNREADABLE_ARCHIVE ->
                    Outcome.Failed("transfer_error_unreadable", result.problem)

                else -> Outcome.Failed("transfer_error_write_failed")
            }
        }
    }

    /**
     * 把一个实例导成一个普通目录压缩包。
     */
    fun exportInstance(
        instance: File,
        out: File,
        marker: InstanceFolderTransfer.Marker
    ): Outcome {
        if (!instance.isDirectory) return Outcome.Failed("transfer_error_unreadable")

        return when (val result = InstanceFolderTransfer.export(instance, out, marker)) {
            is InstanceFolderTransfer.ExportResult.Exported ->
                Outcome.Exported(result.file, result.files)

            else -> Outcome.Failed("transfer_error_write_failed")
        }
    }

    private fun File.nameWithoutExtension(): String =
        name.substringBeforeLast('.', name).ifBlank { "instance" }
}
