package dev.alder

import android.graphics.drawable.GradientDrawable
import android.widget.TextView

/**
 * Watch Together's Choose a File: the Sources list in pick mode (StreamsActivity, extra "together"). The rows are the
 * list's own; this adds who can match, the confirmation, and what the list says when nothing can be used.
 */

/** Can Match: the file the room can check on every TV. The room service decides ([RoomUi.canMatch]); until then the guests' own rule. */
internal fun StreamsActivity.canMatch(s: Stream): Boolean = RoomUi.canMatch?.invoke(s) ?: (s.isVideo && StreamsResolver.notUncached(s))

/** Can Match: BASE on the tungsten fill (like BEST MATCH elsewhere). */
internal fun StreamsActivity.matchTag(can: Boolean): TextView =
    if (can) card(getString(R.string.room_can_match), Screen.BASE).apply { background = rounded(Screen.TUNGSTEN, 4); setPadding(dp(6), dp(2), dp(6), dp(2)) }
    else card(getString(R.string.room_cant_match), Screen.TEXT).apply {
        (background as GradientDrawable).setStroke(dp(1), HomeStyle.LIST_RED)
    }

/** BEST MATCH keeps its words here, on a quiet chip: the tungsten one is for Can Match. */
internal fun StreamsActivity.bestTogether(): TextView =
    card(getString(R.string.streams_best_match).uppercase(), Screen.TEXT).apply {
        background = rounded(Screen.GLASS_EDGE, 4)
        setPadding(dp(6), dp(2), dp(6), dp(2))
    }

/** OK on a file everyone can match: Use This File? Playback starts at the beginning, and a torrent says it shares the address. */
internal fun StreamsActivity.confirmFile(p2p: Boolean, use: () -> Unit) {
    roomCard(getString(R.string.room_use_file_q), getString(R.string.room_playback_start),
        note = if (p2p) getString(R.string.room_p2p_note) else null,
        buttons = arrayOf(getString(R.string.room_use_file) to use, getString(R.string.action_cancel) to {}))
}

/** The list has no file everyone can use: Retry reloads it, Back to Details (and Back) leaves. */
internal fun StreamsActivity.noUsableFile(retry: () -> Unit, back: () -> Unit) {
    roomCard(getString(R.string.room_no_file), getString(R.string.room_no_file_body), back = back,
        buttons = arrayOf(getString(R.string.room_retry) to retry, getString(R.string.room_back_to_details) to back))
}
