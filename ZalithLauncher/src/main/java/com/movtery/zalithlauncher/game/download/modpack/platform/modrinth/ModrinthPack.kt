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
import com.movtery.zalithlauncher.transfer.mrpack.MrPackRules
import com.movtery.zalithlauncher.game.download.modpack.platform.PackPlatform
import com.movtery.zalithlauncher.ui.androidText
import com.movtery.zalithlauncher.utils.file.copyDirectoryContents
import com.movtery.zalithlauncher.utils.file.resolveInside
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
        //获取所有需要下载的模组文件
        val files = manifest.files.mapNotNull { manifestFile ->
            //客户端不支持
            if (manifestFile.env?.client == "unsupported") return@mapNotNull null
            // 清单里的路径会被直接当成本地文件路径用，所以先过一遍安全检查：
            // 一个写着 ../../ 的包不该能把文件写到实例目录外面去。
            // 这里整包拒绝而不是跳过单个文件，因为这不是格式瑕疵，是有人在试探。
            if (!MrPackRules.isSafePath(manifestFile.path)) {
                throw PackNotSupportedException(UnsupportedPackReason.UnsafePath)
            }
            // 光看字符串还不够：符号链接和平台差异只有解析成真实路径才看得见。
            // 落点必须真的在实例目录里，否则整包拒绝，理由和上面同一条。
            val outputFile = File(targetFolder, manifestFile.path).resolveInside(targetFolder)
                ?: throw PackNotSupportedException(UnsupportedPackReason.UnsafePath)
            // 只认 https：明文 http 拉一个要装进游戏的 jar，等于把内容交给路上任何人改。
            // 镜像替换在这之后做，它换出来的地址仍然是 https。
            val secureDownloads = manifestFile.downloads
                .filter { it.startsWith("https://", ignoreCase = true) }
            if (secureDownloads.isEmpty()) {
                throw PackNotSupportedException(UnsupportedPackReason.NoDownloadUrl)
            }

            ModFile(
                outputFile = outputFile,
                downloadUrls = secureDownloads.toTypedArray().mapMCIMMirrorUrls(),
                sha1 = manifestFile.hashes.sha1,
                sha512 = manifestFile.hashes.sha512
            )
        }

        // 先确认这是我们认识的格式，而且确实是 Minecraft 的包：
        // 格式版本不同意味着字段含义可能变了，按现在的规则读只会装出一个奇怪的实例。
        if (manifest.formatVersion != MrPackRules.SUPPORTED_FORMAT_VERSION) {
            throw PackNotSupportedException(UnsupportedPackReason.UnsupportedFormatVersion)
        }
        if (!manifest.game.equals("minecraft", ignoreCase = true)) {
            throw PackNotSupportedException(UnsupportedPackReason.NotMinecraft)
        }

        // 清单得说清楚是哪个 Minecraft 版本，不然装出来的实例没有可启动的目标
        if (manifest.dependencies["minecraft"].isNullOrBlank()) {
            throw PackNotSupportedException(UnsupportedPackReason.MissingGameVersion)
        }

        //获取加载器信息
        val loaders = manifest.dependencies.entries.mapNotNull { (id, version) ->
            when (id) {
                "minecraft" -> null
                "forge" -> ModLoader.FORGE to version
                "neoforge" -> ModLoader.NEOFORGE to version
                "fabric-loader" -> ModLoader.FABRIC to version
                "quilt-loader" -> ModLoader.QUILT to version
                // 点了一个我们不认识的依赖：与其装出一个缺加载器的实例，不如现在拒绝
                else -> throw PackNotSupportedException(UnsupportedPackReason.UnsupportedLoader)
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
}