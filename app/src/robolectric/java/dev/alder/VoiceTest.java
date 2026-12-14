package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Looper;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSpeechRecognizer;

import static android.view.KeyEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/** English TV fixture, simulated speech and a loopback add-on. Optional screenshots use only fixture data. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class VoiceTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private final CountDownLatch received = new CountDownLatch(1), release = new CountDownLatch(1);
    private final String art = System.getProperty("voiceArt");
    private ActivityController<SearchActivity> controller;
    private SearchActivity activity;
    private Object ai;
    private ServerSocket server;
    private volatile String mode = "results";
    private volatile int movieSkip;

    @Before public void fixture() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        app.getSharedPreferences("search", 0).edit().putString("recentAI:" + Profiles.INSTANCE.active(app).getId(),
            "90s paranoid thrillers\nmovies like Arrival\ncozy winter mysteries").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "answers"));
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        new Thread(this::serve).start();
        catalogs("movie", "series", "all");
        controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", true)).setup();
        activity = controller.get();
        ai = getField(activity, "ai");
        advance(750);
        assertNull(getField(activity, "keyboard"));
    }

    @After public void stop() throws Exception {
        release.countDown();
        if (controller != null) controller.pause().stop().destroy();
        server.close();
    }

    private String base() { return "http://127.0.0.1:" + server.getLocalPort(); }

    private void catalogs(String... types) throws Exception {
        JSONArray entries = new JSONArray();
        for (String type : types) entries.put(new JSONObject().put("type", type).put("id", "test_" + type)
            .put("name", type.equals("all") ? "Exact Search" : "AI-Assisted Search")
            .put("extraSupported", new JSONArray().put("search").put("skip")));
        var manifest = new JSONObject().put("id", "com.aicat.fixture").put("catalogs", entries);
        Map<String,List<Addon>> cache = getField(Stremio.INSTANCE, "addonsCache");
        cache.put("fixture", List.of(new Addon(new JSONObject().put("transportUrl", base()+"/manifest.json").put("manifest", manifest))));
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket client = server.accept()) {
                client.setSoTimeout(3000);
                var reader = new BufferedReader(new InputStreamReader(client.getInputStream()));
                String path = reader.readLine().split(" ")[1];
                while (!reader.readLine().isEmpty()) {}
                byte[] data;
                int code = 200;
                if (art != null && path.matches("/[a-z0-9-]+[.]webp")) {
                    data = Files.readAllBytes(new File(art, path.substring(1)).toPath());
                } else {
                    if (mode.equals("delayed")) { received.countDown(); release.await(4, TimeUnit.SECONDS); }
                    boolean movie = path.contains("/movie/");
                    int skip = path.contains("&skip=") ? Integer.parseInt(path.split("&skip=")[1].split("[.]")[0]) : 0;
                    if (movie) movieSkip = skip;
                    if (mode.equals("failure") || movie && (mode.equals("firstFailure") || mode.equals("pageFailure") && skip > 0)) code = 504;
                    int n = movie ? 9 : path.contains("/series/") ? 12 : 7;
                    if (skip > 0 || mode.equals("empty") || mode.equals("gap") && path.contains("/series/")) n = 0;
                    if (mode.equals("paging") || mode.equals("pageFailure")) n = skip == 0 ? 50 : skip == 50 ? 5 : 0;
                    if (mode.equals("short")) n = skip == 0 ? 20 : skip == 20 ? 3 : 0;
                    if (mode.equals("tiny")) n = skip < 3 ? 1 : 0;
                    String type = path.contains("/all/") ? "channel" : movie ? "movie" : "series";
                    JSONArray items = new JSONArray();
                    String[] posters = {"alien","dune1984","dune2","romulus","dune2021","ironclaw","florida","flow","kotfm"};
                    for (int i = 0; i < n; i++) {
                        var item = new JSONObject().put("id", "local" + (skip+i)).put("type", type).put("name", "Alien")
                            .put("releaseInfo", "1979").put("genres", new JSONArray().put("Sci-Fi")).put("runtime", "117 min");
                        if (art != null) item.put("poster", base()+"/m-"+posters[i % posters.length]+".webp")
                            .put("background", type.equals("channel") ? null : base()+"/hero-alien.webp");
                        items.put(item);
                    }
                    data = new JSONObject().put("metas", items).toString().getBytes();
                }
                OutputStream output = client.getOutputStream();
                output.write(("HTTP/1.1 "+code+" OK\r\nConnection: close\r\nContent-Length: "+data.length+"\r\n\r\n").getBytes());
                output.write(data);
            } catch (IOException ignored) { /* A cancel can close the socket before the response. */ }
            catch (Exception e) { throw new AssertionError(e); }
        }
    }

    private View focus() { return activity.getWindow().getDecorView().findFocus(); }
    private void advance(int ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }
    private ShadowSpeechRecognizer voice() { return shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()); }
    private List<AiSection> sections() { return getField(ai, "sections"); }
    private void press(int key) {
        activity.dispatchKeyEvent(new android.view.KeyEvent(ACTION_DOWN, key));
        activity.dispatchKeyEvent(new android.view.KeyEvent(ACTION_UP, key));
        advance(300);
    }

    private void frame(int index) throws Exception {
        advance(120);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        activity.getWindow().getDecorView().draw(new Canvas(b));
        try (var out = new FileOutputStream(new File(dir, "app-"+index+".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private Bundle words() {
        var b = new Bundle();
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of("slow-burn sci-fi about grief")));
        return b;
    }

    private void until(BooleanSupplier ready) throws Exception {
        for (int i = 0; i < 150 && !ready.getAsBoolean(); i++) { Thread.sleep(20); advance(40); }
        assertTrue(ready.getAsBoolean());
        advance(100);
    }

    private void submit(String response) throws Exception {
        mode = response;
        voice().triggerOnResults(words());
        until(() -> !(boolean)getField(ai, "waiting"));
    }

    @Test public void lateAnswerAfterBackAndTimeout() throws Exception {
        mode = "delayed";
        voice().triggerOnResults(words());
        until(() -> received.getCount() == 0);
        press(KEYCODE_BACK);
        assertSame(getField(ai, "retry"), focus());
        focus().performClick();
        advance(100);
        voice().triggerOnResults(words());
        until(() -> !sections().isEmpty());
        advance(61000);
        release.countDown();
        Thread.sleep(100);
        advance(200);
        assertFalse((boolean)getField(ai, "hasList"));
        assertFalse((boolean)getField(ai, "waiting"));
    }

    @Test public void serviceErrorAndEmptyWordsOfferRetry() throws Exception {
        voice().triggerOnError(SpeechRecognizer.ERROR_NETWORK);
        assertSame(getField(ai, "retry"), focus());
        ((View)getField(ai, "button")).requestFocus();
        press(KEYCODE_DPAD_DOWN);
        assertSame(getField(ai, "retry"), focus());
        focus().performClick();
        advance(150);
        voice().triggerOnResults(new Bundle());
        assertSame(getField(ai, "retry"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertTrue(((View)getField(ai, "suggestions")).hasFocus());
    }

    @Test public void silentServiceAndStopBothTimeOut() throws Exception {
        advance(21000);
        assertSame(getField(ai, "retry"), focus());
        assertEquals("Didn't Catch That", ((TextView)getField(ai, "title")).getText().toString());
        focus().performClick();
        advance(100);
        focus().performClick();
        advance(5100);
        assertSame(getField(ai, "retry"), focus());
        assertFalse((boolean)getField(activity, "listening"));
        frame(11);
    }

    @Test public void permissionMessageAndCancelledTimer() throws Exception {
        activity.onRequestPermissionsResult(102, new String[]{android.Manifest.permission.RECORD_AUDIO},
            new int[]{android.content.pm.PackageManager.PERMISSION_DENIED});
        advance(21000);
        assertSame(getField(ai, "retry"), focus());
        assertEquals("Microphone Access Required", ((TextView)getField(ai, "title")).getText().toString());
        frame(12);
    }

    @Test public void voiceListAndRetry() throws Exception {
        frame(1);
        voice().triggerOnPartialResults(words());
        frame(2);
        voice().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH);
        frame(3);
        assertSame(getField(ai, "retry"), focus());
        focus().performClick();
        advance(100);
        voice().triggerOnResults(words());
        frame(4);
        until(() -> (boolean)getField(ai, "hasList"));
        advance(600);
        frame(5);
        assertTrue(focus() instanceof MediaCardView);
        assertEquals("slow-burn sci-fi about grief", ((TextView)getField(activity, "listName")).getText().toString());
        press(KEYCODE_DPAD_UP);
        frame(6);
        assertSame(getField(activity, "heroButton"), focus());
        focus().performClick();
        advance(200);
        assertTrue((boolean)getField(activity, "listening"));
        press(KEYCODE_BACK);
        assertTrue(focus() instanceof MediaCardView);
        press(KEYCODE_DPAD_UP);
        focus().performClick();
        advance(100);
        submit("failure");
        frame(7);
        assertEquals("", ((TextView)getField(activity, "band")).getText().toString());
        mode = "empty";
        focus().performClick();
        until(() -> !(boolean)getField(ai, "waiting"));
        frame(8);
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    @Test public void ordinarySearchRetainsTyping() {
        var regular = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", false)).create().get();
        assertNull(getField(regular, "ai"));
        ((View)getField(regular, "keyboardButton")).performClick();
        assertEquals(View.VISIBLE, ((View)getField(regular, "keyboard")).getVisibility());
        EditText query = getField(regular, "input");
        query.setText("fixture");
        assertTrue(query.isFocusable());
    }

    @Test public void backRetiresRecognizer() {
        var old = voice();
        press(KEYCODE_BACK);
        assertTrue(old.isDestroyed());
        assertTrue(activity.isFinishing());
    }

    @Test public void skipEmptySiblingAndReturn() throws Exception {
        submit("gap");
        View first = focus();
        assertTrue(first instanceof MediaCardView);
        press(KEYCODE_DPAD_DOWN);
        assertEquals("channel", ((Meta)focus().getTag()).getType());
        frame(9);
        press(KEYCODE_DPAD_UP);
        assertSame(first, focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(ai, "button"), focus());
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertSame(first, focus());
    }

    @Test public void singleCatalogHasTopRingAndInstantBar() throws Exception {
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 0f));
        catalogs("movie");
        submit("paging");
        assertTrue(((TextView)getField(activity, "count")).getText().toString().endsWith("50+"));
        LinearLayout rows = getField(activity, "results");
        assertSame(((LinearLayout)rows.getChildAt(0)).getChildAt(0), focus());
        assertEquals(8, rows.getChildAt(0).getTop()); // 4 dp at xhdpi
        frame(10);
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertEquals(1f, ((View)getField(activity, "headerBar")).getAlpha(), 0f);
        press(KEYCODE_DPAD_DOWN);
        assertEquals(0f, ((View)getField(activity, "headerBar")).getAlpha(), 0f);
    }

    @Test public void noRecognitionNoButton() {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", Profiles.INSTANCE.active(app));
        View header = callInstanceMethod(home, "header");
        home.setContentView(header, new android.view.ViewGroup.LayoutParams(-1, 152));
        assertFalse(SpeechRecognizer.isRecognitionAvailable(home));
        callInstanceMethod(home, "showAskAi", ClassParameter.from(boolean.class, true));
        assertEquals(View.GONE, ((View)getField(home, "askAi")).getVisibility());
    }

    @Test public void cancelAndPage() throws Exception {
        press(KEYCODE_DPAD_DOWN);
        assertFalse((boolean)getField(activity, "listening"));
        assertTrue(((View)getField(ai, "suggestions")).hasFocus());
        focus().performClick();
        press(KEYCODE_BACK);
        assertSame(getField(ai, "retry"), focus());
        focus().performClick();
        advance(100);
        submit("paging");
        for (int i = 0; i < 4; i++) press(KEYCODE_DPAD_DOWN);
        until(() -> sections().get(0).getCount() == 55);
        assertEquals(50, movieSkip);
        assertEquals("55+", sections().get(0).getLabel());
        assertEquals("50+", sections().get(1).getLabel());
        press(KEYCODE_DPAD_DOWN);
        until(() -> !sections().get(0).getMore());
        assertEquals("55", sections().get(0).getLabel());
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    @Test public void shortPageUsesActualSkip() throws Exception {
        submit("short");
        press(KEYCODE_DPAD_DOWN);
        until(() -> sections().get(0).getCount() == 23);
        assertEquals(20, movieSkip);
        press(KEYCODE_DPAD_DOWN);
        until(() -> !sections().get(0).getMore());
        assertEquals(23, movieSkip);
    }

    @Test public void tinyPagesCanFinishWithoutAnotherFocusEvent() throws Exception {
        catalogs("movie");
        submit("tiny");
        until(() -> !sections().get(0).getMore());
        assertEquals(3, movieSkip);
        assertEquals("3", sections().get(0).getLabel());
        assertSame(getField(ai, "firstPoster"), focus());
    }

    private void assertRetryVisible() {
        assertFalse(focus() instanceof MediaCardView);
        Rect visible = new Rect();
        assertTrue(focus().getGlobalVisibleRect(visible));
        assertEquals(focus().getHeight(), visible.height());
        assertEquals("Try Again", ((TextView)((LinearLayout)focus()).getChildAt(0)).getText().toString());
    }

    @Test public void firstSectionRetryGoesUpToHero() throws Exception {
        submit("firstFailure");
        View first = focus();
        press(KEYCODE_DPAD_UP);
        assertRetryVisible();
        frame(13);
        press(KEYCODE_DPAD_DOWN);
        assertSame(first, focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
    }

    @Test public void pageRetryScrollsIntoViewBetweenPosters() throws Exception {
        submit("pageFailure");
        for (int i = 0; i < 5; i++) press(KEYCODE_DPAD_DOWN);
        until(() -> sections().get(0).getFailure() != null);
        View last = focus();
        press(KEYCODE_DPAD_DOWN);
        assertRetryVisible();
        frame(14);
        press(KEYCODE_DPAD_UP);
        assertSame(last, focus());
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertEquals("series", ((Meta)focus().getTag()).getType());
        press(KEYCODE_DPAD_UP);
        mode = "paging";
        focus().performClick();
        until(() -> sections().get(0).getCount() == 55);
        assertTrue(focus() instanceof MediaCardView);
    }
}
