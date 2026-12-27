package com.movtery.zalithlauncher.accountcrypto

import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.database.AppDatabase
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretStorage
import com.movtery.zalithlauncher.game.account.crypto.KeystoreSecretKeyProvider
import com.movtery.zalithlauncher.game.account.crypto.SecretBox
import com.movtery.zalithlauncher.ui.screens.content.elements.AccountSecretsWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 账号库加密的镜像证明。只存在于 debug 源集，装不进发布包。
 *
 * 每个阶段自己打一行 `stage=...`，最后一行是 `RESULT OK` 或 `RESULT FAIL <阶段> <原因>`。
 * 判据全部来自数据库文件本身和 App 自己的读路径，不看内存里的对象。
 *
 * 两种模式：
 * - `full`：开关打开的包里跑。明文基线 → 密封 → 读回 → 幂等 → 没有钥匙打不开 → 密封失败的行 → 界面提示。
 * - `rollback`：开关关掉的包里跑（也就是用户把旧包装回来的情形）。只读，不打开开关；
 *   先证明它能读已经封好的行，再把设备上的钥匙删掉，证明没有钥匙的数据库读不出来。
 */
class AccountCryptoProofActivity : AppCompatActivity() {

    private val tag = "ACCOUNTCRYPTO"

    private companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_FULL = "full"
        const val MODE_ROLLBACK = "rollback"

        // 两次运行之间必须对得上，所以是固定的假令牌，不是随机值
        const val SECRET_ONE = "SECRET-ONE-account-crypto-proof"
        const val SECRET_TWO = "SECRET-TWO-account-crypto-proof"
        const val SECRET_THREE = "SECRET-THREE-account-crypto-proof"

        const val PROBE_ALIAS = "sindbad_account_secrets_probe_v1"
    }

    private fun log(line: String) {
        Log.i(tag, "[ACCOUNTCRYPTO] $line")
    }

    private fun fail(stage: String, why: String) = "RESULT FAIL stage=$stage $why"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_FULL
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (mode == MODE_ROLLBACK) runRollback() else runFull()
                }.getOrElse { th ->
                    "RESULT FAIL stage=exception ${th::class.java.simpleName}: ${th.message}"
                }
            }
            log(result)
            // 留在屏幕上：脚本要在报出 RESULT 之后截一张界面图
        }
    }

    // ---------- 数据库文件与行 ----------

    private fun dbFiles(): List<File> {
        val main = getDatabasePath("launcher_data.db")
        val dir = main.parentFile ?: return emptyList()
        return dir.listFiles { f -> f.name.startsWith("launcher_data.db") }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /**
     * databases/ 目录里所有文件的内容。WAL 模式下新写入的行还在 -wal 里，
     * 只看主文件会得出“秘密不在文件里”的错误结论。
     */
    private fun dbText(): String =
        dbFiles().joinToString("") { String(it.readBytes(), Charsets.ISO_8859_1) }

    /** 行里真正存的值：直接问 SQLite，不看文件布局 */
    private fun storedTokens(db: AppDatabase): Map<String, List<String>> =
        db.openHelper.readableDatabase
            .query("SELECT uniqueUUID, accessToken, clientToken, refreshToken, otherPassword FROM accounts")
            .use { c ->
                buildMap {
                    while (c.moveToNext()) {
                        put(
                            c.getString(0),
                            (1..4).map { i -> if (c.isNull(i)) "" else c.getString(i) }
                        )
                    }
                }
            }

    private fun checkpoint(db: AppDatabase) {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    /** 把信封里的密文改一个字节，GCM 的标签就该对不上 */
    private fun tamper(envelope: String): String {
        val parts = envelope.removePrefix(SecretBox.PREFIX).split(":")
        val payload = java.util.Base64.getDecoder().decode(parts[1])
        val at = payload.size / 2
        payload[at] = (payload[at].toInt() xor 0x01).toByte()
        return SecretBox.PREFIX + parts[0] + ":" + java.util.Base64.getEncoder().encodeToString(payload)
    }

    /** 另一把 Keystore 钥匙：用来证明“不是这把钥匙就打不开” */
    private fun probeKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(PROBE_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                PROBE_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    // ---------- 界面证据 ----------

    /** 用这次运行的真实状态渲染账号界面里那段提示，脚本随后截图 */
    private fun renderWarning() {
        runOnUiThread {
            setContent {
                MaterialTheme {
                    Surface {
                        Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                            val report by AccountSecretStorage.report.collectAsState()
                            Text(text = "account crypto proof", style = MaterialTheme.typography.titleMedium)
                            AccountSecretsWarning(report = report, modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                }
            }
        }
    }

    // ---------- 开关打开的包 ----------

    private suspend fun runFull(): String {
        AccountsManager.initialize(this)
        val db = AppDatabase.getInstance(this)
        val dao = db.accountDao()

        // 1. 明文基线：先写两行明文，秘密必须能在数据库文件里找到
        AccountSecretStorage.enabled = false
        dao.getAllAccounts().forEach { dao.deleteAccount(it) }
        dao.saveAccount(Account(uniqueUUID = "proof-one", username = "PlainOne", accessToken = SECRET_ONE))
        dao.saveAccount(Account(uniqueUUID = "proof-two", username = "PlainTwo", accessToken = SECRET_TWO))
        val plain = storedTokens(db)
        if (plain["proof-one"]?.get(0) != SECRET_ONE) {
            return fail("seed", "the stored value is not the plaintext secret")
        }
        if (!dbText().contains(SECRET_ONE) || !dbText().contains(SECRET_TWO)) {
            return fail("seed", "the plaintext secrets are not in the database files")
        }
        log("stage=seed rows=${plain.size} plaintext_secrets_in_files=yes")

        // 2. 打开开关，迁移，秘密必须从数据库文件里消失
        AccountSecretStorage.enabled = true
        val codec = AccountSecretStorage.writeCodec()
            ?: return fail("sealed", "no write codec (keystore unavailable on this image)")
        // 先单独封一个值：把“密钥这条路本身通不通”和“迁移有没有走写路径”分开
        val probe = runCatching {
            codec.sealForStorage(Account(uniqueUUID = "probe", accessToken = "PROBE-PLAINTEXT"))
        }
        log(
            "stage=sealprobe ok=${probe.isSuccess} " +
                "error=${probe.exceptionOrNull()?.let { it.javaClass.name + ": " + it.message }}"
        )
        AccountsManager.migrateAccountSecretsNow()
        val sealedRows = storedTokens(db)
        val envelope = sealedRows["proof-one"]?.get(0) ?: return fail("sealed", "row gone after migration")
        if (envelope == SECRET_ONE) {
            val why = probe.exceptionOrNull()?.let { it.javaClass.name + ": " + it.message }
                ?: "sealing works but the migration did not write it"
            val told = AccountSecretStorage.report.value["proof-one"] == AccountSecretStorage.RowState.PLAINTEXT
            return fail("sealed", "the stored value is still the plaintext secret; user_told=$told; seal=$why")
        }
        if (!SecretBox.isSealed(envelope)) return fail("sealed", "the stored value is not a v1 envelope")
        val staleInWal = dbText().contains(SECRET_ONE) || dbText().contains(SECRET_TWO)
        checkpoint(db)
        if (dbText().contains(SECRET_ONE) || dbText().contains(SECRET_TWO)) {
            return fail("sealed", "a secret is still readable in the database files after a checkpoint")
        }
        log("stage=sealed envelope_prefix=${envelope.take(SecretBox.PREFIX.length + 8)} length=${envelope.length} stale_in_wal_before_checkpoint=$staleInWal secrets_in_files_after_checkpoint=no")

        // 3. 有钥匙就能读回来
        val rows = dao.getAllAccounts().associateBy { it.uniqueUUID }
        val one = rows["proof-one"] ?: return fail("readback", "row gone")
        if (codec.readFromStorage(one).accessToken != SECRET_ONE) {
            return fail("readback", "the codec did not return the original secret")
        }
        log("stage=readback the codec returns the original secret")

        // 4. 幂等：再跑一次迁移不该改动任何一行
        val before = storedTokens(db)
        AccountsManager.migrateAccountSecretsNow()
        val after = storedTokens(db)
        if (before != after) return fail("idempotent", "a second migration changed the stored rows")
        log("stage=idempotent a second migration changed nothing")

        // 5. 没有钥匙就打不开：另一把 Keystore 钥匙、改一个字节，都必须被 GCM 拒掉
        val foreignFailure = runCatching { SecretBox(keyProvider = { probeKey() }).open(envelope) }.exceptionOrNull()
        if (foreignFailure !is AEADBadTagException) {
            return fail("wrongkey", "a foreign key did not fail with AEADBadTag (${foreignFailure?.javaClass?.simpleName})")
        }
        val tampered = tamper(envelope)
        val tamperedFailure = runCatching { codec.readFromStorage(one.copy(accessToken = tampered)) }.exceptionOrNull()
        if (tamperedFailure !is AEADBadTagException) {
            return fail("wrongkey", "a tampered value did not fail with AEADBadTag (${tamperedFailure?.javaClass?.simpleName})")
        }
        log("stage=wrongkey foreign_key=AEADBadTag tampered_value=AEADBadTag")

        // 6. 同一个包里把开关关掉再读一遍（回滚的弱化版；真正的回滚是下一个包）
        AccountSecretStorage.enabled = false
        AccountSecretStorage.invalidate()
        AccountsManager.reloadAccountsNow()
        val offRead = AccountsManager.accountsFlow.value.firstOrNull { it.uniqueUUID == "proof-one" }
            ?: return fail("off", "the account is not listed with the flag off")
        if (offRead.accessToken != SECRET_ONE) {
            return fail("off", "with the flag off the sealed token did not come back")
        }
        log("stage=off flag=off sealed_rows_still_readable=yes")

        // 7. 失败路径：一行密封不了，必须留在明文、账号照旧能用，而且报告里标出来
        AccountSecretStorage.enabled = false
        dao.saveAccount(Account(uniqueUUID = "proof-three", username = "PlainThree", accessToken = SECRET_THREE))
        AccountSecretStorage.enabled = true
        AccountSecretFaultInjector.install("proof-three")
        AccountsManager.migrateAccountSecretsNow()
        AccountSecretFaultInjector.install(null)
        val failedRows = storedTokens(db)
        if (failedRows["proof-three"]?.get(0) != SECRET_THREE) {
            return fail("failure", "the refused row did not stay plaintext")
        }
        if (failedRows["proof-one"]?.get(0) == SECRET_ONE) {
            return fail("failure", "a sealed row came back to plaintext")
        }
        AccountsManager.reloadAccountsNow()
        val three = AccountsManager.accountsFlow.value.firstOrNull { it.uniqueUUID == "proof-three" }
            ?: return fail("failure", "the plaintext account is not in the account list")
        if (three.accessToken != SECRET_THREE) {
            return fail("failure", "the plaintext account is not usable through the app's own load path")
        }
        if (AccountSecretStorage.report.value["proof-three"] != AccountSecretStorage.RowState.PLAINTEXT) {
            return fail("failure", "the report does not mark the refused row as plaintext")
        }
        log("stage=failure refused_row=plaintext account_listed=yes token_usable=yes report=PLAINTEXT")

        // 8. 界面证据放最后：到这里状态不再变化，截图不会拍到已经变回去的界面
        //（上一次就是把这一步放在“关掉开关再读”之前，界面在截图前已经重组成没有提示的样子）
        log("stage=warning report=${AccountSecretStorage.report.value}")
        renderWarning()
        log("stage=warning rendered the account screen warning from the live report")

        return "RESULT OK account crypto proofs passed (sealed, idempotent, failure, off-flag read)"
    }

    // ---------- 开关关掉的包（回滚） ----------

    private suspend fun runRollback(): String {
        if (AccountSecretStorage.enabled) {
            return fail("rollback", "this build has the flag on, it is not a rollback build")
        }
        AccountsManager.initialize(this)
        val db = AppDatabase.getInstance(this)
        val rows = storedTokens(db)
        val envelope = rows["proof-one"]?.get(0) ?: return fail("rollback", "no row from the sealed run")
        if (!SecretBox.isSealed(envelope)) {
            return fail("rollback", "the row is not sealed any more (prefix=${envelope.take(6)})")
        }

        // 1. 回滚版本要能读已经封好的行
        AccountsManager.reloadAccountsNow()
        val one = AccountsManager.accountsFlow.value.firstOrNull { it.uniqueUUID == "proof-one" }
            ?: return fail("rollback", "the account is not listed")
        if (one.accessToken.startsWith(SecretBox.PREFIX)) {
            return fail("rollback", "the flag-off build handed the envelope to the caller as a token")
        }
        if (one.accessToken != SECRET_ONE) {
            return fail("rollback", "the flag-off build did not read the sealed token")
        }
        if (AccountSecretStorage.report.value["proof-one"] != AccountSecretStorage.RowState.SEALED) {
            return fail("rollback", "the report does not mark the row as sealed")
        }
        log("stage=rollback flag=off sealed_rows_read=yes token_matches=yes report=SEALED")

        // 2. 把设备上的钥匙删掉，再读一次：拷走的数据库文件没有钥匙就是读不出来
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry(KeystoreSecretKeyProvider.ALIAS)
        AccountSecretStorage.invalidate()
        AccountsManager.reloadAccountsNow()
        val afterDelete = AccountsManager.accountsFlow.value.firstOrNull { it.uniqueUUID == "proof-one" }
            ?: return fail("nokey", "the account disappeared after the key was deleted")
        if (afterDelete.accessToken.isNotEmpty()) {
            return fail("nokey", "the account still has a token with no key on the device")
        }
        if (AccountSecretStorage.report.value["proof-one"] != AccountSecretStorage.RowState.UNREADABLE) {
            return fail("nokey", "the report does not mark the account unreadable")
        }
        if (storedTokens(db)["proof-one"]?.get(0) != envelope) {
            return fail("nokey", "the ciphertext in the database changed")
        }
        log("stage=nokey key_deleted=yes account_listed=yes token_blanked=yes report=UNREADABLE ciphertext_kept=yes")

        renderWarning()
        log("stage=warning rendered the account screen warning for the unreadable row")

        return "RESULT OK account crypto proofs passed (rollback read, no-key read failure)"
    }
}
