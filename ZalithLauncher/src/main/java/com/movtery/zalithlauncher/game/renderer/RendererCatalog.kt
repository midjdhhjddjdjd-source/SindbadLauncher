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

package com.movtery.zalithlauncher.game.renderer

/**
 * 渲染器目录：与单个渲染器实现无关的横向信息。
 *
 * 每个渲染器的兼容区间、推荐徽章、是否真的支持光影包、是否为 Android OpenGL 翻译层，
 * 都集中在这里，而不是散落在各自的实现里。这样界面、推荐和版本上限可以按同一份数据判断。
 *
 * 移植自 Turtle Launcher（Endiq-jar/TurtleLauncher）的 RendererCatalog，
 * 它本身来自 Zalith Launcher 2 的渲染器集合。
 */
object RendererCatalog {

    enum class Badge { RECOMMENDED, STABLE, EXPERIMENTAL }

    data class Entry(
        /** 包含下界，例如 "1.16.5"；null 表示没有下界 */
        val minMinecraftVersion: String? = null,
        /** 包含上界，例如 "26.4"；null 表示没有上界 */
        val maxMinecraftVersion: String? = null,
        val badge: Badge,
        /**
         * 这个渲染器下光影包（Iris / OptiFine 那类）是否真的能渲染出来。
         * Mesa 的 gallium 后端（VirGL、Kopper Zink、MobileGlues）支持。
         */
        val supportsShaderPacks: Boolean = false,
        /** 只有作为 Android OpenGL 翻译层的渲染器为 true */
        val usesAndroidOpenGlTranslationLayer: Boolean = false
    )

    private val entries: Map<String, Entry> = mapOf(
        "opengles2" to Entry(
            maxMinecraftVersion = "1.21.4",
            badge = Badge.STABLE,
            usesAndroidOpenGlTranslationLayer = true
        ),
        "opengles3" to Entry(
            maxMinecraftVersion = "26.4",
            badge = Badge.STABLE,
            usesAndroidOpenGlTranslationLayer = true
        ),
        "opengles3_mobileglues" to Entry(
            badge = Badge.RECOMMENDED,
            supportsShaderPacks = true,
            usesAndroidOpenGlTranslationLayer = true
        ),
        "gallium_virgl" to Entry(
            maxMinecraftVersion = "26.4",
            badge = Badge.EXPERIMENTAL,
            supportsShaderPacks = true
        ),
        "opengles3_desktopgl_zink_kopper" to Entry(
            maxMinecraftVersion = "26.4",
            badge = Badge.STABLE,
            supportsShaderPacks = true
        ),
        "gallium_freedreno" to Entry(
            maxMinecraftVersion = "26.4",
            badge = Badge.EXPERIMENTAL
        ),
        "gallium_panfrost" to Entry(
            maxMinecraftVersion = "1.21.4",
            badge = Badge.EXPERIMENTAL
        )
    )

    fun get(rendererId: String): Entry? = entries[rendererId]

    fun all(): Map<String, Entry> = entries
}
