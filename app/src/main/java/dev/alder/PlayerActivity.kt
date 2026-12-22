package dev.alder

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.text.SpannableString
import android.text.TextPaint
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.TextUtils
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import android.os.Looper
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** How far one repeat of a held Right or Left moves: 10 s of video a second at first, ramping to 3 min a second by 4 s held. */
internal fun holdScrubMs(heldMs: Long, sinceLastMs: Long): Long =
    (10_000 + 170_000 * heldMs.coerceIn(0, 4_000) / 4_000) * sinceLastMs.coerceIn(0, 500) / 1_000

internal fun lowerSourceHeight(height: Int): Int? = listOf(1080, 720, 480).firstOrNull { it < height }
private const val EXIT_FADE_MS = 150L
private const val UP_NEXT_MS = 30_000L
private const val BUTTON_RISE = 8 // dp Next Episode and Skip Intro rise as they fade in, and sink as they fade out
internal fun plausibleEpisode(durationMs: Long) = durationMs >= 2 * 60_000L

// Per load, so a late read from an old source cannot affect its replacement.
private class StreamHttp(private val http: DataSource.Factory, url: String) : DataSource.Factory {
    val probe = StreamProbe(url)

    override fun createDataSource(): DataSource {
        val upstream = http.createDataSource()
        return object : DataSource by upstream {
            private var prefix: StreamProbe.Prefix? = null
            private val mime = { upstream.responseHeaders["Content-Type"]?.firstOrNull() }

            override fun open(spec: DataSpec): Long {
                prefix = probe.open(spec.uri.toString(), spec.position)
                return upstream.open(spec)
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val n = upstream.read(buffer, offset, length)
                if (prefix?.read(buffer, offset, n, mime) == true) prefix = null
                return n
            }

            override fun close() {
                // A manifest parser may reject a short response before reading EOF.
                prefix?.finish(mime)
                prefix = null
                upstream.close()
            }
        }
    }
}

internal enum class PickFailed { BACK_TO_SOURCES, AUTOMATIC_SOURCES, TRY_ANOTHER }

/**
 * A source picked by hand failed with no other to try. A placeholder clip ([placeholder]) moves on to the automatic sources, once
 * ([movedOn]); when those fail too, the player closes back to the Sources page under it ([listUnder]), which says so: never a
 * second one on top. Any other failure, or one with no Sources page under (a pick from Change Stream), offers Try Another Source.
 */
internal fun pickFailed(movedOn: Boolean, placeholder: Boolean, listUnder: Boolean) = when {
    movedOn && listUnder -> PickFailed.BACK_TO_SOURCES
    movedOn -> PickFailed.TRY_ANOTHER // picked in the player's own list (Change Stream): no Sources page is under it
    placeholder -> PickFailed.AUTOMATIC_SOURCES
    else -> PickFailed.TRY_ANOTHER
}

/** Whether the screen that opened this player ([callingClass]) is a Sources page left under it: only a picked source opens one so. */
internal fun sourcesPageUnder(callingClass: String?) = callingClass == StreamsActivity::class.java.name

/**
 * Where Next Episode (the button, Up Next and auto-next) and Continue With a Lower Quality go: straight to a new player, as Play on the
 * title page and Home do since the player finds its own sources, so the sources page no longer flashes up. Always Show Sources still
 * lists them.
 */
internal fun newPlayerScreen(alwaysList: Boolean): Class<out android.app.Activity> =
    if (alwaysList) StreamsActivity::class.java else PlayerActivity::class.java

/**
 * How long a title should run, for [placeholderClip]: an episode's [own] runtime ("42" minutes, as TMDB's are kept), else the one it
 * was [opened] with, else the [title]'s; 0 when unknown. A season 0 [special] counts only its own, and null when it has none: then
 * only a debrid link makes its short clip a placeholder, so a real short special from elsewhere plays.
 */
internal fun expectedRuntimeMs(own: String?, opened: String?, title: String?, special: Boolean): Long? {
    val ms = { text: String? -> HomeStyle.runtimeMs(text?.let(::runtime)) }
    if (special) return ms(own).takeIf { it > 0 }
    return listOf(own, opened, title).map(ms).firstOrNull { it > 0 } ?: 0L
}

/**
 * An add-on's placeholder clip ("downloading, try again later") rather than the title: under two minutes and not live, while the
 * title is expected to run five minutes or more ([expectedMs], 0 when unknown: then [orElse] decides). A real short video (a
 * minisode, a short film) keeps playing.
 */
internal fun placeholderClip(durationMs: Long, live: Boolean, expectedMs: Long, orElse: Boolean) =
    !live && durationMs > 0 && !plausibleEpisode(durationMs) && (if (expectedMs > 0) expectedMs >= 5 * 60_000L else orElse)
/** The longest credits Next Episode opens for: an earlier "credits" start (a wrong IntroDB match, a chapter named "Ending"
 *  for the last act) falls back to the last 30 seconds. */
private const val CREDITS_MAX_MS = 5 * 60_000L
/** Where Next Episode opens: at the credits ([creditsAtMs], 0 when not known) when they start in the last five minutes,
 *  in the second half, and before the last 30 seconds; otherwise 30 seconds before the end. */
internal fun upNextFrom(durationMs: Long, creditsAtMs: Long): Long {
    val last = durationMs - UP_NEXT_MS
    return if (creditsAtMs in maxOf(durationMs - CREDITS_MAX_MS, durationMs / 2) until last) creditsAtMs else last
}
/** The credits start: the file's own credits chapter (exact for this release) first, when it falls where credits can be
 *  (the last five minutes, in the second half); else IntroDB's crowd timing ([outroAtMs]); 0 when neither is known. A
 *  chapter elsewhere ("Opening Credits" at 2:00) neither hides IntroDB's time nor draws a Credits stretch from there. */
internal fun creditsStart(chapters: List<MkvChapter>, outroAtMs: Long, durationMs: Long) =
    MkvChapters.findCreditsStart(chapters).takeIf { it in maxOf(durationMs - CREDITS_MAX_MS, durationMs / 2, 1L) until durationMs }
        ?: outroAtMs
/** How full Next Episode is: 0 where it opened ([fromMs]), 1 at the end. */
internal fun upNextFill(durationMs: Long, positionMs: Long, fromMs: Long) =
    if (durationMs <= fromMs) 1f else ((positionMs - fromMs) / (durationMs - fromMs).toFloat()).coerceIn(0f, 1f)
/** ChadFlix (owner 2026-12-09): an episode is ticked Watched once over 70% was really watched ([Library.record]), or once
 *  playback reaches the credits, where Next Episode opens ([inUpNextWindow]), which an episode that ends and starts the next
 *  by itself always has. Only the tick: the resume point and the bar stay where the viewer is. Also from 90% in
 *  ([Library.pastCredits]): stopped there, Continue Watching moves on to the next episode, so the list ticks this one too
 *  (tv10: E6 left at 36:23 of 39:23 had moved on with no tick). */
internal fun countsWatched(flaggedWatched: Boolean, durationMs: Long, positionMs: Long, creditsAtMs: Long) =
    flaggedWatched || inUpNextWindow(durationMs, positionMs, creditsAtMs) ||
        plausibleEpisode(durationMs) && Library.pastCredits(positionMs, durationMs)
internal fun inUpNextWindow(durationMs: Long, positionMs: Long, creditsAtMs: Long = 0L) =
    plausibleEpisode(durationMs) && positionMs in upNextFrom(durationMs, creditsAtMs)..durationMs
/** Back, Left, Right and the seek keys hide Next Episode only once the viewer can see it: its panel shown and its button
 *  laid out, on screen and drawn ([alpha] above 0). Before that (marked shown but not yet drawn) the key does what it always
 *  does, and the button still comes. */
internal fun keyHidesUpNext(panelShown: Boolean, laidOut: Boolean, onScreen: Boolean, alpha: Float) =
    panelShown && laidOut && onScreen && alpha > 0f

/** Next Episode after Left, Right or a seek key: gone for this episode once seen ([keyHidesUpNext]); else out of the way
 *  for the seek and back on the next check, as for a press just before it was made (Shield check, 2026-12-09). */
internal enum class UpNextAfterSeek { DISMISSED, COMES_AGAIN }
internal fun upNextAfterSeek(seen: Boolean) = if (seen) UpNextAfterSeek.DISMISSED else UpNextAfterSeek.COMES_AGAIN
internal fun rearmUpNextAfterSeek(durationMs: Long, fromMs: Long, toMs: Long, creditsAtMs: Long = 0L) =
    plausibleEpisode(durationMs) && toMs < fromMs && toMs in 0L until upNextFrom(durationMs, creditsAtMs)

// Fall-asleep protection: episodes that end in a row with no remote key pressed are counted, and the next one waits
// behind "Still watching?" instead of streaming all night (debrid traffic, and Stremio's watched ticks).
internal const val QUIET_EPISODES = 3
/** [endedQuietly] episodes in a row, this one included, ended with no key pressed: ask before the next one. */
internal fun askStillWatching(endedQuietly: Int) = endedQuietly >= QUIET_EPISODES
internal fun formatTiming(delay: Long, onTime: String = "On time",
                          earlier: String = "%1\$+.2f s  earlier", later: String = "%1\$+.2f s  later") = when {
    delay == 0L -> onTime
    delay < 0L -> earlier.format(delay / 1000f)
    else -> later.format(delay / 1000f)
}

/** Holds track data for display and smart pinning in the Audio & Subtitles overlay. */
internal data class TrackChoice(
    val id: String,
    val name: String,
    val tag: String = "",
    val langCode: String? = null,
    val isSelected: Boolean = false,
    val isOff: Boolean = false
)

/**
 * Pinned vs more tracks for fast TV D-pad access:
 * 1. Off (if present)
 * 2. Active / selected track
 * 3. Device / preferred language track (if found and not already pinned)
 * 4. Recent language tracks (in order of recency, if found and not already pinned)
 * 5. All remaining tracks stay in `more` in their original order.
 */
internal fun partitionPinnedTracks(
    tracks: List<TrackChoice>,
    preferredLang: String?,
    recentLangs: List<String>
): Pair<List<TrackChoice>, List<TrackChoice>> {
    val pinned = mutableListOf<TrackChoice>()
    val seen = mutableSetOf<String>()

    fun pin(track: TrackChoice) {
        if (seen.add(track.id)) {
            pinned.add(track)
        }
    }

    // 1. Off track first
    tracks.firstOrNull { it.isOff }?.let { pin(it) }

    // 2. Currently selected track (if not Off)
    tracks.firstOrNull { it.isSelected && !it.isOff }?.let { pin(it) }

    // 3. Preferred language track
    if (!preferredLang.isNullOrBlank()) {
        tracks.firstOrNull { !it.isOff && Languages.match(it.langCode, preferredLang) > 0 && it.id !in seen }?.let { pin(it) }
    }

    // 4. Recently used language tracks
    for (recent in recentLangs) {
        if (recent.isBlank()) continue
        tracks.firstOrNull { !it.isOff && Languages.match(it.langCode, recent) > 0 && it.id !in seen }?.let { pin(it) }
    }

    // 5. Remaining tracks
    val more = tracks.filter { it.id !in seen }
    return pinned to more
}

/** Updates recent languages with [newLang] at the front, deduplicated and capped at [maxCount]. */
internal fun updateRecentLanguages(recents: List<String>, newLang: String, maxCount: Int = 3): List<String> {
    val code = Languages.code(newLang) ?: newLang.trim().lowercase()
    if (code.isBlank() || code == "und") return recents
    val list = recents.filterNot { Languages.same(it, code) || it.equals(code, ignoreCase = true) }.toMutableList()
    list.add(0, code)
    return list.take(maxCount)
}

/** Chunks a list of tracks into rows for a multi-column grid. */
internal fun <T> chunkGrid(tracks: List<T>, columns: Int = 3): List<List<T>> {
    require(columns > 0)
    return tracks.chunked(columns)
}

// ChadFlix: no audio or subtitle language and no debrid badge; "Ends at" is its own line at the top left.
internal enum class BadgeBrand { NONE, DOLBY, DTS }

internal data class PlayerBadge(val brand: BadgeBrand, val label: String, val accent: Boolean = false)

internal fun playerBadges(
    stream: Stream?,
    videoHeight: Int = 0,
    videoWidth: Int = 0,
    audioMime: String? = null,
    audioLabel: String? = null,
    audioChannels: Int = 0,
): List<PlayerBadge> {
    if (stream == null && videoHeight <= 0 && audioMime == null && audioChannels <= 0) return emptyList()
    val out = mutableListOf<PlayerBadge>()
    // Widescreen films are stored without black bars (4K scope is 3840 x 1608), so the width's 16:9 height counts too.
    val height = maxOf(videoHeight.takeIf { it > 0 } ?: stream?.height ?: 0, videoWidth * 9 / 16)
    // Midway between sizes: a file cropped a few pixels (3836 or 1916 wide) keeps its class.
    when {
        height >= 1800 -> out += PlayerBadge(BadgeBrand.NONE, "4K", accent = true)
        height >= 1260 -> out += PlayerBadge(BadgeBrand.NONE, "1440p")
        height >= 900 -> out += PlayerBadge(BadgeBrand.NONE, "1080p")
        height >= 600 -> out += PlayerBadge(BadgeBrand.NONE, "720p")
        height >= 480 -> out += PlayerBadge(BadgeBrand.NONE, "${height}p")
    }
    if (stream?.dolbyVision == true) out += PlayerBadge(BadgeBrand.DOLBY, "VISION", accent = true)
    if (stream?.playbackHdrHint == true && !stream.dolbyVision) out += PlayerBadge(BadgeBrand.NONE, "HDR", accent = true)

    val words = "${stream?.filename.orEmpty()} ${stream?.title.orEmpty()} ${stream?.description.orEmpty()} ${audioLabel.orEmpty()}".lowercase()
    // The file name describes the main audio track. Once the playing track is known, the name only refines its own
    // codec family (Matroska reports Atmos as plain E-AC-3, DTS-HD MA as DTS), so an AAC commentary is not "ATMOS".
    val unknown = audioMime == null
    val dolbyTrack = unknown || audioMime == MimeTypes.AUDIO_E_AC3 || audioMime == MimeTypes.AUDIO_E_AC3_JOC ||
        audioMime == MimeTypes.AUDIO_TRUEHD
    val dtsTrack = audioMime?.startsWith("audio/vnd.dts") == true
    val atmos = audioMime == MimeTypes.AUDIO_E_AC3_JOC || (dolbyTrack && "atmos" in words)
    val trueHd = audioMime == MimeTypes.AUDIO_TRUEHD || (unknown && "truehd" in words)
    val dolbyDigital = audioMime == MimeTypes.AUDIO_E_AC3 || audioMime == MimeTypes.AUDIO_AC3 ||
        (unknown && Regex("\\b(ddp?|e-?ac-?3|ac-?3|dolby.?digital)(\\b|\\d)").containsMatchIn(words))
    val dtsX = (unknown || dtsTrack) && Regex("dts[-_.: ]?x\\b").containsMatchIn(words)
    val dtsHd = audioMime == MimeTypes.AUDIO_DTS_HD || ((unknown || dtsTrack) && Regex("dts[-_.: ]?hd").containsMatchIn(words))
    val dts = dtsTrack || (unknown && Regex("\\bdts\\b").containsMatchIn(words))

    when {
        atmos -> out += PlayerBadge(BadgeBrand.DOLBY, "ATMOS", accent = true)
        trueHd -> out += PlayerBadge(BadgeBrand.DOLBY, "TRUEHD")
        dtsX -> out += PlayerBadge(BadgeBrand.DTS, "X", accent = true)
        dtsHd -> out += PlayerBadge(BadgeBrand.DTS, "HD")
        dts -> out += PlayerBadge(BadgeBrand.DTS, "")
        dolbyDigital -> out += PlayerBadge(BadgeBrand.DOLBY, "AUDIO")
    }

    val channels = when {
        audioChannels == 8 -> "7.1"
        audioChannels == 6 -> "5.1"
        audioChannels == 2 -> "2.0"
        audioChannels == 1 -> "1.0"
        audioChannels > 0 -> null
        Regex("(?<!\\d)7[ ._-]?1\\b").containsMatchIn(words) -> "7.1"
        Regex("(?<!\\d)5[ ._-]?1\\b").containsMatchIn(words) -> "5.1"
        else -> null
    }
    if (channels != null) out += PlayerBadge(BadgeBrand.NONE, channels)

    if (stream?.remux == true) out += PlayerBadge(BadgeBrand.NONE, "BLU-RAY")
    return out
}

internal class PlaybackCheckpoint {
    var handedOff: Boolean = false
        private set
    var resumeOnReturn: Boolean = false
        private set
    private var pauseCommitted = false
    private var externalCommitted = false

    fun onHandOffStarted() {
        handedOff = true
        resumeOnReturn = false
    }

    fun onHandOffCancelled() {
        handedOff = false
    }

    fun captureResumeOnPause(playWhenReady: Boolean, finishing: Boolean) {
        resumeOnReturn = playWhenReady && !finishing && !handedOff
    }

    fun consumeResumeOnReturn(finishing: Boolean, destroyed: Boolean, prepared: Boolean): Boolean {
        val shouldResume = resumeOnReturn && !finishing && !destroyed && !handedOff && prepared
        resumeOnReturn = false
        return shouldResume
    }

    fun onResume(finishing: Boolean) {
        if (!handedOff && !externalCommitted && !finishing) {
            pauseCommitted = false
        }
    }

    fun commitOnPause(eligible: Boolean, action: () -> Unit): Boolean {
        if (!eligible || handedOff || pauseCommitted || externalCommitted) return false
        pauseCommitted = true
        action()
        return true
    }

    fun commitExternal(eligible: Boolean, action: () -> Unit): Boolean {
        if (!eligible || externalCommitted) return false
        externalCommitted = true
        pauseCommitted = true
        action()
        return true
    }
}

/**
 * Where playback starts. A player Android brings back after closing ChadFlix in the background ([restored] >= 0)
 * carries on from its own last second: its intent still holds the second the title page asked for when it first opened.
 */
internal fun startPosition(trailer: Boolean, startOver: Boolean, asked: Long, restored: Long): Long? = when {
    trailer -> 0L
    restored >= 0 -> restored
    startOver -> 0L
    else -> asked.takeIf { it >= 0 }
}

/**
 * The second kept for a player Android may bring back: where it was, or the second a reload is starting from, once any
 * picture has shown this time ([watched]). Nothing for a trailer, live TV or a placeholder clip, as with saved progress.
 */
internal fun secondToKeep(trailer: Boolean, live: Boolean, watched: Boolean, placeholder: Boolean, position: Long): Long? =
    if (trailer || live || !watched || placeholder) null else position

internal fun commitStopCheckpoint(
    record: () -> JSONObject?,
    nextVideoId: String?,
    push: (JSONObject) -> Unit,
    creditsExit: Boolean = false,
    stop: (JSONObject, String?, Boolean) -> Unit = Library::stopped,
): Boolean {
    val recorded = record() ?: return false
    val snapshot = JSONObject(recorded.toString())
    stop(snapshot, nextVideoId, creditsExit)
    push(snapshot)
    return true
}

internal fun selectedSubtitleTrackIndex(
    disabled: Boolean,
    addonSelected: Boolean,
    embeddedCount: Int,
    embeddedSelectedIndex: Int,
    addonSubUrls: List<String>,
    chosenSubUrl: String?,
): Int = when {
    disabled -> 0
    addonSelected -> {
        val idx = if (chosenSubUrl == null) -1 else addonSubUrls.indexOfFirst { it == chosenSubUrl }
        if (idx >= 0) 1 + embeddedCount + idx else -1
    }
    embeddedSelectedIndex >= 0 -> 1 + embeddedSelectedIndex
    else -> 0
}

/**
 * A line the parser chose, not the file: a lone WebVTT cue's line number −1, and plain ASS dialogue's 0.95 from the end (its bottom row).
 * Cleared, the cue follows Subtitle Position as SubRip does. A WebVTT cue stacked under another ([stacked]: a −2 is showing) keeps −1, so
 * the two don't overlap; ASS placed by \pos, a top or middle \an, or a sign keeps its line.
 */
internal fun Cue.hasDefaultLine(stacked: Boolean): Boolean = when (lineType) {
    Cue.LINE_TYPE_NUMBER -> line == -1f && !stacked
    Cue.LINE_TYPE_FRACTION -> line == 0.95f && lineAnchor == Cue.ANCHOR_TYPE_END
    else -> false
}

/** WebVTT numbers its unplaced cues −1, −2, … from the bottom: a −2 means two or more are showing at once. */
internal fun stackedWebvtt(cues: List<Cue>): Boolean = cues.any { it.lineType == Cue.LINE_TYPE_NUMBER && it.line == -2f }

/** Keep emphasis and placement (bar a parser's default line, [hasDefaultLine]), while the profile supplies the colours, font and size. Runs only on cue output. */
internal fun Cue.withViewerStyle(stacked: Boolean = false): Cue {
    val source = text ?: return this // image subtitles keep their pixels
    val defaultLine = hasDefaultLine(stacked)
    if (source !is Spanned && !windowColorSet && textSize == Cue.DIMEN_UNSET && !defaultLine) return this
    val builder = buildUpon().clearWindowColor().setTextSize(Cue.DIMEN_UNSET, Cue.TYPE_UNSET)
    if (defaultLine) builder.setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET)
    if (source is Spanned) {
        val clean = SpannableString(source.toString())
        for (span in source.getSpans(0, source.length, StyleSpan::class.java)) {
            if (span.style in Typeface.BOLD..Typeface.BOLD_ITALIC) {
                clean.setSpan(StyleSpan(span.style), source.getSpanStart(span), source.getSpanEnd(span), source.getSpanFlags(span))
            }
        }
        builder.setText(clean)
    }
    return builder.build()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class ViewerTextOutput(private val output: TextOutput) : TextOutput {
    override fun onCues(group: CueGroup) {
        val stacked = stackedWebvtt(group.cues)
        val styled = CueGroup(group.cues.map { it.withViewerStyle(stacked) }, group.presentationTimeUs)
        @Suppress("DEPRECATION")
        output.onCues(styled.cues)
        output.onCues(styled)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class OffsettableTextRenderer(
    private val delegate: TextRenderer
) : Renderer by delegate, RendererCapabilities by delegate {
    @Volatile
    var offsetUs: Long = 0L

    override fun getName(): String = delegate.name
    override fun getTrackType(): Int = delegate.trackType
    override fun getCapabilities(): RendererCapabilities = this

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        delegate.render(maxOf(0L, positionUs - offsetUs), elapsedRealtimeUs)
    }

    override fun resetPosition(positionUs: Long, join: Boolean) {
        delegate.resetPosition(maxOf(0L, positionUs - offsetUs), join)
    }
}

internal class HighlightLayout(context: Context) : FrameLayout(context) {
    var highlightTint = 0
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init { setWillNotDraw(false) } // for onDrawForeground

    /** Over the children and the overlay too, so a button fading out in the overlay ([PlayerActivity]) stays dimmed. */
    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        // PorterDuff MULTIPLY is MODULATE on all supported APIs. Opaque grey preserves the SurfaceView hole's alpha.
        if (highlightTint != 0) canvas.drawColor(highlightTint, PorterDuff.Mode.MULTIPLY)
    }
}

private const val START_BUFFER_MS = 2_000
private const val ROOM_ART_NET_MS = 3_000L // the room's art goes by then even if the first frame is never reported
private const val REBUFFER_MS = 4_000

/**
 * A room's film opens on a small off-screen surface, before there is a player screen. This ends its decoder with that surface
 * instead of moving it, so the screen's surface gets a fresh one, as in solo playback. From then on it is Media3's own renderer.
 * The new decoder can only start on a key frame: [leaveLobbySurface] goes back to it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class LobbyVideoRenderer(builder: Builder) : MediaCodecVideoRenderer(builder) {
    private var surfaces = 0 // playback thread

    override fun handleMessage(messageType: Int, message: Any?) {
        if (messageType == Renderer.MSG_SET_VIDEO_OUTPUT && message is android.view.Surface) surfaces++
        super.handleMessage(messageType, message)
    }

    // Without either, Media3 releases the decoder when its surface goes, and opens none until the next surface comes.
    override fun shouldUsePlaceholderSurface(codecInfo: MediaCodecInfo) = surfaces > 1 && super.shouldUsePlaceholderSurface(codecInfo)
    override fun shouldUseDetachedSurface(codecInfo: MediaCodecInfo) = surfaces > 1 && super.shouldUseDetachedSurface(codecInfo)
}

/**
 * The lobby's film has shown its first picture off screen: its decoder goes, and the film goes back to the key frame for the next
 * one. Some files must be opened again for that, so the lobby does it and waits, before the room counts on this TV.
 */
internal fun ExoPlayer.leaveLobbySurface() {
    clearVideoSurface()
    seekTo(currentPosition + 1) // Media3 ignores a seek to where it already is
}

/** Lobby preparation ([offScreen]) and solo playback use the same renderers, selector and buffers. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal inline fun moviePlayer(context: Context, dialogueProcessor: DialogueAudioProcessor,
                                crossinline pcm: () -> Boolean, crossinline onText: (OffsettableTextRenderer) -> Unit,
                                offScreen: Boolean = false): ExoPlayer {
    val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            playbackAudioSink(context, dialogueProcessor) { pcm() }

        override fun buildVideoRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
                                         enableDecoderFallback: Boolean, eventHandler: android.os.Handler, eventListener: VideoRendererEventListener,
                                         allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<Renderer>) {
            super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler,
                eventListener, allowedVideoJoiningTimeMs, out)
            // The same settings as the one it replaces.
            if (offScreen) out[out.indexOfFirst { it is MediaCodecVideoRenderer }] = LobbyVideoRenderer(
                MediaCodecVideoRenderer.Builder(context).setCodecAdapterFactory(codecAdapterFactory)
                    .setMediaCodecSelector(mediaCodecSelector).setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                    .setEnableDecoderFallback(enableDecoderFallback).setEventHandler(eventHandler).setEventListener(eventListener)
                    .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY))
        }

        override fun buildTextRenderers(
            context: Context,
            output: TextOutput,
            outputLooper: Looper,
            extensionRendererMode: Int,
            out: java.util.ArrayList<Renderer>
        ) {
            val list = java.util.ArrayList<Renderer>()
            val styledOutput = ViewerTextOutput(output)
            super.buildTextRenderers(context, styledOutput, outputLooper, extensionRendererMode, list)
            val wrapped = list.map { r ->
                if (r is TextRenderer) {
                    OffsettableTextRenderer(r).also { onText(it) }
                } else r
            }
            out.addAll(wrapped)
        }
    }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON) // ffmpeg after the TV's own decoders
    // Start after 2 s of video and 4 s after a stall, not 1 s and 2 s: big files stall again at once on 2 s.
    val load = DefaultLoadControl.Builder().setBufferDurationsMs(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
        DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, START_BUFFER_MS, REBUFFER_MS)
        .apply { bufferBytesFor(Runtime.getRuntime().maxMemory())?.let(::setTargetBufferBytes) }.build()
    val selector = DefaultTrackSelector(context).apply {
        setParameters(buildUponParameters().setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true))
    }
    return ExoPlayer.Builder(context, renderers).setLoadControl(load).setTrackSelector(selector).build()
}

// Source messages can include the entire private request. Only emit known diagnostics.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun roomSourceError(error: PlaybackException, position: Long): String {
    val causes = generateSequence(error.cause) { it.cause }.take(4).toList()
    val detail = causes.joinToString("/") { it.javaClass.simpleName }
    val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    val message = if (http != null) "HTTP ${http.responseCode}" else when (val text = causes.lastOrNull()?.message) {
        "Connection reset", "Broken pipe", "Read timed out", "timeout", "Socket closed",
        "Unexpected end of stream", "End of input", "Software caused connection abort" -> text
        else -> error.errorCodeName
    }
    // Where the innermost cause was thrown: the network stack or the file parser. Names only.
    val at = causes.lastOrNull()?.stackTrace?.firstOrNull()?.let { "${it.className.substringAfterLast('.')}.${it.methodName}" }
    return "source class=${error.javaClass.simpleName}/$detail message=$message at=$at posMs=$position"
}

// ExoPlayer with our own controls (buildControls) and audio/subtitle panel (openOptions). Resumes where Stremio says you stopped and
// writes progress back to the account, so Continue Watching matches on every device.
// It gets a short list of sources: one that fails, or hasn't shown a picture after START_WAIT, gives way to the next
// at the same second, and when the list runs out the sources page opens. Network blips are retried first, twice
// after 1.5 s (NuvioTV's rule), so a dropped connection doesn't cost the source.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerActivity : Screen() {
    private lateinit var player: ExoPlayer
    private var roomExit: RoomExit? = null
    private val roomPlayback get() = roomExit?.session?.playback
    private val roomBridge get() = (RoomPlayUi.actions as? RoomPlayerBridge)?.takeIf { it.screen === this }

    /** Claim the foreground session before preparation. Stop and destruction also cover partial startup. */
    internal fun attachRoom(session: RoomSession): RoomExit? {
        if (isFinishing || isDestroyed) return null
        roomExit?.let { return it.takeIf { it.session === session } }
        if (session.closed || session.exit != null) return null
        return RoomExit(session, playable = {
            !paused && !stopped && !isFinishing && !isDestroyed && ::player.isInitialized &&
                player.playbackState == Player.STATE_READY && player.currentPosition < player.duration
        }, discard = {
            if (::player.isInitialized) {
                player.pause()
                player.stop()
                player.clearMediaItems()
            }
            main.removeCallbacks(startTimeout)
            pendingForegroundAction = null
            boundRoomFile = null
            // Invalidate callbacks keyed by attempt identity without leaving a gap in the source list.
            sources = sources.map { it.copy() }
            resolvingStreams?.cancel()
            resolvingStreams = null
            opening = null
            openedFor = null
            opened?.close()
            opened = null
            started = false
            prepared = false
        }, depart = { alone ->
            if (alone) {
                boundRoomFile = null
                intent.removeExtra(RoomAdapter.ENTRY)
                roomExit = null
                lastPosition = player.currentPosition
                lateResume = null
                started = true
                prepared = true
                watched = true
                checkpoint.onResume(false)
                player.play()
                main.removeCallbacks(tickTask)
                main.postDelayed(tickTask, TICK)
                main.removeCallbacks(skipTask)
                main.post(skipTask)
            } else if (!isFinishing && !isDestroyed) finish()
        }).also { roomExit = it }
    }

    private var boundRoomFile: RoomFile? = null
    // The first reopen takes the bound copy off this player. Its proof still holds for later tries of its row.
    internal fun roomEvidence(row: Stream, view: RoomSession.Snapshot) =
        (boundRoomFile ?: (RoomUi.actions as? RoomAdapter)?.recovering)?.takeIf {
            it.source.stream === row && it.matches(view)
        }?.copy

    internal fun retainedRoomFile() = boundRoomFile?.takeIf {
        opened === it.opened && player.playerError == null && player.playbackState == Player.STATE_READY && !player.playWhenReady
    }

    internal fun roomDecoder(): ExoPlayer? {
        if (roomExit == null || stopped || isDestroyed || isFinishing) return null
        boundRoomFile = null
        player.pause()
        player.stop()
        player.clearMediaItems()
        opened?.close()
        opened = null
        openedFor = null
        return player
    }

    internal fun canAcceptRoomFile(file: RoomFile) = !paused && !stopped && !isFinishing && !isDestroyed &&
        ::player.isInitialized && player === file.decoder && !player.playWhenReady && exitPanel == null

    internal fun acceptRoomFile(file: RoomFile) {
        val movie = file.movie
        if (movie.id != metaId) {
            // Switch progress, tracks and fallback sources only after the current TITLE was verified.
            roomMovieId = movie.id
            intent.putExtra("id", movie.id).putExtra("videoId", movie.id).putExtra("name", movie.title)
            meta = null
            item = null
            videoTitle = movie.title
            lateResume = null
            pickedSub = null
            chosenSub = null
            subsPicked = false
            audioPicked = false
            failedAudio.clear()
            mkvChapters = emptyList()
            skipped.clear()
            if (::bar.isInitialized) reconcileSegments()
        }
        // Only for Continue Alone. A room never seeks to a personal resume point.
        val key = authKey
        if (item == null && key != null) background({ Stremio.library(key, listOf(movie.id)).firstOrNull() }) { result ->
            if (movie.id == metaId && item == null)
                item = result.getOrNull() ?: Library.newItem(movie.id, type, movie.title, null)
        }
        boundRoomFile = file
        openedFor = file.source
        opened = file.opened
        started = true
        prepared = true
        // The art stays until the film's first frame is on screen ([onRenderedFirstFrame]), as on any start: the room's
        // first one is the countdown's last picture, and gone at once it left the paused black frame behind it. Review 14:
        // that frame went to the lobby's surface first, so in case Media3 never says it again, the film playing or 3 s
        // after it is set running takes the art away too ([bindRoomPlayback]'s deck).
    }

    private val roomArtNet = Runnable { dismissBackdrop() }

    /** Main thread, after reading the host's already-open header off main. */
    internal fun roomHostTiming(source: Opened, header: RoomTiming?): RoomTiming? {
        if (opened !== source || openedFor !== currentSource || paused || stopped || isFinishing || isDestroyed ||
            !::player.isInitialized || player.playWhenReady || player.playbackState != Player.STATE_READY ||
            !player.isCurrentMediaItemSeekable || player.isCurrentMediaItemLive) return null
        val duration = player.duration
        if (asHls || placeholderClip(duration, false, expectedMs() ?: 0L, debridSource)) return null
        return RoomTiming.forHost(header, duration, player.videoFormat?.frameRate)
    }

    /** The room handoff owns file verification. Bind only its paused decoder for this generation. */
    internal fun bindRoomPlayback(session: RoomSession, source: PlaybackSource, changed: (RoomControls?) -> Unit): RoomPlayback? {
        val view = session.snapshot ?: return null
        if (paused || stopped || isFinishing || isDestroyed || !::player.isInitialized || player.playWhenReady ||
            exitPanel != null || session.lobby?.mode == "finished" || session.exit !== roomExit ||
            roomExit?.session?.let { it !== session } == true) return null
        if (!player.isCurrentMediaItemSeekable || player.isCurrentMediaItemLive ||
            !RoomIdentity.playable(player.duration, view.title.getLong("duration"), expectedMs() ?: 0L,
                debridSource, asHls)) return null
        val exit = attachRoom(session) ?: return null
        roomPlayback?.detach()
        RoomFault.watch(player, session)
        sources = listOf(source) // Continue Alone and stall recovery must use this film's verified source.
        at = 0
        main.removeCallbacks(tickTask)
        main.removeCallbacks(startTimeout)
        pendingForegroundAction = null
        val deck = object : RoomPlayback.Deck {
            override val foreground get() = !paused && !stopped && !isFinishing
            override val position get() = player.currentPosition
            override val buffered get() = player.bufferedPosition
            override val ready get() = player.playbackState == Player.STATE_READY &&
                player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            override val buffering get() = player.playbackState == Player.STATE_BUFFERING
            override val playing get() = player.isPlaying
            override val outputPcm get() = roomAudio?.outputPcm == true
            override var speed: Float
                get() = player.playbackParameters.speed
                set(value) {
                    if (speed != value) player.setPlaybackSpeed(value)
                }
            override var play: Boolean
                get() = player.playWhenReady
                set(value) {
                    if (value && (!foreground || exitPanel?.isEnabled == true)) return
                    if (value == player.playWhenReady) return
                    player.playWhenReady = value
                    // Re-check 14 (S1): the art's 3 s net counts from the film running, never while a late TV still
                    // catches up to it (the player is black until its first frame).
                    if (value) main.postDelayed(roomArtNet, ROOM_ART_NET_MS)
                }
            override fun seek(position: Long) {
                traceRoomVideo("seek")
                player.seekTo(position)
            }
            override fun seekLanded(attempt: Int, elapsedMs: Long, leadMs: Long) {
                if (android.util.Log.isLoggable("RoomSeek", android.util.Log.DEBUG))
                    android.util.Log.d("RoomSeek", "attempt=$attempt readyMs=$elapsedMs leadMs=$leadMs")
            }
            override fun driftSample(errorMs: Long, leadMs: Long, action: String) {
                if (android.util.Log.isLoggable("RoomSeek", android.util.Log.DEBUG))
                    android.util.Log.d("RoomSeek", "drift errorMs=$errorMs leadMs=$leadMs action=$action")
            }
            override fun stateSeen(rev: Long, pastAtMs: Long, queuedMs: Long) {
                if (android.util.Log.isLoggable("RoomSeek", android.util.Log.DEBUG))
                    android.util.Log.d("RoomSeek", "rev=$rev pastAtMs=$pastAtMs queuedMs=$queuedMs")
            }
            override fun reopenFellShort(shortMs: Long, leadMs: Long) {
                if (android.util.Log.isLoggable("RoomSeek", android.util.Log.DEBUG))
                    android.util.Log.d("RoomSeek", "reopen fellShort shortMs=$shortMs leadMs=$leadMs")
            }
            override fun recover() =
                (RoomUi.actions as? RoomAdapter)?.recover(this@PlayerActivity, boundRoomFile) == true
            override fun discardScrub() {
                main.removeCallbacks(seekTask)
                scrubTo = -1
                setChapterSnapMode(false)
            }
        }
        exit.verified(view)
        if (session.snapshot !== view || session.exit !== exit) return null
        roomPhase { "bind" }
        return RoomPlayback(session, view, deck, changed).also { it.bind(boundRoomFile?.aimedRev ?: 0) }
    }

    private fun traceRoomVideo(phase: String) = roomPhase {
        val counters = player.videoDecoderCounters
        "$phase bufferedMs=${player.totalBufferedDuration} queued=${counters?.queuedInputBufferCount} " +
            "skipped=${counters?.skippedOutputBufferCount} rendered=${counters?.renderedOutputBufferCount}"
    }
    private lateinit var view: PlayerView
    private val type by lazy { intent.getStringExtra("type") ?: "movie" }
    private val initialMetaId by lazy { intent.getStringExtra("id")!! }
    private val initialVideoId by lazy { intent.getStringExtra("videoId")!! }
    private var roomMovieId: String? = null
    private val metaId get() = roomMovieId ?: initialMetaId
    private val videoId get() = roomMovieId ?: initialVideoId
    private val isTrailer by lazy { intent.getBooleanExtra("isTrailer", false) }
    private val highTrailer get() = isTrailer && youtubeQuality(intent.getIntExtra("trailerQuality", 1080))
    private var youtube: YouTubeTrailer? = null

    private var item: JSONObject? = null
    private var provisionalProgress = false
    private var lastSourceFailure: Failure? = null
    private var lastPosition = 0L
    private var ticks = 0

    @Volatile private var sources: List<PlaybackSource> = emptyList()
    private val currentSource get() = sources.getOrNull(at)
    private var resolvingStreams: Cancellable? = null
    private var failureWhileFindingSources: Pair<Failure, Boolean>? = null // and whether it was quiet ([next])
    private lateinit var backdropArt: ImageView
    private lateinit var backdropShade: FrameLayout
    @Volatile private var at = 0 // the source playing
    private var retries = 0 // network retries on this source
    private var streamHttp: StreamHttp? = null
    private var asHls = false // tried as HLS: live and IPTV links often hide the playlist behind a plain URL
    private var started = false // a picture has shown
    private var pictureIsHdr = false // keep the last picture's dim until the replacement renders its first frame
    private var startMessage = "" // "": the source's facts instead (LoadingType)
    private var watched = false // any source showed a picture this time: only then is progress saved
    private val checkpoint = PlaybackCheckpoint()
    private val handedOff get() = checkpoint.handedOff // this source went to another video app (Settings › Video player)
    private var externalUnavailable = false
    private var startAt = 0L
    private var prepared = false
    private var paused = false
    private var stopped = false // Alder is behind another app: a late load must not start the sound
    private var pendingForegroundAction: (() -> Unit)? = null
    // The current source's link (Stream.open), the source it belongs to, and the one still opening (a torrent's engine).
    private var opened: Opened? = null
    private var openedFor: PlaybackSource? = null
    private var opening: PlaybackSource? = null
    private val openLock = Any()
    @Volatile private var destroyed = false
    private val inFlightOpened = mutableListOf<Opened>()
    private var startWait = START_WAIT
    // Stremio's resume point when it differs from the TV's copy; used once the picture shows and the file can seek.
    private var lateResume: Long? = null
    private lateinit var loading: FrameLayout
    private lateinit var loadingType: LoadingType
    private lateinit var stallPanel: FrameLayout
    private lateinit var screen: HighlightLayout
    private lateinit var pausedShade: View
    // Subtitles from addons (OpenSubtitles): offered in Playback options after the file's own. Picking one reloads the
    // source from the same second with that file attached, then selects it once its track shows up.
    private var addonSubs: List<Subtitle> = emptyList()
    private var chosenSub: Subtitle? = null
    private val readySubs = mutableMapOf<String, SubtitleFiles.Ready?>() // add-on subtitle link -> local UTF-8 file
    private var selectAddonSub = false
    // The languages to start with: what was picked in Audio & subtitles for this title before (the next episode, a
    // resume), else the profile's Settings. Picks in the menu change them, are kept for the title, and hold when the
    // player moves to another source.
    private var wantAudio = ""
    private var audioChosenByViewer = false
    private val requiredAudioLanguage get() = currentSource?.language?.takeUnless { audioChosenByViewer }
    private var wantSub = ""
    private var subsOn = true
    private var viewerAddonSub = false // the viewer chose the addon file, over the file's own in the same language
    private var dialogueProcessor = DialogueAudioProcessor()
    @Volatile private var decodeAudio = false
    internal var roomAudio: RoomAudio? = null
        private set
    @Volatile private var retryWithPcm = false
        set(value) {
            field = value
            roomAudio?.pcm = decodeAudio || value
        }
    @Volatile private var speed = 1f // playback speed: the audio sink decodes to PCM for any but 1x
    private var pickedSub: String? = null // the exact subtitle picked for this video before: "addon:<url>" or "file:<track id>"
    // Timing for subtitles (in the file or from add-ons): offset is applied directly to the TextRenderer live.
    private var subDelay = 0L
    private var textRenderer: OffsettableTextRenderer? = null
    private var subPref = "on"
    private var rememberedSubtitles: String? = null

    // A series' episodes (for the next one and Stremio's watched ticks), from the meta addon's saved answer when there is one.
    private var meta: Meta? = null
    private val episodic get() = hasEpisodes(type, meta?.videos)
    private var tickedWatched = false
    // Offer the next episode from the credits start, or during the final 30 seconds of playback.
    private lateinit var upNextPanel: FrameLayout
    private var upNextButton: DrainButton? = null
    private var nextEnds: TextView? = null // "Ends at 4:31 PM" under Next Episode
    private var upNextDismissed = false // hidden for the rest of this episode (Back, Left, Right); autoplay still runs
    // "Still watching?": episodes before this one that ended with no key pressed (carried in the intent from one
    // episode to the next, and to another source).
    private lateinit var stillPanel: FrameLayout
    private var exitPanel: FrameLayout? = null
    private val playBeforeExit: Boolean? get() = exitPanel?.tag as? Boolean
    private var exitKeyDown = KeyEvent.KEYCODE_UNKNOWN
    private var exitTraceTicks = 0

    private fun traceExit(event: String) {
        if (!::player.isInitialized || destroyed) return
        val frames = player.videoDecoderCounters?.renderedOutputBufferCount
        android.util.Log.i("AlderExit", "$event saved=$playBeforeExit panelEnabled=${exitPanel?.isEnabled} " +
            "readyToPlay=${player.playWhenReady} playing=${player.isPlaying} state=${player.playbackState} " +
            "suppression=${player.playbackSuppressionReason} posMs=${player.currentPosition} bufferedMs=${player.bufferedPosition} frames=$frames " +
            "paused=$paused stopped=$stopped")
    }
    private var quiet = 0
    // The pill's other use: a source that keeps stalling (three times in a minute) is offered a lower quality once.
    private var offeringLower = false
    private val stalls = ArrayDeque<Long>()
    private var seekedAt = 0L
    private var tracksAt = 0L // a track change buffers like a seek, not a stall
    private var lastState = Player.STATE_IDLE
    private var bufferNeed = START_BUFFER_MS // what this wait's percent counts toward (bufferReady)
    private val loadingTask = object : Runnable {
        override fun run() {
            if (loading.visibility != View.VISIBLE || player.playbackState != Player.STATE_BUFFERING) return
            showLoading(if (started) getString(R.string.player_loading) else startMessage)
        }
    }
    private val startTimeout = Runnable {
        if (started) return@Runnable
        if (youtube != null) return@Runnable trailerFailed("first frame timed out")
        android.util.Log.w("Alder", "source ${at + 1}/${sources.size} timed out, state ${player.playbackState}")
        next(Failure.TIMEOUT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = authKey ?: return finish()
        val adapter = if (intent.getBooleanExtra(RoomAdapter.ENTRY, false))
            RoomUi.actions as? RoomAdapter ?: return finish() else null
        val entry = if (adapter != null) adapter.take(this) ?: return finish() else null
        val sourcesJson = intent.getStringExtra("sources")
        if (!sourcesJson.isNullOrBlank()) {
            sources = JSONArray(sourcesJson).objects().map { PlaybackSource(Stream.read(it)) }
        }
        if (isTrailer) {
            val quality = intent.getIntExtra("trailerQuality", 1080)
            if (youtubeQuality(quality)) youtube = YouTubeTrailer(quality)
            else if (sources.isEmpty()) return finish()
        }
        // ChadFlix (owner): it enters Continue Watching now: its title-free picture is fetched in the background and kept for Home.
        if (!isTrailer) Tmdb.saveBackdropLater(metaId.substringBefore(':'), type)
        decodeAudio = Settings.decodeAudio(this)
        // ChadFlix: no speed control; always 1x (a speed saved for the title earlier is ignored).
        dialogueProcessor.enabled = Settings.clearDialogue(this)
        player = if (entry == null) moviePlayer(this, dialogueProcessor,
            { decodeAudio || retryWithPcm || speed != 1f }, { textRenderer = it })
        else {
            roomAudio = entry.audio
            retryWithPcm = entry.audio.pcm && !decodeAudio
            dialogueProcessor = entry.processor
            textRenderer = entry.renderer
            entry.decoder
        }
        player.setPlaybackSpeed(speed)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
                                                   decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                if (started) refreshHighlightReduction(videoIsHdr(format))
            }
            override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                if (roomExit != null) traceRoomVideo("audio")
                traceExit("audioTrack encoding=${audioTrackConfig.encoding}")
                if (roomPlayback != null && !Util.isEncodingLinearPcm(audioTrackConfig.encoding) &&
                    player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
                android.util.Log.i("Alder", "Audio output: encoding=${audioTrackConfig.encoding}, sample rate=${audioTrackConfig.sampleRate}, channel mask=${audioTrackConfig.channelConfig}")
            }
        })
        val remembered = Settings.titleChoice(this, metaId)
        wantAudio = remembered?.audio ?: Settings.audioLanguage(this)
        subPref = Settings.subPref(this)
        rememberedSubtitles = remembered?.subtitles
        subsOn = remembered?.subtitles?.isNotEmpty() ?: (subPref != "off")
        wantSub = remembered?.subtitles?.ifEmpty { null } ?: Settings.subtitleLanguage(this)
        pickedSub = remembered?.takeIf { it.subtitleVideo == videoId }?.subtitle
        if (pickedSub != null) { subsOn = true; viewerAddonSub = pickedSub!!.startsWith("addon:") }
        // A Watch Party guest starts in the host's languages where this TV's copy has them, and in its own (above) where it
        // has not. Only the start: the menu's picks after it are this TV's alone.
        adapter?.hostLanguages()?.let { host ->
            val tracks = player.currentTracks
            if (tracks.has(C.TRACK_TYPE_AUDIO, host.audio)) wantAudio = host.audio
            if (host.subs.isEmpty()) subsOn = false
            // Full subtitles need a full track. The host's Foreign Only is followed with any track in the language: its
            // forced lines when this TV's audio is in that language, the full lines when it is not, as on the host's TV.
            else if (tracks.has(C.TRACK_TYPE_TEXT, host.subs, full = !host.foreign)) {
                subsOn = true
                wantSub = host.subs
                subPref = if (host.foreign) "foreign" else "on"
                rememberedSubtitles = null // this TV's own pick for the title, and the exact track with it, would stand over the host's
                pickedSub = null
                viewerAddonSub = false
            }
        }
        // Release files carry many dubs; start in the chosen language (the TV's unless Settings says) instead of the first.
        // A room's copy is open already: with subtitles off, one it has up by default would stay with no track change to drop it.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(wantAudio).setPreferredTextLanguage(wantSub)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, entry != null && !subsOn).build()
        view = PlayerView(this).apply {
            player = this@PlayerActivity.player
            keepScreenOn = true
            useController = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            setBackgroundColor(Color.BLACK)
        }
        view.subtitleView?.useSubtitleAppearance()
        applyPictureFit()
        // A new video size moves the bars: Subtitle Position follows (posted, as it may re-parent the subtitles).
        // In a Watch Party, a new width moves the zone beside the chat too ([besideCues]).
        view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)?.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (top != oldTop || bottom != oldBottom || subsAside != 0 && (left != oldLeft || right != oldRight)) view.post { placeCaptions(); refreshPreview() }
        }
        pausedShade = View(this).apply { setBackgroundColor(0x4D000000); visibility = View.GONE }
        upNextPanel = FrameLayout(this).apply { visibility = View.GONE }
        stillPanel = FrameLayout(this).apply { visibility = View.GONE }
        quiet = intent.getIntExtra("quiet", 0)
        if (!isTrailer && RoomUi.actions is RoomDemo) RoomPlayDemo.start(this, intent, player) // look-only demo builds only (RoomDemo.install), and only the launch its lobby made
        controls = buildControls()
        loading = buildLoading()
        stallPanel = FrameLayout(this).apply { visibility = View.GONE }
        skip = FrameLayout(this).apply { visibility = View.GONE } // holds a DrainButton (see checkSegments)
        if (!isTrailer) fetchSegments()
        val (bArt, bShade) = buildBackdrop()
        if (!isTrailer) {
            // Claim the loading backdrop and any prefetched Info logo before releasing browse pictures.
            val logo = infoLogo()
            if (logo != null) Images.cachedBitmap(logo, Images.TITLE_LOGO_PX, Images.trimmedLogo)?.let {
                infoLogoUrl = logo
                playerLogo.setImageBitmap(it)
                showInfoLogo(it)
            }
            Images.trim()
        }
        backdropArt = bArt
        backdropShade = bShade
        screen = HighlightLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(backdropArt, FrameLayout.LayoutParams(-1, -1))
            addView(backdropShade, FrameLayout.LayoutParams(-1, -1))
            addView(pausedShade, FrameLayout.LayoutParams(-1, -1))
            addView(controls, FrameLayout.LayoutParams(-1, -1))
            addView(loading, FrameLayout.LayoutParams(-1, -1))
            addView(stallPanel, FrameLayout.LayoutParams(-1, -1))
            addView(upNextPanel, FrameLayout.LayoutParams(-1, -1))
            addView(stillPanel, FrameLayout.LayoutParams(-1, -1))
            addView(skip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(PAD), dp(PAD + 40)) })
        }
        if (roomButtons.isNotEmpty() && RoomPlayUi.state != null && demoRoomHere()) buildRoom()
        setContentView(screen)
        val initialId = metaId
        background({
            Stremio.addons(key).let { it.savedMeta(type, initialId, keptRuntimes = true) ?: it.meta(type, initialId, keptRuntimes = true) }
        }) { r ->
            if (initialId != metaId) return@background
            meta = r.getOrNull()
            val m = meta ?: return@background
            if (!isTrailer) fetchSegments() // anime episode ids get their IntroDB season and number from the meta
            val episode = if (isTrailer) null else m.videos.firstOrNull { it.id == videoId }
            videoTitle = episode?.title?.takeIf { it.isNotBlank() } ?: m.name
            if (episode != null) episodeNumber(episode.season, episode.episode)?.let { videoOver = loadingOver(m.name, it) }
            loadingType.retitle(videoTitle, videoOver)
            if (infoOpen) showInfo()
            showNext()
        }

        player.addListener(object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) = cuesCame(cueGroup.cues) // after PlayerView's own listener, which gave the subtitles these cues as they are

            override fun onPlayerError(e: PlaybackException) {
                if (roomExit != null && roomPlayback == null) return // the paused preparation listener owns this open
                if (youtube != null && !started) return trailerFailed(e.errorCodeName, e)
                val canRetry = retryable(e) && retries < RETRIES
                if (youtube != null && !canRetry) {
                    android.util.Log.w("Alder", "YouTube trailer ended after ${e.errorCodeName}")
                    return finish()
                }
                traceExit("error ${e.errorCodeName}")
                val format = (e as? ExoPlaybackException)?.rendererFormat
                val sinkFormat = when (val cause = e.cause) {
                    is AudioSink.ConfigurationException -> cause.format
                    is AudioSink.InitializationException -> cause.format
                    is AudioSink.WriteException -> cause.format
                    else -> null
                }
                val outputFailed = audioOutputFailure(e.errorCode)
                val selected = audioGroups.firstOrNull { it.isSelected }
                val failed = audioGroups.firstOrNull { it.getTrackFormat(0) == format || it.getTrackFormat(0) == sinkFormat } ?: selected
                if (shouldRetryWithPcm(decodeAudio || retryWithPcm, outputFailed, sinkFormat?.sampleMimeType)) {
                    retryWithPcm = true
                    retryAudio(failed, "Retrying the audio track as PCM after ${e.errorCodeName}")
                    return
                }
                if (roomExit != null) {
                    android.util.Log.w("RoomSeek", roomSourceError(e, player.currentPosition))
                    roomPlayback?.ended(failed = true) // reopens this copy at the room's position
                    return
                }
                if ((outputFailed || format?.sampleMimeType?.let(MimeTypes::isAudio) == true) &&
                    failed != null && failedAudio.add(failed.getTrackFormat(0))) {
                    bestAudio(audioGroups)?.let {
                        retryAudio(it, "Audio track changed after ${e.errorCodeName}")
                        return
                    }
                }
                // A link that isn't a file ExoPlayer knows may be an HLS playlist without .m3u8 in its name.
                val body = if (started || !player.currentTracks.isEmpty) StreamBody.UNKNOWN
                    else streamHttp?.probe?.body ?: StreamBody.UNKNOWN
                val failure = playbackFailure(e.errorCode, e.cause, body)
                if (retryAsHls(e.errorCode, asHls, body)) {
                    asHls = true
                    return load(position())
                }
                if (canRetry) {
                    lastSourceFailure = failure
                    FailureLog.record(FailureLog.Operation.PLAYBACK, failure)
                    retries++
                    // ExoPlayer's own retries already took about 6 s: each of ours gets a fresh START_WAIT, or the
                    // start timeout would move on to the next source before the second retry ran.
                    main.removeCallbacks(startTimeout)
                    if (!paused && !stopped) main.postDelayed(startTimeout, RETRY_WAIT + startWait)
                    main.postDelayed({ if (!isFinishing && !isDestroyed && !paused && !stopped) player.prepare() }, RETRY_WAIT)
                    return
                }
                android.util.Log.w("Alder", "source ${at + 1}/${sources.size} failed: ${e.errorCodeName}")
                next(failure)
            }

            override fun onRenderedFirstFrame() {
                if (roomExit != null) {
                    traceRoomVideo("firstFrame")
                    roomPlayback?.mediaChanged()
                    dismissBackdrop()
                    return
                }
                traceExit("firstFrame")
                if (skipPlaceholder()) return
                lastSourceFailure?.let { FailureLog.record(FailureLog.Operation.PLAYBACK, it, recovered = true) }
                lastSourceFailure = null
                if (started) return
                if (youtube != null) android.util.Log.i("Alder", "YouTube trailer first frame")
                started = true
                refreshHighlightReduction(videoIsHdr())
                applyLateResume()
                watched = true
                retries = 0
                hideLoading()
                if (!player.playWhenReady && exitPanel?.isEnabled != true) {
                    pausedShade.visibility = View.VISIBLE
                    if (!panelUp(tray = room?.trayUp == true) && upNextPanel.visibility != View.VISIBLE) showControls(playPause) // over a tray opened alone too
                }
                dismissBackdrop()
                main.removeCallbacks(startTimeout)
                player.videoFormat?.frameRate?.let(::matchFrameRate)
                refreshBadges()
                // Next time: the same release for this video, and the same group (release and quality) for the next episode.
                if (!isTrailer && type == "movie") notifyPlayed(metaId) // a ready Notify Me film leaves once it has started
                if (!isTrailer && sources.isNotEmpty()) {
                    val s = sources[at].stream
                    getSharedPreferences("sources", MODE_PRIVATE).edit()
                        .putString("file:$videoId", s.filename).putString("binge:$metaId", s.bingeGroup).apply()
                }
                main.postDelayed({ if (player.playWhenReady) hideControls() }, 2000)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (roomExit != null) {
                    if (state == Player.STATE_READY) traceRoomVideo("ready")
                    if (state == Player.STATE_ENDED) roomPlayback?.ended() else roomPlayback?.mediaChanged()
                    roomExit?.refresh()
                    return
                }
                traceExit("stateChanged $state")
                // At the real end the next episode starts (also when Next Episode was hidden),
                // or this is the third episode in a row with no key pressed: then "Still watching?" waits.
                if (state == Player.STATE_ENDED && !isFinishing) { // Back can beat autoplay by a frame
                    if (youtube != null && !started) return trailerFailed("ended before first frame")
                    if (isTrailer) {
                        finish()
                        return
                    }
                    val upcoming = nextVideo()
                    // A placeholder caught only at its end, film or episode: never closes the player or counts as watched.
                    if (placeholderAtEnd(player.duration)) {
                        getSharedPreferences("sources", MODE_PRIVATE).edit().remove("file:$videoId").remove("binge:$metaId").apply() // not this release next time
                        started = false // retry from the original resume point, not the placeholder's short ending
                        next(Failure.MISSING)
                    } else if (upcoming == null) finish()
                    else if (askStillWatching(quiet + 1)) showStillWatching(upcoming)
                    else playNext(quiet + 1)
                }
                // The LoadControl's target, decided once as this wait begins: 4 s only for a stall in plain playback (from
                // READY, not after a seek, a track change, a retry or a new source), 2 s otherwise.
                if (state == Player.STATE_BUFFERING) bufferNeed = if (started && player.playWhenReady && lastState == Player.STATE_READY &&
                    System.currentTimeMillis() - maxOf(seekedAt, tracksAt) > 2_000) REBUFFER_MS else START_BUFFER_MS
                lastState = state
                if (state == Player.STATE_BUFFERING) showLoading(if (started) getString(R.string.player_loading) else startMessage)
                if (state == Player.STATE_READY) {
                    if (skipPlaceholder()) return
                    if (started) {
                        retries = 0 // the source recovered: the next network drop gets its own two retries
                        hideLoading()
                        updateMarkers()
                    }
                }
                // A seek buffers too; only stalls in plain playback count.
                if (state == Player.STATE_BUFFERING && started && player.playWhenReady && System.currentTimeMillis() - seekedAt > 2_000) stalled()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = playIntent(playWhenReady, reason)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (roomExit != null) {
                    if (isPlaying) dismissBackdrop()
                    room?.picture() // The Story So Far counts its 30 s only while the picture plays
                    roomPlayback?.mediaChanged()
                    return
                }
                upNextButton?.running = isPlaying // a stall holds the fill too
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (roomExit != null) { roomPlayback?.mediaChanged(); return }
                traceExit("suppressionChanged $playbackSuppressionReason")
            }

            override fun onSurfaceSizeChanged(width: Int, height: Int) {
                traceExit("surface ${width}x$height")
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (roomExit != null) { roomPlayback?.mediaChanged(); return }
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    seekedAt = System.currentTimeMillis()
                    bufferNeed = START_BUFFER_MS // a seek during a stall stays BUFFERING but waits only 2 s
                    lastPosition = new.positionMs // a jump is not watched time
                    if (upNextDismissed && rearmUpNextAfterSeek(player.duration, old.positionMs, new.positionMs, creditsAt)) {
                        upNextDismissed = false
                    }
                    skipped.removeAll { TimelineMarkers.seekReoffers(it, old.positionMs, new.positionMs) } // before an intro, at 0:00, or into it from outside: offer it again
                    skip.getChildAt(0)?.invalidate() // the fill at the new place, also while paused
                    if (!paused && !stopped && !isTrailer) { main.removeCallbacks(skipTask); main.post(skipTask) } // offered or gone at the landing at once
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                roomPlayback?.tracksChanged()
                if (youtube != null && !started && !tracks.isEmpty &&
                    (!tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) || !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO) ||
                        !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) || !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)))
                    return trailerFailed("missing or unsupported track")
                tracksAt = System.currentTimeMillis()
                room?.subtitlesMoved() // subtitles on or off: chat and reactions move
                refreshBadges(tracks)
                if (selectAddonSub) tracks.groups.firstOrNull(::isAddonSub)?.let { g ->
                    selectAddonSub = false
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
                }
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (audio.isNotEmpty()) audioGroups = audio
                if (menuOpen && !tracks.isEmpty) refreshMenu() // ChadFlix: a late track or a pick shows in the open menu
                val lostAudioSupport = audio.any { it.isSelected && !it.isTrackSupported(0) }
                val best = bestAudio(audio)
                val required = requiredAudioLanguage
                if (prepared && required != null && best == null &&
                    tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_VIDEO }) {
                    prepared = false
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    return next(Failure.PREFERRED_AUDIO)
                }
                if (!subsPicked && (best != null || (audio.isEmpty() && tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }))) {
                    subsPicked = true
                    val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isTrackSupported(0) }
                    val embedded = texts.filterNot(::isAddonSub).map { it.getTrackFormat(0) }
                    val addon = texts.firstOrNull(::isAddonSub)?.getTrackFormat(0)?.takeIf {
                        viewerAddonSub || readySubs[chosenSub?.url] != null ||
                            embedded.none { it.isBitmapSubtitle() && Languages.same(it.language, chosenSub?.lang) }
                    }
                    val forcedOnly = subPref == "foreign" && rememberedSubtitles == null && Languages.same(best?.getTrackFormat(0)?.language, wantSub)
                    val fileId = pickedSub?.takeIf { it.startsWith("file:") }?.removePrefix("file:")
                    val format = if (subsOn) chooseSubtitle(embedded, addon, chosenSub?.lang, wantSub, fileId, viewerAddonSub, forcedOnly) else null
                    val pick = texts.firstOrNull { it.getTrackFormat(0) === format }
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
                        if (pick == null) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        else setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(pick.mediaTrackGroup, 0))
                    }.build()
                }
                if (lostAudioSupport && best == null) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
                    return
                }
                val matchingTrackSelected = required == null || audio.any {
                    it.isSelected && Languages.match(it.getTrackFormat(0).language, required) > 0
                }
                if ((audioPicked && !lostAudioSupport && matchingTrackSelected) || best == null) return
                audioPicked = true // once per video; picks made later in the settings menu stand
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                    .setOverrideForType(TrackSelectionOverride(best.mediaTrackGroup, (0 until best.length).toList())).build()
            }
        })

        if (entry != null) {
            requireNotNull(adapter).bind(this, entry)
            return
        }

        // "Start Over" plays from the beginning; a switch to a lower quality carries its own second.
        val known = startPosition(isTrailer, intent.getBooleanExtra("startOver", false), intent.getLongExtra("resumeAt", -1L),
            savedInstanceState?.getLong(LEFT_AT, -1L) ?: -1L)
        val restoredPlaying = savedInstanceState?.takeIf { it.containsKey(LEFT_PLAYING) }?.getBoolean(LEFT_PLAYING)
        // The addon's subtitles are waited for (SUB_WAIT at most) so a file in the profile's language is attached from
        // the start: attaching one later means loading the source again. The latest resume point asked for wins.
        var subsAnswered = isTrailer || !subsOn
        var waiting: Long? = null
        var pendingResume: Long? = null
        var beginStarted = false
        fun begin(resume: Long) {
            if (prepared || beginStarted) return
            if (sources.isEmpty()) {
                pendingResume = resume
                return
            }
            if (!subsAnswered) { waiting = resume; return }
            if (isFinishing || isDestroyed) return
            if (paused || stopped) {
                pendingForegroundAction = { begin(resume) }
                return
            }
            beginStarted = true
            lastPosition = resume
            load(resume, play = restoredPlaying ?: playBeforeExit ?: true)
        }
        if (isTrailer) {
            if (youtube != null) extractTrailer() else begin(0L)
            return
        }
        val waitMs = if (pickedSub?.startsWith("addon:") == true) 3_500L else SUB_WAIT
        val stopWaiting = Runnable { if (!isDestroyed) { subsAnswered = true; waiting?.let(::begin) } } // left during the wait: no start
        main.postDelayed(stopWaiting, waitMs)
        // Asked with the stream's file name and size when they're known, so the addon puts files for that release
        // first. A stream found here (Continue Watching) asks again once it's known; an older answer never replaces a newer one.
        var subsAsked = 0
        var subsShown = 0
        fun askSubs(stream: Stream?) = (++subsAsked).let { round -> background({
            // Every language: the profile's subtitle language and English first, three files from each add-on in its order,
            // then one file for each other language by name, so the list stays short enough for a remote.
            val all = Stremio.addons(key).filter { it.serves("subtitles", type, videoId) }.distinctBy { it.base }
                .flatMap { a -> runCatching { a.subtitles(type, videoId, stream) }
                    .onFailure { android.util.Log.w("Alder", "subtitles from ${a.name} failed", it) }.getOrDefault(emptyList()) }
            all.groupBy { Languages.code(it.lang) ?: it.lang }.entries
                .sortedWith(compareBy({ it.key != wantSub }, { it.key != "en" }, { Languages.name(it.key) }))
                // The limit is per add-on: with one limit for all, OpenSubtitles' files filled it and SubDL's never showed.
                .flatMap { (code, files) -> files.groupBy { it.addon }.values.flatMap { it.take(if (code == wantSub || code == "en") 3 else 1) } }
        }) { r ->
            if (round < subsShown || isFinishing || isDestroyed) return@background
            subsShown = round
            addonSubs = r.getOrDefault(emptyList())
            android.util.Log.i("Alder", "addon subtitles: ${addonSubs.size}", r.exceptionOrNull())
            if (menuOpen) refreshMenu() // ChadFlix: late add-on subtitles join the open menu without moving focus
            // Once loading begins, new results are menu choices only. Even a remembered file must not restart playback.
            if (beginStarted || prepared || !subsOn) return@background
            val exact = addonSubs.firstOrNull { "addon:" + it.url == pickedSub }
            chosenSub = exact ?: chosenSub ?: addonSubs.firstOrNull { Languages.same(it.lang, wantSub) }
            main.removeCallbacks(stopWaiting)
            stopWaiting.run()
        } }
        askSubs(sources.firstOrNull()?.stream)
        if (sources.isEmpty()) {
            fun acceptSources(best: List<PlaybackSource>) {
                if (isFinishing || isDestroyed) return
                if (sources.isNotEmpty()) {
                    sources = sources + best.filterNot(sources::contains)
                    failureWhileFindingSources?.let { (reason, quiet) ->
                        failureWhileFindingSources = null
                        next(reason, quiet)
                    }
                    return
                }
                sources = best
                best.firstOrNull()?.stream?.takeIf { subtitleExtras(it.filename, it.size).isNotEmpty() }?.let(::askSubs)
                refreshBadges()
                if (!subsAnswered) showLoading("") // the source's facts while the add-ons' subtitles are waited for
                begin(pendingResume ?: known ?: 0L)
            }
            showLoading(getString(R.string.finding_sources))
            resolvingStreams = StreamsResolver.resolve(
                context = this,
                type = type,
                videoId = videoId,
                metaId = metaId,
                authKey = key,
                maxHeight = intent.getIntExtra("maxHeight", 0),
                onPreferredReady = ::acceptSources,
                onReady = { best ->
                    resolvingStreams = null
                    acceptSources(best)
                },
                onFallback = {
                    resolvingStreams = null
                    if (isFinishing || isDestroyed) return@resolve
                    val showSources = Intent(this, StreamsActivity::class.java).putExtras(intent).apply {
                        if (Settings.dub(this@PlayerActivity) == "mine") putExtra("pick", true)
                    }
                    if (paused || stopped) {
                        pendingForegroundAction = {
                            demoHandOff()
                            startActivity(showSources)
                            finish()
                        }
                        return@resolve
                    }
                    demoHandOff()
                    startActivity(showSources)
                    finish()
                }
            )
        }
        // The stream starts at once from what's known here (the intent, or the library saved on the TV) instead of
        // waiting a round trip to Stremio for the resume point; Stremio's answer corrects it if it moved elsewhere.
        if (known != null) begin(known)
        background({ Stremio.savedLibrary(key)?.firstOrNull { it.optString("_id") == metaId } }) { r ->
            val cached = r.getOrNull()
            if (cached != null && (item == null || provisionalProgress)) {
                item = cached
                provisionalProgress = false
                if (known == null) begin(Library.resumeAt(cached, videoId))
            }
        }
        background({ Stremio.library(key, listOf(metaId)).firstOrNull() }) { result ->
            val fresh = result.getOrNull()
            if (fresh != null && newerProgress(fresh, item)) item = fresh
            if (item == null) {
                provisionalProgress = result.isFailure
                item = Library.newItem(metaId, type, intent.getStringExtra("name") ?: "", intent.getStringExtra("poster"))
            }
            val resume = known ?: item?.let { Library.resumeAt(it, videoId) } ?: 0L
            if (!prepared && !beginStarted) begin(resume)
            else if (known == null && fresh != null) { lateResume = resume; applyLateResume() }
        }
    }

    /** Moves to [lateResume] unless the viewer has already moved on. Waits for the first picture: before it, a subtitle
     *  may still be getting ready (no file loaded) and the file doesn't yet say if it can seek (if not, a seek lands on 0:00). */
    private fun applyLateResume() {
        if (roomExit != null) return
        val resume = lateResume ?: return
        if (!started) return
        lateResume = null
        if (abs(resume - startAt) > RESUME_SLACK && player.currentPosition < startAt + RESUME_SLACK && player.isCurrentMediaItemSeekable) {
            startAt = resume
            player.seekTo(resume)
            lastPosition = resume
        }
    }

    private fun buildBackdrop(): Pair<ImageView, FrameLayout> {
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val bg = intent.getStringExtra("background") ?: plainPoster(metaId, intent.getStringExtra("poster"))
        if (!bg.isNullOrBlank()) {
            Images.load(bg, art, resources.displayMetrics.widthPixels)
        }
        return art to loadingShade()
    }

    private fun dismissBackdrop() {
        main.removeCallbacks(roomArtNet)
        if (::backdropArt.isInitialized && backdropArt.visibility == View.VISIBLE) {
            backdropArt.exit(PAGE_MS).alpha(0f).withEndAction { backdropArt.visibility = View.GONE }
            backdropShade.exit(PAGE_MS).alpha(0f).withEndAction { backdropShade.visibility = View.GONE }
        }
    }

    // ChadFlix: the wait is carried by the title (LoadingType), not a ring or the controls.
    private fun buildLoading() = FrameLayout(this).apply {
        visibility = View.GONE
        loadingType = LoadingType(context, heavyFace, mediumFace, semiBoldFace) { bufferReady() }
        addView(loadingType, FrameLayout.LayoutParams(-1, -1))
    }

    /** How far the buffer is toward playing: the time buffered ahead over what the LoadControl waits for (2 s to
     *  start or after a seek, 4 s after a stall), up to 0.99; -1 while nothing is buffered ahead (or nothing is
     *  loaded), so no percent shows. Not bufferedPercentage: that is the share of the whole file. */
    private fun bufferReady(): Float {
        if (player.playbackState != Player.STATE_BUFFERING || player.currentMediaItem == null) return -1f
        val ahead = player.bufferedPosition - player.currentPosition
        if (ahead <= 0) return -1f
        return (ahead.toFloat() / bufferNeed).coerceIn(0f, 0.99f)
    }

    private fun showLoading(message: String) {
        // Before the picture there are no buttons or scrub bar: the title, its glint and the status line carry it.
        // An open menu (a subtitle or source picked in it reloads) keeps the controls, with the bar's own wait, as before.
        if (!started && (menuOpen || infoOpen)) {
            bar.isIndeterminate = true
            return
        }
        if (!started && shown) hideControls(force = true)
        loading.visibility = View.VISIBLE // first: the wait's animation starts only while it shows
        if (!started) view.subtitleView?.visibility = View.INVISIBLE // no subtitle line over the black before the picture (A-036)
        if (skip.visibility == View.VISIBLE) closeSkip(passOn = false, instant = true) // not over the wait; back when it ends (hideLoading)
        val stream = currentSource?.stream
        val trailerRes = if (isTrailer && !started && message.isEmpty())
            trailerResolution(youtube?.selectedTier, stream, getString(R.string.streams_auto)) else ""
        loadingType.show(started, videoTitle, videoOver, message, if (started) clock(player.currentPosition) else "",
            stream.takeUnless { isTrailer }, trailerRes)
        main.removeCallbacks(loadingTask)
        if (player.playbackState == Player.STATE_BUFFERING) main.postDelayed(loadingTask, 500)
    }

    private fun hideLoading() {
        main.removeCallbacks(loadingTask)
        loading.visibility = View.GONE
        loadingType.hide()
        bar.isIndeterminate = false
        if (sample == null) view.subtitleView?.visibility = View.VISIBLE // hidden over the wait ([showLoading]); the sample line keeps its own
        // Skip Intro, hidden by the wait, back at once
        if (!paused && !stopped && !isTrailer) { main.removeCallbacks(skipTask); main.post(skipTask) }
    }

    /** A subtitle pick in the menu: the language ("" for Off) for this title's next episode and resume, and for the
     *  next source if this one fails, and [pick] itself for this video. A track with no language turns subtitles on
     *  without naming one. */
    private fun remember(language: String?, addonFile: Boolean, pick: String) {
        subsPicked = true
        selectAddonSub = false
        subsOn = language != ""
        viewerAddonSub = addonFile
        pickedSub = pick.ifEmpty { null }
        val code = if (language == "") "" else Languages.code(language)
        rememberedSubtitles = code
        if (!code.isNullOrEmpty()) wantSub = code
        Settings.pickedInPlayer(this, metaId, subtitles = code, video = videoId, subtitle = pick)
        roomPicked()
    }

    /** In a room, a host's pick is what a TV that joins the film later starts in ([RoomAdapter.languagesPicked]). */
    private fun roomPicked() { if (roomExit != null) (RoomUi.actions as? RoomAdapter)?.languagesPicked(metaId) }

    /** The deadline can switch sources even while a cancelled HTTP read is winding down. */
    private fun <T> lookupTrailer(work: () -> T, done: (Result<T>) -> Unit) {
        showLoading(getString(R.string.loading_trailer))
        val lookup = object : Cancellable {
            val timeout = Runnable { complete(Result.failure(java.util.concurrent.TimeoutException())) }
            val future = Screen.pool.submit {
                val result = runCatching(work)
                main.post { complete(result) }
            }
            override fun cancel() {
                main.removeCallbacks(timeout)
                if (future.cancel(true)) youtube?.disconnect()
            }
            fun complete(result: Result<T>) {
                if (resolvingStreams !== this) return
                resolvingStreams = null
                cancel()
                if (isFinishing || isDestroyed) return
                if (paused || stopped) pendingForegroundAction = { done(result) } else done(result)
            }
        }
        resolvingStreams = lookup
        main.postDelayed(lookup.timeout, 8_000)
    }

    private fun extractTrailer() {
        val attempt = youtube ?: return
        val addon = intent.getStringExtra("trailerYtId")
        lookupTrailer({ attempt.extract(metaId, type, addon) }) { result ->
            val source = result.getOrNull() ?: return@lookupTrailer trailerFailed(when {
                result.isFailure -> "extraction"
                attempt.id == null -> "no trailer ID"
                else -> "no supported high-resolution pair"
            }, result.exceptionOrNull())
            player.setMediaSource(source, 0L)
            prepareSource(0L, true)
        }
    }

    private fun trailerFailed(reason: String, error: Throwable? = null) {
        val attempt = youtube ?: return
        if (started || isFinishing || isDestroyed) return
        if (paused || stopped) {
            pendingForegroundAction = { trailerFailed(reason, error) }
            return
        }
        main.removeCallbacks(startTimeout)
        prepared = false
        started = false
        player.stop()
        resetSourceState()
        if (attempt.refreshOn403(error)) {
            android.util.Log.w("Alder", "YouTube trailer HTTP 403, refreshing once")
            return extractTrailer()
        }
        // Exception messages can contain the signed URL.
        val cause = generateSequence(error) { it.cause }.lastOrNull()
        val detail = when (cause) {
            is HttpError -> " HTTP ${cause.code}"
            is HttpDataSource.InvalidResponseCodeException -> " HTTP ${cause.responseCode}"
            null -> ""
            else -> " ${cause.javaClass.simpleName}"
        }
        android.util.Log.w("Alder", "YouTube trailer fell back: $reason$detail")
        youtube = null
        if (intent.getStringExtra("trailerYtId").isNullOrBlank()) intent.putExtra("trailerYtId", attempt.id)
        fun fallback() {
            if (sources.isEmpty()) next(Failure.MISSING, quiet = true) else load(0L)
        }
        if (!intent.getBooleanExtra("lookupImdb", false)) return fallback()
        lookupTrailer({ imdbTrailerStreams(metaId) }) { result ->
            sources = sources + result.getOrDefault(emptyList()).map { PlaybackSource(it) }
            fallback()
        }
    }

    /** Plays the current source from [position], with its own request headers (debrid proxies need them). */
    private fun load(position: Long, message: String? = null, play: Boolean = playBeforeExit ?: true) {
        if (roomExit != null) return
        if (sources.isEmpty() || isFinishing || isDestroyed) return
        if (paused || stopped) {
            pendingForegroundAction = { load(position, message, play) }
            return
        }
        startAt = position
        started = false
        val attempt = sources[at]
        val s = attempt.stream
        // The source's link first (Stream.open). A link is ready at once; a torrent's engine starts on another thread,
        // then load runs again. A new source lets the last one go.
        if (openedFor !== attempt) {
            prepared = false
            if (player.playbackState != Player.STATE_IDLE) player.stop()
            retryWithPcm = false
            audioPicked = false
            audioGroups = emptyList()
            failedAudio.clear()
            // Keep audio quiet until Media3 reports a supported track in the required language.
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .apply {
                    if (isTrailer && at >= intent.getIntExtra("autoTrailerFrom", Int.MAX_VALUE)) {
                        val floor = trailerMinWidth(s, preview = false)
                        setMinVideoSize(floor, 0)
                        if (floor > 0) clearViewportSizeConstraints() else setViewportSizeToPhysicalDisplaySize(true)
                    }
                }
                .setPreferredAudioLanguage(attempt.language ?: wantAudio)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, attempt.language != null).build()
            closeInFlightOpened()
            if (opening !== attempt) opening = null
            opened?.close()
            opened = null
            openedFor = null
            if (!s.opensAtOnce) return openSource(attempt, position, message, play)
            opened = s.open(this)
            openedFor = attempt
        }
        val src = opened!!
        startWait = src.startWait ?: START_WAIT
        val app = Settings.externalPlayer(this)
        if (!isTrailer && attempt.language == null && !handedOff && !externalUnavailable && app != null) {
            if (handOff(src, position, app)) return
            // No other video app on this TV: Alder plays it, and says so.
            return load(position, getString(R.string.player_no_other_app), play)
        }
        // An add-on subtitle is fetched and made ready first (unpacked, UTF-8): see SubtitleFiles. Once per file.
        chosenSub?.let { sub ->
            if (sub.url !in readySubs) {
                prepared = false
                background({ SubtitleFiles.prepare(java.io.File(cacheDir, "subtitles"), sub) }) { r ->
                    r.exceptionOrNull()?.let { android.util.Log.w("Alder", "subtitle from ${sub.addon} not prepared", it) }
                    readySubs[sub.url] = r.getOrNull()
                    if (!isFinishing && !isDestroyed && chosenSub?.url == sub.url) {
                        if (paused || stopped) pendingForegroundAction = { load(position, message, play) }
                        else load(position, message, play)
                    }
                }
                return
            }
        }
        toldUnseekable = false
        startMessage = message.orEmpty()
        showLoading(startMessage)
        subDelay = 0L
        textRenderer?.offsetUs = 0L
        mkvChapters = emptyList()
        setChapterSnapMode(false)
        updateMarkers()
        refreshBadges()
        background({
            MkvChapters.fetch(src.url, src.headers)
        }) { r ->
            val chaps = r.getOrNull()
            if (!chaps.isNullOrEmpty() && currentSource === attempt) {
                mkvChapters = chaps
                reconcileSegments()
            }
        }
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(src.headers)
            .setReadTimeoutMs(src.readTimeoutMs)
        val item = MediaItem.Builder().setUri(src.url).apply { if (asHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(listOfNotNull(chosenSub?.let {
                val ready = readySubs[it.url] // null: not prepared, so the add-on's own link as before
                MediaItem.SubtitleConfiguration.Builder(ready?.file?.let(android.net.Uri::fromFile) ?: android.net.Uri.parse(it.url))
                    .setMimeType(ready?.mimeType ?: it.mimeType)
                    .setLanguage(it.lang).setLabel(it.addon).setId(ADDON_SUB).build()
            })).build()
        // Files with no index (.ts, raw audio, some .avi) seek by their bitrate instead of not at all: ExoPlayer turns
        // every seek in a file it can't seek into a jump to 0:00, so scrubbing restarted the movie.
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        val stream = StreamHttp(http, src.url)
        streamHttp = stream
        player.setMediaSource(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, stream), extractors).createMediaSource(item), position) // files too: shifted subtitles
        prepareSource(position, play)
    }

    private fun prepareSource(position: Long, play: Boolean) {
        lastPosition = position
        prepared = true
        player.prepare()
        traceExit("load requestedPlay=$play")
        player.playWhenReady = play && !stopped && !paused && exitPanel?.isEnabled != true
        // A new player starts paused, so a paused start (a player Android brought back paused) changes nothing to report.
        if (!play) showPlayIntent(false)
        main.removeCallbacks(startTimeout)
        if (!stopped && !paused) main.postDelayed(startTimeout, startWait) // else onResume starts it
        if (!isTrailer && !stopped && !paused) {
            main.removeCallbacks(tickTask)
            main.postDelayed(tickTask, TICK)
            main.removeCallbacks(skipTask)
            main.post(skipTask)
        }
    }

    /** Opens [s] off the main thread (a torrent finds peers and its file), then plays it; a failure moves on. */
    private fun openSource(attempt: PlaybackSource, position: Long, message: String?, play: Boolean) {
        val s = attempt.stream
        main.removeCallbacks(startTimeout)
        showLoading(message.orEmpty())
        if (opening === attempt) return
        opening = attempt
        val episode = if (isTrailer || type == "movie" || isLiveType(type)) null else {
            meta?.videos?.firstOrNull { it.id == videoId && it.season >= 0 && it.episode > 0 }
                ?.let { it.season to it.episode }
                ?: episodeNumbers(videoId)
                ?: intent.getStringExtra("episode")?.substringBefore("  ·  ")?.let(::parseEpisodeLabel)
        }
        val stale = { destroyed || isFinishing || isDestroyed || currentSource !== attempt }
        background({
            val o = s.open(applicationContext, episode, stale)
            synchronized(openLock) {
                if (closeStaleOpen(o, stale())) null
                else o.also { inFlightOpened += it }
            }
        }) { r ->
            if (opening === attempt) opening = null
            val o = r.getOrNull()
            if (o != null) synchronized(openLock) { inFlightOpened.remove(o) }
            if (closeStaleOpen(o, stale())) return@background
            if (o == null) {
                android.util.Log.w("Alder", "source ${at + 1}/${sources.size} didn't open", r.exceptionOrNull())
                startAt = position
                started = false
                val failure = r.exceptionOrNull()?.let(::failureOf) ?: Failure.OTHER
                if (paused || stopped) {
                    pendingForegroundAction = { next(failure) }
                    return@background
                }
                return@background next(failure)
            }
            opened = o
            openedFor = attempt
            if (paused || stopped) {
                pendingForegroundAction = { load(position, message, play) }
                return@background
            }
            load(position, message, play)
        }
    }

    /**
     * Settings › Video player › a video app: Alder still picks the source, the resume point and the subtitle, then the
     * other app plays it. False when no app on the TV opens video. Its answer comes back in [onActivityResult].
     */
    private fun handOff(s: Opened, position: Long, app: String): Boolean {
        checkpoint.onHandOffStarted()
        startAt = position
        // The chosen app, or Android's Open with list if it was uninstalled since.
        val pick = app.takeIf { a -> ExternalPlayer.installed(this).any { it.first == a } }
        val out = ExternalPlayer.intent(s.url, intent.getStringExtra("name").orEmpty(), s.headers, position, chosenSub?.url, pick)
        return try {
            startActivityForResult(out, ExternalPlayer.REQUEST)
            showLoading(getString(R.string.player_other_app))
            hideControls(force = true) // Alder's play and seek hints mean nothing while the other app plays
            true
        } catch (e: android.content.ActivityNotFoundException) {
            android.util.Log.i("Alder", "no other video player", e)
            checkpoint.onHandOffCancelled()
            externalUnavailable = true
            false
        }
    }

    // ponytail: VLC gives no duration for network streams; the title's last known duration stands in, else nothing is saved.
    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SOURCES_REQUEST) return sourcesClosed(resultCode, data)
        if (requestCode != ExternalPlayer.REQUEST) return
        val (position, told) = ExternalPlayer.result(data)
        val item = item
        val duration = told.takeIf { it > 0 } ?: item?.optJSONObject("state")?.optLong("duration") ?: 0L
        android.util.Log.i("Alder", "other player stopped at $position of $duration")
        val canCommit = item != null && position > 0 && duration > 0 && !isLiveType(type) && !placeholderAtEnd(duration)
        checkpoint.commitExternal(canCommit) {
            val current = item!!
            Library.record(current, videoId, position, duration, (position - startAt).coerceAtLeast(0))
            val videos = meta?.videos
            if (videos != null && countsWatched(current.optJSONObject("state")?.optInt("flaggedWatched") == 1, duration, position, creditsAt))
                Library.markWatched(current, videos, videoId)
            keepLeftOff(current)
            watched = true
            saveCheckpoint(current)
        }
        finish()
    }

    private fun position() = if (started) player.currentPosition else startAt

    /** What one source learned about itself; a new source starts clean. */
    private fun resetSourceState() {
        stalls.clear()
        retries = 0
        asHls = false
        audioPicked = false
        audioChosenByViewer = false
        subsPicked = false
        failedAudio.clear()
    }

    /** How long the playing title should run ([expectedRuntimeMs]); null for a special of unknown length (the debrid link decides). */
    private fun expectedMs(): Long? {
        val playing = meta?.videos?.firstOrNull { it.id == videoId }
        val special = (playing?.season ?: episodeNumbers(videoId)?.first) == 0
        return expectedRuntimeMs(playing?.runtime, intent.getStringExtra("runtime"), meta?.runtime, special)
    }

    private val debridSource get() = currentSource?.stream?.debrid != null

    /** A placeholder caught only at its end, or in what would be saved: when the title's length is unknown, any short episode
     *  (as before) or short debrid clip counts. */
    private fun placeholderAtEnd(durationMs: Long) = // checked on every progress tick: the runtimes are read only for a short clip
        durationMs > 0 && !plausibleEpisode(durationMs) &&
            expectedMs().let { placeholderClip(durationMs, isLive(), it ?: 0L, if (it == null) debridSource else episodic || debridSource) }

    /**
     * ChadFlix: an uncached source's placeholder clip, caught when the file is ready, before its picture or sound: on to the next
     * source with no message, for films and series, and before anything is saved (the release, the progress, Continue Watching).
     * When the title's length is unknown, only a debrid link counts. A source picked by hand moves on the same way ([moveOnFromPicked]).
     */
    private fun skipPlaceholder(): Boolean {
        if (started || isTrailer) return false
        if (!placeholderClip(player.duration, isLive(), expectedMs() ?: 0L, debridSource)) return false
        android.util.Log.i("Alder", "source ${at + 1}/${sources.size} is a ${player.duration / 1000} s placeholder: next")
        player.stop()
        next(Failure.MISSING, quiet = true)
        return true
    }

    private var movedOnFromPicked = false // a hand pick was a placeholder and the automatic sources took over

    /** A source picked by hand was a placeholder: the automatic ones are found, as for Play, and the next of them starts. If they
     *  fail too, the player closes back to the Sources page that picked it, saying so ([next]). */
    private fun moveOnFromPicked(reason: Failure, key: String) {
        movedOnFromPicked = true
        val found = { best: List<PlaybackSource> ->
            if (!isFinishing && !isDestroyed) {
                sources = sources + best.filterNot { b -> sources.any { it.stream.url == b.stream.url } }
                failureWhileFindingSources?.let { (r, quiet) -> failureWhileFindingSources = null; next(r, quiet) }
            }
        }
        resolvingStreams = StreamsResolver.resolve(context = this, type = type, videoId = videoId, metaId = metaId, authKey = key,
            maxHeight = intent.getIntExtra("maxHeight", 0), onPreferredReady = found,
            onReady = { resolvingStreams = null; found(it) },
            onFallback = { resolvingStreams = null; failureWhileFindingSources?.let { (r, quiet) -> failureWhileFindingSources = null; next(r, quiet) } })
        next(reason, quiet = true) // waits on "Finding Sources…" until they are in
    }

    /** This source failed: the next one from the same second or, with none left, the list to choose from. [quiet]: it was a
     *  placeholder clip, so the next source starts without a message. */
    private fun next(reason: Failure, quiet: Boolean = false) {
        if (roomExit != null) { roomPlayback?.ended(failed = true); return }
        if (isFinishing || isDestroyed) return
        if (paused || stopped) {
            pendingForegroundAction = { next(reason, quiet) }
            return
        }
        main.removeCallbacks(startTimeout)
        if (at + 1 == sources.size && resolvingStreams != null) {
            if (failureWhileFindingSources != null) return
            failureWhileFindingSources = reason to quiet
            startAt = position()
            lastPosition = startAt
            started = false
            prepared = false
            player.stop()
            showLoading(getString(R.string.finding_sources))
            return
        }
        lastSourceFailure = reason
        FailureLog.record(FailureLog.Operation.PLAYBACK, reason)
        val position = position()
        if (at + 1 < sources.size) {
            at++
            resetSourceState()
            val message = when {
                quiet -> null
                reason == Failure.BROKEN_LINK -> getString(R.string.player_broken_link_next)
                else -> getString(R.string.player_source_failed_next)
            }
            return load(position, message)
        }
        if (isTrailer) {
            intent.getStringExtra("trailerYtId")?.takeIf { it.isNotBlank() }?.let { ytId ->
                val opened = runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:$ytId")))
                }.isSuccess
                if (!opened && runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$ytId")))
                }.isFailure) android.widget.Toast.makeText(this, R.string.trailer_no_app, android.widget.Toast.LENGTH_LONG).show()
            }
            finish()
            return
        }
        // Stremio's own server on this TV is not running: that, not just "choose another", where the viewer lands.
        val choose = getString(if (reason == Failure.LOCAL_SERVER) R.string.failure_local_server else R.string.player_source_failed_choose)
        if (intent.getBooleanExtra("picked", false)) {
            when (pickFailed(movedOnFromPicked, quiet, listUnder = callingActivity != null)) {
                PickFailed.BACK_TO_SOURCES -> {
                    setResult(RESULT_OK, Intent().putExtra("message", choose))
                    return finish()
                }
                PickFailed.AUTOMATIC_SOURCES -> return moveOnFromPicked(reason, authKey ?: return finish())
                PickFailed.TRY_ANOTHER -> {}
            }
            if (started) record()
            startAt = position
            started = false
            showSourceError(reason)
            player.stop()
            showLoading(getString(R.string.player_source_failed_choose))
            return
        }
        demoHandOff()
        startActivity(Intent(this, StreamsActivity::class.java).putExtras(intent).putExtra("pick", true)
            .putExtra("message", choose)
            .putExtra("startOver", false)
            .putExtra("resumeAt", position))
        finish()
    }

    /** Worth trying the same link again: a network or server hiccup, not a link that's gone (4xx) or a bad file. */
    private fun retryable(e: PlaybackException): Boolean {
        if (e.errorCode !in 2000..2999) return false
        val code = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: return true
        return code !in 400..499 || code == 408 || code == 429
    }

    private var audioPicked = false
    private var subsPicked = false
    private var audioGroups: List<Tracks.Group> = emptyList()
    private val failedAudio = mutableSetOf<Format>()

    /** Whether a format would play lossless as it is, as Alder decides it at the start of playback. */
    private fun audioLossless(formats: List<Format>): (Format) -> Boolean =
        // No lossless format among them (most web files): nothing to ask the audio route, the answer is no for each.
        if (decodeAudio || retryWithPcm || formats.none { losslessEncoding(it) != null }) ({ _: Format -> false })
        else losslessOutput(this, player.audioAttributes)

    private fun bestAudio(groups: List<Tracks.Group>): Tracks.Group? {
        val supported = groups.filter { it.isTrackSupported(0) }
        if (supported.isEmpty()) return null
        val formats = supported.map { it.getTrackFormat(0) }
        val required = requiredAudioLanguage
        val best = bestAudioFormat(formats, required ?: wantAudio, failedAudio, required != null, audioLossless(formats))
        return supported.firstOrNull { it.getTrackFormat(0) === best }
    }

    private fun retryAudio(track: Tracks.Group?, reason: String) {
        val resume = position()
        if (track != null) {
            audioPicked = true
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(track.mediaTrackGroup, (0 until track.length).toList())).build()
        }
        if (shouldSeekOnAudioRetry(player.isCurrentMediaItemLive, player.isCurrentMediaItemSeekable)) {
            player.seekTo(resume)
        }
        player.prepare()
        if (!started && !stopped && !paused) {
            main.removeCallbacks(startTimeout)
            main.postDelayed(startTimeout, startWait)
        }
        android.util.Log.i("Alder", reason)
    }

    private fun selectedTrackPassesAudio(): Boolean =
        !decodeAudio && !retryWithPcm && player.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { passthroughOutput(this, player.audioAttributes)(it.getTrackFormat(0)) } == true

    private fun isLive() = isLiveType(type) || player.isCurrentMediaItemLive

    private val tickTask = Runnable { tick() }

    // Progress every 10 s, pushed to Stremio every minute (Stremio's own apps push every 3 minutes).
    private fun tick() {
        if (roomExit != null) return
        if (exitTraceTicks > 0) {
            traceExit("afterDismiss")
            exitTraceTicks--
        }
        val recorded = record()
        if (++ticks % 6 == 0 && recorded != null) saveCheckpoint(recorded)
        main.postDelayed(tickTask, TICK)
    }

    override fun onStart() {
        super.onStart()
        stopped = false
    }

    override fun onResume() {
        super.onResume()
        paused = false
        stopped = false
        roomExit?.let {
            if (!isFinishing && !isDestroyed) {
                it.session.foreground()
                (RoomUi.actions as? RoomAdapter)?.resumePlayer(this)
                roomPlayback?.sync()
                it.refresh()
                room?.sync()
            }
            return
        }
        val shouldResume = checkpoint.consumeResumeOnReturn(isFinishing, isDestroyed, prepared)
        traceExit("onResume shouldResume=$shouldResume")
        if (!::loadingType.isInitialized || isFinishing || isDestroyed || handedOff) return
        refreshHighlightReduction()
        checkpoint.onResume(isFinishing)
        pendingForegroundAction?.let { action ->
            pendingForegroundAction = null
            action()
            return
        }
        if (prepared) {
            lastPosition = position()
            if (shouldResume) {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
                // Left before the picture showed: nothing was seen, so it gets a fresh START_WAIT.
                if (!started && (!isTrailer || youtube != null)) {
                    main.removeCallbacks(startTimeout)
                    main.postDelayed(startTimeout, startWait)
                }
            }
            if (!isTrailer) {
                main.removeCallbacks(tickTask)
                main.postDelayed(tickTask, TICK)
                main.removeCallbacks(skipTask)
                main.post(skipTask)
            }
            if (loading.visibility == View.VISIBLE && player.playbackState == Player.STATE_BUFFERING) {
                main.removeCallbacks(loadingTask)
                main.post(loadingTask)
            }
        }
    }

    private fun record(): JSONObject? {
        // A room keeps no progress, nor does the look-only demo room's own player (its rooms start at the beginning, every pick).
        // Any other film on a demo build is an ordinary one and keeps its place (RoomPlayDemo.owns: only the launch the lobby made).
        if (roomExit != null || (RoomPlayUi.actions is RoomPlayDemo && RoomPlayDemo.owns(this))) return null
        // Nothing is saved until a picture shows: a source that never starts would otherwise reset the resume point.
        // Live TV has no progress to keep, nor does a channel or event whose stream doesn't say it's live.
        if (isTrailer || !started || player.isCurrentMediaItemLive || isLiveType(type)) return null
        if (placeholderAtEnd(player.duration)) return null
        val item = item ?: return null
        val position = player.currentPosition
        val duration = player.duration.takeIf { it > 0 } ?: return null
        // Only real viewing counts as watched time: a seek moves the position by more than a tick allows.
        val played = (position - lastPosition).takeIf { it in 1..TICK * 2 } ?: 0
        lastPosition = position
        Library.record(item, videoId, position, duration, played)
        val videos = meta?.videos
        if (!tickedWatched && videos != null &&
            countsWatched(item.optJSONObject("state")?.optInt("flaggedWatched") == 1, duration, position, creditsAt)) {
            tickedWatched = true
            Library.markWatched(item, videos, videoId)
        }
        return item
    }

    /** Next Episode on the bar only for an episode with a next one (none for a trailer, or in a room: it plays one film). */
    private fun showNext() {
        nextCell?.visibility = if (isTrailer || room != null || nextVideo() == null) View.GONE else View.VISIBLE
        chainDock()
    }

    /** The episode after this one, or null for a film, the last episode, or before the episode list is in. */

    private fun nextVideo(onlyAired: Boolean = true): Video? {
        val videos = meta?.videos ?: return null
        val at = videos.indexOfFirst { it.id == videoId }.takeIf { it >= 0 } ?: return null
        val next = videos.getOrNull(at + 1)?.takeIf { it.season != 0 || videos[at].season == 0 } // not from the finale into specials
        return if (onlyAired && next != null && !isEpisodeAired(next.released)) null else next
    }

    private fun stalled() {
        if (youtube != null) return
        val now = System.currentTimeMillis()
        stalls.addLast(now)
        while (stalls.first() < now - 60_000) stalls.removeFirst()
        // Download speed against the file's bitrate tells a slow link (speed below bitrate) from a short buffer.
        val size = currentSource?.stream?.size ?: 0L
        val fileKbps = if (size > 0 && player.duration > 0) size * 8 / player.duration else -1
        android.util.Log.i("Alder", "stall: download ${DefaultBandwidthMeter.getSingletonInstance(this).bitrateEstimate / 1000} kbps, " +
            "file $fileKbps kbps, buffered ${player.totalBufferedDuration} ms, heap ${Runtime.getRuntime().maxMemory() shr 20} MB")
        val height = sources[at].stream.height
        if (stalls.size != 3 || offeringLower || upNextPanel.visibility == View.VISIBLE || lowerSourceHeight(height) == null) return
        showStall(height)
    }

    private fun showStall(height: Int) {
        val lower = lowerSourceHeight(height) ?: return
        removeExitPanel()
        offeringLower = true
        closePanels()
        if (shown) hideControls(force = true) // the card takes the bar's right corner, as Next Episode's does
        stallPanel.removeAllViews()
        val card = column(Gravity.START).apply {
            setPadding(dp(16), dp(15), dp(16), dp(14))
            background = videoGlass(14)
            addView(text(getString(R.string.player_switch_prompt, lower), SERIF_TITLE, serif = true))
            addView(text(getString(R.string.player_switch_desc, height, clock(position())),
                SMALL, color = TEXT_2), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            val actions = LinearLayout(this@PlayerActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            val lowerButton = pill(getString(R.string.player_switch_to, lower)).quietPill().apply { setOnClickListener { lowerQuality() } }
            actions.addView(lowerButton, wrap())
            actions.addView(pill(getString(R.string.player_keep, height)).quietPill().apply { // A-811 + A-905: one look, lit only when focused
                setOnClickListener { dismissStall() } },
                wrap().apply { marginStart = dp(6) })
            actions.addView(pill(R.string.player_other_sources).quietPill().apply { setOnClickListener { changeStream() } },
                wrap().apply { marginStart = dp(6) })
            addView(actions, wrap().apply { topMargin = dp(12) })
            lowerButton.post { lowerButton.requestFocus() }
        }
        stallPanel.addView(card, FrameLayout.LayoutParams(dp(460), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(48)
        })
        stallPanel.visibility = View.VISIBLE
    }

    private fun dismissStall() {
        offeringLower = false
        stallPanel.visibility = View.GONE
        stallPanel.removeAllViews()
    }

    private fun showSourceError(reason: Failure) {
        removeExitPanel()
        prepared = false
        closePanels()
        stallPanel.removeAllViews()
        val card = column(Gravity.START,
            caps(R.string.player_source_failed, TUNGSTEN),
            text(getString(reason.playbackAdvice), SERIF_TITLE, serif = true).marginTop(6),
            pill(R.string.player_other_sources).apply { setOnClickListener { changeStream() } }.marginTop(12)
        ).apply {
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = videoGlass(14)
        }
        // The longer line about Stremio takes the wider card, to stay two lines.
        stallPanel.addView(card, FrameLayout.LayoutParams(dp(if (reason == Failure.LOCAL_SERVER) 460 else 310), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(48)
        })
        stallPanel.visibility = View.VISIBLE
        card.getChildAt(2).requestFocus()
    }

    /** Look-only demo builds only: no pretend room, or this is the player it is in (never a second player made beside it). */
    private fun demoRoomHere() = RoomPlayUi.actions !is RoomPlayDemo || RoomPlayDemo.owns(this)

    /** Look-only demo builds only: this player is closing to open its movie in a new one, which takes the pretend room over. */
    private fun demoHandOff() { if (RoomPlayUi.actions is RoomPlayDemo) RoomPlayDemo.handOff(this) }

    /** Continue at the same second with one quality step lower. */
    private fun lowerQuality() {
        val height = sources[at].stream.height
        val lower = lowerSourceHeight(height) ?: return
        val resume = player.currentPosition
        player.stop() // the decoders are free for the new player ([playNext])
        demoHandOff()
        startActivity(Intent(this, newPlayerScreen(Settings.alwaysList(this))).putExtras(intent).apply {
            removeExtra("picked"); removeExtra("pick"); removeExtra("sources") // the new player finds its own
        }.putExtra("maxHeight", lower).putExtra("startOver", false).putExtra("resumeAt", resume))
        if (sourcesPageUnder(callingActivity?.className)) StreamsActivity.closeUnderPlayer() // never two Sources pages for one episode
        finish()
    }

    private fun showUpNext() {
        if (exitPanel != null) return
        if (stillPanel.visibility == View.VISIBLE) return
        val next = nextVideo() ?: return
        if (offeringLower) dismissStall()
        if (shown) hideControls(force = true)
        hideLoading()
        sinkOut(skip) // the two sit in one place: Next Episode wins
        upNextPanel.removeAllViews()
        // ChadFlix: one button, "Next Episode · S1 E2", whose cream fills it, from the credits start (or the last 30
        // seconds), until this episode ends and the next one starts by itself. Read from the player's position on every
        // frame, so a seek or a stall never puts it out of step; nothing is redrawn while playback is not running.
        upNextAt = upNextFrom(player.duration, creditsAt)
        val playNext = DrainButton(this, getString(R.string.player_next_episode), episodeCode(next.season, next.episode),
            heavyFace, mediumFace) { upNextFill(player.duration, player.currentPosition, upNextAt) }.apply { running = player.isPlaying; setOnClickListener { playNext() } }
        upNextButton = playNext
        // Under it, centred on its width, the poster cards' tungsten "Ends at" time, for the next episode; none for a length
        // not known. One corner moves both, so they fade and rise as one.
        val ends = footText(15f, true, TUNGSTEN).apply { fontFeatureSettings = "tnum"; gravity = Gravity.CENTER_HORIZONTAL; text = nextEndsAt(next) }
        playNext.measure(0, 0)
        val corner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(playNext)
            // The gap above and the room below are padding, not margin, so the art shadow is not cut flat at the line's edge.
            if (ends.text.isNotEmpty()) addView(ends.apply { setPadding(0, dp(8), 0, dp(9)) }, LinearLayout.LayoutParams(playNext.measuredWidth, -2))
            measure(0, 0)
        }
        nextEnds = ends.takeIf { it.parent != null }
        upNextPanel.addView(corner, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD)
            bottomMargin = dp(PAD + 40) - (corner.measuredHeight - playNext.measuredHeight) // the button where Skip Intro sits
        })
        upNextPanel.visibility = View.VISIBLE
        riseIn(corner)
        playNext.requestFocus()
    }

    /** When the [next] episode would end if watching goes on: now, the rest of this one, then its length. Null for a length
     *  not known. In the clock's own 12 or 24 hours, as the top-left line. */
    private fun nextEndsAt(next: Video): String? {
        val length = HomeStyle.runtimeMs(next.runtime?.let(::runtime)).takeIf { it > 0 } ?: return null
        val end = endsAtTime(System.currentTimeMillis(), player.duration, player.currentPosition, speed,
            trailer = false, live = false) ?: return null
        return HomeStyle.endsAt(this, end + length)
    }

    /** Keeps the time under Next Episode true (it moves on while paused); the text changes only when the words do. */
    private fun stampNextEnds() {
        val ends = nextEnds?.takeIf { upNextPanel.visibility == View.VISIBLE } ?: return
        val words = nextVideo()?.let(::nextEndsAt) ?: return
        if (!TextUtils.equals(ends.text, words)) ends.text = words
    }

    private fun dismissUpNext() {
        upNextDismissed = true
        sinkOut(upNextPanel)
    }

    /** Next Episode (with its time) or Skip Intro arrives: [button] fades in, rising a little. */
    private fun riseIn(button: View) {
        button.alpha = 0f
        button.translationY = dp(BUTTON_RISE).toFloat()
        button.enter(FOCUS_MS).alpha(1f).translationY(0f).start()
    }

    /** Next Episode's or Skip Intro's [panel] goes at once (keys, focus and every check see it gone) while its button fades
     *  out, sinking a little, in the screen's overlay (still under the highlight dimming), from wherever its fade in had got to. */
    private fun sinkOut(panel: FrameLayout) {
        if (panel.visibility != View.VISIBLE) return // a hidden panel's button never showed: no fade
        panel.visibility = View.GONE
        if (exitPanel != null) return // the exit prompt covers the screen, and the overlay draws above it: nothing to fade
        val button = panel.getChildAt(0) ?: return
        screen.overlay.add(button) // out of the panel, in the same place
        button.exit(FOCUS_MS).alpha(0f).translationY(dp(BUTTON_RISE).toFloat()).withEndAction { screen.overlay.remove(button) }.start()
    }

    /** Starts the next episode in a new player, which finds its sources itself (preferring this release's group), as Play on the
     *  title page does; the sources page only with Always Show Sources ([newPlayerScreen]). Then finishes here.
     *  [quietly]: episodes in a row that ended with no key pressed (0 when the viewer chose it). */
    private fun playNext(quietly: Int = 0) {
        if (roomExit != null) return
        val next = nextVideo() ?: return finish()
        val videos = meta!!.videos
        val after = videos.getOrNull(videos.indexOf(next) + 1)?.takeIf { it.season != 0 }
        val name = intent.getStringExtra("name") ?: ""
        // This player's decoders go now, not when Android destroys it after the new one is up: a 4K or Dolby Vision decoder may
        // be the only one. The position and length stay for the checkpoint saved when it pauses.
        player.stop()
        startActivity(Intent(this, newPlayerScreen(Settings.alwaysList(this)))
            .putExtra("fromHome", intent.getBooleanExtra("fromHome", false))
            .putExtra("type", type).putExtra("id", metaId).putExtra("name", name)
            .putExtra("poster", intent.getStringExtra("poster")).putExtra("background", intent.getStringExtra("background"))
            .putExtra("videoId", next.id).putExtra("nextVideoId", after?.id)
            .putExtra("label", "$name  ·  ${episodeCode(next.season, next.episode)}")
            .putExtra("logo", meta?.logo).putExtra("still", next.thumbnail).putExtra("runtime", next.runtime?.let(::runtime) ?: showLengthFor(next.season, meta?.runtime))
            .putExtra("blurStill", stillSpoils(Settings.blurThumbnails(this), item, videos, next.id))
            .putExtra("episode", "${episodeCode(next.season, next.episode)}  ·  ${next.title}")
            .putExtra("quiet", quietly))
        if (sourcesPageUnder(callingActivity?.className)) StreamsActivity.closeUnderPlayer() // it lists the episode before
        finish()
    }

    /**
     * "Still watching?", in the Up next place: before the next episode ([next]) once [QUIET_EPISODES] ended with no key
     * pressed. Playback stops, and the screen may sleep.
     */
    private fun showStillWatching(next: Video) {
        removeExitPanel()
        if (offeringLower) dismissStall()
        if (shown) hideControls(force = true)
        upNextPanel.visibility = View.GONE
        hideLoading()
        stillPanel.removeAllViews()
        stillPanel.visibility = View.VISIBLE
        player.pause()
        pausedShade.visibility = View.VISIBLE
        view.keepScreenOn = false // nobody may be watching: let the TV's own screen saver and sleep take over
        val play = pill(getString(R.string.player_play_episode, episodeCode(next.season, next.episode)), R.drawable.ic_play).quietPill().apply {
            setOnClickListener { playNext() }
        }
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(play, wrap())
        actions.addView(pill(R.string.player_exit_home).quietPill().apply { // A-811 + A-905: lit only when focused
            setOnClickListener {
                startActivity(Intent(this@PlayerActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                finish()
            }
        }, wrap().apply { marginStart = dp(8) })
        val title = next.title.ifBlank { getString(R.string.episode_number, next.episode) }
        val why = getString(R.string.player_quiet_episodes, QUIET_EPISODES)
        val content = column(Gravity.START).apply {
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = videoGlass(14)
            addView(caps(R.string.player_still_watching, TUNGSTEN).onArt())
            addView(text(title, SERIF_HERO, serif = true).onArt().apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(text(why, SMALL, color = TEXT_2).onArt(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            addView(actions, wrap().apply { topMargin = dp(16) })
        }
        stillPanel.addView(content, FrameLayout.LayoutParams(dp(500), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(68)
        })
        play.requestFocus()
    }

    /** Back on "Still watching?": at the end the player closes; mid-episode it stays paused with the controls. */
    private fun leaveStillWatching(resume: Boolean = true) {
        if (player.playbackState == Player.STATE_ENDED) return finish()
        stillPanel.visibility = View.GONE
        stillPanel.removeAllViews()
        view.keepScreenOn = true
        if (resume) player.play()
        showControls(playPause)
    }

    /**
     * Switches the TV to a refresh rate the film divides into (24 Hz for 24 fps, 50 Hz for 25), as Just Player does, so
     * pans don't judder. Same resolution only; the window gives the mode back when the player closes.
     */
    private fun matchFrameRate(fps: Float) {
        if (fps <= 0f || !Settings.matchFrameRate(this)) return
        val display = window.decorView.display ?: return
        val now = display.mode
        fun fits(m: Display.Mode) = (m.refreshRate / fps).let { r -> r.roundToInt() >= 1 && abs(r - r.roundToInt()) < 0.0005f }
        if (fits(now)) return
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && fits(it) }
            .minByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun commitPauseCheckpoint() {
        saveCheckpoint((if (started) record()?.also(::keepLeftOff) else null) ?: item ?: return)
    }

    // Home, sleep, exit, the minute checkpoint and external players all save the same way.
    private fun saveCheckpoint(recorded: JSONObject) {
        val nextId = nextVideo(onlyAired = false)?.id ?: intent.getStringExtra("nextVideoId")
        val duration = recorded.state.optLong("duration")
        val offset = recorded.state.optLong("timeOffset")
        val chapter = filmCredits
        val credits = if (episodic) inUpNextWindow(duration, offset, creditsAt)
            else validFilmChapter(duration, chapter) && offset >= chapter
        commitStopCheckpoint(
            record = { recorded },
            nextVideoId = nextId,
            creditsExit = credits && Library.savedVideoId(recorded) == videoId,
            push = ::push,
        )
    }

    /** Where this episode was left off, for More Episodes' bar ([Library.leftOff]); before [Library.stopped] moves the show on. */
    private fun keepLeftOff(recorded: JSONObject) {
        val profile = Profiles.active(this) ?: return
        Library.keepLeftOff(Library.leftOff(this, profile.id), recorded, videoId)
    }

    private fun push(snapshot: JSONObject) {
        if (isTrailer || !watched || player.isCurrentMediaItemLive || isLiveType(type)) return
        val key = authKey ?: return
        ProgressSaves.keep(key, snapshot, provisionalProgress)
        background({ syncWatchProgress(key) }) { result ->
            result.getOrNull()?.let {
                android.widget.Toast.makeText(this, R.string.progress_saved_on_tv,
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showExitConfirm() {
        val panel = FrameLayout(this).apply { alpha = 0f; isClickable = true; tag = player.playWhenReady }
        exitPanel = panel // pause must not open the ordinary playback controls
        upNextPanel.visibility = View.GONE // a Next Episode not yet seen (Back went on to here): it comes back after a No
        exitTraceTicks = 0
        val hdr = videoIsHdr()
        traceExit("open beforePause hdr=$hdr")
        player.pause()
        pausedShade.visibility = View.GONE
        val surface = view.videoSurfaceView as? SurfaceView
        val frame = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        panel.addView(frame, FrameLayout.LayoutParams(surface?.width ?: -1, surface?.height ?: -1, Gravity.CENTER))
        val scrim = View(this).apply { setBackgroundColor(0xBF000000.toInt()) }
        panel.addView(scrim)
        fun choice(label: Int) = chip(label, tall = true).apply {
            tag = label
            minWidth = dp(110)
            typeface = heavyFace
            setOnFocusChangeListener { v, focused ->
                v.background = if (focused) HomeStyle.pill(Color.WHITE) else glass(BUTTON_H / 2)
                setTextColor(if (focused) Color.BLACK else TEXT_2)
                v.grow(focused, CHIP_GROW).start()
            }
            setOnClickListener {
                if (panel.isEnabled && !isFinishing) exitKeyAction(KeyEvent.KEYCODE_ENTER, true, label)?.let(::actOnExit)
            }
        }
        val yes = choice(R.string.player_yes)
        val no = choice(R.string.report_no)
        val row = LinearLayout(this).apply {
            addView(no, wrap()) // No first and focused: an accidental Enter keeps watching
            addView(yes, wrap().apply { leftMargin = dp(10) })
        }
        val hint = getString(R.string.player_exit_hint).split("%1\$s", limit = 2).let {
            if (TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL) it.reversed() else it
        }
        val content = column(Gravity.CENTER, text(R.string.player_exit_confirm, 28f, bold = true),
            row.marginTop(18), keyHint(getString(R.string.key_back), hint.last().trim(), hint.first().trim()).marginTop(12))
        panel.addView(content, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        screen.addView(panel)
        no.requestFocus()

        // Keep Back responsive during capture. A busy decoder or worker must not leave the choices invisible.
        var revealed = false
        fun reveal(bitmap: Bitmap?) {
            if (exitPanel !== panel || !panel.isEnabled || isFinishing || revealed) {
                bitmap?.recycle()
                return
            }
            revealed = true
            traceExit("reveal blurred=${bitmap != null}")
            if (bitmap != null) {
                panel.setBackgroundColor(Color.BLACK) // preserve the bars around the original surface
                frame.setImageBitmap(bitmap)
                scrim.setBackgroundColor(0x660E0C0A)
            }
            if (animationsOn()) panel.enter(EXIT_FADE_MS).alpha(1f).start() else panel.alpha = 1f
        }
        // HDR video can't be copied: the prompt stays over the dimmed paused frame.
        if (hdr || Build.VERSION.SDK_INT < 24 || surface == null || surface.width < 8 || surface.height < 8) return reveal(null)
        traceExit("pixelCopy request")
        val fallback = Runnable { reveal(null) }
        main.postDelayed(fallback, 250)
        copyExitFrame(surface, surface.width / 8, surface.height / 8, main) { bitmap ->
            traceExit("pixelCopy done bitmap=${bitmap != null}")
            main.removeCallbacks(fallback)
            reveal(bitmap)
        }
    }

    private fun removeExitPanel() {
        val panel = exitPanel ?: return
        exitPanel = null
        panel.animate().cancel()
        screen.removeView(panel)
        traceExit("panelRemoved")
        val frame = panel.getChildAt(0) as ImageView
        val bitmap = (frame.drawable as? BitmapDrawable)?.bitmap
        frame.setImageDrawable(null)
        bitmap?.recycle()
    }

    private fun actOnExit(action: ExitAction) {
        when (action) {
            ExitAction.OPEN -> showExitConfirm()
            ExitAction.LEAVE -> finish() // onPause saves progress through the normal checkpoint
            ExitAction.RESUME -> {
                val panel = exitPanel ?: return
                panel.isEnabled = false
                exitTraceTicks = 2
                traceExit("dismiss beforeRestore")
                if (playBeforeExit == true) player.play() else if (started) pausedShade.visibility = View.VISIBLE
                traceExit("dismiss afterRestore")
                if (animationsOn() && panel.alpha > 0f) panel.exit(120).alpha(0f).withEndAction(::removeExitPanel).start()
                else removeExitPanel()
            }
        }
    }

    // An add-on type may still turn out to be episodic when its videos arrive.
    private val filmCredits get() = if (type == "movie" || meta != null) filmChapter else 0L

    private fun backAtCredits(): Boolean {
        val episode = episodic
        return atCredits(episode, player.duration, player.currentPosition, if (episode) creditsAt else filmCredits)
    }

    private fun leaveAtCredits() {
        traceBack("credits")
        val picked = sourcesPageUnder(callingActivity?.className)
        if (picked) setResult(StreamsActivity.RESULT_CREDITS)
        // Open the missing title page while the player still covers Home. Other entries keep their own Details and episode list.
        if ((type == "movie" || picked) && intent.getBooleanExtra("fromHome", false)) {
            // Close Sources under the player so it can't flash when backing out of Details.
            if (picked) StreamsActivity.closeUnderPlayer()
            startActivity(homeDetailsIntent(type, metaId, intent.getStringExtra("name"), intent.getStringExtra("poster"),
                intent.getStringExtra("background"), videoId, intent.getStringExtra("logo")))
        }
        actOnExit(ExitAction.LEAVE)
    }

    private fun roomKey(room: RoomPlayback, event: KeyEvent): Boolean {
        val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !event.isCanceled
        if (first && scrubTo >= 0 && (event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
            room.controls?.mode == "paused" && (event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                event.keyCode == KeyEvent.KEYCODE_HEADSETHOOK))) {
            main.removeCallbacks(seekTask)
            seekTask.run()
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> if (first) room.toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) room.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) room.pause()
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,
            KeyEvent.KEYCODE_MEDIA_STEP_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> if (first) room.allowSeek()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (shown && !bar.hasFocus() && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                        event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) return false
                if (room.controls?.canSeek == true) return false
                if (first) room.allowSeek()
                if (first && !shown && ::playPause.isInitialized &&
                    (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) showControls(playPause)
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (scrubTo < 0 || !bar.hasFocus()) return false
                if (first) {
                    main.removeCallbacks(seekTask)
                    seekTask.run()
                    setChapterSnapMode(false)
                    wakeKey = event.keyCode
                }
            }
            else -> return false
        }
        return true
    }

    /** The player's play intent changed (the remote, a room, a stall): the Play/Pause button, the shade and the controls follow. */
    private fun playIntent(playWhenReady: Boolean, reason: Int) {
        if (roomExit != null && roomPlayback?.controls == null) return
        traceExit("playIntent $playWhenReady reason=$reason")
        bufferNeed = START_BUFFER_MS // a play or pause clears ExoPlayer's rebuffer, with no new state to decide again
        // Leaving (Next Episode, Lower Quality, Back): onPause's pause must not flip the button to Play, or put up the shade
        // and controls, on the last frame while the next screen comes in.
        if (isFinishing) return
        showPlayIntent(playWhenReady)
        // A room holding for a buffering friend paused it, not the viewer: the wait alert says so over the whole picture, and the
        // host's Continue Without keeps the remote (no shade, no controls).
        val wait = !playWhenReady && roomWaits()
        waitPause = wait
        // The host's move landing on a guest's TV that shows nothing, or the timeline alone already: the timeline alone, no shade
        // (nobody paused).
        val move = !playWhenReady && !wait && (!shown || barOnly) && roomMove()
        // Before the picture the wait (LoadingType) stays alone: no shade, controls or scrub bar over it.
        pausedShade.visibility = if (playWhenReady || !started || exitPanel != null || wait || move) View.GONE else View.VISIBLE
        (skip.getChildAt(0) as? DrainButton)?.running = playWhenReady
        if (playWhenReady) { if (shown) showControls(null); armPanelIdle() } // a menu opened while paused goes 5 s after play
        // A pause brings the controls over the tray opened alone as well (it goes as they take the remote), never leaving the
        // film paused with nothing on screen once the tray's 4 s are up.
        else if (started && !wait && !panelUp(tray = room?.trayUp == true) && upNextPanel.visibility != View.VISIBLE &&
            stallPanel.visibility != View.VISIBLE && stillPanel.visibility != View.VISIBLE) {
            if (move) { barOnly = true; showControls(null) } else showControls(playPause)
        }
    }

    /** A guest's TV paused by the host's seek or skip landing (the room plays on; nobody paused it): owner 2026-12-19, the
     *  timeline only, with no buttons and no focus. The guest's own key brings the full controls. */
    private fun roomMove(): Boolean {
        if (room?.guest != true) return false
        val session = roomExit?.session
        if (session != null) return session.lobby?.mode != "paused" && session.snapshot?.state?.optString("cause").let { it == "seek" || it == "skip" }
        return RoomPlayUi.state?.let { it.pausedBy == null && it.notice?.kind == NoticeKind.MOVED } == true
    }

    /** The room is holding for a buffering viewer. A real room pauses the decoder as the hold arrives, before the layer hears of
     *  it, so its own state says so first; the TV that ran dry pauses as it asks for the wait, before there is one. The
     *  look-only demo publishes the wait before it pauses. */
    private fun roomWaits(): Boolean {
        val session = roomExit?.session
        if (session != null) return session.playback?.stalled == true ||
            session.lobby?.mode == "hold" && session.snapshot?.state?.optString("cause") == "buffer"
        return RoomPlayUi.state?.hold?.paused == false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && (menuOpen || infoOpen)) armPanelIdle() // a key keeps an open menu up a while longer
        // The timeline alone after the host's move: the guest's own key is what it is with nothing up (the full controls when it
        // brings them, over the fading timeline); Back only takes the timeline away, as it takes the controls.
        // A held key's repeats keep it up a while longer, as any key keeps the controls; Back with a room question up goes on to it.
        if (barOnly && event.repeatCount > 0) { if (event.action == KeyEvent.ACTION_DOWN) showControls(null); return true }
        if (barOnly && event.action == KeyEvent.ACTION_DOWN) {
            hideControls(force = true)
            if (event.keyCode == KeyEvent.KEYCODE_BACK && roomExit?.state?.layer.let { it == null || it == RoomExit.Layer.BASE }) {
                exitKeyDown = KeyEvent.KEYCODE_UNKNOWN; return true // its release: nothing
            }
        }
        roomExit?.let { room ->
            val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !event.isCanceled
            if (event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
                if (first) {
                    if (::player.isInitialized) player.pause()
                    room.exit()
                    (RoomPlayUi.actions as? RoomPlayerBridge)?.takeIf { it.screen === this }?.detach()
                }
                return true
            }
            if (isFinishing || paused || stopped) return true
            this.room?.key(event, shown)?.let { return it || super.dispatchKeyEvent(event) }
            // A link lost under a paused film is not on screen yet (the bridge holds it back): until it is, the keys are what
            // they are with the room in reach. Back stays that for as long as the link is out, said or not, and on Couldn't
            // Reconnect (the controls, then Leave Room?): never out of the room at once, and never swallowed.
            val overlay = room.state.layer != RoomExit.Layer.BASE && roomBridge?.holding != true
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (first) when {
                    overlay && !room.state.linkOut -> room.back()
                    menuOpen -> backInMenu()
                    infoOpen -> hideInfo()
                    scrubTo >= 0 -> {
                        main.removeCallbacks(seekTask)
                        scrubTo = -1
                        updateProgress()
                    }
                    chapterSnapMode -> setChapterSnapMode(false)
                    ::skip.isInitialized && skip.visibility == View.VISIBLE && (!shown || skip.hasFocus()) ->
                        closeSkip(passOn = true)
                    shown -> hideControls(force = true)
                    else -> this.room?.askLeave() ?: room.back()
                }
                return true
            }
            val playback = roomPlayback
            if (overlay && playback?.controls != null) when (event.keyCode) {
                KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> return roomKey(playback, event)
            }
            if (overlay || playback?.controls == null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        if (first) roomBridge?.speak() // Play, which the room cannot take: a lost link not yet said is said now
                        return true
                    }
                    // A seek it cannot take either moves nothing, and does not say the lost link before its four seconds.
                    in KeyEvent.KEYCODE_MEDIA_STOP..KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                    in KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD..KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> return true
                    // OK where it is Play (no controls up, or on Play or the bar), with the lost link not yet said: the same.
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                        if (roomBridge?.holding == true && (!shown || playPause.hasFocus() || bar.hasFocus())) {
                            if (first) roomBridge?.speak()
                            return true
                        }
                }
                return super.dispatchKeyEvent(event)
            }
            if (roomKey(playback, event)) return true
        }
        if (exitPanel != null || exitTraceTicks > 0 || event.keyCode == KeyEvent.KEYCODE_BACK) {
            traceExit("key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} repeat=${event.repeatCount} " +
                "armed=$exitKeyDown canceled=${event.isCanceled}")
        }
        val firstDown = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        // A dedicated Stop press ends solo playback without opening Back's confirmation.
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP && !isTrailer && roomExit == null) {
            // A departed room can still be showing the Continue Alone notice.
            room?.key(event, shown)?.let { return it || super.dispatchKeyEvent(event) }
            if (firstDown && !event.isCanceled && !isFinishing && !isDestroyed) {
                if (::player.isInitialized) player.pause()
                resolvingStreams?.cancel()
                resolvingStreams = null
                finish()
            }
            return true
        }
        if (firstDown && event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP && highTrailer) {
            player.pause()
            resolvingStreams?.cancel()
            resolvingStreams = null
            finish()
            return true
        }
        if (firstDown) exitKeyDown = KeyEvent.KEYCODE_UNKNOWN
        fun back(path: String) { if (firstDown && event.keyCode == KeyEvent.KEYCODE_BACK) traceBack(path) }
        // Someone is awake: the count of episodes with no key pressed starts again (also for another source of this one).
        if (event.action == KeyEvent.ACTION_DOWN && quiet != 0) { quiet = 0; intent.removeExtra("quiet") }
        if (stillPanel.visibility == View.VISIBLE) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                back("stillWatching")
                if (event.action == KeyEvent.ACTION_UP) leaveStillWatching(resume = false)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        // Watch Together: a room panel or the wait's Continue Without takes the keys; a guest's seek keys only say why nothing moves.
        if (roomExit == null) room?.key(event, shown)?.let { return it || super.dispatchKeyEvent(event) }
        // ChadFlix (owner 2026-12-12): Back at the credits leaves at once, with no prompt, ahead of Next Episode and controls.
        // Use the checkpoint's position and recheck on an armed release in case a credits mark arrived late.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && started && !panelUp() && !chapterSnapMode && !isTrailer && room?.inRoom != true) {
            if (isFinishing) return true
            if ((firstDown || event.action == KeyEvent.ACTION_UP && exitKeyDown == event.keyCode) &&
                !isLive() && backAtCredits()) {
                exitKeyDown = KeyEvent.KEYCODE_UNKNOWN
                if (!event.isCanceled) leaveAtCredits()
                return true
            }
        }
        // Next Episode can still be visible just after a seek out of the credits. Back then hides it as before.
        // Play/Pause holds the fill, seek keys hide the button once seen, and OK plays next.
        if (upNextPanel.visibility == View.VISIBLE) when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> if (firstDown && upNextSeen()) {
                traceBack("hideNextEpisode")
                wakeKey = KeyEvent.KEYCODE_BACK
                dismissUpNext()
                if (!player.playWhenReady) showControls(playPause) // paused under it: the usual paused screen, controls up
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {} // below
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (event.action != KeyEvent.ACTION_DOWN) return true
                when (upNextAfterSeek(upNextSeen())) {
                    UpNextAfterSeek.DISMISSED -> dismissUpNext()
                    UpNextAfterSeek.COMES_AGAIN -> upNextPanel.visibility = View.GONE // not dismissed: the next check brings it
                }
            }
            else -> return super.dispatchKeyEvent(event)
        }
        if (stallPanel.visibility == View.VISIBLE) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                back("lowerQualityOffer")
                if (event.action == KeyEvent.ACTION_UP) dismissStall()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        // In a room Back over the picture asks Leave Room? (the room's own card) instead of the exit prompt.
        if (room?.inRoom == true && event.keyCode == KeyEvent.KEYCODE_BACK && started && !shown && wakeKey != event.keyCode &&
                skip.visibility != View.VISIBLE) {
            back("leaveRoom")
            if (firstDown) exitKeyDown = event.keyCode
            if (!down && exitKeyDown == event.keyCode) {
                exitKeyDown = KeyEvent.KEYCODE_UNKNOWN
                if (!event.isCanceled) room?.askLeave()
            }
            return true
        }
        val panel = exitPanel
        if (panel != null || (event.keyCode == KeyEvent.KEYCODE_BACK && started && !shown && wakeKey != event.keyCode &&
                skip.visibility != View.VISIBLE && // Back hides Skip Intro first (below); the next Back offers the exit
                shouldConfirmExit(Settings.confirmBeforeExit(this), isTrailer, isLive()))) {
            val action = exitKeyAction(event.keyCode, panel != null, panel?.findFocus()?.tag as? Int)
            if (action != null) {
                back(if (panel != null) "exitPromptClose" else "exitPrompt")
                if (firstDown) exitKeyDown = event.keyCode
                if (event.action == KeyEvent.ACTION_UP && exitKeyDown == event.keyCode) {
                    exitKeyDown = KeyEvent.KEYCODE_UNKNOWN
                    traceExit("keyUp decision=$action finishing=$isFinishing")
                    if (!event.isCanceled && panel?.isEnabled != false && !isFinishing) actOnExit(action)
                }
                return true
            }
            if (panel != null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && panel.isEnabled) {
                        val label = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) R.string.report_no else R.string.player_yes
                        panel.findViewWithTag<View>(label).requestFocus()
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_TAB,
                    KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return true
                    else -> return super.dispatchKeyEvent(event)
                }
                return true
            }
        }
        if (!started) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                back("beforePicture")
                if (down) {
                    resolvingStreams?.cancel()
                    resolvingStreams = null
                    finish()
                }
                return true
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (down) { if (player.playWhenReady) player.pause() else player.play() }; return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) player.play(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) player.pause(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) { showControls(bar); scrub(SKIP) }; return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) { showControls(bar); scrub(-SKIP) }; return true }
        }
        // The OK that woke the controls: its repeats and release would otherwise press the button it focused.
        // Skip intro: OK jumps past it while the pill shows over the picture (the controls down).
        if (skip.visibility == View.VISIBLE && !shown && down && event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) {
            closeSkip(passOn = false, jump = true)
            wakeKey = event.keyCode
            return true
        }
        // Back passes Skip Intro on for the rest of this intro: over the picture, or while it has focus with the controls up.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && skip.visibility == View.VISIBLE && (!shown || skip.hasFocus())) {
            back("skipIntro")
            if (!down) closeSkip(passOn = true)
            return true
        }
        if (wakeKey != 0 && event.keyCode == wakeKey) {
            back("wakeKeyHeld")
            if (!down) wakeKey = 0
            return true
        }
        // Back with the controls up closes them before offering to exit.
        if (shown && event.keyCode == KeyEvent.KEYCODE_BACK) {
            back(if (menuOpen) "closeMenu" else if (chapterSnapMode) "chapterSnap" else "hideControls")
            if (menuOpen) { // ChadFlix: one press closes the menu (an expanded More folds first); the next hides the controls
                if (!down) backInMenu()
                return true
            }
            if (chapterSnapMode) {
                if (!down) { if (room?.inRoom == true) dropScrub() else setChapterSnapMode(false) } // in a room the chapter seek goes too
                return true
            }
            if (!down) hideControls(force = true)
            return true
        }
        if (!shown && down) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // In a room: the host's timeline, one step on (a guest's Left and Right are the room layer's: the timeline alone).
                showControls(if (bar.isFocusable) bar else playPause)
                if (room?.inRoom == true) scrub(if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -SKIP else SKIP)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                wakeKey = event.keyCode
                if (roomExit != null) roomPlayback?.toggle()
                else if (player.playWhenReady) player.pause() else player.play()
                showControls(playPause)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                // In a room Up opens the React tray alone, on the reaction sent last.
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && room?.inRoom == true && room?.openTray(alone = true) == true) return true
                showControls(); return true
            }
        }
        if (shown) showControls(null) // any key keeps them up a while longer
        back("system")
        return super.dispatchKeyEvent(event)
    }

    /** Whether the viewer can see Next Episode now (see [keyHidesUpNext]). */
    private fun upNextSeen(): Boolean {
        val button = upNextPanel.getChildAt(0) ?: return false
        return keyHidesUpNext(upNextPanel.visibility == View.VISIBLE, button.isLaidOut, button.isShown, button.alpha)
    }

    /** The Back path and Next Episode's state. A late credits mark can change the path on release. */
    private fun traceBack(path: String) {
        val button = upNextPanel.getChildAt(0)
        traceExit("back path=$path upNextShown=${upNextPanel.visibility == View.VISIBLE} upNextSeen=${upNextSeen()} " +
            "upNextAlpha=${button?.alpha} upNextDismissed=$upNextDismissed controls=$shown")
    }

    // ---------- skip intro ----------
    // IntroDB (api.introdb.app, community timings by IMDb id, season and episode; no key, nothing personal sent) says where
    // an episode's intro, recap and credits are. ChadFlix (owner): inside an intro or recap a "Skip intro" pill shows until
    // it ends, OK jumps to its end and Back passes it on. The credits start, when known, is a marker on the timeline.
    // ponytail: shows with IMDb ids only (anime episode ids under an IMDb show count); anime with no IMDb id
    // (AniSkip by MAL id) and films' credits aren't asked for.
    private lateinit var skip: FrameLayout
    private var segments = emptyList<IntroSegment>()
    private var introDbSegments = emptyList<IntroSegment>()
    private var outroAt = 0L
    // Where the credits start (a chapter named for them, else IntroDB's outro), 0 when not known: Next Episode opens there.
    private var creditsAt = 0L
    private var filmChapter = 0L // Films accept longer credits. Match chapter names off the key path.
    // Where the Next Episode button up now opened: it holds there (no out and back, no fill jump) if the credits time changes.
    private var upNextAt = 0L
    private val skipped = mutableSetOf<IntroSegment>() // passed on with Back: not offered again until a seek lands before its intro, at 0:00, or in it from outside
    private val skipTask = Runnable { checkSegments() }

    private var introDbAsked = false
    private var introDbRetried = false // a failed IntroDB request is asked once more, later in the same playback
    private val introDbRetry = Runnable { fetchSegments() }

    private fun fetchSegments() {
        if (!episodic || introDbAsked) return
        // A Kitsu or MAL episode id needs the show's videos for its season and number, so it waits for the meta.
        val (imdbId, season, episode) = introDbEpisode(metaId, videoId, meta?.videos) ?: return
        introDbAsked = true
        background({
            val json = JSONObject(Http.get("https://api.introdb.app/segments?imdb_id=$imdbId&season=$season&episode=$episode"))
            fun part(name: String) = json.optJSONObject(name)?.let { seg ->
                val startSec = seg.optDouble("start_sec", -1.0)
                val endSec = seg.optDouble("end_sec", -1.0)
                val confidence = seg.optDouble("confidence", 1.0)
                // Filter out low confidence segments (must be >= 0.8)
                if (confidence < 0.8 || startSec < 0 || endSec <= startSec) null
                else (startSec * 1000).toLong() to (endSec * 1000).toLong()
            }
            Triple(part("intro"), part("recap"), part("outro"))
        }) { r ->
            val (intro, recap, outro) = r.getOrNull() ?: run {
                if (!introDbRetried && !destroyed) { introDbRetried = true; introDbAsked = false; main.postDelayed(introDbRetry, 30_000) }
                return@background
            }
            introDbSegments = listOfNotNull(
                recap?.let { IntroSegment("Skip recap", it.first, it.second) },
                intro?.let { IntroSegment("Skip intro", it.first, it.second) }
            )
            outroAt = outro?.first ?: 0L
            reconcileSegments()
        }
    }

    private fun reconcileSegments() {
        segments = TimelineMarkers.skipSegments(mkvChapters, introDbSegments)
        updateMarkers()
    }

    private fun updateMarkers() {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        creditsAt = creditsStart(mkvChapters, outroAt, duration)
        filmChapter = if (episodic) 0L else MkvChapters.findCreditsStart(mkvChapters)
        markers = TimelineMarkers.merge(mkvChapters, segments, creditsAt, duration) // the Credits mark is where Next Episode opens
        bar.setMarkers(markers)
        if (shown) updateProgress()
    }

    private fun checkSegments() {
        main.removeCallbacks(skipTask)
        if (!started || player.isCurrentMediaItemLive) {
            if (skip.visibility == View.VISIBLE) closeSkip(passOn = false, instant = true) // never over a restarting source's loading screen
            return run { main.postDelayed(skipTask, 500) }
        }
        val position = player.currentPosition
        // A scrub out of the intro hides it at once; a scrub into one shows it only once the seek lands there.
        val now = TimelineMarkers.skippable(segments, position, skipped)
            ?.takeIf { scrubTo < 0 || TimelineMarkers.skippable(segments, scrubTo, skipped) === it }
        // An open menu, the Info pop-up, the exit panel or the chapter picker hides it for as long as it is up, the
        // controls while they fade out, and the loading screen while it shows. Not the React tray: it moves beside it.
        if (roomExit != null && roomPlayback?.controls?.canSeek != true || room?.guest == true || now == null ||
            upNextPanel.visibility == View.VISIBLE || panelUp(tray = false) || (!shown && controls.visibility == View.VISIBLE) ||
            loading.visibility == View.VISIBLE || chapterSnapMode) {
            if (skip.visibility == View.VISIBLE) closeSkip(passOn = false)
        } else if (skip.tag !== now || skip.visibility != View.VISIBLE) {
            val wasShown = skip.visibility == View.VISIBLE
            skip.tag = now
            val hadFocus = skip.hasFocus() // rebuilt for new timings: it keeps the focus, held by the bar meanwhile
            if (hadFocus) bar.requestFocus()
            // The label names the kind ("Skip recap"); the words come from the viewer's language.
            // ChadFlix: the button's cream fills it as the intro plays, full as it ends; redrawn every frame, not while paused.
            skip.removeAllViews()
            skip.addView(DrainButton(this, getString(if (now.label.contains("recap", ignoreCase = true)) R.string.skip_recap else R.string.skip_intro),
                null, heavyFace, mediumFace) {
                (player.currentPosition - now.startMs) / (now.endMs - now.startMs).toFloat()
            }.apply {
                running = player.playWhenReady
                focusRing = true
                setOnClickListener { closeSkip(passOn = false, jump = true) }
                setOnKeyListener { _, code, event ->
                    // Up from the bar lands here; Down goes back to it, Left and Right stay. Beside the React tray, Right goes
                    // back to its first reaction.
                    if (code == KeyEvent.KEYCODE_DPAD_RIGHT && room?.trayAt(trayBox) == true) return@setOnKeyListener event.action != KeyEvent.ACTION_DOWN || room?.focusTray() == true
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN) bar.requestFocus()
                    code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP ||
                        code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                }
            })
            skip.visibility = View.VISIBLE
            placeSkip()
            if (skip.width == 0 && room?.open == true) skip.post { placeSkip() } // beside the tray once it has its size
            if (!wasShown) riseIn(skip.getChildAt(0))
            if (hadFocus) skip.getChildAt(0)?.requestFocus()
            if (shown) updateProgress() // the chapter label makes way at once
        }
        val duration = player.duration
        val up = upNextPanel.visibility == View.VISIBLE
        if (roomExit == null && (if (up) plausibleEpisode(duration) && position in upNextAt..duration else inUpNextWindow(duration, position, creditsAt))) {
            // Not over an open menu or Info: it comes up on the tick after they close.
            if (!upNextDismissed && !up && !panelUp()) showUpNext() else stampNextEnds()
        } else sinkOut(upNextPanel)
        main.postDelayed(skipTask, 500)
    }

    /** Skip Intro over the picture, or above the bar's right end while the controls are up (where Up from the bar
     *  reaches it, clear of Next Episode's place); it takes focus only then: with the controls down OK goes to it directly.
     *  Beside the open React tray (owner 2026-12-17): 16 px left of it and centred on it, where Left from the first reaction
     *  reaches it. [slide]: there over [SKIP_SLIDE_MS] from wherever it is (at once with animations off); nothing if already. */
    private fun placeSkip(slide: Boolean = false) {
        room?.cornerMoved() // at Bottom Right the chat rises over it
        val beside = skip.visibility == View.VISIBLE && skip.width > 0 && room?.trayAt(trayBox) == true
        val toX = if (beside) (trayBox.left - dp(8) - skip.right).toFloat() else 0f
        val toY = if (beside) (trayBox.centerY() - (skip.top + skip.bottom) / 2).toFloat()
            else if (shown) -dp(if (room?.inRoom == true) ROOM_SKIP_RAISE else SKIP_RAISE).toFloat() else 0f
        skip.getChildAt(0)?.isFocusable = shown || beside
        if (if (skipSlide.isRunning) toX == skipToX && toY == skipToY else skip.translationX == toX && skip.translationY == toY) return
        skipSlide.cancel()
        skipToX = toX; skipToY = toY
        if (!slide || !animationsOn() || skip.visibility != View.VISIBLE) { skip.translationX = toX; skip.translationY = toY; return }
        skipFromX = skip.translationX; skipFromY = skip.translationY
        skipSlide.setCurrentFraction(0f) // from its start, wherever the last one was
        skipSlide.start()
    }

    private val trayBox = android.graphics.Rect()
    private var skipFromX = 0f
    private var skipFromY = 0f
    private var skipToX = 0f
    private var skipToY = 0f
    private val skipSlide by lazy {
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SKIP_SLIDE_MS
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener { a ->
                val f = a.animatedFraction
                skip.translationX = skipFromX + (skipToX - skipFromX) * f
                skip.translationY = skipFromY + (skipToY - skipFromY) * f
            }
        }
    }

    /** Hides Skip Intro: [jump] past the intro (OK), or [passOn] it for the rest of this intro (Back). It fades out, or
     *  goes at once when [instant]: under an opening menu, the Info pop-up or the loading screen, which the fade would sit over. */
    private fun closeSkip(passOn: Boolean, jump: Boolean = false, instant: Boolean = false) {
        val segment = skip.tag as? IntroSegment
        if (skip.hasFocus() && room?.focusTray() != true) bar.requestFocus() // first: else focus lands on another control for a moment
        if (jump) segment?.takeIf { canSeek() }?.let {
            scrubTo = -1 // a pending scrub would drag it back into the intro
            main.removeCallbacks(seekTask)
            if (roomExit != null) roomPlayback?.seek(it.endMs, skip = true) else player.seekTo(it.endMs)
        }
        if (passOn) segment?.let { skipped += it }
        if (instant) skip.visibility = View.GONE
        else sinkOut(skip) // gone at once for keys and checks; the pill fades out
        room?.cornerMoved()
        if (shown) updateProgress() // the chapter label back at once
    }

    // ---------- player controls ----------
    private lateinit var controls: FrameLayout
    private lateinit var bar: SeekBar
    private lateinit var chapterPill: TextView
    private lateinit var elapsed: TextView
    private lateinit var length: TextView
    private lateinit var playPause: TextView
    private lateinit var audioButton: TextView
    private var nextCell: View? = null // Next Episode (alone; not built in a room)
    private lateinit var infoButton: TextView
    // Watch Together: what the room draws over the movie, built only when the player opens in a room. The bar is the same alone or
    // in a room (owner 2026-12-18): a row of pills under a thin timeline ([buildDock]).
    private var room: RoomPlayLayer? = null
    private var roomButtons = emptyList<RoomPill>() // React, Chat, People
    private var dockPills = emptyList<RoomPill>() // the row, left to right
    private var streamPill: View? = null // Change Source, back once the room is gone
    private var hostChip: LinearLayout? = null // a guest's: who hosts, between the two groups
    private var timeRow: View? = null
    private var dockRow: View? = null // the row of pills under the timeline
    private var barOnly = false // a guest's TV over the host's move: the controls up with the timeline only ([roomMove])
    private var movedSerial = 0L // the last host move's notice ([roomChanged])
    private var roomShape = "" // what roomChanged last laid out
    private var waitPause = false // the pause on screen is a room's wait: playIntent left the shade and the controls out
    private val dimmed = mutableListOf<View>() // the other buttons, dimmed while the menu is open
    private lateinit var endsAt: TextView
    private lateinit var playerLogo: ImageView // the Info pop-up's logo, or its name when there is none
    private lateinit var topName: TextView
    private var videoTitle = "" // the loading screen's: the episode's title, else the film's or show's name
    private var videoOver = "" // the loading screen's line over an episode's title ([loadingOver])

    /** "Severance  ·  S2 E6" over the episode's title on the loading screen (owner A-021); just "S3 E1" over an episode
     *  with no title of its own (the title is then the show's name); none for a film. */
    private fun loadingOver(show: String, code: String?) = when {
        code.isNullOrBlank() || show.isBlank() -> ""
        videoTitle == show -> code
        else -> "$show$DOT$code"
    }
    private var shown = false
    private var wakeKey = 0
    private var scrubTo = -1L
    private var scrubKeyAt = 0L // when the held Right or Left last moved it
    private var chapterSnapMode = false
    private var markers = emptyList<Marker>()
    private var mkvChapters = emptyList<MkvChapter>()
    private var shownBadges = emptyList<PlayerBadge>()
    private val hideTask = Runnable { hideControls(force = barOnly) } // the timeline alone goes in a paused room too
    // In a room (exp11 TV check): an open menu or Info goes with the controls after [HIDE] with no key, as the bar alone does, so
    // one opened by passing over its button never sits over the room's film. The player alone keeps them up, as .26 does.
    private val panelIdle = Runnable { if (room?.inRoom == true && (menuOpen || infoOpen) && player.playWhenReady) hideControls(force = true) }
    private fun armPanelIdle() {
        main.removeCallbacks(panelIdle)
        if (room?.inRoom == true && (menuOpen || infoOpen)) main.postDelayed(panelIdle, HIDE)
    }
    private val progressTask = Runnable { updateProgress() }
    private val seekTask = Runnable {
        if (scrubTo >= 0) {
            if (roomExit != null) roomPlayback?.seek(scrubTo) else if (room?.guest != true) player.seekTo(scrubTo)
            scrubTo = -1
        }
    }

    private fun pillBackground(snapMode: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        if (snapMode) {
            setColor(0xE60E0C0A.toInt())
            setStroke(dp(1), Screen.TUNGSTEN_RIM)
        } else {
            setColor(0xCC0E0C0A.toInt())
        }
    }

    private fun setChapterSnapMode(enabled: Boolean) {
        if (chapterSnapMode == enabled) return
        chapterSnapMode = enabled
        chapterPill.background = pillBackground(enabled)
        chapterPill.setTextColor(if (enabled) Screen.TUNGSTEN else HomeStyle.WHITE)
        bar.invalidate()
        if (shown) updateProgress()
        if (!paused && !stopped && !isTrailer) checkSegments() // Skip Intro steps aside for the chapter picker
    }

    private fun buildControls(): FrameLayout {
        val name = intent.getStringExtra("name").orEmpty()
        menuLayer = FrameLayout(this).apply { visibility = View.GONE; clipChildren = false }
        infoLayer = FrameLayout(this).apply { visibility = View.GONE; clipChildren = false }
        // The Info pop-up claims a cached logo at startup. A missing one waits until the pop-up first shows.
        playerLogo = ImageView(this).apply { adjustViewBounds = true; maxWidth = dp(225); maxHeight = dp(75); visibility = View.GONE }
        topName = text(name, SERIF_HERO, serif = true).onArt().apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        endsAt = text("", BODY, bold = true, color = 0xB3FFFFFF.toInt()).onArt().apply { maxLines = 1; includeFontPadding = false; visibility = View.GONE }
        videoTitle = intent.getStringExtra("episode")?.substringAfter("  ·  ", "")?.takeIf { it.isNotBlank() } ?: name
        videoOver = loadingOver(name, intent.getStringExtra("episode")?.substringBefore("  ·  ")?.takeIf { parseEpisodeLabel(it) != null })
        refreshBadges()

        chapterPill = text("", SMALL, color = HomeStyle.WHITE).onArt().apply {
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = pillBackground(false)
            visibility = View.INVISIBLE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        elapsed = text("", SMALL).onArt()
        length = text("", SMALL).onArt()
        bar = SeekBar(this).apply {
            id = View.generateViewId()
            isFocusable = true
            // The row's own fill shows the focus: no platform box over the track (the designer's fix 1).
            if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            contentDescription = getString(R.string.player_seek)
            setOnFocusChangeListener { _, focused ->
                if (!focused) setChapterSnapMode(false)
                invalidate()
            }
            setOnClickListener {
                if (chapterSnapMode) {
                    seekTask.run()
                    setChapterSnapMode(false)
                } else {
                    if (roomExit != null) roomPlayback?.toggle()
                    else if (player.playWhenReady) player.pause() else player.play()
                }
            }
            setOnKeyListener { _, code, event ->
                val current = if (scrubTo >= 0) scrubTo else player.currentPosition
                if (chapterSnapMode) {
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            val next = TimelineMarkers.findNext(markers, current)
                            if (next != null) {
                                scrubTo = next.timeMs
                                updateProgress()
                                main.removeCallbacks(seekTask)
                                main.postDelayed(seekTask, SEEK_SETTLE)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            val prev = TimelineMarkers.findPrev(markers, current)
                            if (prev != null) {
                                scrubTo = prev.timeMs
                                updateProgress()
                                main.removeCallbacks(seekTask)
                                main.postDelayed(seekTask, SEEK_SETTLE)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            setChapterSnapMode(false)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            seekTask.run()
                            setChapterSnapMode(false)
                            true
                        }
                        else -> false
                    }
                } else {
                    val by = when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> -1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            // Inside an intro Up goes to Skip Intro, above the bar, rather than to the chapters.
                            if (skip.visibility == View.VISIBLE) {
                                if (event.action == KeyEvent.ACTION_DOWN) skip.getChildAt(0)?.requestFocus()
                                return@setOnKeyListener true
                            }
                            if (event.action == KeyEvent.ACTION_DOWN && markers.size > 1) {
                                if (roomExit != null && roomPlayback?.allowSeek() != true) return@setOnKeyListener true
                                setChapterSnapMode(true)
                                return@setOnKeyListener true
                            }
                            // The dock: Up from the timeline opens the React tray.
                            if (room?.inRoom == true) { if (event.action == KeyEvent.ACTION_DOWN) room?.openTray(alone = false); return@setOnKeyListener true }
                            return@setOnKeyListener false
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (scrubTo >= 0) {
                                scrubTo = -1
                                if (!isTrailer) checkSegments() // Skip Intro back at once if playback is still in the intro
                                updateProgress()
                            }
                            return@setOnKeyListener false
                        }
                        else -> return@setOnKeyListener false
                    }
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        scrub(by * if (event.repeatCount == 0) SKIP
                            else holdScrubMs(event.eventTime - event.downTime, event.eventTime - scrubKeyAt))
                        scrubKeyAt = event.eventTime
                    }
                    true
                }
            }
        }

        // One bar for the player and a Watch Party (owner 2026-12-18): the room adds its pills and the host's chip to the same row.
        return buildDock(inRoom = !isTrailer && RoomPlayUi.state != null &&
            (RoomPlayUi.actions as? RoomPlayerBridge)?.let { it.screen === this } != false && demoRoomHere())
    }

    /** ChadFlix: "Ends at 2:40 PM" at the top left over its shade, once; it replaces the logo, the name and the clock up here. The
     *  player's own, and a Watch Party's the same (owner 2026-12-18). */
    private fun FrameLayout.topEndsAt() {
        addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x990E0C0A.toInt(), 0x000E0C0A))
        }, FrameLayout.LayoutParams(-1, dp(120), Gravity.TOP))
        addView(endsAt, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            marginStart = dp(PAD); topMargin = dp(31)
        })
    }

    /** Landing on Audio & Subtitles opens its menu and landing on Info shows the pop-up, after a short dwell. */
    private fun dwells() {
        audioButton.apply {
            val face = onFocusChangeListener
            setOnFocusChangeListener { v, has -> face?.onFocusChange(v, has); audioFocusChanged(has) }
        }
        infoButton.apply {
            val face = onFocusChangeListener
            setOnFocusChangeListener { v, has -> face?.onFocusChange(v, has); infoFocusChanged(has) }
        }
    }

    /** One of the dock's pills: its icon and words (none: round), glass over the picture, white with the remote on it. */
    private fun pill(words: Int, icon: Int, onClick: () -> Unit) =
        RoomPill(this, if (words == 0) "" else getString(words), DOCK_PILL_H, SMALL, 0, icon = icon, onVideo = true).apply {
            id = View.generateViewId()
            setPadding(dp(11), 0, dp(13), 0) // 22 and 26 px
            setOnClickListener { onClick() }
        }

    /**
     * The player's controls, alone or in a Watch Party (owner 2026-12-17, Option B "Tray"; the player's own since 2026-12-18): one
     * bottom shade; the timeline row (elapsed, a thin track, time left; "Ends at" at the top left); under it Pause (ringed at rest),
     * Audio & Subtitles and Info on the left, and on the right Next Episode (an episode with a next one) and Change Source, always
     * last. [inRoom]: React, Chat and People take the right instead, with the host's face for a guest in the middle, and Up from
     * the row goes to the timeline (the host) or the React tray. Change Source comes back if the room goes. A trailer has Pause alone.
     */
    private fun buildDock(inRoom: Boolean): FrameLayout {
        // Every word of the dock pure white (owner 2026-12-17), but the gold the design asks for: "Host".
        elapsed.apply { textSize = BODY; typeface = semiBoldFace; fontFeatureSettings = "tnum"; includeFontPadding = false; minWidth = dp(48); setTextColor(HomeStyle.WHITE) }
        length.apply { fontFeatureSettings = "tnum"; includeFontPadding = false; setTextColor(HomeStyle.WHITE); gravity = Gravity.END }
        playPause = pill(R.string.player_pause, R.drawable.ic_pause) {
            if (roomExit != null) roomPlayback?.toggle()
            else if (player.playWhenReady) player.pause() else player.play()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPaddingRelative(dp(11), 0, 0, 0); ring = true } // fixed width: Play does not move the row
        audioButton = pill(R.string.player_audio_subtitles, R.drawable.ic_subtitles) { enterMenu() }
        infoButton = pill(R.string.player_info, R.drawable.ic_info) {}.apply {
            text = ""; contentDescription = getString(R.string.player_info); setPadding(dp(9), 0, dp(9), 0)
        }
        dwells()
        // Next Episode only on an episode with a next video (none in a room: it plays one film); Change Source last, out of a room.
        // Each bar builds only its own: the room's three pills and host chip in a room, Next Episode alone.
        val next = if (inRoom) null else pill(R.string.player_next_episode, R.drawable.ic_next_episode) { playNext() }.apply { visibility = View.GONE }
        nextCell = next
        val stream = pill(R.string.player_change_stream, R.drawable.ic_sources) { changeStream() }.apply { visibility = if (inRoom || isTrailer) View.GONE else View.VISIBLE }
        streamPill = stream
        if (isTrailer) { audioButton.visibility = View.GONE; infoButton.visibility = View.GONE }
        if (inRoom) {
            lateinit var chat: RoomPill
            chat = pill(R.string.rp_chat, R.drawable.ic_room_chat) {
                val layer = room ?: return@pill
                val at = IntArray(2).also(chat::getLocationInWindow)[0] - IntArray(2).also(layer::getLocationInWindow)[0]
                layer.chatX = at + chat.width / 2f
                layer.openChatMenu()
            }
            val react = pill(R.string.rp_react, R.drawable.ic_room_react) { room?.openTray(alone = false) }
            val people = RoomPill(this, getString(R.string.rp_people_n, 0), DOCK_PILL_H, SMALL, 0, icon = R.drawable.ic_room_people, onVideo = true).apply {
                id = View.generateViewId(); setPadding(dp(11), 0, dp(13), 0); setOnClickListener { room?.openPeople() }
            }
            roomButtons = listOf(react, chat, people)
            hostChip = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(RoomFace(this@PlayerActivity, semiBoldFace, mediumFace), LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(text("", BODY, color = HomeStyle.WHITE).onArt().apply { typeface = heavyFace; includeFontPadding = false; setSingleLine() },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
                addView(text(getString(R.string.room_host), LABEL_SP, color = TEXT_2).onArt().apply { typeface = heavyFace; includeFontPadding = false },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
                visibility = View.GONE
            }
        }
        val chip = hostChip
        dockPills = listOf(playPause as RoomPill, audioButton as RoomPill, infoButton as RoomPill) +
            roomButtons + listOfNotNull(next) + stream
        for (p in dockPills) {
            if (p !== audioButton) dimmed += p
            p.setOnKeyListener { _, code, event ->
                if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_UP) dockUp()
                true // Down from the row stays; Up is the timeline's or the tray's
            }
        }
        if (chip != null) dimmed += chip
        bar.buffer = !inRoom // the player's own loaded stretch; a room's track has none, from its first frame
        chainDock()
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
            val h = dp(DOCK_PILL_H)
            // Fixed, so Play does not move the row: the wider of Pause and Play in this TV's letters, with the pill's start padding,
            // its icon and the icon's gap (read off the pill: before it is attached its start icon is not yet resolved into the
            // padding), and the pills' 26 px end.
            val words = playPause.paint.let { maxOf(it.measureText(getString(R.string.player_pause)), it.measureText(getString(R.string.action_play))) }
            val icon = playPause.compoundDrawablesRelative[0]?.bounds?.width() ?: 0
            addView(playPause, LinearLayout.LayoutParams(kotlin.math.ceil(words).toInt() + playPause.paddingStart + icon +
                playPause.compoundDrawablePadding + dp(13), h))
            addView(audioButton, LinearLayout.LayoutParams(-2, h).apply { marginStart = dp(6) })
            addView(infoButton, LinearLayout.LayoutParams(h, h).apply { marginStart = dp(6) })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            if (chip != null) addView(chip, LinearLayout.LayoutParams(-2, h).apply { marginStart = dp(6); marginEnd = dp(6) })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            roomButtons.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(-2, h).apply { if (i > 0) marginStart = dp(6) }) }
            if (next != null) addView(next, LinearLayout.LayoutParams(-2, h))
            addView(stream, LinearLayout.LayoutParams(-2, h).apply { marginStart = dp(6) })
        }
        // Elapsed, the track and time left on one line; lit as a row while the host's remote is on the track.
        val times = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(8), 0, dp(8), 0)
            addView(elapsed, LinearLayout.LayoutParams(-2, -2))
            addView(bar, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(12 - DOCK_SEEK_ROOM); marginEnd = dp(12 - DOCK_SEEK_ROOM) })
            addView(length, LinearLayout.LayoutParams(-2, -2))
        }
        timeRow = times
        dockRow = row
        val lit = rounded(ROW_FOCUSED, DOCK_SEEK_H / 2)
        bar.setOnFocusChangeListener { _, focused ->
            if (!focused) setChapterSnapMode(false)
            times.background = if (focused) lit else null
            bar.invalidate()
        }
        bar.nextFocusDownId = playPause.id
        return FrameLayout(this).apply {
            visibility = View.GONE
            alpha = 0f
            clipChildren = false
            topEndsAt()
            // The bottom shade: BASE at 84% along the bottom, 50% 120 px up, nothing at 300 px.
            addView(View(context).apply {
                background = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.RectShape()).apply {
                    shaderFactory = object : android.graphics.drawable.ShapeDrawable.ShaderFactory() {
                        override fun resize(width: Int, height: Int) = android.graphics.LinearGradient(0f, height.toFloat(), 0f, 0f,
                            intArrayOf(0xD60E0C0A.toInt(), 0x800E0C0A.toInt(), 0x000E0C0A), floatArrayOf(0f, 0.4f, 1f), android.graphics.Shader.TileMode.CLAMP)
                    }
                }
            }, FrameLayout.LayoutParams(-1, dp(150), Gravity.BOTTOM))
            addView(chapterPill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(PAD); bottomMargin = dp(DOCK_SEEK_BOTTOM + DOCK_SEEK_H + 2)
            })
            addView(times, FrameLayout.LayoutParams(-1, dp(DOCK_SEEK_H), Gravity.BOTTOM).apply {
                leftMargin = dp(PAD - 8); rightMargin = dp(PAD - 8); bottomMargin = dp(DOCK_SEEK_BOTTOM)
            })
            addView(menuLayer, FrameLayout.LayoutParams(-1, -1))
            addView(infoLayer, FrameLayout.LayoutParams(-1, -1))
            addView(row, FrameLayout.LayoutParams(-1, dp(DOCK_PILL_H), Gravity.BOTTOM).apply {
                leftMargin = dp(PAD); rightMargin = dp(PAD); bottomMargin = dp(DOCK_ROW_BOTTOM)
            })
        }
    }

    /** Left and Right along the dock's pills that show, stopping at the ends. */
    private fun chainDock() {
        val shown = dockPills.filter { it.visibility != View.GONE }
        shown.forEachIndexed { i, p ->
            p.nextFocusLeftId = shown[maxOf(i - 1, 0)].id; p.nextFocusRightId = shown[minOf(i + 1, shown.lastIndex)].id
            p.nextFocusUpId = p.id; p.nextFocusDownId = p.id
        }
    }

    /** Up from the dock's row: into the Audio & Subtitles menu while it is open over its button; else the timeline for whoever
     *  can move the movie, the React tray for a guest. */
    private fun dockUp() {
        when {
            menuOpen && audioButton.isFocused -> enterMenu()
            bar.isFocusable -> bar.requestFocus()
            else -> room?.openTray(alone = false)
        }
    }

    private fun refreshBadges(tracks: Tracks = player.currentTracks) {
        if (!::infoLayer.isInitialized || isTrailer) return
        val audio = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)
        val videoHeight = player.videoFormat?.height?.takeIf { it > 0 }
            ?: tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)?.height ?: 0
        val videoWidth = player.videoFormat?.width?.takeIf { it > 0 }
            ?: tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)?.width ?: 0
        val badges = playerBadges(
            stream = currentSource?.stream,
            videoHeight = videoHeight,
            videoWidth = videoWidth,
            audioMime = audio?.sampleMimeType,
            audioLabel = audio?.label,
            audioChannels = audio?.channelCount?.takeIf { it > 0 } ?: 0,
        )
        // ChadFlix (owner): the badges show only in the Info pop-up, not on the play page.
        if (badges == shownBadges) return
        shownBadges = badges
        if (infoOpen) showInfo()
    }

    /** Monochrome House Lights brand badge: custom vector marks for Dolby / DTS, or crisp typographic lockups. */
    private fun badgeView(b: PlayerBadge): View {
        val rim = if (b.accent) 0x80F3D9B1.toInt() else 0x66FFF0DC
        val frame = GradientDrawable().apply {
            setColor(0xEB0E0C0A.toInt())
            cornerRadius = dp(4).toFloat()
            setStroke(dp(1), rim)
        }
        return when (b.brand) {
            BadgeBrand.DOLBY -> LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = frame
                setPadding(dp(6), 0, dp(6), 0)
                addView(dolbyIcon(if (b.accent) TUNGSTEN else TEXT), LinearLayout.LayoutParams(dp(13), dp(9)).apply { marginEnd = dp(5) })
                addView(text("DOLBY ${b.label}", TAG_SP, bold = true, color = if (b.accent) TUNGSTEN else TEXT).apply {
                    includeFontPadding = false
                    letterSpacing = TAG_TRACK
                }, wrap())
            }
            BadgeBrand.DTS -> LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = frame
                setPadding(dp(6), 0, dp(6), 0)
                addView(dtsIcon(if (b.accent) TUNGSTEN else TEXT), LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(4) })
                val suffix = when (b.label) { "HD" -> "-HD"; "X" -> ":X"; else -> "" }
                addView(text("DTS$suffix", TAG_SP, bold = true, color = if (b.accent) TUNGSTEN else TEXT).apply {
                    includeFontPadding = false
                    letterSpacing = TAG_TRACK
                }, wrap())
            }
            BadgeBrand.NONE -> text(b.label, TAG_SP, bold = true, color = if (b.accent) TUNGSTEN else TEXT_2).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                letterSpacing = TAG_TRACK
                background = frame
                setPadding(dp(6), 0, dp(6), 0)
            }
        }
    }

    /** The Dolby double-D mark (two opposing D shapes), drawn in [color]. */
    private fun dolbyIcon(color: Int) = object : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        private val path = android.graphics.Path()
        private val rect = android.graphics.RectF()
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = h / 2f
            path.reset()
            rect.set(0f, 0f, w * 0.44f, h)
            path.addRoundRect(rect, floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f), android.graphics.Path.Direction.CW)
            rect.set(w * 0.56f, 0f, w, h)
            path.addRoundRect(rect, floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r), android.graphics.Path.Direction.CW)
            canvas.drawPath(path, paint)
        }
    }

    /** A stylized three-bar DTS acoustic slash mark, drawn in [color]. */
    private fun dtsIcon(color: Int) = object : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val barW = w * 0.22f
            val r = barW / 2f
            canvas.drawRoundRect(0f, h * 0.30f, barW, h * 0.70f, r, r, paint)
            canvas.drawRoundRect(w * 0.39f, h * 0.14f, w * 0.39f + barW, h * 0.86f, r, r, paint)
            canvas.drawRoundRect(w - barW, 0f, w, h, r, r, paint)
        }
    }

    /** Watch Together over the movie: the room's layer, wired to these controls. Built only when the player opens in a room. */
    private fun buildRoom() {
        val layer = RoomPlayLayer(this,
            controlsShown = { shown },
            covered = { paused || stopped || panelUp(tray = false) || loading.visibility == View.VISIBLE || stallPanel.visibility == View.VISIBLE },
            captionTop = { captionTop() },
            cueTop = { now -> captionTop(1, if (now) captionCues.current(player.currentCues.cues) else emptyList()) },
            timelineX = { ms ->
                player.duration.takeIf { it != C.TIME_UNSET && it > 0 && bar.width > 0 }?.let { (timeRow?.left ?: 0) + bar.left + bar.xAt(ms) }
            },
            toButton = { b -> showControls(roomButtons[b.ordinal]) },
            hideControls = { hideControls(force = true) },
            changed = ::roomChanged,
            exitPlayer = { player.pause(); roomExit?.exit() ?: actOnExit(ExitAction.LEAVE) }, // silent at once, not when the player has gone
            openAudio = { showControls(audioButton); enterMenu() },
            qr = { words, px -> qrBitmap(words, px, pairing = roomExit != null) },
            menus = { menuOpen || infoOpen || exitPanel != null },
            playing = { player.isPlaying },
            seekBar = { if (!shown) { barOnly = true; showControls(null) } })
        layer.beside = skip
        room = layer
        // Over the loading words too: they drew on top of Leave Room? and the panels (a question also hides them: underQuestion).
        screen.addView(layer, screen.indexOfChild(loading) + 1, FrameLayout.LayoutParams(-1, -1))
    }

    /**
     * Watch Together: the highest point the subtitles can reach now, in the player's px (null: none are on). Chat lines and
     * reactions stay above it. It is [subtitlesTop] on where [placeCaptions] puts them, at their size, with the current cues.
     */
    private fun captionTop(keep: Int = 3, cues: List<Cue> = captionCues.current(player.currentCues.cues)): Int? {
        if (!player.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }) return null
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return 0
        val place = placeFor(Settings.subtitlePosition(this), shown) ?: return 0
        val m = captionPaint.fontMetricsInt // placeFor sized it
        // Lines counted as the player decides the bar ([barShownLines]): at 90% of the width, so a wrapped line is never missed.
        val wrap = if (place.inBar) barTextWidth else 0.9f * (frame.width - 2 * (captionPaint.textSize * 0.125f + 0.5f).toInt())
        return subtitlesTop(cues, frame.top, frame.bottom, place.inBar, place.fraction, barLines,
            dp(CAPTION_BAR_MARGIN), m.bottom - m.top, m.descent - m.ascent, dp(8), { cue -> shownLinesAt(cue, wrap) }, keep)
    }

    private var underQuestion = false

    /** A room's question (Leave Room?, Room Closed) dims the picture, and what the player has over it must not stay lit on its
     *  scrim: the loading words with their shade, and the corner cards. They fade out as the scrim fades in (the same curve and
     *  time, so the picture never brightens between the two shades) and are back at once when it goes, as it goes. */
    private fun underQuestion(asking: Boolean) {
        if (asking == underQuestion) return
        underQuestion = asking
        for (v in arrayOf(loading, stallPanel, upNextPanel, stillPanel, skip)) {
            v.animate().cancel()
            if (asking) v.enter(FOCUS_MS).alpha(0f).start() else v.alpha = 1f
        }
    }

    /** The room moved on: its buttons, who may seek, the host's chip and People's count follow it; once it is gone the player is its
     *  own again (Change Source back, the room's buttons gone). */
    private fun roomChanged(s: RoomPlay?) {
        // The side the subtitles keep clear of while chat shows ([besideCues]): a cue up now stays where it is. The React tray
        // opening or closing narrows or widens them ([placeBeside]); a pill at the top moves a top-placed cue ([lowered]).
        val beside = subsBesideChat(s, room?.corner ?: ChatCorner.BOTTOM_LEFT)
        val sideways = beside != subsAside
        subsAside = beside
        if (placeBeside() || sideways) { showCues(player.currentCues.cues); room?.subtitlesMoved() }
        val clear = if (s == null) 0 else room?.topClear() ?: 0
        if (clear != cuesClear) { cuesClear = clear; showCues(player.currentCues.cues) }
        val inRoom = s != null && !s.alone
        val seek = s?.guest != true // a guest's timeline is read-only: no dot, and the remote never lands on it
        roomButtons.firstOrNull()?.held = room?.trayUp == true
        if (::skip.isInitialized) placeSkip(slide = true) // beside the React tray while it is open
        val host = s?.viewers?.firstOrNull { it.seat.host }?.seat
        val shape = "$inRoom/$seek/${s?.viewers?.size}/${host?.id}/${host?.name}"
        if (s == null) room = null
        // A wait that ends in a pause (the host's, or nobody was ready in time) leaves the decoder paused as it was, so no
        // play intent changes: the pause is a viewer's now, and its shade and controls come.
        if (waitPause && !player.playWhenReady && !roomWaits() &&
            (roomExit?.session?.let { it.lobby?.mode == "paused" } ?: (s?.pausedBy != null || s?.hold?.paused == true)))
            playIntent(false, 0)
        underQuestion(room?.asking == true)
        // Each host seek or skip is a new Moved notice. One landing while the timeline is alone over the last one's hold (the
        // decoder still paused, so no play intent comes) starts its 5 s again.
        val moved = s?.notice?.takeIf { it.kind == NoticeKind.MOVED }?.serial
        if (moved != null && moved != movedSerial) { movedSerial = moved; if (barOnly && shown) showControls(null) }
        if (shape == roomShape) return // most events change nothing here: no new layout under the controls' fade
        roomShape = shape
        val lost = currentFocus.let { it == null || !it.isShown }
        if (!inRoom && (lost || roomButtons.any { it.hasFocus() }) && shown) playPause.requestFocus()
        for (b in roomButtons) b.visibility = if (inRoom) View.VISIBLE else View.GONE
        streamPill?.visibility = if (inRoom) View.GONE else View.VISIBLE
        hostChip?.let { chip ->
            chip.visibility = if (inRoom && !seek && host != null) View.VISIBLE else View.GONE
            if (host != null) {
                (chip.getChildAt(0) as RoomFace).apply { letter = host.name.take(1).uppercase(); color = host.color }
                (chip.getChildAt(1) as TextView).text = host.name
            }
        }
        chainDock()
        bar.isFocusable = seek
        bar.dot = seek
        bar.buffer = !inRoom
        if (!seek) { dropScrub(); if (bar.isFocused) playPause.requestFocus() }
        if (!seek && skip.visibility == View.VISIBLE) closeSkip(passOn = false, instant = true)
        if (s != null) roomButtons.lastOrNull()?.let {
            val words = getString(R.string.rp_people_n, s.viewers.size)
            it.text = words; it.contentDescription = words
        }
    }

    /** Forgets a scrub not yet sought to (Back in a room, or the timeline is no longer this TV's). */
    private fun dropScrub() {
        main.removeCallbacks(seekTask)
        if (scrubTo >= 0) { scrubTo = -1; if (::bar.isInitialized) updateProgress() }
        if (chapterSnapMode) setChapterSnapMode(false)
    }

    /** Brings the controls up with [focus] focused (null: leaves focus where it is) and restarts the time to hide. */
    /** The Play/Pause button shows what OK would do: Pause while playing, Play while paused. */
    private fun showPlayIntent(playing: Boolean) {
        val words = getString(if (playing) R.string.player_pause else R.string.action_play)
        (playPause as RoomPill).icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playPause.text = words
    }

    private fun showControls(focus: View? = playPause) {
        main.removeCallbacks(hideTask)
        if (!shown) {
            shown = true
            placeSkip()
            placeCaptions() // keep captions above the seek bar and buttons
            fadeControls(1f, animate = false) // left faded if they hid while Position was docked
            controls.visibility = View.VISIBLE
            dockRow?.run { animate().cancel(); alpha = 1f; visibility = if (barOnly) View.INVISIBLE else View.VISIBLE } // the row left out
            dropBar(barOnly) // alone: the timeline down where the row's bottom is (owner 2026-12-19)
            controls.enter(FOCUS_MS).alpha(1f).start()
            updateProgress()
            if (!barOnly) (focus ?: playPause).requestFocus()
            room?.sync()
        } else {
            // Over the timeline alone, a call that gives the remote somewhere (a pause, a menu) brings the row: it fades in.
            if (barOnly && focus != null) { barOnly = false; dropBar(false); dockRow?.run { alpha = 0f; visibility = View.VISIBLE; enter(FOCUS_MS).alpha(1f).start() } }
            focus?.requestFocus()
        }
        if ((player.playWhenReady || barOnly) && !panelUp()) main.postDelayed(hideTask, HIDE)
    }

    /** The timeline alone sits [DOCK_BAR_DROP] lower, on the row's bottom, with the room's mark of who moved it; whole, in its own
     *  place. A jump, never a slide. */
    private fun dropBar(down: Boolean) {
        val px = if (down) dp(DOCK_BAR_DROP).toFloat() else 0f
        timeRow?.translationY = px
        room?.barDrop = px
        liftCues(down)
    }

    /** The cues' feet stay [cuesLift] px down the player or higher ([lifted]): the timeline alone's top less 16 px while it is up, 0 else. */
    private var cuesLift = 0

    private fun liftCues(on: Boolean) {
        val lift = if (on) view.height - dp(DOCK_ROW_BOTTOM + DOCK_SEEK_H + 8) else 0
        if (lift != cuesLift) { cuesLift = lift; showCues(player.currentCues.cues) }
    }

    private fun hideControls(force: Boolean = false) {
        if (!force && (!player.playWhenReady || panelUp())) return // ChadFlix: an open menu or pop-up keeps the controls up
        closeMenu(focusButton = false, restartHide = false, controlsGoing = true)
        hideInfo(restartHide = false)
        shown = false // first: the chapter label and Skip Intro refreshes below then leave the fading bar alone
        barOnly = false
        setChapterSnapMode(false)
        chapterPill.visibility = View.INVISIBLE
        if (skip.visibility == View.VISIBLE) closeSkip(passOn = false) // not over the fading bar: back over the picture once it has gone
        placeSkip()
        main.removeCallbacks(hideTask)
        main.removeCallbacks(progressTask)
        if (room?.inRoom == true) dropScrub() // in a room a scrub is sought only while the controls show it (P1)
        room?.sync()
        controls.exit(ENTER_MS).alpha(0f).withEndAction {
            if (!shown) {
                controls.visibility = View.GONE
                liftCues(false) // the timeline alone gone: the cues back where the file puts them
                placeCaptions()
                // Skip Intro back over the picture as the fade ends, not up to half a second later.
                if (!paused && !stopped && !isTrailer) { main.removeCallbacks(skipTask); main.post(skipTask) }
            }
        }.start()
    }

    private var timesFor = -1

    /** Elapsed and time left as wide as this film's longest of each ("0:00:00" for an hour or more, tabular figures), fixed once
     *  per form: the track's ends never move while it plays (owner 2026-12-18), and a new second only redraws the two labels (a
     *  fixed width: no layout pass on each tick). Live, or a length not known: "Live" or the time so far, and no time left, the
     *  track to the row's end. */
    private fun fitTimes(duration: Long, live: Boolean) {
        val form = when { live || duration <= 0 -> 3; duration >= 3_600_000 -> 2; duration >= 600_000 -> 1; else -> 0 }
        if (form == timesFor || elapsed.layoutParams == null || length.layoutParams == null) return // not in the row yet: once they are
        timesFor = form
        val widest = arrayOf("0:00", "00:00", "0:00:00", "0:00:00")[form]
        fun fit(v: TextView, vararg words: String) {
            val w = words.maxOf { v.paint.measureText(it) }
            v.layoutParams = v.layoutParams.apply { width = maxOf(v.minWidth, kotlin.math.ceil(w).toInt() + v.paddingLeft + v.paddingRight) }
        }
        if (form == 3) fit(elapsed, widest, getString(R.string.player_live)) else fit(elapsed, widest)
        length.visibility = if (form == 3) View.GONE else View.VISIBLE
        if (form != 3) fit(length, "−$widest")
    }

    private fun updateProgress() {
        main.removeCallbacks(progressTask)
        if (!shown) return
        val live = player.isCurrentMediaItemLive
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val position = if (scrubTo >= 0) scrubTo else player.currentPosition
        if (shown) {
            if (!bar.isIndeterminate) {
                fitTimes(duration, live)
                val seekable = !live && room?.guest != true // live TV has nothing to move to: the remote never lands on its timeline
                if (bar.isFocusable != seekable) { if (!seekable && bar.isFocused) playPause.requestFocus(); bar.isFocusable = seekable }
                bar.set(position, player.bufferedPosition, if (live) 0L else duration)
                elapsed.text = if (live) getString(R.string.player_live) else clock(position)
                length.text = if (live || duration <= 0) "" else "−${clock((duration - position).coerceAtLeast(0))}"
            }
            val active = if (markers.size > 1) TimelineMarkers.findCurrent(markers, position) else null
            // Hidden while Skip Intro is up, which takes its place over the bar.
            if ((bar.isFocused || scrubTo >= 0 || chapterSnapMode) && active != null && !live && skip.visibility != View.VISIBLE) {
                chapterPill.text = when {
                    chapterSnapMode -> "‹  ${active.title}  ›"
                    bar.isFocused && scrubTo < 0 -> getString(R.string.player_chapters, active.title)
                    else -> active.title
                }
                chapterPill.visibility = View.VISIBLE
                val barWidth = controls.width - 2 * dp(PAD)
                val knobX = if (bar.width > 0) (timeRow?.left ?: 0) + bar.left - dp(PAD) + bar.xAt(position) // from the chapter pill's left
                    else barWidth * (if (duration > 0) position.coerceIn(0, duration) / duration.toFloat() else 0f) // not laid out yet
                chapterPill.post {
                    val pillWidth = chapterPill.width
                    val targetX = (knobX - pillWidth / 2f).coerceIn(0f, (barWidth - pillWidth).toFloat().coerceAtLeast(0f))
                    chapterPill.translationX = targetX
                }
            } else {
                chapterPill.visibility = View.INVISIBLE
            }
        }
        // ChadFlix: "Ends at 2:40 PM" is its own line at the top left (none for a trailer, live TV or a length not known).
        val end = endsAtTime(System.currentTimeMillis(), duration, position, speed, isTrailer, live)
        if (started) {
            endsAt.visibility = if (end == null) View.GONE else View.VISIBLE
            if (end != null) endsAt.text = HomeStyle.endsAt(this, end)
        }
        main.postDelayed(progressTask, 500)
    }

    private fun clock(ms: Long) = movieClock(ms)

    /** Moves the playing point by [by] ms; the seek itself waits until the presses stop (SEEK_SETTLE). */
    private fun scrub(by: Long) {
        if (roomExit != null && roomPlayback?.allowSeek() != true) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (player.isCurrentMediaItemLive || !canSeek()) return
        if (room?.guest == true) { room?.say(NoticeKind.ONLY_HOST); return }
        scrubTo = ((if (scrubTo >= 0) scrubTo else player.currentPosition) + by).coerceIn(0, maxOf(0, duration - 1_000))
        if (!isTrailer) checkSegments() // Skip Intro goes at once when the scrub leaves the intro
        updateProgress()
        main.removeCallbacks(seekTask)
        main.postDelayed(seekTask, SEEK_SETTLE)
    }

    /** Whether this file can jump to another second. A seek in one that can't (no index, even by bitrate) lands on
     *  0:00, so it's refused with a word instead; once per source. */
    private fun canSeek(): Boolean {
        if (player.isCurrentMediaItemSeekable) return true
        if (!toldUnseekable) {
            toldUnseekable = true
            android.widget.Toast.makeText(this, getString(R.string.player_cannot_seek), android.widget.Toast.LENGTH_LONG).show()
        }
        return false
    }
    private var toldUnseekable = false

    /** The source list for this video, from this second; the player closes, and a pick starts a new one. */
    /**
     * The source list over a paused player, not in its place: Back comes back to the same picture at once, with no
     * reload (a debrid link can expire meanwhile, and a file that can't seek would restart at 0:00). A source picked
     * there comes back in [onActivityResult] and plays from the same second.
     */
    private fun changeStream() {
        if (roomExit != null) return
        playAfterSources = player.playWhenReady
        sourcesOpener = currentFocus // before the pause brings the controls up on Pause
        player.pause()
        startActivityForResult(Intent(this, StreamsActivity::class.java).putExtras(intent).apply {
            removeExtra("picked"); removeExtra("maxHeight")
            putExtra("pick", true); putExtra("fromPlayer", true)
            currentSource?.stream?.let { putExtra("playing", it.playKey()); putExtra("playingFile", it.fileKey()) }
            putExtra("highlightTint", screen.highlightTint)
            if (!player.isCurrentMediaItemLive) putExtra("resumeAt", position())
        }, SOURCES_REQUEST)
    }
    private var playAfterSources = false
    private var sourcesOpener: View? = null // Change Source (or a failure panel's button): Back from the list lands there (A-031)

    /** Back from the source list: the picked source at the same second, or the paused one as it was. */
    private fun sourcesClosed(resultCode: Int, data: Intent?) {
        val picked = data?.getStringExtra("sources")?.takeIf { resultCode == RESULT_OK }
        if (picked == null) {
            // The list is see-through (Alder.Over), so this screen was only paused and its picture is still there.
            if (playAfterSources) player.play()
            sourcesOpener?.let { if (isInside(it, controls)) showControls(it) else if (it.isShown) it.requestFocus() }
            return
        }
        resolvingStreams?.cancel()
        resolvingStreams = null
        failureWhileFindingSources = null
        movedOnFromPicked = false
        sources = JSONArray(picked).objects().map { PlaybackSource(Stream.read(it)) }
        at = 0
        resetSourceState()
        intent.putExtra("picked", true) // as before: if it fails, say so and offer the list again
        dismissStall()
        load(if (player.isCurrentMediaItemLive) 0L else position())
    }

    // ---------- ChadFlix: the Audio & Subtitles menu (with Appearance) and the Info pop-up (after the player-menu and info-popup drafts) ----------
    // Landing on Audio & Subtitles opens a menu above the buttons, over a 60% dim, after a short dwell so passing over
    // does not flash it. OK or Up goes into it, Left or Right leaves it, Back closes it. Landing on Info shows its pop-up
    // over the playing picture. Each is built when it opens and taken away when it closes: nothing exists or runs while
    // they are shut. An open one keeps the controls up.
    private lateinit var menuLayer: FrameLayout
    private lateinit var infoLayer: FrameLayout
    private var menuOpen = false
    private var infoOpen = false
    private var menuMoving = false // focus is moving into the menu on purpose, not leaving the button
    private var menuBusy = false // the rows are being replaced: focus callbacks mean nothing
    private var suppressOpen = false // focus returns to the button without opening the menu again
    private var infoShade: View? = null
    private var infoLogoUrl: String? = null
    private var originalLanguage: String? = null
    private var askedOriginal = false
    private var menuRows = MENU_MAX_ROWS
    private var foldedRows = MENU_MAX_ROWS // the menu's rows before a More opened: an open More grows down from there, its top staying put (A-029)
    /** A column's rows: its defaults, or with More open every track, the defaults first and the others A to Z (A-029). */
    private fun visibleItems(col: MenuColumn, shownIds: Set<String>) = shownIds.map { id -> col.items.first { it.track.id == id } } +
        if (col.expanded) java.text.Collator.getInstance().let { order -> col.items.filter { it.track.id !in shownIds }.sortedWith { a, b -> order.compare(a.name, b.name) } }
        else emptyList()
    private var menuPanel: LinearLayout? = null
    private var menuDim: View? = null // the dim under the menu: stronger over HDR video
    private var sample: SubtitleView? = null // the sample line above the menu, while an Appearance row has focus; at the real place for Position
    private var previewing = false // Position has focus (until Back ends it): the rest of the menu and the controls are faded, its row docked at the top
    private var previewEnded = false // Back ended the focused Appearance row's sample (and Position's dock); focus on a row starts it again
    private var sampleMiddle = 0f // there, the sample block's middle, for its slide to the next step
    private var edgeLine: View? = null // there, a hairline at the picture's bottom edge, when it has a bar
    private val dwellMenu = Runnable { if (audioButton.isFocused && !menuOpen && shown && !paused) openMenu() }
    private val dwellInfo = Runnable { if (infoButton.isFocused && !infoOpen && shown && !paused) showInfo() }

    /** A menu, the Info pop-up, a prompt or a room panel is up. [tray] false: not counting the React tray, which covers nothing. */
    private fun panelUp(tray: Boolean = true) = menuOpen || infoOpen || exitPanel != null ||
        (if (tray) room?.open else room?.covering) == true || roomExit?.state?.layer?.let { it != RoomExit.Layer.BASE } == true
    private fun isRtl() = controls.layoutDirection == View.LAYOUT_DIRECTION_RTL


    private fun audioFocusChanged(has: Boolean) {
        main.removeCallbacks(dwellMenu)
        if (has) { if (!menuOpen && !suppressOpen) main.postDelayed(dwellMenu, DWELL) }
        else if (menuOpen && !menuMoving && !menuBusy) closeMenu() // Left or Right: on to a neighbour
    }

    private fun infoFocusChanged(has: Boolean) {
        main.removeCallbacks(dwellInfo)
        if (has) main.postDelayed(dwellInfo, DWELL) else hideInfo()
    }

    // ----- the menu -----

    /** [role]: a word like "Commentary" or "Forced" (or ""); [format]: an audio track's codec and channels, shown only under More. */
    private class MenuItem(val track: MenuTrack, val name: String, val role: String, val format: String, val pick: () -> Unit)
    private class MenuRow(val key: String, val item: MenuItem?, val view: LinearLayout, val check: ImageView,
                          val name: TextView, val detail: TextView)
    private class MenuColumn(val audio: Boolean) {
        var headerWidthDp = 0
        var items = emptyList<MenuItem>()
        var rows = emptyList<MenuRow>()
        var checkedKey: String? = null
        var expanded = false
        var scroll = 0
        lateinit var view: LinearLayout
        lateinit var list: FrameLayout
        lateinit var inner: LinearLayout
        lateinit var rail: View
    }
    private val audioColumn = MenuColumn(true)
    private val subsColumn = MenuColumn(false)

    private fun audioItems(): List<MenuItem> {
        val groups = audioGroups.filter { it.isTrackSupported(0) }
        val formats = groups.map { it.getTrackFormat(0) }
        val preferred = preferredAudioFormats(formats, failedAudio, audioLossless(formats))
        return groups.mapIndexed { i, g ->
            val f = g.getTrackFormat(0)
            MenuItem(MenuTrack("audio:$i", Languages.code(f.language), g.isSelected, plainTrack(f.selectionFlags, f.roleFlags, f.label),
                preferred = preferred.any { it === f }),
                trackName(f, i), roleWord(true, f), audioFormat(f)) { pickAudio(g, Languages.code(f.language)) }
        }
    }

    private fun subtitleItems(): List<MenuItem> {
        val texts = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isTrackSupported(0) }
        val subs = texts.filterNot(::isAddonSub)
        val loaded = texts.firstOrNull(::isAddonSub)
        val chosen = selectedSubtitleTrackIndex(
            disabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes,
            addonSelected = loaded?.isSelected == true,
            embeddedCount = subs.size,
            embeddedSelectedIndex = subs.indexOfFirst { it.isSelected },
            addonSubUrls = addonSubs.map { it.url },
            chosenSubUrl = chosenSub?.url,
        )
        val out = mutableListOf(MenuItem(MenuTrack("sub:off", null, chosen == 0, off = true), getString(R.string.state_off), "", "") {
            pickSubtitle(0, subs, loaded)
        })
        subs.forEachIndexed { i, g ->
            val f = g.getTrackFormat(0)
            out += MenuItem(MenuTrack("sub:${1 + i}", Languages.code(f.language), chosen == 1 + i, plainTrack(f.selectionFlags, f.roleFlags, f.label)),
                trackName(f, i) + (if (f.isBitmapSubtitle()) DOT + getString(R.string.subtitle_image) else ""), roleWord(false, f), "") { pickSubtitle(1 + i, subs, loaded) }
        }
        addonSubs.forEachIndexed { i, sub ->
            out += MenuItem(MenuTrack("addon:${sub.url}", Languages.code(sub.lang), chosen == 1 + subs.size + i, addon = true),
                // an add-on's own language text never shows when it is no known language: "Track N" instead
                if (Languages.code(sub.lang) != null) sub.language else getString(R.string.track_number, trackNumber(subs.size + i)),
                "", "") { pickSubtitle(1 + subs.size + i, subs, loaded) }
        }
        return out
    }

    private fun pickAudio(group: Tracks.Group, code: String?) {
        audioPicked = true
        audioChosenByViewer = true // Alder 1.4: a viewer's pick, in any language, stands over the source's required language
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, (0 until group.length).toList())).build()
        code?.let {
            wantAudio = it
            Settings.pickedInPlayer(this, metaId, audio = it)
            Settings.addRecentAudio(this, it)
            roomPicked()
        }
    }

    /** Alder's own pick, as the old panel made it: [i] 0 is Off, then the file's subtitles, then the add-ons' files (which reload the source). */
    private fun pickSubtitle(i: Int, subs: List<Tracks.Group>, loaded: Tracks.Group?) {
        val p = player.trackSelectionParameters.buildUpon()
        val sub = addonSubs.getOrNull(i - 1 - subs.size)
        val file = if (i == 0 || sub != null) null else subs.getOrNull(i - 1) ?: return
        val lang = if (i == 0) "" else sub?.lang ?: file?.getTrackFormat(0)?.language
        remember(lang, addonFile = sub != null,
            pick = when { i == 0 -> ""; sub != null -> "addon:" + sub.url; else -> "file:" + file?.getTrackFormat(0)?.id.orEmpty() })
        if (i != 0) Languages.code(lang)?.let { Settings.addRecentSubtitle(this, it) }
        player.trackSelectionParameters = when {
            i == 0 -> p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            file != null -> p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(file.mediaTrackGroup, 0)).build()
            sub?.url == chosenSub?.url && loaded != null -> p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(loaded.mediaTrackGroup, 0)).build()
            else -> { chosenSub = sub; subDelay = 0L; textRenderer?.offsetUs = 0L; selectAddonSub = true; load(position(), play = player.playWhenReady); return }
        }
    }

    private fun rowStyle(row: MenuRow, focused: Boolean) {
        row.view.background = if (focused) rounded(0xFFFFFFFF.toInt(), 4) else null
        val ink = if (focused) 0xFF141414.toInt() else 0xFFC4C4C8.toInt()
        row.name.setTextColor(ink)
        row.detail.setTextColor(if (focused) FOCUSED_VALUE else 0xB8C4C4C8.toInt()) // a role word or format is quieter than the name
        row.check.setColorFilter(if (focused) ink else 0xFFFFFFFF.toInt())
        row.name.menuShadow(!focused); row.detail.menuShadow(!focused)
    }

    /** The shadow every other text over the picture has (onArt), on the dark menu rows; the focused row is dark ink on white and has none. */
    private fun TextView.menuShadow(on: Boolean) { if (on) onArt() else setShadowLayer(0f, 0f, 0f, 0) }

    private fun videoIsHdr(format: Format? = player.videoFormat) =
        isHdrVideo(format?.colorInfo?.colorTransfer, currentSource?.stream?.playbackHdrHint == true, format?.sampleMimeType)

    private fun refreshHighlightReduction(hdr: Boolean = pictureIsHdr) {
        val reduce = reduceHighlights(Settings.highlightReduction(this), Device.of(this).hdr, hdr)
        val tint = if (reduce) 0xFFB3B3B3.toInt() else 0 // 0.70 × 255 rounds to 179 for each channel
        if (hdr == pictureIsHdr && tint == screen.highlightTint) return
        pictureIsHdr = hdr
        screen.highlightTint = tint
        menuDim?.setBackgroundColor(currentMenuDim())
    }

    private fun currentMenuDim() = menuDimColor(pictureIsHdr, screen.highlightTint != 0)

    private fun makeRow(col: MenuColumn, key: String, item: MenuItem?, shownDetail: String = ""): MenuRow {
        val reverse = menuCheckFirst(resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL, isRtl())
        val align = if (reverse) View.TEXT_ALIGNMENT_VIEW_END else View.TEXT_ALIGNMENT_VIEW_START
        val check = ImageView(this).apply { setImageResource(R.drawable.ic_check); visibility = View.INVISIBLE }
        val name = text(item?.name ?: getString(R.string.menu_more), BODY).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textAlignment = align
        }
        val detail = text(shownDetail, SMALL).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textAlignment = align }
        val view = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            setPaddingRelative(dp(MENU_ROW_PAD), 0, dp(MENU_ROW_PAD), 0)
            addView(name, wrap())
            val end = if (reverse) 0 else -1
            addView(detail, end, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (reverse) marginEnd = dp(MENU_DETAIL_GAP) else marginStart = dp(MENU_DETAIL_GAP)
            })
            addView(check, end, LinearLayout.LayoutParams(dp(MENU_CHECK_SIZE), dp(MENU_CHECK_SIZE)).apply {
                if (reverse) marginEnd = dp(MENU_CHECK_GAP) else marginStart = dp(MENU_CHECK_GAP)
            })
        }
        val row = MenuRow(key, item, view, check, name, detail)
        if (shownDetail.isEmpty()) detail.visibility = View.GONE
        if (detail.visibility == View.GONE) name.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        rowStyle(row, false)
        view.setOnFocusChangeListener { _, has ->
            rowStyle(row, has)
            if (has && !menuBusy) col.rows.indexOf(row).takeIf { it >= 0 }?.let { scrollTo(col, it) }
        }
        view.setOnClickListener { rowPicked(col, row) }
        view.setOnKeyListener { _, code, ev -> rowKey(col, row, code, ev) }
        return row
    }

    private fun paintChecks(col: MenuColumn) = col.rows.forEach { it.check.visibility = if (it.key == col.checkedKey) View.VISIBLE else View.INVISIBLE }

    private fun checkedIndex(col: MenuColumn) = col.rows.indexOfFirst { it.key == col.checkedKey }.coerceAtLeast(0)

    private fun focusRow(col: MenuColumn, index: Int) {
        val row = col.rows.getOrNull(index) ?: return
        menuMoving = true
        row.view.requestFocus()
        menuMoving = false
    }

    /** Down off the last row: focus goes back to the button, the menu stays. */
    private fun focusAudioButton() {
        suppressOpen = true
        audioButton.requestFocus()
        suppressOpen = false
    }

    /** Lets the row at [index] show: the list scrolls by whole rows, once the rows pass [menuRows]. */
    private fun scrollTo(col: MenuColumn, index: Int) {
        val visible = minOf(col.rows.size, menuRows)
        var at = col.scroll
        if (index < at) at = index else if (index > at + visible - 1) at = index - visible + 1
        at = at.coerceIn(0, (col.rows.size - visible).coerceAtLeast(0))
        col.scroll = at
        col.inner.translationY = -(at * dp(MENU_ROW_PITCH)).toFloat()
        val total = col.rows.size
        col.rail.visibility = if (total > visible) View.VISIBLE else View.GONE
        col.rail.layoutParams = (col.rail.layoutParams as FrameLayout.LayoutParams).apply { height = dp(MENU_ROW_PITCH) * visible * visible / maxOf(total, 1) }
        col.rail.translationY = (dp(MENU_ROW_PITCH) * at * visible / maxOf(total, 1)).toFloat()
    }

    /** The column's rows: the defaults and More, or every track once More is open. */
    private fun fillColumn(col: MenuColumn) {
        val shownIds = defaultTrackIds(col.items.map { it.track }, originalLanguage)
        val shown = visibleItems(col, shownIds)
        col.inner.removeAllViews()
        // ChadFlix: a row shows its language (and a role word like "Commentary"); an audio track's codec and channels only under More
        val rows = shown.map { item -> makeRow(col, item.track.id, item, rowDetail(col.expanded, item.role, item.format)) }.toMutableList()
        if (!col.expanded && shown.size < col.items.size) rows += makeRow(col, if (col.audio) "more:audio" else "more:subs", null)
        rows.forEach { col.inner.addView(it.view, menuRowParams()) }
        col.rows = rows
        col.inner.layoutParams = (col.inner.layoutParams as FrameLayout.LayoutParams).apply { height = rows.size * dp(MENU_ROW_PITCH) }
        col.list.layoutParams = (col.list.layoutParams as LinearLayout.LayoutParams).apply { height = minOf(rows.size, menuRows) * dp(MENU_ROW_PITCH) }
        val longestText = if (col.audio && col.expanded) 0f else rows.maxOfOrNull { row ->
            val name = kotlin.math.ceil(row.name.paint.measureText(row.name.text.toString()))
            if (col.audio || row.detail.visibility == View.GONE) name
            else name + dp(MENU_DETAIL_GAP) + kotlin.math.ceil(row.detail.paint.measureText(row.detail.text.toString()))
        } ?: 0f
        val textWidthDp = kotlin.math.ceil(longestText / resources.displayMetrics.density).toInt()
        col.view.layoutParams = (col.view.layoutParams as LinearLayout.LayoutParams).apply {
            width = dp(menuColumnWidthDp(col.audio, col.expanded, textWidthDp, col.headerWidthDp) + MENU_RAIL_ROOM)
        }
        val wasVisible = col.view.visibility == View.VISIBLE
        col.view.visibility = if (col.items.isEmpty()) View.GONE else View.VISIBLE
        if (col.items.isEmpty()) col.expanded = false
        // Without Audio, Subtitles starts at the panel's left edge.
        if (col.audio) (subsColumn.view.layoutParams as LinearLayout.LayoutParams).let {
            it.marginStart = if (col.view.visibility == View.GONE) 0 else dp(MENU_COL_GAP - MENU_RAIL_ROOM)
            subsColumn.view.layoutParams = it
        }
        paintChecks(col)
        scrollTo(col, col.scroll)
        positionMenuPanel(audioChanged = col.audio && wasVisible != (col.view.visibility == View.VISIBLE))
    }

    /** A row's place in its column: as wide as the column, [MENU_ROW_H] high, [MENU_ROW_PITCH] apart. */
    private fun menuRowParams() = LinearLayout.LayoutParams(-1, dp(MENU_ROW_H)).apply { setMargins(0, dp(1), 0, dp(1)) }

    /** A [MENU_HEAD_H] high header with the title centred between the row pads above the inset hairline. */
    private fun columnHeader(title: Int) = FrameLayout(this).apply {
        addView(text(title, SMALL, bold = true, color = TEXT_2).onArt().apply { gravity = Gravity.CENTER_HORIZONTAL },
            FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { marginStart = dp(MENU_ROW_PAD); marginEnd = dp(MENU_ROW_PAD) })
        addView(View(context).apply { setBackgroundColor(GLASS_EDGE) }, FrameLayout.LayoutParams(-1, dp(1), Gravity.TOP).apply {
            topMargin = dp(22)
            marginStart = dp(MENU_ROW_PAD)
            marginEnd = dp(MENU_ROW_PAD)
        })
    }

    private fun columnView(col: MenuColumn): LinearLayout {
        col.view = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = columnHeader(if (col.audio) R.string.tab_audio else R.string.tab_subtitles)
        header.measure(0, 0)
        col.headerWidthDp = kotlin.math.ceil(header.measuredWidth / resources.displayMetrics.density).toInt()
        col.view.addView(header, LinearLayout.LayoutParams(-1, dp(MENU_HEAD_H)).apply { marginEnd = dp(MENU_RAIL_ROOM) })
        col.list = FrameLayout(this)
        col.inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.rail = View(this).apply { background = rounded(0x59FFFFFF, 1); visibility = View.GONE }
        col.list.addView(col.inner, FrameLayout.LayoutParams(-1, 0).apply { marginEnd = dp(MENU_RAIL_ROOM) })
        col.list.addView(col.rail, FrameLayout.LayoutParams(dp(2), 0, Gravity.TOP or Gravity.END))
        col.view.addView(col.list, LinearLayout.LayoutParams(-1, 0))
        return col.view
    }

    private fun openMenu() {
        if (menuOpen || isTrailer || !shown) return
        menuOpen = true
        room?.sync() // a recap card closes for good
        closeSkip(passOn = false, instant = true) // not over the opening menu; back when it closes
        main.removeCallbacks(hideTask)
        armPanelIdle()
        hideInfo(restartHide = false)
        menuLayer.animate().cancel()
        menuLayer.removeAllViews()
        menuLayer.alpha = 0f
        menuLayer.visibility = View.VISIBLE
        // ChadFlix (owner): no glass and no blur; what is playing is dimmed, black at 0.6, as Alder's menus dim the page.
        // Over HDR video the dim is stronger (see menuDimColor): the menu is drawn at SDR white, no brighter than the highlights behind it.
        val dim = View(this).apply { setBackgroundColor(currentMenuDim()) }
        menuDim = dim // refreshMenu sets it again when the tracks change: the video's colour is known only once it plays
        menuLayer.addView(dim, FrameLayout.LayoutParams(-1, -1))
        menuRows = menuRowCount((resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt())
        val panel = LinearLayout(this)
        // Share any overflow from long track names between the language columns, keeping Appearance visible.
        panel.addView(columnView(audioColumn), LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(columnView(subsColumn), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(MENU_COL_GAP - MENU_RAIL_ROOM) })
        panel.addView(appearanceColumn(), LinearLayout.LayoutParams(dp(appearanceWidthDp()), -2).apply { marginStart = dp(MENU_COL_GAP - MENU_RAIL_ROOM) })
        menuPanel = panel
        // refreshMenu can resize and re-centre the panel while Position is docked: the dock follows.
        panel.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB -> if (previewing && (l != oldL || t != oldT || r != oldR || b != oldB)) refreshPreview() }
        sample = null
        edgeLine = null
        audioColumn.expanded = false; subsColumn.expanded = false
        audioColumn.scroll = 0; subsColumn.scroll = 0
        menuBusy = true
        audioColumn.items = audioItems(); subsColumn.items = subtitleItems()
        audioColumn.checkedKey = audioColumn.items.firstOrNull { it.track.selected }?.track?.id
        subsColumn.checkedKey = subsColumn.items.firstOrNull { it.track.selected }?.track?.id
        fillColumn(audioColumn); fillColumn(subsColumn)
        menuLayer.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            bottomMargin = dp(DOCK_MENU_BOTTOM)
        })
        positionMenuPanel()
        menuBusy = false
        menuLayer.enter().alpha(1f)
        dimmed.forEach { it.animate().alpha(0.45f).setDuration(FOCUS_MS) }
        askOriginalLanguage()
    }

    private fun positionMenuPanel(audioChanged: Boolean = false) {
        val panel = menuPanel ?: return
        val layout = panel.layoutParams as? FrameLayout.LayoutParams ?: return // both columns fill before the panel is attached
        val screen = (menuLayer.parent as View).width
        val natural = (0 until panel.childCount).sumOf { i ->
            val child = panel.getChildAt(i)
            val params = child.layoutParams as LinearLayout.LayoutParams
            if (child.visibility == View.GONE) 0 else params.width + params.marginStart
        }
        val start = if (audioChanged || !audioColumn.expanded && !subsColumn.expanded) menuStartMarginPx(screen, natural)
            else menuExpandedStartPx(screen, natural, layout.marginStart, dp(PAD))
        val width = minOf(screen, natural)
        val rows = maxOf(audioColumn.rows.size, subsColumn.rows.size, appearanceRows.size).coerceAtMost(menuRows)
        val height = dp(menuHeightDp(rows))
        // An open More grows the panel downward, so its top and the rows above the one in use stay where they were (A-029)
        val bottom = dp(DOCK_MENU_BOTTOM) - if (audioColumn.expanded || subsColumn.expanded) (height - dp(menuHeightDp(foldedRows))).coerceAtLeast(0) else 0
        if (layout.marginStart == start && layout.width == width && layout.height == height && layout.bottomMargin == bottom) return
        layout.height = height
        layout.bottomMargin = bottom
        layout.marginStart = start
        layout.width = width
        panel.layoutParams = layout
        placeMenuCaptions()
    }

    /** Ask once without waiting. Until then the menu shows English, Spanish and the track in use. */
    private fun askOriginalLanguage() {
        if (askedOriginal || !metaId.startsWith("tt")) return
        askedOriginal = true
        background({ Tmdb.originalLanguage(metaId, type) }) { r ->
            originalLanguage = r.getOrNull()
            if (originalLanguage != null) refreshMenu()
        }
    }

    /** New tracks, a pick or the title's original language: the open menu follows, and focus stays on its row. */
    private fun refreshMenu() {
        if (!menuOpen) return
        menuDim?.setBackgroundColor(currentMenuDim())
        menuBusy = true
        try {
            val focusedKey = (audioColumn.rows + subsColumn.rows).firstOrNull { it.view.isFocused }?.let { it.key to (it in audioColumn.rows) }
            for (col in listOf(audioColumn, subsColumn)) {
                col.items = if (col.audio) audioItems() else subtitleItems()
                col.checkedKey = col.items.firstOrNull { it.track.selected }?.track?.id
                val shownIds = defaultTrackIds(col.items.map { it.track }, originalLanguage)
                val visibleItems = visibleItems(col, shownIds)
                val keys = visibleItems.map { it.track.id } +
                    (if (!col.expanded && col.items.any { it.track.id !in shownIds }) listOf(if (col.audio) "more:audio" else "more:subs") else emptyList())
                if (keys == col.rows.map { it.key } && visibleItems.indices.all { visibleItems[it].name == col.rows[it].item?.name })
                    paintChecks(col) else fillColumn(col)
            }
            if (focusedKey != null) {
                val col = if (focusedKey.second) audioColumn else subsColumn
                val target = col.rows.firstOrNull { it.key == focusedKey.first } ?: col.rows.getOrNull(checkedIndex(col))
                menuMoving = true
                target?.view?.requestFocus()
                menuMoving = false
                col.rows.indexOf(target).takeIf { it >= 0 }?.let { scrollTo(col, it) }
            }
        } finally { menuBusy = false }
    }

    private fun rowKey(col: MenuColumn, row: MenuRow, code: Int, ev: KeyEvent): Boolean {
        val towardsSubs = if (isRtl()) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val towardsAudio = if (isRtl()) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN && code != towardsSubs && code != towardsAudio) return false
        if (ev.action != KeyEvent.ACTION_DOWN) return true
        val index = col.rows.indexOf(row)
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (index > 0) focusRow(col, index - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (index < col.rows.lastIndex) focusRow(col, index + 1) else focusAudioButton()
            towardsSubs -> if (col.audio) { if (subsColumn.rows.isNotEmpty()) focusRow(subsColumn, checkedIndex(subsColumn)) } else focusAppearance(0)
            else -> if (!col.audio && audioColumn.rows.isNotEmpty()) focusRow(audioColumn, checkedIndex(audioColumn))
        }
        if (col.expanded && !col.view.hasFocus()) foldMore()
        return true
    }

    private fun rowPicked(col: MenuColumn, row: MenuRow) {
        // The row's own item can be stale after a reload (new track groups, a shorter add-on list): use the current one.
        val item = if (row.item == null) null else col.items.firstOrNull { it.track.id == row.key } ?: return
        if (item == null) { // More: every track of this column, in place, on the one in use (A-029)
            foldMore()
            foldedRows = maxOf(audioColumn.rows.size, subsColumn.rows.size, appearanceRows.size).coerceIn(1, menuRows)
            col.expanded = true
            menuBusy = true
            fillColumn(col)
            menuBusy = false
            focusRow(col, checkedIndex(col))
            return
        }
        col.checkedKey = row.key
        paintChecks(col)
        item.pick()
    }

    /** OK or Up on the button: the menu opens if it is shut, and focus goes in, to the subtitle in use. */
    private fun enterMenu() {
        if (!shown || isTrailer) return
        if (!menuOpen) openMenu()
        val col = if (subsColumn.rows.isNotEmpty()) subsColumn else audioColumn
        focusRow(col, checkedIndex(col))
    }

    /** Back in the menu, one level at a time ([menuBackAction]): an Appearance row's preview, Appearance, a column's More, then the menu. */
    private fun backInMenu() {
        val col = listOf(audioColumn, subsColumn).firstOrNull { c -> c.rows.any { it.view.isFocused } }
        when (menuBackAction(appearanceRows.any { it.view.isFocused }, !previewEnded, col?.expanded == true)) {
            // The sample goes (and the menu comes back around a docked Position); the row keeps focus. OK or Right brings it back.
            MenuBack.END_PREVIEW -> { previewEnded = true; dockPosition(false); hideSample(fade = true) }
            MenuBack.TO_SUBTITLES -> focusRow(subsColumn, checkedIndex(subsColumn))
            MenuBack.FOLD_MORE -> { foldMore(); col?.let { focusRow(it, checkedIndex(it)) } }
            MenuBack.CLOSE -> closeMenu(focusButton = true)
        }
    }

    /** [focusButton]: Back puts focus on the button, and the menu stays shut until focus lands there again. */
    /** [controlsGoing]: the controls are hiding with it, so a docked Position doesn't bring their views back first ([dockPosition]). */
    private fun closeMenu(focusButton: Boolean = false, restartHide: Boolean = true, controlsGoing: Boolean = false) {
        if (!menuOpen) return
        menuOpen = false
        main.removeCallbacks(dwellMenu)
        armPanelIdle()
        dockPosition(false, controlsGoing)
        hideSample()
        if (focusButton) focusAudioButton()
        dimmed.forEach { it.animate().alpha(1f).setDuration(FOCUS_MS) }
        menuLayer.exit().alpha(0f).withEndAction {
            if (!menuOpen) { menuLayer.removeAllViews(); menuLayer.visibility = View.GONE; panelGone() }
        }
        if (restartHide && shown) showControls(null)
    }

    // ----- Appearance -----
    // The third column: Size, Color, Background and Position, each "value ›". OK or Right steps the value, wrapping, and it applies at once, to the real
    // subtitles too; Left goes back to Subtitles. While a row has focus the sample line shows above the menu; while Position has focus the
    // rest of the menu and the controls fade, its row docks at the top, and the sample shows where the subtitles really go (design C).

    private enum class Look { SIZE, COLOR, BACKGROUND, POSITION }
    private class AppearanceRow(val look: Look, val view: LinearLayout, val label: TextView, val value: TextView,
                                val chevron: ImageView?, val dot: View?, val names: List<String>, val switch: View?)
    private val appearanceRows = mutableListOf<AppearanceRow>()
    private val appearanceLooks = listOf(Look.SIZE to R.string.streams_size, Look.COLOR to R.string.color, Look.BACKGROUND to R.string.appearance_background,
        Look.POSITION to R.string.position)

    private fun subtitleStyle() = subtitleStyle(this) // shared with Settings' small TV (A-709)

    private fun SubtitleView.useSubtitleAppearance() {
        setStyle(subtitleStyle())
        setFractionalTextSize(subtitleSizeFraction())
    }

    private fun applySubtitleStyle() {
        view.subtitleView?.setStyle(subtitleStyle())
        sample?.setStyle(subtitleStyle())
    }

    private fun subtitleSizeFraction() = subtitleSizeFraction(this)

    private fun applySubtitleSize() {
        val fraction = subtitleSizeFraction()
        view.subtitleView?.setFractionalTextSize(fraction * barPicScale) // in the bar the size still follows the picture, not the whole player
        sample?.takeIf { !previewing }?.setFractionalTextSize(sampleFraction())
    }

    /** The sample's size as a fraction of the player less [margin]: the live captions' picture-relative size, so every row shows the true size. */
    private fun sampleFraction(margin: Int = 0): Float {
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
        val h = view.height - margin
        return if (frame == null || frame.height <= 0 || h <= 0) subtitleSizeFraction() else subtitleSizeFraction() * frame.height / h
    }

    private fun lookNames(look: Look) = when (look) {
        Look.SIZE -> listOf(R.string.size_small, R.string.size_medium, R.string.size_large, R.string.size_extra_large)
        Look.COLOR -> listOf(R.string.color_white, R.string.color_gray, R.string.color_yellow, R.string.color_cyan, R.string.color_cream)
        Look.BACKGROUND -> listOf(R.string.state_on, R.string.state_off)
        Look.POSITION -> listOf(R.string.position_bar, R.string.position_low, R.string.position_standard, R.string.position_high, R.string.position_highest)
    }.map { getString(it) }

    private fun lookIndex(look: Look) = when (look) {
        Look.SIZE -> choiceIndex(SUBTITLE_SIZES, Settings.subtitleSize(this))
        Look.COLOR -> choiceIndex(SUBTITLE_COLORS, Settings.subtitleColorName(this))
        Look.BACKGROUND -> choiceIndex(SUBTITLE_BACKGROUNDS, Settings.subtitleBackground(this))
        Look.POSITION -> choiceIndex(SUBTITLE_POSITIONS, shownPosition())
    }

    /** The saved step, or for a Black Bar this video can't use, the step its subtitles take ([positionShown]). */
    private fun shownPosition(): String {
        val saved = Settings.subtitlePosition(this)
        return placeFor(saved, controlsUp = false)?.let { positionShown(saved, it) } ?: saved
    }

    /** Alder's own setters, as the old Appearance screen called them. */
    private fun applyLook(look: Look, index: Int) {
        when (look) {
            Look.SIZE -> { Settings.setSubtitleSize(this, SUBTITLE_SIZES[index]); applySubtitleSize() }
            Look.COLOR -> { Settings.setSubtitleColor(this, SUBTITLE_COLORS[index]); applySubtitleStyle() }
            Look.BACKGROUND -> { Settings.setSubtitleBackground(this, SUBTITLE_BACKGROUNDS[index]); applySubtitleStyle() }
            Look.POSITION -> { Settings.setSubtitlePosition(this, SUBTITLE_POSITIONS[index]); slideSample() } // the subtitles take it when the controls go
        }
    }

    private fun stepLook(row: AppearanceRow, delta: Int) {
        val index = if (row.look == Look.POSITION) SUBTITLE_POSITIONS.indexOf(nextPosition(shownPosition(),
            blackBarFits(Settings.subtitleSize(this)) && placeFor("bar", controlsUp = false)?.inBar == true))
            else steppedIndex(lookIndex(row.look), delta, row.names.size)
        applyLook(row.look, index)
        paintAppearance(row)
        if (row.look == Look.SIZE) appearanceRows.firstOrNull { it.look == Look.POSITION }?.let { paintAppearance(it) } // a bigger size can leave no room in the bar
    }

    private fun paintAppearance(row: AppearanceRow) {
        row.value.text = row.names[lookIndex(row.look)]
        row.dot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(subtitleColorValue(Settings.subtitleColorName(this@PlayerActivity)))
        }
        paintDotRing(row, row.view.isFocused)
        paintSwitch(row, row.view.isFocused)
    }

    private fun paintSwitch(row: AppearanceRow, focused: Boolean) {
        row.switch?.background = switchFace(Settings.subtitleBackground(this), onWhite = focused)
    }

    /** The dot's ring: a hairline on the dark menu, dark on the white focused row, where a White or Cream dot would vanish. */
    private fun paintDotRing(row: AppearanceRow, focused: Boolean) {
        val dot = row.dot?.background as? GradientDrawable ?: return
        dot.setStroke(dp(1), if (focused) 0x73141414 else GLASS_EDGE)
    }

    /** Unfocused: label, value and arrows are the colour and weight of the language rows' names, at full strength; focused: all dark ink on white. */
    private fun appearanceStyle(row: AppearanceRow, focused: Boolean) {
        row.view.background = if (focused) rounded(0xFFFFFFFF.toInt(), 4) else null
        val ink = if (focused) 0xFF141414.toInt() else 0xFFC4C4C8.toInt()
        row.label.setTextColor(ink)
        row.value.setTextColor(ink)
        row.chevron?.setColorFilter(ink)
        paintDotRing(row, focused)
        paintSwitch(row, focused)
        listOf(row.label, row.value).forEach { it.menuShadow(!focused) }
    }

    /** The Appearance column's width in dp, from the real strings of this language (see [appearanceColumnDp]). */
    private fun appearanceWidthDp(): Int {
        val d = resources.displayMetrics.density
        fun toDp(px: Float) = Math.ceil((px / d).toDouble()).toInt()
        val paint = text("", BODY).paint
        val widestRow = appearanceLooks.maxOf { (look, label) ->
            toDp(paint.measureText(getString(label))) + APPEARANCE_LABEL_GAP + (if (look == Look.COLOR) APPEARANCE_DOT + APPEARANCE_DOT_GAP else 0) +
                toDp(lookNames(look).maxOf { paint.measureText(it) }) +
                // Background's switch and its 8 dp stand where the others' arrow does.
                (if (look == Look.BACKGROUND) 8 + 32 - APPEARANCE_CHEVRON_GAP - APPEARANCE_CHEVRON_GLYPH else 0)
        }
        return appearanceColumnDp(widestRow)
    }

    private fun appearanceRow(look: Look, label: Int): AppearanceRow {
        val names = lookNames(look)
        // The "press to change" cue (mirrors in a right-to-left layout); Background is on/off, so it's Settings' switch (D07).
        val chevron = if (look == Look.BACKGROUND) null else ImageView(this).apply { setImageResource(R.drawable.ic_chevron_end) }
        val switch = if (look == Look.BACKGROUND) View(this) else null
        val value = text("", BODY).apply { maxLines = 1 } // the size and weight of the language rows' names
        val dot = if (look == Look.COLOR) View(this) else null
        val name = text(label, BODY).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textAlignment = View.TEXT_ALIGNMENT_VIEW_START // an Arabic label sits at the pad, not by its value
        }
        // The label takes what the value leaves, from the pad; "dot value ›" ends at the pad on the other side, so the arrows line up.
        // The arrow's glyph has air in its box (5 dp before it, 4 after): the margins take that back.
        val view = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            setPaddingRelative(dp(MENU_ROW_PAD), 0, dp(MENU_ROW_PAD), 0)
            addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(APPEARANCE_LABEL_GAP) })
            dot?.let { addView(it, LinearLayout.LayoutParams(dp(APPEARANCE_DOT), dp(APPEARANCE_DOT)).apply { marginEnd = dp(APPEARANCE_DOT_GAP) }) }
            addView(value, wrap())
            chevron?.let { addView(it, LinearLayout.LayoutParams(dp(APPEARANCE_CHEVRON), dp(APPEARANCE_CHEVRON)).apply {
                marginStart = dp(APPEARANCE_CHEVRON_GAP - APPEARANCE_CHEVRON_AIR_START); marginEnd = -dp(APPEARANCE_CHEVRON_AIR_END)
            }) }
            switch?.let { addView(it, LinearLayout.LayoutParams(dp(32), dp(17)).apply { marginStart = dp(8) }) }
        }
        val row = AppearanceRow(look, view, name, value, chevron, dot, names, switch)
        appearanceStyle(row, false)
        paintAppearance(row)
        view.setOnFocusChangeListener { _, has ->
            appearanceStyle(row, has)
            if (has) previewEnded = false
            if (look == Look.POSITION) dockPosition(has)
            if (has) showSample() else view.post { if (appearanceRows.none { it.view.isFocused }) hideSample(fade = true) }
        }
        view.setOnClickListener { okOnLook(row) } // a touch or a mouse click; OK on the remote is handled in appearanceKey
        view.setOnKeyListener { _, code, ev -> appearanceKey(row, code, ev) }
        return row
    }

    private fun appearanceColumn(): LinearLayout {
        appearanceRows.clear()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(columnHeader(R.string.menu_appearance), LinearLayout.LayoutParams(-1, dp(MENU_HEAD_H)))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appearanceLooks.forEach { (look, label) ->
            val row = appearanceRow(look, label)
            appearanceRows += row
            list.addView(row.view, menuRowParams())
        }
        column.addView(list, LinearLayout.LayoutParams(-1, appearanceRows.size * dp(MENU_ROW_PITCH)))
        return column
    }

    /** Fold the open language list before opening its neighbour, entering Appearance, or returning with Back. */
    private fun foldMore() {
        for (col in listOf(audioColumn, subsColumn)) {
            if (!col.expanded) continue
            col.expanded = false
            col.scroll = 0
            menuBusy = true
            fillColumn(col)
            menuBusy = false
        }
    }

    private fun focusAppearance(index: Int) {
        val row = appearanceRows.getOrNull(index) ?: return
        menuMoving = true
        row.view.requestFocus()
        menuMoving = false
    }

    /** OK on a row whose preview Back ended brings the preview back (Position docks again) without a step; then OK steps the value. */
    private fun okOnLook(row: AppearanceRow) {
        if (!previewEnded) { stepLook(row, 1); return }
        previewEnded = false
        if (row.look == Look.POSITION) dockPosition(true)
        showSample()
    }

    /** OK or Right (Left in right-to-left) steps the value; the other way goes back to the checked subtitle; Up and Down move between the rows. See [appearanceKeyAction]. */
    private fun appearanceKey(row: AppearanceRow, code: Int, ev: KeyEvent): Boolean {
        val index = appearanceRows.indexOf(row)
        val action = appearanceKeyAction(code, isRtl(), index, appearanceRows.lastIndex, ev.repeatCount) ?: return false
        if (ev.action != KeyEvent.ACTION_DOWN) return true
        when (action) {
            AppearanceKey.NEXT_VALUE -> okOnLook(row)
            AppearanceKey.TO_SUBTITLES -> focusRow(subsColumn, checkedIndex(subsColumn))
            AppearanceKey.UP -> focusAppearance(index - 1)
            AppearanceKey.DOWN -> focusAppearance(index + 1)
            AppearanceKey.TO_BUTTON -> focusAudioButton()
            AppearanceKey.NOTHING -> {}
        }
        return true
    }

    /**
     * The sample line, drawn as Alder draws subtitles, centred above the menu; for Position, in two lines at the real place ([placeSample]).
     * The real subtitles hide while it shows, as they did on the old screen.
     */
    private fun showSample() {
        val line = sample ?: SubtitleView(this).also {
            sample = it
            it.useSubtitleAppearance()
            menuLayer.addView(it, 1, FrameLayout.LayoutParams(-1, -1)) // above the dim, under the menu
        }
        line.visibility = View.VISIBLE
        view.subtitleView?.visibility = View.INVISIBLE
        line.animate().cancel() // a pending fade's end action is dropped with it, so a quick Up and Down ends in the right state
        if (previewing) {
            line.translationY = 0f
            sampleMiddle = placeSample(line)
            line.alpha = 0f
            // Half the fade in, when the seek bar and buttons are mostly gone, so the two lines never cross the button row.
            line.animate().alpha(1f).setDuration(FOCUS_MS).setStartDelay(FOCUS_MS / 2)
            return
        }
        if ((menuPanel?.translationY ?: 0f) == 0f) { // between Size, Color and Background: it is already in place
            oneLineSample(line)
            line.animate().alpha(1f).setDuration(FOCUS_MS).setStartDelay(0)
            return
        }
        // Up from Position: the preview fades out where it is, then the one-line sample fades in above the menu as its glide back (ENTER_MS)
        // ends, so the rows never pass through it. Delays scale with the animator setting: instant with animations off.
        line.animate().alpha(0f).setDuration(FOCUS_MS).setStartDelay(0).withEndAction {
            if (sample !== line) return@withEndAction // the menu closed meanwhile
            oneLineSample(line)
            line.animate().alpha(1f).setDuration(FOCUS_MS).setStartDelay(ENTER_MS - FOCUS_MS)
        }
    }

    /** The Size, Color and Background sample: one line, centred above the menu. */
    private fun oneLineSample(line: SubtitleView) {
        line.translationY = 0f
        line.setPadding(0, 0, 0, 0)
        line.setFractionalTextSize(sampleFraction())
        line.setCues(listOf(Cue.Builder().setText(getString(R.string.appearance_sample)).build()))
        placeMenuCaptions()
    }

    /**
     * Position: the sample where the subtitles will be once the controls go, by the live captions' own [captionPlace] (controls hidden) and
     * [barCues], so the preview is the real place. The sample spans the whole player; the live captions' picture-relative size and place are
     * turned into its terms. Returns the block's middle.
     */
    private fun placeSample(line: SubtitleView): Float {
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return 0f
        val place = placeFor(Settings.subtitlePosition(this), controlsUp = false) ?: return 0f
        val h = view.height.toFloat()
        val margin = if (place.inBar) dp(CAPTION_BAR_MARGIN) else 0
        val cues = listOf(Cue.Builder().setText(twoLines(getString(R.string.appearance_sample))).build())
        line.setPadding(0, 0, 0, margin)
        line.setFractionalTextSize(sampleFraction(margin))
        if (place.inBar) {
            line.setCues(barCues(cues))
            return barLine * (h - margin)
        }
        val bottom = frame.bottom - place.fraction * frame.height
        line.setBottomPaddingFraction((h - bottom) / h)
        line.setCues(cues)
        val metrics = captionPaint.fontMetricsInt // placeFor sized it: two lines as Media3 lays them out
        return bottom - (metrics.bottom - metrics.top + metrics.descent - metrics.ascent) / 2f
    }

    /** A Position step while it has focus: the sample slides from where it was to the new place. */
    private fun slideSample() {
        val line = sample?.takeIf { previewing } ?: return
        val from = sampleMiddle + line.translationY
        sampleMiddle = placeSample(line)
        line.translationY = from - sampleMiddle
        line.enter().translationY(0f).setStartDelay(0)
    }

    /**
     * Position gains or loses focus: the dim, the paused shade, the controls (scrim, seek bar, buttons) and the menu but this row fade, and
     * the row glides to a dock at the top centre, in the picture ([placeDock]). Every view animates from where it is, so a quick Up and Down
     * never leaves the menu half faded. [controlsGoing]: the controls are hiding (Up Next, Still Watching), so their views stay faded instead
     * of rising while their parent fades out; [showControls] restores them.
     */
    private fun dockPosition(on: Boolean, controlsGoing: Boolean = false) {
        if (previewing == on) return
        previewing = on
        val panel = menuPanel ?: return
        val row = appearanceRows.firstOrNull { it.look == Look.POSITION }?.view ?: return
        val list = row.parent as? ViewGroup ?: return
        val column = list.parent as? ViewGroup ?: return
        val to = if (on) 0f else 1f
        pausedShade.animate().alpha(to).setDuration(FOCUS_MS) // the preview shows the real picture, paused or not
        if (!controlsGoing) fadeControls(to)
        if (!menuOpen) return // the menu is closing: the docked row fades out with it, nothing in it comes back first
        menuDim?.animate()?.alpha(to)?.setDuration(FOCUS_MS)
        for (i in 0 until panel.childCount) panel.getChildAt(i).takeIf { it !== column }?.animate()?.alpha(to)?.setDuration(FOCUS_MS)
        for (i in 0 until column.childCount) column.getChildAt(i).takeIf { it !== list }?.animate()?.alpha(to)?.setDuration(FOCUS_MS)
        for (i in 0 until list.childCount) list.getChildAt(i).takeIf { it !== row }?.animate()?.alpha(to)?.setDuration(FOCUS_MS)
        if (on) placeDock(animate = true) else {
            panel.enter().translationX(0f).translationY(0f)
            edgeLine?.animate()?.alpha(0f)?.setDuration(FOCUS_MS)
        }
    }

    /** The controls' own views (scrims, seek bar, buttons) to [alpha]; the menu and pop-up layers keep theirs. [animate] false sets it at once. */
    private fun fadeControls(alpha: Float, animate: Boolean = true) {
        for (i in 0 until controls.childCount) controls.getChildAt(i).takeIf { it !== menuLayer && it !== infoLayer }?.let {
            if (animate) it.animate().alpha(alpha).setDuration(FOCUS_MS) else { it.animate().cancel(); it.alpha = alpha }
        }
    }

    /**
     * The docked row's place, the top centre in the picture, from the panel's and the picture's layout now; and the hairline at the picture's
     * bottom edge, when it has a bar ([CAPTION_MIN_BAR] or more). [animate] false: set at once, for a re-layout while docked.
     */
    private fun placeDock(animate: Boolean) {
        val panel = menuPanel ?: return
        val row = appearanceRows.firstOrNull { it.look == Look.POSITION }?.view ?: return
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
        var x = 0
        var y = 0
        var v: View = row
        while (v !== panel) { x += v.left; y += v.top; v = v.parent as? View ?: return }
        val top = maxOf(dp(POSITION_DOCK_TOP), frame.top + dp(MENU_ROW_PAD))
        val tx = (menuLayer.width - row.width) / 2f - panel.left - x
        val ty = (top - panel.top - y).toFloat()
        if (animate) panel.enter().translationX(tx).translationY(ty)
        else { panel.animate().cancel(); panel.translationX = tx; panel.translationY = ty }
        val bar = view.height - frame.bottom >= dp(CAPTION_MIN_BAR)
        if (!bar && edgeLine == null) return
        val edge = edgeLine ?: View(this).apply { setBackgroundColor(0x59FFFFFF); alpha = 0f }.also {
            edgeLine = it
            menuLayer.addView(it, 1, FrameLayout.LayoutParams(-1, dp(1), Gravity.TOP)) // above the dim, under the menu
        }
        edge.translationY = (frame.bottom - dp(1) / 2).toFloat() // whole pixels: crisp at 1 dp = 1 px too
        edge.animate().alpha(if (bar) 1f else 0f).setDuration(FOCUS_MS)
    }

    /** The picture or the panel changed while Position is docked: the dock, the hairline, the sample and the row's step follow. */
    private fun refreshPreview() {
        if (!previewing) return
        placeDock(animate = false)
        sample?.let { sampleMiddle = placeSample(it) }
        appearanceRows.firstOrNull { it.look == Look.POSITION }?.let { paintAppearance(it) }
    }

    private fun placeMenuCaptions() {
        val screen = (menuLayer.parent as View).height
        if (screen <= 0) return
        val panel = menuPanel?.layoutParams as? FrameLayout.LayoutParams ?: return
        val top = screen - panel.bottomMargin - panel.height
        sample?.takeIf { !previewing }?.let { line ->
            val bottom = menuCaptionBottomPx(top, dp(MENU_SAMPLE_GAP))
            line.setBottomPaddingFraction((screen - bottom).toFloat() / screen)
        }
        captionsAbove(top, screen)
    }

    /** The live subtitles end 12 dp over [top] (an open menu's or the Info pop-up's), on the [screen] px tall player. */
    private fun captionsAbove(top: Int, screen: Int) {
        // Live captions are inside the centred video frame, which can be letterboxed.
        view.subtitleView?.let { captions ->
            val bottom = menuCaptionBottomPx(top, dp(12))
            val height = captions.height
            if (height > 0) captions.setBottomPaddingFraction(((screen + height) / 2f - bottom).div(height).coerceIn(0f, 1f))
        }
    }

    /** Focus left Appearance or the menu closed: the sample goes and the real subtitles come back. */
    private fun hideSample(fade: Boolean = false) {
        val line = sample
        if (fade && line != null) { // focus left Appearance (Left, Back, Down): it fades out where it is, then goes
            line.animate().alpha(0f).setDuration(FOCUS_MS).setStartDelay(0).withEndAction { if (sample === line) hideSample() }
            return
        }
        sample?.let { it.animate().cancel(); menuLayer.removeView(it) } // cancelling drops a pending fade's end action with it
        sample = null
        view.subtitleView?.visibility = View.VISIBLE
    }

    /** Whatever panel is open goes away (an error, up next or still watching takes the screen). */
    private fun closePanels() {
        closeMenu(restartHide = false)
        hideInfo(restartHide = false)
    }

    // ----- Info -----

    private fun infoLogo() = meta?.logo ?: intent.getStringExtra("logo") ?: Images.logoFor(metaId)

    private fun loadInfoLogo(url: String?) = Images.load(url, playerLogo, Images.TITLE_LOGO_PX, urgent = true,
        look = Images.trimmedLogo, keep = true, failed = {
            playerLogo.visibility = View.GONE; topName.visibility = View.VISIBLE
        }) {
        (playerLogo.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let(::showInfoLogo)
    }

    private fun showInfoLogo(art: Bitmap) {
        // A logo too dim for the picture gives way to the white name. Images.trimmedLogo checked it at decode.
        val dark = Images.darkLogo(art)
        playerLogo.visibility = if (dark) View.GONE else View.VISIBLE; topName.visibility = if (dark) View.VISIBLE else View.GONE
    }

    /** The pop-up: logo, episode, plot and the technical chips, from what the player already has. Nothing is asked for. */
    private fun showInfo() {
        if (isTrailer || !shown) return
        val refresh = infoOpen
        infoOpen = true
        room?.sync() // a recap card closes for good
        closeSkip(passOn = false, instant = true) // not over the opening pop-up; back when it closes
        main.removeCallbacks(hideTask)
        armPanelIdle()
        val m = meta
        val logo = infoLogo()
        if (logo != infoLogoUrl) { infoLogoUrl = logo; loadInfoLogo(logo) }
        topName.text = m?.name?.takeIf { it.isNotBlank() } ?: intent.getStringExtra("name").orEmpty()

        if (!refresh) infoLayer.animate().cancel()
        infoLayer.removeAllViews()
        val stack = column(Gravity.START)
        val box = FrameLayout(this).apply { clipChildren = false }
        (playerLogo.parent as? ViewGroup)?.removeView(playerLogo)
        (topName.parent as? ViewGroup)?.removeView(topName)
        box.addView(playerLogo, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        box.addView(topName, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        stack.addView(box, LinearLayout.LayoutParams(dp(560), -2))
        // Each row sits infoGap() under the row above it that is showing, so a missing row leaves no gap.
        var above = InfoRow.LOGO
        fun place(row: InfoRow, view: View, width: Int = -2) {
            stack.addView(view, LinearLayout.LayoutParams(width, -2).apply { topMargin = dp(infoGap(above, row)) })
            above = row
        }
        // ChadFlix (owner): a show's pop-up says which episode is playing and how much of its season is left, "S2 E7  ·  Chikhai
        // Bardo  •  3 Episodes Left"; no rating, year or time left for shows or films ("Ends at" is the one time).
        val playing = m?.videos?.firstOrNull { it.id == videoId }
        infoEpisode(playing, intent.getStringExtra("episode"), this@PlayerActivity::episodeCode)?.let { name ->
            val line = text(name, BODY, color = TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            episodesLeft(playing, m?.videos)?.let { n ->
                val tail = if (n == 0) getString(R.string.info_season_finale) else resources.getQuantityString(R.plurals.info_episodes_left, n, n)
                // Only the name is cut, so the count always shows (Large text, long names). The dot in the soft white, the count gold (owner).
                val room = dp(560) - line.totalPaddingLeft - line.totalPaddingRight - line.paint.measureText(HomeStyle.SEP + tail)
                line.text = android.text.SpannableStringBuilder(TextUtils.ellipsize(name, line.paint, room, TextUtils.TruncateAt.END))
                    .append(HomeStyle.SEP, android.text.style.ForegroundColorSpan(0xB3FFFFFF.toInt()), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    .append(tail, android.text.style.ForegroundColorSpan(TUNGSTEN), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            place(InfoRow.EPISODE, line, dp(560))
        }
        // In another language the show's plot: the player keeps the episodes' plots in English (it reads no season answers).
        infoPlot(playing?.overview?.takeUnless { Tmdb.translates }, m?.description)?.let { plot ->
            place(InfoRow.PLOT, plotText(plot, BODY).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, dp(560))
        }
        if (shownBadges.isNotEmpty()) {
            val chips = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            shownBadges.forEachIndexed { i, b -> // Alder's own badges, Dolby and DTS marks included (owner)
                chips.addView(badgeView(b), LinearLayout.LayoutParams(-2, dp(INFO_META_H)).apply { if (i > 0) marginStart = dp(INFO_BADGE_GAP) })
            }
            place(InfoRow.BADGES, chips)
        }
        infoLayer.addView(stack, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = dp(PAD); bottomMargin = dp(DOCK_INFO_BOTTOM)
        })
        // The subtitles go over it, as over an open menu, so its words never run under theirs.
        val height = screen.height
        if (height > 0) {
            stack.measure(View.MeasureSpec.makeMeasureSpec(screen.width, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
            captionsAbove(height - dp(DOCK_INFO_BOTTOM) - stack.measuredHeight, height)
            room?.subtitlesMoved()
        }
        if (refresh) return
        infoLayer.alpha = 0f
        infoLayer.visibility = View.VISIBLE
        infoLayer.enter().alpha(1f)
        // Only the picture dims, 0.72 black, under the controls.
        val shade = infoShade ?: View(this).apply { setBackgroundColor(0xB8000000.toInt()); alpha = 0f }.also {
            infoShade = it
            screen.addView(it, screen.indexOfChild(controls), FrameLayout.LayoutParams(-1, -1))
        }
        shade.animate().cancel()
        shade.visibility = View.VISIBLE
        shade.enter().alpha(1f)
    }

    private fun hideInfo(restartHide: Boolean = true) {
        if (!infoOpen) return
        infoOpen = false
        armPanelIdle()
        main.removeCallbacks(dwellInfo)
        infoLayer.exit().alpha(0f).withEndAction {
            if (!infoOpen) { infoLayer.removeAllViews(); infoLayer.visibility = View.GONE; panelGone() }
        }
        infoShade?.let { shade -> shade.exit().alpha(0f).withEndAction { if (!infoOpen) shade.visibility = View.GONE } }
        if (restartHide && shown) showControls(null)
    }

    /** Sets subtitle delay in milliseconds live on the renderer without reloading playback. */
    private fun setSubtitleDelay(newDelay: Long) {
        val oldDelay = subDelay
        subDelay = newDelay
        textRenderer?.offsetUs = subDelay * 1000L
        // A seek to the same second drops cues already queued for the old timing. Only where the file can seek: ExoPlayer
        // takes any seek in a file it can't seek as a seek to 0:00, so Right (subtitle later) restarted the film, which
        // the 1.2 fix (canSeek) had stopped for scrubbing.
        if (subDelay > oldDelay && player.isCurrentMediaItemSeekable) {
            roomPlayback?.tracksChanged()
            player.seekTo(player.currentPosition)
        }
    }

    private fun isAddonSub(g: Tracks.Group) = g.type == C.TRACK_TYPE_TEXT && g.getTrackFormat(0).id?.contains(ADDON_SUB) == true

    /** A track's name: its language, or "Track N" ([position] is its place in its column). The file's own label is never used: uploaders put release group names there. */
    private fun trackName(f: Format, position: Int): String =
        Languages.code(f.language)?.let(Languages::name)
            ?: getString(R.string.track_number, trackNumber(position))

    /** The short word for a commentary, description, forced or SDH track, from the track's flags; "" for the rest. */
    private fun roleWord(audio: Boolean, f: Format): String = when (trackRole(audio, f.selectionFlags, f.roleFlags, f.label)) {
        TrackRole.COMMENTARY -> getString(R.string.role_commentary)
        TrackRole.DESCRIPTIVE -> getString(R.string.role_descriptive)
        TrackRole.FORCED -> getString(R.string.role_forced)
        TrackRole.SDH -> getString(R.string.role_sdh)
        null -> ""
    }

    /** An audio track's codec and channels, "Dolby Digital 5.1", or "". See [audioFormatText]. */
    private fun audioFormat(f: Format): String = audioFormatText(when (f.sampleMimeType) {
        MimeTypes.AUDIO_AC3 -> "Dolby Digital"
        MimeTypes.AUDIO_E_AC3 -> "Dolby Digital Plus"
        MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
        MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
        MimeTypes.AUDIO_DTS_X -> "DTS:X"
        MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        else -> null
    }, f.sampleMimeType, f.label, when (f.channelCount) {
        1 -> getString(R.string.audio_mono); 2 -> getString(R.string.audio_stereo); 6 -> "5.1"; 8 -> "7.1"
        Format.NO_VALUE -> null; else -> getString(R.string.audio_channels, f.channelCount)
    })

    private fun timing(delay: Long) = formatTiming(delay, getString(R.string.timing_on_time),
        getString(R.string.timing_earlier), getString(R.string.timing_later))

    /**
     * ChadFlix: always Fit now (the owner removed Picture). Kept as Alder wrote it, for easy merges: under Zoom the
     * subtitles would move onto the screen itself; Fit keeps them inside the video's frame.
     */
    private fun applyPictureFit(inBar: Boolean = false) {
        val fit = "fit" // ChadFlix: Picture is gone from the player (owner), so a Zoom or Stretch saved before can't stick
        view.resizeMode = resizeModeFor(fit)
        val subs = view.subtitleView ?: return
        val frame = view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame) ?: return
        val home: ViewGroup = if (fit == "zoom" || inBar) view else frame // ChadFlix: Black Bar draws on the whole player, as Zoom did
        if (subs.parent === home) return
        (subs.parent as? ViewGroup)?.removeView(subs)
        val at = if (home === view) view.indexOfChild(frame) + 1
            else frame.indexOfChild(frame.findViewById(androidx.media3.ui.R.id.exo_buffering)).takeIf { it >= 0 } ?: frame.childCount
        home.addView(subs, at, FrameLayout.LayoutParams(-1, -1))
    }

    // ----- Subtitle Position -----
    private var captionsInBar = false // Black Bar, a bar to use, and no controls: the subtitles draw on the whole player
    private var barLine = 0f // there, the middle of the bar, the picture's top and its height, as fractions of the subtitles' height
    private var barPicTop = 0f
    private var barPicScale = 1f
    private var barLines = 2 // lines the bar holds; a cue with more goes wholly into the picture, its bottom at barPicLine
    private var barPicLine = 0f
    private val captionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG) // Media3's painter's, at its size, default face
    private var barTextWidth = 0f // the width the painter wraps a cue's text to in the bar, less 10% for word wrap, bold and italic
    /** A range's width over the subtitles' line as the painter wraps it now, including the React tray's padding. */
    private val captionShare = { text: CharSequence, start: Int, end: Int ->
        val subs = view.subtitleView
        val line = if (subs == null) 0 else subs.width - subs.paddingLeft - subs.paddingRight - 2 * (captionPaint.textSize * 0.125f + 0.5f).toInt()
        if (line > 0) captionPaint.measureText(text, start, end) / line else Float.MAX_VALUE // placeFor sized it
    }
    private var captionMeasure: LineShare? = null

    /** Puts the subtitles where Subtitle Position, the picture's bars and the controls say ([captionPlace]). Runs when one of those changes, not per cue. */
    /** A menu or Info has faded out: the subtitles back, unless the controls are still fading too (their own end places them). */
    private fun panelGone() { if (shown || controls.visibility != View.VISIBLE) placeCaptions() }

    private fun placeCaptions() {
        captionMeasure = null
        val subs = view.subtitleView ?: return
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
        val margin = dp(CAPTION_BAR_MARGIN)
        val place = placeFor(Settings.subtitlePosition(this), shown) ?: return
        captionsInBar = place.inBar
        captionFoot = if (place.inBar) 0f else place.fraction
        if (place.inBar) {
            barPicScale = frame.height / (view.height - margin).toFloat()
        } else {
            barPicScale = 1f
            // An open menu or Info puts them above itself, and they stay there until it has faded out, never crossing it.
            if (menuLayer.visibility != View.VISIBLE && infoLayer.visibility != View.VISIBLE) { footSet = place.fraction; subs.setBottomPaddingFraction(place.fraction) }
        }
        applyPictureFit(place.inBar)
        subs.setPadding(subs.paddingLeft, 0, subs.paddingRight, if (place.inBar) margin else 0)
        placeBeside()
        applySubtitleSize()
        captionMeasure = captionShare
        showCues(player.currentCues.cues)
        room?.subtitlesMoved() // chat and reactions keep clear of where the subtitles now are
    }

    /** Watch Party (owner 2026-12-18): the side the subtitles keep clear of while chat shows ([subsBesideChat]), 0 never... */
    private var subsAside = 0
    private val captionCues = CaptionCues()
    private val subsBeside get() = captionCues.beside

    /** New cues (PlayerView has just given them to the subtitles as they are): beside the chat if it shows, and what is up moves. */
    private fun cuesCame(cues: List<Cue>) {
        showCues(cues, fromPlayer = true)
        room?.subtitlesMoved() // a taller or file-placed cue: what is up moves or goes, nothing else is rebuilt
    }

    /** The React tray over the buttons: the caption feet it needs, px down the player (0 else), and where Position put them. */
    private var trayFoot = 0
    private var captionFoot = 0f
    private var footSet = 0f // the padding last given to the subtitles by these two: Media3 redraws on every set

    /**
     * While the React tray stands alone the subtitles end 16 px left of it, as Skip Intro does ([placeSkip]), and start 96 px in, as
     * the dock does; the box changes in one step as the tray rises (no slide, as Hide Chat's). Over the buttons they are already
     * above it: they keep their width, so nothing re-wraps, and only their feet clear its top. Only on the room's events and the
     * controls' coming and going; never per frame. True when it changed.
     */
    private fun placeBeside(): Boolean {
        val subs = view.subtitleView ?: return false
        val home = subs.parent as? View ?: return false
        var left = 0
        var right = 0
        var foot = 0
        if (room?.trayAt(trayBox) == true && home.width > 0) {
            if (shown && room?.trayUp == true) foot = trayBox.top - dp(4)
            else {
                home.getLocationInWindow(spot); view.getLocationInWindow(spotFrom)
                val x = spot[0] - spotFrom[0]
                left = (dp(48) - x).coerceIn(0, home.width)
                right = (view.width - trayBox.left + dp(8) - (view.width - x - home.width)).coerceIn(0, home.width - left)
            }
        }
        val moved = foot != trayFoot
        trayFoot = foot
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
        // An open menu or Info places them itself.
        if (captionFoot > 0f && frame != null && frame.height > 0 && menuLayer.visibility != View.VISIBLE && infoLayer.visibility != View.VISIBLE) {
            val up = maxOf(captionFoot, if (foot > 0) (frame.bottom - foot) / frame.height.toFloat() else 0f)
            if (up != footSet) { footSet = up; subs.setBottomPaddingFraction(up) }
        }
        if (subs.paddingLeft == left && subs.paddingRight == right) return moved
        subs.setPadding(left, subs.paddingTop, right, subs.paddingBottom)
        return true
    }
    private val spot = IntArray(2)
    private val spotFrom = IntArray(2)

    /** Watch Party: the lowest point of the room's pill row and the chip under its faces ([RoomPlayLayer.topClear]), 0 with neither. */
    private var cuesClear = 0

    /** Recompute breaks from the file after choosing the chat side and applying any tray padding, before counting bar lines. */
    private fun showCues(cues: List<Cue>, fromPlayer: Boolean = false) {
        val lines = captionCues.display(cues, if (room?.chatUp == true) subsAside else 0, captionMeasure)
        if (fromPlayer && lines === cues && !captionsInBar && cuesClear == 0 && cuesLift == 0 && trayFoot == 0 && subsAside == 0 && subsBeside == 0) return
        view.subtitleView?.setCues(lifted(lowered(besideCues(if (captionsInBar) barCues(lines) else lines))))
    }

    /**
     * Watch Party, a guest's timeline alone (owner TV check 2026-12-19): the cues the file places at the foot (a line counted from
     * the bottom, or a fraction in the lower half) move up together, so the lowest ends at [cuesLift], each keeping its anchor and
     * their spacing. The React tray over the buttons lifts them the same way ([trayFoot]). Ordinary cues already sit the controls'
     * [CONTROLS_CAPTION_PADDING] up; nothing moves with nothing in the way. Once per cue.
     */
    private fun lifted(cues: List<Cue>): List<Cue> {
        val subs = view.subtitleView
        val lift = if (trayFoot > 0 && (cuesLift <= 0 || trayFoot < cuesLift)) trayFoot else cuesLift
        if (lift <= 0 || cues.isEmpty() || subs == null) return cues
        val box = subs.height - subs.paddingTop - subs.paddingBottom
        if (box <= 0) return cues
        subs.getLocationInWindow(spot); view.getLocationInWindow(spotFrom)
        val clear = (lift - (spot[1] - spotFrom[1]) - subs.paddingTop) / box.toFloat()
        if (clear <= 0.5f) return cues
        captionPaint.getFontMetricsInt(cueMetrics) // placeFor sized it
        val firstLine = cueMetrics.bottom - cueMetrics.top
        val step = cueMetrics.descent - cueMetrics.ascent
        // Where a foot-placed cue ends, as a fraction of the box (as Media3 lays it out, never below it); NaN for any other.
        fun footOf(cue: Cue): Float {
            if (cue.line == Cue.DIMEN_UNSET || cue.verticalType != Cue.TYPE_UNSET) return Float.NaN
            val tall = if (cue.bitmap != null) maxOf(cue.bitmapHeight, 0f)
                else (firstLine + (shownLinesAt(cue, 0.9f * (subs.width - subs.paddingLeft - subs.paddingRight)) - 1) * step) / box.toFloat()
            val foot = if (cue.lineType == Cue.LINE_TYPE_FRACTION)
                cue.line + tall * when (cue.lineAnchor) { Cue.ANCHOR_TYPE_END -> 0f; Cue.ANCHOR_TYPE_MIDDLE -> 0.5f; else -> 1f }
                else if (cue.line < 0f) 1f + (cue.line + 1f) * firstLine / box else cue.line * firstLine / box + tall
            return if (foot < 0.5f) Float.NaN else minOf(foot, 1f)
        }
        var lowest = 0f
        for (cue in cues) footOf(cue).let { if (it > lowest) lowest = it } // NaN never is
        if (lowest <= clear) return cues
        val by = lowest - clear
        val out = cues.toMutableList()
        for (i in cues.indices) {
            val cue = cues[i]
            val foot = footOf(cue)
            if (foot.isNaN()) continue
            out[i] = if (cue.lineType == Cue.LINE_TYPE_FRACTION) cue.buildUpon().setLine(cue.line - by, Cue.LINE_TYPE_FRACTION).build()
                else cue.buildUpon().setLine(foot - by, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build()
        }
        return out
    }

    /**
     * Rule (c), "centre unless touching" (owner 2026-12-18): with [subsBeside], each cue at the foot (not one the file puts at the
     * top, nor vertical text) stays where the normal player puts it unless that reaches into the zone from [SUBS_BESIDE_NEAR] off
     * the chat's side to [SUBS_BESIDE_FAR] off the other; then it wraps in the zone and is centred on the screen as far as the zone
     * allows (by just enough to clear it while the box is the full width), the lines of one cue centred on each other. While the React
     * tray has moved the box's middle off the screen's, every centred cue goes to the screen's middle as far as the zone allows, not
     * only one that reaches out. A picture cue moves the same way, smaller only if wider than the zone. Without it, tells the room
     * whether the cues up now reach into that zone's chat side ([RoomPlayLayer.subsTouch]). Once per cue: one StaticLayout for a
     * cue that moves, none per frame.
     */
    private fun besideCues(cues: List<Cue>): List<Cue> {
        val side = if (subsBeside != 0) subsBeside else subsAside
        val subs = view.subtitleView
        val home = subs?.parent as? View
        var touching: MutableList<Cue>? = null // the cues up that reach into the zone, as the normal player has them
        var out: MutableList<Cue>? = null // a copy once one moves
        val box = if (subs == null) 0 else subs.height - subs.paddingTop - subs.paddingBottom
        if (side != 0 && cues.isNotEmpty() && subs != null && home != null && home.width > 0 && box > 0) {
            home.getLocationInWindow(spot); view.getLocationInWindow(spotFrom)
            val x = spot[0] - spotFrom[0] + subs.paddingLeft // the subtitles' own left, in the player
            val inner = subs.width - subs.paddingLeft - subs.paddingRight
            val lo = (dp(if (side < 0) SUBS_BESIDE_NEAR else SUBS_BESIDE_FAR) - x).coerceIn(0, inner)
            val hi = (view.width - dp(if (side < 0) SUBS_BESIDE_FAR else SUBS_BESIDE_NEAR) - x).coerceIn(lo, inner)
            subs.getLocationInWindow(spot)
            val reach = (view.height - dp(SUBS_BESIDE_TOP) - (spot[1] - spotFrom[1]) - subs.paddingTop) / box.toFloat() // the chat window's top
            captionPaint.getFontMetricsInt(cueMetrics) // placeFor sized it
            for (i in cues.indices) {
                val moved = besideCue(cues[i], inner, lo, hi, reach, box, view.width / 2f - x, place = subsBeside != 0) ?: continue
                if (subsBeside == 0) (touching ?: ArrayList<Cue>(2).also { touching = it }) += moved
                else (out ?: cues.toMutableList().also { out = it })[i] = moved
            }
        }
        room?.let { r ->
            r.subsTouch = touching != null
            r.touchTop = touching?.let { captionTop(1, it) } // where their words start: the chat rises over these only ([RoomPlayLayer.liftChat])
        }
        return out ?: cues
    }

    /** [cue] moved into the zone [lo]..[hi] of the subtitles' [inner] px by rule (c) ([besideCues]), or [cue] itself when only asked
     *  whether it reaches out of it ([place] false); null when it does not, or is not in the chat's way: one the file places (a
     *  sign) whose foot is above the chat window's top, [reach] of the subtitles' [box] px, stays as the file has it. */
    private fun besideCue(cue: Cue, inner: Int, lo: Int, hi: Int, reach: Float, box: Int, screenMid: Float, place: Boolean): Cue? {
        if (cue.verticalType != Cue.TYPE_UNSET) return null
        if (cue.line != Cue.DIMEN_UNSET) {
            if (cue.lineType != Cue.LINE_TYPE_FRACTION) { if (cue.line >= 0f) return null } // lines counted from the top
            else {
                val tall = when {
                    cue.bitmap != null -> maxOf(cue.bitmapHeight, 0f)
                    else -> (cueMetrics.bottom - cueMetrics.top + (shownLinesAt(cue, inner * 0.9f) - 1) * (cueMetrics.descent - cueMetrics.ascent)) / box.toFloat()
                }
                val foot = cue.line + tall * when (cue.lineAnchor) { Cue.ANCHOR_TYPE_END -> 0f; Cue.ANCHOR_TYPE_MIDDLE -> 0.5f; else -> 1f }
                if (foot < reach) return null
            }
        }
        // The tray has moved the box's middle off the screen's: a centred cue goes to the screen's middle as far as the zone allows
        // even when it does not reach out (Bottom Right, a short cue), so cues do not sit in two places. Only when placing.
        val shifted = place && Math.abs(screenMid - inner / 2f) >= 1f
        fun leftOf(width: Float, at: Float, anchor: Int) =
            if (at == Cue.DIMEN_UNSET) (inner - width) / 2 else at * inner - width * when (anchor) { Cue.ANCHOR_TYPE_END -> 1f; Cue.ANCHOR_TYPE_MIDDLE -> 0.5f; else -> 0f }
        if (cue.bitmap != null) { // a picture (PGS): as Media3 places it, its own width of the subtitles' width
            if (cue.size == Cue.DIMEN_UNSET || cue.position == Cue.DIMEN_UNSET) return null
            val width = cue.size * inner
            val left = leftOf(width, cue.position, cue.positionAnchor)
            val centred = Math.abs(left + width / 2 - inner / 2f) < 1f // its middle the box's: centred on the screen, as text is
            if (left >= lo && left + width <= hi && !(shifted && centred)) return null
            if (!place) return cue
            val fit = minOf(width, (hi - lo).toFloat())
            val scale = fit / width
            val l = ((if (centred) screenMid else left + width / 2) - fit / 2).coerceIn(lo.toFloat(), hi - fit)
            return cue.buildUpon().setPosition(l / inner).setPositionAnchor(Cue.ANCHOR_TYPE_START).setSize(fit / inner).apply {
                if (cue.bitmapHeight != Cue.DIMEN_UNSET) { // the same shape, its foot where it was
                    setBitmapHeight(cue.bitmapHeight * scale)
                    if (cue.lineType == Cue.LINE_TYPE_FRACTION && cue.lineAnchor != Cue.ANCHOR_TYPE_END)
                        setLine(cue.line + cue.bitmapHeight * (1 - scale) / if (cue.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE) 2 else 1, cue.lineType)
                }
            }.build()
        }
        val text = cue.text ?: return null
        val pad = 2 * (captionPaint.textSize * 0.125f + 0.5f).toInt() // the painter's padding each side
        val wrap = if (cue.size == Cue.DIMEN_UNSET) inner - pad.toFloat() else (inner - pad) * cue.size
        // Its widest line as the normal player lays it out: a line longer than the wrap counts as reaching out.
        var widest = 0f
        var start = 0
        for (i in 0..text.length) if (i == text.length || text[i] == '\n') { widest = maxOf(widest, captionPaint.measureText(text, start, i)); start = i + 1 }
        val own = (if (cue.size == Cue.DIMEN_UNSET) widest else wrap) + pad // the box Media3 gives it; the words centred in it
        val mid = leftOf(own, cue.position, cue.positionAnchor) + own / 2
        val centred = cue.position == Cue.DIMEN_UNSET || cue.position == 0.5f && cue.positionAnchor == Cue.ANCHOR_TYPE_MIDDLE
        if (widest <= wrap && mid - (widest + pad) / 2 >= lo && mid + (widest + pad) / 2 <= hi && !(shifted && centred)) return null
        if (!place) return cue
        val layout = android.text.StaticLayout(text, captionPaint, minOf(wrap, (hi - lo - pad).toFloat()).toInt().coerceAtLeast(1),
            android.text.Layout.Alignment.ALIGN_CENTER, 1f, 0f, true)
        var w = 0f
        for (i in 0 until layout.lineCount) w = maxOf(w, layout.getLineMax(i)) // its words, not the space or line break after them
        val box = Math.ceil(w.toDouble()).toFloat() + 2 // the painter's own wrap a hair wider: the same lines
        val half = (box + pad) / 2
        // A centred cue that moves is centred on the screen ([screenMid]) as far as the zone allows, on its wrapped width: with the
        // tray open the subtitles' own box is narrower, and its middle is not the screen's.
        val aim = if (centred) screenMid else mid
        val centre = aim.coerceIn(lo + half, maxOf(lo + half, hi - half))
        return cue.buildUpon().setPosition(centre / inner).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE).setSize(box / (inner - pad)).build()
    }

    /**
     * Watch Party: the cues the file places at the top (a line from the top, or a fraction above the middle) move down together, so
     * the highest starts 16 px under [cuesClear] and the others keep their spacing below it, each keeping its anchor; ordinary and
     * bottom-placed cues stay. Nothing moves with nothing at the top. Once per cue.
     */
    private fun lowered(cues: List<Cue>): List<Cue> {
        val subs = view.subtitleView
        if (cuesClear <= 0 || cues.isEmpty() || subs == null) return cues
        val box = subs.height - subs.paddingTop - subs.paddingBottom
        if (box <= 0) return cues
        subs.getLocationInWindow(spot); view.getLocationInWindow(spotFrom)
        val clear = (cuesClear + dp(8) - (spot[1] - spotFrom[1]) - subs.paddingTop) / box.toFloat()
        if (clear <= 0f) return cues
        captionPaint.getFontMetricsInt(cueMetrics) // placeFor sized it
        val firstLine = cueMetrics.bottom - cueMetrics.top
        val step = cueMetrics.descent - cueMetrics.ascent
        // Where a top-placed cue starts, as a fraction of the box; NaN for any other.
        fun topOf(cue: Cue): Float {
            if (cue.line == Cue.DIMEN_UNSET || cue.verticalType != Cue.TYPE_UNSET) return Float.NaN
            val fraction = cue.lineType == Cue.LINE_TYPE_FRACTION
            if (if (fraction) cue.line >= 0.5f else cue.line < 0f) return Float.NaN // placed at the foot
            if (!fraction) return cue.line * step / box
            val tall = when {
                cue.lineAnchor == Cue.ANCHOR_TYPE_START -> 0f
                cue.bitmap != null -> maxOf(cue.bitmapHeight, 0f)
                else -> (firstLine + (shownLinesAt(cue, 0.9f * (subs.width - subs.paddingLeft - subs.paddingRight)) - 1) * step) / box.toFloat()
            }
            return cue.line - if (cue.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE) tall / 2 else tall
        }
        var highest = Float.MAX_VALUE
        for (cue in cues) topOf(cue).let { if (it < highest) highest = it } // NaN never is
        if (highest >= clear) return cues
        val by = clear - highest
        val out = cues.toMutableList()
        for (i in cues.indices) {
            val cue = cues[i]
            val top = topOf(cue)
            if (top.isNaN()) continue
            out[i] = if (cue.lineType == Cue.LINE_TYPE_FRACTION) cue.buildUpon().setLine(cue.line + by, Cue.LINE_TYPE_FRACTION).build()
                else cue.buildUpon().setLine(top + by, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()
        }
        return out
    }
    private val cueMetrics = Paint.FontMetricsInt()

    /**
     * [captionPlace] for [position] on this video at the current size; in the bar it also sets what [barCues] needs. With [controlsUp] false
     * it is where the subtitles go once the controls hide: the Position preview asks that while the menu is open (the live captions, under
     * the controls then, don't use the bar's fields).
     */
    private fun placeFor(position: String, controlsUp: Boolean): CaptionPlace? {
        val frame = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return null
        val margin = dp(CAPTION_BAR_MARGIN)
        captionPaint.textSize = subtitleSizeFraction() * frame.height
        val metrics = captionPaint.fontMetricsInt
        val firstLine = metrics.bottom - metrics.top // as Media3 lays a cue out: StaticLayout with its font padding, the default face
        val lineStep = metrics.descent - metrics.ascent
        val place = captionPlace(position, controlsUp, view.height, frame.bottom, frame.height, firstLine + lineStep, margin, dp(CAPTION_MIN_BAR))
        if (place.inBar) {
            val height = (view.height - margin).toFloat()
            barLine = place.fraction
            barPicTop = frame.top / height
            barLines = barLineCount(view.height - frame.bottom - 2 * margin, firstLine, lineStep)
            barPicLine = (frame.bottom - margin) / height
            barTextWidth = 0.9f * (view.width - 2 * (captionPaint.textSize * 0.125f + 0.5f).toInt()) // the painter's padding each side
        }
        return place
    }

    /**
     * In the bar: an ordinary cue is centred on the bar, or, when it has more lines than the bar holds (a rare third line), sits wholly in the
     * picture [CAPTION_BAR_MARGIN] dp above the edge, just that cue; a cue the file places keeps its place in the picture. Runs once per cue.
     */
    private fun barCues(cues: List<Cue>): List<Cue> = if (cues.isEmpty()) cues else cues.map { cue ->
        when {
            cue.line == Cue.DIMEN_UNSET && cue.bitmap == null && cue.verticalType == Cue.TYPE_UNSET ->
                if (barShownLines(cue) > barLines) cue.buildUpon().setLine(barPicLine, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build()
                else cue.buildUpon().setLine(barLine, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE).build()
            cue.line == Cue.DIMEN_UNSET || cue.lineType != Cue.LINE_TYPE_FRACTION -> cue
            else -> cue.buildUpon().setLine(barPicTop + cue.line * barPicScale, Cue.LINE_TYPE_FRACTION).apply {
                if (cue.bitmapHeight != Cue.DIMEN_UNSET) setBitmapHeight(cue.bitmapHeight * barPicScale)
            }.build()
        }
    }

    /** The lines [cue] shows in the bar, wrapped ones included ([shownLines]). Allocates nothing. */
    private fun barShownLines(cue: Cue) = shownLinesAt(cue, barTextWidth)

    /** The lines [cue] shows wrapped at [wrap] px (or its own share of it). Allocates nothing. */
    private fun shownLinesAt(cue: Cue, wrap: Float): Int {
        val text = cue.text ?: return 1
        val width = if (cue.size == Cue.DIMEN_UNSET) wrap else wrap * cue.size
        return shownLines(text, width) { start, end -> captionPaint.measureText(text, start, end) }
    }

    override fun onPause() {
        paused = true
        // An overlay can pause this TV without taking it off screen. Keep the seat until onStop.
        roomExit?.let { if (isFinishing) it.exit() else { roomPlayback?.sync(); room?.sync() } }
        if (::loadingType.isInitialized) {
            traceExit("onPause")
            main.removeCallbacks(tickTask)
            main.removeCallbacks(progressTask)
            main.removeCallbacks(skipTask)
            main.removeCallbacks(loadingTask)
            main.removeCallbacks(startTimeout)
            main.removeCallbacks(seekTask)
            main.removeCallbacks(dwellMenu)
            main.removeCallbacks(dwellInfo)
            if (roomExit == null) checkpoint.captureResumeOnPause(player.playWhenReady, isFinishing)
            player.pause()
            val durationMs = player.duration.takeIf { it > 0 } ?: item?.optJSONObject("state")?.optLong("duration") ?: 0L
            val canCommit = roomExit == null && !isTrailer && watched && !player.isCurrentMediaItemLive && !isLiveType(type) &&
                !placeholderAtEnd(durationMs)
            checkpoint.commitOnPause(canCommit, ::commitPauseCheckpoint)
        } else {
            checkpoint.captureResumeOnPause(playWhenReady = false, finishing = isFinishing)
        }
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (roomExit != null) return
        if (!::loadingType.isInitialized) return
        val second = secondToKeep(isTrailer, isLive(), watched, placeholderAtEnd(player.duration), position()) ?: return
        outState.putLong(LEFT_AT, second)
        // Paused before HOME comes back paused, as it does while ChadFlix is still open (onPause has paused the player by now).
        outState.putBoolean(LEFT_PLAYING, checkpoint.resumeOnReturn)
    }

    override fun onStop() {
        super.onStop()
        stopped = true
        roomExit?.let {
            if (isFinishing) it.exit()
            else it.session.background()
        }
        if (!::loadingType.isInitialized) return
        traceExit("onStop")
        if (highTrailer && !started) {
            resolvingStreams?.cancel()
            resolvingStreams = null
            pendingForegroundAction = null
            finish()
        }
        main.removeCallbacks(tickTask)
        main.removeCallbacks(progressTask)
        main.removeCallbacks(skipTask)
        main.removeCallbacks(loadingTask)
        // A paused source in the background shows no picture: timing it out would skip a good source.
        main.removeCallbacks(startTimeout)
        main.removeCallbacks(seekTask)
        player.pause()
    }

    private fun closeInFlightOpened(markDestroyed: Boolean = false) {
        val leftover = synchronized(openLock) {
            if (markDestroyed) destroyed = true
            inFlightOpened.toList().also { inFlightOpened.clear() }
        }
        leftover.forEach { it.close() }
    }

    override fun onDestroy() {
        roomExit?.exit()
        (RoomPlayUi.actions as? RoomPlayerBridge)?.takeIf { it.screen === this }?.detach()
        removeExitPanel()
        resolvingStreams?.cancel()
        resolvingStreams = null
        closeInFlightOpened(markDestroyed = true)
        main.removeCallbacks(startTimeout)
        main.removeCallbacks(introDbRetry)
        main.removeCallbacks(roomArtNet)
        opened?.close()
        opened = null
        main.removeCallbacks(loadingTask)
        if (::loadingType.isInitialized) player.release()
        if (RoomPlayUi.actions is RoomPlayDemo) RoomPlayDemo.stop(this)
        super.onDestroy()
    }

    private companion object {
        const val SOURCES_REQUEST = 42
        const val LEFT_AT = "leftAt" // the second playback reached, kept for a player Android brings back
        const val LEFT_PLAYING = "leftPlaying" // whether it was playing then
        const val TICK = 10_000L
        const val RESUME_SLACK = 10_000L // how far apart the saved and fresh resume points may be before it jumps
        const val SKIP = 10_000L // ms a Left/Right press on the bar moves
        const val SEEK_SETTLE = 600L // ms after the last skip before seeking
        const val SKIP_SLIDE_MS = 150L // Skip Intro to the React tray's side and back
        const val SKIP_RAISE = 10 // dp Skip Intro rises with the controls up: its foot 20 px over the timeline row
        const val ROOM_SKIP_RAISE = 49 // dp in a room, as the room's dock has always had it (its look unchanged but the Ring)
        const val HIDE = 5_000L // ms the controls stay up while playing
        const val START_WAIT = 12_000L // ms for a source to show a picture before the next is tried (4K DV from debrid took 6 s)
        const val ADDON_SUB = "addon-subtitle" // the id an addon subtitle file is attached under
        const val SUB_WAIT = 2_000L // ms the start waits for the addon's subtitles
        const val APPEARANCE_DOT = 8 // dp, the colour dot before the Color value
        const val APPEARANCE_DOT_GAP = 6 // dp between the dot and the Color value
        const val DWELL = 180L // ms on Audio & Subtitles or Info before its panel opens, so passing over does not flash it
        const val RETRIES = 2
        const val RETRY_WAIT = 1_500L
    }
}

/** Tungsten playback progress over a dark track: the dock's thin timeline, its white dot larger on focus. */
private class SeekBar(context: Context) : View(context) {
    private var position = 0L
    private var buffered = 0L
    private var duration = 0L
    private var markers = emptyList<Marker>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density

    var isIndeterminate = false
        set(value) {
            if (field == value) return
            field = value
            if (value) startPulse() else stopPulse()
            invalidate()
        }
    private var pulseFraction = 0.5f
    private var pulseAnimator: android.animation.ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    private fun startPulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = android.animation.ValueAnimator.ofFloat(0.15f, 0.85f).apply {
            duration = 1100
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener {
                pulseFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        pulseFraction = 0.5f
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    fun set(position: Long, buffered: Long, duration: Long) {
        this.position = position
        this.buffered = buffered
        this.duration = duration
        invalidate()
    }

    fun setMarkers(markers: List<Marker>) {
        this.markers = markers
        invalidate()
    }

    /** The timeline: a 6 px hairline end to end, its fill, and a dot (18 px, 32 focused) only for whoever can move the movie
     *  ([dot]); no glow. [buffer]: what is loaded ahead, the player's own (owner 2026-12-18), not a room's. */
    var buffer = true
        set(value) { if (field != value) { field = value; invalidate() } }
    var dot = true
        set(value) { if (field != value) { field = value; invalidate() } }

    /** Where the track's ends are: the dot's room with its shadow; the layout places the view that much wider. */
    private fun inset() = DOCK_SEEK_ROOM * d

    /** [t] of the movie as x in this view. */
    fun xAt(t: Long): Float {
        val inset = inset()
        return inset + (width - 2 * inset) * (if (duration > 0) t.coerceIn(0, duration) / duration.toFloat() else 0f)
    }

    override fun onDraw(canvas: Canvas) {
        val knob = (if (isFocused) 8f else 4.5f) * d
        val line = (if (isFocused) 5 else 3) * d
        val inset = inset()
        val y = height / 2f
        fun x(t: Long) = xAt(t)
        fun stretch(to: Float, color: Int) {
            paint.color = color
            canvas.drawRoundRect(inset, y - line / 2, to, y + line / 2, line / 2, line / 2, paint)
        }
        if (isIndeterminate) {
            stretch(width - inset, 0x33F3EEE6)
            val trackW = width - 2 * inset
            val centerX = inset + trackW * pulseFraction
            val halfSpan = trackW * 0.22f
            paint.color = Screen.TUNGSTEN
            paint.setShadowLayer(6 * d, 0f, 0f, Screen.TUNGSTEN_GLOW)
            canvas.drawRoundRect((centerX - halfSpan).coerceAtLeast(inset), y - line / 2,
                (centerX + halfSpan).coerceAtMost(width - inset), y + line / 2, line / 2, line / 2, paint)
            paint.clearShadowLayer()
            return
        }
        // A light track: the dark one vanished over a dark picture.
        stretch(width - inset, 0x47F3EEE6)

        // Tint spans for Intro / Recap if present
        if (duration > 0) {
            paint.color = 0x33F3D9B1.toInt()
            for (m in markers) {
                if (m.endMs != null && m.endMs > m.timeMs) {
                    val x1 = x(m.timeMs)
                    val x2 = x(m.endMs)
                    if (x2 > x1) canvas.drawRect(x1, y - line / 2, x2, y + line / 2, paint)
                }
            }
        }

        if (buffer) stretch(x(buffered), 0x73F3EEE6)
        stretch(x(position), Screen.TUNGSTEN)

        // Marker ticks along the bar
        if (duration > 0 && markers.size > 1) {
            val gapHalf = 1.5f * d
            val tickHalf = 0.8f * d
            val tickExtra = if (isFocused) 2.5f * d else 1f * d
            for (m in markers) {
                if (m.timeMs > 0 && m.timeMs < duration) {
                    val mx = x(m.timeMs)
                    paint.color = 0xFF0E0C0A.toInt()
                    canvas.drawRect(mx - gapHalf, y - line / 2 - 1f, mx + gapHalf, y + line / 2 + 1f, paint)
                    paint.color = if (m.type != MarkerType.CHAPTER) Screen.TUNGSTEN else 0xCCF3EEE6.toInt()
                    canvas.drawRect(mx - tickHalf, y - line / 2 - tickExtra, mx + tickHalf, y + line / 2 + tickExtra, paint)
                }
            }
        }

        paint.color = HomeStyle.WHITE
        paint.setShadowLayer(3 * d, 0f, 0.5f * d, 0x80000000.toInt())
        if (duration > 0 && dot) canvas.drawCircle(x(position), y, knob, paint)
        paint.clearShadowLayer()
    }
}

/** Media3's resize mode for Settings' picture fit: Zoom fills the screen and crops, Stretch fills it and changes the shape. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun resizeModeFor(fit: String) = when (fit) {
    "zoom" -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    "stretch" -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
    else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
}

/**
 * The buffer's size limit for the memory Android gives Alder ([maxHeap], bytes), or null for Media3's own (about 131 MB:
 * 10 to 17 s of a 4K remux). With the large heap (512 MB on most TV boxes) the buffer can use up to 200 MB, and
 * 250 MB stays free for decoders, pictures and screens. As NuvioTV does it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun bufferBytesFor(maxHeap: Long): Int? {
    val mb = 1024L * 1024
    return (maxHeap - 250 * mb).coerceAtMost(200 * mb).takeIf { it > DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE }?.toInt()
}
