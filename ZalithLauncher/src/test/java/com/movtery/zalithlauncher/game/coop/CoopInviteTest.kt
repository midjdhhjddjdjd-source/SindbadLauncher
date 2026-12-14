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

import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import org.junit.Test

/**
 * 邀请的编解码和联机状态的转移规则。
 */
class CoopInviteTest {

    @Test
    fun anInviteSurvivesTheRoundTrip() {
        val invite = CoopInvite(room = "ABC-DEF-GHI", port = 25566, hostName = "موزة")
        val back = CoopInvite.parse(invite.toUri())
        assertEquals(invite.room, back?.room)
        assertEquals(invite.port, back?.port)
        assertEquals(invite.hostName, back?.hostName)
    }

    @Test
    fun theDefaultPortIsTheMinecraftOne() {
        assertEquals(25565, CoopInvite(room = "ROOM").port)
        val back = CoopInvite.parse("sindbad://coop?room=ROOM")
        assertEquals(25565, back?.port)
    }

    @Test
    fun aPortOutsideTheRangeIsRefused() {
        assertFalse(CoopInvite(room = "ROOM", port = 0).isValid)
        assertFalse(CoopInvite(room = "ROOM", port = 70000).isValid)
        assertNull(CoopInvite.parse("sindbad://coop?room=ROOM&port=70000"))
        assertNull(CoopInvite.parse("sindbad://coop?room=ROOM&port=0"))
    }

    @Test
    fun aFutureFormatVersionIsRefusedRatherThanGuessedAt() {
        assertNull(CoopInvite.parse("sindbad://coop?v=99&room=ROOM"))
    }

    @Test
    fun aRoomCodeWithUrlBreakingCharactersIsRefused() {
        assertFalse(CoopInvite(room = "AB CD").isValid)
        assertFalse(CoopInvite(room = "AB&CD").isValid)
        assertFalse(CoopInvite(room = "").isValid)
        assertNull(CoopInvite.parse("sindbad://coop?room="))
    }

    @Test
    fun anythingThatIsNotAnInviteIsNotParsed() {
        assertNull(CoopInvite.parse(null))
        assertNull(CoopInvite.parse(""))
        assertNull(CoopInvite.parse("https://example.com/?room=ROOM"))
        assertNull(CoopInvite.parse("ROOM-CODE-ONLY"))
    }

    @Test
    fun theTypeableFormIsJustTheRoomCode() {
        assertEquals("ABC-DEF", CoopInvite(room = "ABC-DEF").typeable())
    }
}

/**
 * 联机状态：房主走、客人走、连不上，各自的结果。
 */
class CoopSessionTest {

    private val invite = CoopInvite(room = "ROOM", port = 25565)

    @Test
    fun hostingStartsAHostedSession() {
        val session = CoopSession.host(invite)
        assertTrue(session is CoopSession.Hosting)
        assertTrue(CoopSession.isLive(session))
    }

    @Test
    fun anInvalidInviteNeverStartsConnecting() {
        val session = CoopSession.join(CoopInvite(room = "", port = 25565))
        assertTrue(session is CoopSession.Ended)
        assertEquals(CoopSession.EndReason.COULD_NOT_CONNECT, (session as CoopSession.Ended).reason)
        assertFalse(CoopSession.isLive(session))
    }

    @Test
    fun aJoiningSessionBecomesAConnectedGuest() {
        val connected = CoopSession.connected(CoopSession.join(invite))
        assertTrue(connected is CoopSession.Connected)
        assertFalse((connected as CoopSession.Connected).isHost)
    }

    @Test
    fun theHostLeavingEndsTheSessionForEveryone() {
        val connected = CoopSession.connected(CoopSession.host(invite))
        val ended = CoopSession.leave(connected, isHost = true)
        assertEquals(CoopSession.EndReason.HOST_LEFT, (ended as CoopSession.Ended).reason)
        assertFalse(CoopSession.isLive(ended))
    }

    @Test
    fun aGuestLeavingDoesNotEndTheHostsSession() {
        val hosting = CoopSession.guestJoined(CoopSession.host(invite))
        assertEquals(1, (hosting as CoopSession.Hosting).guests)
        val afterLeave = CoopSession.leave(hosting, isHost = false)
        assertTrue(afterLeave is CoopSession.Hosting)
        assertEquals(0, (afterLeave as CoopSession.Hosting).guests)
    }

    @Test
    fun aGuestLeavingEndsOnlyTheirOwnSession() {
        val guest = CoopSession.connected(CoopSession.join(invite))
        val ended = CoopSession.leave(guest, isHost = false)
        assertEquals(CoopSession.EndReason.GUEST_LEFT, (ended as CoopSession.Ended).reason)
    }

    @Test
    fun aFailedConnectionEndsTheSessionInsteadOfRetrying() {
        val failed = CoopSession.failed(CoopSession.join(invite))
        assertEquals(CoopSession.EndReason.COULD_NOT_CONNECT, (failed as CoopSession.Ended).reason)
        // 再调一次不会把已结束的状态变回进行中
        assertEquals(failed, CoopSession.failed(failed))
    }

    @Test
    fun anEndedSessionIsNotLive() {
        assertFalse(CoopSession.isLive(CoopSession.Ended(CoopSession.EndReason.HOST_LEFT)))
        assertFalse(CoopSession.isLive(CoopSession.Idle))
    }
}
