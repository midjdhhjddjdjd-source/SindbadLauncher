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
 * along with this program. If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.launch

import android.content.Context
import com.movtery.zalithlauncher.R
import com.movtery.zalithlauncher.game.renderer.RendererPreflight
import com.movtery.zalithlauncher.game.versioninfo.models.AssetIndexJson
import com.movtery.zalithlauncher.game.versioninfo.models.GameManifest
import com.movtery.zalithlauncher.utils.GSON
import com.movtery.zalithlauncher.utils.logging.Logger
import java.io.File

private const val TAG = "AssetPreflight"

/**
 * 启动前清点这个版本要用的资产。
 *
 * 资产不全的时候，游戏自己会在运行中边跑边下，下不动就抛 DownloadFailedException，
 * 用户看到的是一次闪退，真正的原因只留在日志的一行资源地址里。这里先数一遍，
 * 缺多少写清楚，再让用户自己决定。
 *
 * 只数文件在不在，不校验内容：三千个对象逐个算 SHA-1 会把启动拖慢，而这里要回答的
 * 问题是"会不会缺"，不是"有没有坏"。已经存在但内容坏掉的文件，游戏自己的校验会处理。
 *
 * 不拦启动：资产是能补的，补的动作是游戏做的；拦下来只会把一个本来能跑起来的启动挡掉。
 * 同一次缺失只说一次，见 [RendererPreflight.shouldShowOnce]。
 */
object AssetPreflight {

    fun check(
        context: Context,
        versionName: String,
        gameManifest: GameManifest,
        assetsHome: File,
    ): List<RendererPreflight.Problem> {
        val indexId = gameManifest.assetIndex?.id ?: return emptyList()
        val indexFile = File(File(assetsHome, "indexes"), "$indexId.json")

        if (!indexFile.isFile) {
            return listOf(
                problem(
                    context = context,
                    versionName = versionName,
                    indexId = indexId,
                    reason = "index-missing",
                    body = context.getString(
                        R.string.preflight_assets_index_missing_body,
                        versionName,
                        indexFile.absolutePath,
                    ),
                    onceKey = "assets-index:$versionName:$indexId",
                )
            )
        }

        val index = runCatching {
            indexFile.reader(Charsets.UTF_8).use { reader ->
                GSON.fromJson(reader, AssetIndexJson::class.java)
            }
        }.getOrNull()
        if (index == null) {
            return listOf(
                problem(
                    context = context,
                    versionName = versionName,
                    indexId = indexId,
                    reason = "index-unreadable",
                    body = context.getString(
                        R.string.preflight_assets_index_missing_body,
                        versionName,
                        indexFile.absolutePath,
                    ),
                    onceKey = "assets-index:$versionName:$indexId",
                )
            )
        }

        // virtual / map_to_resources 的版本把对象摊到别的目录里，路径规则不一样。
        // 这两类只出现在很老的版本上，这里不按 objects 目录去数，免得报一个假数字。
        if (index.isVirtual || index.isMapToResources) return emptyList()

        val objects = index.objects ?: return emptyList()
        if (objects.isEmpty()) return emptyList()

        val objectsHome = File(assetsHome, "objects")
        val missing = objects.values.count { info ->
            val hash = info.hash
            hash == null || hash.length < 2 || !File(objectsHome, "${hash.substring(0, 2)}/$hash").isFile
        }
        if (missing == 0) {
            Logger.info(TAG, "ASSETS-OK index=$indexId objects=${objects.size}")
            return emptyList()
        }

        return listOf(
            problem(
                context = context,
                versionName = versionName,
                indexId = indexId,
                reason = "objects-missing=$missing/${objects.size}",
                body = context.getString(
                    R.string.preflight_assets_objects_body,
                    versionName,
                    missing,
                    objects.size,
                ),
                onceKey = "assets-objects:$versionName:$indexId",
            )
        )
    }

    private fun problem(
        context: Context,
        versionName: String,
        indexId: String,
        reason: String,
        body: String,
        onceKey: String,
    ) = RendererPreflight.Problem(
        level = RendererPreflight.Level.WARN,
        title = context.getString(R.string.preflight_assets_title),
        message = body,
        logLine = "PREFLIGHT-WARN assets $reason version=$versionName index=$indexId",
        onceKey = onceKey,
    )
}
