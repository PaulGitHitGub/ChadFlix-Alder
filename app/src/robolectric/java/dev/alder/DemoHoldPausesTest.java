package dev.alder;

import android.app.Application;
import android.os.Looper;
import androidx.media3.exoplayer.ExoPlayer;
import java.time.Duration;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** The look-only demo's buffering friend really holds the movie: it pauses with the wait and plays on when the wait ends. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class DemoHoldPausesTest {
    private ExoPlayer player;

    @After public void off() {
        RoomPlayDemo.INSTANCE.stop(RuntimeEnvironment.getApplication());
        RoomPlayUi.INSTANCE.setActions(null);
        if (player != null) player.release();
    }

    private void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    private void open() {
        Application app = RuntimeEnvironment.getApplication();
        RoomPlayUi.INSTANCE.setActions(null);
        player = new ExoPlayer.Builder(app).build();
        player.setPlayWhenReady(true);
        RoomPlayDemo.INSTANCE.begin(app, true, player);
    }

    @Test public void theWaitPausesTheMovieAndTheCountdownResumesIt() {
        open();
        idle(19_000);
        assertTrue("playing until a friend buffers", player.getPlayWhenReady());
        idle(2_000);
        assertFalse("the buffering friend pauses the movie", player.getPlayWhenReady());
        idle(5_000);
        assertNotNull("the wait card is up", RoomPlayUi.INSTANCE.getState().getHold());
        assertFalse(player.getPlayWhenReady());
        idle(8_000);
        assertNull(RoomPlayUi.INSTANCE.getState().getHold());
        assertTrue("the wait ran out: the movie plays on", player.getPlayWhenReady());
    }

    @Test public void continueWithoutResumesIt() {
        open();
        idle(27_000);
        assertFalse(player.getPlayWhenReady());
        RoomPlayDemo.INSTANCE.continueWithout();
        assertTrue("Continue Without plays on", player.getPlayWhenReady());
    }

    @Test public void aViewerWhoPausedKeepsItPaused() {
        open();
        idle(21_000);
        player.setPlayWhenReady(true);
        player.setPlayWhenReady(false); // they pressed play, then pause
        idle(14_000);
        assertNull(RoomPlayUi.INSTANCE.getState().getHold());
        assertFalse("their pause stands", player.getPlayWhenReady());
    }

    @Test public void leavingDuringTheWaitLeavesItPaused() {
        open();
        idle(27_000);
        RoomPlayDemo.INSTANCE.leave();
        idle(14_000);
        assertFalse(player.getPlayWhenReady());
    }
}
