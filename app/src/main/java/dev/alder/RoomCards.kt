package dev.alder

import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The room's cards: a centred question or message with one to three buttons (Leave Room?, Use This File?, the join and
 * create errors), and a person's menu. Each is a dialog on the app's own dialog surface; the first button starts focused,
 * and Back runs [back] (or only closes it). A button closes the card, then runs.
 */
internal fun Screen.roomCard(title: String, message: String? = null, note: String? = null, spinner: Boolean = false,
                             wide: Boolean = false, back: (() -> Unit)? = null, under: View? = null,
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
        minimumWidth = dp(if (wide) 424 else 380) // as wide as its words when they are wider (Update Required)
        if (spinner) addView(roomFace().apply { ringOnly = true; ring = Ring.CHECKING },
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(12) })
        addView(text(title, Screen.SERIF_TITLE, bold = true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2))
        under?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) }) } // Host Movie's name chip
        message?.let { addView(text(it, Screen.BODY, color = Screen.TEXT_2).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3); bottomMargin = dp(3) }) } // the sheet's gaps: closer to the title
        note?.let { addView(text(it, Screen.BODY, color = Screen.TEXT_3).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) }) }
        addView(LinearLayout(context).apply {
            pills.forEachIndexed { i, pill -> addView(pill, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(8) }) }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(17) })
    }
    dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE); setContentView(card) }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setLayout(-2, -2)
        setDimAmount(0.6f)
    }
    if (back != null) dialog.setOnCancelListener { back() }
    dialog.show()
    pills.firstOrNull()?.requestFocus()
    return dialog
}

/** What each step of creating or joining a room says, and what its buttons are (the first is the safe one and starts focused). */
private class StepWords(val title: Int, val body: Int?, val first: Int, val second: Int? = null,
                        val spinner: Boolean = false, val backIsSecond: Boolean = false)

private fun words(step: RoomStep) = when (step) {
    RoomStep.CHECKING -> StepWords(R.string.room_checking_file, null, R.string.action_cancel, spinner = true)
    RoomStep.CREATING -> StepWords(R.string.room_creating, null, R.string.action_cancel, spinner = true)
    RoomStep.UNAVAILABLE, RoomStep.SERVICE_DOWN ->
        StepWords(R.string.room_unavailable, R.string.room_try_later, R.string.room_retry, R.string.action_cancel, backIsSecond = true)
    RoomStep.BUSY -> StepWords(R.string.room_busy, R.string.room_try_later, R.string.room_retry, R.string.action_cancel, backIsSecond = true)
    RoomStep.CANT_USE -> StepWords(R.string.room_cant_use, R.string.room_cant_use_host, R.string.room_choose_another,
        R.string.action_cancel, backIsSecond = true)
    RoomStep.UPDATE -> StepWords(R.string.room_update, R.string.room_update_body, R.string.key_exit)
    RoomStep.NO_ROOM -> StepWords(R.string.room_err_unavailable, R.string.room_err_unavailable_body, R.string.room_edit_code, R.string.action_cancel)
    RoomStep.EXPIRED -> StepWords(R.string.room_err_expired, R.string.room_err_unavailable_body, R.string.room_edit_code, R.string.action_cancel)
    RoomStep.FULL -> StepWords(R.string.room_err_full, R.string.room_err_full_body, R.string.room_back_to_join)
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

/** One line of a person's menu: its words, the line under them, and whether it can be used now. */
internal class RoomOption(val label: String, val sub: String, val off: Boolean = false, val go: () -> Unit)

/** A menu row: dark on the app's white while the remote is on it. A row that can't be used is dimmed, never hidden. */
private class OptionRow(private val screen: Screen, private val option: RoomOption) : LinearLayout(screen) {
    private val label = screen.text(option.label, PICKER_ROW, color = Screen.TEXT).apply { includeFontPadding = false }
    private val sub = screen.text(option.sub, Screen.LABEL_SP, color = Screen.TEXT_2).apply { includeFontPadding = false }
    private val white by lazy { screen.rounded(HomeStyle.WHITE, 8) }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        minimumHeight = screen.dp(40)
        setPadding(screen.dp(12), screen.dp(6), screen.dp(4), screen.dp(6)) // the longest line fits its row with no room to spare
        addView(label)
        addView(sub, LayoutParams(-2, -2).apply { topMargin = screen.dp(2) })
        onFocusChangeListener = View.OnFocusChangeListener { _, has -> look(has) }
        look(false)
    }

    private fun look(has: Boolean) {
        background = if (has) white else null
        label.setTextColor(when { has && option.off -> 0x9E141414.toInt(); has -> 0xFF141414.toInt(); option.off -> Screen.TEXT_3; else -> Screen.TEXT })
        sub.setTextColor(when { has -> 0xAD141414.toInt(); option.off -> Screen.TEXT_3; else -> Screen.TEXT_2 })
    }

    companion object { const val PICKER_ROW = 13.5f }
}

/** Who they are and where their file stands, then what the host or a guest can do about them. */
internal fun Screen.personMenu(name: String, line: String, options: List<RoomOption>): Dialog {
    lateinit var dialog: Dialog
    val rows = options.map { o -> OptionRow(this, o).apply { setOnClickListener { if (!o.off) { dialog.dismiss(); o.go() } } } }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = pickerSurface()
        setPadding(dp(12), dp(18), dp(12), dp(12))
        addView(text(name, 15f, bold = true).apply { includeFontPadding = false }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        addView(text(line, Screen.SMALL, color = Screen.TEXT_2).apply { includeFontPadding = false },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12); topMargin = dp(5) })
        rows.forEachIndexed { i, row -> addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (i == 0) 12 else 4) }) }
    }
    dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE); setContentView(card) }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setLayout(dp(296), -2) // the design draws 280; the longest line needs the extra to stay on one line in the app's own Inter
        setDimAmount(0.6f)
    }
    dialog.show()
    rows.firstOrNull()?.requestFocus()
    return dialog
}

/** The light message pill at the foot of a panel ("Others can't match this file."), which goes on its own. */
internal fun Screen.footNote(words: String): TextView = text(words, Screen.SMALL * 1.04f, bold = true, color = Screen.BASE).apply {
    includeFontPadding = false
    gravity = Gravity.CENTER
    background = rounded(HomeStyle.WHITE, 17)
    setPadding(dp(17), dp(8), dp(17), dp(8))
}
