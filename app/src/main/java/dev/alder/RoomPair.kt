package dev.alder

import org.json.JSONObject

/** Foreground session only. Render link as QR. Keep the displayed State for an OK action. */
internal class RoomPair(private val room: RoomSession, private val origin: String, private val changed: () -> Unit) {
    enum class Page { IDLE, OPENING, SCAN, CHECK, WAITING, EXPIRED, PAIRED, DISCONNECT }
    // No generated toString containing a challenge or comparison.
    class State(val page: Page, val link: String? = null, val comparison: String? = null) {
        val paired get() = page == Page.PAIRED || page == Page.DISCONNECT
    }

    var state = State(Page.IDLE)
        private set
    private var offerId = 0L
    private var request = 0L
    private var approval = 0L
    private var until = 0L

    fun inviteLink(): String? = room.invitation?.let { "$origin/#1.i.$it" }

    private fun show(next: State) {
        state = next
        changed()
    }

    fun offer() {
        if (state.page != Page.IDLE && state.page != Page.EXPIRED) return
        val view = room.lobby ?: return
        if (view.you.phase !in listOf("fileReady", "catching", "watching")) return
        val id = room.command("PHONE", "action" to "offer") ?: return
        offerId = id
        room.later(10000) { if (offerId == id && state.page == Page.OPENING) expire() }
        show(State(Page.OPENING))
    }

    fun approve(shown: State) {
        if (shown !== state || shown.page != Page.CHECK || room.snapshot == null) return
        if (remaining() <= 0) return expire()
        val id = room.command("CONFIRM", "request" to request, "allow" to true) ?: return
        approval = id
        show(State(Page.WAITING, comparison = shown.comparison))
    }

    fun askDisconnect() {
        if (state.page == Page.PAIRED) show(State(Page.DISCONNECT))
    }

    fun disconnect(shown: State) {
        if (shown !== state || shown.page != Page.DISCONNECT) return
        if (room.command("PHONE", "action" to "revoke") != null) finish(Page.IDLE)
    }

    fun back(): Boolean {
        when (state.page) {
            Page.IDLE, Page.PAIRED -> return false
            Page.DISCONNECT -> show(State(Page.PAIRED))
            Page.EXPIRED -> finish(Page.IDLE)
            else -> {
                room.command("PHONE", "action" to "cancel")
                finish(Page.IDLE)
            }
        }
        return true
    }

    private fun remaining(): Long {
        val clock = room.snapshot?.clock ?: return 0
        return if (clock.ready) until - clock.serverTime(room.loop.now()) else 0
    }

    fun receive(type: String, m: JSONObject, route: String, member: Long) {
        when (type) {
            "PAIR_OFFER" -> {
                val id = m.getLong("id")
                if (id != offerId || state.page != Page.OPENING) return
                until = m.getLong("until")
                val left = remaining()
                if (left !in 1..61500) return expire()
                room.later(left) { if (offerId == id) expire() }
                show(State(Page.SCAN, "$origin/#1.p.$route.${m.getString("challenge")}"))
            }
            "PAIR_CHECK" -> {
                if (state.page != Page.SCAN) return
                if (m.getLong("until") != until || remaining() <= 0) return expire()
                request = m.getLong("request")
                show(State(Page.CHECK, comparison = m.getString("comparison")))
            }
            "PAIRED" -> {
                if (m.getLong("member") != member) return
                if (m.getBoolean("active")) {
                    if (state.page == Page.WAITING) finish(Page.PAIRED)
                    else if (!state.paired) room.command("PHONE", "action" to "revoke")
                } else if (state.paired) finish(Page.IDLE)
                else if (state.page != Page.OPENING && offerId != 0L) finish(Page.EXPIRED)
            }
        }
    }

    fun restored() {
        state = State(Page.PAIRED)
    }

    fun rejected(id: Long) {
        if (id == offerId) finish(Page.EXPIRED)
        else if (id == approval) expire()
    }

    private fun expire() {
        room.command("PHONE", "action" to "cancel")
        if (offerId != 0L) finish(Page.EXPIRED)
    }

    fun reset() {
        offerId = 0
        request = 0
        until = 0
        approval = 0
        state = State(Page.IDLE)
    }

    private fun finish(page: Page) {
        reset()
        show(State(page))
    }
}
