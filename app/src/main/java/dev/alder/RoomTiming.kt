package dev.alder

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Movie length in ms and nominal video rate in thousandths of a frame per second. */
internal data class RoomTiming(val duration: Long, val fpsMilli: Int) {
    fun matches(other: RoomTiming) = fpsMilli == other.fpsMilli && abs(duration - other.duration) <= 1000

    companion object {
        // MP4 edit lists can shift a decoder's average by a thousandth. Guests use the sample table.
        fun forHost(header: RoomTiming?, duration: Long, fps: Float?) =
            header ?: fps?.let { timing(duration.toDouble(), it * 1000.0) }

        private fun timing(ms: Double, rate: Double): RoomTiming? {
            if (ms !in 1.0..21600000.0 || rate !in 1.0..1000000.0) return null
            return RoomTiming(ms.roundToLong(), rate.roundToInt())
        }

        fun read(first: ByteArray, total: Long, range: (Long) -> ByteArray?): RoomTiming? = try {
            if (MkvChapters.EbmlReader(first).peekId() == MkvChapters.ID_EBML_HEADER) matroska(first)
            else Mp4(first, total, range).read()
        } catch (_: IllegalArgumentException) {
            null // Missing, truncated, unsupported or over budget.
        }

        private fun matroska(bytes: ByteArray): RoomTiming? {
            // Only descend through the Segment header. Never scan cluster payload for tags.
            val data = ByteBuffer.wrap(bytes)
            fun field(start: Int, size: Long): Long {
                require(size in 1..8)
                var value = 0L
                repeat(size.toInt()) { value = (value shl 8) or (bytes[start + it].toLong() and 255) }
                return value
            }
            var scale = 1_000_000L
            var duration = 0.0
            var period = -1L
            fun scan(start: Int, end: Int, parent: Long) {
                val reader = MkvChapters.EbmlReader(bytes, start, end)
                var video = false
                var defaultNs = 0L
                while (reader.hasMore()) {
                    val (id, size, at) = reader.readElement() ?: break
                    if (parent == 0L && id == MkvChapters.ID_SEGMENT) {
                        scan(at, minOf(end.toLong(), at + size).toInt(), id)
                        return
                    }
                    if (size > end - at) break
                    when (parent) {
                        MkvChapters.ID_SEGMENT -> if (id == 0x1549A966L || id == 0x1654AE6BL)
                            scan(at, at + size.toInt(), id)
                        0x1549A966L -> when (id) { // Info
                            0x2AD7B1L -> scale = field(at, size)
                            0x4489L -> duration = when (size) {
                                4L -> data.getFloat(at).toDouble()
                                8L -> data.getDouble(at)
                                else -> return
                            }
                        }
                        0x1654AE6BL -> if (id == 0xAEL) scan(at, at + size.toInt(), id)
                        0xAEL -> when (id) { // TrackEntry
                            0x83L -> video = field(at, size) == 1L
                            0x23E383L -> defaultNs = field(at, size)
                        }
                    }
                    reader.skip(size)
                }
                if (parent == 0xAEL && video && period < 0L) period = defaultNs
            }
            scan(0, bytes.size, 0)
            return timing(duration * scale / 1e6, 1e12 / period)
        }

        // Walk box boundaries, jumping over mdat even when moov is at the end of a large file.
        private class Mp4(first: ByteArray, val total: Long, val range: (Long) -> ByteArray?) {
            private var base = 0L
            private var data = ByteBuffer.wrap(first)
            private var budget = 256
            private var reads = 6

            private fun number(pos: Long, wide: Boolean = false): Long {
                val count = if (wide) 8 else 4
                require(pos in 0..total - count)
                if (pos < base || pos - base > data.limit() - count) {
                    require(reads-- > 0)
                    base = minOf(pos, total - MkvChapters.BUFFER_SIZE)
                    data = ByteBuffer.wrap(requireNotNull(range(base)))
                    require(data.limit() == MkvChapters.BUFFER_SIZE)
                }
                val offset = (pos - base).toInt()
                return if (wide) data.getLong(offset) else data.getInt(offset).toLong() and 0xffffffffL
            }

            private inner class Box(val start: Long, val end: Long) {
                fun find(type: String, from: Long = start): Box? {
                    val code = type.fold(0L) { value, c -> (value shl 8) or c.code.toLong() }
                    var pos = from
                    while (end - pos >= 8) {
                        require(budget-- > 0)
                        val length = number(pos)
                        val header = if (length == 1L) 16 else 8
                        val size = when (length) {
                            0L -> end - pos
                            1L -> number(pos + 8, true)
                            else -> length
                        }
                        require(size in header.toLong()..end - pos)
                        if (number(pos + 4) == code) return Box(pos + header, pos + size)
                        pos += size
                    }
                    return null
                }

                fun get(offset: Int, wide: Boolean = false): Long {
                    require(end - start >= offset + (if (wide) 8 else 4))
                    return number(start + offset, wide)
                }

                // mvhd and mdhd have the same versioned timescale and duration layout.
                fun times(): Pair<Long, Long> {
                    val version = get(0) ushr 24
                    require(version <= 1)
                    val offset = if (version == 1L) 20 else 12
                    val scale = get(offset)
                    val ticks = get(offset + 4, version == 1L)
                    require(scale > 0 && ticks > 0 && (version == 1L || ticks != 0xffffffffL))
                    return scale to ticks
                }
            }

            fun read(): RoomTiming? {
                val movie = Box(0, total).find("moov") ?: return null
                val (scale, ticks) = movie.find("mvhd")?.times() ?: return null
                var next = movie.start
                while (true) {
                    val track = movie.find("trak", next) ?: return null
                    next = track.end
                    val media = track.find("mdia") ?: continue
                    if (media.find("hdlr")?.get(8) != 0x76696465L) continue // hdlr = vide
                    val (units, length) = media.find("mdhd")?.times() ?: return null
                    // Timescale alone isn't fps. Permit a single clipped final sample.
                    val stts = media.find("minf")?.find("stbl")?.find("stts") ?: return null
                    val entries = stts.get(4)
                    if (entries !in 1L..2L) return null
                    val count = stts.get(8)
                    val delta = stts.get(12)
                    val tail = if (entries == 2L) {
                        if (count < 100 || stts.get(16) != 1L) return null
                        stts.get(20).takeIf { it in 1..delta } ?: return null
                    } else 0L
                    if (delta == 0L || count == 0L || (length - tail) / delta != count ||
                        (length - tail) % delta != 0L) return null
                    return timing(ticks * 1000.0 / scale, units * 1000.0 / delta)
                }
            }
        }
    }
}
