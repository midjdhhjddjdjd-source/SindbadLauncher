package com.movtery.zalithlauncher.accountcrypto

import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretStorage

/**
 * 只存在于 debug 源集：让指定的账号行在迁移时密封失败，用来验证“密封不了的行保持明文、
 * 账号照旧能用，而且界面上会说出来”。release 包里没有这个文件，
 * [AccountSecretStorage.sealInterceptor] 永远是 null。
 */
object AccountSecretFaultInjector {
    @Volatile
    private var failUuid: String? = null

    fun install(uuid: String?) {
        failUuid = uuid
        AccountSecretStorage.sealInterceptor =
            if (uuid == null) null else { account: Account -> account.uniqueUUID == uuid }
    }

    fun installed(): String? = failUuid
}
