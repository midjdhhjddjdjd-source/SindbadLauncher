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

import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "AccountSecretStorage"

/**
 * 账号库加密的开关和入口。
 *
 * 默认关闭：写路径先能读会写，迁移才有意义；打开之后每一行进出库都会经过 [AccountSecretCodec]。
 * 只有设备镜像上验证过（新建安装、老库迁移、账号列表、复制走数据库文件读不出来）才允许打开。
 */
internal object AccountSecretStorage {

    /** 是否启用加密存储；在设备镜像证明之前保持 false */
    @Volatile
    var enabled: Boolean = false

    @Volatile
    private var cached: AccountSecretCodec? = null

    /**
     * 测试接缝：由 debug 源集安装（AccountSecretFaultInjector），release 里永远是 null，
     * 所以发布包没有任何途径让某一行密封失败。返回 true 表示“这一行按失败处理”。
     */
    @Volatile
    var sealInterceptor: ((com.movtery.zalithlauncher.game.account.Account) -> Boolean)? = null

    /** 拿到编解码器；Keystore 不可用时返回 null，调用方按明文继续，不写读不回来的数据 */
    fun codec(): AccountSecretCodec? {
        if (!enabled) return null
        cached?.let { return it }
        return synchronized(this) {
            cached ?: runCatching {
                AccountSecretCodec(KeystoreSecretKeyProvider.secretBox())
            }.onFailure {
                Logger.error(TAG, "Account secret key is unavailable, keeping the database plaintext", it)
            }.getOrNull().also { cached = it }
        }
    }
}
