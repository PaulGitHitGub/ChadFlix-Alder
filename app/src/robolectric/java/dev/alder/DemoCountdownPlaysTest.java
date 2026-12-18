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

    private RoomPlayScenesTest.Host playing(androidx.media3.exoplayer.ExoPlayer player) {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10_100)); // the lobby demo opens the player
        assertNotNull(RoomUi.INSTANCE.getState());
        RoomPlayScenesTest.Host screen = org.robolectric.Robolectric.buildActivity(RoomPlayScenesTest.Host.class).setup().get();
        player.setPlayWhenReady(true);
        RoomPlayDemo.INSTANCE.start(screen, player);
        assertTrue("you host the room's movie", RoomPlayUi.INSTANCE.getState().getCanSeek());
        return screen;
    }

    /** Fix 18: End for Everyone left the film playing alone. It closes the player, and the room with it: no Movie Finished. */
    @Test public void endForEveryoneClosesThePlayerAndTheRoom() {
        androidx.media3.exoplayer.ExoPlayer player = new androidx.media3.exoplayer.ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build();
        try {
            RoomPlayScenesTest.Host screen = playing(player);
            RoomPlayDemo.INSTANCE.endRoom();
            assertTrue("the player closes", screen.isFinishing());
            assertFalse("silent at once", player.getPlayWhenReady());
            assertNull(RoomPlayUi.INSTANCE.getState());
            assertNull("the room is gone: the lobby closes too", RoomUi.INSTANCE.getState());
            RoomPlayDemo.INSTANCE.stop(screen); // the player's onDestroy
            assertNull("no Movie Finished", RoomUi.INSTANCE.getState());
        } finally { RoomPlayUi.INSTANCE.setActions(null); player.release(); }
    }

    /** Exit closes the player from its own screen and the room goes on to Movie Finished; Continue Alone plays on, out of the room. */
    @Test public void exitGoesToMovieFinishedAndContinueAlonePlaysOn() {
        androidx.media3.exoplayer.ExoPlayer player = new androidx.media3.exoplayer.ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build();
        try {
            RoomPlayScenesTest.Host screen = playing(player);
            RoomPlayDemo.INSTANCE.continueAlone();
            assertTrue(RoomPlayUi.INSTANCE.getState().getAlone());
            assertTrue("still playing", player.getPlayWhenReady());
            assertFalse(screen.isFinishing());
            RoomPlayDemo.INSTANCE.leave(); // Exit: the layer closes the player itself
            assertNull(RoomPlayUi.INSTANCE.getState());
            RoomPlayDemo.INSTANCE.stop(screen);
            assertNotNull("the room's movie is over", RoomUi.INSTANCE.getState().getFinished());
        } finally { RoomPlayUi.INSTANCE.setActions(null); player.release(); }
    }
}
