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

package com.movtery.zalithlauncher.utils.logging

import com.movtery.zalithlauncher.bridge.LoggerBridge
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 游戏跑着的时候，把设备日志（logcat）的警告和错误写进游戏日志里。
 *
 * 形状取自 Zalith Launcher v1 的 JREUtils.redirectAndPrintJRELog
 * （https://github.com/ZalithLauncher/ZalithLauncher ，GPL-3.0，JREUtils.java:124-165）：
 * 起一个线程读 logcat 进程的输出，追加进游戏日志，进程没了就跟着结束。
 *
 * 和那一条路不同的地方，都是为了"崩溃那一份报告"：
 *  1. 只留最近的一段。[TAIL_BYTES] 是一个环形窗口：新的进来、最旧的出去，
 *     所以窗口里永远是离现在最近的那些行。写出去的是窗口里还没写过的部分。
 *  2. 每 [FLUSH_MS] 写一次。攒到退出再写没有意义：原生崩溃会把这个进程一起带走，
 *     那时候再写的那一份永远不会出现。这样最多丢最后几秒。
 *  3. 总量到 [MAX_TOTAL_BYTES] 就停，并写一行说明；窗口溢出丢了行也写一行说明。
 *  4. 抓不到就写一行原因，不留一段看起来"什么都没发生"的空白。
 *
 * 只抓警告及以上，来自 crash、main、system 三个缓冲区：原生崩溃留下的 tombstone
 * 是平台自己打的，只看自家 tag 是看不到它的。
 */
object DeviceLogCapture {
    /** 环形窗口的字节数：只保留最近这么多 */
    private const val TAIL_BYTES = 256 * 1024

    /** 这一节总共最多写这么多字节 */
    private const val MAX_TOTAL_BYTES = 1024 * 1024

    /** 每隔多久把窗口里没写过的部分写出去 */
    private const val FLUSH_MS = 5_000L

    private const val TITLE = "device log (logcat): warnings and errors while the game ran"

    private val running = AtomicBoolean(false)

    private val lock = Object()
    private val pending = ArrayDeque<String>()
    private var pendingBytes = 0
    private var droppedLines = 0

    @Volatile
    private var process: Process? = null

    @Volatile
    private var worker: Thread? = null

    /**
     * 游戏进程起来之前调用。已经在抓就不再起第二个。
     */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        synchronized(lock) {
            pending.clear()
            pendingBytes = 0
            droppedLines = 0
        }
        LoggerBridge.appendTitle(TITLE)
        worker = Thread({
            var written = 0
            try {
                val logcat = ProcessBuilder(
                    "logcat", "-v", "brief", "-b", "crash,main,system", "*:W"
                ).redirectErrorStream(true).start()
                process = logcat
                val buffer = ByteArray(8192)
                var carry = StringBuilder()
                var lastFlush = System.currentTimeMillis()
                while (running.get()) {
                    val read = logcat.inputStream.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        carry.append(String(buffer, 0, read, Charsets.UTF_8))
                        var cut = carry.indexOf("\n")
                        while (cut >= 0) {
                            enqueue(carry.substring(0, cut))
                            carry.delete(0, cut + 1)
                            cut = carry.indexOf("\n")
                        }
                        //一行太长（比如一个超长的堆栈行）也要落地，别一直卡在 carry 里
                        if (carry.length > 64 * 1024) {
                            enqueue(carry.toString())
                            carry = StringBuilder()
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastFlush >= FLUSH_MS) {
                        written += flush(written)
                        lastFlush = now
                        if (written >= MAX_TOTAL_BYTES) {
                            LoggerBridge.appendInfo(
                                "logcat section reached its ${MAX_TOTAL_BYTES / 1024} KB limit; capture stopped here"
                            )
                            break
                        }
                    }
                }
                if (carry.isNotEmpty()) enqueue(carry.toString())
                flush(written)
            } catch (t: Throwable) {
                //失败也要留一行：一段空白的日志比一句报错更容易被误读成"什么都没发生"
                LoggerBridge.appendInfo(
                    "logcat capture failed: ${t.javaClass.simpleName}: ${t.message}"
                )
            } finally {
                running.set(false)
                runCatching { process?.destroy() }
                process = null
            }
        }, "device-log-capture")
        worker?.isDaemon = true
        worker?.start()
    }

    /**
     * 游戏进程结束后调用；把窗口里剩下的写出去并收尾。没在抓就什么都不做。
     */
    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { process?.destroy() }
        runCatching { worker?.join(1500) }
        process = null
        worker = null
        flush(0)
        LoggerBridge.appendInfo("logcat section ended")
    }

    /**
     * 进窗口。窗口满了就从最旧的开始丢，并记下丢了多少行。
     */
    private fun enqueue(line: String) {
        synchronized(lock) {
            pending.addLast(line)
            pendingBytes += line.length + 1
            while (pendingBytes > TAIL_BYTES && pending.size > 1) {
                val dropped = pending.removeFirst()
                pendingBytes -= dropped.length + 1
                droppedLines++
            }
        }
    }

    /**
     * 把窗口里还没写过的部分写出去，返回这次写了多少字节。
     */
    private fun flush(alreadyWritten: Int): Int {
        val batch: List<String>
        val dropped: Int
        synchronized(lock) {
            batch = ArrayList(pending)
            pending.clear()
            pendingBytes = 0
            dropped = droppedLines
            droppedLines = 0
        }
        if (batch.isEmpty() && dropped == 0) return 0
        var bytes = 0
        if (dropped > 0) {
            val note = "… $dropped older line(s) dropped from the logcat tail (ring buffer full)"
            LoggerBridge.append(note)
            bytes += note.length + 1
        }
        //一次写一块，别一行一次地叫本地写盘
        val chunk = StringBuilder()
        for (line in batch) {
            if (chunk.length + line.length > 8 * 1024) {
                LoggerBridge.append(chunk.toString())
                bytes += chunk.length
                chunk.setLength(0)
            }
            chunk.append(line).append('\n')
        }
        if (chunk.isNotEmpty()) {
            LoggerBridge.append(chunk.toString().trimEnd('\n'))
            bytes += chunk.length
        }
        return bytes
    }
}
