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
    fun aMissingSchemeIsNotTreatedAsHttps() {
        assertFalse(DownloadTransportPolicy.isHttps("example.invalid/a.jar"))
        assertFalse(DownloadTransportPolicy.isAcceptable("example.invalid/a.jar", hasTrustedSha1 = false))
    }
}
