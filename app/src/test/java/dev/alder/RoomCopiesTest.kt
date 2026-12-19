package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Level 5 on the session: a guest's cuts go to the host's TV, and a guest none of whose copies match waits for a switch. */
internal class RoomCopiesTest : RoomFixture() {
    private val movie = "tt1234567"
    private val row = Stream("[RD+] 1080p", "", "https://fixture.invalid/a.mkv", emptyMap(), 0, null, null)
    private fun copy(t: RoomTiming) = RoomIdentity.Copy(movie, row, t, ByteArray(0), ByteArray(16), "c", null)
    private val other = RoomTiming(90000, 25000)
    private fun copies() = link.sent.filter { it.getString("type") == "COPIES" }

    private fun guest(level: Int = 5, g: Int = 1, timing: RoomTiming = RoomTiming(80000, 23976), mode: String = "lobby") {
        link.receive("TITLE", """"movie":"$movie","g":$g,"duration":${timing.duration},"fpsMilli":${timing.fpsMilli}""")
        link.receive("HOST", """"member":2,"term":1,"previous":2,"until":0""")
        link.receive("PEOPLE", """"g":$g,"seq":${4 + g},"members":[[1,"Jo","checking",false,false],[2,"Jo","fileReady",true,false]]""")
        link.receive("STATE", """"g":$g,"rev":$g,"mode":"$mode","at":0,"media":0,"until":80000,"actor":2,"cause":"create"""")
        assertEquals(level >= 5, room.wireLevel >= 5)
    }
    private fun online(level: Int = 5) {
        join()
        link.level = level
        link.online()
        guest(level)
    }
    // The wait outlasts a heartbeat: the room answers this TV's probes as it waits.
    private fun waitAnswering(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(1000L, left)
            tick(step)
            left -= step
            if (link.sent.any { it.getString("type") == "PING" }) link.pong()
        }
    }
    private fun ack(m: JSONObject) = link.receive("ACK", """"id":${m.getLong("id")}""")

    @Test fun aGuestWithNoCopyOfTheHostsCutTellsTheHostsTvAndWaitsForASwitch() {
        online()
        room.copies = movie to listOf(copy(other))
        room.matchGuest(room.snapshot!!, listOf(row), 0, null, { it.run() }) { fail() }
        tick()
        val sent = copies().single()
        assertEquals(1L, sent.getLong("g"))
        assertEquals("[[90000,25000,1]]", sent.getJSONArray("copies").toString())
        ack(sent)
        assertTrue(room.awaitingCut && closes.isEmpty())
        waitAnswering(RoomSession.SWITCH_WAIT - 1)
        assertTrue(closes.isEmpty() && !link.stopped && links.size == 1)
        tick(1)
        assertEquals(listOf("noMatch"), closes)
        assertEquals("LEAVE", link.sent.last().getString("type"))
    }

    @Test fun aHostTvThatTakesNoCutsMeansCantPlayAtOnce() {
        online()
        room.copies = movie to listOf(copy(other))
        room.matchGuest(room.snapshot!!, listOf(row), 0, null, { it.run() }) { fail() }
        tick()
        link.receive("ERROR", """"reason":"unavailable","retryMs":0,"id":${copies().single().getLong("id")}""")
        assertEquals(listOf("noMatch"), closes)
    }

    @Test fun copiesRefusedForComingTooOftenKeepTheWait() {
        online()
        room.copies = movie to listOf(copy(other))
        room.matchGuest(room.snapshot!!, listOf(row), 0, null, { it.run() }) { fail() }
        tick()
        link.receive("ERROR", """"reason":"throttled","retryMs":1000,"id":${copies().single().getLong("id")}""")
        assertTrue(room.awaitingCut && closes.isEmpty())
        waitAnswering(RoomSession.SWITCH_WAIT)
        assertEquals(listOf("noMatch"), closes)
    }

    @Test fun nothingReadOrAnOlderServiceIsCantPlayAtOnceAndSaysNothing() {
        online()
        room.matchGuest(room.snapshot!!, emptyList(), 0, null, { it.run() }) { fail() }
        tick()
        assertEquals(listOf("noMatch"), closes)
        assertTrue(copies().isEmpty())
    }

    @Test fun onAnOlderServiceNoCutsAreSentOrTakenAgain() {
        online(level = 4)
        room.copies = movie to listOf(copy(RoomTiming(80000, 23976)))
        guest(4, g = 2)
        assertTrue(copies().isEmpty())
        assertFalse(room.awaitingCut)
    }

    @Test fun theHostsSwitchIsMatchedFromMemoryAndReportedForTheNewFilm() {
        online()
        room.copies = movie to listOf(copy(other))
        room.matchGuest(room.snapshot!!, listOf(row), 0, null, { it.run() }) { fail() }
        tick()
        ack(copies().single())
        tick(5000)
        guest(g = 2, timing = other)
        assertFalse(room.awaitingCut)
        assertEquals(2L, copies().last().getLong("g"))
        ack(copies().last())
        var prepared: RoomIdentity.Copy? = null
        room.matchGuest(room.snapshot!!, listOf(row), 0, null, { it.run() }) { prepared = it }
        tick()
        assertSame(row, prepared!!.row)
        assertEquals("once a film", 2, copies().size)
        tick(RoomSession.SWITCH_WAIT)
        assertTrue(closes.isEmpty())
    }

    @Test fun aMatchedGuestReportsItsCutsOnceAFilmAndAgainOnANewLink() {
        online()
        val mine = copy(RoomTiming(80000, 23976))
        room.copies = movie to listOf(mine)
        // The lobby already sent them once from memory; a match on this link sends nothing more.
        guest(g = 2)
        assertEquals(1, copies().size)
        ack(copies().single())
        var prepared: RoomIdentity.Copy? = null
        room.matchGuest(room.snapshot!!, listOf(row), 0, null, { it.run() }) { prepared = it }
        tick()
        assertSame(mine, prepared)
        assertEquals(1, copies().size)
        link.lose()
        tick(2000)
        link.level = 5
        link.grant()
        link.welcome(2)
        guest(g = 2)
        repeat(5) { if (it > 0) tick(150); link.pong() }
        assertEquals("[[80000,23976,1]]", copies().single().getJSONArray("copies").toString())
    }

    @Test fun noCutsDuringAFilm() {
        online()
        room.copies = movie to listOf(copy(other))
        guest(g = 2, mode = "running")
        assertTrue(copies().isEmpty())
    }

    @Test fun theHostKeepsEachGuestsCutsForThisFilmOnly() {
        join()
        link.level = 5
        link.online()
        assertTrue(room.snapshot!!.isHost)
        link.receive("COPIES", """"member":2,"g":1,"copies":[[90000,25000,2]]""")
        assertEquals(listOf(RoomAutoPick.Cut(other, RoomSpeed.FITS)), room.heard[2L])
        assertEquals(1, room.heardCount)
        link.receive("COPIES", """"member":3,"g":1,"copies":[]""")
        assertEquals(emptyList<RoomAutoPick.Cut>(), room.heard[3L])
        link.view(2, 2)
        assertTrue(room.heard.isEmpty())
        link.receive("COPIES", """"member":2,"g":1,"copies":[[90000,25000,2]]""")
        assertTrue("an older film's", room.heard.isEmpty())
        assertTrue(closes.isEmpty())
    }
}
