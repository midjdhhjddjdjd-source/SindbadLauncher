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

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 账号密钥放在 Android Keystore 里，不从应用数据目录读，也不进备份。
 *
 * 说明清楚它挡住什么、挡不住什么：
 * - 挡住：把 launcher_data.db 拷走（备份、root 之后的文件读取、崩溃转储）之后直接读到令牌。
 * - 挡不住：设备已经被完全控制，并且能在应用身份下调用 Keystore 的情况。
 */
internal object KeystoreSecretKeyProvider {
    private const val KEYSTORE = "AndroidKeyStore"

    /** 密钥别名；镜像测试要能删掉它来证明“没有钥匙就读不出来” */
    const val ALIAS = "sindbad_account_secrets_v1"

    /**
     * 设备上现有的密钥；没有就返回 null。
     * 读路径只认已经存在的钥匙，绝不因为读一次就在设备上造一把新钥匙。
     */
    fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    fun key(): SecretKey = existingKey() ?: generate()

    private fun generate(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun secretBox(): SecretBox = SecretBox(keyProvider = { key() })
}
