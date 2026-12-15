package com.movtery.zalithlauncher.game.download.engine

/**
 * 下载来源的传输要求。
 *
 * 有可信哈希（版本 JSON 里的 sha1）时，内容本身就能校验，明文来源不会改变“文件对不对”的结论，
 * 只是把内容暴露在链路上；没有可信哈希时，明文来源等于没有任何东西可以证明拿到的是原文件，
 * 这时候只接受 https。
 *
 * 这条规则只判断“能不能用这个来源”，不判断文件本身是否完整：完整性仍然由哈希校验和
 * 压缩包结构检查负责，两者不能互相替代。
 */
object DownloadTransportPolicy {

    /** 没有可信哈希时，这个来源是否仍然可以接受 */
    fun isAcceptable(url: String, hasTrustedSha1: Boolean): Boolean {
        if (hasTrustedSha1) return true
        return isHttps(url)
    }

    /**
     * 每一跳都要过同一套规则：起始地址是 https，不代表跳转后的地址还是 https。
     * 没有可信哈希时，任何一跳掉回明文就拒绝这次下载。
     */
    fun isRedirectAcceptable(from: String, to: String, hasTrustedSha1: Boolean): Boolean {
        if (hasTrustedSha1) return true
        return isHttps(from) && isHttps(to)
    }

    /** 只认 https；大小写不敏感，允许前后空白 */
    fun isHttps(url: String): Boolean = url.trim().startsWith("https://", ignoreCase = true)

    /** 需要拒绝时给出可以写进日志的原因 */
    fun refusalReason(url: String): String =
        "refusing a cleartext source without a trusted hash: $url"
}
