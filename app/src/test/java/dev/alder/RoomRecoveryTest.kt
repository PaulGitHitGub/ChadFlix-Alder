package dev.alder

import org.junit.Assert.*
import org.junit.Test

internal class RoomRecoveryTest : RoomFixture() {
    @Test fun invalidInputsDoNotThrowOrOpen() {
        room.join("Admin", "0042")
        join()
        assertEquals(listOf("badName"), closes)
        assertTrue(links.isEmpty())
    }

    @Test fun shortCodeDoesNotAttemptAPost() {
        room.join("Jo", "004")
        assertEquals(listOf("invalid"), closes)
        assertTrue(links.isEmpty())
    }

    @Test fun invalidHostDoesNotAttemptAPost() {
        room.host("👨‍👩‍👧", "tt1234567", 80000, value(6), value(7, 32))
        assertEquals(listOf("badName"), closes)
        assertTrue(links.isEmpty())
    }

    @Test fun invalidCommandsFailClosedAndCountersAcceptInts() {
        join()
        link.online()
        join()
        assertEquals(1, links.size)
        assertNull(room.command("SEEK", "g" to 1, "rev" to 1, "term" to 1, "media" to "bad"))
        assertNull(room.command("UNKNOWN"))
        assertEquals(1L, room.command("SEEK", "g" to 1, "rev" to 1, "term" to 1, "media" to 600))
    }

    @Test fun earlyLeaveFollowsAttachEvenBeforeWelcome() {
        join()
        link.grant()
        room.leave()
        assertEquals(listOf("ATTACH", "LEAVE"), link.sent.map { it.getString("type") })
        assertEquals(listOf("left"), closes)
    }

    @Test fun hardExpiryDoesNotNeedAnotherFrame() {
        join()
        link.grant()
        link.receive("WELCOME", """"member":1,"resume":"${value(5)}","until":3000,"nextId":1""")
        link.view()
        repeat(3) { if (it > 0) tick(150); link.pong() }
        assertNotNull(room.snapshot)
        tick(1200)
        assertEquals(listOf("expired"), closes)
        assertTrue(link.stopped && jobs.isEmpty())
    }

    @Test fun titleInvalidatesViewBeforeTheNextState() {
        join()
        link.online()
        link.receive("TITLE", """"movie":"tt1234567","g":2,"duration":80000,"salt":"${value(6)}","check":"${value(7,32)}"""")
        assertNull(room.snapshot)
        assertNull(room.lobby)
    }

    @Test fun throttledRefreshRetriesOnceAndKeepsTheSeat() {
        join()
        link.online()
        room.requestSnapshot()
        link.receive("ERROR", """"id":1,"reason":"throttled","retryMs":1000""")
        tick(999)
        assertEquals(1, link.sent.count { it.getString("type") == "SNAPSHOT" })
        tick(1)
        assertEquals(2, link.sent.count { it.getString("type") == "SNAPSHOT" })
        link.view()
        tick(4000)
        assertNotNull(room.snapshot)
        assertFalse(link.stopped)
    }

    @Test fun clockJumpResamplesOnTheSameSocketAndCancelsTheOldHeartbeat() {
        join()
        link.online()
        val view = room.snapshot!!
        val offset = 1900L
        fun reply() {
            val a = link.sent.last().getLong("a")
            link.receive("PONG", """"a":$a,"b":${a + offset},"c":${a + offset},"rev":1""")
        }
        repeat(4) { tick(15000); reply() }
        assertFalse(view.clock.ready)
        tick(1)
        repeat(5) { if (it > 0) tick(150); reply() }
        assertTrue(view.clock.ready)
        assertSame(view.clock, room.snapshot!!.clock)
        assertEquals(time + offset, view.clock.serverTime(time))
        tick(15000)
        assertEquals(15, link.sent.count { it.getString("type") == "PING" })
        assertFalse(link.stopped)
        assertEquals(1, links.size)
    }
}
