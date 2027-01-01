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

package com.movtery.zalithlauncher.game.renderer.renderers

import com.movtery.zalithlauncher.game.renderer.RendererInterface

/**
 * LTW —— Large Thin Wrapper，MojoLauncher 的桌面 GL 3.3 → GLES 转换层（LGPL-3.0）。
 *
 * 它顶替 libEGL.so 被加载，接管 eglGetProcAddress，把游戏发来的桌面 GL 调用和着色器
 * 转成 GLES。1.21.5 以后的版本在真机上要靠它才画得出来；它需要设备本身支持
 * GLES 3.2 或 GL_EXT_texture_buffer，否则缓冲区纹理那一路会被它静默跳过。
 *
 * 源码不随仓库走：ci/build-ltw.sh 从 MojoLauncher/LTW 的固定提交编出 libltw.so
 * 放进 jniLibs。详见 NOTICE.md 与 docs/ltw-renderer.md。
 */
object LTWRenderer : RendererInterface {
    override fun getRendererId(): String = "opengles3_ltw"

    override fun getUniqueIdentifier(): String = "3f6a1c2e-8b47-4d95-9a10-6c2f5e7b8d31"

    override fun getRendererName(): String = "LTW"

    override fun getRendererSummary(): String = "OpenGL 3.3"

    /**
     * LTW 要把桌面 GL 3.3 翻成 GLES，缓冲区纹理那一路只有 GLES 3.2（或
     * GL_EXT_texture_buffer）才走得通，否则它自己打一行 "Buffer textures aren't supported"
     * 就不画了。所以它要求的是 3.2 级别的硬件，不是默认的 ES2：
     * 声明成 ES2 的话，检查会在 ES3.0 的设备上放行，然后整局没有一帧，最后 JVM exited -1。
     */
    override val requiredGlEs: Int get() = 3

    /**
     * 只声明到我们和上游都覆盖到的版本为止。再往后的版本没有任何证据，不该自动推给用户。
     */
    override fun getMaxMCVersion(): String = "26.4.1"



    override fun getRendererEnv(): Lazy<Map<String, String>> = lazy {
        buildMap {
            // 上下文必须按 ES 3 申请：桥默认按 LIBGL_ES=2 建，LTW 要的是 ES3，
            // 少了这一行 GLFW 只会说 "Failed to create window context"
            put("LIBGL_ES", "3")
            // LTW 只是包装层：真正干活的 EGL 得告诉它，否则它自己找不到可包装的实现，
            // GLFW 那边只会得到 "Failed to create window context"
            put("LIBGL_EGL", "libEGL.so")
            // 非一致实现会把大量无害的 glGetError 喂给游戏，MC 的日志会被它们淹掉
            put("LIBGL_NOERROR", "1")
        }
    }

    override fun getDlopenLibrary(): Lazy<List<String>> = lazy { emptyList() }

    override fun getRendererLibrary(): String = "libglxshim.so"

    override fun getRendererEGL(): String = "libltw.so"

    // libltw.so 只由 ci/build-ltw.sh 编出来放进 jniLibs，没有别的来源；缺了它进程一定死在 dlopen
    override val missingEglIsFatal: Boolean get() = true

}
