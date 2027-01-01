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

package com.movtery.zalithlauncher.game.launch

import android.content.Context
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.coroutine.Task
import com.movtery.zalithlauncher.coroutine.TaskFlowExecutor
import com.movtery.zalithlauncher.coroutine.TitledTask
import com.movtery.zalithlauncher.coroutine.addTask
import com.movtery.zalithlauncher.coroutine.buildPhase
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.account.auth_server.AuthServerHelper
import com.movtery.zalithlauncher.game.account.isLocalAccount
import com.movtery.zalithlauncher.game.account.isMicrosoftAccount
import com.movtery.zalithlauncher.game.account.isReloginRequired
import com.movtery.zalithlauncher.game.account.microsoft.validateAccessToken
import com.movtery.zalithlauncher.game.account.refreshMicrosoft
import com.movtery.zalithlauncher.game.download.game.GameLibDownloader
import com.movtery.zalithlauncher.game.graphics.GraphicsPolicyLauncher
import com.movtery.zalithlauncher.game.renderer.RendererInterface
import com.movtery.zalithlauncher.game.renderer.RendererSelection
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.renderer.detectFpeEmulatorMods
import com.movtery.zalithlauncher.game.renderer.isSfpewConfiguredFor
import com.movtery.zalithlauncher.game.renderer.loadRenderer
import com.movtery.zalithlauncher.game.support.lwjgl3ify.patchLwjgl3ifyIfNeeded
import com.movtery.zalithlauncher.game.version.download.BaseMinecraftDownloader
import com.movtery.zalithlauncher.game.version.download.DownloadMode
import com.movtery.zalithlauncher.game.version.download.MinecraftDownloader
import com.movtery.zalithlauncher.game.diagnostics.DecisionLayer
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.VersionFolders
import com.movtery.zalithlauncher.game.version.mod.check.ModCompatibilityCheck
import com.movtery.zalithlauncher.game.version.installed.VersionInfoParser
import com.movtery.zalithlauncher.game.version.installed.hasVulkanBackend
import com.movtery.zalithlauncher.game.version.installed.utils.isBiggerVer
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.game.version.mod.AllModReader
import com.movtery.zalithlauncher.game.version.mod.isEnabled
import com.movtery.zalithlauncher.game.versioninfo.models.GameManifest
import com.movtery.zalithlauncher.ui.activities.RunningGameSurfaces
import com.movtery.zalithlauncher.ui.activities.runGame
import com.movtery.zalithlauncher.ui.androidText
import com.movtery.zalithlauncher.utils.GSON
import com.movtery.zalithlauncher.utils.device.VulkanCheckRequest
import com.movtery.zalithlauncher.utils.logging.Logger
import com.movtery.zalithlauncher.utils.network.isNetworkAvailable
import com.movtery.zalithlauncher.utils.string.getMessageOrToString
import com.movtery.zalithlauncher.viewmodel.ErrorViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** 账号凭据已被服务端拒绝 */
private class LaunchReloginRequired(
    val account: Account
) : RuntimeException()

/** 账号校验或刷新失败时抛出 */
private class LaunchCheckFailed(
    val account: Account,
    cause: Throwable
) : RuntimeException(cause)

/** 用户在渲染器不兼容确认框选择取消时抛出 */
private class LaunchRendererDeclined : RuntimeException("Launch declined at renderer compatibility check")

private class LaunchModsDeclined : RuntimeException("Launch declined at mod compatibility check")

/** 用户在启动前的对话框里换了渲染器：这次尝试作废，整条流程从头再来 */
private class LaunchPreflightSwitch(
    val renderer: RendererInterface
) : RuntimeException("Renderer switched at the pre-launch check: ${renderer.getRendererName()}")


/**
 * 游戏启动器
 */
class GameLaunchFlow(scope: CoroutineScope) {
    private val taskExecutor = TaskFlowExecutor(scope)
    val tasksFlow: StateFlow<List<TitledTask>> = taskExecutor.tasksFlow

    /**
     * 启动游戏
     * @param version 指定版本
     * @param skipAccountRefresh 跳过启动前的账号校验，直接使用现有凭据
     * @param ensureVulkanSupported 校验设备 Vulkan 能力，不满足时挂起展示检测流程
     * @param onRendererUnsupported 挂起展示渲染器不兼容确认框，返回是否忽略风险继续启动
     * @param onModsIncompatible 挂起展示模组兼容性提示，返回是否忽略继续启动
     * @param onRendererDeclined 用户在渲染器不兼容确认框选择取消
     */
    fun launch(
        context: Context,
        version: Version,
        skipAccountRefresh: Boolean = false,
        exitActivity: () -> Unit,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean = { _, _ -> true },
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean = { _, _ -> true },
        onModsIncompatible: suspend (List<ModCompatibilityCheck.Finding>, Version) -> Boolean = { _, _ -> true },
        onRendererDeclined: () -> Unit = {},
        onReloginRequired: (Account) -> Unit = {},
        onRefreshFailed: (Account, Throwable) -> Unit = { _, _ -> },
        isRunning: () -> Unit = {},
        onComplete: () -> Unit,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit,
    ) {
        if (taskExecutor.isRunning()) {
            //正在启动中，阻止这次启动请求
            isRunning()
            return
        }

        if (AccountsManager.currentAccountFlow.value == null) return

        startAttempt(
            attempt = 1,
            allowSwitch = true,
            context = context,
            version = version,
            skipAccountRefresh = skipAccountRefresh,
            exitActivity = exitActivity,
            ensureVulkanSupported = ensureVulkanSupported,
            onRendererUnsupported = onRendererUnsupported,
            onModsIncompatible = onModsIncompatible,
            onRendererDeclined = onRendererDeclined,
            onReloginRequired = onReloginRequired,
            onRefreshFailed = onRefreshFailed,
            onComplete = onComplete,
            onError = onError,
        )
    }

    /**
     * 走一遍完整的启动流程。
     *
     * 用户在启动前的对话框里换了渲染器时，这一次尝试整个作废（[LaunchPreflightSwitch]），
     * 然后用新渲染器从头再走一遍：新的一次尝试自己重新读渲染器、重新拼参数，
     * 而不是在已经准备好的流程中间改主意。只重来一次，第二次不再提供"换渲染器"。
     */
    private fun startAttempt(
        attempt: Int,
        allowSwitch: Boolean,
        context: Context,
        version: Version,
        skipAccountRefresh: Boolean,
        exitActivity: () -> Unit,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean,
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean,
        onModsIncompatible: suspend (List<ModCompatibilityCheck.Finding>, Version) -> Boolean,
        onRendererDeclined: () -> Unit,
        onReloginRequired: (Account) -> Unit,
        onRefreshFailed: (Account, Throwable) -> Unit,
        onComplete: () -> Unit,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit,
    ) {
        val account = AccountsManager.currentAccountFlow.value ?: return
        var errorReported = false
        val handleError: (ErrorViewModel.ThrowableMessage) -> Unit = { message ->
            if (!errorReported) {
                errorReported = true
                onError(message)
            }
        }

        taskExecutor.executePhasesAsync(
            onStart = {
                taskExecutor.addPhases(
                    listOf(
                        buildLaunchPhases(
                            context = context,
                            version = version,
                            account = account,
                            skipAccountRefresh = skipAccountRefresh,
                            exitActivity = exitActivity,
                            ensureVulkanSupported = ensureVulkanSupported,
                            onRendererUnsupported = onRendererUnsupported,
                            onModsIncompatible = onModsIncompatible,
                            attempt = attempt,
                            allowSwitch = allowSwitch,
                            onError = handleError
                        )
                    )
                )
            },
            onComplete = onComplete,
            onError = { th ->
                when (th) {
                    is LaunchPreflightSwitch -> {
                        if (attempt >= 2) {
                            //第二次还是过不去：不再换渲染器，回到实例列表
                            Logger.warning(
                                "GameLaunchFlow",
                                "The second attempt stopped at the pre-launch check too, giving up"
                            )
                            onRendererDeclined()
                        } else {
                            Logger.warning(
                                "GameLaunchFlow",
                                "Restarting the launch from the top with " +
                                        "${th.renderer.getRendererName()}"
                            )
                            startAttempt(
                                attempt = attempt + 1,
                                allowSwitch = false,
                                context = context,
                                version = version,
                                skipAccountRefresh = skipAccountRefresh,
                                exitActivity = exitActivity,
                                ensureVulkanSupported = ensureVulkanSupported,
                                onRendererUnsupported = onRendererUnsupported,
                                onModsIncompatible = onModsIncompatible,
                                onRendererDeclined = onRendererDeclined,
                                onReloginRequired = onReloginRequired,
                                onRefreshFailed = onRefreshFailed,
                                onComplete = onComplete,
                                onError = onError,
                            )
                        }
                    }
                    is LaunchReloginRequired -> onReloginRequired(th.account)
                    is LaunchCheckFailed -> onRefreshFailed(th.account, th.cause ?: th)
                    is LaunchRendererDeclined -> onRendererDeclined()
                    is LaunchModsDeclined -> onRendererDeclined()
                    else -> handleError(
                        ErrorViewModel.ThrowableMessage(
                            title = androidText(R.string.generic_error),
                            message = androidText(th.getMessageOrToString())
                        )
                    )
                }
            },
        )
    }

    /**
     * 取消当前的启动流程
     */
    fun cancel() {
        taskExecutor.cancel()
    }

    private fun buildLaunchPhases(
        context: Context,
        version: Version,
        account: Account,
        skipAccountRefresh: Boolean,
        exitActivity: () -> Unit,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean,
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean,
        onModsIncompatible: suspend (List<ModCompatibilityCheck.Finding>, Version) -> Boolean,
        attempt: Int,
        allowSwitch: Boolean,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit
    ): TaskFlowExecutor.TaskPhase {
        //检查是否联网，根据这个条件决定是否校验账号
        //以及，没有联网时，让微软账号、外置账号作为离线账号登录
        val hasNetwork = isNetworkAvailable(context)
        if (!hasNetwork && !account.isLocalAccount()) {
            version.offlineAccountLogin = true
        }

        return buildPhase {
            var launchManifest: GameManifest? = null
            var preflightPassed = false

            //决策层：在游戏窗口打开之前看一遍这个版本的记录，最多改一个设置。
            //开关默认关着；它自己的任何失败都不该挡住启动，所以整个包在 runCatching 里
            addTask(
                icon = R.drawable.ic_checkroom,
                title = androidText(R.string.decision_layer_checking),
                dispatcher = Dispatchers.IO
            ) {
                runCatching { DecisionLayer.beforeLaunch(context, version) }
                    .onFailure {
                        Logger.warning("GameLaunchFlow", "The decision layer skipped this launch", it)
                    }
            }

            if (hasNetwork && !skipAccountRefresh && AccountsManager.isLaunchCheckNeeded(account)) {
                //账号管理页正在刷新该账号时，直接使用现有凭据启动
                addTask(
                    icon = R.drawable.ic_login,
                    title = androidText(R.string.account_logging_in, account.username),
                    dispatcher = Dispatchers.IO
                ) { task ->
                    try {
                        if (account.isMicrosoftAccount()) {
                            checkMicrosoftAccount(task, account)
                        } else {
                            checkOtherAccount(task, context, account)
                        }
                        AccountsManager.markSessionValidated(account)
                        AccountsManager.suspendSaveAccount(account)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (e.isReloginRequired()) throw LaunchReloginRequired(account)
                        throw LaunchCheckFailed(account, e)
                    }
                }
            }

            // 检查游戏环境
            // 扫描模组列表，开启对应功能，并检查渲染器兼容性
            addTask(
                icon = R.drawable.ic_extension_outlined,
                title = androidText(R.string.launch_check_environment),
                dispatcher = Dispatchers.IO
            ) { task ->
                //自动图形策略：在渲染器兼容性检查之前定下这次用哪个渲染器、哪个驱动、多高分辨率。
                //用户自己动过的设置它不碰，它自己的任何失败也不该挡住启动
                runCatching { GraphicsPolicyLauncher.beforeLaunch(context, version) }
                    .onFailure {
                        Logger.warning("GameLaunchFlow", "The graphics policy skipped this launch", it)
                    }

                //先把这次用哪个渲染器定下来，再拿它去做兼容性检查：
                //对话框里说的、检查的对象、真正启动用的，必须是同一个渲染器
                runCatching { LaunchPreflight.resolve(version) }
                    .onFailure { Logger.warning("GameLaunchFlow", "Renderer resolution failed", it) }

                val patchedManifest = checkMods(version)
                val modFindings = ModCompatibilityCheck.check(context, version)
                if (modFindings.isNotEmpty() && !onModsIncompatible(modFindings, version)) {
                    throw LaunchModsDeclined()
                }
                checkRendererSupport(
                    version = version,
                    ensureVulkanSupported = ensureVulkanSupported,
                    onRendererUnsupported = onRendererUnsupported
                )

                val manifest = patchedManifest ?: VersionInfoParser(version)
                    .setInheriting(skipIfNotExists = true)
                    .build()
                val manifestString = GSON.toJson(manifest)

                launchManifest = manifest
                version.launchManifest = manifestString

                // 如果打了补丁，此处需要重新检索一下依赖库并下载
                patchedManifest?.let {
                    val libDownloader = GameLibDownloader(
                        downloader = BaseMinecraftDownloader(version.getGameHome()),
                        gameJson = manifestString
                    )
                    libDownloader.schedule(task)
                    libDownloader.download(task)
                }
            }

            //启动前检查：渲染器和它的能力检查都在这里过一遍。
            //在它通过之前，不会有任何进程，也不会有任何游戏界面。
            addTask(
                icon = R.drawable.ic_checkroom,
                title = androidText(R.string.launch_preflight_title),
                dispatcher = Dispatchers.Default
            ) {
                //上一次崩溃留下的游戏界面如果还开着，先收掉：否则对话框一关，
                //它就会跑到前面来，看起来像"换了渲染器却启动了旧游戏"。
                //正在跑的那一局不动，只收没有会话的残留界面
                if (RunningGameSurfaces.hasStale()) {
                    Logger.warning(
                        "GameLaunchFlow",
                        "Closing a game surface left over from an earlier attempt"
                    )
                    withContext(Dispatchers.Main) { RunningGameSurfaces.finishStale() }
                }
                val activity = context as? android.app.Activity
                if (activity == null) {
                    //没有界面就没法问用户，只能照旧启动
                    preflightPassed = true
                    return@addTask
                }
                when (val outcome = LaunchPreflight.run(activity, version, allowSwitch = allowSwitch)) {
                    is LaunchPreflight.Outcome.Proceed -> preflightPassed = true
                    is LaunchPreflight.Outcome.Cancelled -> throw LaunchRendererDeclined()
                    is LaunchPreflight.Outcome.Switch -> throw LaunchPreflightSwitch(outcome.renderer)
                }
            }

            if (!version.skipGameIntegrityCheck()) {
                //校验并修复游戏文件
                addTask(
                    icon = R.drawable.ic_assignment_filled,
                    title = androidText(R.string.minecraft_download_stat_verify_task),
                    task = createGameDownloadTask(
                        context = context,
                        version = version,
                        jnaManifestProvider = {
                            checkNotNull(launchManifest) { "Launch manifest is not available" }
                        },
                        onError = onError
                    )
                )
            }

            //启动游戏
            addTask(
                icon = R.drawable.ic_rocket_launch_filled,
                title = androidText(R.string.main_launch_game)
            ) { _ ->
                launchManifest?.let { manifest ->
                    version.launchManifest = GSON.toJson(
                        VersionInfoParser(version)
                            .setManifest(manifest)
                            .setInheriting()
                            .build()
                    )
                }
                //检查没通过就绝不打开游戏画面，也不会有进程
                if (!preflightPassed) throw LaunchRendererDeclined()

                runGame(context, version, account)
                exitActivity()
            }
        }
    }

    /**
     * 微软账号：向服务端校验缓存的凭据，被拒绝或已临近过期时静默刷新
     */
    private suspend fun checkMicrosoftAccount(task: Task, account: Account) {
        val expired = System.currentTimeMillis() > account.expiresAt - 5 * 60 * 1000
        if (expired || !validateAccessToken(account)) {
            account.refreshMicrosoft(task)
        }
    }

    /**
     * 外置账号：依次尝试 validate 与 refresh，均被服务端拒绝时再用账号密码重新登录
     */
    private suspend fun checkOtherAccount(task: Task, context: Context, account: Account) {
        task.updateMessage(androidText(R.string.account_logging_in, account.username))
        //密码不落盘：从备份恢复的账号、以及重载过的账号，otherPassword 都是 null。
        //validate 与 refresh 只用令牌，先把它们跑完；没有密码就交给重新登录对话框，
        //不能在构造 helper 时对密码用 !! ——那会在启动前直接空指针，用户只看到启动失败。
        // 三个字段都可能为空（迁移过来或手工改过的账号）：以前这里用 !! 会在启动前抛空指针，
        // 用户只看到启动失败。缺字段就没法替用户验证，直接交给重新登录对话框。
        val baseUrl = account.otherBaseUrl
        val serverName = account.accountType
        val email = account.otherAccount
        if (baseUrl.isNullOrBlank() || serverName.isNullOrBlank() || email.isNullOrBlank()) {
            throw LaunchReloginRequired(account)
        }
        val helper = AuthServerHelper(
            baseUrl = baseUrl,
            serverName = serverName,
            email = email,
            password = account.otherPassword.orEmpty()
        )
        if (!helper.validateOrRefresh(context, account)) {
            //密码不保存，所以没法替用户静默重登，交给重新登录对话框
            if (account.otherPassword.isNullOrBlank()) throw LaunchReloginRequired(account)
            helper.passwordLogin(context, account)
        }
    }

    private fun createGameDownloadTask(
        context: Context,
        version: Version,
        jnaManifestProvider: () -> GameManifest,
        onError: (ErrorViewModel.ThrowableMessage) -> Unit
    ): Task {
        return MinecraftDownloader(
            context = context,
            version = version.getVersionInfo()?.minecraftVersion ?: version.getVersionName(),
            customName = version.getVersionName(),
            gameHome = version.getGameHome(),
            mode = DownloadMode.VERIFY_AND_REPAIR,
            jnaManifestProvider = jnaManifestProvider,
            onError = { message ->
                onError(
                    ErrorViewModel.ThrowableMessage(
                        title = androidText(R.string.minecraft_download_failed),
                        message = androidText(message)
                    )
                )
            }
        ).getDownloadTask()
    }

    /**
     * 扫描模组列表并开启对应功能
     * @return 经过补丁的游戏清单，为 null 则表示没什么补丁
     */
    private suspend fun checkMods(version: Version): GameManifest? {
        val modsDir = VersionFolders.MOD.getDir(version.getGameDir())
        //启动前只用到模组的 Id 与版本，不读取图标字节：
        //模组较多时能少读数百个图标，降低启动耗时与内存峰值
        val mods = AllModReader(modsDir).readAllLocals(readIcons = false)
        version.fpeEmulatorModDetected = detectFpeEmulatorMods(mods)

        if (mods.any { it.id == "touchcontroller" && it.file.isEnabled() }) {
            version.enableTouchProxy = true
        }

        val patched = patchLwjgl3ifyIfNeeded(version, mods)
        return patched
    }

    /**
     * 渲染器兼容性检查
     */
    private suspend fun checkRendererSupport(
        version: Version,
        ensureVulkanSupported: suspend (String?, VulkanCheckRequest) -> Boolean,
        onRendererUnsupported: suspend (RendererInterface, Version) -> Boolean
    ) {
        val renderer = Renderers.setCurrentRenderer(version.getRenderer())
        val minecraftVersion = version.getVersionInfo()?.minecraftVersion
        val mcVer = minecraftVersion ?: version.getVersionName()

        // 设备完全支持 Vulkan 时，游戏走 Vulkan 后端渲染，跳过渲染器的版本支持检查
        if (version.hasVulkanBackend()) {
            val request = VulkanCheckRequest(
                driverId = version.getDriver(),
                useCustomDriver = !version.isZinkPreferSystemDriverEnabled()
            )
            if (ensureVulkanSupported(minecraftVersion, request)) return
        }

        val loaded = loadRenderer(renderer, version)
        // FPE 支持可来自 SFPEW 兼容层，也可来自检测到的 FPE 模拟模组
        val fpeProvided = version.fpeEmulatorModDetected ||
                (loaded.sfpewLayerEnabled ?: isSfpewConfiguredFor(renderer, version))
        val unsupportedMin = loaded.getMinMCVersion()?.let { !fpeProvided && mcVer.isLowerVer(it) } ?: false
        val unsupportedMax = loaded.getMaxMCVersion()?.let { mcVer.isBiggerVer(it) } ?: false

        if (!unsupportedMin && !unsupportedMax) return

        //自动换渲染器已经在 LaunchPreflight.resolve 里做过了，这里只处理剩下的情况：
        //用户亲手钉住的渲染器声明不支持这个版本，提醒他，让他自己决定。
        if (!onRendererUnsupported(renderer, version)) {
            throw LaunchRendererDeclined()
        }
    }

}
