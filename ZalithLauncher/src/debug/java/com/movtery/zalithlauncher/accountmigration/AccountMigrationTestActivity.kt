package com.movtery.zalithlauncher.accountmigration

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.database.AppDatabase
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * 账号库加密迁移的镜像验证。只存在于 debug 源集。
 *
 * 每个阶段自己打一行 stage=...，最后一行是 RESULT OK 或 RESULT FAIL <阶段>。
 * 判据全部来自数据库文件本身，不看内存里的对象：
 * 明文阶段秘密字符串必须能在文件里找到，迁移之后必须找不到。
 */
class AccountMigrationTestActivity : AppCompatActivity() {

    private val tag = "ACCOUNTMIGRATION"
    private val secretOne = "SECRET-ONE-" + UUID.randomUUID()
    private val secretTwo = "SECRET-TWO-" + UUID.randomUUID()
    private val secretThree = "SECRET-THREE-" + UUID.randomUUID()

    private fun log(line: String) {
        Log.i(tag, "[MIGRATION] $line")
    }

    private fun fail(stage: String, why: String) {
        log("RESULT FAIL stage=$stage $why")
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runStages() }
            log(result)
            finish()
        }
    }

    private fun dbFile(): File = getDatabasePath("launcher_data.db")

    private fun dbText(): String {
        val file = dbFile()
        if (!file.exists()) return ""
        return String(file.readBytes(), Charsets.ISO_8859_1)
    }

    private fun dbDigest(): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(dbFile().readBytes()).joinToString("") { "%02x".format(it) }
    }

    private suspend fun runStages(): String {
        AccountsManager.initialize(this)
        val dao = AppDatabase.getInstance(this).accountDao()

        // 1. 从明文开始：先清空，再写两行明文
        AccountSecretStorage.enabled = false
        dao.getAllAccounts().forEach { dao.deleteAccount(it) }
        val one = Account(username = "PlainOne", accessToken = secretOne)
        val two = Account(username = "PlainTwo", accessToken = secretTwo)
        dao.saveAccount(one)
        dao.saveAccount(two)
        log("stage=seed rows=${dao.getAllAccounts().size}")
        val plain = dbText()
        if (!plain.contains(secretOne) || !plain.contains(secretTwo)) {
            return "RESULT FAIL stage=seed the plaintext secrets are not in the database file"
        }
        log("stage=plaintext both secrets readable in the database file")

        // 2. 打开开关，跑迁移
        AccountSecretStorage.enabled = true
        val codec = AccountSecretStorage.codec()
            ?: return "RESULT FAIL stage=codec no codec (keystore unavailable on this image)"
        AccountsManager.migrateAccountSecretsNow()
        val sealed = dbText()
        if (sealed.contains(secretOne) || sealed.contains(secretTwo)) {
            return "RESULT FAIL stage=sealed a secret is still readable in the database file"
        }
        log("stage=sealed neither secret is readable in the database file")

        // 3. 走 codec 读回来，值必须和原来一致
        val readBack = dao.getAllAccounts().associateBy { it.uniqueUUID }
        val backOne = readBack[one.uniqueUUID]?.let { codec.readFromStorage(it) }
        val backTwo = readBack[two.uniqueUUID]?.let { codec.readFromStorage(it) }
        if (backOne?.accessToken != secretOne || backTwo?.accessToken != secretTwo) {
            return "RESULT FAIL stage=readback the codec did not return the original secrets"
        }
        log("stage=readback both accounts return their original values through the codec")

        // 4. 失败路径：一行密封不了，必须留在明文，而且不能崩
        AccountSecretStorage.enabled = false
        val three = Account(username = "PlainThree", accessToken = secretThree)
        dao.saveAccount(three)
        AccountSecretStorage.enabled = true
        AccountSecretFaultInjector.install(three.uniqueUUID)
        AccountsManager.migrateAccountSecretsNow()
        AccountSecretFaultInjector.install(null)
        val afterFailure = dbText()
        if (!afterFailure.contains(secretThree)) {
            return "RESULT FAIL stage=failure the unsealable row did not stay plaintext"
        }
        if (afterFailure.contains(secretOne) || afterFailure.contains(secretTwo)) {
            return "RESULT FAIL stage=failure a sealed row came back to plaintext"
        }
        val threeBack = dao.getAccount(three.uniqueUUID)?.let { codec.readFromStorage(it) }
        if (threeBack?.accessToken != secretThree) {
            return "RESULT FAIL stage=failure the plaintext row is not readable through the codec"
        }
        log("stage=failure the refused row stayed plaintext and is still readable")

        // 5. 幂等：再跑一次，数据库文件必须一模一样
        val before = dbDigest()
        AccountsManager.migrateAccountSecretsNow()
        val after = dbDigest()
        if (before != after) {
            return "RESULT FAIL stage=idempotent a second migration changed the database ($before -> $after)"
        }
        log("stage=idempotent a second migration changed nothing")

        log("stage=done accounts=${dao.getAllAccounts().size} migrated=${one.uniqueUUID},${two.uniqueUUID} failed=${three.uniqueUUID}")
        return "RESULT OK migration stages all passed"
    }
}
