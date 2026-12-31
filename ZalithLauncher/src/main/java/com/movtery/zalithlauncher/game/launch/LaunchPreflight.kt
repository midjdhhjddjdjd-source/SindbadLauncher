/*
 * Sindbad Launcher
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

import android.app.Activity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.game.renderer.RendererInterface
import com.movtery.zalithlauncher.game.renderer.RendererPreflight
import com.movtery.zalithlauncher.game.renderer.RendererSelection
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.utils.isBiggerVer
import com.movtery.zalithlauncher.game.version.installed.utils.isLowerVer
import com.movtery.zalithlauncher.ui.theme.showThemed
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private const val TAG = "LaunchPreflight"

/**
 * 启动前的检查，跑在游戏画面打开之前。
 *
 * 顺序是固定的：先把渲染器定下来（自动选择不能停在一个声明不支持这个版本的渲染器上），
 * 再拿这个渲染器去做能力检查。这样对话框里说的是真正会启动的那个渲染器，
 * 而"换一个渲染器"也不需要在一个已经准备好参数的启动流程中间改主意。
 *
 * 返回 true 表示继续启动，false 表示用户放弃：调用方回到实例列表，不打开游戏画面。
 */
object LaunchPreflight {

    private enum class Choice { PROCEED, SWITCH, CANCEL }

    suspend fun run(activity: Activity, version: Version): Boolean {
        resolveRenderer(version)
        return check(activity, version, allowSwitch = true)
    }

    /**
     * 自动选择（或者上一次启动器自己写下的选择）声明不支持这个版本时，换一个声明支持的。
     * 用户亲手钉住的渲染器不动。
     */
    private fun resolveRenderer(version: Version) {
        val current = Renderers.getCurrentRendererOrNull() ?: return
        val mcVersion = version.getVersionInfo()?.minecraftVersion ?: version.getVersionName()
        val loaded = runCatching { com.movtery.zalithlauncher.game.renderer.loadRenderer(current, version) }
            .getOrNull() ?: return
        val min = loaded.getMinMCVersion()
        val max = loaded.getMaxMCVersion()
        val inRange = (min == null || !mcVersion.isLowerVer(min)) &&
                (max == null || !mcVersion.isBiggerVer(max))
        if (inRange) return
        if (RendererSelection.isPinnedByUser(version)) return

        val replacement = RendererSelection.findCompatible(
            version = version,
            mcVersion = mcVersion,
            excludeIdentifier = current.getUniqueIdentifier()
        ) ?: return

        runCatching { Renderers.setCurrentRenderer(replacement.getUniqueIdentifier()) }
            .onSuccess {
                val line = "PREFLIGHT-RENDERER ${current.getRendererName()} declares no support for " +
                        "$mcVersion (${min ?: "any"}..${max ?: "any"}), using ${replacement.getRendererName()}"
                Logger.warning(TAG, line)
                LoggerBridge.appendInfo(line)
            }
            .onFailure { Logger.warning(TAG, "Failed to switch to a supported renderer", it) }
    }

    private suspend fun check(activity: Activity, version: Version, allowSwitch: Boolean): Boolean {
        val renderer = Renderers.getCurrentRendererOrNull() ?: return true
        val detectedGlEs = getDetectedVersion()
        val problems = RendererPreflight.check(
            context = activity,
            renderer = renderer,
            version = version,
            detectedGlEs = detectedGlEs,
        )
        problems.forEach { problem -> LoggerBridge.appendInfo(problem.logLine) }

        val fatal = problems.firstOrNull { it.level == RendererPreflight.Level.FATAL }
        if (fatal != null) {
            showFatal(activity, fatal)
            return false
        }

        val blocking = problems.firstOrNull { it.level == RendererPreflight.Level.BLOCK }
        if (blocking != null) {
            val choice = showBlocking(activity, blocking, problems.size > 1)
            return when (choice) {
                Choice.PROCEED -> true
                Choice.CANCEL -> false
                Choice.SWITCH -> {
                    val suggestion = blocking.suggestedRenderer
                    if (suggestion == null || !allowSwitch) {
                        false
                    } else {
                        val switched = runCatching {
                            Renderers.setCurrentRenderer(suggestion.getUniqueIdentifier())
                        }.isSuccess
                        if (!switched) {
                            Logger.warning(TAG, "Failed to switch to the suggested renderer")
                            false
                        } else {
                            LoggerBridge.appendInfo(
                                "PREFLIGHT-SWITCH renderer=${suggestion.getRendererId()} " +
                                        "(${suggestion.getRendererName()})"
                            )
                            //换过之后按新渲染器重新检查一次，不再给第二次换的机会
                            check(activity, version, allowSwitch = false)
                        }
                    }
                }
            }
        }

        val advisory = problems.firstOrNull { problem ->
            problem.onceKey?.let { key -> RendererPreflight.shouldShowOnce(activity, key) } == true
        }
        val advisoryKey = advisory?.onceKey
        if (advisory != null && advisoryKey != null) {
            RendererPreflight.markShownOnce(activity, advisoryKey)
            return showAdvisory(activity, advisory, problems.size > 1)
        }
        return true
    }

    private suspend fun showBlocking(
        activity: Activity,
        problem: RendererPreflight.Problem,
        hasMore: Boolean,
    ): Choice = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val builder = MaterialAlertDialogBuilder(activity)
                .setTitle(problem.title)
                .setMessage(withMore(activity, problem.message, hasMore))
                .setPositiveButton(R.string.preflight_continue) { dialog, _ ->
                    dialog.dismiss()
                    if (continuation.isActive) continuation.resume(Choice.PROCEED)
                }
                .setNegativeButton(R.string.preflight_cancel) { dialog, _ ->
                    dialog.dismiss()
                    if (continuation.isActive) continuation.resume(Choice.CANCEL)
                }
            problem.suggestedRenderer?.let { suggestion ->
                builder.setNeutralButton(
                    activity.getString(R.string.preflight_switch_renderer, suggestion.getRendererName())
                ) { dialog, _ ->
                    dialog.dismiss()
                    if (continuation.isActive) continuation.resume(Choice.SWITCH)
                }
            }
            builder.setCancelable(false).showThemed()
        }
    }

    private suspend fun showAdvisory(
        activity: Activity,
        problem: RendererPreflight.Problem,
        hasMore: Boolean,
    ): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            MaterialAlertDialogBuilder(activity)
                .setTitle(problem.title)
                .setMessage(withMore(activity, problem.message, hasMore))
                .setPositiveButton(R.string.preflight_continue) { dialog, _ ->
                    dialog.dismiss()
                    if (continuation.isActive) continuation.resume(true)
                }
                .setNegativeButton(R.string.preflight_cancel) { dialog, _ ->
                    dialog.dismiss()
                    if (continuation.isActive) continuation.resume(false)
                }
                .setCancelable(false)
                .showThemed()
        }
    }

    private suspend fun showFatal(activity: Activity, problem: RendererPreflight.Problem) =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { continuation ->
                MaterialAlertDialogBuilder(activity)
                    .setTitle(problem.title)
                    .setMessage(problem.message)
                    .setPositiveButton(R.string.preflight_cancel) { dialog, _ ->
                        dialog.dismiss()
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    .setCancelable(false)
                    .showThemed()
            }
        }

    private fun withMore(activity: Activity, message: String, hasMore: Boolean): String =
        if (hasMore) message + "\n\n" + activity.getString(R.string.preflight_more_warnings) else message
}
