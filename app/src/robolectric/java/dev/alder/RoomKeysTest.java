package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import kotlin.Unit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static android.view.KeyEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;

abstract class RoomActivityFixture extends RoomPlaybackFixture {
    long decoderDuration = 80000L;
    protected PlayerActivity screen;
    protected androidx.media3.common.TrackSelectionParameters trackChoices =
        androidx.media3.common.TrackSelectionParameters.DEFAULT;
    protected boolean playing;
    protected boolean buffering;
    protected androidx.media3.common.Format video;
    protected final List<Long> seeks = new ArrayList<>();
    protected int refused;
    protected long position, runningFrom, bufferedAhead;
    protected int stops;
    protected boolean hears; // the player hears of each play intent, as from Media3's listener

    private void intent(boolean play) {
        boolean was = playing;
        playing = play;
        if (hears && was != play) callInstanceMethod(screen, "playIntent",
            ClassParameter.from(boolean.class, play), ClassParameter.from(int.class, 1));
    }

    @Before public void decoder() {
        screen = Robolectric.buildActivity(PlayerActivity.class, new Intent().putExtra("id", "tt1234567")
            .putExtra("videoId", "tt1234567")).get();
        setField(screen, "player", Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{ExoPlayer.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getCurrentPosition": return runningFrom > 0 ? now() - runningFrom : position;
                    case "getBufferedPosition": return (runningFrom > 0 ? now() - runningFrom : position) + bufferedAhead;
                    case "isCurrentMediaItemLive": return false;
                    case "stop": stops++; playing = false; break;
                    case "getCurrentCues": return androidx.media3.common.text.CueGroup.EMPTY_TIME_ZERO;
                    case "getCurrentTracks": return androidx.media3.common.Tracks.EMPTY;
                    case "getTrackSelectionParameters": return trackChoices;
                    case "setTrackSelectionParameters": trackChoices = (androidx.media3.common.TrackSelectionParameters) args[0]; break;
                    case "getVideoFormat": return video;
                    case "getDuration": return decoderDuration;
                    case "getPlaybackParameters": return androidx.media3.common.PlaybackParameters.DEFAULT;
                    case "getPlaybackState": return buffering ? Player.STATE_BUFFERING : Player.STATE_READY;
                    case "getTotalBufferedDuration": return 0L;
                    case "getPlaybackSuppressionReason": return Player.PLAYBACK_SUPPRESSION_REASON_NONE;
                    case "isCurrentMediaItemSeekable": return true;
                    case "getPlayWhenReady": case "isPlaying": return playing;
                    case "setPlayWhenReady": intent((Boolean) args[0]); break;
                    case "play": intent(true); break;
                    case "pause": intent(false); break;
                    case "seekTo": position = (Long) args[args.length - 1]; seeks.add(position); break;
                }
                return null;
            }));
        setField(screen, "started", true);
        for (String field : List.of("stillPanel", "upNextPanel", "stallPanel", "skip")) {
            FrameLayout panel = new FrameLayout(screen);
            panel.setVisibility(FrameLayout.GONE);
            setField(screen, field, panel);
        }
    }

    protected void state(int rev, String mode, int host, int term) {
        timeline(rev, mode, mode.equals("running") ? "play" : "pause",
            0L, host, term, 2, now() + 1000, "watching", true);
    }

    protected PlaybackSource source(String title) {
        return new PlaybackSource(new Stream(title, "", "", java.util.Map.of(), 0, null, null, null), null);
    }

    protected RoomPlayback bind(int host) {
        online();
        state(2, "running", host, 1);
        return screen.bindRoomPlayback$app(getRoom(), source("First"), c -> {
            if (c != null && c.getHostOnly()) refused++;
            return Unit.INSTANCE;
        });
    }

    protected void press(int code, boolean repeat) {
        assertTrue(screen.dispatchKeyEvent(new KeyEvent(ACTION_DOWN, code)));
        if (repeat) assertTrue(screen.dispatchKeyEvent(new KeyEvent(0, 0, ACTION_DOWN, code, 1)));
        assertTrue(screen.dispatchKeyEvent(new KeyEvent(ACTION_UP, code)));
    }

}

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomKeysTest extends RoomActivityFixture {
    @Test public void onlyTheHostsCurrentPausedDecoderCanSupplyTiming() {
        Stream plain = new Stream("Plain", "", "fixture", java.util.Map.of(), 0, null, null, null);
        PlaybackSource chosen = new PlaybackSource(plain, null);
        Opened source = new Opened("fixture", java.util.Map.of(), null, 8000, () -> Unit.INSTANCE);
        setField(screen, "sources", List.of(chosen));
        setField(screen, "openedFor", chosen);
        setField(screen, "opened", source);
        assertNull(screen.roomHostTiming$app(source, null));
        video = new androidx.media3.common.Format.Builder().setFrameRate(24000f / 1001).build();
        assertEquals(new RoomTiming(80000, 23976), screen.roomHostTiming$app(source, null));
        RoomTiming header = new RoomTiming(80000, 23977);
        assertSame(header, screen.roomHostTiming$app(source, header));
        buffering = true;
        assertNull(screen.roomHostTiming$app(source, header));
        buffering = false;
        playing = true;
        assertNull(screen.roomHostTiming$app(source, null));
        playing = false;
        setField(screen, "opened", null);
        assertNull(screen.roomHostTiming$app(source, null));
        assertEquals(0, stops);
        assertTrue(seeks.isEmpty());
    }

    /** A real room pauses the decoder as a buffer hold arrives, before the wait alert is drawn: the player must already know
     *  that pause is the room's (no shade, no controls), and only a buffer hold's. */
    @Test public void aBufferHoldIsTheRoomsPauseNotTheViewers() {
        bind(1);
        assertFalse(callInstanceMethod(screen, "roomWaits"));
        timeline(3, "hold", "buffer", 0L, 1, 1, 2, now(), "watching", true);
        assertFalse("the room paused it", playing);
        assertNull("before the layer hears of the wait", RoomPlayUi.INSTANCE.getState());
        assertTrue(callInstanceMethod(screen, "roomWaits"));
        timeline(4, "hold", "continue", 0L, 1, 1, 2, now() + 1000, "watching", true);
        assertFalse("a landing hold is not a wait", callInstanceMethod(screen, "roomWaits"));
        state(5, "paused", 1, 1);
        assertFalse("a viewer's pause is a pause", callInstanceMethod(screen, "roomWaits"));
    }

    /** Pass 10: the TV that runs dry pauses as it asks the room to wait, a moment before there is a wait. That pause got
     *  the paused shade and a Play button, which then stood under its own "Buffering" alert. */
    @Test public void theStalledTvsOwnPauseIsTheRoomsFromTheMomentItAsks() {
        View shade = new View(screen);
        shade.setVisibility(View.GONE);
        setField(screen, "pausedShade", shade);
        setField(screen, "view", new androidx.media3.ui.PlayerView(screen));
        setField(screen, "controls", callInstanceMethod(screen, "buildControls"));
        hears = true;
        RoomPlayback playback = bind(1);
        runningFrom = now();
        tick(2500);
        assertTrue(playing);
        position = now() - runningFrom;
        runningFrom = 0;
        buffering = true;
        playback.mediaChanged();
        tick(1499);
        assertTrue(playing);
        assertFalse(callInstanceMethod(screen, "roomWaits"));
        tick(1);
        assertFalse("it stopped on the frame it ran dry on", playing);
        assertEquals(List.of("buffering"), phases());
        assertTrue("before the room has answered", callInstanceMethod(screen, "roomWaits"));
        // What the tester saw: the paused shade and a Play button under the alert.
        assertEquals("no paused shade", View.GONE, shade.getVisibility());
        assertFalse("no controls", (Boolean) getField(screen, "shown"));
        timeline(3, "hold", "buffer", position + 1600, 1, 1, 1, now() + 1000, "watching", true);
        assertTrue(callInstanceMethod(screen, "roomWaits"));
        assertEquals(View.GONE, shade.getVisibility());
        assertFalse((Boolean) getField(screen, "shown"));
        timeline(4, "running", "continue", position + 1600, 1, 1, 0, now() + 1500, "watching", true);
        assertFalse(callInstanceMethod(screen, "roomWaits"));
        // The viewer's own pause still brings both.
        buffering = false;
        playback.mediaChanged();
        tick(1500);
        assertTrue(playing);
        playback.pause();
        assertEquals(View.VISIBLE, shade.getVisibility());
        assertTrue((Boolean) getField(screen, "shown"));
    }

    @Test public void guestCannotSeekAndCanPauseAndResumeOncePerPress() {
        bind(2);
        for (int code : List.of(KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT, KEYCODE_MEDIA_FAST_FORWARD,
                KEYCODE_MEDIA_REWIND, KEYCODE_MEDIA_NEXT, KEYCODE_MEDIA_SKIP_FORWARD)) press(code, true);
        assertEquals(6, refused);
        assertTrue(seeks.isEmpty() && sent("SEEK").isEmpty() && sent("SKIP").isEmpty());
        assertEquals(Long.valueOf(-1), getField(screen, "scrubTo"));
        press(KEYCODE_MEDIA_PLAY_PAUSE, true);
        assertFalse(playing);
        assertEquals(1, sent("PAUSE").size());
        state(3, "paused", 2, 1);
        press(KEYCODE_MEDIA_PLAY, true);
        assertEquals(1, sent("PLAY").size());
        assertFalse(playing);
    }

    @Test public void playBeforeScrubSettleCommitsOneTargetThenStopCancelsRestart() throws Exception {
        bind(1);
        state(3, "paused", 1, 1);
        for (int i = 1; i <= 12; ++i) setField(screen, "scrubTo", 1000L * i);
        press(KEYCODE_MEDIA_PLAY, true);
        assertEquals(1, sent("SEEK").size());
        assertEquals(12000, sent("SEEK").get(0).getInt("media"));
        assertTrue(sent("PLAY").isEmpty());
        timeline(4, "paused", "seek", 12000, 1, 1, 1, now()+1000, "watching", true);
        assertEquals(1, sent("PLAY").size());
        assertEquals(4, sent("PLAY").get(0).getInt("rev"));
        timeline(5, "hold", "play", 12000, 1, 1, 1, now()+1000, "watching", true);
        tick(60);
        assertEquals(List.of(12000L), seeks);
        assertFalse(playing);
        press(KEYCODE_MEDIA_STOP, false);
        assertTrue(getRoom().getClosed());
        tick(5000);
        assertFalse(playing);
    }

    @Test public void playFlushesAPendingReplacementWhileTheRoomIsLanding() throws Exception {
        bind(1);
        timeline(3, "hold", "seek", 23000, 1, 1, 1, now()+1000, "watching", true);
        setField(screen, "scrubTo", 13000L);
        press(KEYCODE_MEDIA_PLAY, false);
        assertEquals(13000L, sent("SEEK").get(0).getLong("media"));
        assertTrue(sent("PLAY").isEmpty());
        timeline(4, "hold", "seek", 13000, 1, 1, 1, now()+1000, "watching", true);
        tick(100);
        assertFalse(playing);
        assertEquals(4, sent("STATUS").get(0).getInt("rev"));
    }

    @Test public void hostCommandsCommitOnceAndTermChangeDiscardsScrub() throws Exception {
        RoomPlayback playback = bind(1);
        press(KEYCODE_MEDIA_PAUSE, false);
        state(3, "paused", 1, 1);
        press(KEYCODE_MEDIA_PLAY_PAUSE, false);
        state(4, "running", 1, 1);
        assertEquals(1, sent("PAUSE").size());
        assertEquals(1, sent("PLAY").size());
        assertTrue(sent("SKIP").isEmpty());
        playback.seek(6500, true);
        assertEquals(6500, sent("SKIP").get(0).getInt("media"));
        state(5, "running", 1, 1);
        Runnable settle = getField(screen, "seekTask");
        setField(screen, "scrubTo", 9000L);
        settle.run();
        settle.run();
        assertEquals(9000, sent("SEEK").get(0).getInt("media"));
        setField(screen, "scrubTo", 20000L);
        state(5, "running", 2, 2);
        settle.run();
        assertEquals(Long.valueOf(-1), getField(screen, "scrubTo"));
        assertEquals(1, sent("SEEK").size());
        assertTrue(seeks.isEmpty());
    }

    @Test public void soloMediaKeysAndSeekStillUseLocalPlayer() {
        press(KEYCODE_MEDIA_PLAY, false);
        assertTrue(playing);
        press(KEYCODE_MEDIA_PAUSE, false);
        assertFalse(playing);
        press(KEYCODE_MEDIA_PLAY_PAUSE, false);
        assertTrue(playing);
        setField(screen, "scrubTo", 5000L);
        Runnable settle = getField(screen, "seekTask");
        settle.run();
        assertEquals(List.of(5000L), seeks);
        assertTrue(getLinks().isEmpty() && getJobs().isEmpty());
    }

    @Test public void stopStaysOutsideRoomTransport() {
        RoomPlayback playback = bind(1);
        int before = getLink().getSent().size();
        assertFalse(callInstanceMethod(screen, "roomKey", ClassParameter.from(RoomPlayback.class, playback),
            ClassParameter.from(KeyEvent.class, new KeyEvent(ACTION_DOWN, KEYCODE_MEDIA_STOP))));
        assertEquals(before, getLink().getSent().size());
    }
}
