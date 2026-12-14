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

package com.movtery.zalithlauncher.game.recorder

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "ScreenRecorder"

/** 录制文件放在版本目录下的这个文件夹里 */
private const val RECORD_DIR = "recordings"

/**
 * 录屏入口：拿系统授权、拼好录制参数、交给前台服务去做。
 */
object ScreenRecorder {

    /** 是否正在录制 */
    val isRecording get() = ScreenRecordService.isRecording

    /** 上一次录好的文件 */
    val lastFile get() = ScreenRecordService.lastFile

    /** 最近一次失败的原因 */
    val lastError get() = ScreenRecordService.lastError

    /**
     * 系统录屏授权弹窗的 Intent，调用方自己拿去 launch
     */
    fun createCaptureIntent(context: Context): Intent? {
        val manager = context.getSystemService(MediaProjectionManager::class.java) ?: return null
        return runCatching { manager.createScreenCaptureIntent() }
            .onFailure { Logger.error(TAG, "Could not build the screen capture request", it) }
            .getOrNull()
    }

    /**
     * 授权通过后开始录制
     * @param resultCode 授权结果
     * @param data 授权返回的 Intent
     * @param gameDir 当前版本的游戏目录，录像放在它下面的 recordings 里
     * @param width 画面宽度，实际会用屏幕尺寸
     * @param height 画面高度
     * @param dpi 屏幕密度
     */
    fun start(
        context: Context,
        resultCode: Int,
        data: Intent,
        gameDir: File,
        width: Int,
        height: Int,
        dpi: Int
    ) {
        val file = nextOutputFile(gameDir)
        val intent = Intent(context, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_START
            putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenRecordService.EXTRA_RESULT_DATA, data)
            putExtra(ScreenRecordService.EXTRA_WIDTH, width)
            putExtra(ScreenRecordService.EXTRA_HEIGHT, height)
            putExtra(ScreenRecordService.EXTRA_DPI, dpi)
            putExtra(ScreenRecordService.EXTRA_PATH, file.absolutePath)
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }.onFailure {
            Logger.error(TAG, "Could not start the recording service", it)
        }
    }

    fun stop(context: Context) {
        ScreenRecordService.stop(context)
    }

    /**
     * 录像文件名：sindbad-年月日-时分秒.mp4，同一秒里重名就加序号
     */
    fun nextOutputFile(gameDir: File): File {
        val dir = File(gameDir, RECORD_DIR)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var file = File(dir, "sindbad-$stamp.mp4")
        var index = 1
        while (file.exists()) {
            file = File(dir, "sindbad-$stamp-$index.mp4")
            index++
        }
        return file
    }

    /** 录屏在 Android 10 及以上才允许挂前台服务 */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
}
