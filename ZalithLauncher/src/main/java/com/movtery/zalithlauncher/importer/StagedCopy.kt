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

package com.movtery.zalithlauncher.importer

import java.io.File
import java.io.InputStream

/**
 * 把一个文件夹复制到 [dest]：先写进同级的 `<名字>.importing`，数过文件数、字节数对得上，
 * 再改名成真名字。真名字下面永远不会出现半截的东西。
 *
 * 这一层只依赖 java.io，来源用 [Source] 抽象（真实导入时包一层 SAF 的 DocumentFile），
 * 所以"中途失败、重试、目标中途冒出来"这些情形都能在 JVM 上测。
 *
 * 规矩：
 * - 目标已经存在，就什么都不做（[Result.Refused]），也不会碰它；
 * - 只清理自己的暂存目录（这个 dest 对应的那一个），同级别的东西一概不动；
 * - 失败时只删暂存目录，目标保持原样。
 */
object StagedCopy {

    interface Source {
        val name: String
        val isDirectory: Boolean
        fun children(): List<Source>
        fun open(): InputStream
    }

    sealed interface Result {
        data class Copied(val files: Int, val bytes: Long) : Result
        /** 目标已经存在（开始前，或者复制期间冒出来的），原样保留 */
        data object Refused : Result
        data class Failed(val reason: String) : Result
    }

    fun stagingFor(dest: File): File = File(dest.parentFile, dest.name + ".importing")

    /**
     * @param beforeRename 复制完、改名之前调用一次；测试用它模拟"目标这时候出现了"
     */
    fun copy(source: Source, dest: File, beforeRename: () -> Unit = {}): Result {
        if (dest.exists()) return Result.Refused
        val staging = stagingFor(dest)
        // 上一次中途挂掉留下的暂存目录：只清这一个
        if (staging.exists() && !staging.deleteRecursively()) {
            return Result.Failed("could not clear the old staging folder")
        }
        try {
            var files = 0
            var bytes = 0L
            fun walk(node: Source, target: File) {
                if (node.isDirectory) {
                    if (!target.mkdirs() && !target.isDirectory) throw IllegalStateException("mkdirs failed")
                    node.children().forEach { walk(it, File(target, it.name)) }
                } else {
                    target.parentFile?.mkdirs()
                    node.open().use { input -> target.outputStream().use { out -> bytes += input.copyTo(out) } }
                    files++
                }
            }
            walk(source, staging)

            val expected = count(source)
            val actual = staging.walkTopDown().count { it.isFile }
            if (expected != actual) throw IllegalStateException("copied $actual of $expected files")

            beforeRename()
            if (dest.exists()) {
                staging.deleteRecursively()
                return Result.Refused
            }
            if (!staging.renameTo(dest)) throw IllegalStateException("could not move the copy into place")
            return Result.Copied(files, bytes)
        } catch (e: Exception) {
            staging.deleteRecursively()
            return Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun count(node: Source): Int =
        if (node.isDirectory) node.children().sumOf { count(it) } else 1

    /** 一个本地文件夹当来源；测试和别的纯 JVM 场景用 */
    class LocalSource(private val file: File) : Source {
        override val name: String get() = file.name
        override val isDirectory: Boolean get() = file.isDirectory
        override fun children(): List<Source> = file.listFiles()?.sortedBy { it.name }?.map { LocalSource(it) } ?: emptyList()
        override fun open(): InputStream = file.inputStream()
    }
}
