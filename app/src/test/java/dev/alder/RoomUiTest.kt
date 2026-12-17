package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomUiTest {
    private fun seat(id: String, status: SeatStatus, host: Boolean = false, you: Boolean = false) =
        Seat(id, id, 0, status, host, you)

    private fun room(vararg seats: Seat) = RoomState("Interstellar", "PG-13", listOf("2014"), "5163", seats.toList())

    private fun host(vararg guests: Pair<String, SeatStatus>, ready: SeatStatus = SeatStatus.READY) =
        room(seat("maya", ready, host = true, you = true), *guests.map { seat(it.first, it.second) }.toTypedArray())

    @Test fun theCountIsEveryoneReadyOverEveryoneThere() {
        val r = host("sam" to SeatStatus.READY, "priya" to SeatStatus.READY, "jordan" to SeatStatus.CHECKING)
        assertEquals(3, r.readyCount)
        assertEquals(4, r.seats.size)
        assertEquals(listOf("jordan"), r.notReady.map { it.id })
    }

    @Test fun startForEveryoneWaitsForTheHostsOwnFileThenForSomeoneToJoinThenForEveryone() {
        assertEquals(StartBlock.CHECKING_YOUR_FILE, host("sam" to SeatStatus.READY, ready = SeatStatus.CHECKING).startBlock)
        assertEquals(StartBlock.NOBODY, host().startBlock)
        assertEquals(StartBlock.WAITING, host("sam" to SeatStatus.FILE_READY).startBlock)
        assertNull(host("sam" to SeatStatus.READY, "priya" to SeatStatus.READY).startBlock)
    }

    @Test fun startWithoutIsOnlyForGuestsWhoAreStuckAndNamesEveryOneOfThem() {
        assertFalse("a guest who is only slow", host("sam" to SeatStatus.CHECKING).canStartWithout)
        assertTrue(host("sam" to SeatStatus.UNAVAILABLE).canStartWithout)
        assertTrue(host("sam" to SeatStatus.READY, "priya" to SeatStatus.RECONNECTING, "jordan" to SeatStatus.UNAVAILABLE).canStartWithout)
        assertFalse("one stuck and one slow", host("sam" to SeatStatus.UNAVAILABLE, "priya" to SeatStatus.CHECKING).canStartWithout)
        assertFalse("everyone is ready", host("sam" to SeatStatus.READY).canStartWithout)
        assertEquals(listOf("sam", "priya"), host("sam" to SeatStatus.UNAVAILABLE, "priya" to SeatStatus.RECONNECTING).notReady.map { it.id })
        val guest = room(seat("maya", SeatStatus.READY, host = true), seat("alex", SeatStatus.UNAVAILABLE, you = true))
        assertFalse("a guest never starts anything", guest.canStartWithout)
    }

    @Test fun startWithoutAlsoNeedsTheHostsOwnFileToBeReady() {
        // The host is on Choose Another File (their own seat is checking) and Jordan's file is gone: nothing to start yet.
        assertFalse(host("jordan" to SeatStatus.UNAVAILABLE, ready = SeatStatus.CHECKING).canStartWithout)
        assertTrue(host("jordan" to SeatStatus.UNAVAILABLE).canStartWithout)
    }

    @Test fun everyoneIsPaintedOneOfTheFiveProfileColoursByMemberNumber() {
        val colours = (0L..9L).map { seatColor(it) }
        assertEquals(5, colours.toSet().size)
        assertEquals(colours.take(5), colours.drop(5))
        assertEquals(seatColor(2), seatColor(7))
    }

    @Test fun theRemoteReturnsToWatchTogetherAfterTheTitlePageRebuilds() {
        val saved = HeroFocusState(HeroControlFocus.TOGETHER)
        assertEquals(saved, resolveHeroFocusTarget(saved, hasTrailer = false, hasStartOver = false, castCount = 0))
    }

    @Test fun theRoomCodeIsFourDigitsAndNothingElse() {
        var code = ""
        for (c in "51a63x9") code = RoomCode.add(code, c)
        assertEquals("5163", code)
        assertTrue(RoomCode.complete(code))
        assertEquals("516", RoomCode.delete(code))
        assertFalse(RoomCode.complete(RoomCode.delete(code)))
        assertEquals("", RoomCode.delete(""))
    }

    @Test fun aSeatsReconnectClockReadsMinutesAndSeconds() {
        assertEquals("0:24", clockText(24))
        assertEquals("0:05", clockText(5))
        assertEquals("1:00", clockText(60))
    }

    @Test fun onlyAReleasedFilmWithAPublicIdCanBeHostedAndOnlyOnceTheRoomServiceIsOn() {
        RoomUi.available = false
        assertFalse(canHost("movie", "tt0816692"))
        RoomUi.available = true
        try {
            assertTrue(canHost("movie", "tt0816692"))
            assertFalse(canHost("series", "tt0816692"))
            assertFalse(canHost("movie", "tmdb:157336"))
            assertFalse(canHost("movie", "tt12"))
        } finally { RoomUi.available = false }
    }

    @Test fun screensHearAboutEveryNewStateUntilTheyStopListening() {
        var heard = 0
        val l = { heard++; Unit }
        RoomUi.listen(l)
        try {
            RoomUi.show(host("sam" to SeatStatus.READY))
            RoomUi.show(null)
            assertEquals(2, heard)
            RoomUi.unlisten(l)
            RoomUi.show(host())
            assertEquals(2, heard)
        } finally { RoomUi.unlisten(l); RoomUi.show(null) }
    }
}
