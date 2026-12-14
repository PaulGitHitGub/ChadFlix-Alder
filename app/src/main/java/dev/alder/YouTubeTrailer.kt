package dev.alder

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream as Track
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL

internal fun trailerId(videos: List<JSONObject>, addon: String?): String? {
    val valid = Regex("[a-zA-Z0-9_-]{11}")
    val official = Regex("Official (?:Main )?Trailer(?: #?[0-9]+)?", RegexOption.IGNORE_CASE)
    return videos.filter {
        it.optBoolean("official") && it.optString("iso_639_1") == "en" && it.optString("site") == "YouTube" &&
            it.optString("type") == "Trailer" && official.matches(it.optString("name").trim()) &&
            valid.matches(it.optString("key"))
    }.maxWithOrNull(compareBy({ it.text("published_at").orEmpty() }, { it.optInt("size") }))
        ?.getString("key") ?: addon?.takeIf(valid::matches)
}

private fun Track.playable() = isUrl && content.startsWith("https://") &&
    deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && (itagItem?.contentLength ?: 0) > 0

internal fun trailerTier(video: VideoStream) = when (video.itag) {
    313, 315 -> 2160
    271, 308 -> 1440
    248, 303 -> 1080
    else -> when (video.width) {
        3840 -> 2160
        2560 -> 1440
        1920 -> 1080
        else -> video.getResolution().substringBefore('p').toIntOrNull()
    }
}

internal fun trailerVideo(videos: List<VideoStream>, quality: Int): VideoStream? =
    videos.filter { it.isVideoOnly() && it.playable() }.mapNotNull { video ->
        // The Shield needs SDR VP9. Profile 2 is 10-bit, even when the tier matches.
        val codec = video.codec?.lowercase() ?: return@mapNotNull null
        if (codec != "vp9" && codec != "vp09" && !codec.startsWith("vp09.00.")) return@mapNotNull null
        val tier = trailerTier(video) ?: return@mapNotNull null
        // Leave HD to the regular IMDb list.
        if (tier <= quality && youtubeQuality(tier)) tier to video else null
    }.maxWithOrNull(compareBy({ it.first }, { it.second.bitrate }, { it.second.itag }))?.second

internal fun trailerAudio(audio: List<AudioStream>): AudioStream? = audio.filter {
    it.playable() && it.audioTrackType != AudioTrackType.DESCRIPTIVE && it.audioTrackType != AudioTrackType.SECONDARY &&
        (it.audioLocale?.language == "en" || it.audioTrackType == AudioTrackType.ORIGINAL ||
            (it.audioLocale == null && it.audioTrackType == null)) &&
        (it.codec == "opus" || (it.id == "140" && it.codec == "mp4a.40.2"))
}.maxWithOrNull(compareBy({ it.id == "140" }, { it.audioLocale?.language == "en" },
    { it.audioTrackType == AudioTrackType.ORIGINAL }, { it.bitrate }))

/** One click owns one retry budget, shared between extraction and both media tracks. */
internal class YouTubeTrailer(private val quality: Int) {
    var id: String? = null
        private set
    var selectedTier: Int? = null
        private set
    private var refreshed = false
    @Volatile internal var connection: HttpURLConnection? = null
    @Volatile internal var previewCancelled = false
        private set

    fun cancelPreview() {
        // A socket read can consume the interrupt. Refuse any subsequent NewPipe request too.
        previewCancelled = true
        disconnect()
    }

    fun disconnect() {
        // Closing a socket can block. Back and Stop must never wait for it.
        connection?.let { active -> Screen.pool.execute { active.disconnect() } }
    }

    fun refreshOn403(error: Throwable?): Boolean {
        if (refreshed || generateSequence(error) { it.cause }.none {
                it is HttpError && it.code == 403 || it is HttpDataSource.InvalidResponseCodeException && it.responseCode == 403
            }) return false
        refreshed = true
        return true
    }

    fun extract(metaId: String, type: String, addon: String?): MergingMediaSource? {
        val key = id ?: trailerId(runCatching { Tmdb.trailerVideos(metaId, type) }.getOrDefault(emptyList()), addon) ?: return null
        id = key
        if (previewCancelled || Thread.currentThread().isInterrupted) return null
        YouTubeClient.owner.set(this)
        try {
            val extractor = YouTubeClient.service.getStreamExtractor("https://www.youtube.com/watch?v=$key")
            extractor.fetchPage()
            val video = trailerVideo(extractor.videoOnlyStreams, quality) ?: return null
            val audio = trailerAudio(extractor.audioStreams) ?: return null
            selectedTier = trailerTier(video)
            android.util.Log.i("Alder", "YouTube trailer video itag=${video.id} ${video.width}x${video.height} " +
                "${video.itagItem?.contentLength} bytes, audio itag=${audio.id} ${audio.itagItem?.contentLength} bytes")
            return MergingMediaSource(true, true, video.source(), audio.source())
        } finally {
            connection = null
            YouTubeClient.owner.remove()
        }
    }
}

private object YouTubeClient : Downloader() {
    // NewPipe has one process-wide downloader. A cancelled click owns only its worker's connection.
    val owner = ThreadLocal<YouTubeTrailer>()
    val service = run {
        NewPipe.init(this)
        ServiceList.YouTube
    }

    override fun execute(request: Request): Response {
        val connection = URL(request.url()).openConnection() as HttpURLConnection
        owner.get()?.connection = connection
        if (owner.get()?.previewCancelled == true || Thread.currentThread().isInterrupted) throw InterruptedIOException()
        with(connection) {
            useCaches = false
            connectTimeout = 3_000
            readTimeout = 4_000
            requestMethod = request.httpMethod()
            setRequestProperty("User-Agent", USER_AGENT)
            request.headers().forEach { (key, values) -> setRequestProperty(key, values.joinToString(", ")) }
            request.dataToSend()?.let { data ->
                doOutput = true
                outputStream.use { it.write(data) }
            }
            val code = responseCode
            val body = (if (code >= 400) errorStream else inputStream)?.bufferedReader()?.use { it.readText() }
            if (code == 403) throw HttpError(code)
            return Response(code, responseMessage, headerFields, body, url.toString())
        }
    }
}

private const val USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:153.0) Gecko/20100101 Firefox/153.0"

// Surface expired links immediately. Media3 would otherwise retry the same signed URL.
private object TrailerLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        if ((loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode == 403)
            C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
}

private fun Track.source(): ProgressiveMediaSource {
    val size = requireNotNull(itagItem).contentLength
    val agent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(content)) YoutubeParsingHelper.getVisionOsUserAgent(null) else USER_AGENT
    val http = DefaultHttpDataSource.Factory().setUserAgent(agent)
        .setDefaultRequestProperties(mapOf("Cache-Control" to "no-store"))
    return ProgressiveMediaSource.Factory { TrailerRanges(http.createDataSource(), size) }
        .setLoadErrorHandlingPolicy(TrailerLoadPolicy)
        .createMediaSource(MediaItem.fromUri(content))
}

/** Report the entire remaining file to Media3, but issue bounded requests, including after seeks. */
private class TrailerRanges(private val http: DataSource, private val size: Long) : DataSource by http {
    private lateinit var spec: DataSpec
    private var offset = 0L
    private var length = 0L
    private var end = 0L

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        offset = 0
        length = minOf(size - spec.position, spec.length.takeIf { it >= 0 } ?: Long.MAX_VALUE)
        if (length < 0) throw EOFException()
        if (length > 0) openRange()
        return length
    }

    private fun openRange() {
        end = minOf(length, offset + 10_000_000)
        http.open(spec.subrange(offset, end - offset))
    }

    override fun read(buffer: ByteArray, position: Int, count: Int): Int {
        if (count == 0) return 0
        if (offset == length) return C.RESULT_END_OF_INPUT
        if (offset == end) {
            http.close()
            openRange()
        }
        val n = http.read(buffer, position, count)
        if (n == C.RESULT_END_OF_INPUT) throw EOFException()
        offset += n
        return n
    }
}
