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

import java.io.IOException

/**
 * 按需下载运行时失败。
 *
 * 带上运行时名字和下载地址，界面才能说清楚是哪个环境没下来，
 * 而不是笼统地报一句安装失败。
 */
class RuntimeDownloadException(
    val runtimeName: String,
    val url: String,
    cause: Throwable?
) : IOException("Failed to download runtime $runtimeName from $url", cause)
