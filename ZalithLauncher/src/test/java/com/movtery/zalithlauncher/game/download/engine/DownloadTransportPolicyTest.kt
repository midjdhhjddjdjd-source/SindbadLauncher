package com.movtery.zalithlauncher.game.download.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 传输策略只做一件事：没有可信哈希时不接受明文来源。
 * 这里只用普通字符串夹具，不联网、不涉及任何真实下载。
 */
class DownloadTransportPolicyTest {

    @Test
    fun aTrustedHashMakesACleartextSourceAcceptable() {
        assertTrue(DownloadTransportPolicy.isAcceptable("http://example.invalid/a.jar", hasTrustedSha1 = true))
    }

    @Test
    fun withoutATrustedHashOnlyHttpsIsAccepted() {
        assertFalse(DownloadTransportPolicy.isAcceptable("http://example.invalid/a.jar", hasTrustedSha1 = false))
        assertTrue(DownloadTransportPolicy.isAcceptable("https://example.invalid/a.jar", hasTrustedSha1 = false))
    }

    @Test
    fun schemeMatchingIsCaseInsensitiveAndToleratesWhitespace() {
        assertTrue(DownloadTransportPolicy.isHttps("  HTTPS://example.invalid/x  "))
        assertFalse(DownloadTransportPolicy.isHttps("HTTP://example.invalid/x"))
    }

    @Test
    fun anUnhashedOptiFineStyleInstallerOverTlsStillWorks() {
        // OptiFine 和 Forge 安装包本来就没有可信哈希，https 下必须照常放行
        assertTrue(DownloadTransportPolicy.isAcceptable("https://optifine.invalid/1.21/preview.jar", hasTrustedSha1 = false))
    }

    @Test
    fun aRedirectDowngradeIsRefusedWithoutATrustedHash() {
        // 起始 https、跳回明文：没有可信哈希时必须拒绝
        assertFalse(DownloadTransportPolicy.isRedirectAcceptable("https://a.invalid/x", "http://b.invalid/x", hasTrustedSha1 = false))
        // 明文起始、跳去 https 也不行：第一跳本身就不该发出去
        assertFalse(DownloadTransportPolicy.isRedirectAcceptable("http://a.invalid/x", "https://b.invalid/x", hasTrustedSha1 = false))
        assertTrue(DownloadTransportPolicy.isRedirectAcceptable("https://a.invalid/x", "https://b.invalid/x", hasTrustedSha1 = false))
        // 有可信哈希时跳转不受这条规则限制，完整性仍由哈希把关
        assertTrue(DownloadTransportPolicy.isRedirectAcceptable("https://a.invalid/x", "http://b.invalid/x", hasTrustedSha1 = true))
    }

    @Test
    fun aMissingSchemeIsNotTreatedAsHttps() {
        assertFalse(DownloadTransportPolicy.isHttps("example.invalid/a.jar"))
        assertFalse(DownloadTransportPolicy.isAcceptable("example.invalid/a.jar", hasTrustedSha1 = false))
    }
}
