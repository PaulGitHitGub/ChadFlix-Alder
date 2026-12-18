package dev.alder

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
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

    private fun name(seat: Seat) = if (seat.you) screen.getString(R.string.lbx_you) else seat.name

    // The layers, bottom to top; each fills only when it has something to say.
    private val chatBox = LinearLayout(screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    // Behind the chat lines only while they show: BASE at 55% at the bottom, fading out upward and to the right.
    private val chatShade = View(screen).apply {
        background = ChatShade(); alpha = 0f; visibility = INVISIBLE
        if (android.os.Build.VERSION.SDK_INT >= 24) forceHasOverlappingRendering(false) // its alpha needs no layer
    }
    private var shadeTo = 0f
    private val reactBox = FrameLayout(screen)
    private val stackBox = LinearLayout(screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; visibility = GONE; clipChildren = false }
    private val pillBox = FrameLayout(screen)
    private val markBox = FrameLayout(screen)
    private val panelBox = FrameLayout(screen)
    private val askBox = FrameLayout(screen).apply { visibility = GONE; isClickable = true }
    // The wait alert's two places (see hold): the card under the corner faces, or a trial build's bar across the top.
    private val waitCard = LinearLayout(screen).apply {
        orientation = LinearLayout.VERTICAL; visibility = GONE; clipChildren = false
        background = screen.pickerSurface()
        setPadding(screen.dp(10), screen.dp(10), screen.dp(10), screen.dp(10))
    }
    private val waitBar = FrameLayout(screen).apply {
        visibility = GONE; clipChildren = false
        setBackgroundColor(BAR_FILL)
        addView(View(screen).apply { setBackgroundColor(Screen.GLASS_EDGE) }, LayoutParams(-1, screen.dp(1), Gravity.BOTTOM))
    }

    init {
        for (box in listOf(chatShade, chatBox, reactBox, waitBar, stackBox, pillBox, markBox, panelBox, askBox)) addView(box, LayoutParams(-1, -1))
        chatBox.layoutParams = LayoutParams(screen.dp(CHAT_W), -2, Gravity.BOTTOM or Gravity.START).apply { marginStart = screen.dp(Screen.PAD) }
        chatShade.layoutParams = LayoutParams(screen.dp(SHADE_W), screen.dp(SHADE_H), Gravity.BOTTOM or Gravity.START)
        stackBox.layoutParams = LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = screen.dp(26); marginEnd = screen.dp(26) } // the faces' discs 56 px from the top and the right
        pillBox.layoutParams = LayoutParams(-1, -2, Gravity.TOP)
        waitBar.layoutParams = LayoutParams(-1, screen.dp(68), Gravity.TOP)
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
        removeCallbacks(noticeOff); removeCallbacks(chatTick); removeCallbacks(liftBack); removeCallbacks(trayIdle); lift.cancel()
        dropCard()
        dropRx()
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
        target.safe(safe && !chatHidden(s), safe && chatBottom() != null)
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
        if (panel == RoomButton.REACT && !panelBox.hasFocus()) close() // the controls came up over the tray alone and took the remote
        stack(s); notice(s); hold(s); reactions(s); chat(s); cards(s)
        pillBox.visibility = if (panel == RoomButton.PEOPLE) INVISIBLE else VISIBLE // People says it (the new host's count) itself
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
            return if (e.repeatCount > 0 && (asking || waitIn != null)) true else null // held over a question or the wait: once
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
        if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) && waitPill?.isFocused == true) return e.downTime < waitFocusAt
        if (open) {
            if (panel == RoomButton.REACT) armIdle() // any key keeps the tray alone up a while longer
            if (code != KeyEvent.KEYCODE_BACK) return false
            if (!down) { if (panel == RoomButton.REACT && trayAlone) close() else back() }
            return true
        }
        // Left and Right over the picture are the player's: the bar comes up (a guest's on Pause, with the same notice).
        val seek = code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND
        if (guest && seek) {
            if (down && e.repeatCount == 0) say(NoticeKind.ONLY_HOST)
            return true
        }
        return null
    }

    // ------------------------------------------------------------------ the corner

    private val faces = LinearLayout(screen).apply { clipChildren = false }
    private val together = note()
    private val offNote = note()
    private var stackTo = 1f

    private fun note() = label("", Screen.LABEL_SP, bold = true).apply {
        background = screen.rounded(SHADE, 10)
        setPadding(screen.dp(8), screen.dp(3), screen.dp(8), screen.dp(3))
        visibility = GONE
    }

    init {
        stackBox.addView(faces, LinearLayout.LayoutParams(-2, -2))
        stackBox.addView(together, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(5) })
        stackBox.addView(offNote, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(5) })
        stackBox.addView(waitCard, 1, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(5) })
    }

    /** A person's face in the corner (and on the wait alert): their circle with a dark rim, so the overlapping ones stay apart. */
    private fun cornerFace(seat: Seat? = null, ring: Ring = Ring.NONE) = face(seat, ring).apply {
        background = InsetDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xB30E0C0A.toInt()) }, 1)
    }

    private fun stack(s: RoomPlay) {
        if (s.alone || s.closed || departed) { // Room Closed, or leaving: nobody is in it any more; the faces go, and with them any turning ring
            stackBox.visibility = GONE
            faces.removeAllViews()
            return
        }
        stackBox.visibility = if (panel == RoomButton.PEOPLE) INVISIBLE else VISIBLE // People shows the faces itself: none ghosting under it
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
        val shown = controlsShown()
        val off = s.off
        val waiting = s.hold != null // the wait alert says it: no note under the faces meanwhile
        // "Watching Together · 4" with the controls; whoever is held up in their place, controls or not.
        together.visibility = if (shown && off == null && !waiting) VISIBLE else GONE
        together.text = screen.getString(R.string.rp_watching_n, s.viewers.size)
        offNote.visibility = if (off == null || waiting) GONE else VISIBLE
        if (off != null) offNote.text = presenceWords(off)
        val to = if (off == null && !shown && !waiting) 0.55f else 1f // quiet while all is well and the controls are away
        if (to != stackTo) {
            stackTo = to
            with(screen) { stackBox.enter(Screen.IDLE_MS).alpha(to) }
        }
    }

    private fun presenceWords(v: Viewer): String {
        val you = v.seat.you
        return when (v.presence) {
            Presence.BUFFERING -> if (you) screen.getString(R.string.rp_buffering) else screen.getString(R.string.rp_name_buffering, v.seat.name)
            Presence.CATCHING_UP -> if (you) screen.getString(R.string.rp_catching_up) else screen.getString(R.string.rp_name_catching_up, v.seat.name)
            else -> if (you) screen.getString(R.string.room_reconnecting) else screen.getString(R.string.rp_name_reconnecting, v.seat.name)
        }
    }

    // ------------------------------------------------------------------ the notice

    private var noticeSerial = Long.MIN_VALUE
    private var localSerial = 0L
    private var timed: RoomNotice? = null
    private val noticeOff = Runnable { timed = null; showNotice() }
    private var pillKey: String? = null

    private fun notice(s: RoomPlay) {
        val n = s.notice
        if (n != null && n.serial != noticeSerial) {
            noticeSerial = n.serial
            if (n.kind == NoticeKind.TRACK_MISSING) trackDue = true else arm(n) // the card waits its turn (cards)
        }
        showNotice()
    }

    /** A notice this TV gives itself ("Only the host can move the movie."): pressed again, the same one just stays longer. */
    fun say(kind: NoticeKind) {
        val now = timed
        arm(if (now != null && now.serial < 0 && now.kind == kind) now else RoomNotice(--localSerial, kind))
        showNotice()
    }

    private fun arm(n: RoomNotice) {
        timed = n
        removeCallbacks(noticeOff)
        postDelayed(noticeOff, if (n.kind == NoticeKind.ONLY_HOST) NOTICE_LONG_MS else NOTICE_MS)
    }

    private var pillSub: TextView? = null

    /**
     * The notice in its time, else the host's absence (with its count), else the pause that is still on, else nothing. The same
     * words are not drawn twice; the count changes in place.
     */
    private fun showNotice() {
        val s = drawn ?: return
        val t = if (departed) null else timed // leaving: no line at the top while the room answers
        val away = if (t == null && !departed) s.hostAway else null
        val paused = t == null && away == null && !departed && s.pausedBy != null
        val shown = if (departed) null else t ?: away?.let { RoomNotice(0, NoticeKind.RECONNECTING, it.who) } ?: s.pausedBy?.let { RoomNotice(0, NoticeKind.PLAYING, it.who, it.atMs) }
        val moved = shown?.kind == NoticeKind.MOVED && controlsShown()
        val count = away?.let { screen.resources.getQuantityString(R.plurals.rp_new_host_in, it.seconds, it.seconds) }
        val key = when {
            away != null -> "away/${away.who.id}/${away.left}"
            shown == null -> null
            else -> "${shown.serial}/$paused/${shown.kind}/${shown.who?.id}/${shown.atMs}"
        }
        val markWant = if (moved) key else null
        if (markWant != markKey) { markKey = markWant; markBox.removeAllViews(); if (moved) mark(shown!!) }
        if (key == pillKey) { if (count != null) pillSub?.text = count; return }
        pillKey = key
        pillSub = null
        pillBox.removeAllViews()
        if (shown == null) return
        val who = shown.who
        val at = shown.atMs?.let { movieClock(it) }
        val words = when {
            away != null -> if (away.left) screen.getString(R.string.rp_host_left, away.who.name) else screen.getString(R.string.rp_is_reconnecting, away.who.name)
            paused -> screen.getString(R.string.rp_paused_by, name(who!!))
            shown.kind == NoticeKind.PLAYING -> screen.getString(R.string.rp_playing)
            shown.kind == NoticeKind.MOVED -> screen.getString(R.string.rp_moved_to, at.orEmpty())
            shown.kind == NoticeKind.ONLY_HOST -> screen.getString(R.string.rp_only_host)
            shown.kind == NoticeKind.STALE_SEEK -> screen.getString(R.string.rp_stale)
            shown.kind == NoticeKind.CATCHING_UP -> screen.getString(R.string.room_catching_up)
            shown.kind == NoticeKind.RECONNECTING -> if (who == null || who.you) screen.getString(R.string.room_reconnecting) else screen.getString(R.string.rp_is_reconnecting, who.name)
            shown.kind == NoticeKind.HOST_BACK -> screen.getString(R.string.rp_host_back, who?.name.orEmpty())
            shown.kind == NoticeKind.NEW_HOST -> if (who == null || who.you) screen.getString(R.string.rp_you_host) else screen.getString(R.string.rp_now_host, who.name)
            shown.kind == NoticeKind.BACK_IN_ROOM -> screen.getString(R.string.rp_back_in_room)
            else -> screen.getString(R.string.rp_alone)
        }
        val sub = count ?: at.takeIf { paused || shown.kind == NoticeKind.CATCHING_UP }
        val pill = LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = screen.rounded(0xE60E0C0A.toInt(), 20).apply { setStroke(screen.dp(1), Screen.GLASS_EDGE) }
            setPadding(screen.dp(if (who != null) 7 else 17), 0, screen.dp(17), 0)
            if (who != null) addView(face(who), LinearLayout.LayoutParams(screen.dp(28), screen.dp(28)).apply { marginEnd = screen.dp(9) })
            addView(label(words, Screen.SERIF_NAME, bold = true).apply { setSingleLine() })
            if (sub != null) addView(label(sub, Screen.SMALL).apply { fontFeatureSettings = "tnum"; if (count != null) pillSub = this },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(9) })
        }
        pillBox.addView(pill, LayoutParams(-2, screen.dp(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = screen.dp(26) })
        pill.alpha = 0f; pill.translationY = -screen.dp(6).toFloat()
        with(screen) { pill.enter().alpha(1f).translationY(0f) }
    }

    private var markKey: String? = null

    /** Who moved the movie, on the timeline, while the controls are up. */
    private fun mark(shown: RoomNotice) {
        val who = shown.who
        if (who != null && shown.atMs != null) {
            val x = timelineX(shown.atMs) ?: return
            val mark = LinearLayout(screen).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(face(who), LinearLayout.LayoutParams(screen.dp(28), screen.dp(28)))
                addView(label(screen.getString(R.string.rp_moved_here, name(who)), Screen.LABEL_SP, bold = true).onArt(),
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(2) })
                addView(View(screen).apply { setBackgroundColor(Screen.TEXT) }, LinearLayout.LayoutParams(screen.dp(1), screen.dp(6)).apply { topMargin = screen.dp(2) })
            }
            markBox.addView(mark, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = screen.dp(DOCK_SEEK_BOTTOM + DOCK_SEEK_H / 2 + 2) })
            mark.measure(0, 0)
            mark.translationX = x - mark.measuredWidth / 2f
        }
    }

    private fun TextView.onArt() = apply { setShadowLayer(screen.dp(4).toFloat(), screen.dp(1).toFloat(), screen.dp(1).toFloat(), 0xFF000000.toInt()) }

    // ------------------------------------------------------------------ the wait

    // One unit, two places: the waited-for face (with "+1" for more), "Waiting for Priya…", and for the host Continue Without,
    // whose own fill is the countdown (Skip Intro's button). The card sits under the corner faces; the bar (a trial build's
    // Wait Alert › Top Bar, the host's only) runs across the top, the faces over it. The picture stays whole and every other key works.
    private var waitIn: ViewGroup? = null // the card or the bar, while the wait shows
    private var waitKey: String? = null
    private var waitPill: DrainButton? = null
    private var waitFocusAt = Long.MAX_VALUE // when the pill last took the remote
    private var waitSeconds = -1
    private var waitTotal = 10
    private var waitAt = 0L // when the room last counted a second
    private val waitClock = LoadingType.Readiness { waitGone() }

    /** The share of the wait gone, smooth between the room's one-second counts and never past the next one. Read every frame. */
    private fun waitGone(): Float {
        if (waitTotal <= 0) return 1f
        val within = minOf((SystemClock.uptimeMillis() - waitAt) / 1000f, 1f)
        return ((waitTotal - waitSeconds + within) / waitTotal).coerceIn(0f, 1f)
    }

    private fun hold(s: RoomPlay) {
        val h = s.hold
        if (h == null || s.alone || departed) { waitOff(); return }
        // The setting is read as a wait begins; the Top Bar is the host's only, a guest always gets the card (owner 2026-12-17),
        // also one who stops hosting mid-wait.
        val bar = s.canSeek && (waitIn?.let { it === waitBar } ?: Settings.waitBar(screen))
        // Who is waited for: the room's one first, then anyone else buffering (not this TV).
        val who = listOf(h.who) + s.viewers.filter { it.presence == Presence.BUFFERING && !it.seat.you && it.seat.id != h.who.id }.map { it.seat }
        val host = s.canSeek && !h.paused && !h.who.you
        val key = "$bar/${who.joinToString { it.id + "=" + it.name }}/${h.paused}/$host"
        // Stamped on each new second (or a new wait) only: a rebuild mid-second must not step the fill back.
        if (h.seconds != waitSeconds || waitKey == null) { waitSeconds = h.seconds; waitTotal = h.total; waitAt = SystemClock.uptimeMillis() }
        if (key != waitKey) { waitKey = key; buildWait(if (bar) waitBar else waitCard, h, who, host) }
        focusWait()
    }

    private fun buildWait(box: ViewGroup, h: Hold, who: List<Seat>, host: Boolean) {
        val bar = box === waitBar
        waitIn?.takeIf { it !== box }?.let { // the host handed over mid-wait: the bar goes, the card comes
            waitPill?.apply { running = false; isEnabled = false; isFocusable = false }
            moveWait(it, false)
        }
        if (waitIn !== box) box.animate().cancel() // leaving: it stays now (a rebuild mid-entrance lets the entrance finish)
        while (box.childCount > (if (bar) 1 else 0)) box.removeViewAt(box.childCount - 1) // the bar keeps its edge line
        val names = when (who.size) {
            1 -> who[0].name
            2 -> screen.getString(R.string.rp_two_names, who[0].name, who[1].name)
            else -> screen.resources.getQuantityString(R.plurals.rp_n_people, who.size, who.size)
        }
        val avatar = FrameLayout(screen).apply {
            clipChildren = false
            addView(cornerFace(h.who, if (h.paused) Ring.CHECKING else Ring.NONE), FrameLayout.LayoutParams(-1, -1))
            if (who.size > 1) addView(label("+${who.size - 1}", BADGE_SP, color = Screen.BASE).apply {
                typeface = screen.heavyFace; gravity = Gravity.CENTER; minWidth = screen.dp(19)
                background = screen.rounded(HomeStyle.WHITE, 10).apply { setStroke(screen.dp(2), CARD_FILL) } // ringed in the card's fill
                setPadding(screen.dp(5), 0, screen.dp(5), 0)
            }, FrameLayout.LayoutParams(-2, screen.dp(19), Gravity.BOTTOM or Gravity.END).apply { rightMargin = -screen.dp(6); bottomMargin = -screen.dp(6) })
        }
        val words = LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(when { h.paused -> screen.getString(R.string.rp_paused); h.who.you -> screen.getString(R.string.rp_buffering)
                else -> screen.getString(R.string.rp_waiting_for, names) }, Screen.SERIF_NAME).apply {
                typeface = screen.heavyFace; setSingleLine(); ellipsize = TextUtils.TruncateAt.END; maxWidth = screen.dp(280)
            })
            if (h.paused) addView(label(screen.getString(R.string.rp_press_play), Screen.SMALL))
        }
        val row = LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL; clipChildren = false
            addView(avatar, LinearLayout.LayoutParams(screen.dp(32), screen.dp(32)))
            addView(words, LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(8) })
        }
        val pill = if (!host) null else DrainButton(screen, screen.getString(R.string.rp_continue_without, names), null, screen.heavyFace,
            screen.mediumFace, Screen.SMALL * 1.1f, Screen.BUTTON_H.toFloat(), 16f, 320f, waitClock).apply {
            focusRing = true // the white ring alone shows focus
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            // Pressed once: the fill stops and it stays enabled, so it keeps the remote (a disabled view drops focus, and a second
            // OK would then pause the movie) until the room answers.
            setOnClickListener { if (running) { running = false; actions?.continueWithout() } }
        }
        waitPill = pill
        if (bar) box.addView(LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL; clipChildren = false
            addView(row)
            if (pill != null) addView(pill, LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(14) })
        }, LayoutParams(-2, -1).apply { // centred on the faces' line (y 39 dp), its avatar's disc as far in as theirs from the right
            topMargin = screen.dp(2 * 39 - 68); marginStart = screen.dp(28) - (screen.dp(32) * 0.075f).roundToInt()
        })
        else {
            box.addView(row)
            if (pill != null) box.addView(pill, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(8) }) // as wide as the card
        }
        if (waitIn !== box) moveWait(box, true)
    }

    /** The alert comes (rising 8 dp, or down from the top edge for the bar) or goes the way it came; the bar moves the line at the
     *  top down under it (the corner faces already sit on its centre line). Translations and fades only; from wherever they are. */
    private fun moveWait(box: ViewGroup, come: Boolean) {
        val bar = box === waitBar
        val rise = screen.dp(if (bar) -8 else 8).toFloat()
        waitIn = if (come) box else null
        if (come && box.visibility != VISIBLE) { box.visibility = VISIBLE; box.alpha = 0f; box.translationY = rise }
        with(screen) {
            val go = box.enter(Screen.FOCUS_MS).alpha(if (come) 1f else 0f).translationY(if (come) 0f else rise)
            if (!come) go.withEndAction { box.visibility = GONE; while (box.childCount > (if (bar) 1 else 0)) box.removeViewAt(box.childCount - 1) }
            if (bar) pillBox.enter(Screen.FOCUS_MS).translationY(if (come) screen.dp(48).toFloat() else 0f)
        }
    }

    private fun waitOff() {
        val box = waitIn ?: return
        waitPill?.apply { running = false; isEnabled = false; isFocusable = false } // held where it was, out of the remote's way, while it fades
        waitPill = null; waitKey = null
        moveWait(box, false)
    }

    /** The host's Continue Without takes the remote whenever nothing else wants it: not under the controls, a panel, a card or
     *  a question (there it is drawn at rest and the remote cannot land on it). Pressed, it keeps the remote until the room
     *  answers, so a second OK does nothing rather than pause the movie. */
    private fun focusWait() {
        val pill = waitPill ?: return
        val free = !controlsShown() && !open && !covered()
        pill.isFocusable = free
        if (free && !pill.isFocused && pill.requestFocus()) waitFocusAt = SystemClock.uptimeMillis()
    }

    // ------------------------------------------------------------------ chat

    private val chatSeen = HashMap<Long, Long>() // line id -> when it arrived here; -1 for one that came while it could not be shown
    private val rows = LinkedHashMap<Long, View>()
    private val chatTick = Runnable { showChat() }

    /** Typed lines can't show: also while the controls are up (reaction lines stay, above the timeline). */
    private fun chatHidden(s: RoomPlay) = s.alone || departed || s.hideChat || covered() || controlsShown() || chatBottom() == null

    /** Reaction lines can't show (Hide Reactions is their own setting): they go, and presses meanwhile are not kept. */
    private fun rxHidden(s: RoomPlay) = s.alone || departed || s.hideReactions || covered() || chatBottom() == null

    /** The chat stack's distance from the bottom: its usual place, or above the subtitles; null when they leave no room for it. */
    private fun chatBottom(): Int? {
        val top = subTop ?: return screen.dp(Screen.PAD)
        if (top < height / 2) return null // subtitles high on the picture, or placed by the file: Q22, hidden rather than over them
        return maxOf(screen.dp(Screen.PAD), height - (restTop ?: top) + screen.dp(CHAT_ABOVE))
    }

    /** The typed lines up now (oldest first, the newest four at most). */
    private fun liveTyped(s: RoomPlay, now: Long) =
        s.chat.filter { (chatSeen[it.id] ?: -1L).let { at -> at >= 0 && now - at < CHAT_MS } }.takeLast(CHAT_SHOWN)

    private fun chat(s: RoomPlay) {
        val now = SystemClock.uptimeMillis()
        val hidden = chatHidden(s)
        // A sender's own TV does not show their own line (the phone does).
        for (line in s.chat) if (line.id !in chatSeen) {
            val shows = !hidden && !line.who.you
            chatSeen[line.id] = if (shows) now else -1L
            // Typed words win the room: with the chat full, a reaction line (or, failing that, the oldest typed one) makes way.
            if (shows && liveTyped(s, now).size <= CHAT_SHOWN && liveTyped(s, now).size + rx.size > CHAT_LIMIT) makeRoom(s, now, typed = true)
        }
        if (chatSeen.size > s.chat.size) chatSeen.keys.retainAll(s.chat.mapTo(HashSet()) { it.id })
        showChat()
    }

    private fun showChat() {
        val s = drawn ?: return
        val now = SystemClock.uptimeMillis()
        val typedOff = chatHidden(s)
        if (rxHidden(s)) dropRx()
        val live = liveTyped(s, now)
        chatBox.visibility = if (typedOff && rx.isEmpty() && rxFading.isEmpty()) INVISIBLE else VISIBLE
        // Clear of the subtitles: with them on, the stack sits 24 px over a one-line cue, raised while a taller one is up.
        // With them on there is no shade (it could only end in a band right under the newest line): the words take the
        // subtitles' own look instead, a tight dark shadow drawn twice ([chatLook]). With the controls up only reaction lines
        // show, above the timeline row.
        chatBottom()?.let { under ->
            val bottom = if (controlsShown()) maxOf(under, screen.dp(CHAT_OVER_BAR)) else under
            (chatBox.layoutParams as LayoutParams).let { if (it.bottomMargin != bottom) { it.bottomMargin = bottom; chatBox.layoutParams = it } }
        }
        val subs = subTop != null
        if (subs != chatSubs) { chatSubs = subs; for (row in rows.values) chatLook(row); for (l in rx) chatLook(l.row) }
        for (id in rows.keys.toList()) if (live.none { it.id == id }) rows.remove(id)?.let { row ->
            // Its 6 seconds are up: it fades. Pushed out by a newer line (or gone from the room's list): it goes at once.
            val at = chatSeen[id]
            if (at != null && now - at >= CHAT_MS) { fading += row; fadeOut(row) } else { row.animate().cancel(); chatBox.removeView(row) }
        }
        // A reaction line goes 3 seconds after its last press, fading as a typed one does.
        for (i in rx.indices.reversed()) if (now - rx[i].last >= RX_MS) rx.removeAt(i).let { l -> rxFading += l; fadeOut(l.row) }
        if (live.size >= CHAT_SHOWN || live.size + rx.size >= CHAT_LIMIT) dropFading() // never more lines on screen than that, fading or not
        live.forEachIndexed { i, line ->
            val row = rows.getOrPut(line.id) {
                chatRow(line).also {
                    chatLook(it)
                    chatBox.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(CHAT_GAP) })
                    it.translationY = screen.dp(8).toFloat(); it.alpha = 0f
                }
            }
            row.visibility = if (typedOff) GONE else VISIBLE
            val to = chatAlpha(live.size - 1 - i) // reaction lines are not counted and not dimmed
            if (row.alpha != to || row.translationY != 0f) with(screen) { row.enter().alpha(to).translationY(0f) }
        }
        for (l in rx) if (l.row.alpha != 1f || l.row.translationY != 0f) with(screen) { l.row.enter().alpha(1f).translationY(0f) }
        val shown = live.isNotEmpty() && !typedOff || rx.isNotEmpty()
        shade(if (!shown || subs || controlsShown()) 0f else 1f, chatBox.visibility == VISIBLE && !subs && !controlsShown())
        liftChat()
        removeCallbacks(chatTick)
        var next = Long.MAX_VALUE
        for (line in live) next = minOf(next, (chatSeen[line.id] ?: now) + CHAT_MS)
        for (l in rx) next = minOf(next, l.last + RX_MS)
        if (next != Long.MAX_VALUE) postDelayed(chatTick, (next - now).coerceAtLeast(0L))
    }

    private fun dropFading() {
        for (v in fading) { v.animate().cancel(); chatBox.removeView(v) }
        fading.clear()
        for (l in rxFading) release(l)
        rxFading.clear()
    }

    /** One line: the sender's small face, their name in white, and what they said (two lines at most), on the picture. */
    private fun chatRow(line: ChatLine) = lineRow(line.who, screen.text(line.text, Screen.BODY, color = HomeStyle.WHITE, view = ChatText(screen))
        .apply { includeFontPadding = false; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })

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

    private val fading = ArrayList<View>(CHAT_SHOWN)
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
    // LIFT_HOLD_MS after the last tall cue, so a run of them does not bob it up and down.
    private var liftTo = 0
    private var liftHeld = 0L // when a tall cue was last up (the hold counts from when it ends)
    private var liftWant = 0
    private var liftFrom = 0f
    private val liftBack = Runnable { liftChat() }
    private val lift = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = LIFT_MS
        addUpdateListener { a -> chatBox.translationY = liftFrom + (-liftTo - liftFrom) * a.animatedFraction }
    }

    private fun liftChat() {
        if (chatBottom() == null) { // hidden for subtitles high on the picture: no raise, and none left over for when it shows again
            removeCallbacks(liftBack)
            lift.cancel()
            liftTo = 0; liftWant = 0; liftHeld = 0L
            chatBox.translationY = 0f
            return
        }
        val rest = restTop; val now = nowTop
        val want = if (rest != null && now != null) maxOf(0, rest - now) else 0
        val at = SystemClock.uptimeMillis()
        if (want > 0 || liftWant > 0) liftHeld = at // a tall cue is up, or has just gone
        liftWant = want
        removeCallbacks(liftBack)
        val wait = liftHeld + LIFT_HOLD_MS - at
        if (want < liftTo && rest != null && wait > 0) { postDelayed(liftBack, wait); return } // held up a little longer
        if (want == liftTo) return
        liftTo = want
        lift.cancel()
        if (animationsOn()) { liftFrom = chatBox.translationY; lift.start() }
        else chatBox.translationY = (-want).toFloat()
    }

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
    private val art by lazy { Array(REACTIONS.size) { screen.getDrawable(REACTIONS[it].first)!! } }

    /** One person's reaction line while it shows: their face and name over the run of what they pressed. Pooled. */
    private inner class RxLine {
        val run = ReactionRun(screen, art, screen.heavyFace)
        val row = lineRow(null, run.also { it.layoutParams = LinearLayout.LayoutParams(screen.dp(RUN_W), screen.dp(RUN_H)) })
        var who = ""
        var last = 0L // when they last pressed
        var created = 0L

        fun bind(seat: Seat, now: Long) {
            who = seat.id; last = now; created = now
            ((row as ViewGroup).getChildAt(0) as RoomFace).apply { letter = seat.name.take(1).uppercase(); color = seat.color }
            (((row.getChildAt(1) as ViewGroup).getChildAt(0)) as TextView).text = seat.name
            run.clear()
        }
    }

    private val rx = ArrayList<RxLine>(CHAT_LIMIT) // showing, oldest first
    private val rxFading = ArrayList<RxLine>(CHAT_LIMIT)
    private val rxPool = ArrayList<RxLine>(CHAT_LIMIT)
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

    /** A press: one more emoji on the end of the person's line, or a new line for them, if the chat has room. */
    private fun press(r: Reaction) {
        val s = drawn ?: return
        val now = SystemClock.uptimeMillis()
        var line: RxLine? = null
        for (l in rx) if (l.who == r.who.id) line = l
        if (line == null) {
            if (liveTyped(s, now).size + rx.size >= CHAT_LIMIT && !makeRoom(s, now, typed = false)) return // full: this press is dropped
            line = (if (rxPool.isEmpty()) RxLine() else rxPool.removeAt(rxPool.size - 1)).also { l ->
                l.bind(r.who, now)
                rx += l
                chatLook(l.row)
                l.row.alpha = 0f; l.row.translationY = screen.dp(8).toFloat()
                chatBox.addView(l.row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(CHAT_GAP) })
            }
        }
        line.last = now
        line.run.press(r.emoji.coerceIn(0, REACTIONS.lastIndex), now)
    }

    /**
     * The chat is full (six lines): who makes way, at once. Always first a reaction line quiet for [RX_IDLE_MS]; then, for a typed
     * line, the oldest reaction line, else the oldest typed one; for a reaction, a typed line at least [TYPED_OLD_MS] old. False:
     * nobody may (the press is dropped).
     */
    private fun makeRoom(s: RoomPlay, now: Long, typed: Boolean): Boolean {
        var idle: RxLine? = null
        for (l in rx) if (now - l.last >= RX_IDLE_MS && (idle == null || l.created < idle.created)) idle = l
        val lines = liveTyped(s, now)
        val line = idle ?: if (typed) rx.firstOrNull() else null
        if (line != null) { rx -= line; release(line); return true }
        val oldest = lines.firstOrNull()?.takeIf { typed || now - (chatSeen[it.id] ?: now) >= TYPED_OLD_MS } ?: return false
        chatSeen[oldest.id] = -1L
        rows.remove(oldest.id)?.let { it.animate().cancel(); chatBox.removeView(it) }
        return true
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
    private val trayIdle = Runnable { if (panel == RoomButton.REACT && trayAlone) close() }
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
                    setOnClickListener { lastSent = i; actions?.react(i) }
                    setOnKeyListener { _, code, e ->
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN) { if (trayAlone) close() else back() }; true }
                            KeyEvent.KEYCODE_DPAD_UP -> true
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
        pair.id = View.generateViewId(); hide.id = View.generateViewId()
        pair.nextFocusUpId = pair.id; pair.nextFocusDownId = hide.id; hide.nextFocusUpId = pair.id; hide.nextFocusDownId = hide.id
        for (p in listOf(pair, hide)) { p.nextFocusLeftId = p.id; p.nextFocusRightId = p.id }
        val card = LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL
            background = screen.pickerSurface()
            setPadding(screen.dp(10), screen.dp(10), screen.dp(10), screen.dp(10))
            addView(label(screen.getString(if (paired) R.string.rp_type_on_phone else R.string.rp_pair_hint), Screen.SMALL),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(4); marginEnd = screen.dp(4); topMargin = screen.dp(2); bottomMargin = screen.dp(4) })
            addView(pair, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(5) })
            addView(hide, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(5) })
        }
        // 460 px wide, wider for a longer hint; centred over the Chat button, whose centre is chatX px from the left (the middle
        // until the player says). Measured once here, before it rises.
        card.minimumWidth = screen.dp(CHAT_MENU_W)
        card.measure(MeasureSpec.makeMeasureSpec(maxOf(width, screen.dp(CHAT_MENU_W)), MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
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
        if (which == RoomButton.PEOPLE && stackBox.visibility == VISIBLE) stackBox.visibility = INVISIBLE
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
        if (was == RoomButton.REACT) changed(drawn) // the dock's React button lets go of its lit look
        pillBox.visibility = VISIBLE
        if (stackBox.visibility == INVISIBLE) stackBox.visibility = VISIBLE
    }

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
            if (key.startsWith(LINK) || key.startsWith(PAIR)) answered = key
            if (key == TRACK) trackDue = false
            sync()
        }
        sync()
    }

    /** Play/Pause and Stop while a card's window has the remote: the player's, once a press, as over the picture. */
    private fun mediaKey(code: Int, e: KeyEvent): Boolean = when (code) {
        KeyEvent.KEYCODE_BACK -> bridge?.guardBack == true
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> {
            if (e.repeatCount == 0) screen.dispatchKeyEvent(e)
            true
        }
        else -> false
    }

    private fun dropCard() {
        val d = card ?: return
        card = null; cardKey = null
        d.dismiss()
    }

    /**
     * The cards the room's state holds up, most pressing first: Room Closed (over everything), this TV's lost connection, pairing
     * a phone, then a missing track (which also waits for a card the viewer opened). A question this TV asked (Leave Room?, End
     * Room) stays on top until it is answered; the card comes back after Stay if it is still meant.
     */
    private fun cards(s: RoomPlay) {
        if (s.closed) {
            if (askKey != ASK_CLOSED && answered != ASK_CLOSED) askClosed()
        } else {
            if (askKey == ASK_CLOSED) closeAsk()
            if (answered == ASK_CLOSED) answered = null
        }
        val link = s.link
        val pairing = s.pairing
        if (pairing != null) pairSent = false // the room answered Pair Phone
        val want = when {
            s.alone || s.closed || departed -> null // leaving: no card of the room's comes up while it answers
            link != null -> "$LINK$link/${s.canContinueAlone}"
            s.retry -> RETRY
            pairing != null -> "$PAIR${pairing.step}/${pairing.link}/${pairing.number}"
            trackDue -> TRACK
            else -> null
        }
        if (answered != null && answered != ASK_CLOSED && answered != want) answered = null // the room moved on
        val now = if (asking || want == answered) null else want
        val held = cardKey?.let { it.startsWith(LINK) || it.startsWith(PAIR) || it == TRACK || it == RETRY } == true
        if (held && now != cardKey) { dropCard(); sync() } // no longer meant, or a more pressing one is; what it covered comes back
        val wasPairing = pairingUp
        pairingUp = pairing != null
        if (wasPairing && pairing == null && s.phonePaired && panel == RoomButton.CHAT) back() // paired: the Chat card has said its piece
        if (now == null || now == cardKey || (now == TRACK && card != null)) return
        showCard(now) {
            when {
                link != null && now.startsWith(LINK) -> linkCard(s, link)
                now == RETRY -> screen.roomCard(screen.getString(R.string.room_file_unavailable), back = ::askLeave,
                    buttons = arrayOf(screen.getString(R.string.room_retry) to { bridge?.retry() },
                        screen.getString(R.string.room_leave) to ::askLeave))
                pairing != null && now.startsWith(PAIR) -> pairCard(pairing)
                else -> trackCard()
            }
        }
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

    /** The two ways out of the room this TV chooses (Leave Room?, the connection cards, Room Closed): from here until the room
     *  answers or the connection comes back, nothing of the room's shows ([departed]). */
    private fun exit() { departed = true; actions?.leave(); exitPlayer() }

    private fun goAlone() { departed = true; actions?.continueAlone() }

    /** Connection Lost (still trying) or Couldn't Reconnect: your face, then Exit or Continue Alone (the remote on the second).
     *  Back asks Leave Room?, which stays on top; Stay brings this back while the room is still out of reach. */
    private fun linkCard(s: RoomPlay, link: Link): Dialog {
        val lost = link == Link.LOST
        val alone = screen.getString(R.string.rp_continue_alone)
        val d = screen.roomCard(screen.getString(if (lost) R.string.rp_conn_lost else R.string.rp_conn_failed),
            screen.getString(if (lost) R.string.rp_reconnecting_dots else R.string.rp_conn_failed_body), back = ::askLeave,
            buttons = if (s.canContinueAlone) arrayOf(screen.getString(R.string.key_exit) to ::exit, alone to ::goAlone)
                else arrayOf(screen.getString(R.string.key_exit) to ::exit))
        (d.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) as? LinearLayout)?.addView(
            face(s.you?.seat, Ring.CHECKING), 0, LinearLayout.LayoutParams(screen.dp(84), screen.dp(84)).apply {
                topMargin = half(6); bottomMargin = half(23) }) // the face 55 px under the card's top, the title 52 px under its ring
        d.window?.decorView?.let { v ->
            (withText(v, screen.getString(R.string.key_exit)) as? RoomPill)?.first = true // the safe one, lit, as drawn
            withText(v, alone)?.requestFocus()
        }
        return d
    }

    private fun withText(v: View, words: String): View? {
        if (v is TextView && v.isFocusable && v.text.toString() == words) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) withText(v.getChildAt(i), words)?.let { return it }
        return null
    }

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

    /** The phone card: wider than a question, with smaller words, and what to scan or compare in the middle. A button with no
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
            minimumWidth = screen.dp(440)
            setPadding(screen.dp(32), half(47), screen.dp(32), screen.dp(18)) // 23.5: the sheet's 52 px from the card's top to the title's
            addView(label(screen.getString(title), Screen.SERIF_NAME, bold = true), LinearLayout.LayoutParams(-2, -2))
            addView(label(screen.getString(body), Screen.SMALL), LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(6) })
            if (middle != null) addView(middle, LinearLayout.LayoutParams(middleW, middleW.takeIf { it > 0 } ?: -2).apply { topMargin = if (middleW > 0) screen.dp(15) else half(21) }) // the digits as low as drawn
            addView(LinearLayout(screen).apply {
                pills.forEachIndexed { i, b -> addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = screen.dp(8) }) }
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = screen.dp(if (middle == null) 17 else 16) })
        }
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setContentView(box)
        d.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setLayout(-2, -2); setDimAmount(0.6f) }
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
    private val asking get() = askKey != null

    /** Leave Room?'s three shapes: 0 a guest, 1 the host with guests, 2 the host on their own. */
    private fun leaveShape(s: RoomPlay) = if (!s.canSeek) 0 else if (s.viewers.size > 1) 1 else 2

    /** Back over the picture, or Leave Room in People: Stay, Exit and Continue Alone, with the host's End
     *  for Everyone; the host on their own gets only Stay and Exit. The movie plays on. */
    fun askLeave() {
        val s = drawn ?: return
        if (s.alone) return
        leaveAsked = leaveShape(s)
        val body = when (leaveAsked) { 0 -> screen.getString(R.string.rp_leave_guest_body); 1 -> screen.getString(R.string.room_leave_host_body); else -> null }
        val more = if (leaveAsked == 2) emptyList() else listOfNotNull(screen.getString(R.string.rp_continue_alone) to ::goAlone,
            (screen.getString(R.string.room_end_everyone) to { if (drawn?.canSeek == true) actions?.endRoom() }).takeIf { leaveAsked == 1 })
        ask(ASK_LEAVE, screen.getString(R.string.room_leave_q), body, {},
            screen.getString(R.string.room_stay) to {}, screen.getString(R.string.key_exit) to ::exit, *more.toTypedArray())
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
            minWidth = screen.dp(120); id = View.generateViewId()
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
            title.text = screen.getString(R.string.rp_people_n, s.viewers.size)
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

    /** One person: face, name with You and Host after it, what they are doing, and "In Sync" on the right. */
    private inner class PersonRow(var viewer: Viewer) : LinearLayout(screen) {
        private val name = label("", Screen.BODY, bold = true).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
        private val you = label(screen.getString(R.string.lbx_you), Screen.LABEL_SP, bold = true, color = Screen.TUNGSTEN)
        private val host = label(screen.getString(R.string.room_host), Screen.LABEL_SP, bold = true, color = Screen.TUNGSTEN)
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
                    addView(you, LayoutParams(-2, -2).apply { marginStart = screen.dp(6) })
                    addView(host, LayoutParams(-2, -2).apply { marginStart = screen.dp(6) })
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
        const val DIALOG_SURFACE = 0xF01E1A16.toInt() // pickerSurface's own fill, at the picker's rounder corner
        const val CARD_FILL = 0xFF1E1A16.toInt() // the same fill, solid: the ring round the wait's "+1"
        const val BAR_FILL = 0xF20E0C0A.toInt() // BASE @ 95%: the wait's top bar
        const val BADGE_SP = 9f // 18 px: the wait's "+1"
        const val CHAT_W = 310 // dp: 620 px
        const val CHAT_GAP = 6
        const val CHAT_FADE_MS = 400L
        const val SHADE_W = 490 // dp: the chat shade, 980 x 560 px from the bottom-left corner
        const val SHADE_H = 280
        const val CHAT_ABOVE = 4 // dp: with the subtitles' own gap, the chat ends 24 px over a one-line cue
        const val LIFT_MS = 200L
        const val LIFT_HOLD_MS = 2000L
        const val RX_MS = 3_000L // a reaction line goes this long after its last press
        const val RX_IDLE_MS = 800L // a reaction line this quiet makes way first
        const val TYPED_OLD_MS = 4_000L // a typed line this old may make way for a reaction line
        const val CHAT_LIMIT = 6 // lines in the chat with reactions in it: typed (four at most) and reaction lines
        const val CHAT_OVER_BAR = 102 // dp: with the controls up, reaction lines end 204 px from the bottom, above the timeline row
        const val RUN_W = 280 // dp: a run of ten emoji and its count
        const val RUN_H = 23
        const val TRAY_IDLE_MS = 4_000L
        const val TRAY_ALONE = 20 // dp: the tray's bottom edge alone (where the buttons' is), and over the timeline row
        const val TRAY_WITH_BAR = 100
        const val CHAT_MENU_W = 230 // dp: 460 px
        const val PANEL_BOTTOM = 95 // dp: the React and Chat cards' bottom edge, above the buttons
        const val ASK_SCRIM = 0xE70E0C0A.toInt() // BASE @ 90%: Leave Room? and Room Closed over a film that plays on, as dark as drawn
        const val ASK_SCRIM_STOPPED = 0xDB0E0C0A.toInt() // BASE @ 86%: Room Closed, over the stopped film and the player's paused shade
        const val ASK_TITLE_SP = 28f // the player's own "Exit?"
        const val ASK_LEAVE = "leave"
        const val ASK_CLOSED = "closed"
        const val LINK = "link/"
        const val PAIR = "pair/"
        const val TRACK = "track"
        const val RETRY = "retry"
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
        var n = count; digitsN = 0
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
