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

package com.movtery.zalithlauncher.transfer

import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.auth_server.data.AuthServer
import com.movtery.zalithlauncher.game.account.wardrobe.SkinModelType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * 备份文件的格式定义。
 *
 * 备份是一个普通的 zip 包：
 * ```
 * zalith-backup.json   清单（格式版本、应用版本、各项数量）
 * settings.json        设置项，键名 -> 带类型的 JSON 值
 * accounts.json        账号、认证服务器、当前账号
 * skins/<uuid>.png     账号皮肤原图
 * capes/<uuid>.png     账号披风原图
 * ```
 * 皮肤和披风以原始字节存放，不再转成 base64，所以包体不会膨胀三分之一。
 */
object BackupFormat {
    /** 当前写出的格式版本，导入时拒绝比它更新的包 */
    const val FORMAT_VERSION = 1

    const val MANIFEST_ENTRY = "zalith-backup.json"
    const val SETTINGS_ENTRY = "settings.json"
    const val ACCOUNTS_ENTRY = "accounts.json"
    const val SKIN_DIR = "skins/"
    const val CAPE_DIR = "capes/"

    /** 单个条目的上限，防止异常文件把内存吃光 */
    const val MAX_ENTRY_BYTES = 16L * 1024 * 1024

    /** 整个包解压后的上限 */
    const val MAX_TOTAL_BYTES = 128L * 1024 * 1024

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
}

/**
 * 备份的格式版本比本应用支持的更新
 */
class UnsupportedBackupException(val format: Int) : Exception("Unsupported backup format: $format")

/**
 * 选中的文件不是本应用的备份包
 */
class NotABackupException(message: String) : Exception(message)

@Serializable
data class BackupManifest(
    val format: Int = BackupFormat.FORMAT_VERSION,
    val appVersion: String = "",
    val createdAt: Long = 0L,
    val settings: Int = 0,
    val accounts: Int = 0,
    val authServers: Int = 0,
    val skins: Int = 0,
    val capes: Int = 0
) {
    /**
     * @throws UnsupportedBackupException 备份来自更新的应用版本
     * @throws NotABackupException 格式版本不合法
     */
    fun checkSupported() {
        if (format > BackupFormat.FORMAT_VERSION) throw UnsupportedBackupException(format)
        if (format < 1) throw NotABackupException("bad format version: $format")
    }
}

/**
 * 设置项快照，值保留原本的类型（布尔、整数、浮点、字符串、字符串列表、枚举名、坐标）
 */
@Serializable
data class SettingsSnapshot(
    val values: Map<String, JsonElement> = emptyMap()
)

@Serializable
data class AccountSnapshot(
    val uniqueUUID: String,
    val username: String,
    val accessToken: String = "0",
    val expiresAt: Long = 0L,
    val clientToken: String = "0",
    val profileId: String = "",
    val refreshToken: String = "0",
    val xUid: String? = null,
    val otherBaseUrl: String? = null,
    val otherAccount: String? = null,
    /**
     * authlib-injector 账号存的密码。
     *
     * 少了它，备份再恢复回来的账号就登不上了：设置页里那个密码框会变空。
     */
    val otherPassword: String? = null,
    val accountType: String? = null,
    val skinModelType: String = SkinModelType.NONE.name
)

@Serializable
data class AuthServerSnapshot(
    val baseUrl: String,
    val serverName: String,
    val register: String? = null
)

@Serializable
data class AccountsSnapshot(
    val accounts: List<AccountSnapshot> = emptyList(),
    val authServers: List<AuthServerSnapshot> = emptyList(),
    val currentAccount: String? = null
)

fun Account.toSnapshot(): AccountSnapshot = AccountSnapshot(
    uniqueUUID = uniqueUUID,
    username = username,
    accessToken = accessToken,
    expiresAt = expiresAt,
    clientToken = clientToken,
    profileId = profileId,
    refreshToken = refreshToken,
    xUid = xUid,
    otherBaseUrl = otherBaseUrl,
    otherAccount = otherAccount,
    otherPassword = otherPassword,
    accountType = accountType,
    skinModelType = skinModelType.name
)

fun AccountSnapshot.toAccount(): Account = Account(
    uniqueUUID = uniqueUUID,
    accessToken = accessToken,
    expiresAt = expiresAt,
    clientToken = clientToken,
    username = username,
    profileId = profileId,
    refreshToken = refreshToken,
    xUid = xUid,
    otherBaseUrl = otherBaseUrl,
    otherAccount = otherAccount,
    otherPassword = otherPassword,
    accountType = accountType,
    skinModelType = SkinModelType.values().firstOrNull { it.name == skinModelType } ?: SkinModelType.NONE
)

fun AuthServer.toSnapshot(): AuthServerSnapshot = AuthServerSnapshot(
    baseUrl = baseUrl,
    serverName = serverName,
    register = register
)

fun AuthServerSnapshot.toAuthServer(): AuthServer = AuthServer(
    baseUrl = baseUrl,
    serverName = serverName,
    register = register
)
