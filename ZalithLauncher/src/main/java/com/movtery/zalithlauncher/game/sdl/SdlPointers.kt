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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.sdl

import android.app.Activity
import android.view.Surface
import com.movtery.zalithlauncher.utils.logging.Logger

/**
 * 游戏 JVM 里那份 libSDL3 缺的四个 Android 指针。
 *
 * 我们的 SDL 构建（MojoSDL + patches/mojosdl-inject-jni-window.patch）在游戏 JVM 里是被
 * LWJGL 用 dlopen 打开的：没有 JNI_OnLoad，因此既没有 JavaVM，也没有 activity 类和窗口，
 * 直接 SDL_Init 会在 native 里 SIGSEGV（26.4.1 实测 libSDL3.so+0x1fa539）。它的 JNI 前缀是
 * git_mojo_sdl，org.libsdl.app 的类绑不上，所以只能走补丁导出的两个入口把值注入进去。
 *
 * 这些指针只有启动器侧拿得到（同一个进程，另一个 JVM，堆不共享），因此在这里取出来，
 * 由 Launcher 作为 -Dsindbad.inject.* 交给游戏 JVM。
 */
object SdlPointers {
    private const val TAG = "SdlPointers"

    init {
        System.loadLibrary("pojavexec")
    }

    private external fun nativeJavaVM(): Long
    private external fun nativeGlobalRef(obj: Any?): Long
    private external fun nativeWindowFromSurface(surface: Surface?): Long

    external fun nativeInjectJni(fn: Long, vm: Long, activityClass: Long, activity: Long): Int
    external fun nativeInjectWindow(fn: Long, window: Long): Int

    /** SDL 会回调这个类，取 MojoSDL 自己的宿主类；取不到就不注入。 */
    private fun hostClass(): Class<*>? {
        for (name in arrayOf("git.mojo.sdl.SDLActivity", "git.mojo.sdl.SDL")) {
            try {
                return Class.forName(name)
            } catch (_: Throwable) {
            }
        }
        return null
    }

    const val FILE_NAME = "sdl-inject.properties"

    private fun writeFile(activity: Activity, vm: Long, clazz: Long, act: Long, window: Long) {
        try {
            val file = java.io.File(activity.cacheDir, FILE_NAME)
            file.writeText(
                "vm=$vm\nclazz=$clazz\nactivity=$act\nwindow=$window\n"
            )
            Logger.info(TAG, "inject pointers written to ${file.absolutePath}")
        } catch (t: Throwable) {
            Logger.warning(TAG, "could not write ${FILE_NAME}", t)
        }
    }

    /** 四个 -D 参数；任何一步失败都返回空列表，游戏 JVM 那边就会退回原来的路径。 */
    fun arguments(activity: Activity, surface: Surface?): List<String> {
        return try {
            val host = hostClass() ?: run {
                Logger.warning(TAG, "no MojoSDL host class in this build, not injecting")
                return emptyList()
            }
            val vm = nativeJavaVM()
            val clazz = nativeGlobalRef(host)
            val act = nativeGlobalRef(activity)
            val window = if (surface != null && surface.isValid) nativeWindowFromSurface(surface) else 0L
            Logger.info(TAG, "inject pointers vm=$vm class=$clazz activity=$act window=$window")
            if (vm == 0L || clazz == 0L || act == 0L) return emptyList()
            // 同一个进程、不同的 JVM：-D 参数要等到 JVM 启动才生效，实测这条路上没有到达游戏
            // JVM（属性读不到）。再写一份文件，游戏 JVM 侧按 libname 推出来的路径读它。
            writeFile(activity, vm, clazz, act, window)
            listOf(
                "-Dsindbad.inject.vm=$vm",
                "-Dsindbad.inject.clazz=$clazz",
                "-Dsindbad.inject.activity=$act",
                "-Dsindbad.inject.window=$window"
            )
        } catch (t: Throwable) {
            Logger.warning(TAG, "could not build the SDL inject pointers", t)
            emptyList()
        }
    }
}
