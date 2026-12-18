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
        // From the beginning, as the card says, though Interstellar is in Continue Watching at 29% (the A/B, 2026-12-18).
        assertTrue("starts over", started.getBooleanExtra("startOver", false));
        assertEquals("the beginning, not a saved place", Long.valueOf(0L),
            PlayerActivityKt.startPosition(false, true, started.getLongExtra("resumeAt", -1L), -1L));
    }

    /** The demo's player keeps no progress, as a room's does not: backing out and picking another source (Always Show the Stream
     *  List drops startOver after the first launch) still starts at the beginning, not at a place the demo saved. */
    @Test public void theDemoPlayerKeepsNoProgress() throws Exception {
        PlayerActivity player = org.robolectric.Robolectric.buildActivity(PlayerActivity.class, new Intent()
            .putExtra("type", "movie").putExtra("id", "tt0816692").putExtra("videoId", "tt0816692")).get();
        org.robolectric.util.ReflectionHelpers.setField(player, "player", java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class[]{androidx.media3.exoplayer.ExoPlayer.class}, (proxy, m, args) -> {
                switch (m.getName()) {
                    case "getDuration": return 169 * 60_000L;
                    case "getCurrentPosition": return 600_000L;
                    case "hashCode": return 1;
                    case "equals": return proxy == args[0];
                    default:
                        Class<?> r = m.getReturnType();
                        return r == boolean.class ? false : r == int.class ? 0 : r == long.class ? 0L : r == float.class ? 0f : null;
                }
            }));
        org.robolectric.util.ReflectionHelpers.setField(player, "started", true);
        org.robolectric.util.ReflectionHelpers.setField(player, "item", new org.json.JSONObject().put("_id", "tt0816692").put("state", new org.json.JSONObject()));
        assertNotNull("alone, the player keeps its place", callInstanceMethod(player, "record"));
        RoomDemo.INSTANCE.enable(RuntimeEnvironment.getApplication());
        assertNull("the demo's keeps none", callInstanceMethod(player, "record"));
    }

    /** Play on a title page still resumes: the second it asks for, or (none asked) the saved place from the library. */
    @Test public void normalPlaybackStillResumes() {
        assertEquals(Long.valueOf(618_000L), PlayerActivityKt.startPosition(false, false, 618_000L, -1L));
        assertNull("none asked: the library's saved place", PlayerActivityKt.startPosition(false, false, -1L, -1L));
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
