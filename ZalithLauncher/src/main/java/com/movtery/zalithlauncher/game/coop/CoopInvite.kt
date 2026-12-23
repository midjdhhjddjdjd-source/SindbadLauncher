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

package com.movtery.zalithlauncher.game.coop

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 一个联机邀请：房间号、游戏端口、房主名字。
 *
 * 房间号本身是 Terracotta 的，格式由它自己校验；这里只负责把它和端口装进一个能发出去、
 * 也能念出来让对方手输的东西里。所以这层不做网络，也不猜房间号对不对——那是连上去
 * 那一步才知道的事。
 *
 * 为什么要带端口：单人游戏里"对局域网开放"每次都会随机挑一个端口，只给房间号的话，
 * 对方还得再问一次"端口多少"。
 */
data class CoopInvite(
    val room: String,
    val port: Int = DEFAULT_PORT,
    val hostName: String = "",
    val version: Int = FORMAT_VERSION,
    /**
     * 房主的 Minecraft 版本，例如 `1.20.1`。空 = 邀请里没带（旧邀请，或房主没填），按"不知道"处理，不当成不一样。
     * 只带这三项：版本号、加载器、加载器版本。不带路径、实例名、模组文件名。
     */
    val minecraft: String = "",
    /** 加载器：`fabric`、`forge`、`neoforge`、`quilt` 等；`vanilla` = 没有加载器；空 = 不知道 */
    val loader: String = "",
    val loaderVersion: String = "",
    /**
     * 模组指纹：启用模组的数量与集合哈希。默认空 = 没带（默认关闭，房主要自己勾选）。
     * 只用于判断"两边是不是同一套"，不含名字、文件名、路径。
     */
    val mods: String = "",
    val modHash: String = ""
) {
    /** 邀请里带没带版本信息 */
    val hasMetadata: Boolean get() = minecraft.isNotEmpty() || loader.isNotEmpty()

    /** 邀请里带没带模组指纹 */
    val hasModFingerprint: Boolean get() = CoopMods.parse(mods, modHash) is CoopMods.Fingerprint.Known

    /** 房间号是不是一个能放进 URL 的字符串 */
    val isValid: Boolean
        get() = version == FORMAT_VERSION &&
                room.isNotBlank() &&
                room.length <= MAX_ROOM_LENGTH &&
                port in PORT_RANGE &&
                room.none { it.isWhitespace() || it == '&' || it == '?' || it == '#' }

    /**
     * 变成一条能发出去、也能变成二维码的链接。
     */
    fun toUri(): String {
        val encodedRoom = URLEncoder.encode(room, Charsets.UTF_8.name())
        val encodedName = URLEncoder.encode(hostName, Charsets.UTF_8.name())
        val extra = buildString {
            if (minecraft.isNotEmpty()) append("&mc=").append(URLEncoder.encode(minecraft, Charsets.UTF_8.name()))
            if (loader.isNotEmpty()) append("&loader=").append(URLEncoder.encode(loader, Charsets.UTF_8.name()))
            if (loaderVersion.isNotEmpty()) append("&lv=").append(URLEncoder.encode(loaderVersion, Charsets.UTF_8.name()))
            // 模组指纹只在两个值都像样时写进去；否则当作没带
            if (hasModFingerprint) {
                append("&").append(CoopMods.PARAM_COUNT).append("=").append(mods)
                append("&").append(CoopMods.PARAM_HASH).append("=").append(modHash)
            }
        }
        return "$SCHEME?v=$version&room=$encodedRoom&port=$port&name=$encodedName$extra"
    }

    /**
     * 只有房间号的那一份，用来念给对方听。
     */
    fun typeable(): String = room

    companion object {
        const val FORMAT_VERSION = 1
        const val DEFAULT_PORT = 25565
        const val SCHEME = "sindbad://coop"

        /** 端口 1 到 65535，0 和负数没有意义 */
        val PORT_RANGE = 1..65535

        /** 房间号再长也不该长过这个，长过就是别的东西混进来了 */
        const val MAX_ROOM_LENGTH = 128

        private const val MAX_NAME_LENGTH = 64

        /**
         * 从一条链接里读回邀请。读不出来就返回 null，不猜。
         */
        fun parse(text: String?): CoopInvite? {
            if (text.isNullOrBlank()) return null
            val trimmed = text.trim()
            if (!trimmed.startsWith(SCHEME, ignoreCase = true)) return null

            val queryStart = trimmed.indexOf('?')
            if (queryStart < 0) return null

            val params = trimmed.substring(queryStart + 1)
                .split('&')
                .mapNotNull { part ->
                    val index = part.indexOf('=')
                    if (index <= 0) null
                    else part.substring(0, index) to part.substring(index + 1)
                }
                .toMap()

            val room = params["room"]?.let { decode(it) }?.takeIf { it.isNotBlank() } ?: return null
            val version = params["v"]?.toIntOrNull() ?: FORMAT_VERSION
            val port = params["port"]?.toIntOrNull() ?: DEFAULT_PORT
            val name = params["name"]?.let { decode(it) }.orEmpty().take(MAX_NAME_LENGTH)

            val invite = CoopInvite(
                room = room, port = port, hostName = name, version = version,
                minecraft = cleanTag(params["mc"]),
                loader = cleanTag(params["loader"]).lowercase(),
                loaderVersion = cleanTag(params["lv"]),
                mods = modCountParam(params[CoopMods.PARAM_COUNT], params[CoopMods.PARAM_HASH]),
                modHash = modHashParam(params[CoopMods.PARAM_COUNT], params[CoopMods.PARAM_HASH])
            )
            return invite.takeIf { it.isValid }
        }

        private const val MAX_TAG_LENGTH = 32
        private val TAG_CHARS = Regex("[A-Za-z0-9._+\\-]+")

        /**
         * 版本信息只收"像版本号"的短字符串；别的一律当作没带（不报错，邀请本身照样能用）。
         */
        fun cleanTag(raw: String?): String {
            val value = raw?.let { decode(it) }?.trim().orEmpty()
            return if (value.isNotEmpty() && value.length <= MAX_TAG_LENGTH && TAG_CHARS.matches(value)) value else ""
        }

        private fun modCountParam(countRaw: String?, hashRaw: String?): String =
            CoopMods.countParam(CoopMods.parse(countRaw, hashRaw))

        private fun modHashParam(countRaw: String?, hashRaw: String?): String =
            CoopMods.hashParam(CoopMods.parse(countRaw, hashRaw))

        private fun decode(value: String): String? =
            runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrNull()
    }
}
