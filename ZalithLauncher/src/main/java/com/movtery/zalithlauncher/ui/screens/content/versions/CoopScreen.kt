/*
 * Sindbad Launcher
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

package com.movtery.zalithlauncher.ui.screens.content.versions

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.coop.CoopInvite
import com.movtery.zalithlauncher.game.coop.CoopCompatibility
import com.movtery.zalithlauncher.game.coop.CoopMods
import com.movtery.zalithlauncher.game.coop.CoopSession
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.game.version.installed.VersionFolders
import com.movtery.zalithlauncher.game.version.mod.AllModReader
import com.movtery.zalithlauncher.game.version.mod.isEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.movtery.zalithlauncher.terracotta.Terracotta
import com.movtery.zalithlauncher.terracotta.TerracottaState
import com.movtery.zalithlauncher.ui.base.BaseScreen
import com.movtery.zalithlauncher.ui.components.AnimatedColumn
import com.movtery.zalithlauncher.ui.components.animated
import com.movtery.zalithlauncher.ui.components.verticalScrollWithBar
import com.movtery.zalithlauncher.ui.screens.NestedNavKey
import com.movtery.zalithlauncher.ui.screens.NormalNavKey
import com.movtery.zalithlauncher.ui.screens.TitledNavKey
import com.movtery.zalithlauncher.ui.screens.content.versions.layouts.VersionChunkBackground
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "CoopScreen"

/**
 * 联机房间：房主开一间，客人用一条链接或一个房间号进来。
 *
 * 网络部分一点都不新写：房间号、虚拟局域网、NAT 穿透都在 [Terracotta] 里，这一页
 * 只是把"房间号 + 游戏端口"打包成一条能发出去的邀请，并把 [CoopSession] 的状态
 * 显示出来。状态规则本身在 `game/coop/CoopSession.kt`，有测试。
 */
@Composable
fun CoopScreen(
    mainScreenKey: TitledNavKey?,
    versionsScreenKey: TitledNavKey?,
    version: Version,
    backToMainScreen: () -> Unit
) {
    if (!version.isValid()) {
        backToMainScreen()
        return
    }

    val context = LocalContext.current
    val terracottaState by Terracotta.state.collectAsStateWithLifecycle()
    var session by remember { mutableStateOf<CoopSession>(CoopSession.Idle) }
    var joinText by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf(CoopInvite.DEFAULT_PORT.toString()) }
    var message by remember { mutableStateOf<String?>(null) }

    // 这个版本的信息：房主开房时放进邀请（只有版本号和加载器），客人加入前拿来和邀请比对
    val local = remember(version) {
        val info = version.getVersionInfo()
        val primary = info?.primaryLoader
        CoopCompatibility.Local(
            minecraft = info?.minecraftVersion.orEmpty(),
            loader = if (info == null) "" else (primary?.loader?.name?.lowercase() ?: CoopCompatibility.VANILLA),
            loaderVersion = primary?.version.orEmpty()
        )
    }

    // 模组指纹：默认不带。只在用户勾选后才写进邀请，界面上会先写出"将要发出去的内容"。
    // 读取失败、读不全、有任何一项缺 id 或版本，就当作不知道，邀请里也就不带。
    var includeMods by remember(version) { mutableStateOf(false) }
    var modsRead by remember(version) { mutableStateOf(false) }
    var modFingerprint by remember(version) { mutableStateOf<CoopMods.Fingerprint>(CoopMods.Fingerprint.Unknown) }
    LaunchedEffect(version) {
        val fingerprint = withContext(Dispatchers.IO) {
            runCatching {
                val modsDir = VersionFolders.MOD.getDir(version.getGameDir())
                // 目录里启用的模组文件个数：读到的条数必须和它一致，
                // 否则就是有文件没读出来（读不出来时扫描器会标成 notMod），这种情况不给指纹
                val enabledFiles = modsDir.listFiles()
                    ?.count { it.isFile && it.isEnabled() }
                val scanned = AllModReader(modsDir).readAllLocals(readIcons = false)
                    .filter { it.file.isEnabled() }
                val complete = enabledFiles != null && scanned.none { it.notMod }
                CoopMods.fingerprint(
                    entries = scanned.filter { !it.notMod }.map { CoopMods.Entry(it.id, it.version.orEmpty()) },
                    readable = complete,
                    enabledFiles = enabledFiles
                )
            }.getOrNull() ?: CoopMods.Fingerprint.Unknown
        }
        modFingerprint = fingerprint
        modsRead = true
    }

    // 房主点了"开一间"之后，房间号要等 Terracotta 报回来才算数：
    // 在那之前没有邀请可显示，所以只记一个"正在等"，不编一个假的房间号。
    var hostingPending by remember { mutableStateOf(false) }
    val hostState = terracottaState
    if (hostingPending && hostState is TerracottaState.HostOK) {
        val code = hostState.code
        if (!code.isNullOrBlank()) {
            // 端口用玩家填的那个：HostOK 里的 port 是虚拟局域网自己的端口，
            // 不是游戏端口。游戏端口来自"对局域网开放"时游戏报出来的数字。
            val invite = CoopInvite(
                room = code,
                port = portText.toIntOrNull() ?: CoopInvite.DEFAULT_PORT,
                minecraft = CoopInvite.cleanTag(local.minecraft),
                loader = CoopInvite.cleanTag(local.loader),
                loaderVersion = CoopInvite.cleanTag(local.loaderVersion),
                mods = CoopMods.countParam(if (includeMods) modFingerprint else CoopMods.Fingerprint.Unknown),
                modHash = CoopMods.hashParam(if (includeMods) modFingerprint else CoopMods.Fingerprint.Unknown)
            )
            if (invite.isValid) {
                session = CoopSession.host(invite)
                hostingPending = false
            }
        }
    }

    BaseScreen(
        levels1 = listOf(Pair(NestedNavKey.VersionSettings::class.java, mainScreenKey)),
        Triple(NormalNavKey.Versions.Coop, versionsScreenKey, false)
    ) { isVisible ->
        AnimatedColumn(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScrollWithBar(state = rememberScrollState())
                .padding(all = 12.dp),
            isVisible = isVisible
        ) {
            AnimatedItem { ctx ->
                VersionChunkBackground(
                    modifier = Modifier.animated(ctx),
                    paddingValues = PaddingValues(all = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text = stringResource(R.string.coop_title),
                            style = MaterialTheme.typography.labelLarge
                        )

                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            value = portText,
                            onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text(stringResource(R.string.coop_port_label)) },
                            singleLine = true
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = includeMods,
                                enabled = modsRead && modFingerprint is CoopMods.Fingerprint.Known,
                                onCheckedChange = { includeMods = it }
                            )
                            Text(
                                text = stringResource(R.string.coop_mods_include),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        // 先写清楚将要发出去的东西：只有数量和指纹，没有名字、文件名、路径
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            text = when {
                                modFingerprint is CoopMods.Fingerprint.Known -> stringResource(
                                    R.string.coop_mods_preview,
                                    (modFingerprint as CoopMods.Fingerprint.Known).count,
                                    (modFingerprint as CoopMods.Fingerprint.Known).hash
                                )
                                modsRead -> stringResource(R.string.coop_mods_unreadable)
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            enabled = session is CoopSession.Idle || session is CoopSession.Ended,
                            onClick = {
                                message = null
                                hostingPending = true
                                runCatching {
                                    Terracotta.setWaiting(true)
                                    Terracotta.setScanning(null, null, null)
                                }.onFailure {
                                    Logger.warning(TAG, "Could not start hosting", it)
                                    hostingPending = false
                                    message = context.getString(R.string.coop_needs_terracotta)
                                }
                            }
                        ) {
                            Text(text = stringResource(R.string.coop_host))
                        }

                        OutlinedTextField(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            value = joinText,
                            onValueChange = { joinText = it },
                            label = { Text(stringResource(R.string.coop_join_hint)) },
                            singleLine = true
                        )

                        // 只是提示：不拦着，不改设置，不装任何东西。信息不全就说"不知道"。
                        val parsedInvite = CoopInvite.parse(joinText)
                        if (parsedInvite != null) {
                            CompatibilityHint(CoopCompatibility.check(parsedInvite, local, modFingerprint))
                        }

                        OutlinedButton(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            onClick = {
                                message = null
                                val invite = CoopInvite.parse(joinText)
                                    ?: CoopInvite(room = joinText.trim(), port = portText.toIntOrNull() ?: CoopInvite.DEFAULT_PORT)
                                if (!invite.isValid) {
                                    session = CoopSession.Ended(CoopSession.EndReason.COULD_NOT_CONNECT)
                                    message = context.getString(R.string.coop_could_not_connect)
                                } else {
                                    session = CoopSession.join(invite)
                                    val joined = runCatching {
                                        Terracotta.setWaiting(true)
                                        Terracotta.setGuesting(invite.room, null, null)
                                    }.getOrDefault(false)
                                    if (!joined) {
                                        session = CoopSession.failed(session)
                                        message = context.getString(R.string.coop_needs_terracotta)
                                    }
                                }
                            }
                        ) {
                            Text(text = stringResource(R.string.coop_join))
                        }
                    }
                }
            }

            AnimatedItem { ctx ->
                VersionChunkBackground(
                    modifier = Modifier.animated(ctx),
                    paddingValues = PaddingValues(all = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val hosting = session as? CoopSession.Hosting
                        if (hosting != null) {
                            Text(
                                text = stringResource(R.string.coop_code_label) + ": " + hosting.invite.typeable(),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                text = hosting.invite.toUri(),
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (hosting.invite.hasMetadata) {
                                Text(
                                    text = stringResource(
                                        R.string.coop_compat_shared,
                                        hosting.invite.minecraft.ifEmpty { "?" },
                                        loaderLabel(hosting.invite.loader)
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, hosting.invite.toUri())
                                    }
                                    context.startActivity(Intent.createChooser(send, null))
                                }
                            ) {
                                Text(text = stringResource(R.string.coop_share))
                            }
                        } else if (hostingPending) {
                            Text(
                                text = stringResource(R.string.coop_waiting),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }

                        when (session) {
                            is CoopSession.Joining -> Text(
                                text = stringResource(R.string.coop_waiting),
                                style = MaterialTheme.typography.bodyMedium
                            )

                            is CoopSession.Connected -> Text(
                                text = stringResource(R.string.coop_connected),
                                style = MaterialTheme.typography.bodyMedium
                            )

                            is CoopSession.Ended -> Text(
                                text = when ((session as CoopSession.Ended).reason) {
                                    CoopSession.EndReason.HOST_LEFT -> stringResource(R.string.coop_host_left)
                                    else -> stringResource(R.string.coop_could_not_connect)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )

                            else -> Unit
                        }

                        message?.let { text ->
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        if (CoopSession.isLive(session)) {
                            OutlinedButton(
                                onClick = {
                                    val wasHost = (session as? CoopSession.Hosting) != null
                                    runCatching { Terracotta.setWaiting(true) }
                                    session = CoopSession.leave(session, isHost = wasHost)
                                }
                            ) {
                                Text(text = stringResource(R.string.coop_leave))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun loaderLabel(id: String): String = when {
    id.isEmpty() -> "?"
    id == CoopCompatibility.VANILLA -> stringResource(R.string.coop_compat_no_loader)
    else -> id.replaceFirstChar { it.uppercase() }
}

/**
 * 加入前的版本提示。只说明差别和可以怎么办，不会替用户做任何事。
 */
@Composable
private fun CompatibilityHint(report: CoopCompatibility.Report) {
    val color = when (report.level) {
        CoopCompatibility.Level.MISMATCH -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        when (report.level) {
            CoopCompatibility.Level.UNKNOWN ->
                Text(stringResource(R.string.coop_compat_unknown), style = MaterialTheme.typography.labelSmall, color = color)
            CoopCompatibility.Level.OK ->
                Text(
                    stringResource(
                        if (report.notCompared.isEmpty()) R.string.coop_compat_ok else R.string.coop_compat_ok_partial
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = color
                )
            else -> report.issues.forEach { issue ->
                val text = when (issue) {
                    is CoopCompatibility.Issue.Minecraft ->
                        stringResource(R.string.coop_compat_mc, issue.host, issue.mine)
                    is CoopCompatibility.Issue.Loader ->
                        stringResource(R.string.coop_compat_loader, loaderLabel(issue.host), loaderLabel(issue.mine))
                    is CoopCompatibility.Issue.LoaderVersion ->
                        stringResource(R.string.coop_compat_loader_version, issue.host, issue.mine)
                    is CoopCompatibility.Issue.ExtraLoader ->
                        stringResource(R.string.coop_compat_extra_loader, loaderLabel(issue.mine))
                }
                Text(text, style = MaterialTheme.typography.labelSmall, color = color)
            }
        }
        // 模组只比集合：一致、不一致、不知道。不一致时也说不出差在哪，这里就不假装知道
        Text(
            stringResource(
                when (report.mods) {
                    CoopMods.Comparison.SAME -> R.string.coop_mods_same
                    CoopMods.Comparison.DIFFERENT -> R.string.coop_mods_different
                    CoopMods.Comparison.UNKNOWN -> R.string.coop_mods_unknown
                }
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (report.level == CoopCompatibility.Level.MISMATCH || report.level == CoopCompatibility.Level.NOTE) {
            Text(
                stringResource(R.string.coop_compat_only_a_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
