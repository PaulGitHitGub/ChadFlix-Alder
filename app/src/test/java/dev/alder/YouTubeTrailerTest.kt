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
    private fun video(width: Int, label: String, codec: String = "vp9", only: Boolean = true) =
        VideoStream.Builder().setContent("https://test/video", true).setId("313")
            .setIsVideoOnly(only).setResolution(label).setItagItem(ItagItem.getItag(313).apply {
                setWidth(width)
                setCodec(codec)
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

    @Test fun tierAndCroppedWidthRespectCeilingAndFallback() {
        val hd = video(1920, "1036p")
        val qhd = video(2560, "1382p")
        val uhd = video(3840, "2072p", "vp09.00.50.08")
        val labelled = video(2520, "1440p60")
        assertSame(uhd, trailerVideo(listOf(hd, uhd, qhd), 2160))
        assertSame(qhd, trailerVideo(listOf(hd, uhd, qhd), 1440))
        assertSame(qhd, trailerVideo(listOf(hd, qhd), 2160))
        assertSame(labelled, trailerVideo(listOf(hd, labelled), 1440))
        assertSame(hd, trailerVideo(listOf(hd, uhd), 1440))
        assertNull(trailerVideo(listOf(uhd, video(1280, "720p")), 1440))
    }

    @Test fun neverAv1OrMuxedAndOnlyHdAllowsAvc() {
        val hd = video(1920, "1080p")
        val avc = video(1920, "1080p", "avc1.640028")
        val rejected = listOf(video(3840, "2160p", "av01.0.12M.08"), video(2560, "1440p", "avc1"),
            video(1920, "1080p", "av01"), video(3840, "2160p", only = false))
        assertNull(trailerVideo(rejected, 2160))
        assertSame(avc, trailerVideo(rejected + avc, 2160))
        assertSame(hd, trailerVideo(rejected + avc + hd, 2160))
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

    @Test fun onlyFirstForbiddenRetriesAllOtherFailuresFallThrough() {
        val attempt = YouTubeTrailer(2160)
        assertTrue(attempt.refreshOn403(IllegalStateException(HttpError(403))))
        assertFalse(attempt.refreshOn403(HttpError(403)))
        for (error in listOf(null, TimeoutException(), HttpError(404), IllegalStateException("extract"), Exception("player"))) {
            assertFalse(YouTubeTrailer(1440).refreshOn403(error))
        }
    }
}
