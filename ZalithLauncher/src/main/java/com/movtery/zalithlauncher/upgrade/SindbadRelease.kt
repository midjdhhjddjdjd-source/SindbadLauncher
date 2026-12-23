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

package com.movtery.zalithlauncher.upgrade

/**
 * Sindbad 自己的更新来源：只认本仓库的 GitHub 稳定版本，只给一个官方发布页链接。
 *
 * 这里只有纯逻辑（解析、校验、比较），不联网、不碰安卓，方便在电脑上跑测试。
 * 上游 Zalith 的更新源与本启动器无关，不读、不回退。
 */
object SindbadRelease {
    const val OWNER: String = "midjdhhjddjdjd-source"
    const val REPO_NAME: String = "SindbadLauncher"
    const val REPO: String = "$OWNER/$REPO_NAME"
    /** GitHub 公开接口，无需登录 */
    const val API_URL: String = "https://api.github.com/repos/$REPO/releases/latest"
    /** 发布标签的前缀，例如 sindbad-5.0.0 */
    const val TAG_PREFIX: String = "sindbad-"

    /**
     * 一条通过校验的官方版本
     * @param tag 原始标签，例如 sindbad-5.0.0
     * @param versionName 版本名，例如 5.0.0
     * @param versionCode 由版本名换算的版本号（主 * 10000 + 次 * 100 + 修订），与 BuildConfig.VERSION_CODE 同一规则
     * @param pageUrl 官方发布页，已校验属于本仓库且标签一致
     * @param notes 发布说明（Markdown），可能为空
     * @param publishedAt 发布时间原文，可能为空
     */
    data class Release(
        val tag: String,
        val versionName: String,
        val versionCode: Int,
        val pageUrl: String,
        val notes: String,
        val publishedAt: String
    )

    /** 本仓库某标签对应的官方发布页 */
    fun pageUrlOf(tag: String, repo: String = REPO): String =
        "https://github.com/$repo/releases/tag/$tag"

    /**
     * 把版本名换成版本号，规则与打包时一致：主 * 10000 + 次 * 100 + 修订。
     * 只接受三段纯数字；次、修订不超过 99，主不超过 2100，避免溢出的怪标签。
     */
    fun versionCodeOf(name: String): Int? {
        val parts = name.split('.')
        if (parts.size != 3) return null
        val numbers = ArrayList<Int>(3)
        for (part in parts) {
            if (part.isEmpty() || part.length > 4) return null
            if (!part.all { it in '0'..'9' }) return null
            numbers.add(part.toIntOrNull() ?: return null)
        }
        val major = numbers[0]
        val minor = numbers[1]
        val patch = numbers[2]
        if (major > 2100 || minor > 99 || patch > 99) return null
        return major * 10000 + minor * 100 + patch
    }

    /**
     * 解析 GitHub releases/latest 的返回。
     *
     * 任何一项对不上就返回 null（调用方保持安静，不弹窗）：
     * - 不是本仓库的稳定发布（草稿、预发布都不算）
     * - 标签不是 sindbad-X.Y.Z
     * - 发布页链接不是本仓库、同一标签的官方地址
     */
    fun parse(json: String, repo: String = REPO): Release? {
        val fields = topLevelFields(json) ?: return null
        if (fields["draft"] == true || fields["prerelease"] == true) return null
        val tag = fields["tag_name"] as? String ?: return null
        val url = fields["html_url"] as? String ?: return null
        if (!tag.startsWith(TAG_PREFIX)) return null
        val name = tag.removePrefix(TAG_PREFIX)
        val code = versionCodeOf(name) ?: return null
        if (url != pageUrlOf(tag, repo)) return null
        val notes = fields["body"] as? String ?: ""
        val published = fields["published_at"] as? String ?: ""
        return Release(tag, name, code, url, notes, published)
    }

    /**
     * 发布说明只作为文字显示：远端内容不能自己带来跳转目标。
     *
     * - `[文字](地址)` 变成 `文字`
     * - `![说明](地址)` 整段去掉（也不去加载远端图片）
     * - `<地址>` 变成裸文字
     *
     * 界面上唯一的跳转是按钮给的那个、已经校验过的官方发布页。
     */
    fun plainNotes(notes: String): String {
        if (notes.isEmpty()) return notes
        val sb = StringBuilder(notes.length)
        var i = 0
        while (i < notes.length) {
            val c = notes[i]
            if (c == '!' && i + 1 < notes.length && notes[i + 1] == '[') {
                val close = notes.indexOf(']', i + 2)
                if (close > 0 && close + 1 < notes.length && notes[close + 1] == '(') {
                    val end = notes.indexOf(')', close + 2)
                    if (end > 0) {
                        i = end + 1
                        continue
                    }
                }
            }
            if (c == '[') {
                val close = notes.indexOf(']', i + 1)
                if (close > 0 && close + 1 < notes.length && notes[close + 1] == '(') {
                    val end = notes.indexOf(')', close + 2)
                    if (end > 0) {
                        sb.append(notes, i + 1, close)
                        i = end + 1
                        continue
                    }
                }
            }
            if (c == '<') {
                val close = notes.indexOf('>', i + 1)
                if (close > 0) {
                    val inner = notes.substring(i + 1, close)
                    if (inner.startsWith("http://") || inner.startsWith("https://") || inner.contains('@')) {
                        sb.append(inner)
                        i = close + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /**
     * 是否要告诉用户有新版本。用户忽略过的版本不再弹（与旧行为一致）。
     */
    fun shouldNotify(installedCode: Int, release: Release, ignoredCode: Int?): Boolean {
        if (installedCode >= release.versionCode) return false
        return ignoredCode != release.versionCode
    }

    /**
     * 取出 JSON 顶层对象的字段。只认识字符串、true/false/null、数字和容器，
     * 容器整体跳过（这里用不到，也不去解析发布说明里的东西）。
     */
    private fun topLevelFields(json: String): Map<String, Any?>? {
        var i = 0

        fun skipWs() {
            while (i < json.length && json[i].isWhitespace()) i++
        }

        fun readString(): String? {
            if (i >= json.length || json[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < json.length) {
                val c = json[i]
                when {
                    c == '"' -> {
                        i++
                        return sb.toString()
                    }
                    c == '\\' -> {
                        i++
                        if (i >= json.length) return null
                        when (json[i]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 >= json.length) return null
                                val hex = json.substring(i + 1, i + 5)
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> return null
                        }
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            return null
        }

        fun skipContainer() {
            var depth = 0
            while (i < json.length) {
                when (json[i]) {
                    '"' -> {
                        if (readString() == null) return
                    }
                    '{', '[' -> {
                        depth++
                        i++
                    }
                    '}', ']' -> {
                        depth--
                        i++
                        if (depth <= 0) return
                    }
                    else -> i++
                }
            }
        }

        skipWs()
        if (i >= json.length || json[i] != '{') return null
        i++
        val fields = LinkedHashMap<String, Any?>()
        skipWs()
        if (i < json.length && json[i] == '}') return fields
        while (true) {
            skipWs()
            val key = readString() ?: return null
            skipWs()
            if (i >= json.length || json[i] != ':') return null
            i++
            skipWs()
            if (i >= json.length) return null
            val value: Any? = when (json[i]) {
                '"' -> readString() ?: return null
                't' -> {
                    if (!json.startsWith("true", i)) return null
                    i += 4
                    true
                }
                'f' -> {
                    if (!json.startsWith("false", i)) return null
                    i += 5
                    false
                }
                'n' -> {
                    if (!json.startsWith("null", i)) return null
                    i += 4
                    null
                }
                '{', '[' -> {
                    skipContainer()
                    null
                }
                else -> {
                    val start = i
                    while (i < json.length && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) i++
                    json.substring(start, i).toLongOrNull() ?: 0L
                }
            }
            fields[key] = value
            skipWs()
            if (i < json.length && json[i] == ',') {
                i++
                continue
            }
            if (i < json.length && json[i] == '}') return fields
            return null
        }
    }
}
