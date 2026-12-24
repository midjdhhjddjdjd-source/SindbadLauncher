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

package com.movtery.zalithlauncher.utils.file

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 路径穿越防护的回归测试。
 *
 * 这里盯的是 [resolveInside] 本身：正常的落点要放行，各种跑出目录的写法要拒绝，
 * 包括先放一个指向外部的符号链接、再顺着它往下写的那种两步攻击。
 */
class ResolveInsideTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    @Test
    fun `normal nested path is accepted`() {
        val base = tempDir("resolve-base")
        val target = File(base, "mods/example-1.0.jar")

        val resolved = target.resolveInside(base)

        assertNotNull("a plain nested path must be allowed", resolved)
        assertEquals(target.canonicalFile, resolved)
    }

    @Test
    fun `file name that merely contains dots is accepted`() {
        val base = tempDir("resolve-dots")
        val target = File(base, "mods/a..b..jar")

        assertNotNull("dots inside a name are not a traversal", target.resolveInside(base))
    }

    @Test
    fun `parent directory escape is rejected`() {
        val base = tempDir("resolve-escape")
        val target = File(base, "../escaped.txt")

        assertNull(".. must not climb out of the base", target.resolveInside(base))
    }

    @Test
    fun `deep parent directory escape is rejected`() {
        val base = tempDir("resolve-deep")
        val target = File(base, "mods/../../../../etc/passwd")

        assertNull("a long .. chain must not reach outside", target.resolveInside(base))
    }

    @Test
    fun `base directory itself is rejected`() {
        val base = tempDir("resolve-self")

        assertNull("the base itself is not inside itself", base.resolveInside(base))
    }

    @Test
    fun `write through a symlink pointing outside is rejected`() {
        val base = tempDir("resolve-link-base")
        val outside = tempDir("resolve-link-outside")
        val link = File(base, "link")
        Files.createSymbolicLink(link.toPath(), outside.toPath())

        val throughLink = File(base, "link/payload.txt")

        assertNull("a symlink to the outside must not be a way out", throughLink.resolveInside(base))
    }

    @Test
    fun `write through a symlink staying inside is accepted`() {
        val base = tempDir("resolve-link-inside")
        val inside = File(base, "real").apply { mkdirs() }
        val link = File(base, "link")
        Files.createSymbolicLink(link.toPath(), inside.toPath())

        val throughLink = File(base, "link/payload.txt")

        assertNotNull("a symlink that stays inside is legitimate", throughLink.resolveInside(base))
    }
}
