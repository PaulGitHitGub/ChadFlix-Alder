package dev.alder

import org.json.JSONObject

/** Wire order. The screen supplies glyphs, localized fallback labels and motion policy. */
internal enum class RoomReaction { LIKE, LOVE, LAUGH, SURPRISED, SAD, APPLAUSE }

/** The visible overlay only. Times use the session's elapsed clock, never the sender's clock. */
internal class RoomSocial(private val session: RoomSession, private val changed: () -> Unit) {
    class Event<T>(val seq: Long, val member: Long, val name: String, val value: T,
                   val receivedAt: Long, val expiresAt: Long)

    var lines = emptyList<Event<String>>()
        private set
    var reactions = emptyList<Event<RoomReaction>>()
        private set
    var lastReaction = RoomReaction.LIKE
        private set
    var chatHidden = false
        private set
    var reactionsHidden = false
        private set
    // Count only echoes actually shown here. Retain six totals through a reconnect, never the messages.
    private val counts = IntArray(RoomReaction.entries.size)
    private var film = 0L
    fun tally() = counts.withIndex().filter { it.value > 0 }.sortedByDescending { it.value }
        .map { it.index to it.value } // [REACTIONS] index to count

    private var chatSafe = false
    private var reactionsSafe = false
    // The Story So Far holds the chat (design/recap-persist): each line that comes meanwhile is kept here, none dropped and none
    // timed, and joins [lines] once the hold ends and the chat can show.
    private var held = false
    private val queued = ArrayList<Event<String>>()
    private val muted = mutableSetOf<Long>()
    private var nextSend = 0L
    private var lastSeq = 0L
    private var wake = 0L

    private fun participating(view: RoomLobby?) = view != null && (view.inProgress || view.seconds > 0) &&
        view.you.included && view.you.ready

    fun react(shown: RoomLobby, choice: RoomReaction): Long? {
        val now = session.loop.now()
        if (shown !== session.lobby || !participating(shown) || shown.seconds > 0 || now < nextSend) return null
        val id = session.command("REACT", "emoji" to choice.ordinal) ?: return null
        nextSend = now + 1000
        lastReaction = choice
        return id
    }

    fun isMuted(member: Long) = member in muted

    fun mute(member: Long, value: Boolean) {
        if (value == isMuted(member) || session.lobby?.seats?.any { it.member == member && !it.you } != true) return
        if (value) muted.add(member) else muted.remove(member)
        prune()
        changed()
    }

    fun hide(chat: Boolean = chatHidden, reactions: Boolean = reactionsHidden) {
        if (chat == chatHidden && reactions == reactionsHidden) return
        chatHidden = chat
        reactionsHidden = reactions
        prune()
        changed()
    }

    /** False until the screen knows caption and menu bounds. Suppressed items never replay, but for the lines [hold] kept. */
    @JvmOverloads fun safeAreas(chat: Boolean, reactions: Boolean, hold: Boolean = false) {
        if (!participating(session.lobby) || (chat == chatSafe && reactions == reactionsSafe && hold == held)) return
        chatSafe = chat
        reactionsSafe = reactions
        if (held && !hold) { // the hold is over: the kept lines get a normal life from now, shown or not ([prune] ages them out)
            val now = session.loop.now()
            for (i in queued.indices) queued[i] = queued[i].let { Event(it.seq, it.member, it.name, it.value, now, now + CHAT_MS + CHAT_WAIT_MS) }
        }
        held = hold
        var moved = prune()
        if (!held && chatSafe && !chatHidden && queued.isNotEmpty()) { // every kept line still alive shows now, oldest first
            lines = lines + queued
            queued.clear()
            scheduleExpiry()
            moved = true
        }
        if (moved) changed()
    }

    fun sync(view: RoomLobby?) {
        if (view != null && view.g != film) {
            film = view.g
            counts.fill(0)
            queued.clear()
        }
        if (view != null) muted.removeAll { id -> view.seats.none { it.member == id } }
        if (!participating(view)) {
            chatSafe = false
            reactionsSafe = false
            wake = 0
        }
        prune()
    }

    fun receive(m: JSONObject) {
        val seq = m.getLong("seq")
        if (seq <= lastSeq) return
        lastSeq = seq
        val view = session.lobby ?: return
        if (!participating(view) || view.seconds > 0) return
        val id = m.getLong("member")
        val sender = view.seats.firstOrNull { it.member == id && it.included && it.ready } ?: return
        if (id in muted || sender.name != m.getString("name")) return
        val now = session.loop.now()
        if (m.getString("type") == "MESSAGE") {
            if (!(chatSafe || held) || chatHidden) return
            val text = m.getString("text")
            if (!RoomWire.validChat(text)) return
            if (held) { queued += Event(seq, id, sender.name, text, now, Long.MAX_VALUE); return } // shown when the hold ends
            // Kept long enough for a line that waited for a cue ([CHAT_WAIT_MS]) to have its own CHAT_MS once it shows: the
            // player times each line it shows itself.
            lines = lines.takeLast(2) + Event(seq, id, sender.name, text, now, now + CHAT_MS + CHAT_WAIT_MS)
        } else {
            if (!reactionsSafe || reactionsHidden) return
            val choice = RoomReaction.entries[m.getInt("emoji")]
            counts[choice.ordinal]++
            reactions = reactions.takeLast(2) + Event(seq, id, sender.name, choice, now, now + 1200)
        }
        prune()
        scheduleExpiry()
        changed()
    }

    private fun prune(): Boolean {
        val now = session.loop.now()
        fun keep(event: Event<*>) = event.expiresAt > now && event.member !in muted &&
            session.lobby?.seats?.any { it.member == event.member && it.included && it.ready } == true
        val before = lines.size + reactions.size
        if (chatHidden) queued.clear() else queued.removeAll { !keep(it) } // Hide Chat, a mute, or the sender gone
        if (lines.isNotEmpty()) lines = if (chatSafe && !chatHidden) lines.filter(::keep) else emptyList()
        if (reactions.isNotEmpty())
            reactions = if (reactionsSafe && !reactionsHidden) reactions.filter(::keep) else emptyList()
        return before != lines.size + reactions.size
    }

    // One next deadline. A replaced or muted event never survives in a queued closure.
    private fun scheduleExpiry() {
        val due = minOf(lines.firstOrNull()?.expiresAt ?: Long.MAX_VALUE,
            reactions.firstOrNull()?.expiresAt ?: Long.MAX_VALUE)
        if (due == Long.MAX_VALUE || (wake != 0L && wake <= due)) return
        wake = due
        session.later(due - session.loop.now()) {
            if (wake != due) return@later
            wake = 0
            val removed = prune()
            scheduleExpiry()
            if (removed) changed()
        }
    }
}
