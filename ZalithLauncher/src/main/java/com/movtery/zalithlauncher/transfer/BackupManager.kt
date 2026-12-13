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
import android.net.Uri
import com.movtery.zalithlauncher.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 备份的读写入口：把设置、账号、皮肤、披风打成一个 zip 写到用户选的文件，
 * 或者从用户选的文件恢复回来。
 */
object BackupManager {

    /**
     * 导出到 [uri]
     * @return 写进包里的清单
     */
    suspend fun exportTo(context: Context, uri: Uri): BackupManifest = withContext(Dispatchers.IO) {
        val settings = SettingsTransfer.snapshot()
        val accounts = AccountTransfer.snapshot(context)

        //先写到缓存文件，写完再整体复制到目标，避免目标只写了一半
        val cache = File(context.cacheDir, "zalith-backup-${System.currentTimeMillis()}.zip")
        val manifest = try {
            cache.outputStream().use { out ->
                ArchiveBuilder(out).use { archive ->
                    archive.addText(
                        BackupFormat.SETTINGS_ENTRY,
                        BackupFormat.json.encodeToString(SettingsSnapshot.serializer(), settings)
                    )
                    archive.addText(
                        BackupFormat.ACCOUNTS_ENTRY,
                        BackupFormat.json.encodeToString(AccountsSnapshot.serializer(), accounts)
                    )
                    //图片一张一张写进去，峰值内存只有一张图
                    val (skins, capes) = AccountTransfer.addImagesTo(context, archive)
                    //清单最后写，因为这时才知道写了几张图
                    val manifest = BackupManifest(
                        appVersion = BuildConfig.VERSION_NAME,
                        createdAt = System.currentTimeMillis(),
                        settings = settings.values.size,
                        accounts = accounts.accounts.size,
                        authServers = accounts.authServers.size,
                        skins = skins,
                        capes = capes
                    )
                    archive.addText(
                        BackupFormat.MANIFEST_ENTRY,
                        BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest)
                    )
                    manifest
                }
            }.let { manifest ->
                val output = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Could not open the selected file")
                output.use { out ->
                    cache.inputStream().use { input -> input.copyTo(out) }
                }
                manifest
            }
        } finally {
            cache.delete()
        }

        manifest
    }

    /**
     * 从 [uri] 恢复
     * @throws NotABackupException 选中的文件不是备份包
     * @throws UnsupportedBackupException 备份来自更新的应用版本
     */
    suspend fun importFrom(context: Context, uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val cache = File.createTempFile("zalith-import-", ".zip", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Could not open the selected file")
            input.use { source ->
                cache.outputStream().use { target -> source.copyTo(target) }
            }

            val entries = readArchive(cache)
            val manifestText = entries.textEntry(BackupFormat.MANIFEST_ENTRY)
                ?: throw NotABackupException("missing ${BackupFormat.MANIFEST_ENTRY}")
            val manifest = BackupFormat.json.decodeFromString(BackupManifest.serializer(), manifestText)
            manifest.checkSupported()

            val settings = entries.textEntry(BackupFormat.SETTINGS_ENTRY)?.let { text ->
                BackupFormat.json.decodeFromString(SettingsSnapshot.serializer(), text)
            } ?: SettingsSnapshot()

            val accounts = entries.textEntry(BackupFormat.ACCOUNTS_ENTRY)?.let { text ->
                BackupFormat.json.decodeFromString(AccountsSnapshot.serializer(), text)
            } ?: AccountsSnapshot()

            //只写回备份里真实存在的账号的图片
            val accountIds = accounts.accounts.map { it.uniqueUUID }.toSet()
            val skins = entries.imageEntries(BackupFormat.SKIN_DIR, accountIds)
            val capes = entries.imageEntries(BackupFormat.CAPE_DIR, accountIds)

            val settingsResult = SettingsTransfer.apply(settings)
            val accountsResult = AccountTransfer.apply(context, accounts, skins, capes)

            ImportResult(
                manifest = manifest,
                settings = settingsResult,
                accounts = accountsResult
            )
        } finally {
            cache.delete()
        }
    }
}

data class ImportResult(
    val manifest: BackupManifest,
    val settings: SettingsApplyResult,
    val accounts: AccountsApplyResult
)
