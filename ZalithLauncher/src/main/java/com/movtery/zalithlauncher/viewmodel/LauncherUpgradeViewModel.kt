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
package com.movtery.zalithlauncher.viewmodel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.path.GLOBAL_CLIENT
import com.movtery.zalithlauncher.ui.upgrade.SindbadUpgradeDialog
import com.movtery.zalithlauncher.upgrade.SindbadRelease
import com.movtery.zalithlauncher.upgrade.TooFrequentOperationException
import com.movtery.zalithlauncher.upgrade.UpgradePrefs
import com.movtery.zalithlauncher.utils.logging.Logger
import com.movtery.zalithlauncher.utils.network.safeBodyAsText
import io.ktor.client.request.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private const val TAG = "LauncherUpgradeVM"

sealed interface LauncherUpgradeOperation {
    data object None : LauncherUpgradeOperation
    /** 已检查到本启动器有新的官方版本，展示版本信息与发布页链接（只提示，不下载、不安装） */
    data class Upgrade(val release: SindbadRelease.Release) : LauncherUpgradeOperation
}

/**
 * 用于记录启动器更新 ViewModel
 *
 * 更新来源只有 Sindbad 自己的 GitHub 稳定版本（[SindbadRelease.API_URL]）。
 * 上游 Zalith 的更新源与本启动器无关：不读、不回退。
 * 检查失败一律安静处理，不打扰用户。
 */
class LauncherUpgradeViewModel: ViewModel() {
    var operation by mutableStateOf<LauncherUpgradeOperation>(LauncherUpgradeOperation.None)

    private val checkMutex = Mutex()

    /**
     * 检查是否在限频时间内
     * @param time 限频时间（毫秒）
     * @param lastCheckTime 上次检查的时间戳
     */
    private fun isWithinRateLimit(
        time: Long,
        lastCheckTime: Long
    ): Boolean {
        val currentTime = System.currentTimeMillis()
        if (lastCheckTime > currentTime) {
            //用户调整到了未来的时间，无法正常判断
            //直接允许进行检查
            return false
        }
        return currentTime - lastCheckTime < time
    }

    /**
     * 更新最后一次检查的时间
     */
    private fun updateLastCheckTime() {
        UpgradePrefs.lastUpgradeCheck = System.currentTimeMillis()
    }

    /**
     * 在启动时，快速完成所有的检查
     */
    fun checkOnAppStart(
        onIsLatest: suspend () -> Unit = {}
    ) {
        viewModelScope.launch {
            if (
                isWithinRateLimit(
                    time = TimeUnit.HOURS.toMillis(1L),
                    lastCheckTime = UpgradePrefs.lastUpgradeCheck
                )
            ) {
                Logger.info(TAG, "App start check: Within rate limit, skipping")
                return@launch
            }

            val release = fetchLatestRelease()
            if (release != null) {
                checkForUpgrade(
                    release = release,
                    lastIgnored = UpgradePrefs.lastIgnoredVersion,
                    ignoreDismissedVersions = true, //启动时检查忽略用户已忽略的版本
                    onUpgrade = { release ->
                        operation = LauncherUpgradeOperation.Upgrade(release)
                    },
                    onIsLatest = onIsLatest
                )
            }
            updateLastCheckTime()
        }
    }

    /**
     * 用户在设置内手动点击检查更新
     * @param onInProgress 准备检查更新
     * @param onIsLatest 当前启动器是最新版
     */
    suspend fun checkManually(
        onInProgress: suspend () -> Unit = {},
        onIsLatest: suspend () -> Unit = {}
    ): Boolean {
        return checkMutex.withLock {
            if (
                isWithinRateLimit(
                    time = TimeUnit.SECONDS.toMillis(5L),
                    lastCheckTime = UpgradePrefs.lastUpgradeCheck
                )
            ) throw TooFrequentOperationException()

            onInProgress()

            val release = fetchLatestRelease()
            if (release != null) {
                checkForUpgrade(
                    release = release,
                    lastIgnored = UpgradePrefs.lastIgnoredVersion,
                    ignoreDismissedVersions = false,
                    onUpgrade = { release ->
                        operation = LauncherUpgradeOperation.Upgrade(release)
                    },
                    onIsLatest = onIsLatest
                )
            }
            updateLastCheckTime()
            release != null
        }
    }

    /**
     * 取本仓库最新的官方稳定版本。
     * 网络错误、404、标签或链接对不上，全部返回 null（安静，不弹窗）。
     */
    private suspend fun fetchLatestRelease(): SindbadRelease.Release? {
        return withContext(Dispatchers.IO) {
            runCatching {
                val body = GLOBAL_CLIENT.get(SindbadRelease.API_URL).safeBodyAsText()
                SindbadRelease.parse(body)
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                Logger.warning(TAG, "Failed to check for launcher upgrade!", e)
                null
            }
        }
    }

    /**
     * 检查启动器是否需要更新
     * @param lastIgnored 上次弹出更新弹窗时，用户所忽略的版本号
     * @param ignoreDismissedVersions 是否忽略用户已忽略的版本
     * @param onUpgrade 发现需要更新时调用
     * @param onIsLatest 当前已是最新版本时
     */
    private suspend fun checkForUpgrade(
        release: SindbadRelease.Release,
        lastIgnored: Int?,
        ignoreDismissedVersions: Boolean,
        onUpgrade: suspend (SindbadRelease.Release) -> Unit,
        onIsLatest: suspend () -> Unit = {}
    ) {
        val currentVersionCode = BuildConfig.VERSION_CODE
        val ignored = if (ignoreDismissedVersions) lastIgnored else null
        if (SindbadRelease.shouldNotify(currentVersionCode, release, ignored)) {
            Logger.info(TAG, "Launcher update detected: $currentVersionCode -> ${release.versionCode}, dialog shown to user")
            onUpgrade(release)
        } else {
            Logger.info(TAG, "Launcher is running the latest version: $currentVersionCode")
            onIsLatest()
        }
    }
}

@Composable
fun LauncherUpgradeOperation(
    operation: LauncherUpgradeOperation,
    onChanged: (LauncherUpgradeOperation) -> Unit,
    onIgnoredClick: (code: Int) -> Unit,
    onLinkClick: (String) -> Unit
) {
    when (operation) {
        is LauncherUpgradeOperation.None -> {}
        is LauncherUpgradeOperation.Upgrade -> {
            SindbadUpgradeDialog(
                release = operation.release,
                onDismissRequest = {
                    onChanged(LauncherUpgradeOperation.None)
                },
                onIgnored = {
                    onIgnoredClick(operation.release.versionCode)
                },
                onOpenReleasePage = { url ->
                    onLinkClick(url)
                    onChanged(LauncherUpgradeOperation.None)
                }
            )
        }
    }
}
