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

package com.movtery.zalithlauncher.ui.screens.content.settings

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.path.PathManager
import com.movtery.zalithlauncher.ui.base.BaseScreen
import com.movtery.zalithlauncher.ui.components.AnimatedLazyColumn
import com.movtery.zalithlauncher.ui.components.animated
import com.movtery.zalithlauncher.ui.screens.NestedNavKey
import com.movtery.zalithlauncher.ui.screens.NormalNavKey
import com.movtery.zalithlauncher.ui.screens.TitledNavKey
import com.movtery.zalithlauncher.ui.screens.content.settings.layouts.CardPosition
import com.movtery.zalithlauncher.ui.screens.content.settings.layouts.SettingsCard
import com.movtery.zalithlauncher.ui.screens.content.settings.layouts.SettingsCardColumn
import com.movtery.zalithlauncher.utils.logging.Logger

private const val TAG = "HorizonEngineScreen"

/**
 * Horizon 引擎入口（实验性）。
 *
 * Horizon-Android（MIT）是另一套引擎：它自己跑 Minecraft，不吃 Java、不吃 Fabric/Forge 模组。
 * 这里只是把它作为第二个引擎启动，Java 启动路径一点没动。
 */
@Composable
fun HorizonEngineScreen(
    key: NestedNavKey.Settings,
    settingsScreenKey: TitledNavKey?,
    mainScreenKey: TitledNavKey?
) {
    BaseScreen(
        Triple(key, mainScreenKey, false),
        Triple(NormalNavKey.Settings.HorizonEngine, settingsScreenKey, false)
    ) { isVisible ->
        val context = LocalContext.current
        // 上游引擎要求 Android 9（API 28）及以上，arm64 才有 .hmod 运行时
        val supported = Build.SUPPORTED_ABIS.contains("arm64-v8a") &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

        AnimatedLazyColumn(
            modifier = Modifier.fillMaxSize(),
            isVisible = isVisible,
            contentPadding = PaddingValues(all = 12.dp)
        ) {
            animatedItem { ctx ->
                SettingsCardColumn(modifier = Modifier.animated(ctx)) {
                    SettingsCard(
                        position = CardPosition.Single,
                        title = stringResource(R.string.horizon_open_title),
                        summary = if (supported) {
                            stringResource(R.string.horizon_open_summary)
                        } else {
                            if (Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
                                stringResource(R.string.horizon_unsupported_android)
                            } else {
                                stringResource(R.string.horizon_unsupported_abi)
                            }
                        },
                        enabled = supported,
                        onClick = {
                            runCatching {
                                val intent = Intent().apply {
                                    setClassName(
                                        context.packageName,
                                        "dev.horizon.android.HorizonActivity"
                                    )
                                    //把启动器的游戏目录交给引擎，让它和 Java 那边看到同一个位置
                                    putExtra("zalith.gameDir", PathManager.DIR_GAME.absolutePath)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }.onFailure {
                                Logger.error(TAG, "Could not start the Horizon engine", it)
                            }
                        }
                    )
                }
            }

            animatedItem { ctx ->
                Text(
                    modifier = Modifier
                        .animated(ctx)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    text = stringResource(R.string.horizon_limits),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            animatedItem { ctx ->
                Column(
                    modifier = Modifier
                        .animated(ctx)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.horizon_credit_title),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = stringResource(R.string.horizon_credit_body),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
