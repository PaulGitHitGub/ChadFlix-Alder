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
    NORMAL, SLOW(0.98f), FAST(1.02f), SEEK
}

/** Sample once per second while running. Positive error means the local picture is ahead. */
internal class RoomDrift(started: Long) {
    private var settleUntil = started + 2000
    private var seekAfter = 0L
    private var streak = 0
    private var nudge = Correction.NORMAL

    fun interrupt(now: Long) {
        settleUntil = now + 2000
        streak = 0
        nudge = Correction.NORMAL
    }

    fun sample(now: Long, error: Long, stablePcm: Boolean = false): Correction {
        if (now < settleUntil) return Correction.NORMAL
        val magnitude = abs(error)
        val direction = if (error > 0) 1 else -1
        if (magnitude > 1000) {
            nudge = Correction.NORMAL
            streak = if (streak * direction > 0) streak + direction else direction
            if (abs(streak) < 3 || now < seekAfter) return Correction.NORMAL
            seekAfter = now + 5000
            interrupt(now)
            return Correction.SEEK
        }
        streak = 0
        val speed = if (error > 0) Correction.SLOW else Correction.FAST
        nudge = when {
            !stablePcm || magnitude <= 100 -> Correction.NORMAL
            magnitude >= 500 || nudge == speed -> speed
            else -> Correction.NORMAL
        }
        return nudge
    }
}
