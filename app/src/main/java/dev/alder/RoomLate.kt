package dev.alder

import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The lobby's words for a guest who arrives while the movie plays (G7): "Movie in Progress", then where their file stands (or
 * Catching Up once they've pressed Ready), then where the group is: "Join at 1:12:40", or "Paused at 1:12:40".
 */
internal fun Screen.lateLine(s: RoomState): String {
    val me = s.you ?: return ""
    return if (me.status == SeatStatus.READY) getString(R.string.room_catching_up) else seatWord(me)
}

internal fun Screen.lateWhere(late: RoomLate): String =
    getString(if (late.paused) R.string.room_paused_at else R.string.room_join_at, clockText((late.position / 1000).toInt()))

/**
 * The Story So Far's compact card (design/recap-persist), the lobby's and the film's: 704 px wide, 32 px padding, the lobby's
 * card surface; a 40 px heading row ("The Story So Far · Up to 1:06:00", and with [hint] "OK to Close" at its end, the film's
 * only), 16 px, then the text at 25 / 34 px, at most [LINES] lines and "…". Never focusable. Its words are set once a recap
 * comes ([bind]); it lays out only then, never while it fades.
 */
internal class RecapCard(screen: Screen, hint: Boolean) : LinearLayout(screen) {
    private val head = screen.text("", Screen.BODY, bold = true).apply {
        includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL
        setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        minHeight = size(screen, 20) // its 40 px line, taller at Large text; after setSingleLine, whose setLines(1) would replace it
    }
    val body: TextView = screen.text("", Screen.SMALL, color = Screen.TEXT_2).apply { maxLines = LINES; ellipsize = TextUtils.TruncateAt.END }
    private val title = screen.getString(R.string.room_recap_title)
    private val face = screen.mediumFace

    init {
        orientation = VERTICAL
        background = screen.pickerSurface(14)
        val pad = size(screen, 16)
        setPadding(pad, pad, pad, pad)
        visibility = GONE; alpha = 0f
        addView(LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(head, LayoutParams(0, -2, 1f))
            if (hint) addView(screen.text(R.string.room_recap_hint, Screen.SMALL, color = Screen.TEXT_3).apply { includeFontPadding = false; setSingleLine() },
                LayoutParams(-2, -2).apply { marginStart = screen.dp(12) })
        }, LayoutParams(-1, -2))
        addView(body, LayoutParams(-1, -2).apply { topMargin = size(screen, 8) })
    }

    /** [words] and the room's cut [at] they stop at: "Up to 1:06:00" for a 1:10:00 cut ([RecapText.shownEnd]), smaller, in the body's colour. */
    fun bind(screen: Screen, words: String, at: Long) {
        val end = screen.getString(R.string.room_recap_up_to, clockText((RecapText.shownEnd(at) / 1000).toInt()))
        head.text = SpannableString(title + Screen.DOT + end).apply {
            setSpan(RelativeSizeSpan(Screen.SMALL / Screen.BODY), title.length, length, 0)
            setSpan(ForegroundColorSpan(Screen.TEXT_2), title.length, length, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) setSpan(android.text.style.TypefaceSpan(face), title.length, length, 0)
        }
        body.text = words
    }

    companion object {
        /** Its width: 704 px, and at Large text the whole card 1.15 times (the app's Large grows dp already; the TV's own font
         *  size grows only the words, so the box follows them). */
        fun width(screen: Screen) = size(screen, W_DP)

        /** The film's corner gap ([GAP_DP]): the faces' own corner, so it does not grow with the TV's font size; rounded (60 at
         *  the app's Large, not 59). */
        fun gap(screen: Screen) = Math.round(GAP_DP * screen.resources.displayMetrics.density)

        /** [dp] of the card's box (width, padding, gaps), grown with the words at the TV's own font size, rounded as the mock
         *  rounds (36.8 is 37, not 36). */
        private fun size(screen: Screen, dp: Int) =
            Math.round(dp * screen.resources.displayMetrics.density * maxOf(1f, screen.resources.configuration.fontScale))
        const val LINES = 8
        const val W_DP = 352 // 704 px
        const val GAP_DP = 26 // the film's card: 52 px from the top and its side, the faces' own corner (B)
        const val LOBBY_DP = 48 // the lobby's: top 96 px, right edge 1824 (the page's margins)
    }
}

/**
 * The note at the lobby's top: Start Cancelled after a stopped start; New Movie {title} or Source Changed once, when the room
 * comes back to the lobby with another movie or another file (H10).
 */
internal fun Screen.lobbyNote(s: RoomState, note: View, words: TextView, sub: TextView) {
    val change = s.change
    note.visibility = if (s.cancelled || change != null) View.VISIBLE else View.GONE
    if (note.visibility != View.VISIBLE) return
    words.setText(when {
        s.cancelled -> R.string.room_start_cancelled
        change == RoomLobby.Change.MOVIE -> R.string.room_new_movie
        else -> R.string.room_file_changed
    })
    sub.text = when {
        s.cancelled -> getString(R.string.room_waiting_everyone)
        change == RoomLobby.Change.MOVIE -> s.title
        else -> getString(R.string.room_presses_ready)
    }
}
