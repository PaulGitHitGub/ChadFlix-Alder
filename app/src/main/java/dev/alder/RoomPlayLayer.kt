package dev.alder

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** The player's buttons the room adds: after a panel closes, the remote goes back to the one that opened it. */
internal enum class RoomButton { REACT, CHAT, PEOPLE }

/** "1:11:03" and "42:05": a point in the movie. */
internal fun movieClock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Chat Position (owner 2026-12-17): the chat window's corner, kept on this TV per profile under [key]. */
internal enum class ChatCorner(val key: String, val label: Int, val right: Boolean, val top: Boolean) {
    BOTTOM_LEFT("bottomLeft", R.string.rp_chat_bottom_left, false, false),
    BOTTOM_RIGHT("bottomRight", R.string.rp_chat_bottom_right, true, false),
    TOP_LEFT("topLeft", R.string.rp_chat_top_left, false, true),
    TOP_RIGHT("topRight", R.string.rp_chat_top_right, true, true);

    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: BOTTOM_LEFT }
}

/**
 * Subtitles beside the chat (owner 2026-12-18): the side they keep clear of while chat shows ([RoomPlayLayer.chatUp]), -1 when the
 * chat keeps the bottom left, 1 mirrored for Bottom Right; 0 never (no room, on your own, Hide Chat, or the chat at the top). With
 * no chat on screen they are the normal player's; each cue that comes while it shows is centred on the screen unless that would
 * reach into the zone's chat side, then moved over by just enough (rule (c), the player's [PlayerActivity.besideCues]).
 */
internal fun subsBesideChat(s: RoomPlay?, corner: ChatCorner): Int =
    if (s == null || s.alone || s.hideChat || corner.top) 0 else if (corner.right) 1 else -1
/** dp: the zone beside the chat starts 640 px from the chat's side (its 56 px inset, its 520 px, 64 px clear; follows CHAT_W)... */
internal const val SUBS_BESIDE_NEAR = 320
/** ...and ends 56 px from the other side, the room's inset. */
internal const val SUBS_BESIDE_FAR = 28
/** dp: the chat window's top over the bottom (CHAT_FLOOR + CHAT_WINDOW, 318 px): a cue the file places above it is not in its way. */
internal const val SUBS_BESIDE_TOP = 159

/**
 * Everything Watch Together puts over the movie, drawn from [RoomPlayUi.state] (the player adds it only while a room is open and
 * it takes itself off when the room goes): the faces in the corner, the one-line notice, the wait alert, the chat lines, the
 * reactions, and the three panels the player's room buttons open (React, Chat, People). The player tells it what is on screen
 * through the lambdas, calls [sync] when its controls come or go, and asks [key] first about every key.
 */
internal class RoomPlayLayer @JvmOverloads constructor(
    private val screen: Screen,
    private val controlsShown: () -> Boolean,
    /** A menu, Info, a panel or the loading screen is up over the picture: chat and reactions wait. */
    private val covered: () -> Boolean,
    /** The highest point the subtitles can reach, in this layer's px; null when none are on. */
    private val captionTop: () -> Int?,
    /** Where the timeline is on screen at this point of the movie, in this layer's px (null: not known). */
    private val timelineX: (Long) -> Float?,
    private val toButton: (RoomButton) -> Unit,
    private val hideControls: () -> Unit,
    private val changed: (RoomPlay?) -> Unit,
    /** Exit on Leave Room?, Room Closed and Connection Lost: the player closes. */
    private val exitPlayer: () -> Unit,
    /** Audio & Subtitles on "Your preferred track isn't available.": the player's own menu. */
    private val openAudio: () -> Unit,
    /** The app's QR (black on the warm white, its quiet zone included), at most this many px wide. */
    private val qr: (String, Int) -> Bitmap,
    /** Where the subtitles' words start, gap included: for one line ([now] false), or for the cues up now (at least one line). */
    private val cueTop: (now: Boolean) -> Int? = { captionTop() },
    /** The player's own menu, Info or exit prompt is up: The Story So Far closes for good. */
    private val menus: () -> Boolean = { false },
    /** The picture is playing on this TV (not paused, loading or buffering): The Story So Far's 30 s count only then. */
    private val playing: () -> Boolean = { false },
    /** A guest's Left, Right, Fast Forward or Rewind over the picture: the player's timeline alone, with no buttons or focus. */
    private val seekBar: () -> Unit = {},
) : FrameLayout(screen) {
    private val redraw = { render() }
    private val bold = screen.semiBoldFace
    private val plain = screen.mediumFace
    private var drawn: RoomPlay? = null
    private val actions get() = RoomPlayUi.actions
    private val bridge get() = (actions as? RoomPlayerBridge)?.takeIf { it.screen === screen }

    private fun face(seat: Seat?, ring: Ring = Ring.NONE) = RoomFace(screen, bold, plain).apply {
        letter = seat?.name?.take(1)?.uppercase().orEmpty(); color = seat?.color ?: 0; this.ring = ring
    }

    private fun label(value: String, sp: Float, bold: Boolean = false, color: Int = HomeStyle.WHITE) =
        screen.text(value, sp, bold, color).apply { includeFontPadding = false }

    /** [id]'s sentence with [who]'s faces where it names them ([FaceSpan]): a 26 dp box in the alert and the notices, 20 dp in
     *  the corner chip; the discs overlap as the corner stack's do. */
    private fun faces(id: Int, who: List<Seat>, boxDp: Int = 26): CharSequence {
        val t = screen.getString(id, "\uFFFC") // getString(id, a span) would drop the span
        val i = t.indexOf('\uFFFC')
        return SpannableString(t).apply {
            setSpan(FaceSpan(screen, who, screen.dp(boxDp), screen.dp(boxDp * 20 / 26), bold, plain), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Where [faces] put them: at the start (true), the end (false) or inside the words (null), for the padding on that side.
     *  Logical, as the text is: the callers' setPaddingRelative mirrors it in a right-to-left language. */
    private fun facesAt(t: CharSequence): Boolean? {
        val i = t.indexOf('\uFFFC')
        return when { i < 0 -> null; t.take(i).isBlank() -> true; t.drop(i + 1).isBlank() -> false; else -> null }
    }

    // The layers, bottom to top; each fills only when it has something to say.
    private val chatBox = LinearLayout(screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    // The chat's window (owner 2026-12-17, "like a Twitch chat"): [CHAT_WINDOW] tall; the stack slides up past its top and fades out.
    private val chatWindow = ChatWindow(screen, screen.dp(CHAT_FADE).toFloat(), screen.dp(CHAT_PAD)).apply { addView(chatBox) }
    // Behind the chat lines only while they show: BASE at 55% at the bottom, fading out upward and to the right.
    private val chatShade = View(screen).apply {
        background = ChatShade(); alpha = 0f; visibility = INVISIBLE
        if (android.os.Build.VERSION.SDK_INT >= 24) forceHasOverlappingRendering(false) // its alpha needs no layer
    }
    private var shadeTo = 0f
    private val stackBox = LinearLayout(screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; visibility = GONE; clipChildren = false }
    private val markBox = FrameLayout(screen)
    private val panelBox = FrameLayout(screen)
    private val askBox = FrameLayout(screen).apply { visibility = GONE; isClickable = true }
    // The top centre (see top): the one statement pill, and the choices beside it.
    // 1 dp each side: the focused choice's white ring reaches half a dp past its edge, and the last one's was cut on the right.
    private val waitRow = LinearLayout(screen).apply {
        gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false; visibility = GONE; setPadding(screen.dp(1), 0, screen.dp(1), 0)
    }

    /** Where the chat sits, this TV's and this profile's pick ([Settings.chatPosition]). */
    var corner = ChatCorner.of(Settings.chatPosition(screen))
        private set

    init {
        for (box in listOf(chatShade, chatWindow, waitRow, stackBox, markBox, panelBox, askBox)) addView(box, LayoutParams(-1, -1))
        // A little wider and lower than the words, so their shadows are not cut at the window's right and bottom edges.
        chatWindow.layoutParams = LayoutParams(screen.dp(CHAT_W + CHAT_PAD), screen.dp(CHAT_WINDOW + CHAT_PAD))
        chatBox.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Up by the rows that joined (each with its gap), whatever else left the stack in the same pass.
            var dy = 0
            for (v in joining) if (v.parent === chatBox && v.visibility != GONE) dy += v.height + (v.layoutParams as MarginLayoutParams).topMargin
            joining.clear()
            if (dy > 0) slideBy(dy.toFloat())
            if (!slide.isRunning) { removeCallbacks(pruneTask); post(pruneTask) }
        }
        chatShade.layoutParams = LayoutParams(screen.dp(SHADE_W), screen.dp(SHADE_H))
        stackBox.layoutParams = LayoutParams(-2, -2)
        placeCorner()
        waitRow.layoutParams = LayoutParams(-2, screen.dp(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = screen.dp(26) }
        waitRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (storyShown != null) placeStory() } // its words changed width
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        RoomPlayUi.listen(redraw)
        render()
        if (bridge != null) post { if (isAttachedToWindow) sync() }
    }

    override fun onDetachedFromWindow() {
        RoomPlayUi.unlisten(redraw)
        bridge?.safe(false, false)
        removeCallbacks(noticeOff); removeCallbacks(chipBack); removeCallbacks(chatTick); removeCallbacks(liftBack); removeCallbacks(trayIdle); removeCallbacks(trackKept); lift.cancel()
        removeCallbacks(pruneTask); retarget = true; slide.cancel(); retarget = false
        removeCallbacks(joinedOff); joinedLately = false; calmer.end()
        dropCard()
        dropRx()
        dropStory()
        super.onDetachedFromWindow()
    }

    /** Where the subtitles reach, measured once a pass ([render], [subtitlesMoved]) and shared by chat and reactions. */
    private var subTop: Int? = null
    /** The chat's own measure of them: where a one-line cue starts, and where the cues up now do. */
    private var restTop: Int? = null
    private var nowTop: Int? = null

    private fun measureSubtitles() {
        subTop = captionTop()
        restTop = subTop?.let { cueTop(false) }
        nowTop = subTop?.let { cueTop(true) }
    }

    /**
     * The subtitles moved, or a new cue came (it may be taller, or placed by the file): chat (reactions are its lines) moves or
     * hides. Nothing else is rebuilt.
     */
    fun subtitlesMoved() {
        drawn ?: return
        measureSubtitles()
        fitPeople()
        safeAreas()
        showChat()
    }

    /** The player's controls came or went, or something over the picture did: what depends on them moves. */
    fun sync() { if (drawn != null) render() }

    private fun safeAreas() {
        val target = bridge ?: return
        val s = drawn ?: return
        val safe = height > 0 && !departed && !s.alone && s.link == null && !s.closed && !covered()
        target.safe(safe && !chatHidden(s), safe && chatBottom() != null && !storyHolds(), storyHolds())
    }

    /** Still in a room (not yet the last word, "Watching on Your Own"). */
    val inRoom get() = drawn?.alone == false
    /** A guest in the room: seek and skip are the host's. */
    val guest get() = drawn?.guest == true
    /** A panel, a card or a question is up and owns the remote. */
    val open get() = panel != null || card != null || asking
    /** As [open], but not the React tray: it sits in the corner of the picture, and reactions and chat show beside it. */
    val covering get() = (panel != null && panel != RoomButton.REACT) || card != null || asking
    /** The React tray is open over the player's dock (its React button shows it). */
    val trayUp get() = panel == RoomButton.REACT && !trayAlone

    private var rendering = false
    private var renderAgain = false

    /** One pass at a time: what a pass sets off (hiding the controls, a card, a question) asks for another pass, run after it. */
    private fun render() {
        if (rendering) { renderAgain = true; return }
        rendering = true
        try {
            var passes = 0
            do { renderAgain = false; renderOnce() } while (renderAgain && ++passes < 4)
        } finally { rendering = false }
    }

    private fun renderOnce() {
        val s = RoomPlayUi.state
        if (s == null) {
            drawn = null
            dropCard()
            close()
            dropRx()
            dropStory()
            // Posted: the room may end while this layer is still being attached, and a parent must not lose a child mid-way.
            post { if (RoomPlayUi.state == null) (parent as? android.view.ViewGroup)?.removeView(this) }
            changed(null)
            return
        }
        val choicesChanged = drawn?.canContinueAlone != s.canContinueAlone
        drawn = s
        if (choicesChanged && !s.alone) {
            if (askKey == ASK_CLOSED && s.closed) askClosed()
            if (askKey == ASK_LEAVE && !s.closed) askLeave()
        }
        measureSubtitles()
        if (s.alone && !s.closed) { close(); closeAsk(); dropCard(); trackDue = false }
        if (s.link == null) departed = false // back in the room before it answered: all of it comes back
        if (departed) close()
        stillMeant(s) // a stale menu goes first, so the card owed next (the track) can take its place in this pass
        if (panel == RoomButton.REACT && !panelBox.hasFocus() && beside?.hasFocus() != true) close() // the controls came up over the tray alone and took the remote
        notice(s); stack(s) // the notice first: the Catching Up one takes the chip under the faces
        wake(s) // after both: the pill just armed may name someone, and a join or leave (stack) lights every face
        story(s) // before the chat: while it is up the chat waits
        reactions(s); chat(s); cards(s)
        // People says it (the new host's count) itself: the top centre hides under it.
        if (waitRow.visibility != GONE) waitRow.visibility = if (panel == RoomButton.PEOPLE) INVISIBLE else VISIBLE
        (panelBox.getChildAt(0) as? PeoplePanel)?.bind(s)
        fitPeople()
        if (panel == RoomButton.CHAT && chatShape != "${s.phonePaired}/${s.hideChat}") {
            val second = panelBox.findFocus()?.let { f -> (f.parent as? ViewGroup)?.indexOfChild(f) == 2 } == true
            openChatMenu()
            if (second) ((panelBox.getChildAt(0) as? ViewGroup)?.getChildAt(2))?.requestFocus()
        }
        safeAreas()
        changed(s)
    }

    /**
     * A key the room has a say in, asked before the player's own handling. Null: the player handles it as usual; true: done;
     * false: it goes straight to the focused view (a panel's button, or the host's Continue Without), past the player's own keys.
     */
    fun key(e: KeyEvent, shown: Boolean): Boolean? {
        val code = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PAUSE)
            return if (e.repeatCount > 0 && (asking || waitUp)) true else null // held over a question or a pill up top: once
        if (code == KeyEvent.KEYCODE_MEDIA_STOP && (inRoom || askKey == ASK_CLOSED)) {
            // Stop: silent and out at once, on the first press, whatever is up and whether or not the room answers.
            if (down && e.repeatCount == 0) { dropCard(); exitPlayer(); actions?.leave() }
            return true
        }
        if (asking) {
            if (code != KeyEvent.KEYCODE_BACK) return false
            if (down) { if (e.repeatCount == 0) askArmed = true; return true }
            if (!askArmed || e.isCanceled) { askArmed = false; return true } // a release whose press was not on this question
            askArmed = false
            val then = askBack
            if (askKey == ASK_CLOSED) answered = ASK_CLOSED
            then?.invoke()
            closeAsk(back = true)
            return true
        }
        // The host's Continue Without has the remote: OK presses it, unless that OK went down before it came (every other key
        // is the player's, as with nothing up).
        if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) && (waitPill?.isFocused == true || linkFocused()))
            return e.downTime < waitFocusAt
        // Exit and Continue Alone have the remote: Left and Right between them, Up and Down stay on them.
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_UP ||
                code == KeyEvent.KEYCODE_DPAD_DOWN) && linkFocused()) return false
        // The Story So Far up over the bare picture: OK, Back and Down close it, and only that (OK never pauses the room, Down
        // brings no controls). The key's repeats and release do nothing more; a fresh press is a new key (its release may never come).
        if (code == storyKey) { if (down && e.repeatCount == 0) storyKey = 0 else { if (!down) storyKey = 0; return true } }
        if (down && e.repeatCount == 0 && !shown && !open && storyShown != null && !storyAside && (code == KeyEvent.KEYCODE_DPAD_CENTER ||
                code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            storyKey = code
            closeStory(Screen.PAGE_MS)
            sync()
            return true
        }
        if (open) {
            if (panel == RoomButton.REACT) armIdle() // any key keeps the tray alone up a while longer
            if (code != KeyEvent.KEYCODE_BACK) return false
            if (!down) { if (panel == RoomButton.REACT && trayAlone) closeAlone() else back() }
            return true
        }
        // A guest's seek keys over the picture (owner 2026-12-19): the timeline alone, no buttons and no focus ([seekBar]), and the
        // notice that only the host moves the movie. With the controls up, Left and Right are the row's.
        val seek = code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND ||
            !shown && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)
        if (guest && seek) {
            if (down && e.repeatCount == 0) { say(NoticeKind.ONLY_HOST); if (!shown) seekBar() }
            return true
        }
        return null
    }

    // ------------------------------------------------------------------ Chat Position (owner 2026-12-17)

    /**
     * The chat window (and its shade) in [corner], 56 px in from its two edges; at the top, under the top centre's pill row and 24
     * px clear of it. With the chat on the right the corner faces mirror to the top left, just under the player's "Ends at" line
     * (always, so they never move when the controls come). Laid out once per pick, never animated.
     */
    private fun placeCorner() {
        val side = if (corner.right) Gravity.RIGHT else Gravity.LEFT
        (chatWindow.layoutParams as LayoutParams).apply {
            gravity = side or if (corner.top) Gravity.TOP else Gravity.BOTTOM
            // The window reaches CHAT_PAD past the words' far side and floor (their shadows): on the right that pad is outside.
            leftMargin = if (corner.right) 0 else half(CHAT_START)
            rightMargin = if (corner.right) half(CHAT_START + 3) - screen.dp(CHAT_PAD) else 0 // the words 56 px from the right
            topMargin = if (corner.top) screen.dp(CHAT_TOP) else 0
            bottomMargin = 0 // [showChat] sets the floor at the bottom
            chatWindow.layoutParams = this
        }
        (chatShade.layoutParams as LayoutParams).apply {
            gravity = side or if (corner.top) Gravity.TOP else Gravity.BOTTOM
            // At the top the window starts CHAT_TOP down, not CHAT_FLOOR up: the shade is longer by the difference, so the words
            // sit as deep in it as at the bottom.
            height = screen.dp(SHADE_H + if (corner.top) CHAT_TOP - CHAT_FLOOR else 0)
            chatShade.layoutParams = this
        }
        chatShade.scaleX = if (corner.right) -1f else 1f // drawn from the bottom left: mirrored into its corner
        chatShade.scaleY = if (corner.top) -1f else 1f
        (stackBox.layoutParams as LayoutParams).apply {
            gravity = Gravity.TOP or if (corner.right) Gravity.LEFT else Gravity.RIGHT
            leftMargin = if (corner.right) screen.dp(26) else 0; rightMargin = if (corner.right) 0 else screen.dp(26)
            topMargin = screen.dp(if (corner.right) FACES_UNDER_ENDS else 26) // the faces' discs 56 px from the top and the side
            stackBox.layoutParams = this
        }
        stackBox.gravity = if (corner.right) Gravity.LEFT else Gravity.RIGHT
    }

    /** A pick in Chat Position: kept, laid out at once, and the subtitles told (beside the chat, or full width at the top). */
    fun pickCorner(to: ChatCorner) {
        if (to == corner) return
        corner = to
        Settings.setChatPosition(screen, to.key)
        placeCorner()
        val s = drawn ?: return
        changed(s) // the subtitles' padding first, so they are measured where they now are
        measureSubtitles(); showChat(); safeAreas()
    }

    // ------------------------------------------------------------------ the corner

    private val faces = FaceStack(screen)
    private val together = note()
    private val offNote = note()
    /** A join or a leave, or the stack's first showing: every face is lit for [NOTICE_MS]. */
    private var joinedLately = false
    private val joinedOff = Runnable { joinedLately = false; drawn?.let { wake(it) } }
    /** The faces' one fade (Ash): each from its calmFrom to its calmTo; nothing runs at rest. */
    private val calmer = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = Screen.IDLE_MS
        interpolator = Screen.EASE_OUT
        addUpdateListener {
            val t = it.animatedFraction // the primitive fraction: no boxed Float a frame
            // The end lands exactly on calmTo, so a face can never stay a hair short of rest (lit, and out of order) for good.
            for (i in 0 until faces.childCount) (faces.getChildAt(i) as RoomFace).run {
                calm = if (t >= 1f) calmTo else calmFrom + (calmTo - calmFrom) * t
            }
        }
    }

    private fun note() = label("", Screen.LABEL_SP, bold = true).apply {
        background = screen.rounded(SHADE, 10)
        setPadding(screen.dp(8), screen.dp(3), screen.dp(8), screen.dp(3))
        visibility = GONE
    }

    init {
        stackBox.addView(faces, LinearLayout.LayoutParams(-2, -2))
        stackBox.addView(together, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(5) })
        stackBox.addView(offNote, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(5) })
    }

    /** A person's face in the corner (and on the wait alert): their circle with a dark rim, so the overlapping ones stay apart. */
    private fun cornerFace(seat: Seat? = null, ring: Ring = Ring.NONE) = face(seat, ring).apply {
        background = InsetDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xB30E0C0A.toInt()) }, 1)
    }

    private var offKey: String? = null

    private fun stack(s: RoomPlay) {
        if (s.alone || s.closed || departed) { // Room Closed, or leaving: nobody is in it any more; the faces go, and with them any turning ring
            stackBox.visibility = GONE
            faces.removeAllViews()
            return
        }
        // People shows the faces itself: none ghosting under it (on the right, where it opens; on the left they stay).
        stackBox.visibility = if (panel == RoomButton.PEOPLE && !corner.right) INVISIBLE else VISIBLE
        if (faces.childCount != s.viewers.size) { joinedLately = true; removeCallbacks(joinedOff); postDelayed(joinedOff, NOTICE_MS) }
        while (faces.childCount > s.viewers.size) faces.removeViewAt(faces.childCount - 1)
        while (faces.childCount < s.viewers.size) faces.addView(cornerFace(), LinearLayout.LayoutParams(screen.dp(26), screen.dp(26))
            .apply { if (faces.childCount > 0) marginStart = -screen.dp(6) })
        s.viewers.forEachIndexed { i, v ->
            (faces.getChildAt(i) as RoomFace).apply {
                letter = v.seat.name.take(1).uppercase(); color = v.seat.color
                ring = when (v.presence) { Presence.WATCHING, Presence.WAITING -> Ring.NONE; Presence.RECONNECTING -> Ring.AWAY; else -> Ring.CHECKING }
                background.alpha = if (ring == Ring.AWAY) 0 else 255 // an away face is see-through (38%): no dark backing under it
            }
        }
        faces.restack() // an away face's neighbours are cut by its whole circle
        val shown = controlsShown()
        val off = s.off
        // The wait alert, this TV's connection pill or the Catching Up notice says it: no note under the faces meanwhile (a paused
        // wait has none). Any Catching Up notice will do: the pill then says "Catching Up" whoever it names; and once the pill has
        // said it, the chip stays away until that catch-up ends, so it never pops up as the pill goes (exp12 TV check).
        // A catch-up still on 2 s after the pill has gone gets its chip back (fixes-tv-main N2), with no flash in between.
        if (off?.presence != Presence.CATCHING_UP) { catchingTold = null; catchingBack = false; removeCallbacks(chipBack) }
        val waiting = (s.hold != null && !s.hold.paused) || s.link != null ||
            (off?.presence == Presence.CATCHING_UP && (timed?.kind == NoticeKind.CATCHING_UP || off.seat.id == catchingTold && !catchingBack))
        // "Watch Party · 4" with the controls, whenever no chip is under the faces (a wait's included); whoever is held up in its
        // place, controls or not.
        together.visibility = if (shown && (off == null || waiting)) VISIBLE else GONE
        together.text = screen.getString(R.string.rp_watching_n, s.viewers.size)
        offNote.visibility = if (off == null || waiting) GONE else VISIBLE
        // Built only when the chip changes: its face is a view of its own, and a render runs on every press and tick.
        val key = if (off == null || waiting) null else "${off.seat.id}/${off.seat.name}/${off.seat.color}/${off.presence}"
        if (key != null && key != offKey) presenceWords(off!!).let { t ->
            // Someone else's: their face (20 dp) in place of the name, flush with the chip's end it sits at.
            val at = facesAt(t)
            offNote.setPaddingRelative(screen.dp(if (at == true) 0 else 8), screen.dp(if (t is Spanned) 0 else 3),
                screen.dp(if (at == false) 0 else 8), screen.dp(if (t is Spanned) 0 else 3))
            offNote.text = t
        }
        offKey = key
    }

    /**
     * Ash: at rest every face is grey and half see-through. All are lit with the controls, a wait, or a join or leave; otherwise
     * only whoever is having trouble (buffering, catching up, reconnecting) or is named by the pill at the top. One fade to it.
     */
    private fun wake(s: RoomPlay) {
        val all = controlsShown() || (s.hold != null && !s.hold.paused) || s.link != null || joinedLately
        val named = if (departed) null else timed.let { t -> if (t != null) t.who else s.hostAway?.who ?: s.pausedBy?.who } // as top() names them
        var moved = false
        for (i in 0 until minOf(faces.childCount, s.viewers.size)) {
            val v = s.viewers[i]
            val lit = all || v.presence == Presence.BUFFERING || v.presence == Presence.CATCHING_UP || v.presence == Presence.RECONNECTING ||
                v.seat.id == named?.id
            val to = if (lit) 0f else 1f
            val face = faces.getChildAt(i) as RoomFace
            if (face.calmTo != to) { face.calmTo = to; moved = true }
        }
        if (!moved) return
        val fade = animationsOn() && isAttachedToWindow
        calmer.cancel()
        for (i in 0 until faces.childCount) (faces.getChildAt(i) as RoomFace).run { calmFrom = calm; if (!fade) calm = calmTo }
        if (fade) calmer.start()
    }

    private fun presenceWords(v: Viewer): CharSequence {
        val you = v.seat.you
        val them = listOf(v.seat)
        return when (v.presence) {
            Presence.BUFFERING -> if (you) screen.getString(R.string.rp_buffering) else faces(R.string.rp_name_buffering, them, 20)
            Presence.CATCHING_UP -> if (you) screen.getString(R.string.rp_catching_up) else faces(R.string.rp_name_catching_up, them, 20)
            else -> if (you) screen.getString(R.string.room_reconnecting) else faces(R.string.rp_name_reconnecting, them, 20)
        }
    }

    // ------------------------------------------------------------------ the top centre (round 8)

    // One statement pill, a single view whose words change in place (a notice, the wait, this TV's connection, the pause), and
    // beside it the choices its ongoing state offers (Continue Without; Exit and Continue Alone), Skip Intro's own button. A
    // notice takes the pill for its time and the ongoing state comes back after it; the choices stay throughout.

    private var noticeSerial = Long.MIN_VALUE
    /** Whose catch-up a Catching Up pill has said: their chip under the faces stays away until it ends, or [CHIP_BACK_MS] after
     *  the pill has gone ([catchingBack]). */
    private var catchingTold: String? = null
    private var catchingBack = false
    private val chipBack = Runnable { if (catchingTold != null) { catchingBack = true; drawn?.let { stack(it); changed(it) } } }
    private var localSerial = 0L
    private var timed: RoomNotice? = null
    private val noticeOff = Runnable { timed = null; showNotice(); drawn?.let { wake(it) } }

    private fun notice(s: RoomPlay) {
        val n = s.notice
        if (n != null && n.serial != noticeSerial) {
            noticeSerial = n.serial
            if (n.kind == NoticeKind.TRACK_MISSING) trackDue = !trackSeen else arm(n) // the card waits its turn (cards), once
        }
        top(s)
    }

    /** A notice this TV gives itself ("Only the host can move the movie."): pressed again, the same one just stays longer. */
    fun say(kind: NoticeKind) {
        val now = timed
        arm(if (now != null && now.serial < 0 && now.kind == kind) now else RoomNotice(--localSerial, kind))
        showNotice()
        drawn?.let { wake(it) }
    }

    private fun arm(n: RoomNotice) {
        timed = n
        removeCallbacks(noticeOff)
        postDelayed(noticeOff, if (n.kind == NoticeKind.ONLY_HOST) NOTICE_LONG_MS else NOTICE_MS)
    }

    /** The pill came or went: the chip under the faces ([stack]) and top-placed subtitles ([topClear]) follow. */
    private fun showNotice() { drawn?.let { top(it); stack(it); changed(it) } }

    /**
     * The lowest point, in this layer's px, of what the room shows across the top: the pill row (and its choices) while it is up, and
     * the chip under the faces; 0 with neither (the faces at rest don't count). Subtitles the film places at the top go below it.
     */
    fun topClear(): Int {
        var y = if (waitUp) (waitRow.layoutParams as LayoutParams).let { it.topMargin + it.height } else 0
        if (stackBox.visibility == VISIBLE && offNote.visibility == VISIBLE) {
            if (stackBox.isLayoutRequested || stackBox.measuredHeight == 0) stackBox.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            y = maxOf(y, (stackBox.layoutParams as LayoutParams).topMargin + stackBox.measuredHeight)
        }
        return y
    }

    /** What the pill says: [key] tells one content from another (a count alone changes in place, [count]). Its [look] (the
     *  words with their faces, and the paddings) is made only when it is drawn, not on every render that keeps the same key. */
    private class Said(val key: String, val sub: CharSequence? = null, val count: Boolean = false, make: () -> Look) {
        val look by lazy(LazyThreadSafetyMode.NONE, make)
    }
    private class Look(val words: CharSequence, val startDp: Int, val endDp: Int, val lead: (() -> View)? = null)

    // The pill: its glass and paddings stay; its content fades out and in around a swap.
    private val statement = LinearLayout(screen).apply { gravity = Gravity.CENTER_VERTICAL; background = pillSurface() }
    private val content = LinearLayout(screen).apply { gravity = Gravity.CENTER_VERTICAL }
    private var said: Said? = null // the latest content wanted
    private var saidKey: String? = null // the content drawn
    private var saidSub: TextView? = null
    private var swapping = false
    private var choiceKey: String? = null

    init {
        statement.addView(content, LinearLayout.LayoutParams(-2, -1))
        waitRow.addView(statement, LinearLayout.LayoutParams(-2, -1))
    }

    private fun top(s: RoomPlay) {
        // The ongoing state: this TV's connection, else the wait (none while paused: "Paused by" says it).
        val link = if (s.link != null && !s.alone && !s.closed && !departed) s.link else null
        val h = s.hold?.takeIf { link == null && !it.paused && !s.alone && !departed }
        val who = h?.let { listOf(it.who) + s.viewers.filter { v -> v.presence == Presence.BUFFERING && !v.seat.you && v.seat.id != it.who.id }.map { v -> v.seat } }
        val host = h != null && s.canSeek && !h.who.you
        if (h != null && host && (h.seconds != waitSeconds || choiceKey?.startsWith("wait") != true)) {
            // Stamped on each new second (or a new wait) only: a rebuild mid-second must not step the fill back.
            waitSeconds = h.seconds; waitTotal = h.total; waitAt = SystemClock.uptimeMillis()
        }
        val t = if (departed) null else timed // leaving: nothing at the top while the room answers
        val away = if (t == null && !departed) s.hostAway else null
        val notice = t ?: away?.let { RoomNotice(0, NoticeKind.RECONNECTING, it.who) }
        val ongoing: Said? = when {
            link == Link.LOST -> Said("link/lost") {
                Look(screen.getString(R.string.rp_reconnecting_dots), 7, 17) {
                    // The spinner: the cards' own (a turning tungsten arc on a faint track), its ring 44 px across in a 26 dp place.
                    RoomFace(screen, bold, plain).apply { ringOnly = true; ring = Ring.CHECKING
                        layoutParams = LinearLayout.LayoutParams(screen.dp(23), screen.dp(23)).apply { marginStart = half(3); marginEnd = half(3 + 9) } }
                }
            }
            link == Link.FAILED -> Said("link/failed") { Look(screen.getString(R.string.rp_conn_failed), 17, 17) }
            h != null -> Said("wait/${h.who.you}/${who!!.joinToString { it.id + "=" + it.name }}") {
                val words: CharSequence = if (h.who.you) screen.getString(R.string.rp_buffering) else faces(R.string.rp_waiting_for, who)
                val at = facesAt(words) // 7 dp on the side the faces end, 17 dp where words do
                Look(words, if (at == true) 7 else 17, if (at == false) 7 else 17)
            }
            else -> null
        }
        val paused = notice == null && ongoing == null && !departed && s.pausedBy != null
        val shown = notice ?: if (paused) s.pausedBy?.let { RoomNotice(0, NoticeKind.PLAYING, it.who, it.atMs) } else null
        val moved = shown?.kind == NoticeKind.MOVED && controlsShown()
        val markWant = if (moved) "${shown!!.serial}/${shown.atMs}" else null
        if (markWant != markKey) { markKey = markWant; markBox.removeAllViews(); if (moved) mark(shown!!) }
        val next = if (shown != null) noticeSaid(s, shown, away, paused) else ongoing
        // The choices: what the ongoing state offers, whatever the pill says meanwhile.
        val choices = when { link == Link.FAILED -> "link/${s.canContinueAlone}"; host -> "wait"; else -> null }
        val up = next != null || choices != null
        if (choices != choiceKey) {
            choiceKey = choices
            dropChoices(now = up)
            when {
                link == Link.FAILED -> {
                    linkButton(R.string.key_exit, ::exit)
                    if (s.canContinueAlone) linkButton(R.string.rp_continue_alone, ::goAlone)
                    for (b in linkButtons) b.apply { // Left and Right between them, stopping at the ends; Up and Down stay
                        nextFocusLeftId = linkButtons.first().id; nextFocusRightId = linkButtons.last().id; nextFocusUpId = id; nextFocusDownId = id
                    }
                }
                host -> waitButton()
            }
        }
        if (next != null) {
            tell(next)
            if (shown?.kind == NoticeKind.CATCHING_UP) s.off?.takeIf { it.presence == Presence.CATCHING_UP }?.let {
                catchingTold = it.seat.id; catchingBack = false; removeCallbacks(chipBack)
            }
        }
        if (up != waitUp) moveWait(up)
        focusTop()
    }

    /** A notice's words: the notice in its time, else the host's absence (with its count), else the pause that is still on. */
    private fun noticeSaid(s: RoomPlay, shown: RoomNotice, away: HostAway?, paused: Boolean): Said {
        val who = shown.who
        val at = shown.atMs?.let { movieClock(it) }
        val count = away?.let { screen.resources.getQuantityString(R.plurals.rp_new_host_in, it.seconds, it.seconds) }
        // Paused during a wait, the pause's pill says what to do in place of the time.
        val sub = count ?: if (paused && s.hold != null) screen.getString(R.string.rp_press_play) else at.takeIf { paused || shown.kind == NoticeKind.CATCHING_UP }
        val key = if (away != null) "away/${away.who.id}/${away.left}"
            else "${shown.serial}/$paused/${shown.kind}/${who?.id}/${shown.atMs}/${paused && s.hold != null}"
        return Said(key, sub, count != null) { noticeLook(shown, away, paused, at, sub) }
    }

    private fun noticeLook(shown: RoomNotice, away: HostAway?, paused: Boolean, at: String?, sub: CharSequence?): Look {
        val who = shown.who
        val words: CharSequence = when {
            away != null -> faces(if (away.left) R.string.rp_host_left else R.string.rp_is_reconnecting, listOf(away.who))
            paused -> if (who!!.you) screen.getString(R.string.rp_paused_by, screen.getString(R.string.lbx_you)) else faces(R.string.rp_paused_by, listOf(who))
            shown.kind == NoticeKind.PLAYING -> screen.getString(R.string.rp_playing)
            shown.kind == NoticeKind.MOVED -> screen.getString(R.string.rp_moved_to, at.orEmpty())
            shown.kind == NoticeKind.ONLY_HOST -> screen.getString(R.string.rp_only_host)
            shown.kind == NoticeKind.STALE_SEEK -> screen.getString(R.string.rp_stale)
            shown.kind == NoticeKind.CATCHING_UP -> screen.getString(R.string.room_catching_up)
            shown.kind == NoticeKind.RECONNECTING -> faces(R.string.rp_is_reconnecting, listOf(who!!)) // the host's TV away (this TV's own: the link)
            shown.kind == NoticeKind.HOST_BACK -> if (who == null) screen.getString(R.string.rp_host_back, "") else faces(R.string.rp_host_back, listOf(who))
            shown.kind == NoticeKind.NEW_HOST -> if (who == null || who.you) screen.getString(R.string.rp_you_host) else screen.getString(R.string.rp_now_host, who.name)
            shown.kind == NoticeKind.BACK_IN_ROOM -> screen.getString(R.string.rp_back_in_room)
            else -> screen.getString(R.string.rp_alone)
        }
        // Words that carry the faces need no face before them (and "Paused by You" none at all): 7 dp on a side the faces end.
        val lead = who != null && words !is Spanned && !paused
        val at0 = facesAt(words)
        return Look(words, if (lead || at0 == true) 7 else 17, if (at0 == false && sub == null) 7 else 17,
            if (!lead) null else ({ face(who).apply { layoutParams = LinearLayout.LayoutParams(screen.dp(28), screen.dp(28)).apply { marginEnd = screen.dp(9) } } }))
    }

    /** The pill to [next]: the same content stays (a count changes in place); new content fades the old out (100 ms), the pill
     *  takes the new width, and it fades in (150 ms). Alpha only; at once with the row away, entering, or animations off. */
    private fun tell(next: Said) {
        if (next.key == said?.key && next.sub == said?.sub) return // nothing new: its words are not even made
        said = next
        if (next.key == saidKey && !swapping) { if (next.count) saidSub?.text = next.sub; return }
        if (next.key == saidKey) { // back to the words still fading out: they come back in place, no blink
            swapping = false
            content.animate().cancel()
            content.animate().alpha(1f).setDuration(SWAP_IN_MS)
            if (next.count) saidSub?.text = next.sub
            return
        }
        if (!waitUp || waitRow.visibility != VISIBLE || waitRow.alpha < 1f || !animationsOn()) {
            content.animate().cancel(); swapping = false; fill(next); content.alpha = 1f; return
        }
        if (swapping) return // the fade under way fills in the latest
        swapping = true
        content.animate().cancel()
        content.animate().alpha(0f).setDuration(SWAP_OUT_MS).withEndAction {
            swapping = false
            said?.let { fill(it) }
            content.animate().alpha(1f).setDuration(SWAP_IN_MS)
        }
    }

    private fun fill(next: Said) {
        saidKey = next.key
        saidSub = null
        content.removeAllViews()
        val look = next.look
        statement.setPaddingRelative(screen.dp(look.startDp), 0, screen.dp(look.endDp), 0)
        look.lead?.let { content.addView(it()) }
        content.addView(label("", Screen.SERIF_NAME, bold = true).apply { maxLines = 1; text = look.words })
        if (next.sub != null) content.addView(label(next.sub.toString(), Screen.SMALL).apply { fontFeatureSettings = "tnum"; if (next.count) saidSub = this },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(9) })
    }

    /** The top centre's glass: the one statement pill. */
    private fun pillSurface() = screen.rounded(0xE60E0C0A.toInt(), 20).apply { setStroke(screen.dp(1), Screen.GLASS_EDGE) }

    private var markKey: String? = null

    /** Who moved the movie, on the timeline, while the controls are up. */
    private fun mark(shown: RoomNotice) {
        val who = shown.who
        if (who != null && shown.atMs != null) {
            val x = timelineX(shown.atMs) ?: return
            val mark = LinearLayout(screen).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(face(who), LinearLayout.LayoutParams(screen.dp(28), screen.dp(28)))
                addView(label(screen.getString(R.string.rp_moved_here), Screen.LABEL_SP, bold = true).onArt(),
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(2) })
                addView(View(screen).apply { setBackgroundColor(Screen.TEXT) }, LinearLayout.LayoutParams(screen.dp(1), screen.dp(6)).apply { topMargin = screen.dp(2) })
            }
            markBox.addView(mark, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = screen.dp(DOCK_SEEK_BOTTOM + DOCK_SEEK_H / 2 + 2) })
            mark.measure(0, 0)
            mark.translationX = x - mark.measuredWidth / 2f
        }
    }

    /** Px the player's timeline is drawn lower (alone, on a guest's TV): who moved the movie stays on it. */
    var barDrop: Float
        get() = markBox.translationY
        set(value) { markBox.translationY = value }

    private fun TextView.onArt() = apply { setShadowLayer(screen.dp(4).toFloat(), screen.dp(1).toFloat(), screen.dp(1).toFloat(), 0xFF000000.toInt()) }

    // ------------------------------------------------------------------ the choices

    // For the host, Continue Without, whose own fill is the wait's countdown; once this TV has given up reconnecting, Exit and
    // Continue Alone with a still fill. Skip Intro's button (68 px, 12 dp corners, the tungsten edge, the white ring), apart from
    // the statement. The picture stays whole and every other key works.
    private var waitUp = false // the row is up (or on its way)
    private var waitPill: DrainButton? = null
    private var waitFocusAt = Long.MAX_VALUE // when a choice last took the remote
    private var waitSeconds = -1
    private var waitTotal = 10
    private var waitAt = 0L // when the room last counted a second
    private val waitClock = LoadingType.Readiness { waitGone() }
    private val linkButtons = ArrayList<DrainButton>(2)

    /** The share of the wait gone, smooth between the room's one-second counts and never past the next one. Read every frame. */
    private fun waitGone(): Float {
        if (waitTotal <= 0) return 1f
        val within = minOf((SystemClock.uptimeMillis() - waitAt) / 1000f, 1f)
        return ((waitTotal - waitSeconds + within) / waitTotal).coerceIn(0f, 1f)
    }

    /** A choice: Skip Intro's button, [first] 16 dp from the statement, 8 dp after another. */
    private fun choice(words: Int, clock: LoadingType.Readiness, first: Boolean) =
        DrainButton(screen, screen.getString(words), null, screen.heavyFace, screen.mediumFace, Screen.SMALL * 1.1f,
            Screen.BUTTON_H.toFloat(), 16f, clock).apply {
            id = View.generateViewId()
            focusRing = true // the white ring alone shows focus
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            waitRow.addView(this, LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(if (first) 16 else 8) })
        }

    private fun waitButton() {
        waitPill = choice(R.string.rp_continue_without, waitClock, true).apply {
            // Pressed once: the fill stops and it stays enabled, so it keeps the remote (a disabled view drops focus, and a second
            // OK would then pause the movie) until the room answers.
            setOnClickListener { if (running) { running = false; actions?.continueWithout() } }
        }
    }

    private fun linkButton(words: Int, then: () -> Unit) {
        linkButtons += choice(words, { 0f }, linkButtons.isEmpty()).apply {
            running = false // a still fill: nothing redraws
            // Pressed: both go still at once, so a second OK does nothing; leaving takes the row down.
            setOnClickListener { if (isEnabled) { for (o in linkButtons) o.isEnabled = false; then(); sync() } }
        }
    }

    /** The choices go out of the remote's way; off the row [now], or with it as it fades. */
    private fun dropChoices(now: Boolean) {
        waitPill?.apply { running = false; isEnabled = false; isFocusable = false }
        for (b in linkButtons) { b.isEnabled = false; b.isFocusable = false }
        waitPill = null
        linkButtons.clear()
        if (now) while (waitRow.childCount > 1) waitRow.removeViewAt(waitRow.childCount - 1)
    }

    private fun linkFocused(): Boolean {
        for (b in linkButtons) if (b.isFocused) return true
        return false
    }

    /** The row comes down into place as a notice always has (or goes the way it came). Translations and fades only, from
     *  wherever it is; instant with animations off. */
    private fun moveWait(come: Boolean) {
        val rise = -screen.dp(6).toFloat()
        // Back before its fade ended with no choice now: the old one, already dead, would stay beside the pill.
        if (come && !waitUp && choiceKey == null) while (waitRow.childCount > 1) waitRow.removeViewAt(waitRow.childCount - 1)
        waitUp = come
        // The card steps aside for the row and back when it goes (a pill timing out draws nothing else): after this pass.
        if (storyShown != null) { removeCallbacks(storyTick); post(storyTick) }
        if (come && waitRow.visibility == GONE) { waitRow.visibility = VISIBLE; waitRow.alpha = 0f; waitRow.translationY = rise }
        with(screen) {
            val go = waitRow.enter(Screen.FOCUS_MS).alpha(if (come) 1f else 0f).translationY(if (come) 0f else rise)
            if (!come) go.withEndAction {
                if (waitUp) return@withEndAction // a new one came meanwhile
                waitRow.visibility = GONE
                while (waitRow.childCount > 1) waitRow.removeViewAt(waitRow.childCount - 1)
                content.removeAllViews(); saidKey = null; said = null; saidSub = null
                if (catchingTold != null && !catchingBack) { removeCallbacks(chipBack); postDelayed(chipBack, CHIP_BACK_MS) }
            }
        }
    }

    /** The host's Continue Without (or, Couldn't Reconnect, Continue Alone: Exit when it is the only one) takes the remote whenever
     *  nothing else wants it: not under the controls, a panel, a card or a question (there they are drawn at rest and the remote
     *  cannot land on them). Pressed, Continue Without keeps the remote until the room answers, so a second OK does nothing
     *  rather than pause the movie. A notice taking the pill moves nothing: the choices are not rebuilt. */
    private fun focusTop() {
        val target = waitPill ?: linkButtons.lastOrNull() ?: return
        val free = !controlsShown() && !open && !covered()
        waitPill?.isFocusable = free
        for (b in linkButtons) b.isFocusable = free
        if (free && !waitRow.hasFocus() && target.requestFocus()) waitFocusAt = SystemClock.uptimeMillis()
    }

    // ------------------------------------------------------------------ chat

    private val chatSeen = HashMap<Long, Long>() // line id -> when it arrived here; -1 for one that came while it could not be shown, WAITING
    private val rows = LinkedHashMap<Long, View>()
    private val chatTick = Runnable { showChat() }

    /** The player's: the cues up now, as the normal player has them, reach into the zone beside the chat (its edge + 32 dp)... */
    var subsTouch = false
    /** ...and where those cues' words start, their gap included (null: not known). */
    var touchTop: Int? = null
    // A line that comes while such a cue is up waits for it to end, until this at the latest; 0 with none waiting.
    private var holdTill = 0L
    // Until when the chat counts as up for the subtitles: MAX_VALUE while a line is up or waiting, then LIFT_HOLD_MS more.
    private var upTill = 0L

    /** A chat or reaction line is up or waiting, or went less than LIFT_HOLD_MS ago: the next cue goes beside it ([subsBesideChat]). */
    val chatUp get() = upTill > SystemClock.uptimeMillis()

    /** Typed lines can't show: also while the controls are up (reaction lines stay, above the timeline). */
    private fun chatHidden(s: RoomPlay) = s.alone || departed || s.hideChat || covered() || controlsShown() || chatBottom() == null || storyHolds()

    /** Reaction lines can't show (Hide Reactions is their own setting): they go, and presses meanwhile are not kept. */
    private fun rxHidden(s: RoomPlay) = s.alone || departed || s.hideReactions || covered() || chatBottom() == null || storyHolds()

    /** The chat stack's distance from the bottom: its usual place, or above the subtitles; null when they leave no room for it. */
    private fun chatBottom(): Int? {
        // At the top: shown unless the subtitles (a sign placed by the file) reach up into its window.
        if (corner.top) return if ((subTop ?: height) < screen.dp(CHAT_TOP + CHAT_WINDOW + CHAT_PAD)) null else screen.dp(CHAT_FLOOR)
        if (subsBesideChat(drawn, corner) != 0) return screen.dp(CHAT_FLOOR) // the subtitles go beside it: it keeps its corner ([liftChat])
        val top = subTop ?: return screen.dp(CHAT_FLOOR)
        if (top < height / 2) return null // subtitles high on the picture, or placed by the file: Q22, hidden rather than over them
        return maxOf(screen.dp(CHAT_FLOOR), height - (restTop ?: top) + screen.dp(CHAT_ABOVE))
    }

    /** The typed lines up now, oldest first (the window's height is the only cap: older ones scroll out of its top). */
    private fun liveTyped(s: RoomPlay, now: Long) =
        s.chat.filter { (chatSeen[it.id] ?: -1L).let { at -> at >= 0 && now - at < CHAT_MS } }

    private fun chat(s: RoomPlay) {
        val now = SystemClock.uptimeMillis()
        val hidden = chatHidden(s)
        // A sender's own TV does not show their own line (the phone does). With no line up and a cue up that reaches into the
        // chat's corner, it waits for that cue to end ([CHAT_WAIT_MS] at most), and the next cue goes beside it.
        for (line in s.chat) if (line.id !in chatSeen) {
            val shows = !hidden && !line.who.you
            val wait = shows && (holdTill > 0L || subsTouch && rows.isEmpty() && rx.isEmpty())
            if (wait && holdTill == 0L) holdTill = now + CHAT_WAIT_MS
            chatSeen[line.id] = if (wait) WAITING else if (shows) now else -1L
        }
        if (chatSeen.size > s.chat.size) chatSeen.keys.retainAll(s.chat.mapTo(HashSet()) { it.id })
        showChat()
    }

    private fun showChat() {
        val s = drawn ?: return
        val now = SystemClock.uptimeMillis()
        if (holdTill > 0L && WAITING !in chatSeen.values) holdTill = 0L // the lines that waited have left the room's list
        // The cue has ended, it is time, or a reaction line has raised the chat over it already: the lines waiting show now.
        if (holdTill > 0L && (!subsTouch || now >= holdTill || rx.isNotEmpty())) {
            holdTill = 0L
            for (e in chatSeen.entries) if (e.value == WAITING) e.setValue(now)
        }
        val typedOff = chatHidden(s)
        if (rxHidden(s)) dropRx()
        val live = liveTyped(s, now)
        chatBox.visibility = if (typedOff && rx.isEmpty() && rxFading.isEmpty()) INVISIBLE else VISIBLE
        // Clear of the subtitles: with them on, the stack sits 24 px over a one-line cue, raised while a taller one is up.
        // With them on there is no shade (it could only end in a band right under the newest line): the words take the
        // subtitles' own look instead, a tight dark shadow drawn twice ([chatLook]). With the controls up only reaction lines
        // show, above the timeline row.
        if (!corner.top) chatBottom()?.let { under ->
            // Over the timeline row only for a reaction line: no layout pass on each show and hide of the controls otherwise.
            val bottom = if (controlsShown() && (rx.isNotEmpty() || rxFading.isNotEmpty())) maxOf(under, screen.dp(CHAT_OVER_BAR)) else under
            val margin = bottom - screen.dp(CHAT_PAD) // the window reaches a little under the words' floor, for their shadows
            (chatWindow.layoutParams as LayoutParams).let { if (it.bottomMargin != margin) { it.bottomMargin = margin; chatWindow.layoutParams = it } }
        }
        val subs = subTop != null
        if (subs != chatSubs) { chatSubs = subs; for (row in rows.values) chatLook(row); for (l in rx) chatLook(l.row) }
        for (id in rows.keys.toList()) if (live.none { it.id == id }) rows.remove(id)?.let { row ->
            // Its 6 seconds are up, or the room's list (its newest three) has let it go: it fades out where it is, scrolling up with
            // the stack meanwhile. Never removed at once: a row added in the same pass slides in by its own height.
            fading += row; fadeOut(row)
        }
        // A reaction line goes 3 seconds after its last press, fading as a typed one does.
        for (i in rx.indices.reversed()) if (now - rx[i].last >= RX_MS) rx.removeAt(i).let { l -> rxFading += l; fadeOut(l.row) }
        live.forEachIndexed { i, line ->
            val row = rows.getOrPut(line.id) {
                chatRow(line).also {
                    chatLook(it)
                    if (!typedOff) joining += it // it joins at the bottom and the stack slides up by its height
                    chatBox.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(CHAT_GAP) })
                    it.alpha = 0f
                }
            }
            row.visibility = if (typedOff) GONE else VISIBLE
            val to = chatAlpha(live.size - 1 - i) // reaction lines are not counted and not dimmed
            if (row.alpha != to) with(screen) { row.enter().alpha(to) }
        }
        for (l in rx) if (l.row.alpha != 1f) with(screen) { l.row.enter().alpha(1f) }
        val shown = live.isNotEmpty() && !typedOff || rx.isNotEmpty()
        shade(if (!shown || subs || controlsShown()) 0f else 1f, chatBox.visibility == VISIBLE && !subs && !controlsShown())
        liftChat()
        upTill = if (live.isNotEmpty() && !typedOff || rx.isNotEmpty() || holdTill > 0L) Long.MAX_VALUE else if (upTill == Long.MAX_VALUE) now + LIFT_HOLD_MS else upTill
        removeCallbacks(chatTick)
        var next = if (holdTill > 0L) holdTill else Long.MAX_VALUE
        for (line in live) next = minOf(next, (chatSeen[line.id] ?: now) + CHAT_MS)
        for (l in rx) next = minOf(next, l.last + RX_MS)
        if (next != Long.MAX_VALUE) postDelayed(chatTick, (next - now).coerceAtLeast(0L))
    }

    // ------------------------------------------------------------------ the chat's window: slide and prune

    // A new row joins at the bottom and the stack slides up by its height: one animator on one float, retargeted from wherever the
    // stack is; nothing runs at rest. Rows that have scrolled out of the window's top go once it is still.
    private val joining = ArrayList<View>(4) // rows added since the stack's last layout
    private var slideFrom = 0f
    private var retarget = false
    private val pruneTask = Runnable { prune() }
    private val slide = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = CHAT_SLIDE_MS
        interpolator = android.view.animation.DecelerateInterpolator(1.5f)
        addUpdateListener { a -> chatBox.translationY = slideFrom * (1f - a.animatedFraction) }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) { if (!retarget) prune() }
        })
    }

    private fun slideBy(dy: Float) {
        if (!animationsOn()) { chatBox.translationY = 0f; return }
        slideFrom = chatBox.translationY + dy
        chatBox.translationY = slideFrom
        retarget = true; slide.cancel(); retarget = false
        slide.setCurrentFraction(0f) // from its start: a seek left from before (setCurrentPlayTime) would carry over into start()
        slide.start()
    }

    /** Rows wholly above the window's top are gone: a typed line for good, a reaction line back to the pool. Never mid-slide. */
    private fun prune() {
        if (slide.isRunning) return
        val top = -chatBox.top - chatBox.translationY // the window's top edge, in the stack's own coordinates
        for (i in chatBox.childCount - 1 downTo 0) {
            val v = chatBox.getChildAt(i)
            if (v.visibility == GONE || v.bottom > top) continue
            // A reaction line whose person is still pressing stays, out of sight above the window, until 3 s after their last
            // press: their presses go on its run rather than start a new line at the bottom each time (with four or more
            // pressing, that would scroll lines in and out at every press, each run back to one emoji).
            if (rx.any { it.row === v }) continue
            val l = rxFading.firstOrNull { it.row === v }
            if (l != null) { rxFading -= l; release(l); continue }
            val id = rows.entries.firstOrNull { it.value === v }?.key
            if (id != null) { rows.remove(id); chatSeen[id] = -1L }
            fading -= v
            v.animate().cancel()
            chatBox.removeView(v)
        }
    }

    /** One line: the sender's small face, their name in white, and what they said (two lines at most), on the picture. */
    private fun chatRow(line: ChatLine) = lineRow(line.who, screen.text(line.text, Screen.BODY, color = HomeStyle.WHITE, view = ChatText(screen))
        .apply { includeFontPadding = false; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }) // RoomWire.CHAT_MAX characters fit in 2 (chatAtTheLimit); the ellipsis a safety net

    /** A chat line's frame: the face, then the name over [body] (the words, or a reaction line's run of emoji). */
    private fun lineRow(who: Seat?, body: View) = LinearLayout(screen).apply {
        addView(face(who), LinearLayout.LayoutParams(screen.dp(18), screen.dp(18)))
        addView(LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL
            addView(screen.text(who?.name.orEmpty(), Screen.SMALL, bold = true, color = HomeStyle.WHITE, view = ChatText(screen))
                .apply { includeFontPadding = false; setSingleLine() })
            addView(body)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = screen.dp(6) })
    }

    private val fading = ArrayList<View>(8)
    private var chatSubs: Boolean? = null // the look the rows have: subtitles on or off

    /** A chat row's words: the usual soft shadow on the picture; with subtitles on, a tight one (2 px, 1 px down) drawn twice. */
    private fun chatLook(row: View) {
        val words = (row as ViewGroup).getChildAt(1) as ViewGroup
        for (i in 0 until words.childCount) (words.getChildAt(i) as? ChatText)?.apply {
            twice = subTop != null
            if (twice) setShadowLayer(screen.dp(1).toFloat(), 0f, screen.resources.displayMetrics.density / 2, 0xFF000000.toInt()) else onArt()
        }
    }

    // A cue of two or more lines raises the chat by just enough, without layout; it comes back down
    // LIFT_HOLD_MS after the last tall cue, so a run of them does not bob it up and down. At Bottom Right it also rises over what
    // is in that corner (Skip Intro, the open React tray), at once both ways; the one float is the higher of the two.
    private var liftTo = 0
    private var liftCue = 0 // the cue's part of [liftTo], held as above
    private val cornerBox = android.graphics.Rect()
    private var liftHeld = 0L // when a tall cue was last up (the hold counts from when it ends)
    private var liftWant = 0
    private var liftFrom = 0f
    private val liftBack = Runnable { liftChat() }
    private val lift = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = LIFT_MS
        addUpdateListener { a -> chatWindow.translationY = liftFrom + (-liftTo - liftFrom) * a.animatedFraction }
    }

    private fun liftChat() {
        if (chatBottom() == null) { // hidden for subtitles high on the picture: no raise, and none left over for when it shows again
            removeCallbacks(liftBack)
            lift.cancel()
            liftTo = 0; liftCue = 0; liftWant = 0; liftHeld = 0L
            chatWindow.translationY = 0f
            return
        }
        val beside = subsBesideChat(drawn, corner) != 0 // never at the top
        val rest = restTop.takeIf { !corner.top && !beside }; val now = nowTop // at the top: nothing to rise over
        // Beside them, it keeps its corner unless a cue up now (one that came with no chat up) reaches into it: then just over that
        // cue, as high as the chat ever rose over subtitles (their top in the lower half, [chatBottom]); a higher one, never.
        val floor = height - (chatWindow.layoutParams as LayoutParams).bottomMargin - screen.dp(CHAT_PAD)
        val over = touchTop.takeIf { beside && subsTouch && (rows.isNotEmpty() || rx.isNotEmpty()) }?.takeIf { it >= height / 2 }
        val want = if (rest != null && now != null) maxOf(0, rest - now) else if (over != null) maxOf(0, floor - over + screen.dp(CHAT_ABOVE)) else 0
        val at = SystemClock.uptimeMillis()
        if (want > 0 || liftWant > 0) liftHeld = at // a tall cue is up, or has just gone
        liftWant = want
        removeCallbacks(liftBack)
        val wait = liftHeld + LIFT_HOLD_MS - at
        if (want < liftCue && rest != null && wait > 0) postDelayed(liftBack, wait) // held up a little longer
        else liftCue = want
        val to = maxOf(liftCue, cornerRise())
        if (to == liftTo) return
        liftTo = to
        lift.cancel()
        if (animationsOn()) { liftFrom = chatWindow.translationY; lift.start() }
        else chatWindow.translationY = (-to).toFloat()
    }

    /** At Bottom Right, how far the chat's floor must rise to end [CHAT_OVER_CORNER] over the top of what is in that corner: the
     *  open React tray (its place, controls up or down) and Skip Intro while it shows (raised with the controls, or beside the
     *  tray). 0 elsewhere, and with nothing there. */
    private fun cornerRise(): Int {
        if (corner != ChatCorner.BOTTOM_RIGHT || height == 0) return 0
        var top = Int.MAX_VALUE
        val tray = trayAt(cornerBox)
        if (tray) top = cornerBox.top
        beside?.takeIf { it.visibility == VISIBLE && it.height > 0 }?.let { skip ->
            top = minOf(top, if (tray) cornerBox.centerY() - skip.height / 2 else skip.top - if (controlsShown()) screen.dp(SKIP_RAISE) else 0)
        }
        if (top == Int.MAX_VALUE) return 0
        val floor = height - (chatWindow.layoutParams as LayoutParams).bottomMargin - screen.dp(CHAT_PAD) // the words' floor at rest
        return maxOf(0, floor - (top - screen.dp(CHAT_OVER_CORNER)))
    }

    /** Skip Intro came or went, or moved (the player calls it): at Bottom Right the chat rises over it, or comes back down. */
    fun cornerMoved() { if (drawn != null) liftChat() }

    /** The shade comes in with the first line and fades out with the last one ([CHAT_FADE_MS]); hidden at once with the chat. */
    private fun shade(to: Float, shown: Boolean) {
        if (to != shadeTo) {
            shadeTo = to
            if (to == 1f) with(screen) { chatShade.enter().alpha(1f) }
            else chatShade.animate().alpha(0f).setDuration(CHAT_FADE_MS).withEndAction { if (shadeTo == 0f) chatShade.visibility = INVISIBLE }
        }
        chatShade.visibility = if (shown && (shadeTo == 1f || chatShade.alpha > 0f)) VISIBLE else INVISIBLE
    }

    private fun fadeOut(v: View) {
        v.animate().cancel()
        v.animate().alpha(0f).setDuration(CHAT_FADE_MS).withEndAction {
            fading -= v
            val l = rxFading.firstOrNull { it.row === v }
            if (l != null) { rxFading -= l; release(l) } else chatBox.removeView(v)
        }.start()
    }

    // ------------------------------------------------------------------ reactions: lines of the chat (owner 2026-12-17, option E)

    /** The six reactions' Apple artwork, loaded once and shared by every run (drawn one at a time, so one drawable each). */
    private val art by lazy { Array(REACTIONS.size) { screen.getDrawable(REACTIONS[it].first)!!.mutate() } } // its alpha is the run's own

    /** One person's reaction line while it shows: their face and name over the run of what they pressed. Pooled. */
    private inner class RxLine {
        val run = ReactionRun(screen, art, screen.heavyFace)
        // The emoji leaving the run's left end slides on past it and fades (the designer's fix 2), under the face, not cut.
        val row = lineRow(null, run.also { it.layoutParams = LinearLayout.LayoutParams(screen.dp(RUN_W), screen.dp(RUN_H)) })
            .apply { clipChildren = false; (getChildAt(1) as ViewGroup).clipChildren = false }
        var who = ""
        var last = 0L // when they last pressed

        fun bind(seat: Seat, now: Long) {
            who = seat.id; last = now
            ((row as ViewGroup).getChildAt(0) as RoomFace).apply { letter = seat.name.take(1).uppercase(); color = seat.color }
            (((row.getChildAt(1) as ViewGroup).getChildAt(0)) as TextView).text = seat.name
            run.clear()
        }
    }

    private val rx = ArrayList<RxLine>(6) // showing, oldest first
    private val rxFading = ArrayList<RxLine>(6)
    private val rxPool = ArrayList<RxLine>(6)
    private var reacted = Long.MIN_VALUE // the newest reaction already seen

    private fun reactions(s: RoomPlay) {
        var newest = reacted
        val off = rxHidden(s)
        if (off) dropRx()
        for (r in s.reactions) if (r.id > reacted) {
            if (r.id > newest) newest = r.id
            if (!off) press(r)
        }
        reacted = newest
    }

    /** A press: one more emoji on the end of the person's line, or a new line for them at the bottom of the window. */
    private fun press(r: Reaction) {
        val s = drawn ?: return
        val now = SystemClock.uptimeMillis()
        var line: RxLine? = null
        for (l in rx) if (l.who == r.who.id) line = l
        if (line == null) {
            line = (if (rxPool.isEmpty()) RxLine() else rxPool.removeAt(rxPool.size - 1)).also { l ->
                l.bind(r.who, now)
                rx += l
                chatLook(l.row)
                l.row.alpha = 0f
                joining += l.row
                chatBox.addView(l.row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(CHAT_GAP) })
            }
        }
        line.last = now
        line.run.press(r.emoji.coerceIn(0, REACTIONS.lastIndex), now)
    }

    /** A reaction line off the screen and back in the pool. */
    private fun release(l: RxLine) {
        l.row.animate().cancel()
        chatBox.removeView(l.row)
        l.run.clear()
        rxPool += l
    }

    /** Every reaction line goes at once (Hide Reactions, a menu over the picture, leaving). */
    private fun dropRx() {
        if (rx.isEmpty() && rxFading.isEmpty()) return
        for (l in rx) release(l)
        for (l in rxFading) release(l)
        rx.clear(); rxFading.clear()
    }

    // ------------------------------------------------------------------ the React tray

    private var trayAlone = false
    private var lastSent = 0 // the reaction this TV sent last: the tray opens on it
    private val trayIdle = Runnable { if (panel == RoomButton.REACT && trayAlone) closeAlone() }
    private val tiles = arrayOfNulls<View>(REACTIONS.size)
    private val tray by lazy {
        LinearLayout(screen).apply {
            background = screen.pickerSurface(18)
            setPadding(screen.dp(6), screen.dp(6), screen.dp(6), screen.dp(6))
            val white = screen.rounded(HomeStyle.WHITE, 12)
            REACTIONS.forEachIndexed { i, (image, word) ->
                val tile = FrameLayout(screen).apply {
                    id = View.generateViewId()
                    isFocusable = true
                    if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
                    contentDescription = screen.getString(word)
                    addView(ImageView(screen).apply { setImageResource(image) }, FrameLayout.LayoutParams(screen.dp(34), screen.dp(34), Gravity.CENTER))
                    // No words (owner 2026-12-17): the white tile alone shows the focus; the word is for TalkBack.
                    onFocusChangeListener = OnFocusChangeListener { _, has -> background = if (has) white else null }
                    // OK sends it and the tray stays for another; Down goes back to React (with the bar) or closes it (alone).
                    setOnClickListener {
                        lastSent = i
                        if (storyShown != null) { closeStory(Screen.PAGE_MS); sync() } // first, so its echo is not held back
                        actions?.react(i)
                    }
                    setOnKeyListener { _, code, e ->
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN) { if (trayAlone) closeAlone() else back() }; true }
                            KeyEvent.KEYCODE_DPAD_UP -> true
                            KeyEvent.KEYCODE_DPAD_LEFT -> i == 0 && (e.action != KeyEvent.ACTION_DOWN || beside?.let { it.isShown && it.requestFocus() } == true)
                            else -> false
                        }
                    }
                }
                tiles[i] = tile
                addView(tile, LinearLayout.LayoutParams(screen.dp(42), screen.dp(42)).apply { if (i > 0) marginStart = screen.dp(4) })
            }
            for (i in tiles.indices) tiles[i]!!.apply { // stops at the ends
                nextFocusLeftId = tiles[maxOf(i - 1, 0)]!!.id; nextFocusRightId = tiles[minOf(i + 1, tiles.lastIndex)]!!.id
            }
        }
    }

    /** Where the open React tray sits, in this layer's px (the player's screen's too), into [out]; false when it is closed.
     *  Skip Intro moves beside it. Its place, not where its rise is now. */
    fun trayAt(out: android.graphics.Rect): Boolean {
        if (panel != RoomButton.REACT || width == 0) return false
        if (tray.measuredWidth == 0) tray.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        out.right = width - screen.dp(Screen.PAD); out.left = out.right - tray.measuredWidth
        out.bottom = height - screen.dp(if (trayAlone) TRAY_ALONE else TRAY_WITH_BAR); out.top = out.bottom - tray.measuredHeight
        return true
    }

    /** The remote back on the open tray's first reaction (Right from Skip Intro beside it); false when it is closed. */
    fun focusTray(): Boolean {
        if (panel != RoomButton.REACT) return false
        tiles[0]!!.requestFocus()
        armIdle()
        return true
    }

    /** What the player keeps beside the open tray (Skip Intro): Left from the first reaction reaches it, and it holds the remote
     *  without closing the tray. */
    var beside: View? = null

    private fun armIdle() {
        removeCallbacks(trayIdle)
        if (trayAlone && panel == RoomButton.REACT) postDelayed(trayIdle, TRAY_IDLE_MS)
    }

    /**
     * React: the six reactions in a tray above the right-hand buttons, on the one sent last; OK sends and it stays. [alone]: Up over
     * the picture opened it with the controls down: it sits where the buttons would, and goes after [TRAY_IDLE_MS] without a key.
     */
    fun openTray(alone: Boolean): Boolean {
        if (!inRoom || departed) return false
        close()
        panel = RoomButton.REACT
        trayAlone = alone
        val bottom = screen.dp(if (alone) TRAY_ALONE else TRAY_WITH_BAR)
        panelBox.addView(tray, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { marginEnd = screen.dp(Screen.PAD); bottomMargin = bottom })
        tray.alpha = 0f; tray.translationY = screen.dp(9).toFloat(); with(screen) { tray.enter().alpha(1f).translationY(0f) }
        tiles[lastSent]!!.requestFocus()
        armIdle()
        sync()
        changed(drawn)
        return true
    }

    // ------------------------------------------------------------------ The Story So Far (design/recap-persist)

    // A late guest's recap stays into the film: the compact card in the top corner on the chat's side (52 px in: the faces' own
    // corner, mirrored), "OK to Close" on its heading. It fades by itself after 30 s of picture playing here; OK, Back or Down
    // close it, and a menu, Info, People, a Chat card, a question or a room card close it for good. It steps aside (alpha 0)
    // while the top centre's row would touch it. While it is up the chat waits: typed lines are kept and show when it goes,
    // reaction lines are not shown ([RoomSocial.safeAreas]). Alpha only: laid out once, when its words are set.
    private var story: RecapCard? = null
    private var storyShown: RoomRecap? = null // on screen (or stepped aside)
    private var storyDone: RoomRecap? = null // closed for good on this screen
    private var storyAside = false
    private var storyPlayed = 0L // ms of picture played with it up
    private var storySince = 0L // when the run under way began (uptime); 0: not counting
    private var storyKey = 0 // the key that closed it: its repeats and release do nothing more
    private var storyGoing = false // fading out after a close: the chat in a top corner (under it) waits for the fade's end
    private var ghost: RecapCard? = null // the lobby's card in its own place, fading out as this one fades in
    private val storyTick = Runnable { placeStory() }

    private fun same(a: RoomRecap?, b: RoomRecap?) = a != null && b != null && a.at == b.at && a.text == b.text

    /** The chat waits (lines kept, reactions not shown): the card is up, or still fading out over a top corner's chat. */
    private fun storyHolds() = storyShown != null || (storyGoing && corner.top)

    private fun story(s: RoomPlay) {
        val r = s.recap?.takeUnless { s.alone || s.closed || departed || same(it, storyDone) }
        if (r == null) { if (storyShown != null) dropStory(); return } // none, a new film, out of the room: gone at once
        // The missing-track card answers itself in a few seconds: the card stays under it (its 30 s wait, [storyClock]).
        val busy = (panel != null && panel != RoomButton.REACT) || (card != null && cardKey != TRACK) || asking || menus()
        if (!same(r, storyShown)) {
            if (storyShown != null) dropStory()
            if (busy) { storyDone = r; actions?.recapClosed(); return } // came while a menu or panel was open: not shown
            val v = story ?: RecapCard(screen, hint = true).also { story = it; addView(it, indexOfChild(waitRow)) }
            v.layoutParams = LayoutParams(RecapCard.width(screen), -2, Gravity.TOP or if (corner.right) Gravity.RIGHT else Gravity.LEFT).apply {
                val gap = RecapCard.gap(screen); topMargin = gap; leftMargin = gap; rightMargin = gap
            }
            v.bind(screen, r.text, r.at)
            v.visibility = VISIBLE; v.alpha = 0f
            storyShown = r; storyPlayed = 0L; storySince = 0L; storyAside = false; storyGoing = false
            fadeStory(v, 1f, Screen.PAGE_MS, if (r.handoff) LobbyActivity.LINEAR else LobbyActivity.SMOOTH) // a cross-fade: the two sum to 1
            if (r.handoff && animationsOn()) handoff(r) // the lobby's card fades out in its place as this one fades in
        }
        if (busy) { closeStory(Screen.PAGE_MS); return }
        placeStory()
    }

    /** The lobby's card, top right on the lobby's margins, over the player's first frame for the 300 ms this one fades in. */
    private fun handoff(r: RoomRecap) {
        val g = ghost ?: RecapCard(screen, hint = false).also { ghost = it; addView(it, indexOfChild(waitRow)) }
        g.layoutParams = LayoutParams(RecapCard.width(screen), -2, Gravity.TOP or Gravity.RIGHT).apply {
            topMargin = screen.dp(RecapCard.LOBBY_DP); rightMargin = screen.dp(RecapCard.LOBBY_DP)
        }
        g.bind(screen, r.text, r.at)
        g.visibility = VISIBLE; g.alpha = 1f
        g.animate().alpha(0f).setDuration(Screen.PAGE_MS).setInterpolator(LobbyActivity.LINEAR).withLayer()
            .withEndAction { g.visibility = GONE }.start()
    }

    /** Stepped aside while the top centre's row overlaps it (a short Paused by beside it keeps it), back when it goes; then
     *  the 30 s count. */
    private fun placeStory() {
        val v = story ?: return
        if (storyShown == null) return
        val edge = RecapCard.gap(screen) + RecapCard.width(screen) // the card's own far edge
        val aside = waitUp && waitRow.visibility == VISIBLE && waitRow.width > 0 &&
            if (corner.right) waitRow.right > width - edge else waitRow.left < edge
        if (aside != storyAside) { storyAside = aside; fadeStory(v, if (aside) 0f else 1f, Screen.PAGE_MS) }
        storyClock()
    }

    /** The 30 s: picture playing here, the card up and not aside, no track card over it, the link up. Counted in runs, so
     *  pauses hold it. */
    private fun storyClock() {
        removeCallbacks(storyTick)
        val now = SystemClock.uptimeMillis()
        if (storySince != 0L) { storyPlayed += now - storySince; storySince = 0L }
        if (storyShown == null) return
        if (storyPlayed >= STORY_MS) { closeStory(STORY_FADE_MS); sync(); return }
        if (!storyAside && card == null && drawn?.link == null && playing()) { storySince = now; postDelayed(storyTick, STORY_MS - storyPlayed) }
    }

    /** The picture started or stopped on this TV (the player says): the 30 s count follows. */
    fun picture() { if (storyShown != null) storyClock() }

    /** Closed for good on this TV: it fades out over [ms]. The chat comes back at once in a bottom corner, at the fade's end in
     *  a top one (it would rise through the card). */
    private fun closeStory(ms: Long) {
        val v = story ?: return
        storyDone = storyShown ?: return
        storyShown = null; storySince = 0L
        storyGoing = animationsOn()
        removeCallbacks(storyTick)
        fadeStory(v, 0f, ms) {
            if (storyShown == null) v.visibility = GONE
            if (storyGoing) { storyGoing = false; sync() }
        }
        actions?.recapClosed()
    }

    /** Gone at once (a new film, out of the room, the screen closing). */
    private fun dropStory() {
        storyShown = null; storySince = 0L; storyAside = false; storyGoing = false; storyKey = 0
        removeCallbacks(storyTick)
        for (v in arrayOf(story, ghost)) v?.run { animate().cancel(); alpha = 0f; visibility = GONE }
    }

    private fun fadeStory(v: View, to: Float, ms: Long, ease: TimeInterpolator = LobbyActivity.SMOOTH, end: (() -> Unit)? = null) {
        v.animate().cancel()
        if (!animationsOn()) { v.alpha = to; end?.invoke(); return }
        v.animate().alpha(to).setDuration(ms).setInterpolator(ease).withLayer().apply { if (end != null) withEndAction(end) }.start()
    }

    // ------------------------------------------------------------------ the panels

    private var panel: RoomButton? = null

    /** Chat: a small card over the Chat button, to pair a phone (or disconnect it) and to hide the chat lines on this TV. */
    fun openChatMenu() {
        val s = drawn ?: return
        if (s.alone || departed) return
        close()
        val paired = s.phonePaired
        chatShape = "$paired/${s.hideChat}"
        val pair = RoomPill(screen, screen.getString(if (paired) R.string.rp_disconnect_phone else R.string.rp_pair_phone), Screen.BUTTON_H, Screen.SMALL * 1.1f, 16)
            .apply { setOnClickListener { if (paired) askDisconnect() else if (!pairSent) { pairSent = true; actions?.pairPhone() } } }
        val hide = RoomPill(screen, screen.getString(if (s.hideChat) R.string.rp_show_chat else R.string.rp_hide_chat), Screen.BUTTON_H, Screen.SMALL * 1.1f, 16)
            .apply { setOnClickListener { back(); actions?.hideChat(!s.hideChat) } }
        // Chat Position: the four corners in the app's list, the current one ticked; a pick applies at once.
        val position = RoomPill(screen, screen.getString(R.string.rp_chat_position), Screen.BUTTON_H, Screen.SMALL * 1.1f, 16).apply {
            setOnClickListener {
                val corners = ChatCorner.entries
                screen.choose(screen.getString(R.string.rp_chat_position), corners.map { screen.getString(it.label) }, checked = corner.ordinal) { i ->
                    pickCorner(corners[i])
                }
            }
        }
        pair.id = View.generateViewId(); hide.id = View.generateViewId(); position.id = View.generateViewId()
        pair.nextFocusUpId = pair.id; pair.nextFocusDownId = hide.id; hide.nextFocusUpId = pair.id; hide.nextFocusDownId = position.id
        position.nextFocusUpId = hide.id; position.nextFocusDownId = position.id
        for (p in listOf(pair, hide, position)) { p.nextFocusLeftId = p.id; p.nextFocusRightId = p.id }
        val pills = maxOf(widthOf(pair), widthOf(hide), widthOf(position))
        val hint = label(screen.getString(if (paired) R.string.rp_type_on_phone else R.string.rp_pair_hint), Screen.SMALL).apply { gravity = Gravity.CENTER }
        screen.wrapTo(pills - screen.dp(8), listOf(hint)) // as wide as the widest pill, inside its margins
        val card = LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = screen.pickerSurface()
            setPadding(screen.dp(10), screen.dp(10), screen.dp(10), screen.dp(10))
            addView(hint,
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(4); marginEnd = screen.dp(4); topMargin = screen.dp(2); bottomMargin = screen.dp(4) })
            addView(pair, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(5) })
            addView(hide, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(5) })
            addView(position, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(5) })
        }
        // As wide as the widest pill (the pills fill it: a pill that fills its card does not widen it); centred over the Chat button,
        // whose centre is chatX px from the left (the middle until the player says). Measured once here, before it rises.
        card.minimumWidth = pills + screen.dp(20)
        card.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
        show(RoomButton.CHAT, card, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            bottomMargin = screen.dp(PANEL_BOTTOM)
            leftMargin = ((chatX ?: (width / 2f)) - card.measuredWidth / 2f).toInt().coerceAtLeast(0)
        })
        pair.requestFocus()
    }

    private var chatShape = ""
    /** Pair Phone was pressed and the room has not answered yet: pressed again, it waits. */
    private var pairSent = false

    /** Where the Chat button's centre is, in this layer's px; the player sets it when its buttons are laid out. */
    var chatX: Float? = null

    /** People: everyone in the room on the right, and the room's own buttons under them. The player's controls go. */
    fun openPeople() {
        val s = drawn ?: return
        if (s.alone || departed) return
        close()
        hideControls()
        val people = PeoplePanel(s)
        show(RoomButton.PEOPLE, people, LayoutParams(screen.dp(270), -2, Gravity.END).apply { // 540 px; as tall as its rows, at most to the margin
            topMargin = screen.dp(26); bottomMargin = screen.dp(27); marginEnd = screen.dp(26) // flush with the faces' corner
        })
        people.firstFocus()?.requestFocus()
    }

    // Give the lower captions their measured band. High/unknown cues must not collapse the scrollable roster.
    private fun fitPeople() {
        if (panel != RoomButton.PEOPLE) return
        val people = panelBox.getChildAt(0) ?: return
        val params = people.layoutParams as LayoutParams
        val margin = maxOf(screen.dp(27), height - maxOf(subTop ?: height, height / 2))
        if (params.bottomMargin == margin) return
        params.bottomMargin = margin
        people.layoutParams = params
    }

    private fun show(which: RoomButton, v: View, params: LayoutParams) {
        panel = which
        if (which == RoomButton.PEOPLE && !corner.right && stackBox.visibility == VISIBLE) stackBox.visibility = INVISIBLE
        panelBox.addView(v, params)
        v.alpha = 0f; v.translationY = screen.dp(if (which == RoomButton.PEOPLE) 0 else 9).toFloat()
        if (which == RoomButton.PEOPLE) v.translationX = screen.dp(20).toFloat()
        with(screen) { v.enter().alpha(1f).translationX(0f).translationY(0f) }
        sync()
    }

    /** Back: closes the open panel and puts the remote back on its button. True when there was one. */
    fun back(): Boolean {
        val which = panel ?: return false
        close()
        toButton(which)
        return true
    }

    private fun close() {
        val was = panel ?: return
        panel = null
        removeCallbacks(trayIdle)
        panelBox.removeAllViews()
        if (was == RoomButton.REACT) { changed(drawn); liftChat() } // the dock's React button lets go of its lit look; chat comes back down
        if (waitRow.visibility == INVISIBLE) waitRow.visibility = VISIBLE
        if (stackBox.visibility == INVISIBLE) stackBox.visibility = VISIBLE
    }

    /** The tray opened alone goes (Back, Down, its 4 s): a pass at once, so Continue Without (or a link button) takes the remote
     *  back now rather than on the room's next tick, when an OK in between would pause the movie. */
    private fun closeAlone() { close(); sync() }

    private fun doingWords(v: Viewer) = screen.getString(when (v.presence) {
        Presence.WAITING -> R.string.room_not_ready
        Presence.WATCHING -> R.string.rp_watching; Presence.BUFFERING -> R.string.rp_buffering
        Presence.CATCHING_UP -> R.string.rp_catching_up; Presence.RECONNECTING -> R.string.room_reconnecting
    })

    // ------------------------------------------------------------------ cards (slice 2's room cards, over the picture)

    private var card: Dialog? = null
    private var cardKey: String? = null
    /** A card is being opened: what its opening sets off (the controls going, another pass) must not open a second one. */
    private var building = false
    /** A card the room's state holds up (or Room Closed) that this TV has answered (a button, Back): not shown again until
     *  the state moves on, however long the room takes to say so. */
    private var answered: String? = null
    /** "Your preferred track isn't available." is owed: it waits for any other card or question to go, and stays owed until answered. */
    private var trackDue = false
    /** It was answered, or answered itself (Keep Current) after [TRACK_CARD_MS]: never again for this title in this room, for as
     *  long as this player screen (and so this layer) lasts; a new player screen (Lower Quality, a reopened source) starts afresh. */
    private var trackSeen = false
    private val trackKept = Runnable { if (cardKey == TRACK) card?.dismiss() }
    /** Its [TRACK_CARD_MS] are time on screen: what is left of them while something else (Reconnecting) hides it, and when it last came. */
    private var trackLeft = TRACK_CARD_MS
    private var trackUpAt = 0L
    private var pairingUp = false
    /** Exit or Continue Alone was chosen on Leave Room? while the connection was lost: until the room answers (or the connection
     *  comes back) nothing of the room's shows: no card, wait, line at the top, chat, reaction, corner or panel. */
    private var departed = false

    /**
     * The one way a room card opens: the card [make] builds, in place of any other, so only one is ever up. [key] names it, so
     * the same card is never built twice, even from inside its own opening. The remote's Play/Pause and Stop reach the player
     * from it as from the picture.
     */
    private fun showCard(key: String, make: () -> Dialog) {
        if (building || (key == cardKey && card != null)) return
        building = true
        val d: Dialog
        try {
            dropCard()
            if (controlsShown()) hideControls() // as drawn: the card over the picture, not over the controls
            d = make()
        } finally { building = false }
        card = d; cardKey = key
        d.setOnKeyListener { _, code, e -> mediaKey(code, e) }
        d.setOnDismissListener {
            if (card !== d) return@setOnDismissListener // the room took it down; nobody answered it
            card = null; cardKey = null
            if (key.startsWith(PAIR)) answered = key
            if (key == TRACK) { trackDue = false; trackSeen = true; removeCallbacks(trackKept) }
            sync()
        }
        sync()
    }

    /** Play/Pause and Stop while a card's window has the remote: the player's, once a press, as over the picture. */
    private fun mediaKey(code: Int, e: KeyEvent): Boolean = when (code) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> {
            if (e.repeatCount == 0) screen.dispatchKeyEvent(e)
            true
        }
        else -> false
    }

    private fun dropCard() {
        val d = card ?: return
        if (cardKey == TRACK) { trackLeft -= SystemClock.uptimeMillis() - trackUpAt; removeCallbacks(trackKept) } // hidden, not answered
        card = null; cardKey = null
        d.dismiss()
    }

    /**
     * The cards the room's state holds up, most pressing first: Room Closed (over everything), pairing a phone, then a missing
     * track (which also waits for a card the viewer opened). A question this TV asked (Leave Room?, End
     * Room) stays on top until it is answered; the card comes back after Stay if it is still meant.
     */
    private fun cards(s: RoomPlay) {
        if (s.closed) {
            if (askKey != ASK_CLOSED && answered != ASK_CLOSED) askClosed()
        } else {
            if (askKey == ASK_CLOSED) closeAsk()
            if (answered == ASK_CLOSED) answered = null
        }
        val pairing = s.pairing
        if (pairing != null) pairSent = false // the room answered Pair Phone
        val want = when {
            s.alone || s.closed || departed || s.link != null -> null // leaving, or out of the room (its pill says so): no card of the room's
            s.retry -> RETRY
            pairing != null -> "$PAIR${pairing.step}/${pairing.link}/${pairing.number}"
            trackDue -> TRACK
            else -> null
        }
        if (answered != null && answered != ASK_CLOSED && answered != want) answered = null // the room moved on
        val now = if (asking || want == answered) null else want
        val held = cardKey?.let { it.startsWith(PAIR) || it == TRACK || it == RETRY } == true
        if (held && now != cardKey) { dropCard(); sync() } // no longer meant, or a more pressing one is; what it covered comes back
        val wasPairing = pairingUp
        pairingUp = pairing != null
        if (wasPairing && pairing == null && s.phonePaired && panel == RoomButton.CHAT) back() // paired: the Chat card has said its piece
        if (now == null || now == cardKey || (now == TRACK && card != null)) return
        if (now == TRACK && trackLeft < TRACK_CARD_MIN_MS) { trackDue = false; trackSeen = true; return } // its time was all but up: kept
        showCard(now) {
            when {
                now == RETRY -> screen.roomCard(screen.getString(R.string.room_file_unavailable), back = ::askLeave,
                    buttons = arrayOf(screen.getString(R.string.action_try_again) to { bridge?.retry() },
                        screen.getString(R.string.room_leave) to ::askLeave))
                pairing != null && now.startsWith(PAIR) -> pairCard(pairing)
                else -> trackCard()
            }
        }
        if (now == TRACK && cardKey == TRACK) { trackUpAt = SystemClock.uptimeMillis(); removeCallbacks(trackKept); postDelayed(trackKept, trackLeft) } // the room plays on
    }

    /** Room Closed: Exit (also Back) or Continue Alone, over the whole picture. */
    private fun askClosed() = ask(ASK_CLOSED, screen.getString(R.string.rp_room_closed), screen.getString(R.string.rp_host_ended), ::exit,
        screen.getString(R.string.key_exit) to ::exit, screen.getString(R.string.rp_continue_alone) to ::goAlone)

    /** A card or question that no longer means what it says goes: a person's menu or Remove for someone who left, a menu whose
     *  choices changed (muted, or this TV no longer the host), Remove and End for Everyone once this TV is not the host. */
    private fun stillMeant(s: RoomPlay) {
        val k = cardKey
        if (k != null && k.startsWith("person/") && personKey(s, k.removePrefix("person/").substringBefore('|')) != k) dropCard()
        if (k != null && k.startsWith("remove/") && (!s.canSeek || s.viewers.none { it.seat.id == k.removePrefix("remove/") })) dropCard()
        if (askKey == ASK_LEAVE && leaveShape(s) != leaveAsked) askLeave() // asked again as it now is (no longer host, or now alone)
    }

    private fun personKey(s: RoomPlay, id: String): String? =
        if (s.viewers.none { it.seat.id == id }) null else "person/$id|${id in s.muted}|${s.canSeek}"

    private fun here(seat: Seat) = drawn?.viewers?.any { it.seat.id == seat.id } == true

    /** The two ways out of the room this TV chooses (Leave Room?, Couldn't Reconnect, Room Closed): from here until the room
     *  answers or the connection comes back, nothing of the room's shows ([departed]). */
    private fun exit() { departed = true; actions?.leave(); exitPlayer() }

    private fun goAlone() { departed = true; actions?.continueAlone() }

    /** Scan to Pair, Check the Number, Pairing Expired: the phone card over the Chat card. Back is Cancel. A link the QR can't
     *  hold shows Pairing Expired, so Try Again asks the room for a new one. */
    private fun pairCard(p: Pairing): Dialog {
        val cancel: Pair<String, (() -> Unit)?> = screen.getString(R.string.action_cancel) to null
        val code = if (p.step == PairStep.SCAN) try { trimmed(qr(p.link, screen.dp(164))) } catch (e: IllegalArgumentException) { null } else null
        return when {
            code != null -> phoneCard(R.string.rp_scan_to_pair, R.string.rp_pair_own, ImageView(screen).apply {
                background = screen.rounded(Screen.TEXT, 12)
                setPadding(screen.dp(8), screen.dp(8), screen.dp(8), screen.dp(8))
                setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, code).apply { isFilterBitmap = false })
            }, screen.dp(180), cancel)
            p.step == PairStep.CHECK -> phoneCard(R.string.rp_check_number, R.string.rp_same_number,
                label(p.number.toCharArray().joinToString(" "), Screen.CODE, bold = true).apply { fontFeatureSettings = "tnum"; letterSpacing = 0.08f }, -2,
                cancel, screen.getString(R.string.rp_pair) to { actions?.pairYes(); Unit })
            else -> phoneCard(R.string.rp_pair_expired, R.string.rp_code_expired, null, 0,
                screen.getString(R.string.action_try_again) to { actions?.pairPhone(); Unit }, cancel)
        }
    }

    /** [code] with its quiet zone cut to one module: the white tile around it is the rest, so the code fills the tile as drawn. */
    private fun trimmed(code: Bitmap): Bitmap {
        val light = code.getPixel(0, 0)
        var q = 0
        while (q < code.width / 2 && code.getPixel(q, q) == light) q++ // the top-left finder's corner: 4 modules in
        val cut = q * 3 / 4
        return if (cut <= 0) code else Bitmap.createBitmap(code, cut, cut, code.width - 2 * cut, code.height - 2 * cut)
    }

    /** The phone card: as wide as its title, code or buttons, with smaller words, and what to scan or compare in the middle. A button with no
     *  action is Cancel (as Back). Pair and Try Again are sent once: the card waits for the room's answer, Cancel still works. */
    private fun phoneCard(title: Int, body: Int, middle: View?, middleW: Int, vararg buttons: Pair<String, (() -> Unit)?>): Dialog {
        val d = Dialog(screen)
        var sent = false
        val pills = buttons.map { (words, go) -> RoomPill(screen, words, Screen.BUTTON_H, Screen.SMALL * 1.1f, 16).apply {
            setOnClickListener { if (go == null) d.cancel() else if (!sent) { sent = true; go() } }
        } }
        val box = LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = screen.pickerSurface()
            setPadding(screen.dp(32), half(47), screen.dp(32), screen.dp(18)) // 23.5: the sheet's 52 px from the card's top to the title's
            val head = label(screen.getString(title), Screen.SERIF_NAME, bold = true).also { addView(it, LinearLayout.LayoutParams(-2, -2)) }
            val said = label(screen.getString(body), Screen.SMALL).apply { gravity = Gravity.CENTER_HORIZONTAL }.also { addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(6) }) }
            if (middle != null) addView(middle, LinearLayout.LayoutParams(middleW, middleW.takeIf { it > 0 } ?: -2).apply { topMargin = if (middleW > 0) screen.dp(15) else half(21) }) // the digits as low as drawn
            val row = LinearLayout(screen).apply {
                pills.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = screen.dp(8) }) }
            }
            addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(if (middle == null) 17 else 16) })
            screen.wrapTo(maxOf(widthOf(head), widthOf(row), if (middleW > 0) middleW else middle?.let(::widthOf) ?: 0), listOf(said))
        }
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(box)
        d.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setDimAmount(0.6f) }
        screen.fitCard(d, box) // as wide as its words measure: a wrap-width window starts at the TV's dialog width and broke them
        d.setOnCancelListener { actions?.pairCancel() }
        d.show()
        pills.firstOrNull()?.requestFocus()
        return d
    }

    /** [n] half dp: the sheet's odd px at the TV's 2x. */
    private fun half(n: Int) = (n * screen.resources.displayMetrics.density / 2f).roundToInt()

    private fun askDisconnect() = showCard("disconnect") {
        screen.roomCard(screen.getString(R.string.rp_disconnect_q), screen.getString(R.string.rp_disconnect_body),
            buttons = arrayOf(screen.getString(R.string.action_cancel) to {}, screen.getString(R.string.rp_disconnect) to { actions?.disconnectPhone(); back() }))
    }

    /** OK on a person in People: Mute (or Unmute), and for the host Remove, which asks first. Back returns to their row. The
     *  menu goes if they leave or its choices change; each choice checks again that they are still here when pressed. */
    private fun openPerson(v: Viewer) {
        val s = drawn ?: return
        val seat = v.seat
        val key = personKey(s, seat.id) ?: return
        val muted = seat.id in s.muted
        val options = listOfNotNull(
            RoomOption(screen.getString(if (muted) R.string.room_unmute else R.string.room_mute), screen.getString(R.string.room_mute_sub)) {
                if (here(seat)) actions?.mute(seat, !muted) },
            if (s.canSeek) RoomOption(screen.getString(R.string.room_remove), screen.getString(R.string.room_remove_sub)) { askRemove(seat) } else null)
        showCard(key) { screen.personMenu(seat.name, doingWords(v), options) }
    }

    private fun askRemove(seat: Seat) {
        if (!here(seat) || drawn?.canSeek != true) return
        showCard("remove/${seat.id}") {
            screen.roomCard(screen.getString(R.string.room_remove_q, seat.name), screen.getString(R.string.room_remove_body),
                buttons = arrayOf(screen.getString(R.string.action_cancel) to {},
                    screen.getString(R.string.room_remove) to { if (here(seat) && drawn?.canSeek == true) actions?.remove(seat) }))
        }
    }

    /** The room's audio or subtitle track is not in this file: the player's menu, or keep what plays. Back keeps it. */
    private fun trackCard() = screen.roomCard(screen.getString(R.string.rp_track_missing), screen.getString(R.string.rp_track_other),
        back = {}, buttons = arrayOf(screen.getString(R.string.player_audio_subtitles) to { openAudio() }, screen.getString(R.string.rp_keep_current) to {}))

    // ------------------------------------------------------------------ questions over the whole picture (P8, Room Closed)

    private var askKey: String? = null
    private var askBack: (() -> Unit)? = null
    private var askFrom: RoomButton? = null // asked from People: Stay puts the remote back on its button
    private var askArmed = false // Back was pressed on the question itself: its release answers it
    private var leaveAsked = -1 // the open Leave Room?'s [leaveShape]
    val asking get() = askKey != null

    /** Leave Room?'s three shapes: 0 a guest, 1 the host with guests, 2 the host on their own. After Couldn't Reconnect a
     *  host's too is a guest's: the room may have a new host by now, and nothing can be sent to it (no End for Everyone). */
    private fun leaveShape(s: RoomPlay) = if (!s.canSeek || s.link == Link.FAILED) 0 else if (s.viewers.size > 1) 1 else 2

    /** Back over the picture, or Leave Room in People: Stay, Leave Room and Continue Alone, with the host's End
     *  for Everyone; the host on their own gets only Stay and Leave Room. The movie plays on. */
    fun askLeave() {
        val s = drawn ?: return
        if (s.alone) return
        leaveAsked = leaveShape(s)
        val body = when (leaveAsked) { 0 -> screen.getString(R.string.rp_leave_guest_body); 1 -> screen.getString(R.string.room_leave_host_body); else -> null }
        val more = if (leaveAsked == 2) emptyList() else listOfNotNull(screen.getString(R.string.rp_continue_alone) to ::goAlone,
            (screen.getString(R.string.room_end_everyone) to { if (drawn?.canSeek == true) actions?.endRoom() }).takeIf { leaveAsked == 1 })
        ask(ASK_LEAVE, screen.getString(R.string.room_leave_q), body, {},
            screen.getString(R.string.room_stay) to {}, screen.getString(R.string.room_leave) to ::exit, *more.toTypedArray())
    }

    /** A question over the whole picture. Its first button is Stay (Leave Room?), or Exit on Room Closed. A button
     *  acts first and then the question goes, so nothing it set off can bring the same question back over the answer. */
    private fun ask(key: String, title: String, body: String?, back: () -> Unit, vararg buttons: Pair<String, () -> Unit>) {
        askFrom = if (key == ASK_CLOSED) null else panel ?: askFrom
        close(); dropCard()
        if (controlsShown()) hideControls()
        askKey = key; askBack = back; askArmed = false
        askBox.removeAllViews()
        askBox.addView(View(screen).apply { setBackgroundColor(if (key == ASK_CLOSED) ASK_SCRIM_STOPPED else ASK_SCRIM) }, LayoutParams(-1, -1))
        val choices = buttons.filterNot { drawn?.canContinueAlone == false && it.first == screen.getString(R.string.rp_continue_alone) }
        val pills = choices.mapIndexed { i, (words, go) -> RoomPill(screen, words, Screen.BUTTON_H, Screen.SMALL * 1.1f, 16).apply {
            id = View.generateViewId()
            val stay = i == 0 && key != ASK_CLOSED
            setOnClickListener {
                if (askKey != key) return@setOnClickListener // already answered
                if (key == ASK_CLOSED) answered = ASK_CLOSED
                go()
                closeAsk(back = stay)
            }
        } }
        pills.forEachIndexed { i, p ->
            p.nextFocusUpId = p.id; p.nextFocusDownId = p.id
            p.nextFocusLeftId = pills[maxOf(i - 1, 0)].id; p.nextFocusRightId = pills[minOf(i + 1, pills.lastIndex)].id
        }
        askBox.addView(LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(label(title, ASK_TITLE_SP, bold = true), LinearLayout.LayoutParams(-2, -2))
            body?.let { addView(label(it, Screen.BODY), LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(8) }) }
            addView(LinearLayout(screen).apply {
                pills.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = screen.dp(10) }) }
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(21) })
        }, LayoutParams(-2, -2, Gravity.CENTER))
        askBox.visibility = VISIBLE
        askBox.alpha = 0f
        with(screen) { askBox.enter(Screen.FOCUS_MS).alpha(1f) }
        pills.first().requestFocus()
        if (key != ASK_CLOSED) bridge?.question()
        sync()
    }

    /** The question goes; [back] (Stay or Back) puts the remote back where it was asked from. */
    private fun closeAsk(back: Boolean = false) {
        if (askKey == null) return
        askKey = null; askBack = null; askArmed = false
        bridge?.stay()
        askBox.animate().cancel()
        askBox.visibility = GONE
        askBox.removeAllViews()
        val from = askFrom
        askFrom = null
        if (back && from != null && drawn?.alone == false) toButton(from)
        sync() // the host's Continue Without takes the remote back if the wait is still on
    }

    /** The People panel: its heading (with the room's code, host), everyone's face and how they are doing, then Hide Reactions
     *  and Leave Room. */
    private inner class PeoplePanel(s: RoomPlay) : LinearLayout(screen) {
        private val list = LinearLayout(screen).apply { orientation = VERTICAL }
        private val scroll = android.widget.ScrollView(screen).apply { isVerticalScrollBarEnabled = false; isFocusable = false; addView(list) }
        // One line: when the code leaves it short, "People (4)" ends in "…" first; the code stays whole.
        private val title = label("", Screen.SERIF_NAME, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        // The host's code for late friends, right on the heading line: "Room Code 5163", on the title's baseline.
        private val digits = label("", Screen.SMALL).apply { typeface = screen.semiBoldFace; fontFeatureSettings = "tnum" }
        private val code = LinearLayout(screen).apply {
            addView(label(screen.getString(R.string.room_code_label), Screen.SMALL))
            addView(digits, LayoutParams(-2, -2).apply { marginStart = screen.dp(6) })
            baselineAlignedChildIndex = 0
        }
        private val note = label("", Screen.LABEL_SP).apply { visibility = GONE }
        private val foot = LinearLayout(screen).apply { orientation = VERTICAL }
        private var key = ""

        init {
            orientation = VERTICAL
            background = screen.pickerSurface()
            setPadding(screen.dp(10), screen.dp(12), screen.dp(10), screen.dp(10))
            addView(LinearLayout(screen).apply {
                addView(title, LayoutParams(0, -2, 1f))
                addView(code)
            }, LayoutParams(-1, -2).apply { marginStart = screen.dp(6); marginEnd = screen.dp(6); bottomMargin = screen.dp(9) })
            addView(View(screen).apply { setBackgroundColor(Screen.GLASS_EDGE) }, LayoutParams(-1, screen.dp(1)))
            addView(note, LayoutParams(-2, -2).apply { marginStart = screen.dp(6); topMargin = screen.dp(4) }) // 8 px under the line, as drawn
            addView(scroll, LayoutParams(-1, 0, 1f).apply { topMargin = screen.dp(4) }) // as tall as its rows; past the margin it scrolls with the remote
            addView(View(screen).apply { setBackgroundColor(Screen.GLASS_EDGE) }, LayoutParams(-1, screen.dp(1)))
            addView(foot, LayoutParams(-1, -2).apply { topMargin = screen.dp(6) })
            bind(s)
        }

        /** Rebuilt only when who is here, or the words of a button, change; otherwise bound in place, so the remote stays put. */
        fun bind(s: RoomPlay) {
            title.text = HomeStyle.detailTitle(screen.getString(R.string.rp_people), "${s.viewers.size}", Screen.TEXT_3)
            code.visibility = if (s.canSeek && s.code.isNotEmpty()) VISIBLE else GONE
            if (digits.text.toString() != s.code) digits.text = s.code
            val away = s.hostAway
            note.visibility = if (away == null) GONE else VISIBLE
            if (away != null) note.text = screen.resources.getQuantityString(R.plurals.rp_new_host_in, away.seconds, away.seconds)
            val now = s.viewers.joinToString { "${it.seat.id}/${it.seat.you}/${it.seat.host}" } + "|${s.hideReactions}|${s.canSeek}"
            if (now == key) {
                s.viewers.forEachIndexed { i, v -> (list.getChildAt(i) as PersonRow).show(v) }
                return
            }
            val keep = findFocus()?.let { f -> generateSequence(f) { it.parent as? View }.firstOrNull { it.tag is String }?.tag as String? }
            key = now
            val before = (0 until list.childCount).map { list.getChildAt(it).tag as String }
            list.removeAllViews(); foot.removeAllViews()
            val rows = s.viewers.map { v -> PersonRow(v).apply { tag = "p-${v.seat.id}"; id = View.generateViewId() } }
            rows.forEach { list.addView(it, LayoutParams(-1, screen.dp(42)).apply { bottomMargin = screen.dp(2) }) }
            val host = s.canSeek
            val pills = listOf(
                footPill("rx", if (s.hideReactions) R.string.rp_show_reactions else R.string.rp_hide_reactions) { actions?.hideReactions(!s.hideReactions) },
                footPill("leave", R.string.room_leave) { askLeave() })
            // As many to a row as fit the panel in this language and size.
            val lines = flow(pills, screen.dp(270 - 20))
            lines.forEachIndexed { i, line -> foot.addView(row(line).apply { if (i > 0) (layoutParams as LayoutParams).topMargin = screen.dp(5) }) }
            // The remote's way, as drawn: rows stop at the sides; the last person goes down to Hide Reactions (the host) or Leave
            // Room (a guest); a row of buttons goes up to the row above (the first goes to the last person) and down to the next.
            val landing = (if (host) pills.firstOrNull { it.tag == "rx" } else pills.firstOrNull { it.tag == "leave" }) ?: pills.first()
            rows.forEachIndexed { i, r ->
                r.nextFocusLeftId = r.id; r.nextFocusRightId = r.id
                r.nextFocusUpId = rows[maxOf(i - 1, 0)].id
                r.nextFocusDownId = if (i < rows.lastIndex) rows[i + 1].id else landing.id
            }
            lines.forEachIndexed { k, line -> line.forEachIndexed { i, p ->
                p.nextFocusUpId = if (k == 0) rows.lastOrNull()?.id ?: p.id else lines[k - 1].first().id
                p.nextFocusDownId = if (k < lines.lastIndex) lines[k + 1].first().id else p.id
                p.nextFocusLeftId = line[maxOf(i - 1, 0)].id; p.nextFocusRightId = line[minOf(i + 1, line.lastIndex)].id
            } }
            // The remote stays on its person or button; if that person left, on the next one, else the one before.
            if (keep != null) (findViewWithTag<View>(keep) ?: before.indexOf(keep).takeIf { it >= 0 }?.let { i ->
                (before.drop(i + 1) + before.take(i).reversed()).firstNotNullOfOrNull { findViewWithTag<View>(it) }
            } ?: rows.firstOrNull())?.requestFocus()
        }

        private fun footPill(tag: String, words: Int, go: () -> Unit) = RoomPill(screen, screen.getString(words), 30, Screen.LABEL_SP, 11)
            .apply { this.tag = tag; id = View.generateViewId(); setOnClickListener { go() } }

        /** [pills] in rows no wider than [room] px, each pill measured with its words. */
        private fun flow(pills: List<View>, room: Int): List<List<View>> {
            val out = ArrayList<MutableList<View>>()
            var used = 0
            for (p in pills) {
                p.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
                val w = p.measuredWidth
                if (out.isEmpty() || used + screen.dp(5) + w > room) { out.add(ArrayList()); used = w } else used += screen.dp(5) + w
                out.last().add(p)
            }
            return out
        }

        private fun row(pills: List<View>) = LinearLayout(screen).apply {
            pills.forEachIndexed { i, p -> addView(p, LinearLayout.LayoutParams(-2, screen.dp(30)).apply { if (i > 0) marginStart = screen.dp(5) }) }
            layoutParams = LayoutParams(-2, -2)
        }

        /** The host's People opens on the first person who is not them, someone to act on; a guest's on the first row. */
        fun firstFocus(): View? = (0 until list.childCount).map { list.getChildAt(it) as PersonRow }.let { rows ->
            (if (drawn?.canSeek == true) rows.firstOrNull { !it.viewer.seat.you } else null) ?: rows.firstOrNull() }
    }

    /** One person: face, name with Host and You after it, what they are doing, and "In Sync" on the right. */
    private inner class PersonRow(var viewer: Viewer) : LinearLayout(screen) {
        private val name = label("", Screen.BODY, bold = true).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
        private val you = label(screen.getString(R.string.lbx_you), Screen.LABEL_SP, color = Screen.TEXT_2)
        private val host = label(screen.getString(R.string.room_host), Screen.LABEL_SP, color = Screen.TEXT_2)
        private val doing = label("", Screen.LABEL_SP).apply { setSingleLine() }
        private val sync = label("", Screen.LABEL_SP).apply { setSingleLine(); fontFeatureSettings = "tnum" }
        private val face = face(null)
        private val lit = screen.rounded(Screen.ROW_FOCUSED, 8)

        init {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            setPadding(screen.dp(6), 0, screen.dp(6), 0)
            addView(face, LayoutParams(screen.dp(32), screen.dp(32)))
            addView(LinearLayout(screen).apply {
                orientation = VERTICAL
                addView(LinearLayout(screen).apply {
                    gravity = Gravity.BOTTOM
                    addView(name, LayoutParams(-2, -2, 1f)) // a long name gives way, ending in "…", before You and Host do
                    addView(host, LayoutParams(-2, -2).apply { marginStart = screen.dp(6) })
                    addView(you, LayoutParams(-2, -2).apply { marginStart = screen.dp(6) })
                }, LayoutParams(-2, -2)) // as wide as its words: the tags stay right after the name
                addView(doing, LayoutParams(-2, -2).apply { topMargin = screen.dp(1) })
            }, LayoutParams(0, -2, 1f).apply { marginStart = screen.dp(8) })
            addView(sync, LayoutParams(-2, -2).apply { marginStart = screen.dp(8) })
            onFocusChangeListener = OnFocusChangeListener { _, has -> background = if (has) lit else null }
            setOnClickListener { if (!viewer.seat.you) openPerson(viewer) }
            show(viewer)
        }

        /** A card over People (their menu, Remove Sam?) has the remote: the row looks as it will when the remote is back. */
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (isFocused) background = if (hasWindowFocus) lit else null
        }

        fun show(v: Viewer) {
            viewer = v
            face.letter = v.seat.name.take(1).uppercase(); face.color = v.seat.color
            face.ring = if (v.presence == Presence.RECONNECTING) Ring.AWAY else Ring.NONE
            name.text = v.seat.name
            you.visibility = if (v.seat.you) VISIBLE else GONE
            host.visibility = if (v.seat.host) VISIBLE else GONE
            doing.text = doingWords(v)
            // In Sync, or where in the movie someone who is not is.
            sync.text = if (v.presence == Presence.WATCHING) screen.getString(R.string.rp_in_sync) else v.atMs?.let { movieClock(it) }.orEmpty()
        }
    }

    private companion object {
        const val SHADE = 0xD10E0C0A.toInt() // BASE @ 82%: the small notes on the picture
        const val CHAT_W = 260 // dp: 520 px (owner 2026-12-18), so RoomWire.CHAT_MAX characters keep to two lines with letters 10% wider than the rig's (a TV's are 4 to 7%); SUBS_BESIDE_NEAR follows it
        const val CHAT_GAP = 6
        const val SWAP_OUT_MS = 100L // the top pill's words fade out, then the new ones in
        const val SWAP_IN_MS = 150L
        // The chat mirrors the corner faces (owner 2026-12-17): its discs' ink 56 px from the left (53 px and the disc's own
        // 3 px inset; in half dp, for [half]) and its lowest ink 56 px over the bottom (the row's box ends on it).
        const val CHAT_START = 53
        const val CHAT_TOP = 78 // dp: at the top, the window starts 156 px down, 24 px under the top centre's pill row (52 + 80 px)
        const val FACES_UNDER_ENDS = 56 // dp: with the chat on the right, the faces' discs 116 px down, under "Ends at" (to y 100)
        const val CHAT_FLOOR = 28
        const val CHAT_FADE_MS = 400L
        const val SHADE_W = 490 // dp: the chat shade, 980 x 560 px from the bottom-left corner
        const val SHADE_H = 280
        const val CHAT_ABOVE = 4 // dp: with the subtitles' own gap, the chat ends 24 px over a one-line cue
        const val LIFT_MS = 200L
        const val LIFT_HOLD_MS = 2000L
        const val RX_MS = 3_000L // a reaction line goes this long after its last press
        // dp: the chat's window, 262 px at 1080p (owner 2026-12-17): two two-line messages in full, the older one's face and name
        // wholly under the top fade. A two-line row is 105 px (its 30 px name over 75 px of words), so 40 px fade + 105 +
        // the 12 px gap + 105. RoomPlayScenesTest.theChatWindowHoldsTwoTwoLineMessages measures it again.
        const val CHAT_WINDOW = 131
        const val CHAT_FADE = 20 // dp: rows fade out through the window's top 40 px
        const val CHAT_PAD = 6 // dp: the window past the words' right and bottom, for their shadows
        const val CHAT_SLIDE_MS = 200L
        const val WAITING = -2L // [chatSeen]: a line waiting for such a cue to end
        const val CHAT_OVER_BAR = 102 // dp: with the controls up, reaction lines end 204 px from the bottom, above the timeline row
        const val CHAT_OVER_CORNER = 14 // dp: at Bottom Right the chat ends 28 px over Skip Intro or the open tray, as over the timeline row
        const val SKIP_RAISE = 49 // dp: Skip Intro's rise with the controls up in a room, as PlayerActivity's ROOM_SKIP_RAISE (the rise test fails if they part)
        const val RUN_W = 280 // dp: a run of ten emoji and its count
        const val RUN_H = 23
        const val TRAY_IDLE_MS = 4_000L
        const val STORY_MS = 30_000L // The Story So Far fades by itself after this long of picture playing...
        const val STORY_FADE_MS = 700L // ...over this long
        const val TRACK_CARD_MS = 8_000L // "Your preferred track isn't available." answers itself (Keep Current) after this, on screen
        const val TRACK_CARD_MIN_MS = 1_000L
        const val CHIP_BACK_MS = 2_000L // a catch-up the pill said, still on this long after it has gone: its chip comes back // less than this left when it could come back: it doesn't
        const val TRAY_ALONE = 20 // dp: the tray's bottom edge alone (where the buttons' is), and over the timeline row
        const val TRAY_WITH_BAR = 100
        const val PANEL_BOTTOM = 95 // dp: the Chat card's bottom edge, above the buttons
        const val ASK_SCRIM = 0xE70E0C0A.toInt() // BASE @ 90%: Leave Room? and Room Closed over a film that plays on, as dark as drawn
        const val ASK_SCRIM_STOPPED = 0xDB0E0C0A.toInt() // BASE @ 86%: Room Closed, over the stopped film and the player's paused shade
        const val ASK_TITLE_SP = 28f // the player's own "Exit?"
        const val ASK_LEAVE = "leave"
        const val ASK_CLOSED = "closed"
        const val PAIR = "pair/"
        const val TRACK = "track"
        const val RETRY = "retry"
    }
}

/**
 * The chat's window: its one child (the stack) bottom-aligned [pad] above its floor and free to grow past its top, where it fades out
 * through [fade] px (a gradient drawn over a layer, only while a row reaches in at rest) and is clipped. The paint is made once.
 */
internal class ChatWindow(context: android.content.Context, private val fade: Float, private val pad: Int) : FrameLayout(context) {
    private val mask = android.graphics.Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        shader = android.graphics.LinearGradient(0f, 0f, 0f, fade, 0, 0xFF000000.toInt(), android.graphics.Shader.TileMode.CLAMP)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec); val h = MeasureSpec.getSize(heightSpec)
        getChildAt(0)?.measure(MeasureSpec.makeMeasureSpec(w - pad, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val c = getChildAt(0) ?: return
        val floor = height - pad
        val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) pad else 0 // the shadows' pad on the words' far side
        c.layout(x, floor - c.measuredHeight, x + c.measuredWidth, floor)
        invalidate() // the fade is decided again for the stack's new place
    }

    /**
     * Whether a row reaches into the top fade, from where the stack rests (its first row's top, not the gap over it). Never from
     * the slide's translation: on a TV this window is not redrawn for each frame of the slide, only when the stack's rows change,
     * so a decision taken from the translation would go stale. The slide only ever starts lower, so at rest is the highest it gets.
     */
    fun fades(): Boolean {
        val c = getChildAt(0) as? ViewGroup ?: return false
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            if (v.visibility != GONE) return c.top + v.top < fade
        }
        return false
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (!fades()) { super.dispatchDraw(canvas); return }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.dispatchDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), fade, mask)
        canvas.restoreToCount(layer)
    }
}

/**
 * A reaction line's run: the last ten emoji the person pressed, 44 px apart, the newest popping in on the right (160 ms) while the
 * run slides left one place (100 ms) and the oldest fades off; from the eleventh press a "×N" count follows the run. Drawn here
 * from the press times on one animator that runs only just after a press; nothing is allocated per frame or per press.
 * Animations off: each emoji is simply there.
 */
internal class ReactionRun(context: android.content.Context, private val art: Array<android.graphics.drawable.Drawable>,
                           bold: android.graphics.Typeface) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val keys = IntArray(RING)
    private val times = LongArray(RING)
    /** Presses on this line so far. */
    var count = 0
        private set
    private val digits = CharArray(4) // "×99" and up, without making a string
    private var digitsN = 0
    private val chipFill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xD10E0C0A.toInt() }
    private val chipEdge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = d; color = Screen.GLASS_EDGE
    }
    private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = bold; color = HomeStyle.WHITE; textAlign = android.graphics.Paint.Align.CENTER; fontFeatureSettings = "tnum"
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, Screen.LABEL_SP, context.resources.displayMetrics)
    }
    private val box = android.graphics.RectF()
    private val decel = android.view.animation.DecelerateInterpolator(2f)
    private val over = android.view.animation.OvershootInterpolator(2.5f)
    // Runs while a pop or slide is under way, then stops itself.
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L; repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            if (count == 0 || android.os.SystemClock.uptimeMillis() - times[(count - 1) % RING] > SETTLE_MS) cancel()
            invalidate()
        }
    }

    fun clear() { count = 0; clock.cancel(); invalidate() }

    fun press(emoji: Int, at: Long) {
        keys[count % RING] = emoji; times[count % RING] = at
        count++
        var n = minOf(count, 999); digitsN = 0 // "×999" at most
        while (n > 0 && digitsN < 3) { digits[3 - digitsN] = '0' + n % 10; n /= 10; digitsN++ }
        digits[3 - digitsN] = '×'
        if (animationsOn() && isAttachedToWindow) { if (!clock.isStarted) clock.start() }
        invalidate()
    }

    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    private fun age(k: Int, now: Long) = if (animationsOn()) now - times[k % RING] else Long.MAX_VALUE / 2

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (count == 0) return
        val now = android.os.SystemClock.uptimeMillis()
        val step = STEP * d
        val size = SIZE * d
        val top = TOP * d
        // How far the run has slid: one place for each press past the tenth, the newest still easing in.
        var shift = maxOf(0, count - SHOWN).toFloat()
        for (m in maxOf(SHOWN, count - RING) until count) shift -= 1f - decel.getInterpolation(minOf(age(m, now) / SLIDE_MS.toFloat(), 1f))
        for (k in maxOf(0, count - SHOWN - 1) until count) {
            val a = age(k, now)
            val x = (k - shift) * step
            val alpha = minOf(a / 60f, 1f) * (1f + x / step).coerceIn(0f, 1f)
            if (alpha <= 0f) continue
            val pop = 0.5f + 0.5f * over.getInterpolation(minOf(a / POP_MS.toFloat(), 1f))
            val art = art[keys[k % RING]]
            canvas.save()
            canvas.scale(pop, pop, x + size / 2, top + size / 2)
            art.setBounds(x.toInt(), top.toInt(), (x + size).toInt(), (top + size).toInt())
            art.alpha = (255 * alpha).toInt()
            art.draw(canvas)
            canvas.restore()
            art.alpha = 255
        }
        if (count > SHOWN) { // the count, after the run: it pops a little with each press
            val a = age(count - 1, now)
            val pop = 1f + 0.18f * maxOf(0f, 1f - kotlin.math.abs(a / 80f - 1f))
            val w = ink.measureText(digits, 4 - digitsN - 1, digitsN + 1) + 2 * CHIP_PAD * d
            val h = CHIP_H * d
            val left = (SHOWN * STEP + 3) * d
            box.set(left, CHIP_TOP * d, left + w, CHIP_TOP * d + h)
            canvas.save()
            canvas.scale(pop, pop, box.centerX(), box.centerY())
            canvas.drawRoundRect(box, h / 2, h / 2, chipFill)
            box.inset(d / 2, d / 2)
            canvas.drawRoundRect(box, h / 2, h / 2, chipEdge)
            canvas.drawText(digits, 4 - digitsN - 1, digitsN + 1, box.centerX(), box.centerY() - (ink.ascent() + ink.descent()) / 2, ink)
            canvas.restore()
        }
    }

    private companion object {
        const val RING = 12 // presses kept: the ten shown, the one leaving, one spare
        const val SHOWN = 10
        const val STEP = 22f // dp: 44 px apart
        const val SIZE = 20f // dp: a 40 px emoji
        const val TOP = 1.5f
        const val CHIP_TOP = 2.5f
        const val CHIP_H = 17f
        const val CHIP_PAD = 5.5f
        const val POP_MS = 160L
        const val SLIDE_MS = 100L
        const val SETTLE_MS = 200L
    }
}

/** The words of a chat line; with subtitles on ([twice]) drawn twice, so their tight shadow has the density of the subtitles'. */
private class ChatText(context: android.content.Context) : TextView(context) {
    var twice = false
        set(value) { if (field != value) { field = value; invalidate() } }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        if (twice) super.onDraw(canvas)
    }
}

/** The chat shade as drawn (subtitles off only): BASE at 55% along the bottom, 45% at 55% of the way up, nothing at the top;
 *  full to a third of the width, then easing out to nothing at the right on a few smoothstep stops. Its shader is made when its
 *  size is set, never while drawing. */
private class ChatShade : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint()

    /** [from] to [to] (0..1 of the run) as [EASE] stops, alpha [a0] to [a1] on a smoothstep, appended to [c] and [p]. */
    private fun ease(c: MutableList<Int>, p: MutableList<Float>, from: Float, to: Float, a0: Float, a1: Float, rgb: Int) {
        for (i in 0..EASE) {
            val t = i / EASE.toFloat()
            val k = t * t * (3 - 2 * t)
            c += ((a0 + (a1 - a0) * k) * 255).toInt() shl 24 or rgb
            p += from + (to - from) * t
        }
    }

    override fun onBoundsChange(b: android.graphics.Rect) {
        val base = Screen.BASE and 0xFFFFFF
        val up = android.graphics.LinearGradient(0f, b.bottom.toFloat(), 0f, b.top.toFloat(),
            intArrayOf(0x8C000000.toInt() or base, 0x73000000 or base, base), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
        val xc = ArrayList<Int>(); val xp = ArrayList<Float>()
        ease(xc, xp, 0.33f, 1f, 1f, 0f, 0)
        xc.add(0, -0x1000000); xp.add(0, 0f)
        paint.shader = if (android.os.Build.VERSION.SDK_INT < 28) up else android.graphics.ComposeShader(up, // two gradients compose on the GPU from 28
            android.graphics.LinearGradient(b.left.toFloat(), 0f, b.right.toFloat(), 0f, xc.toIntArray(), xp.toFloatArray(),
                android.graphics.Shader.TileMode.CLAMP), android.graphics.PorterDuff.Mode.DST_IN)
    }

    private companion object { const val EASE = 6 }

    override fun draw(canvas: android.graphics.Canvas) = canvas.drawRect(bounds, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
