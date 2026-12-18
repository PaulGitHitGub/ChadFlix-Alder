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

/** The lobby demo's countdown ends in the player for the room's movie (as Play on the title page), not in Movie Finished. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class DemoCountdownPlaysTest {
    @After public void off() {
        RoomPlayDemo.INSTANCE.stop(RuntimeEnvironment.getApplication());
        RoomDemo.INSTANCE.leaveRoom();
        RoomUi.INSTANCE.setActions(null); RoomPlayUi.INSTANCE.setActions(null); RoomPlayDemo.INSTANCE.setOnClosed(null);
    }

    /** Owner, 2026-12-17: a demo build's ordinary Play (title page, Continue Watching, Next Episode) is not in the pretend room. */
    @Test public void onlyThePlayerTheDemoRoomOpensIsInTheRoom() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        RoomPlayDemo.INSTANCE.start(app, "tt0816692", null); // Play on the title page, as PlayerActivity.onCreate asks
        assertNull("an ordinary movie: no room", RoomPlayUi.INSTANCE.getState());
        assertNull(RoomPlayUi.INSTANCE.getActions());
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10_100));
        Intent started = shadowOf(app).getNextStartedActivity();
        RoomPlayDemo.INSTANCE.start(app, "tt0111161", null); // some other movie meanwhile
        assertNull(RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.start(app, started.getStringExtra("id"), null); // the player the countdown opened
        assertNotNull("the demo room's own movie is in the room", RoomPlayUi.INSTANCE.getState());
        assertSame(RoomPlayDemo.INSTANCE, RoomPlayUi.INSTANCE.getActions());
        RoomPlayDemo.INSTANCE.stop(app); // it closes
        assertNull(RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.start(app, "tt0816692", null); // the same title from its title page afterwards
        assertNull("used up: an ordinary movie again", RoomPlayUi.INSTANCE.getState());
        callInstanceMethod(RoomDemo.INSTANCE, "countdown"); // a countdown whose player never opened, then the room is left
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10_100));
        RoomDemo.INSTANCE.leaveRoom();
        RoomPlayDemo.INSTANCE.start(app, "tt0816692", null);
        assertNull("leaving the room clears it", RoomPlayUi.INSTANCE.getState());
    }

    @Test public void countdownEndStartsThePlayerForTheRoomsMovie() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(9_900));
        assertEquals("still counting at 1", 1, RoomUi.INSTANCE.getState().getSeconds());
        assertNull("not yet", shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200));
        assertEquals("10 down to 0", 0, RoomUi.INSTANCE.getState().getSeconds());
        Intent started = shadowOf(app).getNextStartedActivity();
        assertNotNull("the countdown ends by opening the movie", started);
        assertEquals(PlayerActivity.class.getName(), started.getComponent().getClassName());
        assertEquals("tt0816692", started.getStringExtra("id"));
        assertEquals("Interstellar", started.getStringExtra("name"));
    }
}
