package dev.alder

import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.text.Layout
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import java.util.WeakHashMap

/** One page's open cards, and the listener that keeps what takes focus behind them at rest. */
private class Behind : ViewTreeObserver.OnGlobalFocusChangeListener {
    var cards = 0
    override fun onGlobalFocusChanged(old: View?, new: View?) { new?.let { it.onFocusChangeListener?.onFocusChange(it, false) } }
}

private val behind = WeakHashMap<Screen, Behind>()

/** True while a card is over this page: the page draws everything at rest, as the sheet draws every card over its page. */
internal val Screen.cardUp: Boolean get() = (behind[this]?.cards ?: 0) > 0

/**
 * Call right after [card] is shown. The page's focused view gets its own lost-focus call (each page keeps its own look: pill,
 * seat, row), a view that takes focus meanwhile is put at rest too, and the focused view gets the focus call back when the
 * last card closes.
 */
internal fun Screen.restBehind(card: Dialog) {
    val b = behind.getOrPut(this) { Behind() }
    if (b.cards++ == 0) {
        window.decorView.findFocus()?.let { it.onFocusChangeListener?.onFocusChange(it, false) }
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(b)
    }
    card.setOnDismissListener {
        if (--b.cards > 0) return@setOnDismissListener
        window.decorView.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(b)
        window.decorView.findFocus()?.let { it.onFocusChangeListener?.onFocusChange(it, true) }
    }
}

/**
 * The room's cards: a centred question or message with one to three buttons (Leave Room?, Use This Source?, the join and
 * create errors), and a person's menu. Each is a dialog on the app's own dialog surface; the first button starts focused,
 * and Back runs [back] (or only closes it). A button closes the card, then runs. The page behind a card is at rest ([restBehind]).
 */
internal fun Screen.roomCard(title: String, message: String? = null, note: String? = null, spinner: Boolean = false,
                             back: (() -> Unit)? = null, under: View? = null,
                             vararg buttons: Pair<String, () -> Unit>): Dialog {
    lateinit var dialog: Dialog
    val pills = buttons.map { (label, go) ->
        RoomPill(this, label, Screen.BUTTON_H, Screen.SMALL * 1.1f, 16).apply { setOnClickListener { dialog.dismiss(); go() } }
    }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = pickerSurface()
        setPadding(dp(32), dp(if (spinner) 28 else 25), dp(32), dp(24)) // less over a title: its font's own room above the letters makes up the sheet's gap
        if (spinner) addView(roomFace().apply { ringOnly = true; ring = Ring.CHECKING },
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(12) })
        val head = text(title, Screen.SERIF_TITLE, bold = true, color = HomeStyle.WHITE).apply { gravity = Gravity.CENTER }
        addView(head, LinearLayout.LayoutParams(-2, -2))
        under?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) }) } // Host a Watch Party!'s name chip
        val said = message?.let { text(it, Screen.BODY, color = HomeStyle.WHITE).apply { gravity = Gravity.CENTER }.also { t -> addView(t,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3); bottomMargin = dp(3) }) } } // the sheet's gaps: closer to the title
        val more = note?.let { text(it, Screen.BODY, color = HomeStyle.WHITE).apply { gravity = Gravity.CENTER }.also { t -> addView(t,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) }) } }
        val row = LinearLayout(context).apply {
            pills.forEachIndexed { i, pill -> addView(pill, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(8) }) }
        }
        addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(17) })
        wrapTo(maxOf(widthOf(head), widthOf(row), under?.let(::widthOf) ?: 0, if (spinner) dp(40) else 0), listOfNotNull(said, more))
    }
    dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE); setContentView(card) }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setDimAmount(0.6f)
    }
    fitCard(dialog, card)
    if (back != null) dialog.setOnCancelListener { back() }
    dialog.show()
    if (this !is PlayerActivity) restBehind(dialog)
    pills.firstOrNull()?.let { first ->
        if (under != null) { first.id = View.generateViewId(); under.nextFocusDownId = first.id } // Down from the chip
        first.requestFocus()
    }
    return dialog
}

/**
 * A card's window as wide as its words on one line each (every pill's full label), within the screen's margins. A wrap-width
 * dialog is first measured at the TV's preferred dialog width, and a pill's words broke there ("End for" without "Everyone").
 * Again after its words change (another host picked on Host a Watch Party!).
 */
internal fun Screen.fitCard(dialog: Dialog, card: View) {
    card.measure(View.MeasureSpec.makeMeasureSpec(resources.displayMetrics.widthPixels - 2 * dp(48), View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    dialog.window?.setLayout(card.measuredWidth, -2)
}

/** [v]'s width with nothing to hold it in. */
internal fun widthOf(v: View): Int {
    val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    v.measure(any, any)
    return v.measuredWidth
}

/**
 * A card whose widest sentence is its widest line by [Screen.dp] 40 or more wraps every sentence wider than [core] (the width of the
 * card's other content: title, buttons, code) to it, on two lines balanced so no word sits alone on the second; if any of them would
 * need three lines, none wraps.
 */
internal fun Screen.wrapTo(core: Int, lines: List<TextView>) {
    val over = lines.filter { widthOf(it) > core }
    if (over.none { it.measuredWidth - core >= dp(40) }) return
    val was = over.map { it.breakStrategy }
    for (t in over) {
        t.breakStrategy = Layout.BREAK_STRATEGY_BALANCED
        t.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        t.measure(View.MeasureSpec.makeMeasureSpec(core, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    }
    if (over.all { it.lineCount <= 2 }) over.forEach { it.maxWidth = core }
    else over.forEachIndexed { i, t -> t.breakStrategy = was[i] }
}

/** What each step of creating or joining a room says, and what its buttons are (the first is the safe one and starts focused). */
private class StepWords(val title: Int, val body: Int?, val first: Int, val second: Int? = null,
                        val spinner: Boolean = false, val backIsSecond: Boolean = false)

private fun words(step: RoomStep) = when (step) {
    RoomStep.CHECKING -> StepWords(R.string.room_checking_file, null, R.string.action_cancel, spinner = true)
    RoomStep.CREATING -> StepWords(R.string.room_creating, null, R.string.action_cancel, spinner = true)
    // The chosen copy did not open or failed its check: the room service was never asked, and the same copy fails again.
    RoomStep.BAD_FILE -> StepWords(R.string.room_file_unavailable, R.string.failure_advice_format, R.string.room_choose_another)
    RoomStep.UNAVAILABLE, RoomStep.SERVICE_DOWN ->
        StepWords(R.string.room_unavailable, R.string.room_try_later, R.string.room_retry, R.string.action_cancel, backIsSecond = true)
    RoomStep.BUSY -> StepWords(R.string.room_busy, R.string.room_try_later, R.string.room_retry, R.string.action_cancel, backIsSecond = true)
    RoomStep.UPDATE -> StepWords(R.string.room_update, R.string.room_update_body, R.string.key_exit)
    RoomStep.NO_ROOM -> StepWords(R.string.room_err_unavailable, R.string.room_err_unavailable_body, R.string.room_edit_code, R.string.action_cancel)
    RoomStep.EXPIRED -> StepWords(R.string.room_err_expired, R.string.room_err_unavailable_body, R.string.room_edit_code, R.string.action_cancel)
    RoomStep.FULL -> StepWords(R.string.room_err_full, R.string.room_err_full_body, R.string.room_back_to_join)
    RoomStep.CLOSED -> StepWords(R.string.rp_room_closed, null, R.string.room_back_to_join)
    RoomStep.REMOVED -> StepWords(R.string.room_err_removed, R.string.room_err_removed_body, R.string.room_back_to_join)
    RoomStep.TOO_MANY -> StepWords(R.string.room_err_limit, R.string.room_err_limit_body, R.string.room_back_to_join)
    RoomStep.JOINING -> throw IllegalArgumentException("Joining Room… is a page, not a card")
}

/**
 * The card for one [RoomStep] (not Joining, which is a page). [first] is its first button (Cancel when it is the only one),
 * [second] the Cancel after Retry or Edit Code; Back is the same as the button the design names (Cancel after Retry, the first button otherwise).
 */
internal fun Screen.stepCard(step: RoomStep, first: () -> Unit, second: () -> Unit = {}): Dialog {
    val w = words(step)
    val buttons = listOfNotNull(getString(w.first) to first, w.second?.let { getString(it) to second })
    return roomCard(getString(w.title), w.body?.let { getString(it) }, spinner = w.spinner,
        back = if (w.backIsSecond) second else first, buttons = buttons.toTypedArray())
}

/** Can't Play This Movie (a guest's TV has no copy that matches the host's): the error card's look, one button that leaves the room. */
internal fun Screen.noMatchCard(leave: () -> Unit): Dialog =
    roomCard(getString(R.string.room_cant_play), getString(R.string.room_cant_play_body), back = leave,
        buttons = arrayOf(getString(R.string.room_leave) to leave))

/** One line of a person's menu: its words and the line under them. */
internal class RoomOption(val label: String, val sub: String, val go: () -> Unit)

/** A menu row: dark on the app's white while the remote is on it. */
private class OptionRow(private val screen: Screen, private val option: RoomOption) : LinearLayout(screen) {
    private val label = screen.text(option.label, Screen.PICKER_ROW_SP, color = HomeStyle.WHITE).apply { includeFontPadding = false }
    private val sub = screen.text(option.sub, Screen.LABEL_SP, color = HomeStyle.WHITE).apply { includeFontPadding = false }
    private val white by lazy { screen.rounded(HomeStyle.WHITE, 8) }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        minimumHeight = screen.dp(40)
        setPadding(screen.dp(12), screen.dp(6), screen.dp(12), screen.dp(6)) // the card hugs the longest line: as much room after it as before
        addView(label)
        addView(sub, LayoutParams(-2, -2).apply { topMargin = screen.dp(2) })
        onFocusChangeListener = View.OnFocusChangeListener { _, has -> look(has) }
        look(false)
    }

    private fun look(has: Boolean) {
        background = if (has) white else null
        label.setTextColor(if (has) 0xFF141414.toInt() else HomeStyle.WHITE)
        sub.setTextColor(when {
            !has -> HomeStyle.WHITE
            screen is PlayerActivity -> 0xAD141414.toInt()
            else -> 0x73141414
        })
    }
}

/** Who they are and where they stand, then what the host or a guest can do about them. */
internal fun Screen.personMenu(name: String, line: String, options: List<RoomOption>): Dialog {
    lateinit var dialog: Dialog
    val rows = options.map { o -> OptionRow(this, o).apply { setOnClickListener { dialog.dismiss(); o.go() } } }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = pickerSurface()
        setPadding(dp(12), dp(18), dp(12), dp(12))
        minimumWidth = (rows.maxOfOrNull(::widthOf) ?: 0) + dp(24) // the rows fill the card, so their longest line sets it
        addView(text(name, Screen.PICKER_HEADING_SP, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12); marginEnd = dp(12) })
        addView(text(line, Screen.SMALL, color = HomeStyle.WHITE).apply { includeFontPadding = false },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12); marginEnd = dp(12); topMargin = dp(5) })
        rows.forEachIndexed { i, row -> addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (i == 0) 12 else 4) }) }
    }
    dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE); setContentView(card) }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setDimAmount(0.6f)
    }
    fitCard(dialog, card)
    dialog.show()
    if (this !is PlayerActivity) restBehind(dialog)
    rows.firstOrNull()?.requestFocus()
    return dialog
}
