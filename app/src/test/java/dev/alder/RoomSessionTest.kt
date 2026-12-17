package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

internal class RoomSessionTest : RoomSession.Loop, RoomSession.Listener {
    private var time = 500L
    private val jobs = mutableListOf<Pair<Long, () -> Unit>>()
    override fun now() = time
    override fun post(delay: Long, action: () -> Unit) { jobs.add(time + delay to action) }
    override fun clear() = jobs.clear()
    private fun tick(delta: Long = 0) {
        val end = time + delta
        while (true) {
            val job = jobs.minByOrNull { it.first } ?: break
            if (job.first > end) break
            jobs.remove(job)
            time = job.first
            job.second()
        }
        time = end
    }

    private val links = mutableListOf<Fake>()
    private val link get() = links.last()
    private val closes = mutableListOf<String>()
    private var updates = 0
    private var error = ""
    override fun changed(session: RoomSession) { updates++ }
    override fun rejected(id: Long, reason: String) { error = reason }
    private var retry = 0L
    override fun closed(reason: String, retryMs: Long) { closes.add(reason); retry = retryMs }
    private val room = RoomSession(this, { events ->
        assertTrue(links.all { it.stopped })
        Fake(events).also { links.add(it) }
    }, this)

    private fun value(seed: Int, length: Int = 16) =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(length) { (seed + it).toByte() })
    private inner class Fake(val events: RoomLink.Events) : RoomLink {
        var stopped = false
        var failSend = false
        val sent = mutableListOf<JSONObject>()
        lateinit var request: JSONObject
        override fun post(body: String) { request = JSONObject(body) }
        override fun upgrade(route: String, slot: String) {
            assertEquals(value(1), route)
            assertEquals(value(2), slot)
        }
        override fun send(text: String): Boolean {
            check(!stopped)
            sent.add(JSONObject(text))
            return !failSend
        }
        override fun stop(leave: Boolean) { check(!stopped); stopped = true }
        fun receive(type: String, fields: String) {
            events.text("""{"v":1,"type":"$type",$fields}""")
            tick()
        }
        fun grant() {
            receive("OPEN", """"route":"${value(1)}","slot":"${value(2)}","proof":"${value(3)}","until":150000""")
            events.upgraded()
            tick()
            assertEquals("ATTACH", sent.single().getString("type"))
            assertEquals(value(3), sent.single().getString("proof"))
        }
        fun welcome(id: Int = 1) {
            receive("WELCOME", """"member":1,"resume":"${value(id + 4)}","until":1000000,"nextId":$id""")
        }
        fun view(g: Int = 1, rev: Int = 1) {
            receive("TITLE", """"movie":"tt1234567","g":$g,"duration":80000,"salt":"${value(6)}","check":"${value(7,32)}"""")
            receive("HOST", """"member":1,"term":1,"previous":1,"until":0""")
            receive("PEOPLE", """"g":$g,"seq":3,"members":[[1,"Jo","fileReady",true,false]]""")
            receive("STATE", """"g":$g,"rev":$rev,"mode":"lobby","at":0,"media":0,"until":80000,"actor":1,"cause":"create"""")
        }
        fun pong(rev: Int = 1) {
            val a = sent.last { it.getString("type") == "PING" }.getLong("a")
            receive("PONG", """"a":$a,"b":${a+1000},"c":${a+1000},"rev":$rev""")
        }
        fun online(id: Int = 1) {
            grant()
            welcome(id)
            view()
            assertNull(room.snapshot)
            repeat(5) { if (it > 0) tick(150); pong() }
            assertTrue(room.snapshot!!.clock.ready)
            assertEquals(5, sent.count { it.getString("type") == "PING" })
        }
        fun lose() { events.lost(); tick() }
    }
    private fun join() = room.join("Jo", "0042")
    @Test fun numericCodeIsPreservedAndBackoffNeverAutoRetriesJoin() {
        join()
        assertEquals("0042", link.request.get("code"))
        link.receive("ERROR", """"reason":"throttled","retryMs":120000""")
        tick(180000)
        clean("throttled")
        assertEquals(120000L, retry)
        assertEquals(1, links.size)
    }
    private fun clean(reason: String) {
        assertEquals(listOf(reason), closes)
        assertNull(room.snapshot)
        assertNull(room.invitation)
        assertEquals(0L, room.expiresAt)
        assertTrue(links.all { it.stopped })
        assertTrue(jobs.isEmpty())
    }

    @Test fun lazyCreateSingleSocketAndImmediateLeave() {
        tick(60000)
        assertTrue(links.isEmpty() && jobs.isEmpty())
        room.host("Jo", "tt1234567", 80000, value(6), value(7, 32))
        assertEquals(2, link.request.length())
        link.online()
        assertEquals("Jo", link.sent.first().getString("name"))
        link.receive("INVITATION", """"code":"0042","until":1000000""")
        assertEquals("0042", room.invitation)
        room.leave()
        room.leave()
        assertEquals("LEAVE", link.sent.last().getString("type"))
        link.lose()
        clean("left")
    }

    @Test fun lossClearsViewAndNeverReplaysCommandsOrOldCallbacks() {
        join()
        val old = link
        old.online()
        assertEquals(1L, room.command("PLAY", "g" to 1L, "rev" to 1L))
        old.lose()
        assertNull(room.snapshot)
        assertNull(room.command("PAUSE", "g" to 1L, "rev" to 1L))
        tick(1200)
        assertEquals("RESUME", link.request.getString("type"))
        assertEquals(value(5), link.request.getString("proof"))
        old.receive("CLOSED", """"reason":"server"""")
        old.lose()
        link.online(8)
        assertEquals(3, link.sent.first().length())
        assertFalse(link.sent.any { it.getString("type") == "PLAY" })
        assertEquals(8L, room.command("PAUSE", "g" to 1L, "rev" to 1L))
        link.receive("CLOSED", """"reason":"removed"""")
        tick(60000)
        assertEquals(2, links.size)
        clean("removed")
    }

    @Test fun lostAckRequestsSnapshotThenDisconnectsWithoutState() {
        join()
        link.online()
        room.command("PLAY", "g" to 1L, "rev" to 1L)
        tick(2999)
        assertEquals("PLAY", link.sent.last().getString("type"))
        tick(1)
        assertEquals("SNAPSHOT", link.sent.last().getString("type"))
        link.receive("ACK", """"id":2""")
        tick(3000)
        assertTrue(link.stopped)
        assertNull(room.snapshot)
        room.leave()
        clean("left")
    }

    @Test fun currentSnapshotRecoversAndNewGenerationRejectsOldIntents() {
        join()
        link.online()
        room.command("PLAY", "g" to 1L, "rev" to 1L)
        link.receive("ERROR", """"reason":"stale","id":1,"retryMs":0""")
        assertEquals("stale", error)
        assertEquals("SNAPSHOT", link.sent.last().getString("type"))
        link.view(2, 4)
        tick(6000)
        assertEquals(2L, room.snapshot!!.g)
        assertNull(room.command("READY", "g" to 1L, "rev" to 1L, "value" to true))
        assertNull(room.command("CONTINUE", "g" to 2L, "rev" to 4L, "term" to 2L))
        assertNull(room.command("START", "g" to 2L, "rev" to 4L, "seq" to 2L))
        assertEquals(3L, room.command("PLAY", "g" to 2L, "rev" to 4L))
        link.receive("ACK", """"id":3""")
        tick(6000)
        assertEquals(1, link.sent.count { it.getString("type") == "SNAPSHOT" })
        room.leave()
    }

    @Test fun missingProbesAndRepeatedFailedResumeAreBoundedByGrace() {
        join()
        link.grant()
        link.welcome()
        link.view()
        tick(5000)
        assertTrue(link.stopped)
        tick(30000)
        clean("timeout")
        assertTrue(links.drop(1).all { it.request.getString("type") == "RESUME" })
    }

    @Test fun heartbeatsMissTwiceAndStopWithoutReplaying() {
        join()
        link.online()
        tick(44999)
        assertFalse(link.stopped)
        tick(1)
        assertTrue(link.stopped)
        room.leave()
        clean("left")
    }

    @Test fun bootstrapTimeoutAndLateUpgrade() {
        join()
        tick(10000)
        link.events.upgraded()
        link.lose()
        clean("timeout")
    }

    @Test fun welcomeTimeout() {
        join()
        link.grant()
        tick(5000)
        clean("timeout")
    }

    @Test fun replacedSocketIsTerminal() {
        join()
        link.online()
        link.receive("CLOSED", """"reason":"replaced"""")
        link.lose()
        tick(35000)
        clean("replaced")
        assertEquals(1, links.size)
    }

    @Test fun failedSendAndExitDuringRetry() {
        join()
        link.online()
        link.failSend = true
        assertNull(room.command("PLAY", "g" to 1L, "rev" to 1L))
        room.leave()
        tick(50000)
        assertEquals(1, links.size)
        clean("left")
    }

    @Test fun malformedHandshakeAndLateCallbacksFailClosed() {
        join()
        link.events.text("{}")
        link.events.upgraded()
        tick()
        clean("invalid")
    }
}
