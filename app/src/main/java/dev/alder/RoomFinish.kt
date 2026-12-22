package dev.alder

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.alder.RoomMoviePicker.Step

/**
 * Movie Finished (H8) and, for the host, Choose Another Movie (H9) over it. Both are drawn from [RoomUi.state] (its
 * [RoomState.finished]) and [RoomUi.picker]; the picker's search, posters and cards are here, its file list is the Sources list
 * in pick mode ([StreamsActivity], cards from [moviePickCard]). Once the room is back in a lobby (a new movie) the lobby opens.
 */
class MovieFinishedActivity : Screen() {
    private val redraw = { render() }
    private val scene by lazy { ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }
    private lateinit var logo: ImageView
    private lateinit var titleText: TextView
    private lateinit var sub: TextView
    private lateinit var people: LinearLayout
    private lateinit var tally: LinearLayout
    private lateinit var pills: LinearLayout
    private lateinit var foot: TextView
    private lateinit var column: LinearLayout
    private lateinit var pickPage: FrameLayout
    private lateinit var search: EditText
    private lateinit var cancel: RoomPill
    private lateinit var spinner: RoomFace
    private lateinit var rail: HorizontalCardRail
    private var railMovies: List<Meta> = emptyList()
    private var artShown: String? = null
    private var logoShown: String? = null
    private var drawn: Any? = null // the seats, reactions and role last drawn, to rebuild only when they change
    private var pickShown: RoomMoviePicker.State? = null
    private var cardFor: Any? = null
    private var card: Dialog? = null
    private var filesOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RoomUi.state?.finished == null) return finish()
        logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        titleText = text("", SERIF_HERO, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false; visibility = View.GONE }
        sub = text("", BODY, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        people = LinearLayout(this)
        tally = LinearLayout(this)
        pills = LinearLayout(this)
        foot = text("", SMALL, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(logo, LinearLayout.LayoutParams(dp(210), dp(60)).apply { bottomMargin = dp(13) })
            addView(titleText, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(13) })
            addView(text(R.string.room_movie_finished, SERIF_HERO, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }, LinearLayout.LayoutParams(-2, -2))
            addView(sub, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(9) })
            addView(people, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
            addView(tally, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(15) })
            addView(pills, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22) })
            addView(foot, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        }
        pickPage = pickerPage()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BASE))
        setContentView(FrameLayout(this).apply {
            addView(scene, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply { setBackgroundColor(DEEP) }, FrameLayout.LayoutParams(-1, -1))
            addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(pickPage, FrameLayout.LayoutParams(-1, -1))
        })
        RoomUi.listen(redraw)
        render()
    }

    override fun onDestroy() {
        RoomUi.unlisten(redraw)
        card?.dismiss()
        if (::rail.isInitialized) rail.cards.forEach { it.unload() }
        super.onDestroy()
    }

    /**
     * Back from the Sources list. It is see-through, so this page is only paused under it: the return is a resume. Back on the
     * list itself (still choosing a file) steps the picker back to Choose {title}?; any other way out has moved the picker on.
     */
    override fun onResume() {
        super.onResume()
        if (!filesOpen) return
        filesOpen = false
        if (RoomUi.picker?.step == Step.SOURCES) RoomUi.actions?.pickerBack()
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val s = RoomUi.state ?: return finish()
        if (s.finished == null) { // a new movie: everyone is back in the lobby, and an open Leave Room? stays until answered
            startActivity(Intent(this, LobbyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(ASK_LEAVE, asking != null && card?.isShowing == true || sendingLeave?.get()?.isShowing == true))
            return finish()
        }
        if (asking == Asking.END && !s.isHost) show(null) // the host's Leave Room? (it can end the room): no longer theirs, it goes
        val done = s.finished
        if (s.art != artShown) { artShown = s.art; Images.load(s.art, scene, resources.displayMetrics.widthPixels, urgent = true) }
        if (s.logo != logoShown || titleText.text.toString() != s.title) showTitle(s)
        sub.setText(if (s.isHost) R.string.room_watched_together else R.string.room_wait_choose)
        foot.text = if (done.tooLong || done.minutes <= 0) getString(R.string.room_too_long)
            else resources.getQuantityString(R.plurals.room_closes_in, done.minutes, done.minutes)
        val look = listOf(s.seats.map { Triple(it.name, it.color, it.host to it.you) }, done.reactions, s.isHost)
        if (look != drawn) { drawn = look; people(s); tally(done); buttons(s) }
        (pills.findViewWithTag<RoomPill>("again"))?.off = done.minutes <= 0 // the room is closing: no time for another
        picking(if (s.isHost) RoomUi.picker else null)
    }

    /** The logo when the title has one and it loads, else the title in words. */
    private fun showTitle(s: RoomState) {
        logoShown = s.logo
        titleText.text = s.title
        val words = { titleText.visibility = View.VISIBLE; logo.visibility = View.GONE }
        if (s.logo == null) return words()
        titleText.visibility = View.GONE
        Images.load(s.logo, logo, Images.TITLE_LOGO_PX, urgent = true, look = Images.trimmedLogo, failed = words) { logo.visibility = View.VISIBLE }
    }

    /** Everyone still in the room: the circle, the name, and Host and You where they apply. */
    private fun people(s: RoomState) {
        people.removeAllViews()
        for (p in s.seats) people.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(9), 0, 0)
            addView(roomFace().apply { letter = p.name.take(1).uppercase(); color = p.color }, LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(text(p.name, SMALL, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false; setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(9) })
            val role = listOfNotNull(getString(R.string.room_host).takeIf { p.host }, getString(R.string.lbx_you).takeIf { p.you })
            addView(text(role.joinToString(" · "), LABEL_SP, color = HomeStyle.WHITE).apply { includeFontPadding = false },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        }, LinearLayout.LayoutParams(dp(100), dp(119)).apply { if (people.childCount > 0) marginStart = dp(6) })
    }

    /** How often each reaction showed during the movie, as glass chips (its 40 px image and the count); none, no row. */
    private fun tally(done: RoomFinished) {
        tally.removeAllViews()
        for ((emoji, n) in done.reactions) tally.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = glass(15)
            setPadding(dp(10), 0, dp(12), 0)
            val (image, word) = REACTIONS[emoji.coerceIn(0, REACTIONS.lastIndex)]
            addView(ImageView(this@MovieFinishedActivity).apply { setImageResource(image); contentDescription = getString(word) },
                LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(text("$n", BODY, color = HomeStyle.WHITE).apply { includeFontPadding = false; fontFeatureSettings = "tnum" },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        }, LinearLayout.LayoutParams(-2, dp(30)).apply { if (tally.childCount > 0) marginStart = dp(7) })
        tally.visibility = if (done.reactions.isEmpty()) View.GONE else View.VISIBLE
    }

    /** The host: Choose Another Movie, Leave Room. A guest: Leave Room. */
    private fun buttons(s: RoomState) {
        val keep = (pills.findFocus() as? RoomPill)?.tag
        pills.removeAllViews()
        fun addPill(key: String, words: Int, first: Boolean, go: () -> Unit) = RoomPill(this, getString(words), BUTTON_H, SMALL * 1.1f, 16, first)
            .apply { tag = key; setOnClickListener { if (!off) go() } }
            .also { pills.addView(it, LinearLayout.LayoutParams(-2, -2).apply { if (pills.childCount > 0) marginStart = dp(8) }) }
        if (s.isHost) addPill("again", R.string.room_choose_movie, true) { RoomUi.actions?.chooseAnotherMovie() }
        addPill("leave", R.string.room_leave, !s.isHost) { askLeave() }
        // The row's two ends stop the remote.
        pills.getChildAt(0).let { it.id = View.generateViewId(); it.nextFocusLeftId = it.id }
        pills.getChildAt(pills.childCount - 1).let { if (it.id == View.NO_ID) it.id = View.generateViewId(); it.nextFocusRightId = it.id }
        if (RoomUi.picker == null) ((keep?.let { pills.findViewWithTag<View>(it) }) ?: pills.getChildAt(0)).requestFocus()
    }

    private enum class Asking { LEAVE, END }
    private var asking: Asking? = null // what [card] asks: a guest's Leave Room?, or the host's (END: it can end the room)

    private fun show(next: Dialog?, what: Asking? = null) { card?.takeIf { it !== next }?.dismiss(); card = next; asking = what }

    /** Leave Room? (the host's has End for Everyone). */
    private fun askLeave() = show(askLeaveRoom(), if (RoomUi.state?.isHost == true) Asking.END else Asking.LEAVE)

    // ---------------------------------------------------------------- Choose Another Movie

    /** The search page: the title, Search Movies (the TV's keyboard), Cancel, and up to 12 posters under them. */
    private fun pickerPage(): FrameLayout {
        // Clickable so nothing under it is reached, never focusable: a focused page draws the TV's grey focus wash over all of it.
        val page = FrameLayout(this).apply { setBackgroundColor(BASE); visibility = View.GONE; isClickable = true; isFocusable = false }
        page.addView(text(R.string.room_choose_movie, SERIF_HERO, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }, at(96, 84))
        search = (text("", SMALL * 1.1f, view = EditText(this)) as EditText).apply {
            tag = "search"
            hint = getString(R.string.room_search_movies)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(8)
            setPadding(dp(16), 0, dp(16), 0)
            // The keyboard's Search (no key event) or a remote's Enter: once per press, not again on its release or repeat.
            setOnEditorActionListener { v, _, event ->
                if (event == null || event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                    val query = v.text.toString()
                    if (query.isNotBlank()) RoomUi.actions?.findMovie(query)
                }
                true
            }
            onFocusChangeListener = View.OnFocusChangeListener { _, has -> searchLook(has) }
        }
        searchLook(false)
        page.addView(search, at(96, 200, 560, 68))
        cancel = RoomPill(this, getString(R.string.action_cancel), BUTTON_H, SMALL * 1.1f, 16).apply {
            tag = "cancel"
            id = View.generateViewId(); nextFocusRightId = id; nextFocusUpId = id
            setOnClickListener { RoomUi.actions?.cancelPicker() }
        }
        search.id = View.generateViewId()
        search.nextFocusUpId = search.id; search.nextFocusLeftId = search.id; search.nextFocusRightId = cancel.id
        cancel.nextFocusLeftId = search.id
        page.addView(cancel, at(672, 200, -2, 68))
        rail = HorizontalCardRail(this, dp(8), dp(48), dp(5), dp(48), dp(5))
        page.addView(rail.scroller, at(0, 320, 1920, -2))
        spinner = roomFace().apply { ringOnly = true; visibility = View.GONE }
        page.addView(spinner, at(920, 538, 80, 80))
        return page
    }

    private val searchOn by lazy { rounded(HomeStyle.WHITE, 17) }
    private val searchOff by lazy { rounded(GLASS_HIGHLIGHT, 17).apply { setStroke(dp(1), TEXT and 0x8CFFFFFF.toInt()) } }
    private val searchIcon by lazy { getDrawable(R.drawable.ic_search)!!.mutate().apply { setBounds(0, 0, dp(17), dp(17)) } }

    /** Search Movies is a pill: white with dark words while the remote is on it, the lighter glass of a screen's first button at rest. */
    private fun searchLook(has: Boolean) {
        search.background = if (has) searchOn else searchOff
        val ink = if (has) BASE else HomeStyle.WHITE
        search.setTextColor(ink)
        search.setHintTextColor(ink and 0x00FFFFFF or (0xB8 shl 24)) // the words at 72%, as drawn
        searchIcon.setTint(ink)
        search.setCompoundDrawablesRelative(searchIcon, null, null, null)
    }

    /** What the picker shows: nothing (Movie Finished), the search page and its posters, or a card over it. */
    private fun picking(p: RoomMoviePicker.State?) {
        if (p == null) {
            if (pickShown != null) {
                pickShown = null; cardFor = null; show(null)
                pickPage.visibility = View.GONE
                column.visibility = View.VISIBLE
                spinner.ring = Ring.NONE
                pills.findViewWithTag<View>("again")?.requestFocus()
            }
            return
        }
        if (p === pickShown) return
        val before = pickShown
        pickShown = p
        pickPage.visibility = View.VISIBLE
        column.visibility = View.INVISIBLE // Movie Finished's buttons are under the page: the remote can't reach them
        if (!search.isFocused && search.text.toString() != p.query) search.setText(p.query)
        // The ring turns only while a search is out: a hidden spinner never runs.
        val searching = p.step == Step.SEARCHING
        spinner.visibility = if (searching) View.VISIBLE else View.GONE
        spinner.ring = if (searching) Ring.CHECKING else Ring.NONE
        if (p.movies != railMovies) posters(p.movies)
        val postersShown = p.movies.isNotEmpty() && p.step != Step.INPUT && p.step != Step.SEARCHING
        rail.scroller.visibility = if (postersShown) View.VISIBLE else View.INVISIBLE
        // Down from the top row, as the sheet draws it: Search Movies to the first poster, Cancel to the third (the last of
        // fewer); nothing while no posters show.
        search.nextFocusDownId = if (postersShown) rail.cards[0].id else search.id
        cancel.nextFocusDownId = if (postersShown) rail.cards[minOf(2, rail.cards.size - 1)].id else cancel.id
        when (p.step) {
            Step.INPUT -> if (before == null || before.step != Step.INPUT) search.requestFocus()
            Step.RESULTS -> if (before?.step != Step.RESULTS) { rail.selectIndex(p.focus); rail.focusSelected() }
            Step.SOURCES -> openFiles(p)
            else -> Unit
        }
        pickCard(p)
    }

    /** The cards over the search page: nothing found, search unavailable, Choose {title}?, and the release check. */
    private fun pickCard(p: RoomMoviePicker.State) {
        val key = p.step to p.focus
        if (key == cardFor) return
        cardFor = key
        val a = RoomUi.actions
        val back: () -> Unit = { cardFor = null; a?.pickerBack() }
        show(when (p.step) {
            Step.EMPTY -> roomCard(getString(R.string.room_no_movies), getString(R.string.room_try_another), back = back, buttons = arrayOf(
                getString(R.string.action_try_again) to { cardFor = null; a?.pickerBack(); typeAgain() }, getString(R.string.action_cancel) to back))
            Step.UNAVAILABLE -> roomCard(getString(R.string.room_search_unavailable), getString(R.string.check_connection), back = back, buttons = arrayOf(
                getString(R.string.action_try_again) to { cardFor = null; a?.findMovie(p.query); Unit }, getString(R.string.action_cancel) to back))
            Step.MOVIE -> roomCard(getString(R.string.room_choose_movie_q, p.movie?.name.orEmpty()), back = back, buttons = arrayOf(
                getString(R.string.room_choose_file) to { cardFor = null; a?.movieFiles(p); Unit }, getString(R.string.action_cancel) to back))
            Step.CHECKING -> roomCard(getString(R.string.room_preparing), spinner = true, back = back,
                buttons = arrayOf(getString(R.string.action_cancel) to back))
            else -> null
        })
    }

    /** Try Again after nothing was found: back on Search Movies with the TV's keyboard up. */
    private fun typeAgain() {
        search.requestFocus()
        search.post { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT) }
    }

    /** The results as Home's posters (its white focus border), each with its name under it. Built once per search. */
    private fun posters(movies: List<Meta>) {
        rail.cards.forEach { it.unload() }
        rail.cards.clear()
        rail.strip.removeAllViews()
        railMovies = movies
        movies.forEachIndexed { i, meta ->
            val card = MediaCardView(this, meta.name, Images.shownPoster(meta.id, meta.poster), meta.background, widthPx = dp(152), heightPx = dp(248),
                dimAlpha = 0f, fadeIn = false, retryOnFailure = true, home = true, nameYear = meta.year?.take(4)).apply {
                tag = "r$i"
                // Up: the first poster to Search Movies, the rest to Cancel; Down stops.
                id = View.generateViewId(); nextFocusDownId = id; nextFocusUpId = if (i == 0) search.id else cancel.id
                setOnFocusChanged { has -> if (has) rail.scrollToCard(i) }
                setOnClickListener { RoomUi.picker?.let { shown -> RoomUi.actions?.pickMovie(shown, i) } }
            }
            val name = text(meta.name, SMALL, color = HomeStyle.WHITE).apply {
                includeFontPadding = false; setSingleLine(); ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(10), 0, 0)
            }
            rail.appendCard(card, name)
            card.load()
        }
    }

    /** Choose a Source: the Sources list in pick mode for the chosen movie, over this page. */
    private fun openFiles(p: RoomMoviePicker.State) {
        val m = p.movie ?: return
        if (filesOpen) return
        filesOpen = true
        startActivity(Intent(this, StreamsActivity::class.java)
            .putExtra("type", "movie").putExtra("id", m.id).putExtra("videoId", m.id).putExtra("name", m.name)
            .putExtra("poster", m.poster).putExtra("background", Tmdb.savedBackdrop(m.id) ?: m.background).putExtra("logo", m.logo)
            .putExtra("label", m.name).putExtra("pick", true).putExtra("together", true).putExtra(StreamsActivity.ANOTHER_MOVIE, true))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0) {
            // On the search page Back is its Cancel (the cards over it have their own Back).
            if (RoomUi.picker != null && RoomUi.state?.isHost == true) RoomUi.actions?.cancelPicker() else askLeave()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** The lobby that opens on a new movie asks Leave Room? again: it was open on Movie Finished (or its file list) when the movie changed. */
internal const val ASK_LEAVE = "askLeave"

/** The deep dim Movie Finished lays over the title's picture (the mock's 86% of the page's own dark). */
private val DEEP = (0xDB shl 24) or (Screen.BASE and 0xFFFFFF)

/** Leave Room? asked over Preparing Movie… on the new movie's file list, while open: Movie Finished hands it on to the lobby too. */
private var sendingLeave: java.lang.ref.WeakReference<Dialog>? = null

/**
 * Leave Room?, as the lobby asks it. A guest: Stay or Leave Room. The host: Stay, Leave, Keep It Going (a guest hosts) or End
 * for Everyone; on their own, Stay or Leave Room (which ends it: no one to hand it to). [stay]: what Stay and Back do besides closing it.
 */
internal fun Screen.askLeaveRoom(stay: (() -> Unit)? = null): Dialog? {
    val s = RoomUi.state ?: return null
    val stays = getString(R.string.room_stay) to { stay?.invoke(); Unit }
    if (!s.isHost) return roomCard(getString(R.string.room_leave_q), getString(R.string.room_leave_guest_body), back = stay,
        buttons = arrayOf(stays, getString(R.string.room_leave) to { RoomUi.actions?.leaveRoom(); Unit }))
    val end = { if (RoomUi.state?.isHost == true) RoomUi.actions?.endRoom() }
    // Decided on the press: a friend who joined behind the card keeps the room (a guest hosts after the hand-over).
    val leaveAlone = { if (RoomUi.state?.seats?.any { !it.host } == true) RoomUi.actions?.leaveRoom() else end() }
    if (s.seats.none { !it.host }) return roomCard(getString(R.string.room_leave_q), back = stay,
        buttons = arrayOf(stays, getString(R.string.room_leave) to { leaveAlone(); Unit }))
    return roomCard(getString(R.string.room_leave_q), getString(R.string.room_leave_host_body), back = stay, buttons = arrayOf(
        stays, getString(R.string.room_leave_keep_going) to { RoomUi.actions?.leaveRoom(); Unit }, getString(R.string.room_end_everyone) to end))
}

/** The movie is over: Movie Finished over the screen that saw it, which goes (the lobby or the player). */
internal fun Activity.openFinished() = startActivity(Intent(this, MovieFinishedActivity::class.java))

/**
 * Choose Another Movie's cards over its file list: Preparing Movie… while the chosen file opens on this TV, Couldn't Load This
 * Movie when it doesn't ([retry] tries the same file), and Bring Everyone Back to the Lobby? once it's ready. Null: no card.
 */
internal fun StreamsActivity.moviePickCard(p: RoomMoviePicker.State, retry: () -> Unit): Dialog? {
    val a = RoomUi.actions
    val back = { a?.pickerBack(); Unit }
    return when (p.step) {
        Step.PREPARING -> roomCard(getString(R.string.room_preparing), spinner = true, back = back,
            buttons = arrayOf(getString(R.string.action_cancel) to back))
        Step.FAILED -> roomCard(getString(R.string.room_load_failed), getString(R.string.room_stays), back = back, buttons = arrayOf(
            getString(R.string.action_try_again) to retry, getString(R.string.room_back_to_movies) to back))
        Step.CONFIRM -> roomCard(getString(R.string.room_bring_back_q), getString(R.string.room_ready_again), back = back, buttons = arrayOf(
            getString(R.string.action_cancel) to back, getString(R.string.room_use_movie) to { a?.useMovie(p); Unit }))
        // Sent: the list waits under the spinner until the room answers (a refusal comes back as Couldn't Load This Movie).
        // Back here is the picker's Back while sending: Leave Room?, over the spinner.
        Step.SENDING -> roomCard(getString(R.string.room_preparing), spinner = true).apply {
            setCancelable(false)
            var leave: Dialog? = null
            setOnKeyListener { _, code, e ->
                if (code == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) leave = askLeaveRoom()?.also { d ->
                    // Leave Room? (not a lone host's, as on Movie Finished) stays open if the new movie comes now.
                    if (RoomUi.state?.seats?.any { !it.host } == true) sendingLeave = java.lang.ref.WeakReference(d)
                }
                code == KeyEvent.KEYCODE_BACK
            }
            // The question goes with the spinner. Its window going, not a dismiss listener: [restBehind] has that one.
            window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { leave?.dismiss() }
            })
        }
        else -> null
    }
}
