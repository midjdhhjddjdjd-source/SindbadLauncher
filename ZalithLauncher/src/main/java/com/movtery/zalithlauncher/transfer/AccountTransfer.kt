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

import android.content.Context
import com.movtery.zalithlauncher.database.AppDatabase
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.setting.MiscSettings
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "AccountTransfer"

/**
 * 账号、认证服务器、皮肤和披风的导出与恢复
 */
object AccountTransfer {

    /**
     * @return 数据库里的账号、认证服务器，以及当前选中的账号
     */
    suspend fun snapshot(context: Context): AccountsSnapshot = withContext(Dispatchers.IO) {
        val database = AppDatabase.getInstance(context)
        AccountsSnapshot(
            accounts = database.accountDao().getAllAccounts().map { it.toSnapshot() },
            authServers = database.authServerDao().getAllServers().map { it.toSnapshot() },
            currentAccount = MiscSettings.currentAccount.getValue().takeIf { it.isNotBlank() }
        )
    }

    /**
     * 读出账号的皮肤和披风原图
     * @return 账号 UUID -> PNG 字节
     */
    suspend fun readImages(context: Context, skin: Boolean): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val accounts = AppDatabase.getInstance(context).accountDao().getAllAccounts()
        buildMap {
            accounts.forEach { account ->
                val file = if (skin) account.getSkinFile() else account.getCapeFile()
                if (file.isFile) {
                    runCatching { file.readBytes() }
                        .onSuccess { put(account.uniqueUUID, it) }
                        .onFailure { Logger.error(TAG, "Could not read ${file.name}", it) }
                }
            }
        }
    }

    /**
     * 写回账号、认证服务器和图片。
     *
     * 已存在的账号（UUID 相同）会被备份里的内容覆盖，其余账号保持不变，不会删除任何东西。
     */
    suspend fun apply(
        context: Context,
        snapshot: AccountsSnapshot,
        skins: Map<String, ByteArray>,
        capes: Map<String, ByteArray>
    ): AccountsApplyResult = withContext(Dispatchers.IO) {
        val database = AppDatabase.getInstance(context)
        val existing = database.accountDao().getAllAccounts().map { it.uniqueUUID }.toSet()

        var added = 0
        var updated = 0
        snapshot.accounts.forEach { snapshotAccount ->
            val account = snapshotAccount.toAccount()
            if (account.uniqueUUID in existing) updated++ else added++
            database.accountDao().saveAccount(account)
        }

        var servers = 0
        snapshot.authServers.forEach { server ->
            database.authServerDao().saveServer(server.toAuthServer())
            servers++
        }

        val skinsWritten = writeImages(PathManager.DIR_ACCOUNT_SKIN, skins)
        val capesWritten = writeImages(PathManager.DIR_ACCOUNT_CAPE, capes)

        snapshot.currentAccount?.takeIf { it.isNotBlank() }?.let { uuid ->
            if (database.accountDao().getAccount(uuid) != null) {
                MiscSettings.currentAccount.save(uuid)
            }
        }

        if (snapshot.accounts.isNotEmpty() || snapshot.authServers.isNotEmpty()) {
            AccountsManager.reloadAccounts()
            AccountsManager.reloadAuthServers()
            AccountsManager.refreshWardrobe()
        }

        AccountsApplyResult(
            added = added,
            updated = updated,
            authServers = servers,
            skins = skinsWritten,
            capes = capesWritten
        )
    }

    private fun writeImages(dir: File, images: Map<String, ByteArray>): Int {
        if (images.isEmpty()) return 0
        if (!dir.isDirectory && !dir.mkdirs()) {
            Logger.error(TAG, "Could not create ${dir.absolutePath}", null)
            return 0
        }
        var written = 0
        images.forEach { (uuid, bytes) ->
            val target = File(dir, "$uuid.png")
            val temp = File(dir, "$uuid.tmp")
            runCatching {
                temp.writeBytes(bytes)
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) throw IllegalStateException("rename failed")
                written++
            }.onFailure {
                temp.delete()
                Logger.error(TAG, "Could not write ${target.name}", it)
            }
        }
        return written
    }
}

data class AccountsApplyResult(
    val added: Int,
    val updated: Int,
    val authServers: Int,
    val skins: Int,
    val capes: Int
)
