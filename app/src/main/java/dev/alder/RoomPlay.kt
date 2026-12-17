package dev.alder

/**
 * The movie's room screens (the faces up in the corner, the one-line notice, the wait card, chat lines, reactions, the
 * People panel) read one [RoomPlay] and send what the viewer does to one [RoomPlayActions], as the lobby does with
 * [RoomState] and [RoomActions]. The room session fills [RoomPlayUi.state] while a room is open and sets it null when the room
 * is gone; while it is null nothing of this is built or runs in the player. Main thread only.
 */
internal enum class Presence { WATCHING, BUFFERING, CATCHING_UP, RECONNECTING }

/** One person in the movie: who they are (the lobby's own [Seat], in join order) and how their TV is doing. */
internal data class Viewer(val seat: Seat, val presence: Presence = Presence.WATCHING)

/** What the one-line notice at the top says. Each is on screen for a moment; [PAUSED_BY] is not one of them (see [Pause]). */
internal enum class NoticeKind { PLAYING, MOVED, ONLY_HOST, STALE_SEEK, BUFFERING, CATCHING_UP, RECONNECTING, ALONE }

/** A notice to show once. [serial] tells a new one from the same one again; [who] did it or it is about (null: nobody);
 *  [atMs] is the point in the movie it names (where it was moved to, where a viewer is catching up from). */
internal data class RoomNotice(val serial: Long, val kind: NoticeKind, val who: Seat? = null, val atMs: Long? = null)

/** The room is paused: [who] paused it, at [atMs]. The notice stays up while it lasts, and comes back after any other. */
internal data class Pause(val who: Seat, val atMs: Long)

/** The wait for a viewer who is buffering: [seconds] of [total] left. [paused]: someone paused during it, so it no longer restarts by itself. */
internal data class Hold(val who: Seat, val seconds: Int, val total: Int = 10, val paused: Boolean = false)

/** A chat line from a paired phone, newest last. The TV keeps no history: [RoomPlay.chat] holds only what is still worth showing. */
internal data class ChatLine(val id: Long, val who: Seat, val text: String)

/** A reaction on its way: [emoji] indexes [REACTIONS]. */
internal data class Reaction(val id: Long, val who: Seat, val emoji: Int)

/** Q21: the six reactions, with the word the picker puts under each. */
internal val REACTIONS = listOf("👍" to R.string.rp_like, "❤️" to R.string.rp_love, "😂" to R.string.rp_laugh,
    "😮" to R.string.rp_surprised, "😢" to R.string.rp_sad, "👏" to R.string.rp_applause)

internal data class RoomPlay(
    val viewers: List<Viewer>,
    val pausedBy: Pause? = null,
    val notice: RoomNotice? = null,
    val hold: Hold? = null,
    val chat: List<ChatLine> = emptyList(),
    val reactions: List<Reaction> = emptyList(),
    /** Hide Chat and Hide Reactions: this TV only. */
    val hideChat: Boolean = false,
    val hideReactions: Boolean = false,
    val phonePaired: Boolean = false,
) {
    val you get() = viewers.firstOrNull { it.seat.you }
    val host get() = viewers.firstOrNull { it.seat.host }?.seat

    /** Only the host moves the timeline and skips: a guest's timeline is read-only. */
    val canSeek get() = you?.seat?.host == true

    /** The room is gone but for its last word ("Watching on Your Own"): an ordinary player again. */
    val alone get() = viewers.isEmpty()

    /** A guest, still in the room: the timeline is the host's. */
    val guest get() = !alone && !canSeek

    /** The one person the corner names: the first whose TV is buffering, catching up or reconnecting. */
    val off get() = viewers.firstOrNull { it.presence != Presence.WATCHING }
}

/** What the viewer can do on the movie's room screens. The room session implements it; every call comes from the main thread. */
internal interface RoomPlayActions {
    /** The host's button on the wait card: carry on without the viewer who is buffering. */
    fun continueWithout()
    /** OK on a reaction in the picker: [emoji] indexes [REACTIONS]. */
    fun react(emoji: Int)
    fun hideChat(hide: Boolean)
    fun hideReactions(hide: Boolean)
    fun pairPhone()
    fun disconnectPhone()
    /** OK on a person in People: their menu (Mute, Remove). */
    fun openPerson(seat: Seat)
    fun invitePeople()
    /** Leave Room and End Room in People: the screen that asks first. */
    fun askLeave()
    fun askEnd()
}

internal object RoomPlayUi {
    var actions: RoomPlayActions? = null
    var state: RoomPlay? = null
        private set
    private var listeners = emptyList<() -> Unit>() // copied on change, so nothing is allocated until a screen listens

    /** The room moved on; null when it is gone for good. */
    fun show(next: RoomPlay?) {
        if (next == state) return
        state = next
        for (l in listeners) l()
    }

    /** A screen listens while it is on show and stops when it goes, so a closed one is never kept. */
    fun listen(l: () -> Unit) { listeners = listeners + l }
    fun unlisten(l: () -> Unit) { listeners = listeners - l }
}

/** How long a line of chat stays up, and a notice (the one that waits for a press, [Pause], stays until play). */
internal const val CHAT_MS = 6_000L
internal const val NOTICE_MS = 2_600L
internal const val NOTICE_LONG_MS = 3_000L // "Only the host can move the movie." and "Sam Is Buffering" are read a little longer

/** At most this many chat lines are up at once: the newest. */
internal const val CHAT_SHOWN = 4

/** How much of its colour a chat line keeps: the newest two in full, then 70%, then 40%. [age]: 0 is the newest. */
internal fun chatAlpha(age: Int) = when (age) { 0, 1 -> 1f; 2 -> 0.7f; else -> 0.4f }

/** The 10-second wait's ring: what is left of [total], as a share of the circle. */
internal fun drainShare(seconds: Int, total: Int) = if (total <= 0) 0f else (seconds.coerceIn(0, total).toFloat() / total)

/**
 * The highest point subtitles reach, in the player's px, so chat lines and reactions can stay above it (Q22). [cues] are the ones
 * up now; a cue with no line of its own sits at the foot where the player puts it ([fraction] of the picture up, or in the black
 * bar under it, which holds [barLines] lines before a cue moves into the picture, [barMargin] above its edge), and three lines are
 * kept clear there so an ordinary next cue moves nothing. A cue the file places is measured where it puts it, by its anchor; a
 * picture cue it cannot place counts as the top (0). Text wraps at the picture's width less [padX] each side (or the cue's own
 * size); [firstLine] and [step] are the painter's line heights; [gap] is kept above it all.
 */
internal fun subtitlesTop(cues: List<androidx.media3.common.text.Cue>, frameTop: Int, frameBottom: Int, frameWidth: Int, inBar: Boolean,
                          fraction: Float, barLines: Int, barMargin: Int, firstLine: Int, step: Int, padX: Int, gap: Int,
                          measure: (String) -> Float): Int {
    val unset = androidx.media3.common.text.Cue.DIMEN_UNSET
    val h = frameBottom - frameTop
    fun anchored(y: Int, tall: Int, anchor: Int) = when (anchor) {
        androidx.media3.common.text.Cue.ANCHOR_TYPE_END -> y - tall
        androidx.media3.common.text.Cue.ANCHOR_TYPE_MIDDLE -> y - tall / 2
        else -> y
    }
    var top = Int.MAX_VALUE
    var footLines = 0
    for (cue in cues) {
        val fractional = cue.lineType == androidx.media3.common.text.Cue.LINE_TYPE_FRACTION
        if (cue.bitmap != null) {
            if (cue.line == unset || !fractional || cue.bitmapHeight == unset) return 0
            top = minOf(top, anchored(frameTop + (cue.line * h).toInt(), (cue.bitmapHeight * h).toInt(), cue.lineAnchor))
            continue
        }
        val text = cue.text ?: continue
        val width = (frameWidth - 2 * padX) * (if (cue.size != unset) cue.size else 1f)
        if (width <= 0f) return 0
        var lines = 0
        for (part in text.toString().split('\n')) lines += maxOf(1, Math.ceil(measure(part) / width.toDouble()).toInt())
        val tall = firstLine + (lines - 1) * step
        top = minOf(top, when {
            cue.line == unset -> { footLines = maxOf(footLines, lines); Int.MAX_VALUE }
            fractional -> anchored(frameTop + (cue.line * h).toInt(), tall, cue.lineAnchor)
            cue.line < 0 -> frameBottom + ((cue.line + 1) * step).toInt() - tall // lines counted up from the foot
            else -> frameTop + (cue.line * step).toInt() // lines counted down from the top
        })
    }
    val foot = when {
        !inBar -> frameBottom - (fraction * h).toInt() - firstLine - (maxOf(3, footLines) - 1) * step
        footLines <= barLines -> frameBottom // in the bar, under the picture
        else -> frameBottom - barMargin - firstLine - (footLines - 1) * step // too many for the bar: wholly in the picture
    }
    return (minOf(top, foot) - gap).coerceAtLeast(0)
}
