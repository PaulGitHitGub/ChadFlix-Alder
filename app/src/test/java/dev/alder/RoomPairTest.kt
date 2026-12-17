package dev.alder

import dev.alder.RoomPair.Page
import org.junit.Assert.*
import org.junit.Test

internal class RoomPairTest : RoomFixture() {
    private val pair get() = room.pair
    private val page get() = pair.state.page

    @Test fun pairingUsesTheAdmittedDisplayNameWithoutResendingProfileData() {
        val name = "界".repeat(20) + "😃"
        room.join(name, "0042")
        link.online()
        assertEquals(name, link.sent.first().getString("name"))
        val fields = """"g":1,"seq":4,"members":[[1,"$name","fileReady",true,false]]"""
        link.receive("PEOPLE", fields)
        link.receive("STATE", """"g":1,"rev":1,"mode":"lobby","at":0,"media":0,"until":80000,"actor":1,"cause":"create"""")
        assertEquals(name, room.lobby!!.you.name)
        val rows = """{"v":1,"type":"PEOPLE",$fields}"""
        for (invalid in listOf("a".repeat(25), name + "a", "Jo\u202e"))
            assertNull(RoomWire.decode(rows.replace(name, invalid)))
        pair.offer()
        assertEquals(setOf("v", "type", "id", "action"), link.sent.last().keys().asSequence().toSet())
    }

    private fun scan() {
        join()
        link.online()
        pair.offer()
        pair.offer()
        assertEquals(Page.OPENING, page)
        assertEquals("offer", link.sent.last().getString("action"))
        link.receive("PAIR_OFFER", """"id":1,"challenge":"${value(11)}","until":4100""")
        link.receive("ACK", """"id":1""")
        assertEquals("https://fixture.invalid/#1.p.${value(1)}.${value(11)}", pair.state.link)
        assertFalse(pair.state.toString().contains(value(11)))
    }

    private fun check() {
        scan()
        link.receive("PAIR_CHECK", """"request":9,"comparison":"0012","until":4100""")
        assertNull(pair.state.link)
        assertEquals("0012", pair.state.comparison)
        assertEquals(Page.CHECK, page)
    }

    @Test fun approvalBindsDisplayedRequestAndNeedsOtherSideAcrossMovies() {
        check()
        val shown = pair.state
        pair.approve(shown)
        pair.approve(shown)
        assertEquals(9L, link.sent.last().getLong("request"))
        assertEquals(2L, link.sent.last().getLong("id"))
        link.receive("ACK", """"id":2""")
        link.receive("PAIRED", """"member":2,"active":true""")
        assertEquals(Page.WAITING, page)
        link.receive("PAIRED", """"member":1,"active":true""")
        link.view(2, 2)
        tick(2100)
        assertTrue(pair.state.paired)
        assertNull(pair.state.comparison)
        pair.askDisconnect()
        val old = pair.state
        assertTrue(pair.back())
        pair.askDisconnect()
        pair.disconnect(old)
        assertTrue(pair.state.paired)
        pair.disconnect(pair.state)
        assertEquals("revoke", link.sent.last().getString("action"))
        assertEquals(Page.IDLE, page)
    }

    @Test fun localDeadlineDropsNumberAndRejectsOldActions() {
        check()
        val old = pair.state
        tick(2000)
        assertEquals(Page.EXPIRED, page)
        assertNull(pair.state.comparison)
        pair.offer()
        pair.approve(old)
        assertEquals(Page.OPENING, page)
        assertTrue(pair.back())
        link.receive("PAIR_OFFER", """"id":3,"challenge":"${value(12)}","until":60000""")
        assertEquals(Page.IDLE, page)
        assertNull(pair.state.link)
    }

    @Test fun rejectApprovalAndDropOnLossAndLeave() {
        check()
        pair.approve(pair.state)
        link.receive("ERROR", """"id":2,"reason":"pairExpired","retryMs":0""")
        assertEquals(Page.EXPIRED, page)
        link.lose()
        assertEquals(Page.IDLE, page)
        tick(1200)
        link.online(4)
        pair.offer()
        room.leave()
        assertEquals(Page.IDLE, page)
        assertTrue(jobs.isEmpty())
    }

    @Test fun clearLinkOnPhoneCancellationAndValidateWire() {
        scan()
        link.receive("PAIRED", """"member":1,"active":false""")
        assertEquals(Page.EXPIRED, page)
        assertNull(pair.state.link)
        for (s in listOf("12", "12345", "００００"))
            assertNull(RoomWire.decode("""{"v":1,"type":"PAIR_CHECK","request":1,"comparison":"$s","until":5}"""))
        assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("INVITE","id" to 1,"term" to 1,"action" to "offer") }
    }

    @Test fun inviteAndPairUseDifferentFragments() {
        scan()
        link.receive("INVITATION", """"code":"0011","until":120000""")
        assertEquals("https://fixture.invalid/#1.i.0011", pair.inviteLink())
        assertFalse(pair.inviteLink()!!.contains(value(11)))
        assertFalse(pair.state.link!!.contains("0011"))
    }

    @Test fun cancelAndRevokeStillWorkBetweenTitleAndSnapshot() {
        check()
        val shown = pair.state
        link.receive("TITLE", """"movie":"tt1234568","g":2,"duration":80000,"salt":"${value(6)}","check":"${value(7,32)}"""")
        assertNull(room.snapshot)
        pair.approve(shown)
        assertEquals(Page.CHECK, page)
        assertTrue(pair.back())
        assertEquals("cancel", link.sent.last().getString("action"))
        link.receive("PAIRED", """"member":1,"active":true""")
        assertEquals("revoke", link.sent.last().getString("action"))
        assertEquals(Page.IDLE, page)
    }

    @Test fun resumeRestoresDisconnectActionWithoutReplayingApproval() {
        check()
        pair.approve(pair.state)
        link.receive("PAIRED", """"member":1,"active":true""")
        link.lose()
        tick(1200)
        link.grant()
        link.receive("WELCOME", """"member":1,"resume":"${value(8)}","until":1000000,"nextId":3,"paired":true""")
        link.view()
        repeat(5) { if (it > 0) tick(150); link.pong() }
        assertEquals(Page.PAIRED, page)
        pair.askDisconnect()
        pair.disconnect(pair.state)
        assertEquals("revoke", link.sent.last().getString("action"))
    }
}
