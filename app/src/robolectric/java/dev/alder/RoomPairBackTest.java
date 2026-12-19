package dev.alder;

import android.app.Application;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomPairBackTest extends RoomFixture {
    @Test public void backWhileAwaitingPhoneRejectsLateSuccessAndLeavesPlaybackAlone() throws Exception {
        join();
        getLink().online(1);
        RoomPair pair = getRoom().getPair();
        pair.offer();
        getLink().receive("PAIR_OFFER", "\"id\":1,\"challenge\":\"" + value(11, 16) + "\",\"until\":61000");
        getLink().receive("PAIR_CHECK", "\"request\":3,\"comparison\":\"0027\",\"until\":61000");
        assertEquals("0027", pair.getState().getComparison());
        pair.approve(pair.getState());
        assertEquals(RoomPair.Page.WAITING, pair.getState().getPage());
        assertTrue(pair.back());
        assertFalse(pair.back());
        assertEquals("cancel", getLink().getSent().get(getLink().getSent().size()-1).getString("action"));
        getLink().receive("PAIRED", "\"active\":true,\"member\":1");
        assertEquals("revoke", getLink().getSent().get(getLink().getSent().size()-1).getString("action"));
        assertEquals(RoomPair.Page.IDLE, pair.getState().getPage());
        assertNull(pair.getState().getComparison());
        assertNotNull(getRoom().getSnapshot());
        assertFalse(getLink().getStopped());
    }
}
