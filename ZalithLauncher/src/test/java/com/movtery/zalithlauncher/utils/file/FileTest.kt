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
 * along with this program. If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.utils.file

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jackhuang.hmcl.util.DigestUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory

class FileTest {

    /**
     * 原来这里读的是上游作者机器上的 F:\Download\geckolib-forge-1.21.8-5.2.2.jar：
     * 别的机器上没有这个文件，于是整个测试被 @Ignore 掉，等于没有测试。
     *
     * 现在文件是现场生成的，期望值来自两条独立的实现：
     *  - HMCL 的 DigestUtils（应用真正依赖的那条路），
     *  - JVM 自己的 MessageDigest（标准库，不经过我们的代码）。
     * 两条先互相核对，再和 calculateFileSha1 对。任何一个写错，这个测试就会红。
     *
     * 用例覆盖空文件、单字节、跨过 8 KiB 读缓冲边界的文件，以及带 CRLF/Tab/空格的文本。
     */
    @Test
    fun testCalculateFileSha1() {
        val dir = createTempDirectory("file-sha1-test").toFile()
        try {
            val cases = linkedMapOf(
                "empty.bin" to ByteArray(0),
                "one-byte.bin" to byteArrayOf(0x61),
                "boundary.bin" to ByteArray(8193) { (it % 251).toByte() },
                "text.txt" to "a b\r\nc\t\n".toByteArray(Charsets.UTF_8)
            )

            for ((name, bytes) in cases) {
                val file = File(dir, name)
                Files.write(file.toPath(), bytes)

                val fromHmcl = DigestUtils.digestToString("SHA-1", file.toPath())
                val fromJvm = MessageDigest.getInstance("SHA-1")
                    .digest(bytes)
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                assertEquals("two independent SHA-1 paths disagree on $name", fromJvm, fromHmcl)

                val actual = runBlocking(Dispatchers.IO) { calculateFileSha1(file) }
                assertEquals("calculateFileSha1 mismatch for $name", fromHmcl, actual)
            }

            // 已知值兜底：空文件的 SHA-1 是固定的，两条实现同时错也会被这条抓住
            val empty = File(dir, "empty.bin")
            assertEquals(
                "da39a3ee5e6b4b0d3255bfef95601890afd80709",
                runBlocking(Dispatchers.IO) { calculateFileSha1(empty) }
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}
