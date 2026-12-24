/*
 * Sindbad Launcher - debug-only SDL harness entry. Not part of release builds.
 */

package com.movtery.zalithlauncher.sdlharness

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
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
 * 宿主是 git.mojo.sdl.SDLActivity：他们自己的 SDLActivity 负责建 Surface，所以这里不自己造窗口，
 * 只等它的 Surface 真的可用。
 *
 * 为什么不是 org.libsdl.app：libSDL3.so 把整张 JNI 表注册在 git/mojo/sdl/SDLActivity 上
 * （SDL_android.c: SDL_JAVA_PREFIX git_mojo_sdl），而且只导出 nativeSetupJNI 一个符号，
 * 其余靠 RegisterNatives。他们 android-project 模板的 Java 在 org.libsdl.app，
 * 于是 org.libsdl.app.SDLActivity.nativeGetVersion() 没有实现，onCreate 里就抛 UnsatisfiedLinkError。
 * 所以构建时用 ci/mojosdl-probe-host.sh 把模板 Java 搬进 git.mojo.sdl 并补上契约
 * （setupJNI 提前、按他们的 JNINativeMethod 表校正声明、补齐回调），探针继承的就是它。
 */
class ProbeActivity : git.mojo.sdl.SDLActivity() {
    private var started = false
    private var pollScheduled = false
    private var pollCount = 0
    private val handler = Handler(Looper.getMainLooper())

    // 他们的 SDLThread 在 main() 返回后会 finish() 这个 Activity，所以 main() 必须阻塞到 JVM 退出。
    private val sdlMainExited = java.util.concurrent.CountDownLatch(1)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 屏幕别灭：Surface 一销毁就再也等不到了
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Log.w(TAG, "[SDLHARNESS] PROBE BUILD: SDL host is MojoSDL's; input, cursor and gamepad are STUBBED. " +
            "This answers only whether their host can create a window in our process - it is not a working integration.")
        Log.i(TAG, "[SDLHARNESS] probe created, superclass=${this.javaClass.superclass?.name}")
        Log.i(TAG, "[SDLHARNESS] host state after super.onCreate: ${hostState()}")
        logSdlMappings("probe onCreate")
    }

    /**
     * 探针 shim：他们的 getLibraries() 返回 {"SDL3", "main"}，因为真正的 SDL 应用会带 libmain.so，
     * 里面是 SDL_main。我们的 APK 没有 libmain.so：dlopen 失败会让他们的 onCreate 走进
     * mBrokenLibraries 分支，在建窗口之前就 return（日志里那句 dlopen failed: library "libmain.so" 就是这里）。
     * 这里去掉 "main"，替掉的就是那个我们不会有的 libmain.so。
     */
    protected override fun getLibraries(): Array<String> = arrayOf("SDL3")

    /**
     * 探针 shim：真正的 SDL 应用里，他们的 SDLThread 会调 main()，再由 main() 走
     * nativeRunMain("libmain.so", "SDL_main") 去跑 C 入口。我们不跑他们的 C 入口：
     * JVM 由 harness 自己起，所以这里只记一行日志。
     */
    protected override fun main() {
        Log.i(TAG, "[SDLHARNESS] their SDLMain thread reached main(); blocked here - " +
            "our own JVM start replaces the C entry point")
        // 真正的 SDL 应用里 main() 一直跑到 SDL_QUIT 才返回。返回就等于告诉他们的 SDLThread
        // "C 应用结束了"，它会立刻 finish() 这个 Activity：surface 被销毁，我们等来的窗口就没了。
        // 所以这里阻塞到 JVM 退出为止。
        try {
            sdlMainExited.await()
        } catch (e: InterruptedException) {
            Log.w(TAG, "[SDLHARNESS] main() interrupted: ${e.message}")
        }
        Log.i(TAG, "[SDLHARNESS] main() returning, the JVM is done")
    }

    /**
     * 他们自己的状态，一次读全：mBrokenLibraries 说明 onCreate 是不是走进了坏库分支，
     * nativeGetCompiledSubsystems 说明他们的 Java 会不会建 surface（VIDEO 位）。
     * 每个字段单独 runCatching：没注册的 native 方法只让这一项变成 unavailable，不影响别的。
     */
    private fun hostState(): String = listOf(
        runCatching { "brokenLibraries=${git.mojo.sdl.SDLActivity.mBrokenLibraries}" },
        runCatching { "compiledSubsystems=0x${Integer.toHexString(git.mojo.sdl.SDLActivity.nativeGetCompiledSubsystems())}" },
        runCatching { "surfaceNull=${git.mojo.sdl.SDLActivity.getNativeSurface() == null}" }
    ).joinToString(" ") { it.getOrElse { e -> "unavailable(${e::class.java.simpleName})" } }

    // 他们自己实现了 SurfaceHolder.Callback（在 SDLSurface 里），Activity 上没有 surfaceCreated 可重写，
    // 所以这里改成轮询他们自己的 Surface：onResume 之后开始，onWindowFocusChanged 只用来记一行日志。
    override fun onResume() {
        super.onResume()
        Log.i(TAG, "[SDLHARNESS] probe onResume, polling for their surface")
        startSurfacePoll()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        Log.i(TAG, "[SDLHARNESS] probe onWindowFocusChanged hasFocus=$hasFocus")
        if (!hasFocus) return
        startSurfacePoll()
    }

    private fun startSurfacePoll() {
        if (started || pollScheduled) return
        pollScheduled = true
        handler.postDelayed(surfacePoll, POLL_INTERVAL_MS)
    }

    /**
     * 等他们的 SDLSurface 真的拿到可用的 Surface（surfaceCreated 和 surfaceChanged 都过了）再起 JVM。
     * 起之前把 surface 的类名、非空、isValid 和尺寸写进日志：这一行就是这个探针要证明的前提。
     */
    /**
     * decorView 的尺寸。android.view.Surface 本身不公开 width/height，
     * 而他们的 SDLSurface 就是 content view，所以 decorView 的尺寸就是 surface 的尺寸。
     */
    /**
     * 从 ART 这边看 libSDL3 被映射了几次。和 harness 在 JVM 里读到的那份对照：
     * 两个不同的 r-xp 基址就说明进程里有两个库实例，各自有自己的 mJavaVM。
     */
    private fun logSdlMapsFromActivity(label: String) {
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

    private fun surfaceSize(): Pair<Int, Int> {
        val view = window.decorView
        return view.width to view.height
    }

    private val surfacePoll = object : Runnable {
        override fun run() {
            if (started) return
            pollCount++
            val surface = git.mojo.sdl.SDLActivity.getNativeSurface()
            // android.view.Surface 上没有公开的 width/height（只有 SurfaceView 才有），
            // 尺寸只能从 decorView 取：他们的 SDLSurface 就是 content view，两者同尺寸。
            val (decorW, decorH) = surfaceSize()
            val size = if (surface == null) "none" else "${decorW}x${decorH}(decorView)"
            if (surface != null && surface.isValid && decorW > 0 && decorH > 0) {
                Log.i(TAG, "[SDLHARNESS] SURFACE READY before JVM start: class=${surface.javaClass.name} " +
                    "nonNull=true isValid=true size=$size focus=${git.mojo.sdl.SDLActivity.mHasFocus} " +
                    "resumed=${git.mojo.sdl.SDLActivity.mIsResumedCalled} polls=$pollCount")
                maybeStart()
                return
            }
            if (pollCount % 10 == 0) {
                Log.i(TAG, "[SDLHARNESS] waiting for their surface: polls=$pollCount " +
                    "class=${surface?.javaClass?.name ?: "null"} nonNull=${surface != null} " +
                    "isValid=${surface?.isValid} size=$size")
            }
            if (pollCount >= MAX_POLLS) {
                Log.e(TAG, "[SDLHARNESS] RESULT FAIL surface never became usable after " +
                    "${MAX_POLLS * POLL_INTERVAL_MS / 1000}s: class=${surface?.javaClass?.name ?: "null"} " +
                    "nonNull=${surface != null} isValid=${surface?.isValid} size=$size - not starting the JVM")
                return
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private fun maybeStart() {
        if (started) return
        started = true
        Log.i(TAG, "[SDLHARNESS] probe window ready, starting the game JVM")
        Log.i(TAG, "[SDLHARNESS] host state at start: ${hostState()}")
        // JVM 起来之后再从这一侧数一次：两次 dlopen 会得到两个实例，这里的数字是证据
        logSdlMapsFromActivity("at-start")
        handler.postDelayed({ logSdlMapsFromActivity("after-5s") }, 5000)
        logSdlMappings("probe start")
        startHarness()
    }

    /**
     * 起 JVM 之前再看一眼 surface：解包那段时间里它可能已经被销毁。
     */
    private fun logSurfaceNow(label: String) {
        runCatching {
            val surface = git.mojo.sdl.SDLActivity.getNativeSurface()
            val (decorW, decorH) = surfaceSize()
            val size = if (surface == null) "none" else "${decorW}x${decorH}(decorView)"
            Log.i(TAG, "[SDLHARNESS] surface $label: class=${surface?.javaClass?.name ?: "null"} " +
                "nonNull=${surface != null} isValid=${surface?.isValid} size=$size " +
                "focus=${git.mojo.sdl.SDLActivity.mHasFocus} resumed=${git.mojo.sdl.SDLActivity.mIsResumedCalled}")
        }.onFailure { Log.w(TAG, "[SDLHARNESS] could not read the surface state: ${it.message}") }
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
                logSurfaceNow("right before the JVM start")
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
            // 让 main() 放行，他们的 SDLThread 才会收尾并 finish() 这个 Activity
            sdlMainExited.countDown()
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
        private const val POLL_INTERVAL_MS = 100L
        private const val MAX_POLLS = 200
    }
}


