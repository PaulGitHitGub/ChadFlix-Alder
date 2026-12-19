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

    @Test fun startWaitsForTheHostsOwnFileThenForSomeoneToJoinThenForOneGuestToBeReady() {
        assertEquals(StartBlock.CHECKING_YOUR_FILE, host("sam" to SeatStatus.READY, ready = SeatStatus.CHECKING).startBlock)
        assertEquals(StartBlock.NOBODY, host().startBlock)
        assertEquals(StartBlock.WAITING, host("sam" to SeatStatus.FILE_READY).startBlock)
        assertNull(host("sam" to SeatStatus.READY, "priya" to SeatStatus.READY).startBlock)
    }

    @Test fun startGoesWithWhoeverIsReadyAndTheRestJoinLate() {
        // One guest Ready is enough, whatever the others are doing (checking, short of Ready, reconnecting, without a copy).
        for (other in SeatStatus.values().filter { it != SeatStatus.READY }) {
            assertNull("$other", host("sam" to SeatStatus.READY, "priya" to other).startBlock)
        }
        assertEquals(listOf("priya", "jordan"), host("sam" to SeatStatus.READY, "priya" to SeatStatus.CHECKING, "jordan" to SeatStatus.FILE_READY).notReady.map { it.id })
        assertEquals(StartBlock.WAITING, host("sam" to SeatStatus.RECONNECTING, "priya" to SeatStatus.UNAVAILABLE).startBlock)
    }

    @Test fun everyoneIsPaintedOneOfTheFiveProfileColoursByMemberNumber() {
        val colours = (1L..10L).map { seatColor(it) }
        assertEquals(5, colours.toSet().size)
        assertEquals(colours.take(5), colours.drop(5))
        assertEquals(seatColor(2), seatColor(7))
        // Member 1 (the host at creation) takes the first colour, as the phone page does; member 6 starts the list again.
        assertEquals(listOf(0xFFD2692B.toInt(), 0xFFCE4C76.toInt(), 0xFFD2692B.toInt()), listOf(seatColor(1), seatColor(5), seatColor(6)))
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
