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

package com.movtery.zalithlauncher.game.coop

import java.security.MessageDigest

/**
 * 联机邀请里的模组指纹：只说"两边是不是同一套"，不说缺哪一个。
 *
 * 只用手上已有的模组信息（模组自己声明的 id 和版本），不读文件名、不带路径、不改任何设置。
 * 默认不带：房主要先勾选，界面上会把"将要发出去的内容"原样写出来。
 *
 * 指纹能回答的问题只有一个：两边的启用模组集合是否完全一致。
 * 不一致时，它不知道差在哪，界面上就只说"不一样"。
 *
 * 纯逻辑，不依赖 Android，可以在电脑上测。
 */
object CoopMods {

    /** 模组再多也不该多到这个数；超过就当"读不全"，不给指纹 */
    const val MAX_MODS = 1000

    /** 指纹取 SHA-256 十六进制的前 12 个字符 */
    const val HASH_HEX_LENGTH = 12

    /** 邀请里的两个参数名 */
    const val PARAM_COUNT = "mods"
    const val PARAM_HASH = "mh"

    private val HASH_PATTERN = Regex("^[0-9a-f]{${HASH_HEX_LENGTH}}$")

    /** 一个模组能贡献的全部信息：id 与版本 */
    data class Entry(val id: String, val version: String)

    sealed interface Fingerprint {
        /** 读不出来、读不全、或者没带：一律不知道 */
        data object Unknown : Fingerprint

        /** 启用模组的数量 + 集合指纹 */
        data class Known(val count: Int, val hash: String) : Fingerprint
    }

    enum class Comparison {
        /** 两边都是已知且完全一致 */
        SAME,

        /** 两边都已知但不一致；差在哪不知道 */
        DIFFERENT,

        /** 至少一边不知道 */
        UNKNOWN
    }

    /**
     * 由一组模组信息算出指纹。
     *
     * @param entries 启用模组的 id 与版本；任一项的 id 或版本是空的，就整组当作读不全（[Fingerprint.Unknown]）
     * @param readable 扫描本身是否成功；失败、被打断、或里面有读不出来的模组都传 false
     * @param enabledFiles 模组目录里启用的模组文件个数；给了就必须和读到的条数一致，
     *                     不一致说明有文件没读出来，整组当作不知道，绝不拿一部分去算指纹
     */
    fun fingerprint(
        entries: List<Entry?>?,
        readable: Boolean = true,
        enabledFiles: Int? = null
    ): Fingerprint {
        if (!readable || entries == null) return Fingerprint.Unknown
        if (enabledFiles != null && enabledFiles != entries.size) return Fingerprint.Unknown
        if (entries.size > MAX_MODS) return Fingerprint.Unknown
        val lines = ArrayList<String>(entries.size)
        for (entry in entries) {
            val id = entry?.id?.trim()?.lowercase().orEmpty()
            val version = entry?.version?.trim()?.lowercase().orEmpty()
            if (id.isEmpty() || version.isEmpty()) return Fingerprint.Unknown
            lines.add("$id@$version")
        }
        lines.sort()
        return Fingerprint.Known(count = lines.size, hash = hashOf(lines))
    }

    /** 对已排好序的行做 SHA-256，取前 12 个十六进制字符 */
    fun hashOf(sortedLines: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(sortedLines.joinToString("\n").toByteArray(Charsets.UTF_8))
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return hex.substring(0, HASH_HEX_LENGTH)
    }

    /** 邀请里要写的数量；不知道就写空（等于不带） */
    fun countParam(fingerprint: Fingerprint): String = when (fingerprint) {
        is Fingerprint.Unknown -> ""
        is Fingerprint.Known -> fingerprint.count.toString()
    }

    /** 邀请里要写的指纹；不知道就写空（等于不带） */
    fun hashParam(fingerprint: Fingerprint): String = when (fingerprint) {
        is Fingerprint.Unknown -> ""
        is Fingerprint.Known -> fingerprint.hash
    }

    /**
     * 从邀请里的两个参数读回指纹。两个都得像样才算已知，否则就是不知道。
     */
    fun parse(countRaw: String?, hashRaw: String?): Fingerprint {
        val count = countRaw?.trim()?.toIntOrNull() ?: return Fingerprint.Unknown
        if (count < 0 || count > MAX_MODS) return Fingerprint.Unknown
        val hash = hashRaw?.trim()?.lowercase().orEmpty()
        if (!HASH_PATTERN.matches(hash)) return Fingerprint.Unknown
        return Fingerprint.Known(count, hash)
    }

    /**
     * 比一比。只回答一致、不一致、不知道三种。
     */
    fun compare(host: Fingerprint, guest: Fingerprint): Comparison {
        if (host !is Fingerprint.Known || guest !is Fingerprint.Known) return Comparison.UNKNOWN
        return if (host.count == guest.count && host.hash == guest.hash) Comparison.SAME else Comparison.DIFFERENT
    }
}
