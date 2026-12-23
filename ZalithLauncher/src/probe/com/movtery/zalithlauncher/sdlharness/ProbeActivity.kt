/*
 * Sindbad Launcher - debug-only SDL harness entry. Not part of release builds.
 */

package com.movtery.zalithlauncher.sdlharness

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.notification.NotificationChannelData
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.notification.NotificationManager
import com.movtery.zalithlauncher.game.launch.JvmLaunchInfo
import com.movtery.zalithlauncher.game.launch.JvmLauncher
import com.movtery.zalithlauncher.utils.device.Architecture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 把 harness 的 jar 放进缓存，确保有 Java 8 可用，然后交给启动器自己的 JVM 启动路径去跑。
 * VMActivity 负责把 Surface 交给 SDL，所以这里不自己造窗口。
 */
class ProbeActivity : org.libsdl.app.SDLActivity() {
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 这里不再自己造 Surface：MojoSDL 的 SDLActivity 自己建 SDLSurface，
        // 也自己维护 Android_WindowAvailable；我们只在它的窗口有焦点之后启动 JVM。
        Log.w(TAG, "[SDLHARNESS] PROBE BUILD: SDL host is MojoSDL's; input, cursor and gamepad are STUBBED. " +
            "This answers only whether their host can create a window in our process - it is not a working integration.")
        Log.i(TAG, "[SDLHARNESS] probe created, superclass=${this.javaClass.superclass?.name}")
        logSdlMappings("probe onCreate")
    }

    // 他们的 Activity 自己实现 SurfaceHolder.Callback；surface 一建好就开始跑 JVM，
    // onWindowFocusChanged 只当兜底（上一轮它没触发，窗口其实已经建好了）。
    override fun surfaceCreated(holder: android.view.SurfaceHolder) {
        super.surfaceCreated(holder)
        Log.i(TAG, "[SDLHARNESS] probe surfaceCreated from their Activity")
        maybeStart()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        maybeStart()
    }

    private fun maybeStart() {
        if (started) return
        started = true
        Log.i(TAG, "[SDLHARNESS] probe window ready, starting the game JVM")
        logSdlMappings("probe start")
        startHarness()
    }

    private fun startHarness() {
        kotlinx.coroutines.MainScope().launch {
            runCatching {
                val jar = File(cacheDir, "sdl-harness.jar")
                assets.open("sdl-harness.jar").use { input ->
                    jar.outputStream().use { output -> input.copyTo(output) }
                }

                // 冷启动时可能还没有解包任何运行时；这里自己补上，别依赖启动屏
                withContext(Dispatchers.IO) {
                    if (RuntimesManager.getExactJreName(8) == null) {
                        Log.i(TAG, "[SDLHARNESS] no Java 8 runtime yet, unpacking it")
                        UnpackJreTask(this@ProbeActivity, Jre.JRE_8).run()
                        RuntimesManager.forceReload(Jre.JRE_8.jreName)
                    }
                }
                Log.i(TAG, "[SDLHARNESS] java8=${RuntimesManager.getExactJreName(8)}")
                // 启动器拼 -Xbootclasspath/p:<cacio jars> 时依赖这个组件已解包；
                // 没解包时参数会退化成裸的 -Xbootclasspath/p，Java 8 的 JLI 会直接 exit(1)
                withContext(Dispatchers.IO) {
                    runCatching {
                        com.movtery.zalithlauncher.components.UnpackComponentsTask(
                            this@ProbeActivity,
                            com.movtery.zalithlauncher.components.Components.CACIOCAVALLO
                        ).run()
                    }.onFailure { Log.w(TAG, "[SDLHARNESS] cacio unpack failed: ${it.message}") }
                }
                // harness 的 jar 是 LWJGL 3.4.3，而应用自带的本地库是 3.3.3（没有 SDL 模块），
                // 所以要把 3.4.3 的原生包也解出来，否则 LWJGL 找不到 liblwjgl.so
                withContext(Dispatchers.IO) {
                    runCatching {
                        com.movtery.zalithlauncher.components.UnpackComponentsTask(
                            this@ProbeActivity,
                            com.movtery.zalithlauncher.components.Components.LWJGL343
                        ).run()
                    }.onFailure { Log.w(TAG, "[SDLHARNESS] lwjgl 3.4.3 unpack failed: ${it.message}") }
                }
                val lwjgl343 = File(filesDir, "components/lwjgl/3.4.3/natives")
                Log.i(TAG, "[SDLHARNESS] lwjgl343 dir=${lwjgl343.absolutePath} exists=${lwjgl343.isDirectory} " +
                    "abis=" + (lwjgl343.list()?.joinToString() ?: "none"))

                val cacioDir = File(filesDir, "components/caciocavallo")
                Log.i(TAG, "[SDLHARNESS] cacio dir=${cacioDir.absolutePath} exists=${cacioDir.isDirectory} jars=" +
                    (cacioDir.listFiles { f -> f.isFile && f.name.endsWith(".jar") }?.joinToString { it.name } ?: "none"))
                // GameService 起前台服务要有通知渠道，冷启动这条路径没人建过，先补上
                NotificationManager.createNotificationChannel(this@ProbeActivity, NotificationChannelData.GAME_SERVICE_CHANNEL)

                val components = File(filesDir, "components")
                val abi = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())
                val natives = File(components, "lwjgl/3.4.3/natives/$abi").absolutePath
                // LWJGL 核心本地库也要能被找到：先看 APK 的 lib 目录，再看 3.4.3 组件目录
                val nativeDirs = "${applicationInfo.nativeLibraryDir}:$natives"
                listOf(File(applicationInfo.nativeLibraryDir), File(natives)).forEach { dir ->
                    Log.i(TAG, "[SDLHARNESS] natives ${dir.absolutePath}: " +
                        (dir.listFiles { f -> f.name.endsWith(".so") }?.joinToString { it.name } ?: "none"))
                }
                val args = "-Dorg.lwjgl.sdl.libname=${applicationInfo.nativeLibraryDir}/libSDL3.so " +
                    "-Djava.library.path=$nativeDirs -Dorg.lwjgl.librarypath=$nativeDirs"
                // 冷启动这条路径没人初始化渲染器，而 VMActivity 起 JVM 前要读它
                // VMActivity 跑在单独的进程里，内存里的渲染器状态带不过去，只能写持久设置
                RendererSettings.renderer.save("opengles3")
                runCatching {
                    Renderers.init()
                    Renderers.setCurrentRenderer(Renderers.getRenderers().first().getUniqueIdentifier())
                    Log.i(TAG, "[SDLHARNESS] renderer=${Renderers.getCurrentRenderer().getUniqueIdentifier()}")
                }.onFailure { Log.w(TAG, "[SDLHARNESS] renderer setup failed: ${it.message}") }

                Log.i(TAG, "[SDLHARNESS] jar=${jar.absolutePath} bytes=${jar.length()} args=$args")
                // 直接在本进程起 JVM：VMActivity 在另一个进程里，渲染器和 Surface 都带不过去
                val launcher = JvmLauncher(
                    context = this@ProbeActivity,
                    jvmLaunchInfo = JvmLaunchInfo(jvmArgs = "$args -jar ${jar.absolutePath}", jreName = null, useUserJvm = false),
                    onExit = { code, signal ->
                        Log.i(TAG, "[SDLHARNESS] jvm exit code=$code signal=$signal")
                        dumpLogs()
                    },
                    openPath = { }
                )
                val exitCode = launcher.launch(androidx.compose.ui.unit.IntSize(1280, 720))
                Log.i(TAG, "[SDLHARNESS] jvm returned $exitCode")
                // JLI 返回 1 时 onExit 回调不会被调用，所以这里主动把 jli.log 读出来
                dumpLogs()
            }.onFailure {
                Log.e(TAG, "[SDLHARNESS] RESULT FAIL launcher: ${it.message}", it)
            }
        }
    }

    /**
     * JVM 的输出写在启动器自己的日志里，adb 在 Android 11 上读不到，所以由应用自己读出来。
     */
    private fun dumpLogs() {
        runCatching {
            val root = getExternalFilesDir(null) ?: return
            val logs = File(root, "logs").takeIf { it.isDirectory } ?: root
            // JLI 的报错走 stderr，jre_launcher.c 把它重定向到了 $TMPDIR/jli.log
            runCatching {
                val jli = File(cacheDir, "jli.log")
                Log.i(TAG, "[SDLHARNESS] jli.log exists=${jli.isFile} bytes=${jli.length()}")
                if (jli.isFile) jli.readLines().takeLast(80).forEach { line -> Log.i(TAG, "[SDLHARNESS] JLI| $line") }
            }
            val files = logs.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
            Log.i(TAG, "[SDLHARNESS] log files: " + files.joinToString { "${it.name}:${it.length()}" })
            files.take(3).forEach { file ->
                Log.i(TAG, "[SDLHARNESS] log ${file.absolutePath} (${file.length()} bytes)")
                file.readLines().takeLast(200).forEach { line -> Log.i(TAG, "[SDLHARNESS] | $line") }
            }
        }.onFailure { Log.w(TAG, "[SDLHARNESS] could not read the logs: ${it.message}") }
    }

    /** 记录 libSDL3 在进程里被映射了几次、来自哪个路径。 */
    private fun logSdlMappings(whenLabel: String) {
        runCatching {
            val lines = File("/proc/self/maps").readLines().filter { it.contains("libSDL3") || it.contains("libmojoexec") }
            Log.i(TAG, "[SDLHARNESS] maps $whenLabel: ${lines.size} mapping(s)")
            lines.forEach { Log.i(TAG, "[SDLHARNESS] map $whenLabel| $it") }
        }.onFailure { Log.w(TAG, "[SDLHARNESS] could not read maps: ${it.message}") }
    }

    companion object {
        private const val TAG = "SDLHARNESS"
    }
}
