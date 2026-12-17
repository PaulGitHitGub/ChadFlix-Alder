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

    @Test fun offsetJumpInvalidatesProjectionAndRequiresResampling() {
        val clock = RoomClock(0)
        repeat(3) { clock.probe(it * 150L, 1000, 80) }
        assertTrue(clock.probe(15000, 1400, 10))
        assertFalse(clock.probe(30000, 1400, 10))
        assertFalse(clock.ready)
        assertFalse(clock.timedOut(30010))
        assertEquals(RoomClock.NO_ESTIMATE, clock.target(30010, 0, 0, 60000, true))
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

    @Test fun nudgesNeedTwoSameSignPcmSamplesAndStopBelow75OrOnReversal() {
        val drift = RoomDrift(0)
        assertEquals(NORMAL, drift.sample(1999, 700, true))
        assertEquals(NORMAL, drift.sample(2000, 99, true))
        assertEquals(NORMAL, drift.sample(3000, 100, true))
        assertEquals(SLOW, drift.sample(4000, 500, true))
        assertEquals(SLOW, drift.sample(5000, 75, true))
        assertEquals(NORMAL, drift.sample(6000, 74, true))
        assertEquals(NORMAL, drift.sample(7000, 120, true))
        assertEquals(NORMAL, drift.sample(8000, -120, true))
        assertEquals(FAST, drift.sample(9000, -120, true))
        assertEquals(NORMAL, drift.sample(10000, 120, true))
        assertEquals(SLOW, drift.sample(11000, 120, true))
        drift.interrupt(11001)
        assertEquals(NORMAL, drift.sample(13000, 700, true))
    }

    @Test fun tenSecondsRecoversOnly200msThenSeekIfResidualExceeds200() {
        assertEquals(200f, (1f - SLOW.speed) * 10000, 0.001f)
        assertEquals(200f, (FAST.speed - 1f) * 10000, 0.001f)
        for (residual in listOf(200L, 201L)) {
            val drift = RoomDrift(0)
            drift.sample(2000, 400, true)
            assertEquals(SLOW, drift.sample(3000, 400, true))
            assertEquals(SLOW, drift.sample(12999, 220, true))
            assertEquals(if (residual == 200L) NORMAL else SEEK, drift.sample(13000, residual, true))
        }
    }

    @Test fun defaultRouteNeverNudgesAndSeekCooldownDoesNotMoveOnSuppressedAttempts() {
        val drift = RoomDrift(0)
        assertEquals(NORMAL, drift.sample(2000, 200))
        assertEquals(NORMAL, drift.sample(3000, 201))
        assertEquals(NORMAL, drift.sample(4000, 500))
        assertEquals(SEEK, drift.sample(5000, 201))
        assertEquals(NORMAL, drift.sample(9999, -501))
        assertEquals(SEEK, drift.sample(10000, -501))
        assertEquals(SEEK, drift.sample(15000, 501, true))
        assertEquals(1f, SEEK.speed)
    }

    @Test fun routeChangeStopsAnActiveNudgeAndFailuresAreBounded() {
        val drift = RoomDrift(0)
        drift.sample(2000, -400, true)
        assertEquals(FAST, drift.sample(3000, -400, true))
        assertEquals(NORMAL, drift.sample(4000, -400))
        assertEquals(NORMAL, drift.sample(5000, -400))
        assertEquals(SEEK, drift.sample(6000, -400))
        assertEquals(NORMAL, drift.failed(7000))
        assertEquals(NORMAL, drift.failed(37001))
        assertEquals(CATCH_UP, drift.failed(67001))
    }
}
