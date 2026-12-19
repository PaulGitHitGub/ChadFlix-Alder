package dev.alder;

import android.app.Application;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomSocialAndroidTest extends RoomPlaybackFixture {
    @Test public void androidJsonAndClockRespectLiteralLinesCaptionClearanceAndLeave() {
        online();
        timeline(2, "paused", "pause", 0L, 1, 1, 2, now(), "watching", true);
        RoomSocial social = getRoom().getSocial();
        String sender = "\"member\":2,\"name\":\"Pat\",";
        String line = sender + "\"text\":\"שלום \\\"hi\\\" ❤️ 😂\",";
        social.safeAreas(true, true);
        getLink().receive("MESSAGE", line + "\"seq\":1");
        getLink().receive("REACTION", sender + "\"seq\":2,\"emoji\":5");
        assertEquals("שלום \"hi\" ❤️ 😂", social.getLines().get(0).getValue());
        assertEquals(RoomReaction.APPLAUSE, social.getReactions().get(0).getValue());
        social.safeAreas(false, true);
        getLink().receive("MESSAGE", line + "\"seq\":3");
        social.safeAreas(true, true);
        assertTrue(social.getLines().isEmpty());
        tick(1200);
        assertTrue(social.getReactions().isEmpty());
        getLink().receive("MESSAGE", line + "\"seq\":4");
        getLink().receive("REACTION", sender + "\"seq\":5,\"emoji\":0");
        assertEquals(1, social.getLines().size());
        assertEquals(1, social.getReactions().size());
        getRoom().leave();
        assertTrue(getJobs().isEmpty() && social.getLines().isEmpty() && social.getReactions().isEmpty());
    }
}
