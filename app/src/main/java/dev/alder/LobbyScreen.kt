package dev.alder

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTrackNameProvider

import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The lobby, host's and guest's: the title, how many are Ready, the buttons that fit who you are, and the six places. A guest
 * still finding the room's file sees where that stands in the headline's place; a circle opens that person's menu.
 * Everything here is drawn from [RoomUi.state]; a start under way adds the countdown card over it.
 */
class LobbyActivity : Screen() {
    private val redraw = { render() }
    private val scene by lazy { ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }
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
    private var artShown: String? = null
    private var logoShown: String? = null
    private var titleShown: String? = null
    private var pressed: String? = null // a button that acts once: off from its press until the room's state moves on
    private var parked = false // Start could not take the first focus, so it is elsewhere: no key since
    private var drawn: RoomState? = null
    private var shown: List<String> = emptyList() // the buttons' keys and words, to rebuild the row only when they change
    private var counting: CountCard? = null
    private var leaveAfterStop = false // Back on the countdown stopped the start: Leave Room? is asked once the card has gone
    private var card: Dialog? = null // the question or menu open over the lobby, if any
    private var cantPlay: Dialog? = null // Can't Play This Movie, while the state says so
    private var cardSeat: String? = null // whose menu or question the open card is, so it goes when they do
    private var first = true

    private class CountCard(val dialog: Dialog, val digit: TextView, val host: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RoomUi.state == null) return finish()
        val root = FrameLayout(this).apply { clipChildren = false }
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
        factsText = text("", SMALL, color = HomeStyle.WHITE).apply { includeFontPadding = false }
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
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BASE))
        setContentView(FrameLayout(this).apply {
            addView(scene, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply { background = scrim() }, FrameLayout.LayoutParams(-1, -1))
            addView(root, FrameLayout.LayoutParams(-1, -1))
        })
        RoomUi.listen(redraw)
        render()
        if (intent.getBooleanExtra(ASK_LEAVE, false)) askLeave() // still open from Movie Finished when the new movie came
    }

    override fun onResume() {
        super.onResume()
        onScreen = true
        if (::ends.isInitialized) endsTick.run()
    }

    override fun onPause() {
        onScreen = false
        if (::ends.isInitialized) endsTick.stop()
        super.onPause()
    }

    override fun onDestroy() {
        if (::ends.isInitialized) endsTick.stop()
        RoomUi.unlisten(redraw)
        counting?.dialog?.dismiss()
        card?.dismiss()
        super.onDestroy()
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val s = RoomUi.state ?: return finish()
        if (s.finished != null) { openFinished(); return finish() } // the movie is over: Movie Finished, then a new lobby
        val me = s.you
        if (s.art != artShown) { artShown = s.art; Images.load(s.art, scene, resources.displayMetrics.widthPixels, urgent = true) }
        if (s.logo != logoShown || s.title != titleShown || first) showTitle(s)
        val matched = drawn?.matching == true && !s.matching
        if (s != drawn) { drawn = s; pressed = null }
        cert.text = s.cert ?: ""; cert.visibility = if (s.cert == null) View.GONE else View.VISIBLE
        factsText.text = (if (s.cert == null) "" else HomeStyle.SEP) + s.facts.joinToString(HomeStyle.SEP)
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
        cardSeat?.let { id -> if (s.seats.none { it.id == id }) { card?.dismiss(); card = null; cardSeat = null } } // they left: their menu goes
        // After the TV finds its copy (the lobby's first focus then), and before a card opens over the page, which then draws it at rest.
        if (matched || first && !s.matching) { first = false; startFocus(s) }
        // The host has not touched the remote since: OK should start the film now, not open the sources.
        else if (parked && s.isHost && s.startBlock == null)
            (pills.findViewWithTag<View>("start") as? RoomPill)?.takeUnless { it.off }?.let { parked = false; it.requestFocus() }
        countdown(s)
        noMatch(s)
    }

    private fun showEnds() {
        ends.visibility = if (HomeStyle.showEndsAt(ends, endsLeftMs, mediumFace, semiBoldFace, endsLead)) View.VISIBLE else View.GONE
        status.visibility = if (sub.visibility == View.GONE && ends.visibility == View.GONE) View.GONE else View.VISIBLE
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
            Spec("audio", getString(R.string.player_audio_subtitles), false, false) { a?.audioAndSubtitles() },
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

    /** The 10 … 1 card over the lobby while a start is under way. A guest can still step back with Not Ready; the host, Cancel. */
    private fun countdown(s: RoomState) {
        val card = counting
        if (s.seconds <= 0 || !s.isHost && s.you?.status != SeatStatus.READY) {
            counting = null; card?.dialog?.dismiss()
            // Leave Room? follows a Back that stopped the start; a start that went ahead anyway (the stop came too late) just goes.
            val stopped = s.cancelled || (!s.isHost && s.you?.status != SeatStatus.READY)
            val ask = card != null && leaveAfterStop && stopped
            leaveAfterStop = false
            if (ask) askLeave()
            return
        }
        if (card != null && card.host == s.isHost) { card.digit.text = s.seconds.toString(); return }
        card?.dialog?.dismiss()
        this.card?.dismiss(); this.card = null; cardSeat = null // a menu or question open under the countdown goes when it starts
        val dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val digit = text(s.seconds.toString(), CODE, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }
        val stop = RoomPill(this, getString(if (s.isHost) R.string.action_cancel else R.string.room_not_ready), BUTTON_H, SMALL * 1.1f, 16)
            .apply { setOnClickListener { if (!off) { off = true; stopStart() } } } // once: the room answers by moving on
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = pickerSurface()
            setPadding(dp(32), dp(26), dp(32), dp(24))
            addView(text(R.string.room_starting, SERIF_TITLE, bold = true, color = HomeStyle.WHITE), LinearLayout.LayoutParams(-2, -2))
            addView(digit, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(13) / 2 })
            addView(stop, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
        }
        dialog.setContentView(panel)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setDimAmount(0.6f)
        }
        fitCard(dialog, panel) // as wide as its words, like the room's other cards
        // Back is the button's own press: the card stays (its button off) until the room answers, never closing and coming
        // back with the next second's state. Then Leave Room? is asked, as the sheet has it.
        dialog.setCancelable(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !stop.off) { leaveAfterStop = true; stop.performClick() }
                true
            } else false
        }
        dialog.show()
        restBehind(dialog)
        stop.requestFocus()
        counting = CountCard(dialog, digit, s.isHost)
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

    /** Change only this TV's paused copy. Recheck ownership if the title moved under the list. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal fun chooseRoomTracks(player: ExoPlayer, current: () -> Boolean) {
        val names = DefaultTrackNameProvider(resources)
        val rows = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        val checked = mutableSetOf<Int>()
        val groups = player.currentTracks.groups
        for (type in listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
            if (type == C.TRACK_TYPE_TEXT) {
                if (groups.none { it.type == type && it.isSelected }) checked.add(rows.size)
                rows.add(getString(R.string.subtitles_off))
                actions.add {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(type).setTrackTypeDisabled(type, true).build()
                }
            }
            val section = getString(if (type == C.TRACK_TYPE_AUDIO) R.string.tab_audio else R.string.tab_subtitles)
            for (group in groups.filter { it.type == type }) {
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    if (group.isTrackSelected(i)) checked.add(rows.size)
                    rows.add("$section · " + names.getTrackName(group.getTrackFormat(i)))
                    actions.add {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                    }
                }
            }
        }
        choose(getString(R.string.player_audio_subtitles), rows, checkedRows = checked) { if (current()) actions[it]() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A press that moves or uses the remote. Not the release of the OK that opened the lobby, nor the volume.
        if (event.action == KeyEvent.ACTION_DOWN && !event.isSystem) parked = false
        return super.dispatchKeyEvent(event)
    }

    /** Back asks about leaving, as Leave Room does. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0) { askLeave(); return true }
        return super.onKeyDown(keyCode, event)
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
    }
}
