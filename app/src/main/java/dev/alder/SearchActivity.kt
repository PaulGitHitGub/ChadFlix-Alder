package dev.alder

import dev.alder.TitleSearch.PER_TYPE
import dev.alder.TitleSearch.SEARCH_WAIT
import dev.alder.TitleSearch.searchPool
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.Editable
import android.util.Log
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.text.Normalizer
import java.util.concurrent.Future

/** More complete title matches lead; ties retain the installed add-ons' order. */
internal fun <T> rankSearchTitles(items: List<T>, query: String, rating: (T) -> Double? = { null }, title: (T) -> String): List<T> {
    fun words(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    val wanted = words(query)
    if (wanted.isEmpty()) return items
    val articles = setOf("the", "a", "an")
    // "matrix" finds "The Matrix" as fully as the short film "Matrix"; then the better-rated title goes first.
    return items.sortedWith(compareBy<T> { item ->
        val actual = words(title(item)).let { if (wanted.first() !in articles && it.firstOrNull() in articles) it.drop(1) else it }
        when {
            actual == wanted -> 0
            actual.take(wanted.size) == wanted -> 1
            wanted.all { it in actual } -> 2
            actual.joinToString(" ").contains(wanted.joinToString(" ")) -> 3
            else -> 4
        }
    }.thenByDescending { rating(it) ?: 0.0 })
}

/**
 * What a render of [sections] shows, in order: the same key means the same rows, so a late add-on that adds nothing
 * redraws nothing. Each card is given by its id, poster and name, so a preferred add-on's answer with another poster
 * for the same title still redraws.
 */
internal fun searchRenderKey(sections: Map<String, List<String>>, query: String): String =
    query + "|" + sections.entries.joinToString("|") { (label, cards) -> label + ":" + cards.joinToString(",") }

/** SpeechRecognizer's error codes by name, for the log. */
internal fun voiceErrorName(code: Int): String = when (code) {
    1 -> "network timeout"; 2 -> "network"; 3 -> "audio"; 4 -> "server"; 5 -> "client"; 6 -> "speech timeout"
    7 -> "no match"; 8 -> "recognizer busy"; 9 -> "insufficient permissions"; 10 -> "too many requests"
    11 -> "server disconnected"; 12 -> "language not supported"; 13 -> "language unavailable"
    else -> "unknown"
}

internal fun <T> searchAnswersInAddonOrder(answers: Array<List<T>?>): List<T> = answers.filterNotNull().flatten()

internal object TitleSearch {
    const val PER_TYPE = 12
    const val SEARCH_WAIT = 6000L
    val searchPool = Images.newestFirst(8)

    fun ranked(answers: Array<List<Meta>?>, query: String): List<Meta> {
        // A card with no poster, or a broken link to one, is a stub (an add-on's "Inception" that opened "Untitled
        // Project", owner A-020): left out before the duplicates, so a title another add-on also names keeps the
        // copy with its poster.
        val found = searchAnswersInAddonOrder(answers)
            .filter { (it.type == "movie" || it.type == "series") && !it.poster.isNullOrBlank() && !Images.missing(it.poster) }
            .filterNot { isAddonMessage(it.name) }
            .distinctBy { it.type to it.id }
        return rankSearchTitles(found, query, rating = { it.rating?.toDoubleOrNull() }) { it.name }
    }
}

/** A film typed by name is found even while it's hidden from the rows: its card says why ([CinemaOnly.mark], owner 2026-12-17). */
internal fun searchMovies(ranked: List<Meta>, limit: Int) = ranked.asSequence().filter { it.type == "movie" }.take(limit).toList()

/** Search's Keyboard | Voice capsule in [room] px: which words show and the items' sides. Whole while it fits; else Keyboard is its
 *  icon alone, then Voice too; then the two icons' sides narrow from [pad] to [minPad] at least. An item is its sides, its
 *  [icon] and, with its words, a [gap] and the words ([keyWords], [voiceWords] px; no Voice: null). */
internal data class CapsuleFit(val keyWords: Boolean, val voiceWords: Boolean, val pad: Int)
internal fun capsuleFit(room: Int, keyWords: Float, voiceWords: Float?, icon: Int, gap: Int, pad: Int, minPad: Int): CapsuleFit {
    val n = if (voiceWords == null) 1 else 2
    val bare = 2 * pad + icon
    val key = bare + gap + keyWords
    val voice = voiceWords?.let { bare + gap + it } ?: 0f
    if (key + voice <= room) return CapsuleFit(true, true, pad)
    if (voiceWords != null && bare + voice <= room) return CapsuleFit(false, true, pad)
    if (n * bare <= room) return CapsuleFit(false, false, pad)
    return CapsuleFit(false, false, ((room - n * icon) / (2 * n)).coerceIn(minPad, pad))
}

/**
 * ChadFlix search: the catalogue under the focused title's hero ([ExploreScreen]); typing, the keys under Voice at the
 * left and Alder's Movies and Shows rows of home posters on the right.
 */
class SearchActivity : ExploreScreen() {
    private var ai: AskAi? = null
    override val aiSearch get() = ai != null
    private lateinit var input: EditText // the header's words: the typed query, or the catalogue's name as a hint
    private lateinit var recentBox: LinearLayout
    private lateinit var keyboard: LinearLayout
    private lateinit var headerBar: View
    private lateinit var nav: LinearLayout
    private lateinit var avatar: TextView
    private lateinit var tabSlot: ImageView // the magnifier's place under the capsule
    private lateinit var capsule: LinearLayout // Voice and Keyboard in the top bar ([attachCapsule])
    private lateinit var topPill: SearchPill // draws and moves the top bar's pill ([attachCapsule])
    private var arrived = false // the capsule has been put at rest ([SearchPill.openAtRest])
    private var voice: View? = null
    private lateinit var aiButton: View
    private var panelVoice: LinearLayout? = null // Voice Search in the Directors & Cast pop-up, which hides the top bar
    // The Directors & Cast pop-up (owner's option A): its panel over the page, and the name typed with Voice above the keys.
    private lateinit var panel: FrameLayout
    private lateinit var peopleSide: LinearLayout
    private lateinit var peopleField: TextView
    private var shownAt: Long? = null // when the page first had the remote (uptime ms)
    private var styleVoice: () -> Unit = {}
    private var recognizer: SpeechRecognizer? = null // ChadFlix: in-app listening, no Google overlay
    private var recognizerService: ComponentName? = null // null: the TV's default speech service
    private var listening = false
    private var heardSpeech = false // the service got as far as ready-for-speech this session
    private var beforeVoice: String? = null // the query as it was when listening began, while the header shows voice's words
    private var quiet = false // the header's words are changing for voice: don't search them
    private val restoreHeader = Runnable { restoreQuery() }
    private var searched: String? = null // the query the results on screen are for
    private var navTabIds = emptyList<String>()
    private val rightEdgeKeys = mutableSetOf<View>()
    private val cards = mutableListOf<MediaCardView>()
    private var firstKey: View? = null
    private var lastKey: View? = null
    private var lastKeyboardFocus: View? = null
    private var firstResult: View? = null
    private var resultsAction: View? = null
    private var rendered: String? = null // [searchRenderKey] of what's on screen
    private var request = 0
    private var userMovedFocus = false
    private val searchTasks = mutableListOf<Future<*>>()
    private val typed = Runnable { search(false) }
    // ChadFlix (A-902): while typing, the last results stay on screen until the new ones on screen have their posters
    // (from the add-ons answered so far), then the two swap in one frame ([SwapHold], as Home's pages): no loading ring
    // or empty tiles between. Never later than ANSWER_WAIT after the first add-on that finds titles; later add-ons then
    // only add titles at the rows' ends ([render]), so nothing on screen moves, except a late Movies row, which goes in
    // on top (owner 2026-12-08).
    private val resultsHold by lazy { SwapHold(resultsScroll, results, ::resultsReady, ::resultsSwapped) }
    private var heldCards: List<MediaCardView> = emptyList()
    private var searchSettled = false // every add-on has answered (or the wait ran out): the set is complete
    private var typedAt = 0L // the last key typed, for the swap's log
    private val answerLimit = Runnable { resultsHold.swap("answer") }

    /** Asked once a frame during a hold: Ints and an index loop only. */
    private fun resultsReady(): Boolean {
        if (resultsScroll.hasFocus()) return true // the remote went into the new results
        if (cards.isEmpty()) return searchSettled // nothing yet; or an empty or failed answer, which shows at once
        val w = resultsScroll.width // new rails start at their left: a card from here on is off screen
        for (i in 0 until cards.size) {
            val c = cards[i]
            if (c.left < w && !c.pictureShown) return false
        }
        return true
    }

    private fun resultsSwapped(reason: String?) {
        main.removeCallbacks(answerLimit)
        heldCards.forEach { it.unload() }
        heldCards = emptyList()
        if (reason == null) return
        val why = if (reason == "ready" && resultsScroll.hasFocus()) "down" else reason
        Log.d("Alder", "search: swapped in ${android.os.SystemClock.uptimeMillis() - typedAt} ms after the key ($why)")
    }

    private lateinit var keyboardButton: LinearLayout
    private lateinit var gear: View
    // The heading and the results, which move with [arrange]; the hero over the catalogue.
    private lateinit var resultsColumn: LinearLayout
    private lateinit var headingRow: View
    private lateinit var hero: View
    private var arranged = false
    private var resultsOpen = false // typed results with the keys closed: across the page ([arrange])
    private val resultsSlide = android.animation.ValueAnimator().apply {
        duration = ARRIVE_MS
        interpolator = EASE_OUT
        addUpdateListener { resultsColumn.translationX = it.animatedValue as Float }
    }
    // The arrival (design 2): 0 while the remote is in the top bar (the page 40 dp lower, the bar as today), 1 below it
    // (the page at the list page's places, the bar faded out as it moves up). One float, eased, from where it is.
    private var arrival = 0f
    private var arrivalFrom = 0f
    private var arrivalTo = 0f
    private lateinit var refreshRail: () -> Unit
    private val arrivalAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = ARRIVE_MS
        interpolator = EASE_OUT
        addUpdateListener { setArrival(arrivalFrom + (arrivalTo - arrivalFrom) * it.animatedFraction) }
    }
    private val rearranged = Runnable { if (lookupMode == null && input.text.isBlank() && gridOutOfDate()) search(false) }
    private var lookupMode: String? = null
    private var savedTitleQuery = ""
    private var rowQuery: ExploreQuery? = null // ChadFlix: the filters a row's More tile opened Search on

    override fun refreshCatalogue() {
        if (lookupMode == null) {
            cancelVoice()
            setHeader("")
            main.removeCallbacks(typed)
            search(false)
        }
    }

    override fun lookup(facet: String?, restoreTitle: Boolean) {
        cancelVoice()
        val fromPeople = lookupMode != null
        if (lookupMode == null) savedTitleQuery = input.text.toString()
        lookupMode = facet
        arranged = false // the pop-up moves the keys and the results: place them again
        showRecent() // people's names in the pop-up, searches outside it
        setHeader(if (facet == null && restoreTitle) savedTitleQuery else "")
        main.removeCallbacks(typed)
        toggleKeys(facet != null)
        search(false)
        // A person picked, or Back: the Filters pop-up again, on Directors & Cast.
        if (fromPeople && facet == null && wide) filterMenu(Facet.PEOPLE)
    }

    /**
     * Back closed the keys from the results: when the focused row still shows whole with the page at the top, every row above
     * it shows again, the remote where it was (tv10: Movies stayed scrolled away above Shows). A row lower than one page
     * keeps its scroll. The rows' heights don't change with the keys, so this needs no layout first.
     */
    private fun allRowsAfterKeys() {
        var row = currentFocus ?: return
        while (row.parent !== results) row = row.parent as? View ?: return
        if (row.bottom > resultsScroll.height) return
        resultsScroll.scrollTo(0, 0)
        // A card's glide still running (Down, then Back within ¼ s) would slide Movies away again: a no-op glide from the top
        // replaces it. After scrollTo, never before (it would start from the old place and pull the page back).
        resultsScroll.smoothScrollBy(0, 0)
        if (results.paddingBottom != dp(32)) results.setPadding(0, 0, 0, dp(32)) // the room that scroll needed goes
    }

    /** Opens or closes the keys, putting the remote on [to] if given. */
    private fun toggleKeys(open: Boolean, to: View? = null) {
        keyboard.visibility = if (open) View.VISIBLE else View.GONE
        recentBox.visibility = if (open) View.VISIBLE else View.GONE
        lastKeyboardFocus = if (open) firstKey else keyboardButton
        // Back to the top bar: there first, so the new arrangement settles with the bar shown (no flash out and in).
        if (to != null && isInside(to, headerBar)) to.requestFocus()
        updateHeading()
        linkBarDown()
        // Closing the keys: back to Filters over the catalogue, else (typed words) Keyboard.
        (to ?: if (open) firstKey else heroButton.takeIf { it.isShown } ?: keyboardButton)?.requestFocus()
    }

    /**
     * Down from anything in the top bar: Filters while the catalogue shows (the page slides up under it), the keys
     * under Voice while they're open, else by sight.
     */
    private fun linkBarDown() {
        if (!::resultsColumn.isInitialized) return // the names come before the page is built
        val down = if (wide) heroButton.id else View.NO_ID
        avatar.nextFocusDownId = down
        gear.nextFocusDownId = down
        bell?.view?.nextFocusDownId = down
        keyboardButton.nextFocusDownId = down
        aiButton.nextFocusDownId = down
        for (i in 1 until nav.childCount) nav.getChildAt(i).nextFocusDownId = down
        voice?.nextFocusDownId = if (keyboard.visibility == View.VISIBLE) firstKey?.id ?: View.NO_ID else down
    }

    /** The remote moved to [now]: in the top bar the page comes down under it, below it the page goes up ([arrival]). */
    private fun arrive(now: View) {
        val target = if (wide && !isInside(now, headerBar)) 1f else 0f
        if (target == arrivalTo) return
        arrivalAnim.cancel()
        arrivalFrom = arrival
        arrivalTo = target
        refreshRail()
        if (animationsOn()) arrivalAnim.start() else setArrival(target)
    }

    /** Only translations and alpha: nothing is laid out again. */
    private fun setArrival(t: Float) {
        arrival = t
        headerBar.alpha = 1 - t
        headerBar.translationY = -dp(ARRIVAL_DROP) * t
        val y = if (wide) dp(ARRIVAL_DROP) * (1 - t) else 0f
        hero.translationY = y
        if (aiSearch) resultsScroll.translationY = y else resultsColumn.translationY = y
        ai?.arrival(y)
        if (t == arrivalTo) refreshRail()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = authKey ?: return finish()
        // ChadFlix: from a Movies or Shows row's More tile, the catalogue starts on that row's filters and sort, with the
        // remote on its first poster once it's in.
        intent.getStringExtra("row")?.let { query = ExploreQuery.forRow(intent.getStringExtra("type") ?: "movie", it); rowQuery = query; postersFirst = true }
        val width = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val root = FrameLayout(this).apply { setBackgroundColor(HomeStyle.BLACK) }
        if (intent.getBooleanExtra("aiSearch", false)) {
            val page = AskAi()
            ai = page
            return page.open(root)
        }
        root.clipChildren = false
        headerBar = header()
        root.addView(headerBar, FrameLayout.LayoutParams(-1, dp(76)))

        // The heading over the posters' left edge: the catalogue's name, or what's typed.
        input = EditText(this).apply {
            setHintTextColor(HomeStyle.WHITE)
            setTextColor(HomeStyle.WHITE)
            textSize = HomeStyle.ROW_TITLE
            typeface = text("", HomeStyle.ROW_TITLE, bold = true).typeface
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            id = View.generateViewId()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            showSoftInputOnFocus = false // phone remotes and TalkBack type into it without our own keyboard's help
            background = null
            setPadding(0, 0, 0, 0)
            setSelectAllOnFocus(false)
            // No box: the header's words are underlined while the field has the remote.
            setOnFocusChangeListener { _, has ->
                paintFlags = if (has) paintFlags or Paint.UNDERLINE_TEXT_FLAG else paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
                invalidate()
                if (!has) (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
            }
        }
        keyboard = column(Gravity.START)
        buildKeyboard()
        keyboardButton = sideAction(R.drawable.ic_search, getString(R.string.ex_keyboard)) { toggleKeys(true) }
        attachCapsule()
        recentBox = column(Gravity.START).apply { clipChildren = false; clipToPadding = false }
        results = column(Gravity.START).apply { setPadding(0, 0, 0, dp(32)) }
        resultsScroll = object : ScrollView(this) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0
        }.apply {
            isVerticalScrollBarEnabled = false
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
            addView(results)
        }
        arrangePage(root, dp((width - RESULTS_X).toInt()))
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(HomeStyle.BLACK))
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (center?.open == true) return@addOnGlobalFocusChangeListener // the remote is in the center: the page stays put
            focusMoved(now)
            listFocusMoved(now)
            now?.let(::arrive)
            userMovedFocus = true
            if (lookupMode != null && results.hasFocus()) currentFocus?.let { focused ->
                val area = Rect()
                focused.getDrawingRect(area)
                results.offsetDescendantRectToMyCoords(focused,area)
                if (area.top < resultsScroll.scrollY) resultsScroll.scrollTo(0,area.top)
                else if (area.bottom > resultsScroll.scrollY+resultsScroll.height)
                    resultsScroll.scrollTo(0,area.bottom-resultsScroll.height)
            }
            topPill.focusOn(now)
            lastKey?.let { key ->
                if (!key.hasFocus()) updateKeyStyle(key, false)
            }
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                // A-503: a space at the end shows as a short line where the next letter goes, so Space is never invisible.
                s?.let { e ->
                    e.getSpans(0, e.length, SpaceMark::class.java).forEach(e::removeSpan)
                    if (e.endsWith(" ")) e.setSpan(spaceMark, e.length - 1, e.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (!quiet) {
                    // Real words (typing, a recent chip, Delete): voice gives way, so a late result
                    // or the "Didn't catch that" restore never overwrites them.
                    if (listening) {
                        Log.i(VOICE_TAG, "cancel: typed")
                        runCatching { recognizer?.cancel() }
                        listening = false
                        styleVoice()
                    }
                    main.removeCallbacks(restoreHeader)
                    beforeVoice = null
                }
                updateHeading()
                if (quiet) return
                invalidateCatalogue()
                ++request
                searchTasks.forEach { it.cancel(true) }
                searchTasks.clear()
                main.removeCallbacks(typed)
                typedAt = android.os.SystemClock.uptimeMillis()
                main.postDelayed(typed, TYPING_PAUSE)
            }
        })
        input.setOnEditorActionListener { _, _, _ ->
            main.removeCallbacks(typed)
            search(true)
            true
        }
        // Our keyboard only: the Android one never opens.
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        updateHeading()
        // The remote starts on Voice (owner, 2026-12-16; Keyboard with no Voice), focused now so the first frame lights it.
        toggleKeys(false, voice ?: keyboardButton)
        // The first frame is only the top bar and its pill (the page is hidden under it): the catalogue and the recent
        // searches start once it's drawn, so the pill moves as soon as the page opens.
        root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                root.viewTreeObserver.removeOnPreDrawListener(this)
                root.post { if (!isDestroyed) { showRecent(); if (searched == null) search(false) } }
                return true
            }
        })
    }

    /**
     * The page: the list page's hero across the top (design 2: the film's title in the band, its picture at the top
     * right, the count, Filters and Sort beside the cast) and the posters under it, which scroll while the hero stays
     * put; the top bar (Voice and Keyboard are in it: [attachCapsule]) over it while the remote is there ([arrive]).
     * While typing (the keys open, words searched, the people picker) the keys go under Voice and the heading and
     * results right of them ([arrange]); the views here start in that arrangement.
     */
    private fun arrangePage(root: FrameLayout, resultsW: Int) {
        panel = FrameLayout(this).apply {
            visibility = View.GONE
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(HomeStyle.BLACK); setStroke(dp(1), GLASS_EDGE); cornerRadius = dp(PANEL_RADIUS).toFloat()
            }
            addView(View(this@SearchActivity).apply { setBackgroundColor(GLASS_EDGE) }, FrameLayout.LayoutParams(dp(1), -1).apply {
                leftMargin = dp(PANEL_DIVIDER_X - PANEL_INSET); topMargin = dp(PANEL_TOP - PANEL_INSET); bottomMargin = dp(PANEL_TOP - PANEL_INSET)
            })
        }
        root.addView(panel, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(PANEL_INSET), dp(PANEL_INSET), dp(PANEL_INSET), dp(PANEL_INSET)) })
        peopleField = text("", BODY, color = TEXT).apply {
            hint = getString(R.string.ex_find_person)
            setHintTextColor(TEXT_2)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.START
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(HomeStyle.PLACEHOLDER, 16)
            setCompoundDrawablesRelative(getDrawable(R.drawable.ic_search)?.mutate()?.apply { setTint(TEXT_2); setBounds(0, 0, dp(13), dp(13)) }, null, null, null)
            compoundDrawablePadding = dp(8)
        }
        peopleSide = column(Gravity.CENTER_HORIZONTAL).apply {
            visibility = View.GONE
            addView(peopleField, LinearLayout.LayoutParams(-1, dp(KEY_H)))
            panelVoice?.let { addView(it, LinearLayout.LayoutParams(-2, dp(ACTION_H)).apply { topMargin = dp(12) }) }
        }
        root.addView(keyboard, FrameLayout.LayoutParams(dp(KEYS_W), -2).apply { leftMargin = dp(KEYS_X); topMargin = dp(SearchLayout.KEYS_TOP) })
        root.addView(recentBox, FrameLayout.LayoutParams(dp(KEYS_W), -2).apply {
            leftMargin = dp(KEYS_X); topMargin = dp(SearchLayout.KEYS_TOP + 7 * KEY_H + 8)
        })
        headingRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        }
        resultsColumn = column(Gravity.START).apply {
            addView(headingRow, LinearLayout.LayoutParams(-1, dp(QUERY_H)).apply { marginEnd = dp(KEYS_X) })
            addView(resultsScroll, LinearLayout.LayoutParams(resultsW, 0, 1f))
        }
        buildFilters()
        filters.view.nextFocusUpId = (voice ?: keyboardButton).id // Up from Filters: Voice, the bar coming back (owner, 2026-12-16)
        hero = listHero(root, heading, sortUp = filters.view) { pickQuerySort() }
        root.addView(resultsColumn, FrameLayout.LayoutParams(resultsW, -1).apply { leftMargin = dp(RESULTS_X); topMargin = dp(SearchLayout.ROW_TOP) })
        root.addView(peopleSide, FrameLayout.LayoutParams(dp(KEYS_W), -2).apply { leftMargin = dp(PANEL_LEFT); topMargin = dp(PANEL_TOP) })
        refreshRail = addResultsRail(root, { resultsColumn.translationY.toInt() }) {
            arrival == arrivalTo && lookupMode == null &&
                (keyboard.visibility != View.VISIBLE || resultsColumn.left - dp(24) - keyboard.right >= dp(8))
        }
        addMenu(root) // the Filters pop-up, over all of it
    }

    private var capsuleFitDue = true // the capsule's words and sides are checked before the next frame

    /** Focus targets for SearchPill. Fit the capsule around Home's centred tabs. */
    private fun attachCapsule() {
        aiButton = View(this).apply {
            id = View.generateViewId()
            isFocusable = true
            contentDescription = getString(R.string.ask_ai)
            setOnClickListener {
                cancelVoice()
                startActivityForResult(Intent(this@SearchActivity, SearchActivity::class.java)
                    .putExtra("aiSearch", true)
                    .putExtra("calendar", intent.getBooleanExtra("calendar", false))
                    .withBarCounts(intent), ASK_AI)
                @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            }
        }
        capsule = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            alpha = 0f // drawn by the pill
            addView(keyboardButton, LinearLayout.LayoutParams(-2, dp(CAPSULE_H - 4)))
            addView(aiButton, LinearLayout.LayoutParams(dp(36), dp(CAPSULE_H - 4)).apply { marginStart = dp(1) })
            voice?.let { addView(it, LinearLayout.LayoutParams(-2, dp(CAPSULE_H - 4)).apply { marginStart = dp(1) }) }
        }
        topPill = SearchPill(this, headerBar, capsule, voice as? LinearLayout, keyboardButton,
            tabSlot, avatar.parent as View, aiButton) {
            (1 until nav.childCount).mapNotNull { nav.getChildAt(it) as? TextView }
        }
        val bar = headerBar as FrameLayout
        bar.addView(topPill, 0, FrameLayout.LayoutParams(-1, -1))
        // ChadFlix (owner): Movies, Shows and the rest never move, and the capsule never runs onto them. When Keyboard | Voice
        // doesn't fit between the avatar and the magnifier's end (Large text, "Listening…"), Keyboard is its magnifier alone
        // (TalkBack still says its name); then, still short of room (many pages' names), Voice is its microphone alone too (red
        // while listening); then, as a last resort, the two icons' sides narrow (to 4 dp) so they fit. Sides and words keep
        // their size while they fit. Decided from the words' widths, so it changes only when they or the room do. The room
        // ends 8 dp before the first name's letters (inside its focus pill's room, which the capsule leaves when focus goes
        // there): at Normal text the whole Keyboard | Voice fits, as on .16.
        // Run before a frame is drawn, never in the layout pass: a view hidden during layout isn't laid out again (Android
        // drops a GONE view's request), so the capsule kept the hidden words' width and ran onto Movies (Shield, rc4).
        val items = listOfNotNull(keyboardButton, voice as? LinearLayout)
        val fit = {
            val first = nav.getChildAt(1) as? TextView
            val end = nav.left + (first?.let { it.left + it.paddingLeft - dp(8) } ?: tabSlot.right)
            val room = end - (avatar.parent as View).right - dp(9) - capsule.paddingLeft - capsule.paddingRight -
                if (aiButton.visibility == View.VISIBLE) dp(37) else 0
            fun words(item: LinearLayout) = (item.getChildAt(1) as TextView).let {
                it.paint.measureText(it.text, 0, it.text.length) + it.totalPaddingLeft + it.totalPaddingRight
            }
            val (keyWordsShown, voiceWordsShown, pad) = capsuleFit(room, words(keyboardButton), (voice as? LinearLayout)?.let(::words),
                icon = dp(12), gap = dp(6), pad = dp(ACTION_PAD), minPad = dp(4))
            var changed = false
            for (item in items) {
                val words = item.getChildAt(1) as TextView
                val shown = if (if (item === keyboardButton) keyWordsShown else voiceWordsShown) View.VISIBLE else View.GONE
                if (words.visibility != shown) { words.visibility = shown; changed = true }
                if (item.paddingLeft != pad) { item.setPadding(pad, 0, pad, 0); changed = true }
            }
            changed
        }
        capsule.viewTreeObserver.addOnPreDrawListener {
            if (!capsuleFitDue || capsule.width == 0) return@addOnPreDrawListener true
            capsuleFitDue = false
            !fit() // changed: this frame waits for the new layout (place() then puts the capsule and the pill)
        }
        // Never over the avatar: with the names already against it (no room even for two icons at 4 dp sides) the capsule
        // stops 8 dp after the avatar, and only then can its right end reach the first name.
        val place = {
            capsuleFitDue = true
            capsule.x = maxOf(nav.left + tabSlot.right - capsule.width, (avatar.parent as View).right + dp(8)).toFloat()
            topPill.relayout()
            // The first time everything has its place, in this same layout pass: the first frame drawn already has the
            // capsule at rest, the remote's button lit (owner: no opening animation, nothing to wait for).
            if (!arrived && capsule.width > 0) {
                arrived = true
                topPill.openAtRest(currentFocus?.takeIf { it === voice || it === keyboardButton || it === aiButton })
            }
        }
        nav.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        capsule.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() } // "Listening…" widens Voice
        bar.addView(capsule, FrameLayout.LayoutParams(-2, dp(CAPSULE_H), Gravity.START or Gravity.CENTER_VERTICAL))
        keyboardButton.nextFocusLeftId = avatar.id
        updateAiButton()
    }

    private fun updateAiButton() {
        if (!::aiButton.isInitialized) return
        val available = searchAiAvailable(this)
        if (!available && aiButton.hasFocus()) (voice ?: keyboardButton).requestFocus()
        aiButton.visibility = if (available) View.VISIBLE else View.GONE
        linkCapsule()
    }

    /**
     * Right from the capsule's right end (Voice) to the first page's name, Left from that name back to it (the names are
     * rebuilt as the add-ons' types arrive).
     */
    private fun linkCapsule() {
        if (!::capsule.isInitialized) return
        val buttons = listOfNotNull(keyboardButton, aiButton.takeIf { it.visibility == View.VISIBLE }, voice, nav.getChildAt(1))
        for ((left, right) in buttons.zipWithNext()) {
            left.nextFocusRightId = right.id
            right.nextFocusLeftId = left.id
        }
        // Into the capsule from the avatar or the first page's name (if any: never the capsule's own last button, which would
        // trap Left on it): Voice (owner, 2026-12-16), Keyboard with no Voice.
        (voice ?: keyboardButton).let { start -> avatar.nextFocusRightId = start.id; nav.getChildAt(1)?.nextFocusLeftId = start.id }
    }

    /**
     * The catalogue's arrangement ([w]: the keys closed: the hero, then posters across the page) or the typing one
     * (keys at the left, the heading and results right of them). A catalogue built for the other one is built again
     * for this one's width.
     */
    private fun arrange(w: Boolean, open: Boolean = false) {
        if (!::resultsColumn.isInitialized || (arranged && w == wide && open == resultsOpen)) return
        // Owner (rc5): the keys closed over typed results, which move left from beside them (not from the pop-up's panel).
        val slide = arranged && open && !resultsOpen && !wide && resultsColumn.left == dp(RESULTS_X)
        arranged = true
        wide = w
        resultsOpen = open
        val people = !w && lookupMode != null // the Directors & Cast pop-up
        val screenW = resources.displayMetrics.widthPixels
        // The posters' first column keeps 2 dp at its left for its ring. Typed results with the keys closed (Back from the
        // results, a voice search) start where the catalogue's posters do: no empty column where the keys were.
        val x = dp(when { w || open -> SearchLayout.SIDE - 2; people -> PANEL_RESULTS_X; else -> RESULTS_X })
        // Laid out once at the new place; the move left is only a translation from the old one, eased.
        resultsSlide.cancel()
        resultsColumn.translationX = 0f
        if (slide && animationsOn()) {
            val from = (resultsColumn.left - x).toFloat()
            resultsColumn.translationX = from
            resultsSlide.setFloatValues(from, 0f)
            resultsSlide.start()
        }
        // The pop-up's faces end inside its panel at Large too (rc5: the right column ran off it), 40 dp in as at Normal.
        val resultsW = if (people) minOf(dp(PANEL_RESULTS_W), screenW - x - dp(PANEL_INSET + 16)) else screenW - x
        (resultsColumn.layoutParams as FrameLayout.LayoutParams).apply {
            // Under the 100% hero, the first row's ring 4 dp above it, as on a list.
            leftMargin = x; topMargin = if (w) (dp(SearchLayout.LIST_GRID_TOP) / grow).toInt() - dp(4) else dp(if (people) PANEL_TOP else SearchLayout.ROW_TOP)
            width = resultsW; bottomMargin = if (people) dp(PANEL_TOP) else 0
        }
        (resultsScroll.layoutParams as LinearLayout.LayoutParams).width = resultsW
        headingRow.visibility = if (w || people) View.GONE else View.VISIBLE
        // The pop-up's panel covers the page, the top bar hidden under it; the name and Voice go above the keys.
        panel.visibility = if (people) View.VISIBLE else View.GONE
        peopleSide.visibility = panel.visibility
        headerBar.visibility = if (people) View.INVISIBLE else View.VISIBLE
        val keysX = dp(if (people) PANEL_LEFT else KEYS_X)
        val keysTop = if (people) PANEL_KEYS_TOP else SearchLayout.KEYS_TOP
        (keyboard.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = keysX; topMargin = dp(keysTop) }
        (recentBox.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = keysX; topMargin = dp(keysTop + 7 * KEY_H + if (people) 24 else 8) }
        val up = ((if (people) panelVoice else voice) ?: input).id
        (keyboard.getChildAt(0) as LinearLayout).let { row -> for (i in 0 until row.childCount) row.getChildAt(i).nextFocusUpId = up }
        keyboard.requestLayout()
        recentBox.requestLayout()
        resultsColumn.requestLayout()
        // The rows hid the cards past their old right edge: once laid out at the new width, those show (or hide) again
        // and the focused title's name follows it.
        resultsColumn.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                resultsColumn.viewTreeObserver.removeOnPreDrawListener(this)
                shownGroups.values.forEach { it.rail.showVisibleCards(); it.rail.onScroll?.invoke() }
                return true
            }
        })
        // A new arrangement starts settled: the page under the bar while the remote is in it (or while typing).
        arrivalAnim.cancel()
        arrivalTo = if (w && currentFocus?.let { isInside(it, headerBar) } == false) 1f else 0f
        setArrival(arrivalTo)
        linkBarDown()
        main.removeCallbacks(rearranged)
        main.post(rearranged)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && shownAt == null) shownAt = SystemClock.uptimeMillis()
    }

    /** A-505: the results row a title page was opened from, and how far along it was scrolled. */
    private var leftAt: Pair<HorizontalCardRail, Int>? = null

    override fun onRestart() {
        super.onRestart()
        if (!aiSearch && lookupMode == null && ::input.isInitialized && input.text.isBlank() &&
            catalogueVotes != Settings.foreignVotes(this)) refreshCatalogue()
        leftAt?.let { (rail, x) ->
            leftAt = null
            rail.scroller.post { if (rail.scroller.isAttachedToWindow) rail.scroller.scrollTo(x, 0) }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::nav.isInitialized) updateNavTabs()
        if (::barBadges.isInitialized) barBadges.refresh()
        updateAiButton()
    }

    override fun notifyChanged() { if (::barBadges.isInitialized) barBadges.refresh() } // the bell's count

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_PROFILE && !isFinishing) {
            if (resultCode == RESULT_OK) {
                avatar.text = profileInitial() // the picker can rename the profile it comes back with
                avatar.requestFocus()
            } else finishAffinity()
        }
        // Back to Search from Ask AI's magnifier: on Voice as on arrival (owner, 2026-12-16), the pill already there.
        if (requestCode == ASK_AI && resultCode == RESULT_OK && !isFinishing) (voice ?: keyboardButton).let { start ->
            start.requestFocus()
            if (arrived) topPill.openAtRest(start)
        }
    }

    override fun onPause() {
        if (aiSearch && listening) ai?.missed(false) else cancelVoice()
        pendingTab?.let(main::removeCallbacks) // ChadFlix: a tab rested on, then the page left: nothing opens behind
        pendingTab = null
        super.onPause()
    }

    override fun onStop() {
        cancelVoice()
        super.onStop()
    }

    // The add-ons' catalog types, for Live and the per-type tabs that Home shows too.
    private var availableTabs: List<String> = emptyList()

    private fun profileInitial() = Profiles.active(this)?.name?.take(1)?.uppercase() ?: "A"

    private fun header(): View {
        val bar = FrameLayout(this).apply { setPadding(dp(PAD), 0, dp(PAD), dp(12)) }
        avatar = text(profileInitial(), SMALL, bold = true, color = HomeStyle.WHITE).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.nav_profile)
            val rest = rounded(HomeStyle.AVATAR, 20)
            fun style(focused: Boolean) {
                background = if (focused) rounded(HomeStyle.WHITE, 20) else rest
                setTextColor(if (focused) HomeStyle.BLACK else HomeStyle.WHITE)
                grow(focused).start()
            }
            style(false)
            isFocusable = true
            setOnFocusChangeListener { _, has -> style(has) }
            setOnClickListener {
                startActivityForResult(Intent(this@SearchActivity, ProfilesActivity::class.java).putExtra("pick", true), PICK_PROFILE)
                @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            }
        }
        val avatarBox = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            addView(avatar, FrameLayout.LayoutParams(dp(30), dp(30)))
        }
        bar.addView(avatarBox, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.START or Gravity.CENTER_VERTICAL))
        nav = NavBar(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        tabSlot = ImageView(this)
        nav.addView(tabSlot, LinearLayout.LayoutParams(dp(44), -1))
        barBadges = BarBadges(bar, nav)
        // Last time's types first, so the first layout has the same names (and capsule place) as Home's bar expects.
        availableTabs = searchTabs(this)
        updateNavTabs()
        // The profile's add-ons as saved (null: none saved yet, keep last time's); an empty list is kept too.
        background({ Stremio.savedAddons(authKey.orEmpty())?.availableTabs() }) { r ->
            r.getOrNull()?.let { availableTabs = searchTabs(this, save = it); updateNavTabs(); updateAiButton() }
        }
        bar.addView(nav, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        // As Home's: a gear for Settings at the right.
        gear = ImageView(this).apply {
            setImageResource(R.drawable.ic_settings)
            contentDescription = getString(R.string.menu_settings)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isFocusable = true
            fun style(on: Boolean) {
                background = if (on) HomeStyle.pill(HomeStyle.WHITE) else null
                setColorFilter(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
            }
            style(false)
            setOnFocusChangeListener { _, has -> style(has) }
            setOnClickListener { startActivity(Intent(this@SearchActivity, SettingsActivity::class.java)) }
        }
        bar.addView(gear, FrameLayout.LayoutParams(dp(44), dp(32), Gravity.END or Gravity.CENTER_VERTICAL))
        bell = Bell(this, bar, gear) {}
        val dot = View(this).apply {
            background = rounded(TUNGSTEN, 4)
            elevation = dp(4).toFloat()
            visibility = if (Updates.hasUpdate(this@SearchActivity)) View.VISIBLE else View.GONE
        }
        bar.addView(dot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(1)
        })
        dot.translationY = -dp(11).toFloat()
        return bar
    }

    private lateinit var barBadges: BarBadges

    private fun updateNavTabs() {
        val tabs = barTabs(availableTabs)
        val ids = tabs.map { it.first }
        if (ids == navTabIds) return
        val focusedId = nav.focusedChild?.let { navTabIds.getOrNull(nav.indexOfChild(it) - 1) }
        navTabIds = ids
        nav.removeViews(1, nav.childCount - 1)
        tabs.forEach { (id, words) ->
            nav.addView(barBadges.name(id, words).apply {
                val open = Runnable { openTab(id) }
                // The white pill under the name and its colour are [SearchPill]'s.
                setOnFocusChangeListener { _, has ->
                    // ChadFlix: as on Home, resting on a page's name opens it.
                    if (aiSearch) {
                        background = if (has) HomeStyle.pill(HomeStyle.WHITE) else null
                        setTextColor(if (has) HomeStyle.BLACK else HomeStyle.WHITE)
                    }
                    pendingTab?.let(main::removeCallbacks)
                    pendingTab = if (has) Runnable { if (hasWindowFocus()) open.run() }.also { main.postDelayed(it, HomeStyle.NAV_WAIT) } else null
                }
                setOnClickListener { pendingTab?.let(main::removeCallbacks); open.run() }
            })
        }
        if (focusedId != null) nav.getChildAt(ids.indexOf(focusedId) + 1).requestFocus()
        linkCapsule()
        linkBarDown()
    }

    /** A-906: Up from a top-row key goes to the half of the Keyboard/Voice capsule nearest above its column
     * (set as the key takes focus, when both are laid out; the Directors & Cast pop-up keeps its one Voice). */
    private fun linkKeysUp() {
        val row = keyboard.getChildAt(0) as? LinearLayout ?: return
        val halves = listOfNotNull(keyboardButton, aiButton, voice).filter { it.isShown && it.width > 0 }
        if (halves.size < 2 || panel.visibility == View.VISIBLE) return
        val at = IntArray(2)
        fun centre(v: View): Int { v.getLocationOnScreen(at); return at[0] + v.width / 2 }
        val centres = halves.map(::centre)
        for (i in 0 until row.childCount) row.getChildAt(i).let { key ->
            val x = centre(key)
            key.nextFocusUpId = halves[centres.indices.minBy { kotlin.math.abs(centres[it] - x) }].id
        }
    }

    /** ChadFlix's keyboard: a-z then 1-0 in six columns, Space and Delete as words under them, Voice Search above. */
    private fun buildKeyboard() {
        val rows = "abcdefghijklmnopqrstuvwxyz1234567890".chunked(6).map { chars ->
            val row = keyRow()
            chars.mapIndexed { column, char -> key(char.toString(), row, 1, column == 5) { append(char.toString()) } }
        }
        val last = keyRow()
        val space = key(getString(R.string.search_space), last, 3, false) { append(" ") }
        val delete = key(getString(R.string.search_delete), last, 3, true) { delete() }
        delete.setOnLongClickListener { if (aiSearch) input.text.clear() else clearQuery(); true } // hold Delete: the whole query

        if (!aiSearch && SpeechRecognizer.isRecognitionAvailable(this)) {
            val view = sideAction(R.drawable.ic_mic, getString(R.string.search_voice), focused = { v -> lastKeyboardFocus = v }) {
                requestVoice()
            }
            val label = view.getChildAt(1) as TextView
            val inPanel = sideAction(R.drawable.ic_mic, getString(R.string.search_voice_long)) { view.performClick() }.apply {
                val icon = getChildAt(0) as ImageView
                val words = getChildAt(1) as TextView
                words.textSize = BODY
                fun style(on: Boolean) {
                    background = if (on) HomeStyle.pill(HomeStyle.WHITE) else null
                    icon.setColorFilter(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
                    words.setTextColor(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
                }
                style(false)
                setOnFocusChangeListener { _, has -> style(has) }
            }
            panelVoice = inPanel
            styleVoice = {
                label.text = getString(if (listening) R.string.search_listening else R.string.search_voice)
                (inPanel.getChildAt(1) as TextView).text = getString(if (listening) R.string.search_listening else R.string.search_voice_long)
                capsuleFitDue = true // "Listening…" may not fit where "Voice" did, or fit again
                if (::topPill.isInitialized) { topPill.listening = listening; topPill.invalidate() }
            }
            voice = view
        }
        rows.forEachIndexed { r, keys ->
            keys.forEachIndexed { c, v ->
                if (r > 0) v.nextFocusUpId = rows[r - 1][c].id // the top row's: [arrange]
                v.nextFocusDownId = if (r < rows.lastIndex) rows[r + 1][c].id else (if (c < 3) space else delete).id
            }
        }
        space.nextFocusUpId = rows.last()[1].id
        delete.nextFocusUpId = rows.last()[4].id
        voice?.nextFocusDownId = rows[0][0].id
        panelVoice?.nextFocusDownId = rows[0][0].id
    }

    /**
     * Voice and Keyboard: an icon and words in the top bar's capsule. The capsule is invisible: its views are the focus
     * targets and give [SearchPill] the places to draw them.
     */
    private fun sideAction(iconRes: Int, words: String, focused: (View) -> Unit = {}, click: () -> Unit) = LinearLayout(this).apply {
        id = View.generateViewId()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(ACTION_PAD), 0, dp(ACTION_PAD), 0)
        isFocusable = true
        contentDescription = words
        addView(ImageView(this@SearchActivity).apply { setImageResource(iconRes) }, LinearLayout.LayoutParams(dp(12), dp(12)))
        addView(text(words, 12.5f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        setOnClickListener { click() }
        setOnFocusChangeListener { v, has -> if (has) focused(v) }
    }

    /**
     * The hero (with Filters and Sort) shows over the catalogue with the keys closed. While typing the heading names the
     * catalogue, so the remote doesn't stop on it.
     */
    private fun updateHeading() {
        // While voice has the header (listening, "Didn't catch that"), the query before it decides: nothing moves
        // until real words come.
        val catalogue = lookupMode == null && (beforeVoice ?: input.text.toString()).isBlank()
        if (::peopleField.isInitialized) peopleField.text = input.text
        val keysClosed = keyboard.visibility != View.VISIBLE
        arrange(catalogue && keysClosed, open = !catalogue && keysClosed && lookupMode == null)
        showCatalogueControls(wide)
        if (catalogue && input.hasFocus()) (firstKey?.takeIf { keyboard.visibility == View.VISIBLE } ?: keyboardButton).requestFocus() // A-027
        input.isFocusable = !catalogue
    }

    /** No words (hold Delete, Back on the keys, Clear Search): the catalogue again; the remote stays where it is. */
    private fun clearQuery() {
        cancelVoice()
        input.setText("")
        main.removeCallbacks(typed)
        search(false)
    }

    /** The header's words without searching them: voice's partial words, "Didn't catch that", the query back again. */
    private fun setHeader(words: String) {
        quiet = true
        input.setText(words)
        input.setSelection(words.length)
        quiet = false
    }

    /** Ends a "Didn't catch that" or a cancelled listen: the query as it was before. */
    private fun restoreQuery() {
        main.removeCallbacks(restoreHeader)
        val old = beforeVoice ?: return
        beforeVoice = null
        setHeader(old)
        // Listening dropped a pending typed search: run it now so the header and the results agree.
        if (old.trim() != searched) { main.removeCallbacks(typed); main.post(typed) }
    }

    /** The Shield's own speech service, named outright: tried once when the default binding refuses. */
    private fun katnissService(): ComponentName? = runCatching {
        packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .let { found -> found.firstOrNull { it.packageName == KATNISS } ?: found.firstOrNull() }
    }.getOrNull() ?: ComponentName(KATNISS, "com.google.android.apps.tvsearch.voice.recognition.KatnissRecognitionService")

    private fun recognizer(): SpeechRecognizer = recognizer ?: run {
        val service = recognizerService
        Log.i(VOICE_TAG, "create recognizer: " + (service?.flattenToShortString() ?: "default service"))
        (if (service == null) SpeechRecognizer.createSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this, service)).also {
            it.setRecognitionListener(VoiceListener(it))
            recognizer = it
        }
    }

    private fun requestVoice() {
        if (listening) return stopVoice()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) startVoice()
        else requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
    }

    private fun startVoice() {
        if (isFinishing || isDestroyed) return
        val r = runCatching { recognizer() }.getOrElse { Log.w(VOICE_TAG, "create failed"); ai?.missed(true); return }
        if (!aiSearch) r.cancel() // one session at a time
        restoreQuery()
        main.removeCallbacks(typed) // a pending typed search mustn't run on voice's partial words
        if (!aiSearch) beforeVoice = input.text.toString()
        heardSpeech = false
        listening = true
        styleVoice()
        if (aiSearch) ai?.awaitSpeech() else updateHeading()
        Log.i(VOICE_TAG, "startListening (" + (recognizerService?.flattenToShortString() ?: "default service") + ")")
        runCatching {
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            })
        }.onFailure { Log.w(VOICE_TAG, "startListening failed"); cancelVoice(); ai?.missed(true) }
    }

    /** OK while listening: the service stops and answers with what it heard (results or no match). */
    private fun stopVoice() {
        Log.i(VOICE_TAG, "stopListening")
        ai?.awaitSpeech(5_000L)
        runCatching { recognizer?.stopListening() }.onFailure { ai?.missed(true) }
        if (aiSearch) return // keep the listening stage until the answer
        listening = false
        styleVoice()
    }

    /** Back, Clear, leaving the page: drop the session and put the query back. */
    private fun cancelVoice() {
        ai?.let { main.removeCallbacks(it.speechTimeout) }
        if (listening) Log.i(VOICE_TAG, "cancel")
        runCatching { recognizer?.cancel() }
        if (aiSearch) { runCatching { recognizer?.destroy() }; recognizer = null }
        listening = false
        styleVoice()
        restoreQuery()
    }

    private inner class VoiceListener(val source: SpeechRecognizer) : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { if (source !== recognizer) return; heardSpeech = true; Log.i(VOICE_TAG, "onReadyForSpeech") }
        override fun onBeginningOfSpeech() { Log.i(VOICE_TAG, "onBeginningOfSpeech") }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            if (source === recognizer) ai?.awaitSpeech(5_000L)
            Log.i(VOICE_TAG, "onEndOfSpeech")
        }
        override fun onEvent(eventType: Int, params: Bundle?) { Log.i(VOICE_TAG, "onEvent $eventType") }

        override fun onPartialResults(partialResults: Bundle?) {
            if (source !== recognizer) return
            val words = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (words.isNullOrBlank()) return
            if (aiSearch) ai?.partial(words) else if (beforeVoice != null) setHeader(words.trim())
        }

        override fun onResults(results: Bundle?) {
            if (source !== recognizer) return
            val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            ai?.let { return if (words.isNullOrBlank()) it.missed(false) else it.ask(words) }
            listening = false
            styleVoice()
            val spoken = words?.trim()
            Log.i(VOICE_TAG, "onResults: " + (if (spoken.isNullOrEmpty()) "nothing" else "${spoken.length} chars"))
            if (spoken.isNullOrEmpty()) return missed()
            main.removeCallbacks(restoreHeader)
            beforeVoice = null
            input.setText(spoken)
            input.setSelection(spoken.length)
            main.removeCallbacks(typed)
            search(true)
        }

        override fun onError(error: Int) {
            if (source !== recognizer) return
            Log.w(VOICE_TAG, "onError $error (${voiceErrorName(error)})" + (recognizerService?.let { " via ${it.flattenToShortString()}" } ?: " via default service"))
            val wasListening = listening
            listening = false
            styleVoice()
            // The default binding refused before listening began: name Katniss's service outright and try once more.
            if (wasListening && !heardSpeech && recognizerService == null && error in RETRY_ERRORS) {
                runCatching { recognizer?.destroy() }
                recognizer = null
                recognizerService = katnissService()
                restoreQuery()
                return startVoice()
            }
            ai?.let { return it.missed(error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) }
            missed()
        }
    }

    /** No words: "Didn't catch that" in the header for a moment, then the query as it was. */
    private fun missed() {
        if (beforeVoice == null) return
        setHeader(getString(R.string.search_voice_missed))
        main.removeCallbacks(restoreHeader)
        main.postDelayed(restoreHeader, MISSED_SHOWN)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Refused: Ask AI offers retry. Ordinary Search keeps its keys.
        if (requestCode != MIC_REQUEST) return
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
            main.post { if (!aiSearch || ai?.listeningStage == true) startVoice() }
        else if (ai?.listeningStage == true) ai?.permissionDenied()
    }

    private fun keyRow() = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        keyboard.addView(this, LinearLayout.LayoutParams(-1, dp(KEY_H)))
    }

    /** Plain white words; the focused key is a white pill with black words, as in the top bar. */
    private fun updateKeyStyle(view: View, has: Boolean) {
        view.background = if (!has) null else if (aiSearch) rounded(HomeStyle.WHITE, 5) else HomeStyle.pill(HomeStyle.WHITE)
        if (view is TextView) view.setTextColor(if (has) HomeStyle.BLACK else HomeStyle.WHITE)
    }

    private fun key(label: String, row: LinearLayout, span: Int, rightEdge: Boolean, click: () -> Unit): TextView {
        val view = text(label, if (label.length > 1) SMALL else BODY, color = HomeStyle.WHITE).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER
            isFocusable = true
        }
        if (aiSearch) {
            view.textSize = if (span > 1) 11f else 13f
            view.setTextColor(if (span > 1) TEXT_2 else TEXT)
        }
        view.setOnFocusChangeListener { v, has ->
            if (has) lastKeyboardFocus = view
            if (!aiSearch && has && view.parent === keyboard.getChildAt(0)) linkKeysUp() // laid out by now, wherever the capsule sits
            updateKeyStyle(v, has)
            if (aiSearch) view.typeface = if (has) heavyFace else mediumFace
        }
        view.setOnClickListener {
            val previous = lastKey
            lastKey = view
            if (previous != null && previous !== view && !previous.hasFocus()) updateKeyStyle(previous, false)
            click()
        }
        row.addView(view, LinearLayout.LayoutParams(dp(KEY_W * span), -1))
        if (firstKey == null) firstKey = view
        if (rightEdge) rightEdgeKeys += view
        return view
    }

    /** A-503: a trailing space drawn as an underscore-width line on the baseline, in the hint's grey. */
    private class SpaceMark(private val color: Int, private val thick: Float) : android.text.style.ReplacementSpan() {
        override fun getSize(paint: android.graphics.Paint, text: CharSequence?, start: Int, end: Int, fm: android.graphics.Paint.FontMetricsInt?) =
            paint.measureText("n").toInt()
        override fun draw(canvas: android.graphics.Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int,
                          bottom: Int, paint: android.graphics.Paint) {
            val was = paint.color
            paint.color = color
            val w = paint.measureText("n")
            canvas.drawRect(x + w * 0.15f, y + thick, x + w * 0.85f, y + 2 * thick, paint)
            paint.color = was
        }
    }
    private val spaceMark by lazy { SpaceMark(TEXT_2, resources.displayMetrics.density * 1.5f) }

    private fun append(value: String) {
        restoreQuery()
        val at = input.selectionStart.coerceIn(0, input.length())
        input.text.insert(at, value)
        input.setSelection(at + value.length)
    }

    private fun delete() {
        restoreQuery()
        val at = input.selectionStart.coerceIn(0, input.length())
        if (at > 0) {
            input.text.delete(at - 1, at)
            input.setSelection(at - 1)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (notifyKeys(event)) return true
        // The OK that opened Search (the top bar also opens it on a rest) does nothing here: a press begun before the
        // page had the remote, or in its first moment, would otherwise start Voice Search or open a picker.
        val opened = shownAt
        if (event.keyCode in OK_KEYS && (opened == null || event.downTime < opened + ARRIVAL_GRACE)) return true
        ai?.let { return it.key(event) || super.dispatchKeyEvent(event) }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val focus = currentFocus
            // Back while listening cancels it and keeps the page.
            if (event.keyCode == KeyEvent.KEYCODE_BACK && listening) { cancelVoice(); return true }
            // Back in the Filters pop-up steps back a page, or closes it.
            if (event.keyCode == KeyEvent.KEYCODE_BACK && backFromPicker()) return true
            if (event.keyCode == KeyEvent.KEYCODE_BACK && keyboard.visibility == View.VISIBLE) {
                when {
                    lookupMode != null -> lookup(null)
                    // Back on the keys first clears what's typed, then closes them.
                    input.text.isNotEmpty() && !resultsScroll.hasFocus() -> clearQuery()
                    // From the results: the keys close and the results move left, the remote on the same title (owner, rc5).
                    input.text.isNotEmpty() -> { toggleKeys(false, currentFocus); allRowsAfterKeys() }
                    else -> toggleKeys(false, keyboardButton)
                }
                return true
            }
            // Back with words found (a voice search: the keys are closed): the catalogue again, before Back leaves.
            if (event.keyCode == KeyEvent.KEYCODE_BACK && lookupMode == null && input.text.isNotEmpty()) {
                keyboardButton.requestFocus() // A-027: Keyboard, not Voice: a stray OK never asks for the microphone
                clearQuery()
                return true
            }
            // ChadFlix (owner's rule): Back goes to the previous page, never just up to Voice. From posters a filter narrowed,
            // that's the Filters pop-up, on the filter last used; otherwise Back leaves Search for Home. A More tile's own
            // filters, unchanged, go straight back to the row.
            if (event.keyCode == KeyEvent.KEYCODE_BACK && resultsScroll.hasFocus() && query != rowQuery && reopenLastFilter()) return true
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && focus in rightEdgeKeys && lookupMode == null && input.text.isNotBlank()) {
                // Still loading (nothing to land on): stay put rather than let Android's search jump to the gear.
                (firstResult ?: resultsAction)?.requestFocus()
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && cards.any { it === focus }) {
                if (firstResult === focus || cards.indexOfFirst { it === focus } == 0) {
                    if (leftToKeys()) return true
                }
            }
            // Up from the typed words (the heading): the top bar's Keyboard. The field kept the key, then Android's search
            // jumped to the avatar (tv5-main, tv5-new).
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && focus === input && lookupMode == null) { keyboardButton.requestFocus(); return true }
            // Up from the top row with the keys closed: straight to Keyboard, not first to the typed words (a press that
            // showed nothing) and then the avatar (tv5-second).
            // Asked of the results alone: a row scrolled up under the words is still above (tv9: from Shows after Back, the
            // page-wide search found the typed words nearer than the Movies row out of sight, and Up skipped it).
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && lookupMode == null && keyboard.visibility != View.VISIBLE && input.text.isNotBlank() &&
                focus != null && resultsScroll.hasFocus() && android.view.FocusFinder.getInstance()
                    .findNextFocus(resultsScroll, focus, View.FOCUS_UP) == null) {
                keyboardButton.requestFocus(); return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DEL) { delete(); return true }
            if (event.keyCode == KeyEvent.KEYCODE_SPACE) { append(" "); return true }
            val char = event.unicodeChar.takeIf { it in 32..126 }?.toChar()
            if (char != null && !event.isCtrlPressed && !event.isAltPressed) {
                append(char.toString())
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun removeRecent(query: String, person: Person?, removed: () -> Unit) {
        choose(getString(R.string.search_remove_recent),
            listOf(getString(R.string.search_remove_query, query), getString(R.string.action_cancel)), header = false,
            focus = 1) { picked -> // A-502: Cancel first, so one stray OK removes nothing
            if (picked == 0) {
                if (person != null) forgetPerson(person)
                else getSharedPreferences("search", MODE_PRIVATE).edit()
                    .putString(recentKey(), recent().filterNot { it == query }.joinToString("\n")).apply()
                removed()
            }
        }
    }

    private data class AutoHit(val meta: Meta, val page: Int, val position: Int)

    /** The AI stage covers a retained result list. Search and Ask AI share the remote keyboard and voice service. */
    private inner class AskAi {
        private val screen = this@SearchActivity
        private val stage = FrameLayout(screen).apply { setBackgroundColor(HomeStyle.BLACK); clipChildren = false }
        private val wash = ImageView(screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val back = ImageView(screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private var mode = AiStage.IDLE
        private var motion: ValueAnimator? = null
        private var sections = emptyList<AiSection>()
        private var prompt = ""
        private var draft = ""
        private var returnAction: View? = null
        private lateinit var transcript: TextView
        private lateinit var actions: LinearLayout
        private lateinit var suggestions: LinearLayout
        private var art = aiExamples.first().art
        val listeningStage get() = mode == AiStage.LISTEN
        // Movies · Shows · Auto: Movies on every visit. The words can override it ([kindFor]); the results keep the kind they
        // were asked for ([searched]), which their Show pill names.
        private var kind = AiKind.MOVIES
        private var searched = AiKind.MOVIES
        private var types: Set<String>? = null // the AI catalogs' types once read: a kind without one isn't offered
        private val kindWords by lazy { AiKindWords.of(screen) }
        private var idlePill: Pill? = null // the start page's Show pill
        private lateinit var askAgain: Pill // the results' Ask Again, in Search's Filters slot (Search's Sort is the kind)
        private var holesMotion: ValueAnimator? = null // the one-kind grid's empty posters' pulse, held while hidden
        private var gridMore: (() -> Unit)? = null // the one-kind grid's next batch, when none is being read
        private val autoRows = mutableListOf<AutoRow>()
        private val autoPending = mutableSetOf<AiSection>()
        private var autoPageOrder = 0
        private var autoHeroSeeded = false

        private fun action(label: Int, icon: Int = 0, quiet: Boolean = false, large: Boolean = false, click: () -> Unit) =
            aiText(getString(label), if (large) 12.5f else 11.5f, face = semiBoldFace).apply {
                val pad = dp(if (large) 15 else 13)
                setPadding(pad, 0, pad, 0)
                gravity = Gravity.CENTER
                isFocusable = true
                id = View.generateViewId()
                val image = if (icon == 0) null else getDrawable(icon)?.mutate()?.apply {
                    val size = dp(if (large) 12 else 11)
                    setBounds(0, 0, size, size)
                }
                setCompoundDrawablesRelative(image, null, null, null)
                compoundDrawablePadding = dp(6)
                val rest = if (quiet) outlined(HomeStyle.PLACEHOLDER) else HomeStyle.pill(HomeStyle.OPEN_TAB)
                fun paint(on: Boolean) {
                    background = if (on) HomeStyle.pill(HomeStyle.WHITE) else rest
                    setTextColor(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
                    image?.setTint(currentTextColor)
                }
                paint(false)
                setOnFocusChangeListener { _, on -> paint(on) }
                setOnClickListener { click() }
            }

        private fun row(vararg items: View, gap: Int = 8) = LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL
            items.forEachIndexed { i, item ->
                addView(item, LinearLayout.LayoutParams(-2, -1).apply { if (i > 0) marginStart = dp(gap) })
            }
        }

        private fun place(view: View, x: Int, y: Int, w: Int = -2, h: Int = -2, end: Boolean = false) {
            stage.addView(view, FrameLayout.LayoutParams(if (w < 0) w else dp(w), if (h < 0) h else dp(h),
                if (end) Gravity.END else Gravity.START).apply {
                if (end) marginEnd = dp(x) else marginStart = dp(x)
                topMargin = dp(y)
            })
        }

        private fun searchPage() {
            setResult(RESULT_OK) // the magnifier, not Back: Search again on Voice ([onActivityResult])
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }

        private fun again() = action(R.string.ai_again, R.drawable.ic_mic) { listen() }

        /** Filters' look for Ask Again: OK listens again, Down goes to [below], Up to the top bar; Left and Right stay. */
        private fun askAgainPill(below: () -> View) = actionPill(getString(R.string.ai_again), R.drawable.ic_mic).apply {
            view.setOnClickListener { listen() }
            view.setOnKeyListener { _, code, event ->
                val press = event.action == KeyEvent.ACTION_DOWN
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> { if (press) tabSlot.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (press) below().requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
        }

        private fun offered(k: AiKind) = k.type == null || types?.contains(k.type) != false

        /**
         * Search's Sort pill naming the kind, "Show Movies ⌄": OK opens the kinds' list ([pickKind]), beside it or, on the
         * start page ([below]), under it. Right stays; Left too, but on the start page (back to Keyboard).
         */
        private fun kindPill(below: Boolean) = sortPill(getString(R.string.tab_show)).apply {
            view.gravity = Gravity.CENTER
            view.setOnFocusChangeListener { _, _ -> stylePill(this, chosen = false, edge = false) }
            view.setOnClickListener { pickKind(this, below) }
            view.setOnKeyListener { _, code, _ -> code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_LEFT && !below }
        }

        /** [p] names [k]; with one kind offered (the add-on's AI catalogs), there's nothing to pick and no pill. */
        private fun paint(p: Pill, k: AiKind) {
            fitSort(getString(k.label), p, if (p === idlePill) LIST_BLOCK_W else AI_BLOCK_W)
            p.view.visibility = if (AiKind.values().count(::offered) > 1) View.VISIBLE else View.GONE
        }

        /** The add-on's AI catalogs as last read: a kind it has none of is left out, and left for Auto if it was on. */
        private fun offer(catalogs: List<Addon.Catalog>) {
            types = catalogs.mapTo(HashSet()) { it.type }
            if (!offered(kind)) kind = AiKind.AUTO
            idlePill?.let { paint(it, kind) }
        }

        /**
         * Sort's list for the kinds, headed "Show": the kind [p] names ticked and the remote on it, kinds with no catalog
         * left out. On the start page a pick is kept for the next search; over results or No Matches a different kind asks
         * the same words again at once, and the results land on the pill.
         */
        private fun pickKind(p: Pill, below: Boolean) {
            val kinds = AiKind.values().filter(::offered)
            val now = if (mode == AiStage.IDLE) kind else searched
            chooseSort(kinds.map { getString(it.label) }, kinds.indexOf(now), title = getString(R.string.tab_show), pill = p.view, below = below) {
                val picked = kinds[it]
                kind = picked
                if (picked == now) return@chooseSort
                if (mode == AiStage.IDLE) paint(p, kind) else search(prompt, picked, land = true)
            }
        }

        /** Explicit requests affect only these results. Neutral requests use the manual choice, initially Movies. */
        private fun kindFor(words: String) = when (val said = kindWords.kindOf(words)?.takeIf(::offered)) {
            null -> kind
            AiKind.AUTO -> AiKind.AUTO.also {
                screen.toast(getString(R.string.ai_both, getString(R.string.tab_movies), getString(R.string.tab_shows)))
            }
            else -> said.also {
                if (kind != AiKind.AUTO && kind != it) {
                    screen.toast(getString(R.string.ai_switched, getString(it.label)))
                }
            }
        }

        fun open(root: FrameLayout) {
            wide = true
            // Ask AI keeps no recent searches: drop any saved before, unread.
            getSharedPreferences("search", MODE_PRIVATE).run {
                val old = all.keys.filter { it.startsWith("recentAI:") }
                if (old.isNotEmpty()) edit().apply { old.forEach(::remove) }.apply()
            }
            headerBar = header()
            tabSlot.apply {
                setImageResource(R.drawable.ic_search)
                setPadding(dp(13), dp(7), dp(13), dp(7))
                contentDescription = getString(R.string.nav_search)
                isFocusable = true
                setOnFocusChangeListener { _, on ->
                    background = if (on) HomeStyle.pill(HomeStyle.WHITE) else null
                    setColorFilter(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
                }
                setOnClickListener { searchPage() }
            }
            askAgain = askAgainPill { sortButton.view.takeIf { it.isShown } ?: lastPoster ?: firstPoster ?: results }
            heroButton = askAgain.view
            hero = listHero(root, "", sortUp = heroButton, upper = heroButton) { pickKind(sortButton, below = false) }
            sortButton.key.text = getString(R.string.tab_show)
            listGrid(root)
            resultsScroll.isFocusable = false
            refreshRail = addResultsRail(root, { resultsScroll.translationY.toInt() }) { arrival == arrivalTo && mode == AiStage.RESULTS }
            root.addView(stage)
            root.addView(headerBar, FrameLayout.LayoutParams(-1, dp(76)))
            setContentView(root)
            root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
                if (center?.open == true) return@addOnGlobalFocusChangeListener // as Search's: the page stays put
                listFocusMoved(now)
                if ((mode == AiStage.RESULTS || mode == AiStage.EMPTY) && now != null) {
                    arrive(now)
                    if (results.hasFocus()) followRow()
                }
            }
            results.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (mode == AiStage.RESULTS) followRow() }
            idle()
            // A search's newer read wins over this one.
            background({ Stremio.searchAddons(authKey.orEmpty()).flatMap { it.aiCatalogs() } }) { r ->
                r.getOrNull()?.takeIf { types == null }?.let(::offer)
            }
        }

        private fun backdrop(url: String) {
            art = url
            if (!Settings.wash(screen)) {
                wash.tag = null
                wash.setImageDrawable(null)
                back.setImageDrawable(null)
                return
            }
            if (wash.tag == url) return
            wash.animate().cancel()
            back.setImageDrawable(wash.drawable)
            wash.alpha = 0f
            Images.load(url, wash, HomeStyle.WASH_W, look = HomeStyle.wash) {
                if (back.drawable == null || !animationsOn()) {
                    wash.alpha = 1f
                    back.setImageDrawable(null)
                } else wash.enter(250).alpha(1f).withEndAction { back.setImageDrawable(null) }.start()
            }
        }

        private fun show(next: AiStage) {
            // Keep the Results action across switches between voice and keyboard.
            if (next == AiStage.IDLE || next == AiStage.WAIT || next == AiStage.EMPTY || next == AiStage.ERROR) returnAction = null
            else if (mode == AiStage.RESULTS) returnAction = listOf(heroButton, sortButton.view).firstOrNull { it.isFocused }
            idlePill = null
            cancelVoice()
            motion?.cancel()
            motion = null
            mode = next
            arrivalAnim.cancel()
            val list = mode == AiStage.RESULTS
            // Revealing the hero can focus Ask Again synchronously. Its focus handler must already
            // see the collapsed target, or it starts a slide from the wait page's old position.
            // No Matches starts at the top too, under the top bar only while the remote is in it.
            arrivalTo = if (list || mode == AiStage.EMPTY) 1f else 0f
            stage.removeAllViews()
            if (!list && stage.width == 0) {
                stage.pivotX = 0f
                stage.pivotY = 0f
                stage.scaleX = 1f / grow
                stage.scaleY = 1f / grow
                stage.layoutParams = FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * grow).toInt(),
                    (resources.displayMetrics.heightPixels * grow).toInt())
            }
            stage.visibility = if (list) View.GONE else View.VISIBLE
            // The posters go first: the hero's pills losing the remote mustn't hand it to a poster (the one to come back to).
            resultsScroll.visibility = if (list) View.VISIBLE else View.INVISIBLE
            hero.visibility = resultsScroll.visibility
            // A film given to the hero while it was hidden (the remote kept on a pill) shows now; the trailer waits for a poster.
            if (list) showUnseen()
            if (list) holesMotion?.resume() else holesMotion?.pause()
            setArrival(arrivalTo)
            headerBar.visibility = if (mode == AiStage.WAIT) View.GONE else View.VISIBLE
            if (mode == AiStage.IDLE || listeningStage || mode == AiStage.ERROR) {
                back.imageAlpha = if (mode == AiStage.ERROR) 44 else 79
                wash.imageAlpha = back.imageAlpha
                stage.addView(back, -1, -1)
                stage.addView(wash, -1, -1)
                backdrop(art)
            }
        }

        private fun gallery() {
            val small = mode == AiStage.TYPE
            val fallback = mode == AiStage.EMPTY || mode == AiStage.MIC
            val cols = if (fallback) 4 else 2
            val large = !small && !fallback
            val gap = dp(if (large) 14 else 10)
            val h = dp(if (large) 124 else if (small) 100 else 88)
            val heading = aiText(getString(R.string.ai_examples), if (large) 15f else if (small) 12f else 13f,
                if (large) HomeStyle.WHITE else TEXT_2, heavyFace).apply { letterSpacing = -.01f }
            suggestions = column(Gravity.START).apply {
                if (fallback) addView(divider(), LinearLayout.LayoutParams(-1, 1).apply { bottomMargin = dp(20) })
                addView(heading, LinearLayout.LayoutParams(-1, dp(if (large) 18 else if (small) 15 else 16)).apply {
                    bottomMargin = dp(if (large) 8 else if (small) 7 else 9)
                })
                if (listeningStage) alpha = .32f
            }
            repeat(if (fallback || listeningStage) 1 else 2) { y ->
                val line = LinearLayout(screen).apply { clipChildren = false }
                repeat(cols) { x ->
                    val example = aiExamples[y * cols + x]
                    line.addView(promptCard(example, mode, h, {
                        art = example.art
                        if (mode == AiStage.IDLE) backdrop(art)
                    }) { search(it, example.kind) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (x > 0) marginStart = gap })
                }
                suggestions.addView(line, LinearLayout.LayoutParams(-1, -2).apply { if (y > 0) topMargin = gap })
            }
            val y = when {
                listeningStage -> 226
                small -> 218
                fallback -> 347
                else -> 145
            }
            // No Matches lines up with its words at Search's side.
            val x = if (small) 259 else if (mode == AiStage.EMPTY) SearchLayout.SIDE else PAD
            place(suggestions, x, y, if (small) 653 else 864 + 2 * (PAD - x))
        }

        private fun idle() {
            show(AiStage.IDLE)
            place(aiText(getString(R.string.ask_ai), 27f, face = aiFace).apply { letterSpacing = -.025f }, PAD, 76, 480, 29)
            place(aiText(getString(R.string.ai_hint), 13f, TEXT_2), PAD, 110, 480)
            val kinds = kindPill(below = true).also { idlePill = it; paint(it, kind) }
            actions = row(action(R.string.search_voice, R.drawable.ic_ai_mic, large = true) { listen() },
                action(R.string.ex_keyboard, R.drawable.ic_ai_keyboard, quiet = true, large = true) { type("") }, kinds.view)
            // As tall as Voice and Keyboard, the same gap after them.
            kinds.view.layoutParams.width = dp(LIST_BLOCK_W)
            place(actions, PAD, 92, h = 32, end = true)
            gallery()
            suggestions.requestFocus()
        }

        private fun type(words: String) {
            show(AiStage.TYPE)
            if (!::keyboard.isInitialized) {
                keyboard = column(Gravity.START)
                buildKeyboard()
                input = object : EditText(screen) {
                    // The D-pad stays on the keys, so the platform cursor would otherwise be hidden.
                    private val caret = Paint().apply { color = HomeStyle.WHITE; strokeWidth = dp(1) * 1.5f }
                    override fun onDraw(canvas: android.graphics.Canvas) {
                        super.onDraw(canvas)
                        val lines = layout ?: return
                        val pos = selectionStart.coerceAtLeast(0)
                        val line = lines.getLineForOffset(pos)
                        val x = totalPaddingLeft + lines.getPrimaryHorizontal(pos) + dp(2)
                        val y = totalPaddingTop + (lines.getLineTop(line) + lines.getLineBottom(line)) / 2f
                        canvas.drawLine(x, y - dp(10), x, y + dp(10), caret)
                    }
                }.apply {
                    showSoftInputOnFocus = false
                    isFocusable = false
                    isClickable = false
                    isLongClickable = false
                    background = aiBox(HomeStyle.PLACEHOLDER).apply { setStroke(dp(1), GLASS_EDGE) }
                    setTextColor(HomeStyle.WHITE)
                    typeface = semiBoldFace
                    textSize = 19f
                    maxLines = 2
                    setPadding(dp(17), 0, dp(17), 0)
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }
            }
            setHeader(words)
            place(keyboard, KEYS_X, 79, KEYS_W)
            place(aiText(getString(R.string.ask_ai), 12f, TEXT_2, semiBoldFace), 259, 79)
            place(input, 259, 101, 653, 56)
            actions = row(action(R.string.ask_ai) { ask(input.text.toString()) },
                action(R.string.search_voice, R.drawable.ic_ai_mic, quiet = true) { listen(input.text.toString()) },
                action(R.string.ai_clear, quiet = true) { input.text.clear(); firstKey?.requestFocus() })
            place(actions, 259, 168, h = 28)
            rightEdgeKeys.forEach { it.nextFocusRightId = actions.getChildAt(0).id }
            gallery()
            firstKey?.requestFocus()
        }

        val speechTimeout = Runnable { if (listening) missed(false) }
        fun awaitSpeech(delay: Long = 20_000L) {
            main.removeCallbacks(speechTimeout)
            main.postDelayed(speechTimeout, delay)
        }

        fun partial(words: String) {
            awaitSpeech()
            draft = words
            transcript.text = android.text.SpannableStringBuilder(words).append(" ▏",
                android.text.style.ForegroundColorSpan(HomeStyle.RED), 0)
        }

        private fun listen(initial: String = "") {
            draft = initial
            show(AiStage.LISTEN)
            val beacon = FrameLayout(screen).apply { clipChildren = false }
            val pulse = View(screen).apply { background = HomeStyle.pill(0x29e50914) }
            beacon.addView(pulse, -1, -1)
            beacon.addView(View(screen).apply { background = HomeStyle.pill(0x3de50914) },
                FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))
            beacon.addView(ImageView(screen).apply {
                setImageResource(R.drawable.ic_ai_mic)
                setColorFilter(HomeStyle.RED)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = outlined(HomeStyle.PLACEHOLDER, HomeStyle.RED)
            }, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
            place(beacon, PAD, 92, 76, 76)
            val meter = row(aiText(getString(R.string.search_listening), 12f, TEXT_2, semiBoldFace))
            val bars = intArrayOf(5, 11, 8, 12, 6).mapIndexed { i, h ->
                View(screen).apply {
                    background = HomeStyle.pill(HomeStyle.RED)
                    meter.addView(this, LinearLayout.LayoutParams(dp(2) + 1, dp(h)).apply { marginStart = dp(if (i == 0) 10 else 3) })
                }
            }
            place(meter, 148, 82, h = 15)
            transcript = aiText(getString(R.string.ai_hint), 26f, face = aiFace).apply { letterSpacing = -.022f }
            place(transcript, 148, 104, 764, 30)
            actions = row(action(R.string.ai_stop) { if (listening) stopVoice() else idle() },
                action(R.string.ai_switch, quiet = true) { type(draft) })
            place(actions, 148, 148, h = 28)
            gallery()
            actions.getChildAt(0).requestFocus()
            if (animationsOn()) motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1800
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedFraction
                    pulse.alpha = .9f - .8f * t
                    pulse.scaleX = .88f + .28f * t
                    pulse.scaleY = pulse.scaleX
                    for (i in bars.indices) bars[i].scaleY = .725f - .275f * kotlin.math.cos((t - i / 12f) * 6.283185f)
                }
                start()
            }
            requestVoice()
        }

        fun missed(service: Boolean) = if (service) voiceError(R.string.ai_voice_unavailable, R.string.ai_voice_error)
            else voiceError(R.string.search_voice_missed, R.string.ai_missed)

        fun permissionDenied() = voiceError(R.string.ai_mic_required, R.string.ai_mic_help)

        private fun voiceError(heading: Int, hint: Int) {
            message(AiStage.MIC, getString(heading), getString(hint),
                row(action(R.string.ai_type_instead, R.drawable.ic_ai_keyboard) { type(draft) },
                    action(R.string.action_try_again) { listen(draft) }))
        }

        private fun message(next: AiStage, title: String, body: String, choices: LinearLayout) {
            show(next)
            val copy = column(Gravity.START)
            copy.addView(aiText(title, 26f, face = aiFace).apply { letterSpacing = -.022f; maxLines = 2 },
                LinearLayout.LayoutParams(-1, -2))
            if (next != AiStage.MIC) copy.addView(aiText("“$prompt”", 12.5f, TUNGSTEN, semiBoldFace).marginTop(7))
            copy.addView(aiText(body, 13.5f, TEXT_2).apply {
                maxLines = 4
                maxWidth = dp(410)
                setLineSpacing(dp(3).toFloat(), 1f)
            }.marginTop(8))
            actions = choices
            copy.addView(actions, LinearLayout.LayoutParams(-2, dp(28)).apply { topMargin = dp(17) })
            place(copy, PAD, 84, 800)
            if (next != AiStage.ERROR) gallery()
            actions.getChildAt(0).requestFocus()
        }

        /**
         * No Matches, at Search's places with no film: the question line, the heading where the title goes and the advice
         * under it, then Ask Again over the Show pill, and Try Asking under them as on the start page.
         */
        private fun noMatches() {
            show(AiStage.EMPTY)
            place(aiQuestion(aiPrompt(prompt)), SearchLayout.SIDE, 11, LIST_TEXT_W, 16)
            place(aiText(getString(R.string.ai_empty), HomeStyle.ROW_TITLE, face = heavyFace).apply { textScaleX = BAND_TEXT_SCALE },
                SearchLayout.SIDE, 33, LIST_TEXT_W, LIST_BAND_H)
            place(aiText(getString(R.string.ai_rephrase), HERO_OVERVIEW_SP, TEXT_2).apply { maxLines = 2 }, SearchLayout.SIDE, 66, LIST_TEXT_W)
            val kinds = kindPill(below = false).also { paint(it, searched) }
            actions = column(Gravity.START)
            actions.addView(askAgainPill { kinds.view.takeIf { it.isShown } ?: suggestions }.view, LinearLayout.LayoutParams(dp(AI_BLOCK_W), dp(LIST_BAND_H)))
            actions.addView(kinds.view, LinearLayout.LayoutParams(dp(AI_BLOCK_W), dp(LIST_BAND_H)).apply { topMargin = dp(LIST_BLOCK_GAP) })
            place(actions, 324, 200)
            gallery()
            actions.getChildAt(0).requestFocus()
        }

        private fun failed(error: Failure?) {
            if (error == null) return noMatches()
            message(AiStage.ERROR, getString(R.string.ai_unavailable),
                getString(if (error == Failure.TIMEOUT) R.string.ai_timeout else error.advice),
                row(action(R.string.action_try_again) { search(prompt, searched) }, again(),
                    action(R.string.ai_back_search, quiet = true) { searchPage() }))
        }

        fun cancelRequests() {
            motion?.cancel()
            holesMotion?.cancel()
            holesMotion = null
            holes = null
            gridMore = null
            request++
            sections.forEach { it.cancel() }
            sections = emptyList()
            resultsScroll.translationX = 0f // an Auto search with no rows shifted it too
            autoRows.clear()
            autoPending.clear()
            autoPageOrder = 0
            autoHeroSeeded = false
        }

        private fun cancelWait() {
            cancelRequests()
            idle()
        }

        fun ask(words: String) = search(words, null)

        /** No Matches moves down with the top bar as the results do ([setArrival]); the other pages sit under it. */
        fun arrival(y: Float) { stage.translationY = if (mode == AiStage.EMPTY) y else 0f }

        /**
         * [chosen] comes from a card, a manual pick or a retry. If unavailable, Auto keeps mixed catalogs intact.
         * Typed and spoken prompts use [kindFor] once the catalogs are read.
         * [land]: the results take the remote on the Show pill (a pick there), not the first poster.
         */
        private fun search(words: String, chosen: AiKind?, land: Boolean = false) {
            val query = words.trim()
            if (query.isEmpty()) { firstKey?.requestFocus(); return }
            cancelRequests()
            prompt = query
            show(AiStage.WAIT)
            setListPictureEndMargin(SearchLayout.SIDE)
            results.setPadding(0, 0, 0, dp(32))
            firstPoster = null
            NotifyMe.solved(this@SearchActivity)
            results.removeAllViews()
            clearGrid()
            clearListHero("")
            listName.text = prompt
            resultsScroll.scrollTo(0, 0)
            motion = aiWait(stage, prompt, actionPill(getString(R.string.action_cancel)).view.apply { setOnClickListener { cancelWait() } })
            val token = request
            background({ Stremio.searchAddons(authKey.orEmpty()).flatMap { it.aiCatalogs() } }) { answer ->
                if (request != token || isFinishing) return@background
                val catalogs = answer.getOrNull().orEmpty()
                if (answer.isSuccess) offer(catalogs)
                searched = chosen?.let { if (offered(it)) it else AiKind.AUTO } ?: kindFor(query)
                // Movies or Shows: that type's catalogs, and "all" ones kept to that type.
                val only = searched.type
                sections = catalogs.filter { only == null || it.type == only || it.type == "all" }
                    .map { AiSection(it, only.takeIf { _ -> it.type == "all" }) }
                if (sections.isEmpty()) return@background failed(answer.exceptionOrNull()?.let(::failureOf) ?: Failure.MISSING)
                val firstPages = mutableMapOf<AiSection, List<Meta>>()
                for (section in sections) section.load(main, searchPool, prompt) { first ->
                    firstPages[section] = first
                    if (firstPages.size != sections.size || isFinishing) return@load
                    if (searched == AiKind.AUTO) addAutoRows(firstPages)
                    if (emptyResults()) return@load
                    if (searched != AiKind.AUTO) feed(PosterGrid(), firstPages)
                    showList(sortButton.view.takeIf { land })
                }
            }
        }

        private var firstPoster: View? = null
        // A continuation can finish with no matches while Ask Again is open. Reveal that only on returning.
        private fun emptyResults(): Boolean {
            if (searched == AiKind.AUTO && (autoPending.isNotEmpty() ||
                autoRows.any { it.items.isNotEmpty() || it.sources.any { s -> s.more && s.failure == null } })) return false
            if (searched != AiKind.AUTO && sections.any { it.count > 0 || it.keepsLooking || it.loading }) return false
            failed(sections.firstNotNullOfOrNull { it.failure })
            return true
        }

        private fun showList(target: View? = null) {
            val poster = lastPoster ?: firstPoster ?: autoRows.firstNotNullOfOrNull { it.pageAction() } ?: heroButton
            show(AiStage.RESULTS)
            paint(sortButton, searched)
            (target?.takeIf { it.isShown } ?: poster).requestFocus()
        }

        // Match the hero's unscaled horizontal bounds even when the text scale changes.
        private val autoLeft get() = (dp(SearchLayout.SIDE) / grow + .5f).toInt()
        private val autoInset get() = dp(SearchLayout.SIDE - 2) + dp(2) - autoLeft

        private fun addAutoRows(firstPages: Map<AiSection, List<Meta>>) {
            setListPictureEndMargin(AUTO_RIGHT)
            resultsScroll.translationX = -autoInset.toFloat()
            results.setPadding(0, 0, 0, 0)
            val grid = PosterGrid()
            for (section in sections) {
                val page = firstPages.getValue(section)
                val type = section.catalog.type
                if (type != "all" && (section.more || section.failure != null || page.any { it.type == type })) autoRow(type, grid)
                if (type == "all" && (section.more || section.failure != null)) {
                    autoRow("movie", grid)
                    autoRow("series", grid)
                }
                addAutoPage(grid, section, page, autoPageOrder++)
            }
            paintAutoRows()
        }

        private fun autoRow(type: String, grid: PosterGrid): AutoRow {
            autoRows.firstOrNull { it.type == type }?.let { return it }
            val order = listOf("movie", "series").indexOf(type).takeIf { it >= 0 } ?: 2
            val at = autoRows.indexOfFirst { it.order > order }.takeIf { it >= 0 } ?: autoRows.size
            return AutoRow(type, order, grid).also {
                autoRows.add(at, it)
                results.addView(it.rail.scroller, 2 * at, LinearLayout.LayoutParams(-1, -2).apply { marginEnd = (dp(AUTO_RIGHT) / grow + .5f).toInt() - dp(2) - autoInset })
                results.addView(it.footer, 2 * at + 1, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(2) })
            }
        }

        private fun addAutoPage(grid: PosterGrid, section: AiSection, items: List<Meta>, order: Int) {
            CinemaOnly.note(items)
            for ((position, meta) in items.withIndex()) {
                autoRow(meta.type, grid).add(section, AutoHit(meta, order, position))
            }
        }

        private fun paintAutoRows() {
            autoRows.forEach { it.paint() }
            firstPoster = autoRows.firstNotNullOfOrNull { it.rail.cards.getOrNull(1) }
            if (!autoHeroSeeded) (firstPoster?.tag as? Meta)?.let {
                autoHeroSeeded = true
                showInfo(it)
            }
        }

        /** Each catalog keeps its own offset. A mixed catalog's page is distributed once, by actual media type. */
        private inner class AutoRow(val type: String, val order: Int, private val grid: PosterGrid) {
            val sources = sections.filterTo(linkedSetOf()) { it.catalog.type == type || it.catalog.type == "all" }
            val items = mutableMapOf<String, AutoHit>()
            private var ordered: List<Meta>? = null
            private val filters = AiRowFilters()
            private val label = when (type) {
                "movie" -> getString(R.string.tab_movies)
                "series" -> getString(R.string.tab_shows)
                else -> typeTabName(screen, type)
            }
            private val budget = resources.displayMetrics.widthPixels - autoLeft - (dp(AUTO_RIGHT) / grow + .5f).toInt() - 9 * dp(8)
            private val width = budget / 10
            private val height = (budget * 3 + 10) / 20
            // Spread rounding pixels over nine gaps so the tenth card meets the picture edge.
            val rail = HorizontalCardRail(screen, dp(8), dp(2), dp(4),
                gapAdjustment = { i -> (i * (budget % 10) + 4) / 9 }).apply {
                scroller.tag = this
                scroller.isFocusable = false
            }
            val footer = LinearLayout(screen).apply { gravity = Gravity.CENTER_VERTICAL }
            val tile = MediaCardView(screen, "", null, null, widthPx = width, heightPx = height,
                dimAlpha = 0f, fadeIn = false, home = true)
            private val look = HomeStyle.dressTile(screen, tile, label, "0")
            private val count = (tile.getChildAt(0) as LinearLayout).let { words ->
                // These ten-across tiles are narrower than Home. Keep the count above the filter mark.
                val caption = words.getChildAt(0) as TextView
                val layout = words.layoutParams as FrameLayout.LayoutParams
                if (caption.paint.measureText(caption.text.toString()) > width - layout.leftMargin - layout.rightMargin) {
                    layout.rightMargin = dp(5)
                    caption.letterSpacing = 0f
                    if (caption.paint.measureText(caption.text.toString()) > width - layout.leftMargin - layout.rightMargin) {
                        layout.topMargin = tile.heightPx * 18 / 100
                        caption.maxLines = 2
                        caption.ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                    words.layoutParams = layout
                }
                words.getChildAt(1) as TextView
            }
            private val loadingLabel = text(R.string.ai_more, SMALL, color = HomeStyle.PLOT)
            private val emptyLabel = text(R.string.ai_row_empty, SMALL, color = TEXT_2)
            private val retry = action(R.string.action_try_again) { more(failed = true) }
            private val keepLooking = action(R.string.ai_keep_looking) { more() }
            private var shown = emptyList<Meta>()
            private var loaded = emptyList<MediaCardView>()
            private var paused = false // an eligible page with no new matches leaves the next request to the viewer
            private var repainting = false

            init {
                rail.appendCard(tile)
                tile.setOnFocusChanged { focused ->
                    look(if (focused) 2 else 0)
                    if (focused) {
                        lastPoster = tile
                        rail.scrollToCard(0, snap = true)
                        loadWindow()
                    }
                }
                tile.setOnClickListener {
                    filters.show(screen, providerOrder(), tile) { paintAutoRows() }
                }
                footer.addView(loadingLabel, -2, dp(28))
                footer.addView(emptyLabel, -2, dp(28))
                footer.addView(retry, -2, dp(28))
                footer.addView(keepLooking, -2, dp(28))
            }

            fun pageAction() = listOf(retry, keepLooking).firstOrNull { it.visibility == View.VISIBLE }

            fun add(section: AiSection, hit: AutoHit) {
                sources.add(section)
                val previous = items[hit.meta.id]
                if (previous == null || hit.page < previous.page) {
                    items[hit.meta.id] = hit
                    ordered = null
                }
            }

            private fun providerOrder() = ordered ?: items.values.sortedWith(compareBy(AutoHit::page, AutoHit::position))
                .map { it.meta }.also { ordered = it }

            private fun loadWindow() {
                val start = (minOf(rail.selected, rail.cards.size - 10) - 2).coerceAtLeast(1)
                val end = minOf(rail.cards.size, rail.selected + 12)
                val window = rail.cards.subList(start, end).toList()
                loaded.forEach { if (it !in window) it.unload() }
                window.forEach { if (it !in loaded) it.load() }
                loaded = window
            }

            fun paint() {
                repainting = true
                val next = filters.apply(providerOrder())
                rail.scroller.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
                if (next != shown) {
                    val old = shown.getOrNull(rail.selected - 1)
                    val focused = rail.scroller.hasFocus()
                    val append = next.size >= shown.size && shown.indices.all { shown[it] === next[it] }
                    val start = if (append) shown.size else 0
                    val returnId = if (!append && !focused && rail.cards.any { it === lastPoster }) (lastPoster?.tag as? Meta)?.id else null
                    if (!append) {
                        if (focused) tile.requestFocus()
                        for (i in rail.cards.lastIndex downTo 1) {
                            forgetRailPoster(rail.cards[i])
                            rail.removeCard(i)
                        }
                        loaded = emptyList()
                    }
                    shown = next
                    for (i in start until shown.size) {
                        val meta = shown[i]
                        val card = grid.add(meta, focusIndex = 1, rail = rail, railWidth = width, railHeight = height)
                        card.setOnFocusChanged { focused ->
                            if (!focused) return@setOnFocusChanged
                            showInfo(meta)
                            val index = i + 1
                            rail.scrollToCard(index, pinAt = if (index == 1) 0 else index,
                                snap = repainting || !animationsOn(), remeasure = repainting)
                            loadWindow()
                            if (!repainting) nearEnd()
                        }
                    }
                    if (!append) {
                        val index = shown.indexOfFirst { it.id == old?.id } + 1
                        // Show can retain a return target in this rail even though it does not have focus.
                        if (returnId != null) lastPoster = rail.cards[shown.indexOfFirst { it.id == returnId } + 1]
                        if (focused && index != 0) rail.cards[index].requestFocus()
                        else rail.selectIndex(index)
                    } else if (start == 0 && !focused && rail.cards.size > 1) rail.selectIndex(1)
                    loadWindow()
                }
                val pending = sources.any { it in autoPending }
                val failed = sources.any { it.failure != null }
                val more = sources.any { it.more && it !in autoPending && it.failure == null }
                val value = shown.size.toString() + if (shown.isNotEmpty() && (pending || sources.any { it.more })) "+" else ""
                if (count.text != value) {
                    count.text = value
                    tile.contentDescription = "$label $value"
                }
                val focus = footer.findFocus()
                fun display(view: View, on: Boolean) { view.visibility = if (on) View.VISIBLE else View.GONE }
                display(loadingLabel, pending)
                display(retry, failed)
                display(keepLooking, more && (shown.isEmpty() || paused || filters.active))
                display(emptyLabel, items.isNotEmpty() && shown.isEmpty() && !pending && !failed && !more)
                if (focus != null && focus.visibility == View.GONE && (!rail.scroller.isShown || !rail.focusSelected())) {
                    (pageAction() ?: firstPoster?.takeIf { it.isShown } ?: heroButton).requestFocus()
                }
                repainting = false
            }

            private fun nearEnd() {
                if (mode == AiStage.RESULTS && rail.scroller.hasFocus() && rail.selected > 0 &&
                    rail.selected + 10 >= rail.cards.size && !paused && !filters.active) more()
            }

            private fun more(failed: Boolean = false) {
                val next = sources.filter { it.more && it !in autoPending && (it.failure != null) == failed }
                if (next.isEmpty()) return
                paused = false
                autoPending += next
                val pages = mutableMapOf<AiSection, List<Meta>>()
                // Reserve page order before requests answer, including across independent batches feeding the same rail.
                val order = next.associateWith { autoPageOrder++ }
                for (s in next) s.load(main, searchPool, prompt) { page ->
                    pages[s] = page
                    if (pages.size != next.size) return@load
                    autoPending.removeAll(next)
                    val sizes = autoRows.associateWith { it.items.size }
                    for (source in next) addAutoPage(grid, source, pages.getValue(source), order.getValue(source))
                    for (row in autoRows) {
                        if (row.sources.none { it in pages }) continue
                        if (row.items.size != sizes[row]) row.paused = false
                        else if (row === this || row.rail.scroller.hasFocus()) row.paused = true
                    }
                    paintAutoRows()
                    if (mode == AiStage.RESULTS && emptyResults()) return@load
                    autoRows.firstOrNull { it.rail.scroller.hasFocus() }?.nearEnd()
                }
                paintAutoRows()
            }
        }

        private var holes: List<View>? = null // the one-kind grid's empty posters while its next pages are read

        /**
         * Movies or Shows alone: Search's catalogue grid, nine across, scrolling under the top section, with every row's
         * titles in it, each once. Nearing the last loaded line, or Down past it, reads each row's next page; they go in
         * together, in the rows' order, where empty posters kept their place. A row kept to one type that read on without
         * finding any waits for Keep Looking, offered once no other row reads on by itself; a row that failed offers Try
         * Again, beside it if both apply. Nothing in the grid and nothing more to ask for ends at No Matches, as at first.
         */
        private fun feed(grid: PosterGrid, firstPages: Map<AiSection, List<Meta>>) {
            val seen = HashSet<Pair<String, String>>()
            val footer = LinearLayout(screen).apply { gravity = Gravity.CENTER_VERTICAL }
            results.addView(footer, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(2) })
            val waiting = sections.filterTo(HashSet()) { firstPages.getValue(it).isEmpty() && it.keepsLooking }
            var shownLine = -1 // the remote's line: posters load two lines either side of it, as on Search
            fun lines() = results.childCount - 1 // the footer stays last
            fun window(at: Int) {
                grid.loadWindow(shownLine, at)
                shownLine = at
            }
            var more: (Collection<AiSection>) -> Unit = {}
            fun add(items: List<Meta>) {
                CinemaOnly.note(items)
                for (meta in items) {
                    if (!seen.add(meta.type to meta.id)) continue
                    val card = grid.add(meta, at = lines())
                    if (firstPoster == null) {
                        firstPoster = card
                        // Room for the last line to come to the grid's top.
                        results.setPadding(0, 0, 0, maxOf(dp(32), resultsScroll.height - card.heightPx - grid.rowGap))
                    }
                    card.setOnFocusChanged { focused ->
                        if (!focused) return@setOnFocusChanged
                        showInfo(meta)
                        val at = results.indexOfChild(card.parent as View)
                        if (at != shownLine) window(at)
                        if (at >= lines() - 2) more(emptyList())
                    }
                }
            }
            fun ends() {
                footer.removeAllViews()
                val failed = sections.filter { it.failure != null }
                if (failed.isNotEmpty()) footer.addView(action(R.string.action_try_again) { more(failed) }, -2, dp(28))
                // A row kept to one type stopped reading on by itself: on again only when asked, once no row that can
                // read on by itself (not failed, not waiting) is left.
                if (waiting.isNotEmpty() && sections.none { it.more && it.failure == null && it !in waiting })
                    footer.addView(action(R.string.ai_keep_looking) { waiting.clear(); more(emptyList()) },
                        LinearLayout.LayoutParams(-2, dp(28)).apply { if (failed.isNotEmpty()) marginStart = dp(8) })
            }
            // The last line's empty places, or a whole line of them, pulsing until the pages are in.
            fun gap() {
                var l = results.getChildAt(lines() - 1) as? LinearLayout
                if (l == null || l.childCount >= grid.cols) l = LinearLayout(screen).also {
                    results.addView(it, lines(), LinearLayout.LayoutParams(-2, -2).apply {
                        if (lines() == 0) topMargin = dp(RING_ROOM)
                        bottomMargin = grid.rowGap
                    })
                }
                val cells = (l.childCount until grid.cols).map { i ->
                    aiSkeleton(i).also { l.addView(it, LinearLayout.LayoutParams(grid.width, grid.width * 3 / 2).apply {
                        marginStart = if (i > 0) grid.gap else dp(RING_ROOM / 2)
                    }) }
                }
                holes = cells
                if (animationsOn()) holesMotion = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 2200
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    addUpdateListener { pulse(cells, it.animatedFraction) }
                    start()
                    if (mode != AiStage.RESULTS) pause()
                }
            }
            fun fill() {
                holesMotion?.cancel()
                holesMotion = null
                holes?.forEach { hole ->
                    val l = hole.parent as LinearLayout
                    l.removeView(hole)
                    if (l.childCount == 0) results.removeView(l)
                }
                holes = null
            }
            more = more@{ failed ->
                if (holes != null) return@more
                val next = sections.filter { it.more && !it.loading && it !in waiting && (it.failure == null || it in failed) }
                if (next.isEmpty()) return@more
                // Reserve the batch before returning focus. The poster can synchronously ask for more.
                gap()
                if (footer.hasFocus()) (lastPoster ?: heroButton).requestFocus()
                footer.removeAllViews()
                val pages = HashMap<AiSection, List<Meta>>()
                for (s in next) s.load(main, searchPool, prompt) { page ->
                    pages[s] = page
                    if (page.isEmpty() && s.keepsLooking) waiting += s
                    if (pages.size < next.size) return@load
                    fill()
                    val before = seen.size
                    for (t in next) add(pages.getValue(t))
                    if (firstPoster == null && mode == AiStage.RESULTS && emptyResults()) return@load
                    window(shownLine)
                    ends()
                    // Only repeats came: nothing new to move to, so read on while the remote is near the end.
                    if (seen.size == before && results.hasFocus() && shownLine >= lines() - 2) more(emptyList())
                }
            }
            gridMore = { if (!footer.hasFocus()) more(emptyList()) }
            for (s in sections) add(firstPages.getValue(s))
            window(0)
            ends()
        }

        private fun followRow() {
            val row = results.focusedChild ?: return
            if (autoRows.isNotEmpty()) {
                val y = resultsScroll.scrollY
                val bottom = row.bottom - resultsScroll.height
                resultsScroll.scrollTo(0, y.coerceIn(bottom.coerceAtMost(row.top), row.top).coerceAtLeast(0))
                return
            }
            val top = row.top - dp(RING_ROOM)
            resultsScroll.scrollTo(0, top.coerceAtLeast(0))
        }

        fun key(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return false
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.repeatCount == 0) when (mode) {
                    AiStage.IDLE -> { cancelRequests(); finish() }
                    AiStage.TYPE, AiStage.LISTEN, AiStage.MIC -> if (returnAction == null) idle() else if (!emptyResults()) showList(returnAction)
                    AiStage.RESULTS -> {
                        val row = autoRows.firstOrNull { it.rail.scroller.hasFocus() || it.footer.hasFocus() }
                        if (row != null && row.tile.isShown && !row.tile.isFocused) row.tile.requestFocus() else cancelWait()
                    }
                    else -> cancelWait() // the wait, or results that can't come back: their reads stop
                }
                return true
            }
            val down = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            val up = event.keyCode == KeyEvent.KEYCODE_DPAD_UP
            if (mode == AiStage.TYPE && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && keyboard.findFocus() in rightEdgeKeys)
                return actions.getChildAt(0).requestFocus()
            if (!down && !up) return false
            if (mode == AiStage.LISTEN) {
                if (down) idle()
                return true
            }
            if (mode == AiStage.WAIT) return true
            if (mode != AiStage.RESULTS) {
                if (headerBar.hasFocus() && down) return if (mode == AiStage.TYPE) firstKey!!.requestFocus() else actions.getChildAt(0).requestFocus()
                if (mode == AiStage.EMPTY && actions.hasFocus()) {
                    // Ask Again over the Show pill: Ask Again's own keys ([askAgainPill]); the pill's Up and Down here.
                    if (!actions.getChildAt(1).isFocused) return false
                    if (up) actions.getChildAt(0).requestFocus() else suggestions.requestFocus()
                    return true
                }
                if (actions.hasFocus()) {
                    if (up) tabSlot.requestFocus() else if (mode != AiStage.ERROR) suggestions.requestFocus()
                    return true
                }
                if (mode == AiStage.TYPE && keyboard.hasFocus() && keyboard.focusedChild === keyboard.getChildAt(6) && down) return true
                if (mode != AiStage.ERROR && suggestions.hasFocus()) {
                    val row = suggestions.indexOfChild(suggestions.focusedChild)
                    val last = actions.getChildAt(actions.childCount - 1).takeIf { mode == AiStage.EMPTY && it.isShown } ?: actions.getChildAt(0)
                    if (up && (row == 1 || mode == AiStage.EMPTY || mode == AiStage.MIC)) return last.requestFocus()
                    if (down && row == suggestions.childCount - 1) return true
                }
                return false
            }
            if (headerBar.hasFocus() && down) return heroButton.requestFocus()
            if (heroButton.isFocused || sortButton.view.isFocused) return false // their own keys ([askAgainPill], listHero)
            val row = results.focusedChild ?: return false
            val step = if (down) 1 else -1
            // A line of the one-kind grid: Up and Down keep the column, or the line's last poster (its empty ones end it).
            fun card(line: View, column: Int): View? {
                if (line !is LinearLayout || line.tag is HorizontalCardRail) return null
                for (j in minOf(column, line.childCount - 1) downTo 0) line.getChildAt(j).let { if (it is MediaCardView) return it }
                return null
            }
            val column = if (row is LinearLayout && row.tag !is HorizontalCardRail) row.indexOfChild(row.focusedChild).coerceAtLeast(0) else 0
            var i = results.indexOfChild(row) + step
            while (i in 0 until results.childCount) {
                val next = results.getChildAt(i)
                val rail = next.tag as? HorizontalCardRail
                if (rail != null) {
                    if (next.isShown && rail.focusSelected()) return true
                } else card(next, column)?.let { return it.requestFocus() }
                if (rail == null && next.hasFocusable()) return next.requestFocus()
                i += step
            }
            // Past the grid's end: its next pages, unless they're being read or wait for Keep Looking.
            if (up) (sortButton.view.takeIf { it.isShown } ?: heroButton).requestFocus() else gridMore?.invoke()
            return true
        }
    }

    private fun recentKey() = "recent:" + Profiles.active(this)?.id.orEmpty()

    private fun recent() = getSharedPreferences("search", MODE_PRIVATE).getString(recentKey(), "").orEmpty()
        .split("\n").filter { it.isNotBlank() }

    private fun remember(query: String) {
        val values = (listOf(query) + recent().filterNot { it.equals(query, ignoreCase = true) }).take(RECENT)
        getSharedPreferences("search", MODE_PRIVATE).edit().putString(recentKey(), values.joinToString("\n")).apply()
        showRecent()
    }

    private fun showRecent(restoreFocus: Boolean = false) {
        recentBox.removeAllViews()
        // In the Directors & Cast pop-up: the people picked lately, a chip picking one again.
        val people = if (lookupMode != null) recentPeople().take(RECENT) else null
        val values = people?.map { it.name } ?: recent().take(RECENT)
        if (values.isEmpty()) {
            if (restoreFocus) (lastKeyboardFocus ?: firstKey)?.requestFocus()
            return
        }
        recentBox.addView(caps(R.string.search_recent, TEXT_3), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        var firstChip: View? = null
        // Each chip as wide as its words, as many to a line as fit the keyboard's width, at most two lines; only a chip
        // wider than the whole column is cut short.
        val columnW = dp(KEYS_W)
        val gap = dp(5)
        var line: LinearLayout? = null
        var used = 0
        var lines = 0
        values.forEachIndexed { i, query ->
                val chipView = chip(query).apply {
                    textSize = SMALL
                    maxWidth = columnW
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    contentDescription = if (people != null) query else getString(R.string.search_recent_hint, query)
                    val rest = background
                    val ink = textColors
                    setOnFocusChangeListener { v, has ->
                        updateKeyStyle(v, has) // the keys' white pill (A-501)
                        if (!has) { v.background = rest; setTextColor(ink) }
                    }
                    setOnClickListener {
                        if (people != null) return@setOnClickListener selectPerson(people[i])
                        input.setText(query)
                        input.setSelection(query.length)
                        main.removeCallbacks(typed)
                        search(true)
                    }
                    setOnLongClickListener { // A-909: a recent person's chip too, with the same question
                        removeRecent(query, people?.get(i)) { showRecent(restoreFocus = true) }
                        true
                    }
                }
                val w = minOf(columnW, chipView.paint.measureText(query).toInt() + chipView.paddingLeft + chipView.paddingRight + 1)
                val row = line?.takeIf { used + gap + w <= columnW } ?: run {
                    if (lines == 2) return@forEachIndexed
                    lines++
                    used = -gap
                    LinearLayout(this).apply { clipChildren = false; clipToPadding = false }
                        .also { line = it; recentBox.addView(it, LinearLayout.LayoutParams(-1, dp(27))) }
                }
                if (firstChip == null) firstChip = chipView
                row.addView(chipView, LinearLayout.LayoutParams(-2, dp(24)).apply { if (row.childCount > 0) marginStart = gap })
                used += gap + w
        }

        // In the Directors & Cast pop-up, Down from the last line of chips stays there, not a jump into the faces (tv-new).
        if (people != null) line?.let { last -> (0 until last.childCount).map(last::getChildAt).forEach { chip ->
            if (chip.id == View.NO_ID) chip.id = View.generateViewId()
            chip.nextFocusDownId = chip.id
        } }
        if (restoreFocus) (firstChip ?: lastKeyboardFocus ?: firstKey)?.requestFocus()
    }

    /** Left from the results' start: the keys beside them; with the keys closed nothing is to the left, so it stays put (owner, rc5). */
    private fun leftToKeys() = keyboard.visibility != View.VISIBLE || (lastKeyboardFocus ?: firstKey)?.requestFocus() == true

    private fun showLoading() {
        resultsAction = null
        results.removeAllViews()
        results.addView(ring(), LinearLayout.LayoutParams(dp(40), dp(40)).apply {
            topMargin = dp(24)
            marginStart = dp(16)
        })
    }

    private fun showEmpty() {
        NotifyMe.solved(this)
        results.removeAllViews()
        val clearBtn = pill(R.string.search_clear).quietPill().apply { // A-905: never a second lit thing beside a key
            setOnClickListener {
                // Focus first, onto something showing: after a voice search the keys are hidden.
                (firstKey?.takeIf { keyboard.visibility == View.VISIBLE } ?: keyboardButton).requestFocus() // A-027
                clearQuery()
            }
            setOnKeyListener { _, code, event ->
                if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_LEFT)
                    leftToKeys()
                else false
            }
        }
        resultsAction = clearBtn
        results.addView(column(Gravity.START,
            emptyState(R.string.search_no_matches),
            clearBtn.marginTop(14),
        ).apply { setPadding(dp(2), dp(16), dp(18), dp(16)) })
    }

    private fun showFailed(message: String, retry: () -> Unit): View {
        if (cards.isNotEmpty()) return View(this).also { NotifyMe.problem(this, message, retry = retry) }
        val card = problemAlone(message, retry)
        val btn = card.getChildAt(1)?.apply {
            setOnKeyListener { _, code, event ->
                if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_LEFT)
                    leftToKeys()
                else false
            }
        }
        resultsAction = btn
        results.addView(card, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(48) })
        return card
    }

    private fun search(moveFocus: Boolean, previous: Failure? = null) {
        NotifyMe.solved(this)
        val query = input.text.toString().trim()
        searched = query
        val token = ++request
        val startedAt = android.os.SystemClock.uptimeMillis() // the rows wait for posters until SwapHold.LIMIT_MS from here
        userMovedFocus = false
        searchTasks.forEach { it.cancel(true) }
        searchTasks.clear()
        searchSettled = false
        main.removeCallbacks(answerLimit)
        shownGroups.clear()
        shownQuery = null
        // New words for results already on screen: those stay until the new ones are in; anything else clears at once.
        val keep = lookupMode == null && query.isNotEmpty() && (resultsHold.holding || cards.isNotEmpty())
        val kept = if (keep) resultsHold.hold() else { resultsHold.swap(null); null }
        if (!kept.isNullOrEmpty()) heldCards = cards.toList() // held: unloaded at the swap
        else cards.forEach { it.unload() }
        firstResult = null
        resultsAction = null
        cards.clear()
        rendered = null
        if (results.paddingBottom != dp(32)) results.setPadding(0, 0, 0, dp(32)) // the last search's room below its rows goes
        resultsScroll.scrollTo(0, 0)
        clearGrid()
        val mode = lookupMode
        input.hint = if (mode != null) getString(R.string.ex_people) else heading
        if (mode != null) {
            findPeople(query, moveFocus)
            return
        }
        showLoading()
        if (query.isEmpty()) {
            clearListHero(heading) // loading, failed or empty: the catalogue's name in the band
            catalogueVotes = Settings.foreignVotes(this)
            catalogue()
            return
        }
        background({ Stremio.searchAddons(authKey.orEmpty()) }) { loaded ->
            if (token != request) return@background
            val addons = loaded.getOrElse {
                val failure = failureOf(it)
                FailureLog.record(FailureLog.Operation.SEARCH, failure)
                results.removeAllViews()
                showFailed(failureMessage(R.string.search_unavailable, failure)) { search(true, failure) }
                searchSettled = true
                resultsHold.poke()
                return@background
            }
            val answers = arrayOfNulls<List<Meta>>(addons.size)
            var completed = 0
            val failures = arrayOfNulls<Failure>(addons.size)
            var finished = false // no more answers are taken
            var drawn = false // this search's last drawing is up
            val asked = HashSet<String>() // posters being fetched, then the ones fetched or no longer waited for
            val answered = HashSet<String>()
            var titlesFound = false // an add-on found titles: what Search holds goes ANSWER_WAIT later at most
            fun update() {
                if (isDestroyed || token != request || drawn) return
                val ranked = TitleSearch.ranked(answers, query)
                val movies = getString(R.string.tab_movies)
                val sections = linkedMapOf(
                    movies to searchMovies(ranked, PER_TYPE),
                    getString(R.string.tab_shows) to ranked.filter { it.type == "series" }.take(PER_TYPE))
                    .filterValues { it.isNotEmpty() }
                // The posters come first, so a card never shows and then goes: the rows wait for them, though never past the
                // hold's limit from the search's start (SwapHold.LIMIT_MS, as Home's pages). A longer wait kept the loading
                // ring up to 1.9 s after the last key (Shield, rc4); later rows go in without waiting, their posters following.
                val width = posterH * 2 / 3
                val unseen = sections.values.flatten().mapNotNull { Images.shownPoster(it.id, it.poster) }.filterNot { it in answered || Images.cached(it, width) }
                val left = startedAt + SwapHold.LIMIT_MS - android.os.SystemClock.uptimeMillis()
                if (unseen.isNotEmpty() && left > 0) {
                    val fresh = unseen.filter(asked::add)
                    fresh.forEach { url -> Images.fetch(url, width) { answered.add(url); update() } }
                    if (fresh.isNotEmpty()) main.postDelayed({ answered.addAll(fresh); update() }, left)
                    return
                }
                if (!titlesFound && sections.isNotEmpty()) { // the first titles with their posters: what's held goes soon
                    titlesFound = true
                    if (resultsHold.holding) main.postDelayed(answerLimit, ANSWER_WAIT)
                }
                val settled = finished || completed == addons.size
                if (sections.isNotEmpty()) render(sections, query, moveFocus && settled && !userMovedFocus)
                if (!settled) return
                drawn = true
                searchSettled = true
                resultsHold.poke() // an empty or failed answer has no posters to wait for: it shows at once
                val failure = searchFailure(failures.filterNotNull(), completed, addons.size)
                if (sections.isEmpty()) results.removeAllViews()
                if (failure != null) {
                    FailureLog.record(FailureLog.Operation.SEARCH, failure)
                    val message = if (sections.isEmpty() && answers.all { it == null }) R.string.search_unavailable else R.string.search_incomplete
                    showFailed(failureMessage(message, failure)) { search(true, failure) }
                    if (moveFocus && !userMovedFocus && sections.isEmpty()) resultsAction?.requestFocus()
                } else {
                    previous?.let { FailureLog.record(FailureLog.Operation.SEARCH, it, recovered = true) }
                    if (sections.isEmpty()) showEmpty()
                }
            }
            if (addons.isEmpty()) { update(); return@background }
            main.postDelayed({ finished = true; update() }, SEARCH_WAIT)
            addons.forEachIndexed { index, addon ->
                searchTasks += searchPool.submit {
                    val answer = runCatching { addon.searchCatalogs(query) }
                    main.post {
                        if (isDestroyed || token != request || finished) return@post
                        completed++
                        answer.fold({ (titles, error) ->
                            answers[index] = titles
                            failures[index] = error?.let(::failureOf)
                        }, { failures[index] = failureOf(it) })
                        update()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (::topPill.isInitialized) topPill.stop() // nothing animates on after the page has gone
        arrivalAnim.cancel()
        resultsSlide.cancel()
        ai?.cancelRequests()
        if (::input.isInitialized) resultsHold.swap(null) // Search can close before its page is built
        clearGrid()
        main.removeCallbacks(typed)
        main.removeCallbacks(restoreHeader)
        runCatching { recognizer?.destroy() }
        recognizer = null
        searchTasks.forEach { it.cancel(true) }
        cards.forEach { it.unload() }
        super.onDestroy()
    }

    private fun render(sections: Map<String, List<Meta>>, query: String, moveFocus: Boolean) {
        val selected = (currentFocus?.tag as? String)?.takeIf { resultsScroll.hasFocus() }
        // Each add-on's answer calls this. Rebuilding cards that didn't change cleared their posters (blank tiles while
        // they loaded again) and could move the remote; the same rows stay as they are.
        val key = searchRenderKey(sections.mapValues { (_, list) -> list.map { "${it.type}:${it.id}:${it.poster}:${it.background}:${it.name}" } }, query)
        if (key == rendered) {
            if (selected == null && moveFocus) firstResult?.requestFocus()
            return
        }
        rendered = key
        val posters = mutableListOf<() -> Unit>()
        // ChadFlix (A-902): results showing for these words never move: a later add-on's titles join the rows' ends
        // (to PER_TYPE) and a new Shows row goes below. Movies is always the top row: arriving late, it goes in above Shows
        // (owner 2026-12-08). Hidden under a hold, the set is still built afresh, in rank order.
        val appendOnly = !resultsHold.holding && shownQuery == query && shownGroups.isNotEmpty()
        if (!appendOnly) {
            cards.forEach { it.unload() }
            cards.clear()
            firstResult = null
            resultsAction = null
            results.removeAllViews()
            shownGroups.clear()
            shownQuery = query
        }
        val movies = getString(R.string.tab_movies)
        var movedDown = false // a late Movies row went in above the rows shown
        sections.forEach { (label, list) ->
            val shown = shownGroups.getOrPut(label) {
                val top = shownGroups.isNotEmpty() && label == movies // Movies, late: above Shows
                if (top) { firstResult = null; movedDown = true } // Right from the keys lands on the top row's first title
                resultGroup(label, top)
            }
            CinemaOnly.note(list) // queue new films without waiting; a verdict marks its card as it arrives ([CinemaOnly.remark])
            list.forEach { meta ->
                val rail = shown.rail
                if (rail.cards.size < PER_TYPE && shown.ids.add("${meta.type}:${meta.id}"))
                    rail.appendCard(card(meta, shown.caption, rail, rail.cards.size, rail.cards.isEmpty(), posters))
            }
        }
        // The first [Images.THREADS] requests start at once on idle threads; the rest wait in a newest-first queue. So the
        // first cards (the ones on screen) go first, then the rest last card first, which puts the next on-screen card
        // at the front of the queue.
        (posters.take(Images.THREADS) + posters.drop(Images.THREADS).asReversed()).forEach { it() }
        val target = if (selected != null) cards.firstOrNull { it.tag == selected } ?: firstResult else if (moveFocus) firstResult else null
        target?.post { target.requestFocus() }
        // The remote on a show when Movies went in above: its row scrolls to the top in that same frame, as a press onto
        // it would, so the show stays whole with its name line and Movies is one Up away.
        if (movedDown && selected != null) shownGroups.values.firstOrNull { g -> g.rail.cards.any { it.tag == selected } }
            ?.let { g -> g.rail.scroller.parent as? View }?.let { row ->
                results.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        results.viewTreeObserver.removeOnPreDrawListener(this)
                        resultsScroll.scrollTo(0, row.top)
                        return true
                    }
                })
            }
    }

    /** A results row in the making: its rail, its caption and the titles in it. */
    private class ResultGroup(val rail: HorizontalCardRail, val caption: TextView, val ids: MutableSet<String> = mutableSetOf())
    private val shownGroups = linkedMapOf<String, ResultGroup>()
    private var shownQuery: String? = null // the words [shownGroups] are for

    /** A new row for [label], added under the others, or above them when [top]. */
    private fun resultGroup(label: String, top: Boolean): ResultGroup {
        val group = column(Gravity.START)
        group.addView(text(HomeStyle.titleCase(label), HomeStyle.ROW_TITLE, bold = true, color = HomeStyle.WHITE),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
        val caption = text("", HomeStyle.INFO, bold = true, color = HomeStyle.WHITE).apply {
            visibility = View.INVISIBLE
            maxWidth = dp(280)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        val rail = HorizontalCardRail(
            screen = this,
            cardGapPx = dp(CARD_GAP_RAIL),
            paddingStartPx = dp(2), // room for the first card's focus border, which sits outside the card
            paddingTopPx = dp(2),
            paddingEndPx = dp(PAD),
            paddingBottomPx = dp(8),
            rightFadePx = dp(30),
            stopAtStart = false,
            cullLeft = true,
        ).apply {
            onScroll = {
                cards.getOrNull(this.selected)?.takeIf { it.hasFocus() }?.let { card ->
                    caption.translationX = (card.left - scroller.scrollX).toFloat()
                        .coerceIn(0f, (scroller.width - dp(PAD) - caption.width).coerceAtLeast(0).toFloat())
                }
            }
        }
        group.addView(rail.scroller, LinearLayout.LayoutParams(-1, posterH + dp(10)))
        group.addView(caption, LinearLayout.LayoutParams(-2, -2))
        results.addView(group, if (top) 0 else -1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ROW_GAP) })
        return ResultGroup(rail, caption)
    }

    private fun card(meta: Meta, caption: TextView, rail: HorizontalCardRail, index: Int, firstInRow: Boolean, posters: MutableList<() -> Unit>): MediaCardView {
        // Home's poster card: its size and small radius, a white border while focused, no growth and no dimming.
        val card = MediaCardView(this, meta.name, Images.shownPoster(meta.id, meta.poster), meta.background, widthPx = posterH * 2 / 3, heightPx = posterH,
            dimAlpha = 0f, fadeIn = false, retryOnFailure = true, home = true, nameYear = meta.year?.take(4)).apply {
            tag = "${meta.type}:${meta.id}"
            setOnFocusChanged { has ->
                if (has) {
                    (rail.scroller.parent as? View)?.let { group ->
                        // A row the page can't scroll all the way up (the last at Large) gets room below it, so it still
                        // reaches the top: never stopped halfway, the row above cut flat under the words (tv5-second).
                        // Rows that all fit (Normal) stay put, as before. The room only grows while these results show
                        // (back to 32 dp with new ones), so Up from the last rows glides instead of snapping as it shrinks.
                        val content = results.height - results.paddingBottom
                        val room = if (content + dp(32) <= resultsScroll.height) results.paddingBottom
                            else maxOf(results.paddingBottom, group.top + resultsScroll.height - content)
                        if (room != results.paddingBottom) {
                            results.setPadding(0, 0, 0, room)
                            results.post { resultsScroll.smoothScrollTo(0, group.top) }
                        } else resultsScroll.smoothScrollTo(0, group.top)
                    }
                    caption.text = factsLine(meta.name, meta.year?.take(4)) // the facts line's big dot (batch-19 rule)
                    caption.visibility = View.VISIBLE
                    rail.scrollToCard(index)
                    caption.post { rail.onScroll?.invoke() }
                } else caption.visibility = View.INVISIBLE
            }
            setOnClickListener {
                leftAt = rail to rail.scroller.scrollX // A-505: the row comes back as it was left
                val query = input.text.toString().trim()
                if (query.isNotEmpty()) remember(query)
                startActivity(Intent(this@SearchActivity, DetailsActivity::class.java)
                    .putExtra("type", meta.type).putExtra("id", meta.id).putExtra("name", meta.name)
                    .putExtra("poster", meta.poster).putExtra("background", Tmdb.savedBackdrop(meta.id) ?: meta.background)) // the kept title-free one, no swap (review-rc6b)
            }
            if (meta.type == "movie" || meta.type == "series") setOnLongClickListener {
                holdMenu(WatchTitle(meta.id, meta.type, meta.name, meta.poster, meta.background).withMeta(meta))
                true
            }
            if (firstInRow) setOnKeyListener { _, code, event ->
                if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_LEFT)
                    leftToKeys()
                else false
            }
        }
        CinemaOnly.mark(card, meta.type, meta.id)
        cards += card
        if (firstResult == null) firstResult = card
        posters += { card.load() }
        return card
    }

    /**
     * ChadFlix: search's posters (2:3, home's corners and border), as tall as lets Movies' title, row and caption, then
     * Shows' title and its whole row fit under the search line; never taller than Home's.
     */
    private val posterH by lazy {
        val title = HomeStyle.height(text("", HomeStyle.ROW_TITLE, bold = true)) + dp(2)
        val caption = HomeStyle.height(text("", HomeStyle.INFO, bold = true)) + dp(2)
        // Sized with the earlier, looser gaps (104 dp top, 16 dp between rows) and kept so: the owner liked this size,
        // and the tighter gaps now leave the TV's safe area under the Shows row.
        val room = (resources.displayMetrics.heightPixels - dp(104)) - 2 * title - 2 * dp(10) - caption - dp(16)
        (room / 2).coerceIn(dp(100), dp(HomeStyle.CARD_H))
    }

    private var pendingTab: Runnable? = null // ChadFlix: the page whose name the remote rests on in the top bar

    private companion object {
        const val RECENT = 4
        // dp at 1080p, while typing: the keys 198 wide at 33 from the left edge, the heading and results right of them.
        const val RESULTS_X = 259 // the heading and the rows start here, right of the keys
        const val QUERY_H = 28 // the heading line
        const val ROW_GAP = 12 // dp: a row's caption to the next row's title (was 16)
        const val KEYS_X = 33
        // The Directors & Cast pop-up (option A, 1920x1080 mockup px / 2): a panel 24 dp in from the screen's edges, the
        // name, Voice and the keys in its left column, a line, then the faces.
        const val PANEL_INSET = 24
        const val PANEL_TOP = 48 // the name's box, and the faces' column
        const val PANEL_LEFT = 48
        const val PANEL_KEYS_TOP = 124
        const val PANEL_DIVIDER_X = 262
        const val PANEL_RESULTS_X = 286
        const val PANEL_RESULTS_W = 634
        const val ACTION_H = 28 // Voice Search's pill in the Directors & Cast pop-up
        private const val PICK_PROFILE = 391
        private const val ASK_AI = 392
        const val ARRIVAL_DROP = 40 // dp the page sits lower while the remote is in the top bar
        private const val AUTO_RIGHT = 24 // right edge shared by the Auto rails and the hero picture
        const val ARRIVE_MS = 200L
        const val ACTION_PAD = 12 // Voice's and Keyboard's sides inside their focus pill
        const val CAPSULE_H = 30 // the top bar's Keyboard | Voice capsule, as tall as a page's name focused
        const val KEY_W = 33
        const val KEY_H = 32
        const val KEYS_W = KEY_W * 6
        const val TYPING_PAUSE = 500L
        const val ANSWER_WAIT = 300L // ms at most held results stay after the first add-on that finds titles ([resultsHold])
        const val MIC_REQUEST = 102
        const val MISSED_SHOWN = 2000L
        const val VOICE_TAG = "ChadFlixVoice"
        const val ARRIVAL_GRACE = 500L // ms after the page first has the remote in which OK is ignored
        val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        const val KATNISS = "com.google.android.katniss"
        // Insufficient permissions, server, client, server disconnected (API 31): the binding itself failed.
        val RETRY_ERRORS = setOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_CLIENT, 11)
    }
}
