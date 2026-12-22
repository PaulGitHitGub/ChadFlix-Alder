package dev.alder

import android.animation.ValueAnimator
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.BaseAdapter
import android.widget.ListView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal fun castChipLabel(member: CastMember): String = member.name

/** Whether a line ending at [end] cuts a word: no space on either side and no hyphen left on the line. */
internal fun splitsWord(text: CharSequence, end: Int) =
    end in 1 until text.length && !text[end - 1].isWhitespace() && text[end - 1] != '-' && !text[end].isWhitespace()

/**
 * Shows a cast name whole in [lines] lines, breaking between words: one too wide for its [width] px (Hemsworth,
 * Awkwafina, Özyağcılar) or too long shrinks a little, to 80% at most. The TextView's own lines decide, measured at
 * that width: a width scaled from Paint.measureText still split "Hemsworth" on the TV. False when even 80% isn't whole.
 */
internal fun TextView.shrinkToWhole(width: Int, lines: Int): Boolean {
    // A TextView measured before it has layout params keeps a layout that its next text change relays out against them:
    // a NullPointerException (title pages, 2026-12-08). Its own width until its parent's params replace these.
    if (layoutParams == null) layoutParams = android.view.ViewGroup.LayoutParams(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    val spec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
    val smallest = textSize * 0.8f
    while (true) {
        measure(spec, View.MeasureSpec.UNSPECIFIED)
        val layout = layout ?: return true
        val n = layout.lineCount
        if (n <= lines && layout.getEllipsisCount(n - 1) == 0 && (0 until n - 1).none { splitsWord(text, layout.getLineEnd(it)) }) return true
        if (textSize * 0.95f < smallest) return false
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize * 0.95f)
    }
}

/**
 * One size for a group of cast names (owner A-017): the largest from [full] down, in 5% steps, at which [whole] says every
 * name fits whole. All the names share it, so none is smaller than its neighbours, and none is split or cut.
 */
internal fun sharedNameSize(names: List<String>, full: Float, whole: (name: String, size: Float) -> Boolean): Float {
    var size = full
    while (size > full * 0.4f && !names.all { whole(it, size) }) size *= 0.95f
    return size
}

/** Whether [name] at [paint]'s size sits whole in [lines] lines [width] px wide: every word fits a line, and lines break between words. */
internal fun nameWhole(name: String, paint: android.text.TextPaint, width: Int, lines: Int): Boolean {
    if (name.split(' ').any { paint.measureText(it) > width }) return false
    val layout = android.text.StaticLayout.Builder.obtain(name, 0, name.length, paint, width).build()
    return layout.lineCount <= lines && (0 until layout.lineCount - 1).none { splitsWord(name, layout.getLineEnd(it)) }
}

/** [sharedNameSize] in px for [names] in TextViews styled like this one, [width] px wide, at most [lines] lines. */
internal fun TextView.sharedNameSize(names: List<String>, width: Int, lines: Int): Float {
    val probe = android.text.TextPaint(paint)
    return sharedNameSize(names, textSize) { name, size -> probe.textSize = size; nameWhole(name, probe, width, lines) }
}

/**
 * Selects the people shown on the title page's compact cast strip: at most one primary director plus lead actors,
 * capped so the strip fits inside the hero column without horizontal scrolling.
 */
internal fun heroCastPreview(allMembers: List<CastMember>, maxCount: Int = 3): List<CastMember> {
    if (allMembers.isEmpty() || maxCount <= 0) return emptyList()
    val directors = allMembers.filter { it.isDirector }
    val actors = allMembers.filterNot { it.isDirector }
    if (actors.isEmpty()) return directors.take(maxCount)
    val ordered = listOfNotNull(directors.firstOrNull()) + actors
    return ordered.take(maxCount)
}

private val dayPattern = Regex("\\d{4}-\\d{2}-\\d{2}")

// Made once per thread, not per episode: building them for every episode of every series in Continue held Home's
// main thread for 1.5 s at start (SimpleDateFormat isn't thread-safe, so not one shared copy).
private val episodeDates = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }
}

private fun parseEpisodeDay(released: String?): java.util.Date? {
    val day = released?.take(10)?.takeIf { it.matches(dayPattern) } ?: return null
    return runCatching { episodeDates.get()!!.parse(day) }.getOrNull()
}

/** The release day starts at the earlier of UTC and local midnight, even for a later timestamp. Unknown dates count. */
internal fun episodeAirsAt(released: String?): Long {
    val utc = parseEpisodeDay(released)?.time ?: return Long.MIN_VALUE
    return minOf(utc, localMidnight(utc.floorDiv(CinemaOnly.DAY_MS)))
}

internal fun isEpisodeAired(released: String?, now: Long = System.currentTimeMillis()) = episodeAirsAt(released) <= now

/** "14 Nov" or "17 Dec 1989" in the guide. */
internal fun airDay(released: String?, locale: Locale = Locale.getDefault(), year: Boolean = false): String? {
    val parsed = parseEpisodeDay(released) ?: return null
    return SimpleDateFormat(if (year) "d MMM yyyy" else "d MMM", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(parsed)
}

internal fun isRecentlyAired(released: String?, now: Long = System.currentTimeMillis()): Boolean {
    if (!isEpisodeAired(released, now)) return false
    val day = released?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: return false
    val source = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }
    val parsed = runCatching { source.parse(day) }.getOrNull() ?: return false
    val age = now - parsed.time
    return age in 0..(8L * 24 * 60 * 60 * 1000L)
}

internal fun episodeDate(value: String?, locale: Locale = Locale.getDefault()): String? {
    val day = value?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: return null
    val source = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }
    val parsed = runCatching { source.parse(day) }.getOrNull() ?: return null
    return SimpleDateFormat("d MMM yyyy", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(parsed)
}

internal enum class HeroControlFocus {
    PLAY,
    GUIDE,
    SIMILAR,
    TRAILER,
    TOGETHER, // Watch Party, after Watchlist
    START_OVER,
    LIST,
    WATCHLIST,
    INFO,
    CAST,
}

internal data class HeroFocusState(
    val control: HeroControlFocus = HeroControlFocus.PLAY,
    val castIndex: Int = 0,
)

internal data class DetailsOverlayState(
    val guideOpen: Boolean = false,
    val infoOpen: Boolean = false,
    val similarOpen: Boolean = false,
    val filmographyOpen: Boolean = false,
) {
    val anyOpen: Boolean
        get() = guideOpen || infoOpen || similarOpen || filmographyOpen
}

internal enum class FilmographyReturnTarget {
    LAST_FOCUSED_ACTOR,
    INFO_OVERLAY,
    PLAY_BUTTON,
}

internal fun shouldShowHero(overlays: DetailsOverlayState): Boolean = !overlays.anyOpen

internal fun shouldRefreshHeroOnOverlayClose(
    heroNeedsRefresh: Boolean,
    overlays: DetailsOverlayState,
): Boolean = heroNeedsRefresh && !overlays.anyOpen

internal fun shouldCloseInfoOnRestart(infoOpen: Boolean, filmographyOpen: Boolean): Boolean =
    infoOpen && !filmographyOpen

internal fun shouldRefreshInfoOnCastLoad(infoOpen: Boolean, filmographyOpen: Boolean): Boolean =
    infoOpen && !filmographyOpen

internal fun shouldIncludeResumeAtExtra(resumeAt: Long, startOver: Boolean): Boolean =
    !startOver && resumeAt > 0L

internal fun resolveHeroFocusTarget(
    saved: HeroFocusState,
    hasTrailer: Boolean,
    hasStartOver: Boolean,
    castCount: Int,
): HeroFocusState = when (saved.control) {
    HeroControlFocus.TRAILER -> if (hasTrailer) saved else HeroFocusState(HeroControlFocus.PLAY)
    HeroControlFocus.START_OVER -> if (hasStartOver) saved else HeroFocusState(HeroControlFocus.PLAY)
    HeroControlFocus.CAST -> if (castCount > 0) {
        HeroFocusState(HeroControlFocus.CAST, saved.castIndex.coerceIn(0, castCount - 1))
    } else {
        HeroFocusState(HeroControlFocus.PLAY)
    }
    HeroControlFocus.GUIDE, HeroControlFocus.SIMILAR, HeroControlFocus.PLAY, HeroControlFocus.LIST, HeroControlFocus.WATCHLIST,
    HeroControlFocus.INFO, HeroControlFocus.TOGETHER -> saved // Together: [heroFocusView] falls back to Play without the button
}

/**
 * The title page's word buttons, left to right: Play (or Resume), Trailer, then Sources or More Episodes. A
 * caught-up show leads with More Episodes in Play's place ([play] is then [guide]), so it stays first.
 */
internal fun <T : Any> titlePills(play: T, trailer: T?, guide: T?): List<T> =
    listOfNotNull(play, trailer, guide).distinct()

/** Only the Trailer button reorders IMDb streams. Previews share the original list from [orderTrailerStreams]. */
internal fun titleTrailerStreams(streams: List<Stream>, quality: Int): List<Stream> =
    if (quality == 0) streams.sortedByDescending { it.description.equals("auto", true) } else streams

/** The word button Down from the icons and Up from the faces go to: the one last focused while it is still shown, else the first. */
internal fun <T> rememberedPill(pills: List<T>, remembered: T?): T = remembered?.takeIf { it in pills } ?: pills.first()

/** The icon above a title button: of the icons' horizontal middles ([iconMids], by icon), the nearest to the button's [mid]. */
internal fun <T> nearestAbove(mid: Int, iconMids: List<Pair<T, Int>>): T? = iconMids.minByOrNull { kotlin.math.abs(it.second - mid) }?.first

/**
 * An episode row's minutes: the episode's own runtime when known (TMDB's "42", or an add-on's "42 min"), else the length of the file
 * last played of it ([durationMs]); 0 when neither. The runtime wins so a row reads the same on every visit: the saved length is only
 * kept for the episode played last, and the file's length differs from it (41m against 43m).
 */
internal fun episodeMinutes(runtime: String?, durationMs: Long): Long =
    (runtime?.trim()?.toLongOrNull() ?: (HomeStyle.runtimeMs(runtime) / 60_000)).takeIf { it > 0 } ?: (durationMs / 60_000)

/**
 * ChadFlix: an episode's corner in More Episodes: "Watched" for a watched one, also while it is started again (owner 2026-12-09:
 * only Mark as Unwatched or Stremio takes Watched away; the bar shows where a rewatch is); else its time left ([left]) for one
 * partway through; else nothing.
 */
internal fun episodeCorner(watched: Boolean, left: String?, watchedWord: String): String? = if (watched) watchedWord else left

/**
 * ChadFlix: how full an episode's bar is in More Episodes. One partway through shows its resume point; a watched one shows where
 * the viewer left off ([leftOff], kept on this TV when the player closed: 55:30 of 56:39 stays at 98% though Watched), or full
 * when that isn't known (ticked on another device or before this TV kept it); else none. The Watched mark never fills it.
 */
internal fun episodeBar(started: Boolean, resume: Long, duration: Long, watched: Boolean, leftOff: Float?): Float = when {
    started -> resume.toFloat() / duration
    watched -> leftOff ?: 1f
    else -> 0f
}

/** Show facts stay the same across episodes. Only a film's title page uses its saved time left. */
internal inline fun titleLength(episodic: Boolean, catalogRuntime: String?, filmDuration: () -> FactsDuration): String? {
    if (episodic) return catalogRuntime?.let(::runtime)
    val duration = filmDuration()
    return duration.left ?: duration.runtime
}

/** ChadFlix: the most lines a title page's plot shows (fewer when the page must fit), Normal and Large text ([isLargeText]). */
internal fun titlePlotLines(large: Boolean) = if (large) 6 else 7

/** Separate row first, inline second. After reveal all scores stay together in the chosen location. */
internal fun titleRatings(ratings: List<Pair<String, String>>, revealedRow: Boolean?) =
    ratings.partition { revealedRow ?: (ratings.size >= 2) }

/** ChadFlix: an episode's plot in More Episodes (owner: 4 lines, 3 at Large). */
internal fun episodeStoryLines(large: Boolean) = if (large) 3 else 4

/** ChadFlix: Blur Episode Thumbnails covers only an episode neither [watched] nor started (a place to [resume] before its end). */
internal fun episodeSpoils(blur: Boolean, watched: Boolean, resume: Long, duration: Long) =
    blur && !watched && resume !in 1 until duration

/**
 * ChadFlix: [episodeSpoils] for the source list's picture, from the show's library [entry]; a film is never one of [videos].
 * Blur Off, or a started episode, never decodes the watch history.
 */
internal fun stillSpoils(blur: Boolean, entry: JSONObject?, videos: List<Video>, videoId: String): Boolean {
    if (!blur || videos.none { it.id == videoId }) return false
    val resume = entry?.let { Library.resumeAt(it, videoId) } ?: 0L
    val duration = entry?.optJSONObject("state")?.optLong("duration") ?: 0L
    return episodeSpoils(true, false, resume, duration) && videoId !in Library.watched(entry, videos)
}

internal fun resolveFilmographyReturnTarget(
    actorAttached: Boolean,
    infoOpen: Boolean,
): FilmographyReturnTarget = when {
    actorAttached -> FilmographyReturnTarget.LAST_FOCUSED_ACTOR
    infoOpen -> FilmographyReturnTarget.INFO_OVERLAY
    else -> FilmographyReturnTarget.PLAY_BUTTON
}

internal fun resolveFilmographyHeroFocus(
    actorAttached: Boolean,
    castIndex: Int,
): HeroFocusState = if (actorAttached && castIndex >= 0) {
    HeroFocusState(HeroControlFocus.CAST, castIndex)
} else {
    HeroFocusState(HeroControlFocus.PLAY)
}

// A title stays in place over its art; episodes and related titles open over the same scene.
class DetailsActivity : Screen() {
    private val type by lazy { intent.getStringExtra("type") ?: "movie" }
    private val metaId by lazy { intent.getStringExtra("id")!! }
    private val name by lazy { intent.getStringExtra("name") ?: "" }
    private val poster by lazy { intent.getStringExtra("poster") }
    private val initialArt by lazy { intent.getStringExtra("background") }
    // ChadFlix: opened from a home card: its art and logo are the page's, known before the details arrive.
    private val fromHome by lazy { intent.getBooleanExtra("fromHome", false) }
    private val cardLogo by lazy { intent.getStringExtra("logo")?.takeIf { fromHome } }
    private var cardLogoFailed = false // ChadFlix: once the card's logo won't load, the page uses the details' logo from then on
    // ChadFlix: the title box's height, settled before the reveal (the logo's height, or -2 to wrap the text title) and
    // kept on rebuilds, so the title starts at 51 dp and nothing moves once the page shows. 0 = unsettled: 68 dp.
    private var titleBoxPx = 0

    private lateinit var key: String
    override val backdrop get() = heroArt
    private lateinit var root: FrameLayout
    // The title's top line uses the remaining runtime (0 when unknown) and the movie's availability.
    private var endsLeftMs = 0L
    private val endsAt by lazy { text("", SMALL, color = TEXT_2).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.LEFT or Gravity.TOP
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        visibility = View.INVISIBLE
    } }
    private val endsTick = EndsTick({ root }, { endsLeftMs }) {
        showEnds()
        if (shownVerdict != null) verdictsChanged() // past midnight a date can be reached: Play takes Notify Me's place
    }
    private lateinit var hero: FrameLayout
    private lateinit var heroArt: ImageView
    private lateinit var guide: FrameLayout
    private lateinit var guideAdapter: EpisodeAdapter
    private lateinit var guideRows: ListView
    private var guideHover: EpisodeCard? = null
    private lateinit var guideHeading: TextView
    private lateinit var seasonStrip: LinearLayout
    private var seasonButtons = emptyMap<Int, TextView>()
    private lateinit var similarOverlay: FrameLayout
    private var similarFirst: View? = null
    private var similarTitles = emptyList<Meta>()
    private lateinit var buttonRow: LinearLayout
    private val castChips = mutableListOf<View>()
    private lateinit var filmographyOverlay: FrameLayout
    private var filmographyOpen = false
    private var filmographyFirst: View? = null
    private var lastFocusedActor: View? = null
    private lateinit var listButton: TextView
    private lateinit var watchlistButton: TextView
    private var watchTitle: WatchTitle? = null
    private var notifyFilm: NotifyFilm? = null
    private var awaiting = false
    private var upcoming = false
    private var withSources = true // Sources beside Notify Me: once in theaters, or with an early copy confirmed
    private var note: TextView? = null
    private var updateBell: (() -> Unit)? = null // the Notify Me button's look, set or not
    private var askedOnPlay = false // this page asked for its waiting film once it could be played
    private var waitingForCinema = false // a recent film's first verdict: the column waits for it (at most REVEAL_WAIT_MS)
    private var askingCinema = false // the page's own check is asking the add-ons: its note doesn't yet say they had nothing

    /**
     * Notify Me takes Play's place while the film's release is still to come, by TMDB's dates alone ([CinemaOnly.Slate], owner
     * 2026-12-15): a date reached is out, and one still to come keeps Notify Me even when an add-on has a copy early (its Sources
     * button stays), unless it's in theaters with a good copy ([CinemaOnly.early], owner 2026-12-18: Play). Worked out again as
     * each answer arrives and each minute (midnight): a calendar film's first visit waits (at most REVEAL_WAIT_MS) for its
     * dates. True when the buttons change.
     */
    private fun movieLayout(): Boolean {
        if (type != "movie") return false
        val today = localEpochDay()
        val slate = awaited(today)
        shownVerdict = verdictKey(slate, today)
        // Play, by this film's dates or its good copy, while Notify Me still waits: its check runs now, once ([NotifyFilm.turned]).
        if (!askedOnPlay && notifyFilm?.let { !it.ready && !it.turned } == true &&
            (CinemaOnly.early(metaId) || CinemaOnly.slate(metaId)?.on(today) == false)) {
            askedOnPlay = true
            main.post { if (resumedNow) NotifyChecks.start(this, metaId, turned = true) else askedOnPlay = false }
        }
        val wait = slate != null
        val ahead = wait && (slate?.opens ?: Long.MAX_VALUE) > today
        val sources = !ahead || notifyFilm?.verified == true
        if (wait == awaiting && ahead == upcoming && sources == withSources) return false
        awaiting = wait
        upcoming = ahead
        withSources = sources
        return true
    }

    /** A verdict or Notify Me answer arrived: the buttons are rebuilt when Play and Notify Me trade places, else only the words change. */
    private fun updateMovieStatus() {
        if (movieLayout()) {
            if (anyOverlayOpen()) heroNeedsRefresh = true else meta?.let { showHero(it) }
            return
        }
        updateBell?.invoke()
        showEnds()
        movieNote().let { (words, color) -> note?.apply { text = words; setTextColor(color) } }
    }

    private var shownVerdict: Any? = null // what the buttons and lines were last worked out from ([movieLayout])
    private fun verdictKey(slate: CinemaOnly.Slate?, today: Long) =
        listOf(slate != null, slate?.next, slate?.opens, today, CinemaOnly.early(metaId), CinemaOnly.hides(metaId),
            CinemaOnly.titleStatusVersion(meta?.id ?: metaId))
    /** The film's release still to come, so Notify Me leads ([movieLayout]); null once out or in theaters with a good copy. */
    private fun awaited(today: Long) = CinemaOnly.slate(metaId)?.takeIf { it.on(today) && !CinemaOnly.early(metaId) }

    /** Any film's verdict changed: only one that changes this page's ([verdictKey]) touches the column. */
    override fun verdictsChanged() {
        val today = localEpochDay()
        if (type != "movie" || verdictKey(awaited(today), today) == shownVerdict) return
        updateMovieStatus()
    }

    /** The line under the buttons (designs C and tbd-C): why Notify Me leads and, once set, what happens; once ready, the source. */
    private fun movieNote(): Pair<String, Int> {
        val film = notifyFilm
        if (!awaiting) return when {
            film?.verified == true -> film.source.orEmpty() to TUNGSTEN
            film?.ready == true -> getString(R.string.notify_last_note, film.tier ?: getString(R.string.notify_non_cam)) to TEXT_2
            else -> "" to TUNGSTEN
        }
        if (film != null) return "" to TUNGSTEN // the Notifying button says it; the line stays so nothing moves
        val today = localEpochDay()
        val slate = CinemaOnly.slate(metaId)
        val day = slate?.next
        val months = day?.let { ((it - today + 15) / 30).toInt() }?.takeIf { day - today > 45 }
        val words = when {
            upcoming -> getString(R.string.notify_off_upcoming)
            months != null -> resources.getQuantityString(R.plurals.notify_off_far, months, months)
            // "No source from your add-ons" only when they said so (hidden, as the film's card says): never while they're asked.
            day == null && slate?.opens?.let { it <= today } == true ->
                if (askingCinema || !CinemaOnly.hides(metaId)) "" else getString(R.string.notify_off_theaters)
            else -> getString(R.string.notify_off_dated)
        }
        return words to TEXT_2
    }

    /** Whether this page is [f]'s own (no arrival card here: the page already shows Play). */
    internal fun showsFilm(f: NotifyFilm) = type == "movie" && f.matches(metaId)

    override fun notifyChanged() {
        notifyFilm = NotifyMe.store(this).list?.find(metaId)
        updateMovieStatus()
    }
    /** Kodi ChadFlix's layout: the focused icon button's words, beside the row. */
    private var rowWords: TextView? = null
    private var upFrom = HeroControlFocus.PLAY // the word button the icons' Down and the faces' Up go to, across rebuilds
    private var plot: TextView? = null
    private var problemCard: View? = null // the title didn't load: the card in the middle of the page
    // ChadFlix: the column fades in once (option A); later arrivals ease in where they belong instead of rebuilding it.
    private var revealed = false
    private lateinit var heroMetadata: LinearLayout
    private var heroRatings = emptyList<Pair<String, String>>()
    private var hasRatingRow = false
    private var heroKey: List<Any?>? = null // what the column was last built from: the same again is no rebuild
    private var heroColumn: View? = null
    private val revealAnyway = Runnable { revealHero(force = true) }
    private var revealBy = 0L // the first hidden column's deadline (uptime): a rebuild before the reveal keeps it
    private var logoSettled = false
    private var waitingForCertificate = false // the certificate is asked for: the column waits for it (at most REVEAL_WAIT_MS)

    private var heroTarget: View? = null // where the remote should start, until it's used
    private var remoteUsed = false

    override fun onUserInteraction() {
        super.onUserInteraction()
        remoteUsed = true
    }

    /** The title page's own verdict is in: the buttons follow it (before the reveal, or as a late swap after it), then the column shows. */
    private fun cinemaAnswered() {
        waitingForCinema = false
        verdictsChanged()
        main.post { revealHero() }
    }

    private fun revealHero(force: Boolean = false) {
        if (revealed || heroColumn == null) return
        if (!force && (!logoSettled || waitingForCertificate || waitingForCinema)) return
        revealed = true
        main.removeCallbacks(revealAnyway)
        // Older TVs have no focusedByDefault: until the remote is used, the column opens on its main action.
        heroTarget?.takeIf { !remoteUsed && !anyOverlayOpen() && currentFocus !== it && it.isAttachedToWindow }?.requestFocus()
        heroColumn?.enter()?.alpha(1f)?.start()
    }
    private var guideButton: TextView? = null
    private var similarButton: TextView? = null
    private lateinit var playButton: TextView
    private var trailerButton: TextView? = null
    private var togetherButton: TextView? = null // Watch Party, after Watchlist
    private var startOverButton: TextView? = null
    private lateinit var infoOverlay: FrameLayout
    private var guideOpen = false
    private val savedSeason by lazy { intent.getIntExtra("savedSeason", -1) }
    private var likedParts = emptySet<String>()
    private var listedParts = emptySet<String>()

    private fun readParts() {
        val store = Settings.watchlists(this)
        likedParts = store.likes().mapTo(hashSetOf()) { it.id }
        listedParts = buildSet {
            store.all().forEach { list -> list.items.forEach { if (it.part != null) add(it.id) } }
        }
    }
    private var similarOpen = false
    private var infoOpen = false
    private var heroNeedsRefresh = false

    private fun overlays() = DetailsOverlayState(guideOpen, infoOpen, similarOpen, filmographyOpen)

    private fun anyOverlayOpen() = overlays().anyOpen
    private val infoCastCards = mutableListOf<View>()
    private var storyScrollView: ScrollView? = null
    private var richCast: List<CastMember> = emptyList()
    private var castStripSlot: FrameLayout? = null
    private var selectedSeason = 1
    private var meta: Meta? = null
    private val episodic get() = hasEpisodes(type, meta?.videos)
    private var item: JSONObject? = null // the title's library item: progress and whether it's in My List
    private var itemChangedHere = false
    private var savingEdit = false
    private var similarRequested = false
    private var imdbTrailers: List<Stream> = emptyList()
    private var trailerRequested = false
    private var cinemaRequested = false
    private var certificate: String? = null
    private var certificateRequested = false
    private var mdbScores: Map<String, String> = emptyMap() // Rotten Tomatoes and Letterboxd, from one MDBList request
    private var letterboxdRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        key = authKey ?: return finish()
        if (type == "movie") {
            val store = NotifyMe.store(this)
            store.list?.let { if (!store.write(it.read(metaId))) notifyToast(R.string.notify_storage) }
            notifyFilm = store.list?.find(metaId)
        }
        // A hit not reconfirmed since the add-ons changed: this visit asks again (at most every 15 minutes).
        if (notifyFilm?.lastKnown == true) main.post { if (resumedNow) NotifyChecks.start(this, metaId) }
        val artWidth = resources.displayMetrics.widthPixels
        // Saved cards open straight into the guide. Neither a cached nor a late backdrop may brighten it.
        val directGuide = savedSeason >= 0
        heroArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = if (directGuide) GUIDE_ART else 0f }
        hero = FrameLayout(this).apply { clipChildren = false }
        root = FrameLayout(this).apply {
            clipChildren = false
            addView(hero, FrameLayout.LayoutParams(-1, -1))
            val (loading, loadingText) = loadingOverlay()
            loadingView = loading
            loadingStatus = loadingText
            addView(loadingView, FrameLayout.LayoutParams(-1, -1))
        }
        setWindowed(root, heroArt, vignette = false)

        // The art arrives: a touch close, settling back as the page opens (a transform only, no redraw of the art).
        var arrived = false
        fun arrive() {
            if (arrived) return refrost()
            arrived = true
            if (!directGuide && !guideOpen) heroArt.alpha = 1f
            heroArt.scaleX = ARRIVE; heroArt.scaleY = ARRIVE
            heroArt.enter(ART_MS).scaleX(1f).scaleY(1f).start()
            refrost()
        }
        // ChadFlix: the art TMDB's original was asked for: once per page, and only for the page's final art.
        var sharpArt: String? = null
        fun showArt(art: String?) {
            val sharp = art != null && art != poster && art != sharpArt
            if (heroArt.tag != art || sharp) {
                if (sharp) sharpArt = art
                // keep: the picture showing stays until this one lands (other art from the details no longer blanks the hero).
                Images.load(art, heroArt, artWidth, urgent = true, original = sharp, keep = true) {
                    if (!directGuide && !guideOpen) heroArt.enter().alpha(1f).start()
                    refrost()
                }
            }
        }
        // ChadFlix: from Home the card's art is the page's art, so it never waits on the details; elsewhere the details'
        // art wins as before. Art that won't load gives way to the details' art, else the poster.
        var cardArtFailed = false
        val posterArt = plainPoster(metaId, poster) // the page's art where it has no other; what's saved keeps [poster]
        fun pageArt(m: Meta?): String? = when {
            cardArtFailed -> m?.background?.takeIf { it != initialArt } ?: posterArt
            fromHome -> initialArt ?: m?.background ?: posterArt
            else -> Tmdb.savedBackdrop(metaId) ?: m?.background ?: initialArt ?: posterArt // the kept title-free one, as Sources shows
        }
        (initialArt ?: posterArt)?.let { first ->
            // Only from Home is the card's art final; elsewhere the details may pick other art, so this opens at 1280 px.
            val sharp = fromHome && first == initialArt
            if (sharp) sharpArt = first
            Images.load(first, heroArt, artWidth, urgent = true, original = sharp, failed = {
                if (first == initialArt) { cardArtFailed = true; showArt(pageArt(meta)) }
            }) { arrive() }
            // ChadFlix: still on its way: the home card's backdrop (the same picture, smaller, already in memory) opens
            // the page at once and is swapped for the sharp copy in place when it lands.
            if (!arrived && fromHome && first == initialArt) Images.cachedBitmap(first, dp(HomeStyle.WIDE_W), wide = true)?.let {
                heroArt.setImageBitmap(it); arrive()
            }
        }
        // ChadFlix: the logo is fetched alongside the art, not after the details arrive.
        cardLogo?.let { Images.prefetch(it, Images.TITLE_LOGO_PX, urgent = true, look = Images.trimmedLogo) }

        val ratingsKey = Settings.mdblistKey(this)
        fun readRatings(m: Meta) = readSavedRatings(m.id, ratingsKey, type)
        fun show(m: Meta) {
            meta = m
            showArt(pageArt(m))
            richCast = m.castMembers
            certificate = m.certification ?: certificate
            val askRatings = !letterboxdRequested && m.id.startsWith("tt") && ratingsKey.isNotBlank()
            if (askRatings) mdbScores = knownRatings(m.id).orEmpty()
            val hasGuide = hasEpisodes(type, m.videos) && m.videos.isNotEmpty()
            if (anyOverlayOpen() || (savedSeason >= 0 && hasGuide)) heroNeedsRefresh = true else showHero(m)
            if (hasGuide) buildGuide(m.videos)
            if (!similarRequested) { similarRequested = true; loadSimilar() }
            loadRichCast()
            if (!certificateRequested && certificate == null && m.id.startsWith("tt")) {
                certificateRequested = true
                waitingForCertificate = true
                background<String?>({ imdbCertificate(m.id) }) { r ->
                    waitingForCertificate = false
                    main.post { revealHero() }
                    val resolved = r.getOrNull()
                    if (resolved != null && resolved != certificate) {
                        certificate = resolved
                        if (anyOverlayOpen()) heroNeedsRefresh = true else showHero(meta)
                    }
                }
            }
            // With an MDBList key every available rating shows, films and shows alike; one request per page open.
            if (askRatings) {
                letterboxdRequested = true
                background({ mdbRatings(m.id, ratingsKey, type, fresh = true) }) { r ->
                    val scores = r.getOrNull()
                    if (scores != null && scores != mdbScores) {
                        mdbScores = scores
                        if (anyOverlayOpen()) heroNeedsRefresh = true else showHero(meta)
                    }
                }
            }
            // ChadFlix: the page asks about its own film, so one no row has shown (typed in Search) says "In Theaters Only" too.
            if (!cinemaRequested && type == "movie" && m.id.startsWith("tt")) {
                cinemaRequested = true
                val profileId = Profiles.active(this)?.takeIf { it.authKey == key }?.id
                // A film no row has asked about (the calendar's, Search's) has no verdict yet: the column waits for it, as for
                // the certificate, so Play doesn't show first and then give way to Notify Me.
                val year = m.year?.take(4)?.toIntOrNull()
                // Its dates first (TMDB alone, no add-on): Notify Me or Play by them. Then the full check for "In Theaters Only".
                waitingForCinema = profileId != null && CinemaOnly.waitsForDates(m.id, year)
                // On the app's pool: TMDB alone, never behind an add-on still answering an earlier page's check.
                if (waitingForCinema) background({ CinemaOnly.dates(m.id, year) }) { cinemaAnswered() }
                askingCinema = profileId != null && CinemaOnly.pageAsks(m.id)
                val page = CinemaOnly.Page({ !isFinishing && !isDestroyed })
                if (profileId != null) background({ CinemaOnly.lookup(this, key, profileId, m.id, year, page) }, CinemaOnly.titlePage) {
                    if (askingCinema) { askingCinema = false; movieNote().let { (words, color) -> note?.apply { text = words; setTextColor(color) } } }
                    verdictsChanged()
                }
            }
            if (!trailerRequested && m.id.startsWith("tt")) {
                trailerRequested = true
                background({ imdbTrailerStreams(m.id) }) { r ->
                    val resolved = r.getOrDefault(emptyList())
                    if (resolved.isNotEmpty()) {
                        val hadTrailer = m.trailerStreams.isNotEmpty() || m.trailerYtId != null || imdbTrailers.isNotEmpty()
                        imdbTrailers = resolved
                        if (!hadTrailer) {
                            if (anyOverlayOpen()) heroNeedsRefresh = true else showHero(meta)
                        }
                    }
                }
            }
        }
        background({
            Plots.readSaved(type, metaId)
            (Stremio.savedAddons(key) ?: Stremio.addons(key)).savedMeta(type, metaId, episodes = true)?.also(::readRatings) to
                Stremio.savedLibrary(key)?.firstOrNull { it.optString("_id") == metaId }
        }) { result ->
            result.getOrNull()?.let { (saved, libraryItem) ->
                if (!itemChangedHere && item == null && libraryItem != null) {
                    item = libraryItem
                    if (meta != null) {
                        if (anyOverlayOpen()) heroNeedsRefresh = true else showHero(meta)
                    }
                }
                if (meta == null) saved?.let(::show)
            }
        }
        background({ Stremio.addons(key).meta(type, metaId, together = true, reportFailure = true, episodes = true)?.also(::readRatings) }) { result ->
            val fresh = result.getOrNull()
            if (fresh != null) show(fresh)
            else if (meta == null) {
                val failure = result.exceptionOrNull()?.let(::failureOf) ?: Failure.MISSING
                FailureLog.record(FailureLog.Operation.DETAILS, failure)
                showHero(null, failure)
            }
        }
        background({ Stremio.library(key, listOf(metaId)).firstOrNull() }) { result ->
            if (!itemChangedHere && !savingEdit) {
                val loaded = result.getOrNull()
                if (loaded != null) item = loaded
                if (meta != null) {
                    if (anyOverlayOpen()) {
                        if (loaded != null) heroNeedsRefresh = true
                    } else {
                        showHero(meta)
                    }
                }
            }
        }
    }

    // ---------- title and watch window ----------

    private fun captureHeroFocus(): HeroFocusState? {
        if (!::hero.isInitialized) return null
        val focused = hero.findFocus() ?: return null // the column's own focus
        val castIndex = castChips.indexOfFirst { it === focused || isInside(focused, it) }
        if (castIndex >= 0) return HeroFocusState(HeroControlFocus.CAST, castIndex)
        return when {
            focused === guideButton -> HeroFocusState(HeroControlFocus.GUIDE)
            focused === similarButton -> HeroFocusState(HeroControlFocus.SIMILAR)
            ::playButton.isInitialized && (focused === playButton || isInside(focused, playButton)) ->
                HeroFocusState(HeroControlFocus.PLAY)
            trailerButton?.let { focused === it || isInside(focused, it) } == true ->
                HeroFocusState(HeroControlFocus.TRAILER)
            togetherButton?.let { focused === it || isInside(focused, it) } == true ->
                HeroFocusState(HeroControlFocus.TOGETHER)
            startOverButton?.let { focused === it || isInside(focused, it) } == true ->
                HeroFocusState(HeroControlFocus.START_OVER)
            ::listButton.isInitialized && (focused === listButton || isInside(focused, listButton)) ->
                HeroFocusState(HeroControlFocus.LIST)
            ::watchlistButton.isInitialized && focused === watchlistButton -> HeroFocusState(HeroControlFocus.WATCHLIST)
            else -> HeroFocusState(HeroControlFocus.PLAY)
        }
    }

    private fun heroFocusView(target: HeroFocusState): View? = when (target.control) {
        HeroControlFocus.PLAY -> if (::playButton.isInitialized) playButton else null
        HeroControlFocus.GUIDE -> guideButton ?: playButton
        HeroControlFocus.SIMILAR -> similarButton ?: playButton
        HeroControlFocus.TRAILER -> trailerButton ?: if (::playButton.isInitialized) playButton else null
        HeroControlFocus.TOGETHER -> togetherButton ?: if (::playButton.isInitialized) playButton else null
        HeroControlFocus.START_OVER -> startOverButton ?: if (::playButton.isInitialized) playButton else null
        HeroControlFocus.LIST -> if (::listButton.isInitialized) listButton else null
        HeroControlFocus.WATCHLIST -> if (::watchlistButton.isInitialized) watchlistButton else null
        // More Info is opened from the cast's "+N": closed, the remote goes back there.
        HeroControlFocus.INFO -> castChips.lastOrNull() ?: if (::playButton.isInitialized) playButton else null
        HeroControlFocus.CAST -> castChips.getOrNull(target.castIndex) ?: if (::playButton.isInitialized) playButton else null
    }

    private fun restoreHeroFocus(target: View?) {
        if (target == null || anyOverlayOpen()) return
        if (!hero.isAttachedToWindow || !target.requestFocus()) {
            target.post { if (!anyOverlayOpen() && target.isAttachedToWindow) target.requestFocus() }
        }
    }

    private fun refreshHeroIfNeeded(
        preferredFocus: HeroControlFocus? = null,
        preferredCastIndex: Int = 0,
    ): Boolean {
        if (!shouldRefreshHeroOnOverlayClose(heroNeedsRefresh, overlays())) return false
        val currentMeta = meta ?: return false
        val focusState = preferredFocus?.let { HeroFocusState(it, preferredCastIndex) }
        showHero(currentMeta, preferredFocus = focusState)
        return true
    }

    private fun revealHero(preferredFocus: HeroControlFocus) {
        if (!shouldShowHero(overlays())) return
        hero.visibility = View.VISIBLE
        if (!refreshHeroIfNeeded(preferredFocus)) {
            heroFocusView(HeroFocusState(preferredFocus))?.requestFocus()
        }
    }

    private fun showHero(
        m: Meta?,
        failure: Failure? = null,
        preferredFocus: HeroFocusState? = null,
    ) {
        heroNeedsRefresh = false
        if (savedSeason >= 0) heroArt.alpha = 1f // missing episodes: fall back to the normal title page
        // Details, library, certificate, ratings and trailer each ask for the column again as they arrive: one that
        // changes nothing it shows (the library answer usually) leaves the column as it is.
        val target = m?.let(::playTarget)
        val previousVerdict = shownVerdict
        if (m != null) movieLayout()
        val key = listOf(awaiting, upcoming, withSources, m?.id, m?.name, m?.let { Plots.best(metaId, it.description) }, m?.logo,m?.runtime, m?.genres, m?.directors, m?.castMembers?.size,
            m?.videos?.size, m?.trailerStreams?.size, m?.trailerYtId, failure,
            certificate, imdbTrailers.isNotEmpty(), richCast.size, target?.first, Library.inList(item),
            item?.let { Library.resumeAt(it, target?.first ?: metaId) }, item?.optJSONObject("state")?.text("video_id"), item?.optJSONObject("state")?.optLong("duration"))
        val ratings = m?.let(::ratingsFor).orEmpty()
        val previous = heroRatings.takeIf { revealed && ratings != it && animationsOn() }
        if (preferredFocus == null && key == heroKey && hero.childCount > 0) {
            // Keep the scroller, focus and reveal deadline when only scores change.
            if (previousVerdict != shownVerdict) showEnds()
            if (m != null && ratings != heroRatings) {
                heroRatings = ratings
                buildMetadataRow(m, heroMetadata, previous)
                if (!revealed) fitPlot()
            }
            return
        }
        heroRatings = ratings
        heroKey = key
        val savedFocus = preferredFocus ?: captureHeroFocus() ?: HeroFocusState(HeroControlFocus.PLAY)
        castChips.clear()
        castStripSlot = null
        plot = null
        trailerButton = null
        togetherButton = null
        startOverButton = null
        hero.removeAllViews()
        problemCard?.let { (it.parent as? ViewGroup)?.removeView(it) }
        problemCard = null
        (endsAt.parent as? ViewGroup)?.removeView(endsAt) // the replaced column's
        val title = text(m?.name ?: name, SERIF_HERO, serif = true).onArt().apply {
            // ChadFlix: top-pinned, so the text starts at 51 dp whether the box wrapped it or is still 68 dp.
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.TOP or Gravity.START
            // In a fixed-height box, at large font sizes a two-line name shrinks to fit instead of clipping; a box that
            // wraps the name has nothing to clip. Android 8+ only; older TVs ellipsize the second line instead.
            if (android.os.Build.VERSION.SDK_INT >= 26 && titleBoxPx != -2)
                setAutoSizeTextTypeUniformWithConfiguration(15, SERIF_HERO.toInt(), 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        // ChadFlix: the text title's ink lines up with a logo's: the box's top is the caps' top (the ascent above the caps
        // is pulled above it) and its bottom is the last baseline (the descent hangs into the 8 dp gap), from the font's metrics.
        title.includeFontPadding = false
        fun trim(lp: FrameLayout.LayoutParams) {
            val inkTop = android.graphics.Rect().also { title.paint.getTextBounds("H", 0, 1, it) }.top // minus the cap height
            val fm = title.paint.fontMetrics
            lp.topMargin = -Math.round(-fm.ascent + inkTop).coerceAtLeast(0)
            lp.bottomMargin = -Math.round(fm.descent).coerceAtLeast(0)
        }
        // Auto-size can shrink the text after this: the trim follows the size it settles on.
        var trimmedAt = title.textSize
        title.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (title.textSize != trimmedAt) {
                trimmedAt = title.textSize
                title.post { (title.layoutParams as? FrameLayout.LayoutParams)?.let { trim(it); title.requestLayout() } }
            }
        }
        val titleArea = FrameLayout(this).apply {
            clipChildren = false // descenders and the shadow draw below the box
            addView(title, FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.START).also(::trim))
            // ChadFlix: a page that settled on its text title keeps it: a logo found once the page shows would resize the box.
            if (m != null && !(revealed && titleBoxPx == -2)) {
                val logo = ImageView(this@DetailsActivity).apply {
                    scaleType = ImageView.ScaleType.FIT_START
                    visibility = View.GONE
                }
                addView(logo, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
                title.visibility = View.INVISIBLE // ChadFlix: no flash of the text title while the logo loads; the failed path below shows it
                // ChadFlix: known while the column is still hidden, the box takes the title's own height; after the reveal it stays.
                // Only this build's column settles it (a replaced column's load still answers), and the plot is fitted again.
                fun settleBox(px: Int, late: Boolean = false) {
                    if ((revealed && !late) || heroKey !== key) return
                    titleBoxPx = px; layoutParams?.let { it.height = px; requestLayout(); fitPlot() }
                }
                fun showText() {
                    title.visibility = View.VISIBLE; logo.visibility = View.GONE
                    // A text title after the reveal (the logo host failed slowly, "Pablo Escobar: Countdown to Death") still
                    // takes its own height, once: the logo's 68 dp left an empty gap above the facts (tv5-second).
                    if (revealed && titleBoxPx == -2) return
                    settleBox(-2, late = true)
                    if (android.os.Build.VERSION.SDK_INT >= 26) { title.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE); title.textSize = SERIF_HERO }
                }
                // A slow logo host only fails after the network timeouts: the text title shows in the logo's box after 1.5 s
                // instead of a blank space; the logo still eases in over it if it comes, and nothing below moves.
                title.postDelayed({ if (logo.visibility != View.VISIBLE && heroKey === key) title.visibility = View.VISIBLE }, 1500)
                // ChadFlix: cropped to its ink, decoded at full source width (1000 px > the 800 px logos: no scale-down first),
                // then sized by constant area and never above its own pixels.
                // ChadFlix: the card's logo first; once it has failed, never asked for again on this page.
                val detailsLogo = (m.logo ?: Images.logoFor(m.id))?.takeIf { !cardLogoFailed || it != cardLogo }
                val first = if (cardLogoFailed) detailsLogo else cardLogo ?: detailsLogo
                fun loadLogo(url: String?): Unit = Images.load(url, logo, Images.TITLE_LOGO_PX, urgent = true, look = Images.trimmedLogo, failed = {
                    if (url != null && url == cardLogo) cardLogoFailed = true
                    if (heroKey !== key) return@load // a replaced column: neither its box nor the reveal
                    val next = detailsLogo?.takeIf { url == cardLogo && it != cardLogo }
                    if (next != null) loadLogo(next) else { showText(); main.post { logoSettled = true; revealHero() } }
                }) {
                    if (heroKey !== key) return@load
                    val bitmap = (logo.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    // A page shown with its text title keeps it, even for this column's logo arriving after the reveal.
                    if (bitmap == null || bitmap.width < 1 || bitmap.height < 1 || (revealed && titleBoxPx == -2) ||
                        Images.darkLogo(bitmap)) { // too dim to read: the white name, as Home's cards (read as it was decoded)
                        showText()
                    } else {
                        val (w, h) = logoSizePx(bitmap.width, bitmap.height, resources.displayMetrics.density)
                        settleBox(h)
                        // A different logo after the reveal fits the settled box (FIT_START), its top at the box's top.
                        logo.layoutParams = if (titleBoxPx > 0) FrameLayout.LayoutParams(w, minOf(h, titleBoxPx), Gravity.TOP or Gravity.START)
                            else FrameLayout.LayoutParams(w, h, Gravity.BOTTOM or Gravity.START)
                        title.visibility = View.GONE; logo.visibility = View.VISIBLE
                        // A logo arriving after the column is up eases in rather than popping.
                        if (revealed && logo.isAttachedToWindow) { logo.alpha = 0f; logo.enter(FOCUS_MS).alpha(1f).start() }
                    }
                    main.post { logoSettled = true; revealHero() }
                }
                loadLogo(first)
            }
        }
        // The first column with details waits (hidden) for its logo, at most REVEAL_WAIT_MS, then fades in once.
        val hidden = m != null && !revealed
        // ChadFlix: top-pinned at 51 dp; 68 dp until settled, so a logo arriving after the reveal never moves what is below.
        // Ends at scrolls with the column, so a scrolled title never runs over it; its 18 dp are kept when it's hidden.
        // The title page's gaps, ink to ink at Normal and Large (spacing rules; b18 TV run 4 measured each margin's ink): 24 dp
        // between sections (plot to icons, buttons to the cast), 12 or 16 within a group. Each margin adds what the ink
        // inside the boxes leaves out: 12 here from Ends at to the logo, 12 from the logo to the facts.
        val stack = column(Gravity.START).apply {
            addView(endsAt, LinearLayout.LayoutParams(-2, dp(18)))
            addView(titleArea, LinearLayout.LayoutParams(-1, if (titleBoxPx != 0) titleBoxPx else dp(68)).apply { topMargin = dp(9) })
        }
        if (m == null) {
            endsLeftMs = 0L
            showEnds()
            val words = failure?.let { failureMessage(R.string.details_load_failed, it) } ?: getString(R.string.details_load_failed)
            val error = problemCentred(words) { recreate() }.also { problemCard = it }
            error.post { if (!anyOverlayOpen() && error.isAttachedToWindow) error.getChildAt(1).requestFocus() }
        } else {
            // A certificate or scores arriving later change the line in place: fading the whole line again blinked it.
            heroMetadata = column(Gravity.START)
            stack.addView(buildMetadataRow(m, heroMetadata, previous), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(11) })
            Plots.best(metaId, m.description)?.let {
                val story = plotText(it, BODY).onArt().apply {
                    maxLines = plotLines(); ellipsize = TextUtils.TruncateAt.END
                }
                plot = story
                // Its params before measuring: a long plot's cut sets its text, and TextView reads them then.
                val params = LinearLayout.LayoutParams(dp(PLOT_W), -2).also { p -> story.layoutParams = p }
                // 13 dp from the facts' descenders or the logos' bottom to the first line's caps.
                if (inkKey != inkCacheKey() || inkPlotCap == 0) {
                    story.measure(View.MeasureSpec.makeMeasureSpec(dp(PLOT_W), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    inkPlotCap = story.baseline + android.graphics.Rect().also { r -> story.paint.getTextBounds("H", 0, 1, r) }.top
                }
                stack.addView(story, params.apply { topMargin = dp(13) - inkPlotCap })
            }
            addWatch(m, stack)
            val initialCast = richCast.ifEmpty {
                val dirMembers = m.directors.map { CastMember(it, character = getString(R.string.cast_director), role = "director") }
                dirMembers + m.castMembers
            }
            buildCastChips(initialCast)?.let { castStrip ->
                val slot = FrameLayout(this).apply {
                    clipChildren = false
                    clipToPadding = false
                    addView(castStrip)
                }
                castStripSlot = slot
                // Until TMDb's cast (with photos) answers, the strip holds its space unseen: shown first as initials and
                // then swapped, it appeared, vanished and came back (the owner's flicker).
                if (!castSettled) castStrip.alpha = 0f
                stack.addView(slot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(23) }) // the faces' ink 24+ under the buttons
            }
        }
        val scroller = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            // ChadFlix: the text shadows spill past the column's left edge and the cast strip needs its room; neither is cut off.
            // Nor is the scrolled column cut at the padding: it runs to the screen's top. Hero doesn't clip it either.
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(24), 0, 0) // Ends at at 24 dp, the title box at 51 dp
            addView(stack)
        }
        hero.addView(scroller, FrameLayout.LayoutParams(dp(HERO_W), -1, Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(PAD)
        })
        heroColumn = scroller
        if (hidden) {
            scroller.alpha = 0f
            if (revealBy == 0L) revealBy = android.os.SystemClock.uptimeMillis() + REVEAL_WAIT_MS
            main.removeCallbacks(revealAnyway)
            main.postAtTime(revealAnyway, revealBy)
        }
        fitPlot()
        if (m != null) {
            val resolved = resolveHeroFocusTarget(
                saved = savedFocus,
                hasTrailer = trailerButton != null,
                hasStartOver = startOverButton != null,
                castCount = castChips.size,
            )
            val target = heroFocusView(resolved)
            // Android puts a new window's focus on its first focusable view unless one is
            // marked; the rebuilds that used to move it back to Resume are skipped now.
            if (android.os.Build.VERSION.SDK_INT >= 26) target?.isFocusedByDefault = true
            heroTarget = target
            restoreHeroFocus(target)
        }
    }

    private fun plotLines() = titlePlotLines(largeText)
    private var plotFit: android.view.ViewTreeObserver.OnPreDrawListener? = null

    // ChadFlix: a long plot with the buttons, icons and cast under it runs past the screen; the plot gives up lines (to two),
    // preferring 16 dp below the cast, so the page fits without scrolling. More Info has the whole story.
    // Measured before the first frame is drawn, so the full plot never shows for a frame and pushes the buttons down.
    // Run again, from the full plot, when the title box settles to a new height before the reveal.
    private fun fitPlot() {
        // The page's own observer: a replaced (detached) column's would hand back a private one and leave this listener on.
        plotFit?.let { hero.viewTreeObserver.removeOnPreDrawListener(it) }
        plotFit = null
        val scroller = heroColumn ?: return
        val stack = (scroller as ViewGroup).getChildAt(0)
        val story = plot
        story?.maxLines = plotLines()
        plotFit = object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                hero.viewTreeObserver.removeOnPreDrawListener(this)
                plotFit = null
                val frame = scroller.layoutParams as ViewGroup.MarginLayoutParams
                var over = stack.bottom - scroller.height - frame.bottomMargin // past the screen's edge
                var trimmed = false
                if (story != null && over + dp(16) > 0) {
                    val lines = minOf(story.lineCount, story.maxLines)
                    val fitted = maxOf(2, lines - (over + dp(16) + story.lineHeight - 1) / story.lineHeight)
                    if (fitted < lines) { story.maxLines = fitted; over -= (lines - fitted) * story.lineHeight; trimmed = true }
                }
                // Still past the edge (Large text): the column scrolls, its view ending 16 dp up so the cast stops
                // there. Only the view below what is already off screen shrinks: nothing on screen moves.
                val margin = if (over > 0) dp(16) else 0
                if (frame.bottomMargin != margin) { frame.bottomMargin = margin; scroller.layoutParams = frame }
                return !trimmed // a trimmed plot is drawn next frame, at its fitted height
            }
        }.also { hero.viewTreeObserver.addOnPreDrawListener(it) }
    }

    /** One spoken line in the same slot as the former caught-up and premiere copy. */
    private fun nextEpisodeTimeline(video: Video): TextView? {
        val day = parseEpisodeDay(video.released) ?: return null
        @Suppress("DEPRECATION") val locale = resources.configuration.locale
        val pattern = if (android.os.Build.VERSION.SDK_INT >= 24) {
            android.icu.text.DateTimePatternGenerator.getInstance(locale).getBestPattern("MMMMd")
        } else DateFormat.getBestDateTimePattern(locale, "MMMMd")
        val date = SimpleDateFormat(pattern, locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(day)
        val label = getString(R.string.player_next_episode)
        val code = episodeLabel(video)
        // En spaces give the spans the timeline's 6 dp gaps at SMALL, including when text is scaled.
        val words = SpannableStringBuilder("$label\u2002$code${HomeStyle.SEP}$date")
        val dot = label.length + code.length + 3
        words.setSpan(ForegroundColorSpan(TEXT_2), 0, label.length, 0)
        words.setSpan(ForegroundColorSpan(TEXT_3), dot, dot + 1, 0)
        words.setSpan(ForegroundColorSpan(TUNGSTEN), dot + 3, words.length, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            words.setSpan(TypefaceSpan(mediumFace), 0, label.length, 0)
            words.setSpan(TypefaceSpan(mediumFace), dot, dot + 1, 0)
        }
        return footText(SMALL, bold = true, color = TEXT).apply {
            text = words
            // Fit the natural RTL paragraph inside the same slot in the app's left-to-right column.
            setHorizontallyScrolling(false)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minHeight = dp(17)
            val calendar = getDrawable(R.drawable.ic_release_calendar)?.apply { setBounds(0, 0, dp(15), dp(15)) }
            setCompoundDrawablesRelative(calendar, null, null, null)
            compoundDrawablePadding = dp(8)
            contentDescription = "$label, $code, $date"
            isFocusable = false
        }
    }

    /** Where you are, then the small glass icons, and Play and the text buttons beside it under them, just above the cast. */
    private fun addWatch(m: Meta, stack: LinearLayout) {
        val target = playTarget(m)
        val episode = target?.second
        val resumeAt = item?.let { Library.resumeAt(it, target?.first ?: metaId) } ?: 0L
        val videos = m.videos
        val watched = Library.watched(item, videos)
        val airedVideos = videos.filter { it.season > 0 && isEpisodeAired(it.released) }
        val currentVideoId = item?.optJSONObject("state")?.text("video_id")
        val currentVideo = videos.firstOrNull { it.id == currentVideoId }
        val unairedNext = when {
            // Unfinished playback always resumes
            resumeAt > 0 -> null
            // Unpremiered show: first target episode is unaired
            episode != null && !isEpisodeAired(episode.released) -> episode
            // Caught up pointer is unaired
            currentVideo != null && !isEpisodeAired(currentVideo.released) -> currentVideo
            // All aired episodes watched: next in line is unaired
            airedVideos.isNotEmpty() && airedVideos.all { it.id in watched } ->
                videos.firstOrNull { it.season > 0 && !isEpisodeAired(it.released) && it.id !in watched }
            else -> null
        }

        val hasTrailer = m.trailerStreams.isNotEmpty() || m.trailerYtId != null || imdbTrailers.isNotEmpty()

        val timeline = if (episodic) unairedNext?.let(::nextEpisodeTimeline) else null
        val duration = item?.optJSONObject("state")?.optLong("duration") ?: 0L
        // ChadFlix: a show's "Ends at" counts its next episode's own minutes, as More Episodes and Home's card do.
        val runtime = if (hasEpisodes(type, m.videos)) HomeStyle.episodeRuntime(item, m) else HomeStyle.runtimeMs(m.runtime)
        endsLeftMs = HomeStyle.endsLeftMs(runtime, duration, resumeAt)
        showEnds()
        val playLabel = getString(if (resumeAt > 0) R.string.action_resume else R.string.action_play)
        // The buttons rest on the glass pill; a row too wide for the column (long labels at Large text) runs on past its
        // shade, over brighter art, so it rests on the reading glass instead.
        var pastShade = false
        val rest = { if (pastShade) videoGlass(BUTTON_H / 2) else glass(BUTTON_H / 2) }
        // Play (or Resume) stands out at rest: a brighter glass, white at 30% with a 55% white edge.
        val lit = {
            val face = rounded(GLASS_HIGHLIGHT, BUTTON_H / 2).apply { setStroke(dp(1), TEXT and 0x8CFFFFFF.toInt()) }
            if (pastShade) android.graphics.drawable.LayerDrawable(arrayOf(rounded(VIDEO_GLASS_BASE, BUTTON_H / 2), face)) else face
        }
        playButton = titleAction(if (episode == null) playLabel else "$playLabel ${episodeLabel(episode)}", rest = lit).apply {
            setOnClickListener { openSources(target?.first ?: metaId, startOver = false) }
            onCardHold { openSources(target?.first ?: metaId, startOver = false, pick = true) }
        }
        val startOver = if (resumeAt > 0) iconButton("↺", getString(R.string.action_start_over), onFocus = ::showRowWords) {
            openSources(target?.first ?: metaId, startOver = true)
        } else null
        // ChadFlix: Trailer is a word button after Play (before More Episodes); a title without one leaves it out.
        trailerButton = if (hasTrailer) titleAction(getString(R.string.action_trailer), rest = rest).apply { setOnClickListener { playTrailer(m) } } else null
        startOverButton = startOver
        listButton = buildListButton()
        watchTitle = WatchTitle(metaId, type, m.name.ifEmpty { name }, m.poster ?: poster, m.background ?: initialArt).withMeta(m)
        watchlistButton = iconButton("", "", onFocus = ::showRowWords, action = ::pickWatchlists).also(::showWatchlisted)
        // A caught-up show leads with More Episodes in Play's place, on Play's brighter glass.
        guideButton = if (episodic && videos.isNotEmpty()) titleAction(getString(R.string.details_more_episodes), rest = if (unairedNext != null) lit else rest).apply {
            setOnClickListener { showGuide() }
        } else null
        similarButton = iconButton("layers", getString(R.string.details_more_like_this), onFocus = ::showRowWords) { showSimilar() }.apply {
            visibility = if (similarTitles.isEmpty()) View.INVISIBLE else View.VISIBLE // its place is kept: nothing moves when it arrives
        }
        // ChadFlix (owner): the icons first, then Play and the text buttons side by side under them (a caught-up show leads with
        // More Episodes, its schedule between the two rows), and the cast under those.
        if (unairedNext != null && episodic) guideButton?.let { playButton = it }
        // A film that can't be watched yet leads with Notify Me in Play's place (designs C and tbd-C); Sources follows unless it
        // hasn't opened anywhere. Watchable films use Play, Trailer and, when eligible, Watch Party.
        updateBell = null
        if (type == "movie" && awaiting && resumeAt == 0L) {
            val off = getString(R.string.notify_me)
            val on = getString(R.string.notify_on)
            playButton = titleAction(off, rest = lit).apply {
                val bell = getDrawable(R.drawable.ic_notify)!!.mutate()
                val checked = getDrawable(R.drawable.ic_notify_on)!!.mutate() // Notifying: the bell with a check
                setCompoundDrawablesRelativeWithIntrinsicBounds(bell, null, null, null)
                compoundDrawablePadding = dp(6)
                gravity = Gravity.CENTER
                // Notifying rests on the chosen tungsten face and is tungsten when focused; Notify Me is Play's lit pill.
                val chosen = { outlined(CHOSEN_FILL, CHOSEN_EDGE) }
                fun look(focused: Boolean) {
                    val set = notifyFilm != null
                    text = if (set) on else off
                    background = when { focused && set -> rounded(TUNGSTEN, BUTTON_H / 2); focused -> rounded(HomeStyle.WHITE, BUTTON_H / 2)
                        set -> chosen(); else -> lit() }
                    setTextColor(if (focused) BASE else if (set) TUNGSTEN else TEXT)
                    val icon = if (set) checked else bell
                    icon.setTint(currentTextColor)
                    if (compoundDrawablesRelative[0] !== icon) setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
                    // As wide as its longer label, centred, measured with the face it has now: Notify Me and Notifying
                    // swap with nothing beside them moving (the TV audit saw Trailer shift 7 px).
                    minWidth = kotlin.math.ceil(maxOf(paint.measureText(on), paint.measureText(off))).toInt() + compoundPaddingLeft + compoundPaddingRight
                }
                setOnFocusChangeListener { _, has -> look(has) }
                look(false)
                updateBell = { look(isFocused) }
                setOnClickListener { watchTitle?.let { notifyToggle(it) } }
            }
            guideButton = if (!withSources) null else titleAction(getString(R.string.group_streams), rest = rest).apply {
                setOnClickListener { openSources(metaId, startOver = false, pick = true) }
                onCardHold { openSources(metaId, startOver = false) }
            }
        }
        // Watch Party: a released film with a public id, while the room service is wired in; Host Movie opens first.
        val together = if (!awaiting && canHost(type, metaId)) Profiles.active(this)?.let { me ->
            iconButton("party", getString(R.string.room_watch_together), onFocus = ::showRowWords) {
                hostMovieCard(me) { RoomUi.movie = togetherMovie(); openSources(metaId, startOver = false, pick = true, together = true) }
            }.apply { if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false }
        } else null
        togetherButton = together
        val actions = titlePills(playButton, trailerButton, guideButton)
        val icons = listOfNotNull(startOver, listButton, watchlistButton, together, similarButton)
        icons.forEach { it.id = View.generateViewId() }
        rowWords = text("", SMALL, color = TEXT_2).onArt().apply {
            maxLines = 1
            // While More Like This's kept place is empty, the words sit 12 dp from the icon before it.
            if (similarButton?.visibility != View.VISIBLE) translationX = -dp(8 + ICON_BUTTON_H).toFloat()
        }
        // One line each, never squeezed: the row takes the width its labels need, past the column if it must.
        val actionRow = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
                super.onMeasure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), heightMeasureSpec)
        }.apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            actions.forEach { addView(it, wrap().apply { if (childCount > 0) marginStart = dp(8) }) }
            // The labels' advance widths, not a measure pass: cheap enough for every build of the column.
            val natural = actions.sumOf { maxOf(it.minWidth.toDouble(), it.paint.measureText(it.text.toString()).toDouble() + it.compoundPaddingLeft + it.compoundPaddingRight) } + dp(8) * (actions.size - 1)
            if (natural > dp(HERO_W)) { pastShade = true; actions.forEach { it.background = if (it === playButton) lit() else rest() }; updateBell?.invoke() }
        }
        buttonRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            icons.forEach { addView(it, LinearLayout.LayoutParams(dp(ICON_BUTTON_H), dp(ICON_BUTTON_H)).apply { if (childCount > 0) marginStart = dp(8) }) }
            addView(rowWords, wrap().apply { marginStart = dp(12) })
        }
        // Ink to ink at Normal and Large: 24 from the plot to the icons (a section), 16 to the schedule and to the buttons.
        stack.addView(buttonRow, wrap().apply { topMargin = dp(24) })
        timeline?.let { stack.addView(it, wrap().apply { topMargin = dp(16) }) }
        stack.addView(actionRow, wrap().apply { topMargin = dp(16) })
        // The note's line is kept while Notify Me leads or the film is saved, so setting or clearing it moves nothing.
        note = if (type == "movie" && (awaiting || notifyFilm?.ready == true)) {
            val (words, color) = movieNote()
            text(words, 10.5f, color = color).onArt().apply {
                setSingleLine(); ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
            }.also { stack.addView(it, LinearLayout.LayoutParams(-1, dp(15)).apply { topMargin = dp(8) }) }
        } else null
        // Up from a button goes to the icon nearest above it, or back to the icon Down came from; Down from the icons, and Up from the
        // faces (linkCast), go back to the button last focused, kept across rebuilds (Play until one has had the remote); Down from a
        // button goes to the face under it, or back to the face Up came from. The rows end at their ends: the app is left-to-right in
        // every language (no supportsRtl).
        fun mid(v: View) = IntArray(2).also(v::getLocationOnScreen)[0] + v.width / 2
        fun pointUp(button: View) {
            if (button.nextFocusUpId != View.NO_ID) return // the icon Down came from
            button.nextFocusUpId = nearestAbove(mid(button), icons.filter { it.visibility == View.VISIBLE }.map { it.id to mid(it) }) ?: View.NO_ID
        }
        actions.forEach { button ->
            button.id = View.generateViewId()
            val style = button.onFocusChangeListener
            button.setOnFocusChangeListener { v, has ->
                style.onFocusChange(v, has)
                if (has) {
                    upFrom = when (v) { trailerButton -> HeroControlFocus.TRAILER; guideButton -> HeroControlFocus.GUIDE; else -> HeroControlFocus.PLAY }
                    icons.forEach { it.nextFocusDownId = v.id }
                    castChips.forEach { it.nextFocusUpId = v.id }
                    // Only the ways back are remembered: from a face to this button, from this button to its icon.
                    actions.forEach { if (it !== v) { it.nextFocusDownId = View.NO_ID; it.nextFocusUpId = View.NO_ID } }
                    if (v.isLaidOut) pointUp(v) else v.post { if (v.hasFocus()) pointUp(v) }
                }
            }
        }
        icons.forEach { icon ->
            val words = icon.onFocusChangeListener
            icon.setOnFocusChangeListener { v, has ->
                words?.onFocusChange(v, has)
                if (has) actions.forEach { it.nextFocusUpId = if (it.id == v.nextFocusDownId) v.id else View.NO_ID }
            }
        }
        val down = rememberedPill(actions, heroFocusView(HeroFocusState(upFrom)))
        icons.forEach { it.nextFocusDownId = down.id }
        actions.first().nextFocusLeftId = actions.first().id
        actions.last().nextFocusRightId = actions.last().id
        icons.first().nextFocusLeftId = icons.first().id
        icons.last().nextFocusRightId = icons.last().id
        // While More Like This is still hidden, the icon before it ends the row (see loadSimilar).
        icons.lastOrNull { it.visibility == View.VISIBLE }?.let { it.nextFocusRightId = it.id }
    }

    /** A white pill when focused; at [rest] the title's buttons sit on glass (one line each), the guide's seasons on nothing. */
    private fun titleAction(label: String, height: Int = BUTTON_H, sidePadding: Int = 16, rest: (() -> android.graphics.drawable.Drawable)? = null) = text(label, SMALL * 1.1f, bold = true).apply {
        isFocusable = true
        gravity = Gravity.CENTER_VERTICAL
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        minHeight = dp(height)
        setPadding(dp(sidePadding), 0, dp(sidePadding), 0)
        if (rest != null) { maxLines = 1; background = rest() }
        setOnFocusChangeListener { _, focused ->
            background = if (focused) rounded(HomeStyle.WHITE, height / 2) else rest?.invoke()
            setTextColor(if (focused) BASE else TEXT)
        }
    }

    private fun seasonCountLabel(count: Int): String? = if (count > 0)
        resources.getQuantityString(R.plurals.seasons, count, count) else null

    private fun ratingsFor(m: Meta) = shownRatings("both", m.rating, mdbScores["letterboxd"], mdbScores["tomatoes"])

    private fun buildMetadataRow(m: Meta, group: LinearLayout? = null, previous: List<Pair<String, String>>? = null): LinearLayout {
        val detailed = group == null
        val episodic = hasEpisodes(type, m.videos)
        val seasonCount = if (episodic) {
            seasonCountLabel(m.videos.map { it.season }.distinct().count { it > 0 })
        } else null
        val genreText = if (detailed) {
            m.genres.take(3).joinToString(" / ").ifEmpty { null }
        } else {
            m.genres.firstOrNull()
        }
        val length = titleLength(episodic, m.runtime) { factsDuration(HomeStyle.factsTiming(type, m, item), m.runtime) }
        val lengthParts = if (detailed) listOfNotNull(seasonCount, length) else listOfNotNull(seasonCount ?: length)
        // ChadFlix: a film only in cinemas says so: "In Theaters Only · Streaming in 5 Days" ([CinemaOnly]). A watched film's line
        // doesn't say "Watched" (owner, .18): the poster corners and More Episodes still do.
        val status = if (detailed) theaterStatus(m.id) else null
        // An announced film leads with Upcoming (tbd-C b); the status is tungsten, as on the posters.
        val facts = if (detailed && upcoming) factsLine(status, m.year, genreText, *lengthParts.toTypedArray())
            else factsLine(m.year, status, genreText, *lengthParts.toTypedArray())
        val (row, inline) = if (detailed) emptyList<Pair<String, String>>() to ratingsFor(m)
            else titleRatings(heroRatings, hasRatingRow.takeIf { revealed })
        val factsView = text(facts, SMALL, color = TEXT_2).onArt().apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            val at = status?.let { facts.indexOf(it) } ?: -1
            if (at >= 0) text = android.text.SpannableString(facts).apply {
                setSpan(android.text.style.ForegroundColorSpan(TUNGSTEN), at, at + status!!.length, 0)
            }
        }
        val metadata = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false // each word's shadow runs past its own box; clipped, it showed as a faint rectangle
            if (!detailed) minimumHeight = dp(17) // ChadFlix: a missing certificate or facts doesn't shift the rows below
            certificate?.let { cert ->
                addView(text(cert, 9.5f, bold = true, color = TEXT_2).apply {
                    includeFontPadding = false
                    setLineSpacing(0f, 1f)
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(3).toFloat()
                        setStroke(dp(1), GLASS_EDGE)
                    }
                })
                if (facts.isNotBlank()) addView(text(HomeStyle.SEP, SMALL, color = TEXT_2).onArt())
            }
            // Wrap short facts snugly. Only the facts give up width to the scores on a long line.
            if (!detailed || facts.isNotBlank()) addView(factsView, wrap().apply { weight = 1f })
            if (inline.isNotEmpty()) {
                if (facts.isNotBlank() || certificate != null) addView(text(HomeStyle.SEP, SMALL, color = TEXT_2).onArt())
                addRatingLogos(this, inline, scoreGap = 4, previous = previous)
            }
        }
        if (group == null) return metadata
        if (!revealed) hasRatingRow = row.isNotEmpty()
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false // as above
            if (row.isEmpty()) visibility = View.GONE else addRatingLogos(this, row, scoreGap = 4, previous = previous)
        }
        group.removeAllViews()
        group.addView(metadata, wrap())
        group.addView(line, ratingsMargins(metadata, factsView, line))
        return group
    }

    /**
     * The plot's 13 dp gap starts at the facts' descenders on a compact page. With a separate row it starts
     * at the bottom of the 13 dp logos, whose tops sit 16 dp below the facts' baseline.
     */
    private fun ratingsMargins(meta: LinearLayout, facts: TextView, line: LinearLayout) = wrap().apply {
        val key = inkCacheKey()
        if (inkKey != key) { inkKey = key; inkMeta = null; inkPlotCap = 0 }
        val compact = line.visibility == View.GONE
        val ink = inkMeta?.takeIf { compact || it.size == 3 } ?: run {
            val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            meta.measure(any, any)
            val baseline = (meta.measuredHeight - facts.measuredHeight) / 2 + facts.baseline
            if (compact) return@run intArrayOf(meta.measuredHeight - baseline)
            line.measure(any, any)
            val logo = line.getChildAt(0).layoutParams.height // addRatingLogos' logo height
            val logoTop = (line.measuredHeight - logo) / 2
            intArrayOf(meta.measuredHeight - baseline, logoTop, line.measuredHeight - logoTop - logo)
        }.also { if (it.size == 3 || inkMeta == null) inkMeta = it }
        if (compact) {
            // A withdrawn row keeps its revealed depth.
            val depth = if (hasRatingRow) dp(16) + dp(13) else Math.round(facts.paint.fontMetrics.descent)
            (meta.layoutParams as LinearLayout.LayoutParams).bottomMargin = depth - ink[0]
            return@apply
        }
        topMargin = dp(16) - ink[0] - ink[1]
        bottomMargin = -ink[2]
    }

    /** What the ink offsets depend on: density (the app's Text and Poster Size), the TV's text size and the language. */
    private fun inkCacheKey() = "${resources.displayMetrics.density} ${resources.configuration.fontScale} ${java.util.Locale.getDefault()}"

    private fun episodeLabel(video: Video) = episodeCode(video.season, video.episode)

    /**
     * A-736: the episode's own name, beside a badge that already says "S2 E1": a leading "Episode 83" or "Episode 2:"
     * from the data (English, or the app's language's word) goes, so a row shows one number. Blank when that was all.
     */
    private fun episodeName(video: Video) = video.title.replace(episodeWords, "").trim()

    /** The raw string's word (not formatted: Arabic writes the 0 as "٠"), built once, not per row bound. */
    private val episodeWords by lazy {
        val word = Regex.escape(getString(R.string.episode_number).substringBefore('%').trim())
        Regex("""^\s*(?:Episode|$word)\s*\d+\b\s*(?:[:.\-–—]\s*)?""", RegexOption.IGNORE_CASE)
    }


    /** What Play opens: the episode Continue Watching points at, or the first episode, or the movie itself. */
    private fun playTarget(m: Meta?): Pair<String, Video?>? {
        val videos = m?.videos.orEmpty()
        item?.let { entry ->
            val saved = Library.savedVideoId(entry)
            if (Library.resumeAt(entry, saved) > 0 || Library.nextEpisodePending(entry)) {
                return saved to videos.firstOrNull { it.id == saved }
            }
        }
        if (videos.isEmpty()) return metaId to null
        val current = item?.optJSONObject("state")?.text("video_id")
        val video = videos.firstOrNull { it.id == current } ?: videos.firstOrNull { it.season > 0 } ?: videos.first()
        return video.id to video
    }

    private fun buildListButton(): TextView {
        val inList = Library.inList(item)
        return iconButton(if (inList) "liked" else "like", getString(if (inList) R.string.like_added else R.string.like_add),
            onFocus = ::showRowWords, action = ::toggleList)
    }

    private fun showRowWords(@Suppress("UNUSED_PARAMETER") focused: Boolean) {
        // A blur comes before the next button's focus: read the focus once both have happened. English is Title Case with
        // small words lower ("Add to Watchlist"), each part after a "·" starting a capital; other languages keep their own case.
        rowWords?.post {
            val words = currentFocus?.takeIf { it.parent === buttonRow }?.contentDescription?.toString().orEmpty()
            rowWords?.text = if (java.util.Locale.getDefault().language != "en") words
                else words.split(" · ").joinToString(" · ", transform = HomeStyle::titleCase)
        }
    }

    private fun showWatchlisted(button: TextView) {
        val title = watchTitle ?: return
        val count = Settings.watchlists(this).all().count { list -> list.items.any(title::matches) }
        button.text = if (count > 0) "saved" else "save"
        button.contentDescription = if (count > 0) getString(R.string.watchlist_in, plural(R.plurals.watchlist_count, count))
            else getString(R.string.add_to_a_watchlist)
        button.invalidate()
        if (button.isFocused) showRowWords(true)
    }

    /** A-804: always the Add to a Watchlist picker, its lists ticked, as the hold menu opens it; the icon follows what it did. */
    private fun pickWatchlists() {
        val title = watchTitle ?: return
        saveToWatchlist(title) { showWatchlisted(watchlistButton) }
    }

    private fun toggleList() {
        val profile = Profiles.active(this)?.takeIf { it.authKey == key } ?: return
        val dates = Library.listDates(this, profile.id)
        val add = !Library.inList(item)
        editLibrary({ Library.setInList(it, add) }, R.string.list_update_failed, listDates = dates) {
            listButton.text = if (add) "liked" else "like"
            listButton.contentDescription = getString(if (add) R.string.like_added else R.string.like_add)
            listButton.invalidate()
            if (listButton.isFocused) showRowWords(true)
        }
    }

    // ---------- glass and episode guide ----------

    private fun buildGuide(videos: List<Video>) {
        // Rebuilding an open guide should keep the viewer on the same season and episode.
        val browsingSeason = if (guideOpen) selectedSeason else savedSeason.takeIf { it >= 0 }
        val browsingEpisode = if (guideOpen) {
            if (!seasonStrip.hasFocus()) guideRows.selectedItem as? Video else null
        } else if (browsingSeason != null) {
            val number = intent.getIntExtra("savedEpisode", -1)
            videos.firstOrNull { it.season == browsingSeason && it.episode == number }
        } else null
        readParts()
        if (::guide.isInitialized) {
            setGuideHover(null)
            for (i in 0 until guideRows.childCount) (guideRows.getChildAt(i) as? EpisodeCard)?.let { Images.retainForRebuild(it.still) }
            root.removeView(guide)
        }
        guideOpen = false
        val x = dp(PAD)
        val width = resources.displayMetrics.widthPixels - 2 * x
        val railWidth = width / 3
        val rightX = x + railWidth + dp(36) // D33: the scroll rail's 11 dp dash with 12 dp each side
        guide = FrameLayout(this).apply { visibility = View.GONE }
        val smallLogo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_START }
        guide.addView(smallLogo, FrameLayout.LayoutParams(dp(150), dp(42)).apply {
            marginStart = x; topMargin = dp(27)
        })
        val fallback = text(meta?.name ?: name, SERIF_TITLE, serif = true).onArt().apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; visibility = View.GONE
        }
        guide.addView(fallback, FrameLayout.LayoutParams(dp(250), -2).apply {
            marginStart = x; topMargin = dp(28)
        })
        // The title page's logo and rule: cropped to its ink, and too dim to read on the dark page (Severance's black
        // logo, tv9) the white name stands in, its darkness read as it was decoded.
        Images.load(meta?.logo ?: Images.logoFor(metaId), smallLogo, Images.TITLE_LOGO_PX, urgent = true, look = Images.trimmedLogo, failed = {
            smallLogo.visibility = View.GONE; fallback.visibility = View.VISIBLE
        }) {
            val bitmap = (smallLogo.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@load
            if (Images.darkLogo(bitmap)) { smallLogo.visibility = View.GONE; fallback.visibility = View.VISIBLE }
        }

        val groups = videos.groupBy { it.season }
        val count = groups.keys.count { it > 0 }
        guide.addView(text(factsLine(meta?.year, seasonCountLabel(count)), SMALL, color = TEXT_2), // the facts' big dot (A-024)
            FrameLayout.LayoutParams(railWidth, -2).apply { marginStart = x; topMargin = dp(80) })
        seasonStrip = column(Gravity.START)
        guide.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            addView(seasonStrip)
        }, FrameLayout.LayoutParams(railWidth, -1).apply {
            marginStart = x; topMargin = dp(112); bottomMargin = dp(24)
        })
        guideHeading = text("", 22f, bold = true)
        guide.addView(guideHeading, FrameLayout.LayoutParams(-2, -2).apply {
            marginStart = rightX; topMargin = dp(28)
        })
        // A row is scrolled fully into view in one key press. ListView scrolls at most a third of its height per press, less than a
        // row and its gap at Large text, so the row it moved to stayed cut off at the top or bottom; at Normal a row fits anyway.
        guideRows = object : ListView(this) {
            override fun getMaxScrollAmount() = height
            // ChadFlix: a row cut by the list's top edge isn't drawn until it's back in full view (the owner's pick over a fade).
            // The selected row is always whole, and the focus ring is drawn after the rows.
            override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long) =
                child.top >= 0 && super.drawChild(canvas, child, drawingTime)
            // ChadFlix (owner): the episode above the chosen one is always whole (when both fit), and no cut row leaves blank
            // space at the top: the next row comes up to the edge instead, and the last row is cut at the bottom as rows are
            // mid-list. At the end of the list, where it can't scroll further, the rows are drawn that much higher.
            /** Where the chosen row's top should be for that, or null where it is. */
            fun wantedTop(): Int? {
                val chosen = selectedView ?: return null
                val first = getChildAt(0) ?: return null
                val at = selectedItemPosition
                if (at > 0) {
                    // Not laid out yet (above the list): as tall as the chosen row; the next pass corrects it.
                    val aboveTop = getChildAt(at - firstVisiblePosition - 1)?.top ?: (chosen.top - dividerHeight - chosen.height)
                    val shift = paddingTop - aboveTop
                    if (shift > 0 && chosen.bottom + shift <= height - paddingBottom) return chosen.top + shift
                }
                return if (first.top < paddingTop && first !== chosen) chosen.top - (first.bottom + dividerHeight - paddingTop) else null
            }
            override fun layoutChildren() {
                super.layoutChildren()
                translationY = 0f
                for (pass in 0 until 2) {
                    val top = wantedTop() ?: break
                    // Laid out again at once (its request is ignored mid-layout), so the focus ring moves with the row.
                    setSelectionFromTop(selectedItemPosition, top - paddingTop)
                    super.layoutChildren()
                    if (selectedView?.top != top) break // the list's end holds it
                }
                val first = getChildAt(0)
                if (first != null && first.top < paddingTop && first !== selectedView) translationY = (paddingTop - first.bottom - dividerHeight).toFloat()
                updateGuideHover()
            }
            // Up and Down move the rows themselves, without a layout: one is asked for, set before the frame is drawn.
            override fun onKeyDown(keyCode: Int, event: KeyEvent) = super.onKeyDown(keyCode, event).also {
                if (it && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) &&
                    (translationY != 0f || wantedTop() != null)) requestLayout()
            }
        }.apply {
            val rows = this
            divider = null
            dividerHeight = dp(12)
            isVerticalScrollBarEnabled = false
            // The list owns D-pad selection. Its selector outlines just the thumbnail.
            val ring = rounded(android.graphics.Color.TRANSPARENT, 8).apply { setStroke(dp(2), TEXT) }
            selector = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), object : android.graphics.drawable.DrawableWrapper(ring) {
                    override fun onBoundsChange(bounds: android.graphics.Rect) {
                        // The still's own height, centred as the row centres it: a long plot (Large text) makes the row taller
                        // than its still, and the ring stays on the still (tv-second).
                        val h = dp(EPISODE_WIDTH * 9 / 16)
                        val top = if (bounds.height() > h) bounds.centerY() - h / 2 else bounds.top
                        val left = if (rows.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right - dp(EPISODE_WIDTH) else bounds.left
                        drawable?.setBounds(left, top, left + dp(EPISODE_WIDTH), if (bounds.height() > h) top + h else bounds.bottom)
                    }
                })
            }
            setDrawSelectorOnTop(true)
            setOnFocusChangeListener { _, _ -> updateGuideHover() }
            setOnItemClickListener { _, row, position, _ ->
                val video = getItemAtPosition(position) as Video
                if (isEpisodeAired(video.released)) {
                    val shown = row === guideHover && guideHover?.peeked == true
                    setGuideHover(null)
                    openSources(video.id, startOver = false, next = videos.getOrNull(videos.indexOf(video) + 1)?.id,
                        label = episodeLabel(video), shownEpisode = shown)
                }
            }
            setOnItemLongClickListener { _, _, position, _ ->
                val video = getItemAtPosition(position) as Video
                setGuideHover(null)
                episodeMenu(video)
                true
            }
        }
        guide.addView(guideRows, FrameLayout.LayoutParams(-1, -1).apply {
            marginStart = rightX; marginEnd = x; topMargin = dp(72); bottomMargin = dp(24)
        })
        guideAdapter = EpisodeAdapter()
        guideRows.adapter = guideAdapter
        selectedSeason = browsingEpisode?.let { selected -> videos.firstOrNull { it.id == selected.id }?.season }
            ?: browsingSeason?.takeIf { it in groups } ?: playTarget(meta)?.second?.season ?: videos.first().season
        seasonButtons = groups.mapValues { (season, episodes) ->
            val row = titleAction(seasonName(season), height = 37, sidePadding = 18)
            val number = text("", SMALL).apply { setSingleLine() }
            seasonCount(row, number, season, episodes.size)
            val tile = FrameLayout(this).apply {
                addView(row, FrameLayout.LayoutParams(-1, -2))
                addView(number, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(16) })
            }
            fun style(focused: Boolean) {
                row.background = when {
                    focused -> rounded(HomeStyle.WHITE, BUTTON_H / 2)
                    season == selectedSeason -> rounded(GLASS_EDGE, BUTTON_H / 2)
                    else -> null
                }
                row.setTextColor(if (focused) BASE else TEXT)
                number.setTextColor(if (focused) BASE else TEXT_2)
            }
            row.setOnFocusChangeListener { _, focused ->
                if (focused && season != selectedSeason) {
                    val previous = selectedSeason
                    selectedSeason = season
                    seasonButtons[previous]?.background = null
                    fillGuide()
                }
                style(focused)
            }
            row.setOnClickListener { guideRows.requestFocus() }
            row.setOnLongClickListener { seasonMenu(season); true }
            style(false)
            seasonStrip.addView(tile)
            row
        }
        addScrollRail(guide, guideRows, null) // between the season pills and episode cards
        // A-016: the chosen row opens (its air date and whole plot); the rail keeps its selection updates.
        val rail = guideRows.onItemSelectedListener
        guideRows.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>, view: View?, position: Int, id: Long) {
                for (i in 0 until guideRows.childCount) (guideRows.getChildAt(i) as? EpisodeCard)?.open(guideRows.getChildAt(i) === view)
                updateGuideHover()
                rail?.onItemSelected(parent, view, position, id)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>) {
                setGuideHover(null)
                rail?.onNothingSelected(parent)
            }
        }
        root.addView(guide, FrameLayout.LayoutParams(-1, -1))
        fillGuide()
        if (browsingSeason != null) {
            showGuide()
            browsingEpisode?.let { focusGuideEpisode(it.id) }
        }
    }

    private fun updateGuideHover() {
        setGuideHover(if (guideOpen && guideRows.isFocused && guideRows.hasWindowFocus()) guideRows.selectedView as? EpisodeCard else null)
    }

    private fun setGuideHover(card: EpisodeCard?) {
        if (card === guideHover) return
        val old = guideHover
        guideHover = card
        old?.hover(false)
        card?.hover(true)
    }

    /**
     * ChadFlix (design A, Progress Line): the still with its S/E badge and, for a watched or started episode, Home's Continue Watching
     * bar inside it (clear of the focus ring) and the films' corner time ("Watched", or "47m Left"); then the title with its
     * runtime ("Woe's Hollow  ·  54m": the title gives way, the runtime stays whole), and the story. No black and white for
     * episodes: the still keeps its colour. With Blur Episode Thumbnails on, an untouched episode's still is blurred and its
     * story gives way to blank [hidden] lines.
     */
    private inner class EpisodeCard : LinearLayout(this@DetailsActivity) {
        val frame = FrameLayout(context).apply { background = rounded(BASE, 8); clipToOutline = true }
        val still = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val badge = text("", SMALL, bold = true).onArt().apply {
            background = rounded(0xB0000000.toInt(), 4); setPadding(dp(4), 0, dp(4), 0)
        }
        val saved = partChip("", TUNGSTEN)
        fun savedMark(video: Video) {
            val id = "$metaId:${video.season}:${video.episode}"
            val liked = id in likedParts
            val listed = id in listedParts
            saved.visibility = if (liked || listed) View.VISIBLE else View.GONE
            saved.text = when {
                liked && listed -> getString(R.string.lbx_liked) + " · " + getString(R.string.saved_watchlist)
                liked -> getString(R.string.lbx_liked)
                listed -> getString(R.string.saved_watchlist)
                else -> null
            }
        }
        val corner = dp(EPISODE_WIDTH * 9 / 16).let { h -> cornerTime(h, h - dp(16), 64, showEnd = false) }
        // One line, cut by letter, not wrapped at a word (tv10). The cut stops short of the room it was given, by the space it
        // drops before "…" and the part of a letter that didn't fit, and the runtime came after the room, not the "…" (tv11:
        // "The Grim Barbarity of…" then three times the usual gap). So the box ends at the cut text's own width, and the
        // runtime follows it as closely as it follows a whole title ("Hide and Seek  ·  44m").
        val title = text("", BODY, bold = true, view = object : TextView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                val line = layout?.takeIf { it.lineCount == 1 } ?: return
                val shown = kotlin.math.ceil(line.getLineWidth(0)).toInt() + totalPaddingLeft + totalPaddingRight
                if (shown < measuredWidth) setMeasuredDimension(shown, measuredHeightAndState)
            }
        }).apply { maxLines = 1; setHorizontallyScrolling(true); ellipsize = TextUtils.TruncateAt.END }
        val runtime = text("", SMALL, color = TEXT_2).apply { maxLines = 1 }
        // Large text (the TV's or the app's) gives up a line.
        val story = plotText("", SMALL).apply {
            maxLines = episodeStoryLines(largeText); ellipsize = TextUtils.TruncateAt.END
        }
        // A hidden story (design B, Hidden Story Lines): blank lines on the story's line spacing, one fewer than its limit, the
        // last one short, the same on every row so they don't tell its length. Focus doesn't reveal it, and TalkBack never hears it.
        val hidden = column(Gravity.START).apply {
            contentDescription = getString(R.string.story_hidden)
            val thick = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, 8f, resources.displayMetrics).toInt()
            val last = story.maxLines - 2
            for (line in 0..last) addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                weightSum = 1f
                addView(View(context).apply { background = HomeStyle.pill(GLASS_EDGE) },
                    LayoutParams(0, thick, if (line == last) 0.54f else if (line == 0) 1f else 0.91f))
            }, LayoutParams(-1, story.lineHeight))
        }
        val storySlot = FrameLayout(context).apply {
            addView(story, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
            addView(hidden, FrameLayout.LayoutParams(-1, -2))
        }
        private var peekVideo: Video? = null
        private var hidePlot = false
        private var hint: TextView? = null
        private var reveal: ValueAnimator? = null
        private var blurredStill: Drawable? = null
        var peeked = false
            private set

        fun bindStory(video: Video, spoils: Boolean) {
            if (guideHover === this) setGuideHover(null)
            hidePlot = spoils && !video.overview.isNullOrBlank()
            peekVideo = video.takeIf { spoils && (hidePlot || !it.thumbnail.isNullOrBlank() || !meta?.background.isNullOrBlank()) }
            story.text = if (hidePlot) null else video.overview
            story.visibility = if (hidePlot) View.INVISIBLE else View.VISIBLE
            hidden.visibility = if (hidePlot) View.VISIBLE else View.GONE
            storySlot.layoutParams.height = if (hidePlot) story.lineHeight * episodeStoryLines(largeText) else LayoutParams.WRAP_CONTENT
            // Center the expanded slot, then keep the approved shift at either text size.
            (storySlot.parent as View).translationY = if (hidePlot) story.lineHeight / 2f - dp(8) else 0f
        }

        fun hover(on: Boolean) {
            if (!on) {
                hidePeek()
                hint?.apply { animate().cancel(); visibility = View.INVISIBLE }
            } else if (peekVideo != null) {
                val cue = hint ?: episodePeekHint().also {
                    hint = it
                    frame.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                }
                labelHint()
                cue.visibility = View.VISIBLE
                cue.alpha = if (animationsOn()) 0f else 1f
                if (cue.alpha == 0f) cue.enter(FOCUS_MS).alpha(1f).start()
            }
        }

        /** The hint's dark label, only where the hidden still is too bright behind the words. A late still asks again. */
        fun labelHint() {
            val cue = hint ?: return
            if (peeked || peekVideo == null || guideHover !== this) return
            val width = dp(EPISODE_WIDTH)
            cue.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
            val left = (width - cue.measuredWidth) / 2 // centred, in either direction
            val words = android.graphics.Rect(left + cue.paddingLeft, cue.paddingTop,
                left + cue.measuredWidth - cue.paddingRight, cue.measuredHeight - cue.paddingBottom)
            val picture = (still.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap // none: the dark placeholder
            cue.background.alpha =
                if (picture != null && needsPeekLabel(picture, words, width, dp(EPISODE_WIDTH * 9 / 16))) 255 else 0
        }

        fun showPeek(): Boolean {
            val video = peekVideo ?: return false
            if (peeked) return false
            peeked = true
            val animated = animationsOn()
            hint?.apply { animate().cancel(); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            val hintAlpha = hint?.alpha ?: 0f
            if (hidePlot) {
                story.text = video.overview
                story.alpha = if (animated) 0f else 1f
                story.visibility = View.VISIBLE
                hidden.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                announceForAccessibility(video.overview) // TalkBack doesn't read a focused row again when its words change
            }
            fun fade(amount: Float) {
                story.alpha = amount
                hidden.alpha = 1f - amount
                hint?.alpha = hintAlpha * (1f - amount / .4f).coerceAtLeast(0f)
            }
            if (animated) reveal = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ENTER_MS
                interpolator = EASE_OUT
                addUpdateListener { fade(it.animatedFraction) }
                start()
            } else fade(1f)
            if (video.thumbnail.isNullOrBlank() && meta?.background.isNullOrBlank()) return true
            blurredStill = still.drawable
            Images.load(video.thumbnail?.takeIf { it.isNotBlank() }, still, dp(EPISODE_WIDTH), orElse = meta?.background,
                tagByVariant = true, keep = true) {
                val before = blurredStill
                val sharp = still.drawable
                if (peeked && animated && before != null && sharp != null) {
                    still.setImageDrawable(TransitionDrawable(arrayOf(before, sharp)).apply {
                        isCrossFadeEnabled = true
                        startTransition(ENTER_MS.toInt())
                    })
                }
            }
            return true
        }

        fun hidePeek() {
            if (!peeked) return
            peeked = false
            reveal?.cancel()
            reveal = null
            if (hidePlot) {
                story.visibility = View.INVISIBLE
                story.text = null
                hidden.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                // Said only if the remote is still on this row once the key is done (Down on the last one): another row reads itself.
                post {
                    if (hidePlot && !peeked && guideRows.isFocused && guideRows.hasWindowFocus() && guideRows.selectedView === this) {
                        announceForAccessibility(getString(R.string.story_hidden))
                    }
                }
            }
            story.alpha = 1f
            hidden.alpha = 1f
            hint?.apply { alpha = 1f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO }
            still.tag = null // invalidate a sharp decode, even when the previous still hasn't arrived yet
            still.setImageDrawable(blurredStill)
            blurredStill = null
            val video = peekVideo ?: return
            if (still.drawable == null) Images.load(video.thumbnail, still, dp(EPISODE_WIDTH), orElse = meta?.background,
                look = peekStill, tagByVariant = true) { labelHint() }
        }
        var progress: View? = null
        var shut: CharSequence = "" // the badge's words, and with the air date once the row is chosen (A-016)
        var opened: CharSequence = ""
        var name = "" // the title's words and the runtime's ("1h 7m"), set once per bind
        var time: String? = null
        /** A-016: the chosen row shows its air date and its whole plot; the others their first lines. */
        fun open(on: Boolean) {
            story.maxLines = if (on && !hidePlot) Int.MAX_VALUE else episodeStoryLines(largeText)
            title.maxLines = if (on) 2 else 1 // the chosen row's whole name ("The Happiness of All Mankind" at Large, tv5-main)
            title.setHorizontallyScrolling(!on) // the others: one line cut by letter, the runtime right after it
            badge.text = if (on) opened else shut
            if (saved.visibility == View.VISIBLE) {
                // Keep the full air date. Stack the mark above it only when both chips won't fit.
                badge.measure(0, 0)
                saved.measure(0, 0)
                saved.translationY = if (badge.measuredWidth + saved.measuredWidth > dp(EPISODE_WIDTH - 20))
                    -(badge.measuredHeight + dp(4)).toFloat() else 0f
            }
            // Its name may wrap: the runtime follows the last word ("Mankind  ·  1h 7m"), not the far edge (tv7-main).
            val inline = time?.takeIf { on && name.isNotEmpty() }
            val words: CharSequence = if (inline == null) name else withNote(name, inline, BODY)
            if (title.text.toString() != words.toString()) title.text = words // only the rows whose words change lay out again
            runtime.visibility = if (inline != null) View.GONE else View.VISIBLE
        }
        init {
            gravity = Gravity.CENTER_VERTICAL
            frame.addView(still, FrameLayout.LayoutParams(-1, -1))
            frame.addView(corner, FrameLayout.LayoutParams(dp(EPISODE_WIDTH * 9 / 16), dp(64), Gravity.TOP or Gravity.END))
            frame.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                marginStart = dp(8); bottomMargin = dp(12) // 4 dp above the bar, on every row
            })
            frame.addView(saved, FrameLayout.LayoutParams(-2, dp(17), Gravity.BOTTOM or Gravity.END).apply {
                marginStart = dp(8); marginEnd = dp(8); bottomMargin = dp(12)
            })
            addView(frame, LayoutParams(dp(EPISODE_WIDTH), dp(EPISODE_WIDTH * 9 / 16)))
            addView(column(Gravity.START).apply {
                // A wrapping line whose title alone takes the weight: it shrinks (and ends in "…") before the runtime does.
                addView(LinearLayout(context).apply {
                    addView(title, LayoutParams(-2, -2, 1f))
                    addView(runtime, LayoutParams(-2, -2))
                }, LayoutParams(-2, -2))
                addView(storySlot, LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }, LayoutParams(0, -2, 1f).apply { marginStart = dp(24) })
        }

        /** The bar shows how far ([episodeBar]); [said] goes in the still's corner. Set once per bind. */
        fun mark(said: String?, seen: Float) {
            progress?.let(frame::removeView)
            progress = if (seen > 0f) HomeStyle.bar(context, seen).also {
                frame.addView(it, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM).apply { setMargins(dp(8), 0, dp(8), dp(4)) })
            } else null
            cornerWords(corner.getChildAt(0) as TextView, said) // "47 min restantes" at Large: two lines, not cut
            corner.visibility = if (said == null) View.INVISIBLE else View.VISIBLE
        }
    }

    private fun fillGuide() {
        setGuideHover(null)
        guideHeading.text = seasonName(selectedSeason)
        guideAdapter.fill(meta?.videos.orEmpty())
        val targetId = playTarget(meta)?.first
        guideRows.setSelection(guideAdapter.episodes.indexOfFirst { it.id == targetId }.coerceAtLeast(0))
    }

    private inner class EpisodeAdapter : BaseAdapter() {
        var episodes = emptyList<Video>()
            private set
        private var watched = emptySet<String>()
        private var leftOff: SharedPreferences? = null
        private var blur = false

        fun fill(videos: List<Video>) {
            episodes = videos.filter { it.season == selectedSeason }
            watched = Library.watched(item, videos)
            leftOff = Profiles.active(this@DetailsActivity)?.let { Library.leftOff(this@DetailsActivity, it.id) }
            blur = Settings.blurThumbnails(this@DetailsActivity)
            notifyDataSetChanged()
        }

        override fun getCount() = episodes.size
        override fun getItem(position: Int) = episodes[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val video = getItem(position)
            return ((convertView as? EpisodeCard) ?: EpisodeCard()).apply {
                name = episodeName(video)
                title.visibility = if (name.isEmpty()) View.GONE else View.VISIBLE // no name: the badge alone numbers it
                val state = item?.optJSONObject("state")?.takeIf { it.text("video_id") == video.id }
                val duration = state?.optLong("duration") ?: 0L
                val length = video.runtime
                val minutes = episodeMinutes(length, duration)
                val resume = item?.let { Library.resumeAt(it, video.id) } ?: 0L
                val started = resume in 1 until duration
                val seen = video.id in watched
                // "47m", "1h 5m", "2h" (D01), in the viewer's language.
                time = (when {
                    minutes >= 60 && minutes % 60 == 0L -> getString(R.string.guide_hours, minutes / 60)
                    minutes >= 60 -> getString(R.string.guide_hours_minutes, minutes / 60, minutes % 60)
                    minutes > 0 -> getString(R.string.guide_minutes, minutes)
                    else -> length?.trim()
                })?.takeIf { it.isNotEmpty() }
                runtime.text = time?.let { if (name.isEmpty()) it else DOT + it }
                val spoils = episodeSpoils(blur, seen, resume, duration)
                bindStory(video, spoils)
                val aired = isEpisodeAired(video.released)
                val airs = if (aired) null else airDay(video.released)?.let { getString(R.string.airs_on, it) }
                shut = listOfNotNull(episodeLabel(video), airs).joinToString(HomeStyle.SEP)
                opened = listOfNotNull(episodeLabel(video), airs ?: airDay(video.released, year = true)).joinToString(HomeStyle.SEP)
                savedMark(video)
                open(position == guideRows.selectedItemPosition)
                mark(episodeCorner(seen, if (started) timeLeft(duration, resume) else null, getString(R.string.card_watched)),
                    episodeBar(started, resume, duration, seen, leftOff?.getFloat(video.id, 0f)?.takeIf { it > 0f }))
                Images.load(video.thumbnail, still, dp(EPISODE_WIDTH), orElse = meta?.background,
                    look = if (spoils) peekStill else null, tagByVariant = true) { labelHint() }
            }
        }
    }

    private fun showGuide() {
        if (!::guide.isInitialized || guideOpen) return
        val initialSeason = selectedSeason
        guideOpen = true
        hero.visibility = View.INVISIBLE
        guide.visibility = View.VISIBLE
        if (savedSeason < 0 && animationsOn()) {
            guide.alpha = 0f
            guide.translationY = dp(28).toFloat()
            guide.enter().alpha(1f).translationY(0f).start()
            heroArt.animate().alpha(GUIDE_ART).setDuration(ENTER_MS).withEndAction { refrost() }.start()
        } else {
            guide.alpha = 1f
            guide.translationY = 0f
            heroArt.alpha = GUIDE_ART
            refrost()
        }
        leftShade(false)
        seasonButtons[initialSeason]?.requestFocus()
    }

    private fun hideGuide() {
        guideOpen = false
        setGuideHover(null)
        heroArt.enter().alpha(1f).withEndAction { refrost() }.start()
        leftShade(true)
        guide.exit().alpha(0f).translationY(dp(24).toFloat()).withEndAction {
            guide.visibility = View.GONE
            revealHero(HeroControlFocus.GUIDE)
        }.start()
    }

    private fun editLibrary(change: (JSONObject) -> Unit, title: Int = R.string.library_edit_failed,
                            previous: Failure? = null, listDates: SharedPreferences? = null, done: () -> Unit) {
        if (savingEdit) return
        savingEdit = true
        val entry = Library.newItem(metaId, type, meta?.name ?: name, meta?.poster ?: poster)
        background({
            Stremio.editLibrary(key, metaId, entry, listDates, change)
        }) { result ->
            savingEdit = false
            if (isFinishing) return@background
            result.onSuccess {
                previous?.let { FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, it, recovered = true) }
                itemChangedHere = true
                item = it
                done()
            }.onFailure {
                val failure = failureOf(it)
                FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, failure)
                choose(getString(title), listOf(getString(R.string.action_try_again), getString(R.string.action_cancel)),
                    getString(failure.advice)) { choice -> if (choice == 0) editLibrary(change, title, failure, listDates, done) }
            }
        }
    }

    private fun focusGuideEpisode(id: String) {
        val position = (0 until guideRows.count).firstOrNull { (guideRows.getItemAtPosition(it) as Video).id == id }
        guideRows.requestFocus()
        if (position != null) guideRows.setSelection(position)
    }

    private fun refreshAfterEdit(focusEpisodeId: String? = null, focusSeason: Int? = null) {
        fillGuide()
        if (anyOverlayOpen()) heroNeedsRefresh = true else meta?.let(::showHero)
        if (focusEpisodeId != null) {
            focusGuideEpisode(focusEpisodeId)
        } else if (focusSeason != null) {
            seasonButtons[focusSeason]?.requestFocus()
        }
    }

    private fun episodeMenu(video: Video) {
        val videos = meta?.videos.orEmpty()
        val watched = Library.watched(item, videos)
        val isWatched = video.id in watched
        val prior = Library.priorEpisodes(videos, video)

        val options = mutableListOf<Int>()
        if (isEpisodeAired(video.released)) {
            options += R.string.action_choose_source
            options += if (isWatched) R.string.action_mark_unwatched else R.string.action_mark_watched
            if (prior.isNotEmpty()) options += R.string.action_mark_previous_watched
        }

        val epNumber = episodeLabel(video)
        val name = episodeName(video)
        val title = name.ifEmpty { epNumber }
        val message = if (name.isNotEmpty()) epNumber else null

        val part = SavedPart(metaId, video.season, video.episode, video.id, name, showPoster = meta?.poster ?: poster)
        options += R.string.add_to_a_watchlist
        options += part.likeLabel(part.id in likedParts)
        choose(title, options.map(::getString), message = message, header = false, wideHeading = true, inlineMessage = true) { selected ->
            when (options[selected]) {
                R.string.action_choose_source -> {
                    val next = videos.getOrNull(videos.indexOf(video) + 1)?.id
                    openSources(video.id, startOver = false, next = next,
                        label = episodeLabel(video), pick = true)
                }
                R.string.action_mark_watched -> markEpisodeWatched(video, true)
                R.string.action_mark_unwatched -> markEpisodeWatched(video, false)
                R.string.action_mark_previous_watched -> markPreviousEpisodesWatched(video, prior)
                else -> savePart(WatchTitle(part.id, type, meta?.name ?: this.name, video.thumbnail ?: meta?.background,
                    video.thumbnail ?: meta?.background, video.released?.take(4), video.runtime, description = video.overview,
                    part = part), options[selected] == R.string.add_to_a_watchlist)
            }
        }
    }

    private fun markEpisodeWatched(video: Video, watched: Boolean) {
        val videos = meta?.videos.orEmpty()
        editLibrary({ entry ->
            if (watched) Library.markEpisode(entry, videos, video)
            else {
                Library.markUnwatched(entry, videos, video.id)
                entry.state.put("video_id", video.id).put("timeOffset", 0L).put("flaggedWatched", 0)
                entry.put("_mtime", Library.now())
            }
        }) { refreshAfterEdit(focusEpisodeId = video.id) }
    }

    private fun markPreviousEpisodesWatched(video: Video, prior: List<Video>) {
        val videos = meta?.videos.orEmpty()
        editLibrary({ entry ->
            val s = entry.state
            Library.markEpisodesWatched(entry, videos, prior.map { it.id })
            s.put("timesWatched", maxOf(1, s.optInt("timesWatched")))
            s.put("video_id", video.id)
            s.put("timeOffset", 0L)
            s.put("flaggedWatched", 0)
            entry.put("_mtime", Library.now())
        }) { refreshAfterEdit(focusEpisodeId = video.id) }
    }

    private fun seasonMenu(season: Int) {
        val videos = meta?.videos.orEmpty()
        val seasonVideos = videos.filter { it.season == season }
        if (seasonVideos.isEmpty()) return
        val watched = Library.watched(item, videos)
        val allWatched = seasonVideos.all { it.id in watched }
        val title = seasonName(season)
        val part = SavedPart(metaId, season, count = seasonVideos.size, showPoster = meta?.poster ?: poster)
        // A-737: count the episodes affected, and keep a stray OK on Cancel.
        val changes = if (allWatched) seasonVideos.size else seasonVideos.count { it.id !in watched }
        val option = plural(if (allWatched) R.plurals.mark_episodes_unwatched else R.plurals.mark_episodes_watched, changes)
        val labels = listOf(option, getString(R.string.add_to_a_watchlist), getString(part.likeLabel(part.id in likedParts)),
            getString(R.string.action_cancel))
        choose(title, labels, focus = labels.lastIndex, header = false, guideMenu = true) { selected ->
            if (selected == labels.lastIndex) return@choose
            if (selected == 0) markSeasonWatched(season, !allWatched)
            else background({ Tmdb.savedSeason(metaId, season) }) { result ->
                if (isFinishing || (selected == 1 && (!guideOpen || selectedSeason != season))) return@background
                val info = result.getOrNull()
                val picture = info?.text("poster_path")?.let { "https://image.tmdb.org/t/p/w342$it" } ?: part.showPoster
                val year = (info?.text("air_date") ?: seasonVideos.first().released)?.take(4)
                savePart(WatchTitle(part.id, type, meta?.name ?: name, picture, picture, year,
                    description = info?.text("overview"), part = part), selected == 1)
            }
        }
    }

    private val seasonCounts = HashMap<Int, Int>() // each season button's episode count, as last shown

    private fun seasonCount(row: TextView, number: TextView, season: Int, count: Int) {
        seasonCounts[season] = count
        val words = plural(R.plurals.guide_episodes, count)
        // "Liked · 24 Episodes" for a liked season; "2 Liked · 24 Episodes" when only some of its episodes are (Liked Seasons).
        val some = likedParts.count { it.startsWith("$metaId:$season:") }
        val liked = if ("$metaId:$season" in likedParts) getString(R.string.lbx_liked) else if (some > 0) plural(R.plurals.liked_count, some) else null
        number.text = if (liked == null) words else android.text.SpannableString("$liked · $words").apply {
            // The count already follows the pill's focus colour. Accent only the unfocused prefix.
            setSpan(object : android.text.style.CharacterStyle() {
                override fun updateDrawState(paint: android.text.TextPaint) {
                    if (!row.isFocused) paint.color = TUNGSTEN
                }
            }, 0, liked.length, 0)
        }
        row.contentDescription = "${row.text}, ${number.text}"
    }

    private fun savePart(title: WatchTitle, watchlist: Boolean) {
        val part = requireNotNull(title.part)
        fun refresh() {
            readParts()
            if (part.episode == null) {
                val row = seasonButtons[part.season] ?: return
                seasonCount(row, (row.parent as FrameLayout).getChildAt(1) as TextView, part.season, part.count)
            } else {
                seasonButtons[part.season]?.let { row ->
                    seasonCount(row, (row.parent as FrameLayout).getChildAt(1) as TextView, part.season,
                        seasonCounts[part.season] ?: meta?.videos.orEmpty().count { it.season == part.season })
                }
                val position = guideAdapter.episodes.indexOfFirst { it.id == part.video }
                val card = guideRows.getChildAt(position - guideRows.firstVisiblePosition) as? EpisodeCard ?: return
                card.savedMark(guideAdapter.getItem(position))
                card.open(position == guideRows.selectedItemPosition)
            }
        }
        if (watchlist) saveToWatchlist(title, ::refresh) else {
            confirmLike(part.likedList, Settings.watchlists(this).toggleLike(title))
            refresh()
        }
    }

    private fun markSeasonWatched(season: Int, watched: Boolean) {
        val videos = meta?.videos.orEmpty()
        editLibrary({ entry -> Library.markSeason(entry, videos, season, watched) }) { refreshAfterEdit(focusSeason = season) }
    }

    /**
     * The whole story and complete cast, with circular portraits above actor and character names.
     * Remote navigates between the story text and cast cards, with OK on any actor revealing their filmography.
     */
    private fun showInfo(focusCast: Boolean = false) {
        val m = meta ?: return
        if (::infoOverlay.isInitialized) root.removeView(infoOverlay)
        infoOpen = true
        hero.visibility = View.INVISIBLE
        infoCastCards.clear()
        storyScrollView = null

        infoOverlay = FrameLayout(this)
        infoOverlay.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xEB0E0C0A.toInt(), 0xD90E0C0A.toInt(), 0x990E0C0A.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))

        val content = column(Gravity.START).apply {
            clipChildren = false
            clipToPadding = false
        }

        content.addView(text(m.name, SERIF_TITLE, bold = true, serif = true).onArt().apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        content.addView(buildMetadataRow(m), wrap().apply { topMargin = dp(8) })

        Plots.best(metaId, m.description)?.let { desc ->
            content.addView(caps(R.string.details_the_story, TEXT_2).onArt().marginTop(24))
            val story = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(20))
                isFocusable = true
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnFocusChangeListener { v, has ->
                    v.background = if (has) rounded(ROW_FOCUSED, 8) else null
                }
                addView(text(desc, BODY, color = HomeStyle.WHITE).onArt()) // D13: every plot pure white
            }
            storyScrollView = story
            content.addView(story, LinearLayout.LayoutParams(dp(HERO_W), dp(110)).apply {
                topMargin = dp(12)
                leftMargin = -dp(8)
            })
        }

        val fullCast = richCast.ifEmpty {
            val directors = m.directors.map { CastMember(it, getString(R.string.cast_director), null, role = "director") }
            val directorNames = directors.map { it.name.lowercase() }.toSet()
            directors + m.castMembers.filter { it.name.lowercase() !in directorNames }
        }
        if (fullCast.isNotEmpty()) {
            content.addView(caps(R.string.details_cast, TEXT_2).onArt().marginTop(24))
            val castRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                clipChildren = false
                clipToPadding = false
            }

            val avatarSize = dp(56)
            // One size for every name in the list, wrapping to three lines whole (owner A-017)
            val nameSize = text("", SMALL, bold = true).sharedNameSize(fullCast.map { it.name }, dp(96), 3)

            fullCast.forEachIndexed { index, actor ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isFocusable = true
                    clipChildren = false
                    clipToPadding = false
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }

                val avatarContainer = FrameLayout(this).apply {
                    clipChildren = false
                    alpha = 0.65f
                }

                val avatarFrame = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x33F3D9B1.toInt())
                    }
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) =
                            outline.setOval(0, 0, view.width, view.height)
                    }
                }
                val initials = text(actor.initials, SMALL, bold = true, color = 0xFFF3D9B1.toInt(), serif = true).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                }
                avatarFrame.addView(initials, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

                if (!actor.photo.isNullOrBlank()) {
                    val photoView = FaceView(this@DetailsActivity).apply { // the head kept, not cut at the forehead
                        visibility = View.GONE
                    }
                    avatarFrame.addView(photoView, FrameLayout.LayoutParams(-1, -1))
                    Images.load(actor.photo, photoView, avatarSize, failed = {
                        photoView.visibility = View.GONE
                        initials.visibility = View.VISIBLE
                    }) {
                        photoView.visibility = View.VISIBLE
                        initials.visibility = View.GONE
                    }
                }
                avatarContainer.addView(avatarFrame, FrameLayout.LayoutParams(avatarSize, avatarSize, Gravity.CENTER))

                card.addView(avatarContainer, wrap())

                val nameView = text(actor.name, SMALL, bold = true, color = TEXT_2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, nameSize)
                    maxLines = 3
                }
                card.addView(nameView, LinearLayout.LayoutParams(dp(96), -2).apply { topMargin = dp(8) })

                val role = if (actor.isDirector) getString(R.string.cast_director) else actor.character
                val charView = if (!role.isNullOrBlank()) {
                    text(role, LABEL_SP, color = TEXT_3).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        textAlignment = View.TEXT_ALIGNMENT_CENTER
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    }
                } else null
                charView?.let { card.addView(it, LinearLayout.LayoutParams(dp(96), -2).apply { topMargin = dp(4) }) }

                card.setOnFocusChangeListener { v, focused ->
                    v.background = if (focused) rounded(ROW_FOCUSED, 10) else null
                    avatarContainer.grow(focused)
                        .translationZ(if (focused) dp(CARD_LIFT).toFloat() else 0f)
                        .alpha(if (focused) 1f else 0.65f)
                        .start()
                    nameView.setTextColor(if (focused) TEXT else TEXT_2)
                    charView?.setTextColor(if (focused) TEXT_2 else TEXT_3)
                }

                card.setOnClickListener {
                    showFilmography(actor, card)
                }

                infoCastCards.add(card)
                castRow.addView(card, LinearLayout.LayoutParams(-2, -2).apply {
                    if (index > 0) marginStart = dp(8)
                })
            }

            val room = dp(8)
            val castScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(32))
                clipToPadding = false
                setPadding(room, room, room, room)
                addView(castRow)
            }
            content.addView(castScroll, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = -room
                rightMargin = -room
                topMargin = dp(12) - room
                bottomMargin = -room
            })
        }

        infoOverlay.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(PAD); rightMargin = dp(PAD); bottomMargin = dp(32)
        })
        root.addView(infoOverlay, FrameLayout.LayoutParams(-1, -1))
        infoOverlay.alpha = 0f
        infoOverlay.translationY = dp(20).toFloat()
        infoOverlay.enter().alpha(1f).translationY(0f).start()

        val story = storyScrollView
        if (focusCast && infoCastCards.isNotEmpty()) {
            infoCastCards.first().requestFocus()
        } else if (story != null) {
            story.post {
                val canScroll = story.canScrollVertically(1) || story.canScrollVertically(-1)
                if (canScroll || infoCastCards.isEmpty()) {
                    story.isFocusable = true
                } else {
                    story.isFocusable = false
                    infoCastCards.first().requestFocus()
                }
            }
            story.requestFocus()
        } else {
            infoCastCards.firstOrNull()?.requestFocus()
        }
    }

    private fun hideInfo() {
        infoOpen = false
        if (::infoOverlay.isInitialized) {
            val closing = infoOverlay
            closing.exit().alpha(0f).translationY(dp(20).toFloat()).withEndAction {
                root.removeView(closing)
                revealHero(HeroControlFocus.INFO)
            }.start()
        } else {
            revealHero(HeroControlFocus.INFO)
        }
    }

    private fun loadSimilar() {
        background({
            val fromAddons = Stremio.addons(key).firstNotNullOfOrNull { addon ->
                runCatching { addon.similar(type, metaId) }.getOrNull()?.takeIf { it.isNotEmpty() }
            }.orEmpty()
            fromAddons.ifEmpty { Tmdb.similar(metaId, type) }
        }) { result ->
            result.getOrNull()?.let { titles ->
                titles.asSequence().filter { it.id != metaId && it.type == type && !Watched.hides(it.id) } // ChadFlix: discovery skips watched films
                    .distinctBy { it.id }.take(12).toList().takeIf { it.isNotEmpty() }
                    ?.let { similarTitles = it; similarButton?.apply { revealSimilar(this) } }
            }
        }
    }

    /** More Like This fades into the place kept for it and takes over the end of the icons from the one before it. */
    private fun revealSimilar(button: TextView) {
        val row = button.parent as? ViewGroup
        row?.getChildAt(row.indexOfChild(button) - 1)?.nextFocusRightId = View.NO_ID
        button.alpha = 0f
        button.visibility = View.VISIBLE
        button.enter(FOCUS_MS).alpha(1f).start()
        rowWords?.enter(FOCUS_MS)?.translationX(0f)?.start()
    }

    /**
     * The faces sit under the word buttons: Up from a face goes back to the button last focused (Play until one has had the remote),
     * and Down from that button back to the face it came from; until then Down finds the face under the button. Again whenever the
     * faces are rebuilt.
     */
    private fun linkCast() {
        if (!::playButton.isInitialized || castChips.isEmpty()) return
        val pills = titlePills(playButton, trailerButton, guideButton)
        val up = rememberedPill(pills, heroFocusView(HeroFocusState(upFrom)))
        castChips.forEach { it.nextFocusUpId = up.id }
        pills.forEach { it.nextFocusDownId = View.NO_ID }
    }

    /** Shared poster-row overlay for "More like this" and cast filmography. */
    private fun buildPosterRowOverlay(heading: String, titles: List<Meta>, onFirstCard: (View?) -> Unit): FrameLayout {
        val overlay = FrameLayout(this).apply { visibility = View.GONE }
        overlay.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xF70E0C0A.toInt(), 0xA60E0C0A.toInt(), 0x000E0C0A))
        }, FrameLayout.LayoutParams(-1, dp(280), Gravity.BOTTOM))
        val content = column(Gravity.START)
        val captionPill = caption("").apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.INVISIBLE
            maxWidth = dp(360)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(caps(heading).onArt())
            addView(captionPill, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) })
        }
        content.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        })
        onFirstCard(addPosterRail(content, titles, captionPill))
        overlay.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(PAD); rightMargin = dp(PAD); bottomMargin = dp(32)
        })
        return overlay
    }

    private fun addPosterRail(content: LinearLayout, titles: List<Meta>, captionPill: TextView): View? {
        val room = dp(8)
        val rail = HorizontalCardRail(
            screen = this,
            cardGapPx = dp(CARD_GAP_RAIL),
            paddingStartPx = room,
            paddingTopPx = room,
            paddingEndPx = room,
            paddingBottomPx = room,
            cullLeft = false,
        )
        var firstCard: View? = null
        titles.forEachIndexed { index, title ->
            val card = MediaCardView(this, title.name, Images.shownPoster(title.id, title.poster), title.background, fadeIn = false).apply {
                CinemaOnly.mark(this, title.type, title.id) // ChadFlix: a filmography's watched films say so
                dim(true, animate = false)
                setOnFocusChanged { has ->
                    dim(!has)
                    if (has) {
                        rail.scrollToCard(index)
                        val yearStr = title.year?.take(4)?.let { HomeStyle.SEP + it } ?: ""
                        captionPill.text = "${title.name}$yearStr"
                        captionPill.visibility = View.VISIBLE
                    }
                }
                setOnClickListener {
                    startActivity(Intent(this@DetailsActivity, DetailsActivity::class.java)
                        .putExtra("type", title.type).putExtra("id", title.id).putExtra("name", title.name)
                        .putExtra("poster", title.poster).putExtra("background", title.background))
                }
                load()
            }
            if (firstCard == null) firstCard = card
            rail.appendCard(card)
        }
        content.addView(rail.scroller, LinearLayout.LayoutParams(-1, dp(POSTER_H) + 2 * room).apply {
            leftMargin = -room
            rightMargin = -room
            topMargin = -room
            bottomMargin = -room
        })
        return firstCard
    }

    private fun showSimilar() {
        if (similarTitles.isEmpty() || similarOpen) return
        if (!::similarOverlay.isInitialized) {
            similarOverlay = buildPosterRowOverlay(getString(R.string.details_more_like_this), similarTitles) { similarFirst = it }
            root.addView(similarOverlay, FrameLayout.LayoutParams(-1, -1))
        }
        similarOpen = true
        hero.visibility = View.INVISIBLE
        similarOverlay.visibility = View.VISIBLE
        similarOverlay.alpha = 0f
        similarOverlay.translationY = dp(20).toFloat()
        similarOverlay.enter().alpha(1f).translationY(0f).start()
        similarFirst?.requestFocus()
    }

    private fun hideSimilar() {
        similarOpen = false
        similarOverlay.exit().alpha(0f).translationY(dp(20).toFloat()).withEndAction {
            similarOverlay.visibility = View.GONE
            revealHero(HeroControlFocus.SIMILAR)
        }.start()
    }

    /** TMDb's cast has answered (or [CAST_WAIT_MS] has passed): the cast strip shows from then on. */
    private var castSettled = false
    private val settleCast = Runnable { if (!castSettled) { castSettled = true; showSettledCast() } }

    private fun showSettledCast() {
        (castStripSlot?.getChildAt(0))?.takeIf { it.alpha < 1f }?.let { if (revealed) it.enter(FOCUS_MS).alpha(1f).start() else it.alpha = 1f }
    }

    private fun loadRichCast() {
        if (!castSettled) { main.removeCallbacks(settleCast); main.postDelayed(settleCast, CAST_WAIT_MS) }
        background({
            Tmdb.cast(metaId, type)
        }) { result ->
            val enhanced = result.getOrNull().orEmpty()
            val firstAnswer = !castSettled
            castSettled = true
            main.removeCallbacks(settleCast)
            if (enhanced.isEmpty() || enhanced == richCast) showSettledCast()
            if (enhanced.isNotEmpty() && enhanced != richCast) {
                richCast = enhanced
                val focused = currentFocus
                val focusedCastIndex = if (!anyOverlayOpen()) {
                    focused?.let { v -> castChips.indexOfFirst { it === v || isInside(v, it) } } ?: -1
                } else -1
                val slot = castStripSlot
                if (slot != null) {
                    slot.removeAllViews()
                    buildCastChips(richCast)?.let { strip ->
                        slot.addView(strip)
                        // Its first showing eases in; a later swap of a strip already seen happens in place.
                        if (firstAnswer && revealed) { strip.alpha = 0f; strip.enter(FOCUS_MS).alpha(1f).start() }
                    }
                } else if (meta != null) {
                    if (anyOverlayOpen()) heroNeedsRefresh = true else showHero(meta)
                }
                if (focusedCastIndex >= 0 && !anyOverlayOpen()) {
                    val resolved = resolveHeroFocusTarget(
                        saved = HeroFocusState(HeroControlFocus.CAST, focusedCastIndex),
                        hasTrailer = trailerButton != null,
                        hasStartOver = startOverButton != null,
                        castCount = castChips.size,
                    )
                    restoreHeroFocus(heroFocusView(resolved))
                }
                if (shouldRefreshInfoOnCastLoad(infoOpen, filmographyOpen)) {
                    showInfo(focusCast = currentFocus?.let { v -> infoCastCards.any { it === v || isInside(v, it) } } == true)
                }
            }
        }
    }

    private fun buildCastChips(allMembers: List<CastMember>): View? {
        castChips.clear()
        // ChadFlix: portraits with names under them, as many as fit the plot's width; "+N" takes the last place.
        val total = (richCast.ifEmpty { allMembers }).size
        val places = (PLOT_W + CAST_GAP) / (CAST_TILE + CAST_GAP)
        val members = heroCastPreview(allMembers, maxCount = if (total > places) places - 1 else places)
        if (members.isEmpty()) return null
        // One size for the strip: the largest up to 11 sp at which every name is whole in three lines (owner A-017)
        val nameSize = text("", LABEL_SP).sharedNameSize(members.map(::castChipLabel), dp(CAST_TILE), 3)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
        }
        fun ring(on: Boolean) = if (on) GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), TEXT) } else null
        fun tile(face: View, label: String?, open: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            val box = FrameLayout(context).apply { setPadding(dp(3), dp(3), dp(3), dp(3)); addView(face, FrameLayout.LayoutParams(-1, -1)) }
            addView(box, LinearLayout.LayoutParams(dp(CAST_FACE + 6), dp(CAST_FACE + 6)))
            val nameView = label?.let {
                text(it, LABEL_SP, color = TEXT_2).onArt().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, nameSize)
                    setLines(3) // every strip is as tall: the full cast taking the first one's place moves nothing
                    includeFontPadding = false
                }.also { v -> addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }
            }
            id = View.generateViewId()
            setOnFocusChangeListener { _, has ->
                box.background = ring(has)
                nameView?.setTextColor(if (has) TEXT else TEXT_2)
                // Up from here goes to this button: Down from it comes back here, not to the face under the button.
                if (has) heroFocusView(HeroFocusState(upFrom))?.nextFocusDownId = id
            }
            setOnClickListener { open() }
            castChips.add(this)
            container.addView(this, LinearLayout.LayoutParams(dp(CAST_TILE), -2).apply { if (container.childCount > 0) marginStart = dp(CAST_GAP) })
        }
        fun round(v: FrameLayout) = v.apply {
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setOval(0, 0, view.width, view.height)
            }
        }

        members.forEach { actor ->
            val face = round(FrameLayout(this).apply { background = rounded(0x33F3D9B1.toInt(), CAST_FACE / 2) })
            val initialsText = text(actor.initials, SMALL, bold = true, color = TUNGSTEN).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
            }
            face.addView(initialsText, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            if (!actor.photo.isNullOrBlank()) {
                val photoView = FaceView(this@DetailsActivity).apply { visibility = View.GONE } // the head kept, not cut at the forehead
                face.addView(photoView, FrameLayout.LayoutParams(-1, -1))
                initialsText.visibility = View.INVISIBLE // a plain circle while the photo loads: initials then a face flickered
                Images.load(actor.photo, photoView, dp(CAST_FACE), failed = {
                    photoView.visibility = View.GONE
                    initialsText.visibility = View.VISIBLE
                }) {
                    photoView.visibility = View.VISIBLE
                    initialsText.visibility = View.GONE
                    if (revealed && photoView.isAttachedToWindow) { photoView.alpha = 0f; photoView.enter(FOCUS_MS).alpha(1f).start() }
                }
            }
            lateinit var me: View
            me = tile(face, castChipLabel(actor)) { showFilmography(actor, me) }
        }
        val remainingCount = total - members.size
        if (remainingCount > 0) {
            val more = round(FrameLayout(this).apply { background = glassOver(this, CAST_FACE / 2, shade = FROST_DENSE) })
            more.addView(text("+$remainingCount", SMALL, bold = true, color = TEXT_2).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
            }, FrameLayout.LayoutParams(-1, -1))
            tile(more, null) { showInfo(focusCast = true) }.contentDescription = getString(R.string.cast_more, remainingCount)
        }
        linkCast()

        val room = dp(4)
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            clipChildren = false
            setPadding(room, room, room, room)
            addView(container)
            layoutParams = FrameLayout.LayoutParams(-1, -2).apply {
                leftMargin = -room
                rightMargin = -room
                topMargin = -room
                bottomMargin = -room
            }
        }
    }

    private fun showFilmography(actor: CastMember, originView: View) {
        if (resolvingStreams != null) return
        lastFocusedActor = originView
        var canceled = false
        resolvingStreams = object : Cancellable { override fun cancel() { canceled = true } }
        loadingStatus.text = getString(R.string.filmography_loading)
        loadingView.visibility = View.VISIBLE
        loadingView.bringToFront()
        background({
            val credits = Tmdb.personCredits(actor.tmdbId, actor.name, actor.isDirector)
            if (credits.isEmpty()) return@background emptyList()

            val searches = Stremio.addons(key).map { addon -> runCatching { addon.search(actor.name) } }
            // Every add-on failed: the viewer hears why, not an empty list.
            searches.takeIf { it.isNotEmpty() && it.all { r -> r.isFailure } }?.let { throw it.first().exceptionOrNull()!! }
            filmography(searches.flatMap { it.getOrNull().orEmpty() }, metaId, credits)
        }) { result ->
            if (canceled) return@background
            cancelStreamResolution()
            result.exceptionOrNull()?.let { error ->
                val reason = failureOf(error)
                FailureLog.record(FailureLog.Operation.SEARCH, reason)
                choose(actor.name, listOf(getString(R.string.action_ok)),
                    failureMessage(R.string.filmography_failed, reason)) {
                    val fallback = if (infoOpen) infoOverlay else if (::playButton.isInitialized) playButton else null
                    (originView.takeIf { it.isAttachedToWindow } ?: fallback)?.requestFocus()
                }
                return@background
            }
            val titles = result.getOrNull().orEmpty()
            if (titles.isEmpty()) {
                choose(actor.name, listOf(getString(R.string.action_ok)),
                    getString(R.string.filmography_empty)) {
                    val fallback = if (infoOpen) infoOverlay else if (::playButton.isInitialized) playButton else null
                    (originView.takeIf { it.isAttachedToWindow } ?: fallback)?.requestFocus()
                }
                return@background
            }
            val heading = if (actor.isDirector) getString(R.string.directed_by, actor.name) else actor.name
            buildFilmographyOverlay(heading, titles)
            openFilmography()
        }
    }

    private fun buildFilmographyOverlay(heading: String, titles: List<Meta>) {
        if (::filmographyOverlay.isInitialized) root.removeView(filmographyOverlay)
        filmographyOverlay = buildPosterRowOverlay(heading, titles) { filmographyFirst = it }
        root.addView(filmographyOverlay, FrameLayout.LayoutParams(-1, -1))
    }

    private fun openFilmography() {
        if (!::filmographyOverlay.isInitialized || filmographyOpen) return
        filmographyOpen = true
        if (infoOpen) {
            infoOverlay.visibility = View.INVISIBLE
        } else {
            hero.visibility = View.INVISIBLE
        }
        filmographyOverlay.visibility = View.VISIBLE
        filmographyOverlay.alpha = 0f
        filmographyOverlay.translationY = dp(20).toFloat()
        filmographyOverlay.enter().alpha(1f).translationY(0f).start()
        filmographyFirst?.requestFocus()
    }

    private fun focusFilmographyReturnTarget(actorAttached: Boolean) {
        val target = when (resolveFilmographyReturnTarget(actorAttached, infoOpen)) {
            FilmographyReturnTarget.LAST_FOCUSED_ACTOR -> lastFocusedActor
            FilmographyReturnTarget.INFO_OVERLAY -> infoOverlay
            FilmographyReturnTarget.PLAY_BUTTON -> if (::playButton.isInitialized) playButton else null
        }
        target?.requestFocus()
    }

    private fun hideFilmography() {
        if (!filmographyOpen) return
        filmographyOpen = false
        filmographyOverlay.exit().alpha(0f).translationY(dp(20).toFloat()).withEndAction {
            filmographyOverlay.visibility = View.GONE
            if (infoOpen) {
                infoOverlay.visibility = View.VISIBLE
                focusFilmographyReturnTarget(lastFocusedActor?.isAttachedToWindow == true)
            } else if (shouldShowHero(overlays())) {
                hero.visibility = View.VISIBLE
                val actorAttached = lastFocusedActor?.isAttachedToWindow == true
                val castIndex = if (actorAttached) castChips.indexOf(lastFocusedActor) else -1
                val heroFocus = resolveFilmographyHeroFocus(actorAttached, castIndex)
                if (!refreshHeroIfNeeded(heroFocus.control, heroFocus.castIndex)) {
                    focusFilmographyReturnTarget(actorAttached)
                }
            }
        }.start()
    }

    // ---------- shared ----------

    private var resolvingStreams: Cancellable? = null
    private lateinit var loadingView: FrameLayout
    private lateinit var loadingStatus: TextView

    private fun cancelStreamResolution() {
        resolvingStreams?.cancel()
        resolvingStreams = null
        if (::loadingView.isInitialized) loadingView.visibility = View.GONE
    }

    private fun playTrailer(m: Meta) {
        if (resolvingStreams != null) return
        val quality = Settings.trailerQuality(this)
        if (m.trailerStreams.isNotEmpty() || imdbTrailers.isNotEmpty() || youtubeQuality(quality)) {
            startTrailerPlayer(m, quality)
            return
        }
        if (!m.id.startsWith("tt")) {
            openExternalTrailer(m.trailerYtId)
            return
        }
        var canceled = false
        resolvingStreams = object : Cancellable { override fun cancel() { canceled = true } }
        loadingStatus.text = getString(R.string.loading_trailer)
        loadingView.visibility = View.VISIBLE
        loadingView.bringToFront()
        background({ imdbTrailerStreams(m.id) }) { result ->
            if (canceled) return@background
            cancelStreamResolution()
            val streams = result.getOrDefault(emptyList())
            if (streams.isNotEmpty()) {
                imdbTrailers = streams
                startTrailerPlayer(m, quality)
            } else {
                openExternalTrailer(m.trailerYtId)
            }
        }
    }

    private fun startTrailerPlayer(m: Meta, quality: Int) {
        val streams = m.trailerStreams + titleTrailerStreams(imdbTrailers, quality)
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("type", type)
            .putExtra("id", metaId)
            .putExtra("videoId", "$metaId:trailer")
            .putExtra("name", m.name.ifBlank { name })
            .putExtra("poster", m.poster ?: poster)
            .putExtra("background", m.background)
            .putExtra("logo", m.logo)
            .putExtra("isTrailer", true)
            .putExtra("trailerQuality", quality)
            .putExtra("lookupImdb", youtubeQuality(quality) && imdbTrailers.isEmpty() && m.id.startsWith("tt"))
            .putExtra("autoTrailerFrom", if (quality == 0) m.trailerStreams.size else Int.MAX_VALUE)
            .putExtra("trailerYtId", m.trailerYtId)
            .putExtra("sources", org.json.JSONArray(streams.map { it.toJson() }).toString()))
    }

    private fun openExternalTrailer(ytId: String?) {
        val id = ytId?.takeIf { it.isNotBlank() } ?: return
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:$id")))
        }.isSuccess
        if (!opened && runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$id")))
        }.isFailure) choose(getString(R.string.action_trailer), listOf(getString(R.string.action_ok)), getString(R.string.trailer_no_app)) {}
    }

    /** What the room's lobby says about this title: the room is made for it, and the file list searches its sources. */
    private fun togetherMovie(): RoomMovie {
        val m = meta
        val facts = listOfNotNull(m?.year?.take(4), m?.genres?.firstOrNull(), m?.runtime?.takeIf { it.isNotBlank() }?.let(::runtime))
        Tmdb.saveBackdropLater(metaId, type) // the room's picture on every TV, kept by the time the lobby opens ([RoomAdapter.roomArt])
        return RoomMovie(metaId, m?.name ?: name, certificate, facts, m?.logo, Tmdb.savedBackdrop(metaId) ?: m?.background)
    }

    private fun openSources(videoId: String, startOver: Boolean, next: String? = null, label: String? = null, pick: Boolean = false,
                            together: Boolean = false, shownEpisode: Boolean = false) {
        if (resolvingStreams != null) return
        if (notifyFilm != null) NotifyChecks.cancel() // it leaves Notify Me once the player shows its first picture
        val m = meta
        val nextId = next ?: m?.videos?.let { vs -> vs.getOrNull(vs.indexOfFirst { it.id == videoId } + 1)?.id }
        val video = m?.videos?.firstOrNull { it.id == videoId }
        val short = label ?: video?.let(::episodeLabel)
        val resumeAt = if (startOver) 0L else item?.let { Library.resumeAt(it, videoId) } ?: 0L
        val savedMs = item?.optJSONObject("state")?.takeIf { it.text("video_id") == videoId }?.optLong("duration") ?: 0L
        val minutes = video?.let { episodeMinutes(it.runtime, savedMs) } ?: 0L
        val intent = Intent(this, StreamsActivity::class.java)
            .putExtra("type", type).putExtra("id", metaId).putExtra("name", m?.name ?: name).putExtra("poster", m?.poster ?: poster)
            .putExtra("videoId", videoId).putExtra("nextVideoId", nextId).putExtra("startOver", startOver).putExtra("pick", pick).putExtra("together", together)
            .putExtra("background", Tmdb.savedBackdrop(metaId) ?: m?.background) // the kept title-free one first (review-rc6)
            .putExtra("label", listOfNotNull(m?.name ?: name, short).joinToString("  ·  "))
            // For the sources page: the title's logo, the episode's still and "S1 E3 · OutKast".
            .putExtra("logo", m?.logo).putExtra("still", video?.thumbnail).putExtra("runtime", if (minutes > 0) runtime(minutes) else showLengthFor(video?.season ?: episodeNumbers(videoId)?.first, m?.runtime))
            .putExtra("blurStill", !shownEpisode && stillSpoils(Settings.blurThumbnails(this), item, m?.videos.orEmpty(), videoId))
            .putExtra("episode", video?.let { v -> listOfNotNull(episodeLabel(v), episodeName(v).takeIf { it.isNotEmpty() }).joinToString("  ·  ") })
            .apply { if (shouldIncludeResumeAtExtra(resumeAt, startOver)) putExtra("resumeAt", resumeAt) }

        if (pick || Settings.alwaysList(this)) {
            startActivity(intent)
            return
        }

        startActivity(Intent(this, PlayerActivity::class.java).putExtras(intent))
    }

    private fun theaterStatus(id: String) = when {
        upcoming -> getString(R.string.notify_upcoming)
        awaiting -> CinemaOnly.slate(id)?.opens?.takeIf { it <= localEpochDay() && CinemaOnly.hides(id) }?.let { getString(R.string.in_cinemas) }
        notifyFilm?.verified == true -> null
        else -> CinemaOnly.line(this, id)
    }

    private fun showEnds() {
        val status = meta?.takeIf { type == "movie" }?.let { theaterStatus(it.id) }
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val time = if (!awaiting && endsLeftMs > 0) HomeStyle.clockTime(this, System.currentTimeMillis() + endsLeftMs) else null
        // Isolate the clock token and the release phrase from adjacent RTL text.
        val clock = time?.let { getString(R.string.details_ends_at, if (rtl) "\u2066$it\u2069" else it) }
        val dated = if (awaiting) {
            val today = localEpochDay()
            val day = CinemaOnly.slate(metaId)?.next ?: notifyFilm?.day?.takeIf { it > today }
            // No home date yet: the day it opens in theaters, while that's to come; TBD only with neither (owner 2026-12-17).
            if (day == null) opensLine(metaId, today) else getString(R.string.notify_digital, digitalDate(day, today))
        } else null
        val release = if (awaiting) (dated ?: getString(R.string.notify_release_tbd)).let {
            if (rtl && status != null) "\u2067$it\u2069" else it
        } else null
        val first = if (awaiting) status else clock
        val second = if (awaiting) release else status
        val separator = if (first != null && second != null) HomeStyle.SEP else ""
        val line = first.orEmpty() + separator + second.orEmpty()
        endsAt.visibility = if (line.isEmpty()) View.INVISIBLE else View.VISIBLE
        if (TextUtils.equals(endsAt.text, line)) return
        endsAt.setTextColor(TUNGSTEN and 0xCCFFFFFF.toInt())
        endsAt.typeface = if (separator.isEmpty() && (status != null || dated != null)) semiBoldFace else mediumFace
        endsAt.fontFeatureSettings = if (time != null) "tnum" else null
        if (status != null) endsAt.onArt() else endsAt.setShadowLayer(0f, 0f, 0f, 0)
        endsAt.text = SpannableStringBuilder(line).apply {
            fun accent(start: Int, end: Int) {
                setSpan(ForegroundColorSpan(TUNGSTEN), start, end, 0)
                if (separator.isNotEmpty()) {
                    val face = semiBoldFace
                    val weight = if (android.os.Build.VERSION.SDK_INT >= 28) TypefaceSpan(face)
                    else object : MetricAffectingSpan() {
                        // Older TypefaceSpan constructors cannot take the app's Inter face.
                        override fun updateMeasureState(paint: TextPaint) { paint.typeface = face }
                        override fun updateDrawState(paint: TextPaint) { paint.typeface = face }
                    }
                    setSpan(weight, start, end, 0)
                }
            }
            if (time != null) HomeStyle.styleEndsTime(this, time, semiBoldFace)
            if (separator.isNotEmpty()) setSpan(ForegroundColorSpan(TEXT_3), first!!.length, first.length + separator.length, 0)
            if (status != null) {
                val start = if (awaiting) 0 else line.length - status.length
                accent(start, start + status.length)
            }
            if (dated != null) accent(line.length - release!!.length, line.length)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::root.isInitialized) return
        endsTick.run()
    }

    override fun onPause() {
        setGuideHover(null)
        // Back to Search or a grid without visiting Home first.
        if (type == "series") meta?.videos?.let { videos -> item?.let { Watched.series(key, listOf(it), videos) } }
        if (::root.isInitialized) endsTick.stop()
        cancelStreamResolution()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateGuideHover() else setGuideHover(null)
    }

    // Back from the player: progress, the resume point and My List may have changed.
    override fun onRestart() {
        super.onRestart()
        if (type == "movie") notifyChanged() // the player takes a started film out of Notify Me: its note goes too
        background({ runCatching { Stremio.library(key, listOf(metaId)).firstOrNull() }.getOrNull()
            ?: Stremio.savedLibrary(key)?.firstOrNull { it.optString("_id") == metaId } }) { result ->
            item = result.getOrNull() ?: item
            if (shouldCloseInfoOnRestart(infoOpen, filmographyOpen)) {
                root.removeView(infoOverlay)
                infoOpen = false
                storyScrollView = null
            }
            hero.visibility = if (shouldShowHero(overlays())) View.VISIBLE else View.INVISIBLE
            if (anyOverlayOpen()) {
                heroNeedsRefresh = true
            } else {
                showHero(meta)
            }
            meta?.videos?.takeIf { episodic && it.isNotEmpty() }?.let(::buildGuide)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (notifyKeys(event)) return true
        // Until the column shows (its dates, logo and certificate, or the deadline), Play is only provisional: OK on it does nothing.
        if (!revealed && cardConfirm(event.keyCode) && heroColumn?.findFocus() != null)
            return true
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && resolvingStreams != null) {
                cancelStreamResolution()
                return true
            }
            if (guideOpen) {
                val focused = currentFocus
                if (focused in seasonButtons.values && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    guideRows.requestFocus()
                    return true
                }
                if (focused === guideRows && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seasonButtons[selectedSeason]?.requestFocus()
                    return true
                }
                if (focused === guideRows) when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (event.repeatCount == 0 && guideHover?.showPeek() == true) return true
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> guideHover?.hidePeek()
                }
            } else if (filmographyOpen && event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                hideFilmography()
                return true
            } else if (similarOpen && event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                hideSimilar()
                return true
            } else if (infoOpen && !filmographyOpen) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (currentFocus === storyScrollView && infoCastCards.isNotEmpty()) {
                        infoCastCards.first().requestFocus()
                        return true
                    }
                } else if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    if (currentFocus?.let { v -> infoCastCards.any { it === v || isInside(v, it) } } == true &&
                        storyScrollView?.isFocusable == true) {
                        storyScrollView?.requestFocus()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onBackPressed() {
        when {
            filmographyOpen -> hideFilmography()
            infoOpen -> hideInfo()
            guideOpen -> if (savedSeason >= 0) {
                setGuideHover(null)
                finish()
            } else hideGuide()
            similarOpen -> hideSimilar()
            else -> super.onBackPressed()
        }
    }

    private companion object {
        const val EPISODE_WIDTH = 216
        const val GUIDE_ART = 0.24f // the film's brightness behind the episode guide
        const val PLOT_W = 380
        const val CAST_WAIT_MS = 1500L // the longest the cast strip waits, unseen, for TMDb's cast with photos
        const val REVEAL_WAIT_MS = 400L // the longest the first column waits for its logo before fading in
        // Six 56 dp tiles and five 8 dp gaps fit the 380 dp plot.
        const val CAST_FACE = 40
        const val CAST_TILE = 56
        const val CAST_GAP = 8
        /** The ink offsets the meta, ratings and plot margins need: fixed for a text size, so measured once per process
         *  (a page builds its column several times as answers arrive; measuring each one stalled opening). */
        var inkKey = ""
        var inkMeta: IntArray? = null // height below the facts' baseline, plus space above and below logos if measured
        var inkPlotCap = 0 // the plot's first cap top inside its view
    }
}
