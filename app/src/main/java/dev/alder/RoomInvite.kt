package dev.alder

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The invite (H5): the room's code in four tiles, for the host (the code is how people join; there is no link or QR). Right after the room is made it says Room Created
 * and Open Lobby; from the lobby's Invite People (or an open place) it says Invite People and Close. New Code asks first; End
 * Room asks as the lobby does. The faces of everyone who joined line up under it as they come in. Drawn from [RoomUi.state].
 */
class InviteActivity : Screen() {
    private val again by lazy { intent.getBooleanExtra(AGAIN, false) }
    private val redraw = { render() }
    private val scene by lazy { ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }
    private lateinit var tiles: List<TextView>
    private lateinit var joined: LinearLayout
    private lateinit var joinedWords: TextView
    private lateinit var faces: List<RoomFace>
    private var artShown: String? = null
    private var card: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RoomUi.state?.isHost != true || RoomUi.state?.code.isNullOrEmpty()) return finish()
        // One column in the middle: the code is how people join (no QR: a room has no link to share).
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        fun line(view: View, top: Int) = column.addView(view, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(top) })
        line(text(if (again) R.string.room_invite else R.string.room_created, SERIF_HERO, bold = true).apply { includeFontPadding = false }, 0)
        line(text(R.string.room_anyone_join, BODY, color = TEXT_2).apply { includeFontPadding = false }, 6)
        line(text(R.string.room_code_label, SMALL, color = TEXT_2).apply { includeFontPadding = false }, 26)
        val code = LinearLayout(this)
        tiles = List(RoomCode.LENGTH) { i ->
            text("", CODE, bold = true).apply {
                gravity = Gravity.CENTER; includeFontPadding = false
                background = glass(10)
                code.addView(this, LinearLayout.LayoutParams(dp(64), dp(80)).apply { if (i > 0) marginStart = dp(7) })
            }
        }
        line(code, 12)
        val pills = LinearLayout(this)
        fun addPill(key: String, words: Int, first: Boolean, go: () -> Unit) = RoomPill(this, getString(words), BUTTON_H, SMALL * 1.1f, 16, first)
            .apply { tag = key; setOnClickListener { go() } }
            .also { pills.addView(it, LinearLayout.LayoutParams(-2, -2).apply { if (pills.childCount > 0) marginStart = dp(8) }) }
        val main = addPill("lobby", if (again) R.string.room_close else R.string.room_open_lobby, true) { openLobby() }
        addPill("new", R.string.room_new_code, false) { askNewCode() }
        addPill("end", R.string.room_end, false) { askEnd() }
        // The row's two ends stop the remote.
        main.id = View.generateViewId(); main.nextFocusLeftId = main.id
        pills.getChildAt(2).let { it.id = View.generateViewId(); it.nextFocusRightId = it.id }
        line(pills, 22)
        line(text(R.string.room_share_trust, SMALL, color = TEXT_3).apply { includeFontPadding = false }, 26)
        faces = List(RoomState.MAX_SEATS - 1) { roomFace() }
        joinedWords = text("", SMALL).apply { includeFontPadding = false }
        joined = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            faces.forEach { addView(it, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }) }
            addView(joinedWords)
        }
        line(joined, 14)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(BASE))
        setContentView(FrameLayout(this).apply {
            addView(scene, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply { setBackgroundColor(DEEP) }, FrameLayout.LayoutParams(-1, -1))
            // Top-anchored where the alone page centres it: the joined line comes in under the rest and moves nothing.
            addView(column, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(126) })
        })
        RoomUi.listen(redraw)
        render()
        main.requestFocus()
    }

    override fun onDestroy() {
        RoomUi.unlisten(redraw)
        card?.dismiss()
        super.onDestroy()
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val s = RoomUi.state?.takeIf { it.isHost && it.code.isNotEmpty() && it.finished == null } ?: return finish() // the room closed, ended or moved on
        if (s.art != artShown) { artShown = s.art; Images.load(s.art, scene, resources.displayMetrics.widthPixels, urgent = true) }
        tiles.forEachIndexed { i, t -> t.text = s.code.getOrNull(i)?.toString() ?: "" }
        val guests = s.seats.filter { !it.host }
        faces.forEachIndexed { i, f ->
            val p = guests.getOrNull(i)
            f.visibility = if (p == null) View.GONE else View.VISIBLE
            if (p != null) { f.letter = p.name.take(1).uppercase(); f.color = p.color }
        }
        joinedWords.text = resources.getQuantityString(R.plurals.room_people_joined, guests.size, guests.size)
        joined.visibility = if (guests.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Open Lobby (or Close): the lobby is under this page, so it simply goes. */
    private fun openLobby() = finish()

    private fun mediaKey(event: KeyEvent) = (RoomUi.actions as? RoomAdapter)?.inviteKey(this, event) == true

    override fun dispatchKeyEvent(event: KeyEvent) = mediaKey(event) || super.dispatchKeyEvent(event)

    private fun show(next: Dialog) {
        card?.takeIf { it !== next }?.dismiss()
        next.setOnKeyListener { _, _, event -> mediaKey(event) }
        card = next
    }

    private fun askNewCode() {
        val code = RoomUi.state?.code ?: return
        show(confirmNewCode { if (RoomUi.state?.code == code) RoomUi.actions?.newCode() })
    }

    private fun askEnd() = show(askEndRoom())

    /** Back opens the lobby, as Open Lobby and Close do; the code stays valid. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0) { openLobby(); return true }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        const val AGAIN = "again"
        /** The deep dim the invite and Movie Finished lay over the title's picture (the mock's 86% of the page's own dark). */
        internal val DEEP = (0xDB shl 24) or (BASE and 0xFFFFFF)
    }
}

internal fun Screen.confirmNewCode(replace: () -> Unit) = roomCard(getString(R.string.room_replace_q), getString(R.string.room_replace_body),
    buttons = arrayOf(getString(R.string.action_cancel) to {}, getString(R.string.room_replace) to replace))

/** Invite People (the lobby's button, an open place): the invite page over the screen that asked. */
internal fun Activity.openInvite() {
    val adapter = RoomUi.actions as? RoomAdapter
    if (adapter != null && RoomUi.state?.code.isNullOrEmpty() && this is Screen) return adapter.replaceMissingCode(this)
    startActivity(Intent(this, InviteActivity::class.java).putExtra(InviteActivity.AGAIN, true))
}

/** The room was just made: the lobby, with Room Created over it for the host. */
internal fun Activity.openNewRoom() = startActivities(arrayOf(Intent(this, LobbyActivity::class.java), Intent(this, InviteActivity::class.java)))
