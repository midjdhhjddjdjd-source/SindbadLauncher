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

import com.movtery.zalithlauncher.game.account.Account

/**
 * 账号行里哪些字段算秘密，以及它们怎么进出数据库。
 *
 * 用户名、UUID 这些要保持可读（列表、排序、选择账号都不该依赖密钥），
 * 令牌和密码进库前封装，出库时解开；迁移期间老明文照样能读。
 */
internal class AccountSecretCodec(
    private val box: SecretBox
) {
    /** 进库前：把秘密字段封装起来 */
    fun sealForStorage(account: Account): Account = account.copy(
        accessToken = sealIfNeeded(account.accessToken),
        clientToken = sealIfNeeded(account.clientToken),
        refreshToken = sealIfNeeded(account.refreshToken),
        otherPassword = sealIfNeeded(account.otherPassword)
    )

    /** 出库后：把秘密字段还原成明文，老数据原样返回 */
    fun readFromStorage(account: Account): Account = account.copy(
        accessToken = box.openOrPlain(account.accessToken),
        clientToken = box.openOrPlain(account.clientToken),
        refreshToken = box.openOrPlain(account.refreshToken),
        otherPassword = box.openOrPlain(account.otherPassword)
    )

    /** 这一行是否还需要迁移（还有明文秘密字段） */
    fun needsMigration(account: Account): Boolean =
        listOf(account.accessToken, account.clientToken, account.refreshToken, account.otherPassword)
            .any { it.isNotEmpty() && !SecretBox.isSealed(it) }

    private fun sealIfNeeded(value: String): String =
        if (value.isEmpty() || SecretBox.isSealed(value)) value else box.seal(value)
}
