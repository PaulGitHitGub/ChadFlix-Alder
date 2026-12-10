package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoSourceReasonsTest {
    private val names = listOf("Torrentio", "MediaFusion", "Trailers")

    // The words are resources on the TV; these name which line was picked and for whom.
    private val words = object : SourceWords {
        override fun failed(count: Int, names: String) = "failed $names"
        override fun torrentsOnly(names: String) = "torrents $names"
        override fun linksOnly(names: String) = "links $names"
        override fun unplayable(count: Int) = "unplayable $count"
        override fun uncached(count: Int, name: String) = "uncached $count $name"
        override fun none() = "none"
        override fun reason(e: Throwable) = failureReason(e)
    }

    @Test fun saysWhyEachAddonGaveNothing() {
        val reasons = noSourceReasons(names, arrayOf(null, HttpError(403), null), intArrayOf(12, 0, 0), intArrayOf(0, 0, 2), 0, words)
        assertEquals(listOf("failed MediaFusion: key or sign-in refused", "torrents Torrentio", "links Trailers"), reasons)
    }

    @Test fun torrentsOutweighLinks() {
        assertEquals(listOf("torrents Torrentio"),
            noSourceReasons(listOf("Torrentio"), arrayOf(null), intArrayOf(3), intArrayOf(1), 0, words))
    }

    @Test fun underAListOnlyFixableReasons() {
        val reasons = hiddenSourceReasons(names, arrayOf(null, HttpError(403), null), intArrayOf(12, 0, 0), words)
        assertEquals(listOf("failed MediaFusion: key or sign-in refused", "torrents Torrentio"), reasons)
        assertEquals(emptyList<String>(), hiddenSourceReasons(names, arrayOfNulls(3), intArrayOf(0, 0, 0), words))
    }

    @Test fun nothingAtAll() {
        assertEquals(listOf("none"), noSourceReasons(listOf("Torrentio"), arrayOf(null), intArrayOf(0), intArrayOf(0), 0, words))
    }

    @Test fun hiddenUncachedSourcesAreNamedNotCalledNone() {
        // Torrentio found 6 "[RD download]" releases, all hidden: not "your add-ons have no sources".
        assertEquals(listOf("uncached 6 Torrentio"),
            noSourceReasons(listOf("Torrentio"), arrayOf(null), intArrayOf(0), intArrayOf(0), 0, words, intArrayOf(6)))
    }

    @Test fun setupPageLeavesKeysOut() {
        assertEquals("https://torrentio.strem.fun/configure",
            freshConfigureUrl("https://torrentio.strem.fun/providers=yts,eztv|realdebrid=ABC123"))
        assertEquals("https://aiostreams.example/stremio/configure",
            freshConfigureUrl("https://aiostreams.example/stremio/eyJ1dWlkIjoiMTIzNDU2Nzg5MCJ9eyJ1dWlk"))
        assertEquals("https://host.example/addon/configure", freshConfigureUrl("https://host.example/addon"))
        assertEquals("http://192.168.2.10:7000/configure", freshConfigureUrl("http://192.168.2.10:7000"))
    }

    @Test fun plainFailureReasons() {
        assertEquals("key or sign-in refused", failureReason(HttpError(401)))
        assertEquals("too many requests", failureReason(HttpError(429)))
        assertEquals("having problems", failureReason(HttpError(503)))
        assertEquals("HTTP 400", failureReason(HttpError(400)))
        assertEquals("timed out", failureReason(java.net.SocketTimeoutException()))
        assertTrue(refusedKey(HttpError(403)))
        assertFalse(refusedKey(HttpError(500)))
    }
}
