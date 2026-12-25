/*
 * Sindbad Launcher - debug only. Measures one launch of one Minecraft version on this device:
 * cold start to the game's own startup line, resident memory while it runs, frame pacing over a
 * fixed window, and whatever the game says about chunk work. Numbers only, no optimisation, no
 * UI. It is the baseline the Rust engine path has to be compared against, so every metric here
 * is printed as a raw number with the line it was derived from.
 */

package com.movtery.zalithlauncher.bench

import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.components.Components
import com.movtery.zalithlauncher.components.InstallableItem
import com.movtery.zalithlauncher.components.UnpackComponentsTask
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.download.game.GameDownloadInfo
import com.movtery.zalithlauncher.game.download.game.GameInstaller
import com.movtery.zalithlauncher.game.launch.GameLaunchFlow
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.game.path.getGameHome
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.RendererSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

class BenchActivity : AppCompatActivity() {
    private val jliLog: File by lazy { File(cacheDir, "jli.log") }
    private val processStart: Long by lazy { Process.getStartElapsedRealtime() }

    private var firstFrameAt = 0L
    private var lastFrameAt = 0L
    private val frameIntervals = ArrayList<Long>(4096)

    private val choreographer by lazy { Choreographer.getInstance() }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val now = frameTimeNanos / 1_000_000
            if (firstFrameAt == 0L) firstFrameAt = now
            if (lastFrameAt != 0L) frameIntervals.add(now - lastFrameAt)
            lastFrameAt = now
            choreographer.postFrameCallback(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { com.movtery.zalithlauncher.notification.NotificationManager.initManager(this) }
            .onFailure { log("stage=notification-failed ${it.message}") }

        val versionId = intent?.getStringExtra(EXTRA_VERSION) ?: DEFAULT_VERSION
        val renderer = intent?.getStringExtra(EXTRA_RENDERER) ?: DEFAULT_RENDERER
        val windowSeconds = intent?.getIntExtra(EXTRA_WINDOW_SECONDS, DEFAULT_WINDOW_SECONDS)
            ?: DEFAULT_WINDOW_SECONDS
        log("stage=start version=$versionId renderer=$renderer window=${windowSeconds}s build=${BuildConfig.VERSION_NAME}")

        val hadJli = jliLog.isFile
        runCatching { jliLog.delete() }
        log("stage=jli-cleared existed=$hadJli")

        lifecycleScope.launch {
            runCatching {
                if (RuntimesManager.getExactJreName(25) == null) {
                    log("stage=jre25 downloading")
                    UnpackJreTask(this@BenchActivity, Jre.JRE_25).run()
                    RuntimesManager.forceReload(Jre.JRE_25.jreName)
                }
                log("stage=jre25 name=${RuntimesManager.getExactJreName(25)}")
            }.onFailure {
                log("RESULT FAIL jre25 ${it::class.java.simpleName}: ${it.message}")
            }

            runCatching {
                Components.entries.forEach { component ->
                    if (component.onDemandInLight && !BuildConfig.BUNDLED_RUNTIMES) return@forEach
                    val task = UnpackComponentsTask(this@BenchActivity, component)
                    val state = task.checkState()
                    if (state != InstallableItem.State.FINISHED) {
                        task.run()
                        log("stage=component name=${component.component} unpacked=${task.checkState()}")
                    }
                }
            }.onFailure {
                log("RESULT FAIL components ${it::class.java.simpleName}: ${it.message}")
            }

            val installer = GameInstaller(
                this@BenchActivity,
                GameDownloadInfo(gameVersion = versionId, customVersionName = versionId),
                lifecycleScope
            )
            installer.installGame(
                onInstalled = { name -> launchVersion(name, renderer, windowSeconds) },
                onError = { th -> log("RESULT FAIL install ${th::class.java.simpleName}: ${th.message}") },
                onGameAlreadyInstalled = { launchVersion(versionId, renderer, windowSeconds) }
            )
        }
    }

    private fun launchVersion(name: String, renderer: String, windowSeconds: Int) {
        VersionsManager.refresh("bench")
        val version = VersionsManager.loadVersion(getGameHome(), name)
            ?: VersionsManager.versions.value.firstOrNull { it.getVersionName() == name }
        if (version == null) {
            log("RESULT FAIL no installed version named $name")
            return
        }
        lifecycleScope.launch {
            // 和 version test 一样：先确保有一个账号，再用挂起版本拿到当前账号
            AccountsManager.suspendSaveAccount(Account(username = "SindbadTest"))
            val current = AccountsManager.currentAccountFlow.value
            if (current == null) {
                log("RESULT FAIL no account, the launch would return silently")
                return@launch
            }
            version.offlineAccountLogin = true
            Renderers.init()
            val chosen = Renderers.getRenderers().firstOrNull { it.getRendererId() == renderer }
            if (chosen == null) {
                log("RESULT FAIL no renderer with id $renderer")
                return@launch
            }
            RendererSettings.renderer.save(chosen.getUniqueIdentifier())
            log("stage=launching version=${version.getVersionName()} renderer=$renderer")
            val launchStart = SystemClock.elapsedRealtime()
            GameLaunchFlow(lifecycleScope).launch(
                context = this@BenchActivity,
                version = version,
                skipAccountRefresh = true,
                exitActivity = {},
                onRendererDeclined = { log("RESULT FAIL launch declined at the renderer check") },
                onReloginRequired = { log("RESULT FAIL launch needs a relogin") },
                onRefreshFailed = { _, th -> log("RESULT FAIL launch refresh failed: ${th.message}") },
                isRunning = { log("RESULT FAIL launch blocked, a task was still running") },
                onComplete = { onLaunchReturned(launchStart, windowSeconds) },
                onError = { log("RESULT FAIL launch $it") }
            )
        }
    }

    /**
     * 启动调用返回只说明参数交出去了；真正的数字从游戏自己的日志和帧回调里来。
     */
    private fun onLaunchReturned(launchStart: Long, windowSeconds: Int) {
        log("stage=launch-returned after=${SystemClock.elapsedRealtime() - launchStart}ms")
        lifecycleScope.launch {
            val startupLine = waitForLogLine("Setting user", TIMEOUT_MS)
            val startupAt = SystemClock.elapsedRealtime()
            if (startupLine == null) {
                log("RESULT FAIL the game never reached its startup line within ${TIMEOUT_MS / 1000}s")
                log("stage=jli-tail ${tailOfLog()}")
                return@launch
            }
            val coldStartMs = startupAt - processStart
            val renderLine = waitForLogLine("Created: ", RENDER_TIMEOUT_MS)
            val renderAt = SystemClock.elapsedRealtime()
            val renderInitMs = if (renderLine != null) renderAt - processStart else -1L
            log("stage=markers startup=\"$startupLine\" render=\"${renderLine ?: "none"}\"")

            // 从游戏开始渲染起量一段固定窗口的帧间隔
            firstFrameAt = 0L
            lastFrameAt = 0L
            frameIntervals.clear()
            withContext(Dispatchers.Main) { choreographer.postFrameCallback(frameCallback) }

            val rssSamples = ArrayList<Long>(windowSeconds + 2)
            val windowStart = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - windowStart < windowSeconds * 1000L) {
                rssSamples.add(readRssKb())
                kotlinx.coroutines.delay(1000)
            }
            withContext(Dispatchers.Main) { choreographer.removeFrameCallback(frameCallback) }

            val intervals = frameIntervals.toList().sorted()
            val frames = intervals.size
            val elapsedMs = max(1L, SystemClock.elapsedRealtime() - windowStart)
            val fps = if (frames > 0) frames * 1000.0 / elapsedMs else 0.0
            val p95 = if (intervals.isNotEmpty()) intervals[(intervals.size * 95) / 100] else -1L
            val chunkLines = countLogLines("chunk")

            log(
                "[BENCH] result version=${intent?.getStringExtra(EXTRA_VERSION)} " +
                    "renderer=${intent?.getStringExtra(EXTRA_RENDERER)} " +
                    "cold_start_ms=$coldStartMs render_init_ms=$renderInitMs " +
                    "rss_peak_kb=${rssSamples.maxOrNull() ?: -1} rss_mean_kb=${if (rssSamples.isEmpty()) -1 else rssSamples.sum() / rssSamples.size} " +
                    "window_s=$windowSeconds frames=$frames fps=${"%.1f".format(fps)} p95_frame_ms=$p95 " +
                    "chunk_log_lines=$chunkLines"
            )
            log("stage=done")
        }
    }

    private suspend fun waitForLogLine(needle: String, timeoutMs: Long): String? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val hit = withContext(Dispatchers.IO) {
                runCatching {
                    if (!jliLog.isFile) null
                    else jliLog.useLines { lines -> lines.firstOrNull { it.contains(needle) } }
                }.getOrNull()
            }
            if (hit != null) return hit.trim()
            kotlinx.coroutines.delay(500)
        }
        return null
    }

    private fun countLogLines(needle: String): Int = runCatching {
        if (!jliLog.isFile) 0
        else jliLog.useLines { lines -> lines.count { it.contains(needle, ignoreCase = true) } }
    }.getOrDefault(0)

    private fun tailOfLog(): String = runCatching {
        if (!jliLog.isFile) "(no log)"
        else jliLog.readLines().takeLast(12).joinToString(" | ")
    }.getOrDefault("(unreadable)")

    /** 游戏跑在同一个进程里，所以 /proc/self 就是它 */
    private fun readRssKb(): Long = runCatching {
        val statm = File("/proc/self/statm").readText().trim().split(" ")
        statm[1].toLong() * (android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) / 1024)
    }.getOrDefault(-1L)

    private fun log(message: String) {
        Log.i(TAG, "[BENCH] $message")
    }

    companion object {
        const val TAG = "SINDBADBENCH"
        const val EXTRA_VERSION = "version"
        const val EXTRA_RENDERER = "renderer"
        const val EXTRA_WINDOW_SECONDS = "window_seconds"
        private const val DEFAULT_VERSION = "1.21.1"
        private const val DEFAULT_RENDERER = "opengles3"
        private const val DEFAULT_WINDOW_SECONDS = 30
        private const val TIMEOUT_MS = 300_000L
        private const val RENDER_TIMEOUT_MS = 120_000L
    }
}
