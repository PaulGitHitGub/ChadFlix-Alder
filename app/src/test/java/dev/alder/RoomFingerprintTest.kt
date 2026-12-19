package dev.alder

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLStreamHandler

class RoomFingerprintTest {
    private val first = ByteArray(65536) { it.toByte() }
    private val last = ByteArray(65536) { (255 - it).toByte() }
    private val salt = ByteArray(16) { it.toByte() }
    private val movie = "tt1234567"
    private val ranges = mutableListOf<String>()
    private val observed = mutableListOf<String?>()
    private val headers = mapOf("X-Fixture" to "test")

    // In-memory connections only, including redirects. No listener, DNS or media files.
    private inner class Reply(url: URL) : HttpURLConnection(url) {
        var code = 206
        var body = first
        val fields = java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        override fun getHeaderField(name: String) = fields[name]
        override fun getResponseCode(): Int {
            ranges.add(getRequestProperty("Range"))
            observed += getRequestProperty("X-Fixture")
            if (code == 302) assertEquals("identity", getRequestProperty("Accept-Encoding"))
            return code
        }
        override fun getInputStream() = body.inputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }

    private fun link(path: String = "movie", size: Long = 5000000000L, change: Reply.(Boolean) -> Unit = {}) =
        URL(null, "https://fixture.invalid/$path", object : URLStreamHandler() {
            override fun openConnection(u: URL): HttpURLConnection = Reply(u).apply {
                val head = ranges.size % 2 == 0
                body = if (head) first else last
                val span = if (head) "0-65535" else "${size - 65536}-${size - 1}"
                fields["Content-Range"] = "bytes $span/$size"
                change(head)
            }
        })

    private fun check(url: URL = link(), local: Long = 600000, host: Long = 600000,
                      expected: Long = 600000, hls: Boolean = false, id: String = movie,
                      nonce: ByteArray = salt, canceled: () -> Boolean = { false }): RoomIdentity.Fingerprint? {
        ranges.clear()
        if (!RoomIdentity.playable(local, host, expected, true, hls)) return null
        return RoomIdentity.fingerprint(id, nonce, url, headers, canceled)
    }

    @Test fun exactVectorMatchesAcrossLinksAndSharesTheChapterHeader() {
        val file = check()!!
        assertEquals(listOf("bytes=0-65535", "bytes=4999934464-4999999999"), ranges)
        assertEquals("qzyy7tjFH3tjZTsEK0sJP9ivVWzagXlQGICfhBZCfpQ", file.check)
        assertArrayEquals(first, file.first)
        assertEquals(file.check, check(link("engine"))!!.check)
        assertEquals(file.check, check(local = 599000)!!.check)
        assertEquals(file.check, check(local = 601000)!!.check)
        assertNotEquals(file.check, check(id = "tt1234568")!!.check)
        assertNotEquals(file.check, check(nonce = salt.reversedArray())!!.check)
        assertNotEquals(file.check, check(link(size = 5000000001L))!!.check)
    }

    @Test fun rechecksBothEndsOnSameLinkAndOnRefresh() {
        val same = link()
        val original = check(same)!!.check
        last[0]++
        assertNotEquals(original, check(same)!!.check)
        assertEquals(2, ranges.size)
        last[0]--
        first[65000]++
        assertNotEquals(original, check(link("refreshed"))!!.check)
        assertEquals(2, ranges.size)
    }

    @Test fun rejectsBeforeOpeningAnyRange() {
        fun rejected(value: RoomIdentity.Fingerprint?) {
            assertNull(value)
            assertTrue(ranges.isEmpty())
        }
        rejected(check(local = 30000, host = 30000))
        rejected(check(local = 30000, host = 30000, expected = 0))
        rejected(check(local = 0, host = 0))
        rejected(check(local = 598999))
        rejected(check(local = 601001))
        rejected(check(id = "not-a-movie"))
        rejected(check(nonce = ByteArray(15)))
        rejected(check(hls = true))
        rejected(check(link("movie.M3U8?x")))
        rejected(check { true })
    }

    @Test fun rejectsShortReadsAndUnknownOrIncorrectRanges() {
        for (value in listOf("", "bytes 0-65535/*", "bytes 0-65534/9000000", "bytes 0-65535/65535",
            "bytes 0-65535/9223372036854775808", "bytes 0-65535/+9000000")) {
            assertNull(check(link { fields["Content-Range"] = value }))
        }
        assertNull(check(link { fields.clear() }))
        assertNull(check(link { code = 200 }))
        assertNull(check(link { fields["Content-Encoding"] = "gzip" }))
        assertNull(check(link { fields["Content-Length"] = "65535" }))
        assertNull(check(link { body = ByteArray(65535) }))
        assertNull(check(link { body = ByteArray(65537) }))
        assertNull(check(link { throw IOException() }))
        assertNull(check(link { head -> if (!head) fields["Content-Range"] = "bytes 4999934464-4999999999/5000000001" }))
        assertNull(check(link { head -> fields["ETag"] = if (head) "first" else "changed" }))
        assertNull(check(link { head -> if (!head) code = 200 }))
    }

    @Test fun hiddenPlaylistsAndCancellationStopBeforeTheTail() {
        assertNull(check(link { fields["Content-Type"] = "application/vnd.apple.mpegurl" }))
        assertEquals(1, ranges.size)
        assertNull(check(link { body = first.copyOf().also { "#EXTM3U".toByteArray().copyInto(it) } }))
        assertEquals(1, ranges.size)
        assertNull(check(link { body = first.copyOf().also { "\uFEFF #EXTM3U".toByteArray().copyInto(it) } }))
        assertEquals(1, ranges.size)
        assertNull(check { ranges.isNotEmpty() })
        assertEquals(1, ranges.size)
    }

    @Test fun resolvesOnceForBothRangesAndKeepsHeadersOnOriginalOriginOnly() {
        var visits = 0
        fun redirect(origin: String) = link {
            if (url.path == "/movie") {
                code = 302
                fields["Location"] = "$origin/file${++visits}"
            } else if (ranges.size == 1) {
                fields["Content-Range"] = "bytes 0-65535/5000000000"
                body = first
            } else {
                assertEquals("/file$visits", url.path)
                fields["Content-Range"] = "bytes 4999934464-4999999999/5000000000"
                body = last
            }
        }
        val same = check(redirect(""))!!.check
        assertEquals(listOf("test", "test", "test"), observed)
        observed.clear()
        assertEquals(same, check(redirect("https://other.invalid"))!!.check)
        assertEquals(2, visits)
        assertEquals(listOf("test", null, null), observed)
        assertEquals(listOf("bytes=0-65535", "bytes=0-65535", "bytes=4999934464-4999999999"), ranges)
    }

    @Test fun rejectsAnotherRedirectOnTheTail() {
        assertNull(check(link { head -> if (!head) {
            code = 302
            fields["Location"] = "/replacement"
        } }))
        assertEquals(2, ranges.size)
    }

    @Test fun crossHostRedirectDoesNotForwardPrivateHeadersAndSoloStillAcceptsPartial200() {
        val redirected = link {
            if (url.host == "fixture.invalid") {
                code = 302
                fields["Location"] = "https://other.invalid/file"
            } else {
                code = 200
                body = byteArrayOf(1, 2, 3)
            }
        }
        assertNull(check(redirected))
        assertEquals(listOf("test", null), observed)
        val solo = link { code = 200; body = byteArrayOf(1, 2, 3) }
        assertArrayEquals(byteArrayOf(1, 2, 3), MkvChapters.range(solo, 0, headers)!!.bytes)
    }

    @Test fun onlyExplicitCachedRowsInOrderWithoutOpeningAny() {
        val rows = listOf("[TB⬇️]", "[TB download]", "[Mystery+]", "untagged", "[RD]", "[TB+]", "[RD⚡]").map {
            Stream(it, "", "https://unknown.invalid/synthetic.mkv", emptyMap(), 0L, null, null)
        }
        assertEquals(rows.takeLast(2), RoomIdentity.guestCandidates(rows).toList())
        assertTrue(ranges.isEmpty())
    }
}
