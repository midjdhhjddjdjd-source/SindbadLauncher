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
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File

/**
 * CDS 的第一个问题：这台机器上，我们自己的运行时能不能 dump 出类数据归档。
 *
 * 上一版探针直接 exec 运行时的 bin/java，结果永远是 error=13：app 的 targetSdk 是 34，
 * Android 不允许从应用自己的数据目录执行文件，chmod 也改不了这一点。而且产品从来不执行它——
 * 游戏是进程内跑起来的，libjli.so 用 dlopen 加载、JLI_Launch 直接调用（jre_launcher.c）。
 *
 * 所以这一版按产品的走法问：把 dump 参数交给同一条 JLI_Launch 命令行，VM 在初始化时写完归档就
 * 退出 :game 进程。一次启动问完，问完标记文件落盘，之后的启动不再带这些参数。
 */
object CdsDumpProbe {
    private const val TAG = "CdsProbe"

    /**
     * 启动路径上调用：同一个运行时只问一次，返回要加到 JVM 参数最前面的 dump 参数。
     * 返回空表示这次不 dump（非 debug、已经问过、或者运行时里没有 java 二进制）。
     */
    fun dumpArgsOnce(jreName: String, runtimeHome: File): List<String> {
        if (!BuildConfig.DEBUG) return emptyList()
        val marker = File(PathManager.DIR_CACHE, "cds-probe-done-$jreName")
        if (marker.isFile) return emptyList()
        runCatching {
            marker.parentFile?.mkdirs()
            marker.writeText(System.currentTimeMillis().toString())
        }
        return runCatching { dumpArgs(jreName, runtimeHome) }.getOrElse { t ->
            emit("CDS-PROBE result=exception ${t.javaClass.simpleName}: ${t.message}")
            emptyList()
        }
    }

    private fun dumpArgs(jreName: String, home: File): List<String> {
        val java = File(home, "bin/java")
        val archive = File(home, "lib/server/classes.jsa")
        val log = File(PathManager.DIR_CACHE, "cds-dump.log")
        val archiveDir = archive.parentFile
        emit(
            buildString {
                append("CDS-PROBE start jre=$jreName mode=in-process")
                append("\nCDS-PROBE home=${home.absolutePath}")
                append("\nCDS-PROBE java=${java.absolutePath} exists=${java.isFile} exec=${java.canExecute()} (not executed: the launcher runs the VM in-process)")
                append("\nCDS-PROBE archive=${archive.absolutePath} dirExists=${archiveDir?.isDirectory == true} dirWritable=${archiveDir?.canWrite() == true} archiveExists=${archive.isFile}")
                append("\nCDS-PROBE log=${log.absolutePath} logDirWritable=${log.parentFile?.canWrite() == true}")
            }
        )
        if (!java.isFile) {
            //运行时不是普通 JDK 布局，这本身就是答案
            emit("CDS-PROBE layout=${home.list()?.joinToString(",") ?: "<unreadable>"}")
            emit("CDS-PROBE result=no-java-binary")
            return emptyList()
        }
        // -Xlog 只允许一个 output：stdout 和 file 写在一起会被当成一个坏的 decorator，
        // JVM 直接拒绝整个选项、根本不启动（上一次运行就是这么空跑的）。所以只写文件。
        return listOf(
            "-Xshare:dump",
            "-Xlog:cds=info:file=${log.absolutePath}",
            "-XX:SharedArchiveFile=${archive.absolutePath}"
        )
    }

    private fun emit(report: String) {
        runCatching { Log.i(TAG, report) }
        runCatching { LoggerBridge.appendInfo(report) }
        runCatching { Logger.info(TAG, report) }
    }
}
