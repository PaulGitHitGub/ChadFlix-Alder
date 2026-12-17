package dev.alder

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import kotlin.random.Random

/** One foreground owner. All state transitions, including callbacks from OkHttp, run on the main loop. */
internal class RoomSession(
    private val loop: Loop,
    private val connect: (RoomLink.Events) -> RoomLink,
    listener: Listener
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
        fun create(context: Context, origin: String, listener: Listener): RoomSession {
            val app = context.applicationContext
            val main = Handler(Looper.getMainLooper())
            val loop = object : Loop {
                override fun now() = SystemClock.elapsedRealtime()
                override fun post(delay: Long, action: () -> Unit) { main.postDelayed(action, delay) }
                override fun clear() = main.removeCallbacksAndMessages(null)
            }
            return RoomSession(loop, { RoomSocket(app, origin, it) }, listener)
        }
    }

    class Snapshot(val member: Long, val title: JSONObject, val host: JSONObject, val people: JSONObject,
                   val state: JSONObject, val clock: RoomClock) {
        val g = title.getLong("g")
        val rev = state.getLong("rev")
        val term = host.getLong("term")
        val seq = people.getLong("seq")
        val isHost = member == host.getLong("member")
    }

    private enum class Step { IDLE, OPEN, UPGRADE, WELCOME, SYNC, ONLINE, RETRY, CLOSED }

    var snapshot: Snapshot? = null
        private set
    var invitation: String? = null
        private set
    var expiresAt = 0L
        private set
    private var observer: Listener? = listener
    private var step = Step.IDLE
    @Volatile private var epoch = 0L
    private var link: RoomLink? = null
    private var attach = emptyArray<Pair<String, Any>>()
    private var proof = ""
    private var route = ""
    private var resume = ""
    private var member = 0L
    private var nextId = 1L
    private var g = 1L
    private var rev = 1L
    private var deadline = 0L
    private var backoff = 1000L

    private var title: JSONObject? = null
    private var host: JSONObject? = null
    private var people: JSONObject? = null
    private var state: JSONObject? = null
    private var clock: RoomClock? = null
    private val probes = HashSet<Long>()
    private var missed = 0
    private val pending = HashSet<Long>()
    private var refresh = 0L

    fun host(name: String, movie: String, duration: Long, salt: String, check: String) {
        require(RoomWire.validName(name) && RoomWire.validFile(movie, duration, salt, check))
        begin(RoomWire.encode("CREATE"), arrayOf("name" to name, "movie" to movie, "duration" to duration,
            "salt" to salt, "check" to check))
    }

    fun join(name: String, code: String) {
        require(RoomWire.validName(name))
        begin(RoomWire.encode("JOIN", "code" to code), arrayOf("name" to name))
    }

    private fun begin(body: String, fields: Array<Pair<String, Any>>) {
        check(step == Step.IDLE)
        attach = fields
        open(body)
    }

    private fun later(delay: Long, action: () -> Unit) {
        val current = epoch
        loop.post(delay) { if (current == epoch) action() }
    }

    private fun open(body: String) {
        step = Step.OPEN
        val current = ++epoch
        val events = object : RoomLink.Events {
            fun dispatch(action: () -> Unit) {
                if (epoch == current) loop.post(0) { if (epoch == current) action() }
            }
            override fun text(value: String) = dispatch { receive(value) }
            override fun upgraded() = dispatch {
                if (step != Step.UPGRADE) return@dispatch finish("invalid")
                step = Step.WELCOME
                val frame = RoomWire.encode("ATTACH", "proof" to proof, *attach)
                proof = ""
                attach = emptyArray()
                if (!write(frame)) return@dispatch
                later(5000) { if (step == Step.WELCOME) lost("timeout") }
            }
            override fun lost() = dispatch { this@RoomSession.lost("unavailable") }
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
        lost("unavailable")
        return false
    }

    private fun receive(text: String) {
        val m = RoomWire.decode(text) ?: return finish("invalid")
        val type = m.getString("type")
        if (type == "CLOSED") return finish(m.getString("reason"))
        if (type == "ERROR") {
            val reason = m.getString("reason")
            if (!m.has("id")) {
                if (reason == "throttled" && resume.isEmpty()) return finish(reason, retryMs = m.getLong("retryMs"))
                if (step == Step.ONLINE && reason == "throttled") return
                if (reason in listOf("timeout", "unavailable", "busy", "throttled")) return lost(reason)
                return finish(reason)
            }
            val id = m.getLong("id")
            if (id == refresh) return lost(reason)
            if (pending.remove(id)) {
                if (reason == "stale") requestSnapshot()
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
                link!!.upgrade(route, m.getString("slot"))
            }
            Step.WELCOME -> {
                if (type != "WELCOME" || (member != 0L && m.getLong("member") != member)) return finish("invalid")
                member = m.getLong("member")
                resume = m.getString("resume")
                expiresAt = m.getLong("until")
                nextId = m.getLong("nextId")
                step = Step.SYNC
                clock = RoomClock(loop.now())
                later(5000) { if (step == Step.SYNC) lost("timeout") }
                probe(5)
            }
            Step.SYNC, Step.ONLINE -> update(type, m)
            else -> finish("invalid")
        }
    }

    private fun update(type: String, m: JSONObject) {
        when (type) {
            "TITLE" -> {
                if (m.getLong("g") < g) return finish("stale")
                title = m
                host = null
                people = null
                state = null
                if (snapshot != null && snapshot?.g != m.getLong("g")) {
                    snapshot = null
                    observer?.changed(this)
                }
            }
            "HOST" -> {
                if (title == null) return finish("invalid")
                host = m
                if (m.getLong("member") != member) invitation = null
            }
            "PEOPLE" -> {
                if (host == null || m.getLong("g") != title?.getLong("g")) return finish("invalid")
                people = m
            }
            "STATE" -> {
                if (people == null || m.getLong("g") != title?.getLong("g") || m.getLong("rev") < rev ||
                    m.getLong("media") > title!!.getLong("duration")) return finish("invalid")
                g = m.getLong("g")
                rev = m.getLong("rev")
                state = m
                if (refresh != 0L) {
                    pending.removeAll { it <= refresh }
                    refresh = 0
                }
                publish()
            }
            "PONG" -> {
                if (!probes.remove(m.getLong("a"))) return
                missed = 0
                val c = clock!!
                if (!c.sample(m.getLong("a"), m.getLong("b"), m.getLong("c"), loop.now())) return lost("timeout")
                if (m.getLong("rev") > rev) requestSnapshot()
                else if (step == Step.SYNC && state != null && c.ready) publish()
            }
            "INVITATION" -> {
                if (host?.getLong("member") != member) return finish("invalid")
                invitation = m.getString("code")
                if (snapshot != null) observer?.changed(this)
            }
            "ACK" -> pending.remove(m.getLong("id"))
            else -> finish("invalid")
        }
    }

    private fun publish() {
        if (clock?.ready != true || refresh != 0L) return
        if (clock!!.serverTime(loop.now()) >= expiresAt) return finish("expired")
        val rows = people!!.getJSONArray("members")
        if ((0 until rows.length()).none { rows.getJSONArray(it).getLong(0) == member }) return finish("invalid")
        snapshot = Snapshot(member, title!!, host!!, people!!, state!!, clock!!)
        if (step == Step.SYNC) {
            step = Step.ONLINE
            deadline = 0
            backoff = 1000
            later(expiresAt - clock!!.serverTime(loop.now())) { finish("expired") }
        }
        observer?.changed(this)
    }

    private fun probe(left: Int) {
        if (left == 0) {
            if (missed >= 2) return lost("timeout")
            missed++
            probes.clear()
        }
        val a = loop.now()
        probes.add(a)
        if (!write(RoomWire.encode("PING", "a" to a, "rev" to rev))) return
        later(if (left > 1) 150 else 15000) { probe((left - 1).coerceAtLeast(0)) }
    }

    /** The caller supplies the generation, revision, term and roster it actually displayed.
     * No queued intent can acquire fresh authority after a movie change or promotion. */
    fun command(type: String, vararg fields: Pair<String, Any>): Long? {
        val view = snapshot ?: return null
        if (step != Step.ONLINE || type == "LEAVE" || type == "SNAPSHOT") return null
        for ((key, value) in fields) when (key) {
            "g" -> if (value != view.g) return null
            "rev" -> if (value != view.rev && type != "PAUSE") return null
            "seq" -> if (value != view.seq) return null
            "term" -> if (value != view.term || !view.isHost) return null
        }
        val id = nextId++
        val text = RoomWire.encode(type, "id" to id, *fields)
        pending.add(id)
        if (!write(text)) return null
        later(3000) { if (pending.contains(id)) requestSnapshot() }
        return id
    }

    private fun requestSnapshot() {
        if (refresh != 0L) return
        val id = nextId++
        refresh = id
        if (!write(RoomWire.encode("SNAPSHOT", "id" to id, "g" to g, "rev" to rev))) return
        later(3000) { if (refresh == id) lost("timeout") }
    }

    private fun lost(reason: String) {
        if (resume.isEmpty()) return finish(reason)
        reset(false)
        val now = loop.now()
        if (deadline == 0L) deadline = now + 30000
        if (now >= deadline) return finish("timeout")
        step = Step.RETRY
        val delay = (backoff * Random.nextDouble(0.8, 1.2)).toLong()
        backoff = (2 * backoff).coerceAtMost(8000)
        later(minOf(delay, deadline - now)) {
            if (loop.now() >= deadline) finish("timeout")
            else open(RoomWire.encode("RESUME", "route" to route, "member" to member,
                "proof" to resume, "g" to g, "rev" to rev))
        }
        observer?.changed(this)
    }

    private fun reset(leave: Boolean) {
        ++epoch
        loop.clear()
        link?.stop(leave)
        link = null
        snapshot = null
        invitation = null
        title = null
        host = null
        people = null
        state = null
        clock = null
        missed = 0
        probes.clear()
        pending.clear()
        refresh = 0
        proof = ""
        attach = emptyArray()
    }

    fun leave() = finish("left", true)

    private fun finish(reason: String, leave: Boolean = false, retryMs: Long = 0) {
        if (step == Step.CLOSED) return
        val sent = leave && step in Step.SYNC..Step.ONLINE &&
            link?.send(RoomWire.encode("LEAVE", "id" to nextId)) == true
        step = Step.CLOSED
        reset(sent)
        route = ""
        resume = ""
        member = 0
        expiresAt = 0
        val notify = observer
        observer = null
        notify?.closed(reason, retryMs)
    }
}
