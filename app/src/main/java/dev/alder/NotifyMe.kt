package dev.alder

import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Main thread. Movie and series IDs occupy independent namespaces. */
internal object NotifyMe {
    var screen: Screen? = null
        set(v) { field = v; turning = false }
    /** Between My Lists and a list opened from it, until the other is on screen: a check goes on from one to the other. */
    var turning = false
    @Volatile private var cached: NotifyStore? = null
    val tracking get() = cached?.list?.films?.isNotEmpty() == true
    private var notice: View? = null
    private var timer: Runnable? = null
    private var hideAt = 0L
    private var back: View? = null // where the remote was before Up took it to the banner
    private var upFrom: View? = null
    /** After the screen had Up: the remote still where it was, at the top, the banner takes it. */
    private val takeUp = Runnable {
        val f = upFrom
        upFrom = null
        val n = notice
        if (n != null && f != null && f.isFocused && n.isAttachedToWindow && f.focusSearch(View.FOCUS_UP) == null) take(n, f, 0)
    }

    // ---------- a screen's standing system error, in the banner's place ----------
    /** [told]: its 6 seconds as a banner are over. */
    class Problem(val message: String, var retry: () -> Unit, val failed: Int) { var told = false }
    private var problemFrame: View? = null
    /** The arrow that took the remote to the error from where it was: pressed again it carries on past. 0: none does. */
    private var onward = 0
    /** A notification that came while the remote was on the error's button: shown once it leaves. */
    private var waiting: Pair<Screen, View>? = null

    /** The one standing error of [s]; [failed] add-ons behind it. The same words again only renew the retry. */
    fun problem(s: Screen, message: String, failed: Int = 1, retry: () -> Unit) {
        val p = s.problem
        if (p != null && p.message == message) { p.retry = retry; return }
        s.problem = Problem(message, retry, failed)
        // Else after the notification, the center or the box over the page, or once this screen is in front ([restore]).
        if (s === screen && free(s) && (notice == null || errorUp)) showProblem(s)
    }

    /** It loaded, or the page of [s] is gone. */
    fun solved(s: Screen) {
        s.problem = null
        s.said = null
        if (errorUp && s === notice?.context) clear()
    }

    /** Whether the error card is in the corner now. */
    val errorUp get() = notice != null && notice === problemFrame

    /** A box opening over the page: the error waits behind it, and [restore] brings it back. */
    fun stepAside() { if (errorUp) clear() }

    /** The error returns to the corner once nothing else is in it. */
    fun restore() {
        val s = screen ?: return
        if (notice == null && free(s)) showProblem(s)
    }

    private fun free(s: Screen) = s.center?.open != true && !s.boxOpen

    /** My Lists writes "4 Lists" where the line goes: the count steps aside while the error is up. */
    private fun listSummary(s: Screen, shown: Boolean) {
        s.window.decorView.findViewWithTag<View>("list-summary")?.visibility = if (shown) View.VISIBLE else View.INVISIBLE
    }

    private fun showProblem(s: Screen) {
        val p = s.problem ?: return
        // Other words while the remote is on Try Again: it stays on the button, not on what is under it.
        val from = back.takeIf { notice === problemFrame && notice?.isFocused == true }
        val arrow = onward
        clear()
        val open = s.problemOpen(p.message)
        val folded = s.problemFolded(p.message, p.failed)
        val card = FrameLayout(s).apply {
            addView(open, FrameLayout.LayoutParams(-2, -2, Gravity.END))
            addView(folded, FrameLayout.LayoutParams(-2, -2, Gravity.END))
        }
        val frame = place(s, card, -2)
        problemFrame = frame
        // the button alone shows focus: no square system highlight over the rounded card
        if (android.os.Build.VERSION.SDK_INT >= 26) frame.defaultFocusHighlightEnabled = false
        frame.contentDescription = folded.contentDescription
        listSummary(s, false)
        s.announceProblem(frame, p.message)
        // The line is centred in the strip under the top bar, on the same right edge as the banner.
        fun fold(full: Boolean) {
            open.visibility = if (full) View.VISIBLE else View.GONE
            folded.visibility = if (full) View.GONE else View.VISIBLE
            val at = frame.layoutParams as FrameLayout.LayoutParams
            at.topMargin = s.dp(if (full) 56 else ErrorPopup.LINE_TOP) - frame.paddingTop
            frame.layoutParams = at
        }
        fold(!p.told)
        val later = Runnable { p.told = true; if (!frame.isFocused) fold(false) }
        timer = later
        frame.setOnFocusChangeListener { v, has ->
            // No ring round the card: its button turns white, as every focused button does.
            for (face in listOf(open, folded)) litProblem(face, has)
            if (has) fold(true)
            else if (notice === v) { v.isFocusable = false; fold(!p.told) }
            if (!has && waiting != null) s.window.decorView.post {
                val next = waiting
                waiting = null
                if (next != null && screen === next.first) show(next.first, next.second)
            }
        }
        if (!p.told) frame.postDelayed(later, 6_000)
        if (from != null) take(frame, from, arrow)
    }

    /** The remote goes to the card in the corner from [from]. */
    private fun take(n: View, from: View, arrow: Int) {
        back = from
        onward = arrow
        n.isFocusable = true
        n.requestFocus()
    }

    /** The remote goes back where it was; if that is gone, to whatever the screen offers. */
    private fun letGo(n: View) {
        if (back?.let { it.isAttachedToWindow && it.requestFocus() } == true) return
        n.isFocusable = false
        n.clearFocus()
    }

    fun store(s: Screen, key: String = Settings.profileKey(s, NOTIFY_KEY)): NotifyStore {
        val existing = cached
        val prefs = s.getSharedPreferences("settings", 0)
        if (existing != null && existing.prefs === prefs && existing.key == key && existing.current()) return existing
        return NotifyStore(prefs, key).also { cached = it }
    }

    fun leave(s: Screen) {
        if (screen !== s) return
        waiting = null
        clear()
        if (turning) return
        screen = null
        if (cached != null) NotifyChecks.cancel()
    }

    fun isSet(id: String): Boolean {
        val s = screen ?: return false
        val selected = s.notifyStore?.takeIf { it.current() } ?: store(s).also { s.notifyStore = it }
        return selected.list?.find(id) != null
    }

    // The TV Calendar can pass the two IDs from a TvEpisode and its watching membership directly.
    fun isFollowed(s: Screen, id: String, tmdb: String? = null) = store(s).list?.showAlert(id, tmdb)?.muted == false
    fun isMuted(s: Screen, id: String, tmdb: String? = null) = store(s).list?.showAlert(id, tmdb)?.muted == true

    /**
     * A series' alerts on ([want]: a follow) or off (a mute) from a menu, in one write that replaces every choice of its own. The
     * choice is kept as made: watching it later, or New Episode Alerts changed, never undoes it.
     */
    fun set(s: Screen, title: WatchTitle, tmdb: String?, want: Boolean) {
        if (!s.resumedNow || s.isFinishing || title.type != "series" || !NotifyFilm.validId(title.id) || Profiles.active(s) == null) return
        val store = store(s)
        val list = store.list ?: return s.notifyToast(R.string.notify_storage)
        // Every entry for this show (one saved by its IMDb id, one by TMDB's) gives way to one choice that keeps both ids.
        val old = list.shows.filter { it.matches(title.id, tmdb) }
        val ids = (listOf(title.id, tmdb) + old.flatMap { listOf(it.id, it.tmdb) }).filterNotNull()
        val id = ids.firstOrNull { !it.startsWith("tmdb:") && NotifyFilm.validId(it) } ?: title.id
        val alias = ids.firstOrNull { it.startsWith("tmdb:") && NotifyFilm.validId(it) }
        val next = list.copy(shows = list.shows - old.toSet()).toggleShow(title.copy(id = id), alias, !want, System.currentTimeMillis())
        if (!store.write(next)) return s.notifyToast(R.string.notify_storage)
        s.notifyChanged()
        s.notifyToast(if (want) R.string.notify_on else R.string.notify_off) // the menu's words: Notifying, Not Notifying
    }

    /**
     * The banner, 6 s at the top right. It's also a way into the Notification Center (imp design): Up from the top of the
     * screen gives it the remote ([key]) and the white poster border, 6 px out; its time waits while it has the remote.
     */
    fun show(s: Screen, card: View) {
        // The remote is on Try Again: taking its place would leave the next OK on whatever is under it.
        if (errorUp && notice?.isFocused == true) { waiting = s to card; return }
        clear()
        val frame = place(s, card, s.dp(278) + 4 * HomeStyle.ringOut(s))
        val gone = Runnable { if (notice === frame) hide() }
        frame.setOnFocusChangeListener { v, has ->
            v.foreground.alpha = if (has) 255 else 0
            if (has) v.removeCallbacks(gone)
            else if (notice === v) { v.isFocusable = false; v.postDelayed(gone, maxOf(hideAt - android.os.SystemClock.uptimeMillis(), 2_500L)) }
        }
        timer = gone
        hideAt = android.os.SystemClock.uptimeMillis() + 6_000
        frame.postDelayed(gone, 6_000)
    }

    private fun place(s: Screen, card: View, width: Int): FrameLayout {
        val host = s.findViewById<FrameLayout>(android.R.id.content)
        val ring = HomeStyle.ringOut(s)
        val out = 2 * ring
        val frame = FrameLayout(s).apply {
            setPadding(out, out, out, out)
            addView(card, -1, -2)
            foreground = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = s.dp(8) + out - ring / 2f
                setStroke(ring, HomeStyle.RING_COLOR)
                alpha = 0
            }
        }
        notice = frame
        host.addView(frame, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = s.dp(56) - out; marginEnd = s.dp(36) - out
        })
        return frame
    }

    /** The banner goes now (its time up, Back on it, the center opening, the screen left); the remote goes back first. */
    fun hide() {
        clear()
        restore()
    }

    private fun clear() {
        val n = notice ?: return
        if (n === problemFrame) { listSummary(n.context as Screen, true); problemFrame = null }
        notice = null
        timer?.let(n::removeCallbacks)
        timer = null
        n.removeCallbacks(takeUp)
        upFrom = null
        if (n.hasFocus()) back?.takeIf { it.isAttachedToWindow }?.requestFocus()
        back = null
        (n.parent as? FrameLayout)?.removeView(n)
    }

    /**
     * While the banner shows: Up from the screen's top-most stop reaches it, once the screen has had the key and kept the
     * remote where it was (Home's rows, a title page's sections and Search steer Up themselves); there OK opens the center,
     * Down or Back lets go.
     *
     * A system error sits between the top bar and the first row, so it is also a stop on the way from one to the other
     * ([Screen.underBar]), as a page's chips are: the same arrow again carries on. OK tries again; Back returns.
     */
    fun key(s: Screen, e: KeyEvent): Boolean {
        val n = notice?.takeIf { it.context === s && it.isAttachedToWindow } ?: return false
        val error = n === problemFrame
        if (n.isFocused) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
            }
            if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return true
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (error) {
                        letGo(n)
                        s.problem?.retry?.invoke()
                    } else {
                        val from = back
                        back = null
                        s.openNotifications(from)
                    }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                    if (error) {
                        val past = e.keyCode == onward
                        letGo(n)
                        return !past // the screen then takes the arrow from where the remote was
                    } else if (e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        back?.takeIf { it.isAttachedToWindow }?.requestFocus() ?: hide()
                    }
                // The error holds the only Try Again: Back leaves it where it is.
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (error) letGo(n) else hide()
            }
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN || (e.keyCode != KeyEvent.KEYCODE_DPAD_UP && e.keyCode != KeyEvent.KEYCODE_DPAD_DOWN)) return false
        val focus = s.window.decorView.findFocus() ?: return false
        // A held arrow runs on past it.
        if (error && e.repeatCount == 0 && s.underBar(focus, e.keyCode)) {
            take(n, focus, e.keyCode)
            return true
        }
        if (e.keyCode != KeyEvent.KEYCODE_DPAD_UP || focus.focusSearch(View.FOCUS_UP) != null) return false
        // The error is under the bar, so Up in the bar does not go down to it, and a held Up runs past it.
        if (error && (e.repeatCount > 0 || s.underBar(focus, KeyEvent.KEYCODE_DPAD_DOWN))) return false
        upFrom = focus
        n.removeCallbacks(takeUp)
        n.post(takeUp)
        return false
    }
}

internal fun Screen.notifyToast(words: Int) = Toast.makeText(this, words, Toast.LENGTH_SHORT).show()

/** "Tomorrow", "In 4 Days", "In 5 Weeks", "In 3 Months" (tbd-C's ladder); null for today or a day gone. */
internal fun Screen.relativeDay(day: Long, today: Long): String? {
    val days = day - today
    return when {
        days <= 0 -> if (days == 0L) getString(R.string.lbx_today) else null
        days == 1L -> getString(R.string.notify_tomorrow)
        days < 14 -> resources.getQuantityString(R.plurals.notify_in_days, days.toInt(), days.toInt())
        days <= 45 -> ((days + 3) / 7).toInt().let { resources.getQuantityString(R.plurals.notify_in_weeks, it, it) }
        else -> ((days + 15) / 30).toInt().let { resources.getQuantityString(R.plurals.notify_in_months, it, it) }
    }
}

/**
 * The title page's date: "Tue, Dec 15 (Tomorrow)", "Fri, Dec 18 (In 4 Days)", "Jan 18 (In 5 Weeks)", "Mar 16, 2027 (In 3 Months)":
 * the weekday within two weeks, the year only when it isn't this one.
 */
internal fun Screen.digitalDate(day: Long, today: Long): String {
    val date = java.time.LocalDate.ofEpochDay(day)
    val label = when {
        date.year != java.time.LocalDate.ofEpochDay(today).year -> date.releaseDate("yMMMd")
        day - today in -13..13 -> date.releaseDate("EMMMd")
        else -> date.releaseDate("MMMd")
    }
    return relativeDay(day, today)?.let { getString(R.string.notify_when, label, it) } ?: label
}

/**
 * "In Theaters on Fri, Dec 18 (Tomorrow)": the day an announced film opens ([CinemaOnly.Slate.opens]) while that's still to come,
 * where its home release has no date yet; null without one (then the date is TBD).
 */
internal fun Screen.opensLine(id: String, today: Long): String? = CinemaOnly.slate(id)?.opens?.takeIf { it > today }
    ?.let { getString(R.string.cal_on, getString(R.string.notify_in_theaters), digitalDate(it, today)) }

/** A saved film's two poster corner lines (design C 4, tbd-C d2): Ready Now over its source, else its date or status. */
internal fun Screen.notifyCorner(f: NotifyFilm, inTheaters: Boolean, today: Long = localEpochDay()): Pair<String, String> = when {
    f.show != null -> getString(f.show.status) to getString(R.string.notify_me)
    f.episode != null -> getString(R.string.new_episode) to episodeCode(f.episode.season, f.episode.number)
    f.verified -> getString(R.string.notify_ready_now) to (f.tier ?: getString(R.string.notify_non_cam))
    f.ready -> getString(R.string.notify_last_found) to (f.tier ?: getString(R.string.notify_non_cam)) // not reconfirmed yet
    f.day != null && f.day >= today -> java.time.LocalDate.ofEpochDay(f.day).releaseDate("MMMd") to
        (relativeDay(f.day, today) ?: "")
    inTheaters -> getString(R.string.notify_in_theaters) to getString(R.string.notify_date_tbd)
    else -> CinemaOnly.slate(f.id)?.opens?.takeIf { it > today } // "In Theaters" over "Dec 18": its opening day, known
        ?.let { getString(R.string.notify_in_theaters) to java.time.LocalDate.ofEpochDay(it).releaseDate("MMMd") }
        ?: (getString(R.string.notify_upcoming) to getString(R.string.notify_date_tbd))
}

/** Saves [title] for Notify Me, or stops it: no prompt; the title page's pill, or a poster's bell, shows which. */
internal fun Screen.notifyToggle(title: WatchTitle, tmdb: String? = null) {
    val store = NotifyMe.store(this)
    val list = store.list ?: return notifyToast(R.string.notify_storage)
    val old = list.find(title.id) ?: tmdb?.let(list::find) // saved by its TMDB id before the IMDb one was known
    fun update(next: NotifyList): Boolean {
        if (store !== NotifyMe.store(this) || !resumedNow || !store.write(next)) {
            notifyToast(R.string.notify_storage)
            return false
        }
        notifyChanged()
        return true
    }
    val label = getString(R.string.notify_me)
    // A poster's hold menu changes nothing on screen: it says what it did. The title page's pill flips in place.
    fun say(words: Int) { if (this !is DetailsActivity) Toast.makeText(this, getString(words, label), Toast.LENGTH_SHORT).show() }
    if (old != null) {
        NotifyChecks.cancel()
        if (update(list.replace(old, null))) say(R.string.removed_from_liked_list)
        return
    }
    // One date rule for the title page, the menu and this: a menu left open past the film's date adds nothing.
    if (!CinemaOnly.slated(title.id) && !CinemaOnly.slated(tmdb)) return
    val film = NotifyFilm.from(title, System.currentTimeMillis())?.copy(tmdb = tmdb, day = (CinemaOnly.slate(title.id) ?: tmdb?.let(CinemaOnly::slate))?.next)
        ?: return notifyToast(R.string.notify_storage)
    if (update(list.copy(films = list.films + film))) {
        say(R.string.added_to_liked_list)
        if (this !is MainActivity) NotifyChecks.start(this, film.id)
    }
}

/**
 * A ready film the player has started (its first picture, [PlayerActivity]) leaves Notify Me (design C 4: "Leaves Notify Me
 * automatically once you start watching"). Opening Sources, Back, or a player that never starts keeps it.
 */
internal fun Screen.notifyPlayed(id: String) {
    val store = NotifyMe.store(this)
    val list = store.list ?: return
    val f = list.find(id)?.takeIf { it.ready } ?: return
    if (store.write(list.replace(f, null))) notifyChanged()
}

/**
 * A My Lists Notify Me poster's hold menu (design C 4): Play Now, Move to Watchlist and Remove from Notify Me once it's ready;
 * Open Details and Stop Notifying while it waits.
 */
internal fun Screen.notifyMenu(title: WatchTitle, play: () -> Unit) {
    val store = NotifyMe.store(this)
    val old = store.list?.find(title.id) ?: return
    fun remove() {
        val latest = store.list ?: return
        val f = latest.find(old.id) ?: return
        if (store.write(latest.replace(f, null))) notifyChanged()
    }
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    if (old.verified) {
        actions += getString(R.string.notify_play_now) to play
        actions += getString(R.string.notify_move) to {
            saveToWatchlist(title) { if (Settings.watchlists(this).all().any { l -> l.items.any(title::matches) }) remove() }
        }
        actions += getString(R.string.remove_from_list, getString(R.string.notify_me)) to ::remove
    } else {
        if (!old.needsId) actions += getString(R.string.notify_open) to {
            startActivity(homeDetailsIntent("movie", old.id, old.name, old.cardPoster, null, null, null))
        }
        actions += getString(R.string.notify_stop) to ::remove
    }
    val message = old.takeIf { it.ready }?.let { getString(if (it.verified) R.string.notify_ready_note else R.string.notify_last_note,
        it.tier ?: getString(R.string.notify_non_cam)) }
    choose(old.name, actions.map { it.first }, message, header = false) { actions[it].second() }
}

internal fun Screen.notifyEpisodeMenu(card: NotifyFilm, open: () -> Unit) {
    val store = NotifyMe.store(this)
    val actions = listOf(getString(R.string.notify_open), getString(R.string.remove_from_list, getString(R.string.notify_me)))
    choose(card.name, actions, header = false) { index ->
        if (index == 0) open() else store.list?.let {
            if (store.write(it.readEpisode(card.id, remove = true))) notifyChanged()
        }
    }
}

internal fun Screen.nowWatchable(arrivals: List<NotifyFilm>) {
    if (center?.open == true) return // the center has shown it come in ([notifyChecked]): no banner
    // Not on the film's own title page, which has already turned to Play (design C notes, scene 5).
    // Only the kinds Settings › Notifications lets pop up ([NotifyKinds.pops]).
    val store = NotifyMe.store(this)
    val films = arrivals.filter { NotifyKinds.pops(store, it) && (this as? DetailsActivity)?.showsFilm(it) != true }
    val f = films.firstOrNull() ?: return
    val banner = LinearLayout(this).apply {
        background = popupFace()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(9), dp(15) / 2, dp(12), dp(15) / 2) // design C 4: 147 px tall
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        isFocusable = false
        val poster = f.friend?.pic ?: f.cardPoster
        if (poster != null) addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(HomeStyle.PLACEHOLDER, 4)
            clipToOutline = true
            Images.load(poster, this, dp(33))
        }, LinearLayout.LayoutParams(dp(33), dp(50)).apply { marginEnd = dp(10) })
    }
    val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun line(value: CharSequence, size: Float, bold: Boolean, color: Int) = words.addView(text("", size, bold, color).apply {
        text = value
        setSingleLine(); ellipsize = TextUtils.TruncateAt.END
    })
    // "● READY NOW": a red dot, tungsten words (design C 5). A friend's row or a sign-in problem (All Alerts): the center's words.
    val own = if (f.friend != null || f.id == FriendAlerts.SIGNIN) notifyWords(listOf(f)) else null
    val heading = (own?.first ?: getString(if (f.episode == null) R.string.notify_ready_now else R.string.new_episode)).uppercase(java.util.Locale.getDefault())
    line(android.text.SpannableString("●  $heading").apply {
        setSpan(android.text.style.ForegroundColorSpan(HomeStyle.LIST_RED), 0, 1, 0)
    }, 8.5f, true, Screen.TUNGSTEN)
    line(f.name, 13f, true, Screen.TEXT)
    val detail = own?.second ?: f.episode?.let { listOfNotNull(episodeCode(it.season, it.number), it.title).joinToString(HomeStyle.SEP) }
        ?: f.tier?.let { getString(R.string.notify_found, it) } ?: getString(R.string.notify_found_any)
    if (detail.isNotEmpty()) line(detail, 10f, false, Screen.TEXT_2)
    line(if (films.size == 1) getString(R.string.notif_link)
        else resources.getQuantityString(R.plurals.notif_link_more, films.size - 1, films.size - 1), 9f, true, Screen.TUNGSTEN)
    banner.addView(words, -1, -2)
    NotifyMe.show(this, banner)
}
