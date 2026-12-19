package dev.alder

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Notification Center's history (imp design): each arrival as the card the banner showed, newest first, at most [MAX] per
 * profile, written where the check saves the arrival. Read and cleared are the center's own ([NotifyFilm.unread] here is the
 * center's dot), so nothing done in it touches Notify Me or Home's Ready row. Kept: the film or episode, its poster path,
 * tier and episode name. Never a URL, key, add-on or search.
 */
internal object NotifyLog {
    const val MAX = 50
    private fun key(store: NotifyStore) = store.key.replaceFirst(NOTIFY_KEY, "$NOTIFY_KEY:log") // forgotten with the profile

    /** The history; the first read for a profile starts it from what's unread in Notify Me now. */
    fun read(store: NotifyStore): List<NotifyFilm> {
        runCatching { store.prefs.getString(key(store), null) }.getOrNull()?.let(::decode)?.let { return it }
        val list = store.list ?: return emptyList()
        return merged(emptyList(), list.films.filter { it.news } + list.episodes.filter { it.unread && !it.removed }.map { it.card() })
            .also { write(store, it) }
    }

    /** The center's rows: a film whose source a later check lost (Notify Me no longer has it ready) claims nothing. */
    fun rows(store: NotifyStore): List<List<NotifyFilm>> {
        val list = store.list
        return notifyRows(read(store).filter { it.episode != null || list?.find(it.id)?.ready != false })
    }

    /** The bell's count: rows with anything unread (a season drop is one). */
    fun unread(store: NotifyStore) = rows(store).count { r -> r.any { it.unread } }

    fun write(store: NotifyStore, cards: List<NotifyFilm>) =
        runCatching { store.prefs.edit().putString(key(store), encode(cards)).apply() }.isSuccess

    /** New arrivals, unread; one already here comes back to the top. */
    fun add(store: NotifyStore, arrivals: List<NotifyFilm>) {
        if (arrivals.isNotEmpty()) write(store, merged(read(store), arrivals.map { it.copy(unread = true) }))
    }

    /** [ids] read in the center, or everything when null (Mark All Read). */
    fun seen(store: NotifyStore, ids: Set<String>? = null) =
        write(store, read(store).map { if (it.unread && (ids == null || it.id in ids)) it.copy(unread = false) else it })

    /** [ids] cleared: gone from the center for good (a check never alerts the same film or episode twice). */
    fun clear(store: NotifyStore, ids: Set<String>) = write(store, read(store).filterNot { it.id in ids })

    /** One entry per film or episode (a newer arrival replaces it), newest first. */
    fun merged(old: List<NotifyFilm>, fresh: List<NotifyFilm>) =
        (fresh + old).distinctBy { it.id }.sortedByDescending { it.match }.take(MAX)

    fun encode(cards: List<NotifyFilm>): String = JSONArray(cards.map { c ->
        c.episode?.let { EpisodeNotice(it, c.match, unread = c.unread).json() }
            ?: JSONObject().put("id", c.id).put("name", c.name).putOpt("path", c.path).putOpt("tier", c.tier).put("at", c.match)
                .put("unread", c.unread)
    }).toString()

    fun decode(raw: String): List<NotifyFilm>? = runCatching {
        JSONArray(raw).objects().mapNotNull { j -> runCatching { card(j) }.getOrNull() }
    }.getOrNull()

    private fun card(j: JSONObject): NotifyFilm {
        if (j.has("show")) return EpisodeNotice.read(j).card()
        val at = j.getLong("at")
        val path = j.text("path")
        return NotifyFilm(j.getString("id"), j.getString("name"), at, path = path, attempt = at, checked = at, match = at,
            alerted = true, unread = j.optBoolean("unread"), tier = j.text("tier")?.takeIf { it.length <= 40 && "://" !in it }).also {
            require(NotifyFilm.validId(it.id) && it.name.isNotBlank() && "://" !in it.name)
            require(path == null || notifyPoster("https://image.tmdb.org/t/p/w342$path") != null)
        }
    }
}

/**
 * Demo builds only (versionName has "demo"): the center starts with pretend notifications on real, well-known titles so its
 * rows, dots, banner and routing can be tried. They are only log rows (never Notify Me, Home's Ready row or any check), and
 * never exist in a release build. Seeded once per app start into an empty log, so Clear All empties it for the session.
 */
internal object NotifyDemo {
    private var seeded = false
    private var bannered = false
    private var waiting: java.lang.ref.WeakReference<Screen>? = null // the Home the banner waits on; a newer one takes over

    fun isDemo(c: android.content.Context) = Updates.mine(c).contains("demo")

    /** Rows to seed: 50 (the log's most) in a demo build labelled "-nc50", for the TV's open-cost check; else 8. */
    fun rows(c: android.content.Context) = if (Updates.mine(c).contains("-nc50")) NotifyLog.MAX else 8

    private fun film(id: String, name: String, path: String, tier: String, at: Long, unread: Boolean) = NotifyFilm(id, name, at,
        path = path, attempt = at, checked = at, match = at, alerted = true, unread = unread, tier = tier)

    private fun episodes(show: String, tmdb: Int, name: String, path: String, season: Int, numbers: IntRange, title: String?,
        at: Long, unread: Boolean) = numbers.map {
        EpisodeNotice(TvEpisode(show, tmdb, name, path, season, it, title, java.time.LocalDate.ofEpochDay(localEpochDay(at))),
            at - it * 60_000L, unread).card()
    }

    /**
     * [rows] pretend rows. Past the first 8, read single episodes of the same shows, a day apart; at 50 The Bear's season
     * drop is one episode so 50 rows fit the log's 50 entries.
     */
    fun cards(now: Long, rows: Int = 8): List<NotifyFilm> {
        val min = 60_000L; val hour = 60 * min; val day = 24 * hour
        val shows = listOf(
            arrayOf("tt11280740", 95396, "Severance", "/lFf6LLrQjYldcZItzOkGmMMigP7.jpg"),
            arrayOf("tt14452776", 136315, "The Bear", "/eKfVzzEazSIjJMrw9ADa2x8ksLz.jpg"),
            arrayOf("tt4574334", 66732, "Stranger Things", "/uOOtwVbSr4QDjAGIifLDwpb2Pdl.jpg"),
            arrayOf("tt3032476", 60059, "Better Call Saul", "/fC2HDm5t0kHl7mTm7jxMR31b7by.jpg"))
        fun show(i: Int, season: Int, numbers: IntRange, title: String?, at: Long, unread: Boolean) = shows[i].let {
            episodes(it[0] as String, it[1] as Int, it[2] as String, it[3] as String, season, numbers, title, at, unread)
        }
        val base = listOf(
            film("tt15239678", "Dune: Part Two", "/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg", "4K · Web", now - 25 * min, true),
            *show(0, 2, 7..7, "Chikhai Bardo", now - 3 * hour, true).toTypedArray(),
            film("tt15398776", "Oppenheimer", "/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg", "1080p · Web", now - 7 * hour, false),
            *show(1, 4, if (rows > 8) 1..1 else 1..3, null, now - 30 * hour, true).toTypedArray(),
            film("tt1375666", "Inception", "/ljsZTbVsrQSqZgWeep2B1QiDKuh.jpg", "4K · Web", now - 2 * day - hour, true),
            *show(2, 5, 8..8, "The Rightside Up", now - 4 * day, false).toTypedArray(),
            film("tt0468569", "The Dark Knight", "/qJ2tW6WMUDux911r6m7haRef0WH.jpg", "1080p · Web", now - 6 * day, false),
            *show(3, 6, 13..13, "Saul Gone", now - 9 * day, false).toTypedArray(),
        )
        return base + (0 until rows - 8).flatMap { show(it % 4, 1, it / 4 + 1..it / 4 + 1, null, now - (10 + it) * day, false) }
    }

    /**
     * Fills an empty log, once per app start; false when not a demo build, already seeded this start, or the log has rows.
     * Rows kept from an earlier demo build get the current poster paths (The Bear's old one was a 404 on the TV).
     */
    fun seed(store: NotifyStore, demo: Boolean, now: Long = System.currentTimeMillis(), rows: Int = 8): Boolean {
        if (!demo || seeded) return false
        seeded = true
        val log = NotifyLog.read(store)
        if (log.isEmpty()) return NotifyLog.write(store, NotifyLog.merged(emptyList(), cards(now, rows)))
        val paths = cards(now, NotifyLog.MAX).associate { (it.episode?.show ?: it.id) to it.path } // a show's episodes share one
        val fixed = log.map { c ->
            val p = paths[c.episode?.show ?: c.id]
            if (p == null || p == c.path) c else c.copy(path = p, episode = c.episode?.copy(path = p))
        }
        if (fixed != log) NotifyLog.write(store, fixed)
        return false
    }

    /** Home's start: the seed (its row count read only once per start), then the banner. */
    fun start(s: Screen, store: NotifyStore) {
        if (!seeded) seed(store, true, rows = rows(s))
        banner(s, store)
    }

    /**
     * The top-right banner for the newest unread pretend film, once per app start, about 4 s after Home opens (so banner →
     * center can be tried). Not tied to the seed: the pretend rows outlive the process, so later starts seed nothing yet
     * still show it. Home not in front then (a title page, the player), a dialog over it (What's New, the crash report) or the
     * center open: it looks again each second until Home has the remote; Home closed first: the next Home tries. The film is
     * read from the profile in use when it shows.
     */
    fun banner(s: Screen, store: NotifyStore, wait: Long = 4_000) {
        if (bannered || waiting?.get() === s) return
        if (NotifyLog.read(store).none { it.unread && it.episode == null }) { bannered = true; return } // nothing to show this start
        waiting = java.lang.ref.WeakReference(s)
        val host = s.findViewById<View>(android.R.id.content)
        val show = object : Runnable {
            override fun run() {
                if (waiting?.get() !== s) return
                if (s.isFinishing || s.isDestroyed) { waiting = null; return }
                if (!s.resumedNow || !s.hasWindowFocus() || s.center?.open == true) { host.postDelayed(this, 1_000); return }
                waiting = null
                val f = NotifyLog.read(NotifyMe.store(s)).firstOrNull { it.unread && it.episode == null } ?: return
                bannered = true
                s.nowWatchable(listOf(f))
            }
        }
        host.postDelayed(show, wait)
    }

    fun reset() { seeded = false; bannered = false; waiting = null }
}

/** A background check changed Notify Me: the bell's count, and the center's rows if it's open. */
internal fun Screen.notifyChecked() {
    notifyChanged()
    center?.takeIf { it.open }?.refresh()
}

/**
 * The center's rows, newest first: a film, an episode, or two or more episodes of one show and season that arrived the same
 * local day (a season drop is one row), those oldest first.
 */
internal fun notifyRows(cards: List<NotifyFilm>): List<List<NotifyFilm>> {
    val rows = LinkedHashMap<String, MutableList<NotifyFilm>>()
    for (c in cards.sortedByDescending { it.match }) {
        val e = c.episode
        rows.getOrPut(if (e == null) c.id else "${e.show}:${e.season}:${localEpochDay(c.match)}") { mutableListOf() } += c
    }
    return rows.values.map { row -> row.sortedBy { it.episode?.number ?: 0 } }
}

/** "Just Now", "12m Ago", "5h Ago", "Yesterday", "3d Ago", then "Dec 9" ("Dec 9, 2025" another year). */
internal fun Screen.notifyAgo(at: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - at) / 60_000
    val days = localEpochDay(now) - localEpochDay(at)
    return when {
        minutes < 1 -> getString(R.string.notif_just_now)
        minutes < 60 -> getString(R.string.notif_minutes_ago, minutes.toInt())
        days <= 0L -> getString(R.string.notif_hours_ago, (minutes / 60).toInt())
        days == 1L -> getString(R.string.lbx_yesterday)
        days <= 6L -> getString(R.string.notif_days_ago, days.toInt())
        else -> java.time.LocalDate.ofEpochDay(localEpochDay(at)).let {
            it.releaseDate(if (it.year == java.time.LocalDate.ofEpochDay(localEpochDay(now)).year) "MMMd" else "yMMMd")
        }
    }
}

/** A row's type label and detail: "Now Available" · "4K · Web"; "New Episode" · "S2 E7 · Convergence"; "New Episodes" · "S5 E1 – E3". */
internal fun Screen.notifyWords(row: List<NotifyFilm>): Pair<String, String> {
    val first = row.first()
    val e = first.episode ?: return getString(R.string.notify_now) to (first.tier ?: getString(R.string.notify_non_cam))
    if (row.size == 1) return getString(R.string.new_episode) to listOfNotNull(episodeCode(e.season, e.number), e.title).joinToString(" · ")
    return getString(R.string.new_episodes) to getString(R.string.notif_episode_range, e.season, e.number, row.last().episode!!.number)
}

/**
 * The bell in a top bar (Home, Search, Calendar), the gear's size and look, 14 dp before it, carrying the unread count that
 * the Calendar tab used to. While the center hangs from it, it wears the open page's soft pill.
 */
internal class Bell(private val s: Screen, bar: FrameLayout, gear: View, onFocus: (Boolean) -> Unit) {
    val view = ImageView(s)
    private val badge = s.countBadge(bar)
    private var count = -1
    private var pop: ObjectAnimator? = null

    init {
        if (gear.id == View.NO_ID) gear.id = View.generateViewId()
        view.apply {
            id = View.generateViewId()
            setImageResource(R.drawable.ic_bell)
            setPadding(s.dp(13), s.dp(7), s.dp(13), s.dp(7))
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            nextFocusRightId = gear.id
            gear.nextFocusLeftId = id
            setOnFocusChangeListener { _, has -> style(); onFocus(has) }
            setOnClickListener { s.openNotifications(this) }
        }
        style()
        describe()
        bar.addView(view, FrameLayout.LayoutParams(s.dp(44), s.dp(32), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = s.dp(44 + 14)
        })
        badge.apply { outlineProvider = null; translationZ = 1f } // over the bell, no shadow
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
    }

    fun style() {
        val on = view.isFocused
        view.background = if (on) HomeStyle.pill(HomeStyle.WHITE) else if (s.center?.open == true) HomeStyle.pill(HomeStyle.OPEN_TAB) else null
        view.setColorFilter(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
    }

    /** The red circle on the bell's corner ([Screen.cornerBadge]), as on the Letterboxd tab. */
    private fun place() = s.cornerBadge(badge, view, view.left, view.top)

    private fun describe() {
        val name = s.getString(R.string.notif_title)
        view.contentDescription = if (count > 0) "$name, ${s.getString(R.string.lbx_new_count, count)}" else name
    }

    /** Rows with anything unread. A rise while the bell shows pops the circle once (1 → 1.18 → 1), 0 → 1 too. */
    fun show(unread: Int) {
        if (unread == count) return
        val rose = count in 0 until unread && view.isShown
        count = unread
        describe()
        badge.text = if (unread > 0) FriendsBadge.label(unread) else ""
        badge.visibility = if (unread > 0) View.VISIBLE else View.INVISIBLE
        if (!rose || !animationsOn()) return
        pop?.cancel()
        badge.pivotX = maxOf(badge.width, badge.minWidth) / 2f; badge.pivotY = maxOf(badge.height, badge.minHeight) / 2f
        pop = ObjectAnimator.ofPropertyValuesHolder(badge, PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.18f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.18f, 1f)).setDuration(220).apply { start() }
    }
}

/** Opens the Notification Center; Back gives the remote back to [from] (the bell, or what the banner took it from). */
internal fun Screen.openNotifications(from: View?) = (center ?: NotifyCenter(this).also { center = it }).open(from)

/**
 * The Notification Center (imp design, notifcenter-20261217): a panel in the pick-list material hanging under the bell, over
 * a dimmed screen, as one overlay on android.R.id.content while it's open; nothing stays behind once it closes. The remote is
 * steered here ([key]), before the screen's own keys, so the page under it never moves.
 */
internal class NotifyCenter(private val s: Screen) {
    var open = false
        private set
    private var from: View? = null
    private val root = FrameLayout(s)
    private val scrim = View(s).apply { setBackgroundColor(0xA8000000.toInt()) } // black at 66%
    private val panel = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        // Opaque, unlike the pick list's 94% glass: nothing on the page may show through the rows (designer pre-check F3).
        background = android.graphics.drawable.LayerDrawable(arrayOf(s.rounded(0xFF1E1A16.toInt(), 14), s.pickerSurface()))
        setPadding(s.dp(14), s.dp(14), 0, s.dp(10))
    }
    private val count = s.text("", 13f, bold = true, color = Screen.TEXT_3)
    private val readAll = pill(R.string.notif_mark_read)
    private val clearAll = pill(R.string.notif_clear_all)
    private val title = s.text(R.string.notif_title, 16.5f, bold = true).apply { setSingleLine(); setPadding(s.dp(6), 0, 0, 0) }
    private val pills = LinearLayout(s).apply { gravity = Gravity.CENTER_VERTICAL }
    private val titleLine = LinearLayout(s).apply { gravity = Gravity.CENTER_VERTICAL }
    private val heading = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, s.dp(14), 0) }
    private val list = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = object : PillScrollView(s, insetDp = 5, endInsetDp = 2, topInsetDp = 16, minThumbDp = 30) { // imp .bar6
        override fun getTopFadingEdgeStrength() = super.getTopFadingEdgeStrength() * 22f / 32f // 44 px over the top, 64 under
    }.apply {
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(s.dp(32))
        isFocusable = false
        setPadding(0, 0, s.dp(14), 0)
        clipToPadding = false
        addView(list)
    }
    private val empty = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, s.dp(22), s.dp(14), s.dp(16))
    }
    private val openNotifyMe = pill(R.string.notif_open_notify, big = true)

    private companion object { const val FIRST = 8; const val CHUNK = 6 } // the panel shows 5½ rows

    private class Row(val cards: List<NotifyFilm>, val view: LinearLayout, val dot: View, val poster: FrameLayout,
                      val title: TextView, val line: TextView, val clear: ImageView, var header: View?) {
        var unread = false
    }
    private val rows = mutableListOf<Row>()
    /**
     * Rows past the first screenful, built once the panel is in, [CHUNK] a frame ([more]): a full history (50) opens as fast as
     * a short one, and no frame builds more than a few.
     */
    private val pending = ArrayList<List<NotifyFilm>>()
    private var group = -1
    private val more = Runnable { build(CHUNK) }
    private val read = (Screen.TUNGSTEN and 0xFFFFFF) or (Screen.TEXT_2 and 0xFF000000.toInt()) // tungsten at TEXT_2's 72%

    init {
        pills.addView(readAll, LinearLayout.LayoutParams(-2, s.dp(30)).apply { marginEnd = s.dp(7) })
        pills.addView(clearAll, LinearLayout.LayoutParams(-2, s.dp(30)))
        titleLine.addView(title)
        titleLine.addView(count, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = s.dp(3) })
        titleLine.addView(pills)
        heading.addView(titleLine, LinearLayout.LayoutParams(-1, s.dp(32)))
        count.setSingleLine()
        panel.addView(heading, LinearLayout.LayoutParams(-1, -2))
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = s.dp(10) })
        empty.apply {
            addView(ImageView(s).apply { setImageResource(R.drawable.ic_bell); setColorFilter(Screen.TEXT_3, android.graphics.PorterDuff.Mode.SRC_IN) },
                LinearLayout.LayoutParams(s.dp(52), s.dp(52)).apply { bottomMargin = s.dp(13) })
            addView(s.text(R.string.notif_caught_up, 19f, bold = true).apply { includeFontPadding = false; gravity = Gravity.CENTER })
            addView(s.text(R.string.notif_empty, 13.5f, color = Screen.TEXT_2).apply {
                gravity = Gravity.CENTER
                setLineSpacing(s.dp(19) - paint.getFontMetricsInt(null).toFloat(), 1f)
            }, LinearLayout.LayoutParams(s.dp(280), -2).apply { topMargin = s.dp(7); bottomMargin = s.dp(20) })
            addView(openNotifyMe, LinearLayout.LayoutParams(-2, s.dp(32)))
        }
        panel.addView(empty, LinearLayout.LayoutParams(-1, -2))
        readAll.setOnClickListener { markAllRead() }
        clearAll.setOnClickListener { clear(rows.toList(), all = true) }
        openNotifyMe.setOnClickListener {
            close(animate = false)
            s.startActivity(android.content.Intent(s, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("page", "My Alder"))
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        root.addView(panel, FrameLayout.LayoutParams(s.dp(440), s.dp(444), Gravity.TOP or Gravity.END).apply {
            topMargin = s.dp(64); marginEnd = s.dp(Screen.PAD)
        })
    }

    /** The header's and the empty state's pills: outlined at rest, white with black words under the remote. */
    private fun pill(words: Int, big: Boolean = false) = s.text(words, if (big) 13.5f else 12.5f, bold = true).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        setSingleLine()
        setPadding(s.dp(if (big) 16 else 14), 0, s.dp(if (big) 16 else 14), 0)
        isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        val rest = HomeStyle.pill(Screen.SEGMENT).apply { setStroke(s.dp(1), Screen.GLASS_EDGE) }
        val lit = HomeStyle.pill(HomeStyle.WHITE)
        fun look(has: Boolean) { background = if (has) lit else rest; setTextColor(if (has) HomeStyle.BLACK else HomeStyle.WHITE) }
        look(false)
        setOnFocusChangeListener { _, has -> look(has) }
    }

    /** The panel slides in from its own side: the right, or the left wherever the layout mirrors (not today: no supportsRtl). */
    private fun side() = s.dp(28).toFloat() * if (rtl()) -1 else 1
    private fun rtl() = s.findViewById<View>(android.R.id.content).layoutDirection == View.LAYOUT_DIRECTION_RTL

    fun open(from: View?) {
        val host = s.findViewById<FrameLayout>(android.R.id.content)
        this.from = from
        fill()
        val bar = s.bell?.view?.isShown == true
        (scrim.layoutParams as FrameLayout.LayoutParams).topMargin = if (bar) s.dp(65) else 0 // the bar stays lit: the bell is the anchor
        if (root.parent == null) host.addView(root, FrameLayout.LayoutParams(-1, -1))
        open = true
        s.bell?.style()
        s.centerOpened()
        (rows.firstOrNull()?.view ?: openNotifyMe).requestFocus()
        NotifyMe.hide() // after the remote is in here: a banner losing it would hand it to the page first
        scroll.scrollTo(0, 0)
        val moving = animationsOn()
        scrim.animate().cancel(); panel.animate().cancel()
        if (moving) {
            scrim.alpha = 0f; panel.alpha = 0f; panel.translationX = side()
            scrim.animate().alpha(1f).setDuration(180).setInterpolator(null)
            panel.animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(android.view.animation.DecelerateInterpolator()).withLayer()
        } else { scrim.alpha = 1f; panel.alpha = 1f; panel.translationX = 0f }
    }

    /** Back ([animate]) or a route (cut away at once: starting a screen holds the main thread). The remote goes back to [from]. */
    fun close(animate: Boolean = true) {
        if (!open) return
        open = false
        from?.takeIf { it.isAttachedToWindow }?.requestFocus()
        from = null
        s.bell?.style()
        scrim.animate().cancel(); panel.animate().cancel()
        if (animate && animationsOn()) {
            scrim.animate().alpha(0f).setDuration(140)
            panel.animate().alpha(0f).translationX(side()).setDuration(140).withLayer()
                .withEndAction { if (!open) detach() }
        } else detach()
    }

    private fun detach() {
        root.removeCallbacks(more)
        pending.clear()
        (root.parent as? FrameLayout)?.removeView(root)
        list.removeAllViews() // the posters go with it
        rows.clear()
    }

    /** A notice arrived while open: rows again, the new one at the top, the remote where it was. */
    fun refresh() {
        val focus = rows.firstOrNull { it.view.hasFocus() }
        val onClear = focus?.clear?.isFocused == true
        val pillFocus = listOf(readAll, clearAll, openNotifyMe).firstOrNull { it.isFocused }
        fill()
        fun same(f: Row) = rows.firstOrNull { it.cards.first().id == f.cards.first().id }
        val again = focus?.let { f -> same(f) ?: run { flush(); same(f) } } // the remote was further down than a first screenful
        when {
            again != null -> (if (onClear) again.clear else again.view).requestFocus()
            pillFocus != null && pillFocus.isShown -> pillFocus.requestFocus()
            else -> (rows.firstOrNull()?.view ?: openNotifyMe).requestFocus()
        }
    }

    private fun fill() {
        list.removeAllViews()
        rows.clear()
        pending.clear()
        root.removeCallbacks(more)
        group = -1
        val all = NotifyLog.rows(NotifyMe.store(s))
        all.take(FIRST).forEach(::add)
        pending += all.drop(FIRST)
        if (pending.isNotEmpty()) root.postDelayed(more, 220) // after the 200 ms slide-in
        counts()
    }

    private fun add(cards: List<NotifyFilm>) {
        val g = if (localEpochDay(cards.maxOf { it.match }) == localEpochDay()) 0 else 1
        val header = if (g != group) groupHeader(if (g == 0) R.string.lbx_today else R.string.lbx_earlier) else null
        group = g
        rows += row(cards, header).also { it.unread = cards.any { c -> c.unread }; styleRead(it) }
    }

    /** The next [n] waiting rows, the rest a frame later. */
    private fun build(n: Int) {
        root.removeCallbacks(more)
        val next = pending.take(n)
        pending.subList(0, next.size).clear()
        next.forEach(::add)
        if (pending.isNotEmpty()) root.postOnAnimation(more)
    }

    /** Every waiting row now: a × or a refresh needs the list whole. */
    private fun flush() = build(pending.size)

    private fun groupHeader(words: Int) = s.text(words, 12.5f, bold = true, color = Screen.TEXT_2).apply {
        includeFontPadding = false
        gravity = Gravity.BOTTOM or Gravity.START
        setPadding(s.dp(20), 0, s.dp(6), s.dp(5))
        list.addView(this, LinearLayout.LayoutParams(-1, s.dp(32)))
    }

    private fun row(cards: List<NotifyFilm>, header: View?): Row {
        val first = cards.first()
        val ring = HomeStyle.ringOut(s)
        val view = LinearLayout(s).apply {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            setPadding(0, 0, s.dp(7), 0)
        }
        val dot = View(s).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(HomeStyle.LIST_RED) } }
        view.addView(FrameLayout(s).apply { addView(dot, FrameLayout.LayoutParams(s.dp(7), s.dp(7), Gravity.CENTER)) },
            LinearLayout.LayoutParams(s.dp(20), -1))
        // The white poster focus border, 3 px outside the poster: the frame is that much larger than it.
        val poster = FrameLayout(s).apply {
            foreground = GradientDrawable().apply { cornerRadius = s.dp(5) + ring / 2f; setStroke(ring, HomeStyle.RING_COLOR) }
            foreground.alpha = 0
            setPadding(ring, ring, ring, ring)
            addView(ImageView(s).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = s.rounded(HomeStyle.PLACEHOLDER, 5)
                clipToOutline = true
                Images.load(first.cardPoster, this, s.dp(36))
            }, FrameLayout.LayoutParams(-1, -1))
        }
        view.addView(poster, LinearLayout.LayoutParams(s.dp(36) + 2 * ring, s.dp(54) + 2 * ring).apply {
            marginStart = -ring; marginEnd = s.dp(11) - ring
        })
        val title = s.text("", 14.5f, bold = true).apply {
            text = first.name; setSingleLine(); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        }
        val line = s.text("", 12.5f, color = Screen.TEXT_2).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
        view.addView(LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(line, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (2.5f * s.resources.displayMetrics.density).toInt() })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        view.addView(s.text(s.notifyAgo(cards.maxOf { it.match }), 11.5f, color = Screen.TEXT_2).apply {
            gravity = Gravity.END; setSingleLine(); includeFontPadding = false
        }, LinearLayout.LayoutParams(s.dp(59), -2).apply { marginStart = s.dp(4) })
        val rest = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(s.dp(1), Screen.GLASS_EDGE) }
        val lit = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(HomeStyle.WHITE) }
        val clear = ImageView(s).apply {
            setImageResource(R.drawable.ic_close)
            setPadding(s.dp(8), s.dp(8), s.dp(8), s.dp(8))
            contentDescription = s.getString(R.string.notif_clear)
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            alpha = 0f
            fun look(has: Boolean) { background = if (has) lit else rest; setColorFilter(if (has) HomeStyle.BLACK else Screen.TEXT_2) }
            look(false)
            setOnFocusChangeListener { _, has -> look(has) }
        }
        view.addView(clear, LinearLayout.LayoutParams(s.dp(30), s.dp(30)).apply { marginStart = s.dp(7) })
        val r = Row(cards, view, dot, poster, title, line, clear, header)
        val fill = s.rounded(Screen.ROW_FOCUSED, 9)
        // The row's fill while the remote is on it or its ×; the poster's border only on the row; the × fades in.
        fun lit() {
            val here = view.isFocused || clear.isFocused
            view.background = if (here) fill else null
            poster.foreground.alpha = if (view.isFocused) 255 else 0
            clear.animate().alpha(if (here) 1f else 0f).setDuration(if (animationsOn()) 120 else 0)
        }
        view.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> lit() }
        val look = clear.onFocusChangeListener
        clear.setOnFocusChangeListener { v, has -> look.onFocusChange(v, has); lit() }
        view.setOnClickListener { go(r) }
        clear.setOnClickListener { clear(listOf(r)) }
        list.addView(view, LinearLayout.LayoutParams(-1, s.dp(66)))
        return r
    }

    /** Unread: a red dot, white words; read, no dot, the title and label quieter. */
    private fun styleRead(r: Row) {
        val (type, detail) = s.notifyWords(r.cards)
        r.line.text = SpannableStringBuilder(type).apply {
            setSpan(ForegroundColorSpan(if (r.unread) Screen.TUNGSTEN else read), 0, length, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) setSpan(TypefaceSpan(s.semiBoldFace), 0, length, 0)
            append(" · ").append(detail)
        }
        r.title.setTextColor(if (r.unread) Screen.TEXT else Screen.TEXT_2)
        r.title.typeface = if (r.unread) s.semiBoldFace else s.mediumFace
        r.dot.alpha = if (r.unread) 1f else 0f
        r.dot.scaleX = 1f; r.dot.scaleY = 1f
        r.view.contentDescription = "${r.title.text}, ${r.line.text}"
    }

    /** "• 3 New" after the title (rows, as the bell counts), Mark All Read while any is unread, the empty state once none is left. */
    private fun counts() {
        val n = rows.count { it.unread } + pending.count { r -> r.any { it.unread } }
        count.text = if (n == 0) "" else SpannableStringBuilder("• ").apply {
            val start = length
            append(s.getString(R.string.lbx_new_count, n))
            setSpan(ForegroundColorSpan(HomeStyle.LIST_RED), start, length, 0)
        }
        val none = rows.isEmpty() && pending.isEmpty()
        readAll.visibility = if (n > 0) View.VISIBLE else View.GONE
        clearAll.visibility = if (none) View.GONE else View.VISIBLE
        scroll.visibility = if (none) View.GONE else View.VISIBLE
        empty.visibility = if (none) View.VISIBLE else View.GONE
        panel.layoutParams?.let { it.height = if (none) -2 else s.dp(444); panel.layoutParams = it }
        fit()
        s.bell?.show(n)
    }

    /**
     * The pills beside the title, or under it, end-aligned, when the title, the count and both don't fit on one line (a long
     * Mark All Read in German): never clipped, the count never squeezed out.
     */
    private fun fit() {
        title.measure(0, 0); count.measure(0, 0); pills.measure(0, 0)
        val one = title.measuredWidth + s.dp(3) + count.measuredWidth + pills.measuredWidth <= s.dp(440 - 14 - 14)
        if (one == (pills.parent === titleLine)) return
        val held = pills.findFocus() // taking it out would hand the remote to the page under the scrim
        (pills.parent as LinearLayout).removeView(pills)
        if (one) titleLine.addView(pills)
        else heading.addView(pills, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = s.dp(8) })
        held?.requestFocus()
    }

    /** OK on a row: read here, then its title page (a group's show page on its oldest unread episode), with nothing animated. */
    private fun go(r: Row) {
        val target = r.cards.firstOrNull { it.unread } ?: r.cards.first()
        NotifyLog.seen(NotifyMe.store(s), r.cards.mapTo(HashSet()) { it.id })
        close(animate = false)
        s.bell?.show(NotifyLog.unread(NotifyMe.store(s)))
        val e = target.episode
        val intent = if (e == null) s.homeDetailsIntent("movie", target.id, target.name, target.cardPoster, null, null, null)
        else s.homeDetailsIntent("series", e.show, e.name, target.cardPoster, null, null, null)
            .putExtra("savedSeason", e.season).putExtra("savedEpisode", e.number)
        s.startActivity(intent)
    }

    /** The dots go; Notify Me and Home's Ready row keep theirs (owner, 2026-12-17). */
    private fun markAllRead() {
        NotifyLog.seen(NotifyMe.store(s))
        pending.replaceAll { r -> r.map { it.copy(unread = false) } }
        val moving = animationsOn()
        for (r in rows) if (r.unread) {
            r.unread = false
            if (moving) r.dot.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(200).withEndAction { styleRead(r) }
            else styleRead(r)
        }
        clearAll.requestFocus()
        counts()
    }

    /** × or Clear All ([all]): the notices leave the center; Notify Me and Home's Ready row keep every film and episode. */
    private fun clear(gone: List<Row>, all: Boolean = false) {
        if (gone.isEmpty()) return
        NotifyLog.clear(NotifyMe.store(s), gone.flatMapTo(HashSet()) { r -> r.cards.map { it.id } })
        if (all) {
            list.removeAllViews(); rows.clear(); pending.clear(); counts(); openNotifyMe.requestFocus()
            return
        }
        flush() // the row after it, if it was the last built
        val r = gone.single()
        val at = rows.indexOf(r)
        if (at < 0) return
        val next = rows.getOrNull(at + 1) ?: rows.getOrNull(at - 1)
        rows.remove(r)
        if (next != null) next.view.requestFocus()
        else { counts(); openNotifyMe.requestFocus() } // the empty state first: a hidden pill can't take the remote
        fun drop() {
            if (r.view.parent !== list) return // the rows were built again meanwhile (an arrival)
            list.removeView(r.view)
            // A group's header goes with its last row, or moves to the row that now starts the group.
            if (r.header != null) {
                val after = rows.getOrNull(at)
                if (after != null && after.header == null && sameGroup(r, after)) after.header = r.header
                else list.removeView(r.header)
            }
            counts()
        }
        if (open && next != null && animationsOn()) r.view.animate().alpha(0f).setDuration(120).withEndAction(::drop) else drop()
    }

    private fun sameGroup(a: Row, b: Row) = (localEpochDay(a.cards.maxOf { it.match }) == localEpochDay()) ==
        (localEpochDay(b.cards.maxOf { it.match }) == localEpochDay())

    /** Every key while it's open: Back closes, the arrows follow the design's focus order, OK acts. Volume passes through. */
    fun key(e: KeyEvent): Boolean {
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
        }
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val focus = s.window.decorView.findFocus()
        val at = rows.indexOfFirst { it.view === focus || it.clear === focus }
        if (at >= rows.size - 2 && pending.isNotEmpty()) build(CHUNK) // Down soon reaches past what's built
        val onClear = at >= 0 && rows[at].clear === focus
        fun header() = (if (readAll.visibility == View.VISIBLE) readAll else clearAll).takeIf { rows.isNotEmpty() }
        val code = if (!rtl()) e.keyCode else when (e.keyCode) { // a mirrored layout: the × and Clear All on the left
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_RIGHT
            KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_LEFT
            else -> e.keyCode
        }
        val next: View? = when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { close(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (e.repeatCount == 0) focus?.takeIf { it.isAttachedToWindow }?.performClick()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> when {
                at > 0 -> if (onClear) rows[at - 1].clear else rows[at - 1].view
                at == 0 -> header()
                else -> null
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                at >= 0 -> rows.getOrNull(at + 1)?.let { if (onClear) it.clear else it.view }
                focus === readAll || focus === clearAll -> rows.firstOrNull()?.view
                else -> null
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (at >= 0 && !onClear) rows[at].clear
                else if (focus === readAll) clearAll else null
            KeyEvent.KEYCODE_DPAD_LEFT -> if (onClear) rows[at].view
                else if (focus === clearAll && readAll.visibility == View.VISIBLE) readAll else null
            else -> null
        }
        if (next != null) {
            next.requestFocus()
            if (next === rows.firstOrNull()?.view || next === rows.firstOrNull()?.clear) scroll.smoothScrollTo(0, 0) // its group's name too
        } else if (focus == null || !isInside(focus)) (rows.firstOrNull()?.view ?: openNotifyMe).requestFocus()
        return true
    }

    private fun isInside(v: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === root) return true; p = p.parent }
        return false
    }
}
