package dev.alder;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Looper;
import android.os.SystemClock;
import android.view.TextureView;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import java.lang.reflect.Proxy;
import java.time.Duration;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlinx.coroutines.*;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.common.TrackSelectionParameters;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/** Count players until release returns. A stopped decoder can still be draining on its playback looper. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
public class PreviewRaceTest {
    MainActivity screen;
    MediaCardView card;
    long deadline;
    boolean hdDark;
    boolean hdReady=true;
    int live, wins, releases, stops, fallback;
    long stoppedAt;
    TextureView view;
    PreviewPlayer p;
    Job watch=JobKt.Job((Job)null);
    void advance(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    @After public void releasePreview() {
        watch.cancel(null);
        p.release();
        advance(1);
        assertEquals(0,live);
    }

    void make(boolean yt) {
        assertEquals("second live player",0,live);
        live++;
        boolean[] playing = {false};
        var player=(ExoPlayer)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{ExoPlayer.class},(proxy,method,args)->{
            switch(method.getName()){
                case "getTrackSelectionParameters": return TrackSelectionParameters.DEFAULT;
                case "getVideoSize": return new VideoSize(yt?2560:1920,yt?1440:1080);
                case "isPlaying": return playing[0] && (!yt || hdReady);
                case "getPlaybackState": return !yt || hdReady ? 3 : 2;
                case "getPlayWhenReady": return playing[0];
                case "getPlaybackLooper": return Looper.getMainLooper();
                case "play": playing[0]=true; if(!yt || hdReady) p.onIsPlayingChanged(true); return null;
                case "stop": playing[0]=false; stops++; stoppedAt=SystemClock.uptimeMillis()-deadline; return null;
                case "release":
                    assertSame(Looper.getMainLooper(),Looper.myLooper());
                    assertEquals(1,live);
                    live--;
                    releases++;
                    return null;
                case "getCurrentTracks": return Tracks.EMPTY;
                case "getDuration": return 125000L;
                default: return null;
            }
        });
        setField(p,"player",player);
        p.playPreview(card,null,yt?null:"https://example.test/trailer.mp4",
            yt?new MergingMediaSource():null,()->true,deadline,yt?"YouTube":"YouTube-then-IMDb",null);
        callInstanceMethod(p,"attachAtStart");
    }
    void setup(){
        screen=Robolectric.buildActivity(MainActivity.class).get();
        card=new MediaCardView(screen,"title",null,null,960,540,true,false,0f,0f,false,0,false,true,false,false,false,true,960,false,null,HomeStyle.CARD_RADIUS);
        deadline=SystemClock.uptimeMillis()+300;
        p=new PreviewPlayer(screen,()->false,()->false,()->{
            wins++;
            watch.cancel(null);
            return Unit.INSTANCE;
        });
        view=new TextureView(screen) {
            @Override public Bitmap getBitmap(Bitmap b) { b.eraseColor(hdDark?Color.BLACK:Color.WHITE); return b; }
        };
        setField(p,"output",view);
        make(true);
    }
    // At dwell, the watch must suspend until the release callback returns on main.
    void awaitFallback() {
        Object result=p.awaitYoutubeRelease(new Continuation<Boolean>() {
            public CoroutineContext getContext() { return Dispatchers.getMain().getImmediate().plus(watch); }
            public void resumeWith(Object outcome) {
                if (!watch.isActive()) return;
                assertEquals(Boolean.TRUE,outcome);
                assertEquals(1,releases);
                assertEquals(0,live);
                ++fallback;
                make(false);
            }
        });
        assertSame(kotlin.coroutines.intrinsics.IntrinsicsKt.getCOROUTINE_SUSPENDED(),result);
    }

    @Test public void readyBeforeDwellNoCompetitor() {
        setup(); p.onRenderedFirstFrame(); advance(299); assertEquals(0,wins);
        awaitFallback(); advance(1); assertEquals(1,wins); assertEquals(0,stops);
        advance(99); assertFalse((boolean)getField(p,"revealed"));
        advance(1); assertTrue((boolean)getField(p,"revealed"));
        p.stop(); advance(10); assertEquals(0,fallback); assertEquals(0,live);
    }
    @Test public void lateHdKeepsOnlyOnePlayer() {
        setup(); advance(300); awaitFallback(); advance(281); p.onRenderedFirstFrame();
        assertEquals(1,wins); advance(1100);
        assertEquals(0,stops); assertEquals(0,fallback); assertEquals(1,live);
        assertTrue((boolean)getField(p,"revealed"));
    }
    @Test public void darkLeadInDoesNotAllowFallback() {
        setup(); hdDark=true; advance(300); awaitFallback();
        advance(50); p.onRenderedFirstFrame(); assertEquals(1,wins); advance(1300);
        assertEquals(0,fallback); assertFalse((boolean)getField(p,"revealed"));
        hdDark=false; advance(300); assertTrue((boolean)getField(p,"revealed"));
    }
    @Test public void frameBeforeReadyWaitsForPlayback() {
        setup(); hdReady=false; p.onRenderedFirstFrame();
        advance(300); awaitFallback(); advance(100); assertEquals(0,wins);
        hdReady=true; p.onIsPlayingChanged(true);
        assertEquals(1,wins); advance(1500); assertEquals(0,fallback); assertEquals(1,live);
    }
    @Test public void failureHandsOffAfterReleaseOnly() {
        setup(); advance(300); awaitFallback(); advance(133); callInstanceMethod(p,"previewFailed");
        assertEquals(133,stoppedAt); assertNull(getField(p,"player")); assertEquals(0,fallback);
        assertEquals(1,live); advance(1); assertEquals(1,fallback);
        p.onRenderedFirstFrame(); advance(420); assertTrue((boolean)getField(p,"revealed"));
        assertNotNull(view.getParent()); assertEquals(1,releases); assertEquals(1,live);
    }
    @Test public void stalledHdTimesOutEvenWithRenderedFrame() {
        setup(); hdReady=false; p.onRenderedFirstFrame(); advance(300); awaitFallback();
        advance(999); assertEquals(0,stops); assertEquals(0,fallback); advance(1); assertEquals(1000,stoppedAt);
        advance(20); assertEquals(1,fallback); p.onRenderedFirstFrame(); advance(410);
        assertEquals(1,releases); assertEquals(1,live); assertTrue((boolean)getField(p,"revealed"));
    }
    @Test public void interruptedPreviewReleasesWithoutLatePlayback() {
        setup(); advance(300); awaitFallback(); advance(80);
        watch.cancel(null); p.stop(); assertEquals(1,stops); advance(1500);
        assertEquals(0,wins); assertEquals(0,live); assertEquals(1,releases); assertEquals(0,fallback);
        assertNull(view.getParent()); assertEquals(1f,card.getPreviewArtAlpha(),0f);
    }
    @Test public void homeToExploreAndBackDuringQueuedRelease() {
        setup();
        p.release(); // Home pauses with the playback looper still busy.
        assertEquals(1,live);
        var explore = new HomeTrailerPreview(screen,()->false,()->false);
        int[] checks = {0};
        explore.watch(card,"test","movie",null,0L,()->true,
            ()->{ checks[0]++; return false; },()->true,()->null);
        assertEquals("Explore must wait for Home",0,checks[0]);
        explore.release(); // Back before the queued release runs.

        var home = new HomeTrailerPreview(screen,()->false,()->false);
        p = getField(home,"preview");
        awaitFallback();
        assertEquals(0,fallback);
        advance(1);
        assertEquals(0,checks[0]);
        assertEquals(1,releases);
        assertEquals(1,fallback);
        assertEquals(1,live);
        home.release();
    }
    @Test public void actualMedia3ReleaseFollowsPlaybackWork() throws Exception {
        setup();
        ((ExoPlayer)getField(p,"player")).release();
        ExoPlayer real=callInstanceMethod(p,"createPlayer");
        setField(p,"player",real);
        var playback=new android.os.Handler(real.getPlaybackLooper());
        assertNotSame(Looper.getMainLooper(),playback.getLooper());
        var stopped=new java.util.concurrent.CountDownLatch(1);
        CompletableDeferred<?> gate=getStaticField(PreviewPlayer.class,"youtubeReleased");
        p.stop();
        assertNull(getField(p,"player"));
        assertFalse(real.isReleased()); assertFalse(gate.isCompleted());
        playback.post(stopped::countDown);
        assertTrue(stopped.await(5,java.util.concurrent.TimeUnit.SECONDS));
        assertFalse(gate.isCompleted()); advance(1);
        assertTrue(real.isReleased()); assertTrue(gate.isCompleted());
        assertNull(getStaticField(PreviewPlayer.class,"youtubeReleased"));
    }
}
