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

package com.movtery.zalithlauncher.components.jre

import android.util.Log
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File

/**
 * CDS 的第一个问题：这台机器上，我们自己的运行时能不能 dump 出类数据归档。
 *
 * 只问这一个问题，问完就完：能不能 dump。地址固定映射、cache 目录可写、SELinux 放不放行，
 * 任何一条不成立，JVM 会自己说原因，我们把它原样写进日志，而不是猜。
 *
 * 只在 debug 构建里跑，只在运行时刚装好之后跑一次。跑的是这个运行时自己的 java，
 * 环境和工作时一样（同一个目录、同一个 LD_LIBRARY_PATH），所以它的结论对游戏进程也成立。
 */
object CdsDumpProbe {
    private const val TAG = "CdsProbe"

    /**
     * 启动路径上调用：同一个运行时只问一次。装好之后那一钩子在运行时早就装好的机器上
     * 根本不会触发（测试台用的 AVD 就是这样），所以真正可靠的位置是启动之前。
     */
    fun runOnce(jreName: String) {
        if (!BuildConfig.DEBUG) return
        val marker = File(PathManager.DIR_CACHE, "cds-probe-done-$jreName")
        if (marker.isFile) return
        runCatching { marker.parentFile?.mkdirs(); marker.writeText(System.currentTimeMillis().toString()) }
        afterRuntimeInstalled(jreName)
    }

    /** 装好之后调用；不阻塞调用方 */
    fun afterRuntimeInstalled(jreName: String) {
        if (!BuildConfig.DEBUG) return
        Thread({
            val report = StringBuilder("CDS-PROBE start jre=$jreName")
            try {
                val home = File(PathManager.DIR_MULTIRT, jreName)
                val arch = Architecture.archAsString(com.movtery.zalithlauncher.ZLApplication.DEVICE_ARCHITECTURE)
                val java = File(home, "bin/java")
                report.append("\nCDS-PROBE home=${home.absolutePath}")
                report.append("\nCDS-PROBE java=${java.absolutePath} exists=${java.isFile} exec=${java.canExecute()}")
                if (!java.isFile) {
                    //运行时不是普通 JDK 布局，这本身就是答案
                    report.append("\nCDS-PROBE layout=${home.list()?.joinToString(",") ?: "<unreadable>"}")
                    report.append("\nCDS-PROBE result=no-java-binary")
                    emit(report.toString())
                    return@Thread
                }
                val builder = ProcessBuilder(java.absolutePath, "-Xshare:dump", "-Xlog:cds=info")
                builder.directory(home)
                builder.redirectErrorStream(true)
                builder.environment()["LD_LIBRARY_PATH"] = "lib:lib/$arch:."
                val process = builder.start()
                val output = process.inputStream.bufferedReader().readText()
                val exit = process.waitFor()
                report.append("\nCDS-PROBE exit=$exit")
                report.append("\nCDS-PROBE output-begin\n")
                report.append(output.take(6000))
                report.append("\nCDS-PROBE output-end")
                val candidates = listOf(
                    File(home, "lib/$arch/server/classes.jsa"),
                    File(home, "lib/$arch/classes.jsa"),
                    File(home, "classes.jsa"),
                ).filter { it.isFile }
                report.append("\nCDS-PROBE archive=" + if (candidates.isEmpty()) {
                    "none"
                } else {
                    candidates.joinToString(",") { "${it.absolutePath}:${it.length()}" }
                })
                report.append("\nCDS-PROBE result=" + if (candidates.isNotEmpty()) "dumped" else "no-archive")
            } catch (t: Throwable) {
                report.append("\nCDS-PROBE result=exception ${t.javaClass.simpleName}: ${t.message}")
            }
            emit(report.toString())
        }, "cds-dump-probe").also { it.isDaemon = true }.start()
    }

    private fun emit(report: String) {
        runCatching { Log.i(TAG, report) }
        runCatching { LoggerBridge.appendInfo(report) }
        runCatching { Logger.info(TAG, report) }
    }
}
