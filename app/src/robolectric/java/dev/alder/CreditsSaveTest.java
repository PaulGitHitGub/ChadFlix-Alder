package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.graphics.Typeface;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import androidx.media3.exoplayer.ExoPlayer;
import java.lang.reflect.Proxy;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class CreditsSaveTest {
    private JSONObject save(String path, String type, String next) throws Exception {
        boolean show = type.equals("series"), unknown = type.equals("anime");
        String video = show || unknown ? "tt1:1:1" : "tt1";
        long duration = (unknown ? 24 : show ? 30 : 100) * 60000L;
        long position = (unknown ? 18 : show ? 26 : 86) * 60000L;
        var screen = Robolectric.buildActivity(PlayerActivity.class, new Intent().putExtra("type", type)
            .putExtra("id", "tt1").putExtra("videoId", video).putExtra("nextVideoId", next)).get();
        Profiles.INSTANCE.add(screen, "Offline", "test", Profiles.INSTANCE.getCOLORS()[0]);
        ProgressSaves.INSTANCE.init(screen);
        var item = Library.INSTANCE.newItem("tt1", type, "Title", null);
        var episodes = new org.json.JSONArray().put(new JSONObject().put("id", video).put("season", 1).put("episode", 1));
        if (next != null) episodes.put(new JSONObject().put("id", next).put("season", 1).put("episode", 2));
        var meta = new Meta(new JSONObject().put("id", "tt1").put("type", type).put("videos", episodes), null);
        if (show) setField(screen, "meta", meta);
        setField(screen, "item", item);
        setField(screen, "started", true);
        setField(screen, "watched", true);
        setField(screen, show ? "creditsAt" : "filmChapter", position);
        var face = Typeface.DEFAULT;
        setField(screen, "loadingType", new LoadingType(screen, face, face, face, () -> 0f));
        setField(screen, "player", Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{ExoPlayer.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getDuration": return duration;
                    case "getCurrentPosition": case "getBufferedPosition": return position;
                    case "getPlaybackState": case "getPlaybackSuppressionReason": return 0;
                    case "isCurrentMediaItemLive": case "isPlaying": case "getPlayWhenReady": return false;
                    default: return null;
                }
            }));
        // Inspect and remove the queued snapshot before synchronized syncProgress can use the network.
        synchronized (Stremio.INSTANCE) {
            try {
                if (path.equals("periodic")) {
                    for (int i = 0; i < 12; i++) callInstanceMethod(screen, "tick");
                } else if (path.equals("external")) {
                    setField(screen, "startAt", position); // external app returned without watching
                    screen.onActivityResult(ExternalPlayer.REQUEST, -1,
                        new Intent().putExtra("duration", duration).putExtra("position", position));
                } else {
                    if (path.equals("back")) {
                        var panel = new FrameLayout(screen);
                        panel.setVisibility(FrameLayout.GONE);
                        setField(screen, "stillPanel", panel);
                        setField(screen, "upNextPanel", panel);
                        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
                        assertTrue(screen.isFinishing());
                    }
                    screen.onPause();
                    if (path.equals("sleep")) screen.onStop();
                }
                assertEquals(position, item.getJSONObject("state").getLong("timeOffset"));
                assertEquals(video, Library.INSTANCE.savedVideoId(item));
                var saved = ProgressSaves.INSTANCE.pending("test");
                assertEquals(1, saved.size());
                var snapshot = new JSONObject(saved.values().iterator().next());
                if (show) assertTrue(Library.INSTANCE.watched(snapshot, meta.getVideos()).contains(video));
                return snapshot;
            } finally {
                ProgressSaves.INSTANCE.forget("test");
            }
        }
    }

    private void seekToCredits(String path) throws Exception {
        var saved = save(path, "movie", null);
        var state = saved.getJSONObject("state");
        assertEquals(0, state.getLong("timeOffset"));
        assertEquals(0, state.getInt("timesWatched"));
        assertEquals(0, state.getInt("flaggedWatched"));
        assertFalse(Library.INSTANCE.finished(saved));
    }
    @Test public void creditsBack() throws Exception { seekToCredits("back"); }
    @Test public void home() throws Exception { seekToCredits("home"); }
    @Test public void sleep() throws Exception { seekToCredits("sleep"); }
    @Test public void periodic() throws Exception { seekToCredits("periodic"); }
    @Test public void external() throws Exception { seekToCredits("external"); }
    @Test public void unknownAddonDoesNotUseFilmChapterBeforeMeta() throws Exception {
        var saved = save("home", "anime", "tt1:1:2");
        assertEquals("tt1:1:1", Library.INSTANCE.savedVideoId(saved));
        assertEquals(18 * 60000L, saved.getJSONObject("state").getLong("timeOffset"));
    }
    @Test public void finale() throws Exception { assertEquals(0, save("sleep", "series", null).getJSONObject("state").getLong("timeOffset")); }
    @Test public void midSeason() throws Exception {
        var saved = save("periodic", "series", "tt1:1:2");
        assertEquals("tt1:1:2", Library.INSTANCE.savedVideoId(saved));
        assertTrue(Library.INSTANCE.nextEpisodePending(saved));
    }
}
