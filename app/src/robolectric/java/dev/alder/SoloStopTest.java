package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class)
public class SoloStopTest {
    private PlayerActivity screen;
    private ExoPlayer player;

    @Before
    public void setUp() {
        Application app = RuntimeEnvironment.getApplication();
        screen = Robolectric.buildActivity(PlayerActivity.class, new Intent()
            .putExtra("type", "movie")
            .putExtra("id", "tt1234567")
            .putExtra("videoId", "tt1234567")).get();
        screen.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putBoolean("confirmBeforeExit", true).apply();
        player = new ExoPlayer.Builder(app).build();
        player.play();
        setField(screen, "player", player);

        // Model the keys over a started solo movie without starting source resolution or decoding.
        setField(screen, "started", true);
        for (String field : new String[] {"stillPanel", "upNextPanel", "stallPanel", "skip"}) {
            FrameLayout panel = new FrameLayout(screen);
            panel.setVisibility(View.GONE);
            setField(screen, field, panel);
        }
    }

    @After
    public void releasePlayer() {
        if (player != null) player.release();
    }

    @Test
    public void firstStopDownPausesBeforeFinishingDespiteExitConfirmation() {
        assertTrue(Settings.INSTANCE.confirmBeforeExit(screen));
        assertTrue(player.getPlayWhenReady());
        Boolean[] pausedBeforeFinish = {null};
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (!playWhenReady) pausedBeforeFinish[0] = !screen.isFinishing();
            }
        });

        assertTrue(screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP)));

        assertFalse(player.getPlayWhenReady());
        assertEquals("Stop pauses before finishing", Boolean.TRUE, pausedBeforeFinish[0]);
        assertTrue(screen.isFinishing());
        assertNull(getField(screen, "exitPanel"));
        assertTrue(screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP)));
    }

    @Test
    public void canceledRepeatedAndReleasedStopEventsAreConsumedWithoutExiting() {
        assertIgnoredStop("canceled down", new KeyEvent(0, 0, KeyEvent.ACTION_DOWN,
            KeyEvent.KEYCODE_MEDIA_STOP, 0, 0, 0, 0, KeyEvent.FLAG_CANCELED));
        assertIgnoredStop("repeated down", new KeyEvent(0, 0, KeyEvent.ACTION_DOWN,
            KeyEvent.KEYCODE_MEDIA_STOP, 1));
        assertIgnoredStop("up without a valid down", new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP));
    }

    private void assertIgnoredStop(String eventName, KeyEvent event) {
        assertTrue(eventName + " is consumed", screen.dispatchKeyEvent(event));
        assertTrue(eventName + " leaves play intent set", player.getPlayWhenReady());
        assertFalse(eventName + " leaves the activity open", screen.isFinishing());
        assertNull(eventName + " leaves the confirmation closed", getField(screen, "exitPanel"));
    }
}
