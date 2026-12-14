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

package com.movtery.zalithlauncher.game.diagnostics

import android.content.Context
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "LaunchRecord"

/** 留最近多少条启动记录 */
private const val KEEP_RECORDS = 20

/** 崩溃时从日志尾部抓多少行，够看堆栈又不至于把记录撑大 */
private const val LOG_TAIL_LINES = 200

/**
 * 每一局游戏的启动记录。
 *
 * 关键点：记录在**启动时**就落盘，标记为未完成。进程被系统杀掉、OOM、信号崩溃，
 * 都不需要它自己写"我崩了"——下次启动发现上一条没写完，就知道那一局没有正常收尾，
 * 再把它的日志尾巴补进去。这样即使进程死得干净，也不丢原因。
 */
object LaunchRecord {

    @Serializable
    data class Session(
        val durationMs: Long = 0,
        val samples: Int = 0,
        val fpsAvg: Int = 0,
        val fpsP5: Int = 0,
        val fpsMin: Int = 0,
        val slowSeconds: Int = 0,
        val peakAppMemoryMb: Int = 0,
        val minSystemAvailableMb: Int = 0,
        val lowMemoryEvents: Int = 0,
        /** 在充电的秒数，以及机器发烫的秒数：这两种情况下的慢不算证据 */
        val chargingSamples: Int = 0,
        val hotSamples: Int = 0
    )

    @Serializable
    data class Record(
        val id: String,
        val versionName: String,
        val renderer: String = "",
        val startedAt: Long = 0,
        val endedAt: Long = 0,
        /** 进程正常收尾时为 true；下次启动发现 false 就说明那一局死得不明不白 */
        val finished: Boolean = false,
        val exitCode: Int? = null,
        val signal: Boolean? = null,
        /** 上一次启动留下的、没能收尾的记录，由下一次启动补上 */
        val recoveredFromCrash: Boolean = false,
        val logPath: String = "",
        val logTail: List<String> = emptyList(),
        val session: Session? = null
    )

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "launch_records").apply { mkdirs() }

    /**
     * 开始一局：先把"进行中"写盘，顺便把上一次没收尾的记录补成崩溃记录
     * @return 这一次的启动 id
     */
    fun begin(
        context: Context,
        versionName: String,
        renderer: String,
        logPath: String
    ): String {
        val id = "launch-" + System.currentTimeMillis()
        recoverUnfinished(context)

        val record = Record(
            id = id,
            versionName = versionName,
            renderer = renderer,
            startedAt = System.currentTimeMillis(),
            finished = false,
            logPath = logPath
        )
        write(context, record)
        return id
    }

    /**
     * 正常收尾：补上退出码和这一局的采样汇总
     */
    fun finish(
        context: Context,
        id: String,
        exitCode: Int?,
        signal: Boolean?,
        summary: SessionSampler.Summary?
    ) {
        val record = read(context, id) ?: return
        val finished = record.copy(
            finished = true,
            endedAt = System.currentTimeMillis(),
            exitCode = exitCode,
            signal = signal,
            session = summary?.let {
                Session(
                    durationMs = it.durationMs,
                    samples = it.samples,
                    fpsAvg = it.fpsAvg,
                    fpsP5 = it.fpsP5,
                    fpsMin = it.fpsMin,
                    slowSeconds = it.slowSeconds,
                    peakAppMemoryMb = it.peakAppMemoryMb,
                    minSystemAvailableMb = it.minSystemAvailableMb,
                    lowMemoryEvents = it.lowMemoryEvents,
                    chargingSamples = it.chargingSamples,
                    hotSamples = it.hotSamples
                )
            }
        )
        write(context, finished)
        trim(context)
    }

    /**
     * 找出上一条没收尾的记录（如果存在），把日志尾巴补上并标记为崩溃
     */
    fun recoverUnfinished(context: Context): Record? {
        val unfinished = all(context).firstOrNull { !it.finished } ?: return null
        val tail = runCatching {
            val file = File(unfinished.logPath)
            if (!file.isFile) emptyList()
            else file.readLines().takeLast(LOG_TAIL_LINES)
        }.getOrDefault(emptyList())

        val recovered = unfinished.copy(
            finished = true,
            endedAt = System.currentTimeMillis(),
            recoveredFromCrash = true,
            logTail = tail
        )
        write(context, recovered)
        Logger.warning(
            TAG,
            "Previous launch ${unfinished.id} (${unfinished.versionName}) never finished; recorded as a crash"
        )
        return recovered
    }

    /** 全部记录，新的在前 */
    fun all(context: Context): List<Record> {
        val files = dir(context).listFiles { file -> file.isFile && file.name.endsWith(".json") }
            ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                json.decodeFromString(Record.serializer(), file.readText())
            }.onFailure {
                Logger.warning(TAG, "Could not read ${file.name}", it)
            }.getOrNull()
        }.sortedByDescending { it.startedAt }
    }

    private fun read(context: Context, id: String): Record? {
        val file = File(dir(context), "$id.json")
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(Record.serializer(), file.readText())
        }.getOrNull()
    }

    private fun write(context: Context, record: Record) {
        runCatching {
            File(dir(context), "${record.id}.json")
                .writeText(json.encodeToString(Record.serializer(), record))
        }.onFailure {
            Logger.error(TAG, "Could not write the launch record", it)
        }
    }

    /** 只留最近若干条 */
    private fun trim(context: Context) {
        runCatching {
            all(context).drop(KEEP_RECORDS).forEach { old ->
                File(dir(context), "${old.id}.json").delete()
            }
        }
    }
}
