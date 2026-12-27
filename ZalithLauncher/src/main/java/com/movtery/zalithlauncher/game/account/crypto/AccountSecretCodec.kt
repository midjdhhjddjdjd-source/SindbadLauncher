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

/** 一行出库的结果 */
internal sealed class AccountSecretRead {
    /** 读出来了；[sealed] 表示这一行在库里是封装的，区别于老的明文行 */
    data class Ok(val account: Account, val sealed: Boolean) : AccountSecretRead()

    /**
     * 有封装字段解不开（钥匙不对、钥匙不在、内容被改过）。
     * [account] 的秘密字段已经清空：密文留在库里等有钥匙的版本再读，
     * 但绝不能让调用方把 `v1:...` 当成令牌用。
     */
    data class Unreadable(val account: Account, val fields: List<String>) : AccountSecretRead()
}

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
        otherPassword = account.otherPassword?.let { sealIfNeeded(it) }
    )

    /** 出库后：把秘密字段还原成明文，老数据原样返回 */
    fun readFromStorage(account: Account): Account = account.copy(
        accessToken = box.openOrPlain(account.accessToken),
        clientToken = box.openOrPlain(account.clientToken),
        refreshToken = box.openOrPlain(account.refreshToken),
        otherPassword = account.otherPassword?.let { box.openOrPlain(it) }
    )

    /**
     * 出库的安全版本：解不开的行不抛异常，而是把秘密字段清空并说明是哪几个字段。
     * 这是回滚版本和“钥匙没了”两种情况下唯一允许的读法。
     */
    fun read(account: Account): AccountSecretRead {
        var out = account
        val failed = ArrayList<String>()
        fun openField(name: String, value: String?, apply: (String) -> Unit) {
            if (value == null || !SecretBox.isSealed(value)) return
            runCatching { box.open(value) }
                .onSuccess(apply)
                .onFailure { failed.add(name) }
        }
        openField("accessToken", account.accessToken) { out = out.copy(accessToken = it) }
        openField("clientToken", account.clientToken) { out = out.copy(clientToken = it) }
        openField("refreshToken", account.refreshToken) { out = out.copy(refreshToken = it) }
        openField("otherPassword", account.otherPassword) { out = out.copy(otherPassword = it) }
        if (failed.isNotEmpty()) {
            return AccountSecretRead.Unreadable(blankSecrets(out), failed)
        }
        return AccountSecretRead.Ok(out, sealed = anySealed(account))
    }

    /** 这一行是否还需要迁移（还有明文秘密字段） */
    fun needsMigration(account: Account): Boolean {
        val secrets = listOf(account.accessToken, account.clientToken, account.refreshToken)
        if (secrets.any { it.isNotEmpty() && !SecretBox.isSealed(it) }) return true
        //otherPassword 可以为 null（不保存密码的账号），null 不算需要迁移
        val password = account.otherPassword ?: return false
        return password.isNotEmpty() && !SecretBox.isSealed(password)
    }

    private fun sealIfNeeded(value: String): String =
        if (value.isEmpty() || SecretBox.isSealed(value)) value else box.seal(value)

    companion object {
        /** 这一行里有没有封装过的字段 */
        fun anySealed(account: Account): Boolean =
            SecretBox.isSealed(account.accessToken) ||
                SecretBox.isSealed(account.clientToken) ||
                SecretBox.isSealed(account.refreshToken) ||
                SecretBox.isSealed(account.otherPassword)

        /** 秘密字段清空，密文留在库里 */
        fun blankSecrets(account: Account): Account = account.copy(
            accessToken = "",
            clientToken = "",
            refreshToken = "",
            otherPassword = null
        )
    }
}
