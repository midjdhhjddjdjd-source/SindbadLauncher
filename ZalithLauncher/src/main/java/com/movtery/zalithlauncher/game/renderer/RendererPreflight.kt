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

package com.movtery.zalithlauncher.game.renderer

import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "RendererPreflight"

/**
 * 启动前把"这次注定画不出来"的情况说清楚。
 *
 * 现在的顺序是：先启动，画不出来再靠日志和用户反馈去猜。下面这几条不用启动就能知道，
 * 说在前面比说在后面便宜得多：
 *  1. 渲染器要求的 GLES 版本比设备报出来的高 —— 这一条拦住启动；
 *  2. 开发者选项里开着"强制启用 4x MSAA" —— 它会让游戏的帧缓冲走另一条路，很多驱动上直接黑屏；
 *  3. 需要 buffer texture 的渲染器配 26.4 及更高版本，而设备报的版本低于 3.2 —— 这一条不拦，
 *     因为设备也可能通过 GL_EXT_texture_buffer 提供同样的能力，但要说出来。版本号读系统报的
 *     主次版本（ConfigurationInfo.glEsVersion），不按主版本号推：报 3.0 的机器和报 3.2 的
 *     机器在主版本号上一样，而 26.4 只在前者上画不出来。
 *
 * 这里只读设备信息，不建 EGL 上下文：启动前多一次上下文创建，本身就会引入新的失败点。
 */
object RendererPreflight {

    enum class Level { BLOCK, WARN }

    data class Problem(
        val level: Level,
        val title: String,
        val message: String,
        val logLine: String,
    )

    /** 需要 buffer texture 才能画 26.4 的渲染器 */
    private const val LTW_RENDERER_ID = "opengles3_ltw"

    /** 26.x 起这些渲染器要靠 buffer texture */
    private const val BUFFER_TEXTURE_VERSION = "26.4"

    /**
     * 这次启动"能不能画"的结论里唯一会拦住用户的一条，是设备报出的 GLES 版本低于渲染器声明。
     * 即便如此，对话框里的"仍然启动"也必须能走：我们自己的声明也错过，把用户关在一个
     * 本来能用的配置外面，比黑屏更糟。
     */
    fun check(
        context: Context,
        renderer: RendererInterface,
        version: Version,
        detectedGlEs: Int,
    ): List<Problem> = buildList {
        val required = renderer.requiredGlEs.coerceIn(1, 3)

        if (detectedGlEs in 1..2 && detectedGlEs < required) {
            add(
                Problem(
                    level = Level.BLOCK,
                    title = "This renderer needs OpenGL ES $required",
                    message = "${renderer.getRendererName()} needs OpenGL ES $required, and this " +
                            "device reports OpenGL ES $detectedGlEs. The game cannot draw with this " +
                            "renderer here. Pick another renderer, or continue and expect a black screen.",
                    logLine = "PREFLIGHT-BLOCK renderer=${renderer.getRendererId()} " +
                            "needs=ES$required device=ES$detectedGlEs",
                )
            )
        }

        if (isForcedMsaa(context)) {
            add(
                Problem(
                    level = Level.WARN,
                    title = "Force 4x MSAA is on",
                    message = "Developer options have \"Force 4x MSAA\" enabled. On many drivers this " +
                            "makes the game render nothing. Turn it off in Developer options if the " +
                            "screen stays black.",
                    logLine = "PREFLIGHT-WARN forced-msaa=1",
                )
            )
        }

        val reportedGlEs = deviceGlEsVersion(context)
        val belowBufferTextures = when (val parsed = parseGlEsVersion(reportedGlEs)) {
            //读不到系统报的版本就退回主版本号那条老路：只认得出 3 以下，不凭空报警
            null -> detectedGlEs < 3
            else -> parsed.first < 3 || (parsed.first == 3 && parsed.second < 2)
        }
        if (renderer.getRendererId() == LTW_RENDERER_ID &&
            belowBufferTextures &&
            !version.getVersionName().isLowerVer(BUFFER_TEXTURE_VERSION)
        ) {
            val deviceLabel = reportedGlEs.ifBlank { "ES$detectedGlEs" }
            add(
                Problem(
                    level = Level.WARN,
                    title = "This version needs buffer textures",
                    message = "Minecraft ${version.getVersionName()} with ${renderer.getRendererName()} " +
                            "needs a driver that offers OpenGL ES 3.2 or the GL_EXT_texture_buffer " +
                            "extension, and this device reports OpenGL ES $deviceLabel. If the game " +
                            "starts and shows nothing, try another Minecraft version or choose " +
                            "another renderer.",
                    logLine = "PREFLIGHT-WARN buffer-textures renderer=${renderer.getRendererId()} " +
                            "version=${version.getVersionName()} device=ES$deviceLabel",
                )
            )
        }
    }.onEach { problem ->
        Logger.warning(TAG, problem.logLine)
    }.also { problems ->
        // 通过也要留一行：以后有人报"启动不起来"，先看我们当时说了什么
        if (problems.isEmpty()) {
            Logger.info(
                TAG,
                "PREFLIGHT-OK renderer=${renderer.getRendererId()} needs=ES${renderer.requiredGlEs} " +
                        "device=ES$detectedGlEs version=${version.getVersionName()}"
            )
        }
    }

    /**
     * 设备报告的 GLES 版本字符串，例如 "3.2"。这是系统自己报出来的值
     * （[ActivityManager.getDeviceConfigurationInfo]），不去推、也不去建上下文试。
     */
    private fun deviceGlEsVersion(context: Context): String = runCatching {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        manager.deviceConfigurationInfo.glEsVersion.orEmpty()
    }.getOrDefault("")

    /**
     * "3.2" 拆成 (3, 2)。读不出来返回 null，调用方按主版本号那条老路处理。
     */
    private fun parseGlEsVersion(version: String): Pair<Int, Int>? {
        val parts = version.trim().split('.')
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return major to minor
    }

    /**
     * 开发者选项里的"强制启用 4x MSAA"。读不到就当作没开。
     */
    private fun isForcedMsaa(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, "force_msaa", 0) == 1
    }.getOrDefault(false)
}
