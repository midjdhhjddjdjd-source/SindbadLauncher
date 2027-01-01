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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.launch

import android.app.Activity
import android.content.Context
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
import java.io.File
import kotlin.coroutines.resume

private const val TAG = "LaunchPreflight"

/** 检查记录在 cacheDir 里的文件名，跨进程交给 :game 那边的启动日志 */
private const val PREFLIGHT_LOG_FILE = "preflight-lines.txt"

/**
 * 启动前的检查，跑在游戏画面打开之前。
 *
 * 顺序是固定的：先把渲染器定下来（自动选择不能停在一个声明不支持这个版本的渲染器上），
 * 再拿这个渲染器去做能力检查，检查全过了才允许打开游戏画面。
 *
 * 这里只做决定，不动手启动。用户选"换一个渲染器"时，这次尝试整个作废，
 * 调用方从流程最前面重新来一遍：新的尝试会自己重新读渲染器、重新拼参数。
 */
object LaunchPreflight {

    /**
     * 这次尝试写下的检查记录。
     *
     * 启动日志文件在游戏会话建立时会被 [LoggerBridge.start] 整个重置，所以检查阶段写的行
     * 到用户手里就没了。这里留一份，等日志文件重开之后再补打一遍；同时每行也进 logcat，
     * 这样就算只抓 logcat 也还在。
     */
    private val recorded: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    private fun record(line: String) {
        recorded.add(line)
        runCatching { LoggerBridge.appendInfo(line) }
        Logger.info(TAG, line)
    }

    /** 取走这次尝试的记录，调用方负责把它们补打进新的日志文件 */
    fun takeRecorded(): List<String> {
        synchronized(recorded) {
            val copy = recorded.toList()
            recorded.clear()
            return copy
        }
    }

    /**
     * 把这次尝试的检查记录写到磁盘。
     *
     * 游戏跑在 :game 进程里，静态字段过不去，所以记录必须落盘才能被那边的启动日志补打出来。
     * 用 cacheDir：同一个应用的所有进程看到的是同一个目录。
     */
    fun persistRecorded(context: Context) {
        runCatching {
            File(context.cacheDir, PREFLIGHT_LOG_FILE).writeText(takeRecorded().joinToString("\n"))
        }.onFailure { Logger.warning(TAG, "Could not write the pre-launch check lines", it) }
    }

    /** 取走磁盘上的检查记录（读一次就删掉，免得下次启动重复打印） */
    fun readPersistedRecorded(context: Context): List<String> = runCatching {
        val file = File(context.cacheDir, PREFLIGHT_LOG_FILE)
        if (!file.isFile) return@runCatching emptyList()
        val lines = file.readLines().filter { it.isNotBlank() }
        file.delete()
        lines
    }.getOrDefault(emptyList())

    /** 一次启动前检查的结果 */
    sealed interface Outcome {
        /** 检查过了，可以启动 */
        data object Proceed : Outcome
        /** 用户放弃这次启动 */
        data object Cancelled : Outcome
        /** 用户选了另一个渲染器：这次尝试作废，从流程最前面重来 */
        data class Switch(val renderer: RendererInterface) : Outcome
    }

    private enum class Choice { PROCEED, SWITCH, CANCEL }

    /**
     * @param allowSwitch 还允不允许用户在对话框里换渲染器。第二次尝试不再给这个按钮，
     *                    免得在两个都不合适的渲染器之间来回跳。
     */
    suspend fun run(activity: Activity, version: Version, allowSwitch: Boolean = true): Outcome {
        recorded.clear()
        if (!activity.isAliveForDialogs()) {
            //界面已经没了（被销毁、被转屏换掉）：既不能弹窗，也不能假装检查过了
            Logger.warning(TAG, "The launcher screen is gone, the pre-launch check stops here")
            persistRecorded(activity)
            return Outcome.Cancelled
        }
        resolveRenderer(version)
        val renderer = Renderers.getCurrentRendererOrNull()
        if (renderer == null) {
            persistRecorded(activity)
            return Outcome.Proceed
        }
        record(
            "PREFLIGHT-RESOLVED renderer=${renderer.getRendererId()} (${renderer.getRendererName()}) " +
                    "version=${version.getVersionName()} " +
                    "switch=${if (allowSwitch) "offered" else "not offered"}"
        )
        val outcome = check(activity, version, allowSwitch)
        persistRecorded(activity)
        return outcome
    }

    /** 这个界面还能不能弹窗：已经 finish 或者已经销毁的界面弹窗会抛 BadTokenException */
    private fun Activity.isAliveForDialogs(): Boolean = !isFinishing && !isDestroyed

    /**
     * 只定渲染器，不弹任何东西。启动流程在环境检查那一步先调它，
     * 这样后面的兼容性检查、对话框、真正的启动用的是同一个渲染器。
     */
    fun resolve(version: Version) {
        resolveRenderer(version)
    }

    /**
     * 自动选择（或者上一次启动器自己写下的选择）声明不支持这个版本时，换一个声明支持的。
     * 用户亲手钉住的渲染器不动。挑完写回这个版本的配置，下一次不用重新猜。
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
                RendererSelection.rememberAutomaticChoice(version, replacement.getUniqueIdentifier())
                val line = "PREFLIGHT-RENDERER ${current.getRendererName()} declares no support for " +
                        "$mcVersion (${min ?: "any"}..${max ?: "any"}), using ${replacement.getRendererName()}"
                Logger.warning(TAG, line)
                record(line)
            }
            .onFailure { Logger.warning(TAG, "Failed to switch to a supported renderer", it) }
    }

    private suspend fun check(activity: Activity, version: Version, allowSwitch: Boolean): Outcome {
        val renderer = Renderers.getCurrentRendererOrNull() ?: return Outcome.Proceed
        val detectedGlEs = getDetectedVersion()
        val problems = RendererPreflight.check(
            context = activity,
            renderer = renderer,
            version = version,
            detectedGlEs = detectedGlEs,
        )
        problems.forEach { problem -> record(problem.logLine) }

        val fatal = problems.firstOrNull { it.level == RendererPreflight.Level.FATAL }
        if (fatal != null) {
            showFatal(activity, fatal)
            return Outcome.Cancelled
        }

        val blocking = problems.firstOrNull { it.level == RendererPreflight.Level.BLOCK }
        if (blocking != null) {
            val suggestion = blocking.suggestedRenderer
            val offerSwitch = allowSwitch && suggestion != null
            val choice = showBlocking(
                activity = activity,
                problem = blocking,
                hasMore = problems.size > 1,
                offerSwitch = offerSwitch
            )
            return when (choice) {
                Choice.PROCEED -> Outcome.Proceed
                Choice.CANCEL -> Outcome.Cancelled
                Choice.SWITCH -> {
                    if (suggestion == null || !allowSwitch) {
                        Outcome.Cancelled
                    } else {
                        val switched = runCatching {
                            Renderers.setCurrentRenderer(suggestion.getUniqueIdentifier())
                        }.isSuccess
                        if (!switched) {
                            Logger.warning(TAG, "Failed to switch to the suggested renderer")
                            Outcome.Cancelled
                        } else {
                            //用户自己选的：写进这个版本的配置，后面的自动选择不会再换掉它
                            RendererSelection.rememberUserChoice(version, suggestion.getUniqueIdentifier())
                            //这一行必须在新的一次尝试开始之前落下，日志里才看得出因果
                            record(
                                "PREFLIGHT-SWITCH renderer=${suggestion.getRendererId()} " +
                                        "(${suggestion.getRendererName()}), restarting the launch from the top"
                            )
                            Outcome.Switch(suggestion)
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
            return if (showAdvisory(activity, advisory, problems.size > 1)) Outcome.Proceed else Outcome.Cancelled
        }
        return Outcome.Proceed
    }

    private suspend fun showBlocking(
        activity: Activity,
        problem: RendererPreflight.Problem,
        hasMore: Boolean,
        offerSwitch: Boolean,
    ): Choice = withContext(Dispatchers.Main) {
        if (!activity.isAliveForDialogs()) return@withContext Choice.CANCEL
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
            if (offerSwitch) {
                problem.suggestedRenderer?.let { suggestion ->
                    builder.setNeutralButton(
                        activity.getString(R.string.preflight_switch_renderer, suggestion.getRendererName())
                    ) { dialog, _ ->
                        dialog.dismiss()
                        if (continuation.isActive) continuation.resume(Choice.SWITCH)
                    }
                }
            }
            builder.setCancelable(false)
            val dialog = runCatching { builder.showThemed() }.getOrNull()
            if (dialog == null) {
                Logger.warning(TAG, "The pre-launch dialog could not be shown")
                if (continuation.isActive) continuation.resume(Choice.CANCEL)
            } else {
                //界面被销毁时系统会替我们关掉对话框，这里必须自己收尾，
                //否则整个启动流程会一直挂在这一步
                dialog.setOnDismissListener {
                    if (continuation.isActive) continuation.resume(Choice.CANCEL)
                }
            }
        }
    }

    private suspend fun showAdvisory(
        activity: Activity,
        problem: RendererPreflight.Problem,
        hasMore: Boolean,
    ): Boolean = withContext(Dispatchers.Main) {
        if (!activity.isAliveForDialogs()) return@withContext false
        suspendCancellableCoroutine { continuation ->
            val builder = MaterialAlertDialogBuilder(activity)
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
            val dialog = runCatching { builder.showThemed() }.getOrNull()
            if (dialog == null) {
                if (continuation.isActive) continuation.resume(false)
            } else {
                dialog.setOnDismissListener {
                    if (continuation.isActive) continuation.resume(false)
                }
            }
        }
    }

    private suspend fun showFatal(activity: Activity, problem: RendererPreflight.Problem) =
        withContext(Dispatchers.Main) {
            if (!activity.isAliveForDialogs()) return@withContext
            suspendCancellableCoroutine<Unit> { continuation ->
                val builder = MaterialAlertDialogBuilder(activity)
                    .setTitle(problem.title)
                    .setMessage(problem.message)
                    .setPositiveButton(R.string.preflight_cancel) { dialog, _ ->
                        dialog.dismiss()
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    .setCancelable(false)
                val dialog = runCatching { builder.showThemed() }.getOrNull()
                if (dialog == null) {
                    if (continuation.isActive) continuation.resume(Unit)
                } else {
                    dialog.setOnDismissListener {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
            }
        }

    private fun withMore(activity: Activity, message: String, hasMore: Boolean): String =
        if (hasMore) message + "\n\n" + activity.getString(R.string.preflight_more_warnings) else message
}
