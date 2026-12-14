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

package com.movtery.zalithlauncher.game.account

import android.os.Parcelable
import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.movtery.zalithlauncher.game.account.wardrobe.CapeFileDownloader
import com.movtery.zalithlauncher.game.account.wardrobe.SkinFileDownloader
import com.movtery.zalithlauncher.game.account.wardrobe.SkinModelType
import com.movtery.zalithlauncher.game.account.wardrobe.getLocalUUIDWithSkinModel
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.utils.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import org.apache.commons.io.FileUtils
import java.io.File
import java.io.IOException
import java.util.UUID

private const val TAG = "Account"

@Keep
@Parcelize
@Entity(tableName = "accounts")
data class Account(
    /**
     * 唯一 UUID，标识该账号
     */
    @PrimaryKey
    val uniqueUUID: String = UUID.randomUUID().toString().lowercase(),
    var accessToken: String = "0",
    var expiresAt: Long = 0L,
    var clientToken: String = "0",
    var username: String = "Steve",
    var profileId: String = getLocalUUIDWithSkinModel(username, SkinModelType.NONE),
    var refreshToken: String = "0",
    var xUid: String? = null,
    var otherBaseUrl: String? = null,
    var otherAccount: String? = null,
    /**
     * 外置登录（authlib-injector）账号的密码。
     *
     * 只在内存里活：写库前会被抹掉（见 AccountsManager.suspendSaveAccount），
     * 载入时也会被清空，空值就是“启动前得再问一次密码”的状态。
     *
     * 数据库里那一列是历史遗留，永远是空的，没有任何地方从库里读它。
     * 想删掉它得做 Room 2→3 的表重建迁移，见 docs/known-work.md。
     */
    var otherPassword: String? = null,
    var accountType: String? = null,
    var skinModelType: SkinModelType = SkinModelType.NONE
): Parcelable {
    val hasSkinFile: Boolean
        get() = getSkinFile().exists()

    fun getSkinFile() = File(PathManager.DIR_ACCOUNT_SKIN, "$uniqueUUID.png")

    fun getCapeFile() = File(PathManager.DIR_ACCOUNT_CAPE, "$uniqueUUID.png")

    private fun getTempSkinFile() = File(PathManager.DIR_CACHE, "account_skin_${uniqueUUID}.tmp.png")
    private fun getTempCapeFile() = File(PathManager.DIR_CACHE, "account_cape_${uniqueUUID}.tmp.png")

    /**
     * 下载并更新账号的皮肤文件
     */
    suspend fun downloadYggdrasil(refresh: Boolean = true) = withContext(Dispatchers.IO) {
        val baseUrl = when {
            isMicrosoftAccount() -> "https://sessionserver.mojang.com"
            isAuthServerAccount() -> otherBaseUrl!!.removeSuffix("/") + "/sessionserver/"
            else -> null
        }
        baseUrl?.let { url ->
            val skinJob = async { updateSkin(url) }
            val capeJob = async { updateCape(url) }
            joinAll(skinJob, capeJob)
            if (refresh) AccountsManager.refreshWardrobe()
        }
    }

    private suspend fun updateSkin(url: String) {
        val targetFile = getSkinFile()
        val tempFile = getTempSkinFile()

        runCatching {
            FileUtils.deleteQuietly(tempFile)
            SkinFileDownloader().download(url, tempFile, profileId) { modelType ->
                this.skinModelType = modelType
            }
            //下载失败会被下层吞掉只写日志，所以这里自己确认文件真的落地了：
            //否则会先删掉旧皮肤、再因为临时文件不存在而失败，用户两头落空
            if (!tempFile.isFile || tempFile.length() == 0L) {
                throw IOException("Skin download produced no file")
            }
            if (targetFile.exists()) FileUtils.deleteQuietly(targetFile)
            FileUtils.moveFile(tempFile, targetFile)
            Logger.info(TAG, "Update skin success")
        }.onFailure { e ->
            FileUtils.deleteQuietly(tempFile)
            if (e is CancellationException) throw e
            Logger.error(TAG, "Could not update skin", e)
        }
    }

    private suspend fun updateCape(url: String) {
        val targetFile = getCapeFile()
        val tempFile = getTempCapeFile()

        runCatching {
            FileUtils.deleteQuietly(tempFile)
            CapeFileDownloader().download(url, tempFile, profileId)
            //同上：没下到文件就不许动旧披风
            if (!tempFile.isFile || tempFile.length() == 0L) {
                throw IOException("Cape download produced no file")
            }
            if (targetFile.exists()) FileUtils.deleteQuietly(targetFile)
            FileUtils.moveFile(tempFile, targetFile)
            Logger.info(TAG, "Update cape success")
        }.onFailure { e ->
            FileUtils.deleteQuietly(tempFile)
            if (e is CancellationException) throw e
            Logger.error(TAG, "Could not update cape", e)
        }
    }
}