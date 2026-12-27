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

package com.movtery.zalithlauncher.ui.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.movtery.zalithlauncher.ZLApplication
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.BuildKeys
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.components.Components
import com.movtery.zalithlauncher.components.InstallableItem
import com.movtery.zalithlauncher.components.UnpackComponentsTask
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJnaTask
import com.movtery.zalithlauncher.components.jre.RuntimeDownloadException
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.context.readAssetFile
import com.movtery.zalithlauncher.legal.AvailableAgreement
import com.movtery.zalithlauncher.path.GLOBAL_JSON
import com.movtery.zalithlauncher.setting.GameSettings
import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.ui.base.BaseAppCompatActivity
import com.movtery.zalithlauncher.ui.screens.navigateOnce
import com.movtery.zalithlauncher.ui.screens.splash.SplashOperation
import com.movtery.zalithlauncher.ui.screens.splash.SplashScreen
import com.movtery.zalithlauncher.ui.theme.ZalithLauncherTheme
import com.movtery.zalithlauncher.ui.theme.backgroundColor
import com.movtery.zalithlauncher.ui.theme.onBackgroundColor
import com.movtery.zalithlauncher.ui.theme.showThemed
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import com.movtery.zalithlauncher.viewmodel.SplashBackStackViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private const val TAG = "SplashActivity"

const val EXTRA_IMPORT_ACTION = "EXTRA_IMPORT_ACTION"
const val EXTRA_IMPORT_URI    = "EXTRA_IMPORT_URI"
const val EXTRA_IMPORT_TYPE   = "EXTRA_IMPORT_TYPE"

const val IMPORT_TYPE_MODPACK = "modpack"
const val IMPORT_TYPE_CONTROLS = "controls"
const val IMPORT_TYPE_UNKNOWN = "unknown"

private const val AGREEMENT_DATA_PATH = "legal/data.json"

/**
 * 仓库里的 NOTICE.md，构建时被放进 APK 的 assets/notice。
 * 没有注入的协议文件时，它就是用户要同意的那份文件：这个启动器是 Zalith Launcher 2 的
 * 非官方修改版本，这句话必须由用户看到并确认，而不是从界面上悄悄消失。
 */
private const val NOTICE_ASSET_PATH = "notice/NOTICE.md"
private const val ACCEPTED_AGREEMENT_VERSION_KEY = "acceptedAgreementVersion"

@SuppressLint("CustomSplashScreen")
@AndroidEntryPoint
class SplashActivity : BaseAppCompatActivity() {
    private companion object {
        /**
         * 安装这一屏的工作放在进程里，界面只是它的观察者。
         *
         * 以前 unpackJob 挂在 lifecycleScope 上：转屏、按返回、系统在低内存下回收界面，
         * 都会把装到一半的安装取消掉（日志里就是 JobCancellationException），下次进来从零再来。
         * 目标机器是 2-3 GB 的手机，第一次启动正好是最容易发生这种情况的时候。
         */
        private var installJob: Job? = null
        private var sharedItems: MutableList<InstallableItem>? = null
    }

    /** 安装项在进程内只有一份：界面重建后看到的是同一次安装的真实进度，不是新的一轮 */
    private val unpackItems: MutableList<InstallableItem>
        get() = sharedItems ?: ArrayList<InstallableItem>().also { sharedItems = it }

    private var pendingImportIntent: Intent? = null

    private val backStackViewModel: SplashBackStackViewModel by viewModels()
    private val _availableAgreement = MutableStateFlow<AvailableAgreement?>(null)
    private val availableAgreement = _availableAgreement.asStateFlow()

    /** 这份协议是从 APK 里的 NOTICE.md 拼出来的，而不是构建时注入的 legal/data.json */
    private var agreementFromBundledNotice = false

    private fun switchScreen(screen: SplashOperation) {
        backStackViewModel.splashScreen.backStack.navigateOnce(screen)
    }

    private suspend fun loadAvailableAgreement(): AvailableAgreement? {
        val injected = runCatching {
            withContext(Dispatchers.IO) {
                GLOBAL_JSON.decodeFromString(
                    AvailableAgreement.serializer(),
                    this@SplashActivity.readAssetFile(AGREEMENT_DATA_PATH)
                )
            }
        }.onFailure {
            if (it is CancellationException) throw it
        }.getOrNull()

        // 没有注入的协议文件时不能什么都不显示：以前这里返回 null，
        // requiresAgreementConsent() 于是恒为 false，整个同意界面被跳过，
        // 用户装上的包里一份协议都没看过，而界面上看不出少了什么。
        // 现在退回仓库自带的 NOTICE.md：它是“非官方修改版本”的声明，也就是要同意的东西。
        return injected ?: loadBundledNoticeAgreement()
    }

    /**
     * 用 APK 里的 NOTICE.md 拼出一份协议。
     *
     * 版本号取自文件内容的哈希：文本一改版本就变，用户下次打开会再被要求同意；
     * 文本不变则一直是同一个版本，不会每次更新应用都弹一遍。
     */
    private suspend fun loadBundledNoticeAgreement(): AvailableAgreement? {
        val text = withContext(Dispatchers.IO) {
            runCatching { readAssetFile(NOTICE_ASSET_PATH) }.getOrNull()
        }
        if (text.isNullOrBlank()) {
            Logger.warning(TAG, "Bundled notice is missing: $NOTICE_ASSET_PATH")
            return null
        }
        agreementFromBundledNotice = true
        return AvailableAgreement(
            version = "notice-" + text.noticeVersion(),
            files = listOf(
                AvailableAgreement.DocumentFile(
                    effectiveRegion = "global",
                    dataList = listOf(
                        AvailableAgreement.DocumentFile.Data(
                            title = getString(R.string.agreement_notice_title),
                            path = NOTICE_ASSET_PATH
                        )
                    )
                )
            )
        )
    }

    private fun String.noticeVersion(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
            .take(16)

    private fun requiresAgreementConsent(): Boolean {
        val version = availableAgreement.value?.version ?: return false
        return launcherMMKV().getString(ACCEPTED_AGREEMENT_VERSION_KEY, null) != version
    }

    private fun acceptCurrentAgreement() {
        availableAgreement.value?.version?.let {
            launcherMMKV().putString(ACCEPTED_AGREEMENT_VERSION_KEY, it).apply()
        }
    }

    private fun showAgreementUpdateDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.agreement_update_title)
            .setMessage(
                if (agreementFromBundledNotice) R.string.agreement_notice_update_message
                else R.string.agreement_update_message
            )
            .setPositiveButton(R.string.generic_confirm) { dialog, _ -> dialog.dismiss() }
            .showThemed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        initUnpackItems()

        setContent {
            ZalithLauncherTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = backgroundColor(),
                    contentColor = onBackgroundColor()
                ) {
                    SplashScreen(
                        startAllTask = { startAllTask() },
                        onWelcomeFinished = {
                            acceptCurrentAgreement()
                            switchScreen(SplashOperation.Loading)
                            checkTasksToMain()
                        },
                        onExitClick = { finishAffinity() },
                        availableAgreement = availableAgreement,
                        unpackItems = unpackItems,
                        screenViewModel = backStackViewModel
                    )
                }
            }
        }

        lifecycleScope.launch(Dispatchers.Main) {
            switchScreen(SplashOperation.Loading)

            // 检查安装包架构与设备不匹配
            if (!Architecture.isBuildArchCompatible(BuildKeys.BUILD_ARCH, Architecture.getDeviceArchitecture())) {
                switchScreen(SplashOperation.ArchMismatch)
                return@launch
            }

            withContext(Dispatchers.IO) {
                checkAllTask()
                val agreement = loadAvailableAgreement()
                _availableAgreement.update { agreement }
            }

            // 检查协议同意情况
            val acceptedAgreementVersion = launcherMMKV().getString(ACCEPTED_AGREEMENT_VERSION_KEY, null)
            if (requiresAgreementConsent()) {
                switchScreen(SplashOperation.Welcome)
                // 曾同意过旧版的协议，发布对话框提醒
                if (acceptedAgreementVersion != null) {
                    showAgreementUpdateDialog()
                }
            } else {
                checkTasksToMain()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        //若依赖未完成，暂存外部导入，待依赖完成后处理
        if (!areAllTasksFinished()) {
            if (isImportIntent(intent) && !isLauncherIntent(intent)) {
                pendingImportIntent = intent
                Logger.info(TAG, "Import intent received but dependencies are not ready, deferring.")
            }
            return
        }

        if (isImportIntent(intent) && !isLauncherIntent(intent)) {
            handleImportIntent(intent)
            finish()
        }
    }

    private fun initUnpackItems() {
        // 已经建过就接着用：重建界面不该把进度归零，也不该起第二份安装
        if (sharedItems != null) return
        Components.entries.forEach { component ->
            // 轻量版不带 LWJGL 3.3.3：这一套按需下载，开机这一屏不去碰它
            if (component.onDemandInLight && !BuildConfig.BUNDLED_RUNTIMES) return@forEach
            // 任务用 application context：它会活得比这个界面长
            val task = UnpackComponentsTask(applicationContext, component)
            unpackItems.add(
                InstallableItem(
                    component.displayName,
                    getString(component.summary),
                    task
                )
            )
        }
        // 离线版把所有运行时装在 APK 里，开机这一屏装完就能玩。
        // 下载版不在开机时碰运行时的下载：四个都装等于一次拉走一百多兆，
        // 而这次启动可能只需要其中一个。7.0 起下载版属于单独的测试路径，
        // 启动前由 GameLauncher 的 preflight 说清楚缺哪个 Java，再由下载逻辑补。
        if (BuildConfig.BUNDLED_RUNTIMES) {
            Jre.entries.forEach { jre ->
                val task = UnpackJreTask(applicationContext, jre)
                if (!task.isCheckFailed()) {
                    unpackItems.add(
                        InstallableItem(
                            jre.jreName,
                            getString(jre.summary),
                            task
                        )
                    )
                }
            }
        }
        unpackItems.add(
            InstallableItem(
                "JNA",
                getString(R.string.unpack_screen_jna),
                UnpackJnaTask(applicationContext)
            )
        )
        unpackItems.sort()
    }

    private suspend fun checkAllTask() {
        //检查应用 assets 目录
        listAssetsPath("runtimes").forEach { filePath ->
            Logger.info(TAG, "The launcher contains the runtime environment: $filePath")
        }

        unpackItems.forEach { item ->
            val state = item.task.checkState()
            item.updateState(state)
            if (state == InstallableItem.State.FINISHED) {
                finishedTaskCount.incrementAndGet()
            }
        }
    }

    private fun listAssetsPath(root: String): List<String> {
        return buildList {
            val rootFiles = runCatching {
                assets.list(root)?.takeIf { it.isNotEmpty() }
            }.getOrNull()
            if (rootFiles != null) {
                rootFiles.forEach { child ->
                    val childPath = "$root/$child"
                    val childFiles = runCatching {
                        assets.list(childPath)?.takeIf { it.isNotEmpty() }
                    }.getOrNull()

                    if (childFiles != null) {
                        addAll(listAssetsPath(childPath))
                    } else {
                        add(childPath)
                    }
                }
            } else {
                add(root)
            }
        }
    }

    private fun startAllTask() {
        if (installJob?.isActive != true) {
            switchScreen(SplashOperation.Unpacking)
            // 安装跑在进程级 scope 里：界面销毁不再取消它
            installJob = ZLApplication.appScope.launch { runInstall() }
        }
        observeInstall()
    }

    /**
     * 安装本身不碰界面，只改每个 [InstallableItem] 的状态；界面这一边等它结束。
     * 界面还在就接着往下走，界面已经没了也不要紧：安装照样跑完，
     * 下次启动 checkAllTask 看到的是已经装好的状态。
     */
    private fun observeInstall() {
        val job = installJob ?: return
        lifecycleScope.launch {
            job.join()
            if (isFinishing || isDestroyed) return@launch
            if (areAllTasksFinished()) {
                GameSettings.javaRuntime.apply {
                    //检查并设置默认的Java环境
                    if (getValue().isEmpty()) save(Jre.JRE_8.jreName)
                }
                finishSplash()
            }
        }
    }

    private suspend fun runInstall() = coroutineScope {
        unpackItems
            .filter {
                val state = it.state.value
                state == InstallableItem.State.NOT_STARTED ||
                state == InstallableItem.State.PENDING ||
                state == InstallableItem.State.FAILED
            }
            .map { item ->
                launch(Dispatchers.IO) {
                    item.updateState(InstallableItem.State.RUNNING)
                    item.task.updateMessage(null)
                    try {
                        item.task.run()
                        item.updateState(InstallableItem.State.FINISHED)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.error(TAG, "Failed to install component: ${item.name}", e)
                        item.task.updateMessage(failureMessage(e))
                        item.updateState(InstallableItem.State.FAILED)
                    }
                }
            }
            .joinAll()
    }

    /**
     * 失败时给用户一句能看懂的说明：下载失败要点名是哪个运行时，
     * 并且提示可以直接重试；其他失败保留原来的异常信息。
     */
    private fun failureMessage(e: Exception): String = when (e) {
        is RuntimeDownloadException ->
            getString(R.string.unpack_screen_runtime_download_failed, e.runtimeName)
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun finishSplash() {
        val import = pendingImportIntent
            ?.takeIf { isImportIntent(it) && !isLauncherIntent(it) }
            ?: intent.takeIf { isImportIntent(it) && !isLauncherIntent(it) }

        if (import != null && handleImportIntent(import)) {
            finish()
        } else {
            swapToMain()
        }
    }

    private fun checkTasksToMain() {
        fun run(): Boolean {
            if (!areAllTasksFinished()) return false

            Logger.info(TAG, "All content that needs to be extracted is already the latest version!")

            if (isImportIntent(intent) && !isLauncherIntent(intent)) {
                val success = handleImportIntent(intent)
                if (success) {
                    finish()
                    return true
                }
            }

            swapToMain()
            return true
        }

        val screen = if (run()) {
            SplashOperation.Loading
        } else {
            SplashOperation.Unpacking
        }
        switchScreen(screen)
    }

    private fun swapToMain() {
        val forward = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(forward)
        finish()
    }



    private fun handleImportIntent(source: Intent): Boolean {
        if (!isImportIntent(source)) return false

        val uri: Uri? = when (source.action) {
            Intent.ACTION_SEND -> {
                source.clipData?.getItemAt(0)?.uri
                    ?: source.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            Intent.ACTION_VIEW -> source.data
            else -> null
        }

        if (uri == null) {
            Logger.warning(TAG, "No valid import Uri found")
            return false
        } else {
            try {
                //可持久化访问授权
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                Logger.warning(TAG, "No persistable permission granted for $uri")
            }
        }

        val forward = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP

            putExtra(EXTRA_IMPORT_ACTION, source.action)
            putExtra(EXTRA_IMPORT_URI, uri)
            putExtra(EXTRA_IMPORT_TYPE, resolveImportType(source))
        }

        startActivity(forward)
        return true
    }

    /**
     * 根据 AndroidManifest 内为 activity-alias 配置的 meta-data 来判断导入类型
     */
    private fun resolveImportType(intent: Intent): String {
        val comp = intent.component ?: return IMPORT_TYPE_UNKNOWN
        val info = packageManager.getActivityInfo(comp, PackageManager.GET_META_DATA)
        return info.metaData?.getString("import_type") ?: IMPORT_TYPE_UNKNOWN
    }

    private fun isLauncherIntent(intent: Intent?): Boolean {
        return intent != null && intent.action == Intent.ACTION_MAIN &&
                intent.categories?.contains(Intent.CATEGORY_LAUNCHER) == true
    }

    private fun isImportIntent(intent: Intent?): Boolean {
        val comp = intent?.component ?: return false
        val info = packageManager.getActivityInfo(comp, PackageManager.GET_META_DATA)
        return info.metaData?.getString("import_type") != null
    }

    private fun areAllTasksFinished(): Boolean {
        // 从安装项本身数，不再用计数器：界面重建后计数器会从头开始，状态不会
        return unpackItems.count { it.state.value == InstallableItem.State.FINISHED } >= unpackItems.size
    }
}