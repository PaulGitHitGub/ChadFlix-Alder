package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.os.Looper;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;

/** The demo room plays the file the host picked (the TV played the 4K Best Match while the lobby said 1080p Blu-ray, 2026-12-18). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class DemoPickedFileTest {
    @After public void off() {
        RoomDemo.INSTANCE.leaveRoom();
        org.robolectric.util.ReflectionHelpers.setField(RoomDemo.INSTANCE, "lastStream", null); // the next test's room picks its own
        RoomUi.INSTANCE.setActions(null); RoomPlayDemo.INSTANCE.setOnClosed(null);
    }

    @Test public void theHostsPickedFilePlays() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        Stream picked = new Stream("1080p Blu-ray", "8 GB", "https://example.invalid/film-1080p.mkv", java.util.Map.of(), 8L << 30,
            "Film.1080p.BluRay.mkv", null, null);
        RoomDemo.INSTANCE.useFile(picked);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_100)); // Checking Source…, Creating Room…, the lobby
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10_100));
        Intent started = shadowOf(app).getNextStartedActivity();
        assertNotNull(started);
        assertEquals("straight to the player, as the file list's pick", PlayerActivity.class.getName(), started.getComponent().getClassName());
        org.json.JSONArray sources = new org.json.JSONArray(started.getStringExtra("sources"));
        assertEquals("that file alone", 1, sources.length());
        assertEquals("https://example.invalid/film-1080p.mkv", sources.getJSONObject(0).getString("url"));
        assertTrue("from the beginning", started.getBooleanExtra("startOver", false));
    }

    /** A guest who joins by code picked no file: after a room of their own, their TV finds its own file, not that room's. */
    @Test public void aGuestByCodeFindsTheirOwnFile() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        RoomDemo.INSTANCE.useFile(new Stream("1080p Blu-ray", "8 GB", "https://example.invalid/film-1080p.mkv", java.util.Map.of(), 8L << 30,
            "Film.1080p.BluRay.mkv", null, null));
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_100));
        RoomDemo.INSTANCE.leaveRoom();
        RoomDemo.INSTANCE.join("5163");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_500));
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10_100));
        Intent started = shadowOf(app).getNextStartedActivity();
        assertNotNull(started);
        assertNull("no file of the last room's", started.getStringExtra("sources"));
    }
}
