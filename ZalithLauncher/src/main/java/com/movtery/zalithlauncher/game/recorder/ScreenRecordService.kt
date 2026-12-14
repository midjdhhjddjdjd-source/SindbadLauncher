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

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

private const val TAG = "ScreenRecordService"
private const val CHANNEL_ID = "screen_record"
private const val NOTIFICATION_ID = 4711

/**
 * 录制游戏画面的前台服务。
 *
 * Android 10 起录屏必须挂在一个 mediaProjection 类型的前台服务上，Android 14 更是
 * 在创建虚拟屏幕时会直接检查，所以录制本身放在服务里，界面只负责拿授权和发开始/停止命令。
 */
class ScreenRecordService : Service() {

    companion object {
        const val ACTION_START = "com.movtery.zalithlauncher.recorder.START"
        const val ACTION_STOP = "com.movtery.zalithlauncher.recorder.STOP"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_DPI = "dpi"
        const val EXTRA_PATH = "path"

        private val _isRecording = MutableStateFlow(false)
        /** 当前是否在录制 */
        val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

        private val _lastFile = MutableStateFlow<File?>(null)
        /** 上一次录完的文件，录制中被清空 */
        val lastFile: StateFlow<File?> = _lastFile.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        /** 最近一次失败的原因，成功开始录制时清空 */
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        fun stop(context: Context) {
            if (!_isRecording.value) return
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            //用户在系统界面里把录屏停掉了
            stopRecording(notifyUser = false)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForeground(NOTIFICATION_ID, buildNotification())
                if (!startRecording(intent)) {
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                stopRecording(notifyUser = true)
            }
        }
        return START_NOT_STICKY
    }

    private fun startRecording(intent: Intent): Boolean {
        if (_isRecording.value) return true

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val width = intent.getIntExtra(EXTRA_WIDTH, 0)
        val height = intent.getIntExtra(EXTRA_HEIGHT, 0)
        val dpi = intent.getIntExtra(EXTRA_DPI, 0)
        val path = intent.getStringExtra(EXTRA_PATH)

        if (resultData == null || width <= 0 || height <= 0 || path.isNullOrBlank()) {
            fail("recording request was incomplete")
            return false
        }

        val file = File(path)
        return runCatching {
            file.parentFile?.mkdirs()

            val manager = getSystemService(MediaProjectionManager::class.java)
                ?: error("no MediaProjectionManager")
            val mediaProjection = manager.getMediaProjection(resultCode, resultData)
                ?: error("screen capture permission was not granted")
            projection = mediaProjection
            mediaProjection.registerCallback(projectionCallback, null)

            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder = mediaRecorder

            //视频尺寸必须是偶数，否则编码器直接拒绝
            val videoWidth = width - (width % 2)
            val videoHeight = height - (height % 2)

            mediaRecorder.apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(videoWidth, videoHeight)
                setVideoFrameRate(30)
                //按像素量给码率，画面越大越不容易糊
                setVideoEncodingBitRate(bitrateFor(videoWidth, videoHeight))
                setOutputFile(file.absolutePath)
                prepare()
            }

            display = mediaProjection.createVirtualDisplay(
                "sindbad-recorder",
                videoWidth,
                videoHeight,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                mediaRecorder.surface,
                null,
                null
            )

            mediaRecorder.start()
            outputFile = file
            _lastFile.value = null
            _lastError.value = null
            _isRecording.value = true
            Logger.info(TAG, "Recording started: ${file.absolutePath} ${videoWidth}x$videoHeight")
            true
        }.onFailure {
            Logger.error(TAG, "Could not start recording", it)
            fail(it.message ?: it::class.java.simpleName)
            releaseAll()
            false
        }.getOrDefault(false)
    }

    private fun stopRecording(notifyUser: Boolean) {
        if (!_isRecording.value && recorder == null) {
            stopSelf()
            return
        }

        val file = outputFile
        runCatching { recorder?.stop() }
            .onFailure {
                //没录到任何一帧时 stop() 会抛异常，这时文件是坏的，直接删掉
                Logger.warning(TAG, "Recorder stopped before writing any frame", it)
                file?.delete()
            }

        releaseAll()
        _isRecording.value = false
        outputFile = null

        if (notifyUser) {
            _lastFile.value = file?.takeIf { it.isFile && it.length() > 0 }
            Logger.info(TAG, "Recording stopped: ${file?.absolutePath}")
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseAll() {
        runCatching { display?.release() }
        display = null
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }
        projection = null
    }

    private fun fail(reason: String) {
        _lastError.value = reason
        _isRecording.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun bitrateFor(width: Int, height: Int): Int {
        //大约每像素每帧 0.12 bit，30 帧，限制在 2 到 20 Mbps 之间
        val target = (width.toLong() * height * 30 * 12 / 100)
        return target.coerceIn(2_000_000L, 20_000_000L).toInt()
    }

    private fun buildNotification(): android.app.Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.record_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }

        val stopIntent = Intent(this, ScreenRecordService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_movie_filled)
            .setContentTitle(getString(R.string.record_notification_title))
            .setContentText(getString(R.string.record_notification_text))
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.record_stop), stopPending)
            .build()
    }

    override fun onDestroy() {
        if (_isRecording.value) {
            stopRecording(notifyUser = false)
        }
        super.onDestroy()
    }
}
