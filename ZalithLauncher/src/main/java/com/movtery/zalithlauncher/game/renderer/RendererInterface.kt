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

import com.movtery.zalithlauncher.game.renderer.config.ResolvedRendererConfig

/**
 * 启动器渲染器实现
 */
interface RendererInterface {
    /**
     * 获取渲染器的ID
     */
    fun getRendererId(): String

    /**
     * 获取渲染器的唯一标识ID
     */
    fun getUniqueIdentifier(): String

    /**
     * 渲染器是否基于 Mesa
     */
    val mesaBased: Boolean get() = false

    /**
     * 渲染器是否依赖 Mesa zink 驱动，需要启动时注入驱动选择与桌面 GL 版本覆盖
     */
    val needsZinkDriverOverride: Boolean get() = false

    /**
     * 渲染器是否默认支持 SimpleFPEWrapper 兼容层
     */
    fun supportsSfpewByDefault(): Boolean = false

    /**
     * 渲染器要求的 GLES 主版本（2 或 3）。
     *
     * 以前这个要求只藏在渲染器自己的环境变量里：谁忘了写 LIBGL_ES，桥就按 2 建 context，
     * 失败要等到建窗口的时候才出现，而且看起来像是驱动的问题。声明在这里，
     * 启动前就能和设备的实际版本对上。
     */
    val requiredGlEs: Int get() = 2

    /**
     * 获取渲染器的名称
     */
    fun getRendererName(): String

    /**
     * 获取渲染器的描述
     */
    fun getRendererSummary(): String? = null

    /**
     * 获取渲染器最低兼容版本
     */
    fun getMinMCVersion(): String? = null

    /**
     * 获取渲染器最低兼容版本，可根据已解析的渲染器配置调整边界；无配置上下文时回退静态值
     */
    fun getMinMCVersion(config: ResolvedRendererConfig?): String? = getMinMCVersion()

    /**
     * 获取渲染器最高兼容版本
     */
    fun getMaxMCVersion(): String? = null

    /**
     * 获取渲染器最高兼容版本，可根据已解析的渲染器配置调整边界；无配置上下文时回退静态值
     */
    fun getMaxMCVersion(config: ResolvedRendererConfig?): String? = getMaxMCVersion()

    /**
     * 获取渲染器最低兼容版本的展示用版本号
     */
    fun getDisplayMinMCVersion(): String? = getMinMCVersion()

    /**
     * 获取渲染器最低兼容版本的展示用版本号，跟随配置感知的版本边界
     */
    fun getDisplayMinMCVersion(config: ResolvedRendererConfig?): String? = getMinMCVersion(config)

    /**
     * 获取渲染器最高兼容版本的展示用版本号
     */
    fun getDisplayMaxMCVersion(): String? = getMaxMCVersion()

    /**
     * 获取渲染器最高兼容版本的展示用版本号，跟随配置感知的版本边界
     */
    fun getDisplayMaxMCVersion(config: ResolvedRendererConfig?): String? = getMaxMCVersion(config)

    /**
     * 获取渲染器的环境变量
     */
    fun getRendererEnv(): Lazy<Map<String, String>>

    /**
     * 获取需要dlopen的库
     */
    fun getDlopenLibrary(): Lazy<List<String>>

    /**
     * 获取渲染器的库
     */
    fun getRendererLibrary(): String

    /**
     * 获取EGL名称
     */
    fun getRendererEGL(): String? = null

    /**
     * 这个渲染器的 EGL 库不在包里时，启动还有没有别的路可走。
     *
     * true 表示没有：库缺失就一定在 dlopen 里死，日志里只剩一行，preflight 直接拦死、不给“仍然启动”。
     * 默认 false：库缺失只说一次，用户按“仍然启动”照样能进——库也可能由别处提供（例如随驱动下载），
     * 我们自己的声明也错过，把用户关在本来能用的配置外面比黑屏更糟。
     *
     * 由渲染器自己声明，不要按 id 判断：下一个真的没有退路的渲染器自己说一声就行。
     */
    val missingEglIsFatal: Boolean get() = false
}