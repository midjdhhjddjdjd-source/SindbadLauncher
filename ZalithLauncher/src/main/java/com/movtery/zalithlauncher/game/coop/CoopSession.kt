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
 * 一局联机的状态。
 *
 * 状态机写成纯函数，是因为联机最难受的 bug 都出在状态上：房主走了但界面还显示
 * "已连接"、断线之后偷偷重连进了别人的房间、客人退出把房主的房间也关掉。
 * 这些在这里都变成一条条转移规则，而不是散在界面里的 if。
 */
sealed interface CoopSession {

    /** 什么也没发生 */
    data object Idle : CoopSession

    /** 我是房主，等别人进来 */
    data class Hosting(val invite: CoopInvite, val guests: Int = 0) : CoopSession

    /** 我是客人，正在连 */
    data class Joining(val invite: CoopInvite) : CoopSession

    /** 连上了 */
    data class Connected(val invite: CoopInvite, val isHost: Boolean) : CoopSession

    /** 结束了，带原因 */
    data class Ended(val reason: EndReason) : CoopSession

    enum class EndReason {
        /** 房主离开，整个房间结束 */
        HOST_LEFT,

        /** 我这个客人自己退出的 */
        GUEST_LEFT,

        /** 房间号无效或者连不上 */
        COULD_NOT_CONNECT
    }

    companion object {
        /**
         * 开一个房间。房主状态带着邀请，界面直接把它显示成码和二维码。
         */
        fun host(invite: CoopInvite): CoopSession =
            if (invite.isValid) Hosting(invite) else Ended(EndReason.COULD_NOT_CONNECT)

        /**
         * 拿一个邀请去连。邀请本身不合法就不发网络请求。
         */
        fun join(invite: CoopInvite): CoopSession =
            if (invite.isValid) Joining(invite) else Ended(EndReason.COULD_NOT_CONNECT)

        /**
         * 连上了。
         */
        fun connected(session: CoopSession): CoopSession = when (session) {
            is Hosting -> Connected(session.invite, isHost = true)
            is Joining -> Connected(session.invite, isHost = false)
            else -> session
        }

        /**
         * 有人进来了：只有房主的房间会变，客人的人数对客人自己没意义。
         */
        fun guestJoined(session: CoopSession): CoopSession = when (session) {
            is Hosting -> session.copy(guests = session.guests + 1)
            else -> session
        }

        /**
         * 有人走了。
         *
         * - 房主走：整局结束，[EndReason.HOST_LEFT]。
         * - 客人走：房主和其他客人不受影响。
         * - 我自己是客人并退出：只影响我自己。
         */
        fun leave(session: CoopSession, isHost: Boolean): CoopSession = when {
            isHost && session !is Idle -> Ended(EndReason.HOST_LEFT)
            session is Connected && !session.isHost -> Ended(EndReason.GUEST_LEFT)
            session is Joining -> Ended(EndReason.GUEST_LEFT)
            session is Hosting -> session.copy(guests = (session.guests - 1).coerceAtLeast(0))
            else -> session
        }

        /**
         * 连接失败。
         *
         * 故意不重试：重试会把"房间号已经过期"变成"转圈半分钟然后失败"，而玩家需要
         * 马上知道是码不对还是房主不在了。
         */
        fun failed(session: CoopSession): CoopSession = when (session) {
            is Hosting, is Joining -> Ended(EndReason.COULD_NOT_CONNECT)
            else -> session
        }

        /** 能不能显示"已连接" */
        fun isLive(session: CoopSession): Boolean =
            session is Hosting || session is Joining || session is Connected
    }
}
