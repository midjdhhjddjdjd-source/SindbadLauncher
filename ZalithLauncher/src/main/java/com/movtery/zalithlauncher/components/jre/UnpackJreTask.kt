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

package com.movtery.zalithlauncher.components.jre

import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.ZLApplication
import com.movtery.zalithlauncher.components.AbstractUnpackTask
import com.movtery.zalithlauncher.components.InstallableItem
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.path.URL_JRE_BUNDLES
import com.movtery.zalithlauncher.path.URL_JRE_BUNDLES_FALLBACKS
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.file.readString
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URI

private const val TAG = "UnpackJreTask"

/**
 * 安装内置 Java 运行时。
 *
 * 两种打包方式：
 * - bundled：tar.xz 就在 APK 的 assets 里，直接从 assets 流式解包（离线可用）。
 * - download：APK 里只有 version 文件，第一次用到这个运行时才按需下载，
 *   下完同样走 RuntimesManager 的解包流程，所以装出来的目录结构和 bundled 完全一致。
 */
class UnpackJreTask(
    private val context: Context,
    private val jre: Jre
) : AbstractUnpackTask() {
    private lateinit var assetManager: AssetManager
    private lateinit var launcherRuntimeVersion: String
    private var isCheckFailed: Boolean = false

    init {
        runCatching {
            assetManager = context.assets
            launcherRuntimeVersion = assetManager.open(jre.jrePath + "/version").readString()
            if (!isJreArchSupported()) {
                //当前设备架构不支持使用这个环境
                isCheckFailed = true
            }
        }.onFailure { e ->
            Logger.warning(TAG, "Failed to init jre version. assetsPath=${jre.jrePath}/version", e)
            isCheckFailed = true
        }
    }

    fun isCheckFailed() = isCheckFailed

    override suspend fun checkState(): InstallableItem.State {
        if (isCheckFailed) return InstallableItem.State.NOT_EXISTS

        return runCatching {
            val installedRuntimeVersion = RuntimesManager.loadInternalRuntimeVersion(jre.jreName)
            when {
                //未安装该环境
                installedRuntimeVersion == null -> InstallableItem.State.NOT_STARTED
                launcherRuntimeVersion != installedRuntimeVersion -> InstallableItem.State.PENDING
                else -> InstallableItem.State.FINISHED
            }
        }.onFailure { e ->
            Logger.error("CheckJre", "An exception occurred while detecting the Java Runtime.", e)
        }.getOrElse {
            //检查失败，要求重新进行安装
            InstallableItem.State.NOT_STARTED
        }
    }

    /**
     * bundled 模式看 assets 里有没有本机架构的包；
     * download 模式 assets 里没有包，改成看设备本身支不支持。
     */
    private fun isJreArchSupported(): Boolean {
        if (!BuildConfig.BUNDLED_RUNTIMES) {
            val abi = Architecture.archAsString(ZLApplication.DEVICE_ARCHITECTURE)
            val supported = Build.SUPPORTED_ABIS.any { it == abi }
            Logger.info(TAG, "Download mode, device arch $abi supported = $supported")
            return supported
        }
        return runCatching {
            val allPacks = assetManager.list(jre.jrePath) ?: return@runCatching false
            //检查是否包含符合当前设备架构的环境
            val runtime = getRuntimeByArch()
            allPacks.contains(runtime).also {
                Logger.info(TAG, "Device requires environment: ${jre.jrePath}/$runtime, contains = $it")
            }
        }.getOrElse { e ->
            Logger.warning(TAG, "Failed to list assets directory", e)
            false
        }
    }

    private fun getRuntimeByArch() = "bin-" + Architecture.archAsString(ZLApplication.DEVICE_ARCHITECTURE) + ".tar.xz"

    override suspend fun run() {
        runCatching {
            if (BuildConfig.BUNDLED_RUNTIMES) {
                RuntimesManager.installRuntimeBinPack(
                    universalFileInputStream = assetManager.open(jre.jrePath + "/universal.tar.xz"),
                    platformBinsInputStream = assetManager.open(jre.jrePath + "/" + getRuntimeByArch()),
                    name = jre.jreName,
                    binPackVersion = launcherRuntimeVersion,
                    updateProgress = { textRes, textArgs ->
                        updateMessage(context.getString(textRes, *textArgs))
                    }
                )
            } else {
                installFromDownload()
            }
            RuntimesManager.postPrepare(jre.jreName)
        }.onFailure {
            Logger.error("UnpackJre", "Internal JRE unpack failed", it)
        }.getOrThrow()
    }

    /**
     * 下载这个运行时需要的两个包（通用包 + 本机架构包），再交给同一套解包流程。
     */
    private suspend fun installFromDownload() = withContext(Dispatchers.IO) {
        val archPack = getRuntimeByArch()
        val cacheDir = File(context.cacheDir, "jre-download").apply { mkdirs() }
        val universal = File(cacheDir, "${jre.jreName}-universal.tar.xz")
        val platform = File(cacheDir, "${jre.jreName}-$archPack")

        try {
            downloadAndInstall(archPack, universal, platform)
        } catch (e: Throwable) {
            //下载失败别把半截文件留给下一次重试
            universal.delete()
            platform.delete()
            throw e
        }
    }

    private suspend fun downloadAndInstall(archPack: String, universal: File, platform: File) {
        updateMessage(context.getString(R.string.unpack_screen_downloading_runtime, jre.jreName))
        download("${jre.jreName}-universal.tar.xz", universal)
        updateMessage(context.getString(R.string.unpack_screen_downloading_runtime, jre.jreName))
        download("${jre.jreName}-$archPack", platform)

        try {
            universal.inputStream().use { universalStream ->
                platform.inputStream().use { platformStream ->
                    RuntimesManager.installRuntimeBinPack(
                        universalFileInputStream = universalStream,
                        platformBinsInputStream = platformStream,
                        name = jre.jreName,
                        binPackVersion = launcherRuntimeVersion,
                        updateProgress = { textRes, textArgs ->
                            updateMessage(context.getString(textRes, *textArgs))
                        }
                    )
                }
            }
        } finally {
            universal.delete()
            platform.delete()
        }
    }

    /**
     * 先试主地址，失败再按顺序试备用地址；全部失败才算这次下载失败。
     */
    private fun download(fileName: String, target: File) {
        var lastError: Exception? = null
        for (base in listOf(URL_JRE_BUNDLES) + URL_JRE_BUNDLES_FALLBACKS) {
            val url = "$base/$fileName"
            try {
                downloadFrom(url, target)
                return
            } catch (e: Exception) {
                Logger.warning(TAG, "Runtime download failed from $url, trying the next source", e)
                lastError = e
                target.delete()
            }
        }
        throw RuntimeDownloadException(jre.jreName, fileName, lastError)
    }

    private fun downloadFrom(url: String, target: File) {
        try {
            val connection = URI(url).toURL().openConnection()
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            val expected = connection.contentLengthLong
            connection.getInputStream().use { input ->
                target.outputStream().use { output ->
                    val copied = input.copyTo(output, bufferSize = 64 * 1024)
                    if (expected > 0 && copied != expected) {
                        throw IOException("Short download: $copied of $expected bytes from $url")
                    }
                }
            }
            Logger.info(TAG, "Downloaded ${target.name} (${target.length()} bytes)")
        } catch (e: Exception) {
            Logger.error(TAG, "Runtime download failed: ${jre.jreName} $url", e)
            throw e
        }
    }
}
