/*
 * Sindbad Launcher - debug only. Proves one renderer end to end on a real Minecraft
 * version: installs the JRE that version needs, installs the version itself, then
 * launches it through the launcher's own flow with the renderer we want to prove.
 */

package com.movtery.zalithlauncher.sdlversion

import android.os.Bundle
import android.util.Log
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
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.setting.RendererSettings
import kotlinx.coroutines.launch

class SdlVersionTestActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 启动游戏会起前台服务，服务用的通知渠道必须先建好，否则进程会被
        // RemoteServiceException: Bad notification for startForeground 直接杀掉
        runCatching { com.movtery.zalithlauncher.notification.NotificationManager.initManager(this) }
            .onFailure { log("RESULT FAIL notification channels: ${it.message}") }
        val versionId = intent?.getStringExtra(EXTRA_VERSION) ?: DEFAULT_VERSION
        val renderer = intent?.getStringExtra(EXTRA_RENDERER) ?: DEFAULT_RENDERER
        // 实验开关：跳过 org.lwjgl.librarypath，看 LWJGL 会不会改用 System.loadLibrary 加载 SDL
        com.movtery.zalithlauncher.game.launch.harnessSkipLwjglLibraryPath =
            intent?.getBooleanExtra(EXTRA_NO_LWJGL_LIBRARYPATH, false) ?: false
        log("stage=lwjgl-librarypath skipped=${com.movtery.zalithlauncher.game.launch.harnessSkipLwjglLibraryPath}")
        log("stage=start version=$versionId renderer=$renderer")
        // jli.log 是追加写的，AVD 的 userdata 会被缓存带走，上一轮的报错会留在里面。
        // 从应用里删最可靠：脚本那边的 run-as 删过一次，但仍然读到了旧内容。
        val hadJli = jliLog.isFile
        runCatching { jliLog.delete() }
        log("stage=jli-cleared existed=$hadJli")

        // 帧时间：native 那一侧把每帧的时间戳写进这个文件，脚本再算 FPS 序列和 1% low
        val framesLog = java.io.File(cacheDir, "frames.txt")
        runCatching { framesLog.delete() }
        // 游戏跑在 :game 进程里，这里 setenv 传不过去；写一个文件当信号，由那边读成环境变量
        runCatching { java.io.File(cacheDir, "frame-times-path").writeText(framesLog.absolutePath) }
        log("stage=frame-times path=${framesLog.absolutePath}")

        lifecycleScope.launch {
            runCatching {
                if (RuntimesManager.getExactJreName(25) == null) {
                    log("stage=jre25 downloading")
                    UnpackJreTask(this@SdlVersionTestActivity, Jre.JRE_25).run()
                    RuntimesManager.forceReload(Jre.JRE_25.jreName)
                }
                log("stage=jre25 name=${RuntimesManager.getExactJreName(25)}")
            }.onFailure {
                log("RESULT FAIL jre25 ${it::class.java.simpleName}: ${it.message}")
            }

            // 这个 Activity 是直接启动的，开机那一屏（SplashActivity）不会跑，组件从来没解包过。
            // Java 25 上 cacio 由 -javaagent 带，cacio-agent.jar 不存在时 JVM 直接拒绝启动：
            // "agent library failed Agent_OnLoad: instrument"。这里按开机那一屏的规则补齐组件。
            runCatching {
                Components.entries.forEach { component ->
                    if (component.onDemandInLight && !BuildConfig.BUNDLED_RUNTIMES) return@forEach
                    val task = UnpackComponentsTask(this@SdlVersionTestActivity, component)
                    val state = task.checkState()
                    log("stage=component name=${component.component} state=$state")
                    if (state != InstallableItem.State.FINISHED) {
                        task.run()
                        log("stage=component name=${component.component} unpacked=${task.checkState()}")
                    }
                }
            }.onFailure {
                log("RESULT FAIL components ${it::class.java.simpleName}: ${it.message}")
            }

            val installer = GameInstaller(
                this@SdlVersionTestActivity,
                GameDownloadInfo(gameVersion = versionId, customVersionName = versionId),
                lifecycleScope
            )
            installer.installGame(
                onInstalled = { name ->
                    log("stage=installed name=$name")
                    launchVersion(name, renderer)
                },
                onError = { th ->
                    log("RESULT FAIL install ${th::class.java.simpleName}: ${th.message}")
                },
                onGameAlreadyInstalled = {
                    log("stage=installed existing")
                    launchVersion(versionId, renderer)
                }
            )
        }
    }

    private val jliLog: java.io.File by lazy { java.io.File(cacheDir, "jli.log") }

    private fun launchVersion(name: String, renderer: String) {
        VersionsManager.refresh("sdl-version-test")
        // 刚装完的版本未必已经在列表里，直接按名字从游戏目录读出来
        val version = VersionsManager.loadVersion(getGameHome(), name)
            ?: VersionsManager.versions.value.firstOrNull { it.getVersionName() == name }
        if (version == null) {
            log("RESULT FAIL no installed version named $name")
            return
        }
        // saveAccount 只是起一个协程，账号列表要等它写完才存在；用挂起版本才能拿到当前账号
        lifecycleScope.launch {
            val account = Account(username = "SindbadTest")
            AccountsManager.suspendSaveAccount(account)
            val current = AccountsManager.currentAccountFlow.value
            log("stage=account current=${current?.username}")
            if (current == null) {
                log("RESULT FAIL no current account, the launch would return silently")
                return@launch
            }
            startLaunch(version, renderer)
        }
    }

    private fun startLaunch(version: com.movtery.zalithlauncher.game.version.installed.Version, renderer: String) {
        val dir = version.getVersionPath()
        val clientJar = java.io.File(dir, version.getVersionName() + ".jar")
        log("stage=version-files client=${clientJar.length()} files=${dir.listFiles()?.size ?: -1} jre=${RuntimesManager.getExactJreName(25)}")
        version.offlineAccountLogin = true
        // 设置里存的是渲染器的 uniqueIdentifier，不是 id；按 id 找不到就会被换成列表里第一个
        com.movtery.zalithlauncher.game.renderer.Renderers.init()
        val available = com.movtery.zalithlauncher.game.renderer.Renderers.getRenderers()
        log("stage=renderers available=${available.map { it.getRendererId() }}")
        val chosen = available.firstOrNull { it.getRendererId() == renderer }
        if (chosen == null) {
            log("RESULT FAIL no renderer with id $renderer")
            return
        }
        RendererSettings.renderer.save(chosen.getUniqueIdentifier())
        log("stage=renderer id=$renderer unique=${chosen.getUniqueIdentifier()}")
        log("stage=launching version=${version.getVersionName()} renderer=${RendererSettings.renderer.getValue()}")
        // 每个提前返回的分支都要留痕，否则 launch 静默退出就什么也看不到
        GameLaunchFlow(lifecycleScope).launch(
            context = this,
            version = version,
            skipAccountRefresh = true,
            exitActivity = {},
            onRendererDeclined = { log("RESULT FAIL launch declined at the renderer check") },
            onReloginRequired = { log("RESULT FAIL launch needs a relogin") },
            onRefreshFailed = { _, th -> log("RESULT FAIL launch refresh failed: ${th.message}") },
            isRunning = { log("RESULT FAIL launch blocked, a task was still running") },
            onComplete = { log("RESULT OK launch completed jli=${jliLog.length()}") },
            onError = { log("RESULT FAIL launch $it") }
        )
    }

    private fun log(message: String) {
        Log.i(TAG, "[SDLVERSION] $message")
    }

    companion object {
        const val TAG = "SDLHARNESS"
        const val EXTRA_VERSION = "version"
        const val EXTRA_RENDERER = "renderer"
        const val EXTRA_NO_LWJGL_LIBRARYPATH = "no_lwjgl_librarypath"
        private const val DEFAULT_VERSION = "26.4.1"
        private const val DEFAULT_RENDERER = "opengles3"
    }
}
