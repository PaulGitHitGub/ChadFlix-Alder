package dev.alder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioFocusRequestCompat
import androidx.media3.common.audio.AudioManagerCompat
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import java.net.URI
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private fun directTrailer(url: String): URI? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
    if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
    return uri.takeUnless { youtubeHosts.any { host == it || host.endsWith(".$it") } }
}

private val youtubeHosts = listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com", "youtube.googleapis.com")

internal fun imdbPreviewStream(streams: List<Stream>, preferred: Int): Stream? {
    val order = when (preferred) {
        0 -> listOf("auto", "1080p", "720p", "480p", "SD", "360p", "240p")
        // Keep previews at least 720p whenever possible, even if that means stepping up to 1080p.
        720 -> listOf("720p", "1080p", "480p", "SD", "360p", "240p")
        else -> listOf("1080p", "720p", "480p", "SD", "360p", "240p")
    }
    for (quality in order) {
        val extension = if (quality == "auto") ".m3u8" else ".mp4"
        streams.firstOrNull {
            it.description.equals(quality, true) && directTrailer(it.url)?.path?.endsWith(extension, true) == true
        }?.let { return it }
    }
    return null
}

internal fun imdbPreviewFallback(selected: Stream?, streams: List<Stream>): Stream? =
    if (selected?.description.equals("auto", true)) imdbPreviewStream(streams, DEFAULT_TRAILER_QUALITY) else null

internal fun addonPreviewUrl(streams: List<Stream>): String? = streams.firstOrNull { directTrailer(it.url) != null }?.url

// Never queue the disconnect or ordinary screen work behind a blocked preview socket.
private val previewPool by lazy {
    Executors.newSingleThreadExecutor { Thread(it, "PreviewLookup").apply { isDaemon = true } }
}

internal suspend fun <T> previewLookup(budgetMs: Long, disconnect: () -> Unit,
                                     extract: () -> T?): T? = withTimeoutOrNull(budgetMs) {
    suspendCancellableCoroutine { result ->
        val future = previewPool.submit { result.resume(runCatching(extract).getOrNull()) }
        result.invokeOnCancellation { if (future.cancel(true)) disconnect() }
    }
}

// Watch starts at different points in the two-second dwell on Home and Explore.
internal fun previewLookupDelay(deadline: Long, now: Long) = maxOf(0L, deadline - 1_500L - now)
internal fun previewCutoff(deadline: Long) = deadline + 1_000L

internal fun previewTiming(path: String, deadline: Long, frame: Long) =
    "Preview path=$path deadlineToFirstFrameMs=${frame - deadline}"

private const val PREVIEW_LONGER_THAN_MS = 60_000L
private const val PREVIEW_SKIP_MS = 6_000L
private const val BAR_MAX_ZOOM = 1.5f
// Reject dark edges wider than 19% of the card. A 2.76:1 film in 16:9 has 17.8% bars (2.39:1 has 12.8%).
private const val BAR_MAX = 0.19f
private const val BAR_MIN = 0.01f
private const val BAR_SKEW = 2 // lines: burned-in bars match within this; a dark scene's edges don't
private const val REVEAL_STEP_MS = 250L
private const val REVEAL_TRIES = 32 // 8 s
private const val GUARD_TRIES = 8 // 2 s after the picture shows
private const val BAR_W = 256
private const val BAR_H = 144

internal fun previewStartMs(durationMs: Long): Long =
    if (durationMs == C.TIME_UNSET || durationMs > PREVIEW_LONGER_THAN_MS) PREVIEW_SKIP_MS else 0L

/** Texture coordinates for a center crop, including anamorphic SD trailers with non-square pixels. */
internal fun previewCrop(videoW: Int, videoH: Int, pixelAspect: Float, cardW: Int, cardH: Int): Pair<Float, Float>? {
    if (minOf(videoW, videoH, cardW, cardH) <= 0 || pixelAspect <= 0f) return null
    val ratio = (videoW * pixelAspect / videoH) / (cardW.toFloat() / cardH)
    return maxOf(1f, ratio) to maxOf(1f, 1f / ratio)
}

/** By default at most 2% of the middle 80% of the line may be lit (any channel >= 24). */
private fun blackLine(argb: IntArray, start: Int, step: Int, count: Int, litPercent: Int = 2): Boolean {
    val from = count / 10
    val allowed = (count - 2 * from) * litPercent / 100
    var lit = 0
    var i = start + from * step
    for (n in from until count - from) {
        val p = argb[i]
        if (maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff) >= 24 && ++lit > allowed) return false
        i += step
    }
    return true
}

/** How many black lines in from one edge: [lines] of [count] pixels, the first at [first], [lineStep] apart. */
private fun blackEdge(argb: IntArray, lines: Int, count: Int, first: Int, lineStep: Int, step: Int): Int {
    var n = 0
    while (n < lines && blackLine(argb, first + n * lineStep, step, count)) n++
    return n
}

/**
 * ChadFlix: a trailer frame ([argb]) with no real picture yet: under [FRAME_LIT] of it lit (a black lead-in, a fade, a title
 * card on black). Every fourth pixel is enough to tell.
 */
internal fun frameDark(argb: IntArray): Boolean {
    var lit = 0
    var seen = 0
    var i = 0
    while (i < argb.size) {
        val p = argb[i]
        if (maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff) >= 24) lit++
        seen++
        i += 4
    }
    return lit < seen * FRAME_LIT
}

internal const val FRAME_LIT = 0.12f

/**
 * ChadFlix: black bars burned into a trailer frame ([argb], [w] x [h], the whole decoded picture): the share of its height
 * under the bars at top and bottom, and of its width at the sides, one line over for the blend at their edge (as the Shield
 * checks measured them). An edge with no black line has no bars. null when it can't tell: a mostly black frame (a fade, a
 * title card, a frame not drawn yet) or two dark edges that don't match (a dark scene, not bars).
 */
internal fun blackBars(argb: IntArray, w: Int, h: Int): Pair<Float, Float>? {
    var top = blackEdge(argb, h, w, 0, w, 1)
    var bottom = blackEdge(argb, h, w, (h - 1) * w, -w, 1)
    val left = blackEdge(argb, w, h, 0, 1, w)
    val right = blackEdge(argb, w, h, w - 1, -1, w)
    if (top + bottom > h * 0.8f || left + right > w * 0.8f) return null
    if (minOf(left, right) > 0 && Math.abs(left - right) > BAR_SKEW) return null
    val edge = minOf(top, bottom)
    if (edge > 0 && Math.abs(top - bottom) > BAR_SKEW) {
        // Corner captions can split a bar. Check its centre against the opposite edge.
        val above = top < bottom
        val start = (if (above) 0 else (h - 1) * w) + w / 3
        val centre = blackEdge(argb, h, w / 3, start, if (above) w else -w, 1)
        if (Math.abs(centre - maxOf(top, bottom)) <= BAR_SKEW) {
            if (above) top = centre else bottom = centre
        } else {
            // A silhouette can merge with one scope bar (Wild Horse Nine). Trust the shorter
            // edge only at scope height with an abrupt transition to light across most of it.
            val row = if (above) top else h - 1 - bottom
            if (edge < h * 0.115f || edge > h * 0.14f || maxOf(top, bottom) > h / 4 ||
                blackLine(argb, row * w, 1, w, litPercent = 75)) return null
        }
    }
    fun share(a: Int, b: Int, lines: Int) = if (minOf(a, b) == 0) 0f else (minOf(a, b) + 1f) / lines
    return share(top, bottom, h) to share(left, right, w)
}

/**
 * ChadFlix: how much more than the file's centre [crop] hides [bars] (from [blackBars]), at most [BAR_MAX_ZOOM]; 1 for none.
 * The bars are judged by what the card shows of them: null when that is more than [BAR_MAX] per edge (a dark scene).
 * Fill the preview for films and shows alike. The owner prefers hiding the bars even when that clips words or logos
 * near the sides (as on Slow Horses). The 1.5x ceiling can still leave thin bars on the widest films.
 */
internal fun barZoom(crop: Pair<Float, Float>, bars: Pair<Float, Float>): Float? {
    fun shown(bar: Float, scale: Float) = (bar - (1f - 1f / scale) / 2f) * scale
    if (shown(bars.first, crop.second) > BAR_MAX || shown(bars.second, crop.first) > BAR_MAX) return null
    fun need(bar: Float, scale: Float) = if (shown(bar, scale) < BAR_MIN) 1f else 1f / (1f - 2f * bar) / scale
    return minOf(BAR_MAX_ZOOM, maxOf(1f, need(bars.first, crop.second), need(bars.second, crop.first)))
}

internal fun previewAudioAllowed(mime: String?, channels: Int): Boolean =
    channels in 1..2 && (mime == MimeTypes.AUDIO_AAC || mime == MimeTypes.AUDIO_RAW)

// Adapted from NuvioTV's TrailerPlayerPool, TrailerPlayer and ModernHomeContent (GPL-3.0).
// A second player is used only for eligible 1440p pairs. IMDb keeps its normal start time,
// even when VP9 is still preparing. The first playable frame stops the other player
// under the artwork, before the dark-frame checks, audio focus or fade.
internal class HomeTrailerPreview(private val context: Context, private val held: () -> Boolean, private val moving: () -> Boolean) {
    private var watchJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val visible = Rect()
    private var youtube: PreviewPlayer? = null
    private val ordinary = PreviewPlayer(context, held, moving) { youtube?.stop(lost = true) }

    private fun fullyVisible(card: View): Boolean {
        if (card.width <= 0 || card.height <= 0 || !card.getGlobalVisibleRect(visible)) return false
        // A list page's hero is drawn smaller than it is laid out at a bigger Text and Poster Size: its card shows that much smaller.
        var drawn = 1f
        var v = card.parent as? View
        while (v != null) { drawn *= v.scaleX; v = v.parent as? View }
        if (drawn == 1f) return visible.width() == card.width && visible.height() == card.height
        // The visible rect is rounded outward at both edges: up to 2 px over.
        return Math.abs(visible.width() - card.width * drawn) < 2f && Math.abs(visible.height() - card.height * drawn) < 2f
    }

    fun watch(card: MediaCardView, id: String, type: String, addonId: String?, remainingDwell: Long,
              motionSettled: () -> Boolean, still: () -> Boolean,
              metadataSettled: () -> Boolean, addonUrl: () -> String?) {
        if (watchJob != null) stop()
        val titleDwellAt = SystemClock.uptimeMillis()
        watchJob = scope.launch {
            if (!still() || !card.awaitMotion(motionSettled) || !still() || !fullyVisible(card)) return@launch
            val quality = Settings.previewQuality(context)
            val deadline = titleDwellAt + remainingDwell
            val valid = { still() && motionSettled() && fullyVisible(card) }
            var tried = false
            val lookup = if (quality == 1440) launch hd@{
                // Skip fast taps before allocating an extractor or queuing network work.
                delay(previewLookupDelay(deadline, SystemClock.uptimeMillis()))
                if (!valid() || card.isLayoutRequested) return@hd
                val attempt = YouTubeTrailer(quality)
                val source = previewLookup(deadline - SystemClock.uptimeMillis(), attempt::cancelPreview) {
                    attempt.extract(id, type, addonId)
                }
                if (source != null && SystemClock.uptimeMillis() < deadline &&
                    card.hasBackdrop && !card.isLayoutRequested && valid()) {
                    tried = true
                    val hd = youtube ?: PreviewPlayer(context, held, moving) {
                        watchJob?.cancel() // IMDb may still be waiting for metadata
                        ordinary.stop(lost = true)
                    }.also { youtube = it }
                    hd.playPreview(card, null, null, source, valid, deadline, "YouTube")
                }
            } else null
            val streams: List<Stream>
            try {
                streams = cachedImdbTrailerStreams(id) ?: run {
                    // Cold requests wait until roughly 900 ms of focus; cache hits never queue behind HTTP.
                    delay(titleDwellAt + 500L - SystemClock.uptimeMillis())
                    if (!card.awaitMotion(motionSettled) || !still() || !fullyVisible(card)) return@launch
                    runInterruptible(lookupDispatcher) { imdbTrailerStreams(id) }
                }
                if (!still()) return@launch
                delay(deadline - SystemClock.uptimeMillis())
            } finally {
                lookup?.cancel()
            }
            // A paused first frame can be ready before the play callback runs at the same deadline.
            if (youtube?.hasReadyFrame == true) return@launch
            val imdb = imdbPreviewStream(streams, quality)
            // Image and metadata callbacks also fire when the answer doesn't change the layout.
            fun ready() = (imdb == null && metadataSettled() && addonUrl() == null) ||
                (card.hasBackdrop && (imdb != null || addonUrl() != null))
            if (!ready()) {
                val arrived = CompletableDeferred<Unit>()
                card.onPreviewData = { if (ready()) arrived.complete(Unit) }
                try {
                    if (withTimeoutOrNull(15_000L) { arrived.await() } == null) return@launch
                } finally {
                    card.onPreviewData = null
                }
            }
            val url = imdb?.url ?: addonUrl() ?: return@launch
            if (!card.awaitMotion(motionSettled) || !still() || !card.hasBackdrop || !fullyVisible(card)) return@launch
            val path = (if (tried) "YouTube-then-" else "") + if (imdb != null) "IMDb" else "add-on"
            ordinary.playPreview(card, imdb, url, null, valid, deadline, path, imdbPreviewFallback(imdb, streams))
        }
    }

    fun deferDetach() {
        if (ordinary.claimed || youtube?.claimed == true) return
        ordinary.deferDetach()
        youtube?.deferDetach()
    }

    fun stop() {
        watchJob?.cancel()
        watchJob = null
        ordinary.stop()
        youtube?.stop(discard = true) // an interrupted race must not leave a second player on Home
    }

    fun release() {
        stop()
        ordinary.release()
        youtube?.release()
        scope.cancel()
    }

    private companion object {
        // A cancelled HttpURLConnection can run until its timeout. Never let stale requests fill the IO pool.
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val lookupDispatcher = Dispatchers.IO.limitedParallelism(1)
    }
}

private class PreviewPlayer(private val context: Context, private val held: () -> Boolean, private val moving: () -> Boolean,
                            private val onPicture: () -> Unit) : Player.Listener {
    private var player: ExoPlayer? = null
    private val main = Handler(Looper.getMainLooper())
    private var output: TextureView? = null
    private var activeCard: MediaCardView? = null
    val hasReadyFrame get() = firstFrameAt != null && player?.playbackState == Player.STATE_READY
    var claimed = false
        private set
    private var mayPlay: (() -> Boolean)? = null
    private var fallbackMp4: Stream? = null
    private var youtubeCutoff = 0L
    private val youtubeStarting get() = youtubeCutoff != 0L
    private var previewDeadline: Long? = null
    private var previewPath = ""
    private val youtubeTimeout = Runnable { if (youtubeStarting) previewFailed() }
    private var fade: ValueAnimator? = null
    private var ratingFade: ValueAnimator? = null
    private val hideRating = Runnable {
        val card = activeCard ?: return@Runnable
        card.ratingBadge?.animate()?.cancel()
        if (animationsOn()) {
            ratingFade = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 300
                addUpdateListener { card.previewRatingAlpha = 1f - it.animatedFraction }
                start()
            }
        } else card.previewRatingAlpha = 0f
    }
    private var volumeFade: ValueAnimator? = null
    private var focusRequest: AudioFocusRequestCompat? = null
    private var crop: Pair<Float, Float>? = null // the file's centre crop ([previewCrop])
    private var zoom = 1f // and over it, what hides burned-in bars ([fitBars])
    private var barsRead = false // a read could tell: a later one may only zoom less (a dark scene taken for bars)
    private var zoomEase: ValueAnimator? = null
    private val cropMatrix = Matrix() // setTransform copies it
    private var barBitmap: Bitmap? = null
    private var barPixels: IntArray? = null
    // A frame just after the first, read before the picture fades in so the crop doesn't move in view; read again a little
    // in (after a black or title card first, or to undo a dark scene read as bars), easing to the new zoom.
    // The art stays until the trailer shows real picture while it plays (tv-second-prime: a black lead-in faded the art to a
    // black card for 1.3 s, 8 s on the main Shield): looked at again every [REVEAL_STEP_MS], one small copy each, never per
    // frame. Still dark or stalled after [REVEAL_TRIES] looks: the preview stops and the art never left.
    private var revealTries = 0
    private var revealed = false // the art has started to go: the trailer shows real picture
    private val reveal: Runnable = Runnable {
        val card = activeCard ?: return@Runnable
        val pixels = readFrame()
        if (player?.isPlaying != true || pixels == null || frameDark(pixels)) {
            if (++revealTries < REVEAL_TRIES) main.postDelayed(revealNext, REVEAL_STEP_MS)
            else { android.util.Log.d("Alder", "trailer dark $REVEAL_TRIES looks, stopped"); stop() }
            return@Runnable
        }
        if (!returned) {
            if (mayPlay?.invoke() != true) return@Runnable stop()
            previewDeadline?.let { deadline ->
                val size = player?.videoSize
                android.util.Log.i("Alder", previewTiming(previewPath, deadline, firstFrameAt ?: return@Runnable) +
                    " revealMs=${SystemClock.uptimeMillis() - deadline} video=${size?.width}x${size?.height}")
            }
            previewDeadline = null
            youtubeCutoff = 0L
        }
        revealed = true
        if (!returned) { guardLooks = 0; darkLooks = 0; main.postDelayed(guard, REVEAL_STEP_MS) }
        main.postDelayed(hideRating, 2_000L) // the badge goes 2 s after the picture: a give-up never hid it
        startSound() // picture and sound together
        fitBars(ease = false, pixels)
        main.postDelayed(fitLater, 2_000L)
        if (animationsOn()) {
            fade?.cancel() // the guard's fade back in may still run: never two animators on the art
            fade = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 400
                addUpdateListener { card.previewArtAlpha = 1f - it.animatedFraction }
                start()
            }
        } else card.previewArtAlpha = 0f
    }
    private val revealNext: Runnable = Runnable { reveal.run() }
    // A studio ident is real picture, then can fade to black before the trailer (tv7-main: Netflix's "N" went to a black card
    // for 1.5 s on Stranger Things, dark about 1 s after the picture showed). For [GUARD_TRIES] looks (2 s) after the picture
    // shows, half a second of black brings the art (and the rating) back, and the art waits for real picture again as at the
    // start. Once a preview, and only that soon: a trailer's own black cuts stay (Rings of Power's first, 3.6 s in, review-rc8).
    private var guardLooks = 0
    private var darkLooks = 0
    private var returned = false
    private val guard: Runnable = Runnable {
        val card = activeCard ?: return@Runnable
        if (!revealed || ++guardLooks > GUARD_TRIES) return@Runnable
        val pixels = readFrame()
        darkLooks = if (player?.isPlaying == true && pixels != null && frameDark(pixels)) darkLooks + 1 else 0
        if (darkLooks < 2) { main.postDelayed(guard, REVEAL_STEP_MS); return@Runnable }
        android.util.Log.d("Alder", "trailer went dark after the picture, art back")
        revealed = false
        returned = true
        main.removeCallbacks(hideRating)
        main.removeCallbacks(fitLater)
        fade?.cancel()
        ratingFade?.cancel()
        val art = card.previewArtAlpha
        val rating = card.previewRatingAlpha
        if (animationsOn()) {
            fade = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300
                addUpdateListener {
                    card.previewArtAlpha = art + (1f - art) * it.animatedFraction
                    card.previewRatingAlpha = rating + (1f - rating) * it.animatedFraction
                }
                start()
            }
        } else { card.previewArtAlpha = 1f; card.previewRatingAlpha = 1f }
        revealTries = 0
        main.postDelayed(revealNext, REVEAL_STEP_MS)
    }
    private val fitLater = Runnable { if (activeCard != null) fitBars(ease = true) }
    private var awaitingStart = false
    private var firstFrameAt: Long? = null
    private var triedFocus = false

    fun playPreview(card: MediaCardView, imdb: Stream?, url: String?, youtube: MergingMediaSource?, valid: () -> Boolean,
                    deadline: Long?, path: String, fallback: Stream? = null) {
        previewDeadline = deadline
        previewPath = path
        fallbackMp4 = fallback
        val p = player ?: createPlayer().also { player = it }
        // IMDb can label a cropped 1920×1036 MP4 "720p". Only add-ons keep the old 1280×720 cap.
        val height = if (youtube != null) 1440 else if (imdb == null) 720 else 1080
        val floor = trailerMinWidth(imdb, preview = true)
        val params = p.trackSelectionParameters
        if (params.maxVideoHeight != height || params.minVideoWidth != floor) {
            p.trackSelectionParameters = params.buildUpon().apply {
                setMinVideoSize(floor, 0)
                setMaxVideoSize(height * 16 / 9, height)
                if (floor > 0 || youtube != null) clearViewportSizeConstraints() else setViewportSizeToPhysicalDisplaySize(true)
            }.build()
        }
        main.removeCallbacks(detach)
        if (output?.parent != null) detachOutput()
        activeCard = card
        mayPlay = valid
        val texture = output ?: TextureView(card.context).also { output = it }
        texture.setTransform(null)
        texture.visibility = View.VISIBLE
        card.attachPreview(texture)
        crop = null
        zoom = 1f
        barsRead = false
        awaitingStart = true
        p.pause()
        p.addListener(this)
        if (youtube != null) {
            youtubeCutoff = previewCutoff(requireNotNull(deadline))
            p.setMediaSource(youtube, previewStartMs(C.TIME_UNSET))
            main.postAtTime(youtubeTimeout, youtubeCutoff)
        } else p.setMediaItem(MediaItem.fromUri(requireNotNull(url)), previewStartMs(C.TIME_UNSET))
        p.prepare()
    }

    private fun createPlayer(): ExoPlayer {
        val selector = DefaultTrackSelector(context).apply {
            setParameters(buildUponParameters().setMaxVideoSize(1280, 720).setExceedVideoConstraintsIfNecessary(false)
                .setExceedRendererCapabilitiesIfNecessary(false))
        }
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 15_000, 250, 1_000)
            .setTargetBufferBytes(6 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build()
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioRenderers(context: Context, extensionRendererMode: Int, selector: MediaCodecSelector,
                    fallback: Boolean, sink: AudioSink, handler: Handler, listener: AudioRendererEventListener,
                    out: ArrayList<Renderer>) {
                // A Shield receiver can ignore player volume on a compressed HDMI bitstream.
                val pcmSink = object : ForwardingAudioSink(sink) {
                    override fun supportsFormat(format: Format) =
                        format.sampleMimeType == MimeTypes.AUDIO_RAW && super.supportsFormat(format)
                }
                out += object : MediaCodecAudioRenderer(context, codecAdapterFactory, selector, fallback, handler, listener, pcmSink) {
                    override fun supportsFormat(selector: MediaCodecSelector, format: Format): Int =
                        if (previewAudioAllowed(format.sampleMimeType, format.channelCount)) super.supportsFormat(selector, format)
                        else RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
                }
            }
        }.setMediaCodecSelector { mime, secure, tunneling ->
            val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            if (MimeTypes.isVideo(mime)) decoders.filter { it.hardwareAccelerated } else decoders
        }
        return ExoPlayer.Builder(context, renderers).setTrackSelector(selector).setLoadControl(load)
            .setAudioAttributes(movieAudio, false) // Media3 automatic focus for USAGE_MEDIA always requests permanent gain.
            // Detaching the texture must not wait for the playback thread: on a Shield it can sit in MediaCodec creation for
            // seconds, and the 2 s default wait froze Home. The detach still applies in order after stop().
            .setDetachSurfaceTimeoutMs(C.TIME_UNSET)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF).build().apply { volume = 0f }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE && player?.duration != C.TIME_UNSET) attachAtStart()
    }

    private fun attachAtStart() {
        val p = player ?: return
        if (!awaitingStart) return
        if (mayPlay?.invoke() != true) return stop()
        // Some sources still have no duration at READY. Keep their six-second start provisional until first frame.
        val duration = p.duration
        awaitingStart = duration == C.TIME_UNSET
        val start = previewStartMs(duration)
        if (p.playWhenReady) {
            if (start != 0L) return
            p.clearVideoTextureView(output) // discard any first-frame callback from the provisional surface
        }
        if (start == 0L) p.seekTo(0L)
        p.setVideoTextureView(output)
        val deadline = previewDeadline
        if (youtubeStarting && deadline != null && SystemClock.uptimeMillis() < deadline) {
            main.removeCallbacks(startYouTube)
            main.postAtTime(startYouTube, deadline)
        } else p.play()
    }

    override fun onRenderedFirstFrame() {
        if (activeCard == null || firstFrameAt != null) return
        if (mayPlay?.invoke() != true) return stop()
        if (awaitingStart && previewStartMs(player?.duration ?: C.TIME_UNSET) == 0L) {
            attachAtStart()
            return
        }
        awaitingStart = false
        val now = SystemClock.uptimeMillis()
        firstFrameAt = now
        if (youtubeStarting && now > youtubeCutoff) return stop()
        if (player?.isPlaying == true) claimFrame()
        revealTries = 0
        revealed = false
        returned = false
        // A paused texture may already have a frame. Leave it behind the art until the dwell ends.
        main.postAtTime(reveal, maxOf(now, previewDeadline ?: now) + 100L)
    }

    private val startYouTube = Runnable {
        if (mayPlay?.invoke() == true) player?.play() else stop()
    }

    // READY and a rendered frame can arrive in either order. A dark lead-in may keep the
    // artwork up, but must never keep a second decoder running through the reveal checks.
    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying && firstFrameAt != null && !claimed) {
            if (mayPlay?.invoke() != true || (youtubeStarting && SystemClock.uptimeMillis() > youtubeCutoff)) return stop()
            claimFrame()
        }
    }

    private fun claimFrame() {
        claimed = true
        if (youtubeStarting) main.removeCallbacks(youtubeTimeout)
        onPicture()
    }

    /** One small copy of the frame on the texture (black when it can't be read), or null without one. */
    private fun readFrame(): IntArray? {
        val texture = output ?: return null
        val bitmap = barBitmap ?: Bitmap.createBitmap(BAR_W, BAR_H, Bitmap.Config.ARGB_8888).also { barBitmap = it }
        val pixels = barPixels ?: IntArray(BAR_W * BAR_H).also { barPixels = it }
        // Black reads as "can't tell": the erase stands when the texture isn't available or the copy fails.
        bitmap.eraseColor(Color.BLACK)
        runCatching { texture.getBitmap(bitmap) }
        bitmap.getPixels(pixels, 0, BAR_W, 0, 0, BAR_W, BAR_H)
        return pixels
    }

    /** Reads one small copy of the frame (or uses [read]) and zooms past any black bars burned into it; nothing when it can't tell. */
    private fun fitBars(ease: Boolean, read: IntArray? = null) {
        val base = crop ?: return
        val pixels = read ?: readFrame() ?: return
        val bars = blackBars(pixels, BAR_W, BAR_H)
        val found = bars?.let { barZoom(base, it) }
        android.util.Log.d("Alder", "trailer bars $bars zoom $found (was $zoom)")
        if (found == null) return
        val to = if (barsRead) minOf(zoom, found) else found
        barsRead = true
        if (to == zoom) return
        zoomEase?.cancel()
        if (!ease || !animationsOn()) {
            zoom = to
            applyCrop()
            return
        }
        val from = zoom
        zoomEase = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300
            addUpdateListener { zoom = from + (to - from) * it.animatedFraction; applyCrop() }
            start()
        }
    }

    private fun applyCrop() {
        val texture = output ?: return
        val face = texture.parent as? View ?: return
        val (sx, sy) = crop ?: return
        cropMatrix.setScale(sx * zoom, sy * zoom, face.width / 2f, face.height / 2f)
        texture.setTransform(cropMatrix)
    }

    private fun startSound() {
        val p = player ?: return
        if (!revealed || triedFocus || !p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) return
        triedFocus = true
        lateinit var request: AudioFocusRequestCompat
        request = AudioFocusRequestCompat.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(movieAudio).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0 && focusRequest === request) silence()
            }.build()
        if (AudioManagerCompat.requestAudioFocus(AudioManagerCompat.getAudioManager(context), request) !=
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focusRequest = request
        if (animationsOn()) {
            volumeFade = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300
                addUpdateListener { p.volume = it.animatedFraction }
                start()
            }
        } else p.volume = 1f
    }

    private fun silence() {
        volumeFade?.cancel()
        volumeFade = null
        player?.volume = 0f
        focusRequest?.let {
            focusRequest = null
            AudioManagerCompat.abandonAudioFocusRequest(AudioManagerCompat.getAudioManager(context), it)
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) {
            if (player?.currentTracks?.isTypeSelected(C.TRACK_TYPE_VIDEO) == true) attachAtStart() else previewFailed()
        } else if (playbackState == Player.STATE_ENDED) {
            // A clip shorter than the provisional offset can hit its end while preparing.
            if (awaitingStart) attachAtStart()
            if (player?.playbackState != Player.STATE_ENDED) return
            stop()
        }
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (youtubeStarting && !tracks.isEmpty && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) return previewFailed()
        if (!tracks.isEmpty && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) previewFailed()
        else if (tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) startSound()
        else if (focusRequest != null) {
            silence()
            triedFocus = false
        }
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        val face = output?.parent as? View ?: return
        crop = previewCrop(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio, face.width, face.height) ?: return
        applyCrop()
    }

    override fun onPlayerError(error: PlaybackException) = previewFailed()

    private fun previewFailed() {
        val next = fallbackMp4 ?: return stop()
        val card = activeCard ?: return stop()
        val valid = mayPlay ?: return stop()
        val deadline = previewDeadline
        stop() // clears the one fallback, restores the art and silences the failed source
        if (valid() && card.hasBackdrop) playPreview(card, next, next.url, null, valid, deadline, previewPath)
    }

    // The decoder is already stopping on its playback thread. Detach the hidden texture after navigation settles.
    private val detach = Runnable {
        if (!held()) {
            if (moving()) deferDetach() else detachOutput()
        }
    }

    fun deferDetach() {
        if (activeCard != null || output?.parent == null) return
        main.removeCallbacks(detach)
        main.postDelayed(detach, 220L)
    }

    private fun detachOutput() {
        val texture = output ?: return
        val face = texture.parent as? ViewGroup ?: return
        player?.apply {
            clearVideoTextureView(texture)
            clearMediaItems()
        }
        face.removeView(texture)
    }

    fun stop(lost: Boolean = false, discard: Boolean = lost || youtubeStarting) {
        if (youtubeStarting) {
            main.removeCallbacks(youtubeTimeout)
            main.removeCallbacks(startYouTube)
        }
        youtubeCutoff = 0L
        previewDeadline = null
        fallbackMp4 = null
        fade?.cancel()
        fade = null
        activeCard?.let { card ->
            main.removeCallbacks(hideRating)
            main.removeCallbacks(reveal)
            main.removeCallbacks(revealNext)
            main.removeCallbacks(guard)
            main.removeCallbacks(fitLater)
            zoomEase?.cancel()
            zoomEase = null
            ratingFade?.cancel()
            ratingFade = null
            card.previewRatingAlpha = 1f
            card.previewArtAlpha = 1f
            awaitingStart = false
            firstFrameAt = null
            claimed = false
            revealed = false
            returned = false
            triedFocus = false
            activeCard = null
            mayPlay = null
            output?.visibility = View.INVISIBLE
            player?.removeListener(this)
            player?.stop()
            silence()
        }
        // Keep the invisible view until navigation. Removing it during the winner's fade
        // would force layout. Cancel even a detach queued by an earlier timeout or error.
        if (lost) main.removeCallbacks(detach) else deferDetach()
        if (discard) {
            val old = player ?: return
            player = null
            old.clearVideoTextureView(output)
            barBitmap = null
            barPixels = null
            // stop() releases codecs on the playback looper. Queue behind that work so
            // release(), which Media3 requires on the application looper, won't wait for it.
            Handler(old.playbackLooper).post { main.post { old.release() } }
        }
    }

    fun release() {
        stop()
        main.removeCallbacks(detach)
        player?.release() // before the texture goes: release waits for the decoder to stop drawing into it
        player = null
        detachOutput()
        output = null
        barBitmap = null
        barPixels = null
    }

    private companion object {
        val movieAudio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    }
}

// Only an unfinished widen or rail animation needs a draw listener. Cold imagery and metadata use onPreviewData.
private suspend fun View.awaitMotion(ready: () -> Boolean): Boolean {
    fun settled() = !isLayoutRequested && ready()
    if (settled()) return true
    return withTimeoutOrNull(15_000L) {
        suspendCancellableCoroutine { wait ->
            val tree = viewTreeObserver
            fun remove(listener: ViewTreeObserver.OnPreDrawListener) {
                val currentTree = if (tree.isAlive) tree else viewTreeObserver
                if (currentTree.isAlive) currentTree.removeOnPreDrawListener(listener)
            }
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (settled()) {
                        remove(this)
                        if (wait.isActive) wait.resume(true)
                    }
                    return true
                }
            }
            tree.addOnPreDrawListener(listener)
            wait.invokeOnCancellation { remove(listener) }
        }
    } ?: false
}
