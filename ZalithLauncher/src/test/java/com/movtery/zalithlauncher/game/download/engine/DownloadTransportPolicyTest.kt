package com.movtery.zalithlauncher.game.download.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 传输策略只做一件事：只接受 https，起始地址和每一跳都算。
 * 这里只用普通字符串夹具，不联网、不涉及任何真实下载。
 */
class DownloadTransportPolicyTest {

    @Test
    fun httpsIsAcceptedAndCleartextIsNot() {
        assertTrue(DownloadTransportPolicy.isAcceptable("https://example.invalid/a.jar"))
        assertFalse(DownloadTransportPolicy.isAcceptable("http://example.invalid/a.jar"))
    }

    @Test
    fun aHashDoesNotExemptCleartext() {
        // 策略不看哈希：这条规则没有带哈希的入口，留个测试说明这是有意为之
        assertFalse(DownloadTransportPolicy.isAcceptable("http://example.invalid/a.jar"))
        assertTrue(DownloadTransportPolicy.refusalReason("http://example.invalid/a.jar").contains("cleartext"))
    }

    @Test
    fun schemeMatchingIsCaseInsensitiveAndToleratesWhitespace() {
        assertTrue(DownloadTransportPolicy.isHttps("  HTTPS://example.invalid/x  "))
        assertFalse(DownloadTransportPolicy.isHttps("HTTP://example.invalid/x"))
    }

    @Test
    fun anUnhashedOptiFineStyleInstallerOverTlsStillWorks() {
        // OptiFine 和 Forge 安装包本来就没有可信哈希，https 下必须照常放行
        assertTrue(DownloadTransportPolicy.isAcceptable("https://optifine.invalid/1.21/preview.jar"))
    }

    @Test
    fun aRedirectDowngradeIsRefused() {
        assertFalse(DownloadTransportPolicy.isRedirectAcceptable("https://a.invalid/x", "http://b.invalid/x"))
        assertFalse(DownloadTransportPolicy.isRedirectAcceptable("http://a.invalid/x", "https://b.invalid/x"))
        assertTrue(DownloadTransportPolicy.isRedirectAcceptable("https://a.invalid/x", "https://b.invalid/x"))
    }

    @Test
    fun loopbackCleartextIsAllowedBecauseItNeverLeavesTheDevice() {
        assertTrue(DownloadTransportPolicy.isAcceptable("http://127.0.0.1:8080/file.jar"))
        assertTrue(DownloadTransportPolicy.isAcceptable("http://localhost:9/x"))
        assertTrue(DownloadTransportPolicy.isAcceptable("http://[::1]:8080/x"))
        // 非回环的明文照旧拒绝
        assertFalse(DownloadTransportPolicy.isAcceptable("http://192.168.1.5/x"))
        assertFalse(DownloadTransportPolicy.isAcceptable("http://127.0.0.1.evil.invalid/x"))
    }

    @Test
    fun aMissingSchemeIsNotTreatedAsHttps() {
        assertFalse(DownloadTransportPolicy.isHttps("example.invalid/a.jar"))
        assertFalse(DownloadTransportPolicy.isAcceptable("example.invalid/a.jar"))
    }
}
