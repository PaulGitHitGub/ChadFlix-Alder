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
        RoomPlayDemo.INSTANCE.setLobbyHost(true); RoomPlayDemo.INSTANCE.setOpening("t");
        RoomPlayDemo.INSTANCE.start(app, new android.content.Intent().putExtra("demoRoom", "t"), player); // as the lobby demo's countdown opens it, the host
    }

    @Test public void theWaitPausesTheMovieAndTheCountdownResumesIt() {
        open();
        idle(21_000);
        assertTrue("playing while a friend's buffering is only a notice", player.getPlayWhenReady());
        idle(2_100);
        assertNotNull("the wait is up", RoomPlayUi.INSTANCE.getState().getHold());
        assertFalse("and the movie paused for it", player.getPlayWhenReady());
        idle(2_900);
        assertFalse(player.getPlayWhenReady());
        idle(8_000);
        assertNull(RoomPlayUi.INSTANCE.getState().getHold());
        assertTrue("the wait ran out: the movie plays on", player.getPlayWhenReady());
    }

    /** The wait is published before the pause, so the player can tell the room's pause from a viewer's. */
    @Test public void theWaitIsUpBeforeTheMoviePauses() {
        open();
        Boolean[] holdAtPause = {null};
        player.addListener(new androidx.media3.common.Player.Listener() {
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
                if (!play) holdAtPause[0] = RoomPlayUi.INSTANCE.getState().getHold() != null;
            }
        });
        idle(24_000);
        assertEquals(Boolean.TRUE, holdAtPause[0]);
    }

    /** The friend is gone before the wait begins: no wait, and the movie never pauses. */
    @Test public void aFriendRemovedBeforeTheWaitLeavesItPlaying() {
        open();
        idle(21_000);
        for (Viewer v : RoomPlayUi.INSTANCE.getState().getViewers()) if (!v.getSeat().getYou()) RoomPlayDemo.INSTANCE.remove(v.getSeat());
        idle(14_000);
        assertNull(RoomPlayUi.INSTANCE.getState().getHold());
        assertTrue("still playing", player.getPlayWhenReady());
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
        idle(24_000);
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
