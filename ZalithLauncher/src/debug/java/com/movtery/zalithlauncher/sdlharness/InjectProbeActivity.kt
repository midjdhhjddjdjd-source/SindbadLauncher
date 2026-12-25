/*
 * Sindbad Launcher - debug only. The injection probe: our own Activity, our own
 * SurfaceView, no SDLActivity. It hands the game JVM the three raw Android values it
 * needs (JavaVM, our host class, the Surface's ANativeWindow) and the JVM injects them
 * into its own copy of libSDL3.
 */
package com.movtery.zalithlauncher.sdlharness

import android.os.Bundle
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class InjectProbeActivity : AppCompatActivity() {
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // HarnessBridge 的三个 native 在 libpojavexec 里，启动器是懒加载它的，
        // 所以这里先自己加载：不加载就是 UnsatisfiedLinkError（上一轮就是这么死的）。
        runCatching { System.loadLibrary("pojavexec") }
            .onFailure { Log.w(TAG, "[SDLHARNESS] loadLibrary(pojavexec) failed: ${it.message}") }
        Log.w(TAG, "[SDLHARNESS] INJECT PROBE: our Activity, our SurfaceView, no SDLActivity. " +
            "SDL gets its JavaVM, activity class and window injected.")

        val root = FrameLayout(this)
        val surfaceView = SurfaceView(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (started) return
                started = true
                git.mojo.sdl.SdlHost.set(this@InjectProbeActivity, holder.surface)

                // 每个 native 单独 runCatching：一个没注册只让这一项变成 0，不至于让回调线程崩掉
                val vm = runCatching { git.mojo.sdl.HarnessBridge.nativeJavaVM() }
                    .getOrElse { Log.e(TAG, "[SDLHARNESS] nativeJavaVM failed: ${it.message}"); 0L }
                val clazz = runCatching { git.mojo.sdl.HarnessBridge.nativeGlobalRef(git.mojo.sdl.SdlHost::class.java) }
                    .getOrElse { Log.e(TAG, "[SDLHARNESS] nativeGlobalRef(class) failed: ${it.message}"); 0L }
                val activity = runCatching { git.mojo.sdl.HarnessBridge.nativeGlobalRef(this@InjectProbeActivity) }
                    .getOrElse { Log.e(TAG, "[SDLHARNESS] nativeGlobalRef(activity) failed: ${it.message}"); 0L }
                val window = runCatching { git.mojo.sdl.HarnessBridge.nativeWindowFromSurface(holder.surface) }
                    .getOrElse { Log.e(TAG, "[SDLHARNESS] nativeWindowFromSurface failed: ${it.message}"); 0L }
                Log.i(TAG, "[SDLHARNESS] inject values: vm=$vm class=$clazz activity=$activity window=$window " +
                    "surfaceValid=${holder.surface.isValid}")

                if (vm == 0L || clazz == 0L || window == 0L) {
                    Log.e(TAG, "[SDLHARNESS] RESULT FAIL injection values missing: vm=$vm class=$clazz window=$window")
                    return
                }

                logMaps("before-jvm")
                HarnessLaunch.start(
                    this@InjectProbeActivity,
                    "-Dsindbad.inject.vm=$vm -Dsindbad.inject.clazz=$clazz " +
                        "-Dsindbad.inject.activity=$activity -Dsindbad.inject.window=$window"
                ) { logMaps("after-jvm") }

                // 指针输入通道的往返验证：从应用侧把鼠标移动压进 SDL 队列，
                // 游戏 JVM 那边的 harness 会 poll 到它（SDL_EVENT_MOUSE_MOTION = 0x400）
                val handler = android.os.Handler(mainLooper)
                var pushes = 0
                val push = object : Runnable {
                    override fun run() {
                        // 窗口是在游戏 JVM 起来之后才建的，所以推送要一直持续到那之后
                        if (pushes >= 300) return
                        pushes++
                        val ok = runCatching {
                            com.movtery.zalithlauncher.game.sdl.SdlBridge.nativePushMouseMotion(111f, 77f, 0)
                        }.isSuccess
                        Log.i(TAG, "[SDLHARNESS] pointer push #$pushes ok=$ok")
                        handler.postDelayed(this, 1000L)
                    }
                }
                handler.postDelayed(push, 1500L)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                Log.i(TAG, "[SDLHARNESS] surfaceChanged ${width}x$height")
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                Log.i(TAG, "[SDLHARNESS] surfaceDestroyed")
            }
        })
    }

    private fun logMaps(label: String) {
        runCatching {
            val bases = sortedSetOf<String>()
            var lines = 0
            File("/proc/self/maps").forEachLine { line ->
                if (line.contains("libSDL3")) {
                    lines++
                    Log.i(TAG, "[SDLHARNESS] artmap $label| $line")
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size > 1 && parts[1] == "r-xp") bases.add(parts[0].substringBefore("-"))
                }
            }
            Log.i(TAG, "[SDLHARNESS] artmap $label: $lines line(s), distinct exec bases=${bases.size} $bases")
        }.onFailure { Log.w(TAG, "[SDLHARNESS] artmap $label failed: ${it.message}") }
    }

    companion object {
        private const val TAG = "SDLHARNESS"
    }
}
