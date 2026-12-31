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

package com.movtery.zalithlauncher.game.launch

import com.movtery.zalithlauncher.game.version.installed.GraphicsApi
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.setting.RendererSettings
import java.io.File
import java.util.zip.ZipFile

/**
 * 游戏的图形 API 选项（Minecraft 26.2 起）。
 *
 * options.txt 里的键是 preferredGraphicsBackend，界面上的 options.graphicsApi 只是翻译键名；
 * 值是枚举名的小写形式，写成带引号的字符串。客户端里有
 * net/minecraft/client/PreferredGraphicsApi.class 才说明这个版本认这个键。
 */
object GraphicsApiChoice {
    const val OPTION_KEY = "preferredGraphicsBackend"
    private const val SUPPORT_ENTRY = "net/minecraft/client/PreferredGraphicsApi.class"

    data class Decision(
        /** 这个版本的客户端是否认这个键 */
        val supported: Boolean,
        /** 最终生效的设置值 */
        val setting: GraphicsApi,
        /** 设置来自实例配置还是全局设置 */
        val fromInstance: Boolean,
        /** 启动前 options.txt 里的原值 */
        val existing: String?,
        /** 要写进 options.txt 的值，null 表示保持原样 */
        val writeValue: String?
    )

    /**
     * 用客户端 jar 里有没有 PreferredGraphicsApi 判断这个版本认不认这个键。
     * 认不出来就返回 false，调用方保持 options.txt 原样。
     */
    fun supportsOption(clientJar: File?): Boolean {
        if (clientJar == null || !clientJar.isFile) return false
        return runCatching {
            ZipFile(clientJar).use { it.getEntry(SUPPORT_ENTRY) != null }
        }.getOrDefault(false)
    }

    fun decide(
        version: Version,
        clientJar: File?,
        existing: String?
    ): Decision {
        val instanceSetting = version.getVersionConfig().graphicsApi
        val setting = instanceSetting ?: RendererSettings.graphicsApi.getValue()
        val supported = supportsOption(clientJar)

        val writeValue = when {
            //版本不认这个键：一个值都不写，免得游戏拿到一个它会忽略的东西
            !supported -> null
            //AUTO 和游戏自己的 default 都不动游戏设置
            setting == GraphicsApi.AUTO -> null
            setting == GraphicsApi.DEFAULT -> if (existing == null) GraphicsApi.DEFAULT.option else null
            setting == GraphicsApi.DEFAULT_OPENGL -> if (existing == null) GraphicsApi.OPENGL.option else null
            else -> setting.option
        }

        return Decision(
            supported = supported,
            setting = setting,
            fromInstance = instanceSetting != null,
            existing = existing,
            writeValue = writeValue
        )
    }

    /** 启动日志里要打印的几行，写清楚游戏会拿到什么 */
    fun describe(decision: Decision): List<String> {
        val source = if (decision.fromInstance) "this instance" else "global setting"
        val support = if (decision.supported) {
            "yes"
        } else {
            "no - $OPTION_KEY left untouched, the game ignores it"
        }
        val existing = decision.existing ?: "not set"
        val wrote = decision.writeValue ?: "nothing"
        val outcome = when {
            !decision.supported -> "the version has no graphics API option, so the game runs whatever it has always run"
            decision.writeValue == null -> "the game picks for itself"
            else -> "the game reads ${decision.writeValue}"
        }
        return listOf(
            "Graphics API: ${decision.setting.name} ($source) | version supports $OPTION_KEY=$support",
            "Graphics API: options.txt before launch=$existing | wrote=$wrote | $outcome"
        )
    }
}
