package dev.alder

import java.io.InputStream
import java.net.URL

/**
 * Can this TV's line carry a room copy? One ranged read from 10% into the file, only for a copy above [CHECKED_ABOVE]
 * (owner 2026-12-18). Its first 500 ms (the first byte, the line ramping up) is not counted, then 2 s is, within 3 s and
 * 12 MB in all, through one 64 KB buffer: nothing read is kept. A copy fits when the line gives at least 1.5 times its
 * average bitrate. A failed or unusable read says nothing: unknown, never too slow.
 */
internal object RoomSpeed {
    const val SLOW = 0
    const val UNKNOWN = 1
    const val FITS = 2
    const val CHECKED_ABOVE = 15_000_000L // bits a second
    private const val RAMP = 500_000_000L
    private const val COUNT = 2_000_000_000L
    private const val CAP = 3_000_000_000L
    private const val CAP_BYTES = 12L shl 20
    private const val FIRST = 2_000_000_000L // first bytes later than this: the answer, not the line, was slow

    /** This process's live download estimate in bits a second ([RoomAdapter.install] wires the player's meter): a line it
     *  already knows can carry three times a copy needs no test. */
    @Volatile var estimate: () -> Long = { 0L }

    fun interface Opener {
        /** Bytes [start]..[end] of [url] as a 206 answer, or null. */
        fun open(url: URL, start: Long, end: Long, headers: Map<String, String>, stopped: () -> Boolean): InputStream?
    }

    private val http = Opener { url, start, end, headers, stopped ->
        MkvChapters.connect(url, start, end, headers, true, stopped, timeoutMs = 3000)?.let { c ->
            try {
                object : java.io.FilterInputStream(c.inputStream) {
                    override fun close() = c.disconnect()
                }
            } catch (e: java.io.IOException) {
                c.disconnect()
                throw e
            }
        }
    }

    /** A copy's average bitrate in bits a second: its exact size over its exact length. */
    fun bitrate(size: Long, durationMs: Long) = if (size <= 0 || durationMs <= 0) 0L else size * 8000 / durationMs

    fun verdict(rate: Long, bitrate: Long) = when {
        rate <= 0 || bitrate <= 0 -> UNKNOWN
        rate * 2 >= bitrate * 3 -> FITS
        else -> SLOW
    }

    /** What this TV's line gives in bits a second reading [url] from [start], or 0 when the read says nothing. */
    fun rate(url: URL, headers: Map<String, String>, start: Long, canceled: () -> Boolean,
             opener: Opener = http, clock: () -> Long = System::nanoTime): Long {
        val began = clock()
        fun stopped() = canceled() || clock() - began >= CAP
        val input = runCatching { opener.open(url, start, start + CAP_BYTES - 1, headers, ::stopped) }.getOrNull() ?: return 0
        // The redirects and the wait for an answer are not the line: the ramp and the count start once it answers.
        val opened = clock()
        return try {
            input.use {
                val buffer = ByteArray(65536)
                var total = 0L
                var from = -1L
                var fromBytes = 0L
                var first = -1L
                var at = 0L
                while (at < RAMP + COUNT && total < CAP_BYTES) {
                    if (canceled()) return 0
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), CAP_BYTES - total).toInt())
                    if (read <= 0) break
                    total += read
                    val now = clock()
                    at = now - opened
                    if (first < 0) first = now - began
                    if (now - began >= CAP) break
                    if (from < 0 && at >= RAMP) { from = at; fromBytes = total }
                }
                if (first !in 0..FIRST) return 0
                // A copy that came faster than the ramp: everything over the whole time (it can only be less than the line).
                if (from < 0 || at - from < RAMP / 2) total * 8_000_000_000L / maxOf(at, 1)
                else (total - fromBytes) * 8_000_000_000L / (at - from)
            }
        } catch (_: java.io.IOException) { 0L }
    }

    /** [copy] on this TV's line: [FITS], [SLOW], or [UNKNOWN] for a copy at or under [CHECKED_ABOVE] (never tested). */
    fun test(copy: RoomIdentity.Copy, canceled: () -> Boolean, measure: (RoomIdentity.Copy) -> Long = {
        runCatching { rate(URL(it.row.url), it.row.headers, it.size / 10, canceled) }.getOrDefault(0L)
    }): Int {
        val bitrate = bitrate(copy.size, copy.timing.duration)
        if (bitrate <= CHECKED_ABOVE) return UNKNOWN
        if (runCatching { estimate() }.getOrDefault(0L) >= 3 * bitrate) return FITS
        return verdict(measure(copy), bitrate)
    }

    /** The copy of one cut to open: [first] (the ranked pick), or when the line can't carry it the next smaller one of
     *  [cut] (read only then), tested in turn; then a smaller one still, untested. Two tests at most. Each tested copy keeps its [RoomIdentity.Copy.fit]. */
    fun choose(first: RoomIdentity.Copy, cut: () -> List<RoomIdentity.Copy>, test: (RoomIdentity.Copy) -> Int): RoomIdentity.Copy {
        first.fit = test(first)
        if (first.fit != SLOW) return first
        val smaller = cut().filter { it.size in 1 until first.size }.sortedByDescending { it.size }
        val next = smaller.firstOrNull() ?: return first
        next.fit = test(next)
        return if (next.fit != SLOW) next else smaller.getOrNull(1) ?: next
    }
}
