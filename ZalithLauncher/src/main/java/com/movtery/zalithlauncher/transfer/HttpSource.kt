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

import com.movtery.zalithlauncher.transfer.mrpack.MrPackInstaller
import java.io.File
import java.net.URI

/**
 * 真正去下载整合包文件的那一层。
 *
 * 只认 https：清单里本来就只有 https，这里再挡一次，免得别的地方把 http 传进来。
 * 下载失败就是失败，不重试：整包装不成会一起回滚，重试交给用户再点一次，
 * 比在后台悄悄重试几次更容易理解。
 */
object HttpSource : MrPackInstaller.Source {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    override fun fetch(url: String, dest: File): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        return runCatching {
            val connection = URI(url).toURL().openConnection()
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            dest.parentFile?.mkdirs()
            connection.getInputStream().use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            true
        }.getOrDefault(false)
    }
}
