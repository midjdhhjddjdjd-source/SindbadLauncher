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
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

private const val TAG = "UnpackJreTask"

/** 上次检查运行时版本的时间，放在应用私有目录里 */
private const val CHECK_DIR = "runtime-checks"

/** APK 里固定的运行时清单，记录每个包的大小和 SHA-256 */
private const val MANIFEST_ASSET = "runtimes/manifest.txt"

/** 服务器不支持请求的 Range（本地文件已经不小于服务器上的文件） */
private const val HTTP_RANGE_NOT_SATISFIABLE = 416

/** 手动跟随重定向的跳数上限，跟随时需要保留 Range 请求头 */
private const val MAX_REDIRECTS = 5

/** xz 容器魔数，用来在解包前确认下载到的确实是压缩包 */
private val XZ_MAGIC = byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)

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
            launcherRuntimeVersion = assetManager.open(jre.jrePath + "/version").readString().trim()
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

    /** APK 里这个运行时声明的版本，也就是固定清单里的版本 */
    fun packagedVersion(): String? = launcherRuntimeVersion.takeIf { !isCheckFailed }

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
            // 设备 ABI 是 arm64-v8a 这种名字，archAsString 给的是 arm64 短名，
            // 两者直接比较永远不相等，下载模式曾经因此一个运行时都装不上。
            val abi = Architecture.archAsStringAndroid(ZLApplication.DEVICE_ARCHITECTURE)
            val deviceSupports = Build.SUPPORTED_ABIS.any { it == abi }
            //设备支持这个 ABI 不等于清单里发布了这个 ABI 的包：x86 就没有 Java 25。
            //以前这里只看 ABI，x86 上会把 JRE_25 当成可安装，一直下到 404 才失败。
            val published = manifestPublishesPackFor(abi)
            Logger.info(TAG, "Download mode, device arch $abi supported = $deviceSupports, pack published = $published")
            return deviceSupports && published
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
            // 记下这次检查的时间：三天内不再为同一个运行时重复问远端（规则移植自 MojoLauncher）
            RuntimeCheckStore(File(context.filesDir, CHECK_DIR))
                .write(jre.jreName, System.currentTimeMillis() / 1000L)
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
        //文件名带上运行时版本：升级运行时之后不会接着续传旧版本的残留数据
        val prefix = "${jre.jreName}-$launcherRuntimeVersion"
        val universal = File(cacheDir, "$prefix-universal.tar.xz")
        val platform = File(cacheDir, "$prefix-$archPack")

        //下载失败时保留已下载的部分，重试可以从断点继续，所以只清理其他版本的残留
        clearStaleDownloads(cacheDir, prefix)
        downloadAndInstall(archPack, universal, platform)
    }

    /** 清理同一运行时其他版本留下的下载缓存 */
    private fun clearStaleDownloads(cacheDir: File, keepPrefix: String) {
        val ownPrefix = "${jre.jreName}-"
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith(ownPrefix) && !file.name.startsWith(keepPrefix)) {
                file.delete()
            }
        }
    }

    private suspend fun downloadAndInstall(archPack: String, universal: File, platform: File) {
        updateMessage(context.getString(R.string.unpack_screen_downloading_runtime, jre.jreName))
        download("${jre.jreName}-universal.tar.xz", universal)
        updateMessage(context.getString(R.string.unpack_screen_downloading_runtime, jre.jreName))
        download("${jre.jreName}-$archPack", platform)
        verifyDownloaded(archPack, universal, platform)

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
        //解包成功后才清理缓存；下载或解包失败时保留文件，下次安装可以接着续传
        universal.delete()
        platform.delete()
    }

    /**
     * 解包前按 APK 里固定的清单核对两个包。
     *
     * 清单和 APK 里的 version 文件是一起生成的，两者版本对不上就是构建出错，
     * 与其把错的东西解进运行时目录，不如直接失败让人看到。
     * 摘要不符时删掉下载文件：续传接上去也还是坏包，下一次从头下才可能好。
     */
    private fun verifyDownloaded(archPack: String, universal: File, platform: File) {
        val entry = loadManifestEntry()
            ?: throw RuntimeVerificationException(jre.jreName, "manifest", "runtime is not in the pinned manifest")
        if (entry.version != launcherRuntimeVersion) {
            throw RuntimeVerificationException(
                jre.jreName,
                "manifest",
                "manifest version ${entry.version} does not match the packaged version $launcherRuntimeVersion"
            )
        }
        checkPack(entry.pack(RuntimeManifest.UNIVERSAL), universal)
        checkPack(entry.pack(archPack), platform)
    }

    private fun checkPack(pack: RuntimePack?, file: File) {
        if (pack == null) {
            throw RuntimeVerificationException(jre.jreName, file.name, "no digest published for this pack")
        }
        when (val result = RuntimeDigest.check(file, pack)) {
            is PackCheck.Ok -> Logger.info(TAG, "Verified ${file.name} against the pinned manifest")
            is PackCheck.SizeMismatch -> {
                file.delete()
                throw RuntimeVerificationException(
                    jre.jreName,
                    file.name,
                    "size ${result.actual} does not match the expected ${result.expected}"
                )
            }
            is PackCheck.DigestMismatch -> {
                file.delete()
                throw RuntimeVerificationException(
                    jre.jreName,
                    file.name,
                    "sha256 ${result.actual} does not match the expected ${result.expected}"
                )
            }
        }
    }

    /**
     * 固定清单里有没有这个 ABI 的包。
     *
     * 清单读不出来时按“有”处理：那是构建出错，让下载按原来的方式失败，
     * 别把一个也许能装的运行时从列表里藏起来。
     */
    private fun manifestPublishesPackFor(abi: String): Boolean {
        val entry = loadManifestEntry() ?: return true
        return RuntimeResolver.supportsAbi(entry, abi)
    }

    private fun loadManifestEntry(): RuntimeEntry? {
        val text = runCatching {
            assetManager.open(MANIFEST_ASSET).bufferedReader().use { it.readText() }
        }.getOrElse {
            Logger.warning(TAG, "Failed to read $MANIFEST_ASSET", it)
            return null
        }
        return runCatching { RuntimeManifest.parse(text) }
            .onFailure { Logger.error(TAG, "Failed to parse $MANIFEST_ASSET", it) }
            .getOrNull()
            ?.firstOrNull { it.name == jre.jreName }
    }

    /**
     * 先试主地址，失败再按顺序试备用地址；全部失败才算这次下载失败。
     *
     * 已经下载的部分留在缓存目录：网络中断或应用被系统杀掉之后重试会从断点继续，
     * 而不是把整个包重新下载一遍（Internal-21 两个包合计约 22.7 MB，Internal-25 约 37.4 MB）。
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
            }
        }
        throw RuntimeDownloadException(jre.jreName, fileName, lastError)
    }

    /** 未完成的下载会把它来自哪个地址记在旁边的 .source 文件里 */
    private fun File.resumeMarker(): File = File(parentFile, "$name.source")

    /**
     * 决定这次能不能续传：
     * 只有残留文件来自同一个地址时才续传，换源就丢掉残留从零开始，避免把两个来源的数据拼在一起。
     */
    private fun prepareResume(url: String, target: File): Long {
        val marker = target.resumeMarker()
        val previous = if (marker.isFile) runCatching { marker.readText() }.getOrNull() else null
        if (previous != url) {
            target.delete()
            runCatching {
                marker.parentFile?.mkdirs()
                marker.writeText(url)
            }
            return 0L
        }
        return if (target.isFile) target.length() else 0L
    }

    /**
     * 从单个地址下载，支持断点续传。
     * 重定向手动跟随，否则跳转后 Range 请求头可能丢失，续传就退化成整包重下。
     */
    private fun downloadFrom(url: String, target: File) {
        prepareResume(url, target)
        var restarted = false
        while (true) {
            val resumedFrom = if (target.isFile) target.length() else 0L
            var currentUri = URI(url).toURL()
            var connection: HttpURLConnection? = null
            try {
                var code = -1
                var redirects = 0
                while (true) {
                    val conn = currentUri.openConnection() as HttpURLConnection
                    connection = conn
                    conn.connectTimeout = 30_000
                    conn.readTimeout = 60_000
                    conn.instanceFollowRedirects = false
                    if (resumedFrom > 0) {
                        conn.setRequestProperty("Range", "bytes=$resumedFrom-")
                    }
                    code = conn.responseCode
                    val location = conn.getHeaderField("Location")
                    if (code in 300..308 && !location.isNullOrBlank() && redirects < MAX_REDIRECTS) {
                        redirects++
                        currentUri = currentUri.toURI().resolve(location).toURL()
                        conn.disconnect()
                        continue
                    }
                    break
                }
                val conn = connection ?: throw IOException("No connection for $url")

                if (resumedFrom > 0 && code == HTTP_RANGE_NOT_SATISFIABLE) {
                    val total = conn.getHeaderField("Content-Range")
                        ?.substringAfterLast('/')?.trim()?.toLongOrNull()
                    if (total != null && total == resumedFrom) {
                        //本地文件已经和服务器上的一样大，直接当作下载完成
                        checkXzArchive(target, url)
                        target.resumeMarker().delete()
                        Logger.info(TAG, "${target.name} is already complete (${target.length()} bytes)")
                        return
                    }
                    if (restarted || !target.delete()) {
                        throw IOException("HTTP $code from $url")
                    }
                    //本地残留和服务器上的文件对不上，丢掉重来一次
                    restarted = true
                    continue
                }

                val append = resumedFrom > 0 && code == HttpURLConnection.HTTP_PARTIAL
                if (append) {
                    val rangeStart = conn.getHeaderField("Content-Range")
                        ?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull()
                    if (rangeStart != resumedFrom) {
                        //服务器给出的分段起点和本地文件对不上，丢掉重新下载
                        if (restarted || !target.delete()) {
                            throw IOException("Mismatched resume range from $url")
                        }
                        restarted = true
                        continue
                    }
                }
                if (!append && code != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP $code from $url")
                }
                val expected = conn.contentLengthLong
                val total = if (append) resumedFrom + expected else expected
                conn.inputStream.use { input ->
                    FileOutputStream(target, append).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                if (total > 0 && target.length() != total) {
                    throw IOException("Short download: ${target.length()} of $total bytes from $url")
                }
                checkXzArchive(target, url)
                target.resumeMarker().delete()
                Logger.info(TAG, "Downloaded ${target.name} (${target.length()} bytes, resumed from $resumedFrom)")
                return
            } catch (e: Exception) {
                Logger.error(TAG, "Runtime download failed: ${jre.jreName} $url", e)
                throw e
            } finally {
                connection?.disconnect()
            }
        }
    }

    /** 确认下载到的是 xz 包，避免把错误页面或损坏的文件交给解包流程 */
    private fun checkXzArchive(file: File, url: String) {
        val header = ByteArray(XZ_MAGIC.size)
        val read = file.inputStream().use { it.read(header) }
        if (read != header.size || !header.contentEquals(XZ_MAGIC)) {
            file.delete()
            throw IOException("Downloaded file is not an xz archive: $url")
        }
    }
}
