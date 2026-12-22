package dev.alder

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor
import kotlin.random.Random

/** One foreground owner. All state transitions, including callbacks from OkHttp, run on the main loop. */
internal class RoomSession(
    val loop: Loop,
    private val connect: (RoomLink.Events) -> RoomLink,
    listener: Listener,
    origin: String
) {
    interface Loop {
        fun now(): Long
        fun post(delay: Long, action: () -> Unit)
        fun clear()
    }

    interface Listener {
        /** A null snapshot means silence playback and invalidate outstanding local work. */
        fun changed(session: RoomSession)
        fun rejected(id: Long, reason: String)
        fun closed(reason: String, retryMs: Long)
    }

    companion object {
        /** How long the room holds the place of a TV whose link is down. */
        const val GRACE = 30000L
        /** What this TV takes and sends: the host's languages, on START and STATE (3), the host's languages now, mid-film, on
         *  TRACKS (4), and a guest's cuts on COPIES, which a host takes, with The Story So Far's RECAP and RECAP_GRANT (5).
         *  It says so on ATTACH to a service of that level. */
        const val LEVEL = 5
        /** Level 5: how long a guest that can play none of the host's copies waits for the host's TV to switch to a cut it has. */
        const val SWITCH_WAIT = 40000L
        /** The first level that takes the host's languages (START, STATE) and an ATTACH that says the TV's own. */
        const val LANGUAGES_LEVEL = 3

        fun create(context: Context, origin: String, listener: Listener): RoomSession {
            val http = RoomSocket.client(context.applicationContext)
            val main = Handler(Looper.getMainLooper())
            val loop = object : Loop {
                override fun now() = SystemClock.elapsedRealtime()
                override fun post(delay: Long, action: () -> Unit) { main.postDelayed(action, delay) }
                override fun clear() = main.removeCallbacksAndMessages(null)
            }
            return RoomSession(loop, { RoomSocket(http, origin, it) }, listener, origin).apply {
                trace = { roomPhase { "lost reason=$it" } }
            }
        }
    }

    class Snapshot(val member: Long, val title: JSONObject, val host: JSONObject, val people: JSONObject,
                   val state: JSONObject, val clock: RoomClock) {
        val g = title.getLong("g")
        val rev = state.getLong("rev")
        val term = host.getLong("term")
        val seq = people.getLong("seq")
        val isHost = member == host.getLong("member")
        /** The languages the host's film started in. Null from an older host TV or service. */
        val languages = if (state.has("audio")) RoomLanguages.wire(state.getString("audio"), state.getString("subs")) else null
        val seats = people.getJSONArray("members").let { rows ->
            List(rows.length()) { i ->
                val row = rows.getJSONArray(i)
                val id = row.getLong(0)
                RoomViewer(id, row.getString(1), row.getString(2), row.getBoolean(3), row.getBoolean(4),
                    id == host.getLong("member"), id == member)
            }
        }
    }

    private enum class Step { IDLE, OPEN, UPGRADE, WELCOME, SYNC, ONLINE, RETRY, BACKGROUND, ENDING, CLOSED }

    /** The room's answer to [recap]: a single-use [proof] for one POST /recap, for its film up to [at] ms. */
    class RecapGrant(val proof: String, val at: Long)

    var snapshot: Snapshot? = null
        private set
    val social = RoomSocial(this) { observer?.changed(this) }
    var lobby: RoomLobby? = null
        private set(value) {
            field = value
            social.sync(value)
        }
    var checkFailed = false
        private set
    var playback: RoomPlayback? = null
    /** When the socket thread read the frame now being handled. */
    var frameAt = 0L
        private set
    var landings = RoomLandings()
        private set
    var exit: RoomExit? = null
    val closed get() = step == Step.CLOSED
    val reconnecting get() = deadline != 0L
    /** Why the link last went and where it stood: "probe/ONLINE" (two heartbeats unanswered), "snapshot/ONLINE",
     *  "clock/ONLINE", "socket/ONLINE" (closed or failed under us), "write/ONLINE", "background/ONLINE" ... The first
     *  cause only: tries to get back that fail do not change it. [trace] hears it once, as the link goes. */
    var lostFor = ""
        private set
    var trace: (String) -> Unit = {}
    private var readyId = 0L
    /** The host's room code. Kept through a drop or Home (the server never resends it on RESUME); a HOST frame naming someone
     *  else clears it, and so does the room closing. */
    var invitation: String? = null
        private set
    // The last [removeOnce]: refused as "throttled" (the cooldown it shares with a code request) it is sent once more.
    private var removeSent: Pair<Long, Array<out Pair<String, Any>>>? = null
    private var offered = false // this socket's WELCOME said recap
    private var recapAsk: Pair<Long, (RecapGrant?) -> Unit>? = null
    var expiresAt = 0L
        private set
    private var observer: Listener? = listener
    private var step = Step.IDLE
    @Volatile private var epoch = 0L
    @Volatile private var matchId = 0L
    private var link: RoomLink? = null
    val wireLevel get() = link?.level ?: 1
    private var attach = emptyArray<Pair<String, Any>>()
    private var proof = ""
    private var route = ""
    val pair = RoomPair(this, origin.trimEnd('/')) { observer?.changed(this) }
    private var resume = ""
    private var member = 0L
    private var nextId = 1L
    private var g = 1L
    private var rev = 1L
    private var deadline = 0L
    private var backoff = 1000L

    private var title: JSONObject? = null
    private var change: RoomLobby.Change? = null
    private var host: JSONObject? = null
    private var people: JSONObject? = null
    private var state: JSONObject? = null
    private var clock: RoomClock? = null
    private val probes = HashSet<Long>()
    private var burstAt = 0L
    private var series = 0
    private val pending = HashSet<Long>()
    private var refresh = 0L
    private var retryingRefresh = false
    // Level 5, a guest: the copies of the room's movie this TV read, in memory only (for its cuts, and a rematch with no
    // new reads; tests set it), and the g they last went to on this link.
    internal var copies: Pair<String, List<RoomIdentity.Copy>>? = null
    private var copiesFor = 0L
    private var copiesId = 0L
    private var awaiting = 0L
    /** A guest that can play none of the host's copies, waiting for the host's TV to switch to a cut it has ([SWITCH_WAIT]). */
    val awaitingCut get() = awaiting != 0L && awaiting == matchId
    /** Level 5, the host: each guest's cuts for this g as the room passed them on, and how many have come. */
    val heard = HashMap<Long, List<RoomAutoPick.Cut>>()
    var heardCount = 0
        private set

    fun host(name: String, movie: String, timing: RoomTiming) {
        if (step != Step.IDLE) return
        if (!RoomWire.validName(name)) return finish("badName")
        if (!RoomWire.validFile(movie, timing)) return finish("invalid")
        begin(RoomWire.encode("CREATE"), arrayOf("name" to name, "movie" to movie, "duration" to timing.duration,
            "fpsMilli" to timing.fpsMilli))
    }

    fun join(name: String, code: String) {
        if (step != Step.IDLE) return
        if (!RoomWire.validName(name)) return finish("badName")
        val body = try { RoomWire.encode("JOIN", "code" to code) }
            catch (_: IllegalArgumentException) { return finish("invalid") }
        begin(body, arrayOf("name" to name))
    }

    private fun begin(body: String, fields: Array<Pair<String, Any>>) {
        attach = fields
        open(body)
    }

    fun later(delay: Long, action: () -> Unit) {
        if (step == Step.CLOSED || step == Step.BACKGROUND) return
        val current = epoch
        loop.post(delay) { if (current == epoch && step != Step.ENDING) action() }
    }

    private fun open(body: String) {
        step = Step.OPEN
        val current = ++epoch
        val events = object : RoomLink.Events {
            fun dispatch(action: () -> Unit) {
                if (epoch == current) loop.post(0) { if (epoch == current) action() }
            }
            override fun text(value: String) {
                val read = loop.now()
                dispatch {
                    frameAt = read
                    receive(value)
                }
            }
            override fun upgraded() = dispatch {
                if (step != Step.UPGRADE) return@dispatch finish("invalid")
                step = Step.WELCOME
                // From level 3 the service takes the word. A TV newer than its service says the service's level, not its own.
                val level = if (wireLevel >= LANGUAGES_LEVEL) arrayOf<Pair<String, Any>>("level" to minOf(LEVEL, wireLevel)) else emptyArray()
                val frame = RoomWire.encode("ATTACH", "proof" to proof, *attach, *level)
                proof = ""
                attach = emptyArray()
                if (!write(frame)) return@dispatch
                later(5000) { if (step == Step.WELCOME) lost("timeout") }
            }
            override fun lost() = dispatch { this@RoomSession.lost("unavailable", "socket") }
        }
        later(10000) { if (step in Step.OPEN..Step.WELCOME) lost("timeout") }
        if (deadline != 0L) later(deadline - loop.now()) { if (deadline != 0L) finish("timeout") }
        try {
            link = connect(events)
            link!!.post(body)
        } catch (_: Exception) { lost("unavailable") }
    }

    private fun write(text: String): Boolean {
        if (link?.send(text) == true) return true
        lost("unavailable", "write")
        return false
    }

    private fun receive(text: String) {
        val m = RoomWire.decode(text) ?: return finish("invalid")
        val type = m.getString("type")
        if (!RoomWire.known(type)) return
        if (type == "CLOSED") return finish(m.getString("reason"))
        if (step == Step.ENDING) {
            if (type == "ERROR" && m.optLong("id") == nextId) finish("unavailable")
            return
        }
        if (type == "ERROR") {
            val reason = m.getString("reason")
            if (!m.has("id")) {
                if ((reason == "throttled" || reason == "busy") && resume.isEmpty())
                    return finish(reason, retryMs = m.getLong("retryMs"))
                if (step == Step.ONLINE && reason == "throttled") return
                // A seat the room kept, with six TVs there now: a place may yet come free, so it is tried again.
                if (reason in listOf("timeout", "unavailable", "busy", "throttled") || reason == "full" && resume.isNotEmpty())
                    return lost(reason)
                // A resume the room refuses: it is gone, or kept no seat for this TV. That is Couldn't Reconnect, not
                // the Room Closed of a room its host ended.
                return finish(if (resume.isNotEmpty() && reason == "expired") "unavailable" else reason)
            }
            val id = m.getLong("id")
            if (id == refresh) {
                if (reason != "throttled" || retryingRefresh) return lost(reason)
                retryingRefresh = true
                later(m.getLong("retryMs")) {
                    if (refresh == id) {
                        refresh = 0
                        requestSnapshot(true)
                    }
                }
                return
            }
            if (id == copiesId && pending.remove(id)) {
                // The host's TV takes no cuts (older, or none during a handover), or the film moved on: as before level 5.
                // Refused only for coming too often, they reached the room before: the wait goes on.
                if (awaitingCut && reason != "throttled") finish("noMatch", leave = true)
                return
            }
            val remove = removeSent?.takeIf { it.first == id }
            if (remove != null) removeSent = null
            if (remove != null && reason == "throttled" && pending.remove(id)) {
                later(m.optLong("retryMs", 10000)) { command("REMOVE", *remove.second) } // checks the term again; never a second retry
                return
            }
            if (pending.remove(id)) {
                recapAsk?.takeIf { it.first == id }?.let { recapAsk = null; it.second(null) }
                pair.rejected(id)
                if (reason == "stale") requestSnapshot()
                playback?.rejected(id, reason)
                exit?.rejected(id, reason)
                if (id == readyId) updating(0)
                observer?.rejected(id, reason)
            }
            return
        }
        when (step) {
            Step.OPEN -> {
                if (type != "OPEN" || (resume.isNotEmpty() && route != m.getString("route"))) return finish("invalid")
                route = m.getString("route")
                proof = m.getString("proof")
                step = Step.UPGRADE
                RecapText.lap("codeAccepted")
                link!!.upgrade(route, m.getString("slot"))
            }
            Step.WELCOME -> {
                if (type != "WELCOME" || (member != 0L && m.getLong("member") != member)) return finish("invalid")
                member = m.getLong("member")
                resume = m.getString("resume")
                expiresAt = m.getLong("until")
                nextId = m.getLong("nextId")
                if (m.optBoolean("paired")) pair.restored()
                offered = m.optBoolean("recap")
                RecapText.lap("welcome")
                step = Step.SYNC
                burstAt = loop.now()
                clock = RoomClock(burstAt)
                later(5000) { if (step == Step.SYNC) lost("timeout") }
                probe(5)
            }
            Step.SYNC, Step.ONLINE -> update(type, m)
            else -> finish("invalid")
        }
    }

    private fun update(type: String, m: JSONObject) {
        // TITLE invalidates the old generation immediately, before the rest of the snapshot arrives.
        if (m.has("g") && m.getLong("g") < g) return
        when (type) {
            "PAIR_OFFER", "PAIR_CHECK", "PAIRED" -> pair.receive(type, m, route, member)
            "TITLE" -> {
                val next = m.getLong("g")
                if (next != g) change = title?.let {
                    if (it.getString("movie") == m.getString("movie")) RoomLobby.Change.FILE else RoomLobby.Change.MOVIE
                }
                title = m
                host = null
                people = null
                state = null
                if (g != next) {
                    g = next
                    heard.clear()
                    landings = RoomLandings()
                    matchId++
                    checkFailed = false
                    snapshot = null
                    lobby = null
                    playback?.detach()
                    readyId = 0
                    pending.clear()
                    recapAsk = null
                    exit?.changingMovie(m)
                    observer?.changed(this)
                }
            }
            "HOST" -> {
                if (title == null) return finish("invalid")
                if (m.getLong("term") < (host?.getLong("term") ?: 0)) return
                host = m
                if (m.getLong("member") != member) invitation = null
            }
            "PEOPLE" -> {
                if (host == null || m.getLong("g") != title?.getLong("g")) return finish("invalid")
                people = m
            }
            "STATE" -> {
                if (m.getLong("rev") < rev) return
                if (people == null || m.getLong("g") != title?.getLong("g") ||
                    m.getLong("media") > title!!.getLong("duration")) return finish("invalid")
                rev = m.getLong("rev")
                state = m
                if (refresh != 0L) {
                    exit?.picker?.snapshot(refresh)
                    pending.removeAll { it <= refresh }
                    if (readyId <= refresh) readyId = 0
                    refresh = 0
                }
                publish()
            }
            "PONG" -> {
                if (!probes.remove(m.getLong("a"))) return
                val c = clock!!
                val wasReady = c.ready
                if (!c.sample(m.getLong("a"), m.getLong("b"), m.getLong("c"), loop.now())) {
                    ++series
                    probes.clear()
                    // Respect the 30 s server window even if the jump occurred during the first burst.
                    later(maxOf(1, burstAt + 31000 - loop.now())) {
                        burstAt = loop.now()
                        c.restart(burstAt)
                        val sample = series
                        later(5000) { if (sample == series && !c.ready) lost("timeout", "clock") }
                        probe(5)
                    }
                    return
                }
                if (m.getLong("rev") > rev) requestSnapshot()
                else if (!wasReady && state != null && c.ready) publish()
            }
            "INVITATION" -> {
                if (host?.getLong("member") != member) return finish("invalid")
                invitation = m.getString("code")
                if (snapshot != null) observer?.changed(this)
            }
            "REACTION", "MESSAGE" -> social.receive(m)
            "COPIES" -> {
                if (m.getLong("g") != g) return
                heard[m.getLong("member")] = RoomWire.cuts(m.getJSONArray("copies"))
                heardCount++
                observer?.changed(this)
            }
            "RECAP_GRANT" -> recapAsk?.takeIf { it.first == m.getLong("id") }?.let {
                recapAsk = null
                it.second(RecapGrant(m.getString("proof"), m.getLong("at")))
            }
            "ACK" -> {
                val id = m.getLong("id")
                if (pending.remove(id) && id == readyId) updating(0)
            }
            else -> finish("invalid")
        }
    }

    private fun publish() {
        if (clock?.anchored != true) return
        if (refresh != 0L) return
        if (clock!!.serverTime(loop.now()) >= expiresAt) return finish("expired")
        val view = Snapshot(member, title!!, host!!, people!!, state!!, clock!!)
        if (view.seats.none { it.you }) return finish("invalid")
        snapshot = view
        if (step == Step.SYNC) {
            step = Step.ONLINE
            deadline = 0
            backoff = 1000
            later(expiresAt - clock!!.serverTime(loop.now())) { finish("expired") }
        }
        showLobby(view)
    }

    // START carries a future anchor. No additional server frame is due at the cutoff.
    private fun showLobby(view: Snapshot) {
        if (!view.clock.anchored) return
        val cause = view.state.getString("cause")
        val left = if (cause == "start") view.state.getLong("at") - view.clock.serverTime(loop.now()) else 0L
        val seconds = ((left + 999) / 1000).coerceIn(0, ROOM_COUNTDOWN_MS / 1000).toInt()
        val cancelled = cause == "cancelStart" && lobby?.let { it.g == view.g && it.seconds > 0 } == true
        lobby = RoomLobby(view.g, view.rev, view.term, view.seq, view.seats, view.state.getString("mode"),
            seconds, cancelled, if (readyId != 0L) lobby?.pendingReady else null, change)
        change = null
        if (view.isHost || lobby!!.you.ready || lobby!!.mode == "finished") checkFailed = false
        playback?.sync()
        exit?.refresh()
        reportCopies()
        if (seconds > 0) later(left - (seconds - 1) * 1000L) {
            if (snapshot === view) showLobby(view)
        }
        observer?.changed(this)
    }

    /** Project again after preparation or a late Ready. A paused movie stays at its anchor. */
    fun positionMs(): Long {
        val view = snapshot ?: return RoomClock.NO_ESTIMATE
        val s = view.state
        return view.clock.target(loop.now(), s.getLong("media"), s.getLong("at"),
            view.title.getLong("duration"), s.getString("mode") == "running")
    }

    private fun updating(id: Long, value: Boolean? = null) {
        readyId = id
        lobby = lobby?.copy(pendingReady = value)
        exit?.refresh()
        observer?.changed(this)
    }

    fun ready(shown: RoomLobby, value: Boolean): Long? {
        if (shown !== lobby || !(if (value) shown.canReady else shown.canWithdraw)) return null
        return command("READY", "g" to shown.g, "rev" to shown.rev, "value" to value)?.also { updating(it, value) }
    }

    /** [languages]: what this host's film starts in, for the guests' players to start in. */
    fun start(shown: RoomLobby, without: Boolean = false, languages: RoomLanguages? = null): Long? {
        if (shown !== lobby || !(if (without) shown.canStartWithout else shown.canStartEveryone)) return null
        val exclude = JSONArray()
        if (without) for (seat in shown.notReady) exclude.put(seat.member)
        // Both or neither, by design: the wire takes them as a pair, so one odd code leaves both out and Start still goes.
        val tracks = languages?.takeIf { wireLevel >= LANGUAGES_LEVEL && RoomWire.validLanguages(it.audio, it.wireSubs) }
            ?.let { arrayOf<Pair<String, Any>>("audio" to it.audio, "subs" to it.wireSubs) } ?: emptyArray()
        return command("START", "g" to shown.g, "rev" to shown.rev, "term" to shown.term,
            "seq" to shown.seq, "exclude" to exclude, *tracks)
    }

    /** The host's languages now, mid-film ([languages] as at [start]): a TV that joins the film from here on starts in them. */
    fun tracks(languages: RoomLanguages): Long? {
        val view = snapshot ?: return null
        val mode = view.state.getString("mode")
        if (!view.isHost || wireLevel < 4 || mode == "lobby" || mode == "finished" ||
            !RoomWire.validLanguages(languages.audio, languages.wireSubs)) return null
        return command("TRACKS", "g" to view.g, "term" to view.term, "audio" to languages.audio, "subs" to languages.wireSubs)
    }

    /** The service offers The Story So Far on this link (level 5, and it has its model key). */
    val recapOffered get() = offered && wireLevel >= 5

    /** Ask the room for The Story So Far once per film, for a guest outside it, with the TV's language [lang]. [granted] hears
     *  the proof and the room's cut, or null when the room says no; nothing after a reconnect or a new film. */
    fun recap(lang: String, granted: (RecapGrant?) -> Unit): Long? {
        val view = snapshot ?: return null
        if (!recapOffered || view.isHost) return null
        return command("RECAP", "g" to view.g, "lang" to lang)?.also { recapAsk = it to granted }
    }

    /** POST /recap with the room's [grant] and this TV's text for it; [done] on the main loop with the recap, or null. */
    fun recapPost(grant: RecapGrant, lang: String, title: String, year: String, overview: String, text: String, done: (String?) -> Unit) {
        val current = link ?: return done(null)
        val body = JSONObject().put("route", route).put("proof", grant.proof).put("lang", lang).put("title", title)
            .put("year", year).put("overview", overview).put("text", text).toString()
        current.recap(body) { reply -> loop.post(0) { done(reply) } }
    }

    fun cancelStart(shown: RoomLobby): Long? {
        if (shown !== lobby || !shown.canCancelStart) return null
        return command("CANCEL_START", "g" to shown.g, "rev" to shown.rev, "term" to shown.term)
    }

    private fun probe(left: Int) {
        val sample = series
        if (left <= 0) probes.clear()
        val a = loop.now()
        probes.add(a)
        if (!write(RoomWire.encode("PING", "a" to a, "rev" to rev))) return
        if (left <= 0) later(3000) {
            if (sample != series) return@later
            if (a in probes) {
                if (left == 0) probe(-1) else lost("timeout", "probe")
            } else later(12000) { if (sample == series) probe(0) }
        }
        if (left > 0) later(if (left > 1) 150 else 15000) {
            if (sample == series) probe(left - 1)
        }
    }

    /** The caller supplies the generation, revision, term and roster it actually displayed.
     * No queued intent can acquire fresh authority after a movie change or promotion. */
    fun command(type: String, vararg fields: Pair<String, Any>): Long? {
        // Revocation belongs to the seat even between TITLE and the next complete snapshot.
        if (step == Step.ONLINE && type == "PHONE" && fields.any { it.first == "action" && it.second != "offer" })
            return sendCommand(type, *fields)
        val view = snapshot ?: return null
        if (step != Step.ONLINE || type == "LEAVE" || type == "SNAPSHOT") return null
        for ((key, value) in fields) {
            val number = (value as? Number)?.toLong()
            when (key) {
                "g" -> if (number != view.g) return null
                "rev" -> if (number != view.rev && type != "PAUSE") return null
                "seq" -> if (number != view.seq) return null
                "term" -> if (number != view.term || !view.isHost) return null
            }
        }
        return sendCommand(type, *fields)
    }

    /** REMOVE for a caller that doesn't follow its answer (the lobby's and People's Remove): a "throttled" refusal is sent once
     *  more after its wait, unseen; any other refusal, or a second one, is reported as usual. */
    fun removeOnce(vararg fields: Pair<String, Any>): Long? = command("REMOVE", *fields)?.also { removeSent = it to fields }

    private fun sendCommand(type: String, vararg fields: Pair<String, Any>): Long? {
        val id = nextId
        val text = try { RoomWire.encode(type, "id" to id, *fields) } catch (_: Exception) { return null }
        nextId++
        // Best effort. Never request a playback snapshot for a missing reaction ACK.
        if (type == "REACT") return if (write(text)) id else null
        pending.add(id)
        if (!write(text)) return null
        later(3000) { if (pending.contains(id)) requestSnapshot() }
        return id
    }

    fun requestSnapshot(retry: Boolean = false) {
        if (refresh != 0L || step !in Step.SYNC..Step.ONLINE) return
        retryingRefresh = retry
        val id = nextId++
        refresh = id
        if (!write(RoomWire.encode("SNAPSHOT", "id" to id, "g" to g, "rev" to rev))) return
        later(3000) { if (refresh == id && (retry || !retryingRefresh)) lost("timeout", "snapshot") }
    }

    private fun lost(reason: String, why: String = reason) {
        if (step == Step.ENDING) return finish("unavailable")
        if (resume.isEmpty()) return finish(reason)
        val now = loop.now()
        away("$why/$step", now)
        reset(false)
        if (now >= deadline) return finish("timeout")
        step = Step.RETRY
        val delay = (backoff * Random.nextDouble(0.8, 1.2)).toLong()
        backoff = (2 * backoff).coerceAtMost(8000)
        later(minOf(delay, deadline - now)) {
            resumeSeat()
        }
        exit?.refresh()
        observer?.changed(this)
    }

    // The link has gone, or goes now: how long this TV may try to get its seat back. The room keeps a guest's seat for as
    // long as it lives, so a guest may try for as long: to the room's own end. It answers "expired" once it is gone. A
    // host's room is closed or passed on after 30 s, and so is a seat the room never showed.
    private fun away(why: String, now: Long) {
        if (deadline != 0L) return
        deadline = now + (snapshot?.takeIf { !it.isHost && it.clock.anchored }?.let { expiresAt - it.clock.serverTime(now) } ?: GRACE)
        lostFor = why
        trace(why)
    }

    // Home closes the link without a voluntary departure. No retry jobs while hidden: the seat is asked for on the way back.
    fun background() {
        if (step == Step.ENDING) return finish("unavailable")
        if (step == Step.CLOSED || step == Step.BACKGROUND) return
        if (resume.isEmpty()) return leave()
        away("background/$step", loop.now())
        step = Step.BACKGROUND
        reset(false)
        exit?.refresh()
        observer?.changed(this)
    }

    fun foreground() {
        if (step == Step.BACKGROUND) {
            resumeSeat()
            exit?.refresh()
        }
    }

    private fun resumeSeat() {
        if (loop.now() >= deadline) finish("timeout")
        else open(RoomWire.encode("RESUME", "route" to route, "member" to member,
            "proof" to resume, "g" to g, "rev" to rev))
    }

    private fun reset(leave: Boolean) {
        ++epoch
        matchId++
        checkFailed = false
        playback?.detach()
        loop.clear()
        pair.reset()
        link?.stop(leave)
        link = null
        snapshot = null
        lobby = null
        readyId = 0
        title = null
        change = null
        host = null
        people = null
        state = null
        clock = null
        probes.clear()
        pending.clear()
        offered = false
        recapAsk = null
        refresh = 0
        proof = ""
        attach = emptyArray()
        heard.clear()
        copiesFor = 0
    }

    // Level 5, a guest in the lobby: the cuts it can play go to the host's TV, once per film and link, from memory.
    private fun reportCopies(): Boolean {
        val view = snapshot ?: return false
        val (movie, list) = copies ?: return false
        if (view.isHost || wireLevel < 5 || movie != view.title.getString("movie") || view.state.getString("mode") != "lobby") return false
        if (copiesFor == view.g) return true
        copiesId = command("COPIES", "g" to view.g, "copies" to RoomWire.copies(RoomIdentity.cuts(list))) ?: return false
        copiesFor = view.g
        return true
    }

    // Level 5: a guest that can play none of the host's copies tells the host's TV the cuts it has, and gives it a while to
    // switch to one before Can't Play This Movie. With nothing read there is nothing to switch to.
    private fun awaitSwitch(id: Long, movie: String, read: List<RoomIdentity.Copy>) {
        copies = movie to read
        if (read.isEmpty() || !reportCopies()) return finish("noMatch", leave = true)
        awaiting = id
        later(SWITCH_WAIT) { if (awaitingCut && awaiting == id) finish("noMatch", leave = true) }
    }

    fun cancelGuestMatch() {
        matchId++
        checkFailed = false
    }

    /** Start once with the full ranked result. A canceled or stale search must never evict a seat. */
    @JvmOverloads fun matchGuest(view: Snapshot, rows: List<Stream>, expectedMs: Long, previous: RoomIdentity.Copy?,
                   executor: Executor = Screen.pool, incomplete: Boolean = false, prepare: (RoomIdentity.Copy) -> Unit) {
        fun current(): Boolean {
            val now = snapshot ?: return false
            return now.clock === view.clock && now.g == view.g && !now.isHost &&
                lobby?.mode != "finished" && lobby?.you?.ready == false
        }
        if (!current()) return
        val movie = view.title.getString("movie")
        val hostTiming = RoomTiming(view.title.getLong("duration"), view.title.getInt("fpsMilli"))
        val id = ++matchId
        checkFailed = false
        // Level 5: the copies already read for this movie are taken again without a read, a big copy is opened only if this
        // TV's line can carry it ([RoomSpeed]), and the rest are read once the match is open, for the host's TV.
        val reports = wireLevel >= 5
        val known = copies?.takeIf { reports && it.first == movie }?.second.orEmpty()
        val connection = epoch
        executor.execute {
            val result = runCatching {
                RoomIdentity.pick(movie, rows, expectedMs, hostTiming, previous, { matchId != id }, known)
            }.getOrElse { RoomIdentity.Selection(unreadable = true) }
            var read: List<RoomIdentity.Copy>? = null
            fun all() = read ?: RoomIdentity.inventory(movie, rows, expectedMs, known + result.read) { matchId != id }.also { read = it }
            val chosen = result.copy?.let { first ->
                if (!reports) first else runCatching {
                    RoomSpeed.choose(first, { all().filter { hostTiming.matches(it.timing) } }) { RoomSpeed.test(it, { matchId != id }) }
                }.getOrDefault(first)
            }
            if (id == matchId) loop.post(0) {
                if (id != matchId || !current()) return@post
                val seat = lobby ?: return@post
                when {
                    chosen != null -> prepare(chosen)
                    !incomplete && !result.unreadable -> if (reports) awaitSwitch(id, movie, result.read) else finish("noMatch", leave = true)
                    // The caller retains this exact paused decoder across a mid-film reconnect.
                    seat.inProgress && seat.you.included && previous?.movie == movie &&
                        hostTiming.matches(previous.timing) -> prepare(previous)
                    else -> {
                        checkFailed = true
                        observer?.changed(this)
                    }
                }
            }
            // Its copies hold for the movie on this link, whatever becomes of this match (a prepared copy ends it).
            if (reports && chosen != null) {
                val mine = runCatching {
                    read ?: RoomIdentity.inventory(movie, rows, expectedMs, known + result.read) { epoch != connection }
                }.getOrNull() ?: return@execute
                if (epoch == connection) loop.post(0) {
                    if (epoch != connection || snapshot?.title?.getString("movie") != movie) return@post
                    copies = movie to mine
                    reportCopies()
                }
            }
        }
    }

    fun leave() = finish("left", true)

    fun end(shown: RoomLobby): Boolean {
        if (shown !== lobby || !shown.you.host || step != Step.ONLINE) return false
        if (link?.send(RoomWire.encode("END", "id" to nextId, "term" to shown.term, "g" to shown.g)) != true) {
            finish("unavailable")
            return false
        }
        step = Step.ENDING
        snapshot = null
        lobby = null
        playback?.detach()
        exit?.ending()
        // Only CLOSED ended proves delivery. Back and Stop still close immediately.
        loop.post(2000) { if (step == Step.ENDING) finish("timeout") }
        return true
    }

    private fun finish(reason: String, leave: Boolean = false, retryMs: Long = 0) {
        if (step == Step.CLOSED) return
        val sent = leave && step in Step.WELCOME..Step.ONLINE &&
            link?.send(RoomWire.encode("LEAVE", "id" to nextId)) == true
        val ending = step == Step.ENDING
        step = Step.CLOSED
        copies = null
        reset(sent || ending)
        invitation = null
        route = ""
        resume = ""
        member = 0
        expiresAt = 0
        deadline = 0
        val notify = observer
        observer = null
        val owner = exit
        exit = null
        owner?.closed(reason)
        notify?.closed(reason, retryMs)
    }
}
