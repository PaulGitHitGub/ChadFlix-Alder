package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.Locale
import java.util.concurrent.TimeoutException

class YouTubeTrailerTest {
    private fun video(width: Int, label: String, codec: String = "vp9", only: Boolean = true,
                      tag: Int = 272, bitrate: Int = 1000) =
        VideoStream.Builder().setContent("https://test/video", true).setId(tag.toString())
            .setIsVideoOnly(only).setResolution(label).setItagItem(ItagItem.getItag(tag).apply {
                setWidth(width)
                setCodec(codec)
                setBitrate(bitrate)
                setContentLength(40_000_000)
            }).build()

    private fun audio(id: Int, codec: String, locale: Locale? = null, type: AudioTrackType? = null) =
        AudioStream.Builder().setContent("https://test/audio", true).setId(id.toString())
            .setAudioLocale(locale).setAudioTrackType(type).setItagItem(ItagItem.getItag(id).apply {
                setCodec(codec)
                setContentLength(500_000)
                setBitrate(if (id == 251) 120_000 else 60_000)
            }).build()

    @Test fun onlyExplicitHighTiersRequestYoutube() {
        assertEquals(listOf(1440, 2160), listOf(0, 480, 720, 1080, 1440, 2160, 4320).filter(::youtubeQuality))
    }

    @Test fun loadingResolutionFollowsSelectedVideoThenImdbFallback() {
        val imdb = orderTrailerStreams("Official Trailer in 4K", listOf("1080p" to "hd", "720p" to "sd"))
        val uhd = video(3840, "2072p")
        val qhd = video(2560, "1382p")
        fun label(vararg tracks: VideoStream) = trailerResolution(
            trailerVideo(tracks.toList(), 2160)?.let(::trailerTier), imdb.first(), "Auto")
        assertEquals("4K", label(uhd, qhd))
        assertEquals("1440p", label(qhd))
        assertEquals("1080p", label())
        assertEquals("720p", trailerResolution(null, imdb.last(), "Auto"))
        val low = orderTrailerStreams("Official Trailer in 4K", listOf("240p" to "vi1_270p.mp4?t=1", "SD" to "sd"))
            .associateBy { it.description }
        assertEquals("270p", trailerResolution(null, low.getValue("240p"), "Auto"))
        assertEquals("", trailerResolution(null, low.getValue("SD"), "Auto"))
        assertEquals("", trailerResolution(null, null, "Auto"))
    }

    @Test fun tierAndCroppedWidthRespectCeilingAndFallback() {
        val hd = video(1920, "1036p")
        val qhd = video(2560, "1382p")
        val uhd = video(3840, "2072p", "vp09.00.50.08")
        val labelled = video(2520, "1440p60")
        assertSame(uhd, trailerVideo(listOf(hd, uhd, qhd), 2160))
        assertSame(qhd, trailerVideo(listOf(hd, uhd, qhd), 1440))
        assertSame(qhd, trailerVideo(listOf(hd, qhd), 2160))
        assertSame(labelled, trailerVideo(listOf(hd, labelled), 1440))
        assertNull(trailerVideo(listOf(hd, uhd), 1440))
        assertNull(trailerVideo(listOf(uhd, video(1280, "720p")), 1440))
    }

    @Test fun knownItagsOverrideCroppedLabelsAndHdGoesToImdb() {
        for (tag in listOf(313, 315)) {
            val uhd = video(4096, "1716p", tag = tag)
            assertSame(uhd, trailerVideo(listOf(uhd), 2160))
            assertNull(trailerVideo(listOf(uhd), 1440))
        }
        for (tag in listOf(271, 308)) {
            val qhd = video(2560, "1080p", tag = tag)
            assertSame(qhd, trailerVideo(listOf(qhd), 2160))
            assertSame(qhd, trailerVideo(listOf(qhd), 1440))
        }
        val hd = listOf(video(2048, "1440p", tag = 248), video(1920, "1080p60", tag = 303),
            video(1920, "1080p", "avc1.640028", tag = 137))
        assertNull(trailerVideo(hd, 2160))
        assertNull(trailerVideo(hd, 1440))
    }

    @Test fun rejectsAv1MuxedAndProfileTwoAndBreaksSdrTiesByBitrateThenItag() {
        val hdr = video(3840, "2160p", "vp09.02.51.10", tag = 313, bitrate = 9000)
        val sdr = video(3840, "2160p", "vp09.00.51.08", tag = 313, bitrate = 8000)
        val lower = video(3840, "2160p60", tag = 315, bitrate = 7000)
        val tie = video(3840, "2160p60", tag = 315, bitrate = 8000)
        val rejected = listOf(video(3840, "2160p", "av01.0.12M.08"), video(2560, "1440p", "avc1"),
            hdr, video(3840, "2160p", only = false))
        assertNull(trailerVideo(rejected, 2160))
        assertSame(sdr, trailerVideo(rejected + lower + sdr, 2160))
        assertSame(tie, trailerVideo(listOf(sdr, tie), 2160))
        assertSame(tie, trailerVideo(listOf(tie, sdr), 2160))
    }

    @Test fun aac140ThenBestOpusAvoidsWrongDubsAndDescriptions() {
        val aac = audio(140, "mp4a.40.2")
        val english = audio(140, "mp4a.40.2", Locale.US, AudioTrackType.ORIGINAL)
        val original = audio(140, "mp4a.40.2", Locale.ITALY, AudioTrackType.ORIGINAL)
        val opus = audio(251, "opus")
        val rejected = listOf(audio(140, "mp4a.40.2", Locale.GERMANY, AudioTrackType.DUBBED),
            audio(140, "mp4a.40.2", Locale.US, AudioTrackType.DESCRIPTIVE), audio(139, "mp4a.40.5"))
        assertNull(trailerAudio(rejected))
        assertSame(opus, trailerAudio(rejected + audio(249, "opus") + opus))
        assertSame(aac, trailerAudio(rejected + opus + aac))
        assertSame(original, trailerAudio(rejected + original))
        assertSame(english, trailerAudio(rejected + original + english))
    }

    @Test fun officialEnglishTrailerThenValidAddonOrNoId() {
        fun main() = JSONObject("""{"key":"c51ND9Hdbw0","site":"YouTube","name":"Official Trailer","type":"Trailer","iso_639_1":"en","official":true}""")
        val other = listOf(main().put("name", "Final Trailer"), main().put("type", "Teaser"),
            main().put("site", "Vimeo"), main().put("iso_639_1", "de"), main().put("official", false), main().put("key", ""))
        assertEquals("c51ND9Hdbw0", trailerId(other + main(), "QftAW9TTmuQ"))
        assertEquals("QftAW9TTmuQ", trailerId(other, "QftAW9TTmuQ"))
        assertNull(trailerId(other, null))
        assertNull(trailerId(emptyList(), "invalid"))
    }

    @Test fun officialVariantsPreferNewestThenLargest() {
        fun clip(name: String, key: String, day: Int, size: Int) = JSONObject()
            .put("key", key).put("site", "YouTube").put("type", "Trailer").put("name", name)
            .put("iso_639_1", "en").put("official", true).put("published_at", "2026-03-0${day}T00:00:00Z").put("size", size)
        val old = clip("Official Trailer", "aaaaaaaaaaa", 1, 2160)
        val newer = clip("Official Trailer 2", "bbbbbbbbbbb", 2, 720)
        val main = clip("Official Main Trailer", "ccccccccccc", 2, 1080)
        val other = clip("Official Trailer Reaction", "ddddddddddd", 3, 2160)
        assertEquals("bbbbbbbbbbb", trailerId(listOf(old, newer, other), null))
        assertEquals("ccccccccccc", trailerId(listOf(newer, old, main, other), null))
    }

    @Test fun onlyFirstForbiddenRetriesAllOtherFailuresFallThrough() {
        val attempt = YouTubeTrailer(2160)
        assertTrue(attempt.refreshOn403(IllegalStateException(HttpError(403))))
        assertFalse(attempt.refreshOn403(HttpError(403)))
        for (error in listOf(null, TimeoutException(), HttpError(404), IllegalStateException("extract"), Exception("player"))) {
            assertFalse(YouTubeTrailer(1440).refreshOn403(error))
        }
    }
}
