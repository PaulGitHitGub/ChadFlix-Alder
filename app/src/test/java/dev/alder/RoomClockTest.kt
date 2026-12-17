package dev.alder

import dev.alder.Correction.*
import org.junit.Assert.*
import org.junit.Test

class RoomClockTest {
    private fun RoomClock.probe(a: Long, offset: Long, rtt: Long = 20, processing: Long = 0): Boolean {
        val b = a + offset + rtt / 2
        return sample(a, b, b + processing, a + rtt + processing)
    }

    @Test fun threeFastestMedianRemovesServerWorkAndRejectsSlowOutliers() {
        val clock = RoomClock(0)
        clock.probe(0, 1000, 10, 37)
        clock.probe(150, 1010, 20)
        assertFalse(clock.ready)
        clock.probe(300, 1020, 30)
        clock.probe(450, 30000, 100)
        clock.probe(600, -300, 120)
        assertEquals(20L, clock.rtt)
        assertEquals(2010L, clock.serverTime(1000))
        clock.probe(750, 1030, 14)
        assertEquals(2020L, clock.serverTime(1000))
    }

    @Test fun ignoreOldConnectionDuplicatesImpossibleTripsAndLateStartup() {
        val clock = RoomClock(1000)
        clock.probe(999, 100)
        clock.sample(1000, 0, 50, 1010)
        clock.sample(1100, 5, 4, 1130)
        clock.sample(1150, 0, 0, 1149)
        clock.probe(1200, 100, 1502)
        clock.probe(3000, 100, 1500)
        clock.probe(3000, 100, 1500)
        clock.probe(5000, 100, 0)
        assertFalse(clock.ready)
        assertFalse(clock.timedOut(5999))
        assertTrue(clock.timedOut(6000))
        clock.probe(6010, 100)
        assertFalse(clock.ready)
        assertEquals(RoomClock.NO_ESTIMATE, clock.serverTime(6100))
        assertEquals(RoomClock.NO_ESTIMATE, clock.target(6100, 0, 0, -1, false))
    }

    @Test fun offsetJumpKeepsLastProjectionDuringResampling() {
        val clock = RoomClock(0)
        repeat(3) { clock.probe(it * 150L, 1000, 80) }
        assertTrue(clock.probe(15000, 1400, 10))
        assertFalse(clock.probe(30000, 1400, 10))
        assertFalse(clock.ready)
        assertFalse(clock.timedOut(30010))
        assertEquals(31010L, clock.target(30010, 0, 0, 60000, true))
        clock.probe(30005, 1000)
        repeat(2) { clock.probe(30010 + it * 150L, 1400) }
        assertFalse(clock.ready)
        clock.probe(30310, 1400)
        assertEquals(32400L, clock.serverTime(31000))
        assertEquals(RoomClock.NO_ESTIMATE, clock.target(31000, 0, 0, -1, true))
    }

    @Test fun thresholdAndProjectionMatchServerForScheduledPausedAndEndedPlayback() {
        val clock = RoomClock(0)
        repeat(3) { clock.probe(it * 150L, 1000, 80) }
        clock.probe(500, 1250, 10)
        assertTrue(clock.probe(650, 1250, 10))
        assertEquals(2000L, clock.target(1000, 2000, 3000, 5000, true))
        assertEquals(2250L, clock.target(2000, 2000, 3000, 5000, true))
        assertEquals(2000L, clock.target(9000, 2000, 3000, 5000, false))
        assertEquals(5000L, clock.target(9000, 2000, 3000, 5000, true))
    }

    @Test fun deadBandAndPassthroughNeverBeginCorrectionBelowOneSecond() {
        for (sign in listOf(-1L, 1L)) {
            val drift = RoomDrift(0)
            for (i in 2..12) {
                assertEquals(NORMAL, drift.sample(i * 1000L, sign * 499, true))
                assertEquals(NORMAL, drift.sample(i * 1000L, sign * 1000))
            }
        }
    }

    @Test fun pcmNudgeUsesSignedErrorUntilWithin100OrInterrupted() {
        val drift = RoomDrift(0)
        assertEquals(NORMAL, drift.sample(1999, 700, true))
        assertEquals(SLOW, drift.sample(2000, 500, true))
        assertEquals(SLOW, drift.sample(18000, 101, true))
        assertEquals(NORMAL, drift.sample(19000, 100, true))
        assertEquals(FAST, drift.sample(20000, -1000, true))
        assertEquals(FAST, drift.sample(21000, -200, true))
        assertEquals(NORMAL, drift.sample(22000, 150, true))
        assertEquals(FAST, drift.sample(23000, -750, true))
        assertEquals(NORMAL, drift.sample(24000, -750, false))
        assertEquals(SLOW, drift.sample(25000, 750, true))
        drift.interrupt(25001)
        assertEquals(NORMAL, drift.sample(28000, 300, true))
    }

    @Test fun onlyThreeConsecutiveLargeSamplesInOneDirectionSeek() {
        for (pcm in listOf(false, true)) {
            val drift = RoomDrift(0)
            assertEquals(NORMAL, drift.sample(2000, 1001, pcm))
            assertEquals(NORMAL, drift.sample(3000, 1001, pcm))
            assertEquals(NORMAL, drift.sample(4000, 499, pcm))
            assertEquals(NORMAL, drift.sample(5000, 1001, pcm))
            assertEquals(NORMAL, drift.sample(6000, -1001, pcm))
            assertEquals(NORMAL, drift.sample(7000, -1001, pcm))
            assertEquals(SEEK, drift.sample(8000, -1001, pcm))
            assertEquals(NORMAL, drift.sample(9000, -1001, pcm))
            assertEquals(NORMAL, drift.sample(10000, -1001, pcm))
        }
    }
}
