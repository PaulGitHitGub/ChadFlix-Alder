package dev.alder

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.net.URL

/** Level 5: which cut the room plays (the host's TV), and which copy of it each TV's line carries. */
class RoomAutoPickTest {
    private val a = RoomTiming(7200000, 23976)
    private val b = RoomTiming(7260000, 23976)
    private val c = RoomTiming(7200000, 25000)
    private fun cut(t: RoomTiming, fit: Int = RoomSpeed.UNKNOWN) = RoomAutoPick.Cut(t, fit)
    private val host = listOf(cut(a), cut(b), cut(c))

    @Test fun switchesOnlyWhenStrictlyMoreGuestsCanWatch() {
        assertEquals(b, RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b))), emptySet()))
        // Two guests, one on each cut: no gain, no switch.
        assertNull(RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b)), 3L to listOf(cut(a))), emptySet()))
        assertEquals(b, RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b)), 3L to listOf(cut(a), cut(b))), emptySet()))
        // Nobody misses the room's cut, or nobody has another the host has.
        assertNull(RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(a), cut(b))), emptySet()))
        assertNull(RoomAutoPick.choose(a, listOf(cut(a), cut(c)), mapOf(2L to listOf(cut(b))), emptySet()))
        assertNull(RoomAutoPick.choose(a, host, emptyMap(), emptySet()))
        // Within a second is the same cut.
        assertEquals(RoomTiming(7260400, 23976), RoomAutoPick.choose(a, listOf(cut(RoomTiming(7260400, 23976))),
            mapOf(2L to listOf(cut(b))), emptySet()))
    }

    @Test fun neverDropsAGuestWhoCanAlreadyPlay() {
        val guests = mapOf(2L to listOf(cut(b)), 3L to listOf(cut(b)), 4L to listOf(cut(a)))
        assertEquals(b, RoomAutoPick.choose(a, host, guests, emptySet()))
        assertNull("4 is Ready on the room's cut", RoomAutoPick.choose(a, host, guests, setOf(4L)))
        assertEquals(b, RoomAutoPick.choose(a, host, guests + (4L to listOf(cut(a), cut(b))), setOf(4L)))
    }

    @Test fun aGuestThatSaidNothingHasTheRoomsCutAlone() {
        // An older TV, or one still checking.
        assertNull(RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b)), 3L to null), setOf(3L)))
        assertNull(RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b)), 3L to null), emptySet()))
        assertEquals(b, RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b)), 3L to listOf(cut(b)), 4L to null), emptySet()))
    }

    @Test fun thenWhereItFitsThenTheHostsRank() {
        val guests = mapOf(2L to listOf(cut(b, RoomSpeed.SLOW), cut(c, RoomSpeed.FITS)))
        assertEquals(c, RoomAutoPick.choose(a, host, guests, emptySet()))
        assertEquals(b, RoomAutoPick.choose(a, host, mapOf(2L to listOf(cut(b), cut(c))), emptySet()))
        assertEquals(c, RoomAutoPick.choose(a, listOf(cut(a), cut(c), cut(b)), mapOf(2L to listOf(cut(b), cut(c))), emptySet()))
    }

    @Test fun aSwitchIsNeverUndoneByTheSameReports() {
        val guests = mapOf(2L to listOf(cut(b)), 3L to listOf(cut(a), cut(b)))
        val next = RoomAutoPick.choose(a, host, guests, emptySet())!!
        assertNull(RoomAutoPick.choose(next, host, guests, setOf(2L, 3L)))
        assertNull(RoomAutoPick.choose(next, host, guests, emptySet()))
    }

    // The speed check, on a line that serves [chunk] bytes every [every] ns after [ramp].
    private val now = LongArray(1)
    private inner class Line(val every: (Long) -> Long, val stallAt: Long = Long.MAX_VALUE) : InputStream() {
        var served = 0L
        var closed = false
        override fun read() = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (served >= stallAt) { now[0] += 4_000_000_000L; throw IOException("stalled") }
            now[0] += every(now[0])
            served += len
            return len
        }
        override fun close() { closed = true }
    }
    private fun mbps(rate: Double) = { _: Long -> (65536 * 8 / rate * 1000).toLong() } // ns for one 64 KB read
    private fun measure(line: Line?, start: Long = 0, answerNs: Long = 0) = RoomSpeed.rate(URL("https://fixture.invalid/a.mkv"), emptyMap(), start, { false },
        { _, from, end, _, _ -> assertEquals(from + (12L shl 20) - 1, end); now[0] += answerNs; line }, { now[0] })

    @Test fun theLineIsMeasuredAfterItsFirstHalfSecondForTwoSeconds() {
        val steady = Line(mbps(40.0))
        assertEquals(40.0, measure(steady) / 1e6, 0.5)
        assertTrue(steady.closed)
        now[0] = 0
        // A slow first half second (the first byte, the line ramping up) does not count.
        val ramp = Line({ t -> if (t < 500_000_000L) mbps(2.0)(t) else mbps(40.0)(t) })
        assertEquals(40.0, measure(ramp) / 1e6, 1.0)
        assertTrue(now[0] in 2_500_000_000L..2_600_000_000L)
    }

    @Test fun twelveMegabytesAndThreeSecondsAtMost() {
        val fast = Line(mbps(1000.0))
        assertTrue(measure(fast) > 500e6)
        assertEquals(12L shl 20, fast.served)
        now[0] = 0
        val stalled = Line(mbps(40.0), stallAt = 1L shl 20)
        assertEquals(0L, measure(stalled))
        now[0] = 0
        // A line slower than one read a second still ends by 3 s.
        val crawl = Line({ 1_200_000_000L })
        measure(crawl)
        assertTrue(now[0] <= 3_600_000_000L)
        assertEquals(3L * 65536, crawl.served)
    }

    @Test fun aSlowAnswerIsNotASlowLine() {
        // Redirects and a CDN slow to answer: the ramp and the count start once it answers.
        assertEquals(40.0, measure(Line(mbps(40.0)), answerNs = 800_000_000L) / 1e6, 1.0)
        now[0] = 0
        assertTrue(measure(Line(mbps(1000.0)), answerNs = 800_000_000L) > 500e6)
        now[0] = 0
        // First bytes after 2 s say nothing about the line: unknown, never too slow.
        assertEquals(0L, measure(Line(mbps(1000.0)), answerNs = 2_400_000_000L))
        now[0] = 0
        assertEquals(0L, measure(Line({ 2_100_000_000L })))
    }

    @Test fun noAnswerSaysNothingAndOnlyBigCopiesAreTested() {
        assertEquals(0L, measure(null))
        assertEquals(RoomSpeed.UNKNOWN, RoomSpeed.verdict(0, 40_000_000))
        assertEquals(RoomSpeed.FITS, RoomSpeed.verdict(60_000_000, 40_000_000))
        assertEquals(RoomSpeed.SLOW, RoomSpeed.verdict(59_999_999, 40_000_000))
        assertEquals(40_000_000L, RoomSpeed.bitrate(36_000_000_000L, 7_200_000))
        var tests = 0
        val small = copy(a, 15_000_000L * 7200 / 8)
        assertEquals(RoomSpeed.UNKNOWN, RoomSpeed.test(small, { false }) { tests++; 1L })
        val big = copy(a, 36_000_000_000L)
        assertEquals(RoomSpeed.SLOW, RoomSpeed.test(big, { false }) { tests++; 50_000_000L })
        assertEquals(RoomSpeed.FITS, RoomSpeed.test(big, { false }) { tests++; 70_000_000L })
        assertEquals(2, tests)
        RoomSpeed.estimate = { 120_000_000L }
        try {
            assertEquals(RoomSpeed.FITS, RoomSpeed.test(big, { false }) { fail(); 0L })
        } finally { RoomSpeed.estimate = { 0L } }
    }

    private val movie = "tt1234567"
    private fun row(name: String) = Stream("[RD+] $name", "", "https://fixture.invalid/$name.mkv", emptyMap(), 0, null, null)
    private fun copy(t: RoomTiming, size: Long, name: String = "$size") =
        RoomIdentity.Copy(movie, row(name), t, ByteArray(0), ByteArray(16), name, null, size)

    @Test fun aLineThatCannotCarryTheCopyOpensTheNextSmallerOneOfTheSameCut() {
        val uhd = copy(a, 60_000_000_000L)
        val hd = copy(a, 20_000_000_000L)
        val sd = copy(a, 4_000_000_000L)
        var read = 0
        val cut = { read++; listOf(uhd, sd, hd) }
        assertSame(uhd, RoomSpeed.choose(uhd, cut) { RoomSpeed.FITS })
        assertSame(uhd, RoomSpeed.choose(uhd, cut) { RoomSpeed.UNKNOWN })
        assertEquals("the rest is read only for a line too slow", 0, read)
        val tested = mutableListOf<RoomIdentity.Copy>()
        assertSame(hd, RoomSpeed.choose(uhd, cut) { tested += it; if (it === uhd) RoomSpeed.SLOW else RoomSpeed.FITS })
        assertEquals(listOf(uhd, hd), tested)
        assertEquals(RoomSpeed.FITS, hd.fit)
        tested.clear()
        assertSame("two tests at most, then smaller still", sd, RoomSpeed.choose(uhd, cut) { tested += it; RoomSpeed.SLOW })
        assertEquals(2, tested.size)
        assertSame(uhd, RoomSpeed.choose(uhd, { listOf(uhd) }) { RoomSpeed.SLOW })
    }

    @Test fun aTvsCutsAreItsDistinctLengthsAndRatesWithTheirBestFit() {
        val copies = listOf(copy(a, 1, "x"), copy(b, 2, "y"), copy(RoomTiming(7200500, 23976), 3, "z"), copy(c, 4, "w"))
        copies[2].fit = RoomSpeed.FITS
        copies[1].fit = RoomSpeed.SLOW
        assertEquals(listOf(cut(a, RoomSpeed.FITS), cut(b, RoomSpeed.SLOW), cut(c)), RoomIdentity.cuts(copies))
        assertEquals("[[7200000,23976,2],[7260000,23976,0],[7200000,25000,1]]", RoomWire.copies(RoomIdentity.cuts(copies)).toString())
    }

    @Test fun everyCopyReadIsKeptAndKnownOnesAreNotReadAgain() {
        val rows = listOf(row("1080p"), row("2160p"), row("720p"))
        val probed = mutableListOf<Stream>()
        fun copyOf(s: Stream, t: RoomTiming = a) = RoomIdentity.Copy(movie, s, t, ByteArray(0), ByteArray(16), s.url, null, 1)
        val result = RoomIdentity.select(rows, a, { false }) { s ->
            probed += s
            copyOf(s, if (s === rows[0]) b else a)
        }
        assertSame(rows[1], result.copy!!.row)
        assertEquals("the first match's reads are as before", rows.take(2), probed)
        assertEquals(rows.take(2), result.read.map { it.row })
        val known = rows.map { copyOf(it) }
        assertEquals(known, RoomIdentity.inventory(movie, rows, 0, known) { fail(); false })
        assertEquals(known.take(1), RoomIdentity.inventory(movie, rows, 0, known.take(1)) { true })
    }

    private fun lobby(vararg seats: RoomViewer) = RoomLobby(1, 1, 1, 1, listOf(RoomViewer(1, "Host", "fileReady", true, false, true, true)) + seats,
        "lobby", 0, false, null, null)

    /** Review M1: a guest that became ready on the room's cut while the host's copy was checked and opened is never dropped. */
    @Test fun theHostScoresTheRoomAsItStandsRightBeforeSwitching() {
        val mine = listOf(copy(a, 1, "x"), copy(b, 1, "y"))
        fun guest(n: Long, phase: String = "checking", ready: Boolean = false) = RoomViewer(n, "G$n", phase, ready, false, false, false)
        // A and C lack the room's cut and have the host's other one; B is still checking and has said nothing.
        val heard = mapOf(2L to listOf(cut(b)), 4L to listOf(cut(b)))
        assertEquals(b, RoomAutoSwitch.target(a, mine, lobby(guest(2), guest(3), guest(4)), heard))
        // Meanwhile B found the room's cut: file ready, or Ready. The same switch would drop it.
        for (later in listOf(guest(3, "fileReady"), guest(3, "fileReady", ready = true)))
            assertNull(RoomAutoSwitch.target(a, mine, lobby(guest(2), later, guest(4)), heard))
        // B has the new cut too: still the switch.
        assertEquals(b, RoomAutoSwitch.target(a, mine, lobby(guest(2), guest(3, "fileReady", ready = true), guest(4)),
            heard + (3L to listOf(cut(a), cut(b)))))
    }

    @Test fun copiesOnTheWireAreUpToFiveDistinctCuts() {
        val sent = org.json.JSONObject(RoomWire.encode("COPIES", "id" to 3, "g" to 2,
            "copies" to RoomWire.copies(listOf(cut(a, 2), cut(b, 0)))))
        assertEquals("[[7200000,23976,2],[7260000,23976,0]]", sent.getJSONArray("copies").toString())
        val frame = """{"v":1,"type":"COPIES","member":2,"g":1,"copies":LIST}"""
        for (good in listOf("[]", "[[7200000,23976,2]]", "[[1,1,0],[2,1,1],[3,1,2],[4,1,0],[5,1,0]]"))
            assertEquals(good, RoomWire.decode(frame.replace("LIST", good))!!.getJSONArray("copies").toString())
        assertEquals(listOf(cut(a, 2)), RoomWire.cuts(JSONArray("[[7200000,23976,2]]")))
        for (bad in listOf("[[1,1,0],[2,1,1],[3,1,2],[4,1,0],[5,1,0],[6,1,0]]", "[[7200000,23976,3]]", "[[7200000,23976]]",
            "[[7200000,23976,2,0]]", "[[7200000,23976,2],[7200000,23976,0]]", "[[0,23976,2]]", "[[21600001,23976,2]]",
            "[[7200000,1000001,2]]", "[[7200000,23976,true]]", "[[[1,1,1]]]", "\"x\"", "[7200000,23976,2]"))
            assertNull(bad, RoomWire.decode(frame.replace("LIST", bad)))
        for (bad in listOf("[[7200000,23976,3]]", "[[1,1,0],[1,1,0]]"))
            assertThrows(Exception::class.java) { RoomWire.encode("COPIES", "id" to 3, "g" to 2, "copies" to JSONArray(bad)) }
    }
}
