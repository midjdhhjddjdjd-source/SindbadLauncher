/*
 * Sindbad Launcher - debug-only native SDL3 test entry. Not part of release builds.
 */

package com.movtery.zalithlauncher.sdlnative

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.movtery.zalithlauncher.game.sdl.SdlBridge

/**
 * 最小原生 SDL3 测试：宿主还是 MojoSDL 的 SDLActivity，但主库是我们自己的 libsdltest.so。
 * 这样 SDL 由 Android 原生加载器装进默认命名空间，和真实游戏一模一样；
 * 同时这里按秒往 SDL 压鼠标移动，native 侧收到就写 logcat，CI 据此判断注入是否到达。
 */
class SdlNativeTestActivity : git.mojo.sdl.SDLActivity() {
    override fun getLibraries(): Array<String> = arrayOf("SDL3", "sdltest")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 注入用的 native 在 libpojavexec 里，启动器是懒加载的；不先加载就是 UnsatisfiedLinkError
        runCatching { System.loadLibrary("pojavexec") }
            .onFailure { Log.w(TAG, "[SDLHARNESS] loadLibrary(pojavexec) failed: ${it.message}") }
        val handler = Handler(Looper.getMainLooper())
        var pushes = 0
        val push = object : Runnable {
            override fun run() {
                if (pushes >= 120) return
                pushes++
                val failure = runCatching {
                    SdlBridge.nativePushMouseMotion(111f, 77f, 0)
                }.exceptionOrNull()
                Log.i(TAG, "[SDLHARNESS] native pointer push #$pushes ok=${failure == null}" +
                    (failure?.let { " error=${it::class.java.simpleName}: ${it.message}" } ?: ""))
                handler.postDelayed(this, 1000L)
            }
        }
        handler.postDelayed(push, 5000L)
    }

    private companion object {
        const val TAG = "SDLHARNESS"
    }
}
