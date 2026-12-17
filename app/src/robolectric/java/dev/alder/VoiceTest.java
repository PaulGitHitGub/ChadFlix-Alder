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
import android.widget.FrameLayout;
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
import org.robolectric.util.ReflectionHelpers.ClassParameter;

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
    private final Map<AiExample, String> stills = new HashMap<>();
    private final Map<AiPoster, String> posters = new HashMap<>();
    private volatile String mode = "results";
    private volatile int movieSkip;
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>()); // AI search paths, in order

    @Before public void fixture() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        Profiles.INSTANCE.update(app, Profiles.INSTANCE.active(app).getId(), "D", null, false, null);
        SearchPillKt.searchTabs(app, MainActivityKt.tabsFor(List.of(),true));
        String profile = Profiles.INSTANCE.active(app).getId();
        app.getSharedPreferences("search", 0).edit().putString("recentAI:" + profile,
            "90s Courtroom Thrillers Under 2 Hours\nMind-Bending Workplace Mysteries\nRainy-Night Detective Noir")
            .putString("recentAI:9", "Another Profile's Prompt").putString("recent:" + profile, "dune").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "answers"));
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        new Thread(this::serve).start();
        // Exercise the normal image loader offline, including its empty state without fixture art.
        var names = List.of("interstellar", "poirot", "inception", "arcane").iterator();
        for (AiExample example : AiViewsKt.getAiExamples()) {
            stills.put(example, example.getArt());
            setField(example, "art", base()+"/"+names.next()+"-b.jpg");
            for (AiPoster poster : example.getPosters()) {
                posters.put(poster, poster.getUrl());
                setField(poster, "url", base()+"/"+poster.getTitle().toLowerCase().replace(" ", "")+".jpg");
            }
        }
        catalogs("movie", "series", "all");
        controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", true).putExtra("friendsBadge",4)).setup();
        activity = controller.get();
        ai = getField(activity, "ai");
        advance(750);
        assertNull(getField(activity, "keyboard"));
    }

    @After public void stop() throws Exception {
        release.countDown();
        if (controller != null) controller.pause().stop().destroy();
        stills.forEach((example, url) -> setField(example, "art", url));
        posters.forEach((poster, url) -> setField(poster, "url", url));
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
                if (path.matches("/[a-z0-9-]+[.]jpg")) {
                    if (art == null) { code = 404; data = new byte[0]; }
                    else {
                        if (path.startsWith("/slow-")) { Thread.sleep(600); path = "/" + path.substring(6); }
                        File file = new File(art, path.substring(1));
                        if (file.isFile()) data = Files.readAllBytes(file.toPath());
                        else { code = 404; data = new byte[0]; }
                    }
                } else {
                    asked.add(path);
                    if (mode.equals("delayed")) { received.countDown(); release.await(4, TimeUnit.SECONDS); }
                    boolean movie = path.contains("/movie/");
                    int skip = path.contains("&skip=") ? Integer.parseInt(path.split("&skip=")[1].split("[.]")[0]) : 0;
                    if (movie) movieSkip = skip;
                    if (mode.equals("failure") || movie && (mode.equals("firstFailure") || mode.equals("pageFailure") && skip > 0)) code = 504;
                    if (mode.equals("keptFailure") && path.contains("/all/")) code = 504;
                    if (mode.equals("slowNext") && skip > 0) Thread.sleep(800);
                    int n = movie ? 9 : path.contains("/series/") ? 12 : 7;
                    if (skip > 0 || mode.equals("empty") || mode.equals("gap") && path.contains("/series/")) n = 0;
                    if (mode.equals("paging") || mode.equals("pageFailure")) n = skip == 0 ? 50 : skip == 50 ? 5 : 0;
                    if (mode.equals("short")) n = skip == 0 ? 20 : skip == 20 ? 3 : 0;
                    if (mode.equals("tiny") || mode.equals("slowNext")) n = skip < 3 ? 1 : 0;
                    if (mode.equals("keptFailure") && path.contains("/series/")) n = skip == 0 ? 5 : 0;
                    String type = path.contains("/all/") ? "channel" : movie ? "movie" : "series";
                    // An "all" row whose first page is all movies and whose second holds one show; no series catalog answers.
                    // "kept": an "all" row of six pages of movies, then one show; no series catalog answers.
                    if (mode.equals("kept")) {
                        n = path.contains("/series/") ? 0 : path.contains("/all/") ? (skip < 120 ? 20 : skip == 120 ? 1 : 0) : n;
                        if (path.contains("/all/")) type = skip < 120 ? "movie" : "series";
                    }
                    if (mode.equals("mixed") && path.contains("/all/")) type = "mixed";
                    JSONArray items = new JSONArray();
                    String[] posters = movie
                        ? new String[]{"arrival-p","interstellar-p","dune2-p","inception-p","matrix-p","oppenheimer-p","parasite-p","shawshank-p"}
                        : new String[]{"dark-p","severance-p","tlou-p","p-chernobyl","p-strangerthings","p-shogun","p-succession","p-breakingbad"};
                    if (mode.equals("shots")) n = skip > 0 || type.equals("channel") ? 0 : movie ? 10 : 8;
                    for (int i = 0; i < n; i++) {
                        var item = new JSONObject().put("id", "local" + (skip+i))
                            .put("type", type.equals("mixed") ? (i % 2 == 0 ? "movie" : "series") : type).put("name", "Arrival")
                            .put("releaseInfo", "2016").put("genres", new JSONArray().put("Science Fiction")).put("runtime", "116 min")
                            .put("certification", "PG-13").put("imdbRating","7.9")
                            .put("description", "Taking place after alien crafts land around the world, an expert linguist is recruited by the military to determine whether they come in peace or are a threat.");
                        if (art != null && mode.equals("shots")) item.put("poster", base()+"/"+posters[i % posters.length]+".jpg")
                            .put("background", type.equals("channel") ? null : base()+"/arrival-b.jpg");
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
        if (!activity.dispatchKeyEvent(new android.view.KeyEvent(ACTION_DOWN, key)) && focus() != null) {
            int direction = key == KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : key == KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT :
                key == KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : key == KEYCODE_DPAD_UP ? View.FOCUS_UP : 0;
            View next = direction == 0 ? null : focus().focusSearch(direction);
            if (next != null) next.requestFocus();
        }
        activity.dispatchKeyEvent(new android.view.KeyEvent(ACTION_UP, key));
        advance(300);
    }

    private void frame(int index) throws Exception {
        advance(120);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        activity.getWindow().getDecorView().draw(new Canvas(b));
        try (var out = new FileOutputStream(new File(dir, index+".png"))) {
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

    private void listen() {
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
        press(KEYCODE_DPAD_UP);
        assertText("Voice");
        focus().performClick();
        advance(100);
        assertText("Stop Listening");
    }

    private void assertText(String words) {
        assertTrue(String.valueOf(focus()), focus() instanceof TextView);
        assertEquals(words, ((TextView)focus()).getText().toString());
    }

    private void submit(String response) throws Exception {
        listen();
        mode = response;
        voice().triggerOnResults(words());
        until(() -> getField(ai,"mode") != AiStage.WAIT);
    }

    /** Review re-check 2: Ask AI's Calendar count follows the store on return, sits above the focused white pill, and TalkBack says it. */
    @Test public void askAiCalendarCountRefreshesAboveFocus() throws Exception {
        long now = System.currentTimeMillis();
        var store = NotifyMe.INSTANCE.store(activity, Settings.INSTANCE.profileKey(activity, NotifyListKt.NOTIFY_KEY));
        var films = new ArrayList<NotifyFilm>();
        for (int i = 1; i <= 3; i++) films.add(new NotifyFilm("tt"+i,"Movie "+i,now,"2026",null,null,null,now,now,now,true,true,"4K","4K"));
        assertTrue(store.write(new NotifyList(films,now,0,0,Map.of())));
        controller.pause().resume(); // back from a title page or Notify Me
        advance(200);
        LinearLayout nav = getField(activity,"nav");
        TextView calendar = nav.findViewWithTag("calendar");
        TextView badge = getField(getField(activity,"barBadges"),"notify");
        assertEquals("3",badge.getText().toString());
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertEquals("Calendar, 3 New",calendar.getContentDescription().toString());
        assertEquals("3",activity.getIntent().getStringExtra("notifyBadge")); // passed on to Calendar or Search
        assertTrue(((LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd() > 0);
        calendar.requestFocus();
        advance(300);
        assertTrue(calendar.isFocused());
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        activity.getWindow().getDecorView().draw(new Canvas(b));
        String dir = System.getProperty("voiceFrames");
        if (dir != null) try (var out = new FileOutputStream(new File(dir, "badge-ask-3.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        int[] at = new int[2];
        badge.getLocationInWindow(at);
        int red = b.getPixel(at[0] + 3, at[1] + badge.getHeight() / 2); // the circle's left edge, inside the white pill's reach
        assertTrue(Integer.toHexString(red), android.graphics.Color.red(red) > 180 && android.graphics.Color.green(red) < 120);
        // The last notice read: no circle, the plain name, no gap, nothing passed on.
        assertTrue(store.write(new NotifyList(List.of(),now,0,0,Map.of())));
        controller.pause().resume();
        advance(200);
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals("Calendar",calendar.getContentDescription().toString());
        assertEquals(0,((LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
        assertNull(activity.getIntent().getStringExtra("notifyBadge"));
    }

    @Test public void lateAnswerAfterBackAndTimeout() throws Exception {
        mode = "delayed";
        focus().performClick();
        until(() -> received.getCount() == 0);
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        focus().performClick();
        until(() -> !sections().isEmpty());
        advance(61000);
        release.countDown();
        Thread.sleep(100);
        advance(200);
        assertNull(getField(ai, "firstPoster"));
        assertEquals(AiStage.ERROR, getField(ai, "mode"));
        assertText("Try Again");
        frame(7);
    }

    @Test public void serviceErrorAndEmptyWordsOfferRetry() throws Exception {
        listen();
        voice().triggerOnError(SpeechRecognizer.ERROR_NETWORK);
        assertText("Type Instead");
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertText("Type Instead");
        press(KEYCODE_DPAD_RIGHT);
        assertText("Try Again");
        focus().performClick();
        advance(150);
        voice().triggerOnResults(new Bundle());
        assertText("Type Instead");
        press(KEYCODE_DPAD_DOWN);
        assertTrue(((View)getField(ai, "suggestions")).hasFocus());
    }

    @Test public void silentServiceAndStopBothTimeOut() {
        listen();
        advance(21000);
        assertText("Type Instead");
        assertEquals(AiStage.MIC, getField(ai,"mode"));
        press(KEYCODE_DPAD_RIGHT);
        focus().performClick();
        advance(100);
        focus().performClick();
        advance(5100);
        assertText("Type Instead");
        assertFalse((boolean)getField(activity, "listening"));
    }

    @Test public void permissionMessageAndCancelledTimer() throws Exception {
        listen();
        activity.onRequestPermissionsResult(102, new String[]{android.Manifest.permission.RECORD_AUDIO},
            new int[]{android.content.pm.PackageManager.PERMISSION_DENIED});
        advance(21000);
        assertText("Type Instead");
        frame(8);
        checkGalleryReturn();
        focus().performClick();
        assertText("a");
    }

    @Test public void typedDownStaysOnSpaceAndDelete() {
        callInstanceMethod(ai, "type", ClassParameter.from(String.class, ""));
        advance(300);
        for (int i = 0; i < 6; i++) press(KEYCODE_DPAD_DOWN);
        assertText(activity.getString(R.string.search_space));
        press(KEYCODE_DPAD_DOWN);
        assertText(activity.getString(R.string.search_space));
        press(KEYCODE_DPAD_RIGHT);
        assertText(activity.getString(R.string.search_delete));
        press(KEYCODE_DPAD_DOWN);
        assertText(activity.getString(R.string.search_delete));
    }

    /** A late poster and a missing one: nothing moves, the remote stays put, and no drawable (so no layout) is installed. */
    @Test public void latePosterAndMissingPosterKeepTheCardsStill() throws Exception {
        org.junit.Assume.assumeNotNull(art);
        AiExample first = AiViewsKt.getAiExamples().get(0);
        AiPoster late = first.getPosters()[0], gone = first.getPosters()[1];
        setField(late, "url", base() + "/slow-her.jpg");
        setField(gone, "url", base() + "/not-there.jpg");
        callInstanceMethod(ai, "idle");
        advance(100);
        LinearLayout gallery = getField(ai, "suggestions");
        View card = ((LinearLayout)gallery.getChildAt(1)).getChildAt(0);
        assertSame(card, focus());
        FrameLayout face = (FrameLayout)((FrameLayout)((LinearLayout)card).getChildAt(0)).getChildAt(0);
        PosterSlice lateSlice = (PosterSlice)face.getChildAt(0), goneSlice = (PosterSlice)face.getChildAt(1);
        Rect before = new Rect(card.getLeft(), card.getTop(), card.getRight(), card.getBottom());
        int posterPx = Math.round(AiViewsKt.AI_POSTER_DP * activity.getResources().getDisplayMetrics().density);
        assertNull(getField(lateSlice, "bitmap"));
        until(() -> Images.INSTANCE.missing(gone.getUrl()) && getField(lateSlice, "bitmap") != null);
        assertNotNull(getField(lateSlice, "shader"));
        assertTrue(Images.INSTANCE.cached(late.getUrl(), posterPx, null, false));
        assertNull(getField(goneSlice, "bitmap"));
        assertNull(lateSlice.getDrawable());
        assertEquals(before, new Rect(card.getLeft(), card.getTop(), card.getRight(), card.getBottom()));
        assertSame(card, focus());
    }

    private void checkGalleryReturn() {
        View action = focus();
        press(KEYCODE_DPAD_DOWN);
        for (int i = 0; i < 3; i++) press(KEYCODE_DPAD_RIGHT);
        LinearLayout gallery = getField(ai, "suggestions");
        assertSame(((LinearLayout)gallery.getFocusedChild()).getChildAt(3), focus());
        View last = focus();
        press(KEYCODE_DPAD_DOWN); // the cards are the page's last row: Down stays
        assertSame(last, focus());
        press(KEYCODE_DPAD_UP);
        assertSame(action, focus());
    }

    @Test public void galleryAndComposer() throws Exception {
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
        assertFalse((boolean)getField(activity,"listening"));
        assertTrue(((View)getField(ai,"suggestions")).hasFocus());
        // Ask AI keeps no recent searches: every profile's saved before is dropped unread; Search keeps its own.
        var search = app.getSharedPreferences("search", 0).getAll();
        assertTrue(search.keySet().stream().noneMatch(k -> k.startsWith("recentAI:")));
        assertEquals("dune", search.get("recent:" + Profiles.INSTANCE.active(app).getId()));
        int posterPx = Math.round(AiViewsKt.AI_POSTER_DP * activity.getResources().getDisplayMetrics().density);
        for (AiExample example : AiViewsKt.getAiExamples()) for (AiPoster poster : example.getPosters()) {
            if (art == null) until(() -> Images.INSTANCE.missing(poster.getUrl()));
            else until(() -> Images.INSTANCE.cached(poster.getUrl(), posterPx, null, false));
        }
        if (art != null) until(() -> ((android.widget.ImageView)getField(ai,"wash")).getDrawable() != null);
        frame(1);
        // ref-2: a card of the lower row, with its own wash. Down on the bottom row stays there.
        press(KEYCODE_DPAD_DOWN);
        LinearLayout grid = getField(ai, "suggestions");
        View heist = ((LinearLayout)grid.getChildAt(2)).getChildAt(0);
        assertSame(heist, focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(heist, focus());
        if (art != null) until(() -> (base()+"/inception-b.jpg").equals(((android.widget.ImageView)getField(ai,"wash")).getTag()));
        frame(12);
        press(KEYCODE_DPAD_UP);
        listen();
        Bundle partial = words();
        partial.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of("Slow-burn sci-fi about grief and time")));
        voice().triggerOnPartialResults(partial);
        frame(2);
        press(KEYCODE_DPAD_RIGHT);
        assertText("Switch to Keyboard");
        focus().performClick();
        advance(100);
        assertText("a");
        EditText input = getField(activity,"input");
        assertEquals("Slow-burn sci-fi about grief and time", input.getText().toString());
        input.setText("Cozy mysteries set in a rainy villag");
        input.setSelection(input.length());
        for (int i=0; i<4; i++) press(KEYCODE_DPAD_RIGHT);
        assertText("e");
        frame(3);
        focus().performClick();
        assertEquals("Cozy mysteries set in a rainy village", input.getText().toString());
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        assertText("Ask AI");
        mode = "empty";
        input.setText("Silent Underwater Musicals from 1952");
        focus().performClick();
        until(() -> getField(ai,"mode") == AiStage.EMPTY);
        assertText("Refine Prompt");
        frame(6);
        checkGalleryReturn();
        focus().performClick();
        assertEquals("Silent Underwater Musicals from 1952", input.getText().toString());
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
    }

    @Test public void voiceListAndRetry() throws Exception {
        catalogs("movie","series");
        mode = "delayed";
        focus().performClick();
        until(() -> received.getCount() == 0);
        assertText("Cancel");
        advance(3500);
        frame(4);
        View header = getField(activity, "headerBar");
        View hero = getField(activity, "hero");
        android.animation.ValueAnimator arrival = getField(activity, "arrivalAnim");
        var noSlide = new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationStart(android.animation.Animator animation) {
                fail("Results must open with the header already collapsed");
            }
        };
        arrival.addListener(noSlide);
        mode = "shots";
        release.countDown();
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        arrival.removeListener(noSlide);
        assertEquals(0f, header.getAlpha(), 0f);
        assertEquals(0f, hero.getTranslationY(), 0f);
        assertEquals(0f, ((View)getField(activity,"resultsScroll")).getTranslationY(), 0f);
        advance(600);
        if (art != null) { Thread.sleep(550); advance(1000); }
        frame(5);
        assertTrue(focus() instanceof MediaCardView);
        assertEquals("Slow-Burn Sci-Fi About Grief", ((TextView)getField(activity, "listName")).getText().toString());
        press(KEYCODE_DPAD_DOWN);
        assertEquals("series", ((Meta)focus().getTag()).getType());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
        // Addendum 1: Ask Again alone, then Movies · Shows · Auto (no Refine Prompt). Left past Movies comes back to Ask
        // Again, and a pick not yet asked for is dropped on the way: nothing is searched, the switch shows Auto again.
        LinearLayout row = getField(ai, "resultActions");
        assertEquals(2, row.getChildCount());
        press(KEYCODE_DPAD_RIGHT);
        assertSame(row.getChildAt(1), focus());
        asked.clear();
        press(KEYCODE_DPAD_LEFT);
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.MOVIES, getField(ai, "kind"));
        press(KEYCODE_DPAD_LEFT);
        assertText("Ask Again");
        assertEquals(AiKind.AUTO, getField(ai, "kind"));
        advance(700);
        assertTrue(asked.isEmpty());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertText("Ask Again");
        focus().performClick();
        advance(200);
        assertTrue((boolean)getField(activity, "listening"));
        press(KEYCODE_BACK);
        assertSame(getField(activity, "heroButton"), focus());
        assertTrue(voice().isDestroyed());
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
        assertNotNull(getField(ai,"firstPoster"));
        submit("failure");
        assertText("Try Again");
        assertEquals("", ((TextView)getField(activity, "band")).getText().toString());
        mode = "empty";
        focus().performClick();
        until(() -> getField(ai,"mode") == AiStage.EMPTY);
        press(KEYCODE_BACK);
        assertFalse(activity.isFinishing());
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    private MainActivity homeBar(boolean counts) throws Exception {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", Profiles.INSTANCE.active(app));
        setField(home, "page", getStaticField(Class.forName("dev.alder.MainActivity$Page"), "MOVIES"));
        setField(home, "lastAddons", List.of(new Addon(new JSONObject().put("transportUrl",base()+"/manifest.json")
            .put("manifest",new JSONObject().put("id","community.stremboxd")))));
        View header = callInstanceMethod(home, "header");
        if (counts) {
            long now = System.currentTimeMillis();
            var ready = new NotifyFilm("tt2","Movie Two",now,"2026",null,null,null,now,now,now,true,true,"4K","4K");
            var store = NotifyMe.INSTANCE.store(home, Settings.INSTANCE.profileKey(home, NotifyListKt.NOTIFY_KEY));
            assertTrue(store.write(new NotifyList(List.of(ready),now,0,0,Map.of())));
            callInstanceMethod(home,"readNotify");
            callInstanceMethod(home,"showFriendCount",ClassParameter.from(int.class,12),
                ClassParameter.from(int.class,(int)getField(home,"badgeRevision")));
        }
        layoutBar(header);
        return home;
    }

    private void layoutBar(View header) {
        header.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(152, View.MeasureSpec.EXACTLY));
        header.layout(0,0,1920,152);
    }

    private void assertHomeTabs(MainActivity home, Screen screen) {
        LinearLayout bar = getField(home,"navBar"), nav = getField(screen,"nav");
        assertEquals(88, nav.getChildAt(0).getWidth());
        int next = 1;
        for (int i = 1; i < bar.getChildCount(); i++) {
            TextView original = (TextView)bar.getChildAt(i);
            if (original.getVisibility() == View.GONE) continue;
            TextView tab = (TextView)nav.getChildAt(next++);
            assertEquals(original.getText(), tab.getText());
            assertEquals(bar.getLeft() + original.getLeft(), nav.getX() + tab.getLeft(), 0f);
            assertEquals(bar.getTop() + original.getTop(), nav.getTop() + tab.getTop());
        }
        assertEquals(nav.getChildCount(), next);
    }

    private void enableSpeech() {
        var service = new android.content.pm.ResolveInfo();
        service.serviceInfo = new android.content.pm.ServiceInfo();
        service.serviceInfo.packageName = "test.recognizer";
        service.serviceInfo.name = "Fixture";
        service.serviceInfo.applicationInfo = app.getApplicationInfo();
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(
            new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), service);
        assertTrue(SpeechRecognizer.isRecognitionAvailable(app));
    }

    @Test public void homeSearchAskAiAndCalendarKeepEveryTabAndBadgeInPlace() throws Exception {
        enableSpeech();
        Settings.INSTANCE.setTabShown(app,"discover",true);
        Settings.INSTANCE.setTabShown(app,"services",false);
        for (int pass = 0; pass < 3; pass++) {
            boolean counts = pass > 0;
            if (pass == 2) Settings.INSTANCE.setTabOrder(app,List.of("movies","shows","calendar","letterboxd","discover","library"));
            var home = homeBar(counts);
            Intent intent = callInstanceMethod(home,"withBarCounts",ClassParameter.from(Intent.class,
                new Intent(app,SearchActivity.class)));
            var regular = Robolectric.buildActivity(SearchActivity.class,intent).create();
            ((View)getField(regular.get(),"aiButton")).performClick();
            var ask = Robolectric.buildActivity(SearchActivity.class,shadowOf(regular.get()).getNextStartedActivity()).create();
            SearchPillKt.openTab(ask.get(),"calendar");
            var calendar = Robolectric.buildActivity(ReleasesActivity.class,shadowOf(ask.get()).getNextStartedActivity()).create();
            for (Screen screen : List.of(regular.get(),ask.get(),calendar.get())) {
                layoutBar(getField(screen, screen instanceof ReleasesActivity ? "bar" : "headerBar"));
                assertHomeTabs(home, screen);
                LinearLayout nav = getField(screen,"nav");
                View library = nav.findViewWithTag("library"), calendarTab = nav.findViewWithTag("calendar");
                assertEquals(0, ((LinearLayout.LayoutParams)library.getLayoutParams()).getMarginEnd()); // no count on My Lists
                assertEquals(counts && nav.indexOfChild(calendarTab) != nav.getChildCount() - 1,
                    ((LinearLayout.LayoutParams)calendarTab.getLayoutParams()).getMarginEnd() > 0);
                Object badges = getField(screen,"barBadges");
                for (String key : List.of("friends","notify")) {
                    TextView badge = getField(badges,key);
                    assertEquals(counts ? View.VISIBLE : View.INVISIBLE, badge.getVisibility());
                    if (counts) {
                        TextView original = getField(home,key.equals("friends") ? "friendBadge" : "notifyBadge");
                        assertEquals(key.equals("friends") ? "9+" : "1",badge.getText().toString());
                        assertEquals(original.getX(),badge.getX(),0f);
                    }
                }
            }
            ((View)getField(calendar.get(),"magnifier")).performClick();
            Intent back = shadowOf(calendar.get()).getNextStartedActivity();
            assertEquals(counts ? 12 : 0, back.getIntExtra("friendsBadge", 0)); // the exact count; the circle says 9+
            assertEquals(counts ? "1" : null, back.getStringExtra("notifyBadge"));
            calendar.destroy();
            ask.destroy();
            regular.destroy();
        }
    }

    @Test public void searchCapsuleWithAndWithoutAddon() throws Exception {
        enableSpeech();
        var credits = new JSONObject().put("crew",new JSONArray().put(new JSONObject().put("job","Director").put("name","Denis Villeneuve")));
        var cast = new JSONArray();
        var actors = List.of("Timothée Chalamet","Zendaya","Rebecca Ferguson","Josh Brolin","Dave Bautista");
        android.util.LruCache<String,Bitmap> cache = getStaticField(Images.class,"cards");
        for (int i=0;i<actors.size();i++) {
            String file = "dune2-c"+i+".jpg";
            var person = new JSONObject().put("name",actors.get(i));
            if (art != null && new File(art,file).isFile()) {
                person.put("profile_path","/"+file);
                cache.put("https://image.tmdb.org/t/p/w185/"+file+"#88",
                    android.graphics.BitmapFactory.decodeFile(new File(art,file).getPath()));
            }
            cast.put(person);
        }
        credits.put("cast",cast);
        String url = getStaticField(Tmdb.class,"BASE")+"/movie/fixture0?language="+Locale.getDefault().toLanguageTag()
            +"&api_key="+getStaticField(Tmdb.class,"KEY")+"&append_to_response=external_ids%2Ccredits%2Crelease_dates";
        Http.INSTANCE.keep(url,null,new JSONObject().put("credits",credits).toString());
        for (boolean installed : new boolean[]{true, false}) {
            if (!installed) catalogs();
            var regular = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class).putExtra("friendsBadge",4)).create();
            activity = regular.get();
            // Substitute the catalogue data before Search schedules its first discover request.
            setField(activity, "searched", "");
            regular.start().resume().visible().windowFocusChanged(true);
            advance(500);
            var grid = activity.new PosterGrid();
            String[] images = {"dune2","interstellar","shawshank","darkknight","inception","parasite","matrix","oppenheimer",
                "pulpfiction","arrival","whiplash","knivesout","yourname","getout","dark","severance","arcane","sherlock"};
            for (int i=0; i<images.length; i++) {
                var item = new JSONObject().put("name","Dune: Part Two").put("type","movie").put("id","fixture"+i)
                    .put("imdbRating","8.4").put("releaseInfo","2024").put("genres",new JSONArray().put("Science Fiction")).put("runtime","167 min")
                    .put("description","Follow the mythic journey of Paul Atreides as he unites with Chani and the Fremen while on a path of revenge against the conspirators who destroyed his family.");
                if (art != null) item.put("poster",base()+"/"+images[i]+"-p.jpg").put("background",base()+"/dune2-b.jpg");
                grid.add(new Meta(item,null), ((LinearLayout)getField(activity,"results")).getChildCount(), 0, null).load(null);
            }
            advance(550);
            if (art != null) Thread.sleep(550);
            advance(500);
            View keyboard = getField(activity,"keyboardButton");
            View aiSegment = getField(activity,"aiButton");
            View voice = getField(activity,"voice");
            View movies = ((LinearLayout)getField(activity,"nav")).getChildAt(1);
            assertSame(keyboard, focus());
            assertEquals(installed ? View.VISIBLE : View.GONE, aiSegment.getVisibility());
            assertHomeTabs(homeBar(false),activity);
            LinearLayout faces = getField(activity,"infoFaces");
            until(() -> faces.getChildAt(0).getVisibility() == View.VISIBLE);
            assertEquals(actors.get(0), ((TextView)((LinearLayout)faces.getChildAt(0)).getChildAt(1)).getText().toString());
            LinearLayout controls = (LinearLayout)((View)getField(activity,"heroButton")).getParent();
            assertEquals(644,controls.getLeft());
            assertEquals(392,controls.getTop());
            assertEquals(280,controls.getWidth());
            assertEquals(24,controls.getChildAt(1).getTop()-controls.getChildAt(0).getBottom());
            int[] xy = new int[2];
            movies.getLocationOnScreen(xy);
            int anchor = xy[0];
            if (installed) {
                press(KEYCODE_DPAD_RIGHT);
                assertSame(aiSegment, focus());
                assertEquals(((View)getField(activity,"heroButton")).getId(), aiSegment.getNextFocusDownId());
                advance(550);
                assertSame(aiSegment, getField(getField(activity,"topPill"),"on"));
                assertEquals(1f, (Float)getField(getField(activity,"topPill"),"blackA"),0.01f);
                frame(9);
                aiSegment.performClick();
                assertTrue(shadowOf(activity).getNextStartedActivity().getBooleanExtra("aiSearch",false));
            } else {
                assertEquals(2, voice.getLeft() - keyboard.getRight());
                frame(10);
            }
            press(KEYCODE_DPAD_RIGHT);
            assertSame(voice, focus());
            assertEquals(movies.getId(), voice.getNextFocusRightId());
            movies.getLocationOnScreen(xy);
            assertEquals(anchor, xy[0]);
            for (int count : new int[]{5,4}) {
                var people = new ArrayList<JSONObject>();
                for (int i=0;i<5;i++) people.add(new JSONObject().put("name",
                    count == 4 && i == 1 ? "Benedict Cumberbatch" : "Tom Hanks"));
                callInstanceMethod(activity,"faceNames",ClassParameter.from(List.class,people));
                for (int i=0;i<5;i++) {
                    LinearLayout slot = (LinearLayout)faces.getChildAt(i);
                    assertEquals(i < count ? View.VISIBLE : View.GONE,slot.getVisibility());
                    assertEquals(22f,((TextView)slot.getChildAt(1)).getTextSize(),0.1f);
                }
            }
            LinearLayout scores = getField(activity, "infoScores");
            View imdb = scores.getChildAt(0);
            activity.showInfo(new Meta(new JSONObject().put("name","Other").put("type","movie")
                .put("id","fixture-other").put("imdbRating","7.1"), null));
            assertSame(imdb, scores.getChildAt(0));
            assertEquals("7.1", ((TextView)((LinearLayout)imdb).getChildAt(1)).getText().toString());
            regular.pause().stop().destroy();
            activity = controller.get();
        }
    }

    @Test public void calendarViaSearchAndAskAiReusesTheOriginalCalendar() {
        var regular = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("calendar", true)).create().get();
        ((View)getField(regular, "aiButton")).performClick();
        Intent next = shadowOf(regular).getNextStartedActivity();
        assertTrue(next.getBooleanExtra("calendar", false));
        assertTrue(next.getBooleanExtra("aiSearch", false));
        activity.setIntent(next);
        SearchPillKt.openTab(activity, "calendar");
        Intent back = shadowOf(activity).getNextStartedActivity();
        assertEquals(ReleasesActivity.class.getName(), back.getComponent().getClassName());
        int reuse = Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP;
        assertEquals(reuse, back.getFlags() & reuse);
    }

    @Test public void askAiMagnifierReturnsToSearchOverCalendar() {
        var regular = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("calendar", true)).create().get();
        View segment = getField(regular,"aiButton");
        assertEquals(View.VISIBLE, segment.getVisibility());
        segment.performClick();
        var ask = Robolectric.buildActivity(SearchActivity.class,shadowOf(regular).getNextStartedActivity()).create().get();
        ((View)getField(ask,"tabSlot")).performClick();
        assertTrue(ask.isFinishing());
        assertNull(shadowOf(ask).getNextStartedActivity());
        SearchPillKt.openTab(regular,"calendar");
        assertTrue(regular.isFinishing());
        assertNull(shadowOf(regular).getNextStartedActivity());
    }

    @Test public void coldSearchFirstFrameIncludesSavedAi() throws Exception {
        Map<String,List<Addon>> cache = getField(Stremio.INSTANCE, "addonsCache");
        try (var warm = Robolectric.buildActivity(SearchActivity.class)) {
            assertEquals(View.VISIBLE, ((View)getField(warm.create().get(), "aiButton")).getVisibility());
        }
        // My Lists or Discover can leave the add-on cache cold. Hold the disk read past first draw.
        ThreadPoolExecutor pool = getStaticField(Screen.class, "pool");
        var read = new CountDownLatch(1);
        try (var regular = Robolectric.buildActivity(SearchActivity.class)) {
            for (int i = 0; i < pool.getCorePoolSize(); i++) pool.execute(() -> {
                try { read.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            cache.remove("fixture");
            Http.INSTANCE.keep("https://api.strem.io/api/addonCollectionGet",
                new JSONObject().put("type", "AddonCollectionGet").put("authKey", "fixture").put("update", true).toString(),
                new JSONObject().put("result", new JSONObject().put("addons", new JSONArray())).toString());
            var page = regular.create().get();
            setField(page, "searched", ""); // skip the catalogue request
            View root = (View)((View)getField(page, "headerBar")).getParent();
            View segment = getField(page, "aiButton");
            assertEquals(View.VISIBLE, segment.getVisibility());
            assertFalse(root.getViewTreeObserver().dispatchOnPreDraw());
            regular.start().resume().visible();
            View keyboard = getField(page, "keyboardButton");
            assertEquals(segment.getId(), keyboard.getNextFocusRightId());
            assertTrue(segment.requestFocus());
            read.countDown(); // Saved add-ons now show the provider was removed.
            until(() -> segment.getVisibility() == View.GONE);
            assertTrue(keyboard.hasFocus());
            assertNotEquals(segment.getId(), keyboard.getNextFocusRightId());
        } finally { read.countDown(); }
    }

    @Test public void ordinarySearchRetainsTyping() {
        var regular = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)).create().get();
        assertNull(getField(regular, "ai"));
        ((View)getField(regular, "keyboardButton")).performClick();
        assertEquals(View.VISIBLE, ((View)getField(regular, "keyboard")).getVisibility());
        EditText query = getField(regular, "input");
        query.setText("fixture");
        assertTrue(query.isFocusable());
    }

    @Test public void backRetiresRecognizer() {
        listen();
        var old = voice();
        press(KEYCODE_BACK);
        assertTrue(old.isDestroyed());
        assertFalse(activity.isFinishing());
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    @Test public void askAgainKeyboardBack() throws Exception {
        submit("results");
        press(KEYCODE_DPAD_RIGHT);
        View poster = focus();
        press(KEYCODE_DPAD_UP);
        View again = focus();
        again.performClick();
        advance(200);
        press(KEYCODE_DPAD_RIGHT);
        assertText("Switch to Keyboard");
        focus().performClick();
        press(KEYCODE_BACK);
        assertSame(again, focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(poster, focus());
        press(KEYCODE_BACK);
        listen();
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
    }

    private void assertHeadingAtTop(int index) {
        LinearLayout rows = getField(activity, "results");
        View viewport = getField(activity, "resultsScroll");
        assertEquals(rows.getChildAt(index).getTop(), viewport.getScrollY());
    }

    @Test public void showsWithEmptyTail() throws Exception {
        submit("shots");
        press(KEYCODE_DPAD_DOWN);
        assertEquals("series", ((Meta)focus().getTag()).getType());
        if (art != null) {
            LinearLayout rows = getField(activity, "results");
            var shows = ((HorizontalCardRail)rows.getFocusedChild().getTag()).getCards();
            until(() -> shows.stream().allMatch(card -> ((android.widget.ImageView)getField(card,"image")).getDrawable() != null));
        }
        frame(11);
        assertHeadingAtTop(3);
    }

    @Test public void skipEmptySiblingAndReturn() throws Exception {
        submit("gap");
        View first = focus();
        assertTrue(first instanceof MediaCardView);
        press(KEYCODE_DPAD_DOWN);
        assertEquals("channel", ((Meta)focus().getTag()).getType());
        assertHeadingAtTop(6);
        press(KEYCODE_DPAD_UP);
        assertSame(first, focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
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
        assertSame(((HorizontalCardRail)rows.getChildAt(1).getTag()).getCards().get(0), focus());
        assertTrue(focus().getTop() >= 3);
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertEquals(1f, ((View)getField(activity, "headerBar")).getAlpha(), 0f);
        press(KEYCODE_DPAD_DOWN);
        assertEquals(0f, ((View)getField(activity, "headerBar")).getAlpha(), 0f);
    }

    @Test public void moviesLinksLeftToSearchWithBingeCat() throws Exception {
        enableSpeech();
        var home = homeBar(false);
        LinearLayout bar = getField(home, "navBar");
        View search = getField(home, "search");
        assertSame(search, bar.getChildAt(0));
        TextView movies = bar.findViewById(search.getNextFocusRightId());
        assertEquals("Movies", movies.getText().toString());
        assertEquals(search.getId(), movies.getNextFocusLeftId());
    }

    @Test public void cancelAndPage() throws Exception {
        listen();
        press(KEYCODE_DPAD_DOWN);
        assertFalse((boolean)getField(activity, "listening"));
        assertTrue(((View)getField(ai, "suggestions")).hasFocus());
        focus().performClick();
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
        submit("paging");
        for (int i = 0; i < 40; i++) press(KEYCODE_DPAD_RIGHT);
        until(() -> sections().get(0).getCount() == 55);
        assertEquals(50, movieSkip);
        assertEquals("55+", sections().get(0).getLabel());
        assertEquals("50+", sections().get(1).getLabel());
        for (int i=0; i<5; i++) press(KEYCODE_DPAD_RIGHT);
        until(() -> !sections().get(0).getMore());
        assertEquals("55", sections().get(0).getLabel());
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    @Test public void shortPageUsesActualSkip() throws Exception {
        submit("short");
        for (int i=0; i<10; i++) press(KEYCODE_DPAD_RIGHT);
        until(() -> sections().get(0).getCount() == 23);
        assertEquals(20, movieSkip);
        for (int i=0; i<3; i++) press(KEYCODE_DPAD_RIGHT);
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
        assertText("Try Again");
    }

    @Test public void firstSectionRetryGoesUpToHero() throws Exception {
        submit("firstFailure");
        View first = focus();
        press(KEYCODE_DPAD_UP);
        assertRetryVisible();
        press(KEYCODE_DPAD_DOWN);
        assertSame(first, focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
    }

    @Test public void pageRetryScrollsIntoViewBetweenPosters() throws Exception {
        submit("pageFailure");
        for (int i = 0; i < 40; i++) press(KEYCODE_DPAD_RIGHT);
        until(() -> sections().get(0).getFailure() != null);
        View last = focus();
        press(KEYCODE_DPAD_DOWN);
        assertRetryVisible();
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
    // Ask AI's Movies · Shows · Auto switch (aifilter-20261216).
    private LinearLayout kinds() { return getField(ai, "idleSwitch"); }
    private AiKind kind() { return getField(ai, "kind"); }
    private AiKind searched() { return getField(ai, "searched"); }

    private void shot(String name, boolean withToast) throws Exception {
        advance(120);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        activity.getWindow().getDecorView().draw(canvas);
        String note = org.robolectric.shadows.ShadowToast.getTextOfLatestToast();
        if (withToast && note != null) {
            // Robolectric makes no toast window: a stand-in in the Shield's own toast look (light pill, bottom centre).
            var words = new TextView(activity);
            words.setText(note);
            words.setTextSize(15);
            words.setTextColor(0xff303030);
            words.setPadding(64, 0, 64, 0);
            words.setGravity(android.view.Gravity.CENTER);
            var pill = new android.graphics.drawable.GradientDrawable();
            pill.setColor(0xffdcdcdc);
            pill.setCornerRadius(999);
            words.setBackground(pill);
            words.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(88, View.MeasureSpec.EXACTLY));
            words.layout(0, 0, words.getMeasuredWidth(), 88);
            canvas.save();
            canvas.translate((1920 - words.getWidth()) / 2f, 1080 - 64 - 88);
            words.draw(canvas);
            canvas.restore();
        }
        try (var out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    /** Typed (Ask AI's own entry point) or said: either way the same rules. */
    private void ask(String words, boolean voice) throws Exception {
        asked.clear();
        if (voice) {
            if (getField(ai, "mode") != AiStage.IDLE) press(KEYCODE_BACK);
            ((View)getField(ai, "suggestions")).requestFocus();
            listen();
            var b = new Bundle();
            b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of(words)));
            voice().triggerOnResults(b);
        } else callInstanceMethod(ai, "ask", ClassParameter.from(String.class, words));
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
    }

    private Set<String> askedTypes() {
        var types = new TreeSet<String>();
        synchronized (asked) { for (String p : asked) types.add(p.split("/")[2]); }
        return types;
    }

    private Set<String> sectionTypes() {
        var types = new TreeSet<String>();
        for (AiSection s : sections()) types.add(s.getCatalog().getType());
        return types;
    }

    private void toSwitch() {
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        press(KEYCODE_DPAD_UP);
        assertText("Voice");
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        assertSame(kinds(), focus());
    }

    @Test public void kindSwitchStartsOnAutoEveryVisit() throws Exception {
        assertEquals(AiKind.AUTO, kind());
        LinearLayout track = kinds();
        assertEquals(View.VISIBLE, track.getVisibility());
        assertEquals(List.of("Movies", "Shows", "Auto"), List.of(((TextView)track.getChildAt(0)).getText().toString(),
            ((TextView)track.getChildAt(1)).getText().toString(), ((TextView)track.getChildAt(2)).getText().toString()));
        assertEquals("Ask AI, Auto", track.getContentDescription().toString());
        assertTrue(((View)getField(ai,"suggestions")).hasFocus());
        shot("idle-switch-unfocused", false);
        toSwitch();
        shot("idle-switch-focused", false);
        // Left picks at once and stays on the switch; Left past Movies goes back to Keyboard; Up and Down as the row's.
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.SHOWS, kind());
        assertSame(track, focus());
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.MOVIES, kind());
        shot("idle-switch-movies", false);
        press(KEYCODE_DPAD_LEFT);
        assertText("Keyboard");
        assertEquals(AiKind.MOVIES, kind());
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertText("Voice");
        press(KEYCODE_DPAD_DOWN);
        assertTrue(((View)getField(ai,"suggestions")).hasFocus());
        // A new visit starts on Auto again.
        controller.pause().stop().destroy();
        controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", true)).setup();
        activity = controller.get();
        ai = getField(activity, "ai");
        advance(750);
        assertEquals(AiKind.AUTO, kind());
        assertEquals("Ask AI, Auto", kinds().getContentDescription().toString());
    }

    private int rows() { return ((LinearLayout)getField(activity, "results")).getChildCount() / 3; } // heading, rail, footer

    @Test public void wordsFlipTheSwitchAndItStays() throws Exception {
        mode = "shots";
        // Auto: the words pick this search's kind, the switch stays on Auto and nothing is said.
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(AiKind.AUTO, kind());
        assertEquals(AiKind.MOVIES, searched());
        assertEquals(Set.of("all", "movie"), askedTypes());
        assertEquals(Set.of("all", "movie"), sectionTypes());
        assertEquals(1, rows()); // the "all" row kept to movies found none and is left out
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        press(KEYCODE_BACK);
        toSwitch();
        press(KEYCODE_DPAD_LEFT);
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.MOVIES, kind());
        // On Movies, a show request flips to Shows and says so.
        ask("a tv show about dragons", true);
        assertEquals(AiKind.SHOWS, kind());
        assertEquals(AiKind.SHOWS, searched());
        assertEquals("Switched to Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(Set.of("all", "series"), askedTypes());
        LinearLayout row = getField(ai, "resultActions");
        assertEquals("Ask AI, Shows", row.getChildAt(1).getContentDescription().toString());
        shot("results-switched-to-shows", true);
        // It stays on Shows while the words name no kind.
        org.robolectric.shadows.ShadowToast.reset();
        ask("something slow and sad", false);
        assertEquals(AiKind.SHOWS, kind());
        assertEquals(AiKind.SHOWS, searched());
        assertEquals(Set.of("all", "series"), askedTypes());
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        // Both kinds named: both this once, said so; the switch stays on Shows for the next words.
        ask("movies and shows about space", false);
        assertEquals(AiKind.SHOWS, kind());
        assertEquals(AiKind.AUTO, searched());
        assertEquals("Searching Movies and Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(Set.of("all", "movie", "series"), askedTypes());
        assertEquals("Ask AI, Shows", row.getChildAt(1).getContentDescription().toString());
        ask("something slow and sad", false);
        assertEquals(AiKind.SHOWS, searched());
        // A hand pick after a both-kinds search asks for that kind.
        ask("films or series about lawyers", false);
        assertEquals(AiKind.AUTO, searched());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.MOVIES, kind());
        advance(700);
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.MOVIES, searched());
        // On Movies, a movie request leaves the switch as it is.
        ask("not a tv show, something short", true);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.MOVIES, searched());
        // From Auto, both kinds named still say so.
        press(KEYCODE_BACK);
        toSwitch();
        press(KEYCODE_DPAD_RIGHT);
        assertEquals(AiKind.SHOWS, kind());
        press(KEYCODE_DPAD_RIGHT);
        assertEquals(AiKind.AUTO, kind());
        org.robolectric.shadows.ShadowToast.reset();
        ask("movies and shows about space", false);
        assertEquals(AiKind.AUTO, kind());
        assertEquals("Searching Movies and Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
    }

    @Test public void handChangeOverResultsAsksAgain() throws Exception {
        mode = "shots";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(AiKind.MOVIES, searched());
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
        press(KEYCODE_DPAD_RIGHT);
        View track = ((LinearLayout)getField(ai, "resultActions")).getChildAt(1);
        assertSame(track, focus());
        shot("results-switch-focused", false);
        asked.clear();
        // OK with no change asks nothing; Left then Right back to Auto asks nothing either.
        track.performClick();
        press(KEYCODE_DPAD_LEFT);
        press(KEYCODE_DPAD_RIGHT);
        assertEquals(AiKind.AUTO, kind());
        advance(700);
        assertTrue(asked.isEmpty());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        // Auto → Shows → Movies in quick presses lands on what's shown (the words found Movies): nothing is asked again.
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.SHOWS, kind());
        press(KEYCODE_DPAD_LEFT);
        assertEquals(AiKind.MOVIES, kind());
        advance(700);
        assertTrue(asked.isEmpty());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        // The hand's kind wins over the words: Shows for these movie words, at once on OK.
        press(KEYCODE_DPAD_RIGHT);
        assertEquals(AiKind.SHOWS, kind());
        focus().performClick();
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.SHOWS, searched());
        assertEquals("Heist Movies Where the Plan Goes Wrong", getField(ai, "prompt"));
        assertEquals(Set.of("all", "series"), askedTypes());
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        // Moving on before it's asked drops the pick; so does leaving the page.
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_RIGHT);
        asked.clear();
        press(KEYCODE_DPAD_RIGHT);
        assertEquals(AiKind.AUTO, kind());
        press(KEYCODE_DPAD_DOWN);
        assertEquals(AiKind.SHOWS, kind());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        controller.pause();
        assertEquals(AiKind.SHOWS, kind());
        advance(700);
        controller.resume();
        advance(100);
        assertTrue(asked.isEmpty());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
    }

    private View inResults(String words) {
        var found = new ArrayList<View>();
        ((View)getField(activity, "results")).findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT);
        return found.isEmpty() ? null : found.get(0);
    }

    /**
     * An "all" row kept to shows reads five pages of movies by itself, then waits: Keep Looking, reached from Ask Again
     * though the row has no card yet, reads on to the show. The total has no "+" while nothing is kept.
     */
    @Test public void keptRowKeepsLookingWhenAsked() throws Exception {
        mode = "kept";
        ask("a tv show about dragons", false);
        assertEquals(AiKind.SHOWS, searched());
        AiSection all = sections().stream().filter(x -> x.getCatalog().getType().equals("all")).findFirst().get();
        assertEquals(0, all.getCount());
        assertTrue(all.getMore());
        synchronized (asked) {
            assertTrue(asked.stream().anyMatch(p -> p.contains("/all/") && p.contains("&skip=80")));
            assertTrue(asked.stream().noneMatch(p -> p.contains("&skip=100")));
        }
        assertEquals(2, rows());
        assertEquals("AI · 0", ((TextView)getField(activity, "count")).getText().toString());
        assertSame(getField(activity, "heroButton"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertText("Keep Looking");
        focus().performClick();
        until(() -> all.getCount() == 1);
        synchronized (asked) { assertTrue(asked.stream().anyMatch(p -> p.contains("/all/") && p.contains("&skip=120"))); }
        assertNull(inResults("Keep Looking"));
    }

    /** A kept row that fails before keeping a title stays, with Try Again, next to a row that answered; no "+" for it. */
    @Test public void keptRowFailureKeepsTryAgain() throws Exception {
        mode = "keptFailure";
        ask("a tv show about dragons", false);
        assertEquals(2, rows());
        assertNotNull(inResults("Try Again"));
        until(() -> "AI · 5".equals(((TextView)getField(activity, "count")).getText().toString()));
    }

    /** Both kinds named search every catalog whatever the switch offers, and "all" rows keep both kinds. */
    @Test public void bothKindsSearchEverythingWhateverTheSwitchOffers() throws Exception {
        for (String[] types : List.of(new String[]{"series", "all"}, new String[]{"movie", "all"})) {
            catalogs(types);
            reopen();
            toSwitch();
            press(KEYCODE_DPAD_LEFT);
            AiKind manual = types[0].equals("series") ? AiKind.SHOWS : AiKind.MOVIES;
            assertEquals(manual, kind());
            mode = "mixed";
            ask("movies and shows about space", false);
            assertEquals(AiKind.AUTO, searched());
            assertEquals(manual, kind());
            assertEquals("Searching Movies and Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
            assertEquals(Set.of(types), askedTypes());
            AiSection all = sections().stream().filter(x -> x.getCatalog().getType().equals("all")).findFirst().get();
            assertNull(all.getOnly());
            assertEquals(7, all.getCount());
            press(KEYCODE_BACK);
        }
    }

    /** Back from the results to the idle page stops their reads; nothing more is asked. */
    @Test public void backToIdleRetiresResultReads() throws Exception {
        mode = "slowNext";
        ask("something slow and sad", false);
        until(() -> sections().stream().anyMatch(AiSection::getLoading));
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        assertTrue(sections().isEmpty());
        int reads = asked.size();
        Thread.sleep(1200);
        advance(1000);
        assertEquals(reads, asked.size());
    }

    private void reopen() {
        controller.pause().stop().destroy();
        controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", true)).setup();
        activity = controller.get();
        ai = getField(activity, "ai");
        advance(750);
    }

    /** The kind is settled against the catalogs read with the search: a kind the add-on has lost is not picked. */
    @Test public void inventoryReadWithTheSearchDecidesTheKind() throws Exception {
        assertEquals(View.VISIBLE, kinds().getChildAt(0).getVisibility());
        catalogs("series", "all");
        mode = "shots";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(AiKind.AUTO, searched());
        assertEquals(Set.of("all", "series"), askedTypes());
        press(KEYCODE_BACK);
        assertEquals(View.GONE, kinds().getChildAt(0).getVisibility());
    }

    @Test public void kindWithoutCatalogIsHidden() throws Exception {
        for (String[] types : List.of(new String[]{"series", "all"}, new String[]{"all"})) {
            catalogs(types);
            controller.pause().stop().destroy();
            controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
                .putExtra("aiSearch", true)).setup();
            activity = controller.get();
            ai = getField(activity, "ai");
            advance(750);
            LinearLayout track = kinds();
            if (types.length == 1) { assertEquals(View.GONE, track.getVisibility()); continue; }
            assertEquals(View.VISIBLE, track.getVisibility());
            assertEquals(View.GONE, track.getChildAt(0).getVisibility());
            assertEquals(View.VISIBLE, track.getChildAt(1).getVisibility());
            shot("idle-switch-no-movies", false);
            // Left from Shows goes back to Keyboard: Movies is skipped. Movie words don't pick a kind that isn't there.
            toSwitch();
            press(KEYCODE_DPAD_LEFT);
            assertEquals(AiKind.SHOWS, kind());
            press(KEYCODE_DPAD_LEFT);
            assertText("Keyboard");
            mode = "shots";
            ask("Heist Movies Where the Plan Goes Wrong", false);
            assertEquals(AiKind.SHOWS, kind());
            assertEquals(AiKind.SHOWS, searched());
            assertEquals(Set.of("all", "series"), askedTypes());
            press(KEYCODE_BACK);
        }
    }
}
