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

package com.movtery.zalithlauncher.game.coop

/**
 * 进房间之前的兼容性提示：房主的版本和你这边选的版本对不对得上。
 *
 * 只给提示，不拦着：任何时候都还能直接加入，这一层不改设置、不装东西。
 * 邀请里没带的信息（旧邀请、房主没填）算"不知道"，绝不当成"不一样"。
 * 纯逻辑，不依赖 Android，所以能在 JVM 上测。
 */
object CoopCompatibility {

    /** 你这边这个版本的信息；空字符串 = 不知道 */
    data class Local(
        val minecraft: String = "",
        val loader: String = "",
        val loaderVersion: String = ""
    )

    enum class Level {
        /** 没有任何可比的信息 */
        UNKNOWN,

        /** 能比的都一样 */
        OK,

        /** 有差别，但不一定进不去 */
        NOTE,

        /** 大概率进不去 */
        MISMATCH
    }

    sealed interface Issue {
        /** Minecraft 版本不一样（进不去） */
        data class Minecraft(val host: String, val mine: String) : Issue

        /** 房主用了加载器，你这边是别的或者没有（进不去） */
        data class Loader(val host: String, val mine: String) : Issue

        /** 加载器一样，但版本号不一样（不一定有问题） */
        data class LoaderVersion(val host: String, val mine: String) : Issue

        /** 房主是纯净版，你装了加载器（通常能进，但模组改了东西的话可能不行） */
        data class ExtraLoader(val mine: String) : Issue
    }

    data class Report(
        val level: Level,
        val issues: List<Issue>,
        /** 因为缺信息而没比的项：`minecraft`、`loader`、`mods` */
        val notCompared: List<String>,
        /** 模组集合的比较结果；只回答一致、不一致、不知道 */
        val mods: CoopMods.Comparison = CoopMods.Comparison.UNKNOWN
    )

    private fun norm(value: String) = value.trim().lowercase()

    fun check(
        invite: CoopInvite,
        local: Local?,
        guestMods: CoopMods.Fingerprint = CoopMods.Fingerprint.Unknown
    ): Report {
        val issues = ArrayList<Issue>()
        val notCompared = ArrayList<String>()

        val hostMc = norm(invite.minecraft)
        val myMc = norm(local?.minecraft.orEmpty())
        if (hostMc.isEmpty() || myMc.isEmpty()) {
            notCompared += "minecraft"
        } else if (hostMc != myMc) {
            issues += Issue.Minecraft(invite.minecraft.trim(), local!!.minecraft.trim())
        }

        val hostLoader = norm(invite.loader)
        val myLoader = norm(local?.loader.orEmpty())
        if (hostLoader.isEmpty() || myLoader.isEmpty()) {
            notCompared += "loader"
        } else if (hostLoader == VANILLA) {
            if (myLoader != VANILLA) issues += Issue.ExtraLoader(local!!.loader.trim())
        } else if (hostLoader != myLoader) {
            issues += Issue.Loader(invite.loader.trim(), local!!.loader.trim())
        } else {
            val hostLv = norm(invite.loaderVersion)
            val myLv = norm(local?.loaderVersion.orEmpty())
            if (hostLv.isNotEmpty() && myLv.isNotEmpty() && hostLv != myLv) {
                issues += Issue.LoaderVersion(invite.loaderVersion.trim(), local!!.loaderVersion.trim())
            }
        }

        // 模组只比集合：房主没带、或自己读不出来，就是不知道，绝不当成"不一样"
        val hostMods = CoopMods.parse(invite.mods, invite.modHash)
        val modsComparison = CoopMods.compare(hostMods, guestMods)
        if (modsComparison == CoopMods.Comparison.UNKNOWN) notCompared += "mods"

        val hard = issues.any { it is Issue.Minecraft || it is Issue.Loader }
        val level = when {
            hard -> Level.MISMATCH
            issues.isNotEmpty() -> Level.NOTE
            notCompared.contains("minecraft") && notCompared.contains("loader") -> Level.UNKNOWN
            else -> Level.OK
        }
        return Report(level, issues, notCompared, modsComparison)
    }

    const val VANILLA = "vanilla"
}
