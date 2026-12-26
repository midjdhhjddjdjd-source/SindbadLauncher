package com.movtery.zalithlauncher.accountmigration

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.BuildConfig
import com.movtery.zalithlauncher.components.Components
import com.movtery.zalithlauncher.components.InstallableItem
import com.movtery.zalithlauncher.components.UnpackComponentsTask
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.database.AppDatabase
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretStorage
import com.movtery.zalithlauncher.game.download.game.GameDownloadInfo
import com.movtery.zalithlauncher.game.download.game.GameInstaller
import com.movtery.zalithlauncher.game.launch.GameLaunchFlow
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import java.io.File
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

    private companion object {
        const val EXTRA_LAUNCH_VERSION = "launch_version"
    }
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
        // 直接启动的 Activity 不走 MainActivity，通知渠道也就没人建；:game 里的前台服务
        // 拿不到渠道会抛 Bad notification for startForeground，进程在 JLI 之前就死了
        runCatching { com.movtery.zalithlauncher.notification.NotificationManager.initManager(this) }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runStages() }
            log(result)
            // 要接着启动游戏时不能 finish：这个 Activity 是启动宿主，结束它会把 JVM 一起带走
            if (!result.startsWith("RESULT OK migration stages passed, launch started")) finish()
        }
    }

    /** 装一份游戏版本，等它结束再返回；镜像上是干净安装，没有现成的版本 */
    private suspend fun installVersion(name: String): Boolean = suspendCancellableCoroutine { cont ->
        val installer = GameInstaller(
            this,
            GameDownloadInfo(gameVersion = name, customVersionName = name),
            lifecycleScope
        )
        installer.installGame(
            onInstalled = { if (cont.isActive) cont.resume(true) },
            onError = { th ->
                log("stage=install failed ${th::class.java.simpleName}: ${th.message}")
                if (cont.isActive) cont.resume(false)
            },
            onGameAlreadyInstalled = { if (cont.isActive) cont.resume(true) }
        )
    }

    private fun dbFile(): File = getDatabasePath("launcher_data.db")

    /**
     * 数据库目录里所有文件的内容。WAL 模式下新写入的行还在 launcher_data.db-wal 里，
     * 只看主文件会得出“秘密不在文件里”的错误结论（第一次跑就踩到了）。
     */
    private fun dbText(): String {
        val dir = dbFile().parentFile ?: return ""
        return dir.listFiles { f -> f.name.startsWith("launcher_data.db") }
            ?.sortedBy { it.name }
            ?.joinToString("") { String(it.readBytes(), Charsets.ISO_8859_1) }
            ?: ""
    }

    /** 行里真正存的值：直接问 SQLite，不看文件布局 */
    private fun storedTokens(db: AppDatabase): Map<String, String> =
        db.openHelper.readableDatabase
            .query("SELECT uniqueUUID, accessToken FROM accounts")
            .use { c ->
                buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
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
        val db = AppDatabase.getInstance(this)
        val plainStored = storedTokens(db)
        if (plainStored[one.uniqueUUID] != secretOne || plainStored[two.uniqueUUID] != secretTwo) {
            return "RESULT FAIL stage=seed the stored values are not the plaintext secrets"
        }
        if (!dbText().contains(secretOne) || !dbText().contains(secretTwo)) {
            return "RESULT FAIL stage=seed the plaintext secrets are not in the database files"
        }
        log("stage=plaintext both secrets stored and readable in the database files")

        // 2. 打开开关，跑迁移
        AccountSecretStorage.enabled = true
        val codec = AccountSecretStorage.codec()
            ?: return "RESULT FAIL stage=codec no codec (keystore unavailable on this image)"
        AccountsManager.migrateAccountSecretsNow()
        val sealedStored = storedTokens(db)
        if (sealedStored[one.uniqueUUID] == secretOne || sealedStored[two.uniqueUUID] == secretTwo) {
            return "RESULT FAIL stage=sealed a stored value is still the plaintext secret"
        }
        // WAL 里还留着迁移前的旧页：SQLite 不会覆盖它们。先把 WAL 收干净再判断文件，
        // 同时把“收之前还能不能读到”记下来——那正是“拷走数据库文件”场景的真实答案。
        val beforeCheckpoint = dbText()
        val staleInWal = beforeCheckpoint.contains(secretOne) || beforeCheckpoint.contains(secretTwo)
        log("stage=sealed old plaintext still present in the database files before checkpoint=$staleInWal")
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        if (dbText().contains(secretOne) || dbText().contains(secretTwo)) {
            return "RESULT FAIL stage=sealed a secret is still readable in the database files after a checkpoint"
        }
        log("stage=sealed stored values are sealed and neither secret is in the database files")

        // 3. 走 codec 读回来，值必须和原来一致
        val readBack = dao.getAllAccounts().associateBy { it.uniqueUUID }
        val backOne = readBack[one.uniqueUUID]?.let { codec.readFromStorage(it) }
        val backTwo = readBack[two.uniqueUUID]?.let { codec.readFromStorage(it) }
        if (backOne?.accessToken != secretOne || backTwo?.accessToken != secretTwo) {
            return "RESULT FAIL stage=readback the codec did not return the original secrets"
        }
        log("stage=readback both accounts return their original values through the codec")

        // 4. 幂等：此时所有行都已密封，再跑一次迁移不该改动任何一行。
        // 注意顺序：这一步必须在“失败路径”之前，否则被拒绝的那一行还是明文，
        // 第二次迁移会把它密封掉——那是正确行为，不是幂等性失败。
        val before = storedTokens(db)
        AccountsManager.migrateAccountSecretsNow()
        val after = storedTokens(db)
        if (before != after) {
            return "RESULT FAIL stage=idempotent a second migration changed the stored rows"
        }
        log("stage=idempotent a second migration changed nothing")

        // 5. 失败路径：一行密封不了，必须留在明文，而且不能崩
        AccountSecretStorage.enabled = false
        val three = Account(username = "PlainThree", accessToken = secretThree)
        dao.saveAccount(three)
        AccountSecretStorage.enabled = true
        AccountSecretFaultInjector.install(three.uniqueUUID)
        AccountsManager.migrateAccountSecretsNow()
        AccountSecretFaultInjector.install(null)
        val afterFailure = storedTokens(db)
        if (afterFailure[three.uniqueUUID] != secretThree) {
            return "RESULT FAIL stage=failure the unsealable row did not stay plaintext"
        }
        if (afterFailure[one.uniqueUUID] == secretOne || afterFailure[two.uniqueUUID] == secretTwo) {
            return "RESULT FAIL stage=failure a sealed row came back to plaintext"
        }
        val threeBack = dao.getAccount(three.uniqueUUID)?.let { codec.readFromStorage(it) }
        if (threeBack?.accessToken != secretThree) {
            return "RESULT FAIL stage=failure the plaintext row is not readable through the codec"
        }
        log("stage=failure the refused row stayed plaintext and is still readable")

        log("stage=done accounts=${dao.getAllAccounts().size} migrated=${one.uniqueUUID},${two.uniqueUUID} failed=${three.uniqueUUID}")

        // 最后一段：用一个迁移过的账号真的启动一次游戏。只有这一步能证明“账号迁移完还能用”。
        val launchVersion = intent?.getStringExtra(EXTRA_LAUNCH_VERSION)
        if (!launchVersion.isNullOrBlank()) {
            val migrated = dao.getAccount(one.uniqueUUID)?.let { codec.readFromStorage(it) }
                ?: return "RESULT FAIL stage=launch the migrated account is gone"
            AccountsManager.setCurrentAccount(migrated)
            log("stage=launch account=${migrated.username} version=$launchVersion")
            // 渲染器子系统必须先初始化并选定一个，否则 GameLaunchFlow 直接报 Uninitialized renderer
            com.movtery.zalithlauncher.game.renderer.Renderers.init()
            val renderers = com.movtery.zalithlauncher.game.renderer.Renderers.getRenderers()
            val chosen = renderers.firstOrNull { it.getRendererId() == "opengles3" } ?: renderers.firstOrNull()
            if (chosen == null) return "RESULT FAIL stage=launch no renderer available"
            com.movtery.zalithlauncher.setting.RendererSettings.renderer.save(chosen.getUniqueIdentifier())
            log("stage=renderer id=${chosen.getRendererId()}")
            VersionsManager.refresh("account-migration-test")
            // 刚装完的版本可能还没有可解析的 version.json：loadVersion 会抛 NPE，
            // 这时退回版本列表里那一条（SDL 版本测试也是这么兜的）
            fun findVersion() = runCatching {
                VersionsManager.loadVersion(
                    com.movtery.zalithlauncher.game.path.getGameHome(), launchVersion
                )
            }.getOrNull() ?: VersionsManager.versions.value.firstOrNull { it.getVersionName() == launchVersion }
            var version = findVersion()
            if (version == null) {
                // 镜像里是干净安装：先装一份，和 SDL 版本测试走同一条安装路径
                log("stage=install version=$launchVersion")
                if (!installVersion(launchVersion)) {
                    return "RESULT FAIL stage=launch could not install $launchVersion"
                }
                VersionsManager.refresh("account-migration-test")
                version = findVersion()
            }
            if (version == null) return "RESULT FAIL stage=launch version $launchVersion not installed"
            // Java 运行时也一样：直接启动的 Activity 不会去装它，没有 JRE 就没有 JVM
            runCatching {
                val jreState = UnpackJreTask(this, Jre.JRE_25).let { task ->
                    val state = task.checkState()
                    log("stage=jre25 state=$state")
                    if (state != InstallableItem.State.FINISHED) task.run()
                    task.checkState()
                }
                RuntimesManager.forceReload(Jre.JRE_25.jreName)
                log("stage=jre25 name=${RuntimesManager.getExactJreName(25)} state=$jreState")
            }.onFailure { log("stage=jre25 failed ${it::class.java.simpleName}: ${it.message}") }

            // 直接启动的 Activity 不会跑开机那一屏，组件从来没解包过；缺 cacio-agent 时 JVM 直接拒绝启动
            Components.entries.forEach { component ->
                if (component.onDemandInLight && !BuildConfig.BUNDLED_RUNTIMES) return@forEach
                val task = UnpackComponentsTask(this, component)
                if (task.checkState() != InstallableItem.State.FINISHED) {
                    task.run()
                    log("stage=component name=${component.component} unpacked=${task.checkState()}")
                }
            }
            GameLaunchFlow(lifecycleScope).launch(
                context = this,
                version = version,
                skipAccountRefresh = true,
                exitActivity = {},
                onRendererDeclined = { log("RESULT FAIL stage=launch declined at the renderer check") },
                onReloginRequired = { log("RESULT FAIL stage=launch needs a relogin") },
                onRefreshFailed = { _, th -> log("RESULT FAIL stage=launch refresh failed: ${th.message}") },
                isRunning = { log("RESULT FAIL stage=launch blocked, a task was still running") },
                onComplete = { log("stage=launch completed") },
                onError = { log("RESULT FAIL stage=launch $it") }
            )
            return "RESULT OK migration stages passed, launch started"
        }
        return "RESULT OK migration stages all passed"
    }
}
