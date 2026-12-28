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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * 固定清单、ABI 匹配、摘要核对和安装判定的测试。
 *
 * 全部使用非生产夹具：清单是仓库里的 assets/runtimes/manifest.txt，
 * 文件是临时目录里现造的小文件，不联网、不碰真实运行时。
 */
class RuntimeManifestTest {

    private val manifestFile = File("src/main/assets/runtimes/manifest.txt")

    private fun manifest(): List<RuntimeEntry> {
        assertTrue("manifest asset missing at ${manifestFile.absolutePath}", manifestFile.isFile)
        return RuntimeManifest.parse(manifestFile.readText())
    }

    private fun sha256(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    @Test
    fun manifestParsesEveryShippedRuntime() {
        val entries = manifest()
        assertEquals(listOf("Internal-8", "Internal-17", "Internal-21", "Internal-25"), entries.map { it.name })
        assertEquals("1.8.0_482", entries.first { it.name == "Internal-8" }.version)
        assertEquals("17.0.21.1", entries.first { it.name == "Internal-17" }.version)
        assertEquals("21.0.13.1", entries.first { it.name == "Internal-21" }.version)
        assertEquals("25.0.5.1", entries.first { it.name == "Internal-25" }.version)
    }

    @Test
    fun manifestVersionsMatchTheVersionsPackagedInTheApk() {
        val assets = File("src/main/assets/runtimes")
        manifest().forEach { entry ->
            val versionFile = File(assets, "${entry.assetPath}/version")
            assertTrue("missing ${versionFile.path}", versionFile.isFile)
            assertEquals(entry.name, entry.version, versionFile.readText().trim())
        }
    }

    @Test
    fun everyRuntimeCarriesAUniversalPack() {
        manifest().forEach { entry ->
            assertNotNull("${entry.name} has no universal pack", entry.pack(RuntimeManifest.UNIVERSAL))
        }
    }

    @Test
    fun x86HasNoJava25PackButTheOtherArchesDo() {
        val entries = manifest()
        val jre25 = entries.first { it.name == "Internal-25" }
        assertNull("x86 must not pretend to have Java 25", jre25.pack("bin-x86.tar.xz"))
        assertNotNull(jre25.pack("bin-arm64.tar.xz"))
        assertNotNull(jre25.pack("bin-arm.tar.xz"))
        assertNotNull(jre25.pack("bin-x86_64.tar.xz"))
    }

    /**
     * 下载模式靠这条判断“这个运行时在设备上装不装得上”。
     * 以前只看 Build.SUPPORTED_ABIS，x86 上会把没有包的 Java 25 当成可安装，
     * 用户要下到 404 才看到失败；现在清单里没包就算不支持。
     */
    @Test
    fun supportsAbiFollowsThePacksInTheManifest() {
        val entries = manifest()
        val jre25 = entries.first { it.name == "Internal-25" }
        assertTrue(RuntimeResolver.supportsAbi(jre25, "arm64-v8a"))
        assertTrue(RuntimeResolver.supportsAbi(jre25, "armeabi-v7a"))
        assertTrue(RuntimeResolver.supportsAbi(jre25, "x86_64"))
        assertFalse("x86 has no Java 25 pack", RuntimeResolver.supportsAbi(jre25, "x86"))
        assertFalse("an unknown architecture never has a pack", RuntimeResolver.supportsAbi(jre25, "mips"))

        val jre21 = entries.first { it.name == "Internal-21" }
        assertTrue(RuntimeResolver.supportsAbi(jre21, "x86"))
    }

    @Test
    fun arm64ResolvesToUniversalAndArm64Pack() {
        val resolution = RuntimeResolver.resolve(manifest(), "Internal-17", "arm64-v8a")
        assertTrue("expected Ready, got $resolution", resolution is RuntimeResolution.Ready)
        resolution as RuntimeResolution.Ready
        assertEquals("Internal-17", resolution.entry.name)
        assertEquals("universal.tar.xz", resolution.universal.fileName)
        assertEquals("bin-arm64.tar.xz", resolution.platform.fileName)
    }

    @Test
    fun x86Java25FailsVisiblyInsteadOfInstallingSomethingElse() {
        val resolution = RuntimeResolver.resolve(manifest(), "Internal-25", "x86")
        assertTrue(resolution is RuntimeResolution.Failure)
        resolution as RuntimeResolution.Failure
        assertEquals(RuntimeResolution.Reason.PACK_NOT_PUBLISHED, resolution.reason)
        assertEquals("Internal-25/bin-x86.tar.xz", resolution.detail)
    }

    @Test
    fun unknownArchitectureIsRejected() {
        val resolution = RuntimeResolver.resolve(manifest(), "Internal-17", "mips")
        assertTrue(resolution is RuntimeResolution.Failure)
        assertEquals(RuntimeResolution.Reason.ARCH_NOT_SUPPORTED, (resolution as RuntimeResolution.Failure).reason)
    }

    @Test
    fun unknownRuntimeIsRejected() {
        val resolution = RuntimeResolver.resolve(manifest(), "Internal-99", "arm64-v8a")
        assertTrue(resolution is RuntimeResolution.Failure)
        assertEquals(
            RuntimeResolution.Reason.RUNTIME_NOT_IN_MANIFEST,
            (resolution as RuntimeResolution.Failure).reason
        )
    }

    @Test
    fun abiNamesMapToPackFiles() {
        assertEquals("bin-arm64.tar.xz", RuntimeAbi.packFileName("arm64-v8a"))
        assertEquals("bin-arm.tar.xz", RuntimeAbi.packFileName("armeabi-v7a"))
        assertEquals("bin-x86.tar.xz", RuntimeAbi.packFileName("x86"))
        assertEquals("bin-x86_64.tar.xz", RuntimeAbi.packFileName("x86_64"))
        assertNull(RuntimeAbi.packFileName("riscv64"))
    }

    @Test
    fun matchingFilePassesTheDigestCheck() {
        val bytes = "sindbad fixture pack".toByteArray()
        val file = File.createTempFile("fixture-", ".tar.xz").apply { writeBytes(bytes) }
        try {
            val pack = RuntimePack(file.name, bytes.size.toLong(), sha256(bytes))
            assertTrue(RuntimeDigest.check(file, pack) is PackCheck.Ok)
        } finally {
            file.delete()
        }
    }

    @Test
    fun corruptedFileFailsTheDigestCheck() {
        val bytes = "sindbad fixture pack".toByteArray()
        val file = File.createTempFile("fixture-", ".tar.xz").apply { writeBytes(bytes) }
        try {
            val pack = RuntimePack(file.name, bytes.size.toLong(), sha256("something else".toByteArray()))
            val result = RuntimeDigest.check(file, pack)
            assertTrue("expected a digest mismatch, got $result", result is PackCheck.DigestMismatch)
        } finally {
            file.delete()
        }
    }

    @Test
    fun truncatedFileFailsOnSizeBeforeHashing() {
        val bytes = "sindbad fixture pack".toByteArray()
        val file = File.createTempFile("fixture-", ".tar.xz").apply { writeBytes(bytes.copyOf(4)) }
        try {
            val pack = RuntimePack(file.name, bytes.size.toLong(), sha256(bytes))
            val result = RuntimeDigest.check(file, pack)
            assertTrue("expected a size mismatch, got $result", result is PackCheck.SizeMismatch)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingFileFailsTheCheck() {
        val file = File.createTempFile("fixture-", ".tar.xz").apply { delete() }
        val pack = RuntimePack(file.name, 10L, "0".repeat(64))
        assertTrue(RuntimeDigest.check(file, pack) is PackCheck.SizeMismatch)
    }

    @Test
    fun installIsSkippedOnlyWhenTheInstalledVersionMatches() {
        assertTrue(RuntimeInstallPolicy.needsInstall(null, "17.0.21.1"))
        assertTrue(RuntimeInstallPolicy.needsInstall("17.0.21.0", "17.0.21.1"))
        assertTrue(!RuntimeInstallPolicy.needsInstall("17.0.21.1", "17.0.21.1"))
    }

    @Test
    fun malformedManifestIsRejected() {
        val bad = listOf(
            "file universal.tar.xz 10 ${"a".repeat(64)}",
            "runtime Internal-17",
            "runtime Internal-17 jre-17 17.0.21.1\nfile universal.tar.xz notanumber ${"a".repeat(64)}",
            "runtime Internal-17 jre-17 17.0.21.1\nfile universal.tar.xz 10 shortsha"
        )
        bad.forEach { text ->
            var threw = false
            try {
                RuntimeManifest.parse(text)
            } catch (e: IllegalArgumentException) {
                threw = true
            }
            assertTrue("expected a parse error for: $text", threw)
        }
    }
}
