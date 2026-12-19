package dev.alder

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The lobby, host's and guest's: the title, how many are Ready, the buttons that fit who you are, and the six places. A guest
 * still finding the room's file sees where that stands in the headline's place; a circle opens that person's menu.
 * Everything here is drawn from [RoomUi.state]. A start under way fades all of it to the film's blurred art with 10 … 1 over it
 * ([countdown]), and the last second hands off to the player's own first frame.
 */
class LobbyActivity : Screen() {
    private val redraw = { render() }
    private val scene by lazy { ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }
    // The countdown's layers, over the art and under the page, at rest invisible: the art frosted once ([Images.blurred], 120 px,
    // the GPU scales it up smooth), a flat veil of the window's ink, and the player's loading shade for the hand-off.
    private lateinit var blur: ImageView
    private lateinit var scrimView: View
    private lateinit var veil: View
    private lateinit var shade: View
    private lateinit var page: FrameLayout // every lobby word, button and seat: one layer to fade
    private lateinit var digits: List<TextView> // two, used in turn: one leaves as the next arrives
    private var digitOn = 0
    private lateinit var hint: RoomPill // Cancel / Not Ready: asleep (invisible, holding the remote) until a key wakes it
    private var phase = Phase.LOBBY
    private var second = 0 // the digit on screen; 0: none yet
    private var lastSecond = false // the picture is clearing to the player's shade
    private var stopSent = false // Cancel, Not Ready or Back went to the room: the start stops when it answers
    private var hintUp = false
    private var swallow = -1 // the key that woke the pill: its release must not press it
    private var handedOff = false // the player came up over the held picture
    private var opened = false // the lobby has drawn once: a count found already running starts without the fade
    private var refocus = false // a stopped start: the remote goes where the lobby's first focus would
    private var askAfter = false
    private val sleepHint = Runnable { hintUp = false; fade(hint, 0f, PAGE_MS, ease = EASE_IN) }
    private val hidePage = Runnable { if (phase != Phase.LOBBY) page.visibility = View.INVISIBLE } // gone: its seats stop drawing
    // A card the user opened meanwhile (Back again while the page came back) stays; no second Leave Room? over it.
    private val leaveWhenBack = Runnable { if (phase == Phase.LOBBY && card?.isShowing != true && !isFinishing && !isDestroyed) askLeave() }
    // A player that never opens: the held picture gives way to the lobby rather than stay dark with no words.
    private val noPlayer = Runnable {
        if (phase == Phase.HANDOFF && !handedOff && !isFinishing && !isDestroyed) RoomUi.state?.let { restore(it, smooth = true, cancelled = false) }
    }
    private lateinit var count: TextView
    private lateinit var sub: TextView
    private lateinit var ends: TextView // "Ends at 9:42 PM", after the status words on their line
    private lateinit var status: LinearLayout
    private var endsLeftMs = 0L // what the room plays, from where it starts; 0 = unknown, left out
    private var endsLead = ""
    private var onScreen = false // resumed: the tick is running, and a new end time re-times it
    private val endsTick = EndsTick({ ends }, { endsLeftMs }) { showEnds() }
    private lateinit var lateAt: TextView
    private var lateHeader: Boolean? = null
    private lateinit var facts: LinearLayout
    private lateinit var cert: TextView
    private lateinit var factsText: TextView
    private lateinit var titleText: TextView
    private lateinit var logo: ImageView
    private lateinit var pills: LinearLayout
    private lateinit var codeLine: LinearLayout
    private lateinit var codeLabel: TextView
    private lateinit var codeText: TextView
    private lateinit var seats: List<RoomSeat>
    private lateinit var note: LinearLayout
    private lateinit var noteWords: TextView
    private lateinit var noteSub: TextView
    private lateinit var recap: LinearLayout // The Story So Far (design/recap option 1, Card): never focusable
    private lateinit var recapHead: TextView
    private lateinit var recapBody: TextView
    private var recapWords: String? = null // the text and cut on the card now; null: none, the card is gone
    private var recapCut = -1L
    private var artShown: String? = null
    private var logoShown: String? = null
    private var titleShown: String? = null
    private var pressed: String? = null // a button that acts once: off from its press until the room's state moves on
    private var parked = false // Start could not take the first focus, so it is elsewhere: no key since
    private var drawn: RoomState? = null
    private var shown: List<String> = emptyList() // the buttons' keys and words, to rebuild the row only when they change
    private var leaveAfterStop = false // Back on the countdown stopped the start: Leave Room? is asked once the lobby is back
    private var card: Dialog? = null // the question or menu open over the lobby, if any
    private var cantPlay: Dialog? = null // Can't Play This Movie, while the state says so
    private var cardSeat: String? = null // whose menu or question the open card is, so it goes when they do
    private var first = true

    private enum class Phase { LOBBY, COUNTING, HANDOFF }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RoomUi.state == null) return finish()
        val root = FrameLayout(this).apply { clipChildren = false }
        page = root
        titleText = text("", SERIF_HERO, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false; visibility = View.GONE }
        root.addView(titleText, at(96, 120, 1100))
        logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        root.addView(logo, at(96, 80, 480, 136))
        cert = text("", TAG_SP, bold = true, color = HomeStyle.WHITE).apply {
            includeFontPadding = false
            background = rounded(0, 3).apply { setStroke(dp(1), GLASS_EDGE) }
            gravity = Gravity.CENTER
            minHeight = dp(16)
            setPadding(dp(7), 0, dp(7), 0)
        }
        factsText = text("", SMALL, color = HomeStyle.WHITE).apply {
            includeFontPadding = false; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
        }
        facts = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(cert); addView(factsText)
        }
        root.addView(facts, at(96, 235))
        count = text("", READY_SP, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        sub = text("", BODY, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        ends = text("", ENDS_SP).apply { includeFontPadding = false }
        status = LinearLayout(this).apply { addView(sub); addView(ends) } // one baseline
        lateAt = text("", BODY, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        root.addView(column(Gravity.START, count, status.marginTop(STATUS_GAP), lateAt.marginTop(4)), at(96, 298))
        pills = LinearLayout(this).apply { clipChildren = false }
        root.addView(pills, at(96, 500))
        // The host's code, to read out: label and digits on one baseline, centred between the buttons and the seats.
        codeLabel = text(R.string.room_code_label, CODE_LABEL_SP, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        codeText = text("", CODE_DIGITS_SP, bold = true, color = HomeStyle.WHITE).apply {
            includeFontPadding = false; fontFeatureSettings = "tnum"; letterSpacing = CODE_SPACING
        }
        codeLine = LinearLayout(this).apply {
            addView(codeLabel)
            // The gap as drawn: letter spacing also puts half its width (2.4 px of 4.8) before the first digit.
            val gap = (CODE_GAP_PX - CODE_DIGITS_SP * CODE_SPACING) / 2 * resources.displayMetrics.density
            addView(codeText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = gap.toInt() })
        }
        root.addView(codeLine, at(96, CODE_TOP_PX))
        val row = LinearLayout(this).apply { clipChildren = false; clipToPadding = false }
        seats = List(RoomState.MAX_SEATS) { i ->
            RoomSeat(this).also {
                it.id = View.generateViewId()
                row.addView(it, LinearLayout.LayoutParams(dp(RoomSeat.WIDTH_DP), -2).apply { if (i > 0) marginStart = dp(6) })
                // A person's circle opens their menu; an open place has nothing to open.
                it.setOnClickListener { RoomUi.state?.let { s -> seatClicked(s, i) } }
            }
        }
        root.addView(row, at(78, SEATS_TOP_PX))
        noteWords = text(R.string.room_start_cancelled, SERIF_NAME, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        noteSub = text(R.string.room_waiting_everyone, SMALL, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        note = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = rounded(0xE60E0C0A.toInt(), 20).apply { setStroke(dp(1), GLASS_EDGE) }
            setPadding(dp(17), 0, dp(17), 0)
            addView(noteWords)
            addView(noteSub, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(9) })
        }
        root.addView(note, FrameLayout.LayoutParams(-2, dp(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(26) })
        // The Story So Far, in the top right on the page's 48 dp margins: the lobby's own card surface, a one-line heading
        // ("The Story So Far · Up to 1:06:00") and the text under it. Drawn only once a recap has come ([showRecap]).
        recapHead = text("", BODY, bold = true).apply {
            includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL
            setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = dp(20) // its 40 px line, taller at Large text; after setSingleLine, whose setLines(1) would replace it
        }
        recapBody = text("", SMALL, color = TEXT_2).apply { ellipsize = android.text.TextUtils.TruncateAt.END }
        recap = column(Gravity.START).apply {
            background = pickerSurface(14)
            setPadding(dp(RECAP_PAD_DP), dp(RECAP_PAD_DP), dp(RECAP_PAD_DP), dp(RECAP_PAD_DP))
            visibility = View.GONE; alpha = 0f
            addView(recapHead, LinearLayout.LayoutParams(-1, -2))
            addView(recapBody, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        root.addView(recap, at(RECAP_X_PX, 96, RECAP_W_PX))
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BASE))
        blur = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        scrimView = View(this).apply { background = scrim() }
        veil = View(this).apply { setBackgroundColor(BASE); alpha = 0f }
        shade = loadingShade().apply { alpha = 0f }
        for (v in listOf(scrimView, veil, shade)) if (android.os.Build.VERSION.SDK_INT >= 24) v.forceHasOverlappingRendering(false)
        // The digit: centred, its glyph's centre 520 px down; a box taller than the line so its words centre in it.
        digits = List(2) {
            text("", DIGIT_SP, bold = true, color = HomeStyle.WHITE).apply {
                includeFontPadding = false; fontFeatureSettings = "tnum"; letterSpacing = -.01f
                gravity = Gravity.CENTER; alpha = 0f
                setShadowLayer(dp(12).toFloat(), 0f, 0f, 0x730E0C0A)
            }
        }
        hint = RoomPill(this, getString(R.string.action_cancel), BUTTON_H, SMALL * 1.1f, 16).apply {
            alpha = 0f; isFocusable = false
            setOnClickListener { pressStop() }
        }
        setContentView(FrameLayout(this).apply {
            // Like the player: the TV's screensaver would stop a waiting host's lobby, and the room would drop them.
            keepScreenOn = true
            addView(scene, FrameLayout.LayoutParams(-1, -1))
            addView(blur, FrameLayout.LayoutParams(-1, -1))
            addView(scrimView, FrameLayout.LayoutParams(-1, -1))
            addView(veil, FrameLayout.LayoutParams(-1, -1))
            addView(shade, FrameLayout.LayoutParams(-1, -1))
            addView(root, FrameLayout.LayoutParams(-1, -1))
            for (d in digits) addView(d, FrameLayout.LayoutParams(dp(DIGIT_W_PX / 2), dp(DIGIT_H_PX / 2), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = ((DIGIT_CENTRE_PX - DIGIT_H_PX / 2f) / 2 * resources.displayMetrics.density).toInt() })
            // The room's note slot: the top centre, 58 px down.
            addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(29) })
        })
        RoomUi.listen(redraw)
        render()
        if (intent.getBooleanExtra(ASK_LEAVE, false)) askLeave() // still open from Movie Finished when the new movie came
    }

    override fun onResume() {
        super.onResume()
        onScreen = true
        if (::ends.isInitialized) endsTick.run()
        // Back from the movie the count handed off to: the lobby as it is, at once.
        if (phase == Phase.HANDOFF && handedOff) { RoomUi.state?.let { restore(it, smooth = false, cancelled = false) }; render() }
    }

    override fun onPause() {
        onScreen = false
        if (phase == Phase.HANDOFF) handedOff = true
        if (::ends.isInitialized) endsTick.stop()
        super.onPause()
    }

    override fun onDestroy() {
        if (::ends.isInitialized) endsTick.stop()
        RoomUi.unlisten(redraw)
        if (::hint.isInitialized) { hint.removeCallbacks(sleepHint); hint.removeCallbacks(noPlayer) }
        card?.dismiss()
        super.onDestroy()
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val s = RoomUi.state ?: return finish()
        if (s.finished != null) { openFinished(); return finish() } // the movie is over: Movie Finished, then a new lobby
        if (s.art != artShown) {
            artShown = s.art
            Images.load(s.art, scene, resources.displayMetrics.widthPixels, urgent = true)
            // Frosted once, minutes before a start. One that lands during the count cross-fades in.
            Images.load(s.art, blur, resources.displayMetrics.widthPixels, look = Images.blurred) {
                if (phase == Phase.COUNTING && blur.alpha > 0f && animationsOn()) ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = PAGE_MS
                    addUpdateListener { blur.imageAlpha = (it.animatedFraction * 255).toInt() }
                }.start()
            }
        }
        // While the count holds the screen the page under it is not touched: nothing lays out under the moving picture.
        if (!countdown(s)) drawPage(s)
        noMatch(s)
        opened = true
        if (askAfter) { askAfter = false; askLeave() }
    }

    /** The lobby's words, buttons and seats for [s]. */
    private fun drawPage(s: RoomState) {
        val me = s.you
        if (s.logo != logoShown || s.title != titleShown || first) showTitle(s)
        val matched = drawn?.matching == true && !s.matching
        if (s != drawn) { drawn = s; pressed = null }
        cert.text = s.cert ?: ""; cert.visibility = if (s.cert == null) View.GONE else View.VISIBLE
        val facts = factsLine(*s.facts.toTypedArray())
        factsText.text = if (s.cert != null && facts.isNotEmpty()) HomeStyle.SEP + facts else facts
        // Finding the room's file (a guest, before the lobby): where that stands, in the headline's place.
        count.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (s.matching || s.late != null) SERIF_TITLE else READY_SP)
        count.text = if (s.matching) matchHeadline(s) else if (s.late != null) getString(R.string.room_in_progress)
            else getString(R.string.room_ready_count, s.readyCount, s.seats.size)
        // The status words, and after them when the movie ends; "Waiting for 2 People" is the headline's count again: just Ends at.
        sub.text = when {
            s.matching -> ""
            s.late != null -> lateLine(s)
            s.isHost -> when {
                s.startBlock == StartBlock.NOBODY -> getString(R.string.room_waiting_join)
                s.startBlock == StartBlock.CHECKING_YOUR_FILE -> getString(R.string.room_checking_file)
                s.notReady.isEmpty() -> getString(R.string.room_everyone_ready)
                else -> ""
            }
            me?.status == SeatStatus.READY -> getString(R.string.room_wait_host)
            me?.status == SeatStatus.FILE_READY -> getString(R.string.room_press_ready)
            else -> getString(R.string.room_checking_file)
        }
        // A late guest (G7): where the group is in the movie, under the line. Its smaller headline sits a little lower, with
        // more air under it (the sheet's G7 rows); set only when that changes.
        if (lateHeader != (s.late != null)) {
            lateHeader = s.late != null
            val header = count.parent as View
            header.layoutParams = (header.layoutParams as FrameLayout.LayoutParams).apply { topMargin = dp(if (s.late != null) 150 else 149) }
            status.layoutParams = (status.layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(if (s.late != null) 5 else STATUS_GAP) }
        }
        lateAt.text = if (s.matching) "" else s.late?.let { lateWhere(it) } ?: ""
        lateAt.visibility = if (lateAt.text.isEmpty()) View.GONE else View.VISIBLE
        sub.visibility = if (sub.text.isEmpty()) View.GONE else View.VISIBLE
        // Now plus what the room plays from its start; a late guest, from where the group is. Finding the file too (A-match).
        val runtime = s.facts.maxOfOrNull { HomeStyle.runtimeMs(it) } ?: 0L
        endsLeftMs = (runtime - (s.late?.position ?: 0L)).coerceAtLeast(0)
        endsLead = if (sub.text.isEmpty()) "" else " • "
        if (onScreen) endsTick.run() else showEnds() // re-timed for a changed runtime, not a minute late once
        codeLine.visibility = if (s.isHost && !s.matching && s.code.isNotEmpty()) View.VISIBLE else View.GONE
        codeText.text = s.code
        buttons(s)
        val onSeat = seats.indexOfFirst { it.hasFocus() }
        seats.forEachIndexed { i, seat ->
            seat.bind(s.seats.getOrNull(i)); seat.visibility = View.VISIBLE
            if (s.matching) seat.isFocusable = false // while the TV finds its copy the circles are all there is: nothing to stop on
        }
        // Right from the last seat to stop on stays there: past it are only open places, and the search would jump up to the buttons.
        // Left from the first likewise (a host's own seat before it is not one to stop on).
        val firstSeat = seats.firstOrNull { it.isFocusable }
        val lastSeat = seats.lastOrNull { it.isFocusable }
        seats.forEach { it.nextFocusRightId = if (it === lastSeat) it.id else View.NO_ID; it.nextFocusLeftId = if (it === firstSeat) it.id else View.NO_ID }
        // The seat the remote was on stopped being one to stop on (a guest left, it became yours): the nearest that still is.
        if (onSeat >= 0 && !seats[onSeat].isFocusable) {
            val near = seats.indices.filter { seats[it].isFocusable }.minByOrNull { Math.abs(it - onSeat) }
            (if (near != null) seats[near] else pills.getChildAt(0))?.requestFocus()
        }
        lobbyNote(s, note, noteWords, noteSub)
        showRecap(s)
        cardSeat?.let { id -> if (s.seats.none { it.id == id }) { card?.dismiss(); card = null; cardSeat = null } } // they left: their menu goes
        // After the TV finds its copy (the lobby's first focus then), and before a card opens over the page, which then draws it at rest.
        if (matched || first && !s.matching || refocus) { first = false; refocus = false; startFocus(s) }
        // The host has not touched the remote since: OK should start the film now, not open the sources.
        else if (parked && s.isHost && s.startBlock == null)
            (pills.findViewWithTag<View>("start") as? RoomPill)?.takeUnless { it.off }?.let { parked = false; it.requestFocus() }
    }

    private fun showEnds() {
        ends.visibility = if (HomeStyle.showEndsAt(ends, endsLeftMs, mediumFace, semiBoldFace, endsLead)) View.VISIBLE else View.GONE
        status.visibility = if (sub.visibility == View.GONE && ends.visibility == View.GONE) View.GONE else View.VISIBLE
    }

    /**
     * The Story So Far (design/recap option 1, Card) once a late guest's recap has come: the words are set and laid out once,
     * then the card fades in over 300 ms (at once on the lobby's first draw); it leaves with the page. It shows while the TV
     * still checks its file too. A new text or cut on a card already up swaps in place, at the alpha it has (a fade under way
     * ends first, so nothing lays out while one runs). No recap (a new film, a reconnect) or a note at the top: gone at once.
     * Never focusable: Ready keeps the remote.
     */
    private fun showRecap(s: RoomState) {
        val late = s.late
        val words = late?.recap?.takeUnless { note.visibility == View.VISIBLE }
        if (late == null || words == null) {
            if (recapWords != null) { recap.animate().cancel(); recap.alpha = 0f; recap.visibility = View.GONE; recapWords = null; clampFacts(false) }
            return
        }
        if (words == recapWords && late.recapAt == recapCut) return
        recapWords = words; recapCut = late.recapAt
        val up = recap.visibility == View.VISIBLE
        if (up && recap.alpha < 1f) fade(recap, 1f, 0, instant = true) // the fade in progress lands before anything lays out
        clampFacts(true)
        // "The Story So Far", then "  ·  Up to 1:06:00" smaller, in the body's colour.
        val title = recapTitle()
        recapHead.text = android.text.SpannableString(title + DOT + recapUpTo(late)).apply {
            setSpan(android.text.style.RelativeSizeSpan(SMALL / BODY), title.length, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(TEXT_2), title.length, length, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) setSpan(android.text.style.TypefaceSpan(mediumFace), title.length, length, 0)
        }
        // 25 px lines while the text's 340 px hold them (10 at Normal); past that 22 px (11), the rest cut with "…". Large text
        // gets fewer lines, so the card always ends clear of the seats. Decided once, before the fade.
        recapBody.text = words
        recapBody.textSize = SMALL; recapBody.lineStep(LEADING.getValue(SMALL)); recapBody.maxLines = Int.MAX_VALUE
        recapBody.measure(View.MeasureSpec.makeMeasureSpec(dp(RECAP_INNER_DP), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        if (recapBody.lineCount > dp(RECAP_TEXT_DP) / recapBody.lineHeight) { recapBody.textSize = LABEL_SP; recapBody.lineStep(RECAP_SMALL_LEAD) }
        recapBody.maxLines = dp(RECAP_TEXT_DP) / recapBody.lineHeight
        if (up) return
        RecapText.lap("card")
        recap.visibility = View.VISIBLE
        recap.alpha = 0f
        fade(recap, 1f, PAGE_MS, instant = !opened || !animationsOn(), layer = true)
    }

    /** With the card up, a facts line long enough to reach it (Large text) ends in "…" 48 px short of it (x 960). */
    private fun clampFacts(on: Boolean) {
        val width = if (on) dp(RECAP_FACTS_DP) else -2
        if (facts.layoutParams.width != width) facts.layoutParams = (facts.layoutParams as FrameLayout.LayoutParams).apply { this.width = width }
    }

    private fun matchHeadline(s: RoomState) = getString(when (s.you?.status) {
        SeatStatus.CHECKING -> R.string.room_checking_file
        SeatStatus.FILE_READY, SeatStatus.READY -> R.string.room_file_ready
        else -> R.string.room_joined
    })

    /** Can't Play This Movie: a guest's TV has no copy that matches the host's. The card's one button, and Back, leave the room. */
    private fun noMatch(s: RoomState) {
        if (!s.noMatch) { cantPlay?.dismiss(); cantPlay = null; return }
        if (cantPlay?.isShowing == true) return
        cantPlay = noMatchCard { RoomUi.actions?.leaveRoom() }.also { show(it) }
    }

    /** The logo when the title has one and it loads, else the title in words. */
    private fun showTitle(s: RoomState) {
        logoShown = s.logo
        titleShown = s.title
        titleText.text = s.title
        val words = { titleText.visibility = View.VISIBLE; logo.visibility = View.GONE }
        if (s.logo == null) return words()
        titleText.visibility = View.GONE
        Images.load(s.logo, logo, Images.TITLE_LOGO_PX, urgent = true, look = Images.trimmedLogo, failed = words) {
            // Centre the ink vertically. A tall logo needs a narrower box to keep its left edge at the title margin.
            val d = logo.drawable
            logo.layoutParams = at(96, 80, 480, 136).apply {
                width = minOf(width, (height * d.intrinsicWidth / d.intrinsicHeight).coerceAtLeast(1))
            }
            logo.visibility = View.VISIBLE
        }
    }

    /** The picture under the lobby: dark on the left where the words are, clearing to the right, and dark again toward the foot. */
    private fun scrim(): android.graphics.drawable.Drawable {
        fun ink(alpha: Float) = (alpha * 255).toInt() shl 24 or 0x0E0C0A
        fun layer(across: Boolean, colors: IntArray, stops: FloatArray) = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.RectShape()).apply {
            shaderFactory = object : android.graphics.drawable.ShapeDrawable.ShaderFactory() {
                override fun resize(width: Int, height: Int) = android.graphics.LinearGradient(
                    0f, if (across) 0f else height.toFloat(), if (across) width.toFloat() else 0f, 0f, colors, stops, android.graphics.Shader.TileMode.CLAMP)
            }
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(
            layer(true, intArrayOf(ink(.94f), ink(.86f), ink(.5f), ink(.12f)), floatArrayOf(0f, .34f, .54f, .76f)),
            // Keep the seat row legible where the horizontal shade fades out over bright art.
            layer(false, intArrayOf(ink(.92f), ink(.72f), ink(0f)), floatArrayOf(0f, .35f, .46f))))
    }

    private class Spec(val key: String, val label: String, val off: Boolean, val first: Boolean, val go: () -> Unit)

    private fun specs(s: RoomState): List<Spec> {
        val a = RoomUi.actions
        val me = s.you
        if (s.matching) return emptyList() // nothing to press while the TV finds its copy: the circles are all there is
        if (s.late != null) return listOf( // the movie is under way: Ready joins it, at the group's place
            Spec("ready", getString(R.string.room_ready), s.updating || me?.status != SeatStatus.FILE_READY, true) { a?.toggleReady(s) },
            Spec("leave", getString(R.string.room_leave), false, false) { askLeave() })
        if (s.isHost) {
            return listOf(
                Spec("start", getString(R.string.room_start_all), s.startBlock != null || s.updating || pressed == "start", true) { pressed = "start"; buttons(s); a?.start(s) },
                Spec("change", getString(R.string.room_choose_another), false, false) { a?.chooseAnotherFile() },
                Spec("leave", getString(R.string.room_leave), false, false) { askLeave() })
        }
        val ready = me?.status == SeatStatus.READY
        return listOf(
            Spec("ready", getString(if (ready) R.string.room_not_ready else R.string.room_ready),
                s.updating || s.seconds > 0 || (me?.status != SeatStatus.FILE_READY && !ready), true) { a?.toggleReady(s) },
            Spec("leave", getString(R.string.room_leave), false, false) { askLeave() })
    }

    /** The buttons for who you are: rebuilt only when their set or words change, so the remote stays where it is. */
    private fun buttons(s: RoomState) {
        val want = specs(s)
        val signature = want.map { it.key + it.label }
        if (signature != shown) {
            val keep = (pills.findFocus() as? RoomPill)?.tag
            val keepAt = pills.indexOfChild(pills.findFocus())
            pills.removeAllViews()
            for (spec in want) {
                // The title page's Play and Trailer: their height, words, padding and gap.
                val pill = RoomPill(this, spec.label, BUTTON_H, SMALL * 1.1f, 16, spec.first).apply { tag = spec.key }
                pills.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { if (pills.childCount > 0) marginStart = dp(8) })
                if (spec.key == keep) pill.requestFocus()
            }
            // The remote was on a button that is gone (Jordan turned Ready): the one now in its place, else the main one.
            if (keepAt >= 0 && pills.findFocus() == null) pills.getChildAt(minOf(keepAt, pills.childCount - 1))?.requestFocus()
            // The row's two ends stop the remote: Right from the last would drop to the sixth seat below it.
            pills.getChildAt(0)?.let { it.id = View.generateViewId(); it.nextFocusLeftId = it.id }
            pills.getChildAt(pills.childCount - 1)?.let { if (it.id == View.NO_ID) it.id = View.generateViewId(); it.nextFocusRightId = it.id }
            shown = signature
        }
        for (i in want.indices) (pills.getChildAt(i) as RoomPill).off = want[i].off
        // The same keys, new actions (the wiring changed): the click reads the live list.
        for (i in want.indices) pills.getChildAt(i).setOnClickListener { if (!(it as RoomPill).off) want[i].go() }
    }

    /** First focus, as drawn: Start when it can go; else the first person still short of Ready, else the first button that
     *  can be pressed (Choose Another Source while alone; never a greyed one); a guest, Ready. A host's focus that could
     *  not begin on Start goes there when Start can go, if no key was pressed meanwhile ([parked]). */
    private fun startFocus(s: RoomState) {
        if (s.matching) return
        if (!s.isHost) { pills.getChildAt(0).requestFocus(); return }
        val waiting = s.notReady.firstOrNull()
        val open = (0 until pills.childCount).map { pills.getChildAt(it) as RoomPill }.firstOrNull { !it.off }
        val target = if (s.startBlock == null) pills.findViewWithTag<View>("start")?.takeUnless { (it as RoomPill).off }
            else if (waiting != null) seats[s.seats.indexOf(waiting)] else null
        (target ?: open ?: pills.getChildAt(0)).requestFocus()
        parked = s.startBlock != null || target == null
    }

    /**
     * A start under way ("Held Breath", design/countdown option 1): the page fades to the film's blurred art, 10 … 1 counts over
     * it with nothing else on screen, and the last second clears the picture to the player's loading shade, so 0 opens on the
     * player's first frame. The way out, Cancel (Not Ready for a guest), sleeps until a key wakes it; Back stops the start too.
     * A start the room stops runs it all back. Returns true when the page is not to be drawn now: the picture holds the screen,
     * or the page was just drawn for the way back.
     */
    private fun countdown(s: RoomState): Boolean {
        val going = s.seconds > 0 && (s.isHost || s.you?.status == SeatStatus.READY)
        if (going) {
            val label = getString(if (s.isHost) R.string.action_cancel else R.string.room_not_ready)
            if (hint.text.toString() != label) hint.text = label
            if (phase != Phase.COUNTING) begin(s, instant = !opened)
            tick(s.seconds, if (second == 0) START_DIGIT_MS else TICK_GAP_MS, instant = false)
            return true
        }
        if (phase == Phase.LOBBY) { leaveAfterStop = false; return false }
        // Leave Room? follows a Back that stopped the start; a start that went ahead anyway (the stop came too late) just goes.
        val stopped = s.cancelled || (!s.isHost && s.you?.status != SeatStatus.READY)
        // Your own link dropped (host or guest): the lobby with your Reconnecting seat, the count again when it is back.
        // Not once 0 has handed off: the player is opening over this picture (the 6 s net covers one that never does).
        val off = stopped || (s.you?.status == SeatStatus.RECONNECTING && phase != Phase.HANDOFF) || s.late != null || s.matching || s.noMatch ||
            (s.ref as? RoomLobby)?.mode == "lobby"
        if (!off) { handOff(); return true } // 0: the player opens on this picture; no lobby word comes back
        val ask = leaveAfterStop && stopped
        leaveAfterStop = false
        restore(s, smooth = true, cancelled = s.cancelled, ask = ask)
        return true
    }

    /** The count starts: everything on the page goes as one layer, the art frosts under the scrim, then the scrim lifts to a veil. */
    private fun begin(s: RoomState, instant: Boolean) {
        card?.dismiss(); card = null; cardSeat = null // a menu or question open under the countdown goes when it starts
        phase = Phase.COUNTING
        stopSent = false; lastSecond = false; second = 0; handedOff = false
        hint.removeCallbacks(sleepHint); hint.removeCallbacks(noPlayer); hintUp = false
        hint.animate().cancel(); hint.alpha = 0f; hint.scaleX = 1f; hint.scaleY = 1f
        hint.isFocusable = true
        hint.requestFocus()
        page.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS // nothing invisible can take the remote
        val veiled = if (s.art == null) 1f else VEIL // no art at all: the window's own ink
        val now = instant || !animationsOn()
        fade(page, 0f, 420, instant = now, layer = true, end = hidePage)
        fade(blur, 1f, 500, instant = now)
        fade(scrimView, 0f, 600, 150, instant = now)
        fade(veil, veiled, 600, 150, instant = now)
        fade(shade, 0f, 500, instant = now) // a new count straight after a hand-off
        if (instant) tick(s.seconds, 0, instant = true)
    }

    /** The digit for [n]: the old one leaves as the new one arrives [gap] ms later. Second 1 clears the picture to the shade. */
    private fun tick(n: Int, gap: Long, instant: Boolean) {
        if (n == second) return
        val now = instant || !animationsOn()
        val old = digits[digitOn]
        digitOn = 1 - digitOn
        val next = digits[digitOn]
        if (second != 0) fade(old, 0f, 140, ease = LINEAR, scale = .94f, instant = now, layer = true)
        second = n
        next.animate().cancel()
        next.text = n.toString()
        if (now) { next.alpha = 1f; next.scaleX = 1f; next.scaleY = 1f }
        else {
            next.alpha = 0f; next.scaleX = 1.12f; next.scaleY = 1.12f
            val a = next.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(330).setStartDelay(gap).setInterpolator(EASE_OUT).withLayer()
            // "1" leaves half a second into its second, before 0.
            if (n == 1) a.withEndAction { fade(next, 0f, 300, 50, EASE_IN, .94f, layer = true) }
            a.start()
        }
        if (n == 1) clearToShade(now)
    }

    private fun clearToShade(instant: Boolean) {
        if (lastSecond) return
        lastSecond = true
        fade(blur, 0f, 850, instant = instant)
        fade(veil, 0f, 850, instant = instant)
        fade(shade, 1f, 850, instant = instant)
    }

    /** 0: the room starts the film. The lobby holds the player's first frame (art under its shade) until the player covers it. */
    private fun handOff() {
        if (phase == Phase.HANDOFF) return
        phase = Phase.HANDOFF
        leaveAfterStop = false
        val now = !animationsOn()
        clearToShade(now)
        for (d in digits) if (d.alpha > 0f) fade(d, 0f, QUICK_MS, ease = EASE_IN, instant = now)
        sleepHintNow(now)
        hint.postDelayed(noPlayer, NO_PLAYER_MS)
    }

    /**
     * Back to the lobby, in an order that never shows the bright art without its scrim: the pill and digit go, the scrim
     * returns, the frost goes under it, then the page, then Start Cancelled in its slot ([cancelled]: the room said so).
     * The page is drawn for [s] first, so nothing lays out once the fades run. [ask]: Leave Room?, once the page is back.
     */
    private fun restore(s: RoomState, smooth: Boolean, cancelled: Boolean, ask: Boolean = false) {
        phase = Phase.LOBBY
        stopSent = false; handedOff = false
        hint.removeCallbacks(noPlayer)
        page.visibility = View.VISIBLE
        page.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        hint.isFocusable = false
        refocus = true
        drawPage(s)
        val now = !smooth || !animationsOn()
        askAfter = ask && now // at once with no fade to wait for, after this render
        sleepHintNow(now, QUICK_MS)
        for (d in digits) fade(d, 0f, QUICK_MS, ease = EASE_IN, instant = now)
        fade(scrimView, 1f, 500, instant = now)
        fade(veil, 0f, 500, instant = now)
        fade(shade, 0f, 500, 250, instant = now) // a stop in the last second: the shade too goes only under the scrim
        fade(blur, 0f, 500, 250, instant = now)
        fade(page, 1f, 450, 300, instant = now, layer = true, end = if (ask && !now) leaveWhenBack else null)
        if (cancelled && !now) { // from 10 px above, as the pill came
            note.alpha = 0f; note.translationY = -dp(5).toFloat()
            note.animate().alpha(1f).translationY(0f).setDuration(250).setStartDelay(700).setInterpolator(EASE_OUT).start()
        } else { note.animate().cancel(); note.alpha = 1f; note.translationY = 0f }
    }

    /** Any key but Back wakes the way out: it slides in at the top for 4 s, each key giving it 4 more. */
    private fun wakeHint() {
        hint.removeCallbacks(sleepHint)
        if (!hintUp) {
            hintUp = true
            if (!animationsOn()) { hint.animate().cancel(); hint.alpha = 1f; hint.translationY = 0f }
            else {
                hint.translationY = -dp(5).toFloat()
                hint.animate().alpha(1f).translationY(0f).setDuration(200).setStartDelay(0).setInterpolator(EASE_OUT).start()
            }
        }
        if (!stopSent) hint.postDelayed(sleepHint, HINT_MS) // pressed, it stays until the room answers
    }

    private fun sleepHintNow(instant: Boolean, ms: Long = PAGE_MS) {
        hint.removeCallbacks(sleepHint)
        hintUp = false
        fade(hint, 0f, ms, ease = EASE_IN, instant = instant)
    }

    /** OK on the woken pill: it presses in, and the room is asked to stop (once; the room answers by moving on). */
    private fun pressStop() {
        if (phase != Phase.COUNTING || stopSent) return
        hint.removeCallbacks(sleepHint)
        if (animationsOn()) hint.animate().scaleX(.95f).scaleY(.95f).setDuration(120).setStartDelay(0).setInterpolator(EASE_IN).start()
        stopSent = true
        stopStart()
    }

    /** Alpha (and scale) of [v] from wherever it is now: interruptible, and set at once when animations are off. */
    private fun fade(v: View, to: Float, ms: Long, delay: Long = 0, ease: TimeInterpolator = SMOOTH, scale: Float = -1f,
                     instant: Boolean = !animationsOn(), layer: Boolean = false, end: Runnable? = null) {
        val a = v.animate()
        if (instant) {
            a.cancel()
            v.alpha = to
            if (scale >= 0f) { v.scaleX = scale; v.scaleY = scale }
            end?.run()
            return
        }
        a.alpha(to).setDuration(ms).setStartDelay(delay).setInterpolator(ease)
        if (scale >= 0f) a.scaleX(scale).scaleY(scale)
        if (layer) a.withLayer()
        if (end != null) a.withEndAction(end) // not run if a new fade of the same view takes over
        a.start()
    }

    private fun stopStart() {
        val s = RoomUi.state ?: return
        if (s.isHost) RoomUi.actions?.cancelStart(s) else RoomUi.actions?.toggleReady(s)
    }

    private fun seatClicked(s: RoomState, i: Int) {
        val seat = s.seats.getOrNull(i)
        if (seat != null && !seat.you) openPerson(s, seat)
    }

    /** OK on a circle: Mute on this TV, and for the host Remove. */
    private fun openPerson(s: RoomState, p: Seat) {
        val a = RoomUi.actions
        val mute = RoomOption(getString(if (p.id in s.muted) R.string.room_unmute else R.string.room_mute), getString(R.string.room_mute_sub)) {
            a?.mute(p.id, p.id !in s.muted)
        }
        val remove = RoomOption(getString(R.string.room_remove), getString(R.string.room_remove_sub)) { askRemove(p) }
        val options = listOfNotNull(mute, remove.takeIf { s.isHost && !p.host })
        val line = when {
            p.status == SeatStatus.FILE_READY -> getString(R.string.room_line_not_pressed, p.name)
            p.host -> getString(R.string.room_host)
            else -> seatWord(p)
        }
        show(personMenu(p.name, line, options), p.id)
    }

    private fun show(next: Dialog, seat: String? = null) { card?.takeIf { it !== next }?.dismiss(); card = next; cardSeat = seat }

    private fun askRemove(p: Seat) = show(roomCard(getString(R.string.room_remove_q, p.name), getString(R.string.room_remove_body),
        buttons = arrayOf(getString(R.string.action_cancel) to {}, getString(R.string.room_remove) to { RoomUi.actions?.remove(p.id) })), p.id)

    /** Leave Room? ([askLeaveRoom]): a host with nobody else here gets Stay or Leave Room, which ends the room. */
    internal fun askLeave(stay: (() -> Unit)? = null) { askLeaveRoom(stay)?.let(::show) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A press that moves or uses the remote. Not the release of the OK that opened the lobby, nor the volume.
        if (event.action == KeyEvent.ACTION_DOWN && !event.isSystem) parked = false
        // Counting: a key (not Back, not the volume) wakes the sleeping pill and does nothing else; while it is up, OK presses it.
        if (phase == Phase.COUNTING && !event.isSystem) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val asleep = !hintUp
                wakeHint()
                if (asleep) { swallow = event.keyCode; return true }
            } else if (event.action == KeyEvent.ACTION_UP && event.keyCode == swallow) { swallow = -1; return true }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Back asks about leaving, as Leave Room does; during the count it stops the start, then asks (once the lobby is back).
     *  Every Back is taken, a held one's repeats too in any phase (the room may answer mid-hold): none may reach the Activity
     *  and close the lobby. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        if (event.repeatCount > 0) return true
        if (phase == Phase.COUNTING) {
            if (!stopSent) { leaveAfterStop = true; stopSent = true; hint.removeCallbacks(sleepHint); stopStart() }
        } else askLeave()
        return true
    }

    companion object {
        // The host's Room Code line (px on the 1920 x 1080 reference; the designer's numbers, easy to change).
        const val CODE_LABEL_SP = SMALL // 25 px
        const val CODE_DIGITS_SP = 20f // 40 px, bold
        const val CODE_SPACING = .12f // em
        const val CODE_GAP_PX = 22 // label to digits
        const val CODE_TOP_PX = 602 // the line's top: its digits centred between the buttons (bottom 568) and the first ring (683)
        const val SEATS_TOP_PX = 662
        const val READY_SP = 32f // "3 of 4 Ready", 64 px
        const val ENDS_SP = 18f // "Ends at 9:42 PM", 36 px
        const val STATUS_GAP = 3 // dp, the headline to the status line
        // The Story So Far's card (design/recap option 1): its text is 720 px wide and at most 340 px tall (10 lines at 25 px / 34,
        // else 11 at 22 px / 30).
        const val RECAP_X_PX = 1008 // the card's box: left edge, width (to the page's right margin at 1824) and padding
        const val RECAP_W_PX = 816
        const val RECAP_PAD_DP = 24
        const val RECAP_INNER_DP = RECAP_W_PX / 2 - 2 * RECAP_PAD_DP // 360
        const val RECAP_TEXT_DP = 170
        const val RECAP_SMALL_LEAD = 15f // sp
        const val RECAP_FACTS_DP = (RECAP_X_PX - 96 - 48) / 2 // the facts line from x 96, ending 48 px short of the card
        // The countdown (design/countdown option 1, px on the 1920 x 1080 reference).
        const val DIGIT_SP = 160f // 320 px, semi-bold
        const val DIGIT_CENTRE_PX = 520 // the glyph's centre
        const val DIGIT_W_PX = 640 // "10" with room to grow 12% as it arrives
        const val DIGIT_H_PX = 480
        const val VEIL = .4f // the ink over the frosted art while counting
        const val START_DIGIT_MS = 300L // the first digit, after the page has started to go
        const val TICK_GAP_MS = 120L // a digit arrives this long after the last one starts to leave
        const val HINT_MS = 4000L // the woken pill goes after this long without a key
        const val NO_PLAYER_MS = 6000L // 0 held this long with no player over it: the lobby comes back
        // The design's picture and page fades (its preview's cubic-bezier(.4, 0, .2, 1)), which the keyframes were drawn with.
        val SMOOTH: TimeInterpolator = PathInterpolator(.4f, 0f, .2f, 1f)
        val LINEAR: TimeInterpolator = LinearInterpolator()
    }
}
