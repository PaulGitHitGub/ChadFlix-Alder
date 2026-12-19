package dev.alder

/**
 * The movie's room screens (the faces up in the corner, the one-line notice, the wait alert, chat lines, reactions, the
 * People panel) read one [RoomPlay] and send what the viewer does to one [RoomPlayActions], as the lobby does with
 * [RoomState] and [RoomActions]. The room session fills [RoomPlayUi.state] while a room is open and sets it null when the room
 * is gone; while it is null nothing of this is built or runs in the player. Main thread only.
 */
internal enum class Presence { WATCHING, BUFFERING, CATCHING_UP, RECONNECTING, WAITING }

/** One person in the movie: who they are (the lobby's own [Seat], in join order), how their TV is doing, and where in the movie
 *  it is when that is not in sync ([atMs], shown in People). */
internal data class Viewer @JvmOverloads constructor(val seat: Seat, val presence: Presence = Presence.WATCHING, val atMs: Long? = null)

/** What the one-line notice at the top says. Each is on screen for a moment; [PAUSED_BY] is not one of them (see [Pause]). */
internal enum class NoticeKind { PLAYING, MOVED, ONLY_HOST, STALE_SEEK, CATCHING_UP, RECONNECTING, ALONE,
    /** [RoomNotice.who] is back before a new host took over; is now the host (you: "You're Now the Host"); this TV is back. */
    HOST_BACK, NEW_HOST, BACK_IN_ROOM,
    /** Not a line but a card: the audio or subtitle track the room chose is not in this TV's file. */
    TRACK_MISSING }

/** A notice to show once. [serial] tells a new one from the same one again; [who] did it or it is about (null: nobody);
 *  [atMs] is the point in the movie it names (where it was moved to, where a viewer is catching up from). */
internal data class RoomNotice(val serial: Long, val kind: NoticeKind, val who: Seat? = null, val atMs: Long? = null)

/** The room is paused: [who] paused it, at [atMs]. The notice stays up while it lasts, and comes back after any other. */
internal data class Pause(val who: Seat, val atMs: Long)

/** The wait for a viewer who is buffering: [seconds] of [total] left. [paused]: someone paused during it, so it no longer restarts by itself. */
internal data class Hold(val who: Seat, val seconds: Int, val total: Int = 10, val paused: Boolean = false)

/** The host's TV dropped, or they left ([left]): the longest-joined guest still here hosts in [seconds]. */
internal data class HostAway(val who: Seat, val left: Boolean, val seconds: Int)

/** Pairing a phone to type: the QR to scan ([link], rendered locally), then the four digits both
 *  screens show ([number]), or the code ran out. */
internal enum class PairStep { SCAN, CHECK, EXPIRED }
internal data class Pairing(val step: PairStep, val link: String = "", val number: String = "") {
    override fun toString() = "Pairing(step=$step)"
}

/** This TV lost the room: still trying to get back in, or given up. */
internal enum class Link { LOST, FAILED }

/** A chat line from a paired phone, newest last. The TV keeps no history: [RoomPlay.chat] holds only what is still worth showing. */
internal data class ChatLine(val id: Long, val who: Seat, val text: String)

/** A reaction on its way: [emoji] indexes [REACTIONS]. */
internal data class Reaction(val id: Long, val who: Seat, val emoji: Int)

/** Q21: the six reactions as Apple's artwork (160 px images, owner 2026-12-17); the word is each tray tile's spoken name. */
internal val REACTIONS = listOf(R.drawable.emoji_like to R.string.rp_like, R.drawable.emoji_love to R.string.rp_love,
    R.drawable.emoji_laugh to R.string.rp_laugh, R.drawable.emoji_surprised to R.string.rp_surprised,
    R.drawable.emoji_sad to R.string.rp_sad, R.drawable.emoji_applause to R.string.rp_applause)

/** A late guest's The Story So Far in the film (design/recap-persist): its [text], the room's cut [at] it stops at, and
 *  [handoff]: the lobby showed it as the player opened, so the lobby's card cross-fades to the film's. */
internal data class RoomRecap(val text: String, val at: Long, val handoff: Boolean = false)

internal data class RoomPlay @JvmOverloads constructor(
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
    /** The seat ids this TV muted: their lines and reactions are left out by the session; People's menu says Unmute. */
    val muted: Set<String> = emptySet(),
    val pairing: Pairing? = null,
    val hostAway: HostAway? = null,
    val link: Link? = null,
    /** The room is over for everyone (the host ended it and nobody was left to host): Exit or Continue Alone. */
    val closed: Boolean = false,
    val canContinueAlone: Boolean = true,
    val retry: Boolean = false,
    private val localCatchUpOnly: Boolean = false,
    /** The room's code, for the host's People panel (empty for a guest, or until the server sends it). */
    val code: String = "",
    /** The Story So Far, while this TV may still show it in the film (null: none, or it has closed for good). */
    val recap: RoomRecap? = null,
) {
    val you get() = viewers.firstOrNull { it.seat.you }
    val host get() = viewers.firstOrNull { it.seat.host }?.seat

    /** Only the host moves the timeline and skips: a guest's timeline is read-only. */
    val canSeek get() = you?.seat?.host == true

    /** The room is gone but for its last word ("Watching on Your Own"): an ordinary player again. */
    val alone get() = viewers.isEmpty()

    /** A guest, still in the room: the timeline is the host's. */
    val guest get() = !alone && !canSeek

    private val Viewer.interrupted get() = presence != Presence.WATCHING && presence != Presence.WAITING

    /** Explain an interruption on this TV first, even when another viewer is also catching up. */
    val off get() = you?.takeIf { it.interrupted }
        ?: viewers.firstOrNull { it.interrupted && (!localCatchUpOnly || it.presence != Presence.CATCHING_UP) }
}

/** What the viewer can do on the movie's room screens. The room session implements it; every call comes from the main thread. */
internal interface RoomPlayActions {
    /** The host's Continue Without on the wait alert: carry on without the viewer who is buffering. */
    fun continueWithout()
    /** OK on a reaction in the picker: [emoji] indexes [REACTIONS]. */
    fun react(emoji: Int)
    fun hideChat(hide: Boolean)
    fun hideReactions(hide: Boolean)
    /** Pair Phone, and Try Again once the code ran out; then Pair once the numbers match, or Cancel at any step. */
    fun pairPhone()
    fun pairYes()
    fun pairCancel()
    /** Disconnect on Disconnect Phone?. */
    fun disconnectPhone()
    /** A person's menu in People: Mute or Unmute on this TV; Remove (the host's, after Remove Sam?). */
    fun mute(seat: Seat, on: Boolean)
    fun remove(seat: Seat)
    /** Exit on Leave Room?, Room Closed or Connection Lost: out of the room (the player then closes). */
    fun leave()
    /** Continue Alone: out of the room, the movie keeps playing here as an ordinary one. */
    fun continueAlone()
    /** End for Everyone on the host's Leave Room?. */
    fun endRoom()
    /** The Story So Far closed for good on this TV (a key, its 30 s, a menu): no player screen shows it again. */
    fun recapClosed() {}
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
/** A new line waits at most this long for a cue that reaches into the chat's corner to end ([RoomPlayLayer]); then it shows. */
internal const val CHAT_WAIT_MS = 4_000L
internal const val NOTICE_MS = 2_600L
internal const val NOTICE_LONG_MS = 3_000L // "Only the host can move the movie." is read a little longer

/** The demo room keeps only its newest few lines (the chat's window shows what fits). */
internal const val DEMO_CHAT_KEPT = 4

/** How much of its colour a chat line keeps: the newest two in full, then 70%, then 40%. [age]: 0 is the newest. */
internal fun chatAlpha(age: Int) = when (age) { 0, 1 -> 1f; 2 -> 0.7f; else -> 0.4f }

/**
 * The highest point subtitles reach, in the player's px, so chat lines and reactions can stay above it (Q22). [cues] are the ones
 * up now; a cue with no line of its own sits at the foot where the player puts it ([fraction] of the picture up, or in the black
 * bar under it, which holds [barLines] lines before a cue moves into the picture, [barMargin] above its edge), and three lines are
 * kept clear there so an ordinary next cue moves nothing. A cue the file places is measured where it puts it, by its anchor; a
 * picture cue it cannot place counts as the top (0). [lines] is the player's own count of a text cue's lines (the same one that
 * decides whether a cue fits the bar), or [Int.MAX_VALUE] when it can't tell: then nothing is safe (0). [firstLine] and [step]
 * are the painter's line heights; [gap] is kept above it all. [keep]: the lines kept clear at the foot (the chat asks for one).
 */
@JvmOverloads
internal fun subtitlesTop(cues: List<androidx.media3.common.text.Cue>, frameTop: Int, frameBottom: Int, inBar: Boolean,
                          fraction: Float, barLines: Int, barMargin: Int, firstLine: Int, step: Int, gap: Int,
                          lines: (androidx.media3.common.text.Cue) -> Int, keep: Int = 3): Int {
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
        if (cue.text == null) continue
        val n = lines(cue)
        if (n == Int.MAX_VALUE) return 0
        val tall = firstLine + (n - 1) * step
        top = minOf(top, when {
            cue.line == unset -> { footLines = maxOf(footLines, n); Int.MAX_VALUE }
            fractional -> anchored(frameTop + (cue.line * h).toInt(), tall, cue.lineAnchor)
            cue.line < 0 -> frameBottom + ((cue.line + 1) * step).toInt() - tall // lines counted up from the foot
            else -> frameTop + (cue.line * step).toInt() // lines counted down from the top
        })
    }
    val foot = when {
        !inBar -> frameBottom - (fraction * h).toInt() - firstLine - (maxOf(keep, footLines) - 1) * step
        footLines <= barLines -> frameBottom // in the bar, under the picture
        else -> frameBottom - barMargin - firstLine - (footLines - 1) * step // too many for the bar: wholly in the picture
    }
    return (minOf(top, foot) - gap).coerceAtLeast(0)
}
