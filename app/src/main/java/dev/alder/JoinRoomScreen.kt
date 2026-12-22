package dev.alder

import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Join Room: a four-digit code on a number pad, so the remote never needs a keyboard. Joining Room… covers it while the room
 * answers; a wrong code, a full room and the rest come as cards over it ([RoomUi.step]); once in, the lobby opens.
 */
class JoinRoomActivity : Screen() {
    private var code = ""
    private lateinit var tiles: List<TextView>
    private lateinit var join: RoomPill
    private lateinit var keys: List<View>
    private var asked = false // Join Room was pressed and the room hasn't answered: nothing more acts until it does
    private lateinit var joining: View
    private var card: Dialog? = null
    private var cardFor: RoomStep? = null
    private val redraw = {
        if (RoomUi.step != RoomStep.JOINING) asked = false // an answer (a refusal, or the lobby) ends the wait
        steps()
        if (!isFinishing && !isDestroyed) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profile = Profiles.active(this) ?: return finish()
        code = savedInstanceState?.getString("code").orEmpty()
        if (savedInstanceState == null && RoomUi.step?.name != intent.getStringExtra("roomResult")) RoomUi.step(null)
        intent.removeExtra("roomResult")
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BASE))
        val root = FrameLayout(this)
        root.addView(text(R.string.room_join, SERIF_HERO, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false }, at(96, 87))
        root.addView(nameChip(getString(R.string.room_joining_as), profile), at(96, 178, -2, 68))
        root.addView(text(R.string.room_code_label, SMALL, color = HomeStyle.WHITE).apply { includeFontPadding = false }, at(96, 282))
        tiles = List(RoomCode.LENGTH) { i ->
            text("", CODE, bold = true, color = HomeStyle.WHITE).apply {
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
        // Larger text pushes the drawn places past the screen: the pad moves left until it ends at the page margin.
        val over = maxOf(0, dp(1708 / 2) + dp(48) - resources.displayMetrics.widthPixels)
        keys = labels.mapIndexed { i, label ->
            val key = text(label, if (label.length == 1) SERIF_HERO else SMALL, bold = true, color = HomeStyle.WHITE).apply {
                gravity = Gravity.CENTER; isFocusable = true; includeFontPadding = false
                background = rounded(SEGMENT, 10)
                setOnFocusChangeListener { _, has ->
                    background = rounded(if (has) HomeStyle.WHITE else SEGMENT, 10)
                    setTextColor(if (has) BASE else HomeStyle.WHITE)
                }
                setOnClickListener { press(i, label) }
            }
            root.addView(key, at(1148 + i % 3 * 192, 150 + i / 3 * 164, 176, 148).apply { leftMargin -= over })
            key.id = View.generateViewId()
            key
        }
        // The pad's edges stop the remote (Left from 1 would reach Cancel, which shares the page); the sheet sends 7 there.
        keys.forEachIndexed { i, k -> if (i % 3 == 0 && i != 6) k.nextFocusLeftId = k.id else if (i % 3 == 2) k.nextFocusRightId = k.id }
        keys[6].nextFocusLeftId = cancel.id
        joining = joiningPage(profile, root)
        setContentView(root)
        render()
        keys[0].requestFocus()
        RoomUi.listen(redraw)
        steps()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("code", code)
    }

    override fun onDestroy() {
        RoomUi.unlisten(redraw)
        card?.dismiss()
        super.onDestroy()
    }

    /** Joining Room…: the circle with its ring turning, and Cancel, over the whole page. */
    private fun joiningPage(profile: Profile, root: FrameLayout): View {
        val cancel = RoomPill(this, getString(R.string.action_cancel), BUTTON_H, SMALL * 1.1f, 16).apply {
            setOnClickListener { RoomUi.actions?.cancelJoin() }
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(BASE)
            isClickable = true // it covers the page: nothing underneath is reachable
            visibility = View.GONE
            addView(View(context), LinearLayout.LayoutParams(1, dp(134)))
            addView(roomFace().apply { letter = profile.name.take(1).uppercase(); color = profile.color; ring = Ring.CHECKING },
                LinearLayout.LayoutParams(dp(100), dp(100)))
            addView(text(R.string.room_joining, SERIF_TITLE, bold = true, color = HomeStyle.WHITE).apply { includeFontPadding = false },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
            addView(cancel, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(24) })
        }
        page.tag = cancel
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        return page
    }

    /** Shows what [RoomUi.step] says: the Joining Room… page, a card, or nothing; and the lobby once the room has let this TV in. */
    private fun steps() {
        if (isFinishing || isDestroyed) return
        val step = RoomUi.step
        if (step == null && RoomUi.state != null) return RoomUi.openLobby(this)
        val onPage = step == RoomStep.JOINING
        if (onPage != (joining.visibility == View.VISIBLE)) {
            joining.visibility = if (onPage) View.VISIBLE else View.GONE
            if (onPage) (joining.tag as View).requestFocus()
        }
        if (cardFor == step) return
        card?.dismiss(); card = null; cardFor = step
        card = when (step) {
            null, RoomStep.JOINING -> null
            RoomStep.NO_ROOM, RoomStep.EXPIRED -> stepCard(step, first = { editCode() }, second = { leaveJoin() })
            RoomStep.SERVICE_DOWN -> stepCard(step, first = { retryJoin() }, second = { RoomUi.step(null) })
            else -> stepCard(step, first = { editCode() })
        }
    }

    /** Retry on Watch Together Is Unavailable: Join Room waits for the answer again, as after its own press. */
    private fun retryJoin() {
        RoomUi.step(null) // the card goes (and the wait with it) ...
        asked = true; render() // ... so the wait is set again before the room is asked
        RoomUi.actions?.join(code)
    }

    /** Edit Code, and Back to Join Room: the code goes and the remote lands on 1. */
    private fun editCode() {
        RoomUi.step(null)
        code = ""
        render()
        keys[0].requestFocus()
    }

    private fun leaveJoin() { RoomUi.step(null); finish() }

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
            tile.setTextColor(if (has) HomeStyle.WHITE else TEXT_3)
            tile.background = tileFace(i == code.length)
        }
        join.off = !RoomCode.complete(code) || asked
    }

    private fun tileFace(next: Boolean) = android.graphics.drawable.LayerDrawable(arrayOf(glass(10),
        rounded(0, 10).apply { if (next) setStroke(dp(2), TEXT) }))

    /** The remote's number keys and Delete type into the code as well. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (joining.visibility == View.VISIBLE) { // Back is its Cancel; the pad, the digits and Delete reach nothing; Volume, Mute and the rest are the window's
            if (keyCode == KeyEvent.KEYCODE_BACK) { if (event.repeatCount == 0) RoomUi.actions?.cancelJoin(); return true }
            if (keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DEL || digitOf(keyCode) != null) return true
            return super.onKeyDown(keyCode, event)
        }
        val digit = digitOf(keyCode)
        if (digit != null) { press(0, digit.toString()); return true }
        if (keyCode == KeyEvent.KEYCODE_DEL) { press(11, ""); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun digitOf(keyCode: Int) = when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (keyCode - KeyEvent.KEYCODE_0)
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> '0' + (keyCode - KeyEvent.KEYCODE_NUMPAD_0)
        else -> null
    }
}
