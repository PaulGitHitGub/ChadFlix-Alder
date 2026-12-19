package dev.alder

import android.view.View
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

/** The Story So Far's heading, and where its text stops: "Up to 1:06:00" for the room's 1:10:00 cut ([RecapText.shownEnd]). */
internal fun Screen.recapTitle(): String = getString(R.string.room_recap_title)
internal fun Screen.recapUpTo(late: RoomLate): String =
    getString(R.string.room_recap_up_to, clockText((RecapText.shownEnd(late.recapAt) / 1000).toInt()))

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
