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
    @After public void off() { RoomUi.INSTANCE.setActions(null); RoomPlayDemo.INSTANCE.setOnClosed(null); }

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
