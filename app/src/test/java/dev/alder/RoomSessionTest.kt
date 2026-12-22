package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

internal open class RoomFixture : RoomSession.Loop, RoomSession.Listener {
    protected var time = 500L
    protected val jobs = mutableListOf<Pair<Long, () -> Unit>>()
    override fun now() = time
    override fun post(delay: Long, action: () -> Unit) { jobs.add(time + delay to action) }
    override fun clear() = jobs.clear()
    protected fun tick(delta: Long = 0) {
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

    protected val links = mutableListOf<Fake>()
    protected val link get() = links.last()
    protected val closes = mutableListOf<String>()
    protected var updates = 0
    protected var error = ""
    override fun changed(session: RoomSession) { updates++ }
    override fun rejected(id: Long, reason: String) { error = reason }
    protected var retry = 0L
    override fun closed(reason: String, retryMs: Long) { closes.add(reason); retry = retryMs }
    protected val room = RoomSession(this, { events ->
        assertTrue(links.all { it.stopped })
        Fake(events).also { links.add(it) }
    }, this, "https://fixture.invalid")

    protected fun value(seed: Int, length: Int = 16) =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(length) { (seed + it).toByte() })
    protected inner class Fake(val events: RoomLink.Events) : RoomLink {
        var stopped = false
        var failSend = false
        override var level = 2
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
            receive("TITLE", """"movie":"tt1234567","g":$g,"duration":80000,"fpsMilli":23976""")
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
    protected fun join() = room.join("Jo", "0042")
}

internal class RoomSessionTest : RoomFixture() {
    private val prepared = """[1,"Jo","fileReady",true,false]"""
    private val checking = """[2,"Jo","checking",false,false]"""
    private val otherHost = """[2,"Jo","fileReady",true,false]"""
    private val guest = """[1,"Jo","fileReady",false,false]"""
    private val lobby get() = room.lobby!!

    private fun roster(rows: String, seq: Int, host: Int = 1, rev: Int = 1, mode: String = "lobby",
                       cause: String = "create", at: Long = 0, media: Long = 0) {
        link.receive("HOST", """"member":$host,"term":1,"previous":1,"until":0""")
        link.receive("PEOPLE", """"g":1,"seq":$seq,"members":[$rows]""")
        link.receive("STATE", """"g":1,"rev":$rev,"mode":"$mode","at":$at,"media":$media,"until":80000,"actor":0,"cause":"$cause"""")
    }

    /** Level 5 is two features' (COPIES, and The Story So Far's RECAP). A TV with one of them, sent the other's field or message,
     *  keeps its room, as it does for one of a later release. */
    private fun keepsItsRoomWith(field: String) {
        join()
        link.level = 5
        link.grant()
        link.receive("WELCOME", """"member":1,"resume":"${value(5)}","until":1000000,"nextId":1,$field""")
        assertEquals(emptyList<String>(), closes)
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        assertTrue(room.snapshot!!.isHost)
    }
    @Test fun theOtherLevelFiveFeaturesFieldDoesNotCloseTheRoom() = keepsItsRoomWith(""""recap":true""")
    @Test fun aLaterReleasesFieldDoesNotCloseTheRoom() = keepsItsRoomWith(""""later":"soon"""")
    @Test fun aLaterReleasesListDoesNotCloseTheRoom() = keepsItsRoomWith(""""rows":[[1,"a"],[2,"b"]]""")

    @Test fun aMessageThisTvDoesNotKnowDoesNotCloseTheRoom() {
        join()
        link.level = 5
        link.online()
        val g = room.snapshot!!.g
        link.receive("RECAP_GRANT", """"id":4,"proof":"${value(3)}","at":300000,"until":1000000""")
        assertEquals(emptyList<String>(), closes)
        link.receive("LATER", """"g":1,"list":[[90000,25000,2]]""")
        assertEquals(emptyList<String>(), closes)
        assertEquals(g, room.snapshot!!.g)
    }

    @Test fun startConfirmationBindsExactSeatsAndDoesNotSilentlyExcludeAnArrival() {
        join()
        link.online()
        assertFalse(lobby.canStartEveryone || lobby.canStartWithout)
        roster("$prepared,$checking", 4)
        val single = lobby
        assertTrue(single.canStartWithout)
        assertNull(room.start(single))
        roster("""$prepared,$checking,[8,"Jo","reconnecting",false,false]""", 5)
        assertNull(room.start(single, without = true))
        assertEquals(3, lobby.total)
        assertEquals(1, lobby.readyCount)
        assertEquals(listOf(2L, 8L), lobby.notReady.map { it.member })
        assertEquals(1L, room.start(lobby, without = true))
        assertEquals("[2,8]", link.sent.last().getJSONArray("exclude").toString())
        assertEquals(5L, link.sent.last().getLong("seq"))
        val held = lobby
        roster("$prepared,$otherHost", 6)
        assertNull(room.start(held, without = true))
        assertNull(room.start(lobby, without = true))
        assertTrue(lobby.canStartEveryone)
        assertEquals(2L, room.start(lobby))
        assertEquals(0, link.sent.last().getJSONArray("exclude").length())
        val all = lobby
        roster("$prepared,$checking", 7)
        assertNull(room.start(all))
        assertNull(room.start(lobby))
        roster("""[1,"Jo","loading",false,false],$checking""", 8)
        assertFalse(lobby.canStartEveryone || lobby.canStartWithout)
    }

    @Test fun guestMustConfirmAfterFileReadyAndReconnectionAndCannotReuseAnOldMovie() {
        join()
        link.online()
        roster("""[1,"Jo","loading",false,false],$otherHost""", 4, host = 2)
        assertNull(room.ready(lobby, true))
        roster("$guest,$otherHost", 5, host = 2)
        val first = lobby
        assertFalse(first.you.host)
        assertEquals(1L, room.ready(first, true))
        assertTrue(lobby.updating)
        assertNull(room.ready(lobby, true))
        assertFalse(lobby.you.ready)
        roster("$prepared,$otherHost", 6, host = 2)
        link.receive("ACK", """"id":1""")
        assertTrue(lobby.canWithdraw)
        link.lose()
        assertNull(room.lobby)
        assertEquals(RoomClock.NO_ESTIMATE, room.positionMs())
        tick(1200)
        link.online(2)
        roster("""[1,"Jo","joined",false,false],$otherHost""", 8, host = 2)
        assertFalse(lobby.you.ready || lobby.canReady)
        roster("$guest,$otherHost", 9, host = 2)
        assertNull(room.ready(first, true))
        val next = lobby
        assertTrue(next.canReady)
        link.view(g = 2, rev = 2)
        assertNull(room.ready(next, true))
        assertFalse(link.sent.any { it.getString("type") == "READY" })
    }

    @Test fun backCanWithdrawBeforeReadyAckAndARejectionReenablesTheButton() {
        join()
        link.online()
        roster("$guest,$otherHost", 4, host = 2)
        assertEquals(1L, room.ready(lobby, true))
        assertEquals(2L, room.ready(lobby, false))
        link.receive("ACK", """"id":1""")
        assertTrue(lobby.updating)
        assertNull(room.ready(lobby, false))
        link.receive("ACK", """"id":2""")
        assertTrue(lobby.canReady)
        room.ready(lobby, true)
        link.receive("ERROR", """"id":3,"reason":"forbidden","retryMs":0""")
        assertTrue(lobby.canReady)
    }

    /** The host's languages ride on its START, and come back to every TV on STATE, only with a service that says it takes them. */
    @Test fun theHostsLanguagesGoWithStartAndComeBackOnTheStateForAServiceThatTakesThem() {
        join()
        link.level = 3
        link.grant()
        assertEquals(3, link.sent.single().getInt("level"))
        link.welcome()
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        roster("$prepared,$otherHost", 4)
        assertNull(room.snapshot!!.languages)
        assertNotNull(room.start(lobby, languages = RoomLanguages("ja", "en", foreign = true)))
        assertEquals("ja", link.sent.last().getString("audio"))
        assertEquals("en:foreign", link.sent.last().getString("subs"))
        val included = """[1,"Jo","fileReady",true,true],[2,"Jo","fileReady",true,true]"""
        link.receive("HOST", """"member":1,"term":1,"previous":1,"until":0""")
        link.receive("PEOPLE", """"g":1,"seq":5,"members":[$included]""")
        link.receive("STATE", """"g":1,"rev":2,"mode":"running","at":${time + 4000},"media":0,"until":90000,"actor":1,"cause":"start","audio":"ja","subs":"en:foreign"""")
        assertEquals(RoomLanguages("ja", "en", foreign = true), room.snapshot!!.languages)
        assertEquals(3, lobby.seconds)
        assertTrue(closes.isEmpty())
    }

    /** Pass 14: a TV that joins mid-film starts in the host's languages now. The host sends them (TRACKS) during a film only,
     *  to a level 4 service only; a guest never does. */
    @Test fun theHostsLanguagesNowGoOnTracksDuringAFilmToAServiceThatTakesThem() {
        join()
        link.level = 4
        link.grant()
        link.welcome()
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        roster("$prepared,$otherHost", 4)
        val italian = RoomLanguages("it", "")
        assertNull("not in the lobby", room.tracks(italian))
        val included = """[1,"Jo","fileReady",true,true],[2,"Jo","fileReady",true,true]"""
        roster(included, 5, rev = 2, mode = "running", cause = "start", at = time - 1000)
        assertNotNull(room.tracks(italian))
        val sent = link.sent.last()
        assertEquals("TRACKS", sent.getString("type"))
        assertEquals(listOf("audio", "g", "id", "subs", "term", "type", "v"), sent.keys().asSequence().sorted().toList())
        assertEquals("it", sent.getString("audio"))
        assertEquals("", sent.getString("subs"))
        assertEquals("en:foreign", room.tracks(RoomLanguages("en", "en", foreign = true))?.let { link.sent.last().getString("subs") })
        assertNull("a code the wire would refuse", room.tracks(RoomLanguages("it", "Italian")))
        roster(included, 6, host = 2, rev = 3, mode = "running", cause = "start", at = time - 1000)
        assertNull("a guest's languages are its own", room.tracks(italian))
        assertTrue(closes.isEmpty())
    }

    @Test fun aLevel3ServiceIsSentNoTracks() {
        join()
        link.level = 3
        link.grant()
        link.welcome()
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        val included = """[1,"Jo","fileReady",true,true],[2,"Jo","fileReady",true,true]"""
        roster(included, 5, rev = 2, mode = "running", cause = "start", at = time - 1000)
        assertNull(room.tracks(RoomLanguages("it", "")))
        assertTrue(link.sent.none { it.getString("type") == "TRACKS" })
    }

    @Test fun anOlderServiceIsSentNoLevelAndNoLanguagesAndAStrangeCodeNeverCostsTheStart() {
        join()
        link.online() // the fixture's service is level 2
        assertFalse(link.sent.first().has("level"))
        roster("$prepared,$otherHost", 4)
        assertNotNull(room.start(lobby, languages = RoomLanguages("ja", "en")))
        assertEquals("START", link.sent.last().getString("type"))
        assertFalse(link.sent.last().has("audio") || link.sent.last().has("subs"))
        assertNull(room.snapshot!!.languages)
        // A code the wire would refuse (a saved choice from an odd track): Start goes, without either language.
        link.level = 3
        link.receive("ERROR", """"id":1,"reason":"stale","retryMs":0""")
        roster("$prepared,$otherHost", 5)
        assertNotNull(room.start(lobby, languages = RoomLanguages("en", "English")))
        assertEquals(5L, link.sent.last().getLong("seq"))
        assertFalse(link.sent.last().has("audio"))
    }

    /** The level said on ATTACH is the lower of the TV's and the service's: a newer service hears this TV's own, and a later
     *  TV (level 5, say) on a level 4 service will still say 4, which that service takes. */
    @Test fun theTvSaysTheLowerOfItsOwnLevelAndItsServices() {
        join()
        link.level = 5
        link.grant()
        assertEquals(RoomSession.LEVEL, link.sent.single().getInt("level"))
    }

    // The Story So Far (level 5): a guest outside a running film, on a link whose WELCOME offered it.
    private fun lateGuest(level: Int = 5, offered: Boolean = true, host: Int = 2) {
        join()
        link.level = level
        link.grant()
        link.receive("WELCOME", """"member":1,"resume":"${value(5)}","until":1000000,"nextId":1${if (offered) ""","recap":true""" else ""}""")
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        roster("""[1,"Jo","fileReady",false,false],[2,"Al","watching",true,true]""", 4, host = host, rev = 2, mode = "running",
            cause = "start", at = 1)
        assertNotNull(room.snapshot)
    }

    @Test fun aLateGuestAsksForTheStorySoFarAndHearsTheRoomsCut() {
        lateGuest()
        assertTrue(room.recapOffered)
        var heard: RoomSession.RecapGrant? = null
        val id = room.recap("pt-BR") { heard = it }!!
        val sent = link.sent.last()
        assertEquals("RECAP", sent.getString("type"))
        assertEquals(listOf("g", "id", "lang", "type", "v"), sent.keys().asSequence().sorted().toList())
        assertEquals("pt-BR", sent.getString("lang"))
        link.receive("RECAP_GRANT", """"id":$id,"proof":"${value(9)}","at":600000,"until":70000""")
        link.receive("ACK", """"id":$id""")
        assertEquals(600000L, heard!!.at)
        assertEquals(value(9), heard!!.proof)
        assertTrue(closes.isEmpty())
    }

    @Test fun noRecapWithoutTheOfferBelowLevel5OrForTheHost() {
        lateGuest(offered = false)
        assertFalse(room.recapOffered)
        assertNull(room.recap("en") { fail() })
        assertTrue(link.sent.none { it.getString("type") == "RECAP" })
    }

    @Test fun aLevel4ServiceIsNeverAskedForARecap() {
        lateGuest(level = 4)
        assertFalse(room.recapOffered)
        assertNull(room.recap("en") { fail() })
    }

    @Test fun theHostNeverAsksForARecap() {
        lateGuest(host = 1)
        assertNull(room.recap("en") { fail() })
    }

    @Test fun aRefusedRecapSaysNoAndANewFilmOrALostLinkDropsTheAsk() {
        lateGuest()
        var answers = 0
        var heard: RoomSession.RecapGrant? = RoomSession.RecapGrant("x", 1)
        val first = room.recap("en") { answers++; heard = it }!!
        link.receive("ERROR", """"id":$first,"reason":"forbidden","retryMs":0""")
        assertEquals(1, answers)
        assertNull(heard)
        // A grant for an ask made before the film changed is not heard.
        val second = room.recap("en") { answers++ }!!
        link.receive("TITLE", """"movie":"tt7654321","g":2,"duration":80000,"fpsMilli":23976""")
        link.receive("RECAP_GRANT", """"id":$second,"proof":"${value(9)}","at":600000,"until":70000""")
        assertEquals(1, answers)
        assertTrue(closes.isEmpty())
        // A lost link forgets the offer until the next WELCOME says it again.
        link.lose()
        assertFalse(room.recapOffered)
    }

    @Test fun projectedCountdownStopsOnCancellationAndDiscardedCallbacksStaySilent() {
        join()
        link.online()
        val included = """[1,"Jo","fileReady",true,true],[2,"Jo","fileReady",true,true]"""
        roster(included, 4, rev = 2, mode = "running", cause = "start", at = time + 4000)
        assertEquals(3, lobby.seconds)
        tick(1000)
        assertEquals(2, lobby.seconds)
        tick(1999)
        assertEquals(1, lobby.seconds)
        assertEquals(1L, room.cancelStart(lobby))
        assertEquals("CANCEL_START", link.sent.last().getString("type"))
        roster("$prepared,$otherHost", 5, rev = 3, cause = "cancelStart")
        assertTrue(lobby.cancelled)
        assertEquals(0, lobby.seconds)
        assertNull(room.cancelStart(lobby))
        val before = updates
        tick(10)
        assertEquals(before, updates)
        roster(included, 6, rev = 4, mode = "running", cause = "start", at = time + 4000)
        room.leave()
        tick(3000)
        assertNull(room.lobby)
        clean("left")
    }

    @Test fun theCountdownRunsFromTen() {
        join()
        link.online()
        roster("""[1,"Jo","fileReady",true,true],[2,"Jo","fileReady",true,true]""", 4, rev = 2, mode = "running", cause = "start",
            at = time + 1000 + ROOM_COUNTDOWN_MS)
        assertEquals(10, lobby.seconds)
        tick(9000)
        assertEquals(1, lobby.seconds)
        tick(1000)
        assertEquals(0, lobby.seconds)
    }

    @Test fun lastSecondWithdrawalUsesTheScheduledRevisionAndGeneralWaitingState() {
        join()
        link.online()
        roster("""[1,"Jo","fileReady",true,true],[2,"Jo","fileReady",true,true]""", 4,
            host = 2, rev = 2, mode = "running", cause = "start", at = time + 1001)
        assertEquals(1, lobby.seconds)
        assertFalse(lobby.canCancelStart)
        assertEquals(1L, room.ready(lobby, false))
        assertEquals(2, link.sent.last().getInt("rev"))
        assertFalse(link.sent.last().getBoolean("value"))
        roster("$guest,$otherHost", 5, host = 2, rev = 3, cause = "cancelStart")
        link.receive("ACK", """"id":1""")
        tick(5)
        assertTrue(lobby.canReady && lobby.cancelled)
        assertFalse(lobby.you.included)
    }

    @Test fun newcomersAndReturningTvsNeverSeeAnOldCancellation() {
        join()
        repeat(2) {
            link.grant()
            link.welcome()
            link.receive("TITLE", """"movie":"tt1234567","g":1,"duration":80000,"fpsMilli":23976""")
            roster("$guest,$otherHost", 5 + it, host = 2, rev = 3, cause = "cancelStart")
            repeat(5) { i -> if (i > 0) tick(150); link.pong(3) }
            assertFalse(lobby.cancelled)
            if (it == 0) {
                link.lose()
                tick(1200)
            }
        }
    }

    @Test fun waitingGuestJoinsOnlyAfterReadyAndProjectsAgainForRunningAndPausedCatchUp() {
        join()
        link.online()
        val host = """[2,"Jo","fileReady",true,true]"""
        val at = time + 4000
        roster("$guest,$host", 4, 2, 2, "running", "start", at)
        assertFalse(lobby.you.included || lobby.inProgress)
        assertTrue("arrived during the countdown", lobby.seconds > 0)
        assertFalse("it waits for the film", lobby.canReady)
        assertNull(room.ready(lobby, true))
        tick(3000)
        assertEquals(0, lobby.seconds)
        assertTrue(lobby.waiting && lobby.canReady)
        tick(4200)
        assertEquals(4200L, room.positionMs())
        room.ready(lobby, true)
        assertTrue(lobby.waiting)
        tick(80)
        val catching = """[1,"Jo","catching",true,true],$host"""
        roster(catching, 5, 2, 2, "running", "start", at)
        link.receive("ACK", """"id":1""")
        assertFalse(lobby.waiting || lobby.canWithdraw)
        assertEquals("catching", lobby.you.phase)
        assertEquals(4280L, room.positionMs())
        roster(catching, 6, 2, 3, "paused", "pause", time + 1000, 4300)
        tick(1000)
        assertEquals(4300L, room.positionMs())
    }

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

    @Test fun noMatchIsLocalAndLeavesImmediatelyWithoutPublishingFileState() {
        join()
        link.online()
        roster("""[1,"Jo","checking",false,false],$otherHost""", 4, host = 2)
        room.matchGuest(room.snapshot!!, emptyList(), 0, null, { it.run() }) { fail() }
        tick()
        clean("noMatch")
        assertEquals(listOf("LEAVE"), link.sent.filter { it.has("id") }.map { it.getString("type") })
    }

    @Test fun failedCheckKeepsTheSeatAndAllowsAnotherAttempt() {
        join()
        link.online()
        roster("""[1,"Jo","checking",false,false],$otherHost""", 4, host = 2)
        room.matchGuest(room.snapshot!!, emptyList(), 0, null, { it.run() }, incomplete = true) { fail() }
        tick()
        assertTrue(room.checkFailed && closes.isEmpty() && !link.stopped)
        val invalid = Stream("[TB+] 1080p", "", "bad", emptyMap(), 0, null, null)
        room.matchGuest(room.snapshot!!, listOf(invalid), 0, null, { it.run() }) { fail() }
        tick()
        assertTrue(room.checkFailed && closes.isEmpty() && !link.stopped)
        assertFalse(link.sent.any { it.getString("type") == "LEAVE" })
        room.matchGuest(room.snapshot!!, emptyList(), 0, null, { it.run() }) { fail() }
        assertFalse(room.checkFailed)
        tick()
        clean("noMatch")
    }

    @Test fun readyDuringMatchCannotEvictTheGuest() {
        join()
        link.online()
        roster("""[1,"Jo","checking",false,false],$otherHost""", 4, host = 2)
        lateinit var delayed: Runnable
        room.matchGuest(room.snapshot!!, emptyList(), 0, null, { delayed = it }) { fail() }
        roster("$prepared,$otherHost", 5, host = 2)
        delayed.run()
        tick()
        assertTrue(closes.isEmpty() && room.lobby!!.you.ready && !room.checkFailed)
    }

    @Test fun promotionDuringMatchCannotEvictTheNewHost() {
        join()
        link.online()
        roster("""[1,"Jo","checking",false,false],$otherHost""", 4, host = 2)
        lateinit var delayed: Runnable
        room.matchGuest(room.snapshot!!, emptyList(), 0, null, { delayed = it }) { fail() }
        roster("""[1,"Jo","checking",false,false],$otherHost""", 5)
        delayed.run()
        tick()
        assertTrue(closes.isEmpty() && room.snapshot!!.isHost)
    }

    @Test fun slowFailedLookupCannotEvictTheNextGeneration() {
        join()
        link.online()
        roster("""[1,"Jo","checking",false,false],$otherHost""", 4, host = 2)
        val old = room.snapshot!!
        lateinit var delayed: Runnable
        room.matchGuest(old, emptyList(), 0, null, { delayed = it }) { fail() }
        link.view(2, 2)
        delayed.run()
        room.matchGuest(old, emptyList(), 0, null, { it.run() }) { fail() }
        tick()
        assertTrue(closes.isEmpty())
        assertEquals(2L, room.snapshot!!.g)
    }

    @Test fun lazyCreateSingleSocketAndImmediateLeave() {
        tick(60000)
        assertTrue(links.isEmpty() && jobs.isEmpty())
        room.host("Jo", "tt1234567", RoomTiming(80000, 23976))
        assertEquals(2, link.request.length())
        link.online()
        val attach = link.sent.first()
        assertEquals("Jo", attach.getString("name"))
        assertEquals(23976, attach.getInt("fpsMilli"))
        assertEquals(setOf("v", "type", "proof", "movie", "name", "duration", "fpsMilli"), attach.keys().asSequence().toSet())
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

    // No network: every try to resume fails as soon as it is made.
    private fun offline(ms: Long) {
        val end = time + ms
        while (time < end && closes.isEmpty()) {
            tick(500)
            if (!link.stopped) link.lose()
        }
    }

    /** Pass 11: a guest 60 s without Wi-Fi ended on Couldn't Reconnect with the room still open, and had to join by code. */
    @Test fun aGuestKeepsTryingWhileTheRoomLivesAndTakesItsOwnSeatBack() {
        join()
        link.online()
        roster("$guest,$otherHost", 5, host = 2)
        link.lose()
        assertEquals("socket/ONLINE", room.lostFor)
        offline(60000)
        assertTrue(closes.isEmpty())
        assertTrue(room.reconnecting)
        assertTrue("about every 8 s once the first tries are spent: ${links.size - 1}", links.size - 1 in 8..12)
        assertTrue(links.drop(1).all { it.request.getString("type") == "RESUME" && it.request.getLong("member") == 1L })
        while (link.stopped && closes.isEmpty()) tick(500) // the network is back: the next try gets through
        link.online(2)
        roster("""[1,"Jo","joined",false,true],$otherHost""", 8, host = 2, rev = 2, mode = "running", cause = "continue")
        assertFalse(room.reconnecting)
        assertTrue(lobby.you.included && lobby.inProgress)
        // To the room's own end and no longer: the room said until 1000000 on its clock, one second ahead of this TV's.
        link.lose()
        offline(2000000)
        assertTrue("$time", time in 999000L..999500L)
        clean("timeout")
    }

    private fun refusedAfterAMinute(refusal: String) {
        join()
        link.online()
        roster("$guest,$otherHost", 5, host = 2)
        link.lose()
        offline(60000)
        while (link.stopped && closes.isEmpty()) tick(500)
        link.receive("ERROR", """"reason":"$refusal","retryMs":0""")
    }

    @Test fun aRoomGoneWhenTheNetworkReturnsIsCouldntReconnectNotRoomClosed() {
        refusedAfterAMinute("expired")
        clean("unavailable")
    }

    /** Six TVs there when it returns: its seat is kept, so it goes on trying and gets in when a place is free. */
    @Test fun aRoomWithNoPlaceLeftWhenTheNetworkReturnsIsTriedAgain() {
        refusedAfterAMinute("full")
        assertTrue(closes.isEmpty())
        assertTrue(room.reconnecting)
        val refused = links.size
        tick(10000)
        assertEquals(refused + 1, links.size)
        link.online(2)
        roster("""[1,"Jo","joined",false,false],$otherHost""", 8, host = 2)
        assertFalse(room.reconnecting)
        room.leave()
    }

    @Test fun aRoomThatRefusesTheFirstWayInStillSaysWhy() {
        join()
        link.receive("ERROR", """"reason":"full","retryMs":0""")
        clean("full")
    }

    @Test fun aHostStillGetsThirtySeconds() {
        join()
        link.online()
        assertTrue(room.snapshot!!.isHost)
        link.lose()
        offline(29000)
        assertTrue(closes.isEmpty())
        offline(2000)
        clean("timeout")
    }

    /** Home or sleep: no tries while hidden. The room keeps a guest's seat, so it is asked for on the way back however
     *  long that took (review: it was refused unasked after 30 s). A host's room has gone or passed on by then. */
    @Test fun aGuestSentHomeAsksForItsSeatWhenItIsBack() {
        join()
        link.online()
        roster("$guest,$otherHost", 5, host = 2)
        room.background()
        assertEquals("background/ONLINE", room.lostFor)
        tick(45000)
        assertEquals("hidden, it never tries", 1, links.size)
        assertTrue(closes.isEmpty())
        room.foreground()
        assertEquals("RESUME", link.request.getString("type"))
        link.online(2)
        roster("""[1,"Jo","joined",false,false],$otherHost""", 8, host = 2)
        assertFalse(room.reconnecting)
        // Home in the middle of a long drop does not cut it short either, and a room that has gone says so on the way back.
        link.lose()
        offline(40000)
        room.background()
        tick(60000)
        room.foreground()
        assertTrue(closes.isEmpty())
        link.receive("ERROR", """"reason":"expired","retryMs":0""")
        clean("unavailable")
    }

    @Test fun aHostSentHomeStillGetsThirtySeconds() {
        join()
        link.online()
        room.background()
        tick(29000)
        room.foreground()
        assertEquals("RESUME", link.request.getString("type"))
        link.lose()
        room.background()
        tick(1500)
        room.foreground()
        clean("timeout")
    }

    /** One line a loss, with what took the link down: the tries that fail after it do not write over it. */
    @Test fun eachLossSaysWhatItWasOnce() {
        val said = mutableListOf<String>()
        room.trace = said::add
        join()
        link.online()
        tick(21000) // two heartbeats unanswered
        assertEquals("probe/ONLINE", room.lostFor)
        tick(1300)
        link.online(2)
        room.command("PLAY", "g" to 1L, "rev" to 1L)
        tick(6000) // no ACK, then no snapshot
        assertEquals("snapshot/ONLINE", room.lostFor)
        tick(1300)
        tick(10000) // the resume got no answer, and the next one loses its socket
        tick(2500)
        link.lose()
        assertEquals("snapshot/ONLINE", room.lostFor)
        assertEquals(listOf("probe/ONLINE", "snapshot/ONLINE"), said)
        room.leave()
    }

    @Test fun oneMissingHeartbeatRetriesOnceAndReturnsToNormalCadence() {
        join()
        link.online()
        val first = link
        repeat(52) { tick(15000); first.pong() }
        tick(15000)
        val missed = first.sent.last().getLong("a")
        tick(3000)
        assertEquals(missed + 3000, first.sent.last().getLong("a"))
        first.pong()
        tick(3501)
        first.receive("PONG", """"a":$missed,"b":${missed+1000},"c":${missed+1000},"rev":99""")
        tick(11499)
        assertEquals(missed + 18000, first.sent.last().getLong("a"))
        first.pong()
        assertEquals(5 + 52 + 3, first.sent.count { it.getString("type") == "PING" })
        assertFalse(first.sent.any { it.getString("type") == "SNAPSHOT" })
        assertFalse(first.stopped)
        assertSame(first, links.single())
        room.leave()
        clean("left")
    }

    @Test fun heartbeatsMissTwiceAndStopWithoutReplaying() {
        join()
        link.online()
        tick(18000)
        assertEquals(7, link.sent.count { it.getString("type") == "PING" })
        tick(2999)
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
