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

package com.movtery.zalithlauncher.components.lwjgl

import android.content.Context
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * 轻量版不把 LWJGL 3.3.3 放进 APK，第一次有版本需要它时再下载。
 *
 * 清单在 `assets/lwjgl-packs.txt` 里固定下来：每台设备只取自己那一个 ABI 的包，
 * 下载完先核对字节数和 sha256，再解包并逐个文件核对 sha1，任何一步对不上就整个丢掉重来，
 * 不让半个组件留在 components 目录里。
 */
object LwjglOnDemand {
    private const val TAG = "LwjglOnDemand"
    private const val MANIFEST_ASSET = "lwjgl-packs.txt"
    private const val MARKER_FILE = ".pack-sha256"
    private const val MANIFEST_FILE = "manifest.json"

    private data class Pack(
        val baseUrl: String,
        val component: String,
        val abi: String,
        val fileName: String,
        val size: Long,
        val sha256: String
    )

    /**
     * 确保组件已经装在 `components/` 里。装好就什么都不做；缺了就下载。
     */
    suspend fun ensureInstalled(context: Context, component: String) {
        val abi = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())
        val pack = loadPack(context, component, abi)
            ?: throw IOException("$component has no pack for $abi in $MANIFEST_ASSET")

        val target = File(PathManager.DIR_COMPONENTS, component)
        if (isInstalled(target, pack)) {
            LoggerBridge.appendInfo("LWJGL: $component ($abi) is already installed")
            return
        }

        LoggerBridge.appendInfo("LWJGL: $component ($abi) is not in this build, downloading ${pack.fileName}")
        val archive = File(context.cacheDir, "lwjgl-pack").apply { mkdirs() }.let { File(it, pack.fileName) }
        try {
            download(pack, archive)
            extractVerified(archive, target)
            File(target, MARKER_FILE).writeText(pack.sha256)
            LoggerBridge.appendInfo("LWJGL: $component ($abi) installed and verified")
        } catch (e: Exception) {
            Logger.error(TAG, "Failed to install $component for $abi", e)
            throw IOException(
                "$component for $abi could not be installed: ${e.message}. " +
                    "It is downloaded on first use, so this launch needs a connection.",
                e
            )
        } finally {
            if (archive.isFile) archive.delete()
        }
    }

    private fun loadPack(context: Context, component: String, abi: String): Pack? {
        val lines = context.assets.open(MANIFEST_ASSET).bufferedReader().use { it.readLines() }
        var baseUrl = ""
        lines.map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .forEach { line ->
                val parts = line.split(Regex("\\s+"))
                when {
                    parts[0] == "base" && parts.size >= 2 -> baseUrl = parts[1]
                    parts.size >= 5 && parts[0] == component && parts[1] == abi -> return Pack(
                        baseUrl = baseUrl,
                        component = parts[0],
                        abi = parts[1],
                        fileName = parts[2],
                        size = parts[3].toLong(),
                        sha256 = parts[4].lowercase()
                    )
                }
            }
        return null
    }

    private fun isInstalled(target: File, pack: Pack): Boolean {
        if (!File(target, MANIFEST_FILE).isFile) return false
        val marker = File(target, MARKER_FILE)
        if (!marker.isFile || marker.readText().trim() != pack.sha256) return false
        return runCatching { verifyDirectory(target, readManifest(File(target, MANIFEST_FILE))) }
            .getOrDefault(false)
    }

    private fun download(pack: Pack, target: File) {
        val url = "${pack.baseUrl}/${pack.fileName}"
        LoggerBridge.appendInfo("LWJGL: GET $url")
        var current = URI(url).toURL()
        repeat(4) {
            val connection = current.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
            connection.setRequestProperty("User-Agent", "SindbadLauncher")
            try {
                when (connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        connection.inputStream.use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        }
                        verifyArchive(pack, target)
                        return
                    }
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307, 308 -> {
                        val location = connection.getHeaderField("Location")
                            ?: throw IOException("redirect without Location: $current")
                        current = current.toURI().resolve(location).toURL()
                    }
                    else -> throw IOException("HTTP ${connection.responseCode} for $current")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("too many redirects for $url")
    }

    private fun verifyArchive(pack: Pack, file: File) {
        val size = file.length()
        if (size != pack.size) throw IOException("size mismatch: expected ${pack.size}, got $size")
        val digest = sha256(file)
        if (digest != pack.sha256) throw IOException("sha256 mismatch: expected ${pack.sha256}, got $digest")
    }

    private fun extractVerified(archive: File, target: File) {
        val parent = target.parentFile ?: throw IOException("Target has no parent: $target")
        parent.mkdirs()
        val staging = File(parent, ".${target.name}.downloading")
        val backup = File(parent, ".${target.name}.backup")
        if (staging.exists()) staging.deleteRecursively()
        if (!staging.mkdirs()) throw IOException("Cannot create $staging")
        try {
            TarArchiveInputStream(XZCompressorInputStream(archive.inputStream().buffered())).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val name = entry.name
                    if (name.isEmpty() || name.startsWith("/") || name.contains("..")) {
                        throw IOException("unsafe entry in pack: $name")
                    }
                    val output = File(staging, name)
                    if (entry.isDirectory) {
                        output.mkdirs()
                    } else {
                        output.parentFile?.mkdirs()
                        FileOutputStream(output).use { tar.copyTo(it) }
                    }
                    tar.closeEntry()
                }
            }
            val manifest = readManifest(File(staging, MANIFEST_FILE))
            if (!verifyDirectory(staging, manifest)) {
                throw IOException("extracted files failed sha1 verification")
            }
            if (backup.exists()) backup.deleteRecursively()
            if (target.exists() && !target.renameTo(backup)) throw IOException("Cannot move $target aside")
            if (!staging.renameTo(target)) throw IOException("Cannot move $staging into place")
            backup.deleteRecursively()
        } finally {
            if (staging.exists()) staging.deleteRecursively()
            if (backup.exists() && !target.exists()) backup.renameTo(target)
        }
    }

    private data class Entry(val path: String, val size: Long, val sha1: String)

    private fun readManifest(file: File): List<Entry> {
        if (!file.isFile) throw IOException("missing $MANIFEST_FILE")
        val json = JSONObject(file.readText())
        val files = json.getJSONArray("files")
        return (0 until files.length()).map { index ->
            val item = files.getJSONObject(index)
            Entry(item.getString("path"), item.getLong("size"), item.getString("sha1").lowercase())
        }
    }

    private fun verifyDirectory(dir: File, entries: List<Entry>): Boolean {
        if (entries.isEmpty()) return false
        return entries.all { entry ->
            val file = File(dir, entry.path)
            file.isFile && file.length() == entry.size && sha1(file) == entry.sha1
        }
    }

    private fun sha1(file: File) = digest(file, "SHA-1")

    private fun sha256(file: File) = digest(file, "SHA-256")

    private fun digest(file: File, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
