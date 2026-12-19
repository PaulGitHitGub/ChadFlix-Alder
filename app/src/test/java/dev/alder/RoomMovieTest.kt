package dev.alder

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.FutureTask

internal class RoomMovieTest : RoomPlaybackFixture() {
    private var discarded = 0
    private fun finish(left: Long = 600000): RoomExit {
        online()
        link.receive("INVITATION", """"code":"0042","until":1000000""")
        val exit = RoomExit(room, { false }, { discarded++ }, {})
        exit.verified(room.snapshot!!)
        link.receive("STATE", """"g":1,"rev":3,"mode":"finished","media":80000,"at":0,"until":${time+1000+left},"cause":"finish","actor":0""")
        return exit
    }

    @Test fun projectedEndSilencesBeforeDelayedFinishAndRequestsOneSnapshot() {
        online()
        val exit = RoomExit(room, { false }, { discarded++ }, {})
        val deck = object : RoomPlayback.Deck {
            override val position get() = room.positionMs()
            override val ready = true
            override val foreground = true
            override fun seekLanded(attempt: Int, elapsedMs: Long, leadMs: Long) = fail("unexpected landing")
            override val buffering = false
            override val playing get() = play
            override val outputPcm = false
            override var speed = 1f
            override var play = false
            override fun seek(position: Long) = fail("unexpected seek")
            override fun discardScrub() {}
        }
        timeline(2, "running", "play", 79000)
        exit.verified(room.snapshot!!)
        RoomPlayback(room, room.snapshot!!, deck) {}.bind()
        tick(999)
        assertTrue(deck.play)
        tick(1)
        assertFalse(deck.play || exit.state.canChooseMovie)
        tick(999)
        assertTrue(sent("SNAPSHOT").isEmpty())
        tick(1)
        assertEquals(1, sent("SNAPSHOT").size)
        link.receive("STATE", """"g":1,"rev":3,"mode":"finished","media":80000,"at":0,"until":602100,"cause":"finish","actor":0""")
        assertEquals(1, discarded)
        assertTrue(exit.state.canChooseMovie)
        assertNull(room.playback)
    }

    @Test fun titleFencesPriorReportsAndLateFramesWithoutLosingTheInvitation() {
        val exit = finish()
        val previous = exit.state
        room.command("STATUS", "g" to 1, "rev" to 3, "phase" to "finished", "rtt" to 0)
        link.receive("TITLE", """"movie":"tt1234568","g":2,"duration":90000,"fpsMilli":23976""")
        assertNull(room.lobby)
        link.receive("STATE", """"g":1,"rev":3,"mode":"finished","media":80000,"at":0,"until":600000,"cause":"finish","actor":1""")
        link.receive("HOST", """"member":1,"term":2,"previous":1,"until":0""")
        link.receive("PEOPLE", """"g":2,"seq":5,"members":[[1,"Jo","fileReady",true,false]]""")
        link.receive("STATE", """"g":2,"rev":4,"mode":"lobby","media":0,"at":0,"until":610000,"cause":"title","actor":1""")
        val lobby = room.lobby
        link.view(1, 3)
        link.receive("ERROR", """"reason":"stale","id":1,"retryMs":0""")
        tick(4000)
        assertSame(lobby, room.lobby)
        assertEquals("", error)
        assertTrue(sent("SNAPSHOT").isEmpty())
        assertEquals(2L, lobby!!.g)
        assertEquals(RoomLobby.Change.MOVIE, lobby.change)
        assertEquals(0L, room.positionMs())
        assertEquals(1000000L, room.expiresAt)
        assertEquals("0042", room.invitation)
        assertEquals(1, discarded)
        assertNull(exit.chooseMovie(previous, "tt1234568", RoomTiming(90000, 23976)))
    }

    @Test fun aReplacementOfTheSameMovieIsLabelledOnce() {
        val exit = finish()
        link.view(2, 4)
        assertEquals(RoomLobby.Change.FILE, room.lobby!!.change)
        assertFalse(exit.state.tooLong)
        link.view(2, 4)
        assertNull(room.lobby!!.change)
    }

    @Test fun arrivalBetweenMoviesChecksOnlyTheNewGenerationAndMustPressReady() {
        join()
        link.grant()
        link.welcome()
        fun snapshot(g: Int, phase: String) {
            link.receive("TITLE", """"movie":"tt123456$g","g":$g,"duration":80000,"fpsMilli":23976""")
            link.receive("HOST", """"member":2,"term":1,"previous":2,"until":0""")
            link.receive("PEOPLE", """"g":$g,"seq":$g,"members":[[1,"Jo","$phase",false,false],[2,"Pat","fileReady",true,false]]""")
            val mode = if (g == 1) "finished" else "lobby"
            val cause = if (g == 1) "finish" else "title"
            link.receive("STATE", """"g":$g,"rev":${g+2},"mode":"$mode","media":0,"at":0,"until":610000,"cause":"$cause","actor":2""")
        }
        snapshot(1, "joined")
        repeat(5) { if (it > 0) tick(150); link.pong(3) }
        val waiting = room.lobby!!
        assertFalse(waiting.needsFileCheck || waiting.canReady)
        snapshot(2, "joined")
        assertTrue(room.lobby!!.needsFileCheck)
        assertNull(room.ready(room.lobby!!, true))
        assertNull(room.command("STATUS", "g" to 1, "rev" to 3, "phase" to "fileReady", "rtt" to 0))
        snapshot(2, "fileReady")
        assertTrue(room.lobby!!.canReady)
        assertNull(room.ready(waiting, true))
        assertTrue(sent("READY").isEmpty())
        assertNotNull(room.ready(room.lobby!!, true))
        assertEquals(2L, sent("READY").single().getLong("g"))
    }

    @Test fun warningAtFiveMinutesAndLastKnownValuesSurviveClockResampling() {
        join()
        link.grant()
        link.receive("WELCOME", """"member":1,"resume":"${value(5)}","until":303100,"nextId":1""")
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        val exit = RoomExit(room, { false }, {}, {})
        link.receive("STATE", """"g":1,"rev":3,"mode":"finished","media":80000,"at":0,"until":600000,"cause":"finish","actor":0""")
        tick(999)
        assertFalse(exit.state.endingSoon)
        tick(1)
        assertTrue(exit.state.endingSoon)
        assertEquals(5, exit.state.finishedMinutes)
        exit.openPicker { _, _ -> FutureTask { Unit } }
        val picker = exit.picker!!
        room.snapshot!!.clock.restart(time)
        picker.find("film")
        assertSame(picker, exit.picker)
        assertEquals(5, exit.state.finishedMinutes)
        assertTrue(exit.state.endingSoon)
        exit.cancelPicker()
        assertTrue(exit.state.canChooseMovie)
    }

    @Test fun startRefusedForRuntimeKeepsTheLobbyAndShowsTheNote() {
        online()
        val exit = RoomExit(room, { false }, {}, {})
        link.receive("PEOPLE", """"g":1,"seq":4,"members":[[1,"Jo","fileReady",true,false],[2,"Pat","fileReady",true,false]]""")
        link.receive("STATE", """"g":1,"rev":1,"mode":"lobby","media":0,"at":0,"until":610000,"cause":"create","actor":1""")
        val lobby = room.lobby!!
        val id = requireNotNull(room.start(lobby))
        link.receive("ERROR", """"reason":"tooLong","id":$id,"retryMs":0""")
        assertTrue(exit.state.tooLong)
        assertSame(lobby, exit.state.lobby)
        assertEquals(RoomExit.Layer.BASE, exit.state.layer)
    }

    @Test fun idleDeadlineStopsDraftAndChecksServerBeforeClosure() {
        val exit = finish(1500)
        val task = FutureTask { Unit }
        exit.openPicker { _, _ -> task }
        exit.picker!!.find("movie")
        tick(1499)
        assertEquals(1, exit.state.finishedMinutes)
        assertFalse(task.isCancelled)
        tick(1)
        assertTrue(task.isCancelled)
        assertFalse(exit.state.canChooseMovie)
        assertEquals(1, sent("SNAPSHOT").size)
        link.receive("CLOSED", """"reason":"idle"""")
        assertEquals("idle", exit.state.reason)
        assertTrue(jobs.isEmpty())
    }

    @Test fun aNewHostTermCancelsASearchAndItsLateAnswer() {
        val exit = finish()
        lateinit var answer: (List<Meta>?) -> Unit
        val task = FutureTask { Unit }
        exit.openPicker { _, done -> answer = done; task }
        exit.picker!!.find("movie")
        link.receive("HOST", """"member":2,"term":2,"previous":1,"until":0""")
        link.receive("PEOPLE", """"g":1,"seq":4,"members":[[1,"Jo","joined",false,false],[2,"Pat","joined",false,false]]""")
        link.receive("STATE", """"g":1,"rev":3,"mode":"finished","media":80000,"at":0,"until":600000,"cause":"finish","actor":0""")
        answer(emptyList())
        assertTrue(task.isCancelled)
        assertNull(exit.state.picker)
        assertFalse(exit.state.canChooseMovie)
        assertTrue(sent("SET_TITLE").isEmpty())
    }
}
