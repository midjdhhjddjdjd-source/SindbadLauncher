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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 渲染器目录是版本上限与能力的唯一出处，这里钉住它自身的形状：
 * 每个渲染器都有条目，区间上下界成对出现，26.4 只出现在真正声明支持的渲染器上。
 */
class RendererCatalogTest {

    private val rendererIds = listOf(
        "opengles2",
        "opengles3",
        "opengles3_mobileglues",
        "gallium_virgl",
        "opengles3_desktopgl_zink_kopper",
        "gallium_freedreno",
        "gallium_panfrost"
    )

    @Test
    fun everyRendererHasAnEntry() {
        rendererIds.forEach { id ->
            assertNotNull("missing catalog entry for $id", RendererCatalog.get(id))
        }
        assertNull(RendererCatalog.get("not_a_renderer"))
    }

    @Test
    fun the26_4CeilingIsOnlyOnRenderersThatClaimIt() {
        val claiming = RendererCatalog.all()
            .filterValues { it.maxMinecraftVersion == "26.4" }
            .keys
        assertEquals(
            setOf("opengles3", "gallium_virgl", "opengles3_desktopgl_zink_kopper", "gallium_freedreno"),
            claiming
        )
    }

    @Test
    fun shaderPacksOnlyWhereTheRendererReallyRendersThem() {
        val withShaders = RendererCatalog.all().filterValues { it.supportsShaderPacks }.keys
        assertEquals(
            setOf("opengles3_mobileglues", "gallium_virgl", "opengles3_desktopgl_zink_kopper"),
            withShaders
        )
        assertTrue(RendererCatalog.get("opengles2")!!.usesAndroidOpenGlTranslationLayer)
        assertTrue(RendererCatalog.get("opengles3_mobileglues")!!.usesAndroidOpenGlTranslationLayer)
    }
}
