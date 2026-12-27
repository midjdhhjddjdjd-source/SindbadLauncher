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
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.account.crypto

import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AccountSecretStorage"

/**
 * 账号库加密的开关和入口。
 *
 * 读和写是两条路：
 * - 写：[writeCodec] 只在开关打开时给编解码器，关着就按明文写，和没加密的版本一样。
 * - 读：[readCodec] 不看开关，只看设备上有没有那把钥匙。所以开关关掉的回滚版本
 *   （用户把旧 APK 装回来）仍然能读已经封好的行，不会把 `v1:...` 当成令牌交出去。
 *
 * 读不出来的时候不能崩、也不能把密文当令牌：[AccountSecretRead.Unreadable] 会把秘密字段
 * 清空，并在 [report] 里记下这一行，账号界面据此告诉用户“要重新登录”。
 */
internal object AccountSecretStorage {

    /** 库里一行秘密字段的状态；账号界面靠它把问题说出来 */
    enum class RowState { SEALED, PLAINTEXT, UNREADABLE }

    /** 是否启用加密写入。默认值来自构建参数，设备镜像上验证过才允许打开 */
    @Volatile
    var enabled: Boolean = BuildConfig.ACCOUNT_CRYPTO_DEFAULT

    /**
     * 测试接缝：由 debug 源集安装（AccountSecretFaultInjector），release 里永远是 null，
     * 所以发布包没有任何途径让某一行密封失败。返回 true 表示“这一行按失败处理”。
     */
    @Volatile
    var sealInterceptor: ((Account) -> Boolean)? = null

    @Volatile
    private var writeCodecCache: AccountSecretCodec? = null

    @Volatile
    private var readCodecCache: AccountSecretCodec? = null

    private val _report = MutableStateFlow<Map<String, RowState>>(emptyMap())
    val report: StateFlow<Map<String, RowState>> = _report.asStateFlow()

    /** 设备上根本没有钥匙：封好的行一行都读不出来 */
    @Volatile
    var keyUnavailable: Boolean = false
        private set

    /** 写路径：开关关掉就没有编解码器，按明文写 */
    fun writeCodec(): AccountSecretCodec? {
        if (!enabled) return null
        writeCodecCache?.let { return it }
        return synchronized(this) {
            writeCodecCache ?: runCatching {
                AccountSecretCodec(KeystoreSecretKeyProvider.secretBox())
            }.onFailure {
                Logger.error(TAG, "Account secret key is unavailable, keeping the database plaintext", it)
            }.getOrNull().also { writeCodecCache = it }
        }
    }

    /**
     * 读路径：不看开关。钥匙不在就返回 null，调用方必须把封好的行当成读不出来，
     * 而不是把密文原样交出去。
     */
    fun readCodec(): AccountSecretCodec? {
        readCodecCache?.let { return it }
        return synchronized(this) {
            readCodecCache ?: runCatching {
                val key = KeystoreSecretKeyProvider.existingKey()
                    ?: throw IllegalStateException("No account secret key on this device")
                AccountSecretCodec(SecretBox(keyProvider = { key }))
            }.onFailure {
                Logger.warning(TAG, "No account secret key on this device; sealed rows cannot be read")
            }.getOrNull().also { readCodecCache = it }
        }
    }

    fun record(states: Map<String, RowState>, keyMissing: Boolean) {
        keyUnavailable = keyMissing
        _report.value = states
    }

    fun isUnreadable(uniqueUUID: String): Boolean =
        _report.value[uniqueUUID] == RowState.UNREADABLE

    /** 钥匙没了（清数据、换机、被删）：缓存里的句柄一起作废 */
    fun invalidate() {
        synchronized(this) {
            readCodecCache = null
            writeCodecCache = null
        }
    }
}
