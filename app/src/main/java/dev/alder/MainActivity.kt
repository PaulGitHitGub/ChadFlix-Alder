package dev.alder

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.widget.Toast
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.TextClock
import org.json.JSONObject

internal fun synopsisAtSentence(text: String, limit: Int): String {
    if (limit >= text.length) return text
    // A sentence ends at . ! or ? before a space, but not after "Sgt.", "Dr.", "U.S." and the like.
    val end = (limit - 1 downTo 0).firstOrNull { i ->
        text[i] in ".!?" && text.getOrNull(i + 1) == ' ' && !(text[i] == '.' && text.substring(text.lastIndexOf(' ', i) + 1, i)
            .let { word -> '.' in word || word.length <= 3 && word.firstOrNull()?.isUpperCase() == true })
    }
    if (end != null) return text.substring(0, end + 1)
    val clipped = text.take(limit).trimEnd()
    val whole = if (text.getOrNull(limit - 1)?.isLetterOrDigit() == true && text.getOrNull(limit)?.isLetterOrDigit() == true)
        clipped.substringBeforeLast(' ', clipped) else clipped
    return whole.trimEnd(' ', ',', ';', ':', '-', '.', '!', '?') + "…"
}

/** [s] up to [max] letters, cut at a whole word with "…". */
private fun cap(s: String, max: Int): String {
    val clean = s.trim()
    if (clean.length <= max) return clean
    val cut = clean.take(max).substringBeforeLast(' ', "").trimEnd(' ', ',', ';', ':', '-', '&')
    return (if (cut.isNotEmpty()) cut else clean.take(max).trimEnd()) + "…"
}

/**
 * "Because you watched Crayon Shin-chan: Pursuit" → "More like Crayon Shin-chan". The title is whole: the row heading
 * ends it with "…" only when it is wider than the hero.
 */
internal fun homeRowName(name: String): String {
    val prefix = "Because you watched "
    if (!name.startsWith(prefix, ignoreCase = true)) return cap(name, 36)
    val title = name.substring(prefix.length).substringBefore(":").substringBefore(" (").substringBefore(" - ")
    return "More like ${title.trim()}"
}

internal fun genreLabel(name: String) = when {
    name.trim().equals("Science Fiction", true) || name.trim().equals("Sci-Fi", true) -> "Sci-Fi"
    else -> name.trim()
}

internal fun genreOption(options: List<String>, label: String) =
    options.firstOrNull { genreLabel(it).equals(label, true) }

internal fun catalogGenres(names: List<String>): List<String> {
    val preferred = listOf("Drama", "Comedy", "Crime", "Sci-Fi", "Anime", "Documentary")
    return names.filterNot { it.equals("All", true) }.distinctBy { it.lowercase() }
        .sortedWith(compareBy<String> { name ->
            preferred.indexOfFirst { it.equals(name, true) }.let { if (it < 0) preferred.size else it }
        }.thenBy { it })
}

internal fun settledGenres(names: List<String>, results: Map<String, Boolean>): List<String>? =
    if (names.any { it !in results }) null else names.filter { results[it] == true }

/**
 * A row's short name: personal picks are "For you", charts "Popular", and a long themed name ("Short & Sweet
 * Adventure") keeps only the [genres] it names, so it can merge with that genre's row.
 */
internal fun shortRowName(name: String, genres: Collection<String> = emptyList()): String {
    val n = name.replace("Science Fiction", "Sci-Fi", ignoreCase = true).trim()
    return when {
        n.contains(" in India", true) && n.contains("recommend", true) -> n // a region's picks, not the viewer's
        n.contains("pick", true) || n.contains("recommend", true) -> "For you"
        n.contains("popular", true) || n.contains("trending", true) -> "Popular"
        n.length <= 18 -> n
        else -> genres.map(::genreLabel).distinct().filter { n.contains(it, true) }.take(2).joinToString(" & ").ifEmpty { cap(n, 28) }
    }
}

internal fun isAddonMessage(name: String) = name.contains("Authentication Required", ignoreCase = true)

internal data class CardVisibilityWindow(
    val loadStart: Int,
    val loadEnd: Int,
    val farLeftEnd: Int,
    val farRightStart: Int,
    val visibleFirst: Int = loadStart,
    val visibleLast: Int = loadEnd,
)

/**
 * The order to ask for a row's pictures: the cards just off the screen first, then the visible ones from the right.
 * Images' pool runs the newest request first, so the first card on the screen loads first.
 */
internal fun cardLoadOrder(w: CardVisibilityWindow): List<Int> =
    (w.loadStart until w.loadEnd).filter { it < w.visibleFirst || it >= w.visibleLast } +
        (w.visibleLast - 1 downTo w.visibleFirst)

internal fun cardLoadWindow(scrollX: Int, viewWidth: Int, step: Int, total: Int): CardVisibilityWindow {
    if (step <= 0 || total <= 0) return CardVisibilityWindow(0, 0, 0, total)
    val visibleFirst = (scrollX / step).coerceAtLeast(0)
    val visibleLast = ((scrollX + viewWidth + step - 1) / step).coerceAtMost(total)
    val loadStart = (visibleFirst - 4).coerceAtLeast(0)
    val loadEnd = (visibleLast + 6).coerceAtMost(total)
    val farLeftEnd = (visibleFirst - 12).coerceAtLeast(0)
    val farRightStart = (visibleLast + 12).coerceAtMost(total)
    return CardVisibilityWindow(loadStart, loadEnd, farLeftEnd, farRightStart, visibleFirst.coerceAtMost(visibleLast), visibleLast)
}

// Cards a row starts with: past the screen's width (1,280 dp at most on a TV), so the first press already slides the
// row. 9 posters (1,000 dp with the margins) barely passed 960 dp, so the remote walked across a still row and the row
// jumped when the next page came. Wide cards pass it at 9 already.
internal const val ROW_START_CARDS = 14
internal const val CALENDAR_PAGE = "Calendar" // the Calendar tab's page name in intents
internal const val WIDE_ROW_START_CARDS = 9

internal fun initialRowCards(wide: Boolean): Int = if (wide) WIDE_ROW_START_CARDS else ROW_START_CARDS

internal fun shouldSkipRepeat(held: Boolean, wide: Boolean, repeatCount: Int): Boolean =
    wide && held && repeatCount % 2 != 0

internal fun rowGlideDuration(held: Boolean, wide: Boolean, repeatDelay: Long): Long =
    if (held) repeatDelay * (if (wide) 2 else 1) else 200L

/** ChadFlix: a hold's glide lands this long after the next repeat is due, so a repeat a frame late still finds it running. */
internal const val HELD_GLIDE_SLACK_MS = 16L

internal fun artDelay(held: Boolean, cached: Boolean, ready: Boolean): Long =
    if (ready) 0L else if (held) 280L else if (cached) 0L else 120L

internal fun libraryPosterWidth(width: Int, height: Int, gap: Int, topRoom: Int, peek: Int): Int =
    minOf((width - gap * 5) / 6, (height - topRoom * 2 - gap * 2 - peek) / 3).coerceAtLeast(1)

internal fun gridScrollTarget(scrollY: Int, viewportHeight: Int, rowTop: Int, rowHeight: Int): Int = when {
    rowTop < scrollY -> rowTop
    rowTop + rowHeight > scrollY + viewportHeight -> rowTop
    else -> scrollY
}.coerceAtLeast(0)

/** A focused rail can share the viewport with a short stack of notices above it. */
internal fun pinnedNoticeHeight(rowTop: Int, maxHeight: Int) = if (rowTop in 1..maxHeight) rowTop else 0

internal fun nextCatalogSection(total: Int, loaded: Int) = minOf(total, loaded + 4)

internal fun continuingAfterMark(ids: Set<String>, updated: JSONObject) =
    if (Library.continueWatching(listOf(updated)).isEmpty()) ids - updated.optString("_id") else ids

/** Services has no Continue row. Without episode details, keep the last verdict (visible on a cold start). */
internal fun servicesContinuing(items: List<JSONObject>, known: Map<String, Meta>, previous: Set<String>) =
    Library.continueWatching(items) { item, videoId ->
        val id = item.optString("_id")
        val episode = known[id]?.videos?.firstOrNull { it.id == videoId }
        if (episode == null) id !in previous else !isEpisodeAired(episode.released)
    }

/**
 * The card Up or Down lands on in the next row: in My List's grid, the same column; in a row of titles, the card that
 * row had last (the first, if new). Each catalog is its own list, so the place in one says nothing about another.
 */
internal fun landingCard(from: Int, nextSelected: Int, nextSize: Int, grid: Boolean) =
    if (grid) minOf(from, nextSize - 1) else nextSelected

/** Keep the same filter when a service list appears or disappears; otherwise use the active media type. */
internal fun discoverChipIndex(keys: List<String>, remembered: String?, type: String): Int? =
    keys.indexOf(remembered).takeIf { it >= 0 } ?: keys.indexOf(type).takeIf { it >= 0 } ?: keys.indices.firstOrNull()

/** A horizontal strip only mirrors D-pad edges when the manifest enables RTL layout support. */
internal fun isStripRtl(supportsRtl: Boolean, configLayoutDirection: Int): Boolean =
    supportsRtl && configLayoutDirection == View.LAYOUT_DIRECTION_RTL

internal fun homeSectionTitle(title: String, isMovie: Boolean): String {
    if (title.contains("movie", true) || title.contains("film", true) ||
        title.contains("show", true) || title.contains("series", true)) return title
    val kind = if (isMovie) "Movies" else "Shows"
    val singular = if (isMovie) "Movie" else "Show"
    return when {
        title.equals("For you", true) -> if (isMovie) "Movies for you" else "Shows for you"
        title.equals("Top Picks for You", true) -> "Top $singular Picks"
        title.equals("Recommended for You", true) -> "Recommended $kind"
        title.contains(" in ", true) -> title.replace(" in ", " $kind in ", ignoreCase = true)
        title.contains(" on ", true) -> title.replace(" on ", " $kind on ", ignoreCase = true)
        title.endsWith(" Now", true) -> title.removeSuffix(" Now") + " $kind"
        else -> "$title $kind"
    }
}

internal fun catalogAnswerKey(page: String, title: String, genre: String?, sources: List<String>) =
    (listOf(page, title, genre.orEmpty()) + sources).joinToString("\u0000")

private val liveTypes = setOf("tv", "live", "sport", "sports", "event", "events")

/**
 * Catalog and title types that are live: TV channels, sport and events. Other types (anime, YouTube's video channels,
 * podcasts) get a page each ([extraPageTypes]).
 */
internal fun isLiveType(type: String) = type.lowercase() in liveTypes

/**
 * A channel logo's colour, for the wash behind it when the channel has no art: the average of its colourful opaque
 * pixels, dimmed so white words still read over it. Null for a logo with no colour to speak of (white, black, grey).
 */
internal fun logoTint(pixels: IntArray): Int? {
    val opaque = pixels.filter { it ushr 24 >= 128 }
    val colourful = opaque.filter { p ->
        val r = p ushr 16 and 255; val g = p ushr 8 and 255; val b = p and 255
        val max = maxOf(r, g, b); val min = minOf(r, g, b)
        max >= 40 && (max - min) >= 0.35f * max
    }
    if (colourful.isEmpty() || colourful.size * 20 < opaque.size) return null
    val r = colourful.sumOf { it ushr 16 and 255 } / colourful.size
    val g = colourful.sumOf { it ushr 8 and 255 } / colourful.size
    val b = colourful.sumOf { it and 255 } / colourful.size
    val scale = 120f / maxOf(r, g, b, 1)
    return (0xFF shl 24) or ((r * scale).toInt().coerceAtMost(255) shl 16) or
        ((g * scale).toInt().coerceAtMost(255) shl 8) or (b * scale).toInt().coerceAtMost(255)
}

internal fun Context.homeDetailsIntent(type: String, id: String, name: String?, poster: String?, art: String?, videoId: String?, logo: String?) =
    Intent(this, DetailsActivity::class.java)
        .putExtra("type", type).putExtra("id", id).putExtra("name", name)
        .putExtra("poster", poster).putExtra("background", art).putExtra("videoId", videoId)
        .putExtra("logo", logo).putExtra("fromHome", true)

// Home for the profile in use, built to feel like a cinema rather than a catalogue. The whole screen is one title's
// art: sharp where nothing sits on it, with light shading behind text and cards.
//  - Browse (every page, Home opening on Continue Watching): one row of wide 16:9 art cards along the bottom, the
//    focused title's logo, facts and description top left. Down and up slide whole rows in.
//  - Cinema (the screensaver): after IDLE without a key, one Continue Watching title fills the screen with its logo,
//    where you are and Resume, moving on to the next every ADVANCE. OK resumes; any other key returns to where you were.
//    The TV's own screensaver takes over later (10 min on the test TV), so nothing stays still for hours.
class MainActivity : Screen() {
    /** [label] names a page in intents and saved answers; [words] is what the top bar shows. */
    /** A page in the top bar: the five fixed ones, then one per other catalog type the add-ons list ([Page.of]). */
    private class Page private constructor(val label: String, val words: Int, val type: String? = null) {
        companion object {
            val HOME = Page("Home", R.string.tab_home)
            val DISCOVER = Page("Discover", R.string.tab_discover)
            val SHOWS = Page("Shows", R.string.tab_shows)
            val MOVIES = Page("Movies", R.string.tab_movies)
            val LIVE = Page("Live", R.string.tab_live)
            val LIBRARY = Page("My Alder", R.string.tab_my_list)
            val SERVICES = Page(HomeStyle.SERVICES, R.string.tab_services) // ChadFlix: one row of shows per streaming service
            val LETTERBOXD = Page(dev.alder.LETTERBOXD, R.string.tab_letterboxd)
            val CALENDAR = Page(CALENDAR_PAGE, R.string.tab_calendar) // owner, 2026-12-15: the Release Calendar, its own page ([openCalendar])
            val fixed = listOf(HOME, DISCOVER, SHOWS, MOVIES, CALENDAR, LIVE, SERVICES, LIBRARY, LETTERBOXD)
            private val byType = mutableMapOf<String, Page>()
            // warmPages asks for pages off the main thread: one lock, so a type never gets two pages (two tabs).
            fun of(type: String) = synchronized(byType) { byType.getOrPut(type) { Page(type, 0, type) } }
            fun find(label: String?) = fixed.firstOrNull { it.label == label } ?: synchronized(byType) { byType[label] }
        }
    }
    private enum class Mode { CINEMA, BROWSE }
    private lateinit var profile: Profile
    override val backdrop get() = art
    private lateinit var scroller: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var header: FrameLayout
    private var updateDot: View? = null
    private lateinit var friendBadge: TextView
    private lateinit var genreStrip: HorizontalScrollView
    private val genreChips = mutableMapOf<String?, TextView>()
    private var lastListChip: TextView? = null
    private val navItems = mutableMapOf<Page, TextView>()
    private val letterboxdText by lazy { LetterboxdText(this) }
    private var seenAtVisit: String? = null // keep the heading and pills stable after row entry clears the badge
    private var activityCatalog: Addon.Catalog? = null
    private var consumeCatalogBack = false
    // All Activity (design B): its title names the filters in red, as a Home row names its list; the top day row starts
    // with Home's Showing tile, whose menu picks the actions and friends. All actions and All friends by default, newest first.
    private var activityTitle: TextView? = null
    private val pickedFriends = mutableSetOf<String>()
    private val pickedActions = mutableSetOf<Int>()
    private var feedFriends = emptyList<String>() // the feed's friends, newest first: the Friends list
    private var refilterDue = false
    private val refilter = Runnable { refilterDue = false; rebuildRows?.invoke() }
    private var landingTag: Any? = null
    private var refreshActivity: (() -> Unit)? = null
    private val covers = mutableMapOf<Pair<String, String>, Cover>()

    private class Cover(val catalog: Addon.Catalog) {
        var card: MediaCardView? = null
        var pictures = emptyList<Meta>()
        var count: Int? = null
        var status: String? = null
        var faceStatus: String? = null
    }

    private fun openActivityFeed(catalog: Addon.Catalog?) {
        if (catalog != null) landingTag = currentFocus?.tag
        activityCatalog = catalog
        main.removeCallbacks(refilter)
        refilterDue = false
        resetActivityFilters()
        if (catalog != null) { // filters start at their defaults on every visit
            if (activityTitle == null) buildActivityTitle()
            styleActivityTitle()
        }
        header.visibility = if (catalog == null) View.VISIBLE else View.GONE
        activityTitle?.visibility = if (catalog == null) View.GONE else View.VISIBLE
        if (catalog != null) covers.values.forEach { it.card = null }
        showPage(Page.LETTERBOXD)
        if (activityCatalog != null && firstRow() != null) focusTop.run()
    }

    private fun resetActivityFilters() {
        pickedFriends.clear()
        pickedActions.clear() // All: the tile says All Activity (owner A-914)
    }

    private fun activityDefaults() = pickedFriends.isEmpty() && pickedActions.isEmpty()

    private fun buildActivityTitle() {
        activityTitle = text("", HomeStyle.ROW_TITLE, bold = true, color = HomeStyle.WHITE).onArt().apply {
            gravity = Gravity.CENTER_VERTICAL
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            // The title sits on the hero, which redraws under it on every move along a row: composite it from one layer
            // (redrawn only when a pick changes it) instead of drawing its words each frame.
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            (header.parent as FrameLayout).addView(this, FrameLayout.LayoutParams(-1, dp(BAR_H), Gravity.TOP).apply {
                marginStart = dp(HomeStyle.INSET); marginEnd = dp(HomeStyle.INSET); topMargin = dp(15)
            })
        }
    }

    /** The actions picked, "Rated, Liked" (All for none), in the Action list's order. */
    private fun actionsShown() = if (pickedActions.isEmpty()) getString(R.string.filter_all)
        else LetterboxdLanding.actions.filter { it in pickedActions }.joinToString(", ") { getString(it) }

    /** The friends picked, newest first: "micmic64", or "micmic64 +1" for more; null for All. */
    private fun friendsShown(): String? {
        val shown = feedFriends.filter { it in pickedFriends }.ifEmpty { pickedFriends.toList() }
        return shown.firstOrNull()?.let { if (shown.size > 1) "$it +${shown.size - 1}" else it }
    }

    /** "Friends Activity · Rated, Liked · micmic64", the filters in red as a Home row's list. */
    private fun styleActivityTitle() {
        activityTitle?.text = HomeStyle.rowTitle(getString(R.string.lbx_friends_activity),
            listOfNotNull(actionsShown(), friendsShown()).joinToString(" · "), HomeStyle.LIST_RED)
    }

    /** A pick shows in the title (and its menu) at once; the rows follow 300 ms after the last one, as Search's do. */
    private fun filtersChanged() {
        styleActivityTitle()
        main.removeCallbacks(refilter)
        refilterDue = true
        main.postDelayed(refilter, 300)
    }

    /**
     * OK on All Activity's Showing tile (design B): Home's Showing menu, "Friends Activity · Showing". A "Friends  All  ›"
     * line (OK or Right opens the friends; Left or Back there comes back here on it), then All (Default) and the actions.
     * OK ticks or unticks in place and the rows follow; All clears the picks, as unticking the last one does. Clear All
     * Filters shows while a filter isn't its default. Back closes the menu onto the tile.
     */
    private fun activityMenu(focus: Int = -1) {
        val all = getString(R.string.filter_all)
        val actions = listOf(0) + LetterboxdLanding.actions // All (0), then Rated and the rest
        val clear = 1 + actions.size
        fun picked(r: Int) = actions.getOrNull(r - 1)?.let { if (it == 0) pickedActions.isEmpty() else it in pickedActions } == true
        val friends = friendsShown()
        val friendsLine = "${getString(R.string.lbx_friends)}   ${friends ?: all}"
        val names = listOf(friendsLine) +
            actions.map { if (it == 0) "$all ${getString(R.string.showing_default)}" else getString(it) } +
            getString(R.string.ex_clear_filters)
        var rows = emptyList<TextView>()
        var clearEdge: View? = null
        fun showClear() {
            val shown = if (activityDefaults()) View.GONE else View.VISIBLE
            rows[clear].visibility = shown
            clearEdge?.visibility = shown
        }
        choose(HomeStyle.detailTitle(getString(R.string.lbx_friends_activity), getString(R.string.showing), TEXT_3), names, stay = true, maxHeightFraction = 0.85f,
            checkedRows = names.indices.filter(::picked).toSet(), focus = if (focus >= 0) focus else names.indices.firstOrNull(::picked) ?: 1,
            right = { i -> if (i == 0) ({ activityFriendsMenu() }) else null }, boxed = 1 until clear,
            shown = { r ->
                rows = r
                // The friends picked in tungsten, All in grey; a rule under the Friends line and over Clear All Filters.
                r[0].text = android.text.SpannableString(friendsLine).apply {
                    setSpan(android.text.style.ForegroundColorSpan(if (friends == null) TEXT_2 else TUNGSTEN), friendsLine.indexOf("   ") + 3, length, 0)
                }
                val list = r[0].parent as LinearLayout
                fun edge(before: View) = View(this).apply { setBackgroundColor(GLASS_EDGE) }.also {
                    list.addView(it, list.indexOfChild(before), LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(12), dp(6), dp(12), dp(6)) })
                }
                r[0].opens()
                edge(r[1])
                clearEdge = edge(r[clear])
                r[clear].setTextColor(TEXT_2)
                r[clear].rowFocus(6) { focused -> r[clear].setTextColor(if (focused) HomeStyle.WHITE else TEXT_2) }
                r[clear].measure(0, 0)
                r[1].minWidth = r[clear].measuredWidth // the list is measured with Clear All Filters hidden: keep its room
                showClear()
            }) { i ->
            when (i) {
                0 -> { lastChoose?.dismiss(); activityFriendsMenu() }
                clear -> { resetActivityFilters(); filtersChanged(); lastChoose?.dismiss() }
                else -> {
                    val a = actions[i - 1]
                    if (a == 0) pickedActions.clear() else if (!pickedActions.remove(a)) pickedActions += a
                    for (r in 1 until clear) rows[r].mark(picked(r))
                    showClear()
                    filtersChanged()
                }
            }
        }
        // Closing the menu redraws a pick still inside its 300 ms at once, so the remote lands on the new rows.
        lastChoose?.setOnDismissListener { if (refilterDue) { main.removeCallbacks(refilter); refilter.run() } }
    }

    /** The Showing menu's Friends list ([friendsMenu]): Left or Back comes back to the Showing menu, on its Friends line. */
    private fun activityFriendsMenu() = friendsMenu(HomeStyle.detailTitle(getString(R.string.lbx_friends_activity), getString(R.string.lbx_friends), TEXT_3),
        "${getString(R.string.filter_all)} ${getString(R.string.showing_default)}", feedFriends, pickedFriends,
        left = { activityMenu(0) }, back = { activityMenu(0) }, changed = ::filtersChanged)

    /** A cover's list in its own screen (design 5A); Back comes back to this cover, where the remote was. */
    private fun openList(catalog: Addon.Catalog, name: String) = startActivity(Intent(this, LetterboxdListActivity::class.java)
        .putExtra(LetterboxdListActivity.ADDON, catalog.addon.transportUrl).putExtra(LetterboxdListActivity.CATALOG, catalog.id)
        .putExtra(LetterboxdListActivity.TYPE, catalog.type).putExtra(LetterboxdListActivity.NAME, name))

    private fun restoreLandingFocus() {
        if (activityCatalog != null) return
        val tag = landingTag ?: return
        if (content.findViewWithTag<View>(tag)?.requestFocus() == true) {
            focusedSomething = true
            main.removeCallbacks(focusTop)
            landingTag = null
        }
    }

    private fun coverCount(c: Cover): String {
        val n = c.count ?: return ""
        // A-920: the add-on sends a list 100 films at a time and never its size, so a full first page says what it is.
        return if (n >= 100) getString(R.string.lbx_first_100) else plural(R.plurals.lbx_films, n) // O-6: "0 Movies" too
    }

    private fun renderCover(item: Item, cover: Cover) {
        friendInitial?.visibility = View.GONE
        heroRatings.removeAllViews()
        heroActions.visibility = View.GONE
        setDefaultFacts(cover.status ?: listOf(item.name, coverCount(cover)).filter { it.isNotEmpty() }.joinToString(HomeStyle.SEP))
        val films = cover.pictures.joinToString(", ") { it.name }
        val names = if (films.isNotEmpty() && (cover.count ?: 0) > cover.pictures.size) getString(R.string.lbx_and_more, films) else films
        heroAbout.text = TextUtils.ellipsize(names, heroAbout.paint, dp(HERO_W).toFloat(), TextUtils.TruncateAt.END)
    }
    private val visitPrefs get() = getSharedPreferences("home", MODE_PRIVATE)

    private var badgeSource: Addon.Catalog? = null
    private var badgeJob: java.util.concurrent.Future<*>? = null
    private var badgeDue: Long? = 0L // null while the first Friends row owes us an answer
    private var badgeRevision = 0
    private var badgeReset = 0 // a source change invalidates pending visits as well as scans
    private var feedRevision = 0 // visiting the row clears its badge but doesn't supersede a fresh bell scan
    private var profileRemovals = 0
    private var remoteAt = 0L

    private fun badgeMoving() = held || slideAnim != null || railMoving() || pageHold.holding ||
        (launchPill?.landsIn ?: 0L) > 0L

    private fun showFriendCount(count: Int, revision: Int = badgeRevision) {
        if (revision != badgeRevision) return
        val tab = navItems[Page.LETTERBOXD] ?: return
        if (count > 0) {
            // WRAP_CONTENT may remeasure when a digit becomes 9+. Clearing is always immediate.
            if (homeFocused && badgeMoving()) {
                main.postDelayed({ showFriendCount(count, revision) }, BADGE_DEFER_MS)
                return
            }
        }
        friendsNew = count
        showCount(tab, friendBadge, count)
    }
    private var friendsNew = 0 // the friend count the circle shows, passed on to the off-Home bars

    private fun showCount(tab: TextView, badge: TextView, count: Int) {
        if (count > 0) {
            val label = FriendsBadge.label(count)
            if (badge.text != label) badge.text = label
            tab.contentDescription = "${tab.words()}, ${newCountLabel(count)}"
        } else tab.contentDescription = if (tab.length() == 0) tab.words() else null
        val visibility = if (count > 0) View.VISIBLE else View.INVISIBLE
        if (badge.visibility != visibility) {
            badge.visibility = visibility
            placeBadge(tab, badge) // INVISIBLE keeps its size, so a visibility change alone needs no layout.
        }
    }

    private fun currentProfile() = !isFinishing && profileRemovals == Profiles.removalCount(profile.id) &&
        Profiles.active(this)?.let { it.id == profile.id && it.authKey == profile.authKey } == true && !Profiles.signedOut(this, profile.id)

    // Only the main-thread delivery can save a seed, a row visit or a bell scan.
    // A fetched feed (not a row entry) is also the bell's friend rows and the Letterboxd sign-out row ([FriendAlerts]).
    private fun friendCount(feed: List<Meta>?, entered: Boolean = false) {
        val revision = ++badgeRevision
        if (!entered) feedRevision = revision
        if (entered || feed == null) showFriendCount(0)
        if (feed == null) {
            badgeReset = revision
            return
        }
        if (!currentProfile()) return
        val source = badgeSource ?: return
        val id = profile.id
        val key = "letterboxdSeen:$id"
        val store = if (entered) null else NotifyMe.store(this)
        val lists = store?.let { Settings.watchlists(this) } // capture the same profile before the cache read
        val addon = lastAddons.firstOrNull { Stremboxd.installed(it.id) }
        background({
            val pending = FriendsBadge.Pending(feed, visitPrefs.getString(key, null), entered)
            val scan = if (store == null || lists == null) null else runCatching {
                FriendAlerts.check(store.prefs, id, feed, { ownTitles(lists, addon) }, System.currentTimeMillis())
            }.getOrNull()
            pending to scan // the bell's rows never cost the badge its count
        }, cacheReads) { result ->
            if (revision < badgeReset || !entered && revision != feedRevision) return@background
            if (source !== badgeSource || !currentProfile()) return@background
            val live = Stremio.liveAddons(profile.authKey)
            if (live != null && !sameBadgeSource(friendsCatalog(live))) return@background
            val (pending, scan) = result.getOrElse {
                if (!entered) showFriendCount(0, revision)
                return@background
            }
            // Visits accumulate in cache queue order. Only the latest answer may publish a count.
            if (entered || revision == badgeRevision) {
                val update = pending.resolve(visitPrefs.getString(key, null))
                update.save?.let { visitPrefs.edit().putString(key, it).apply() }
                if (!entered) showFriendCount(update.count, revision)
            }
            if (scan == null || store == null) return@background
            val added = FriendAlerts.apply(store, scan, getString(R.string.tab_letterboxd)) ?: return@background
            extraNotificationsChanged()
            if (resumedNow) nowWatchable(added) // a banner only at All Alerts, the sign-out row's too
        }
    }

    /** The viewer's own titles for On Your Watchlist: this profile's lists, and their Letterboxd watchlist as last kept. */
    private fun ownTitles(lists: Watchlists, addon: Addon?): Set<String> = lists.all().flatMapTo(HashSet()) { l -> l.items.map { it.id } }.apply {
        addon?.catalogs?.filter { it.id.substringBefore("--") == "letterboxd-watchlist" }
            ?.forEach { c -> addon.savedCatalog(c)?.mapTo(this) { it.id } }
    }

    private fun scheduleBadge() {
        main.removeCallbacks(refreshBadge)
        val due = badgeDue ?: return
        if (homeFocused && resumedNow && badgeSource != null)
            main.postDelayed(refreshBadge, maxOf(WARM_AFTER, due - SystemClock.elapsedRealtime()))
    }

    private fun friendsCatalog(addons: List<Addon>) = addons.firstOrNull { Stremboxd.installed(it.id) }?.catalogs
        ?.firstOrNull { LetterboxdLanding.friends(it.id) && LetterboxdLanding.onPage(it, true) }

    private fun sameBadgeSource(c: Addon.Catalog?) = c?.addon?.transportUrl == badgeSource?.addon?.transportUrl &&
        c?.type == badgeSource?.type && c?.id == badgeSource?.id

    private fun configureBadge() {
        val source = friendsCatalog(lastAddons)
            ?.takeIf { Settings.tabShown(this, "letterboxd") && HomeStyle.rowsOn(this, LETTERBOXD).optBoolean(it.id, true) }
        if (sameBadgeSource(source)) return
        badgeSource = source
        badgeJob?.cancel(true)
        badgeDue = 0L
        friendCount(null)
        scheduleBadge()
    }

    private val refreshBadge = Runnable {
        val source = badgeSource ?: return@Runnable
        if (!resumedNow || !homeFocused || isFinishing) return@Runnable
        // The tab is already fetching Friends. Its answer schedules the next hour.
        if (page == Page.LETTERBOXD && badgeDue == 0L) {
            badgeDue = null
            return@Runnable
        }
        if (SystemClock.uptimeMillis() - remoteAt < FILL_QUIET_MS || badgeMoving() ||
            firstSectionPending || continuePending) return@Runnable scheduleBadge()
        badgeDue = SystemClock.elapsedRealtime() + BADGE_INTERVAL
        scheduleBadge()
        val revision = badgeRevision
        badgeJob = letterboxdCatalogs.submit {
            val feed = runCatching { source.addon.catalog(source, freshOnly = true) }.getOrNull()
            if (!Thread.currentThread().isInterrupted) main.post {
                if (isDestroyed || isFinishing || revision != badgeRevision) return@post
                if (!feed.isNullOrEmpty()) {
                    val title = LetterboxdLanding.name(source.id)?.let(::getString) ?: source.name
                    val key = catalogAnswerKey(LETTERBOXD, title, null, listOf("${source.addon.transportUrl}/${source.type}/${source.id}"))
                    answers[key] = listOf(feed to false)
                    friendCount(feed)
                }
            }
        }
    }
    private var page = Page.HOME
    private val Page.isCatalog get() = this == Page.SHOWS || this == Page.MOVIES || type != null
    private val Page.hasGenreShortcuts get() = this == Page.SHOWS || this == Page.MOVIES
    private val Page.polishedRail get() = this == Page.LIBRARY || this == Page.HOME || hasGenreShortcuts || this == Page.SERVICES || this == Page.LETTERBOXD
    private val held get() = verticalHeld || rows.any { it.rail.held }
    private var verticalHeld = false // ChadFlix: Up or Down held: the rows passed don't widen a card or fetch backdrops
    /** One row of cards under the focused title's art: browse pages including My Lists. */
    private val Page.isBrowse get() = this == Page.LIBRARY || this == Page.HOME || isCatalog || this == Page.LIVE || this == Page.SERVICES || this == Page.LETTERBOXD
    /** A grid of large posters under the focused title's art on Discover. */
    private val Page.isGrid get() = this == Page.DISCOVER
    private var discover = DiscoverQuery()
    private var discoverLoaded = false // the profile's saved choice has been read
    private val discoverChips = mutableListOf<TextView>()
    private var pageWarning: View? = null
    private var alone: View? = null // the error of a page with nothing to browse, in the middle
    private var retriedAlone = false // its Try Again was pressed: if it fails again, the new card takes the remote
    private fun dropAlone() { alone?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; alone = null; pageWarning = null }
    private fun clearProblem() { NotifyMe.solved(this); dropAlone() }

    /** The banner while the page has something to browse, else the card in the middle; a row arriving later moves it. */
    private fun problemOnPage(message: String, failed: Int = 1, retry: () -> Unit) {
        fun browsable() = myLists != null || rows.any { it.cards.isNotEmpty() && it.view.isAttachedToWindow && it.view.isShown }
        val held = alone?.hasFocus() == true // the card being replaced had the remote
        dropAlone()
        if (browsable()) {
            if (held) firstRow()?.focusFirst()
            return NotifyMe.problem(this, message, failed, retry)
        }
        NotifyMe.solved(this)
        val card = problemCentred(message) { retriedAlone = true; retry() }
        alone = card
        val go = card.getChildAt(1)
        pageWarning = go
        // The window's observer, both ways: a removed card's own is another one, and the listener would stay.
        window.decorView.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (alone !== card) window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                else if (browsable()) {
                    window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                    val had = go.hasFocus()
                    dropAlone()
                    if (had) firstRow()?.focusFirst()
                    NotifyMe.problem(this@MainActivity, message, failed, retry)
                }
                return true
            }
        })
        go.post {
            if (go.isAttachedToWindow && (held || retriedAlone || (!focusedSomething && !header.hasFocus()))) go.requestFocus()
            retriedAlone = false
        }
    }

    override fun underBar(focus: View, key: Int): Boolean {
        if (mode != Mode.BROWSE || activityCatalog != null) return false
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) return header.hasFocus()
        if (page == Page.LIBRARY) return myLists?.atTop(focus) == true
        if (genreStrip.hasFocus()) return true
        val chips = pageChip()?.isShown == true
        if (focus === heroResume) return !chips
        if (chips || heroActions.visibility == View.VISIBLE) return false // one of those comes first on the way up
        return firstRow()?.view?.let { isInside(focus, it) } == true
    }
    private var mode = Mode.BROWSE
    private var libraryById: Map<String, JSONObject> = emptyMap()
    private var continuingIds: Set<String> = emptySet()
    private var showsReady = false
    private var pendingShows: List<JSONObject>? = null

    private fun indexShows(items: List<JSONObject>) {
        if (showsReady) Watched.series(profile.authKey, items) else pendingShows = items
    }

    private var library: List<JSONObject> = emptyList()
        set(value) {
            field = value
            libraryById = value.associateBy { it.optString("_id") }
            indexShows(value)
            Watched.library(value) // ChadFlix: its finished films leave discovery and say "Watched" elsewhere
        }
    // ponytail: row answers this session, including their catalogs; unbounded, but a few hundred titles per page.
    private val answers = java.util.concurrent.ConcurrentHashMap<String, List<Pair<List<Meta>, Boolean>>>()
    private var genre: String? = null
    private var jumpTo: String? = null // a chip's row that wasn't made yet when OK was pressed
    private var shownWatchlists = emptyList<Watchlist>()
    private var shownParts = emptyList<WatchTitle>()
    private var partTicks = emptySet<String>()
    private var blurParts: Boolean? = null // My Lists: Settings › Blur Thumbnails, read once per draw
    private val partLeftOff by lazy { Library.leftOff(this, profile.id) }
    private var librarySlot: FrameLayout? = null
    private var listBuild = 0
    private lateinit var listShade: View
    private var listPosterWidth = 0
    private var search: ImageView? = null
    private val rows = mutableListOf<Row>()
    private lateinit var scrollRail: ScrollRailView
    // Movies and Shows can use a glass rail over the left of the poster rows.
    private var sideLayer: FrameLayout? = null
    private var navigation = HomeStyle.Navigation.CLASSIC
    private var browseIndex: BrowseIndex<Row>? = null
    private var sideShift = 0 // how far the rows and their info start right of the usual inset, beside the rail
    private val sideRefresh = Runnable { refreshSide() }
    private var railRows = emptyList<Row>()
    private var railRowsChanged = true
    private var registeredRailRows = 0
    private var plannedRailSections: Int? = null
    private var extraRailRows = 0
    private val railTotal: Int get() {
        val last = railRows.lastOrNull()?.view ?: return 0
        // Ignore the trailing space that lets the final Home row snap into position.
        val room = scroller.height - scroller.paddingTop - scroller.paddingBottom
        return railTickCount(railRows.size, plannedRailSections?.plus(extraRailRows) ?: 0,
            room > 0 && offsetIn(last) + last.height > room)
    }

    private fun updateRailPosition() {
        if (browseIndex != null) return
        val at = railRows.indexOfFirst { it.view.hasFocus() }
        val total = railTotal
        if (at >= 0 || currentFocus != null || total == 0)
            scrollRail.showRow(total, at.coerceAtLeast(0), at < 0, false)
    }

    private fun refreshRailRows() {
        // Off-screen rows are INVISIBLE for recycling but still reachable. GONE hosts aren't.
        railRows = rows.filter { it.cards.isNotEmpty() && it.view.visibility != View.GONE &&
            (it.view.parent as? View)?.isShown == true }.sortedBy { offsetIn(it.view) }
        railRowsChanged = false
        registeredRailRows = rows.size
        extraRailRows = railRows.count { it.continueRow || it.items.firstOrNull()?.cover != null }
        updateRailPosition()
        refreshSideSoon()
    }

    private fun refreshSideSoon() {
        if (browseIndex != null) { main.removeCallbacks(sideRefresh); main.postDelayed(sideRefresh, 150) }
    }

    /** The side Index follows the page's rows (as they come in, or Customize Home changed them); rebuilt only on a change. */
    private fun refreshSide() {
        val bi = browseIndex ?: return
        if (bi.side.isOpen) return // keep focus while late rows arrive; refresh on close
        val movie = page == Page.MOVIES
        val genres = HomeStyle.genres(movie)
        val lines = railRows.map { r ->
            val kind = when {
                r.continueRow -> BrowseIndex.Kind.CONTINUE
                r.pinSource != null -> BrowseIndex.Kind.PINNED
                r.title == HomeStyle.CALENDAR -> BrowseIndex.Kind.CALENDAR
                r.title == HomeStyle.A24 -> BrowseIndex.Kind.STUDIO
                r.title == HomeStyle.ALL_GENRES || r.title == HomeStyle.ANIME || genres.any { it.second == r.title } -> BrowseIndex.Kind.GENRE
                else -> BrowseIndex.Kind.OTHER
            }
            val ready = r.pinSource == ListSource.NOTIFY && r.title == getString(R.string.notify_home) // Notify Me's row of news: "Notify Me", with the dot
            val name = if (ready) getString(R.string.notify_me) else if (r.continueRow || r.pinSource != null) r.title
                else HomeStyle.titleCase(HomeStyle.rowName(this, r.title))
            val news = if (r.continueRow) r.items.any { it.newEpisodeCount > 0 } else ready
            BrowseIndex.Line(r, r.title, name, kind, news, r.pinSource)
        }
        bi.update(lines, HomeStyle.genresEach(this, page.label))
        bi.center(if (slideAnim != null) slideTarget else scroller.scrollY)
        window.decorView.findFocus()?.let { f -> if (!bi.inside(f)) bi.light(rowAt(f)) }
    }

    /** The row [v] is in (index loop: runs on focus changes). */
    private fun rowAt(v: View): Row? {
        for (i in 0 until rows.size) if (isInside(v, rows[i].view)) return rows[i]
        return null
    }
    private var focusedSomething = false
    private val metas = mutableMapOf<String, Meta>() // full details, cached with fetch time for series TTL refresh
    private val metaFetchedAt = mutableMapOf<String, Long>()

    private fun cacheMeta(id: String, meta: Meta, fetchedAtMs: Long = System.currentTimeMillis()) {
        metas[id] = meta
        metaFetchedAt[id] = fetchedAtMs
        val entry = libraryById[id] ?: return
        if (meta.videos.isNotEmpty() && entry.optJSONObject("state")?.text("watched") != null)
            Watched.series(profile.authKey, listOf(entry), meta.videos)
    }

    // ChadFlix: waiting Continue Watching cards by title, and those whose kept runtimes were looked for since Home came back.
    private val waitingItems = mutableMapOf<String, Item>()
    private val keptChecked = mutableSetOf<String>()

    /**
     * ChadFlix: a waiting card whose next episode has no runtime of its own in Home's details (read before its title page kept
     * them, or while it wasn't saved yet) reads them again from disk with the kept runtimes, off the main thread, once per return
     * to Home; a new length reaches the corner and the line through [Item.onFill].
     */
    private fun refreshKeptRuntimes(item: Item) {
        val meta = metas[item.id] ?: return
        val entry = libraryById[item.id]?.takeIf { Library.nextEpisodePending(it) } ?: return
        if (!HomeStyle.nextEpisode(entry, meta.videos)?.runtime.isNullOrBlank() || !keptChecked.add(item.id)) return
        val key = profile.authKey
        metaPool.execute {
            val fresh = runCatching { Stremio.savedAddons(key).orEmpty().savedMeta(item.type, item.id, keptRuntimes = true) }.getOrNull()
            main.post {
                if (isDestroyed || fresh == null || metas[item.id] !== meta) return@post
                if (HomeStyle.nextUpMs(entry, fresh) == HomeStyle.nextUpMs(entry, meta)) return@post
                cacheMeta(item.id, fresh, metaFetchedAt[item.id] ?: System.currentTimeMillis())
                item.onFill.forEach { it() }
                redrawIfShowing(item)
            }
        }
    }

    // The art, at full strength and full bleed, over the previous title's art while it crossfades in.
    private lateinit var art: ImageView
    private lateinit var artBack: ImageView
    // Not glass: a light darkening of the art's top edge while the top bar shows. The left and bottom shades are painted
    // into the art itself ([shaded]).
    private lateinit var topShade: View

    // A chevron in the right margin while the row the remote is in has more cards past the screen's edge.
    private lateinit var moreHint: ImageView
    private lateinit var nextRowHint: TextView
    private lateinit var cardCaption: TextView
    private lateinit var cardUnderline: View
    private val captionAnchor = Rect()
    private var browseRowTop = 0
    private var browseRowH = 0
    private var browseEndPad = 0 // ChadFlix: room under the last row, so it can rise to the top like the others
    private var browseRowBlock = 0 // ChadFlix: one row's height, title to the next row's title
    private var rowBottom = 0 // ChadFlix: px under a row's cards: the info line and the gaps around it
    private var coverSlack = 0 // ChadFlix: the plot lines a Letterboxd list cover never fills (its names take one)
    private var rowHeadH = 0 // ChadFlix: px of a row above its info line: its title and cards
    private var plotH = 0 // ChadFlix: the story box's px with PLOT_LINES, measured once (the TV's font size changes it)
    private var catalogPlotH = 0 // ChadFlix: and with CATALOG_PLOT_LINES (Movies and Shows)
    private var factsH = 0 // ChadFlix: the facts line's fixed height (as tall as a rating beside it), so it never shifts

    private var artTask = Runnable {}
    private var heroTask: Runnable? = null
    private val artW by lazy { resources.displayMetrics.widthPixels }

    /**
     * The art cropped to the screen with its shades painted in, once per picture: the left darkening behind the words
     * and the long one down to the cards. As views over the art they were two more layers the GPU blended every frame,
     * a third of this TV's frame time.
     */
    private val shaded = Images.Look("shaded") { src ->
        val w = artW
        val h = resources.displayMetrics.heightPixels
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale
        val dh = src.height * scale
        canvas.drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        val bright = samplePixels(src, 16, 24)?.let { brightLeft(it, 16) } ?: false
        shade(canvas, w, h, bright)
        src.recycle()
        out.toGpu()
    }

    /**
     * A live channel with no art of its own: the dark base with a soft glow of its logo's colour (the logo itself sits
     * top left, where a film's title goes), shaded like any other art. A logo without colour leaves the plain base.
     */
    private val washed = Images.Look("washed") { src ->
        val w = artW
        val h = resources.displayMetrics.heightPixels
        val tint = samplePixels(src, 24, 24)?.let(::logoTint)
        src.recycle()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(BASE)
        if (tint != null) canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = RadialGradient(w * 0.7f, h * 0.32f, w * 0.7f, tint and 0x00FFFFFF or (0xB3 shl 24), tint and 0x00FFFFFF, Shader.TileMode.CLAMP)
        })
        shade(canvas, w, h, false)
        out.toGpu()
    }

    /** The left darkening behind the words, the long one down to the cards, and a light one under the top bar. */
    private fun shade(canvas: Canvas, w: Int, h: Int, bright: Boolean) {
        val shade = Paint().apply {
            shader = LinearGradient(0f, 0f, w * 0.66f, 0f,
                intArrayOf(0xF70E0C0A.toInt(), if (bright) 0xBF0E0C0A.toInt() else 0x990E0C0A.toInt(), 0x000E0C0A),
                floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w * 0.66f, h.toFloat(), shade)
        shade.shader = LinearGradient(0f, h.toFloat(), 0f, h * 0.55f, 0xF70E0C0A.toInt(), 0x000E0C0A, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h * 0.55f, w.toFloat(), h.toFloat(), shade)
        shade.shader = LinearGradient(0f, 0f, 0f, h * 0.14f, 0x8C0E0C0A.toInt(), 0x000E0C0A, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h * 0.14f, shade)
        for (edge in listOf(GradientDrawable.Orientation.LEFT_RIGHT, GradientDrawable.Orientation.RIGHT_LEFT,
            GradientDrawable.Orientation.TOP_BOTTOM, GradientDrawable.Orientation.BOTTOM_TOP)) {
            GradientDrawable(edge, intArrayOf(0x73000000, 0x00000000, 0x00000000, 0x00000000, 0x00000000))
                .apply { setBounds(0, 0, w, h); draw(canvas) }
        }
    }

    // Browse: the focused title, top left.
    private var heroItem: Item? = null
    private lateinit var browseInfo: LinearLayout
    private lateinit var heroName: TextView
    private lateinit var heroLogo: ImageView
    private lateinit var heroYear: TextView
    private var friendInitial: TextView? = null
    private lateinit var heroFacts: FactsLine
    private lateinit var heroRatings: LinearLayout
    private var heroBottom = 0 // px from the screen's foot to the hero block, for a poster row
    private var wideRow = false // the row the remote is in has wide cards (Continue Watching): the hero sits lower
    private lateinit var heroAbout: TextView
    private lateinit var heroStory: FrameLayout // the plot's box; the Hold OK tip lies over the plot in it
    private var holdTip: HoldOkTip? = null
    private var tipPending = false // this profile hasn't seen the tip, and What's New has had its turn
    private var tipBack = false // the Back that closed the tip: its release is the tip's too
    private lateinit var heroActions: LinearLayout
    private lateinit var heroResume: TextView

    // Cinema: one title, low on the left; the stage takes the remote's keys while it shows.
    private var cinema: List<Item> = emptyList()
    private var cinemaAt = 0
    private lateinit var stage: FrameLayout
    private lateinit var cinemaInfo: LinearLayout
    private lateinit var cinemaName: TextView
    private lateinit var cinemaLogo: ImageView
    private lateinit var cinemaClock: TextClock // the cinema's own large clock; the top bar has the browsing one
    private lateinit var cinemaLine: TextView
    private lateinit var cinemaPlay: TextView
    private lateinit var dots: LinearLayout

    /** A title in a row or the cinema. Details the catalog didn't send are filled in from the meta addon. */
    private class Item(
        val id: String, val type: String, val name: String, val poster: String?,
        var art: String?, var logo: String?, var about: String, var facts: List<String>,
        val videoId: String?, val progress: Float,
        val resume: Boolean, // has watch progress (Continue Watching, Library): its facts come from the meta addon
        val timeLeft: String? = null,
        val leftMs: Long = 0, // ChadFlix: what timeLeft says, in ms, for the widened card's "Ends at"
        val resumeAt: Long = 0,
        val nextEpisodePending: Boolean = false,
        val finished: Boolean = false,
        var newEpisodeCount: Int = 0,
        val cover: Cover? = null,
        val feedCatalog: Addon.Catalog? = null,
        val notify: NotifyFilm? = null,
        val catalogTrailers: List<Stream> = emptyList(),
        val catalogTrailerYtId: String? = null,
        val showRowRating: Boolean = true,
        val letterboxdPoster: Stremboxd.Poster? = null,
        val activity: Stremboxd.Activity? = null,
        val newActivity: Boolean = false,
        val rowGenres: Set<String> = emptySet(),
        val release: ReleaseMovie? = null,
        val posterFallback: String? = null, // ChadFlix: the saved (rated) poster, when [plainPoster] shows another: never drawn
        val posterBackup: String? = null, // ChadFlix: MetaHub's poster, tried when the saved one fails, before the title's art
    ) {
        val savedPoster get() = posterFallback ?: poster // what's handed on and saved: the saved one, or MetaHub's when none was saved
        val withheld get() = poster == null && posterFallback != null // a rated poster, and no plain one
        var onContinue = false // a Continue Watching card's title ([Row])
        var nextCode: String? = null // the episode a show's "Ends at" is about, set with [timing]
        var timingMeta: Meta? = null
        var timingEntry: JSONObject? = null
        var timingModified: String? = null
        var timingDay = 0L
        var timing: FactsTiming? = null
        var seasonsMeta: Meta? = null
        var seasonsLabel: String? = null
        val canSave get() = (type == "movie" || type == "series") && !HomeStyle.isTile(id)
        val cardTag get() = when {
            notify != null -> "notify:${notify.id}"
            activity?.name != null -> "card:$type:$id:${activity.hashCode()}"
            else -> "card:$type:$id"
        }
        val live get() = isLiveType(type) // a channel or event: plays from its card, no title page
        var filled = false
        var settled = false // its details are in (or failed): what it has now is all it will get
        var warming = false
        var certificateWaits = false // ChadFlix: [askCertificate] runs again once its details are in
        val onFill = mutableListOf<() -> Unit>()
    }

    @Volatile private var generation = 0 // which showPage answers belong to: late ones from an earlier page are dropped
    private var rowDrawListener: ViewTreeObserver.OnPreDrawListener? = null
    private var restoreCatalogFocus: (() -> Unit)? = null
    private var loadMoreSections: (() -> Unit)? = null
    private var touched = false // a key was pressed since the page opened: fresh data then waits for the next visit
    private var cinemaReady = false // the cinema's title has its art and logo (or gave up waiting) and may show
    private var cinemaToken = Any()
    private var beforeCinema: View? = null // where the remote was when the cinema took over
    private var cinemaAwake = false
    private var cinemaWakeKey = -1
    private val idle = Runnable { enterCinema() }
    private val idleDim = Runnable { dimHome(true) }
    private var homeDimmed = false
    private val advance = Runnable { if (mode == Mode.CINEMA && cinema.size > 1) showCinema((cinemaAt + 1) % cinema.size) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profile = Profiles.active(this) ?: return switchProfile()
        profileRemovals = Profiles.removalCount(profile.id)
        Watched.selectShows(profile.authKey)
        HomeStyle.forgetPlatformsOnMoviesAndShows(this) // ChadFlix: the platform rows moved to the Services tab
        ratingPick = Settings.ratings(this)
        newsAt = savedInstanceState?.getInt("newsAt", -1) ?: -1
        main.postDelayed({
            if (!isFinishing) {
                whatsNewOnce()
                tipPending = !getSharedPreferences("app", MODE_PRIVATE).getBoolean(tipKey(), false)
                armTip() // if What's New just opened, the tip waits for it to close (onWindowFocusChanged)
            }
        }, WHATS_NEW_WAIT)
        // Last launch's first cinema title: start its art and logo now, while the library is still being read.
        getSharedPreferences("home", MODE_PRIVATE).let { prefs ->
            Images.prefetch(prefs.getString("art:${profile.id}", null), artW, urgent = true, look = shaded)
            Images.prefetch(prefs.getString("logo:${profile.id}", null), dp(LOGO_W), urgent = true)
        }

        val screenH = resources.displayMetrics.heightPixels
        // A row heading's real height: the TV's font size setting can make it taller than any fixed guess.
        val headingH = text("", HomeStyle.ROW_TITLE, bold = true).lineHeight
        // ChadFlix: the info line under the row, measured (the TV's font size changes it): facts, then a fixed-line plot.
        factsH = maxOf(HomeStyle.height(text("", HomeStyle.INFO, bold = true)), HomeStyle.height(text("", SMALL)))
        plotH = HomeStyle.height(text("", BODY).apply { setLines(HomeStyle.PLOT_LINES) })
        catalogPlotH = HomeStyle.height(text("", BODY).apply { setLines(HomeStyle.CATALOG_PLOT_LINES) })
        rowHeadH = headingH + dp(ROW_TOP_ROOM + CARD_H)
        // ChadFlix: the row the remote is in sits under the top bar with its info line below it; the next row peeks in.
        val rowTop = dp(HomeStyle.ROWS_TOP)
        browseRowTop = rowTop
        browseRowH = screenH - rowTop
        content = column(Gravity.START)
        scroller = object : ScrollView(this) {
            override fun requestChildFocus(child: View, focused: View) {
                super.requestChildFocus(child, focused)
                last = focused
                snapTo(focused)
            }

            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                // A catalog slot above focus can gain a row after requestChildFocus sampled its top.
                val row = browseAnchor ?: return
                if (!row.hasFocus()) {
                    if (page == Page.LETTERBOXD && scrollY == 0 && header.hasFocus() && heroItem != null)
                        browseInfo.translationY = offsetIn(row).toFloat()
                    return
                }
                val target = browseRowTarget(row)
                if (slideAnim != null) {
                    if (slideTarget != target) slideRows(target)
                } else if (scrollY != target) scrollTo(0, target)
            }

            // Rows snap into place (below) instead of scrolling just far enough, which left them cut off.
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0

            override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean =
                if (page.isGrid) false else super.requestChildRectangleOnScreen(child, rectangle, immediate)

            // The remote moves focus, and focus moves the rows; this never scrolls on its own. Otherwise Down on the
            // last row scrolled it away into the empty space below.
            override fun executeKeyEvent(event: KeyEvent) = false

            // Coming down from the top bar, the remote returns to where it was.
            override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
                // ChadFlix: only a card still in the page (a held page's cards sit in the overlay, outside it: A-004).
                val back = lastOrTitle()?.takeIf { it.isAttachedToWindow && !hasFocus() && direction == View.FOCUS_DOWN && isInside(it, content) }
                if (back != null) views.add(back) else super.addFocusables(views, direction, focusableMode)
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            // Grid rows scrolled up drew over the chips and the top bar: clip to the scroller's own box.
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            clipToOutline = true
            addView(content)
            setOnScrollChangeListener { _, _, _, _, _ ->
                updateImages()
                if (!verticalHeld || page.isGrid) placeCaption()
                if (!verticalHeld) loadMoreSections?.invoke()
            }
        }

        art = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        artBack = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        topShade = View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xCC000000.toInt(), 0x66000000, 0x1A000000, 0)); alpha = 0f }

        // Black from the window alone: a black layout too would be one more full screen painted under the art.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(HomeStyle.BLACK))
        setContentView(FrameLayout(this).apply {
            addView(artBack, FrameLayout.LayoutParams(-1, -1))
            addView(art, FrameLayout.LayoutParams(-1, -1))
            addView(topShade, FrameLayout.LayoutParams(-1, dp(HEADER_H + 180)))
            listShade = View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xDC2C211B.toInt(), 0xB3171412.toInt(), 0xE60E0C0A.toInt()))
                visibility = View.GONE
            }
            addView(listShade, FrameLayout.LayoutParams(-1, -1))
            addView(scroller, FrameLayout.LayoutParams(-1, browseRowH).apply { topMargin = rowTop })
            scrollRail = ScrollRailView(context) { slideAnim != null }
            addView(scrollRail, FrameLayout.LayoutParams(dp(11), dp(248)).apply {
                leftMargin = dp(10)
            })
            content.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
                if (railRowsChanged || rows.size != registeredRailRows || b - t != oldB - oldT) refreshRailRows()
            }
            moreHint = ImageView(context).apply { setImageResource(R.drawable.ic_back); scaleX = -1f; alpha = 0f }
            addView(moreHint, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.END).apply {
                rightMargin = (dp(PAD) - dp(32)) / 2; topMargin = rowTop + headingH + dp(ROW_TOP_ROOM + CARD_H / 2 - 16)
            })
            cardCaption = caption("", keepPrevious = false).apply { visibility = View.GONE }
            addView(cardCaption, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(PAD); bottomMargin = dp(CAPTION_BOTTOM)
            })
            cardUnderline = View(context).apply {
                background = rounded(TUNGSTEN, 2)
                visibility = View.INVISIBLE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(cardUnderline, FrameLayout.LayoutParams(dp(28), dp(3)))
            nextRowHint = text("", SMALL, bold = true, color = TEXT_2).onArt().apply {
                visibility = View.GONE
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = artW / 2 - dp(PAD)
            }
            addView(nextRowHint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(PAD); bottomMargin = dp(CAPTION_BOTTOM + 5)
            })
            // Sits on the row band, so a larger font size grows it upwards into the art, never down into the rows.
            addView(browseInfo(), FrameLayout.LayoutParams(dp(HERO_W + 2 * FOCUS_ROOM), -2, Gravity.BOTTOM).apply {
                sizeRows(page) // ChadFlix: after browseInfo(), which makes the story box it sizes
                // Room inside the block for the focused Resume to grow into (it was cut flat on the left).
                leftMargin = dp(HomeStyle.INSET - FOCUS_ROOM); bottomMargin = heroBottom
            })
            sideLayer = FrameLayout(context).apply { clipChildren = false }.also { addView(it, FrameLayout.LayoutParams(-1, -1)) }
            addView(stage(), FrameLayout.LayoutParams(-1, -1))
            // ChadFlix: no genre chips on Movies and Shows, whose rows sit right under the top bar.
            genreStrip = object : HorizontalScrollView(context) {
                override fun setVisibility(v: Int) = super.setVisibility(if (v == View.VISIBLE && page.isCatalog) View.GONE else v)
            }.apply {
                isHorizontalScrollBarEnabled = false
                visibility = View.GONE
            }
            addView(genreStrip, FrameLayout.LayoutParams(-1, dp(44), Gravity.TOP).apply {
                topMargin = dp(HEADER_H + 6)
            })
            addView(header().apply { alpha = 0f }, FrameLayout.LayoutParams(-1, dp(HEADER_H))) // fades in if the page wants it
            val (loading, loadingText) = loadingOverlay()
            loadingView = loading
            loadingStatus = loadingText
            addView(loadingView, FrameLayout.LayoutParams(-1, -1))
        })

        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, now ->
            if (center?.open == true) return@addOnGlobalFocusChangeListener // the remote is in the center: Home stays as it was
            if (page.hasGenreShortcuts && now is MediaCardView && old != null && isInside(old, header)) main.post(::updateImages)
            // Rows held back for the first one go in once the remote leaves the bar: a quick second Down never waits.
            if (deferredRows.isNotEmpty() && old != null && isInside(old, header) && now != null && !isInside(now, header)) releaseLowerRows()
            if (browseIndex == null && now != null && now !is MediaCardView) scrollRail.showRow(railTotal, 0, true, false)
            // The side Index opens with the remote in it; the row it came from stays as it was (nothing moves on opening).
            val inIndex = browseIndex?.let { bi -> bi.focusChanged(now); now != null && bi.inside(now) } == true
            if (!inIndex) {
                browseIndex?.let { bi -> bi.light(now?.let { v -> bi.litRow?.takeIf { isInside(v, it.view) } ?: rowAt(v) }) }
                rows.filter { it.active && (now == null || !isInside(now, it.view)) }.forEach { it.light(false) }
            }
            if (mode == Mode.CINEMA) chrome() // the top bar shows only while the remote is on it
            // The caption names the focused card: none while the remote is up in the top bar.
            if (now !is MediaCardView) {
                cardCaption.visibility = View.GONE
                cardUnderline.visibility = View.INVISIBLE
            }
            // Rows settle after a focus move (the next heading can peek in): name it once, whichever shows.
            if (!held) {
                preview?.deferDetach()
                main.removeCallbacks(nextRowCheck); main.postDelayed(nextRowCheck, 300)
            }
        }
        // Rebuilt for a new Text and Poster Size (Screen.onResume): the same page, the remote back on the gear if it was.
        val initialPage = Page.find(savedInstanceState?.getString("shownPage") ?: intent.getStringExtra("returnPage") ?: intent.getStringExtra("page"))
            ?: when (Settings.startTab(this)) {
                "movies" -> if (Settings.tabShown(this, "movies")) Page.MOVIES else Page.HOME
                "shows" -> if (Settings.tabShown(this, "shows")) Page.SHOWS else Page.HOME
                "library" -> if (Settings.tabShown(this, "library")) Page.LIBRARY else Page.HOME
                "discover" -> if (Settings.tabShown(this, "discover")) Page.DISCOVER else Page.HOME
                else -> Page.HOME
            }
        // ChadFlix: before the rows' saved answers, on the same thread: the first rows already leave these films out.
        Watched.hiding = Settings.hideWatched(this)
        // The kept title-free pictures first, so every page's rows (Services, Letterboxd, early catalog rows) see them.
        cacheReads.execute { Tmdb.readSavedBackdrops(); CinemaOnly.load(profile.id, profile.authKey); Watched.load(profile.id, profile.authKey) }
        readNotify()
        showPage(initialPage)
        if (savedInstanceState == null && intent.getStringExtra("returnPage") != null) avatarSlot.requestFocus()
        if (savedInstanceState?.getBoolean("onGear") == true) settingsGear.requestFocus()
        if (savedInstanceState?.getBoolean("onBell") == true) bell?.view?.requestFocus() // as the gear: a recreate keeps the remote there
        main.postDelayed(::warmPages, WARM_AFTER)
        main.postDelayed({
            if (isDestroyed) return@postDelayed
            CinemaOnly.start(this, profile.authKey, profile.id)
            Watched.start(profile.authKey, profile.id, first = true)
            // Only the latest library needs a full scan after Home warms up.
            showsReady = true
            pendingShows?.let(::indexShows)
            pendingShows = null
        }, WARM_AFTER)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("shownPage", page.label)
        outState.putBoolean("onGear", ::settingsGear.isInitialized && settingsGear.isFocused)
        outState.putBoolean("onBell", bell?.view?.isFocused == true)
        outState.putInt("newsAt", if (news?.isShowing == true) newsCard else newsAt)
    }

    // Home above Calendar (its tab bar, Search): exiting Home must close the Calendar underneath too.
    override fun onBackPressed() {
        if (isTaskRoot) super.onBackPressed() else finishAffinity()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val next = Page.find(intent.getStringExtra("page"))
        if (activityCatalog != null && next == page) openActivityFeed(null)
        else (next ?: Page.HOME.takeIf { activityCatalog != null })?.takeIf { it != page }?.let(::showPage)
        // ChadFlix: back from the search page by its top bar: the remote lands on the page's name, not on Search again.
        if (search?.isFocused == true) navItems[page]?.requestFocus()
        // Search's pill already went to that name: Home's rests there at once rather than gliding again.
        navTarget()?.let { t -> launchPill?.takeIf { it.isStarted }?.restOn(t, navLit(t)) }
    }

    /**
     * Once Home has settled: the top rows' first posters on Shows and Movies, from last time's catalogs, so opening those
     * pages from the top bar draws them at once instead of as blank tiles.
     */
    /**
     * A page's rows: catalogs with the same purpose share a row, and Shows and Movies end with a row per main genre (the
     * first catalog that filters by it) unless a row of that name is already there; the chips jump to these rows.
     */
    private fun sections(p: Page, shelves: List<Pair<Addon.Catalog, Shelf>>, featuredHome: Boolean = false): List<Triple<String, List<Pair<Addon.Catalog, Shelf>>, String?>> {
        if (featuredHome) {
            val homeShelves = shelves.filter { it.second.page == Page.HOME }
            val movieShelves = shelves.filter { it.second.page == Page.MOVIES }
            val showShelves = shelves.filter { it.second.page == Page.SHOWS }
            val homeSections = homeShelves.map { Triple(it.second.title, listOf(it), null as String?) }
            val genres = emptyList<String>()
            val movieMerged = movieShelves.groupBy { shortRowName(it.second.title, genres) }
                .map { (name, list) -> Triple(homeSectionTitle(name, isMovie = true), list, null as String?) }
                .take(3)
            val showMerged = showShelves.groupBy { shortRowName(it.second.title, genres) }
                .map { (name, list) -> Triple(homeSectionTitle(name, isMovie = false), list, null as String?) }
                .take(3)
            val combined = mutableListOf<Triple<String, List<Pair<Addon.Catalog, Shelf>>, String?>>()
            val maxCount = maxOf(movieMerged.size, showMerged.size)
            for (i in 0 until maxCount) {
                if (i < movieMerged.size) combined += movieMerged[i]
                if (i < showMerged.size) combined += showMerged[i]
            }
            return homeSections + combined
        }
        val genreShortcuts = p.hasGenreShortcuts
        val genres = catalogGenres(shelves.flatMap { it.first.genres }
            .map { if (genreShortcuts) genreLabel(it) else it })
        return if (!p.isCatalog) shelves.map { Triple(it.second.title, listOf(it), null as String?) } else {
            val merged = shelves.groupBy { (_, shelf) ->
                if (genreShortcuts && shelf.rank > 2) genres.firstOrNull { it.equals(genreLabel(shelf.title), true) } ?: shelf.title
                else shortRowName(shelf.title, genres)
            }.map { (name, list) -> Triple(name, list, null as String?) }
            val genreShelves = genres.take(GENRE_ROWS).filter { g -> merged.none { it.first.equals(g, true) } }
                .mapNotNull { g ->
                    val sources = if (genreShortcuts) shelves.filter { genreOption(it.first.genres, g) != null }
                        else listOfNotNull(shelves.firstOrNull { g in it.first.genres })
                    sources.takeIf { it.isNotEmpty() }?.let { Triple(g, it, g as String?) }
                }
            if (genreShortcuts) merged else merged + genreShelves // Discover has the genres now
        }
    }

    /** Warm the Movies and Shows catalog rows and their first pictures before the viewer switches tabs. */
    private fun warmPages() = background({
        val catalogs = Stremio.savedAddons(profile.authKey).orEmpty().flatMap { it.catalogs }
        for (p in listOf(Page.SHOWS, Page.MOVIES)) {
            val shelves = catalogs.mapNotNull { c -> shelf(c)?.takeIf { it.page == p }?.let { c to it } }.sortedBy { it.second.rank }
            val rowsOn = HomeStyle.rowsOn(this, p.label) // ChadFlix: add-on rows that are off aren't warmed
            sections(p, shelves).filter { HomeStyle.isOn(rowsOn, it.first, p == Page.MOVIES) }.forEachIndexed { i, (title, sources, picked) ->
                if (p.hasGenreShortcuts && picked != null) return@forEachIndexed
                val key = catalogAnswerKey(p.label, title, picked, sources.map { (c, _) ->
                    "${c.addon.transportUrl}/${c.type}/${c.id}"
                })
                if (answers.containsKey(key)) return@forEachIndexed
                val kept = sources.map { (c, _) -> (c.addon.savedCatalog(c, picked) ?: return@forEachIndexed) to true }
                answers.putIfAbsent(key, kept)
                if (i < 2) kept.flatMap { it.first }.take(FIRST).forEach { m -> plainPoster(m.id, m.poster)?.let { Images.prefetch(it, dp(CARD_W)) } } // a poster-less card's art is decoded wider ([MediaCardView])
                // The first title's full-screen art too, so the page opens on its own picture, not the last page's.
                if (i == 0) kept.firstOrNull()?.first?.firstOrNull()?.let { Tmdb.savedBackdrop(it.id) ?: it.background } // as metaItem picks
                    ?.let { Images.prefetch(it, artW, look = shaded) }
            }
        }
    }) {}

    private var lastFeaturedHome = false
    private var lastHideWatched = true // ChadFlix: Settings › Hide Watched Movies as this page was built
    private var lastHiddenRows: Set<String> = emptySet()
    private var lastHomeRows = "" // ChadFlix: Customize Home's choices this page was built with

    // Back from a title or the player: Continue Watching may have moved on, so this asks Stremio, not the disk. Only
    // the library's rows are redrawn, so the remote stays where it was on the rest of the page.
    override fun onRestart() {
        super.onRestart()
        if (OpenedListActivity.landing != null) calendarOut = false // Calendar was opened from a list's Index: Back lands on its card
        Watched.hiding = Settings.hideWatched(this) // ChadFlix: before any page below is built (onResume sets it again)
        keptChecked.clear() // the title page may have kept a waiting show's runtimes meanwhile
        waitingItems.values.forEach(::refreshKeptRuntimes)
        if (refreshLibrary == null) {
            val g = generation
            val key = profile.authKey
            background({ Stremio.library(key) }) { result ->
                if (g == generation) result.onSuccess { library = it }
            }
        }
        if (notifyList !== readNotify()) refreshNotify()
        if (activityCatalog != null) {
            refreshLibrary?.invoke()
            touched = false
            refreshActivity?.invoke()
            return
        }
        val featured = Settings.featuredHome(this)
        val hiddenRows = Settings.hiddenRows(this)
        val hiddenRowsChanged = hiddenRows != lastHiddenRows || HomeStyle.signature(this, page.label) != lastHomeRows
        lastHiddenRows = hiddenRows
        arrangeTabs()
        if (page != Page.HOME && !Settings.tabShown(this, page.tabId)) { // its tab was hidden in Settings › Tabs
            showPage(Page.HOME)
            return
        }
        // Kept answers hold the films left out too ([withLeftOut]): the rebuild alone brings them back or leaves them out.
        val indexChanged = page.hasGenreShortcuts && HomeStyle.navigation(this, page.label) != navigation
        if (indexChanged || hiddenRowsChanged || (page == Page.HOME && featured != lastFeaturedHome) || Watched.hiding != lastHideWatched) {
            lastFeaturedHome = featured
            showPage(page)
        } else {
            if (page.hasGenreShortcuts) { pinnedEntries.clear(); drawListRows() }
            if (page == Page.LIBRARY) redrawLibrary() // lists, likes and Customize Home › My Lists may have changed
            (backLibrary?.takeIf { leftForTitle } ?: refreshLibrary)?.invoke()
            leftForTitle = false
            refreshAddons?.invoke()
        }
    }

    private var refreshAddons: (() -> Unit)? = null // the open page's add-on check, run again on coming back to Alder
    private var rebuildRows: (() -> Unit)? = null // ChadFlix: the open page's rows again, after a Showing selection
    private var showingFor = "" // ChadFlix: "page:row" whose Showing menu was opened last
    private var showingDialog: android.app.Dialog? = null // and that menu
    private val showingChanged = mutableMapOf<String, Pair<String, String>>() // ChadFlix: "page:row" to (row key, the choice last shown; "!" = Exclusives)

    private var refreshLibrary: (() -> Unit)? = null // the open page's library rows or cached playback progress, refreshed
    private var backLibrary: (() -> Unit)? = null // A-025: the same on coming back, its saved copy drawn before the screen shows
    private var leftForTitle = false // A-025: a title page or the player was opened from here, so progress may have moved

    /** A-025: the screen isn't drawn until [work] calls its release (at most [HOLD_DRAW_MS]), so it shows already updated. */
    private fun holdDraw(work: (() -> Unit) -> Unit) {
        val decor = window.decorView
        var held = true
        val hold = android.view.ViewTreeObserver.OnPreDrawListener { !held }
        decor.viewTreeObserver.addOnPreDrawListener(hold)
        val release = {
            if (held) { held = false; decor.viewTreeObserver.removeOnPreDrawListener(hold); decor.invalidate() }
        }
        main.postDelayed({ release() }, HOLD_DRAW_MS)
        work(release)
    }
    private var last: View? = null // where the remote last was in the rows

    /**
     * ChadFlix: the backdrop of the card [row] would widen when the remote comes into it, fetched at the wide size. A
     * fetch still queued when the remote has moved on to other rows is dropped ([landingTargets]).
     */
    private fun prefetchLanding(row: Row?, round: Int, wanted: () -> Boolean = { true }) {
        val item = row?.takeIf { page.isBrowse && it.homeRow }?.landing ?: return
        if (item.cover != null) return
        askCertificate(item) // the card the remote lands on after Up or Down has its age rating ready (review-rc6b A)
        val still = { round == landingTargets && wanted() }
        val card = row.cards[row.selected]
        fun prefetch(url: String) = Images.prefetch(url, dp(HomeStyle.WIDE_W), look = card.look.picture, wide = true, still = still)
        val url = item.art
        if (url != null) return prefetch(url)
        if (item.filled || HomeStyle.isTile(item.id)) return
        item.onFill += { if (still()) item.art?.let(::prefetch) }
        fill(item)
    }

    @Volatile private var landingTargets = 0 // ChadFlix: which round of landing prefetches is current

    // ChadFlix: the title page's full-screen art and logo, fetched once the remote has rested on a home card a moment,
    // at the title page's own sizes, so OK opens on pictures already in memory. One title at a time: moving on drops
    // what was fetched for the last one.
    @Volatile private var titleWanted: Item? = null
    private var titleFetched: Item? = null
    private val titleTask = Runnable { fetchTitle() }
    private var restAt = 0L
    private val factsTask = Runnable { revealRestedFacts() }

    private fun armRest() {
        main.removeCallbacks(factsTask)
        main.postAtTime(factsTask, restAt)
    }

    // ChadFlix (owner, .20): Continue Watching titles last played before .18 get their title-free pictures in the background,
    // a few at a time, once Home has drawn and the remote has been still a while (never at startup or mid-scroll). Cards
    // only read what is kept, so each shows its new picture the next time it is made.
    private var fillTitles: List<Pair<String, String>> = emptyList()
    private var filling = false // a batch is being looked up
    private var fillWaiting = false // titles may still be missing theirs: asked again when Home has the screen back
    @Volatile private var homeFocused = false // read by a fill batch before each title: the player opened stops it
    private val fillTask = object : Runnable {
        override fun run() {
            if (isDestroyed || !hasWindowFocus()) return // the player or a dialog is in front: onWindowFocusChanged asks again
            val still = android.os.SystemClock.uptimeMillis() - (restAt - TITLE_AHEAD_MS) >= FILL_QUIET_MS && !verticalHeld
            if (filling || !still) { main.postDelayed(this, FILL_QUIET_MS); return }
            filling = true
            Tmdb.fillBackdrops(fillTitles, go = { homeFocused }) { more ->
                main.post {
                    filling = false
                    fillWaiting = more
                    if (more && !isDestroyed) { main.removeCallbacks(this); main.postDelayed(this, FILL_QUIET_MS) }
                }
            }
        }
    }

    private fun fillBackdropsLater(cw: List<JSONObject>) {
        fillTitles = cw.map { it.optString("_id") to it.optString("type") }
        fillWaiting = true
        main.removeCallbacks(fillTask)
        main.postDelayed(fillTask, FILL_AFTER)
    }

    private var preview: HomeTrailerPreview? = null // exists only while resumed with Trailer Previews enabled

    override fun centerOpened() { preview?.stop() } // nothing under the scrim plays; a card the remote rests on later starts again

    private fun releasePreview() {
        preview?.release()
        preview = null
    }

    private fun fetchTitleSoon(item: Item?) {
        preview?.stop()
        main.removeCallbacks(titleTask)
        main.removeCallbacks(preloadTask)
        preloadRound++
        titleWanted = item?.takeIf { !it.live && it.cover == null && it.release == null && !HomeStyle.isTile(it.id) }
        if (titleWanted != null) {
            main.postDelayed(titleTask, TITLE_AHEAD_MS)
            main.postDelayed(preloadTask, PRELOAD_AFTER_MS)
        }
    }

    private val Page.preloadRows get() = if (hasGenreShortcuts && !Images.softwareBitmaps) 6 else PRELOAD_ROWS

    private val preloadTask = Runnable { preloadBelow() }
    @Volatile private var preloadRound = 0 // any key, and leaving Home, drops the preload queued before it

    /**
     * ChadFlix: after a second's rest on a home card, the pictures the next taps Down will show are decoded ahead on the
     * ahead pool, under the keys and at the sizes their cards use (cards decode straight to the GPU, so the upload happens
     * here too): the landing backdrop and logo of the next rows, and the posters of unbound rows below
     * the ones already bound ([updateImages] binds 2 rows ahead). A fast run of taps then finds them in memory instead
     * of queueing decodes and uploads during the scroll. Any key, and leaving Home, drops what hasn't started
     * ([preloadRound] moves on). Skipped where bitmaps sit in the Java heap, as the upload isn't saved there.
     */
    private fun preloadBelow() {
        if (titleWanted == null || Images.softwareBitmaps) return
        if (isFinishing || !hasWindowFocus() || !page.isBrowse) return
        val round = preloadRound
        val still = { round == preloadRound }
        val ordered = rows.filter { it.view.isAttachedToWindow && !it.grid }.sortedBy { offsetIn(it.view) }
        val below = ordered.drop((ordered.indexOfFirst { it.active }.takeIf { it >= 0 } ?: return) + 1)
        // Newest first: queued farthest first, so the nearest row's pictures decode first. Each row's cards are the ones
        // its bind will ask for ([loadRest]), in the same order.
        val targets = below.filter { !it.loaded }.take(page.preloadRows)
        var posters = 0
        for (r in targets.asReversed()) {
            val window = cardLoadWindow(r.scroller.scrollX, r.scroller.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels, r.cardStep, r.cards.size)
            for (i in cardLoadOrder(window)) if (r.cards[i].prefetch(still)) posters++
        }
        android.os.Trace.beginSection("preload below=${below.size} unbound=${targets.size} posters=$posters")
        android.os.Trace.endSection()
        val wideW = dp(HomeStyle.WIDE_W)
        for (r in below.take(page.preloadRows).asReversed()) {
            r.landing?.takeIf { r.homeRow && it.cover == null }?.logo?.let { Images.prefetch(it, wideW / 2, look = r.cards[r.selected].look.logo, still = still) }
            prefetchLanding(r, landingTargets, still)
        }
    }

    private fun watchPreview(item: Item) {
        val home = preview ?: return
        val card = currentFocus as? MediaCardView ?: return
        if (card.payload !== item || card.artUrl == null) return // late backdrop arrival re-arms the dwell
        val row = rows.firstOrNull { it.active }?.takeIf { !it.continueRow } ?: return // no trailers on Continue Watching
        home.watch(card, item.id, item.type, metas[item.id]?.trailerYtId ?: item.catalogTrailerYtId, 2_000L - TITLE_AHEAD_MS,
            motionSettled = { card.fullyWidened && !row.rail.gliding && slideAnim == null &&
                scroller.scrollY == browseRowTarget(row.view) },
            still = { card.isFocused && hasWindowFocus() && titleWanted === item && mode == Mode.BROWSE && !held && !searching },
            metadataSettled = { item.settled },
            addonUrl = { addonPreviewUrl(metas[item.id]?.trailerStreams.orEmpty()) ?: addonPreviewUrl(item.catalogTrailers) })
    }

    private fun fetchTitle() {
        val item = titleWanted ?: return
        if (isFinishing || !hasWindowFocus()) return
        titleFetched?.takeIf { it !== item }?.let { old ->
            old.art?.takeIf { it != item.art }?.let { Images.forget(it, artW) }
            old.logo?.takeIf { it != item.logo }?.let { Images.forget(it, Images.TITLE_LOGO_PX, Images.trimmedLogo) }
        }
        if (preview != null) watchPreview(item)
        titleFetched = item
        val still = { titleWanted === item }
        item.art?.let { Images.prefetch(it, artW, still = still) }
        item.logo?.let { Images.prefetch(it, Images.TITLE_LOGO_PX, look = Images.trimmedLogo, still = still) }
    }

    /** ChadFlix: the landing cards of the rows above and below [row]. */
    private fun prefetchNeighbours(row: Row) {
        val round = ++landingTargets
        val ordered = rows.filter { it.view.isAttachedToWindow && !it.grid }.sortedBy { offsetIn(it.view) }
        val at = ordered.indexOf(row).takeIf { it >= 0 } ?: return
        prefetchLanding(ordered.getOrNull(at - 1), round)
        prefetchLanding(ordered.getOrNull(at + 1), round)
    }

    // ChadFlix: Settings › Show FPS. Off, nothing is registered. On, Android reports each drawn frame on a thread of its
    // own, where a counter goes up (nothing allocated per frame), and the corner's words change once a second.
    private var fpsView: TextView? = null
    private var fpsThread: android.os.HandlerThread? = null
    private var fpsListener: Any? = null // a Window.OnFrameMetricsAvailableListener (Android 7+)
    private val fpsFrames = java.util.concurrent.atomic.AtomicInteger()
    private var fpsShown = -1
    private val fpsTick = object : Runnable {
        override fun run() {
            val n = fpsFrames.getAndSet(0)
            fpsView?.let { v ->
                // Updating the words draws a frame itself: a second with at most that one is idle, the last count dimmed.
                if (n <= 1) v.alpha = 0.35f
                else { if (n != fpsShown) { fpsShown = n; v.text = getString(R.string.fps, n) }; v.alpha = 0.7f }
            }
            main.postDelayed(this, 1000L)
        }
    }

    private fun startFps() {
        if (android.os.Build.VERSION.SDK_INT < 24 || fpsListener != null || !Settings.showFps(this)) return
        val view = fpsView ?: text("", 10f, color = HomeStyle.WHITE).also { v ->
            fpsView = v
            findViewById<FrameLayout>(android.R.id.content).addView(v, FrameLayout.LayoutParams(dp(48), -2, Gravity.TOP or Gravity.START) // fixed width: a new number never re-lays out the screen
                .apply { leftMargin = dp(8); topMargin = dp(4) }) // the corner, left of and above the avatar
        }
        view.alpha = 0.35f
        view.visibility = View.VISIBLE
        val thread = android.os.HandlerThread("fps").also { it.start() }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, _, dropped -> fpsFrames.addAndGet(1 + dropped) } // count frames dropped before delivery too
        window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper))
        fpsThread = thread
        fpsListener = listener
        fpsFrames.set(0)
        main.postDelayed(fpsTick, 1000L)
    }

    private fun stopFps() {
        main.removeCallbacks(fpsTick)
        val listener = fpsListener ?: return
        if (android.os.Build.VERSION.SDK_INT >= 24) runCatching {
            window.removeOnFrameMetricsAvailableListener(listener as android.view.Window.OnFrameMetricsAvailableListener)
        }
        fpsListener = null
        fpsThread?.quitSafely()
        fpsThread = null
        fpsView?.visibility = View.GONE
    }

    /** ChadFlix: where the remote goes back to in the rows: the last card, but a genre row's title rather than its tile. */
    private fun lastOrTitle(): View? {
        val card = last as? MediaCardView ?: return last
        if (!HomeStyle.isTile((card.payload as? Item)?.id.orEmpty())) return card
        val row = rows.firstOrNull { isInside(card, it.view) } ?: return card
        return row.cards.getOrNull(row.selected) ?: card
    }

    private var factsZone = java.util.TimeZone.getDefault()
    private var clockPattern = "h:mm a"

    /**
     * ChadFlix: a film a verdict just hid leaves the discovery rows it's in ([Row.leave]); a row still moving is done once
     * it stops. Also as Home comes back, for verdicts that came while it was behind.
     */
    override fun verdictsChanged() {
        main.removeCallbacks(leaveRows)
        var moving = false
        for (r in rows) if (!r.leave()) moving = true
        if (moving) main.postDelayed(leaveRows, FOCUS_MS)
    }
    private val leaveRows = Runnable { verdictsChanged() }

    /**
     * A row built from a list filtered before some verdicts came (staggered, deferred, or parked as its old row's
     * pendingUpdate while the remote was there): the films hidden since leave it before it's shown.
     */
    private fun leaveBuilt(row: Row) { if (!row.leave()) { main.removeCallbacks(leaveRows); main.postDelayed(leaveRows, FOCUS_MS) } }

    override fun onResume() {
        super.onResume()
        verdictsChanged()
        factsZone = java.util.TimeZone.getDefault()
        clockPattern = if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a"
        searching = false
        if (!::profile.isInitialized) return
        myLists?.land()
        // Back from the Calendar tab (or on to another page from its bar): the remote is on the open page's name.
        if (calendarOut) { calendarOut = false; navItems[page]?.requestFocus() }
        rows.forEach { it.retryCount() } // the Movies tile's week count, stopped when this page was left
        configureBadge()
        if (page == Page.LIBRARY && notifyList?.films?.isNotEmpty() == true) NotifyChecks.start(this)
        if (Settings.trailerPreviews(this)) preview = HomeTrailerPreview(applicationContext, { held }) {
            slideAnim != null || rows.any { it.active && (it.rail.gliding || it.cards.any { card -> card.resizing }) }
        }
        startFps()
        // ChadFlix: Settings › Ratings may have changed: the focused card's badge follows (no score hides it).
        Settings.ratings(this).takeIf { it != ratingPick }?.let { pick ->
            ratingPick = pick
            rows.firstOrNull { it.active }?.let { r -> r.cards.getOrNull(r.selected)?.let { c -> r.hideBadge(); r.rate(c, r.items[r.selected], fade = false) } }
        }
        washOn = Settings.wash(this) // back from Settings: the choice there applies
        if (!washOn && page.isBrowse) { main.removeCallbacks(artTask); resetArt() }
        val key = profile.authKey
        background({ syncWatchProgress(key) }) {}
        Watched.start(key, profile.id) // ChadFlix: the Letterboxd diary again once its last read is an hour old (never before Home has drawn)
        // ponytail: idle dim and the cinema screensaver are off (2026-10-26, not wanted yet); post `idle` here to bring the cinema back.
        updateDot?.visibility = if (Updates.hasUpdate(this)) View.VISIBLE else View.GONE
        if (logUpdate()) extraNotificationsChanged() // App Updates: a newer ChadFlix found meanwhile (Settings › About checks too)
        // Back from Settings: the hero shows the ratings picked there (Letterboxd needs a redraw to ask for its score).
        if (mode == Mode.BROWSE) heroItem?.let(::showHero)
        // Back from Settings: badges follow the rule picked there. ChadFlix: a widened card's "Ends at" is stamped anew.
        rows.forEach { row -> row.cards.forEach { card ->
            val item = (card.payload as? Item)?.takeIf { it.resume } ?: return@forEach
            card.stampEnds()
            val count = newEpisodeCount(item.id, metas[item.id])
            if (count != item.newEpisodeCount) { item.newEpisodeCount = count; card.setNewEpisodes(count); refreshSideSoon() }
        } }
        if (Updates.due(this)) background({ Updates.latest(applicationContext) }) { r ->
            val release = r.getOrNull()?.takeIf { newerVersion(it.version, Updates.mine(this)) } ?: return@background
            updateDot?.visibility = View.VISIBLE
            if (logUpdate()) extraNotificationsChanged()
            if (NotifyKinds.updates(this) && Updates.offerOnce(this, release.version)) choose(getString(R.string.updates_ready, release.version),
                listOf(getString(R.string.action_later), getString(R.string.action_install)),
                getString(R.string.updates_ready_desc)) { if (it == 1) installUpdate(release) }
        }
    }

    private var resolvingStreams: Cancellable? = null
    private lateinit var loadingView: FrameLayout
    private lateinit var loadingStatus: TextView

    private fun cancelStreamResolution() {
        resolvingStreams?.cancel()
        resolvingStreams = null
        if (::loadingView.isInitialized) loadingView.visibility = View.GONE
    }

    private var interruptedHold = false

    private fun clearHolds() {
        if (!held) return
        interruptedHold = true
        verticalHeld = false
        rows.forEach { it.rail.clearHeld() }
        preview?.deferDetach()
    }

    private fun beginBrowseHold() {
        if (titleWanted != null) fetchTitleSoon(null)
        main.removeCallbacks(artTask)
        main.removeCallbacks(ratingsTask)
        main.removeCallbacks(nextRowCheck)
        landingTargets++
        browseInfo.animate().cancel()
        browseInfo.alpha = 0f
    }

    private fun settleRows() {
        currentFocus?.let(::snapTo)
        updateImages(refreshNear = true)
        placeCaption()
        loadMoreSections?.invoke()
        val row = rows.firstOrNull { it.active }
        if (row != null && !row.rail.held && page.isBrowse) row.settle(animate = false) else showInfo()
        preview?.deferDetach()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        homeFocused = hasFocus
        scheduleBadge()
        if (!hasFocus) {
            clearHolds()
            preview?.stop()
            main.removeCallbacks(showTip)
            closeTip()
        } else if (interruptedHold) {
            interruptedHold = false
            settleRows()
        } else titleWanted?.let(::fetchTitleSoon)
        if (hasFocus) armTip()
        if (hasFocus && pendingHeroFacts != null) armRest()
        if (hasFocus && fillWaiting) { main.removeCallbacks(fillTask); main.postDelayed(fillTask, FILL_AFTER) }
    }

    @Volatile private var pauses = 0 // work that must not run on off screen (the Movies week count) stops at a pause

    override fun onDestroy() {
        main.removeCallbacks(sideRefresh)
        browseIndex?.cancel()
        myLists?.leaving()
        super.onDestroy()
    }

    override fun onPause() {
        pauses++
        main.removeCallbacks(leaveRows) // onResume asks again
        main.removeCallbacks(refreshBadge)
        if (isFinishing) badgeJob?.cancel(true)
        main.removeCallbacks(preloadTask)
        preloadRound++
        clearHolds()
        releasePreview()
        main.removeCallbacks(openSearch) // ChadFlix: resting on Search, then gone (Back, a dialog): it doesn't open behind
        cancelStreamResolution()
        stopFps()
        super.onPause()
        (currentFocus as? MediaCardView)?.apply { factsClock = null; stampEnds() }
        main.removeCallbacks(idle)
        main.removeCallbacks(idleDim)
        main.removeCallbacks(advance)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (notifyKeys(event)) return true
        remoteAt = event.eventTime
        // A-821: the card that took a removed title's place widens with the next key, wherever the remote goes then.
        if (event.action == KeyEvent.ACTION_DOWN) quietCard?.let { card -> quietCard = null; main.post { if (card.isFocused) card.expand(true) } }
        if (tipKeys(event)) return true
        if (page.isBrowse && mode == Mode.BROWSE) {
            restAt = android.os.SystemClock.uptimeMillis() + TITLE_AHEAD_MS
            if (pendingHeroFacts != null) armRest()
        }
        if (activityCatalog != null && event.keyCode == KeyEvent.KEYCODE_BACK && resolvingStreams == null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) consumeCatalogBack = false
            if (event.action == KeyEvent.ACTION_UP) {
                if (!consumeCatalogBack) openActivityFeed(null)
                consumeCatalogBack = false
            }
            return true
        }
        if (preview != null && titleWanted != null && event.action == KeyEvent.ACTION_DOWN &&
            (event.repeatCount == 1 || event.keyCode == KeyEvent.KEYCODE_BACK) &&
            !(cardConfirm(event.keyCode) && currentFocus?.isLongClickable == true) &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_MUTE) {
            main.removeCallbacks(titleTask)
            preview?.stop() // keep the title for a long-OK menu that closes back onto the same card
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (!verticalHeld && event.repeatCount > 0) {
                    verticalHeld = true
                    if (page.isBrowse && mode == Mode.BROWSE) beginBrowseHold()
                }
            } else if (verticalHeld) {
                verticalHeld = false
                settleRows()
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            restoreCatalogFocus = null
            if (activityCatalog == null && landingTag != null) landingTag = null
            if (event.keyCode == KeyEvent.KEYCODE_BACK && resolvingStreams != null) {
                if (activityCatalog != null) consumeCatalogBack = true
                cancelStreamResolution()
                return true
            }
            touched = true
            dimHome(false)
        }
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (mode == Mode.CINEMA) {
            if (event.keyCode == cinemaWakeKey) {
                if (event.action == KeyEvent.ACTION_UP) cinemaWakeKey = -1
                return true
            }
            if (!cinemaAwake) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    cinemaAwake = true
                    cinemaWakeKey = event.keyCode
                    cinemaPlay.isFocusable = true
                    cinemaPlay.requestFocus()
                }
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) enterBrowse()
                return true
            }
            if (!ok) return true
        }
        if (mode == Mode.BROWSE && navigation == HomeStyle.Navigation.INDEX) browseIndex?.let { bi ->
            if (!bi.side.isOpen && event.keyCode != KeyEvent.KEYCODE_DPAD_LEFT) return@let
            val f = window.decorView.findFocus()
            if (f != null && bi.inside(f)) { if (bi.key(event, f)) return true }
            // Left on a row's first poster opens the Index; a held Left (a run back along the row) never does.
            else if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                bi.shown && f is MediaCardView) {
                for (i in 0 until rows.size) if (rows[i].cards.firstOrNull() === f) { bi.open(f, rows[i]); return true }
            }
        }
        if (page == Page.LIBRARY && mode == Mode.BROWSE) myLists?.let { if (it.key(event, header.hasFocus())) return true }
        // Back from the rows goes up, not out: to the chips on a page that has them (a genre jump left you deep in
        // the page), else to the open page's name. Back from there leaves as usual.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && mode == Mode.BROWSE && (scroller.hasFocus() || alone?.hasFocus() == true)) {
            if (event.action == KeyEvent.ACTION_UP) {
                revealLeadingNotices()
                val chip = pageChip()
                if (chip?.isShown != true || !chip.requestFocus()) navItems[page]?.requestFocus()
                // A-913: My Lists back at its top, Watchlists in view again, as Up from the first row leaves it.
                // Its scroll mark goes back to the first row too: in the bar the mark keeps the row it last showed (tv-second).
                if (page == Page.LIBRARY && navItems[page]?.isFocused == true) {
                    heroItem = null; slideRows(0)
                    scrollRail.showRow(railTotal, 0, false, false)
                    scrollRail.showRow(railTotal, 0, true, false)
                }
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && (page.isCatalog || page.isGrid || page == Page.LIBRARY || page == Page.LETTERBOXD) && mode == Mode.BROWSE) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && header.hasFocus()) {
                if (warning()?.requestFocus() == true) return true
                pageChip()?.requestFocus()?.let { if (it) return true }
                if ((page.isCatalog || page == Page.LETTERBOXD) && genreStrip.visibility != View.VISIBLE && firstRow()?.focusFirst() == true) return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && genreStrip.hasFocus()) {
                (lastOrTitle()?.takeIf { it.isAttachedToWindow && it.isShown } ?: firstRow()?.cards?.firstOrNull())
                    ?.requestFocus()?.let { if (it) return true }
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && heroResume.isFocused) {
                if (firstRow()?.focusFirst() == true) return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && heroResume.isFocused) {
                pageChip()?.requestFocus()?.let { if (it) return true }
                if (navItems[page]?.requestFocus() == true) return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && currentFocus?.let { focused ->
                    firstRow()?.view?.let { isInside(focused, it) }
                } == true) {
                if (activityCatalog != null) return true // All Activity: nothing above its top day row
                if (heroActions.visibility == View.VISIBLE && heroResume.requestFocus()) return true
                pageChip()?.requestFocus()?.let { if (it) return true }
                if ((page.isCatalog || page == Page.LIBRARY || page == Page.LETTERBOXD) && genreStrip.visibility != View.VISIBLE && navItems[page]?.requestFocus() == true) {
                    revealLeadingNotices()
                    return true
                }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && scroller.hasFocus() && mode == Mode.BROWSE &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
            val ordered = rows.filter { it.view.isAttachedToWindow }.sortedBy { offsetIn(it.view) }
            val at = ordered.indexOfFirst { r -> currentFocus?.let { isInside(it, r.view) } == true }
            if (at >= 0) {
                val next = ordered.getOrNull(at + if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                if (next == null && verticalHeld && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) loadMoreSections?.invoke()
                if (next != null) {
                    next.view.visibility = View.VISIBLE
                    val to = landingCard(ordered[at].selected, next.selected, next.cards.size, next.grid)
                    if (next.cards.getOrNull(to)?.requestFocus() == true) return true
                }
            }
        }
        // Up from Home's row goes to the top bar by hand: while the row slides after fast Right presses, the focus
        // search measures the moving card and sometimes finds nothing above it.
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN && page == Page.HOME &&
            mode == Mode.BROWSE && currentFocus?.let { f -> firstRow()?.view?.let { isInside(f, it) } } == true) {
            if (navItems[page]?.requestFocus() == true) return true
        }
        // Down from the top bar goes to the titles, past Resume (one Up from the cards), to where the remote last was.
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN && header.hasFocus()) {
            if (warning()?.requestFocus() == true) return true
            val to = lastOrTitle()?.takeIf { it.isAttachedToWindow && it.isShown } ?: firstRow()?.let { it.cards[it.selected] }
            if (to != null) { to.requestFocus(); return true }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun dimHome(on: Boolean) {
        if ((!page.isBrowse && !page.isGrid) || mode != Mode.BROWSE || homeDimmed == on) return
        homeDimmed = on
        val alpha = if (on) 0.3f else 1f
        header.animate().alpha(alpha).setDuration(IDLE_MS).start()
        scroller.animate().alpha(alpha).setDuration(IDLE_MS).start()
        browseInfo.animate().alpha(if (heroItem == null) 0f else alpha).setDuration(IDLE_MS).start()
        cardCaption.animate().alpha(alpha).setDuration(IDLE_MS).start()
        nextRowHint.animate().alpha(alpha).setDuration(IDLE_MS).start()
        genreStrip.animate().alpha(alpha).setDuration(IDLE_MS).start()
    }

    private fun switchProfile(returnPage: String? = null) {
        badgeJob?.cancel(true)
        WatchNext.invalidate()
        startActivity(Intent(this, ProfilesActivity::class.java).putExtra("pick", true).putExtra("returnPage", returnPage)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    // ---------- top bar ----------

    private fun header(): View {
        header = object : FrameLayout(this) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                placeBadge(navItems.getValue(Page.LETTERBOXD), friendBadge)
            }

            // Coming up from below, the remote lands on the page you're on.
            override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
                val current = navItems[page]
                if (hasFocus() || direction != View.FOCUS_UP || current == null) super.addFocusables(views, direction, focusableMode)
                else views.add(current)
            }
        }.apply { setPadding(dp(PAD), 0, dp(PAD), dp(12)) } // ChadFlix: the bar's centre 32 dp down, as on Netflix

        // The profile: a small round avatar on the margin. OK opens the profile picker.
        val avatar = text(profile.name.take(1).uppercase(), SMALL, bold = true, color = TUNGSTEN).apply {
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.nav_profile)
            val rest = rounded(HomeStyle.AVATAR, 20) // ChadFlix: a grey circle, white while focused
            fun style(focused: Boolean) {
                background = if (focused) rounded(HomeStyle.WHITE, 20) else rest
                setTextColor(if (focused) HomeStyle.BLACK else HomeStyle.WHITE)
                grow(focused).start()
            }
            style(false)
            isFocusable = true
            // Losing focus, the bar is restyled once the new focus is known (as the names do): Right onto the magnifier
            // must not first send the pill towards the open page's name, only then turning back to the magnifier.
            setOnFocusChangeListener { _, has -> style(has); if (has) styleNav() else main.post { styleNav() } }
            setOnClickListener { switchProfile(page.label) }
        }
        val avatarBox = FrameLayout(this).apply {
            avatarSlot = this
            clipChildren = false
            clipToPadding = false
            addView(avatar, FrameLayout.LayoutParams(dp(30), dp(30)))
        }
        // Every destination in one dark capsule, Search first as an icon (Left from Home), like Google TV's top bar.
        val nav = NavBar(this).apply {
            navBar = this
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        // A gap between pills, so the open page's and the focused one never touch.
        fun <V : View> V.inNav(width: Int = -2, height: Int = -2) = apply {
            isFocusable = true
            nav.addView(this, LinearLayout.LayoutParams(width, height).apply { if (nav.childCount > 0) marginStart = dp(NAV_GAP) })
        }
        // As tall as the words' pills (match parent), the glyph 18 dp inside it.
        search = ImageView(this).apply {
            id = View.generateViewId()
            setImageResource(R.drawable.ic_search)
            contentDescription = getString(R.string.nav_search)
            setPadding(dp(13), dp(7), dp(13), dp(7))
            // No system focus overlay: the bar's moving pill ([SearchPill]) is the magnifier's focus.
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            setOnFocusChangeListener { _, has ->
                styleNav()
                main.removeCallbacks(openSearch)
                if (has) main.postDelayed(openSearch, launchPill?.landsIn ?: 0L)
            }
            setOnClickListener { main.removeCallbacks(openSearch); startSearch() }
        }.inNav(width = dp(44), height = -1)
        // A page opens as soon as the remote rests on its name. OK on Shows or Movies goes to its genres. Live shows only
        // once the profile's add-ons have a live catalog; order and hidden tabs come from Settings › Tabs ([arrangeTabs]).
        Page.fixed.forEach { p -> navItem(p).inNav() }
        header.addView(avatarBox, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.START or Gravity.CENTER_VERTICAL))
        header.addView(nav, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        // ChadFlix: a gear for Settings where the clock was.
        settingsGear = ImageView(this).apply {
            id = View.generateViewId()
            setImageResource(R.drawable.ic_settings)
            contentDescription = getString(R.string.menu_settings)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isFocusable = true
            fun style(on: Boolean) {
                background = if (on) HomeStyle.pill(HomeStyle.WHITE) else null
                setColorFilter(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
            }
            style(false)
            setOnFocusChangeListener { _, has -> style(has); if (has) styleNav() else main.post { styleNav() } } // as the avatar's
            setOnClickListener { // from My Lists: straight to Customize Home › My Lists
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java)
                    .apply { if (page == Page.LIBRARY) putExtra(CUSTOMIZE_EXTRA, "mylists") })
            }
        }
        header.addView(settingsGear, FrameLayout.LayoutParams(dp(44), dp(32), Gravity.END or Gravity.CENTER_VERTICAL))
        bell = Bell(this, header, settingsGear) { has -> if (has) styleNav() else main.post { styleNav() } } // as the gear's
        val dot = View(this).apply {
            background = rounded(HomeStyle.LIST_RED, 4)
            elevation = dp(4).toFloat()
            visibility = if (Updates.hasUpdate(this@MainActivity)) View.VISIBLE else View.GONE
        }
        updateDot = dot
        header.addView(dot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(1)
        })
        dot.translationY = -dp(11).toFloat()
        friendBadge = countBadge(header)
        // The bar's moving pill, laid out with the bar (so its places are right), on its name from the first layout.
        launchPill = SearchPill(this, header, null, null, null, search!!, avatarSlot) { navItems.values.filter { it.isShown } }
            .also { header.addView(it, 0, FrameLayout.LayoutParams(-1, -1)) }
        navBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> startNavPill() }
        arrangeTabs()
        styleNav()
        return header
    }

    private var lastAddons: List<Addon> = emptyList()
    private lateinit var navBar: LinearLayout
    private lateinit var settingsGear: ImageView
    /** A page's name in the top bar; OK on it opens it, or goes down into it when it's already open. */
    private fun navItem(p: Page) = text(pageName(p), HomeStyle.TAB_SP).apply {
        id = View.generateViewId()
        navItems[p] = this
        gravity = Gravity.CENTER
        compoundDrawablePadding = dp(2)
        setPadding(dp(16), dp(5), dp(16), dp(5))
        if (p == Page.CALENDAR) calendarMark()
        else if (p == Page.LETTERBOXD) letterboxdMark()
        setOnFocusChangeListener { _, has ->
            // Losing focus, the bar is restyled once the new focus is known: a name or the magnifier restyles it itself,
            // so a Left onto the magnifier never first sends the pill towards the open page.
            if (has) styleNav() else main.post { styleNav() }
            main.removeCallbacks(switchPage)
            if (has && p != page) { pending = p; pageKeyAt = android.os.SystemClock.uptimeMillis(); main.postDelayed(switchPage, SWITCH_WAIT) }
        }
        setOnClickListener {
            main.removeCallbacks(switchPage)
            when {
                p != page -> { jump = true; pageKeyAt = android.os.SystemClock.uptimeMillis(); showPage(p) }
                p.isCatalog -> (genreChips[genre]?.takeIf { it.isShown } ?: warning() ?: firstRow()?.cards?.firstOrNull())?.requestFocus()
                p.isGrid -> pageChip()?.requestFocus()
                else -> firstRow()?.focusFirst()
            }
        }
    }

    private fun pageName(p: Page) = p.type?.let { typeTabName(this, it) } ?: getString(p.words)

    /** The page's id in Settings › Tabs ([tabsFor]). */
    private val Page.tabId get() = when (this) {
        Page.SHOWS -> "shows"
        Page.MOVIES -> "movies"
        Page.LIVE -> "live"
        Page.LIBRARY -> "library"
        Page.LETTERBOXD -> "letterboxd"
        Page.SERVICES -> "services"
        Page.DISCOVER -> "discover"
        Page.CALENDAR -> "calendar"
        else -> type?.let { "type:$it" } ?: "home"
    }

    /**
     * The tabs as this profile arranged them in Settings › Tabs, hidden ones gone. Live, and a page for each
     * other catalog type (Anime, Trakt…), are there only while the add-ons list such catalogs. The open page keeps its tab.
     */
    private fun arrangeTabs() {
        val available = lastAddons.availableTabs()
        val added = available.mapNotNull { if (it.startsWith("type:")) Page.of(it.removePrefix("type:")) else null }.filter { it !in navItems }
        added.forEach { p ->
            navBar.addView(navItem(p).apply { isFocusable = true }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(NAV_GAP) })
        }
        // A tab added once the add-ons answer gets the others' colour and empty dot too; without the dot it sat lower.
        if (added.isNotEmpty()) styleNav()
        val order = orderTabs(Settings.tabOrder(this), available)
        var at = navBar.indexOfChild(search) + 1
        order.mapNotNull { id -> navItems.entries.firstOrNull { it.key.tabId == id }?.value }.forEach { item ->
            if (navBar.indexOfChild(item) != at) {
                val focused = item.isFocused
                navBar.removeView(item)
                navBar.addView(item, at)
                if (focused) item.requestFocus()
            }
            at++
        }
        val startTab = Settings.startTab(this)
        navItems.forEach { (p, item) ->
            // ChadFlix: Home is a tab like the others (first, shown unless hidden); as the start page it always shows.
            item.visibility = if (barTabVisible(p.tabId, p.tabId in order && Settings.tabShown(this, p.tabId), page.tabId, startTab)) View.VISIBLE else View.GONE
        }
        // Keep horizontal navigation in the header after tabs are hidden, revealed or reordered.
        var right: View = bell!!.view // Right from the last name: the bell, then the gear
        for (i in navBar.childCount - 1 downTo 0) {
            val item = navBar.getChildAt(i)
            if (item.visibility != View.VISIBLE) continue
            item.nextFocusRightId = right.id
            right.nextFocusLeftId = item.id
            right = item
        }
    }

    private fun showLiveTab(addons: List<Addon>) {
        lastAddons = addons
        configureBadge()
        searchTabs(this, save = addons.availableTabs())
        arrangeTabs()
    }

    private var pending = Page.HOME
    private var jump = false // OK on a page's name: go down into its rows once they're in

    private val openSearch = Runnable { if (search?.isFocused == true && hasWindowFocus()) startSearch() }
    private lateinit var avatarSlot: View
    private var launchPill: SearchPill? = null // the bar's one white pill, gliding between the names and the magnifier

    /** Where the pill belongs: the focused name or magnifier, else the open page's name. */
    private fun navTarget(): View? = navItems.values.firstOrNull { it.isFocused } ?: search?.takeIf { it.isFocused }
        ?: navItems[page]?.takeIf { it.isShown }

    /** White while the remote is on a name or below the bar; no pill while it's on the avatar or the gear. */
    private fun navLit(target: View) = header.findFocus() == null || target.isFocused
    private var searching = false // Search is opening: OK or another landing before it shows starts nothing more

    private fun Intent.withBarCounts() = apply {
        putExtra("friendsBadge", friendsNew) // the exact count, zero too: the circle says 9+, TalkBack the number
    }

    /** Search, with no screen change: its capsule is at rest in the same top bar. ChadFlix: from a row's [more] tile, on its filters. */
    private fun startSearch(more: Item? = null) {
        if (searching) return
        releasePreview()
        searching = true
        startActivity(Intent(this, SearchActivity::class.java).withBarCounts().apply {
            if (more != null) putExtra("row", HomeStyle.moreRow(more.id)).putExtra("type", more.type)
        })
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
    private val switchPage = Runnable { if (pending != page && navItems[pending]?.isFocused == true) { jump = false; showPage(pending) } }

    /**
     * ChadFlix: a white pill with black words follows the remote; the open page's pill is white while the remote is down
     * in the rows, and none while it's on another name. While it's on the avatar, the magnifier or the gear the open
     * page's name keeps the selected-season look, a dim pill (A-005).
     */
    private fun styleNav() {
        val inBar = header.findFocus() != null
        if (inBar) prefetchLanding(firstRow(), ++landingTargets) // ChadFlix: Down from here lands on a wide card: its backdrop comes ahead
        // ChadFlix: once the bar is laid out, one white pill ([SearchPill]) moves between the names (the Taffy) and colours
        // the words it covers, instead of each name's own white pill; while the avatar or the gear has the remote there's
        // no white pill on the names at all.
        val pill = launchPill?.takeIf { it.isStarted }
        val aside = inBar && navItems.values.none { it.isFocused } // on the avatar, the magnifier or the gear
        navItems.forEach { (p, item) ->
            val lit = item.isFocused || (p == page && !inBar)
            item.background = if (pill == null && lit) HomeStyle.pill(HomeStyle.WHITE)
                else if (aside && p == page) HomeStyle.pill(GLASS_EDGE) else null
            if (pill == null) item.setTextColor(if (lit) HomeStyle.BLACK else HomeStyle.WHITE)
            if (p != Page.CALENDAR && p != Page.LETTERBOXD) item.text = pageName(p) // Calendar and Letterboxd are marks ([calendarMark], [letterboxdMark])
        }
        search?.apply {
            val lit = isFocused && pill == null
            background = if (lit) HomeStyle.pill(HomeStyle.WHITE) else null
            setColorFilter(if (lit) HomeStyle.BLACK else HomeStyle.WHITE)
            imageAlpha = if (pill != null) 0 else 255 // the pill draws the magnifier
        }
        if (pill == null) return
        val target = navTarget() ?: return
        pill.moveTo(target, navLit(target))
    }

    /** The bar's first layout: the pill appears on its name ([styleNav] moves it from then on). */
    private fun startNavPill() {
        val pill = launchPill ?: return
        if (pill.isStarted) return pill.relayout()
        val target = navTarget() ?: return
        pill.restOn(target, navLit(target))
        styleNav()
    }

    // ---------- the art, and what shows over it ----------

    /**
     * Shows [item]'s art across the screen, crossfading from the last title's: the old picture stays underneath until
     * the new one is in, so nothing flashes dark or soft. Art that's already here shows at once; otherwise it waits a
     * beat, so racing along a row doesn't start a download per card.
     */
    private fun showArt(item: Item, ready: (() -> Unit)? = null) {
        main.removeCallbacks(artTask)
        if (page.isBrowse && mode == Mode.BROWSE) return run { showWash(item); ready?.invoke() } // ChadFlix: a soft wash, not the art
        val settledBrowse = page.polishedRail && mode == Mode.BROWSE
        val libraryGrid = page.isGrid
        if (item.live && item.art == null && item.poster == null) return run { if (item.settled) clearArt(); ready?.invoke() }
        val (url, look) = backdropOf(item) ?: run { if (settledBrowse) resetArt(); return }
        if (url == art.tag) return run { ready?.invoke() }
        val cached = Images.cached(url, artW, look)
        if (settledBrowse && !cached) resetArt()
        artTask = Runnable {
            art.animate().cancel()
            // Racing along a row cancels fades midway: only a picture that's mostly in replaces the one behind,
            // otherwise the back keeps the last full picture and nothing flashes black.
            if (art.drawable != null && art.alpha > 0.5f) {
                artBack.setImageDrawable(art.drawable)
                artBack.scaleX = art.scaleX
                artBack.scaleY = art.scaleY
            }
            art.scaleX = 1f
            art.scaleY = 1f
            art.alpha = 0f
            Images.load(url, art, artW, urgent = true, look = look, failed = ready) {
                // Once the new art covers it, the old one lets go: otherwise the GPU paints a hidden full screen every frame.
                art.enter(if (settledBrowse) HOME_ART_MS else if (artBack.drawable == null) LIGHTS_MS else ART_MS).alpha(1f).withEndAction {
                    artBack.setImageDrawable(null)
                }.start()
                refrost()
                ready?.invoke()
            }
        }
        val delay = if (settledBrowse || libraryGrid) 0L else artDelay(held, cached, ready != null)
        if (delay == 0L) artTask.run() else main.postDelayed(artTask, delay)
    }

    /**
     * ChadFlix: Home's Soft Wash ([HomeStyle.wash]) in the art views Alder already has, crossfading as its art did. Only
     * once the remote rests on a title (WASH_WAIT), never while a D-pad is held or the rows slide: one tiny decode and one
     * crossfade per stop. A title with no backdrop (the Showing tile) keeps the wash there is. In steady state only one of
     * the two views holds a picture, so the screen gets one extra layer.
     */
    private var washOn = true
    private var ratingPick = "" // ChadFlix: Settings › Ratings, for the focused card's badge (read in onCreate and onResume)

    private fun showWash(item: Item) {
        if (!washOn) return // Settings › Background wash off: black, and nothing runs
        val url = item.art ?: return
        if (url == art.tag) return
        artTask = Runnable {
            if (held) return@Runnable // the landing card asks again on key-up
            if (slideAnim != null) return@Runnable run { main.postDelayed(artTask, HomeStyle.WASH_WAIT) }
            if (heroItem !== item || !page.isBrowse) return@Runnable
            art.animate().cancel()
            if (art.drawable != null && art.alpha > 0.5f) artBack.setImageDrawable(art.drawable)
            art.alpha = 0f
            Images.load(url, art, HomeStyle.WASH_W, look = HomeStyle.wash) {
                if (heroItem !== item || held) { art.tag = null; return@load } // moved on while it loaded: no stale wash
                art.enter(HOME_ART_MS).alpha(1f).withEndAction { artBack.setImageDrawable(null) }.start()
            }
        }
        main.postDelayed(artTask, HomeStyle.WASH_WAIT)
    }

    /**
     * What fills the screen behind [item]: its art; once it's certain there's none, a live channel's logo as a colour
     * wash, or else the poster (a poster cropped to the screen is blurry and half a face, so only as a last resort).
     */
    private fun backdropOf(item: Item): Pair<String, Images.Look>? = item.art?.let { it to shaded }
        ?: item.poster?.takeIf { item.settled }?.let { it to if (item.live) washed else shaded }

    /** A live channel with no pictures at all: the plain dark base, rather than the last title's art staying on. */
    private fun clearArt() {
        art.animate().cancel()
        art.tag = null
        artBack.setImageDrawable(null)
        art.exit(PAGE_MS).alpha(0f).withEndAction { if (art.tag == null) art.setImageDrawable(null) }.start()
    }

    private fun resetArt() {
        main.removeCallbacks(artTask)
        art.animate().cancel()
        art.tag = null
        art.alpha = 0f
        art.setImageDrawable(null)
        artBack.setImageDrawable(null)
        refrost()
    }

    /**
     * ChadFlix: IMDb's age rating (PG-13) for a card the remote is on or about to reach, when its details have none: once a
     * session per title, misses remembered ([askImdbCertificate]), off the main thread, so it is known by the time the card
     * is focused (it showed only after the title was opened once, tv5-second). Never added to a line already showing.
     */
    private fun askCertificate(item: Item) {
        if (!item.id.startsWith("tt") || knownCertificate(item.id) != null) return
        val m = metas[item.id]
        if (m == null) { // its details first: they may carry the rating themselves
            if (!item.certificateWaits) { item.certificateWaits = true; item.onFill += { askCertificate(item) } }
            return
        }
        if (m.certification == null) askImdbCertificate(item.id, certReads)
    }

    /** Gets [item]'s full-screen art ready ahead (fetching its details first if need be), so moving to it is instant. */
    private fun warm(item: Item) {
        askCertificate(item)
        if (page.isBrowse && mode == Mode.BROWSE) return fill(item) // ChadFlix: no art to fetch ahead, only the info line
        if (item.warming) return
        item.warming = true
        item.logo?.let { Images.prefetch(it, dp(LOGO_W)) }
        if (item.art != null) return Images.prefetch(item.art, artW, look = shaded)
        item.onFill += { backdropOf(item)?.let { (url, look) -> Images.prefetch(url, artW, look = look) }; item.logo?.let { Images.prefetch(it, dp(LOGO_W)) } }
        fill(item)
    }

    private fun pageRails() {
        // Destination navigation belongs to the incoming cards, never the retained posters.
        val hide = mode == Mode.CINEMA || (page.hasGenreShortcuts && pageHold.holding)
        scrollRail.visibility = if (hide || browseIndex != null) View.INVISIBLE else View.VISIBLE
        sideLayer?.visibility = if (hide) View.INVISIBLE else View.VISIBLE
    }

    /** What's on screen for the mode. */
    private fun chrome() {
        pageRails()
        val cinemaOn = mode == Mode.CINEMA
        val headerOn = !cinemaOn || header.hasFocus()
        header.animate().alpha(if (headerOn) 1f else 0f).setDuration(ENTER_MS).start()
        topShade.animate().alpha(if (headerOn) 1f else 0f).setDuration(ENTER_MS).start()
        // Lighter in the cinema (only its few words sit low on the left), full while browsing under the cards.
        browseInfo.animate().alpha(if (cinemaOn || heroItem == null) 0f else 1f).setDuration(ENTER_MS).start()
        cardCaption.alpha = if (cinemaOn || page.isGrid) 0f else 1f
        nextRowHint.alpha = if (cinemaOn || page.isGrid) 0f else 1f
        genreStrip.alpha = if (cinemaOn) 0f else 1f
        if (cinemaOn) {
            moreHint.exit(ENTER_MS).alpha(0f).start()
        }
        cinemaInfo.animate().alpha(if (cinemaOn && cinemaReady) 1f else 0f).setDuration(ENTER_MS).start()
        cinemaClock.animate().alpha(if (cinemaOn && !headerOn) 1f else 0f).setDuration(ENTER_MS).start()
        dots.animate().alpha(if (cinemaOn && cinemaReady && cinema.size > 1) 1f else 0f).setDuration(ENTER_MS).start()
    }

    // ---------- cinema ----------

    private fun stage(): View {
        cinemaName = text("", SERIF_HERO, serif = true).onArt().apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(520) }
        cinemaLogo = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_START; maxHeight = dp(LOGO_H); maxWidth = dp(LOGO_W) }
        cinemaLine = text("", SMALL, color = TEXT).onArt().apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(INFO_W) }
        cinemaPlay = pill(R.string.action_resume).apply {
            isFocusable = false
            setOnClickListener { cinema.getOrNull(cinemaAt)?.let(::play) }
        }
        cinemaInfo = column(Gravity.START,
            FrameLayout(this).apply { addView(cinemaName); addView(cinemaLogo) },
            cinemaLine.marginTop(12),
            cinemaPlay.marginTop(24),
        ).apply { alpha = 0f }
        // Page dots as tvOS draws them: small and quiet, the current one a short pill.
        dots = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; alpha = 0f }
        stage = FrameLayout(this).apply {
            addView(cinemaInfo, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { leftMargin = dp(PAD); bottomMargin = dp(64) })
            addView(dots, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(30) })
            cinemaClock = TextClock(context).apply {
                alpha = 0f
                format12Hour = "h:mm a"; format24Hour = "HH:mm"
                typeface = text("", SERIF_TITLE, serif = true).typeface
                textSize = SERIF_TITLE
                setTextColor(TEXT)
            }
            addView(cinemaClock, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(27); rightMargin = dp(PAD) })
            isFocusable = false
        }
        return stage
    }

    /** Cinema title [index]: its art, logo, where you are (episode, its name, time left) and Resume. */
    private fun showCinema(index: Int) {
        val item = cinema.getOrNull(index) ?: return
        val same = cinemaAt == index && cinemaReady && cinemaName.text.toString() == item.name
        cinemaAt = index
        fill(item)
        // A new title's words come in with its picture, once both its art and logo are here (or after a moment
        // without them), instead of the name, then the logo, then the art popping in one after another.
        val token = Any().also { cinemaToken = it }
        if (!same) { cinemaReady = false; chrome() }
        var waiting = 2
        fun part() {
            if (cinemaToken !== token || --waiting > 0 || cinemaReady) return
            cinemaReady = true
            chrome()
        }
        main.postDelayed({ if (cinemaToken === token && !cinemaReady && item.settled) { waiting = 1; part() } }, REVEAL_WAIT)
        cinemaName.text = item.name
        cinemaName.visibility = View.INVISIBLE
        if (!same) { cinemaLogo.setImageDrawable(null); cinemaLogo.tag = null }
        val logoUrl = item.logo
        if (logoUrl == null) { cinemaName.visibility = View.VISIBLE; part() }
        else Images.load(logoUrl, cinemaLogo, dp(LOGO_W), urgent = true, failed = { cinemaName.visibility = View.VISIBLE; part() }) { part() }
        cinemaLine.text = where(item)
        cinemaPlay.text = getString(if (item.resume) R.string.action_resume else R.string.action_play)
        dots.removeAllViews()
        cinema.indices.forEach { i ->
            dots.addView(View(this).apply { background = rounded(if (i == index) TUNGSTEN else TEXT_3, 3) },
                LinearLayout.LayoutParams(dp(if (i == index) 18 else 6), dp(6)).apply { marginStart = dp(if (i > 0) 8 else 0) })
        }
        if (item.art != null || item.settled) showArt(item) { part() } // else its details call this again
        cinema.getOrNull((index + 1) % cinema.size)?.let(::warm)
        main.removeCallbacks(advance)
        if (mode == Mode.CINEMA) main.postDelayed(advance, ADVANCE)
    }

    private fun enterCinema() {
        if (cinema.isEmpty() || mode == Mode.CINEMA) return
        preview?.stop()
        cancelBrowseHero()
        beforeCinema = currentFocus
        cinemaAt = 0
        cinemaAwake = false
        cinemaWakeKey = -1
        cinemaPlay.isFocusable = false
        mode = Mode.CINEMA
        stage.isFocusable = true
        stage.requestFocus()
        scroller.exit(PAGE_MS).translationY(dp(RISE).toFloat()).alpha(0f).withEndAction {
            if (mode == Mode.CINEMA) scroller.visibility = View.INVISIBLE
        }.start()
        chrome()
        showCinema(cinemaAt)
    }

    /** Wakes from the cinema to where the remote was; the card taking focus brings its own art back. */
    private fun enterBrowse() {
        mode = Mode.BROWSE
        if (page == Page.LIBRARY) resetArt()
        dimHome(false)
        main.removeCallbacks(advance)
        scroller.visibility = View.VISIBLE
        scroller.enter(PAGE_MS).translationY(0f).alpha(1f).start()
        chrome()
        val back = beforeCinema?.takeIf { it.isAttachedToWindow && it.isShown } ?: firstRow()?.let { it.cards[it.selected] }
        stage.isFocusable = false
        back?.requestFocus()
        heroItem?.let(::showHero) // a card taking focus does this itself; the top bar doesn't
    }

    // ---------- browse: the focused title, top left ----------

    /** Fixed boxes; the fitted advances position the clock pieces without changing layout parameters. */
    private inner class FactsLine : FrameLayout(this@MainActivity) {
        init { clipChildren = false } // each part's shadow runs past its own box; clipped, it showed as a faint rectangle
        val prefix = FactsPrefix(this@MainActivity).also { addView(it, LayoutParams(-1, factsH)) }
        val words = part(HomeStyle.INFO, false, TUNGSTEN and 0xCCFFFFFF.toInt())
        val clock = part(12.5f, true, TUNGSTEN)
        val clockMetrics by lazy { HomeStyle.ClockMetrics(this@MainActivity, words) }

        private fun part(size: Float, bold: Boolean, color: Int) =
            text("", size, bold = bold, color = color).onArt().apply {
                fontFeatureSettings = "tnum"
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                this@FactsLine.addView(this, FrameLayout.LayoutParams(-1, factsH))
            }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            clock.translationY = (prefix.baseline - clock.baseline).toFloat()
            words.translationY = (prefix.baseline - words.baseline).toFloat()
        }

        fun clearClock() {
            prefix.clearClip()
            if (words.text.isNotEmpty()) words.text = ""
            if (clock.text.isNotEmpty()) clock.text = ""
        }

        fun plain(value: String) {
            clearClock()
            prefix.plain(value)
        }
    }

    private fun setDefaultFacts(text: String) {
        pendingHeroFacts = null
        heroFacts.tag = null
        heroFacts.plain(text)
    }

    private fun factsRowParams(p: Page) = LinearLayout.LayoutParams(
        if (p.isBrowse) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
        if (p == Page.LETTERBOXD) maxOf(factsH, dp(18)) else factsH,
    ).apply { topMargin = dp(if (p.isGrid) 12 else 8) }

    private fun browseInfo(): View {
        heroName = text("", SERIF_HERO, serif = true).onArt().apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        // adjustViewBounds resets the scale type to FIT_CENTER, so FIT_START comes after it (logo on the margin).
        heroLogo = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_START; maxHeight = dp(55) }
        heroYear = text("", SERIF_TITLE * 0.65f, serif = true, color = TEXT_2).onArt().apply { visibility = View.GONE }
        heroFacts = FactsLine()
        // Small tags, as tall as the letters: SMALL's leading and font padding made them blocks twice the mock's.
        heroRatings = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        heroAbout = plotText("", BODY).onArt().apply { setLines(HomeStyle.PLOT_LINES); ellipsize = TextUtils.TruncateAt.END }
        heroResume = pill(R.string.action_resume).apply {
            setOnClickListener { heroItem?.let(::play) }
            onCardHold { heroItem?.let { play(it, pick = true) } }
        }
        // Only Resume: OK on any card already opens its title page. It shows only for a title in progress, which lives in
        // the first row, so Up from any other row goes straight to the row above.
        heroActions = LinearLayout(this).apply { clipChildren = false; visibility = View.GONE; addView(heroResume) }
        // No progress line here: the focused card already shows it, right below.
        browseInfo = column(Gravity.START,
            FrameLayout(this).apply {
                addView(heroName, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(heroLogo, LinearLayout.LayoutParams(-2, -2))
                    addView(heroYear, LinearLayout.LayoutParams(-2, -2))
                }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            },
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false // as in FactsLine
                addView(heroFacts, LinearLayout.LayoutParams(dp(HERO_W), factsH))
                addView(heroRatings)
                layoutParams = factsRowParams(page)
            },
            FrameLayout(this).apply { addView(heroAbout, FrameLayout.LayoutParams(-2, -2)); heroStory = this }.marginTop(2),
            heroActions.marginTop(16),
        ).apply {
            alpha = 0f
            setPadding(dp(FOCUS_ROOM), 0, dp(FOCUS_ROOM), 0)
            clipToPadding = false // the shadows at the left edge run into this room
            // Too tall for the art above the rows (a large font size, a two-line name): the description gives up lines
            // until the block clears the top bar's words (they end well above its 76 dp). showHero gives them back for
            // the next title.
            addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ ->
                if (page.isGrid) return@addOnLayoutChangeListener
                val minTop = if (genreStrip.visibility == View.VISIBLE) dp(HEADER_H + 44) else dp(HEADER_H - 12)
                nextHeroMaxLines(top, minTop, heroAbout.maxLines)?.let { next -> heroAbout.post { heroAbout.maxLines = next } }
            }
        }
        return browseInfo
    }

    /** The focused title: its art across the screen, and logo, facts (and time left) and description top left. */
    private fun showHero(item: Item) {
        if (page.isBrowse && (interruptedHold || held)) return
        if (item.feedCatalog != null || (page == Page.LIBRARY && HomeStyle.isTile(item.id))) return clearLibraryHero()
        val changed = heroItem !== item
        heroItem = item
        if (page == Page.LIBRARY) {
            val card = (currentFocus as? MediaCardView)?.takeIf { it.payload === item } ?: return
            val row = rows.firstOrNull { it.cards.getOrNull(it.selected) === card } ?: return
            val target = row.listFacts ?: return
            target.translationX = (row.selected * row.cardStep - row.scroller.scrollX).toFloat()
            // A Notify Me caption runs past its poster to the screen's margin ("Now Available • 1080p • 2026", tv4-notify);
            // the others keep the poster's width.
            val poster = target.tag as? Int ?: target.layoutParams.width.also { target.tag = it }
            val width = if (item.notify != null) android.view.ViewGroup.LayoutParams.WRAP_CONTENT else poster
            if (target.layoutParams.width != width) target.layoutParams = target.layoutParams.apply { this.width = width }
            target.maxWidth = if (item.notify == null) Int.MAX_VALUE
                else resources.displayMetrics.widthPixels - dp(PAD) - target.left - target.translationX.toInt()
            if (item.notify != null) {
                target.text = notifyFacts(item.notify)
                target.visibility = View.VISIBLE
            } else renderFilmFacts(item, metas[item.id], listCaption = target)
            return
        }
        if (page.isGrid) {
            // The year sits in the facts line below the title, with the genre, seasons and ratings.
            showHeroTitle(item, item.name, null)
            renderGridMetadata(item, requestLetterboxd = !changed && heroTask == null)
            browseInfo.animate().alpha(1f).setDuration(FOCUS_MS).start()
            main.post(::placeCaption)
            if (changed) {
                cancelBrowseHero()
                if (art.drawable == null) art.tag = null
                heroTask = Runnable {
                    heroTask = null
                    if (page.isGrid && heroItem === item && !isDestroyed) {
                        if (item.settled) renderGridMetadata(item, requestLetterboxd = true)
                        fill(item)
                        if (item.settled) showLibraryArt(item)
                    }
                }.also { main.postDelayed(it, HOME_HERO_WAIT) }
            } else if (heroTask == null) showLibraryArt(item)
            return
        }
        // ChadFlix: no art to wait for on the home pages, so the words switch in the same frame as the focus (what's known
        // now; details refine them in place). They used to wait HOME_HERO_WAIT (150 ms) for the art, then fade 220 ms.
        // Along a row they come in from 0.4 quickly; while the rows slide they stay hidden ([slideRows]).
        if (page.isBrowse) {
            heroTask?.let(main::removeCallbacks)
            heroTask = null
            renderHero(item)
            if (slideAnim != null) { browseInfo.animate().cancel(); browseInfo.alpha = 0f }
            else if (changed && mode == Mode.BROWSE) {
                browseInfo.animate().cancel()
                browseInfo.alpha = minOf(browseInfo.alpha, 0.4f)
                browseInfo.animate().alpha(1f).setDuration(INFO_STEP_MS).setInterpolator(EASE_OUT).start()
            }
        } else if (page.polishedRail && changed) {
            main.removeCallbacks(artTask)
            // Keep the last complete hero visible until the new focus settles.
            if (art.drawable == null) art.tag = null
            queueBrowseHero(item)
        } else if (heroTask == null) {
            renderHero(item)
        }
    }

    private fun showLibraryArt(item: Item) {
        if (backdropOf(item) != null) showArt(item)
        else if (item.settled) clearArt()
    }

    /** Discover's facts line: year or run, genre, seasons and ratings. */
    private fun renderGridMetadata(item: Item, requestLetterboxd: Boolean) {
        val meta = metas[item.id]
        // Before its details arrive, a Discover title shows what the catalog sent (year, genres, IMDb).
        val year = meta?.year ?: item.facts.firstOrNull { it.firstOrNull()?.isDigit() == true }
        val genre = meta?.genres?.firstOrNull()
            ?: item.facts.firstOrNull { it.firstOrNull()?.isDigit() == false && !it.startsWith("IMDb") }?.substringBefore(",")
        setDefaultFacts(factsLine(year, genre, seasonCount(item, meta)))
        renderHeroRatings(item, meta?.rating ?: item.facts.firstOrNull { it.startsWith("IMDb") }?.removePrefix("IMDb "), requestLetterboxd)
    }

    private fun seasonCount(item: Item, meta: Meta?): String? {
        if (item.seasonsMeta !== meta) {
            item.seasonsMeta = meta
            item.seasonsLabel = meta?.videos?.takeIf { hasEpisodes(item.type, it) }?.map { it.season }
                ?.filter { it > 0 }?.distinct()?.size?.takeIf { it > 0 }?.let { plural(R.plurals.seasons, it) }
        }
        return item.seasonsLabel
    }

    private fun cancelBrowseHero() {
        heroTask?.let(main::removeCallbacks)
        heroTask = null
        if (page.polishedRail && mode == Mode.BROWSE) browseInfo.animate().cancel()
    }

    private fun queueBrowseHero(item: Item) {
        cancelBrowseHero()
        heroTask = Runnable {
            if (heroItem === item && page.polishedRail && mode == Mode.BROWSE && !isDestroyed) {
                val cachedArt = backdropOf(item)?.let { (url, look) -> Images.cached(url, artW, look) } == true
                if (page.isBrowse || browseInfo.alpha == 0f || cachedArt || (art.drawable != null && backdropOf(item)?.first == art.tag)) {
                    heroTask = null
                    if (cachedArt && backdropOf(item)?.first != art.tag) browseInfo.alpha = 0f
                    renderHero(item)
                } else {
                    // Fade through the dark base so the new title never appears over the previous picture.
                    art.exit(HOME_ART_EXIT_MS).alpha(0f).start()
                    browseInfo.exit(HOME_ART_EXIT_MS).alpha(0f).withEndAction {
                        if (heroItem === item && page.polishedRail && mode == Mode.BROWSE && !isDestroyed) {
                            heroTask = null
                            renderHero(item)
                        }
                    }.start()
                }
            }
        }.also { main.postDelayed(it, HOME_HERO_WAIT) }
    }

    private fun showHeroTitle(item: Item, title: CharSequence, logoYear: String? = null) {
        val logoChanged = heroLogo.tag != item.logo
        heroName.text = title
        heroYear.text = logoYear.orEmpty()
        if (logoChanged || heroLogo.drawable == null) {
            heroName.visibility = View.VISIBLE
            heroLogo.visibility = View.GONE
            heroYear.visibility = View.GONE
            Images.load(item.logo, heroLogo, dp(LOGO_W)) {
                heroLogo.visibility = View.VISIBLE
                heroYear.visibility = if (logoYear != null) View.VISIBLE else View.GONE
                heroName.visibility = View.INVISIBLE
            }
        } else {
            heroYear.visibility = if (heroLogo.visibility == View.VISIBLE && logoYear != null) View.VISIBLE else View.GONE
        }
    }

    private var spoilEntry: JSONObject? = null // the last [renderHero] episode's spoil check: its library entry, id and answer
    private var spoilVideos: List<Video>? = null
    private var spoilVideo: String? = null
    private var spoilHidden = false
    private var hiddenStory: android.graphics.drawable.Drawable? = null // the bars over a hidden story, made once per width

    private fun renderHero(item: Item) {
        showArt(item) // ChadFlix: no art, title or logo on the home pages, only the info line under the row
        heroAbout.background = null
        heroAbout.contentDescription = null
        item.cover?.let { renderCover(item, it); return }
        val meta = metas[item.id]
        val name = item.activity?.name
        if (name == null) friendInitial?.visibility = View.GONE else {
            val initial = friendInitial ?: text("", 9f, bold = true, color = HomeStyle.WHITE).apply {
                gravity = Gravity.CENTER
                background = rounded(HomeStyle.AVATAR, 9)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                (heroFacts.parent as LinearLayout).addView(this, 0, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
                friendInitial = this
            }
            initial.text = letterboxdText.initial(name)
            initial.visibility = View.VISIBLE
        }
        val overview = if (item.id == CALENDAR_TILE) { bindCalendarFacts(item); null }
            else if (item.activity == null) renderFilmFacts(item, meta) else {
            val facts = letterboxdText.facts(item.activity)
            val date = facts.lastOrNull().takeIf { item.activity.day != null }
            bindFacts(item, facts, factsTiming(item, meta), listOfNotNull(date))
            null
        }
        scheduleRatings(item, meta)
        val showResume = false // ChadFlix: OK on the card opens the title page; no Resume between the rows
        heroActions.visibility = if (showResume) View.VISIBLE else View.GONE
        // ChadFlix: only the words change; the plot's box is a fixed 3 lines (4 on Movies and Shows: sizeRows), ending in "…".
        // ChadFlix: with Blur Episode Thumbnails on, an episode not started or watched keeps its story hidden, as in More Episodes.
        val hideStory = overview != null && Settings.blurThumbnails(this) && episode(item)?.let { ep ->
            val entry = libraryById[item.id]
            val videos = meta?.videos.orEmpty()
            // Worked out once per episode, watch history and episode list, not again on every focus move onto the card.
            if (spoilEntry !== entry || spoilVideos !== videos || spoilVideo != ep.id) {
                spoilEntry = entry; spoilVideos = videos; spoilVideo = ep.id
                spoilHidden = stillSpoils(true, entry, videos, ep.id)
            }
            spoilHidden
        } == true
        heroAbout.text = if (hideStory) null else item.activity?.review?.let { letterboxdText.review(it, item.about, heroAbout, dp(HERO_W)) }
            ?: overview ?: (if (item.canSave && item.activity == null) Plots.best(item.id, item.about) else null) ?: item.about
        if (hideStory) {
            val width = minOf(heroAbout.maxWidth, dp(HERO_W))
            heroAbout.background = hiddenStory?.takeIf { it.intrinsicWidth == width }
                ?: HomeStyle.hiddenStory(heroAbout, width, GLASS_EDGE).also { hiddenStory = it }
            heroAbout.contentDescription = getString(R.string.story_hidden)
        }
        if (mode == Mode.BROWSE && !page.isBrowse) browseInfo.enter(if (page.polishedRail) HOME_ART_MS else FOCUS_MS) // ChadFlix: showHero fades home's
            .alpha(if (homeDimmed && (page.isBrowse || page.isGrid)) 0.3f else 1f).start()
    }

    private fun factsTiming(item: Item, meta: Meta?): FactsTiming {
        // A Continue Watching card says its own time left and end: the line above it never repeats them (owner).
        if (HomeStyle.isTile(item.id) || item.live || !page.polishedRail || item.onContinue)
            return FactsTiming(0, 0)
        val entry = libraryById[item.id]
        val modified = entry?.text("_mtime")
        // The next aired episode can change at midnight even with identical metadata and history.
        val day = if (entry != null && hasEpisodes(item.type, meta?.videos)) {
            val now = System.currentTimeMillis()
            (now + factsZone.getOffset(now).coerceAtLeast(0)) / 86_400_000L
        } else 0L
        if (item.timingMeta === meta && item.timingEntry === entry && item.timingModified == modified && item.timingDay == day)
            item.timing?.let { return it }
        item.timingDay = day
        item.timingMeta = meta
        item.timingEntry = entry
        item.timingModified = modified
        item.nextCode = if (!hasEpisodes(item.type, meta?.videos)) null
            else HomeStyle.nextEpisode(entry, meta?.videos.orEmpty())?.let { episodeNumber(it.season, it.episode) }
        return HomeStyle.factsTiming(item.type, meta, entry).also { item.timing = it }
    }

    private fun renderFilmFacts(item: Item, meta: Meta?, listCaption: TextView? = null): String? {
        val timing = factsTiming(item, meta)
        val year = meta?.year ?: item.facts.firstOrNull { it.firstOrNull()?.isDigit() == true }
        // In a genre row the line names the title's other genre, never the row's own (owner).
        val genre = HomeStyle.visibleGenre(item.rowGenres, meta?.genres?.takeIf { it.isNotEmpty() }
            ?: item.facts.firstOrNull { it.firstOrNull()?.isDigit() == false && !it.startsWith("IMDb") }?.split(", ").orEmpty())
        val episodic = hasEpisodes(item.type, meta?.videos)
        val episode = episode(item)
        val card = (currentFocus as? MediaCardView)?.takeIf { it.payload === item }
        // A My Lists card shows its own runtime, so its label must not stand in for a saved time left.
        // A next episode not started keeps its runtime here: the card's "55m Left" is its whole length, not a saved spot.
        val durationFacts = factsDuration(timing, episode?.runtime ?: showLengthFor(episode?.season ?: episodeNumbers(item.videoId)?.first, meta?.runtime),
            card?.takeIf { listCaption == null && !(it.continueRow && item.nextEpisodePending) }?.leftLabel ?: item.timeLeft)
        val length = if (episodic) seasonCount(item, meta) else durationFacts.runtime
        // A show in progress describes its next episode, so the line names that episode rather than the show.
        val continuing = item.resumeAt > 0 || (item.nextEpisodePending && isEpisodeAired(episode?.released))
        val code = if (page == Page.LIBRARY && (!continuing || item.type == "other")) null else episodeLabel(item)
        if (listCaption != null) {
            val first = if (code != null) listOfNotNull(code, episode?.title?.takeIf { it.isNotBlank() && !it.equals("Episode ${episode.episode}", ignoreCase = true) }) else null
            // A film's year then genre with the facts' big dot (A-024); an episode's code and name keep the label dot.
            listCaption.text = first?.joinToString(DOT) ?: factsLine(year, genre)
            listCaption.visibility = View.VISIBLE
            // Partly watched: the time left. Unstarted: the runtime. Either ends now plus what remains.
            val remaining = timing.total - timing.offset
            card?.setTimeLeft(durationFacts.left ?: durationFacts.runtime,
                if (remaining > 0) remaining else HomeStyle.runtimeMs(durationFacts.runtime))
            return null
        }
        val factsList = mutableListOf<String>()
        val untimed = HomeStyle.untimedShowLine(code != null, episodic, timing)
        // The age rating: the add-on's, else IMDb's when this session already has it (asked ahead for the cards the remote
        // reaches, [askCertificate]; the title page; a trailer lookup). Nothing is asked here.
        val certification = meta?.certification ?: knownCertificate(item.id)
        if (code != null) {
            val untimedLength = durationFacts.runtime.takeIf { timing.total == 0L }
            factsList += listOfNotNull(code, episode?.title?.takeIf { it.isNotEmpty() }, untimedLength)
        }
        else {
            // A show with an episode in progress says which one "Ends at" is about, right before it.
            factsList += listOfNotNull(certification, year, genre, length, // the facts' one order (A-024 merge rule)
                item.nextCode.takeIf { episodic && !untimed && timing.total > 0 })
        }
        bindFacts(item, factsList, if (untimed) FactsTiming(0, 0) else timing,
            if (code == null) listOfNotNull(certification, year) else emptyList(),
            if (untimed) FactsDuration(null, null) else durationFacts)
        return episode?.overview?.takeIf { code != null && it.isNotBlank() }
    }

    private data class FactsBinding(val facts: List<String>, val timing: FactsTiming, val dropFirst: List<String>,
                                    val durationFacts: FactsDuration, val episodic: Boolean, val friend: Boolean, val width: Int, val pattern: String?) {
        var clock: ((Long) -> Long)? = null
    }

    private var pendingHeroFacts: (() -> Unit)? = null
    private var waitingForRail = false

    private fun railMoving(): Boolean {
        val card = currentFocus as? MediaCardView ?: return false
        return card.resizing || rows.any { it.active && it.rail.gliding }
    }

    // Existing glide/widen frames drive this check, including their final frame after cancellation.
    private val railReveal = object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (railMoving()) return true
            browseInfo.viewTreeObserver.removeOnPreDrawListener(this)
            waitingForRail = false
            revealRestedFacts()
            return true
        }
    }

    private fun revealRestedFacts() {
        val bind = pendingHeroFacts ?: return
        if (android.os.SystemClock.uptimeMillis() < restAt || slideAnim != null || held ||
            mode != Mode.BROWSE || !resumedNow || !hasWindowFocus()) return
        if (railMoving()) {
            if (!waitingForRail) {
                waitingForRail = true
                browseInfo.viewTreeObserver.addOnPreDrawListener(railReveal)
            }
            return
        }
        pendingHeroFacts = null
        bind()
    }

    private fun bindFacts(item: Item, facts: List<String>, timing: FactsTiming,
                          dropFirst: List<String>, durationFacts: FactsDuration = factsDuration(timing, null, item.timeLeft)) {
        val card = (currentFocus as? MediaCardView)?.takeIf { it.payload === item }
        val duration = timing.total - timing.offset
        val hidden = page.isBrowse && slideAnim != null
        val defer = hidden || (page.isBrowse && card != null && duration > 0 &&
            (android.os.SystemClock.uptimeMillis() < restAt || held || railMoving()))
        if (defer) {
            pendingHeroFacts = {
                if (heroItem === item && (hidden || currentFocus === card)) {
                    bindFacts(item, facts, timing, dropFirst, durationFacts)
                }
            }
            if (hidden) return // showInfo binds the latest line just before the panel becomes visible.
            armRest()
        } else pendingHeroFacts = null
        val timed = !defer && card != null && resumedNow && duration > 0
        val episodic = hasEpisodes(item.type, metas[item.id]?.videos)
        val width = dp(HERO_W - if (item.activity?.name != null) 24 else 0)
        val binding = FactsBinding(facts, timing, dropFirst, durationFacts, episodic, item.activity != null, width, clockPattern.takeIf { timed })
        val previous = heroFacts.tag as? FactsBinding
        if (binding == previous) {
            card?.factsClock = previous.clock
            return
        }
        heroFacts.tag = binding
        val left = durationFacts.left
        if (!timed) {
            card?.factsClock = null
            heroFacts.clearClock()
            val fields = (facts + listOfNotNull(left ?: durationFacts.runtime.takeIf { episodic && timing.total > 0 })).filter { it.isNotBlank() }
            heroFacts.prefix.bind(heroFacts.prefix.fitEnd(fields, width.toFloat()), false, heroFacts.prefix::measureField)
            return
        }
        val length = durationFacts.runtime.takeIf { episodic }
        binding.clock = HomeStyle.factsClock(heroFacts.clockMetrics, heroFacts.prefix, heroFacts.words, heroFacts.clock, facts, dropFirst, binding.friend, length, left, duration, width, clockPattern)
        card?.factsClock = binding.clock
    }

    private fun scheduleRatings(item: Item, meta: Meta?) {
        // ChadFlix: the ratings (views, and any MDBList request) only for the card the remote stops on: racing past films
        // with Letterboxd on would spend MDBList's daily requests. The words above switch at once.
        main.removeCallbacks(ratingsTask)
        if (ratingsItem !== item) heroRatings.removeAllViews() // another title's ratings go at once; the same title's stay
        if (!item.showRowRating || page == Page.LETTERBOXD) return
        ratingsTask = Runnable { if (heroItem === item) showRatings(item, meta) }
        if (page.isBrowse) main.postDelayed(ratingsTask, HOME_HERO_WAIT) else ratingsTask.run()
    }

    private var ratingsTask = Runnable {}
    private var ratingsItem: Item? = null // whose ratings show

    private fun showRatings(item: Item, meta: Meta?) {
        val rating = meta?.rating ?: item.facts.firstOrNull { it.startsWith("IMDb") }?.removePrefix("IMDb ")
        // Letterboxd comes from this session or the disk at once; a film never asked yet fills in when MDBList answers.
        // ChadFlix: on the home pages only "Letterboxd" asks MDBList (with "Both" the card's badge shows IMDb).
        val wantsLetterboxd = Settings.wantsLetterboxd(this, item.type, item.id) && (!page.isBrowse || ratingPick == "letterboxd")
        val letterboxdScore = if (wantsLetterboxd) knownLetterboxd(item.id) else null
        if (wantsLetterboxd && letterboxdScore == null) {
            val key = Settings.mdblistKey(this)
            background({ letterboxd(item.id, key) }) { r ->
                if (r.getOrNull() == null || mode != Mode.BROWSE) return@background
                if (page.isBrowse) rows.forEach { row -> row.cards.forEach { if (it.payload === item) row.rate(it, item, fade = true) } }
                else if (heroItem === item) showHero(item)
            }
        }
        // ChadFlix: on the home pages the rating sits on the card (its corner badge), not in the info line.
        if (page.isBrowse) { heroRatings.removeAllViews(); ratingsItem = item; return }
        val ratings = shownRatings(Settings.ratings(this), rating, letterboxdScore)
        heroRatings.removeAllViews()
        addRatings(heroRatings, ratings)
        HomeStyle.plainRatings(heroRatings)
        ratingsItem = item
    }

    private fun renderHeroRatings(item: Item, imdb: String?, requestLetterboxd: Boolean = true) {
        val wantsLetterboxd = Settings.wantsLetterboxd(this, item.type, item.id)
        val score = if (wantsLetterboxd) knownLetterboxd(item.id) else null
        if (requestLetterboxd && wantsLetterboxd && score == null) {
            val key = Settings.mdblistKey(this)
            background({ letterboxd(item.id, key) }) { r ->
                if (r.getOrNull() != null && heroItem === item && mode == Mode.BROWSE) showHero(item)
            }
        }
        val gridPage = page.isGrid
        val ratings = shownRatings(if (gridPage) "both" else Settings.ratings(this), imdb, score)
        heroRatings.removeAllViews()
        addRatings(
            heroRatings, ratings,
            tagSp = if (gridPage) 9.5f else SMALL,
            firstGap = if (gridPage && heroFacts.prefix.text.isEmpty()) 0 else 10,
        )
    }

    private fun showCaption(item: Item) {
        if (((currentFocus as? MediaCardView)?.payload as? Item) !== item) {
            cardCaption.visibility = View.GONE
            cardUnderline.visibility = View.INVISIBLE
            return
        }
        val meta = metas[item.id]
        val detail = if (page == Page.HOME) meta?.year ?: item.facts.firstOrNull { it.firstOrNull()?.isDigit() == true }
            else if (hasEpisodes(item.type, meta?.videos)) meta?.videos?.map { it.season }?.filter { it > 0 }?.distinct()?.size?.takeIf { it > 0 }
                ?.let { plural(R.plurals.seasons, it) }
            else meta?.runtime
        val captionText = item.timeLeft
            ?: getString(R.string.player_next_episode).takeIf { item.nextEpisodePending }
            ?: if (page == Page.HOME) null else listOfNotNull(item.name, detail).joinToString(HomeStyle.SEP)
        if (captionText == null) {
            cardCaption.visibility = View.GONE
            placeCaption()
            return
        }
        cardCaption.text = captionText
        cardCaption.setCompoundDrawablesRelative(null, null, null, null)
        cardCaption.visibility = View.VISIBLE
        placeCaption()
        cardCaption.post(::placeCaption)
    }

    private fun placeCaption() {
        val card = currentFocus as? MediaCardView ?: return
        val parent = cardCaption.parent as FrameLayout
        if (!card.isAttachedToWindow || !isInside(card, parent)) return
        captionAnchor.set(0, 0, card.width, card.height)
        parent.offsetDescendantRectToMyCoords(card, captionAnchor)
        cardUnderline.visibility = View.INVISIBLE
        if (page.isGrid && mode == Mode.BROWSE) {
            cardUnderline.translationX = captionAnchor.exactCenterX() - cardUnderline.width / 2f
            cardUnderline.translationY = captionAnchor.bottom + dp(6).toFloat()
            cardUnderline.visibility = View.VISIBLE
        }
        if (cardCaption.visibility != View.VISIBLE) return
        cardCaption.translationX = (captionAnchor.left - cardCaption.left)
            .coerceIn(0, (parent.width - 2 * dp(PAD) - cardCaption.width).coerceAtLeast(0)).toFloat()
        cardCaption.translationY = (captionAnchor.bottom + dp(12) - cardCaption.top).toFloat()
        clearHint()
    }

    /** The next row's name and the caption share one line: a long caption that reaches the name hides it. */
    private fun clearHint() {
        if (nextRowHint.text.isEmpty() || cardCaption.visibility != View.VISIBLE) return
        val captionEnd = cardCaption.x + cardCaption.width
        val sameLine = cardCaption.y < nextRowHint.bottom && cardCaption.y + cardCaption.height > nextRowHint.top
        nextRowHint.visibility = if (sameLine && captionEnd + dp(SECTION_GAP) > nextRowHint.left) View.INVISIBLE else View.VISIBLE
    }

    /** One quiet line for a title in progress: the episode and its name (or, for a film, its facts), then the time left. */
    private fun where(item: Item): String {
        val code = episodeLabel(item)
        val about = if (code != null) listOfNotNull(code, episode(item)?.title?.takeIf { it.isNotEmpty() }) else item.facts
        return factsLine(*about.toTypedArray(), item.timeLeft)
    }

    /** "Show · 2022 · Crime": the kind, the year and the first genre, nothing that needs reading twice. */
    private fun facts(item: Item): String {
        val year = item.facts.firstOrNull { it.firstOrNull()?.isDigit() == true }
        val genre = item.facts.firstOrNull { it.firstOrNull()?.isDigit() == false && !it.startsWith("IMDb") }?.substringBefore(",")
        val kind = when (item.type) { "series" -> getString(R.string.kind_show); "movie" -> getString(R.string.kind_movie); else -> item.type.replaceFirstChar { it.uppercase() } }
        return factsLine(kind, year, genre)
    }

    /** The episode Continue Watching points at, once the title's details are in. */
    private fun episode(item: Item) = item.videoId?.let { v -> metas[item.id]?.videos?.firstOrNull { it.id == v } }

    private fun episodeLabel(item: Item): String? {
        if (item.type == "movie" || item.live) return null
        return episode(item)?.let { episodeNumber(it.season, it.episode) }
            ?: episodeNumbers(item.videoId)?.let { (season, episode) -> episodeNumber(season, episode) }
    }

    // ---------- pages ----------

    /** ChadFlix: the focused card's story on [p] (four lines on Movies and Shows, three elsewhere) and the row heights that
     *  follow from it, so the two never disagree. Ints only: called on a page switch, never while scrolling. */
    private fun sizeRows(p: Page) {
        val long = p == Page.MOVIES || p == Page.SHOWS
        val factsWidth = if (p.isBrowse) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT
        heroFacts.layoutParams.let { if (it.width != factsWidth) { it.width = factsWidth; heroFacts.layoutParams = it } }
        heroFacts.prefix.layoutParams.let { if (it.width != factsWidth) { it.width = factsWidth; heroFacts.prefix.layoutParams = it } }
        heroAbout.setLines(if (long) HomeStyle.CATALOG_PLOT_LINES else HomeStyle.PLOT_LINES)
        rowBottom = dp(HomeStyle.INFO_ABOVE) + factsH + dp(2) + (if (long) catalogPlotH else plotH) + dp(HomeStyle.INFO_GAP)
        coverSlack = heroAbout.lineHeight * (HomeStyle.PLOT_LINES - 1)
        browseRowBlock = rowHeadH + rowBottom
        browseEndPad = browseRowH - browseRowBlock
        heroBottom = browseEndPad + dp(HomeStyle.INFO_GAP) // ChadFlix: the info block ends under the row
    }

    /** Opens [p] with saved answers and refreshes them in the background. */
    /**
     * The Calendar tab: the calendar's own page under the same top bar, opened over this one with no screen change, as
     * Search is ([ReleasesActivity] with "tab"). The page under it stays as it was; back here, the remote is on its name.
     */
    private fun openCalendar() {
        calendarOut = true
        if (resumedNow) OpenedListActivity.landing = null // left from this page, not from a list over it
        jump = false // OK on its name: Calendar takes the remote, not a row of this page later
        releasePreview()
        startActivity(calendarIntent().withBarCounts().putExtra("tab", true))
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
    private var calendarOut = false

    /** The calendar's way in on My Lists when neither the Calendar tab nor Movies' or Home's Coming This Week row is there (owner note 4). */
    private fun calendarShortcut() = !Settings.tabShown(this, "calendar") &&
        (!Settings.tabShown(this, "movies") || !HomeStyle.isOn(HomeStyle.rowsOn(this, "Movies"), HomeStyle.CALENDAR, true)) &&
        (!Settings.tabShown(this, "home") || HomeStyle.CALENDAR in Settings.hiddenRows(this))

    private fun showPage(p: Page) {
        if (p == Page.CALENDAR) return openCalendar()
        clearHolds()
        interruptedHold = false
        preview?.stop()
        val opened = android.os.SystemClock.uptimeMillis()
        cancelBrowseHero()
        // ChadFlix (A-004): another row page opened from the top bar keeps this one's rows (and wash) until its own are in.
        val leaving = page
        val hold = p != page && page.isBrowse && p.isBrowse && mode == Mode.BROWSE && header.hasFocus()
        // Movies and Shows lay out their info line alike: the last title's words stay, where they are, with its held rows.
        val keepWords = hold && leaving.hasGenreShortcuts && p.hasGenreShortcuts
        if (!hold) pageHold.swap(null) // any other opening clears a hold at once
        val artGoes = page.polishedRail || p.polishedRail || page.isGrid || p.isGrid
        if (artGoes && !hold) resetArt()
        dimHome(false)
        if (p != page) {
            if (page == Page.LETTERBOXD) {
                if (badgeDue == null) badgeDue = 0L // the pending row's answer will be discarded
                scheduleBadge()
                covers.clear()
                activityCatalog = null
                landingTag = null
                main.removeCallbacks(refilter)
                refilterDue = false
                activityTitle?.visibility = View.GONE
                header.visibility = View.VISIBLE
            }
            if (p == Page.LETTERBOXD) seenAtVisit = visitPrefs.getString("letterboxdSeen:${profile.id}", null)
            genre = null // a genre belongs to the page it was picked on
            jumpTo = null
            genreStrip.removeAllViews()
            genreChips.clear()
        }
        if (page == Page.LIBRARY && p != page) {
            NotifyChecks.cancel()
            readNotify()
        }
        notifyHome = null
        continueSlot = null
        listRowsSlot = null
        page = p
        browseIndex?.cancel()
        browseIndex = null
        main.removeCallbacks(sideRefresh)
        sideLayer?.removeAllViews()
        navigation = if (p.hasGenreShortcuts) HomeStyle.navigation(this, p.label) else HomeStyle.Navigation.CLASSIC
        if (navigation != HomeStyle.Navigation.CLASSIC) sideLayer?.let { layer -> // rail-pages: the rail where the row dots were, the rows beside it
            val w = resources.displayMetrics.widthPixels
            browseIndex = BrowseIndex<Row>(this, 142 * w / 1920, resources.displayMetrics.heightPixels, scroller) { it.cards.firstOrNull() }.apply {
                addTo(layer)
                follow = ::sideFollow
                go = { r -> r.focusFirst() }
                toNav = { navItems[page]?.requestFocus(); slideRows(0); heroTop.run() }
                onOpen = { on ->
                    // A row's name is wider than the Index over it and would stick out beside it: the names go with the page's words.
                    // Clipped away rather than faded or hidden: the row's own focus and peek set its alpha and visibility.
                    for (i in 0 until rows.size) rows[i].headingView.clipBounds = if (on) android.graphics.Rect() else null
                    if (on) { // the trailer stops (it starts again after a rest on the card), the words go with it
                        fetchTitleSoon(null)
                        browseInfo.animate().cancel()
                        browseInfo.alpha = 0f
                    } else { showInfo(); main.post(sideRefresh) }
                }
            }
        }
        val previousShift = sideShift
        sideShift = browseIndex?.let { it.side.contentX - dp(HomeStyle.INSET) } ?: 0
        val grid = p.isGrid
        scrollRail.layoutParams = (scrollRail.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.LEFT or (if (grid) Gravity.TOP else Gravity.CENTER_VERTICAL)
            topMargin = if (grid) dp(102) else 0
        }
        val gridTop = GRID_TOP + 40
        if (grid) listPosterWidth = libraryPosterWidth()
        scroller.layoutParams = (scroller.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = if (grid) dp(gridTop) else browseRowTop
            height = resources.displayMetrics.heightPixels - topMargin
        }
        sizeRows(p)
        val endPad = when {
            grid || p == Page.LIBRARY -> 0 // My Lists scrolls itself
            else -> browseEndPad + if (p == Page.LETTERBOXD) coverSlack else 0 // Popular still rises to the top
        }
        content.setPadding(0, 0, 0, endPad)
        browseInfo.visibility = if (p == Page.LIBRARY) View.GONE else View.VISIBLE
        // ChadFlix: the last page's info line goes at once. Fading out (~240 ms) it was already moved to the new page's
        // spot below (translationX 0, or Discover's top), so the old words jumped left and lingered there.
        browseInfo.animate().cancel()
        if (!keepWords) browseInfo.alpha = 0f
        browseInfo.layoutParams = (browseInfo.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = dp((if (grid) PAD else HomeStyle.INSET) - FOCUS_ROOM) + sideShift
            gravity = if (grid) Gravity.TOP else Gravity.BOTTOM
            topMargin = if (grid) dp(GRID_HERO_TOP + 12) else 0
            bottomMargin = if (grid) 0 else heroBottom
            width = if (grid) artW - dp(2 * (PAD - FOCUS_ROOM)) else dp(HERO_W + 2 * FOCUS_ROOM)
        }
        val titleSize = if (grid) SERIF_TITLE else SERIF_HERO
        heroName.textSize = titleSize
        val heroLeading = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            LEADING.getValue(titleSize), resources.displayMetrics)
        heroName.setLineSpacing(heroLeading - heroName.paint.getFontMetricsInt(null), 1f)
        heroName.maxLines = 2
        heroLogo.maxHeight = dp(if (grid) 46 else 55)
        heroLogo.maxWidth = dp(if (grid) 280 else Int.MAX_VALUE)
        browseInfo.getChildAt(0).layoutParams = LinearLayout.LayoutParams(if (grid) -1 else -2, -2)
        browseInfo.getChildAt(0).visibility = if (grid) View.VISIBLE else View.GONE // ChadFlix: no title on the home pages
        if (!keepWords) { // [pageSwapped]'s heroTop places the new title's words
            browseInfo.translationX = 0f
            browseInfo.translationY = 0f
        }
        friendInitial?.visibility = View.GONE
        browseInfo.getChildAt(1).layoutParams = factsRowParams(p)
        for (i in 1 until browseInfo.childCount) {
            browseInfo.getChildAt(i).visibility = if (!grid || i == 1) View.VISIBLE else View.GONE
        }
        // ChadFlix: never Resume between the rows (renderFilm hides it too). Left shown here, a page that opens on a tile
        // (no hero drawn, e.g. back from All Activity) kept an invisible Resume that Up from the first row focused.
        heroActions.visibility = View.GONE
        heroAbout.maxWidth = if (p == Page.HOME) dp(HOME_SYNOPSIS_W) else if (p.hasGenreShortcuts) dp(HERO_W) else Int.MAX_VALUE
        wideRow = false
        librarySlot = null
        myLists?.leaving()
        myLists = null
        lbxLists = null // read again on the next visit (Sync Now reads them now)
        listShade.visibility = if (grid || p == Page.LIBRARY) View.VISIBLE else View.GONE
        // The focused title's art shows behind its name and details, then darkens fully before the posters start.
        // Carry the Index base under the header too. My Lists itself starts below the bar.
        listShade.background = if (p == Page.LIBRARY) android.graphics.drawable.ColorDrawable(Screen.BASE)
        else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x800E0C0A.toInt(), 0xD90E0C0A.toInt(), 0xF20E0C0A.toInt(), 0xF50E0C0A.toInt()))
        val g = ++generation
        continuePending = false
        firstSectionPending = false
        catalogsPending = false
        holdLowerRows = true
        deferredRows.clear()
        main.removeCallbacks(releaseRows)
        loadMoreSections = null
        restoreCatalogFocus = null
        refreshActivity = null
        refreshAddons = null
        rebuildRows = null
        showingChanged.clear()
        main.removeCallbacks(focusTop)
        main.removeCallbacks(heroTop)
        refreshLibrary = null
        backLibrary = null
        touched = false
        arrangeTabs()
        styleNav()
        if (hold && !holdPage(artGoes)) { // nothing on screen to keep: cleared at once, as before
            if (artGoes) resetArt()
            browseInfo.alpha = 0f
        } else if (keepWords) {
            // Cancel just the margin change, including successive switches in one hold. Row.pin places the new words.
            browseInfo.translationX += previousShift - sideShift
        }
        content.removeAllViews()
        clearProblem()
        rows.forEach { r -> if (r !in heldRows) r.cards.forEach { it.unload() } }
        rows.clear()
        plannedRailSections = null
        extraRailRows = 0
        railRows = emptyList()
        scrollRail.posterInGutter(false)
        scrollRail.showRow(0, 0, false, false)
        browseAnchor = null
        returnedToNotices = false
        genreStrip.animate().cancel()
        genreStrip.alpha = 1f
        genreStrip.isFillViewport = grid
        genreStrip.visibility = if (p.isCatalog) View.INVISIBLE else if (grid) View.VISIBLE else View.GONE
        if (p == Page.DISCOVER) { genreStrip.removeAllViews(); genreChips.clear(); discoverChips.clear() }
        else if (!p.isCatalog) { genreStrip.removeAllViews(); genreChips.clear() }
        cardCaption.visibility = View.GONE
        cardUnderline.visibility = View.INVISIBLE
        nextRowHint.visibility = View.GONE
        moreHint.alpha = 0f
        lastHiddenRows = Settings.hiddenRows(this)
        lastHomeRows = HomeStyle.signature(this, p.label)
        if (p == Page.HOME) { lastFeaturedHome = Settings.featuredHome(this); cinema = emptyList() } // other pages keep Home's, so the screensaver works there too
        lastHideWatched = Watched.hiding
        focusedSomething = false
        // The last page's title goes with it; an empty page (no library yet, no catalogs) shows none.
        heroItem = null
        pendingHeroFacts = null
        if (waitingForRail) {
            browseInfo.viewTreeObserver.removeOnPreDrawListener(railReveal)
            waitingForRail = false
        }
        slideAnim.also { slideAnim = null }?.cancel()
        scroller.scrollTo(0, 0)
        mode = Mode.BROWSE
        main.removeCallbacks(advance)
        scroller.visibility = View.VISIBLE
        scroller.translationY = 0f
        scroller.alpha = 1f
        stage.isFocusable = false
        chrome()
        measureFirstRow(g, opened)
        val key = profile.authKey

        // Keep cached rows visible if a refresh fails.
        var failure: Any? = null // this load's failure, while it stands
        var fromAddons = false // it was the add-ons', so their answer takes it away
        var tellCatalogs: () -> Unit = {} // a catalog's own failure, told once the page's is gone
        fun failedToLoad(error: Throwable) {
            forgetIfSessionGone(error, "page ${p.label}")
            if (failure != null || isFinishing) return
            val reason = failureOf(error)
            FailureLog.record(FailureLog.Operation.CATALOG, reason)
            val message = failureMessage(if (p == Page.HOME || p == Page.LIBRARY || grid) R.string.library_load_failed else R.string.home_unreachable, reason)
            val token = Any()
            failure = token
            myLists?.failed = true
            continueSlot?.takeIf { it.parent == null }?.let { content.addView(it, 0) }
            openingSettled(continueToo = true) // nothing more to wait for: the message shows at once
            // Once what is kept on the TV is drawn: that decides between the banner and the card. My Lists: the highlight
            // then waits on Filter for the answer.
            content.post { if (failure === token && g == generation) problemOnPage(message) { showPage(page); myLists?.enter() } }
        }
        fun clearFailure() {
            val stood = failure != null
            if (stood) clearProblem()
            retriedAlone = false
            myLists?.failed = false
            failure = null
            if (stood) tellCatalogs()
        }
        fun pageFailed() = failure != null // catalogStatus has a parameter of the same name

        if (p == Page.HOME || p == Page.LIBRARY || p.hasGenreShortcuts) { // ChadFlix: Continue Watching tops Movies and Shows too
            val savedLists = p == Page.LIBRARY
            val moved = p.hasGenreShortcuts && HomeStyle.rowOrder(this, p.label).indexOf(HomeStyle.CONTINUE) > 0
            val slot = if (moved) FrameLayout(this) else slot()
            // Movies and Shows (owner 2026-12-19): Continue Watching is a row Customize Home turns off or moves ([continueBefore]).
            continueSlot = slot.takeIf { p.hasGenreShortcuts }
            val continueOn = !p.hasGenreShortcuts || HomeStyle.isOn(HomeStyle.rowsOn(this, p.label), HomeStyle.CONTINUE, p == Page.MOVIES)
            if ((p == Page.HOME || p == Page.MOVIES) && (notifyList?.unread ?: 0) > 0) { // design C 4: Movies too
                notifyHome = slot()
                drawNotifyHome()
            }
            listRowsSlot = if (p.hasGenreShortcuts) slot() else null
            pinnedEntries.clear()
            listRowsShown = null
            drawListRows()
            if (savedLists) {
                librarySlot = slot
                if (library.isEmpty()) showLibrary(slot) // local lists remain usable while the library loads or is offline
                // Opened straight on My Lists, no tab was pressed and the page itself has the remote, which draws nothing:
                // Filter takes it. A remote that is already somewhere stays there.
                content.post {
                    if (g == generation && window.decorView.findFocus().let { it == null || it === scroller }) myLists?.enter()
                }
            }
            var shown: String? = null // what's on screen, to tell whether the fresh library changed anything
            var fresh = false
            fun show(prepared: HomeLibrary, force: Boolean = false) {
                val (list, cw, metadata) = prepared
                val now = System.currentTimeMillis()
                metadata.forEach { (id, resolved) ->
                    cacheMeta(id, resolved.meta, preservedMetaTimestamp(resolved.fresh, metaFetchedAt[id], now))
                }
                val what = (if (!savedLists) cw else list).joinToString {
                    val state = it.state
                    "${it.optString("_id")}:${it.optString("_mtime")}:${it.optBoolean("removed")}:${state.optLong("timeOffset")}:${state.optLong("duration")}:${state.text("video_id")}"
                }
                library = list
                if (!savedLists) fillBackdropsLater(cw)
                // Saved copies wait once the remote is in use; Stremio's own answer always goes in (focus stays on
                // its title below), or a stale disk copy could hide a show for the whole visit.
                if (what == shown || (shown != null && touched && !force)) return
                val firstShow = shown == null
                shown = what
                if (!savedLists) continuingIds = prepared.continuingIds
                // The remote was on one of these titles: it stays on that title wherever it moved (watched: to the front).
                val inSlot = currentFocus?.let { isInside(it, slot) } == true
                val was = if (inSlot) currentFocus?.tag else null
                if (!inSlot) heroItem?.let(::showHero)
                if (!savedLists) Profiles.active(this)?.let { me ->
                    val syncGeneration = WatchNext.currentGeneration()
                    background({ WatchNext.sync(applicationContext, me.authKey, cw, me.pin != null, syncGeneration) }) {}
                }
                clearLibrarySlot(slot)
                if (!savedLists) {
                    val items = cw.filter { p == Page.HOME || (it.optString("type") == "movie") == (p == Page.MOVIES) }.map(::libraryItem)
                    if (items.isNotEmpty() && continueOn) {
                        slot.addView(row(getString(R.string.row_continue), items.take(initialRowCards(false)), later(items), continueRow = true).view)
                        android.util.Log.d("Alder", "page ${p.label}: Continue in ${android.os.SystemClock.uptimeMillis() - opened} ms")
                        startCinema(items.take(CINEMA_MAX))
                    } else if (inSlot && firstRow() == null) {
                        cancelBrowseHero()
                        heroItem = null
                        browseInfo.alpha = 0f
                        resetArt()
                    }
                } else {
                    showLibrary(slot)
                }
                pinnedEntries.remove("liked")
                if (!savedLists) drawListRows() // Liked Movies and Shows come with the library
                if (inSlot && !savedLists) {
                    val cards = rows.firstOrNull { isInside(it.view, slot) }?.cards
                    val after = cards?.getOrNull(minOf(removedAt.also { removedAt = -1 }, cards.lastIndex))
                    quietCard = after?.takeIf { was?.let { slot.findViewWithTag<View>(it) } == null }
                    val target = was?.let { slot.findViewWithTag<View>(it) } ?: after ?: cards?.firstOrNull()
                    if (target?.requestFocus() != true && firstRow()?.focusFirst() != true) navItems[page]?.requestFocus()
                }
                // Continue came in after a quicker row below took the first focus: the remote starts on Continue.
                else if (!savedLists && firstShow && !touched && focusedSomething && scroller.hasFocus() && content.indexOfChild(slot) == 0)
                    rows.firstOrNull { isInside(it.view, slot) }?.focusFirst()
            }
            val remembered = library.takeIf { it.isNotEmpty() }
            continuePending = !savedLists // a page held for the swap waits for this saved answer ([newPageReady])
            if (savedLists && remembered != null) show(HomeLibrary(remembered))
            else {
                val known = if (savedLists) emptyMap() else metas.toMap()
                val knownFetchedAt = if (savedLists) emptyMap() else metaFetchedAt.toMap()
                background({
                    (Stremio.savedLibrary(key) ?: remembered)?.let { prepareLibrary(it, known, knownFetchedAt, key, savedLists, offline = true) }
                }, cacheReads) { r ->
                    if (g != generation) return@background
                    if (!fresh) r.getOrNull()?.let { show(it) }
                    continuePending = false
                    pageNews()
                }
            }
            var libraryRequest = 0
            fun ask() {
                val request = ++libraryRequest
                val known = if (savedLists) emptyMap() else metas.toMap()
                val knownFetchedAt = if (savedLists) emptyMap() else metaFetchedAt.toMap()
                background({ prepareLibrary(Stremio.library(key), known, knownFetchedAt, key, savedLists) }) { result ->
                    if (g != generation || request != libraryRequest) return@background
                    continuePending = false
                    pageNews()
                    result.fold({
                        fresh = true
                        clearFailure()
                        show(it, force = true)
                        if (savedLists) NotifyChecks.startEpisodes(this, profile, it.list)
                    }) { fromAddons = false; failedToLoad(it) }
                }
            }
            ask()
            refreshLibrary = ::ask
            // A-025: back from the player, Continue Watching comes from the saved copy (it holds the player's progress) before
            // the screen fades in, so the card never shows the old time; Stremio's answer follows as before.
            if (!savedLists) backLibrary = {
                holdDraw { release ->
                    val known = metas.toMap()
                    val knownFetchedAt = metaFetchedAt.toMap()
                    background({ Stremio.savedLibrary(key)?.let { prepareLibrary(it, known, knownFetchedAt, key, false, offline = true) } },
                        cacheReads) { r ->
                        if (g == generation) r.getOrNull()?.let { show(it, force = true) }
                        release()
                        if (g == generation) ask()
                    }
                }
            }
        } else if (p == Page.SERVICES || p == Page.LETTERBOXD) {
            var refreshNumber = 0
            refreshLibrary = {
                val request = ++refreshNumber
                fun current() = g == generation && request == refreshNumber
                val known = if (p == Page.SERVICES) metas.toMap() else emptyMap()
                val previous = continuingIds
                fun prepare(items: List<JSONObject>) = if (p != Page.SERVICES) HomeLibrary(items) else
                    HomeLibrary(items, servicesContinuing(items, known, previous))
                fun showLibrary(prepared: HomeLibrary) {
                    library = prepared.list
                    if (p == Page.SERVICES) continuingIds = prepared.continuingIds
                    heroItem?.let(::showHero)
                }
                background({ Stremio.savedLibrary(key)?.let(::prepare) }, cacheReads) { cached ->
                    if (current()) {
                        cached.getOrNull()?.let(::showLibrary)
                        background({ prepare(Stremio.library(key)) }) { fresh ->
                            if (current()) fresh.onSuccess(::showLibrary)
                        }
                    }
                }
            }
            refreshLibrary?.invoke()
        } else if (p == Page.DISCOVER && library.isEmpty()) {
            // Discover can be the start tab, without a Home library read before its first posters.
            background({ Stremio.savedLibrary(key) }, cacheReads) { cached ->
                if (g == generation) cached.getOrNull()?.let(::indexShows)
            }
        }
        if (p == Page.LIBRARY || p == Page.DISCOVER) {
            if (p == Page.LIBRARY && resumedNow && notifyList?.films?.isNotEmpty() == true) NotifyChecks.start(this)
            if (p == Page.DISCOVER) showDiscover(g)
            return
        }
        // A held page waits for the first catalog row ([newPageReady]): a lower one answering first must not swap in alone.
        firstSectionPending = true
        catalogsPending = true

        val catalogSlots = linkedMapOf<String, FrameLayout>()
        val coverHosts = mutableListOf<LinearLayout>() // Letterboxd: the cover rails above Friends Activity's row, then below it
        var catalogBuild = 0
        // ChadFlix: one day per tab visit for genre rows' pages and answers, so a rebuild after midnight keeps the rows in
        // place; other days' answers go.
        val today = localEpochDay()
        val foreignVotes = Settings.foreignVotes(this)
        answers.keys.removeAll { k -> k.split('\u0000').getOrNull(2)?.let { turnsDaily(it) && it.substringAfterLast('@', "$today") != "$today" } == true }
        var noCatalogs: View? = null
        val catalogFailures = linkedMapOf<String, Failure>()
        val failedAddons = linkedMapOf<String, String>() // row key to the add-on whose catalog failed
        var builtFrom: List<Pair<String, String>>? = null
        // The card names the add-ons that failed and what went wrong, so the viewer knows which one to fix in Stremio.
        fun catalogMessage(): String? {
            if (catalogFailures.isEmpty()) return null
            val reason = catalogFailures.values.distinct().singleOrNull() ?: Failure.OTHER
            val names = failedAddons.values.filter { it.isNotBlank() }.distinct().joinToString(", ")
            if (names.isEmpty()) return failureMessage(R.string.catalog_incomplete, reason)
            return failureMessage(getString(R.string.catalog_addon_failed, names), reason)
        }
        fun catalogStatus(key: String, failure: Failure?, addon: String? = null) {
            val oldMessage = catalogMessage()
            val previous = if (failure == null) catalogFailures.remove(key) else catalogFailures.put(key, failure)
            if (failure == null || addon == null) failedAddons.remove(key) else failedAddons[key] = addon
            if (previous == failure && oldMessage == catalogMessage()) return
            if (failure != null) FailureLog.record(FailureLog.Operation.CATALOG, failure)
            else if (previous != null) FailureLog.record(FailureLog.Operation.CATALOG, previous, recovered = true)
            val message = catalogMessage()
            if (message == oldMessage) return
            if (pageFailed()) return // the page's own failure is the one message; its Try Again reloads these too
            if (message == null) { clearProblem(); retriedAlone = false }
            else tellCatalogs()
        }
        tellCatalogs = {
            catalogMessage()?.let { problemOnPage(it, failedAddons.values.filter { name -> name.isNotBlank() }.distinct().size) { showPage(p) } }
        }
        fun build(addons: List<Addon>) {
            if (g != generation) return
            val migrated = HomeStyle.migrateHiddenRows(getSharedPreferences("settings", MODE_PRIVATE), profile.id, addons.isNotEmpty()) {
                val shelves = addons.flatMap { it.catalogs }.mapNotNull { c -> shelf(c)?.let { c to it } }.sortedBy { it.second.rank }
                val pages = shelves.groupBy { it.second.page }.mapValues { (page, rows) -> sections(page, rows).map { it.first } }
                val featured = if (Settings.featuredHome(this)) sections(Page.HOME, shelves.filter { it.second.rank <= 2 }, true).map { it.first } else emptyList()
                val known = listOf(Page.MOVIES, Page.SHOWS, Page.SERVICES).associate { tab ->
                    tab.label to HomeStyle.knownRows(this, tab.label, tab == Page.MOVIES) + pages[tab].orEmpty()
                }
                known to (pages.filterKeys { !it.hasGenreShortcuts }.values.flatten() + featured).toSet()
            }
            if (migrated) {
                lastHiddenRows = Settings.hiddenRows(this)
                lastHomeRows = HomeStyle.signature(this, p.label)
            }
            showLiveTab(addons)
            if (p == Page.LETTERBOXD && addons.none { Stremboxd.installed(it.id) }) {
                showPage(Page.MOVIES.takeIf { Settings.tabShown(this@MainActivity, "movies") } ?: Page.HOME)
                return
            }
            val ids = addons.map { it.id to it.transportUrl }
            if (builtFrom == ids) return
            builtFrom = ids
            val build = ++catalogBuild
            loadMoreSections = null
            val oldSlots = catalogSlots.toMutableMap()
            val focusedRow = rows.firstOrNull { it.view.hasFocus() && (it.view.parent in oldSlots.values || it.view.parent in coverHosts) }
            val focused = currentFocus as? MediaCardView
            val focusedTag = focused?.tag?.takeIf { focusedRow != null }
            val focusedCover = (focused?.payload as? Item)?.cover
            catalogSlots.clear()
            noCatalogs?.let(content::removeView)
            noCatalogs = null
            if (catalogFailures.isNotEmpty() && !pageFailed()) clearProblem()
            catalogFailures.clear()
            failedAddons.clear()
            val featuredHome = p == Page.HOME && Settings.featuredHome(this@MainActivity)
            // Each catalog on its page under a plain name, personal rows first; the sort keeps the addons' order within a rank.
            val letterboxd = p == Page.LETTERBOXD
            val available = activityCatalog?.let(::listOf) ?: addons.flatMap { it.catalogs }
            val shelves = if (letterboxd) LetterboxdLanding.enabled(available, HomeStyle.rowsOn(this, p.label), HomeStyle.rowOrder(this, p.label))
                .map { c -> c to Shelf(p, LetterboxdLanding.name(c.id)?.let(::getString) ?: c.name, 0) }
            else available.mapNotNull { c ->
                shelf(c)?.takeIf { it.page == p || (featuredHome && (it.page == Page.MOVIES || it.page == Page.SHOWS) && it.rank <= 2) }?.let { c to it }
            }.sortedBy { it.second.rank }
            val catalogs = shelves.map { it.first }
            // ChadFlix: Home has Movies' Coming This Week row too (after Continue Watching and Notify Me), hidden like its other rows.
            val homeCalendar = p == Page.HOME && HomeStyle.CALENDAR !in Settings.hiddenRows(this@MainActivity)
            if (catalogs.isEmpty() && !p.hasGenreShortcuts && p != Page.SERVICES && !homeCalendar) { // ChadFlix: Movies and Shows have their genre rows
                val none = when (p) {
                    Page.HOME -> R.string.home_no_picks
                    Page.MOVIES -> R.string.page_no_movie_catalogs
                    Page.LETTERBOXD -> R.string.lbx_empty
                    Page.LIVE -> R.string.page_no_live_catalogs
                    else -> R.string.page_no_show_catalogs
                }
                // Home holds only Continue and Watchly's picks, so a new account sees nothing there without a word.
                noCatalogs = emptyState(none).apply {
                    setPadding(dp(PAD), 0, dp(PAD), 0)
                    content.addView(this)
                }
            }
            val genres = catalogGenres(catalogs.flatMap { it.genres }.map { if (p.hasGenreShortcuts) genreLabel(it) else it })
            val hiddenRows = Settings.hiddenRows(this@MainActivity)
            // ChadFlix: Movies and Shows are TMDb genre rows, then the add-on rows, which stay off until Customize Home
            // turns them on; rows that are off are never built or fetched. Customize Home sets the order.
            val movie = p == Page.MOVIES
            val services = p == Page.SERVICES // ChadFlix: the Services tab: one row of shows per streaming service
            fun rowContinuingIds() = if (p.hasGenreShortcuts || services) continuingIds else emptySet()
            val allGenres = listOf(HomeStyle.ALL_GENRES, HomeStyle.rowName(this@MainActivity, HomeStyle.ALL_GENRES)) // an add-on row of that name gives way
            val candidates = if (services) HomeStyle.platforms.mapIndexed { i, platform ->
                    Triple(platform.name, emptyList<Pair<Addon.Catalog, Shelf>>(), HomeStyle.platformSource(this@MainActivity, p.label, i, false) as String?)
                } else if (!p.hasGenreShortcuts) (if (homeCalendar) listOf(Triple(HomeStyle.CALENDAR, emptyList<Pair<Addon.Catalog, Shelf>>(), null as String?))
                    else emptyList()) + sections(p, shelves, featuredHome).filterNot { homeCalendar && it.first == HomeStyle.CALENDAR } else
                // ChadFlix: All Genres first (after Continue Watching), then the genres, Anime and the add-on rows
                listOf(Triple(HomeStyle.ALL_GENRES, emptyList<Pair<Addon.Catalog, Shelf>>(), HomeStyle.allGenresSource(this@MainActivity, p.label) as String?)) +
                (if (movie) listOf(Triple(HomeStyle.CALENDAR, emptyList<Pair<Addon.Catalog, Shelf>>(), null)) else emptyList()) +
                HomeStyle.genreRows(movie).map { (id, name) ->
                    Triple(name, emptyList<Pair<Addon.Catalog, Shelf>>(), HomeStyle.genreSource(this@MainActivity, p.label, id) as String?)
                } + Triple(HomeStyle.ANIME, emptyList<Pair<Addon.Catalog, Shelf>>(), HomeStyle.animeSource(this@MainActivity, p.label, movie) as String?) +
                    sections(p, shelves, featuredHome).filterNot { s ->
                        HomeStyle.genreRows(movie).any { it.second.equals(s.first, true) } || s.first.equals(HomeStyle.ANIME, true) ||
                            (movie && s.first == HomeStyle.CALENDAR) || allGenres.any { it.equals(s.first, true) }
                    }
            if (p.hasGenreShortcuts || services) HomeStyle.rememberRows(this@MainActivity, p.label, candidates.map { it.first })
            val rowsOn = HomeStyle.rowsOn(this@MainActivity, p.label)
            // Letterboxd: Friends Activity's slot is built first; the cover hosts around it place it in the saved order.
            val sections = if (p == Page.LETTERBOXD) candidates.sortedBy { !LetterboxdLanding.friends(it.second[0].first.id) } else HomeStyle.ordered(this@MainActivity, p.label, movie, candidates.filter {
                if (p.hasGenreShortcuts || services) HomeStyle.isOn(rowsOn, it.first, movie, services) else it.first !in hiddenRows
            }) { it.first }
            if (activityCatalog != null && sections.isEmpty()) { openActivityFeed(null); return }
            if (sections.isEmpty()) openingSettled()
            // Continue Watching's place among the sections (Movies, Shows): 0 first, as it was built; sections.size last.
            val continueBefore = if (p.hasGenreShortcuts) HomeStyle.ordered(this@MainActivity, p.label, movie,
                listOf(HomeStyle.CONTINUE) + sections.map { it.first }) { it }.indexOf(HomeStyle.CONTINUE) else 0
            if (continueBefore == 0) continueSlot?.takeIf { it.parent == null }?.let { content.addView(it, 0) }
            fun placeContinue(i: Int, at: View) {
                val cw = continueSlot ?: return
                val before = when {
                    continueBefore <= 0 -> return
                    i == continueBefore -> true
                    continueBefore >= sections.size && i == sections.lastIndex -> false
                    else -> return
                }
                val had = cw.findFocus()
                content.removeView(cw)
                content.addView(cw, content.indexOfChild(at) + if (before) 0 else 1)
                had?.requestFocus()
            }
            coverHosts.forEach { old ->
                rows.filter { isInside(it.view, old) }.forEach { r -> r.cards.forEach { it.unload() }; rows.remove(r) }
                content.removeView(old)
            }
            coverHosts.clear()
            val coverItems = if (p == Page.LETTERBOXD && activityCatalog == null) {
                covers.values.forEach { it.card = null }
                repeat(2) { coverHosts += LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
                buildCoverRows(coverHosts, catalogs, focusedCover)
            } else emptyMap()
            val planRail = p.hasGenreShortcuts || services || (letterboxd && activityCatalog == null)
            plannedRailSections = if (planRail) sections.count { section ->
                section.second.singleOrNull()?.first !in coverItems
            } else null
            railRowsChanged = true
            val initialSections = maxOf(nextCatalogSection(sections.size, 0), minOf(oldSlots.size, sections.size))
            val genreNames = (if (p.isCatalog) sections.take(initialSections).map { it.first }.filter { name -> genres.any { it.equals(name, true) } }
                else emptyList()).toMutableList()
            val genreResults = mutableMapOf<String, Boolean>()
            if (p.isCatalog && !p.hasGenreShortcuts && genreNames.isEmpty()) {
                showGenreChips(emptyList())
                genreStrip.visibility = View.VISIBLE
            }
            // Keep request and view work bounded even when an account has many catalogs.
            // Per catalog: cached content counts immediately; an empty cache waits for its fresh answer.
            val lbxOutcomes = if (letterboxd) mutableMapOf<Int, Pair<Boolean, Failure?>>() else null
            var batchPending = 0
            fun buildSection(i: Int) {
                val section = sections[i]
                val (title, sources, picked) = section
                if (p.isCatalog && genres.any { it.equals(title, true) } && title !in genreNames) genreNames += title
                val rowCatalogs = sources.map { it.first }
                val rowGenres = when {
                    letterboxd -> emptySet()
                    picked?.startsWith(HomeStyle.TMDB) == true -> HomeStyle.rowGenres(movie, picked)
                    services -> emptySet()
                    else -> HomeStyle.rowGenreNames(listOf(title))
                }
                // ChadFlix: unavailable or watched films are left out as the row is built ([leftOut]); a film in theaters whose
                // verdict comes later leaves a discovery row on screen ([Row.leave]); lists the owner or friends keep on Letterboxd, and personal add-ons' own lists (Trakt History,
                // Collection; not their picks or trending: [ownList]), show everything (their cards are marked instead: makeCard).
                val ownLists = letterboxd || (rowCatalogs.isNotEmpty() && rowCatalogs.all { ownList(it.addon.personal, it.addon.id, shelf(it)?.rank, it.id, it.name) })
                val tmdbRow = picked?.startsWith(HomeStyle.TMDB) == true
                val catalog = rowCatalogs.singleOrNull()
                val coverItem = if (letterboxd) coverItems[catalog] else null
                val friends = letterboxd && catalog != null && LetterboxdLanding.friends(catalog.id)
                val genreFallback = p.hasGenreShortcuts && picked != null
                // ChadFlix: a TMDb genre row's answers are kept for the day only, so its page turns at midnight ([rowPage]).
                val source = if (tmdbRow && title != HomeStyle.ANIME) "$picked/$foreignVotes" else picked
                val key = catalogAnswerKey(p.label, title, if (turnsDaily(picked)) "$source@$today" else source, rowCatalogs.map { c ->
                    "${c.addon.transportUrl}/${c.type}/${c.id}"
                })
                // ChadFlix: a genre row keeps its slot when its Showing list changes; only its answers are per list.
                val slotKey = if (picked?.startsWith(HomeStyle.TMDB) == true) catalogAnswerKey(p.label, title, HomeStyle.slotSource(picked), emptyList()) else key
                val reused = oldSlots.remove(slotKey)
                val slot = (reused ?: slot()).also { catalogSlots[slotKey] = it }
                placeContinue(i, slot)
                if ((movie || homeCalendar) && title == HomeStyle.CALENDAR) {
                    if (slot.childCount == 0) {
                        val add = {
                            if (g == generation && build == catalogBuild) {
                                val calendar = calendarRow()
                                slot.addView(calendar.view)
                                if (!catalogsPending) calendar.calendarPreview() // a later batch
                            }
                        }
                        if (i > 0 && firstSectionPending) deferredRows.add(add) else add()
                    }
                    if (i == 0) { firstSectionPending = false; releaseLowerRows(); pageNews() }
                    if (--batchPending == 0) {
                        if (catalogsPending) openingSettled()
                        main.post { loadMoreSections?.invoke() }
                    }
                    return
                }
                val kept = answers[key]
                val sourceAnswers = arrayOfNulls<Pair<List<Meta>, Boolean>>(rowCatalogs.size)
                val failures = arrayOfNulls<Failure>(rowCatalogs.size)
                var completed = 0
                var reported = false
                var drawnFeed: List<Meta>? = null
                var pickRedraw = false // All Activity: the next draw is a filter pick's ([rebuildRows])
                var rowVersion = 0
                var countedInPlan = true
                lateinit var onAnswer: (Result<List<Pair<List<Meta>, Boolean>>>) -> Unit
                onAnswer = onAnswer@{ answer ->
                    if (g != generation || build != catalogBuild) return@onAnswer
                    val version = ++rowVersion
                    val results = answer.getOrNull() ?: emptyList()
                    val films = results.flatMap { it.first }.filterNot { isAddonMessage(it.name) }
                    val entries = if (friends) films else films.distinctBy { it.id }
                    val expired = letterboxd && entries.any { Stremboxd.expired(it.id) }
                    val unseen = if (friends) FriendsBadge.unseen(entries, seenAtVisit) else emptySet()
                    // One snapshot per answer and its later pages. A library refresh leaves drawn rows alone.
                    val continuing = rowContinuingIds()
                    fun catalogItems(metas: List<Meta>, unseen: Set<String> = emptySet()) = metas.also(CinemaOnly::note).let { all ->
                        if (tmdbRow) tmdbRowItems(all, { HomeStyle.isTile(it.id) }, { HomeStyle.isMore(it.id) },
                            { leftOutOfRow(it, continuing) }, HomeStyle.ownerPicked(picked.orEmpty(), movie))
                        else all.filterNot { leftOutOfRow(it, continuing, ownLists) }
                    }.map { meta -> metaItem(meta, rowGenres, unseen.isNotEmpty() && FriendsBadge.key(meta) in unseen) }
                    val items = if (coverItem != null) emptyList() else catalogItems(entries, unseen)
                    if (p == Page.HOME && cinema.isEmpty() && items.isNotEmpty()) startCinema(items.take(CINEMA_MAX))
                    if (completed == rowCatalogs.size && !reported) {
                        reported = true
                        batchPending--
                        if (batchPending == 0) main.post { loadMoreSections?.invoke() }
                        // The page's first rows have answered (a row added here is added below, before any frame).
                        if (i == 0 && firstSectionPending) { firstSectionPending = false; releaseLowerRows(); pageNews() }
                        if (batchPending == 0 && catalogsPending) openingSettled()
                    }
                    if (coverItem != null) {
                        if (results.isNotEmpty()) updateCover(coverItem, entries, expired, failures.firstOrNull())
                        return@onAnswer
                    }
                    if (friends && activityCatalog != null) {
                        val feed = results.firstOrNull()?.first
                        if (results.isEmpty() && slot.childCount > 0) return@onAnswer
                        // A redraw asked for by a pick always draws; only a refresh or a rebuild waits for the remote.
                        if (slot.childCount > 0 && !pickRedraw && (touched && slot.hasFocus() || items.isNotEmpty() && feed === drawnFeed)) return@onAnswer
                        pickRedraw = false
                        drawnFeed = feed
                        val focused = currentFocus?.takeIf { isInside(it, slot) }?.tag
                        val removed = rows.filter { isInside(it.view, slot) }
                        removed.forEach { r -> r.cards.forEach { it.unload() }; rows.remove(r) }
                        slot.removeAllViews()
                        feedFriends = items.mapNotNull { it.activity?.name }.distinct()
                        if (items.isNotEmpty()) {
                            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                            slot.addView(column)
                            val dayRows = LetterboxdLanding.activityRows(items, Stremboxd.visitDay(System.currentTimeMillis()),
                                pickedFriends, pickedActions) { it.activity }
                            // The top day row starts with Home's Showing tile (design B): the actions, and the friends if any.
                            val tileSub = friendsShown()
                            val tile = Item(HomeStyle.tileId("activity"), "list", "", null, null, null, "",
                                emptyList(), null, 0f, false)
                            dayRows.forEachIndexed { at, (day, films) ->
                                    val index = if (focused == null) -1 else films.indexOfFirst { it.cardTag == focused }
                                    val shown = if (at == 0) listOf(tile) + films else films
                                    column.addView(row(getString(day), shown.take(maxOf(initialRowCards(false), index + 1 + shown.size - films.size)),
                                        later(shown), tileLabel = actionsShown().takeIf { at == 0 }, tileSub = tileSub).view)
                                }
                            if (dayRows.isEmpty()) { // design B's empty result: the tile alone, a quiet line beside it
                                val alone = row("", listOf(tile), tileLabel = actionsShown(), tileSub = tileSub)
                                column.addView(FrameLayout(this).apply {
                                    addView(alone.view)
                                    addView(emptyState(R.string.discover_empty), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL).apply {
                                        leftMargin = dp(HomeStyle.INSET + CARD_W + 2 * HomeStyle.CARD_GAP)
                                    })
                                })
                            }
                            val heroTag = heroItem?.cardTag // each answer makes new Items: compare by tag
                            if (rows.none { r -> r.items.any { it.cardTag == heroTag } }) clearLibraryHero() // its film was filtered out
                            if (focused != null) {
                                focusedSomething = true
                                main.removeCallbacks(focusTop)
                                if (column.findViewWithTag<View>(focused)?.requestFocus() != true) firstRow()?.focusFirst()
                            }
                            return@onAnswer
                        }
                        if (removed.any { heroItem in it.items }) clearLibraryHero()
                        updateNextRow()
                    }
                    if (completed == rowCatalogs.size && title in genreNames) {
                        // ChadFlix: a failed Showing pick that kept the old row still has titles
                        genreResults[title] = items.isNotEmpty() || rows.any { it.title == title && it.view.parent === slot }
                        // Resolve empty rows before showing chips; off-screen row views arrive later.
                        val readyGenres = if (p.hasGenreShortcuts) genreNames.filter { genreResults[it] == true }
                            else settledGenres(genreNames, genreResults)
                        readyGenres?.takeIf { !p.hasGenreShortcuts || it.isNotEmpty() &&
                            genreChips.keys.filterNotNull() != it }?.let { ready ->
                            val wasVisible = genreStrip.visibility == View.VISIBLE
                            showGenreChips(ready)
                            rows.firstOrNull { row -> currentFocus?.let { isInside(it, row.view) } == true }
                                ?.title?.let(::markChip)
                            genreStrip.visibility = View.VISIBLE
                            if (!wasVisible) {
                                genreStrip.alpha = 0f
                                genreStrip.enter(QUICK_MS).alpha(1f).start()
                            }
                        }
                    }
                    // The rest of the first page first, then the addon's next pages when it takes `skip`.
                    // shortcut: genre rows use each source's first page; add genre-aware paging if those rows feel short.
                    // One catalogue that pages goes the same way as several: `skip` counts what the add-on sent, not what shows.
                    val more: ((Int) -> List<Item>)? = if (rowCatalogs.size == 1 && !(rowCatalogs[0].pages && picked == null)) {
                        later(items)
                    } else {
                        val all = items.toMutableList()
                        val counts = results.map { it.first.size }.toMutableList()
                        val exhausted = BooleanArray(rowCatalogs.size)
                        val nextPage: (Int) -> List<Item> = { from ->
                            if (from >= all.size && picked == null) for (j in rowCatalogs.indices) {
                                val catalog = rowCatalogs[j]
                                // A page left empty by [leftOut] (all watched, say) asks for the next, a few at most.
                                var asked = 0
                                while (catalog.pages && !exhausted[j] && all.size <= from && asked++ < 5) {
                                    val next = catalog.addon.catalog(catalog, counts[j])
                                    counts[j] += next.size
                                    exhausted[j] = next.isEmpty()
                                    val known = all.map { it.id }.toSet()
                                    all += catalogItems(next.filter { it.id !in known && !isAddonMessage(it.name) }.distinctBy { it.id })
                                }
                                if (all.size > from) break
                            }
                            all.drop(from).take(PAGE)
                        }
                        nextPage
                    }
                    // Build nearby rows first, spacing the others within this small batch across frames.
                    fun add() {
                        if (g != generation || build != catalogBuild || version != rowVersion) return
                        // Opened from the bar, rows below wait for the first one: one peeking in under Continue Watching
                        // would otherwise show, then be pushed down when the first answers (at most SwapHold.LIMIT_MS).
                        if (i > 0 && holdLowerRows && firstSectionPending && header.hasFocus()) {
                            if (deferredRows.isEmpty()) main.postDelayed(releaseRows, SwapHold.LIMIT_MS)
                            deferredRows += ::add
                            return
                        }
                        if (letterboxd && items.isEmpty()) {
                            rows.firstOrNull { it.view.parent === slot }?.let { old ->
                                if (old.view.hasFocus()) { old.pendingUpdate = ::add; return }
                                old.cards.forEach { it.unload() }
                                rows.remove(old)
                                updateNextRow()
                                if (heroItem in old.items) { clearLibraryHero(); heroTop.run() }
                            }
                            val notice = when {
                                expired -> getString(R.string.lbx_expired)
                                failures[0] != null -> getString(R.string.lbx_unavailable, title)
                                else -> null
                            }
                            if (slot.childCount > 0) slot.removeAllViews()
                            if (notice != null) {
                                slot.addView(emptyState(notice).apply {
                                    includeFontPadding = false
                                    setPadding(dp(HomeStyle.INSET), 0, dp(HomeStyle.INSET), dp(10))
                                })
                            }
                        } else if (letterboxd && slot.getChildAt(0) is TextView) slot.removeAllViews()
                        if (planRail && (items.isNotEmpty() || completed == rowCatalogs.size)) {
                            val reachable = items.isNotEmpty() || rows.any { it.view.parent === slot }
                            if (reachable != countedInPlan) {
                                countedInPlan = reachable
                                plannedRailSections = requireNotNull(plannedRailSections) + if (reachable) 1 else -1
                                updateRailPosition()
                            }
                        }
                        if (items.isEmpty()) { if (completed == rowCatalogs.size) main.post { loadMoreSections?.invoke() }; return }
                        val old = rows.firstOrNull { it.view.parent === slot }
                        if (old != null && showingChanged.remove("${p.label}:$title") != null) { // ChadFlix: the new list replaces the row, focus and all
                            val made = row(title, items.take(initialRowCards(false)), more).also { it.discovery = !ownLists }
                            leaveBuilt(made)
                            slot.addView(made.view)
                            if (old.view.hasFocus()) made.cards.firstOrNull()?.requestFocus() // back on its tile
                            old.cards.forEach { card -> card.unload() }
                            rows.remove(old)
                            slot.removeView(old.view)
                            return
                        }
                        if (old != null && reused != null && old.pendingUpdate == null && results == kept && old.turned == CinemaOnly.turned) return
                        if (old?.view?.hasFocus() == true) { old.pendingUpdate = ::add; return }
                        old?.let { it.cards.forEach { card -> card.unload() }; rows.remove(it); slot.removeAllViews() }
                        val restoreIndex = if (focusedTag != null && title == focusedRow?.title &&
                            (focused.isAttachedToWindow || restoreCatalogFocus != null))
                            items.indexOfFirst { it.cardTag == focusedTag } else -1
                        val initial = maxOf(initialRowCards(p == Page.LIVE), restoreIndex + 1)
                        val made = if (friends && catalog != null) {
                            // The tile's grey count ("21 This Week"), nothing when the add-on sends no dates (design 1B).
                            val week = LetterboxdLanding.thisWeek(items, Stremboxd.visitDay(System.currentTimeMillis())) { it.activity?.day }
                            val count = week?.takeIf { it > 0 }?.let { "%d %s".format(it, getString(R.string.lbx_this_week)) }.orEmpty()
                            val all = listOf(Item(HomeStyle.tileId(catalog.id), "list", "", null,
                                null, null, count, emptyList(), null, 0f, false, feedCatalog = catalog)) + items
                            row(getString(R.string.lbx_friends), all.take(initial), later(all), tileLabel = getString(R.string.lbx_all_activity))
                                .also {
                                    it.friendsFeed = entries
                                    it.setHeading(friendsHeading(R.string.lbx_friends, unseen.size))
                                }
                        } else row(title, items.take(maxOf(initial, old?.items?.size ?: initial)), more, wide = (p == Page.LIVE))
                            .also { it.discovery = !ownLists }
                        leaveBuilt(made)
                        slot.addView(made.view)
                        if (friends) restoreLandingFocus()
                        restoreCatalogFocus?.invoke()
                        updateNextRow()
                        if (jumpTo == title) { jumpTo = null; made.view.post { made.focusFirst() } }
                    }
                    if (i < 2) add() else main.postDelayed(::add, (i % 4) * ROW_STAGGER)
                    // Nothing to continue: the cinema shows the first catalog's top titles instead.
                    main.post(::updateImages)
                }
                // Answers already read this session (or warmed from disk) build the row at once: switching to a page
                // doesn't wait for the thread pool behind the last page's refreshes. A disk answer (true) refreshes
                // once; after that the row is marked done for the session.
                fun update(redraw: Boolean = true) {
                    val current = sourceAnswers.map { it ?: (emptyList<Meta>() to true) }
                    val failed = failures.indexOfFirst { it != null }
                    val failure = failures.getOrNull(failed)
                    val hasData = if (letterboxd) current.any { source -> source.first.any { !isAddonMessage(it.name) } }
                        else current.any { it.first.isNotEmpty() }
                    if (failure != null || (letterboxd && !hasData)) answers.remove(key)
                    else if (hasData) answers[key] = current
                    if (lbxOutcomes == null) catalogStatus(key, failure, rowCatalogs.getOrNull(failed)?.addon?.name)
                    else {
                        if (hasData || failure != null || !current.first().second) lbxOutcomes[i] = hasData to failure
                        val empty = lbxOutcomes.size == sections.size && lbxOutcomes.values.none { it.first }
                        val wholeTab = if (empty) lbxOutcomes.values.firstNotNullOfOrNull { it.second } else null
                        catalogStatus("letterboxd", wholeTab, rowCatalogs.first().addon.name)
                        if (empty && wholeTab == null && coverItems.isEmpty() && noCatalogs == null) {
                            noCatalogs = emptyState(R.string.lbx_no_films).also {
                                it.setPadding(dp(HomeStyle.INSET), 0, dp(HomeStyle.INSET), 0)
                                content.addView(it, 0)
                            }
                        } else if (!empty || wholeTab != null) {
                            noCatalogs?.let(content::removeView)
                            noCatalogs = null
                        }
                        coverHosts.forEach { it.visibility = if (wholeTab == null) View.VISIBLE else View.GONE }
                        railRowsChanged = true
                        if (wholeTab != null) catalogSlots.values.forEach { it.visibility = View.GONE }
                        else if (slot.visibility == View.GONE) catalogSlots.values.forEach { it.visibility = View.VISIBLE }
                    }
                    if (redraw) onAnswer(Result.success(current))
                }
                fun refresh(index: Int, first: Boolean = false, retry: Boolean = letterboxd) {
                    val catalog = rowCatalogs[index]
                    val option = if (genreFallback) genreOption(catalog.genres, picked!!) else picked
                    val previous = if (letterboxd) sourceAnswers[index]?.first else null
                    val continuing = rowContinuingIds()
                    var freshFriends: List<Meta>? = null
                    background({
                        if (letterboxd && g != generation) return@background emptyList()
                        var items = catalog.addon.catalog(catalog, option, if (letterboxd) 20_000 else CATALOG_WAIT, freshOnly = friends)
                        if (friends) freshFriends = items
                        // ChadFlix: a first page all left out ([leftOutOfRow]) asks for the next few, as the row's
                        // paging does, so the row isn't dropped while its catalogue has films to show. Only when a real film was
                        // left out (a page of add-on messages asks nothing more); a failed page keeps what arrived.
                        var asked = 0
                        if (!ownLists && option == null && catalog.pages && rowCatalogs.size == 1)
                            while (items.any { !isAddonMessage(it.name) } && items.all { leftOutOfRow(it, continuing) || isAddonMessage(it.name) } && asked++ < 5) {
                                val next = runCatching { catalog.addon.catalog(catalog, items.size) }.getOrNull()
                                if (next.isNullOrEmpty()) break
                                items = items + next
                            }
                        if (previous != null && (items.isEmpty() && previous.any { !Stremboxd.expired(it.id) } || previous.size == items.size &&
                                items.indices.all { items[it].sameCatalogItem(previous[it]) }))
                            previous else items
                    }, if (letterboxd) letterboxdCatalogs else pool) { fresh ->
                        if (g != generation || build != catalogBuild) return@background
                        if (friends && sameBadgeSource(catalog)) {
                            badgeDue = SystemClock.elapsedRealtime() + BADGE_INTERVAL
                            scheduleBadge()
                            freshFriends?.takeIf { it.isNotEmpty() }?.let { friendCount(it) }
                        }
                        if (first) completed++
                        if (retry && fresh.isFailure) {
                            main.postDelayed({ if (g == generation && build == catalogBuild && !isDestroyed) refresh(index, retry = false) }, 10_000)
                            if (first) onAnswer(Result.success(emptyList())) // let other sections load while this one waits
                            return@background
                        }
                        failures[index] = fresh.exceptionOrNull()?.let(::failureOf)
                        fresh.getOrNull()?.let { sourceAnswers[index] = it to false }
                        update(redraw = previous.isNullOrEmpty() || fresh.getOrNull()?.let { it !== previous } == true ||
                            friends && activityCatalog != null && sourceAnswers[index]?.first !== drawnFeed)
                    }
                }
                if (friends && activityCatalog != null) {
                    refreshActivity = { refresh(0) }
                    // A filter pick redraws from the answer in hand: no request, no new build (design 1B).
                    // Before the first answer there is nothing to redraw; that answer draws with the picks then set.
                    rebuildRows = { if (sourceAnswers[0] != null) { pickRedraw = true; update() } }
                }
                if (picked?.startsWith(HomeStyle.TMDB) == true) { // ChadFlix: a TMDb row, kept for the day (genre) or session (platform)
                    if (kept != null) return onAnswer(Result.success(kept))
                    val continuing = continuingIds
                    background({ HomeStyle.genreTitles(continuing, movie, picked, today, foreignVotes) }, HomeStyle.rowPool) { r ->
                        // Kept even if the page moved on; a row whose titles mostly lacked IMDb ids is asked again next time.
                        r.getOrNull()?.takeIf { it.second }?.let { answers[key] = listOf(it.first to false) }
                        if (g != generation || build != catalogBuild) return@background
                        if (noFilms(r.getOrNull()?.first.orEmpty(), { HomeStyle.isTile(it.id) }, { leftOutOfRow(it, continuingIds) })) showingChanged.remove("${p.label}:$title")?.let { (rowKey, was) ->
                            // the new choice failed: the old row stays,
                            HomeStyle.restoreChoice(this@MainActivity, p.label, rowKey, was)
                            // The row's Showing menu, if it's still open, shows the choice put back (on its Genre line).
                            if (showingFor == "${p.label}:$title" && showingDialog?.isShowing == true) {
                                showingDialog?.dismiss()
                                rows.firstOrNull { it.title == title }?.let { showingMenu(it, GENRE_LINE) }
                            }
                            return@background onAnswer(Result.success(emptyList())) // focus and all (nothing to add)
                        }
                        onAnswer(r.map { listOf(it.first to false) })
                    }
                    return
                }
                if (kept != null && kept.size == rowCatalogs.size) {
                    kept.forEachIndexed { index, answer -> sourceAnswers[index] = answer }
                    completed = rowCatalogs.size
                    update()
                    rowCatalogs.indices.filter { kept[it].second || letterboxd }.forEach { refresh(it) }
                } else if (genreFallback) {
                    fun accept(answer: List<Pair<List<Meta>, Boolean>>) {
                        if (g != generation || build != catalogBuild) return
                        answer.forEachIndexed { index, result -> sourceAnswers[index] = result }
                        completed = rowCatalogs.size
                        update()
                    }
                    fun firstGenre(read: (Addon.Catalog, String) -> List<Meta>): Pair<List<Pair<List<Meta>, Boolean>>, Failure?> {
                        val results = MutableList(rowCatalogs.size) { emptyList<Meta>() to false }
                        var failure: Failure? = null
                        for ((index, catalog) in rowCatalogs.withIndex()) {
                            val option = genreOption(catalog.genres, picked!!) ?: continue
                            val items = runCatching { read(catalog, option) }.getOrElse {
                                if (failure == null) failure = failureOf(it)
                                emptyList()
                            }
                                .filterNot { isAddonMessage(it.name) }
                            if (items.isNotEmpty()) {
                                results[index] = items to false
                                break
                            }
                        }
                        return results to failure
                    }
                    background({ firstGenre { catalog, option -> catalog.addon.savedCatalog(catalog, option).orEmpty() } }, cacheReads) { answer ->
                        if (g != generation || build != catalogBuild) return@background
                        val saved = answer.getOrNull()?.first.orEmpty()
                        if (saved.any { it.first.isNotEmpty() }) accept(saved.map { it.first to it.first.isNotEmpty() })
                        background({ firstGenre { catalog, option -> catalog.addon.catalog(catalog, option, CATALOG_WAIT) } }) { result ->
                            if (g != generation || build != catalogBuild) return@background
                            val (fresh, failure) = result.getOrElse { emptyList<Pair<List<Meta>, Boolean>>() to failureOf(it) }
                            failures[0] = failure
                            if (saved.none { it.first.isNotEmpty() } || fresh.any { it.first.isNotEmpty() }) accept(fresh)
                            else update()
                        }
                    }
                } else rowCatalogs.forEachIndexed { index, catalog ->
                    background({ catalog.addon.savedCatalog(catalog, picked) }, cacheReads) { answer ->
                        if (g != generation || build != catalogBuild) return@background
                        val saved = answer.getOrNull()
                        if (saved != null) {
                            sourceAnswers[index] = saved to true
                            completed++
                            update()
                        }
                        refresh(index, first = saved == null)
                    }
                }
            }
            var nextSection = initialSections
            batchPending = nextSection
            for (i in 0 until nextSection) buildSection(i)
            oldSlots.values.forEach { slot ->
                rows.firstOrNull { it.view.parent === slot }?.let { row ->
                    row.cards.forEach { it.unload() }
                    rows.remove(row)
                }
                content.removeView(slot)
            }
            val first = content.childCount - catalogSlots.size
            catalogSlots.values.forEachIndexed { index, slot ->
                if (content.indexOfChild(slot) != first + index) {
                    content.removeView(slot)
                    content.addView(slot, first + index)
                }
            }
            oldSlots.clear()
            coverHosts.forEachIndexed { i, host -> content.addView(host, if (i == 0) first else content.childCount, LinearLayout.LayoutParams(-1, -2)) }
            if (focusedTag != null && !(focused.isAttachedToWindow && focused.isFocused)) {
                navItems[p]?.requestFocus()
                val fallback = currentFocus
                restoreCatalogFocus = restore@{
                    if (currentFocus !== fallback) {
                        restoreCatalogFocus = null
                        return@restore
                    }
                    val sameRow = rows.firstNotNullOfOrNull { row ->
                        row.view.takeIf { row.title == focusedRow?.title }?.findViewWithTag<View>(focusedTag)
                    }
                    val card = focusedCover?.card ?: sameRow ?: rows.firstNotNullOfOrNull { it.view.findViewWithTag<View>(focusedTag) }
                    if (card?.requestFocus() == true) {
                        restoreCatalogFocus = null
                        android.util.Log.d("Alder", "page ${p.label}: restored catalog focus")
                    }
                }
                restoreCatalogFocus?.invoke()
            }
            main.post { updateNextRow(); updateImages() }
            loadMoreSections = {
                val focusedSlot = rows.firstOrNull { it.view.hasFocus() }?.view?.parent as? View
                // ChadFlix: fetch the next sections early enough that the rest preload ([preloadBelow])
                // finds its target rows there, unbound, to fetch ahead, and a run of taps Down doesn't build rows as it goes.
                val nearFocus = focusedSlot != null && content.indexOfChild(focusedSlot) >= content.childCount - (p.preloadRows + 2)
                val nearEnd = batchPending == 0 && ((letterboxd && (rows.isEmpty() || coverItems.isNotEmpty())) || scroller.scrollY + scroller.height >= content.height - dp(350))
                if (g == generation && build == catalogBuild && nextSection < sections.size && (nearFocus || nearEnd)) {
                    val end = nextCatalogSection(sections.size, nextSection)
                    batchPending = end - nextSection
                    for (i in nextSection until end) buildSection(i)
                    nextSection = end
                }
            }
        }
        if (p == Page.LETTERBOXD && lastAddons.isNotEmpty()) build(lastAddons)
        if (g != generation || activityCatalog != null) return
        background({ Stremio.savedAddons(key) }, cacheReads) { r -> if (builtFrom == null) r.getOrNull()?.let(::build) }
        var addonRequest = 0
        fun checkAddons() {
            val request = ++addonRequest
            background({ Stremio.addons(key, refresh = true) }) { r ->
                if (g == generation && request == addonRequest) r.fold({
                    catalogStatus("add-ons", null)
                    if (fromAddons) { fromAddons = false; clearFailure() }
                    build(it)
                }) {
                    if (builtFrom == null && p != Page.HOME) { if (failure == null) fromAddons = true; failedToLoad(it) }
                    else {
                        if (builtFrom == null) openingSettled()
                        forgetIfSessionGone(it, "add-ons")
                        if (!isFinishing) catalogStatus("add-ons", failureOf(it))
                    }
                }
            }
        }
        checkAddons()
        refreshAddons = ::checkAddons
        rebuildRows = { builtFrom = null; build(lastAddons) } // the same rows in a new order: built rows are kept and moved
    }

    private class Shelf(val page: Page, val title: String, val rank: Int)

    private fun buildGridChips(
        tab: Page,
        rememberedKey: String? = null,
        fallbackKey: String? = null,
        build: (add: (key: String, label: String, selected: Boolean, margin: Int, list: Boolean, click: () -> Unit) -> TextView) -> Unit,
    ) {
        genreStrip.removeAllViews()
        genreChips.clear()
        val chips = mutableListOf<TextView>()
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(PAD), dp(2), dp(PAD), dp(2)) }
        fun add(key: String, label: String, selected: Boolean, margin: Int = 6, list: Boolean = false, click: () -> Unit): TextView =
            (if (list) dropdown(label) else chip(label, selected)).apply {
                tag = key
                id = View.generateViewId()
                nextFocusUpId = navItems[tab]?.id ?: View.NO_ID
                setOnFocusChangeListener { v, has ->
                    v.background = listChipBackground(has)
                    v.grow(has, CHIP_GROW).start()
                    setTextColor(if (has || v.isSelected || list) TEXT else TEXT_2)
                    if (has) lastListChip = this
                }
                background = listChipBackground(false)
                setOnClickListener { click() }
                line.addView(this, LinearLayout.LayoutParams(-2, dp(CHIP_H)).apply { if (line.childCount > 0) marginStart = dp(margin) })
                chips += this
            }
        build(::add)
        val supportsRtl = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL) != 0
        val rtl = isStripRtl(supportsRtl, resources.configuration.layoutDirection)
        chips.firstOrNull()?.let { if (rtl) it.nextFocusRightId = it.id else it.nextFocusLeftId = it.id }
        chips.lastOrNull()?.let { if (rtl) it.nextFocusLeftId = it.id else it.nextFocusRightId = it.id }
        genreStrip.addView(line)
        genreStrip.visibility = View.VISIBLE
        if (rememberedKey != null) {
            discoverChipIndex(chips.map { it.tag as String }, rememberedKey, fallbackKey.orEmpty())?.let { index ->
                chips[index].let { lastListChip = it; it.requestFocus() }
            }
        }
    }

    /** Discover's Year choices: All, recent years, the 2020s back to the 1980s, then before 1980 (0). */
    private fun decadeOptions(): List<Pair<String, Pair<Int?, Int?>>> {
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        return listOf(getString(R.string.filter_all) to (null to null)) +
            (currentYear downTo 2020).map { "$it" to (null to it) } +
            listOf(2020, 2010, 2000, 1990, 1980).map { "${it}s" to (it to null) } +
            (getString(R.string.discover_before_1980) to (0 to null))
    }

    private fun listTitles() = library.filter { !it.optBoolean("removed") && !isLiveType(it.optString("type")) }

    /** The open page's "Some catalogs couldn't load" Try again, while it shows: Down from the top bar goes there first. */
    private fun warning() = pageWarning?.takeIf { it.isAttachedToWindow && it.isShown }

    /** Where Up from a page's first row, Down from the top bar and Back from the rows go: the page's chips. */
    private fun pageChip(): View? = when (page) {
        Page.DISCOVER -> discoverChipIndex(discoverChips.map { it.tag as String },
            lastListChip?.takeIf { it in discoverChips }?.tag as? String, discover.type)?.let(discoverChips::get)
        // ChadFlix: Movies and Shows hide their genre chips, and a view in a hidden strip can still take focus: none then.
        else -> genreChips[genre]?.takeIf { genreStrip.visibility == View.VISIBLE }
    }

    // ---------- Discover ----------

    /** TMDB's genre and service lists, read once per type for this visit. */
    private val discoverLists = java.util.concurrent.ConcurrentHashMap<String, Pair<List<Pair<Int, String>>, List<Pair<Int, String>>>>()

    private fun discoverKey() = "discover:${profile.id}"

    /**
     * Discover: every film and show from TMDB, not only the add-ons' catalogs (Shows and Movies have those). Chips pick
     * the type, genre, decade, streaming service and order; the choice is kept per profile. Cards carry IMDb ids, so
     * they open, play and save like any other title.
     */
    private fun showDiscover(g: Int) {
        if (g != generation) return
        if (!discoverLoaded) {
            discoverLoaded = true
            getSharedPreferences("home", MODE_PRIVATE).getString(discoverKey(), null)?.let { saved ->
                runCatching { JSONObject(saved) }.getOrNull()?.let { j ->
                    discover = DiscoverQuery(j.optString("type").takeIf { it in setOf("movie", "series", "anime") } ?: "movie", j.optInt("genre").takeIf { it > 0 },
                        j.optInt("decade", -1).takeIf { it >= 0 }, j.optInt("service").takeIf { it > 0 }, j.optString("sort", "popular"),
                        j.optInt("year").takeIf { it > 0 })
                }
            }
        }
        rows.forEach { r -> r.cards.forEach { it.unload() } }
        rows.clear()
        content.removeAllViews()
        clearProblem()
        val media = discover.media
        background({
            discoverLists.getOrPut(media) { Tmdb.genres(media) to runCatching { Tmdb.services(media) }.getOrDefault(emptyList()) }
        }) { r ->
            if (g != generation) return@background
            r.fold({ (genres, services) -> discoverGrid(g, genres, services) }) { e ->
                FailureLog.record(FailureLog.Operation.CATALOG, failureOf(e))
                content.removeAllViews()
                problemOnPage(failureMessage(R.string.catalog_incomplete, failureOf(e))) { showDiscover(++generation) }
            }
        }
    }

    private fun chooseDiscover(query: DiscoverQuery) {
        if (query == discover) return
        discover = query
        getSharedPreferences("home", MODE_PRIVATE).edit().putString(discoverKey(), JSONObject()
            .put("type", query.type).putOpt("genre", query.genre).putOpt("decade", query.decade)
            .putOpt("year", query.year).putOpt("service", query.service).put("sort", query.sort).toString()).apply()
        showDiscover(++generation)
    }

    private fun showDiscoverChips(genres: List<Pair<Int, String>>, services: List<Pair<Int, String>>) {
        val q = discover
        val focused = lastListChip?.takeIf { it in discoverChips }?.tag as? String
        discoverChips.clear()
        buildGridChips(Page.DISCOVER, focused, q.type) { add ->
            fun addChip(key: String, label: String, selected: Boolean, margin: Int = 6, list: Boolean = false, click: () -> Unit) {
                discoverChips += add(key, label, selected, margin, list, click)
            }
            fun pick(name: Int, allLabel: Int, options: List<Pair<String, Any?>>, value: Any?, margin: Int = 6, set: (Any?) -> DiscoverQuery) {
                val current = options.firstOrNull { it.second == value }?.first
                val unset = value == null || value == (null to null) || current == null
                addChip(resources.getResourceEntryName(name), if (unset) getString(allLabel) else "${getString(name)}: $current", false, margin, list = true) {
                    choose(getString(name), options.map { it.first }, checked = options.indexOfFirst { it.second == value }.coerceAtLeast(0),
                        boxed = options.indices) { i ->
                        chooseDiscover(set(options[i].second))
                    }
                }
            }
            listOf("movie" to R.string.tab_movies, "series" to R.string.tab_shows, "anime" to R.string.tab_anime).forEach { (type, words) ->
                addChip(type, getString(words), type == q.type) {
                    if (type != q.type) chooseDiscover(q.copy(type = type, genre = null, service = null))
                }
            }
            val all = getString(R.string.filter_all)
            val genreOptions = listOf(all to null) + genres.filter { q.type != "anime" || it.first != ANIMATION }.map { it.second to it.first }
            pick(R.string.discover_genre, R.string.discover_all_genres, genreOptions, q.genre, margin = 24) { q.copy(genre = it as Int?) }
            pick(R.string.discover_decade, R.string.discover_all_decades, decadeOptions(), q.decade to q.year) {
                val choice = it as Pair<*, *>
                q.copy(decade = choice.first as Int?, year = choice.second as Int?)
            }
            if (services.isNotEmpty()) pick(R.string.discover_on, R.string.discover_all_services, listOf(all to null) + services.map { it.second to it.first }, q.service) {
                q.copy(service = it as Int?)
            }
            val sorts = listOf(getString(R.string.discover_sort_popular) to "popular", getString(R.string.discover_sort_top) to "top",
                getString(R.string.discover_sort_new) to "new")
            addChip("sort", "${getString(R.string.list_sort)}: ${sorts.first { it.second == q.sort }.first}", false, list = true) {
                choose(getString(R.string.list_sort), sorts.map { it.first }, checked = sorts.indexOfFirst { it.second == q.sort },
                    boxed = sorts.indices) { i ->
                    chooseDiscover(q.copy(sort = sorts[i].second))
                }
            }
        }
    }

    /**
     * The chosen titles, six to a row; TMDB's next page (20 titles) comes as the remote nears the last rows. A short last
     * row waits for the next page, so rows stay full.
     */
    private fun discoverGrid(g: Int, genres: List<Pair<Int, String>>, services: List<Pair<Int, String>>) {
        if (g != generation) return
        showDiscoverChips(genres, services)
        rows.forEach { r -> r.cards.forEach { it.unload() } }
        rows.clear()
        content.removeAllViews()
        clearProblem()
        scroller.scrollTo(0, 0)
        last = null
        cardUnderline.visibility = View.INVISIBLE
        cancelBrowseHero()
        heroItem = null
        browseInfo.alpha = 0f
        resetArt()
        val build = ++listBuild
        val query = discover
        val foreignVotes = Settings.foreignVotes(this)
        val names = genres.toMap()
        val column = column(Gravity.START).apply { setPadding(0, 0, 0, dp(SAFE_BOTTOM)) }
        content.addView(column)
        val known = mutableSetOf<String>()
        val waiting = mutableListOf<Item>() // a short last row, held for the next page
        var next = 1
        var loading = false
        var done = false
        fun current() = g == generation && build == listBuild && page == Page.DISCOVER
        fun note(words: Int) = content.addView(text(words, BODY, color = TEXT_2).apply { setPadding(dp(PAD), dp(30), dp(PAD), 0) })
        fun more() {
            if (loading || done || !current()) return
            loading = true
            val at = next
            background({ Tmdb.discover(query, at, names, foreignVotes) }) { r ->
                if (!current()) return@background
                loading = false
                r.fold({ answer ->
                    next = at + 1
                    done = answer.last
                    val fresh = answer.titles.also(CinemaOnly::note).filter { !leftOut(it) && known.add(it.id) }.map(::metaItem)
                    val chunks = (waiting + fresh).chunked(LIST_COLUMNS).toMutableList()
                    waiting.clear()
                    if (!done && chunks.lastOrNull()?.let { it.size < LIST_COLUMNS } == true) waiting += chunks.removeAt(chunks.lastIndex)
                    val first = rows.isEmpty()
                    chunks.forEach { column.addView(row("", it, grid = true).view) }
                    // ChadFlix: a page all left out ([leftOut]) or still waiting for its row: the next, so the grid doesn't stop.
                    if (chunks.isEmpty() && rows.isNotEmpty() && !done) return@fold more()
                    if (rows.isEmpty()) {
                        if (done) note(R.string.discover_empty) else more() // a page of titles without IMDb ids
                        return@fold
                    }
                    if (first) showHero(rows.first().items.first())
                    main.post(::updateImages)
                }) { e ->
                    val reason = failureOf(e)
                    FailureLog.record(FailureLog.Operation.CATALOG, reason)
                    if (rows.isEmpty()) {
                        content.removeAllViews()
                        problemOnPage(failureMessage(R.string.catalog_incomplete, reason)) { discoverGrid(g, genres, services) }
                    }
                }
            }
        }
        // Row.focus calls this: two rows from the end, the next page comes.
        loadMoreSections = {
            val at = rows.indexOfFirst { it.view.hasFocus() }
            if (at >= 0 && at >= rows.size - 2) more()
        }
        more()
    }

    /** All, then one chip per genre row on the page; a chip jumps to its row, and the dot follows the row in use. */
    private fun showGenreChips(names: List<String>) {
        val hadFocus = genreStrip.hasFocus()
        val focusedGenre = genreChips.entries.firstOrNull { it.value.hasFocus() }?.key
        genreStrip.removeAllViews()
        genreChips.clear()
        val line = LinearLayout(this).apply {
            clipChildren = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(PAD), dp(2), dp(PAD), dp(2))
        }
        (listOf<String?>(null) + names).forEach { value ->
            val control = chip(value ?: genreStartLabel(), value == null).apply {
                setOnClickListener {
                    val target = if (value == null) firstRow() else rows.firstOrNull { it.title == value && it.view.isAttachedToWindow }
                    // Rows far down the page are still being made: the remote goes there as soon as it's in.
                    if (target != null) target.focusFirst() else jumpTo = value
                }
            }
            genreChips[value] = control
            line.addView(control, LinearLayout.LayoutParams(-2, dp(CHIP_H)).apply { if (line.childCount > 0) marginStart = dp(6) })
        }
        genreStrip.addView(line)
        if (hadFocus) (genreChips[focusedGenre] ?: genreChips[null])?.requestFocus()
    }

    private fun genreStartLabel() = getString(R.string.filter_all)

    private fun markChip(rowTitle: String) {
        val open = rowTitle.takeIf { it in genreChips }
        genre = open // Back and Down from the top bar return to this chip
        genreChips.forEach { (value, chip) ->
            val selected = if (page.hasGenreShortcuts && value == null) rowTitle == firstRow()?.title else value == open
            chip.select(value ?: genreStartLabel(), selected)
        }
    }

    /**
     * Where a catalog's row goes and what it's called, like Netflix: Home is what you're watching and what it led to
     * ("Because you watched…"); everything else sits on Movies or Shows by type, without the addon's name or a type
     * suffix. Personal picks come first (rank 0–1), then what's popular (2), then themed lists (3). TV channels, sport
     * and events go to Live, one row per catalog under its own name; any other type (anime, video channels) gets a page
     * of its own, built like Shows.
     */
    private fun shelf(c: Addon.Catalog): Shelf? {
        if (!LetterboxdLanding.onPage(c, false)) return null
        val typePage = when {
            c.type == "movie" -> Page.MOVIES
            c.type == "series" -> Page.SHOWS
            isLiveType(c.type) -> return Shelf(Page.LIVE, tidy(c.name), 3)
            else -> Page.of(c.type.trim().lowercase())
        }
        val india = mapOf(
            "trendingmovies" to "Trending in India", "trendingtv" to "Trending in India",
            "popmov" to "Popular in India",
            "nfxprm" to "Popular on Netflix & Prime", "nfxprmtv" to "Popular on Netflix & Prime",
            "hstzee" to "Popular on Hotstar, SonyLIV & Zee5", "hstzeetv" to "Popular on Hotstar, SonyLIV & Zee5",
            "recmov" to "Recommended in India", "atpmub" to "Recommended in India",
        )
        val lowerId = c.id.lowercase()
        return when {
            c.addon.id.contains("watchly") && c.id.startsWith("watchly.item") -> Shelf(Page.HOME, homeRowName(c.name), 0)
            c.addon.id.contains("watchly") && c.id == "watchly.rec" -> Shelf(typePage, "Top Picks for You", 0)
            c.addon.id.startsWith("trakt.addon") && c.id.startsWith("recommendations") -> Shelf(typePage, "Recommended for You", 1)
            c.addon.id.startsWith("trakt.addon") && c.id.startsWith("trending") -> Shelf(typePage, "Trending Now", 2)
            c.addon.id == "in.rdata.indiastreams" -> Shelf(typePage, india[c.id] ?: c.name, 2)
            lowerId in setOf("top", "popular", "trending") || c.name.equals("Top", true) || c.name.equals("Popular", true) || c.name.equals("Trending", true) -> Shelf(typePage, tidy(c.name), 2)
            else -> Shelf(typePage, tidy(c.name), 3)
        }
    }

    /** Addon names as a person would write them: no "TV Shows:" label, no run-together keyword tags. */
    private fun tidy(name: String) = name.removePrefix("TV Shows: ").removePrefix("MyTrakt - ")
        // ponytail: Watchly glues TMDB keyword tags onto theme names ("Comedy Aftercreditsstinger"); a word this long is one.
        .split(" ").filter { it.length < 16 }.joinToString(" ")

    private fun startCinema(items: List<Item>) {
        cinema = items
        cinemaAt = 0
        if (mode != Mode.CINEMA) return
        showCinema(0)
        stage.requestFocus()
        chrome()
    }

    private fun friendsHeading(title: Int, count: Int): CharSequence {
        return if (count == 0) getString(title) else HomeStyle.detailTitle(getString(title), newCountLabel(count), HomeStyle.LIST_RED)
    }

    /** The lists' rails in Customize Home's order: those before Friends Activity in [hosts]' first, the rest in its second. */
    private fun buildCoverRows(hosts: List<LinearLayout>, catalogs: List<Addon.Catalog>, focused: Cover?): Map<Addon.Catalog, Item> {
        val entries = mutableMapOf<Addon.Catalog, Item>()
        for ((half, host) in LetterboxdLanding.aroundFriends(catalogs) { it.id }.zip(hosts)) {
            for ((group, lists) in LetterboxdLanding.rails(half) { it.id }) {
                val items = lists.map { c ->
                    val cover = covers.getOrPut(c.addon.transportUrl to c.id) { Cover(c) }
                    val name = LetterboxdLanding.name(c.id)?.let(::getString) ?: c.name
                    Item(c.id, "list", name, null, cover.pictures.firstOrNull()?.background, null, "", emptyList(), null, 0f, false, cover = cover)
                }
                val initial = maxOf(initialRowCards(false), if (focused == null) 0 else items.indexOfFirst { it.cover === focused } + 1)
                val rail = row(getString(group), items.take(initial), later(items))
                host.addView(rail.view)
                lists.forEachIndexed { index, c -> entries[c] = items[index] }
            }
        }
        return entries
    }

    private fun updateCover(item: Item, entries: List<Meta>, expired: Boolean, failure: Failure?) {
        val cover = item.cover ?: return
        val status = when {
            expired -> getString(R.string.lbx_signed_out)
            entries.isEmpty() && failure != null -> getString(R.string.lbx_unavailable, item.name)
            else -> null
        }
        val count = if (status == null) entries.size else null
        if (cover.status == status && cover.count == count && (cover.pictures.isNotEmpty() || entries.none { plainPoster(it.id, it.poster) != null })) return
        val sameFace = cover.pictures.isNotEmpty() && entries.isNotEmpty() && status == null && cover.status == null
        cover.count = count
        cover.status = status
        if (expired || entries.isEmpty()) cover.pictures = emptyList()
        else if (cover.pictures.isEmpty()) cover.pictures = LetterboxdLanding.pick(entries) { plainPoster(it.id, it.poster) != null }
        // A-513: a list with no pictures to show says what it holds ("No movies to show.", "12 Movies"), so it doesn't look
        // unloaded; the sentence is the tile's only (O-6: the caption says "0 Movies").
        cover.faceStatus = if (expired) status else status?.let { "" } ?: (if (count == 0) getString(R.string.lbx_no_films)
            else coverCount(cover)).takeIf { cover.pictures.isEmpty() }
        item.art = cover.pictures.firstOrNull()?.background
        if (sameFace) cover.card?.contentDescription = "${item.name}, ${coverCount(cover)}"
        else cover.card?.showWatchlist(null, coverCount(cover), cover.pictures, cover.faceStatus)
        if (heroItem === item) { renderCover(item, cover); showArt(item) }
    }

    private fun slot() = FrameLayout(this).also { content.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    private var notifyList: NotifyList? = null
    private var notifyHome: FrameLayout? = null
    private var notifyCount = 0

    // Empty profiles stop at one lookup in settings already open for Home.
    private fun readNotify(): NotifyList? {
        val key = "$NOTIFY_KEY@${profile.id}"
        notifyList = if (getSharedPreferences("settings", MODE_PRIVATE).contains(key)) NotifyMe.store(this, key).list else null
        notifyCount = notifyList?.unread ?: 0 // Home's Ready row
        val demo = NotifyDemo.isDemo(this) // pretend notifications: log rows only, never Notify Me or the Ready row
        if (demo) NotifyDemo.start(this, NotifyMe.store(this, key))
        bell?.show(NotifyLog.unread(NotifyMe.store(this, key))) // also an update's or a friend's row with no Notify Me list
        return notifyList
    }

    override fun notifyChanged() {
        if (badgeMoving()) {
            header.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (resumedNow && badgeMoving()) return true
                    header.viewTreeObserver.removeOnPreDrawListener(this)
                    if (resumedNow) header.post { if (resumedNow) notifyChanged() }
                    return true
                }
            })
            return
        }
        readNotify()
        refreshNotify()
    }

    private fun refreshNotify() {
        if (page == Page.MOVIES || page == Page.HOME) {
            for (row in rows) if (row.title == HomeStyle.CALENDAR) for (card in row.cards) {
                val movie = (card.payload as? Item)?.release ?: continue
                card.showBellBadge(notifyList?.find(movie.imdb ?: movie.meta.id) != null)
            }
        }
        if (page == Page.LIBRARY) redrawLibrary()
        else if (page == Page.HOME || page == Page.MOVIES) {
            if (notifyHome == null && notifyCount > 0) {
                notifyHome = FrameLayout(this).also { content.addView(it, minOf(1, content.childCount), LinearLayout.LayoutParams(-1, -2)) }
            }
            drawNotifyHome()
        }
        if (page.hasGenreShortcuts) { pinnedEntries.remove("notify"); drawListRows() }
    }

    private fun notifyItem(f: NotifyFilm) = Item(f.show?.id ?: f.episode?.show ?: f.id,
        if (f.episode == null && f.show == null) "movie" else "series", f.name, f.cardPoster, null, null, "",
        listOfNotNull(f.year), null, 0f, false, notify = f)

    private fun drawNotifyHome() {
        val host = notifyHome ?: return
        val focused = host.hasFocus()
        val previous = rows.firstOrNull { isInside(it.view, host) }
        if (previous != null) {
            previous.cards.forEach { it.unload() }
            rows.remove(previous)
            host.removeAllViews()
        }
        val items = notifyList?.sorted()?.filter { it.news }?.map(::notifyItem).orEmpty()
        if (items.isEmpty()) {
            content.removeView(host)
            notifyHome = null
            if (focused && firstRow()?.focusFirst() != true) navItems[page]?.requestFocus()
            return
        }
        val index = (previous?.selected ?: 0).coerceAtMost(items.lastIndex)
        val ready = row(getString(R.string.notify_home), items.take(maxOf(START, index + 1)), later(items),
            subtitle = newCountLabel(items.size)).also { it.pinSource = ListSource.NOTIFY }
        host.addView(ready.view)
        if (focused) ready.cards[index].requestFocus()
    }

    private var continueSlot: FrameLayout? = null
    private var listRowsSlot: FrameLayout? = null
    private var listRowsShown: String? = null
    private val pinnedEntries = mutableMapOf<String, List<ListEntry>>()

    /**
     * Show on a Page (My Lists): the lists pinned to Movies or Shows, each a row after Continue Watching, made from My Lists'
     * own lists (Notify Me's row stands for it while it has news). Drawn again only when what they hold changed; a Letterboxd
     * list comes in once its saved answer is read.
     */
    private fun drawListRows() {
        val host = listRowsSlot ?: return
        val ids = listsOn(if (page == Page.MOVIES) LISTS_ON_MOVIES else LISTS_ON_SHOWS).filterNot { it == "notify" && notifyHome != null }
        if (ids.any { it.startsWith("lbx:") } && lbxLists == null && !lbxLoading) loadLetterboxdLists()
        val lists = ids.map { it.substringBefore(':') }.distinct().flatMap { source ->
            pinnedEntries.getOrPut(source) {
                when (source) {
                    "wl" -> { shownWatchlists = Settings.watchlists(this).all(); watchlistGroup() }
                    "liked" -> likedGroup()
                    "lbx" -> letterboxdGroup(customize = false)
                    "notify" -> notifyGroup()
                    else -> null
                }?.entries.orEmpty().filter { it.isList }
            }
        }
        val shown = ids.mapNotNull { id -> lists.firstOrNull { it.id == id }?.let { e -> e to e.titles.mapNotNull(::listItem) } }
            .filter { it.second.isNotEmpty() }
        val what = shown.joinToString("\u0000") { (e, items) -> e.id + ":" + e.name + ":" + items.joinToString(",") { it.id } }
        if (what == listRowsShown) return
        listRowsShown = what
        val focused = if (host.hasFocus()) currentFocus?.tag else null
        rows.filter { isInside(it.view, host) }.forEach { r -> r.cards.forEach { it.unload() }; rows.remove(r) }
        host.removeAllViews()
        if (shown.isEmpty()) { railRowsChanged = true; if (focused != null) firstRow()?.focusFirst(); return }
        host.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            for ((e, items) in shown) addView(row(e.name, items.take(initialRowCards(false)), later(items), subtitle = "").also { it.pinSource = e.source }.view)
        })
        if (focused != null && host.findViewWithTag<View>(focused)?.requestFocus() != true) firstRow()?.focusFirst()
    }

    /** A My Lists title as a row's card: its own Item, a saved title (not a season or an episode), or a Letterboxd film. */
    private fun listItem(t: ListTitle): Item? = when (val p = t.payload) {
        is Item -> p
        is Meta -> metaRowItem(p, emptySet(), false, t)
        is WatchTitle -> if (p.part != null) null else Item(p.id, p.type, p.name, t.poster, Tmdb.savedBackdrop(p.id) ?: p.background,
            Images.logoFor(p.id), p.description.orEmpty(), listOfNotNull(p.genres.take(2).joinToString(", ").ifEmpty { null }, p.year),
            null, 0f, false, posterFallback = t.posterFallback)
        else -> null
    }

    private fun notifyInTheaters(f: NotifyFilm) = localEpochDay().let { today -> CinemaOnly.slate(f.id)?.takeIf { it.on(today) }?.opens?.let { it <= today } == true }

    /**
     * The caption under a focused Notify Me poster (design C 4, tbd-C d2): "Ready Now  •  4K · Web  •  2026", or
     * "In Theaters Only · Digital Release TBD · 2026", its status in tungsten.
     */
    private fun notifyFacts(f: NotifyFilm): CharSequence {
        f.show?.let { return factsLine(getString(R.string.episode_alerts), getString(it.status)) }
        f.episode?.let { return factsLine(getString(R.string.new_episode), episodeCode(it.season, it.number), it.title) }
        val today = localEpochDay()
        val (status, detail) = when {
            f.verified -> getString(R.string.notify_ready_now) to f.tier
            f.ready -> getString(R.string.notify_last_found) to f.tier // kept, not reconfirmed since
            f.day != null && f.day >= today -> (if (notifyInTheaters(f)) getString(R.string.in_cinemas) else getString(R.string.notify_upcoming)) to
                getString(R.string.notify_digital, digitalDate(f.day, today))
            notifyInTheaters(f) -> getString(R.string.in_cinemas) to getString(R.string.notify_release_tbd)
            else -> getString(R.string.notify_upcoming) to (opensLine(f.id, today) ?: getString(R.string.notify_release_tbd))
        }
        val line = factsLine(status, detail, f.year)
        // Design C 3 / t4: the status Tungsten, a confirmed tier or date too (a TBD date or a tier not reconfirmed muted), the dots quieter.
        val sure = f.verified || !f.ready && f.day != null && f.day >= today
        return android.text.SpannableString(line).apply {
            fun color(c: Int, from: Int, to: Int) = setSpan(android.text.style.ForegroundColorSpan(c), from, to, 0)
            color(TUNGSTEN, 0, status.length)
            detail?.takeIf { it.isNotBlank() }?.let { line.indexOf(it.trim(), status.length) }?.takeIf { it >= 0 }
                ?.let { color(if (sure) TUNGSTEN else TEXT_2, it, it + detail!!.trim().length) }
            var dot = line.indexOf('•')
            while (dot >= 0) { color(TEXT_3, dot, dot + 1); dot = line.indexOf('•', dot + 1) }
        }
    }

    private fun clearLibrarySlot(slot: FrameLayout) {
        if (myLists?.parent === slot) return // My Lists keeps its view (and the list it has open) and updates it
        rows.filter { isInside(it.view, slot) }.forEach { row ->
            row.cards.forEach { it.retainForRebuild(); it.unload() }
            rows.remove(row)
        }
        slot.removeAllViews()
    }

    /** My Lists again from the stores; the view keeps the remote where it was, or on its neighbour. */
    private fun redrawLibrary() {
        librarySlot?.let(::showLibrary)
    }

    private val CALENDAR_TILE = HomeStyle.tileId("calendar")
    private var calendarWeek: Pair<Int, Int>? = null // this week's digital releases, and how many are on this profile's watchlists

    /** Design C 6's line under the calendar tile: "Dec 14 – 20 • 14 Digital Releases • 2 on Your Watchlists". */
    private fun calendarFacts(): List<String> {
        val window = ReleaseWindow(java.time.LocalDate.now())
        val last = window.last.releaseDate("MMMd")
        val span = window.first.releaseDate("MMMd") + " – " + if (window.last.month == window.first.month) window.last.dayOfMonth else last
        val (count, saved) = calendarWeek ?: return listOf(span)
        return listOfNotNull(span, plural(R.plurals.cal_releases, count), plural(R.plurals.cal_saved, saved).takeIf { saved > 0 })
    }

    private fun bindCalendarFacts(tile: Item) = bindFacts(tile, calendarFacts(), FactsTiming(0, 0), emptyList())

    private fun calendarRow(): Row {
        calendarWeek = null
        val tile = Item(CALENDAR_TILE, "list", "", null, null, null,
            getString(R.string.cal_about), emptyList(), null, 0f, false)
        return row(HomeStyle.CALENDAR, listOf(tile), subtitle = "US")
    }

    // ---------- My Lists (mylists-20261219): the Index and the catalogue of lists, or one opened list ([MyListsView]) ----------

    private var myLists: MyListsView? = null
    private var lbxLists: List<ListEntry>? = null // the Letterboxd lists, read once per visit; empty: no Stremboxd add-on
    private var lbxFriendCatalogs = emptyList<Pair<Addon.Catalog, List<Meta>>>() // unfiltered, for per-profile friend toggles
    private var lbxConnected = true
    private var lbxLoading = false
    private var lbxFailedAt = 0L // a list that could not load and had no saved copy: try again on a visit a minute later
    private var lbxAt = emptyMap<String, Long>() // when each Letterboxd list was last synced
    private var listNames: String? = null // what Customize Home was last told the lists are
    // Customize Home's row state for lists, one per page that can show them; a list's row is its id. Home has no list rows
    // yet, so Show on a Page leaves it out (batch 2).
    private val LIST_PAGES = listOf(LISTS_ON_MOVIES, LISTS_ON_SHOWS, LISTS_ON_MY_LISTS)
    private val WATCHLIST_ID = "wl:"
    private val NEW_WATCHLIST_ID = "wl:\u0000new" // no name typed can make it

    private fun showLibrary(slot: FrameLayout) {
        val store = Settings.watchlists(this)
        shownWatchlists = store.all()
        shownParts = store.likes()
        val height = scroller.layoutParams.height
        val view = myLists?.takeIf { it.parent === slot } ?: MyListsView(this, myListsHost, browseRowTop, height).also {
            slot.removeAllViews()
            slot.addView(it, FrameLayout.LayoutParams(-1, height))
            myLists = it
        }
        val blur = Settings.blurThumbnails(this)
        val blurChanged = blurParts != null && blurParts != blur
        blurParts = blur
        view.update(myListGroups(), force = blurChanged)
        if ((lbxLists == null || lbxFailedAt != 0L && System.currentTimeMillis() - lbxFailedAt > 60_000L) && !lbxLoading) loadLetterboxdLists()
        // Saved episodes' watched ticks (no network), for their corners and spoiler blur, as the old Library rows had.
        val parts = shownParts + shownWatchlists.flatMap { l -> l.items.filter { it.part?.episode != null } }
        if (parts.isNotEmpty()) {
            val entries = libraryById
            val lists = shownWatchlists
            val likes = shownParts
            background({ savedTicks(profile.authKey, parts, entries) }) { result ->
                if (shownWatchlists !== lists || shownParts !== likes || page != Page.LIBRARY || isFinishing) return@background
                val ticks = result.getOrDefault(emptySet())
                if (ticks != partTicks) { partTicks = ticks; myLists?.redress() }
            }
        }
    }

    private fun myListGroups(): List<ListGroup> {
        val sources = listOfNotNull(notifyGroup(), calendarGroup(), watchlistGroup(), likedGroup(), letterboxdGroup())
        val lists = sources.flatMap { it.entries }.filter { it.isList }
        // Every list, for Settings › Customize Home › My Lists (its name and source, by id, in page order); written on a change.
        val names = JSONObject().apply { for (g in sources) for (e in g.entries) if (e.isList) put(e.id, JSONObject().put("name", e.name).put("source", g.source.name)) }
            .toString()
        if (names != listNames) {
            listNames = names
            val prefs = getSharedPreferences("settings", MODE_PRIVATE)
            val key = Settings.profileKey(this, MY_LISTS_NAMES)
            if (prefs.getString(key, null) != names) prefs.edit().putString(key, names).apply()
        }
        val pinned = listsOn(LISTS_ON_MY_LISTS).mapNotNull { id -> lists.firstOrNull { it.id == id } }
        val top = if (pinned.isEmpty()) emptyList() else listOf(ListGroup(ListSource.PINNED, getString(R.string.mylists_pinned), "", pinned,
            pinned.sumOf { it.titles.size }.toString(), false))
        return top + sources
    }

    private fun notifyGroup(): ListGroup {
        val all = notifyList?.sorted().orEmpty()
        val shows = notifyList?.shows.orEmpty().map { it.card() }
        val ready = all.filter { it.verified }
        val waiting = all.filterNot { it.verified }
        val day = localEpochDay()
        fun title(f: NotifyFilm) = ListTitle(f.id, if (f.episode == null && f.show == null) "movie" else "series", f.name, f.cardPoster, f.year,
            tag = when {
                f.episode != null -> getString(R.string.new_episode)
                f.verified -> getString(R.string.notify_ready_now)
                f.day != null && f.day >= day -> java.time.LocalDate.ofEpochDay(f.day).releaseDate("MMMd")
                else -> null
            }, line2 = notifyFacts(f), payload = notifyItem(f), ready = f.verified, waiting = !f.verified && f.show == null, added = f.added)
        val titles = (ready + shows + waiting).map(::title)
        val name = getString(R.string.notify_me)
        val news = all.count { it.news }
        if (titles.isEmpty()) return ListGroup(ListSource.NOTIFY, name, "", listOf(ListEntry("notify:none", ListSource.NOTIFY,
            getString(R.string.mylists_nothing_to_notify), "", emptyList(), getString(R.string.mylists_press_bell), "", "",
            dashed = R.drawable.ic_bell, inert = true)), "0", false, single = true)
        val next = waiting.mapNotNull { it.day }.filter { it >= day }.minOrNull()
        /** "4 Titles · 3 Ready": the count, then what is next in tungsten, or how many are ready in red (design rule 5). */
        fun line(count: Int, lit: String?, color: Int = TUNGSTEN) = android.text.SpannableStringBuilder(plural(R.plurals.saved_titles, count)).apply {
            if (lit == null) return@apply
            append(MyListsView.DOT)
            val at = length
            append(lit)
            setSpan(android.text.style.ForegroundColorSpan(color), at, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // Notify Me checks its titles every day: it is always "Updated Today" (owner note 8).
        val today = getString(R.string.mylists_updated_today)
        /** "4 Titles · 3 Ready · 1 Waiting · Updated Today", the ready count in red. */
        val counts = line(titles.size, plural(R.plurals.notify_ready, ready.size), HomeStyle.LIST_RED).append(MyListsView.DOT).append(plural(R.plurals.notify_waiting, waiting.size))
            .append(MyListsView.DOT).append(today)
        val entries = listOf(
            ListEntry("notify", ListSource.NOTIFY, name, name, titles, line(titles.size, plural(R.plurals.notify_ready, ready.size).takeIf { ready.isNotEmpty() }, HomeStyle.LIST_RED),
                plural(R.plurals.notify_waiting, waiting.size) + MyListsView.DOT + today, counts, news = news,
                emptyLine = getString(R.string.mylists_press_bell)),
            ListEntry("notify:ready", ListSource.NOTIFY, getString(R.string.notify_ready_now), getString(R.string.notify_ready_now), ready.map(::title),
                line(ready.size, getString(R.string.mylists_to_watch_today).takeIf { ready.isNotEmpty() }), "", counts, view = 1, news = ready.size),
            ListEntry("notify:waiting", ListSource.NOTIFY, getString(R.string.notify_wait), getString(R.string.notify_wait), waiting.map(::title),
                line(waiting.size, next?.let { getString(R.string.mylists_next, java.time.LocalDate.ofEpochDay(it).releaseDate("MMMd")) }), "", counts, view = 2),
        )
        return ListGroup(ListSource.NOTIFY, name, plural(R.plurals.mylists_views, entries.size), entries, titles.size.toString(), news > 0, single = true)
    }

    /** Coming This Week (fix-batch1 ruling): one card that opens the Calendar, only when [calendarShortcut] says so. */
    private fun calendarGroup(): ListGroup? {
        if (!calendarShortcut()) return null
        val name = getString(R.string.cal_coming)
        return ListGroup(ListSource.CALENDAR, name, "", listOf(ListEntry("calendar", ListSource.CALENDAR, name, name, emptyList(),
            getString(R.string.cal_title), "", "", dashed = R.drawable.ic_release_calendar, action = { openCalendar() })), "", false, single = true)
    }

    private fun savedListTitle(w: WatchTitle) = ListTitle(w.part?.id ?: w.id, w.type, w.name, w.poster ?: w.part?.showPoster, w.year, payload = w,
        line2 = w.part?.let(::partLabel))

    private fun watchlistGroup(): ListGroup {
        val lists = shownWatchlists
        val entries = lists.map { l ->
            val count = plural(l.countLabel, l.items.size)
            val updated = l.updated.takeIf { it > 0 }?.let(::updatedLine).orEmpty()
            ListEntry(WATCHLIST_ID + l.name, ListSource.WATCHLISTS, l.name, l.name, sortedTitles(l.items, "recent").map(::savedListTitle),
                count, updated, if (updated.isEmpty()) count else count + MyListsView.DOT + updated, updatedAt = l.updated, editable = true,
                emptyLine = getString(R.string.mylists_press_save))
        }
        val make = { editWatchlistName { redrawLibrary() } }
        // None yet: one card, New Watchlist, saying how to start (the mock's empty state); the heading has no count.
        if (lists.isEmpty()) return ListGroup(ListSource.WATCHLISTS, getString(R.string.watchlists), "", listOf(ListEntry(NEW_WATCHLIST_ID,
            ListSource.WATCHLISTS, getString(R.string.new_watchlist), "", emptyList(), getString(R.string.mylists_first_one),
            getString(R.string.mylists_save_to_watch), "", dashed = R.drawable.ic_add, action = make)), "0", false)
        val add = ListEntry(NEW_WATCHLIST_ID, ListSource.WATCHLISTS, getString(R.string.new_watchlist), "", emptyList(),
            getString(R.string.mylists_start_empty), "", "", dashed = R.drawable.ic_add, action = make)
        return ListGroup(ListSource.WATCHLISTS, getString(R.string.watchlists), plural(R.plurals.watchlist_count, lists.size),
            entries + add, lists.sumOf { it.items.size }.toString(), false)
    }

    /**
     * Liked Seasons (owner's variation A, 2026-12-19): one poster per season. A liked episode brings in its season, carrying
     * just its liked episodes; a liked season shows once and keeps any liked episodes of its own stored. Newest like first.
     * The caption is always on: the show, then "Season 1" or, in tungsten, "S5 E14", "S1 E1, E2", "S1 · 3 Episodes".
     */
    private fun likedSeasons(): ListEntry? {
        if (shownParts.isEmpty()) return null
        val titles = shownParts.mapNotNull { w -> w.part?.let { w to it } }.groupBy { (_, p) -> p.show to p.season }.values.map { pairs ->
            val season = pairs.firstOrNull { it.second.episode == null }?.first
            val episodes = pairs.filter { it.second.episode != null }.sortedBy { it.second.episode }.map { it.first }
            val first = season ?: episodes.first()
            val part = pairs.first { it.first === first }.second
            val code = episodeCode(part.season, part.episode ?: 0)
            val line2: CharSequence = if (season != null) seasonName(part.season) else android.text.SpannableString(when (episodes.size) {
                1 -> code
                2 -> code + ", " + episodeCode(part.season, episodes[1].part?.episode ?: 0).substringAfter(' ')
                else -> code.substringBefore(' ') + MyListsView.DOT + plural(R.plurals.guide_episodes, episodes.size)
            }).apply { setSpan(android.text.style.ForegroundColorSpan(TUNGSTEN), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            // OK opens the season, or a partial one at its first liked episode; a whole season's own episode likes stay out of its menu.
            ListTitle("${part.show}:${part.season}", first.type, first.name, season?.poster ?: part.showPoster, // an episode's own picture is a still

                season?.year ?: first.year, line2 = line2, payload = if (season != null) listOf(season) else episodes, partial = season == null)
        }
        val some = titles.count { it.partial }
        val count = plural(R.plurals.seasons, titles.size)
        val at = Settings.watchlists(this).likedAt()
        val updated = at.takeIf { it > 0 }?.let(::updatedLine).orEmpty()
        val meta = (if (some == 0) count else count + MyListsView.DOT + plural(R.plurals.mylists_with_some_episodes, some)) +
            (if (updated.isEmpty()) "" else MyListsView.DOT + updated)
        return ListEntry("liked:seasons", ListSource.LIKED, getString(R.string.saved_seasons), getString(R.string.section_seasons), titles,
            count, updated, meta, updatedAt = at, seasons = true, emptyLine = getString(R.string.mylists_press_like))
    }

    private fun likedGroup(): ListGroup {
        val dates = Library.listDates(this, profile.id)
        fun sortDate(title: JSONObject) = dates.getString(title.optString("_id"), null) ?: title.optString("_ctime")
        fun library(type: String, name: Int, short: Int): ListEntry? {
            val saved = savedTitles(type).sortedByDescending(::sortDate)
            val titles = saved.map { json ->
                val item = libraryItem(json)
                ListTitle(item.id, item.type, item.name, item.savedPoster, metas[item.id]?.year ?: json.text("releaseInfo"), payload = item)
            }
            if (titles.isEmpty()) return null
            val count = plural(R.plurals.saved_titles, titles.size)
            // The newest like (the list is newest first): "Updated …".
            val at = saved.firstOrNull()?.let(::sortDate)?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
            val updated = at.takeIf { it > 0 }?.let(::updatedLine).orEmpty()
            return ListEntry("liked:$type", ListSource.LIKED, getString(name), getString(short), titles, count, updated,
                if (updated.isEmpty()) count else count + MyListsView.DOT + updated, updatedAt = at,
                emptyLine = getString(R.string.mylists_press_like))
        }
        val entries = listOfNotNull(library("movie", R.string.saved_movies, R.string.tab_movies), library("series", R.string.saved_shows, R.string.tab_shows),
            likedSeasons())
        val name = getString(R.string.lbx_liked)
        // Nothing liked: an empty card for each of the three kinds (the design's "Liked is three of them" since Liked Seasons A).
        if (entries.isEmpty()) return ListGroup(ListSource.LIKED, name, "", listOf(R.string.saved_movies, R.string.saved_shows, R.string.saved_seasons).map { ListEntry("liked:none:$it", ListSource.LIKED, getString(it), "", emptyList(), getString(R.string.mylists_nothing_liked),
            getString(R.string.mylists_press_like), "", dashed = R.drawable.ic_heart_line, inert = true) }, "0", false)
        return ListGroup(ListSource.LIKED, name, plural(R.plurals.watchlist_count, entries.size), entries, entries.sumOf { it.titles.size }.toString(), false)
    }

    private fun letterboxdGroup(): ListGroup? = letterboxdGroup(customize = true)

    private fun letterboxdGroup(customize: Boolean): ListGroup? {
        val name = getString(R.string.tab_letterboxd)
        if (!lbxConnected) return ListGroup(ListSource.LETTERBOXD, name, "", listOf(ListEntry("lbx:none", ListSource.LETTERBOXD,
            getString(R.string.mylists_connect_lbx), "", emptyList(), getString(R.string.mylists_stremboxd_needed), getString(R.string.mylists_set_up_in_customize), "",
            dashed = R.drawable.ic_letterboxd_line, inert = true, action = { toast(getString(R.string.mylists_connect_lbx_how)) })), "0", false)
        // My Lists follows Letterboxd's catalog switches at display time, keeping disabled lists warm for re-enable.
        // Movies/Shows placements have their own switches and continue to use the complete lists.
        val state = HomeStyle.rowsOn(this, LETTERBOXD)
        val lists = lbxLists.orEmpty().mapNotNull { e ->
            if (!customize) e
            else if (e.id == "lbx:friends") {
                val enabled = lbxFriendCatalogs.filter { state.optBoolean(it.first.id, true) }
                if (enabled.size == lbxFriendCatalogs.size) e
                else buildLetterboxdEntries(enabled).singleOrNull()
            } else e.takeIf { state.optBoolean(it.id.removePrefix("lbx:"), true) }
        }.takeIf { it.isNotEmpty() } ?: return null
        return ListGroup(ListSource.LETTERBOXD, name, plural(R.plurals.watchlist_count, lists.size), lists, lists.sumOf { it.titles.size }.toString(), false)
    }

    /** Letterboxd's lists from the Stremboxd add-on: the saved answers first (no network), then any it never saved. */
    private fun loadLetterboxdLists(fresh: Boolean = false) {
        lbxLoading = true
        val key = profile.authKey
        background({
            val addon = (Stremio.savedAddons(key) ?: Stremio.addons(key)).firstOrNull { Stremboxd.installed(it.id) }
            addon?.let { a ->
                val catalogs = a.catalogs.filter { c ->
                    LetterboxdLanding.onPage(c, true) && !LetterboxdLanding.friends(c.id) && LetterboxdLanding.group(c.id) != R.string.lbx_popular_group
                }
                // All at once on Letterboxd's own pool (the rows' four), each: its saved copy, else the network, else (failed)
                // its saved copy after all; none at all hides that list (null) and tries again on a later visit.
                LetterboxdLanding.byDefault(catalogs) { it.id }.map { c ->
                    c to letterboxdCatalogs.submit<Pair<List<Meta>, Long>?> {
                        val saved = if (fresh) null else a.savedCatalog(c)
                        if (saved != null) saved to (a.savedCatalogAt(c) ?: 0L)
                        else runCatching { a.catalog(c, timeoutMs = 8_000) to System.currentTimeMillis() }
                            .getOrElse { a.savedCatalog(c)?.let { it to (a.savedCatalogAt(c) ?: 0L) } }
                    }
                }.map { (c, job) -> c to job.get() }
            }
        }) { result ->
            if (!currentProfile()) return@background // never publish another profile's lists or seed its seen markers
            lbxLoading = false
            val found = result.getOrNull()
            lbxConnected = result.isFailure || found != null
            lbxFailedAt = if (result.isFailure || found?.any { it.second == null } == true) System.currentTimeMillis() else 0L
            val loaded = found.orEmpty().mapNotNull { (c, got) -> got?.let { Triple(c, it.first, it.second) } }
            if (loaded.isNotEmpty() || !result.isFailure || lbxLists == null) {
                lbxAt = loaded.associate { "lbx:${it.first.id}" to it.third }
                lbxLists = letterboxdEntries(loaded.map { it.first to it.second }) // preserve warm lists on a failed refresh
            }
            if (fresh && !isFinishing) toast(getString(if (lbxFailedAt == 0L) R.string.updates_up_to_date else R.string.library_edit_failed))
            if (page == Page.LIBRARY && !isFinishing) redrawLibrary()
            else if (page.hasGenreShortcuts && !isFinishing) { pinnedEntries.remove("lbx"); drawListRows() }
        }
    }

    private fun letterboxdEntries(lists: List<Pair<Addon.Catalog, List<Meta>>>): List<ListEntry> {
        lbxFriendCatalogs = lists.filter { LetterboxdLanding.group(it.first.id) == R.string.lbx_friends_watchlists }
        return buildLetterboxdEntries(lists)
    }

    private fun buildLetterboxdEntries(lists: List<Pair<Addon.Catalog, List<Meta>>>): List<ListEntry> {
        fun entry(id: String, name: String, metas: List<Meta>, at: Long): ListEntry {
            // "New" (owner note 8): titles not there when the list was last opened; a list seen for the first time has none.
            val seen = lbxSeen(id)
            val fresh = if (seen == null) emptySet() else metas.map { it.id }.filterNot(seen::contains).toSet()
            if (seen == null) saveLbxSeen(id, metas)
            val newTag = getString(R.string.mylists_new_tag)
            val titles = metas.map { m -> ListTitle(m.id, m.type, m.name, m.poster, m.year, payload = m,
                tag = newTag.takeIf { m.id in fresh }, tagStart = true) }
            val count = plural(R.plurals.saved_titles, metas.size)
            val news = fresh.size
            /** "87 Titles · 5 New", the new count in red (design rule 5). */
            val counted = android.text.SpannableStringBuilder(count).apply {
                if (news == 0) return@apply
                append(MyListsView.DOT)
                val from = length
                append(newCountLabel(news))
                setSpan(android.text.style.ForegroundColorSpan(HomeStyle.LIST_RED), from, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            // In the Index, under Letterboxd, a leading "Letterboxd" is dropped ("Watchlist"); elsewhere the full name.
            val short = name.removePrefix(getString(R.string.tab_letterboxd)).trim().ifEmpty { name }
            return ListEntry(id, ListSource.LETTERBOXD, name, short, titles, counted, "", counted, news = news, updatedAt = at, syncs = true,
                emptyLine = getString(R.string.mylists_add_on_lbx))
        }
        val (friends, own) = lists.partition { LetterboxdLanding.group(it.first.id) == R.string.lbx_friends_watchlists }
        val mine = own.map { (c, metas) -> entry("lbx:${c.id}", LetterboxdLanding.name(c.id)?.let(::getString) ?: c.name, metas, lbxAt["lbx:${c.id}"] ?: 0L) }
        // Friends' watchlists are one list: everyone's titles, each once.
        val theirs = friends.takeIf { it.isNotEmpty() }?.let { f ->
            entry("lbx:friends", getString(R.string.lbx_friends_watchlists), f.flatMap { it.second }.distinctBy { it.id },
                f.mapNotNull { lbxAt["lbx:${it.first.id}"] }.maxOrNull() ?: 0L)
        }
        // In Letterboxd's own order: yours, then your friends', then the other lists.
        val yours = own.count { LetterboxdLanding.group(it.first.id) == R.string.lbx_yours }
        return mine.take(yours) + listOfNotNull(theirs) + mine.drop(yours)
    }

    /** The titles a Letterboxd list had when it was last opened, per profile and list (null: never seen). */
    private fun lbxSeen(id: String): Set<String>? = getSharedPreferences("settings", MODE_PRIVATE)
        .getString(Settings.profileKey(this, "showing:MyLists:lbxSeen:$id"), null)?.let { raw -> runCatching { org.json.JSONArray(raw).strings().toSet() }.getOrNull() }

    private fun saveLbxSeen(id: String, metas: List<Meta>) = getSharedPreferences("settings", MODE_PRIVATE).edit()
        .putString(Settings.profileKey(this, "showing:MyLists:lbxSeen:$id"), org.json.JSONArray(metas.map { it.id }).toString()).apply()

    // Show on a Page: which pages show a list as a row, by the list's id, kept as Customize Home keeps rows.
    private fun listsOn(page: String): List<String> {
        val on = HomeStyle.rowsOn(this, page)
        val ids = on.keys().asSequence().filter { on.optBoolean(it) }.toList()
        return orderedRows(HomeStyle.rowOrder(this, page), ids) { it }
    }

    private fun listPageName(page: String) = getString(when (page) {
        LISTS_ON_MOVIES -> R.string.tab_movies
        LISTS_ON_SHOWS -> R.string.tab_shows
        else -> R.string.tab_my_list
    })

    private fun pagesChip(e: ListEntry): String? {
        val on = LIST_PAGES.filter { it != LISTS_ON_MY_LISTS && e.id in listsOn(it) } // My Lists is this page
        return when (on.size) {
            0 -> null
            1 -> getString(R.string.mylists_on_page, listPageName(on[0]))
            else -> resources.getQuantityString(R.plurals.mylists_on_pages, on.size, on.size)
        }
    }

    /** One row per page ("Row 2 of 3" in tungsten, or "Off"); OK turns it on (at the bottom) or off; Back is Done. */
    private fun showListOnPage(e: ListEntry, focus: Int = 0) {
        val names = LIST_PAGES.map(::listPageName) + getString(R.string.mylists_customize_home_dots)
        var shownRows: List<TextView> = emptyList()
        /** My Lists says "Pinned"; Movies/Shows keep "Row 2 of 3", or "Off", at the row's end. */
        fun mark(rows: List<TextView>) = LIST_PAGES.forEachIndexed { i, p ->
            val on = listsOn(p)
            val at = on.indexOf(e.id)
            val row = rows[i]
            val end = EndText(android.graphics.Paint(row.paint), if (at < 0) getString(R.string.mylists_off)
                else if (p == LISTS_ON_MY_LISTS) getString(R.string.mylists_pinned)
                else getString(R.string.mylists_row_of, at + 1, on.size), if (at < 0) TEXT_3 else TUNGSTEN)
            end.setBounds(0, 0, end.intrinsicWidth, end.intrinsicHeight)
            row.setCompoundDrawablesRelative(null, null, end, null)
            row.compoundDrawablePadding = dp(24)
        }
        // The mock's panel: 880 wide (at 1920), the title left, the list's name under it, then the help across the panel.
        val help = text(getString(R.string.mylists_show_on_page_help), SMALL, color = TEXT_2).apply {
            includeFontPadding = false
            setPadding(dp(12), 0, dp(12), dp(12))
            minWidth = resources.displayMetrics.widthPixels * 880 / 1920 - dp(24) // the list's own padding makes it 880
            maxWidth = minWidth
        }
        choose(getString(R.string.mylists_show_on_page), names, message = e.name, focus = focus,
            header = false, extra = help, stay = true, shown = { rows -> shownRows = rows; mark(rows) }) { i ->
            if (i == LIST_PAGES.size) { lastChoose?.dismiss(); openSettings("mylists"); return@choose }
            val p = LIST_PAGES[i]
            val on = e.id in listsOn(p)
            HomeStyle.setRowOn(this, p, e.id, !on)
            if (!on) HomeStyle.saveRowOrder(this, p, HomeStyle.rowOrder(this, p).filter { it != e.id } + e.id)
            mark(shownRows) // in place: the panel stays, the remote stays on its row
            redrawLibrary()
        }
    }

    private fun openSettings(customize: String) =
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(CUSTOMIZE_EXTRA, customize))

    /** A list card's hold menu, or ([on]: its own page) what can be done from there: no Open, and no Show on a Page (owner, 2026-12-21). */
    private fun myListMenu(e: ListEntry, on: Screen) {
        val actions = buildList<Pair<String, () -> Unit>> {
            if (on === this@MainActivity) {
                add(getString(R.string.mylists_open) to { myLists?.open(e.id) })
                if (e.view == 0) add(getString(R.string.mylists_show_on_page_dots) to { showListOnPage(e) })
            }
            if (e.editable) {
                val list = shownWatchlists.firstOrNull { WATCHLIST_ID + it.name == e.id }
                if (list != null) {
                    add(getString(R.string.profiles_rename) to { on.editWatchlistName(list.name) { name ->
                        for (p in LIST_PAGES) HomeStyle.renameRow(this@MainActivity, p, e.id, WATCHLIST_ID + name)
                        (on as? OpenedListActivity)?.renamed(WATCHLIST_ID + name)
                        redrawLibrary()
                    } })
                    val delete = getString(R.string.search_delete)
                    add(delete to {
                        on.choose(list.name, listOf(getString(R.string.action_cancel), delete),
                            getString(R.string.delete_watchlist_note, plural(list.countLabel, list.items.size)), header = false) {
                            if (it == 1) {
                                Settings.watchlists(this@MainActivity).delete(list.name)
                                for (p in LIST_PAGES) HomeStyle.renameRow(this@MainActivity, p, e.id, null)
                                redrawLibrary()
                            }
                        }
                    })
                }
            }
            if (e.syncs) add(getString(R.string.mylists_sync_now) to {
                if (!lbxLoading) { toast(getString(R.string.mylists_syncing)); loadLetterboxdLists(fresh = true) }
            })
        }
        // A synced list says when it last was, grey at the end of Sync Now: its card and heading no longer do.
        val synced = if (e.syncs && e.updatedAt > 0) updatedLine(e.updatedAt) else null
        if (actions.isNotEmpty()) on.choose(e.name, actions.map { it.first }, header = false, shown = { rows ->
            val row = rows.getOrNull(actions.indexOfFirst { it.first == getString(R.string.mylists_sync_now) })
            if (synced != null && row != null) {
                val end = EndText(android.graphics.Paint(row.paint), synced, TEXT_2)
                end.setBounds(0, 0, end.intrinsicWidth, end.intrinsicHeight)
                row.setCompoundDrawablesRelative(null, null, end, null)
                row.compoundDrawablePadding = dp(24)
            }
        }) { actions[it].second() }
    }

    private val myListsHost = object : MyListsView.Host {
        override fun openTitle(t: ListTitle, on: Screen) {
            when (val p = t.payload) {
                is Item -> if (p.notify?.needsId == true) on.notifyMenu(watchTitle(p)) { play(p, on = on) } else openDetails(p, on)
                is WatchTitle -> { leftForTitle = true; on.startActivity(if (p.part != null) guideIntent(p) else homeDetailsIntent(p.type, p.id, p.name, p.poster, p.background, null, null)) }
                is List<*> -> (p.firstOrNull() as? WatchTitle)?.let { leftForTitle = true; on.startActivity(guideIntent(it)) } // Liked Seasons
                is Meta -> { leftForTitle = true; on.startActivity(homeDetailsIntent(p.type, p.id, p.name, p.poster, p.background, null, p.logo)) }
            }
        }

        override fun titleMenu(t: ListTitle, list: ListEntry?, on: Screen) {
            val first = list?.takeIf { it.source == ListSource.WATCHLISTS }?.id?.removePrefix(WATCHLIST_ID)
            when (val p = t.payload) {
                is Item -> {
                    val film = p.notify
                    when {
                        film?.show != null -> on.choose(p.name, listOf(getString(R.string.notify_open),
                            getString(if (film.show.muted) R.string.notify_me else R.string.notify_stop)), header = false) {
                            if (it == 0) openDetails(p, on) else NotifyMe.set(on, watchTitle(p), film.show.tmdb, film.show.muted)
                        }
                        film?.episode != null -> on.notifyEpisodeMenu(film) { openDetails(p, on) }
                        film != null -> on.notifyMenu(watchTitle(p)) { play(p, on = on) }
                        else -> this@MainActivity.listMenu(p, on)
                    }
                }
                is List<*> -> partMenu(p.filterIsInstance<WatchTitle>(), t.line2, on) // Liked Seasons
                // A saved season or episode: the Like menu only on Liked; in a watchlist, that list's menu (Remove first).
                is WatchTitle -> if (p.part != null && list?.source == ListSource.LIKED) partMenu(listOf(p), on = on)
                    else on.posterActions(p, null, first = first) { redrawLibrary() }.let { rows ->
                        on.choose(if (p.part != null) "${p.name}${MyListsView.DOT}${partLabel(p.part)}" else named(p), rows.map { it.first }, header = false) { rows[it].second() }
                    }
                is Meta -> WatchTitle(p.id, p.type, p.name, p.poster, p.background, p.year).let { w ->
                    on.posterActions(w, null, first = first) { redrawLibrary() }.let { rows -> on.choose(named(w), rows.map { it.first }, header = false) { rows[it].second() } }
                }
            }
        }

        override fun listMenu(e: ListEntry, on: Screen) = myListMenu(e, on)
        override fun pagesChip(e: ListEntry) = this@MainActivity.pagesChip(e)
        override fun toNav() { navItems[page]?.requestFocus() }
        override fun opened(e: ListEntry): ListEntry? {
            if (e.source != ListSource.LETTERBOXD || e.news == 0) return null
            val metas = e.titles.mapNotNull { it.payload as? Meta }
            saveLbxSeen(e.id, metas)
            // The same list with its news seen: no dot, no "5 New" on its card; its "New" tags stay while it is open.
            val count = plural(R.plurals.saved_titles, e.titles.size)
            return ListEntry(e.id, e.source, e.name, e.short, e.titles, count, e.line2, e.meta, updatedAt = e.updatedAt, syncs = true,
                emptyLine = e.emptyLine).also { seen ->
                // A filtered friends view must not replace the complete warm aggregate (needed when re-enabled).
                val cached = if (e.id == "lbx:friends") buildLetterboxdEntries(lbxFriendCatalogs).singleOrNull() ?: seen else seen
                lbxLists = lbxLists?.map { if (it.id == e.id) cached else it }
            }
        }
        override fun say(words: String) = toast(words)

        override fun dress(card: MediaCardView, t: ListTitle, again: Boolean) {
            val one = t.payload as? WatchTitle ?: (t.payload as? List<*>)?.singleOrNull() as? WatchTitle ?: return
            val part = one.part ?: return
            if (t.payload is WatchTitle) { // a watchlist's season or episode: its chip, and an episode's still blurred until watched
                if (!again) card.showPart(part)
                if (part.episode != null) card.refresh(blur = one.spoils(blurParts == true, libraryById, partTicks))
            }
            if (part.episode != null) card.partProgress(part, libraryById[part.show], one.id in partTicks, partLeftOff)
        }

        override fun blurs(t: ListTitle) = (t.payload as? WatchTitle)?.spoils(blurParts == true, libraryById, partTicks) == true

        /** The title itself; for a season or episodes, their show under the list's own poster. */
        override fun metaOf(t: ListTitle): Meta {
            val p = t.payload
            if (p is Meta) return p
            val title = when (p) {
                is Item -> watchTitle(p)
                is List<*> -> p.first() as WatchTitle
                else -> p as WatchTitle
            }
            return Meta(title.copy(id = title.part?.show ?: title.id, poster = t.poster, background = title.background.takeIf { title.part == null },
                description = title.description.takeIf { title.part == null }, year = title.year ?: t.year, part = null).json())
        }

        override fun refresh() {
            readNotify()
            redrawLibrary()
            refreshLibrary?.invoke() // watched, liked or resumed on the title's page
        }

        override fun notifyChanged() { readNotify(); refreshNotify() }
    }

    private fun savedTitles(type: String) = listTitles().filter { (it.optString("type") == "movie") == (type == "movie") }

    private fun clearLibraryHero() {
        cancelBrowseHero()
        heroItem = null
        browseInfo.alpha = 0f
        cardUnderline.visibility = View.INVISIBLE
        resetArt()
    }

    private fun watchTitle(item: Item) = WatchTitle(item.id, item.type, item.name, item.savedPoster, item.art,
        description = item.about.takeIf { it.isNotBlank() }, score = item.letterboxdPoster?.score).withMeta(metas[item.id])

    /** The card's poster rows ([posterActions], A-910) with [like] as its Like row; My Lists redraws after a change. */
    private fun posterRows(item: Item, like: Pair<String, () -> Unit>, on: Screen = this) = on.posterActions(watchTitle(item), like) {
        if (page == Page.LIBRARY) redrawLibrary()
    }

    /** Hold OK on a liked season or episode; on a Liked Seasons poster with several liked episodes, Remove takes them all (after a confirm). */
    private fun partMenu(parts: List<WatchTitle>, what: CharSequence? = null, on: Screen = this) {
        val title = parts.first()
        val part = requireNotNull(title.part)
        val remove = getString(part.likeLabel(true))
        // One "·": "Show Two · S1, 3 Episodes" (precheck 11).
        val label = "${title.name}${MyListsView.DOT}${(what ?: partLabel(part)).toString().replace(MyListsView.DOT, ", ")}"
        val actions = buildList<Pair<String, () -> Unit>> {
            if (parts.size == 1) {
                add(getString(R.string.add_to_a_watchlist) to { on.saveToWatchlist(title) { redrawLibrary() } })
                if (title.id !in partTicks) add(getString(R.string.action_mark_watched) to { markPart(title, on) })
            }
            add(remove to {
                on.choose(remove, listOf(getString(R.string.action_cancel), getString(R.string.action_remove)), label) {
                    if (it == 1) {
                        val store = Settings.watchlists(this@MainActivity)
                        val liked = store.likes()
                        parts.forEach { p -> if (liked.any(p::matches)) store.toggleLike(p) } // only unlikes, never adds one
                        on.confirmLike(part.likedList, false)
                        redrawLibrary()
                    }
                }
            })
        }
        on.choose(label, actions.map { it.first }, header = false) { actions[it].second() }
    }

    /** The screen an action started on, or this one once that is closed: an answer can come after Back. */
    private fun Screen.open() = if (isFinishing) this@MainActivity else this

    private fun markPart(title: WatchTitle, on: Screen) {
        val part = requireNotNull(title.part)
        val key = profile.authKey
        background({
            val addons = Stremio.savedAddons(key) ?: Stremio.addons(key)
            val videos = (addons.savedMeta(title.type, part.show) ?: addons.meta(title.type, part.show))?.videos.orEmpty()
            val first = videos.first { it.season == part.season && (part.episode == null || it.episode == part.episode) }
            val entry = Library.newItem(part.show, title.type, title.name, part.showPoster)
            Stremio.editLibrary(key, part.show, entry) {
                if (part.episode == null) Library.markSeason(it, videos, part.season, true)
                else Library.markEpisode(it, videos, first)
            }
        }) { result ->
            result.onSuccess { updated ->
                library = library.filterNot { it.optString("_id") == part.show } + updated
                if (page == Page.LIBRARY && !isFinishing) redrawLibrary()
            }.onFailure { error ->
                forgetIfSessionGone(error, "mark watched")
                val failure = failureOf(error)
                FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, failure)
                if (page == Page.LIBRARY && !isFinishing) on.open().choose(getString(R.string.library_edit_failed),
                    listOf(getString(R.string.action_try_again), getString(R.string.action_cancel)),
                    getString(failure.advice)) { if (it == 0) markPart(title, on) }
            }
        }
    }

    private fun listMenu(item: Item, on: Screen = this) {
        val neighbor = rows.firstOrNull { it.view.hasFocus() }?.let { r ->
            (r.cards.getOrNull(r.selected + 1) ?: r.cards.getOrNull(r.selected - 1))?.tag
        }
        val original = library.firstOrNull { it.optString("_id") == item.id } ?: return
        val removeLabel = likeLabel(item.type, true)
        // A show also names the one episode it can mark (A-509), until the whole show is finished. Only an episode the
        // details list, by id or else by its numbers (add-on ids can differ), so marking it can't fail on a missing one.
        val code = episodeLabel(item)?.takeUnless {
            val s = original.optJSONObject("state")
            s?.optInt("flaggedWatched") == 1 && s.optLong("timeOffset") == 0L
        }
        val next = code?.let {
            episode(item) ?: episodeNumbers(item.videoId)?.let { (season, number) ->
                metas[item.id]?.videos?.firstOrNull { it.season == season && it.episode == number }
            }
        }
        fun save(remove: Boolean, one: Video? = null, previous: Failure? = null) {
            val key = profile.authKey
            val known = metas[item.id]
            background({
                // A show's episodes are needed to mark it watched; without them only the title would be, so say why.
                val videos = if (remove) emptyList() else (known ?: runCatching {
                        Stremio.addons(key).let { it.savedMeta(item.type, item.id) ?: it.meta(item.type, item.id) }
                    }.getOrElse { if (item.type == "movie") null else throw it })?.videos.orEmpty()
                val dates = if (remove) Library.listDates(this, profile.id) else null
                Stremio.editLibrary(key, item.id, JSONObject(original.toString()), dates) { updated ->
                    if (remove) Library.setInList(updated, false)
                    else if (one == null) Library.markTitleWatched(updated, videos)
                    // Never the whole show for a row that named one episode.
                    else Library.markEpisode(updated, videos, one)
                }
            }) { result ->
                result.fold({ updated ->
                    if (remove) on.confirmLike(item.type, false)
                    previous?.let { FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, it, recovered = true) }
                    library = library.map { if (it.optString("_id") == item.id) updated else it }
                    if (!remove) continuingIds = continuingAfterMark(continuingIds, updated)
                    if (page == Page.LIBRARY) redrawLibrary()
                }) { error ->
                    forgetIfSessionGone(error, "library")
                    val reason = failureOf(error)
                    FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, reason)
                    if (page == Page.LIBRARY && !isFinishing) {
                        on.open().choose(getString(if (remove) R.string.list_update_failed else R.string.library_edit_failed),
                            listOf(getString(R.string.action_try_again), getString(R.string.action_cancel)),
                            getString(reason.advice)) {
                            if (it == 0) save(remove, one, reason)
                        }
                    }
                }
            }
        }
        val remove = removeLabel to {
            on.choose(removeLabel, listOf(getString(R.string.action_cancel), removeLabel), named(watchTitle(item))) {
                if (it == 1) save(true)
            }
        }
        // A-910: the poster menu (Add to a Watchlist, Remove from Liked, its lists), then this list's Mark rows.
        val actions = (if (item.canSave) posterRows(item, remove, on) else listOf(remove)) + listOfNotNull(
            next?.let { getString(R.string.mark_season_watched, code) to { save(false, it) } },
            (getString(if (item.type == "movie") R.string.action_mark_watched else R.string.mark_show_watched) to { save(false) })
                .takeUnless { item.finished })
        on.choose(named(watchTitle(item)), actions.map { it.first }, header = false) { actions[it].second() }
    }

    /** A-821: the card that takes a removed title's place has the remote but stays a poster until the next key. */
    private var quietCard: MediaCardView? = null
    private var removedAt = -1 // where in Continue Watching the title just removed was, for the card after it

    private fun removeFromContinue(item: Item) {
        val original = library.firstOrNull { it.optString("_id") == item.id } ?: return
        val updated = JSONObject(original.toString())
        val offset = Library.hideFromContinueWatching(updated)
        background({ Stremio.saveLibrary(profile.authKey, listOf(updated)) }) { result ->
            result.fold({
                Settings.setHidden(this, Settings.hidden(this)
                    .put(item.id, JSONObject().put("name", item.name).put("timeOffset", offset)))
                library = library.map { if (it.optString("_id") == item.id) updated else it }
                continuingIds -= item.id
                removedAt = rows.firstOrNull { it.continueRow }?.items?.indexOf(item) ?: -1
                android.widget.Toast.makeText(this, getString(R.string.continue_removed, item.name, // owner (A-821): where to put it back, in place of an Undo
                    getString(R.string.menu_settings), getString(R.string.customize_home), getString(R.string.hidden_continue)), android.widget.Toast.LENGTH_LONG).show()
                refreshLibrary?.invoke() // the row (and Google TV's) is drawn again without it
            }) { error ->
                forgetIfSessionGone(error, "continue watching")
                if (!isFinishing) choose(getString(R.string.remove_failed), listOf(getString(R.string.action_ok)), getString(R.string.check_connection)) { }
            }
        }
    }

    private fun setCardLiked(item: Item, liked: Boolean) =
        setLiked(profile, WatchTitle(item.id, item.type, item.name, item.savedPoster, item.art), liked, { forgetIfSessionGone(it, "liked") }) { updated ->
            library = library.filterNot { it.optString("_id") == item.id } + updated
            if (page == Page.LIBRARY) redrawLibrary()
        }

    /** Catalog and Continue Watching cards share list actions. Channels still need a source picker. */
    private fun rowMenu(row: Row, item: Item, continueRow: Boolean) {
        val actions = menuActions(row, item, continueRow)
        choose(if (item.canSave) named(watchTitle(item)) else item.name.ifEmpty { HomeStyle.rowName(this, row.title) },
            actions.map { it.first }, header = false) { actions[it].second() }
    }

    /** What [rowMenu] offers a card: the poster menu (A-910), then the row's own; the Hold OK tip names the same. */
    private fun menuActions(row: Row, item: Item, continueRow: Boolean) =
        buildList<Pair<String, () -> Unit>> {
            if (item.canSave) {
                val liked = Library.inList(library.firstOrNull { it.optString("_id") == item.id })
                addAll(posterRows(item, likeLabel(item.type, liked) to { setCardLiked(item, !liked) }))
            }
            if (continueRow) {
                add(getString(R.string.action_remove_from_continue) to { removeFromContinue(item) })
            } else if (!item.canSave && !HomeStyle.isTile(item.id)) {
                add(getString(R.string.action_choose_source) to { play(item, pick = true) })
            }
            if (!continueRow && row.title.isNotEmpty() && page != Page.LETTERBOXD) {
                add(getString(R.string.action_hide_row, row.headingName) to {
                    HomeStyle.hideRow(getSharedPreferences("settings", MODE_PRIVATE), profile.id, page.label, row.title)
                    showPage(page)
                })
            }
        }

    /**
     * ChadFlix: the Anime row's Showing card, like the Services one: a "Genre  All  ›" line (OK or Right opens All, then
     * genres that go with Animation; a pick comes back here on the line, Left or Back without one), then the sorts, where
     * OK applies genre and sort together.
     */
    private fun animeMenu(row: Row, focus: Int = -1) {
        val movie = page == Page.MOVIES
        val genres = listOf(0 to getString(R.string.filter_all)) + HomeStyle.animeGenres(movie).map { (id, name) -> id to HomeStyle.genreName(this, name) }
        val now = HomeStyle.animeGenre(this, page.label)
        val genre = now
        val changing = "${page.label}:${row.title}" // picking again before it answered: back to the choice last shown
        val genreName = genres.firstOrNull { it.first == genre }?.second ?: genres[0].second
        val lists = HomeStyle.listsFor(movie, "a")
        val current = HomeStyle.showing(this, page.label, "a")
        fun genreMenu() = choose(HomeStyle.detailTitle(HomeStyle.ANIME, getString(R.string.discover_genre), TEXT_3), genres.map { it.second },
            checked = genres.indexOfFirst { it.first == genre }.coerceAtLeast(0), boxed = genres.indices,
            left = { animeMenu(row, 0) }, back = { animeMenu(row, 0) }) { g ->
            // A genre applies at once with the row's sort (an empty answer puts the old one back); the menu stays, on its line.
            if (genres[g].first != now) {
                showingChanged[changing] = "a" to (showingChanged[changing]?.second ?: HomeStyle.choiceOf(this, page.label, "a", movie))
                HomeStyle.setAnimeGenre(this, page.label, genres[g].first)
                rebuildRows?.invoke() ?: showPage(page)
            }
            animeMenu(row, 0)
        }
        val names = listOf("${getString(R.string.discover_genre)}   $genreName") +
            lists.mapIndexed { i, (_, words) -> getString(words) + if (i == 0) " " + getString(R.string.showing_default) else "" }
        val checked = 1 + lists.indexOfFirst { it.first == current }.coerceAtLeast(0)
        val at = if (focus >= 0) focus else if (focus == GENRE_LINE) 0 else checked
        showingFor = changing
        choose(HomeStyle.detailTitle(HomeStyle.ANIME, getString(R.string.showing), TEXT_3), names, checked = checked, focus = at,
            right = { i -> if (i == 0) ({ genreMenu() }) else null }, boxed = 1 until names.size,
            shown = { r -> r[0].opens() }) { i ->
            if (i == 0) return@choose genreMenu() // the Genre line: its own list, then back here on it
            val list = lists[i - 1].first
            if (list == current) return@choose
            showingChanged[changing] = "a" to (showingChanged[changing]?.second ?: HomeStyle.choiceOf(this, page.label, "a", movie))
            HomeStyle.setShowing(this, page.label, "a", list)
            rebuildRows?.invoke() ?: showPage(page)
        }
        showingDialog = lastChoose // the menu just opened, so a choice put back can show in it
    }

    /** ChadFlix: OK on a genre row's Showing tile picks the list the row shows; only that row loads again. */
    private fun showingMenu(row: Row, focus: Int = -1) {
        if (activityCatalog != null) return activityMenu(focus)
        val movie = page == Page.MOVIES
        val key = HomeStyle.rowKey(movie, row.title, page.label) ?: return
        if (key == "a") return animeMenu(row, focus)
        val lists = HomeStyle.listsFor(movie, key)
        val current = HomeStyle.showing(this, page.label, key)
        // Services rows (always kept to the service's own titles, owner A-010): a "Genre  All  ›" line first, as on the Anime row: OK or Right opens All, then TMDb's TV
        // genres; a pick applies at once with the row's sort and comes back here on the line, Left or Back without one.
        val service = key.takeIf { it.startsWith("p") && page == Page.SERVICES }?.drop(1)?.toInt()
        val genreNow = service?.let { HomeStyle.serviceGenre(this, page.label, it) } ?: 0
        val genre = genreNow
        val changing = "${page.label}:${row.title}" // picking again before it answered: back to the choice last shown
        val genres = listOf(0 to getString(R.string.filter_all)) + HomeStyle.genres(false).map { (id, name) -> id to HomeStyle.genreName(this, name) }
        val genreName = genres.firstOrNull { it.first == genre }?.second ?: genres[0].second
        val genreLine = service?.let { listOf("${getString(R.string.discover_genre)}   $genreName") }.orEmpty()
        fun genreMenu() = choose(HomeStyle.detailTitle(HomeStyle.rowName(this, row.title), getString(R.string.discover_genre), TEXT_3), genres.map { it.second },
            checked = genres.indexOfFirst { it.first == genre }.coerceAtLeast(0), boxed = genres.indices,
            left = { showingMenu(row, 0) }, back = { showingMenu(row, 0) }) { g ->
            if (service != null && genres[g].first != genreNow) { // applies at once; an empty answer puts the old one back
                showingChanged[changing] = key to (showingChanged[changing]?.second ?: HomeStyle.choiceOf(this, page.label, key, movie))
                HomeStyle.setServiceGenre(this, page.label, service, genres[g].first)
                rebuildRows?.invoke() ?: showPage(page)
            }
            showingMenu(row, 0)
        }
        val names = genreLine + lists.mapIndexed { i, (_, words) -> getString(words) + if (i == 0) " " + getString(R.string.showing_default) else "" }
        val checked = genreLine.size + lists.indexOfFirst { it.first == current }.coerceAtLeast(0)
        val at = if (focus >= 0) focus else if (focus == GENRE_LINE) 0 else checked
        showingFor = changing
        choose(HomeStyle.detailTitle(HomeStyle.rowName(this, row.title), getString(R.string.showing), TEXT_3), names, checked = checked, focus = at,
            right = { i -> if (service != null && i == 0) ({ genreMenu() }) else null }, boxed = genreLine.size until names.size,
            shown = { r -> if (service != null) r[0].opens() }) { picked ->
            val shown = showingChanged[changing]?.second ?: HomeStyle.choiceOf(this, page.label, key, movie)
            if (service != null && picked == 0) return@choose genreMenu()
            val list = lists[picked - genreLine.size].first
            if (list == current) return@choose
            showingChanged[changing] = key to shown
            HomeStyle.setShowing(this, page.label, key, list)
            rebuildRows?.invoke() ?: showPage(page)
        }
        showingDialog = lastChoose // the menu just opened, so a choice put back can show in it
    }

    // ---------- rows ----------

    /** The rest of a list already in hand, a page at a time: a row of hundreds of cards would be slow to build. */
    private fun later(all: List<Item>): ((Int) -> List<Item>)? =
        if (all.size <= START) null else { from -> all.drop(from).take(PAGE) }

    private val bindAfterRowLayout = object : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
            v.removeOnLayoutChangeListener(this)
            main.post(::updateImages)
        }
    }

    private fun row(title: String, items: List<Item>, more: ((Int) -> List<Item>)? = null, wide: Boolean = false, grid: Boolean = false,
                    continueRow: Boolean = false, subtitle: String? = null, tileLabel: String? = null, tileSub: String? = null): Row =
        Row(title, items, more, wide, grid, continueRow, subtitle, tileLabel, tileSub).also {
        rows += it
        railRowsChanged = true
        if (browseIndex?.side?.isOpen == true) it.headingView.clipBounds = android.graphics.Rect() // arrived under the open Index
        if (page.hasGenreShortcuts && header.hasFocus()) it.view.addOnLayoutChangeListener(bindAfterRowLayout)
        else main.post(::updateImages)
        if (!focusedSomething && mode == Mode.BROWSE) {
            // Rows answer in any order: give slower ones above a moment, then start at the top row, not the quickest.
            main.removeCallbacks(focusTop)
            main.postDelayed(focusTop, 400)
        }
        // A page opened by resting on its name: the remote stays in the top bar and the top row's first title shows
        // above as soon as the top rows are in (they answer within a few tens of ms of each other).
        if (header.hasFocus()) { main.removeCallbacks(heroTop); main.postDelayed(heroTop, 150) }
        main.post(::updateNextRow)
    }

    private val nextRowCheck = Runnable { updateNextRow() }

    private fun updateNextRow(settled: Boolean = true) {
        if (!page.isBrowse || page == Page.LIBRARY || held) return
        val visible = rows.filter { it.view.isAttachedToWindow }.sortedBy { offsetIn(it.view) }
        // No row in use (the remote is on the chips or the top bar): the row sitting in the band counts.
        val following = browseIndex?.side?.isOpen == true
        val active = visible.indexOfFirst { if (following) it.view === browseAnchor else it.active }.takeIf { it >= 0 }
            ?: visible.indexOfFirst { offsetIn(it.view) >= scroller.scrollY - dp(2) }.coerceAtLeast(0)
        // Rows below the active one keep their names hidden: one peeking in at the bottom sat under the caption.
        // The hint on the right names the next row instead.
        // ChadFlix: the next row's title peeks in, dimmed, only when it shows whole: at Large a three-line plot pushes it to
        // the screen's edge, cut in half ("Apple TV+ · Trending", tv5-second).
        // Right after a move ([settled] false) the new title's plot isn't laid out yet: the next heading waits for the check
        // 300 ms on, so it never shows and then goes (review-rc6b); the rest are set at once.
        val shownBottom = (if (slideAnim != null) slideTarget else scroller.scrollY) + scroller.height // where a slide ends
        visible.forEachIndexed { i, row ->
            if (i == active + 1 && !settled) return@forEachIndexed
            row.peek(i <= active || (i == active + 1 && offsetIn(row.headingView) + row.headingView.height <= shownBottom))
        }
        val next = visible.getOrNull(active + 1)
        nextRowHint.text = next?.let { "⌄  ${HomeStyle.rowName(this, it.title)}" } ?: ""
        if (page.polishedRail) next?.let { it.items.getOrNull(it.selected)?.let(::warm) }
        nextRowHint.visibility = View.GONE // ChadFlix: the next row shows itself
        nextRowHint.post(::clearHint)
    }

    private val focusTop = Runnable {
        if (focusedSomething || mode != Mode.BROWSE) return@Runnable
        focusedSomething = true
        if (header.hasFocus() && !jump) return@Runnable
        jump = false
        firstRow()?.focusFirst()
    }

    private val heroTop = Runnable {
        if (pageHold.holding) return@Runnable // the last page still shows: its title stays until [pageSwapped]
        val first = firstRow()?.takeIf { header.hasFocus() && mode == Mode.BROWSE } ?: return@Runnable
        if (page == Page.LETTERBOXD) {
            if (returnedToNotices) return@Runnable
            browseAnchor = first.view
            browseInfo.translationY = offsetIn(first.view).toFloat() // Header focus leaves the notices above this rail.
        }
        // ChadFlix: placed under its card before it shows, as Down will place it (a Showing tile row starts at card 1);
        // it used to show at translationX 0, under the tile, then jump one card right on Down.
        first.items[first.selected].takeIf { it !== heroItem }?.let { first.pin(first.selected, snap = true); fill(it); showHero(it) }
    }

    /** The row nearest the top of the page: where Up goes back to the cinema from. */
    private fun firstRow(): Row? = rows.filter { it.view.isAttachedToWindow }.minByOrNull { offsetIn(it.view) }

    // ChadFlix (A-004): a page opened from the top bar keeps the last page's rows on screen, moved as they are into the
    // scroller's overlay (no copy, no layout), while its own rows fill in hidden underneath. Once its first rows have
    // their pictures (or the remote goes down into it, or there's nothing more coming, or SwapHold.LIMIT_MS passes from the
    // first switch of a run) the two swap in one frame: never a black page or empty cards between. Only the frames of a
    // swap pay for the check (a few Ints per row, nothing allocated).
    private val pageHold by lazy {
        SwapHold(scroller, content, ::newPageReady, ::pageSwapped)
    }
    private var heldRows: List<Row> = emptyList()
    private var heldArtReset = false // the last page's wash goes with its rows, at the swap
    private var continuePending = false // Continue Watching's saved answer is still being read: it may top the page
    private var firstSectionPending = false // the first catalog row hasn't answered: a lower row may not stand in for it
    private var holdLowerRows = true // rows below the first wait for it ([releaseLowerRows])
    private val deferredRows = ArrayList<() -> Unit>()
    private val releaseRows = Runnable { releaseLowerRows() }

    /** The rows below the first go in, in the same turn as the first (no frame between). */
    private fun releaseLowerRows() {
        holdLowerRows = false
        main.removeCallbacks(releaseRows)
        if (deferredRows.isEmpty()) return
        val waiting = deferredRows.toList()
        deferredRows.clear()
        waiting.forEach { it() }
    }
    private var catalogsPending = false // the page's first batch of catalog rows hasn't all answered
    private var pageKeyAt = 0L // the key that opened the page (a rest on its name starts at the key), for the swap's log

    /** Something the held page waits on changed without a redraw of its own: check again on the next frame. */
    private fun pageNews() = pageHold.poke()

    /** Nothing more is coming for the opening page soon (no rows, a failure, all first answers in). */
    private fun openingSettled(continueToo: Boolean = false) {
        firstSectionPending = false
        releaseLowerRows()
        catalogsPending = false
        // Start the release posters with the other Movies rows, before the first Down.
        if (page == Page.MOVIES || page == Page.HOME) rows.firstOrNull { it.title == HomeStyle.CALENDAR }?.calendarPreview()
        if (continueToo) continuePending = false
        pageNews()
    }

    private fun newPageReady(): Boolean {
        if (!header.hasFocus()) return true // the remote went down into the new page
        if (continuePending) return false
        // The top row and the one peeking in below it: by index, no iterator each frame.
        var top: Row? = null
        var topY = Int.MAX_VALUE
        var next: Row? = null
        var nextY = Int.MAX_VALUE
        for (i in 0 until rows.size) {
            val r = rows[i]
            if (!r.view.isAttachedToWindow || !r.view.isLaidOut) continue
            val y = offsetIn(r.view)
            if (y < topY) { next = top; nextY = topY; top = r; topY = y }
            else if (y < nextY) { next = r; nextY = y }
        }
        if (top == null) return !catalogsPending && !firstSectionPending // an empty or failed page shows at once
        // The first catalog row is waited for only when it would be the top row: under Continue Watching it arrives
        // below, so Continue's posters alone open the page (never slower than before).
        if (firstSectionPending && !top.continueRow) return false
        if (!top.picturesShown()) return false
        // The next row's posters only when they peek in on screen ([updateImages] loads no lower ones while the remote
        // is in the bar); one not built yet isn't waited for.
        return next == null || nextY + next.scroller.top >= scroller.height || next.picturesShown()
    }

    /** Before [showPage] clears the page: its rows on screen stay drawn, over the new page's, until [pageSwapped]. */
    private fun holdPage(artGoes: Boolean): Boolean {
        // Each held view moves by the scroll it had; [showPage]'s scrollTo(0, 0) below puts it back where it was.
        val kept = pageHold.hold() ?: return false
        if (kept.isNotEmpty()) { // a new hold (a page still filling under one keeps it: it's the page the viewer last saw)
            heldRows = rows.filter { r -> kept.any { isInside(r.view, it) } }
            last = null // never a way back down to a card that's leaving
        }
        heldArtReset = heldArtReset || artGoes
        return true
    }

    /** The held page has gone and the new one shows, in the same frame, its first title above it (not when dropped). */
    private fun pageSwapped(reason: String?) {
        heldRows.forEach { r -> r.cards.forEach { it.unload() } }
        heldRows = emptyList()
        if (isDestroyed) return
        if (heldArtReset) { heldArtReset = false; resetArt() }
        if (reason == null) return
        if (page.hasGenreShortcuts) pageRails()
        if (header.hasFocus()) {
            main.removeCallbacks(heroTop)
            heroTop.run()
            browseInfo.animate().cancel()
            browseInfo.alpha = if (heroItem != null) 1f else 0f
        }
        rows.forEach { r -> if (r.view.isAttachedToWindow) r.cards.forEach { it.settleFade() } }
        val why = if (reason == "ready" && !header.hasFocus()) "down" else reason
        android.util.Log.d("Alder", "page ${page.label}: swapped in ${android.os.SystemClock.uptimeMillis() - pageKeyAt} ms after the key ($why)")
    }

    private fun measureFirstRow(g: Int, opened: Long) {
        val decor = window.decorView
        val observer = decor.viewTreeObserver
        rowDrawListener?.let(observer::removeOnPreDrawListener)
        val label = page.label
        val bounds = Rect()
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (scroller.alpha <= 0f || content.alpha <= 0f || !rows.any { row ->
                        row.view.isShown && row.view.alpha > 0f &&
                            row.cards.firstOrNull()?.getGlobalVisibleRect(bounds) == true
                    }) return true
                decor.viewTreeObserver.removeOnPreDrawListener(this)
                rowDrawListener = null
                decor.postOnAnimation {
                    if (g == generation && !isDestroyed) {
                        android.util.Log.d("Alder", "page $label: first row visible in ${android.os.SystemClock.uptimeMillis() - opened} ms")
                        if (g == 1) reportFullyDrawn()
                    }
                }
                return true
            }
        }
        rowDrawListener = listener
        observer.addOnPreDrawListener(listener)
    }

    /**
     * One row of wide art cards along the bottom of the screen; only the focused row shows, the art fills the rest.
     * Left and right are handled here rather than by Android's focus search, so the row slides in one smooth motion,
     * one card per press, and its ends stop the remote.
     */
    /**
     * A row of cards. With [more], it asks for the titles after the ones it has when the remote gets near its end (a
     * catalog's next page, or the rest of a long library), and stops once an answer brings nothing new. A [wide] row
     * (Continue Watching) shows 16:9 art with the name, time left and progress on the card, two poster columns wide, and
     * ends on the same foot line as the poster rows.
     */
    private inner class Row(val title: String, first: List<Item>, private var more: ((Int) -> List<Item>)?, val wide: Boolean = false,
                            val grid: Boolean = false, val continueRow: Boolean = false, subtitle: String? = null,
                            private val tileLabel: String? = null, private val tileSub: String? = null) {
        private val compact = page == Page.LIBRARY
        private val hasCaption = compact
        private val coverRow = first.firstOrNull()?.cover != null // Letterboxd lists: one line of names, so the rows below rise
        private val cardWidth = if (grid) listPosterWidth else dp(if (wide) WIDE_W else CARD_W)
        private val cardHeight = if (grid) listPosterWidth * 3 / 2 else dp(if (wide) WIDE_H else CARD_H)
        val homeRow = !wide && !grid && !compact // browse posters widen when focused
        private val polishedRail = page.polishedRail
        private val gap = if (grid) LIST_GAP else HomeStyle.CARD_GAP
        val cardStep = cardWidth + dp(gap)
        val items = first.toMutableList()
        var friendsFeed: List<Meta>? = null // entire displayed answer, including cards the rail has yet to bind
        private var fetching = false
        var pendingUpdate: (() -> Unit)? = null
        val turned = CinemaOnly.turned // ChadFlix: a film hidden, or shown again, since this row was built rebuilds it
        var discovery = false // ChadFlix: its films were left out as it was built ([leftOutOfRow]); one hidden since leaves it ([leave])
        private var dropped = 0
        private var leaving = false // [leave] moving the remote off a film that goes: the neighbour widens at once // films [leave] took out: [fetchMore] goes on from where the row's list stands
        var active = false
        var loaded = false
        private var posterBuffer = -1

        private val endInset = when {
            grid -> (artW - cardWidth * LIST_COLUMNS - dp(gap) * (LIST_COLUMNS - 1)) / 2
            homeRow || compact -> dp(HomeStyle.INSET)
            else -> dp(PAD)
        }
        // Movies and Shows: the row starts beside the side rail and still ends at the inset (the last poster cut there).
        private val inset get() = endInset + if (homeRow) sideShift else 0
        /** One of My Lists' lists pinned to this page (Show on a Page), or Notify Me: the side Index's Pinned. */
        var pinSource: ListSource? = null
        val rail = HorizontalCardRail(
            screen = this@MainActivity,
            cardGapPx = dp(gap),
            paddingStartPx = inset,
            paddingTopPx = dp(when { grid -> LIST_TOP_ROOM; else -> ROW_TOP_ROOM }),
            paddingEndPx = endInset,
            paddingBottomPx = when { hasCaption -> dp(LIST_FACTS_GAP); compact -> dp(24); grid -> dp(GRID_ROW_BOTTOM); coverRow -> rowBottom - coverSlack; else -> rowBottom },
            wideMotion = wide,
            rightFadePx = if (polishedRail) dp(30) else 0,
            cullLeft = !homeRow, // the card before the focused one peeks in at the left edge
        ).apply {
            onScroll = {
                if (homeRow && this.held) {
                    // Keep posters ahead of a long hold without rebinding each passing title.
                    val block = scroller.scrollX / (4 * cardStep)
                    if (block != posterBuffer) {
                        posterBuffer = block
                        loadRest(this@Row, postersAhead = true)
                    }
                } else if (!verticalHeld) {
                    if (scroller.hasFocus()) {
                        listFacts?.translationX = (selected * cardStep - scroller.scrollX).toFloat()
                        placeCaption()
                    }
                    loadRest(this@Row)
                }
            }
            if (page.isBrowse) onHoldStart = {
                posterBuffer = -1
                beginBrowseHold()
            }
            onHoldEnd = {
                if (page.isBrowse && !verticalHeld) settle()
                preview?.deferDetach()
            }
        }
        val cards: MutableList<MediaCardView> get() = rail.cards
        val scroller: HorizontalScrollView get() = rail.scroller
        val selected: Int get() = rail.selected

        /** ChadFlix: the cards on screen have their pictures (or names) in; [pageSwapped] can show the row. Ints only. */
        fun picturesShown(): Boolean {
            val step = cardStep
            if (step <= 0) return true
            val x = scroller.scrollX
            val w = if (scroller.width > 0) scroller.width else resources.displayMetrics.widthPixels
            val end = minOf(cards.size, (x + w + step - 1) / step) // [cardLoadWindow]'s visible cards
            for (i in x / step until end) if (!cards[i].pictureShown) return false
            return true
        }

        // The row the remote is in has a bright title; the next one, peeking in below, is a quiet hint.
        // One line, always: the row band is measured for one, and a second would push the cards off the screen.
        // ChadFlix: a genre row's title names its list, "Action · Trending".
        private val list = if (subtitle == "") null else subtitle ?: if (homeRow && (page.hasGenreShortcuts || page == Page.SERVICES)) HomeStyle.rowList(this@MainActivity, page.label, page == Page.MOVIES, title) else null
        private val shownTitle = if (page == Page.LETTERBOXD) title else HomeStyle.titleCase(HomeStyle.rowName(this@MainActivity, title)) // All Genres in the app's language
        private val quietTitle = if (first.firstOrNull()?.notify != null)
            // "Notify Me · 2 Ready": the name bold, the count red (design C 4 and 5).
            android.text.SpannableString(if (subtitle.isNullOrEmpty()) shownTitle else HomeStyle.detailTitle(shownTitle, subtitle, HomeStyle.LIST_RED)).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, shownTitle.length, 0)
            }
        else if (compact) android.text.SpannableString("$shownTitle  •  $subtitle").apply {
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, shownTitle.length, 0)
            setSpan(android.text.style.ForegroundColorSpan(TEXT_2), shownTitle.length, length, 0)
            setSpan(android.text.style.RelativeSizeSpan(0.76f), shownTitle.length, length, 0)
        } else list?.let { HomeStyle.detailTitle(shownTitle, it, TEXT_3) } // grey and smaller, selected or not (design rule 9)
        /** The row's name as its heading reads ("All Genres · Trending"), for its hold menu's Hide (A-918). */
        val headingName = if (subtitle == null && list != null) "$shownTitle · $list" else shownTitle
        // All Activity: the next day row peeks in at full strength, so a short first row doesn't look like all there is.
        private val feed = activityCatalog != null
        private val quiet = if (feed) 1f else QUIET
        private val heading = text(shownTitle, HomeStyle.ROW_TITLE, bold = !compact, color = HomeStyle.WHITE).onArt().apply {
            quietTitle?.let { text = it }
            setPadding(inset, 0, dp(PAD), 0)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            if (!compact) maxWidth = dp(PAD + HERO_W) // a long "Because you watched…" stops at the hero's width
            alpha = quiet
            if (grid) visibility = View.GONE
        }
        val listFacts = if (hasCaption) text("", SMALL, bold = true, color = HomeStyle.WHITE).apply {
            setSingleLine()
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.INVISIBLE
        } else null
        val view: View = column(Gravity.START, heading, scroller).apply {
            if (wide) setPadding(0, dp(CARD_H - WIDE_H), 0, 0)
            listFacts?.let { addView(it, LinearLayout.LayoutParams(cardWidth, posterCaptionLineHeight).apply {
                marginStart = inset
                bottomMargin = dp(LIST_ROW_GAP)
            }) }
        }

        // ChadFlix: a genre row starts with its Showing tile: Up and Down land on the first title after it, and while the
        // remote is on the tile or that first title the row doesn't scroll, so the tile stays in view.
        private val tileRow = (homeRow || compact) && first.firstOrNull()?.id?.let(HomeStyle::isTile) == true
        private var tileLook: ((Int) -> Unit)? = null
        private var calendarCount: TextView? = null
        private var uncounted: TextView? = null // the tile's week count, still to come after its posters ([countWeek])
        private var counting = false
        private fun pinOf(i: Int) = if (tileRow && i <= 1) 0 else i
        private fun styleTile() = tileLook?.invoke(when { cards.firstOrNull()?.isFocused == true -> 2; active -> 1; else -> 0 })

        init {
            items.forEach { item -> append(makeCard(item), item) }
            if (tileRow && cards.size > 1) rail.selectIndex(1)
        }

        @Suppress("UNUSED_PARAMETER")
        private fun append(card: MediaCardView, item: Item) = rail.appendCard(card)

        // ChadFlix: a card's focus finds its place in the row when it comes ([leave] can take cards out before it).
        private fun makeCard(item: Item) = MediaCardView(
            screen = this@MainActivity,
            titleName = item.name,
            posterUrl = item.poster,
            artUrl = item.art,
            widthPx = cardWidth,
            heightPx = cardHeight,
            wide = wide,
            grid = grid,
            dimAlpha = if (grid) GRID_DIM else if (feed) 0f else HomeStyle.ROW_DIM,
            progress = item.progress,
            finished = item.type != "series" && item.finished,
            newEpisodes = item.newEpisodeCount,
            continueRow = continueRow.also { item.onContinue = it },
            live = item.live,
            settled = item.settled,
            liftShadow = !page.hasGenreShortcuts,
            home = homeRow || compact,
            wideW = if (homeRow && item.cover == null && item.release == null && !HomeStyle.isTile(item.id)) dp(HomeStyle.WIDE_W) else 0,
        ).apply {
            if (title == HomeStyle.CALENDAR && (item.release != null || HomeStyle.isTile(item.id))) {
                payload = item
                tag = item.cardTag
                dim(!active, animate = false)
                if (item.release == null) {
                    calendarCount = calendarTile(this@MainActivity)
                    setOnClickListener { startActivity(calendarIntent().withBarCounts().putExtra("tab", false)) }
                } else {
                    releaseCaption(this@MainActivity, item.release)
                    releaseActions(this, item.release)
                }
                setOnFocusChanged { has ->
                    if (has) { focus(cards.indexOf(this)); fetchTitleSoon(null); showHero(item) }
                }
                return@apply
            }
            // posterhd: a catalog poster that fails tries MetaHub's for an IMDb title before the stretched 16:9 art. Made with the
            // card, not with every catalog item's data.
            posterBackup = item.posterBackup ?: item.poster?.let { listed ->
                metahubPoster(item.id)?.takeIf { it != listed && !Images.missing(it) }
            }
            if (page == Page.LETTERBOXD) {
                posterFallback = item.letterboxdPoster?.wrapper
                item.activity?.takeIf { it.name != null }?.let { friend ->
                    showFriendBadge(letterboxdText.pill(friend), item.newActivity)
                }
            }
            // ChadFlix: "In Cinemas" or "Watched" where such a film still shows (My Lists, Letterboxd); discovery rows leave
            // them out ([leftOut]). Continue Watching keeps its time: a film rewatched part-way isn't marked.
            val film = item.notify
            if (film != null) notifyCorner(film, notifyInTheaters(film)).let { (status, detail) -> showNotify(film, status, detail) }
            else if (!continueRow) CinemaOnly.mark(this, item.type, item.id)
            logoUrl = item.logo
            // ChadFlix: a genre row's More tile looks like All Activity's ("More ›"), white while focused.
            val more = HomeStyle.isMore(item.id)
            var moreLook: ((Int) -> Unit)? = null
            if (more) bindTile = {
                moreLook = HomeStyle.dressTile(this@MainActivity, this, "", getString(R.string.menu_more), activityTile = true)
            }
            if (!more && HomeStyle.isTile(item.id)) tileLook = HomeStyle.dressTile(this@MainActivity, this,
                if (item.feedCatalog != null) item.about else getString(R.string.showing), tileLabel ?: list.orEmpty(), activityTile = item.feedCatalog != null,
                sub = tileSub)
            dim(grid || !active, animate = false)
            payload = item
            tag = item.cardTag
            val cover = item.cover
            if (cover != null) {
                cover.card = this
                showWatchlist(null, coverCount(cover), cover.pictures, cover.faceStatus)
                setOnFocusChanged { has -> if (has) { focus(cards.indexOf(this)); fetchTitleSoon(null); showHero(item) } }
                setOnClickListener { if ((cover.count ?: 0) > 0) openList(cover.catalog, item.name) }
                return@apply
            }
            // ChadFlix: a rated poster left off with nothing in its place asks for no details the card didn't need before.
            onRequestMeta = { if ((!homeRow || !held) && (wantsMeta || !item.withheld || item.id in metas)) fill(item) }
            item.onFill += {
                setNewEpisodes(item.newEpisodeCount)
                logoUrl = item.logo
                val artChanged = preview != null && isFocused && artUrl != item.art
                if (artChanged) preview?.stop()
                refresh(item.poster, item.art, item.settled)
                rate(this, item, fade = true) // its score came with its details (focused card only)
                if (homeRow && active && !held && cards.getOrNull(selected) === this) { // a late backdrop can move the row
                    val x = scroller.scrollX
                    val target = pin(selected)
                    if (preview != null && (artChanged || target != x) && isFocused && !held) fetchTitleSoon(item)
                }
                onPreviewData?.invoke()
            }
            // Saved shows need episode metadata for their badges even when their poster is already available.
            // Bind one page of cards at a time, including later pages, on the same cache and executor as Home.
            if (page == Page.LIBRARY && item.type != "movie") fill(item)
            // ChadFlix: the widened card's time left ("1h 56m Left") and when it ends.
            if (continueRow) setTimeLeft(item.timeLeft, item.leftMs)
            // ChadFlix: no length saved and the details weren't in yet: the runtime from them gives the bar and time left.
            if (continueRow && item.progress == 0f && item.resumeAt > 0) {
                item.onFill += {
                    val ms = HomeStyle.runtimeMs(showLengthFor(episodeNumbers(item.videoId)?.first, metas[item.id]?.runtime))
                    if (ms > item.resumeAt) {
                        setProgress(item.resumeAt.toFloat() / ms)
                        setTimeLeft(timeLeft(ms, item.resumeAt), ms - item.resumeAt)
                    }
                }
                fill(item)
            }
            // ChadFlix: the next episode isn't started yet: the widened card shows its full length ("55m Left"), with no bar.
            if (continueRow && item.nextEpisodePending) {
                val nextUp = {
                    val ms = HomeStyle.nextUpMs(libraryById[item.id], metas[item.id])
                    if (ms > 0) setTimeLeft(timeLeft(ms, 0, unstarted = true), ms)
                    refreshKeptRuntimes(item)
                }
                waitingItems[item.id] = item
                nextUp()
                item.onFill += nextUp
                // Through the held-scroll guard: a card bound mid-hold asks again when it loads after the hold.
                wantsMeta = true
                onRequestMeta?.invoke()
            }
            setOnFocusChanged { has ->
                if (has) {
                    focus(cards.indexOf(this))
                    showHero(item)
                    if (homeRow && !held) fetchTitleSoon(item)
                    armTip()
                } else {
                    closeTip()
                    factsClock = null
                    listFacts?.visibility = View.INVISIBLE
                    if (titleWanted === item) fetchTitleSoon(null)
                }
                if (!has && pendingUpdate != null) main.post { if (!view.hasFocus()) pendingUpdate?.let { pendingUpdate = null; it() } }
                styleTile()
                if (has && more) bindTileIfNeeded()
                moreLook?.invoke(if (has) 2 else 0)
            }
            // A channel has no title page to show: OK plays it, and holding OK lists its sources. ChadFlix: a movie in
            // Continue Watching resumes straight away too. A show opens its title page.
            setOnClickListener {
                if (film?.needsId == true) notifyMenu(watchTitle(item)) { play(item) }
                else if (item.feedCatalog != null) openActivityFeed(item.feedCatalog)
                else if (more) startSearch(item)
                else if (HomeStyle.isTile(item.id)) showingMenu(this@Row)
                else if (item.live || (continueRow && item.type == "movie")) play(item) else openDetails(item)
            }
            if (item.feedCatalog != null) {
                contentDescription = getString(R.string.lbx_all_activity)
                return@apply
            }
            onCardHold {
                usedHoldOk()
                when {
                    film?.show != null -> choose(item.name, listOf(getString(R.string.notify_open),
                        getString(if (film.show.muted) R.string.notify_me else R.string.notify_stop)), header = false) { // the poster menu's words
                        if (it == 0) openDetails(item) else NotifyMe.set(this@MainActivity, watchTitle(item), film.show.tmdb, film.show.muted)
                    }
                    film?.episode != null -> notifyEpisodeMenu(film) { openDetails(item) }
                    film != null -> notifyMenu(watchTitle(item)) { play(item) }
                    (compact || feed) && HomeStyle.isTile(item.id) -> showingMenu(this@Row)
                    page == Page.LIBRARY -> listMenu(item)
                    else -> rowMenu(this@Row, item, continueRow)
                }
            }
        }

        fun setHeading(value: CharSequence) { heading.text = value }
        fun peek(show: Boolean) { if (!grid) heading.visibility = if (show) View.VISIBLE else View.INVISIBLE } // a grid row has no name
        val headingView: View get() = heading

        /** In or out of this row: its title brightens or quiets, its cards come forward or settle back. */
        fun light(on: Boolean) {
            if (active == on) return
            active = on
            if (on) peek(true) else {
                if (rail.held) {
                    rail.clearHeld()
                    preview?.deferDetach()
                }
                hideBadge()
                cards.getOrNull(selected)?.expand(false, animate = false) // leaving the row: a poster again at once
                if (tileRow && selected == 0 && cards.size > 1 && title != HomeStyle.CALENDAR) rail.selectIndex(1) // back in, the remote lands on a title
                if (homeRow) rail.scrollToCard(selected, 0, pinOf(selected), snap = true) // and it stays put, near its end too
            }
            styleTile()
            heading.animate().alpha(if (on) 1f else quiet).setDuration(FOCUS_MS).start()
            cards.forEachIndexed { i, c -> c.dim(!on || (grid && i != selected)) } // ChadFlix: the whole row lights up
        }

        fun focusFirst() = rail.focusSelected()

        private var badge: LinearLayout? = null // ChadFlix: the row's one rating badge, on its widened card

        /**
         * ChadFlix: the widened card's rating in its bottom-right corner (its foot is shaded already), from what's known
         * without asking anyone: IMDb (also for "Both"), or Letterboxd from this session's MDBList answers. Nothing until
         * it's known. One badge per row moves to the card the remote is on; other cards have none.
         */
        fun rate(card: MediaCardView, item: Item, fade: Boolean) {
            if (compact || continueRow) return
            if (!homeRow || card.widensBy <= 0 || HomeStyle.isTile(item.id) ||
                !active || cards.getOrNull(selected) !== card) return
            // A-512: the Letterboxd page's films show their score with the friends' poster star ("★ 4.3"), not the three dots.
            val (mark, score) = if (page == Page.LETTERBOXD) R.drawable.ic_lbx_star to item.letterboxdPoster?.score
                else if (ratingPick == "letterboxd") R.drawable.ic_rating_letterboxd to knownLetterboxd(item.id)
                else R.drawable.ic_rating_imdb to (metas[item.id]?.rating ?: item.facts.firstOrNull { it.startsWith("IMDb") }?.removePrefix("IMDb "))
            if (score.isNullOrBlank()) return hideBadge()
            val b = badge ?: HomeStyle.badge(this@MainActivity).also { badge = it }
            if (b.parent !== card) {
                hideBadge()
                card.addView(b, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(8) })
                card.ratingBadge = b
            }
            // Above Continue Watching's bar (6-10 dp up) whenever it's there, even if it came after the badge.
            (b.layoutParams as FrameLayout.LayoutParams).let { lp ->
                val bottom = dp(if (card.hasBar) 16 else 8)
                if (lp.bottomMargin != bottom) { lp.bottomMargin = bottom; b.layoutParams = lp }
            }
            (b.getChildAt(0) as ImageView).setImageResource(mark)
            (b.getChildAt(1) as TextView).text = score
            b.animate().cancel()
            if (fade && card.previewArtAlpha == 1f && card.previewRatingAlpha == 1f) {
                b.alpha = 0f
                b.animate().alpha(1f).setDuration(FOCUS_MS).start()
            } else b.alpha = card.previewRatingAlpha
        }

        fun hideBadge() {
            val b = badge ?: return
            val card = b.parent as? MediaCardView ?: return
            card.removeView(b)
            card.ratingBadge = null
        }

        /** ChadFlix: scrolls to card [index], and the info line starts under it (after the Showing tile, further right). */
        fun pin(index: Int, snap: Boolean = false): Int {
            val target = rail.scrollToCard(index, if (homeRow) cards[index].widensBy else 0, pinOf(index), snap)
            if (active) scrollRail.posterInGutter(homeRow && target > 0)
            if (homeRow && (rail.held || verticalHeld)) return target
            // Kept on screen: near a row's end the card sits far right, and the info box is wider than what's left.
            // The set width, not the measured one: right after a page switch the box may still measure at the old page's width.
            val info = browseInfo.layoutParams as FrameLayout.LayoutParams
            val room = artW - (info.width.takeIf { it > 0 } ?: browseInfo.width) - info.leftMargin - dp(HomeStyle.INSET)
            browseInfo.translationX = if (homeRow || compact) (index * cardStep - target).coerceAtMost(room.coerceAtLeast(0)).toFloat() else 0f
            return target
        }

        /** ChadFlix: a hold ended here: the card the remote stopped on widens (at once after Up/Down, sliding after Left/Right). */
        fun settle(animate: Boolean = true) {
            val card = cards.getOrNull(selected)?.takeIf { it.isFocused } ?: return
            val item = items[selected]
            if (homeRow) {
                card.expand(true, animate)
                rate(card, item, fade = false)
                pin(selected, snap = !animate)
                fill(item)
                askCertificate(item) // where a held scroll stops, as on a focus
                fetchTitleSoon(item)
                if (animate) loadRest(this) // vertical release already refreshed the visible rows
                prefetchNeighbours(this)
            }
            heroItem = item // showInfo owns the single fade from the hold
            showHero(item)
            updateNextRow()
            if (page.isCatalog) markChip(title)
            showInfo()
        }

        /** ChadFlix: the card the remote lands on coming into this row from above or below. */
        val landing: Item? get() = items.getOrNull(selected)

        /**
         * The remote reached card [index]: slide it to the row's start, where the eye already is. Near the end the row
         * stops, so the last card rests at the right margin instead of leaving a hole. Cards that slid into the left
         * margin hide: everything lines up on the margin, with no sliver at the screen's edge. On the right, the next
         * card runs off the screen on purpose, to say there's more.
         */
        fun focus(index: Int) {
            if (page == Page.LETTERBOXD && touched && !focusedSomething) {
                focusedSomething = true
                main.removeCallbacks(focusTop)
            }
            val previous = selected
            val entering = !active // ChadFlix: from another row or the top bar: the card is wide at once, no slide
            if (entering) {
                friendsFeed?.let {
                    friendsFeed = null
                    if (sameBadgeSource(items.firstOrNull()?.feedCatalog)) friendCount(it, entered = true)
                }
                scrollRail.enteringRow(homeRow && scroller.scrollX > 0)
                val at = railRows.indexOf(this)
                if (browseIndex == null && at >= 0) scrollRail.showRow(railTotal, at, false, true)
            }
            rail.selectIndex(index)
            if (!rail.held && !verticalHeld) main.post { if (!verticalHeld) loadMoreSections?.invoke() }
            if (active) {
                if (previous != index && grid) { cards[previous].dim(true); cards[index].dim(false) }
            } else light(true)
            if (homeRow) { // ChadFlix: the old card goes back to a poster, the new one widens; its neighbours' backdrops come ahead
                if (previous != index) cards.getOrNull(previous)?.expand(false, animate = !leaving)
                if (held) {
                    hideBadge()
                    pin(index, snap = entering)
                    if (index >= items.size - AHEAD) fetchMore()
                    return
                }
                if (quietCard !== cards[index]) cards[index].expand(true, animate = !entering && !leaving)
                if (items[index].cover == null) for (i in listOf(index - 1, index + 1)) {
                    items.getOrNull(i)?.art?.let { Images.prefetch(it, dp(HomeStyle.WIDE_W), look = cards[i].look.picture, wide = true) }
                }
            }
            if (homeRow) { // (My Lists' compact rows never show a badge)
                hideBadge()
                rate(cards[index], items[index], fade = false)
            }
            if (!held && entering) prefetchNeighbours(this) // ChadFlix: also beside rows that never widen
            if (page.isBrowse) updateNextRow(settled = false)
            if (page.isCatalog) markChip(title)
            if (!grid) fill(items[index])
            if (!held && !grid) askCertificate(items[index])
            cards[index].load()
            if (index >= items.size - AHEAD) fetchMore()
            // Racing past, the cards beside aren't where the remote will stop: fetching their art would only queue
            // full-screen downloads and decodes that compete with the row's own pictures.
            if (!held && !grid) if (items[index].cover == null) listOf(index - 1, index + 1).mapNotNull { items.getOrNull(it) }.forEach(::warm)
            if (grid) {
                cards[index].show(true)
                moreHint.alpha = 0f
                return
            }
            val targetScroll = pin(index, snap = entering || leaving)
            loadRest(this@Row)
            val beyond = rail.hasCardsBeyond(targetScroll, dp(PAD) / 2)
            moreHint.animate().alpha(if (beyond && mode == Mode.BROWSE && !page.isBrowse) 0.9f else 0f).setDuration(FOCUS_MS).start()
            moreHint.translationY = if (wide) dp((CARD_H - WIDE_H) / 2).toFloat() else 0f
            if (!grid && wideRow != wide) {
                wideRow = wide
                browseInfo.layoutParams = (browseInfo.layoutParams as FrameLayout.LayoutParams).apply {
                    bottomMargin = heroBottom // ChadFlix: wide cards end on the posters' foot line, so the info line stays put
                }
            }
        }

        fun calendarPreview() {
            val count = calendarCount ?: return
            if (compact || fetching) return
            val g = generation
            fetching = true
            background<Pair<ReleasePage, List<Item>>?>({
                val data = Releases.load(this@MainActivity, ReleaseWindow(java.time.LocalDate.now()), ReleaseFilters()) { generation == g }
                if (data.failed) return@background null // next visit to the tile can try again
                data to data.movies.take(12).map { film ->
                    val m = film.meta
                    Item(m.id, "movie", m.name, m.poster, null, null, m.description.orEmpty(), film.rowFacts,
                        null, 0f, false, release = film).apply { filled = true; settled = true }
                }
            }) { result ->
                fetching = false
                if (generation != g) return@background
                val (data, fresh) = result.getOrNull() ?: return@background
                calendarCount = null
                if (fresh.isNotEmpty()) appendItems(fresh) // the posters first: the count may read more pages
                countWeek(count, data)
            }
        }

        /**
         * The tile's count is the whole week's (design c5): the pages past the first few too, within one budget, while this page
         * is on screen. One at a time; one stopped (the page left, or out of time) is asked again on a later visit ([fetchMore]).
         */
        private fun countWeek(count: TextView, from: ReleasePage) {
            uncounted = count
            if (counting || !resumedNow) return // Home behind another page (Calendar): asked when it's back ([retryCount])
            counting = true
            val g = generation
            val p = pauses
            background({
                val window = ReleaseWindow(java.time.LocalDate.now())
                val all = if (from.weekCount != null) from
                    else Releases.whole(this@MainActivity, window, ReleaseFilters(), from) { generation == g && pauses == p }
                val saved = Settings.watchlists(this@MainActivity).all().flatMap { list -> list.items.map { it.id } }.toSet()
                all?.weekCount?.let { it to all.movies.count { f -> f.meta.id in saved || f.imdb in saved } }
            }) { result ->
                counting = false
                if (generation != g) return@background
                if (pauses != p) { if (resumedNow) retryCount(); return@background } // stopped by a pause: back on, asked again
                val week = result.getOrNull() ?: return@background
                uncounted = null
                calendarWeek = week
                count.text = plural(R.plurals.cal_count, week.first)
                if (cards.first().isFocused && heroItem === items.first()) bindCalendarFacts(items.first())
            }
        }

        /** A week count a pause stopped, asked again now the page is back ([onResume]) or the remote nears the row's end. */
        fun retryCount() { uncounted?.let { countWeek(it, ReleasePage()) } }

        /**
         * ChadFlix: films a verdict hid after this discovery row was built ([CinemaOnly.hides]) leave it where it stands (owner
         * 2026-12-17: a film in theaters is on no browse row): the cards after them close up, the row keeps its place, and the
         * remote on one goes to its neighbour. False while the row or the page is moving: nothing is laid out mid-scroll, and
         * the caller asks again.
         */
        fun leave(): Boolean {
            if (!discovery || !homeRow) return true
            // Moving first: a few field reads, so the poll while a row glides or the remote is held costs nothing.
            if (rail.gliding || rail.held || verticalHeld || slideAnim != null || cards.any { it.resizing }) return false
            val gone = items.indices.filter { items[it].type == "movie" && CinemaOnly.hides(items[it].id) }
            if (gone.isEmpty()) return true
            if (gone.size == items.count { !HomeStyle.isTile(it.id) }) return true // none left: the row goes at the page's next build
            val at = cards.indexOfFirst { it.isFocused }
            if (at in gone) ((at + 1 until cards.size).firstOrNull { it !in gone } ?: (at - 1 downTo 0).firstOrNull { it !in gone })
                ?.let { // its own focus, with the hero and info; wide at once where the film was, so nothing bounces
                    leaving = true
                    try { cards[it].requestFocus() } finally { leaving = false }
                }
            for (i in gone.asReversed()) {
                cards[i].unload()
                items.removeAt(i)
                rail.removeCard(i)
            }
            dropped += gone.size
            // The card the row stood on stays put; posters that slid in from the right come in.
            if (active) pin(selected, snap = true) else rail.scrollToCard(selected, 0, pinOf(selected), snap = true)
            loadRest(this)
            return true
        }

        private fun fetchMore() {
            if (calendarCount != null) {
                if (touched && !catalogsPending) calendarPreview() // retry a failed preview on a later visit
                return
            }
            retryCount()
            val more = more ?: return
            if (fetching) return
            fetching = true
            val from = items.size + dropped
            val g = generation
            val letterboxd = page == Page.LETTERBOXD
            background({ if (letterboxd && g != generation) emptyList() else more(from) }) { result ->
                fetching = false
                if (letterboxd && g != generation) return@background
                val known = items.map { it.cardTag }.toSet()
                val new = result.getOrElse { return@background }.filter { it.cardTag !in known } // a failed page can be asked again
                if (new.isEmpty()) { this.more = null; return@background }
                // ChadFlix: a film hidden since the row's list was made stays out ([leave]); its place in the list still counts.
                val fresh = if (discovery) new.filterNot { it.type == "movie" && CinemaOnly.hides(it.id) }.also { dropped += new.size - it.size } else new
                if (fresh.isNotEmpty()) appendItems(fresh)
            }
        }

        private fun appendItems(fresh: List<Item>) {
            for (item in fresh) {
                val card = makeCard(item)
                items += item
                append(card, item)
                card.show(homeRow) // shows once focus moves near, like the cards past the right margin (home rows don't cull)
            }
            if (loaded) loadRest(this@Row, postersAhead = homeRow && (rail.held || verticalHeld))
            if (active && !grid) rail.strip.post {
                if (active) {
                    placeCaption()
                    val beyond = rail.hasCardsBeyond(scroller.scrollX, dp(PAD) / 2)
                    moreHint.animate().alpha(if (beyond && mode == Mode.BROWSE && !page.isBrowse) 0.9f else 0f).setDuration(FOCUS_MS).start()
                }
            }
        }
    }

    // ---------- items ----------

    /**
     * ChadFlix: a saved show's details carry each episode's runtime from the small file its title page keeps (TMDB's, read from
     * disk, nothing asked), so Continue Watching's corner and line read the same minutes as More Episodes.
     */
    private fun keptRuntimes(type: String, id: String) = type != "movie" && libraryById.containsKey(id)

    /** Art, logo and facts the catalog didn't send, fetched once per title from the meta addon. */
    private fun fill(item: Item) {
        if (item.filled || item.cover != null || HomeStyle.isTile(item.id)) return // ChadFlix: the Showing tile has no details to fetch
        item.filled = true
        if (!item.resume || !isMetaExpired(item.type, metaFetchedAt[item.id], META_REFRESH_MS)) {
            metas[item.id]?.let { applyMeta(item, it); return }
        }
        // A library series past its 6 h: last time's details show now, so its art doesn't wait on the network.
        val stale = metas[item.id]?.also { applyMeta(item, it) }
        val key = profile.authKey
        val kept = keptRuntimes(item.type, item.id)
        metaPool.execute {
            Plots.readSaved(item.type, item.id)
            // Last time's details from disk when fresh; the network for unseen titles or library series past TTL.
            val ttl = if (item.resume && item.type != "movie") META_REFRESH_MS else null
            val saved by lazy { Stremio.savedAddons(key).orEmpty() }
            val remote by lazy { runCatching { Stremio.addons(key) } }
            val resolved = resolveMetaWithOfflineFallback(
                ttl = ttl,
                readSaved = { age -> saved.savedMeta(item.type, item.id, age, keptRuntimes = kept) },
                fetchRemote = { remote.getOrThrow().meta(item.type, item.id, keptRuntimes = kept) },
            )
            main.post {
                if (isDestroyed) return@post
                if (resolved == null) return@post if (stale != null) Unit else metas[item.id]?.let { applyMeta(item, it) } ?: settle(item)
                cacheMeta(item.id, resolved.meta, preservedMetaTimestamp(resolved.fresh, metaFetchedAt[item.id]))
                if (stale == null) return@post applyMeta(item, resolved.meta)
                // Already showing: only what a newer copy changes (new episodes, a waiting episode's length), without settling
                // the card again.
                val count = newEpisodeCount(item.id, resolved.meta)
                item.facts = facts(resolved.meta)
                if (item.art == null) item.art = artFor(item, resolved.meta)
                val entry = libraryById[item.id]
                val nextUpChanged = item.nextEpisodePending && HomeStyle.nextUpMs(entry, stale) != HomeStyle.nextUpMs(entry, resolved.meta)
                if (item.resume && count != item.newEpisodeCount) refreshSideSoon()
                if (count != item.newEpisodeCount || nextUpChanged) { item.newEpisodeCount = count; item.onFill.forEach { it() } }
                redrawIfShowing(item)
            }
        }
    }

    /** The title-free backdrop kept when the title last started playing ([Tmdb.saveBackdropLater]), else its details' picture. */
    private fun artFor(item: Item, m: Meta) = Tmdb.savedBackdrop(item.id) ?: m.background

    private fun applyMeta(item: Item, m: Meta) {
        if (item.art == null) item.art = artFor(item, m)
        if (item.logo == null) item.logo = m.logo
        if (item.canSave && m.activity == null) Plots.best(item.id, m.description)
        if (item.about.isEmpty()) item.about = m.description ?: ""
        if (item.facts.isEmpty() || item.resume) item.facts = facts(m)
        if (item.resume) {
            val count = newEpisodeCount(item.id, m)
            if (count != item.newEpisodeCount) refreshSideSoon()
            item.newEpisodeCount = count
        }
        // Home's first title (the first card the remote lands on): next launch starts on its art and logo.
        if (cinema.firstOrNull() === item && item.art != null) getSharedPreferences("home", MODE_PRIVATE).edit()
            .putString("art:${profile.id}", item.art).putString("logo:${profile.id}", item.logo).apply()
        settle(item)
    }

    /** [item] has all it will get: cards, the hero and the cinema waiting on it go ahead. */
    private fun settle(item: Item) {
        item.settled = true
        item.onFill.forEach { it() }
        redrawIfShowing(item)
    }

    /** The hero or cinema showing [item] picks up its newest details. */
    private fun redrawIfShowing(item: Item) {
        if (heroItem === item && mode == Mode.BROWSE) showHero(item)
        if (mode == Mode.CINEMA && cinema.getOrNull(cinemaAt) === item) showCinema(cinemaAt)
    }

    private fun facts(m: Meta) = listOfNotNull(
        m.genres.take(2).joinToString(", ").ifEmpty { null }, m.year, m.rating?.let { "IMDb $it" },
    )

    // A channel's square or wide picture is its logo, and stands in for the title's logo above the cards.
    private fun metaItem(m: Meta, rowGenres: Set<String> = emptySet(), newActivity: Boolean = false) =
        metaRowItem(m, rowGenres, newActivity, null)

    private fun metaRowItem(m: Meta, rowGenres: Set<String>, newActivity: Boolean, listTitle: ListTitle?): Item {
        val listed = m.letterboxdPoster?.picture ?: listTitle?.poster ?: m.poster
        val shown = Images.shownPoster(m.id, listed) // never a rated one, worked out once here
        return Item(
            m.id, m.type, m.name, shown, Tmdb.savedBackdrop(m.id) ?: m.background, // a kept title-free one only
            m.logo ?: Images.logoFor(m.id) ?: m.poster?.takeIf { isLiveType(m.type) && m.posterShape in listOf("square", "landscape") },
            if (m.activity == null) m.description.orEmpty() else "", facts(m),
            null, 0f, resume = false, catalogTrailers = m.trailerStreams, letterboxdPoster = m.letterboxdPoster, activity = m.activity,
            catalogTrailerYtId = m.trailerYtId, newActivity = newActivity, rowGenres = rowGenres,
            posterFallback = listTitle?.posterFallback?.takeIf { m.letterboxdPoster == null } ?: listed.takeIf { it != shown },
        ).apply { if (canSave) Plots.best(id, about) }
    }

    private data class HomeLibrary(
        val list: List<JSONObject>,
        val continuing: List<JSONObject> = emptyList(),
        val metadata: Map<String, MetaResolution> = emptyMap(),
    ) {
        val continuingIds = continuing.mapTo(HashSet()) { it.optString("_id") }
    }

    private fun prepareLibrary(
        list: List<JSONObject>,
        known: Map<String, Meta>,
        knownFetchedAt: Map<String, Long>,
        key: String,
        savedLists: Boolean,
        offline: Boolean = false,
    ): HomeLibrary {
        Tmdb.readSavedBackdrops() // the kept title-free pictures, once, before any card is made from them
        if (savedLists) return HomeLibrary(list)
        val addons by lazy { Stremio.savedAddons(key).orEmpty() }
        val remote by lazy { runCatching { Stremio.addons(key) } }
        val fetch: ((String, String) -> Meta?)? = if (offline) null else { type, id -> remote.getOrThrow().meta(type, id, keptRuntimes = type != "movie") }
        val found = mutableMapOf<String, MetaResolution>()
        val continuing = Library.continueWatching(list) { item, videoId ->
            val id = item.optString("_id")
            val type = item.optString("type")
            val ttl = if (type != "movie") META_REFRESH_MS else null
            val freshKnown = known[id]?.takeIf { !isMetaExpired(type, knownFetchedAt[id], META_REFRESH_MS) }
            val meta = freshKnown ?: found[id]?.meta ?: resolveMetaWithOfflineFallback(
                ttl = ttl,
                readSaved = { age -> addons.savedMeta(type, id, age, keptRuntimes = type != "movie") },
                fetchRemote = fetch?.let { f -> { f(type, id) } },
            )?.also { found[id] = it }?.meta ?: known[id]
            val video = meta?.videos?.firstOrNull { it.id == videoId }
            video != null && !isEpisodeAired(video.released)
        }
        return HomeLibrary(list, continuing, found)
    }

    private fun libraryItem(item: JSONObject): Item {
        val s = item.optJSONObject("state") ?: JSONObject()
        val videoId = Library.savedVideoId(item)
        val id = item.getString("_id")
        // ChadFlix: a player that saved no length (duration 0) leaves no bar or time left; the title's runtime stands in.
        val duration = s.optLong("duration").takeIf { it > 0 } ?: HomeStyle.runtimeMs(showLengthFor(episodeNumbers(videoId)?.first, metas[id]?.runtime))
        val offset = Library.resumeAt(item, videoId)
        val pending = Library.nextEpisodePending(item)
        val progress = Library.progress(duration, offset)
        val type = item.optString("type")
        val saved = item.text("poster")
        // ChadFlix: no saved poster, or a saved one that fails: MetaHub's for an IMDb title before the 16:9 art (posterhd).
        val plain = metahubPoster(id)
        val poster = Images.shownPoster(id, saved) ?: plain.takeIf { saved == null }
        return Item(
            id, type, item.text("name")?.takeIf { it.isNotBlank() } ?: getString(R.string.addons_unavailable), poster,
            null, Images.logoFor(id), "", emptyList(), videoId, progress,
            resume = offset > 0 || library.any { it.optString("_id") == id },
            timeLeft = timeLeft(duration, offset), leftMs = if (offset > 0) (duration - offset).coerceAtLeast(0) else 0,
            resumeAt = offset, nextEpisodePending = pending,
            finished = Library.finished(item),
            newEpisodeCount = newEpisodeCount(id, metas[id], item),
            showRowRating = false, // Saved titles and Continue Watching use libraryItem; catalog copies keep their badge.
            posterFallback = saved.takeIf { it != poster },
            posterBackup = plain?.takeIf { it != poster && !Images.missing(it) },
        )
    }

    private fun newEpisodeCount(id: String, meta: Meta?, entry: JSONObject? = libraryById[id]): Int {
        if (meta == null || entry == null) return 0
        return Library.newEpisodeCount(entry, meta.videos, Settings.episodeBadges(this), ::isEpisodeAired)
    }

    /** Resume: straight to the sources for the episode Continue Watching points at; with [pick] (held OK) they're all listed. */
    private fun play(item: Item, pick: Boolean = false, on: Screen = this) {
        if (resolvingStreams != null) return
        releasePreview()
        leftForTitle = true
        val videoId = item.videoId ?: item.id
        val videos = metas[item.id]?.videos.orEmpty()
        val next = videos.getOrNull(videos.indexOfFirst { it.id == videoId } + 1)?.takeIf { videos.any { it.id == videoId } }
        val episode = episodeLabel(item)
        val intent = Intent(this, StreamsActivity::class.java)
            .putExtra("fromHome", true) // no title page under the player, even through Sources
            .putExtra("type", item.type).putExtra("id", item.id).putExtra("name", item.name).putExtra("poster", item.savedPoster)
            .putExtra("videoId", videoId).putExtra("nextVideoId", next?.id).putExtra("pick", pick)
            .putExtra("background", item.art ?: metas[item.id]?.background) // the title-free picture the card shows (review-rc6)
            .putExtra("logo", metas[item.id]?.logo ?: item.logo)
            .putExtra("still", videos.firstOrNull { it.id == videoId }?.thumbnail)
            .putExtra("blurStill", stillSpoils(Settings.blurThumbnails(this), libraryById[item.id], videos, videoId))
            .putExtra("runtime", episode(item)?.runtime?.let(::runtime) ?: showLengthFor(episodeNumbers(videoId)?.first, metas[item.id]?.runtime))
            .putExtra("episode", listOfNotNull(episode, episode(item)?.title?.takeIf { it.isNotBlank() }).joinToString(DOT).ifEmpty { null })
            .putExtra("label", listOfNotNull(item.name, episode).joinToString("  ·  "))
            // ChadFlix: no resumeAt from the card. It's drawn before the player's last save (back from the player, the row
            // waits on Stremio), so the player reads the place itself: the TV's saved library, its own last save included.

        if (pick || Settings.alwaysList(this)) {
            on.startActivity(intent)
            return
        }

        on.startActivity(Intent(this, PlayerActivity::class.java).putExtras(intent))
    }

    private fun openDetails(item: Item, on: Screen = this) {
        releasePreview()
        leftForTitle = true
        main.removeCallbacks(factsTask)
        main.removeCallbacks(titleTask) // ChadFlix: the title page asks for its pictures itself now
        val details = homeDetailsIntent(item.type, item.id, item.name, item.savedPoster, item.art, item.videoId, item.logo)
        item.notify?.episode?.let {
            details.putExtra("savedSeason", it.season).putExtra("savedEpisode", it.number)
            val store = NotifyMe.store(this)
            store.list?.let { list -> store.write(list.readEpisode(it.key)) }
        }
        on.startActivity(details)
    }

    // ---------- vertical movement ----------

    /** Shows the focused row in the row band. */
    private fun snapTo(focused: View) {
        val rowView = rows.firstOrNull { isInside(focused, it.view) }?.view ?: return
        if (page == Page.LETTERBOXD) returnedToNotices = false
        browseAnchor = rowView.takeIf { page.isBrowse }
        if (browseAnchor != null) return slideRows(browseRowTarget(rowView))
        val top = offsetIn(rowView)
        val viewportHeight = scroller.height - if (page.isGrid) dp(SAFE_BOTTOM) else 0
        val target = if (page.isGrid) gridScrollTarget(scroller.scrollY, viewportHeight, top, rowView.height) else top.coerceAtLeast(0)
        if (page.isGrid) scroller.smoothScrollTo(0, target) else slideRows(target)
    }

    private var browseAnchor: View? = null
    private var returnedToNotices = false
    private fun revealLeadingNotices() {
        if (page != Page.LETTERBOXD || (scroller.scrollY == 0 && (slideAnim == null || slideTarget == 0))) return
        if (firstRow()?.let { offsetIn(it.view) > 0 } != true) return
        returnedToNotices = true
        heroItem = null
        slideRows(0)
    }

    private fun browseRowTarget(row: View): Int {
        val top = offsetIn(row)
        // On this tab, every film rail is taller than 64 dp. Only leading notices can fit in this space.
        val inset = if (page == Page.LETTERBOXD) pinnedNoticeHeight(top, dp(64)) else 0
        if (page == Page.LETTERBOXD) browseInfo.translationY = inset.toFloat()
        return (top - inset).coerceIn(0, (content.height - scroller.height).coerceAtLeast(0))
    }

    /** The page behind the side Index follows it to [row]: as Down would, but a jump of more than two rows lands at once. */
    private fun sideFollow(row: Row) {
        browseAnchor = row.view
        row.peek(true)
        val target = browseRowTarget(row.view)
        if (kotlin.math.abs(target - scroller.scrollY) <= 2 * browseRowBlock) return slideRows(target)
        slideAnim.also { slideAnim = null }?.cancel()
        scroller.scrollTo(0, target)
        scrollRail.rowsSettled()
    }

    private var slideAnim: android.animation.ValueAnimator? = null
    private var slideTarget = -1

    /** ChadFlix: the info line fades back in once the rows have stopped. */
    private fun showInfo() {
        if (heroItem != null && mode == Mode.BROWSE && slideAnim == null && !held && browseIndex?.side?.isOpen != true) {
            pendingHeroFacts?.also { pendingHeroFacts = null }?.invoke()
            browseInfo.animate().alpha(1f).setDuration(INFO_IN_MS).setInterpolator(EASE_OUT).start()
        }
    }

    /**
     * ChadFlix: the rows slide to [target] in [ROW_SLIDE_MS] (ScrollView's own smooth scroll took 250 ms). The info line
     * hides at once and fades in as soon as the slide ends, so the last title's words never sit over the incoming card.
     */
    private fun slideRows(target: Int) {
        if (slideAnim != null && target == slideTarget) return // already going there (Left/Right mid-slide)
        browseIndex?.center(target)
        if (scroller.scrollY == target && slideAnim == null) return
        slideAnim.also { slideAnim = null }?.cancel()
        browseInfo.animate().cancel()
        browseInfo.alpha = 0f
        // Up/Down held: the rows keep up with the remote, no eased slide per repeat; the words come back on key-up.
        if (verticalHeld || (page == Page.LIBRARY && shownParts.isNotEmpty() && !animationsOn())) {
            scroller.scrollTo(0, target)
            scrollRail.rowsSettled()
            return
        }
        slideTarget = target
        slideAnim = android.animation.ValueAnimator.ofInt(scroller.scrollY, target).setDuration(ROW_SLIDE_MS).apply {
            interpolator = EASE_OUT
            addUpdateListener { scroller.scrollTo(0, it.animatedValue as Int) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (slideAnim !== animation) return
                    slideAnim = null
                    scrollRail.rowsSettled()
                    showInfo()
                }
            })
        }
        slideAnim?.start()
    }

    private fun libraryPosterWidth() = (artW - dp(2 * PAD + LIST_GAP * (LIST_COLUMNS - 1))) / LIST_COLUMNS

    // ---------- memory: pictures only near the screen ----------

    private fun updateImages(refreshNear: Boolean = false) {
        val top = scroller.scrollY
        val tabFocused = page.hasGenreShortcuts && header.hasFocus()
        // ChadFlix: home rows go by one row's height, not the taller scroller's.
        val height = if (!page.isGrid && page != Page.LIBRARY) browseRowBlock else scroller.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        // Requests run newest first, so the bottom rows are asked for first and the top row last: it loads first.
        val ordered = if (verticalHeld) rows else rows.filter { it.view.isAttachedToWindow }.sortedByDescending { offsetIn(it.view) }
        for (r in ordered) {
            if (verticalHeld && !r.view.isAttachedToWindow) continue
            val y = offsetIn(r.view)
            val near = r.view.hasFocus() || y < top + height * 3 && y + r.view.height > top - height
            val far = !r.view.hasFocus() && (y > top + height * 5 || y + r.view.height < top - height * 3)
            // Only the row on screen and its neighbours (where the remote can go next) stay in the drawing. The rest,
            // hundreds of cards, were walked by the RenderThread every frame though none of them shows.
            r.view.visibility = if (r.view.hasFocus() || y < top + height * (if (page.isGrid) 3 else 2) && y + r.view.height > top - height) View.VISIBLE else View.INVISIBLE
            // An old row stays out of the title area after a genre jump; the focused row remains visible while it slides in.
            r.view.alpha = if (!r.view.hasFocus() && !page.isGrid && y + r.view.height <= top + dp(2)) 0f else 1f
            if (near && (!r.loaded || refreshNear)) {
                // A newly added shelf can still have the previous shelf's position until its first layout.
                if (tabFocused && !r.loaded && (!r.view.isLaidOut || y + r.scroller.top >= top + scroller.height)) continue
                r.loaded = true
                loadRest(r, postersAhead = verticalHeld && r.homeRow)
            } else if (far && r.loaded) {
                r.loaded = false
                r.cards.forEach { it.unload() }
            }
        }
    }

    /** A row scrolled sideways: its cards near the screen load, and cards far away let pictures go. */
    private fun loadRest(r: Row, postersAhead: Boolean = false) {
        if (!r.loaded || (r.homeRow && r.rail.held && !postersAhead)) return
        val step = r.cardStep
        val w = if (r.scroller.width > 0) r.scroller.width else resources.displayMetrics.widthPixels
        val window = cardLoadWindow(r.scroller.scrollX, w, step, r.cards.size)
        for (i in 0 until window.farLeftEnd) {
            if (i != r.selected) r.cards[i].unload()
        }
        if (postersAhead) {
            for (i in window.loadStart until window.loadEnd) r.cards[i].bufferPoster()
        } else if (verticalHeld) {
            // Live rows still need their channel logos as they pass. The rest of the window waits for key-up.
            for (i in window.visibleFirst until window.visibleLast) r.cards[i].load()
        } else cardLoadOrder(window).forEach { r.cards[it].load() }
        for (i in window.farRightStart until r.cards.size) {
            if (i != r.selected) r.cards[i].unload()
        }
    }

    private fun offsetIn(v: View): Int {
        var y = 0
        var cur: View? = v
        while (cur != null && cur !== content) {
            y += cur.top
            cur = cur.parent as? View
        }
        return y
    }

    /** The card What's New was on when Android rebuilt this page under it: it opens there once more. -1: it wasn't open. */
    private var newsAt = -1

    /**
     * "What's new" once after an update, on whichever profile opens Home first: never on a fresh install, and once per
     * version. Versions before this one kept no record, so an update is told from an install by the package's dates.
     */
    private fun whatsNewOnce() {
        // Alder stopped since the last Home visit: ask once to send the report, before any "What's new".
        if (Crashes.unseen(this)) return choose(getString(R.string.report_crashed_title),
            listOf(getString(R.string.report_send), getString(R.string.report_no)), getString(R.string.report_crashed_desc)) {
            if (it == 0) sendReport()
        }
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        val version = Updates.mine(this)
        val seen = prefs.getString("seenVersion", null)
        val again = newsAt.takeIf { seen == version } ?: -1 // closed by a rebuild, not by the viewer
        newsAt = -1
        if (seen == version && again < 0) return
        val mark = { prefs.edit().putString("seenVersion", version).apply() }
        val info = packageManager.getPackageInfo(packageName, 0)
        if (seen == null && info.firstInstallTime == info.lastUpdateTime) return mark() // installed, not updated
        if (!NotifyKinds.updates(this)) return mark() // App Updates covers what changed, too
        whatsNew(version, quiet = true, at = maxOf(again, 0), drawn = mark) // seen only once it is on screen
        if (news == null) mark() // no notes for this version
    }

    // ChadFlix: the Hold OK tip ([HoldOkTip]), once per profile: shown, or the gesture used, and it is over for good.
    private fun tipKey() = Settings.profileKey(this, "holdOkTip")

    private fun seeTip() {
        tipPending = false
        getSharedPreferences("app", MODE_PRIVATE).edit().putBoolean(tipKey(), true).apply()
    }

    private val showTip = Runnable {
        val card = currentFocus as? MediaCardView ?: return@Runnable
        val item = card.payload as? Item ?: return@Runnable
        if (item !== heroItem || !item.canSave || mode != Mode.BROWSE || !(page == Page.HOME || page.hasGenreShortcuts) ||
            !resumedNow || !hasWindowFocus() || held || slideAnim != null || heroAbout.height == 0) return@Runnable
        val row = rows.firstOrNull { card in it.cards } ?: return@Runnable
        seeTip()
        holdTip = HoldOkTip(this, heroStory, heroAbout, menuActions(row, item, row.continueRow).map { it.first })
        main.postDelayed(tipTimeout, TIP_MS)
    }

    private val tipTimeout = Runnable { closeTip(fade = true) }

    /** [TIP_WAIT] after a card settles; each move starts the wait again. */
    private fun armTip() {
        if (!tipPending) return
        main.removeCallbacks(showTip)
        main.postDelayed(showTip, TIP_WAIT)
    }

    private fun closeTip(fade: Boolean = false) {
        val tip = holdTip ?: return
        holdTip = null
        main.removeCallbacks(tipTimeout)
        tip.close(fade)
    }

    private fun usedHoldOk() {
        seeTip()
        closeTip()
    }

    /** With the tip up: OK fills its bar and goes on to the card, Back closes only the tip, any other press ends it. */
    private fun tipKeys(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (tipBack && event.keyCode == KeyEvent.KEYCODE_BACK && !(down && event.repeatCount == 0)) {
            if (!down) tipBack = false
            return true
        }
        val tip = holdTip ?: return false
        if (cardConfirm(event.keyCode)) {
            if (!down) closeTip() else if (event.repeatCount == 0) tip.hold()
            return false
        }
        if (!down || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) return false
        tipBack = event.keyCode == KeyEvent.KEYCODE_BACK
        closeTip(fade = tipBack)
        return tipBack
    }

    // Signed out elsewhere (or the session expired): the profile stays, with its settings, and signs in again.
    // [where]: which call Stremio rejected, record only the local call site and profile, never the server response.
    private fun forgetIfSessionGone(error: Throwable, where: String) {
        if (failureOf(error) != Failure.SIGN_IN || isFinishing) return
        android.util.Log.i("Alder", "SIGN_OUT: profile ${profile.id} after $where")
        Profiles.markSignedOut(this, profile.id)
        startActivity(Intent(this, ProfilesActivity::class.java).putExtra("signIn", profile.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private companion object {
        private val letterboxdCatalogs = java.util.concurrent.Executors.newFixedThreadPool(4)
        val cacheReads = java.util.concurrent.Executors.newSingleThreadExecutor()
        // Title details, newest request first, so the cards on screen get theirs before the ones scrolled past.
        val metaPool = Images.newestFirst(6)
        // The age rating (IMDb's) for the cards the remote reaches, newest first, never holding up their details.
        val certReads = Images.newestFirst(2)
        const val META_REFRESH_MS = 6 * 60 * 60 * 1000L // 6h: pick up new seasons/episodes for library series
        const val HEADER_H = 76 // dp
        const val WHATS_NEW_WAIT = 1_500L // ms after Home opens: its first row draws before the pop-up covers it
        const val TIP_WAIT = 800L // ms a card rests before the Hold OK tip takes its plot's place
        const val TIP_MS = 10_000L // then the plot comes back
        const val HOLD_DRAW_MS = 300L // A-025: the longest the screen waits for Continue Watching's saved copy
        // 2:3 posters, six and a bit across (56 + 7 × 120 + 6 × 16 = 992 of 960 dp): the seventh runs off the edge to
        // say there's more, like the TV apps the layout follows.
        const val CARD_W = HomeStyle.CARD_W
        const val CARD_H = HomeStyle.CARD_H
        // Continue Watching: 16:9, four across (4 × 200 + 3 × 16 = 848 dp, the row between the margins).
        const val WIDE_W = 200
        const val WIDE_H = WIDE_W * 9 / 16
        const val LIST_GAP = 12
        const val LIST_COLUMNS = 6
        const val LIST_TOP_ROOM = 8 // dp above a grid row for the focused poster's growth
        const val GRID_HERO_TOP = HEADER_H + 46
        const val GRID_TOP = GRID_HERO_TOP + 68
        const val GRID_ROW_BOTTOM = 20
        const val INFO_W = 360 // the cinema's line
        const val NAV_R = 18 // dp: the top bar's pills
        const val NAV_GAP = 10 // dp between them
        const val WARM_AFTER = 3000L // ms after launch before other pages' posters are fetched ahead
        const val BADGE_INTERVAL = 60 * 60 * 1000L // like the diary, at most hourly while browsing
        const val BADGE_DEFER_MS = 400L // defer a text change while the rail or tab pill is moving
        const val FILL_AFTER = 10_000L // ms after Continue Watching is shown before its missing title-free pictures are looked up
        const val FILL_QUIET_MS = 3_000L // ms the remote must have been still for that, and between batches
        const val SWITCH_WAIT = 300L // ms the remote rests on a page's name before it opens: passing over names opens nothing
        const val LOGO_W = 360 // the cinema's title logo
        const val LOGO_H = 100
        private const val LIST_FACTS_GAP = 16
        private const val LIST_ROW_GAP = 32
        const val ROW_TOP_ROOM = 10 // dp between the row title box and its cards (was 2: the title nearly touched the focus border); ROWS_TOP and INFO_GAP give the 8 back, so the cards, info line and peek stay put
        const val SAFE_BOTTOM = 28
        const val CAPTION_BOTTOM = 16 // dp: low enough to leave the focused card a clear gap
        const val HOME_SYNOPSIS_W = HERO_W
        const val HOME_HERO_WAIT = 150L
        const val GENRE_LINE = -2 // ChadFlix: open a Showing menu on its Genre line
        const val ROW_SLIDE_MS = 200L // ChadFlix: Up/Down between rows
        const val INFO_IN_MS = 150L // ChadFlix: the info line, once the rows stop
        const val INFO_STEP_MS = 120L // ChadFlix: the info line, along a row
        const val HOME_ART_EXIT_MS = 100L
        const val HOME_ART_MS = 220L
        const val TITLE_AHEAD_MS = 400L // ChadFlix: resting on a home card this long fetches its title page's pictures
        const val PRELOAD_AFTER_MS = 1000L // ChadFlix: and this long decodes the next rows' pictures ahead ([preloadBelow])
        const val PRELOAD_ROWS = 3
        const val QUIET = 0.75f // the next row remains visible without competing with the active one
        const val HERO_GAP = SECTION_GAP // dp between the focused title's block and the row heading below it
        const val RISE = 200 // dp the rows travel when they come up from the cinema
        // Cards a row starts with (a screenful and a bit), then how many come at a time as the remote nears its end.
        // Building every row's 25 cards at once held the main thread for over a second on a page switch (about 3.6 ms
        // a card), so the first row's posters, already decoded, didn't show until every row was made.
        const val FOCUS_ROOM = 8 // dp around the title block for a focused pill to grow into
        const val START = ROW_START_CARDS
        const val ROW_LATER = 350L // ms after a page opens before its rows out of sight are made
        const val ROW_STAGGER = 60L // ms between them
        const val PAGE = 12
        const val AHEAD = 8 // cards from a row's end when the next page is asked for: early enough that a row of 9 grows before it would stop short of the margin
        const val FIRST = 10 // cards per row loaded before it's scrolled sideways (a screenful, the one past the edge, one more)
        const val CINEMA_MAX = 8
        const val IDLE = 5 * 60_000L // ms without a key before the cinema takes over (the TV's own screensaver: 10 min)
        const val DIM_AFTER = 10_000L
        const val ANIMATION = 16 // TMDB's Animation genre: every anime has it, so the anime genre list leaves it out
        const val GENRE_ROWS = 6 // genre rows (and chips) at most on Shows and Movies
        const val CATALOG_WAIT = 6_000
        const val ADVANCE = 20_000L // ms each cinema title shows
        const val REVEAL_WAIT = 1200L // ms the cinema waits for a title's art and logo before showing its words anyway
    }
}

/** A catalog type's tab name: Anime in the viewer's language, any other type as the add-on writes it. */
internal fun typeTabName(c: Context, type: String) =
    if (type == "anime") c.getString(R.string.tab_anime) else type.replaceFirstChar { it.uppercase() }

/**
 * The top bar's tabs, in Alder's own order, for add-ons that list catalogs of these [types]: Discover, Shows and Movies always,
 * Live for channels, sport or events, one "type:<type>" per other type ([extraPageTypes]), then My List ("library").
 */
internal fun tabsFor(types: List<String>, stremboxd: Boolean = false): List<String> = // ChadFlix: Home, Movies, Shows, Calendar, Services, My Lists first; the rest start hidden
    listOf("home", "movies", "shows", "calendar", "services", "library") + listOfNotNull("letterboxd".takeIf { stremboxd }) + "discover" + listOfNotNull("live".takeIf { types.any(::isLiveType) }) +
        extraPageTypes(types).map { "type:$it" }

internal fun List<Addon>.availableTabs() = tabsFor(flatMap { a -> a.catalogs.map { it.type } }, any { Stremboxd.installed(it.id) })

/**
 * [available] tabs in the order the viewer [saved] in Settings › Tabs. One they never placed (a new add-on's) goes next
 * to the tab it follows in [available]; a saved one that's gone (its add-on removed) is left out.
 */
internal fun orderTabs(saved: List<String>, available: List<String>): List<String> {
    val out = saved.filter { it in available }.distinct().toMutableList()
    available.forEachIndexed { i, id ->
        if (id in out) return@forEachIndexed
        val after = available.take(i).lastOrNull { it in out }
        out.add(if (after == null) 0 else out.indexOf(after) + 1, id)
    }
    return out
}

/** Keep the saved places of add-on tabs that are unavailable in the current menu. */
internal fun saveTabOrder(saved: List<String>, reordered: List<String>): List<String> {
    val remaining = reordered.iterator()
    return saved.distinct().map { if (it in reordered) remaining.next() else it } + remaining.asSequence().toList()
}

/**
 * The catalog types that get a page of their own, in the add-ons' order: all but movie and series (Movies and Shows)
 * and the live ones (Live). A type is a word an add-on picks, so a new one gets a page without a code change.
 */
internal fun extraPageTypes(types: List<String>): List<String> =
    types.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "movie" && it != "series" && !isLiveType(it) }.distinct()

internal fun inYear(titleYear: String?, year: Int): Boolean =
    titleYear?.take(4)?.toIntOrNull() == year

/** A title's [year] ("1999", "2019–2023") in [decade]: 2010 is 2010–2019, 0 is before 1980. No year is in none. */
internal fun inDecade(year: String?, decade: Int): Boolean {
    val y = year?.take(4)?.toIntOrNull() ?: return false
    return if (decade == 0) y < 1980 else y in decade..decade + 9
}

internal fun nextHeroMaxLines(top: Int, minTop: Int, maxLines: Int): Int? =
    (maxLines - 1).takeIf { top < minTop && maxLines > 1 }

/** Returns true when cached in-memory metadata should be refreshed against [ttlMs]. */
internal fun isMetaExpired(
    type: String,
    fetchedAtMs: Long?,
    ttlMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): Boolean = type != "movie" && (fetchedAtMs == null || nowMs - fetchedAtMs >= ttlMs)

internal data class MetaResolution(val meta: Meta, val fresh: Boolean)

/** Returns [nowMs] for freshly loaded metadata, or preserves [previousFetchedAtMs] (defaulting to 0L) for expired offline fallback. */
internal fun preservedMetaTimestamp(
    fresh: Boolean,
    previousFetchedAtMs: Long?,
    nowMs: Long = System.currentTimeMillis(),
): Long = if (fresh) nowMs else previousFetchedAtMs ?: 0L

/**
 * Reads fresh saved meta within [ttl], refreshes online if needed, and falls back to expired cache offline. A null
 * [fetchRemote] never touches the network: a screen's first draw from disk must not wait on it (a series last
 * fetched over 6 h ago held Continue on the network at every morning start); the refresh that follows fetches.
 */
internal fun resolveMetaWithOfflineFallback(
    ttl: Long?,
    readSaved: (Long?) -> Meta?,
    fetchRemote: (() -> Meta?)?,
): MetaResolution? =
    readSaved(ttl)?.let { MetaResolution(it, fresh = true) }
        ?: fetchRemote?.let { runCatching { it() }.getOrNull() }?.let { MetaResolution(it, fresh = true) }
        ?: if (ttl != null) readSaved(null)?.let { MetaResolution(it, fresh = false) } else null
