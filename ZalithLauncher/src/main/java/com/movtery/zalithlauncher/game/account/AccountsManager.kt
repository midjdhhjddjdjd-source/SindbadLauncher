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

import android.content.Context
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.coroutine.Task
import com.movtery.zalithlauncher.coroutine.TaskSystem
import com.movtery.zalithlauncher.database.AppDatabase
import com.movtery.zalithlauncher.game.account.auth_server.data.AuthServer
import com.movtery.zalithlauncher.game.account.auth_server.data.AuthServerDao
import com.movtery.zalithlauncher.setting.MiscSettings
import com.movtery.zalithlauncher.ui.androidText
import com.movtery.zalithlauncher.utils.logging.Logger
import com.movtery.zalithlauncher.utils.network.isNetworkAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.apache.commons.io.FileUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import com.movtery.zalithlauncher.setting.launcherMMKV
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretCodec
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretRead
import com.movtery.zalithlauncher.game.account.crypto.AccountSecretStorage

private const val TAG = "AccountManager"

object AccountsManager {
    private val scope = CoroutineScope(Dispatchers.IO)

    //账号相关
    private val _accounts = CopyOnWriteArrayList<Account>()
    private val _accountsFlow = MutableStateFlow<List<Account>>(emptyList())
    val accountsFlow = _accountsFlow.asStateFlow()

    private val _currentAccountFlow = MutableStateFlow<Account?>(null)
    val currentAccountFlow = _currentAccountFlow.asStateFlow()

    //认证服务器
    private val _authServers = CopyOnWriteArrayList<AuthServer>()
    private val _authServersFlow = MutableStateFlow<List<AuthServer>>(emptyList())
    val authServersFlow = _authServersFlow.asStateFlow()

    private val _refreshWardrobe = MutableStateFlow(false)
    /** 控制刷新所有账号衣橱 */
    val refreshWardrobe = _refreshWardrobe.asStateFlow()

    //本次启动器会话内已通过服务端校验的账号
    private val sessionValidatedAccounts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private lateinit var database: AppDatabase
    private lateinit var accountDao: AccountDao
    private lateinit var authServerDao: AuthServerDao

    /** ely.by 的 authlib-injector 地址，返回的元数据里 serverName 就是 Ely.by */
    private const val ELY_BY_BASE_URL = "https://authserver.ely.by/api/authlib-injector"

    /** ely.by 预设是否已经放过的标记键 */
    private const val ELY_BY_PRESET_KEY = "elyByPresetAdded"

    /**
     * 初始化整个账号系统
     */
    fun initialize(context: Context) {
        database = AppDatabase.getInstance(context)
        accountDao = database.accountDao()
        authServerDao = database.authServerDao()
    }

    /**
     * 刷新当前已登录的账号，已登录的账号保存在数据库中
     */
    fun reloadAccounts() {
        scope.launch {
            suspendReloadAccounts()
            migrateAccountSecretsIfEnabled()
        }
    }

    /** 镜像测试用：不等后台协程，直接重载一遍 */
    suspend fun reloadAccountsNow() {
        suspendReloadAccounts()
    }

    /** 镜像测试用：不等后台协程，直接跑一次迁移（和启动流程走的是同一个入口） */
    suspend fun migrateAccountSecretsNow() {
        migrateAccountSecretsIfEnabled()
    }

    /**
     * 逐行迁移：把还是明文的秘密字段封装起来，一次一行、失败一行不影响其余。
     *
     * 开关关闭时什么都不做；Keystore 不可用时写编解码器为 null，同样什么都不做——
     * 写进去读不出来的数据比明文更糟。密封不了的行留在明文，由 [suspendReloadAccounts]
     * 在报告里标成 PLAINTEXT，账号界面据此告诉用户。
     */
    private suspend fun migrateAccountSecretsIfEnabled() {
        val secrets = AccountSecretStorage.writeCodec() ?: return
        val rows = accountDao.getAllAccounts()
        var migrated = 0
        var refused = 0
        var failed = 0
        for (row in rows) {
            if (!secrets.needsMigration(row)) continue
            // 测试接缝：只有 debug 源集会装拦截器，release 里恒为 null
            if (AccountSecretStorage.sealInterceptor?.invoke(row) == true) {
                refused++
                Logger.warning(TAG, "Seal refused for ${row.username}, the row stays plaintext")
                continue
            }
            runCatching { accountDao.saveAccount(secrets.sealForStorage(row)) }
                .onSuccess { migrated++ }
                .onFailure {
                    // 密封抛异常的行也留在明文，和“被拒绝”一样必须报出来：
                    // 一个打开着加密却什么都没封上的库，不能让用户以为自己是加密的
                    failed++
                    Logger.warning(TAG, "Could not seal account ${row.username}, the row stays plaintext", it)
                }
        }
        if (migrated > 0) {
            Logger.info(TAG, "Sealed $migrated account row(s), refused $refused, failed $failed")
            // 封好的行在 WAL 里还留着迁移前的旧页：不 checkpoint 的话，这时候拷走
            // databases/ 目录仍然能读到旧令牌。密封保护的是行，收一下 WAL 才保护到文件。
            // 只在真的封过行之后做，不要每次启动都 checkpoint——那是没必要的写。
            runCatching {
                database.openHelper.writableDatabase
                    .query("PRAGMA wal_checkpoint(TRUNCATE)")
                    .use { it.moveToFirst() }
            }.onFailure { Logger.warning(TAG, "Could not checkpoint the WAL after sealing rows", it) }
        }
        if (failed > 0) {
            Logger.warning(TAG, "$failed account row(s) could not be sealed and stay plaintext")
        }
        if (migrated > 0 || refused > 0 || failed > 0) {
            // 刷新一次，让报告和账号界面跟上这次迁移的结果
            suspendReloadAccounts()
        }
    }

    /**
     * 刷新所有账号的衣橱
     */
    fun refreshWardrobe() {
        _refreshWardrobe.update { !it }
    }

    private suspend fun suspendReloadAccounts() {
        val rows = accountDao.getAllAccounts()
        // 读路径不看开关：开关关掉的回滚版本也要能读已经封好的行（见 AccountSecretStorage）
        val anySealed = rows.any { AccountSecretCodec.anySealed(it) }
        val reader = if (anySealed) AccountSecretStorage.readCodec() else null
        val states = LinkedHashMap<String, AccountSecretStorage.RowState>()
        val loadedAccounts = rows.map { row ->
            if (!AccountSecretCodec.anySealed(row)) {
                // 老明文行。加密打开着却还是明文，说明这一行没迁移成功，界面上要说出来
                if (AccountSecretStorage.enabled) {
                    states[row.uniqueUUID] = AccountSecretStorage.RowState.PLAINTEXT
                }
                row
            } else if (reader == null) {
                // 设备上没有钥匙：密文留在库里，秘密字段清空，绝不把 `v1:...` 交出去
                states[row.uniqueUUID] = AccountSecretStorage.RowState.UNREADABLE
                Logger.warning(TAG, "Account ${row.username} is sealed and this device has no key for it")
                AccountSecretCodec.blankSecrets(row)
            } else {
                when (val read = reader.read(row)) {
                    is AccountSecretRead.Ok -> {
                        states[row.uniqueUUID] = AccountSecretStorage.RowState.SEALED
                        read.account
                    }
                    is AccountSecretRead.Unreadable -> {
                        states[row.uniqueUUID] = AccountSecretStorage.RowState.UNREADABLE
                        Logger.warning(
                            TAG,
                            "Could not read the sealed secrets of account ${row.username}: ${read.fields}"
                        )
                        read.account
                    }
                }
            }
        }
        AccountSecretStorage.record(states, keyMissing = anySealed && reader == null)
        //老版本把外置账号的密码存在库里，这里一次性抹掉，之后也不再写
        loadedAccounts.filter { !it.otherPassword.isNullOrEmpty() }.forEach { account ->
            account.otherPassword = ""
            runCatching { accountDao.saveAccount(account) }.onFailure {
                Logger.warning(TAG, "Could not clear a stored auth-server password", it)
            }
        }
        _accounts.clear()
        _accounts.addAll(loadedAccounts)

        _accounts.sortWith(compareBy<Account>(
            { it.accountTypePriority() },
            { it.username },
        ))
        _accountsFlow.value = _accounts.toList()

        if (_accounts.isNotEmpty() && !isAccountExists(MiscSettings.currentAccount.getValue())) {
            setCurrentAccountInternal(_accounts[0])
        }

        refreshCurrentAccountState()

        Logger.info(TAG, "Loaded ${_accounts.size} accounts")
    }

    /**
     * 刷新当前已保存的认证服务器，认证服务器保存在数据库中
     */
    fun reloadAuthServers() {
        scope.launch {
            seedElyByPreset()
            val loadedServers = authServerDao.getAllServers()
            _authServers.clear()
            _authServers.addAll(loadedServers)

            _authServers.sortWith { o1, o2 -> o1.serverName.compareTo(o2.serverName) }
            _authServersFlow.value = _authServers.toList()

            Logger.info(TAG, "Loaded ${_authServers.size} auth servers")
        }
    }

    /**
     * 第一次打开时放一个 ely.by 的预设服务器，省得用户自己去查 authlib-injector 地址。
     * 只放一次：用户删掉之后不再加回来。
     */
    private suspend fun seedElyByPreset() {
        val mmkv = launcherMMKV()
        if (mmkv.containsKey(ELY_BY_PRESET_KEY)) return
        runCatching {
            if (authServerDao.getServer(ELY_BY_BASE_URL) == null) {
                authServerDao.saveServer(
                    AuthServer(
                        baseUrl = ELY_BY_BASE_URL,
                        serverName = "Ely.by",
                        register = "https://account.ely.by/register"
                    )
                )
            }
        }.onFailure {
            Logger.warning(TAG, "Could not add the Ely.by preset server", it)
        }
        mmkv.putBoolean(ELY_BY_PRESET_KEY, true)
    }

    /**
     * 执行登陆操作
     */
    fun performLogin(
        context: Context,
        account: Account,
        onSuccess: suspend (Account, task: Task) -> Unit = { _, _ -> },
        onFailed: (th: Throwable) -> Unit = {}
    ) {
        val task = performLoginTask(context, account, onSuccess, onFailed)
        task?.let { TaskSystem.submitTask(it) }
    }

    /**
     * 获取登陆操作的任务对象
     */
    fun performLoginTask(
        context: Context,
        account: Account,
        onSuccess: suspend (Account, task: Task) -> Unit = { _, _ -> },
        onFailed: (th: Throwable) -> Unit = {},
        onFinally: () -> Unit = {}
    ): Task? =
        when {
            account.isNoLoginRequired() -> null
            account.isAuthServerAccount() -> {
                otherLogin(context = context, account = account, onSuccess = onSuccess, onFailed = onFailed, onFinally = onFinally)
            }
            account.isMicrosoftAccount() -> {
                microsoftRefresh(account = account, onSuccess = onSuccess, onFailed = onFailed, onFinally = onFinally)
            }
            else -> null
        }

    /**
     * 刷新账号
     */
    fun refreshAccount(
        context: Context,
        account: Account,
        onFailed: (th: Throwable) -> Unit = {},
    ) {
        if (isNetworkAvailable(context)) {
            performLogin(
                context = context,
                account = account,
                onSuccess = { account, task ->
                    task.updateMessage(androidText(R.string.account_logging_in_saving))
                    account.downloadYggdrasil()
                    markSessionValidated(account)
                    suspendSaveAccount(account)
                },
                onFailed = onFailed
            )
        }
    }

    /**
     * 该账号在本次会话中是否已通过服务端校验
     */
    fun isSessionValidated(account: Account): Boolean =
        sessionValidatedAccounts.contains(account.uniqueUUID)

    fun markSessionValidated(account: Account) {
        sessionValidatedAccounts.add(account.uniqueUUID)
    }

    /**
     * 是否需要执行启动前的账号校验
     */
    fun isLaunchCheckNeeded(account: Account): Boolean = when {
        account.isNoLoginRequired() -> false
        account.isMicrosoftAccount() -> !isSessionValidated(account) ||
                System.currentTimeMillis() > account.expiresAt - 5 * 60 * 1000
        else -> !isSessionValidated(account)
    }

    /**
     * 获取当前已登录的账号
     */
    private fun getCurrentAccount(): Account? {
        return _accounts.find {
            it.uniqueUUID == MiscSettings.currentAccount.getValue()
        } ?: _accounts.firstOrNull()
    }

    /**
     * 设置并保存当前账号
     */
    fun setCurrentAccount(account: Account) {
        setCurrentAccountInternal(account)
        refreshCurrentAccountState()
    }

    private fun setCurrentAccountInternal(account: Account) {
        MiscSettings.currentAccount.save(account.uniqueUUID)
    }

    /**
     * 刷新当前账号，同时刷新非中国大陆地区的正版状态
     */
    private fun refreshCurrentAccountState() {
        _currentAccountFlow.update { getCurrentAccount() }
    }

    /**
     * 保存账号到数据库
     */
    fun saveAccount(account: Account) {
        scope.launch {
            suspendSaveAccount(account)
        }
    }

    /**
     * 保存账号到数据库
     */
    suspend fun suspendSaveAccount(account: Account) {
        runCatching {
            //密码只在内存里活着。写库前先抹掉，而不是写完再靠重载去擦：
            //两步之间进程被杀的话，那个窗口里磁盘上就有明文密码。
            //读不出来的行不许被空值覆盖：密文留在库里，等有钥匙的版本再读。
            //重新登录会带来新的令牌，那种保存要放行。
            if (AccountSecretStorage.isUnreadable(account.uniqueUUID) && account.accessToken.isEmpty()) {
                Logger.warning(TAG, "Not saving ${account.username}: its stored secrets cannot be read on this device")
                return
            }
            //密码只在内存里活着；其余秘密字段在开关打开时封装后再写库
            val stored = AccountSecretStorage.writeCodec()?.sealForStorage(account) ?: account
            accountDao.saveAccount(stored.copy(otherPassword = ""))
            Logger.info(TAG, "Saved account: ${account.username}")
            //同时设置当前账号：用内存里那个，这一局还要靠它登录
            setCurrentAccountInternal(account)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Logger.error(TAG, "Failed to save account: ${account.username}", e)
        }
        suspendReloadAccounts()
    }

    /**
     * 从数据库中删除账号，并刷新
     */
    fun deleteAccount(account: Account) {
        scope.launch {
            accountDao.deleteAccount(account)
            val skinFile = account.getSkinFile()
            FileUtils.deleteQuietly(skinFile)
            suspendReloadAccounts()
        }
    }

    /**
     * 保存认证服务器到数据库
     */
    suspend fun saveAuthServer(server: AuthServer) {
        runCatching {
            authServerDao.saveServer(server)
            Logger.info(TAG, "Saved auth server: ${server.serverName} -> ${server.baseUrl}")
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Logger.error(TAG, "Failed to save auth server: ${server.serverName}", e)
        }
        reloadAuthServers()
    }

    /**
     * 从数据库中删除认证服务器，并刷新
     */
    fun deleteAuthServer(server: AuthServer) {
        scope.launch {
            authServerDao.deleteServer(server)
            reloadAuthServers()
        }
    }

    /**
     * 通过账号的profileId读取账号
     */
    fun loadFromProfileID(
        profileId: String,
        accountType: String? = null
    ): Account? =
        _accounts.find { it.profileId == profileId && it.accountType == accountType }

    /**
     * 账号是否存在
     */
    fun isAccountExists(uniqueUUID: String): Boolean {
        return uniqueUUID.isNotEmpty() && _accounts.any { it.uniqueUUID == uniqueUUID }
    }

    /**
     * 认证服务器是否存在
     */
    fun isAuthServerExists(baseUrl: String): Boolean {
        return baseUrl.isNotEmpty() && _authServers.any { it.baseUrl == baseUrl }
    }
}