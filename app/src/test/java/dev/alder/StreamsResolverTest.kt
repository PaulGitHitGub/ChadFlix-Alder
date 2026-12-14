package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamsResolverTest {

    private fun stream(
        title: String = "Test Stream",
        url: String = "https://example.com/stream.mkv",
        filename: String? = "test.mkv",
        size: Long = 1_000_000_000L,
        bingeGroup: String? = null
    ): Stream = Stream(
        title = title,
        description = "",
        url = url,
        headers = emptyMap(),
        size = size,
        filename = filename,
        bingeGroup = bingeGroup
    )

    @Test
    fun readyStreamsStopsAtNullWhenGapsDisallowed() {
        val s1 = stream("s1")
        val s2 = stream("s2")
        val s3 = stream("s3")
        val answers: Array<List<Stream>?> = arrayOf(listOf(s1), null, listOf(s3))

        val withoutGaps = readyStreams(answers, allowGaps = false)
        assertEquals(listOf(s1), withoutGaps)

        val withGaps = readyStreams(answers, allowGaps = true)
        assertEquals(listOf(s1, s3), withGaps)
    }

    @Test
    fun automaticPlaybackExhaustsPreferredMatchesBeforeFallbacks() {
        val hindi = stream("Movie 1080p Hindi", filename = "last-played.mkv")
        val unknown = stream("Movie 1080p MULTI")
        val polish = stream("Movie 1080p Polish")
        val polishBackup = requireNotNull(Stream.from(JSONObject()
            .put("name", "Movie 1080p")
            .put("infoHash", "1234567890abcdef1234567890abcdef12345678")
            .put("behaviorHints", JSONObject().put("filename", "Movie.POL.mkv")), allowTorrents = true))
        val morePolish = listOf(stream("Another Polish release"), stream("Fourth Polish release"))
        val french = stream("Movie 1080p French")
        val english = stream("Movie 1080p English")
        val answers: Array<List<Stream>?> = arrayOf(listOf(hindi, unknown, english, french), null, listOf(polish, polishBackup) + morePolish)
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 1080)

        val ranked = StreamsResolver.rank(
            readyStreams(answers, allowGaps = true),
            tv, 0, hindi.filename, null, false, { 0 }
        )
        val polishAttempts = (listOf(polish) + morePolish + polishBackup).map { PlaybackSource(it, "pl") }
        val englishAttempts = listOf(PlaybackSource(unknown, "en"), PlaybackSource(english, "en"))

        assertEquals(polishAttempts, StreamsResolver.playbackQueue(ranked, StreamsResolver.languageOrder("pl", "")))
        assertEquals(polishAttempts + englishAttempts, StreamsResolver.playbackQueue(ranked, StreamsResolver.languageOrder("pl", "en")))
        assertEquals(polishAttempts + PlaybackSource(french, "fr") + englishAttempts,
            StreamsResolver.playbackQueue(ranked, StreamsResolver.languageOrder("pl", "fr")))
        assertEquals(listOf("en", "fr"), StreamsResolver.languageOrder("en", "fr"))
        assertEquals(listOf("pt-BR", "en"), StreamsResolver.languageOrder("pt-BR", "pt"))
        assertEquals(listOf(hindi, unknown, english), StreamsResolver.playbackQueue(ranked, emptyList()).map { it.stream })
    }

    @Test
    fun ranksSharpestSourceThatFitsFirst() {
        val sd = stream("Movie 720p WEB-DL")
        val hd = stream("Movie 1080p WEB-DL")
        val uhd = stream("Movie 2160p WEB-DL")
        val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 1080)
        val uhdTv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = false, height = 2160)

        fun rank(device: Device, override: Int = 0, prefer: (Stream) -> Int = { 0 }) =
            StreamsResolver.rank(listOf(sd, hd, uhd), device, override, null, null, false, prefer)

        assertEquals(listOf(hd, sd, uhd), rank(tv))
        assertEquals(listOf(uhd, hd, sd), rank(uhdTv))
        assertEquals(listOf(uhd, hd, sd), rank(tv, override = 2160))
        assertEquals(listOf(hd, sd, uhd), rank(uhdTv, override = 1080))
        // A viewer's preference (language, release, HDR) still beats resolution.
        assertEquals(listOf(sd, uhd, hd), rank(uhdTv, prefer = { if (it === sd) 1 else 0 }))
    }

    @Test
    fun wantedFiltersCamReleases() {
        val cam = stream("Movie (CAM)")
        assertTrue(cam.cam)

        val nonCam = stream("Movie 1080p BluRay")
        assertFalse(nonCam.cam)
    }

    @Test fun titlesAndTransportStreamExtensionsAreNotCameraTags() {
        for (file in listOf("Body.Cam.2026.1080p.WEB-DL.ts", "Cam (2018) BluRay.mkv", "Movie.2026.WEB-DL.ts",
                "Camera.Cameron.Camelot.Cats.DTS-HD.mkv")) {
            assertFalse(file, stream(filename = file).cam)
            assertFalse(file, stream(file).cam)
        }
        assertTrue(stream("Torrentio CAM", filename = "Body.Cam.2026.ts").cam)
        assertTrue(stream(filename = "Body.Cam.2026.CAM.x264.mkv").cam)
        assertTrue(stream(filename = "Movie.2026.TS.x264.ts").cam)
        assertTrue(stream("Movie.2026.TS 1080p").cam)
        assertTrue(stream("TS", filename = "Movie.ts").cam)
    }

    @Test
    fun cancellableCanBeCanceled() {
        var canceled = false
        val c = object : Cancellable {
            override fun cancel() { canceled = true }
        }
        assertFalse(canceled)
        c.cancel()
        assertTrue(canceled)
    }

    private fun streamAddon(id: String, name: String, transportUrl: String): Addon = Addon(
        JSONObject()
            .put("transportUrl", transportUrl)
            .put(
                "manifest",
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("resources", JSONArray().put("stream"))
                    .put("types", JSONArray().put("movie"))
            )
    )

    @Test
    fun mergeStreamAddonsPrefersOwnAddonsOverLenderAddons() {
        val ownTorrentio = streamAddon("com.torrentio", "Own Torrentio", "https://torrentio.example/own/manifest.json")
        val ownAio = streamAddon("com.aiostreams.own", "Own AIO", "https://aio.example/shared/manifest.json")
        val lenderTorrentio = streamAddon("com.torrentio", "Lender Torrentio", "https://torrentio.example/lender/manifest.json")
        val lenderAioSameUrl = streamAddon("com.aiostreams.lender", "Lender AIO", "https://aio.example/shared/manifest.json")
        val lenderComet = streamAddon("com.comet", "Lender Comet", "https://comet.example/lender/manifest.json")

        val merged = StreamsResolver.mergeStreamAddons(
            own = listOf(ownTorrentio, ownAio),
            lent = listOf(lenderTorrentio, lenderAioSameUrl, lenderComet),
            type = "movie",
            videoId = "tt1234567"
        )

        assertEquals(listOf(ownTorrentio, ownAio, lenderComet), merged)
    }

    @Test
    fun automaticPlaySkipsSourcesTaggedUncached() {
        assertFalse(StreamsResolver.notUncached(stream("[RD download] Torrentio\n4k")))
        assertFalse(StreamsResolver.notUncached(stream("[TB⏳] AIOStreams")))
        assertTrue(StreamsResolver.notUncached(stream("[RD+] Torrentio\n4k")))
        assertTrue(StreamsResolver.notUncached(stream("[RD⚡] Comet")))
        // Untagged (cached unknown) and direct links still play; the placeholder check catches an untagged one.
        assertTrue(StreamsResolver.notUncached(stream("Torrentio", url = "https://real-debrid.com/d/abc")))
        assertTrue(StreamsResolver.notUncached(stream("Direct")))
    }

    @Test
    fun anAnswerLosesOnlyItsUncachedSources() {
        val ready = stream("[RD+] Torrentio\n4k")
        val untagged = stream("Direct")
        assertEquals(listOf(ready, untagged),
            StreamsResolver.filterUncached(listOf(stream("[RD download] Torrentio\n4k"), ready, stream("[TB⏳] AIOStreams"), untagged)))
    }

    @Test
    fun aShortClipIsAPlaceholderWhenTheTitleRunsFiveMinutesOrMore() {
        val film = 7_200_000L
        assertTrue(placeholderClip(30_000L, live = false, expectedMs = film, orElse = false)) // the add-on's 30 s clip, any add-on
        assertTrue(placeholderClip(119_000L, live = false, expectedMs = 42 * 60_000L, orElse = false))
        assertTrue(placeholderClip(30_000L, live = false, expectedMs = 5 * 60_000L, orElse = false))
        assertFalse(placeholderClip(2 * 60_000L, live = false, expectedMs = film, orElse = true)) // a real short episode
        assertFalse(placeholderClip(film, live = false, expectedMs = film, orElse = true)) // the film itself
        // A real short video plays: a 1-minute minisode or a 3-minute short film, even from a debrid service.
        assertFalse(placeholderClip(60_000L, live = false, expectedMs = 60_000L, orElse = true))
        assertFalse(placeholderClip(100_000L, live = false, expectedMs = 3 * 60_000L, orElse = true))
        // Length unknown: as before, a debrid link (at the start) or any episode (at its end) counts.
        assertTrue(placeholderClip(30_000L, live = false, expectedMs = 0L, orElse = true))
        assertFalse(placeholderClip(30_000L, live = false, expectedMs = 0L, orElse = false))
        assertFalse(placeholderClip(androidx.media3.common.C.TIME_UNSET, live = false, expectedMs = film, orElse = true)) // length not known yet
        assertFalse(placeholderClip(30_000L, live = true, expectedMs = film, orElse = true))
    }

    @Test
    fun theExpectedLengthIsTheEpisodesOwnFirstAndASpecialsOnlyItsOwn() {
        assertEquals(42 * 60_000L, expectedRuntimeMs("42", "47 min", "50 min", special = false)) // TMDB's runtime, kept as minutes
        assertEquals(60_000L, expectedRuntimeMs("1", "47 min", "50 min", special = false)) // a minisode in a normal-length show
        assertEquals(127 * 60_000L, expectedRuntimeMs(null, "2h 07m", null, special = false))
        assertEquals(50 * 60_000L, expectedRuntimeMs(null, null, "50 min", special = false))
        assertEquals(0L, expectedRuntimeMs(null, null, null, special = false))
        // A season 0 special: its own only, never the show's; unknown, it is never taken for a placeholder.
        assertEquals(2 * 60_000L, expectedRuntimeMs("2", "47 min", "50 min", special = true))
        assertEquals(null, expectedRuntimeMs(null, "47 min", "50 min", special = true))
        // Then, as for any unknown length, the debrid link decides: its 30 s clip is skipped, a real short special from elsewhere plays.
        val unknownSpecial = expectedRuntimeMs(null, "47 min", "50 min", special = true) ?: 0L
        assertTrue(placeholderClip(30_000L, live = false, expectedMs = unknownSpecial, orElse = true))
        assertFalse(placeholderClip(90_000L, live = false, expectedMs = unknownSpecial, orElse = false))
        // A special with its own short runtime plays from any source.
        assertFalse(placeholderClip(90_000L, live = false, expectedMs = expectedRuntimeMs("2", null, "50 min", special = true)!!, orElse = true))
    }
}
