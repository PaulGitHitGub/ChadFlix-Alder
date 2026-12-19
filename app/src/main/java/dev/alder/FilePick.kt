package dev.alder

/**
 * Watch Together's Choose a Source: the Sources list in pick mode (StreamsActivity, extra "together"). The rows are the
 * list's own; this adds the confirmation.
 */

/** OK on a file: Use This Source? Playback starts at the beginning, and a torrent says it shares the address. */
internal fun StreamsActivity.confirmFile(p2p: Boolean, use: () -> Unit) {
    roomCard(getString(R.string.room_use_file_q), getString(R.string.room_playback_start),
        note = if (p2p) getString(R.string.room_p2p_note) else null,
        buttons = arrayOf(getString(R.string.room_use_file) to use, getString(R.string.action_cancel) to {}))
}
