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

package com.movtery.zalithlauncher.game.download.modpack.platform.modrinth

import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.coroutine.Task
import com.movtery.zalithlauncher.game.addons.modloader.ModLoader
import com.movtery.zalithlauncher.game.download.addon.platform.mcim.mapMCIMMirrorUrls
import com.movtery.zalithlauncher.game.download.modpack.install.ModFile
import com.movtery.zalithlauncher.game.download.modpack.install.ModPackInfo
import com.movtery.zalithlauncher.game.download.modpack.install.ModPackInfoTask
import com.movtery.zalithlauncher.game.download.modpack.install.PackNotSupportedException
import com.movtery.zalithlauncher.game.download.modpack.install.UnsupportedPackReason
import com.movtery.zalithlauncher.transfer.mrpack.MrPackEnv
import com.movtery.zalithlauncher.transfer.mrpack.MrPackFile
import com.movtery.zalithlauncher.transfer.mrpack.MrPackManifest
import com.movtery.zalithlauncher.transfer.mrpack.MrPackRules
import com.movtery.zalithlauncher.game.download.modpack.platform.PackPlatform
import com.movtery.zalithlauncher.ui.androidText
import com.movtery.zalithlauncher.utils.file.copyDirectoryContents
import java.io.File

/**
 * Modrinth 整合包安装信息
 * @param manifest Modrinth 整合包清单
 */
class ModrinthPack(
    root: File,
    private val manifest: ModrinthManifest
) : ModPackInfoTask(
    root = root,
    platform = PackPlatform.Modrinth
) {
    /**
     * 将 Modrinth 的清单读取为 [ModPackInfo] 信息对象
     */
    suspend fun readModrinth(
        task: Task,
        targetFolder: File,
        extractFiles: suspend (internalPath: String, outputDir: File) -> Unit
    ): ModPackInfo {
        // 规则只有一份，在 MrPackRules 里。这里把它跑一遍，然后把拒绝理由翻成
        // 这条导入路径自己的异常类型——不在这条路径里另写一套判断。
        val problem = MrPackRules.check(manifest.toMrPackManifest())
        // 空 files[] 是唯一的例外：内容全在 overrides 里的包是真实存在的做法，
        // 拒绝它只会弄坏能用的包。
        if (problem != null && problem != MrPackRules.Problem.EMPTY_PACK) {
            throw PackNotSupportedException(problem.toUnsupportedReason())
        }

        //获取所有需要下载的模组文件
        val files = manifest.files.mapNotNull { manifestFile ->
            //客户端不支持
            if (manifestFile.env?.client == "unsupported") return@mapNotNull null
            // 只认 https：明文 http 拉一个要装进游戏的 jar，等于把内容交给路上任何人改。
            // 镜像替换在这之后做，它换出来的地址仍然是 https。
            val secureDownloads = manifestFile.downloads
                .filter { it.startsWith("https://", ignoreCase = true) }
            if (secureDownloads.isEmpty()) {
                throw PackNotSupportedException(UnsupportedPackReason.NoDownloadUrl)
            }

            ModFile(
                outputFile = File(targetFolder, manifestFile.path),
                downloadUrls = secureDownloads.toTypedArray().mapMCIMMirrorUrls(),
                sha1 = manifestFile.hashes.sha1,
                sha512 = manifestFile.hashes.sha512
            )
        }

        //获取加载器信息
        val loaders = manifest.dependencies.entries.mapNotNull { (id, version) ->
            when (id) {
                "minecraft" -> null
                "forge" -> ModLoader.FORGE to version
                "neoforge" -> ModLoader.NEOFORGE to version
                "fabric-loader" -> ModLoader.FABRIC to version
                "quilt-loader" -> ModLoader.QUILT to version
                // 加载器是否受支持已经由上面的规则检查过了，这里只需要忽略它
                else -> null
            }
        }

        //提取覆盖包到目标目录
        task.updateProgress(-1f)
        task.updateMessage(androidText(R.string.download_modpack_install_overrides))
        extractFiles("overrides", targetFolder)
        extractFiles("client-overrides", targetFolder)

        return ModPackInfo(
            name = manifest.name,
            summary = manifest.summary,
            files = files,
            loaders = loaders,
            gameVersion = manifest.getGameVersion()
        )
    }

    override suspend fun readInfo(
        task: Task,
        versionFolder: File,
        root: File
    ): ModPackInfo {
        return readModrinth(
            task = task,
            targetFolder = versionFolder,
            extractFiles = { internalPath, outputDir ->
                val sourceDir = internalPath.takeIf { it.isNotBlank() }
                    ?.let { File(root, it) }
                    ?: root
                if (sourceDir.exists()) {
                    //提取文件
                    copyDirectoryContents(
                        from = sourceDir,
                        to = outputDir,
                        onProgress = { progress ->
                            task.updateProgress(progress)
                        }
                    )
                }
            }
        )
    }

    /**
     * 把这条路径的清单转成规则层认识的那一种，好让规则只写一遍。
     */
    private fun ModrinthManifest.toMrPackManifest(): MrPackManifest = MrPackManifest(
        formatVersion = formatVersion,
        game = game,
        versionId = versionId,
        name = name,
        summary = summary,
        files = files.map { file ->
            MrPackFile(
                path = file.path,
                hashes = mapOf(
                    "sha1" to file.hashes.sha1,
                    "sha512" to file.hashes.sha512
                ),
                downloads = file.downloads.toList(),
                fileSize = file.fileSize,
                env = file.env?.let { env ->
                    MrPackEnv(client = env.client, server = env.server)
                }
            )
        },
        dependencies = dependencies
    )

    /**
     * 规则层的拒绝理由 -> 这条导入路径的异常理由。
     */
    private fun MrPackRules.Problem.toUnsupportedReason(): UnsupportedPackReason = when (this) {
        MrPackRules.Problem.UNSUPPORTED_FORMAT_VERSION -> UnsupportedPackReason.UnsupportedFormatVersion
        MrPackRules.Problem.NOT_MINECRAFT -> UnsupportedPackReason.NotMinecraft
        MrPackRules.Problem.MISSING_MINECRAFT_VERSION -> UnsupportedPackReason.MissingGameVersion
        MrPackRules.Problem.UNSUPPORTED_LOADER -> UnsupportedPackReason.UnsupportedLoader
        MrPackRules.Problem.UNSAFE_PATH -> UnsupportedPackReason.UnsafePath
        MrPackRules.Problem.NO_DOWNLOAD_URL -> UnsupportedPackReason.NoDownloadUrl
        MrPackRules.Problem.MISSING_HASHES,
        MrPackRules.Problem.UNREADABLE_MANIFEST,
        MrPackRules.Problem.EMPTY_PACK -> UnsupportedPackReason.UnsupportedFormat
    }
}
