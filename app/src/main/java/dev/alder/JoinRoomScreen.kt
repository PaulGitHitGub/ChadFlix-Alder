package dev.alder

import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** Join Room: a four-digit code on a number pad, so the remote never needs a keyboard. */
class JoinRoomActivity : Screen() {
    private var code = ""
    private lateinit var tiles: List<TextView>
    private lateinit var join: RoomPill
    private lateinit var keys: List<View>
    private var asked = false // Join Room was pressed and the room hasn't answered: nothing more acts until it does
    private val redraw = {
        // An answer (a refusal, or the room's lobby) ends the wait; the lobby opens here once this TV is in.
        val step = RoomUi.step
        if (step != RoomStep.JOINING) asked = false
        if (!isFinishing && !isDestroyed) {
            if (step == null && RoomUi.state != null) RoomUi.openLobby(this) else render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profile = Profiles.active(this) ?: return finish()
        code = savedInstanceState?.getString("code").orEmpty()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BASE))
        val root = FrameLayout(this)
        root.addView(text(R.string.room_join, SERIF_HERO, bold = true).apply { includeFontPadding = false }, at(96, 87))
        root.addView(nameChip(getString(R.string.room_joining_as), profile), at(96, 178, -2, 68))
        root.addView(text(R.string.room_code_label, SMALL, color = TEXT_2).apply { includeFontPadding = false }, at(96, 282))
        tiles = List(RoomCode.LENGTH) { i ->
            text("", CODE, bold = true).apply {
                gravity = Gravity.CENTER; includeFontPadding = false
                root.addView(this, at(96 + i * 136, 322, 120, 152))
            }
        }
        join = RoomPill(this, getString(R.string.room_join), BUTTON_H, SMALL * 1.1f, 16, first = true).apply {
            tag = "join"
            setOnClickListener {
                if (off || asked) return@setOnClickListener
                asked = true; render()
                RoomUi.actions?.join(code)
            }
        }
        root.addView(join, at(96, 564, -2, 68))
        val cancel = RoomPill(this, getString(R.string.action_cancel), BUTTON_H, SMALL * 1.1f, 16).apply { id = View.generateViewId(); setOnClickListener { finish() } }
        root.addView(cancel, at(310, 564, -2, 68))
        // The number pad: 1 to 9, then Clear, 0 and Delete.
        val labels = (1..9).map { it.toString() } + listOf(getString(R.string.action_clear), "0", getString(R.string.search_delete))
        keys = labels.mapIndexed { i, label ->
            val key = text(label, if (label.length == 1) SERIF_HERO else SMALL, bold = true).apply {
                gravity = Gravity.CENTER; isFocusable = true; includeFontPadding = false
                background = rounded(SEGMENT, 10)
                setOnFocusChangeListener { _, has ->
                    background = rounded(if (has) HomeStyle.WHITE else SEGMENT, 10)
                    setTextColor(if (has) BASE else TEXT)
                }
                setOnClickListener { press(i, label) }
            }
            root.addView(key, at(1148 + i % 3 * 192, 150 + i / 3 * 164, 176, 148))
            key.id = View.generateViewId()
            key
        }
        // The pad's edges stop the remote (Left from 1 would reach Cancel, which shares the page); the sheet sends 7 there.
        keys.forEachIndexed { i, k -> if (i % 3 == 0 && i != 6) k.nextFocusLeftId = k.id else if (i % 3 == 2) k.nextFocusRightId = k.id }
        keys[6].nextFocusLeftId = cancel.id
        setContentView(root)
        render()
        keys[0].requestFocus()
        RoomUi.listen(redraw)
    }

    override fun onDestroy() {
        RoomUi.unlisten(redraw)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("code", code)
    }

    private fun press(index: Int, label: String) {
        if (asked) return
        val next = when (index) {
            9 -> ""
            11 -> RoomCode.delete(code)
            else -> RoomCode.add(code, label[0])
        }
        if (next == code) return
        code = next
        render()
        if (RoomCode.complete(code)) join.requestFocus() // the fourth digit lands on Join Room
    }

    private fun render() {
        tiles.forEachIndexed { i, tile ->
            val has = i < code.length
            tile.text = if (has) code[i].toString() else "•"
            tile.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (has) CODE else BODY)
            tile.setTextColor(if (has) TEXT else TEXT_3)
            tile.background = tileFace(i == code.length)
        }
        join.off = !RoomCode.complete(code) || asked
    }

    private fun tileFace(next: Boolean) = android.graphics.drawable.LayerDrawable(arrayOf(glass(10),
        rounded(0, 10).apply { if (next) setStroke(dp(2), TEXT) }))

    /** The remote's number keys and Delete type into the code as well. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val digit = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (keyCode - KeyEvent.KEYCODE_NUMPAD_0)
            else -> null
        }
        if (digit != null) { press(0, digit.toString()); return true }
        if (keyCode == KeyEvent.KEYCODE_DEL) { press(11, ""); return true }
        return super.onKeyDown(keyCode, event)
    }
}
