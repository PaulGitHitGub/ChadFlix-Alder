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
        RoomIdentity.inspect(movie, stream, link(bytes, change), emptyMap(), 5000, host, old) { false }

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
        assertNull(RoomIdentity.inspect(movie, cached, link(bytes), emptyMap(), 7200000, cinema, prior) { false })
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

    @Test fun cachedOnlyAndBestMatchingHeightInFirstThreeEligibleRows() {
        val torrent = Stream.from(JSONObject().put("infoHash", "a".repeat(40)).put("fileIdx", 0), true)!!
        val rows = listOf(row("[TB download]"), row("[RD]"), row("unknown", "opaque"), torrent,
            row("720p"), row("[RD+] 2160p", "opaque"), row("1080p"), row("2160p"))
        val tried = mutableListOf<Stream>()
        val best = RoomIdentity.select(rows, { false }) {
            tried += it
            probe(file(if (it === rows[5]) "extended.mkv" else "cinema.mkv"), cinema, it)
        }
        assertEquals(rows.slice(4..6), tried)
        assertSame(rows[6], best!!.row)
        assertNull(RoomIdentity.select(rows, { true }) { error("cancelled") })
        val confirmed = probe(file("cinema.mkv"), cinema, torrent)!!
        reads.clear()
        assertEquals(cinema.fpsMilli, probe(file("cinema.mkv"), cinema, torrent, confirmed)!!.timing.fpsMilli)
        assertTrue(reads.isEmpty())
    }
}
