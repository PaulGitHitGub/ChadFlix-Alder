package dev.alder

import kotlin.math.abs

/** One per connection. Local times are injected elapsedRealtime milliseconds. */
internal class RoomClock(private var started: Long) {
    companion object { const val NO_ESTIMATE = -1L } // Stay at 1× and skip correction.
    private class Sample(val rtt: Long, val offset: Long)
    private val window = ArrayList<Sample>(5)
    private var lastSend = -1L
    private var offset = 0L
    var rtt = 0L
        private set
    val ready get() = window.size >= 3
    // Retain the last good anchor only on this connection. A new socket gets a new clock.
    var anchored = false
        private set
    fun timedOut(now: Long) = !ready && now - started >= 5000
    fun restart(now: Long) {
        window.clear()
        started = now
    }

    // Called on probes only. False means discard this estimate and begin a fresh five-probe burst.
    fun sample(a: Long, b: Long, c: Long, d: Long): Boolean {
        if (a < started || a <= lastSend || d < a || b < 0 || c < b || timedOut(d)) return true
        val trip = (d - a) - (c - b)
        if (trip !in 0L..1500L) return true
        lastSend = a
        val wasReady = ready
        if (window.size == 5) window.removeAt(0)
        window.add(Sample(trip, ((b - a) + (c - d)) / 2))
        if (!ready) return true
        val fastest = window.sortedBy { it.rtt }.take(3)
        val median = fastest.map { it.offset }.sorted()[1]
        if (wasReady && abs(median - offset) > 250) {
            restart(d)
            return false
        }
        rtt = fastest[1].rtt
        offset = median
        anchored = true
        return true
    }

    fun serverTime(elapsed: Long): Long = if (anchored) elapsed + offset else NO_ESTIMATE

    fun target(elapsed: Long, media: Long, at: Long, duration: Long, running: Boolean): Long {
        if (duration <= 0 || (running && !anchored)) return NO_ESTIMATE
        val delta = if (running) (serverTime(elapsed) - at).coerceAtLeast(0) else 0L
        return (media + delta).coerceIn(0, duration)
    }
}

internal enum class Correction(val speed: Float = 1f) {
    NORMAL, SLOW(0.98f), FAST(1.02f), SEEK, CATCH_UP
}

/** Sample once per second while running. Positive error means the local picture is ahead. */
internal class RoomDrift(started: Long) {
    private var settleUntil = started + 2000
    private var seekAfter = 0L
    private var firstFailure = -1L
    private var streak = 0
    private var nudgingUntil = 0L
    private var pcm = false

    // Pause, track changes, explicit seeks and recovery bypass corrective seek throttling.
    fun interrupt(now: Long) {
        settleUntil = now + 2000
        streak = 0
        nudgingUntil = 0
    }

    fun failed(now: Long): Correction {
        interrupt(now)
        val repeated = firstFailure >= 0 && now - firstFailure <= 30000
        firstFailure = if (repeated) -1 else now
        return if (repeated) Correction.CATCH_UP else Correction.NORMAL
    }

    fun sample(now: Long, error: Long, stablePcm: Boolean = false): Correction {
        if (now < settleUntil) return Correction.NORMAL
        val magnitude = abs(error)
        val direction = if (error > 0) 1 else -1
        if (pcm != stablePcm || streak * direction < 0) {
            streak = 0
            nudgingUntil = 0
            pcm = stablePcm
        }
        val speed = if (direction > 0) Correction.SLOW else Correction.FAST
        if (magnitude > 500) return correct(now)
        if (nudgingUntil != 0L) {
            if (magnitude >= 75 && now < nudgingUntil) return speed
            nudgingUntil = 0
            streak = 0
            return if (magnitude > 200) correct(now) else Correction.NORMAL
        }
        if (magnitude < 100 || (!pcm && magnitude <= 200)) {
            streak = 0
            return Correction.NORMAL
        }
        streak += direction
        if (!pcm && abs(streak) >= 3) return correct(now)
        if (pcm && abs(streak) >= 2) {
            nudgingUntil = now + 10000
            return speed
        }
        return Correction.NORMAL
    }

    private fun correct(now: Long): Correction {
        if (now < seekAfter) return Correction.NORMAL
        seekAfter = now + 5000
        interrupt(now)
        return Correction.SEEK
    }
}
