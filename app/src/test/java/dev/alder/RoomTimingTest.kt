package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLStreamHandler
import java.nio.ByteBuffer

internal class RoomTimingTest {
    private val movie = "tt1234567"
    private val cinema = RoomTiming(5005, 23976)
    private val reads = mutableListOf<Long>()

    // FFmpeg testsrc2 with silent audio before video, truncated immediately before media.
    // Preserve the actual mdat length and end moov. Simulate the missing payload with zeros.
    private fun fixture(name: String) = javaClass.getResourceAsStream("/room/" + name)!!.use { it.readBytes() }
    private fun file(name: String): ByteArray {
        val size = when (name) {
            "cinema.mp4" -> 676213
            "pal.mp4" -> 722986
            "extended.mkv" -> 1131711
            else -> 675518
        }
        val bytes = fixture(name + ".head").copyOf(size)
        if (name == "cinema.mp4") fixture(name + ".moov").let { it.copyInto(bytes, size - it.size) }
        return bytes
    }

    private fun link(bytes: ByteArray, change: Boolean = false) =
        URL(null, "https://fixture.invalid/movie", object : URLStreamHandler() {
            override fun openConnection(u: URL) = object : HttpURLConnection(u) {
                val start get() = getRequestProperty("Range").substringAfter('=').substringBefore('-').toInt()
                override fun getResponseCode(): Int {
                    reads += start.toLong()
                    assertEquals("bytes=" + start + "-" + (start + 65535), getRequestProperty("Range"))
                    return 206
                }
                override fun getHeaderField(name: String) = when (name) {
                    "Content-Range" -> getRequestProperty("Range").replace('=', ' ') + "/" + bytes.size
                    "ETag" -> if (change && reads.size > 2) "changed" else "same"
                    else -> null
                }
                override fun getInputStream() = bytes.inputStream(start, 65536)
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
            }
        })

    private fun row(title: String, path: String = "synthetic.mkv") =
        Stream(title, "", path, emptyMap(), 0, null, null)

    private fun probe(bytes: ByteArray, host: RoomTiming? = null, stream: Stream = row("1080p"),
                      old: RoomIdentity.Copy? = null, change: Boolean = false) =
        RoomIdentity.inspect(movie, stream, link(bytes, change), emptyMap(), 5000, old) { false }
            ?.takeIf { host == null || host.matches(it.timing) }

    @Test fun differentContainersAndResolutionsMatchWithoutSendingFileIdentity() {
        val host = probe(file("cinema.mp4"))!!
        assertEquals(cinema, host.timing)
        assertEquals(listOf(0L, 676213L - 65536), reads)
        val guest = probe(file("cinema.mkv"), host.timing, row("720p"))!!
        assertEquals(RoomTiming(5013, 23976), guest.timing)
        assertNotEquals(host.check, guest.check)
        assertEquals(65536, guest.first.size)
        assertEquals(RoomTiming(5000, 25000), probe(file("pal.mp4"))!!.timing)
        assertNull(probe(file("pal.mp4"), cinema))
        assertEquals(RoomTiming(8021, 23976), probe(file("extended.mkv"))!!.timing)
        assertNull(probe(file("extended.mkv"), cinema))
    }

    @Test fun exactlyOneSecondEitherWayButNoFrameRateConversion() {
        for (delta in listOf(-1000, 1000)) assertTrue(cinema.matches(cinema.copy(duration = 5005L + delta)))
        for (delta in listOf(-1001, 1001)) assertFalse(cinema.matches(cinema.copy(duration = 5005L + delta)))
        assertFalse(cinema.matches(cinema.copy(fpsMilli = 24000)))
    }

    @Test fun skipsMediaToAnInteriorMoovAndReusesOnlyExactLocalEvidence() {
        val raw = file("cinema.mp4")
        val bytes = raw.copyOf(raw.size + 150000)
        val prior = probe(bytes)!!
        assertEquals(cinema, prior.timing)
        assertEquals(listOf(0L, bytes.size - 65536L, raw.size - 3944L), reads)
        reads.clear()
        assertEquals(cinema, probe(bytes, cinema, old = prior)!!.timing)
        assertEquals(2, reads.size)
        reads.clear()
        bytes[bytes.lastIndex]++
        assertNull(probe(bytes, cinema, old = prior, change = true))
        assertEquals(3, reads.size)
    }

    @Test fun largeMdatUsesItsExtendedSizeAndOneRangeAtTheEnd() {
        val head = fixture("cinema.mp4.head").copyOf(65536)
        val moov = fixture("cinema.mp4.moov")
        val size = 5_000_000_000L
        ByteBuffer.wrap(head).putInt(36, 1).putLong(44, size)
        val total = 36 + size + moov.size
        val result = RoomTiming.read(head, total) { start ->
            reads += start
            ByteArray(65536).also { moov.copyInto(it, it.size - moov.size) }
        }
        assertEquals(cinema, result)
        assertEquals(listOf(total - 65536), reads)
    }

    @Test fun decoderPlaceholderAndFrameRateCannotBeBypassedByPreviousEvidence() {
        val bytes = file("cinema.mp4")
        val cached = row("[RD+] 720p")
        val prior = probe(bytes, cinema, cached)!!
        assertNull(probe(bytes, cinema.copy(fpsMilli = 25000), cached, prior))
        assertNull(RoomIdentity.inspect(movie, cached, link(bytes), emptyMap(), 7200000, prior) { false })
    }

    @Test fun invalidSizesMissingTimingAndVariableFrameRatesFailClosed() {
        val bad = file("pal.mp4")
        ByteBuffer.wrap(bad).putInt(28, 4)
        assertNull(probe(bad))
        val variable = file("pal.mp4")
        val index = String(variable, Charsets.ISO_8859_1).lastIndexOf("stts")
        ByteBuffer.wrap(variable).putInt(index + 8, 2)
        assertNull(probe(variable))
        val missing = file("cinema.mkv")
        missing[416] = 0 // Video DefaultDuration. The audio field at 321 must not substitute.
        assertNull(probe(missing))
        assertNull(probe(ByteArray(140000)))
    }

    @Test fun firstVideoWithMissingDurationDoesNotUseAnotherVideoTrack() {
        val bytes = file("cinema.mkv")
        bytes[320] = 1 // First track now video
        bytes[323] = 0x84.toByte() // Replace its DefaultDuration with an unknown element
        assertNull(probe(bytes))
    }

    @Test fun acceptsOnlyASingleClippedLastSampleAfterAnOtherwiseConstantTrack() {
        val raw = file("pal.mp4")
        val text = String(raw, Charsets.ISO_8859_1)
        val at = text.lastIndexOf("stts")
        val bytes = raw.copyOf(raw.size + 8)
        raw.copyInto(bytes, at + 28, at + 20)
        val data = ByteBuffer.wrap(bytes)
        for (box in listOf("moov", "trak", "mdia", "minf", "stbl", "stts")) {
            val size = text.lastIndexOf(box, at) - 4
            data.putInt(size, data.getInt(size) + 8)
        }
        val count = data.getInt(at + 12)
        val delta = data.getInt(at + 16)
        data.putInt(at + 8, 2).putInt(at + 12, count - 1).putInt(at + 20, 1).putInt(at + 24, delta - 1)
        data.putInt(text.lastIndexOf("mdhd", at) + 20, count * delta - 1)
        assertEquals(RoomTiming(5000, 25000), probe(bytes)!!.timing)
        data.putInt(at + 20, 2)
        assertNull(probe(bytes))
    }

    @Test fun retryOnceWithoutMistakingUnreadableOrInterruptedForMismatch() {
        val rows = listOf(row("[TB+] 720p"), row("[RD+] 1080p"))
        var tries = 0
        val retry = RoomIdentity.select(rows.take(1), cinema, { false }) {
            if (++tries == 1) throw IllegalArgumentException("invalid header")
            probe(file("cinema.mkv"), stream = it)
        }
        assertSame(rows.first(), retry.copy!!.row)
        assertFalse(retry.unreadable)
        assertEquals(2, tries)
        tries = 0
        val mixed = RoomIdentity.select(rows, cinema, { false }) {
            tries++
            if (it === rows.first()) throw java.net.SocketTimeoutException()
            probe(file("pal.mp4"), stream = it)
        }
        assertEquals(3, tries)
        assertTrue(mixed.unreadable && mixed.copy == null)
        tries = 0
        val stopped = RoomIdentity.select(rows, cinema, { tries > 0 }) { tries++; null }
        assertTrue(stopped.unreadable && stopped.copy == null)
        assertEquals(1, tries)
        val partial = RoomIdentity.select(rows, cinema, { tries > 1 }) {
            tries++
            probe(file("cinema.mkv"), stream = it)
        }
        assertSame(rows.first(), partial.copy!!.row)
    }

    @Test fun explicitHostChoiceUsesTheOpenedLinkRegardlessOfGuestEligibility() {
        val torrent = Stream.from(JSONObject().put("infoHash", "b".repeat(40)), true)!!
        val chosen = listOf(torrent, row("plain"), row("[TB⬇️] 1080p"), row("[RD]"), row("[Mystery+]"))
        assertTrue(RoomIdentity.guestCandidates(chosen).none())
        for (stream in chosen) {
            reads.clear()
            val timing = RoomIdentity.hostTiming(stream, link(file("cinema.mp4")), emptyMap(), 5000) { false }
            assertEquals(cinema, timing)
            assertEquals(2, reads.size)
        }
        reads.clear()
        assertEquals(RoomTiming(5013, 23976),
            RoomIdentity.hostTiming(torrent, link(file("cinema.mkv")), emptyMap(), 5000) { false })
        assertEquals(listOf(0L), reads)
        reads.clear()
        assertNull(RoomIdentity.hostTiming(torrent, link(file("cinema.mkv")), emptyMap(), 5000) { true })
        assertTrue(reads.isEmpty())
        assertNull(RoomIdentity.hostTiming(row("plain"), link(ByteArray(140000)), emptyMap(), 5000) { false })
        assertEquals(listOf(0L, 0L), reads)
    }

    @Test fun aDecoderAverageOffByOneThousandthNeverOverridesAnAvailableHeader() {
        val header = RoomIdentity.hostTiming(row("plain"), link(file("cinema.mp4")), emptyMap(), 5000) { false }
        for (fps in listOf(23.975f, 23.977f)) {
            assertFalse(cinema.matches(RoomTiming.forHost(null, 5005, fps)!!))
            assertEquals(cinema, RoomTiming.forHost(header, 5005, fps))
        }
        assertEquals(cinema, RoomTiming.forHost(header, 5005, null))
        assertNull(RoomTiming.forHost(null, 5005, null))
    }

    @Test fun hostDecoderUsesThousandthsAndRejectsUnsetOrInvalidMeasurements() {
        assertEquals(cinema, RoomTiming.forHost(null, 5005, 24000f / 1001))
        assertEquals(RoomTiming(5005, 24000), RoomTiming.forHost(null, 5005, 24f))
        for (rate in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY, 1001f))
            assertNull(RoomTiming.forHost(null, 5005, rate))
        for (ms in listOf(Long.MIN_VALUE, -1L, 0L, 21600001L)) assertNull(RoomTiming.forHost(null, ms, 25f))
    }

    @Test fun cachedOnlyAndBestMatchingHeightInFirstFiveEligibleRows() {
        val torrent = Stream.from(JSONObject().put("infoHash", "a".repeat(40)).put("fileIdx", 0), true)!!
        val rows = listOf(row("[TB download]"), row("[RD]"), row("unknown", "opaque"), torrent,
            row("[TB+] 720p"), row("[RD+] 2160p", "opaque"), row("[RD+] 1080p"),
            row("[TB+] 720p"), row("[TB+] 1080p"), row("[TB+] 2160p"))
        val tried = mutableListOf<Stream>()
        val best = RoomIdentity.select(rows, cinema, { false }) {
            tried += it
            probe(file(when (tried.size) {
                1 -> "extended.mkv"
                2, 3 -> "pal.mp4"
                else -> "cinema.mkv"
            }), stream = it)
        }
        assertEquals(rows.slice(4..8), tried)
        assertSame(rows[8], best.copy!!.row)
        assertFalse(best.unreadable)
        val confirmed = probe(file("cinema.mkv"), cinema, torrent)!!
        reads.clear()
        assertEquals(cinema.fpsMilli, probe(file("cinema.mkv"), cinema, torrent, confirmed)!!.timing.fpsMilli)
        assertTrue(reads.isEmpty())
    }
}
