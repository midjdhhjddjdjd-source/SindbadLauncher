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

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 账号数据库里敏感字段的封装格式。
 *
 * 现在的账号库把访问令牌和客户端令牌按明文存进 SQLite。这里定的是一个带版本的信封：
 * `v1:<base64 iv>:<base64 ciphertext>`，AES-GCM，认证标签跟在密文后面。
 *
 * 加解密的核心不碰 Android API，密钥由调用方提供，所以可以在 JVM 单元测试里验证；
 * Android Keystore 那一层在 [KeystoreSecretKeyProvider] 里。
 */
internal class SecretBox(
    private val keyProvider: () -> SecretKey,
    private val random: SecureRandom = SecureRandom()
) {
    companion object {
        const val PREFIX = "v1:"
        private const val TAG_BITS = 128
        private const val IV_BYTES = 12

        /** 是不是已经封装过的值；明文（老数据）返回 false */
        fun isSealed(value: String?): Boolean = value != null && value.startsWith(PREFIX)
    }

    fun seal(plaintext: String): String {
        val key = keyProvider()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // AndroidKeyStore 的 GCM 钥匙默认 setRandomizedEncryptionRequired(true)，它拒绝
        // 调用方提供的 IV（InvalidAlgorithmParameterException: Caller-provided IV not
        // permitted）。所以先让 cipher 自己生成 IV 再读回来；少数 provider 反过来只接受
        // 调用方给的 IV，那就自己生成一个。两条都不通时把两个原因一起抛出来，
        // 不然只会看到“封不上”而不知道为什么。
        fun ownIv(): ByteArray = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val iv = try {
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.iv
        } catch (noIv: java.security.InvalidKeyException) {
            val own = ownIv()
            try {
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, own))
                own
            } catch (withIv: java.security.InvalidAlgorithmParameterException) {
                throw IllegalStateException(
                    "Neither IV route worked for a ${key.algorithm} key: " +
                        "generated_iv='${noIv.message}' caller_iv='${withIv.message}'",
                    noIv
                )
            }
        } catch (e: java.security.InvalidAlgorithmParameterException) {
            val own = ownIv()
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, own))
            own
        }
        val sealed = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return PREFIX + encode(iv) + ":" + encode(sealed)
    }

    /**
     * 解开一个封装值。
     * @throws IllegalArgumentException 格式不对
     * @throws javax.crypto.AEADBadTagException 密钥不对或者内容被改过
     */
    fun open(sealed: String): String {
        require(sealed.startsWith(PREFIX)) { "Not a sealed value" }
        val parts = sealed.removePrefix(PREFIX).split(":")
        require(parts.size == 2) { "Sealed value is malformed" }
        val iv = decode(parts[0])
        val payload = decode(parts[1])
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(payload), Charsets.UTF_8)
    }

    /**
     * 读取可能还是明文的旧值：已经封装的解开，明文原样返回。
     * 迁移期间两条路都要能读。
     */
    fun openOrPlain(value: String): String = if (isSealed(value)) open(value) else value

    //minSdk 26：java.util.Base64 可用，核心因此不依赖 Android，能在 JVM 单元测试里跑
    private fun encode(bytes: ByteArray): String =
        java.util.Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String): ByteArray =
        java.util.Base64.getDecoder().decode(text)
}
