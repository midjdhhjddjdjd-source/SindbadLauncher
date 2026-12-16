package com.movtery.zalithlauncher.game.download.engine

/**
 * 下载来源的传输要求：只接受 https，起始地址和每一跳都算。
 *
 * 为什么不给「有哈希就放行明文」开口子：哈希只说明字节对不对，说明不了这一趟传输有没有被看见、
 * 被改写后再回放；而且哈希要等整个文件下完才能核对，中途的明文响应已经进了我们的解析器。
 * 所以这里不看哈希，只看协议。
 *
 * 这条规则只判断「能不能用这个来源」，不判断文件本身是否正确：完整性仍然由哈希校验和
 * 压缩包结构检查负责，两者不能互相替代。
 */
object DownloadTransportPolicy {

    /** 这个来源是否可以接受 */
    fun isAcceptable(url: String): Boolean = isHttps(url) || isLoopback(url)

    /**
     * 回环地址上的明文不经过任何网络，攻击者碰不到，所以照常允许：
     * 本地测试服务器、以及跑在本机上的服务都用它。这不是按哈希开口子，是按「有没有离开设备」判断。
     */
    fun isLoopback(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true)) return false
        val authority = trimmed.substringAfter("://").substringBefore('/')
        val host = when {
            authority.startsWith("[") -> authority.substringBefore(']') + "]"
            else -> authority.substringBefore(':')
        }.lowercase()
        return host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
    }

    /** 只认 https；大小写不敏感，允许前后空白 */
    fun isHttps(url: String): Boolean = url.trim().startsWith("https://", ignoreCase = true)

    /**
     * 每一跳都要过同一套规则：起始地址是 https，不代表跳转后的地址还是 https。
     */
    fun isRedirectAcceptable(from: String, to: String): Boolean =
        (isHttps(from) || isLoopback(from)) && (isHttps(to) || isLoopback(to))

    /** 需要拒绝时给出可以写进日志的原因 */
    fun refusalReason(url: String): String =
        "refusing a cleartext download source: $url"
}
