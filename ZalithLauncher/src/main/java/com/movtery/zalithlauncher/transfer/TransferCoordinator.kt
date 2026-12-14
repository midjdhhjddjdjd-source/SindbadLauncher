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
import com.movtery.zalithlauncher.transfer.mrpack.MrPackInstaller
import com.movtery.zalithlauncher.transfer.mrpack.MrPackReader
import com.movtery.zalithlauncher.transfer.mrpack.MrPackRules
import com.movtery.zalithlauncher.transfer.mrpack.MrPackWriter
import java.io.File
import java.security.MessageDigest

/**
 * 界面只跟这里打交道：选一个文件进来，或者把一个实例导出去。
 *
 * 把"选哪个格式、起什么名字、失败怎么说"集中在一处，界面就只剩三件事：选文件、
 * 显示进度、显示结果。每一个失败都带着 [Outcome.Failed.messageKey]，那是
 * `strings.xml` 里 `transfer_error_*` 的键名，界面直接拿去翻译，不用自己拼句子。
 */
object TransferCoordinator {

    /** 导出的两种形状 */
    enum class Format {
        /** 给 Modrinth、Prism、Fold Craft 用的 `.mrpack` */
        MRPACK,

        /** 给 Pojav、Amethyst 用的普通目录压缩包 */
        FOLDER
    }

    sealed interface Outcome {
        data class Imported(
            val name: String,
            val files: Int,
            /** 包里没有我们写的标记，名字是按文件名起的 */
            val markerMissing: Boolean
        ) : Outcome

        data class Exported(
            val file: File,
            val files: Int,
            /** 有多少个模组是连文件一起塞进包里的 */
            val overrides: Int
        ) : Outcome

        data class Failed(
            /** `strings.xml` 里的键名 */
            val messageKey: String,
            /** 具体是哪个文件、哪一条路径，界面把它填进 %1$s */
            val detail: String? = null
        ) : Outcome
    }

    /**
     * 按扩展名判断这个文件是什么。
     *
     * `.mrpack` 是 Modrinth 的包，其余按普通目录压缩包处理：另一个启动器导出的东西
     * 不会替我们遵守我们的命名习惯，认扩展名比认内容更不容易误判。
     */
    fun isMrPack(file: File): Boolean =
        file.name.endsWith(".mrpack", ignoreCase = true)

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
     * 从一个用户选中的文件装出一个新实例。
     *
     * [versionsHome] 是 `versions/` 目录；新实例的名字从包里取，取不到就用文件名。
     */
    fun importFrom(
        picked: File,
        versionsHome: File,
        source: MrPackInstaller.Source
    ): Outcome {
        if (!versionsHome.isDirectory && !versionsHome.mkdirs()) {
            return Outcome.Failed("transfer_error_write_failed")
        }

        return if (isMrPack(picked)) {
            importMrPack(picked, versionsHome, source)
        } else {
            importFolder(picked, versionsHome)
        }
    }

    private fun importMrPack(
        picked: File,
        versionsHome: File,
        source: MrPackInstaller.Source
    ): Outcome {
        val read = MrPackReader.read(picked)
        if (read is MrPackReader.Outcome.Invalid) {
            return Outcome.Failed(keyFor(read.problem), read.problem.name)
        }
        val manifest = (read as MrPackReader.Outcome.Valid).manifest
        val name = uniqueName(
            manifest.name.ifBlank { picked.nameWithoutExtension() },
            versionsHome
        )
        val target = File(versionsHome, name)

        return when (val result = MrPackInstaller.install(picked, target, source)) {
            is MrPackInstaller.Result.Installed ->
                Outcome.Imported(name, result.files, markerMissing = false)

            is MrPackInstaller.Result.Refused -> when (result.reason) {
                MrPackInstaller.Reason.INSTANCE_EXISTS ->
                    Outcome.Failed("transfer_error_instance_exists")

                MrPackInstaller.Reason.PACK_INVALID ->
                    Outcome.Failed(keyFor(result.problem), result.problem?.name)

                else -> Outcome.Failed("transfer_error_write_failed")
            }

            is MrPackInstaller.Result.Failed -> when (result.reason) {
                MrPackInstaller.Reason.DOWNLOAD_FAILED -> Outcome.Failed(
                    "transfer_error_download_failed",
                    "${result.missing.size}:${result.missing.take(3).joinToString(", ")}"
                )

                else -> Outcome.Failed("transfer_error_write_failed")
            }
        }
    }

    private fun importFolder(picked: File, versionsHome: File): Outcome {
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
     * 把一个实例导出去。[mods] 只在 [Format.MRPACK] 时用得上：那是实例里每个模组
     * 的下载地址和哈希，[modInput] 可以从文件算出来。
     */
    fun exportInstance(
        instance: File,
        out: File,
        format: Format,
        marker: InstanceFolderTransfer.Marker,
        dependencies: Map<String, String> = emptyMap(),
        mods: List<MrPackWriter.ModInput> = emptyList()
    ): Outcome {
        if (!instance.isDirectory) return Outcome.Failed("transfer_error_unreadable")

        return when (format) {
            Format.FOLDER -> when (val result = InstanceFolderTransfer.export(instance, out, marker)) {
                is InstanceFolderTransfer.ExportResult.Exported ->
                    Outcome.Exported(result.file, result.files, overrides = 0)

                else -> Outcome.Failed("transfer_error_write_failed")
            }

            Format.MRPACK -> {
                val plan = MrPackWriter.plan(
                    name = marker.name.ifBlank { instance.name },
                    versionId = marker.minecraftVersion.ifBlank { "1.0.0" },
                    summary = null,
                    dependencies = dependencies,
                    mods = mods,
                    instanceDir = instance
                )
                if (plan.fileCount == 0) return Outcome.Failed("transfer_error_empty_pack")
                runCatching { MrPackWriter.write(plan, instance, out) }
                    .map { Outcome.Exported(out, plan.manifest.files.size, plan.overrides.size) }
                    .getOrElse { Outcome.Failed("transfer_error_write_failed") }
            }
        }
    }

    /**
     * 给实例里的一个模组算好哈希，界面上把它和它的下载地址一起交进来。
     */
    fun modInput(file: File, path: String, urls: List<String> = emptyList()): MrPackWriter.ModInput =
        MrPackWriter.ModInput(
            path = path,
            urls = urls,
            sha1 = digest(file, "SHA-1"),
            sha512 = digest(file, "SHA-512"),
            fileSize = file.length()
        )

    /** 把拒绝理由翻成 `strings.xml` 里的键名 */
    fun keyFor(problem: MrPackRules.Problem?): String = when (problem) {
        MrPackRules.Problem.UNSAFE_PATH -> "transfer_error_unsafe_path"
        MrPackRules.Problem.UNSUPPORTED_FORMAT_VERSION -> "transfer_error_unsupported_version"
        MrPackRules.Problem.NOT_MINECRAFT -> "transfer_error_not_minecraft"
        MrPackRules.Problem.MISSING_MINECRAFT_VERSION -> "transfer_error_missing_game_version"
        MrPackRules.Problem.UNSUPPORTED_LOADER -> "transfer_error_unsupported_loader"
        MrPackRules.Problem.MISSING_HASHES -> "transfer_error_missing_hashes"
        MrPackRules.Problem.NO_DOWNLOAD_URL -> "transfer_error_no_download"
        MrPackRules.Problem.EMPTY_PACK -> "transfer_error_empty_pack"
        MrPackRules.Problem.UNREADABLE_MANIFEST, null -> "transfer_error_unreadable"
    }

    private fun digest(file: File, algorithm: String): String {
        if (!file.isFile) return ""
        val md = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun File.nameWithoutExtension(): String =
        name.substringBeforeLast('.', name).ifBlank { "instance" }
}
