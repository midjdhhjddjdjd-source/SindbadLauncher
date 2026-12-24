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

package com.movtery.zalithlauncher.utils.network

import java.net.URI
import java.util.Locale

/**
 * 明文 http 只在不会离开设备时才可以接受：本机回环。
 * 认证服务器的密码、访问令牌都经过这些地址，明文发出去等于把账号交给同网段上的任何人。
 */
internal fun isLoopbackHost(host: String?): Boolean {
    if (host.isNullOrBlank()) return false
    val normalized = host.trim().lowercase(Locale.ROOT).removeSurrounding("[", "]")
    return normalized == "localhost" ||
        normalized == "::1" ||
        normalized == "0:0:0:0:0:0:0:1" ||
        normalized.startsWith("127.")
}

internal fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()

/**
 * 把非回环的明文 http 升级为 https。
 * 用户手输地址、旧配置里存的地址都可能带 http，这里统一纠正。
 */
internal fun upgradeToHttpsIfPlaintext(url: String): String {
    if (!url.startsWith("http://", ignoreCase = true)) return url
    if (isLoopbackHost(hostOf(url))) return url
    return "https://" + url.substring("http://".length)
}

/**
 * 发送凭据之前的最后一道检查：除本机回环外，不接受明文 http。
 * @throws IllegalArgumentException 地址是明文 http 且不是回环
 */
internal fun requireSecureEndpoint(url: String, what: String): String {
    if (!url.startsWith("http://", ignoreCase = true)) return url
    if (isLoopbackHost(hostOf(url))) return url
    throw IllegalArgumentException("$what must use https, refusing to send credentials to $url")
}
