package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class RoomSocialTest : RoomPlaybackFixture() {
    private val social get() = room.social
    private fun start() {
        online()
        timeline(2, "running", "play")
        social.safeAreas(true, true)
    }
    private fun chat(seq: Int, text: String = "Hi", member: Int = 2, name: String = "Pat") =
        link.receive("MESSAGE", """"seq":$seq,"member":$member,"name":"$name","text":"$text"""")
    private fun reaction(seq: Int, emoji: Int = 0) =
        link.receive("REACTION", """"seq":$seq,"member":2,"name":"Pat","emoji":$emoji""")

    @Test fun sixIndicesOnlyAndNoFreeTextOrQuickReplyFromTV() {
        assertEquals(listOf("LIKE", "LOVE", "LAUGH", "SURPRISED", "SAD", "APPLAUSE"),
            RoomReaction.entries.map { it.name })
        for (bad in listOf(-1, 6, "1", true, 0.5)) assertThrows(IllegalArgumentException::class.java) {
            RoomWire.encode("REACT", "id" to 1, "emoji" to bad)
        }
        assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("CHAT", "id" to 1, "text" to "Hi") }
        assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("QUICK", "id" to 1, "reply" to 1) }
        val event = """{"v":1,"type":"REACTION","seq":1,"member":2,"name":"Pat","emoji":5}"""
        assertNotNull(RoomWire.decode(event))
        for (bad in listOf("6", "-1", "true", "1.0", "\"1\""))
            assertNull(RoomWire.decode(event.replace(":5}", ":$bad}")))
        assertFalse("free text goes no further", RoomWire.decode(event.replace(":5}", """:5,"text":"Hi"}"""))!!.has("text"))
        assertNull(RoomWire.decode(event.replace("REACTION", "MESSAGE")))
    }

    @Test fun sendOnlyDuringActivePlaybackPacedOnThisTVWithNoLocalEchoOrSnapshotOnMissedAck() {
        online()
        val old = room.lobby!!
        assertNull(social.react(old, RoomReaction.LIKE))
        timeline(2, "running", "start", at = time + 4000)
        assertNull(social.react(room.lobby!!, RoomReaction.LAUGH))
        tick(3000)
        assertNull(social.react(old, RoomReaction.LAUGH))
        val shown = room.lobby!!
        assertEquals(RoomReaction.LIKE, social.lastReaction)
        assertEquals(1L, social.react(shown, RoomReaction.SAD))
        assertEquals(4, sent("REACT").single().getInt("emoji"))
        assertTrue(social.reactions.isEmpty())
        tick(999)
        assertNull(social.react(shown, RoomReaction.LOVE))
        tick(1)
        assertEquals(2L, social.react(shown, RoomReaction.LOVE))
        assertEquals(RoomReaction.LOVE, social.lastReaction)
        tick(3000)
        assertTrue(sent("SNAPSHOT").isEmpty())
        timeline(3, "running", "play", included = false)
        assertNull(social.react(room.lobby!!, RoomReaction.LOVE))
    }

    @Test fun countdownRetainsSafeAreasWithoutShowingOrReplayingEarlyEvents() {
        online()
        timeline(2, "running", "start", at = time + 4000)
        social.safeAreas(true, true)
        tick(2000)
        chat(1)
        reaction(2)
        tick(1000)
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        chat(3)
        reaction(4)
        assertEquals(3L, social.lines.single().seq)
        assertEquals(4L, social.reactions.single().seq)
    }

    @Test fun replaceOldestAndExpireIndividuallyEvenWithoutAnotherFrame() {
        start()
        val initial = time
        for (seq in 1..4) {
            chat(seq, "line $seq")
            tick(100)
        }
        for (seq in 5..8) reaction(seq, seq - 3)
        assertEquals(listOf(2L, 3L, 4L), social.lines.map { it.seq })
        assertEquals(initial + 100, social.lines.first().receivedAt)
        assertEquals("kept 6 s, and 4 s more for a line that waited for a cue", initial + 100 + CHAT_MS + CHAT_WAIT_MS, social.lines.first().expiresAt)
        assertEquals(listOf(RoomReaction.SURPRISED, RoomReaction.SAD, RoomReaction.APPLAUSE),
            social.reactions.map { it.value })
        tick(1199)
        assertEquals(3, social.reactions.size)
        val count = updates
        tick(1)
        assertTrue(social.reactions.isEmpty())
        assertTrue(updates > count)
        tick(4499 + CHAT_WAIT_MS)
        assertEquals(3, social.lines.size)
        tick(1)
        assertEquals(listOf("line 3", "line 4"), social.lines.map { it.value })
        tick(200)
        assertTrue(social.lines.isEmpty())
    }

    @Test fun hiddenUnsafeMutedAndDuplicateEventsAreDiscardedAndNeverReplay() {
        online()
        timeline(2, "paused", "pause")
        chat(1)
        reaction(2)
        social.safeAreas(true, true)
        chat(1)
        reaction(2)
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        chat(3)
        reaction(4)
        social.safeAreas(false, true)
        assertTrue(social.lines.isEmpty())
        assertEquals(1, social.reactions.size)
        social.safeAreas(true, true)
        social.hide(reactions = true)
        reaction(5)
        chat(6)
        assertTrue(social.reactions.isEmpty())
        assertEquals(1, social.lines.size)
        social.hide(chat = true, reactions = false)
        chat(7)
        reaction(8)
        assertTrue(social.lines.isEmpty())
        assertEquals(1, social.reactions.size)
        social.hide(chat = false)
        chat(9)
        social.mute(2, true)
        social.mute(1, true)
        assertTrue(social.isMuted(2))
        assertFalse(social.isMuted(1))
        reaction(10)
        chat(11)
        social.mute(2, false)
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        chat(12, member = 3)
        chat(13, name = "Jo")
        assertTrue(social.lines.isEmpty())
        chat(14, "שלום ❤️")
        assertEquals("שלום ❤️", social.lines.single().value)
    }

    @Test fun localValidationDropsUnsafeTextWithoutLosingTheRoom() {
        start()
        val cases = JSONObject(javaClass.getResourceAsStream("/room-chat.json")!!.bufferedReader().use { it.readText() })
        for (key in listOf("allow", "block")) {
            val samples = cases.getJSONArray(key)
            for (i in 0 until samples.length())
                assertEquals(samples.getString(i), key == "allow", RoomWire.validChat(samples.getString(i)))
        }
        for (text in listOf("a".repeat(RoomWire.CHAT_MAX), "😂".repeat(40), "a: \"b\" & c <3"))
            assertTrue(RoomWire.validChat(text))
        for ((i, text) in listOf("", " ", "a".repeat(RoomWire.CHAT_MAX + 1), "😂".repeat(40) + "a", "\\ud800", "a\\nb",
            "a\\u202eb", "example.org", "ＷＷＷ．example", "http://fixture.invalid", "<b>Hi</b>", "token=fixture",
            "Bearer fixture", "api_key: fixture", "127.0.0.1", "A9".repeat(20)).withIndex()) chat(i + 1, text)
        assertTrue(social.lines.isEmpty())
        assertTrue(closes.isEmpty())
        chat(99)
        assertEquals("Hi", social.lines.single().value)
    }

    private fun reconnect() {
        link.lose()
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        tick(1200)
        link.grant()
        link.welcome(2)
        // The one-person lobby fixture would mean Pat actually left. Resume with both seats.
        link.receive("TITLE", """"movie":"tt1234567","g":1,"duration":80000,"fpsMilli":23976""")
        timeline(2, "running", "play", phase = "joined", included = false)
        repeat(5) { if (it > 0) tick(150); link.pong(2) }
        timeline(3, "running", "play")
        social.safeAreas(true, true)
    }

    @Test fun muteAndHideSurviveReconnection() {
        start()
        social.hide(reactions = true)
        social.mute(2, true)
        reconnect()
        assertTrue(social.reactionsHidden && social.isMuted(2))
        chat(4)
        social.mute(2, false)
        reaction(5)
        social.hide(reactions = false)
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
    }

    @Test fun lossAndExitForgetVisibleContentAndFenceCallbacks() {
        start()
        chat(1)
        reaction(2)
        val previous = link
        reconnect()
        previous.receive("MESSAGE", """"seq":6,"member":2,"name":"Pat","text":"old"""")
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        chat(7)
        reaction(8)
        assertTrue(social.lines.size == 1 && social.reactions.size == 1)
        room.leave()
        assertTrue(jobs.isEmpty() && social.lines.isEmpty() && social.reactions.isEmpty())
        assertEquals(listOf("left"), closes)
    }

    /** The Story So Far holds the chat (design/recap-persist): no line that comes meanwhile is lost or timed out, and every one shows,
     *  oldest first with its own full time, once the hold ends and the chat can show. Reactions meanwhile are not kept. */
    @Test fun aHeldChatKeepsEveryLineAndShowsThemAllWhenTheHoldEnds() {
        start()
        social.safeAreas(false, false, hold = true)
        for (seq in 1..10) { chat(seq, "line $seq"); tick(500) }
        reaction(11)
        tick(CHAT_MS + CHAT_WAIT_MS) // past the time a shown line has: nothing kept runs out
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        // The card goes while a menu covers the picture (the chat cannot show yet): still kept.
        social.safeAreas(false, false, hold = false)
        assertTrue(social.lines.isEmpty())
        val count = updates
        val shown = time
        social.safeAreas(true, true, hold = false)
        assertTrue(updates > count)
        assertEquals((1L..10L).toList(), social.lines.map { it.seq })
        assertEquals((1..10).map { "line $it" }, social.lines.map { it.value })
        assertTrue(social.lines.all { it.receivedAt == shown && it.expiresAt == shown + CHAT_MS + CHAT_WAIT_MS })
        assertTrue("reactions under the card were not kept", social.reactions.isEmpty())
        tick(CHAT_MS + CHAT_WAIT_MS)
        assertTrue(social.lines.isEmpty())
        // Once shown they are gone for good: a new hold and its end bring none of them back.
        social.safeAreas(false, false, hold = true)
        social.safeAreas(true, true, hold = false)
        assertTrue(social.lines.isEmpty())
    }

    /** The hold keeps lines only while the card is up: from its end they have a normal life, shown or not. */
    @Test fun keptLinesAgeFromTheHoldsEndEvenIfTheChatCannotShowYet() {
        start()
        social.safeAreas(false, false, hold = true)
        chat(1, "kept")
        tick(5_000)
        social.safeAreas(false, false, hold = false) // the card went under the controls: the chat cannot show yet
        val ended = time
        tick(CHAT_MS)
        social.safeAreas(true, true, hold = false) // still within a line's life: it shows, timed from the hold's end
        assertEquals(listOf("kept"), social.lines.map { it.value })
        assertEquals(ended + CHAT_MS + CHAT_WAIT_MS, social.lines.single().expiresAt)
        social.safeAreas(false, false, hold = true)
        chat(2, "too old")
        social.safeAreas(false, false, hold = false)
        tick(CHAT_MS + CHAT_WAIT_MS) // minutes later, in a real room
        social.safeAreas(true, true, hold = false)
        assertTrue("a kept line past its life does not pop up late", social.lines.none { it.value == "too old" })
    }

    @Test fun aHeldLineFromSomeoneMutedHiddenOrOnANewFilmIsDropped() {
        start()
        social.safeAreas(false, false, hold = true)
        chat(1, "before the mute")
        chat(2, "before the mute too")
        social.mute(2, true) // Pat's held lines go with the mute
        social.mute(2, false)
        chat(3, "hidden")
        social.hide(chat = true)
        social.hide(chat = false)
        chat(4, "kept too")
        social.safeAreas(true, true, hold = false)
        assertEquals(listOf("kept too"), social.lines.map { it.value })
        social.safeAreas(false, false, hold = true)
        chat(5, "old film")
        link.view(2, 3)
        social.safeAreas(true, true, hold = false)
        assertTrue(social.lines.none { it.value == "old film" })
    }

    @Test fun rosterDepartureMovieChangeAndReentryNeverBringBackAnOverlay() {
        start()
        chat(1)
        reaction(2)
        link.receive("PEOPLE", """"g":1,"seq":3,"members":[[1,"Jo","watching",true,true]]""")
        link.receive("STATE", """"g":1,"rev":2,"mode":"paused","cause":"pause","media":0,"actor":1,"at":0,"until":0""")
        assertTrue(social.lines.isEmpty() && social.reactions.isEmpty())
        chat(3, member = 1, name = "Jo")
        assertEquals("Jo", social.lines.single().name)
        link.view(2, 3)
        assertTrue(social.lines.isEmpty())
        val count = updates
        tick(6000)
        assertEquals(count, updates)
    }
}
