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
import kotlin.jvm.functions.Function1;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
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
    private volatile CountDownLatch gate = new CountDownLatch(1); // "hold" (every read) and "gridMore" (later pages) wait on it
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>()); // AI search paths, in order
    private String question; // [ask]'s latest words
    private final Set<String> earlier = new HashSet<>();
    private static final String[] SCENE_FILMS = {"dune2-p","arrival-p","interstellar-p","inception-p","matrix-p","oppenheimer-p",
        "parasite-p","shawshank-p","darkknight-p","getout-p","knivesout-p","pulpfiction-p","whiplash-p","yourname-p"};
    private static final String[] SCENE_SHOWS = {"dark-p","severance-p","tlou-p","p-chernobyl","p-strangerthings","p-shogun",
        "p-succession","p-breakingbad","sherlock-p","arcane-p","aot-p","omitb-p"};
    private static final Map<String,String> SCENE_NAMES = Map.ofEntries(Map.entry("dune2","Dune: Part Two"),
        Map.entry("arrival","Arrival"), Map.entry("interstellar","Interstellar"), Map.entry("inception","Inception"),
        Map.entry("matrix","The Matrix"), Map.entry("oppenheimer","Oppenheimer"), Map.entry("parasite","Parasite"),
        Map.entry("shawshank","The Shawshank Redemption"), Map.entry("darkknight","The Dark Knight"), Map.entry("getout","Get Out"),
        Map.entry("knivesout","Knives Out"), Map.entry("pulpfiction","Pulp Fiction"), Map.entry("whiplash","Whiplash"),
        Map.entry("yourname","Your Name"), Map.entry("dark","Dark"), Map.entry("severance","Severance"),
        Map.entry("tlou","The Last of Us"), Map.entry("chernobyl","Chernobyl"), Map.entry("strangerthings","Stranger Things"),
        Map.entry("shogun","Shōgun"), Map.entry("succession","Succession"), Map.entry("breakingbad","Breaking Bad"),
        Map.entry("sherlock","Sherlock"), Map.entry("arcane","Arcane"), Map.entry("aot","Attack on Titan"),
        Map.entry("omitb","Only Murders in the Building"));
    private final List<JSONObject> libraryPuts = new CopyOnWriteArrayList<>();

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

    private static final String CUSTOM_POSTER = "https://art.example.org/custom.jpg";

    /** Clicks the row of the newest list that says [words]. */
    private void pickLibraryRow(String words) {
        View root = org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView();
        ArrayList<View> found = new ArrayList<>();
        root.findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT);
        TextView row = (TextView) found.stream().filter(v -> ((TextView) v).getText().toString().equals(words)).findFirst().orElseThrow();
        row.performClick();
        advance(300);
    }

    @Test public void exactAiResultWithoutBackdropUsesPlainHeroArt() throws Exception {
        submit("rated");
        String rated = "https://bingecat.com/poster/tt0000000.jpg";
        Meta channel = new Meta(new JSONObject().put("name", "Fixture").put("type", "tv")
            .put("id", "tt0000000").put("poster", rated), null);
        callInstanceMethod(activity, "listArt", ClassParameter.from(Meta.class, channel),
            ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, false));
        MediaCardView picture = getField(activity, "picture");
        assertEquals("https://images.metahub.space/poster/small/tt0000000/img", picture.getArtUrl());
        assertEquals(rated, channel.getPoster());
    }

    /**
     * cwposter (owner, .25; fix 2): what's saved from Ask AI keeps the poster it came with on every real save path, so a MetaHub
     * poster that turns out missing still has the working one behind it: Like and the title page's list button (each a new library
     * entry, through Stremio's own calls against a loopback fixture), Add to a Watchlist, and the player's checkpoint. Reopened, Home
     * draws such an entry with MetaHub's plain poster, the saved one kept behind; once MetaHub's is known missing, with no poster.
     */
    @Test public void askAiSavesKeepTheirPosterAndHomeDrawsItPlain() throws Exception {
        String rated = "https://api.ratingposterdb.com/k/imdb/poster-default/tt0000000.jpg?fallback=https://image.tmdb.org/t/p/w342/a.jpg";
        String plain = "https://images.metahub.space/poster/small/tt0000000/img";
        String api = getField(Stremio.INSTANCE, "API");
        Stremio.INSTANCE.setAPI$app(base() + "/api/");
        try {
            Watchlists store = Settings.INSTANCE.watchlists$app(activity);
            assertTrue(store.create("Fixture", null));
            submit("rated");
            View first = focus();
            assertEquals("tt0000000", ((Meta) first.getTag()).getId());
            assertEquals(rated, ((Meta) first.getTag()).getPoster());
            assertEquals("7.9", ((Meta) first.getTag()).getRating());
            assertEquals(plain, ((MediaCardView) first).getPosterUrl());
            assertNull(((MediaCardView) first).getPosterFallback());

            // OK to the title page and on to the player, before anything is saved for the title: the player creates its entry
            // from the poster it's given.
            first.performClick();
            Intent details = shadowOf(activity).getNextStartedActivity();
            assertEquals(DetailsActivity.class.getName(), details.getComponent().getClassName());
            assertEquals(rated, details.getStringExtra("poster"));
            DetailsActivity page = Robolectric.buildActivity(DetailsActivity.class, details).get();
            setField(page, "key", "fixture");
            callInstanceMethod(page, "openSources", ClassParameter.from(String.class, "tt0000000"), ClassParameter.from(boolean.class, false),
                ClassParameter.from(String.class, null), ClassParameter.from(String.class, null), ClassParameter.from(boolean.class, false),
                ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, false)); // ordinary solo playback
            Intent play = shadowOf(page).getNextStartedActivity();
            assertEquals(rated, play.getStringExtra("poster"));
            var player = Robolectric.buildActivity(PlayerActivity.class, play).create();
            until(() -> getField(player.get(), "item") != null);
            JSONObject created = getField(player.get(), "item");
            assertTrue(created.optBoolean("temp")); // its own new entry, not one found at Stremio
            assertEquals(rated, created.getString("poster"));
            assertTrue(libraryPuts.isEmpty());
            // Ten minutes in, Home is pressed: the player's checkpoint is kept on the TV and sent to Stremio with that poster.
            ProgressSaves.INSTANCE.init(app);
            long duration = 100 * 60_000L, position = 10 * 60_000L;
            setField(player.get(), "started", true);
            setField(player.get(), "watched", true);
            setField(player.get(), "player", java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{androidx.media3.exoplayer.ExoPlayer.class}, (proxy, method, args) -> {
                    Class<?> type = method.getReturnType();
                    if (method.getName().equals("getDuration")) return duration;
                    if (method.getName().equals("getCurrentPosition") || method.getName().equals("getBufferedPosition")) return position;
                    if (type == boolean.class) return false;
                    if (type == int.class) return 0;
                    if (type == long.class) return 0L;
                    if (type == float.class) return 0f;
                    return null;
                }));
            player.pause();
            until(() -> libraryPuts.size() == 1 && ProgressSaves.INSTANCE.pending("fixture").isEmpty());
            JSONObject checkpoint = libraryPuts.get(0);
            assertEquals(rated, checkpoint.getString("poster"));
            assertEquals(position, checkpoint.getJSONObject("state").getLong("timeOffset"));
            player.stop().destroy();

            // Like, from the hold menu: Stremio receives a new entry with the poster as listed.
            Stremio.INSTANCE.clearSavingForTest$app(); // each save path starts with nothing saved for the title
            assertTrue(first.performLongClick());
            advance(300);
            pickLibraryRow(app.getString(R.string.add_liked_movies));
            until(() -> libraryPuts.size() == 2);
            assertEquals(rated, libraryPuts.get(1).getString("poster"));
            assertFalse(libraryPuts.get(1).optBoolean("removed", true)); // liked: in the list

            // Add to a Watchlist, from the hold menu.
            assertTrue(first.performLongClick());
            advance(300);
            pickLibraryRow(app.getString(R.string.add_to_a_watchlist));
            pickLibraryRow("Fixture");
            org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss(); // the picker stays open for more ticks
            advance(300);
            assertEquals(rated, store.all().get(0).getItems().get(0).getPoster());

            // The title page's list button before its details arrive: another new entry, same poster.
            Stremio.INSTANCE.clearSavingForTest$app();
            Function1<JSONObject, kotlin.Unit> add = entry -> { Library.INSTANCE.setInList(entry, true); return kotlin.Unit.INSTANCE; };
            callInstanceMethod(page, "editLibrary", ClassParameter.from(Function1.class, add), ClassParameter.from(int.class, R.string.library_edit_failed),
                ClassParameter.from(Failure.class, null), ClassParameter.from(android.content.SharedPreferences.class, null),
                ClassParameter.from(kotlin.jvm.functions.Function0.class, (kotlin.jvm.functions.Function0<kotlin.Unit>) () -> kotlin.Unit.INSTANCE));
            until(() -> libraryPuts.size() == 3);
            assertEquals(rated, libraryPuts.get(2).getString("poster"));

            // The player's checkpoint, reopened on Home: drawn with MetaHub's plain poster, the saved one behind it; after MetaHub's is
            // found missing (a 404 marks it), no poster at all (never the rated one), and no card or prefetch asks for MetaHub's again.
            MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
            Object item = callInstanceMethod(home, "libraryItem", ClassParameter.from(JSONObject.class, checkpoint));
            assertEquals(plain, getField(item, "poster"));
            assertEquals(rated, getField(item, "posterFallback"));
            assertEquals(rated, callInstanceMethod(item, "getSavedPoster"));
            java.util.Set<String> gone = getField(Images.INSTANCE, "gone");
            gone.add(plain);
            Object again = callInstanceMethod(home, "libraryItem", ClassParameter.from(JSONObject.class, checkpoint));
            assertNull(getField(again, "poster"));
            assertEquals(rated, getField(again, "posterFallback"));
            assertEquals(rated, callInstanceMethod(again, "getSavedPoster"));
        } finally {
            Stremio.INSTANCE.setAPI$app(api);
            ProgressSaves.INSTANCE.forget("fixture");
            ((java.util.Set<String>) getField(Images.INSTANCE, "gone")).remove(plain);
        }
    }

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
                String request = reader.readLine();
                if (request == null) continue; // canceled before the request arrived
                String path = request.split(" ")[1];
                int length = 0;
                for (String line; ; ) {
                    line = reader.readLine();
                    if (line == null) throw new java.io.EOFException("Canceled during headers");
                    if (line.isEmpty()) break;
                    if (line.regionMatches(true, 0, "content-length:", 0, 15)) length = Integer.parseInt(line.substring(15).trim());
                }
                byte[] data;
                int code = 200;
                if (path.startsWith("/api/")) { // cwposter: Stremio's library, offline; what's saved is recorded
                    char[] body = new char[length];
                    for (int read = 0, r; read < length && (r = reader.read(body, read, length - read)) > 0; ) read += r;
                    if (path.endsWith("/datastorePut")) {
                        JSONArray changes = new JSONObject(new String(body)).getJSONArray("changes");
                        for (int i = 0; i < changes.length(); i++) libraryPuts.add(changes.getJSONObject(i));
                    }
                    data = "{\"result\":[]}".getBytes();
                } else if (path.matches("/[a-z0-9-]+[.]jpg")) {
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
                    if (mode.equals("hold") || mode.equals("gridMore") && path.contains("&skip=")) gate.await(6, TimeUnit.SECONDS);
                    boolean movie = path.contains("/movie/");
                    int skip = path.contains("&skip=") ? Integer.parseInt(path.split("&skip=")[1].split("[.]")[0]) : 0;
                    if (movie) movieSkip = skip;
                    if (mode.equals("failure") || movie && (mode.equals("firstFailure") || mode.equals("pageFailure") && skip > 0)) code = 504;
                    if (mode.equals("keptFailure") && path.contains("/all/")) code = 504;
                    if (mode.equals("keptBroken") && path.contains("/series/")) code = 504;
                    // "siblingRetry": films' second page fails once; the "all" row (films too) has three pages.
                    if (mode.equals("siblingRetry") && movie && skip == 4 && askedFor("movie", 4) == 1) code = 504;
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
                    // "keptBroken": the same, with the series catalog failing; "keptEmpty": the "all" row ends after five pages.
                    if (mode.equals("kept") || mode.equals("keptBroken") || mode.equals("keptEmpty")) {
                        n = path.contains("/series/") ? 0 : path.contains("/all/") ? (skip < 120 ? 20 : skip == 120 ? 1 : 0) : n;
                        if (mode.equals("keptEmpty") && skip >= 100) { gate.await(6, TimeUnit.SECONDS); n = 0; }
                        if (path.contains("/all/")) type = skip < 120 ? "movie" : "series";
                    }
                    // "dupes": one film a page from each row; the "all" row's (films) are the films row's next and first.
                    if (mode.equals("dupes")) {
                        n = path.contains("/all/") ? (skip < 2 ? 1 : 0) : skip < 3 ? 1 : 0;
                        if (path.contains("/all/")) type = "movie";
                    }
                    if (mode.equals("siblingRetry")) {
                        n = path.contains("/all/") ? (skip < 3 ? 1 : 0) : skip < 8 ? 4 : 0;
                        if (path.contains("/all/")) type = "movie";
                    }
                    if (mode.equals("mixed") && path.contains("/all/")) type = "mixed";
                    JSONArray items = new JSONArray();
                    String[] posters = movie
                        ? new String[]{"arrival-p","interstellar-p","dune2-p","inception-p","matrix-p","oppenheimer-p","parasite-p","shawshank-p"}
                        : new String[]{"dark-p","severance-p","tlou-p","p-chernobyl","p-strangerthings","p-shogun","p-succession","p-breakingbad"};
                    if (mode.equals("shots")) n = skip > 0 || type.equals("channel") ? 0 : movie ? 10 : 8;
                    // Round 2's scenes: three lines of films and two of shows (each poster its own title), or 13 films then a
                    // page that waits on [gate]; the first film and show have TMDb details (their cast) in Http's answers.
                    boolean grid = mode.equals("grid") || mode.equals("gridMore");
                    if (grid) n = skip > 0 || type.equals("channel") ? 0 : movie ? (mode.equals("grid") ? 27 : 13) : 18;
                    if (grid && movie) posters = SCENE_FILMS;
                    if (grid && !movie) posters = SCENE_SHOWS;
                    for (int i = 0; i < n; i++) {
                        String id = grid && i == 0 && skip == 0 ? "tmdb:fixture0" : "local" + (skip+i);
                        if (mode.equals("dupes") && path.contains("/all/")) id = "local" + (1 - skip);
                        if (mode.equals("siblingRetry") && path.contains("/all/")) id = "all" + (skip+i);
                        String name = grid ? posters[i % posters.length].replace("-p", "").replace("p-", "") : "Arrival";
                        var item = new JSONObject().put("id", id)
                            .put("type", type.equals("mixed") ? (i % 2 == 0 ? "movie" : "series") : type).put("name", grid ? SCENE_NAMES.getOrDefault(name, name) : "Arrival")
                            .put("releaseInfo", "2016").put("genres", new JSONArray().put("Science Fiction")).put("runtime", "116 min")
                            .put("certification", "PG-13").put("imdbRating","7.9")
                            .put("description", grid && movie ? "Follow the mythic journey of Paul Atreides as he unites with Chani and the Fremen while on a path of revenge against the conspirators who destroyed his family."
                                : grid ? "A missing child sets four families on a frantic hunt for answers as they unearth a mind-bending mystery that spans three generations."
                                : "Taking place after alien crafts land around the world, an expert linguist is recruited by the military to determine whether they come in peace or are a threat.");
                        if (art != null && (mode.equals("shots") || grid)) item.put("poster", base()+"/"+posters[i % posters.length]+".jpg")
                            .put("background", type.equals("channel") ? null : base()+(!grid ? "/arrival-b.jpg" : movie ? "/dune2-b.jpg" : "/dark-b.jpg"));
                        // cwposter: IMDb titles whose posters have ratings printed on (a rated wrapper), the second a plain custom picture.
                        if (mode.equals("rated")) item.put("id", "tt000000" + (skip+i)).put("poster", i == 1 ? CUSTOM_POSTER
                            : "https://api.ratingposterdb.com/k/imdb/poster-default/tt000000" + (skip+i) + ".jpg?fallback=https://image.tmdb.org/t/p/w342/a.jpg");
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

    /** The focused button's words; a pill's are its shown parts ("Ask Again", "Show Movies"). */
    private void assertText(String words) {
        View f = focus();
        if (f instanceof LinearLayout) {
            var shown = new ArrayList<String>();
            for (int i = 0; i < ((LinearLayout)f).getChildCount(); i++) {
                View part = ((LinearLayout)f).getChildAt(i);
                if (part instanceof TextView && part.getVisibility() == View.VISIBLE) shown.add(((TextView)part).getText().toString());
            }
            assertFalse(String.valueOf(f), shown.isEmpty());
            assertEquals(words, String.join(" ", shown));
            return;
        }
        assertTrue(String.valueOf(f), f instanceof TextView);
        assertEquals(words, ((TextView)f).getText().toString());
    }

    private void submit(String response) throws Exception {
        listen();
        mode = response;
        voice().triggerOnResults(words());
        until(() -> getField(ai,"mode") != AiStage.WAIT);
    }

    /** Ask AI's bar: the unread count is on the bell (moved off the Calendar tab), follows the store on return, TalkBack says it. */
    @Test public void askAiBellCountRefreshesAboveFocus() throws Exception {
        long now = System.currentTimeMillis();
        var store = NotifyMe.INSTANCE.store(activity, Settings.INSTANCE.profileKey(activity, NotifyListKt.NOTIFY_KEY));
        var films = new ArrayList<NotifyFilm>();
        for (int i = 1; i <= 3; i++) films.add(new NotifyFilm("tt"+i,"Movie "+i,now,"2026",null,null,null,now,now,now,true,true,"4K","4K"));
        assertTrue(store.write(new NotifyList(films,now,0,0,Map.of())));
        NotifyLog.INSTANCE.add(store,films); // as the check logs them
        controller.pause().resume(); // back from a title page or Notify Me
        advance(200);
        LinearLayout nav = getField(activity,"nav");
        TextView calendar = nav.findViewWithTag("calendar");
        Bell bell = getField(activity,"bell");
        TextView badge = getField(bell,"badge");
        assertEquals("3",badge.getText().toString());
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertEquals("Notifications, 3 New",bell.getView().getContentDescription().toString());
        assertEquals("Calendar",calendar.getContentDescription().toString());
        assertEquals(0,((LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
        bell.getView().requestFocus();
        advance(300);
        assertTrue(bell.getView().isFocused());
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        activity.getWindow().getDecorView().draw(new Canvas(b));
        String dir = System.getProperty("voiceFrames");
        if (dir != null) try (var out = new FileOutputStream(new File(dir, "badge-ask-3.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        int[] at = new int[2];
        badge.getLocationInWindow(at);
        int red = b.getPixel(at[0] + 3, at[1] + badge.getHeight() / 2); // the circle's left edge, over the bell's white pill
        assertTrue(Integer.toHexString(red), android.graphics.Color.red(red) > 180 && android.graphics.Color.green(red) < 120);
        // The last notice read in the center: no circle, the plain name; the bell stays.
        NotifyLog.INSTANCE.seen(store, NotifyLog.INSTANCE.panelIds(NotifyLog.INSTANCE.rows(store)));
        controller.pause().resume();
        advance(200);
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals("Notifications",bell.getView().getContentDescription().toString());
        assertEquals(View.VISIBLE,bell.getView().getVisibility());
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
        assertText("AI Search");
        mode = "empty";
        input.setText("Silent Underwater Musicals from 1952");
        focus().performClick();
        until(() -> getField(ai,"mode") == AiStage.EMPTY);
        // Round 2: Ask Again over the Show pill (no Refine Prompt); Up from Ask Again is the top bar, Left and Right stay.
        assertText("Ask Again");
        assertNull(inStage("Refine Prompt"));
        assertAiControls(getField(ai, "actions"));
        frame(6);
        View again = focus();
        press(KEYCODE_DPAD_LEFT);
        press(KEYCODE_DPAD_RIGHT);
        assertSame(again, focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(pill(getField(ai, "actions")), focus());
        checkGalleryReturn();
        press(KEYCODE_DPAD_UP);
        assertSame(again, focus());
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
    }

    @Test public void voiceListAndRetry() throws Exception {
        catalogs("movie","series");
        auto();
        mode = "delayed";
        callInstanceMethod(ai, "ask", ClassParameter.from(String.class, "Slow-Burn Sci-Fi About Grief"));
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
        // Round 2: Up from the first row is the Show pill, Up again Ask Again; Left and Right stay on either.
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        until(() -> sections().stream().noneMatch(AiSection::getLoading)); // each row reads its next page by itself; finish those before counting
        asked.clear();
        press(KEYCODE_DPAD_LEFT);
        press(KEYCODE_DPAD_RIGHT);
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_LEFT);
        assertText("Ask Again");
        advance(700);
        assertTrue(asked.isEmpty());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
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
            NotifyLog.INSTANCE.add(store,List.of(ready)); // as the check logs it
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

    /** Both circles one size, and one offset from their 18 dp mark's top-end corner (8 dp in, 9 dp above). */
    private static void assertCornerAsTheBell(View tab, TextView circle, View bellView, TextView bellCircle) {
        int mark = (int) (18 * tab.getResources().getDisplayMetrics().density);
        int[] t = in(tab, (View) circle.getParent()), b = in(bellView, (View) bellCircle.getParent());
        int tabEnd = t[0] + tab.getPaddingLeft() + mark, tabTop = t[1] + (tab.getHeight() - mark) / 2;
        int bellEnd = b[0] + bellView.getPaddingLeft() + mark, bellTop = b[1] + bellView.getPaddingTop();
        assertEquals(bellCircle.getHeight(), circle.getHeight());
        assertEquals(bellCircle.getX() - bellEnd, circle.getX() - tabEnd, 0f);
        assertEquals(bellCircle.getY() - bellTop, circle.getY() - tabTop, 0f);
        assertEquals(-16f, circle.getX() - tabEnd, 0f);
        assertEquals(-18f, circle.getY() - tabTop, 0f);
    }

    /** [v]'s left and top in [ancestor]. */
    private static int[] in(View v, View ancestor) {
        int x = 0, y = 0;
        for (View cur = v; cur != ancestor; cur = (View) cur.getParent()) { x += (int) cur.getX(); y += (int) cur.getY(); }
        return new int[]{x, y};
    }

    private static void saveBar(View bar, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        var b = Bitmap.createBitmap(1920, 152, Bitmap.Config.ARGB_8888);
        var c = new android.graphics.Canvas(b);
        c.drawColor(0xFF000000);
        bar.draw(c);
        try (var out = new java.io.FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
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
                assertEquals(0, ((LinearLayout.LayoutParams)calendarTab.getLayoutParams()).getMarginEnd()); // nor on Calendar
                Object badges = getField(screen,"barBadges");
                callInstanceMethod(badges,"refresh"); // as on resume
                layoutBar(getField(screen, screen instanceof ReleasesActivity ? "bar" : "headerBar"));
                TextView friends = getField(badges,"friends"), bell = getField(getField(screen,"bell"),"badge");
                for (TextView badge : List.of(friends, bell)) {
                    assertEquals(counts ? View.VISIBLE : View.INVISIBLE, badge.getVisibility());
                    if (counts) {
                        TextView original = badge == friends ? getField(home,"friendBadge") : getField(getField(home,"bell"),"badge");
                        assertEquals(badge == friends ? "9+" : "1",badge.getText().toString());
                        assertEquals(original.getX(),badge.getX(),0f);
                        assertEquals(original.getY(),badge.getY(),0f);
                    }
                }
                // lbbadge-20261217: the friend circle sits on the Letterboxd mark's corner exactly as this bar's bell circle does.
                if (counts) assertCornerAsTheBell(nav.findViewWithTag("letterboxd"), friends, getField(getField(screen,"bell"),"view"), bell);
                saveBar(getField(screen, screen instanceof ReleasesActivity ? "bar" : "headerBar"), "lbbadge-bar-" + pass + "-"
                    + (screen == regular.get() ? "search" : screen == ask.get() ? "askai" : "calendar"));
            }
            if (counts) {
                assertCornerAsTheBell(((Map<?,TextView>)getField(home,"navItems")).get(getStaticField(Class.forName("dev.alder.MainActivity$Page"),"LETTERBOXD")),
                    getField(home,"friendBadge"), getField(getField(home,"bell"),"view"), getField(getField(home,"bell"),"badge"));
                saveBar(getField(home,"header"), "lbbadge-bar-" + pass + "-home");
            }
            ((View)getField(calendar.get(),"magnifier")).performClick();
            Intent back = shadowOf(calendar.get()).getNextStartedActivity();
            assertEquals(counts ? 12 : 0, back.getIntExtra("friendsBadge", 0)); // the exact count; the circle says 9+
            assertNull(back.getStringExtra("notifyBadge")); // the bell reads the store itself
            calendar.destroy();
            ask.destroy();
            regular.destroy();
        }
    }

    @Test public void searchCapsuleWithAndWithoutAddon() throws Exception {
        enableSpeech();
        var credits = new JSONObject().put("crew",new JSONArray().put(new JSONObject().put("job","Director").put("name","Denis Villeneuve")));
        var cast = new JSONArray();
        var actors = List.of("Timothée Chalamet","Zendaya","Rebecca Ferguson","Javier Bardem","Josh Brolin");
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
            assertFirstFrameOn(activity, getField(activity, "voice")); // before the looper runs anything posted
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
            assertSame(voice, focus()); // owner 2026-12-16: Search opens on Voice, the AI button beside it or not
            assertEquals(voice.getId(), ((View)getField(activity,"heroButton")).getNextFocusUpId());
            assertEquals(installed ? View.VISIBLE : View.GONE, aiSegment.getVisibility());
            assertHomeTabs(homeBar(false),activity);
            LinearLayout faces = getField(activity,"infoFaces");
            until(() -> faces.getChildAt(0).getVisibility() == View.VISIBLE);
            assertCastCards(faces);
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
                press(KEYCODE_DPAD_LEFT);
                assertSame(aiSegment, focus());
                assertEquals(((View)getField(activity,"heroButton")).getId(), aiSegment.getNextFocusDownId());
                // Down from the bell as from the gear: Filters (Neon review SHOULD 1).
                assertEquals(((View)getField(activity,"heroButton")).getId(), ((Bell)getField(activity,"bell")).getView().getNextFocusDownId());
                advance(550);
                assertSame(aiSegment, getField(getField(activity,"topPill"),"on"));
                assertEquals(1f, (Float)getField(getField(activity,"topPill"),"blackA"),0.01f);
                frame(9);
                aiSegment.performClick();
                assertTrue(shadowOf(activity).getNextStartedActivity().getBooleanExtra("aiSearch",false));
                press(KEYCODE_DPAD_RIGHT);
                assertSame(voice, focus());
            } else {
                assertEquals(2, voice.getLeft() - keyboard.getRight());
                frame(10);
            }
            assertEquals(movies.getId(), voice.getNextFocusRightId());
            movies.getLocationOnScreen(xy);
            assertEquals(anchor, xy[0]);
            for (int count : new int[]{5,4,2}) {
                var people = new ArrayList<JSONObject>();
                for (int i=0;i<count;i++) people.add(new JSONObject().put("name",
                    count == 4 && i == 1 ? "Malea Emma Tjandrawidjaja" : "Tom Hanks"));
                callInstanceMethod(activity,"faceNames",ClassParameter.from(List.class,people));
                advance(100);
                if (count >= 4) assertCastCards(faces);
                if (count == 4) {
                    TextView name = (TextView)((LinearLayout)faces.getChildAt(1)).getChildAt(1);
                    assertTrue(name.getLayout().getEllipsisCount(1) > 0);
                }
                for (int i=0;i<4;i++) {
                    LinearLayout slot = (LinearLayout)faces.getChildAt(i);
                    assertEquals(i < count ? View.VISIBLE : View.INVISIBLE,slot.getVisibility());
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

    @Test public void searchWithoutVoiceOpensOnKeyboard() throws Exception {
        catalogs(); // no AI button either
        try (var regular = Robolectric.buildActivity(SearchActivity.class)) {
            var page = regular.create().get();
            setField(page, "searched", ""); // skip the catalogue request
            regular.start().resume().visible().windowFocusChanged(true);
            View keyboard = getField(page, "keyboardButton");
            assertNull(getField(page, "voice"));
            assertFirstFrameOn(page, keyboard);
            advance(500);
            assertTrue(keyboard.isFocused());
            assertEquals(keyboard.getId(), ((View)getField(page,"heroButton")).getNextFocusUpId());
        }
    }

    /** Watch Party pass 10: the picker opened from Search's avatar renamed the profile, and the avatar kept the old initial
     *  (Search is not rebuilt when its picker comes back, as Home is). */
    @Test public void theAvatarTakesARenamedProfilesInitialWhenThePickerComesBack() throws Exception {
        catalogs();
        Profile me = Profiles.INSTANCE.add(app, "Justin", "key-j", Profiles.INSTANCE.getCOLORS()[0]);
        Profiles.INSTANCE.setActive(app, me.getId());
        try (var regular = Robolectric.buildActivity(SearchActivity.class)) {
            var page = regular.create().get();
            setField(page, "searched", ""); // skip the catalogue request
            regular.start().resume().visible().windowFocusChanged(true);
            TextView avatar = getField(page, "avatar");
            assertEquals("J", avatar.getText().toString());
            Profiles.INSTANCE.update(app, me.getId(), "Nova", null, false, null);
            callInstanceMethod(page, "onActivityResult", ClassParameter.from(int.class, 391),
                ClassParameter.from(int.class, android.app.Activity.RESULT_OK), ClassParameter.from(Intent.class, null));
            assertEquals("N", avatar.getText().toString());
            assertTrue(avatar.isFocused());
        }
    }

    /** Laid out, nothing posted run yet: the first frame's pill already rests on [start], the remote there. */
    private void assertFirstFrameOn(SearchActivity page, View start) {
        assertTrue(getField(page, "arrived"));
        assertTrue(start.isFocused());
        assertSame(start, getField(getField(page, "topPill"), "on"));
        assertEquals(1f, (Float)getField(getField(page, "topPill"), "blackA"), 0.01f);
    }

    private ActivityController<SearchActivity> openSearch() {
        var regular = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class));
        setField(regular.create().get(), "searched", ""); // skip the catalogue request
        regular.start().resume().visible().windowFocusChanged(true);
        activity = regular.get();
        advance(600);
        return regular;
    }

    @Test public void askAiMagnifierLandsOnVoiceBackStaysOnAi() throws Exception {
        for (boolean speech : new boolean[]{true, false}) {
            if (speech) enableSpeech(); else shadowOf(app.getPackageManager()).removeResolveInfosForIntent(
                new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), "test.recognizer");
            try (var regular = openSearch()) {
                var page = regular.get();
                View segment = getField(page, "aiButton");
                View start = speech ? getField(page, "voice") : getField(page, "keyboardButton");
                assertNotNull(start);
                for (boolean magnifier : new boolean[]{false, true}) {
                    assertTrue(segment.requestFocus());
                    segment.performClick();
                    Intent asked = shadowOf(page).getNextStartedActivity();
                    var ask = Robolectric.buildActivity(SearchActivity.class, asked).create().get();
                    if (magnifier) ((View)getField(ask, "tabSlot")).performClick(); else ask.finish(); // Back from idle
                    assertTrue(ask.isFinishing());
                    regular.pause();
                    shadowOf(page).receiveResult(asked, shadowOf(ask).getResultCode(), null);
                    regular.resume();
                    // Before the looper runs: no glide from AI, the pill already on the button.
                    View expected = magnifier ? start : segment;
                    assertSame(expected, focus());
                    assertSame(expected, getField(getField(page, "topPill"), "on"));
                    advance(500);
                    assertSame(expected, focus());
                }
            }
        }
    }

    @Test public void sidewaysIntoTheCapsuleLandsOnVoice() throws Exception {
        for (boolean speech : new boolean[]{true, false}) {
            if (speech) enableSpeech(); else shadowOf(app.getPackageManager()).removeResolveInfosForIntent(
                new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), "test.recognizer");
            try (var regular = openSearch()) {
                View keyboard = getField(activity, "keyboardButton");
                View segment = getField(activity, "aiButton");
                View voice = getField(activity, "voice");
                View start = speech ? voice : keyboard;
                View movies = ((LinearLayout)getField(activity, "nav")).getChildAt(1);
                View avatar = getField(activity, "avatar");
                assertEquals(View.VISIBLE, segment.getVisibility()); // the AI button beside Keyboard
                assertSame(start, focus());
                if (!speech) { press(KEYCODE_DPAD_RIGHT); assertSame(segment, focus()); }
                press(KEYCODE_DPAD_RIGHT);
                assertSame(movies, focus());
                press(KEYCODE_DPAD_LEFT);
                assertSame(start, focus()); // back in from Movies: Voice, or Keyboard with no Voice, never the AI button
                if (speech) {
                    press(KEYCODE_DPAD_LEFT);
                    assertSame(segment, focus());
                    press(KEYCODE_DPAD_LEFT);
                    assertSame(keyboard, focus());
                }
                press(KEYCODE_DPAD_LEFT);
                assertSame(avatar, focus());
                press(KEYCODE_DPAD_RIGHT);
                assertSame(start, focus()); // back in from the avatar: Voice, not the nearest button
            }
        }
    }

    @Test public void emptyBarAndVanishingAiKeepLeftThroughTheCapsule() throws Exception {
        for (boolean speech : new boolean[]{true, false}) {
            if (speech) enableSpeech(); else shadowOf(app.getPackageManager()).removeResolveInfosForIntent(
                new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), "test.recognizer");
            catalogs("movie", "series", "all"); // the AI button back for this pass
            try (var regular = openSearch()) {
                View keyboard = getField(activity, "keyboardButton");
                View segment = getField(activity, "aiButton");
                View avatar = getField(activity, "avatar");
                View start = speech ? getField(activity, "voice") : keyboard;
                LinearLayout nav = getField(activity, "nav");
                // The last shown page's add-on removed: no names after the magnifier.
                setField(activity, "availableTabs", List.of());
                callInstanceMethod(activity, "updateNavTabs");
                assertEquals(1, nav.getChildCount());
                assertSame(start, focus());
                if (speech) { press(KEYCODE_DPAD_LEFT); assertSame(segment, focus()); } // never trapped on Voice
                else { press(KEYCODE_DPAD_RIGHT); assertSame(segment, focus()); }
                press(KEYCODE_DPAD_LEFT);
                assertSame(keyboard, focus());
                press(KEYCODE_DPAD_LEFT);
                assertSame(avatar, focus());
                press(KEYCODE_DPAD_RIGHT);
                assertSame(start, focus());
                // The AI button goes while the remote is on it: Voice (Keyboard with no Voice), Left still to the avatar.
                assertTrue(segment.requestFocus());
                catalogs();
                callInstanceMethod(activity, "updateAiButton");
                assertEquals(View.GONE, segment.getVisibility());
                assertSame(start, focus());
                if (speech) { press(KEYCODE_DPAD_LEFT); assertSame(keyboard, focus()); }
                press(KEYCODE_DPAD_LEFT);
                assertSame(avatar, focus());
                press(KEYCODE_DPAD_RIGHT);
                assertSame(start, focus());
            }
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
        assertSame(pill(), focus());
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
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(poster, focus());
        press(KEYCODE_BACK);
        listen();
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
    }

    // With no heading above the posters the focused card and ring must fit in the viewport.
    private HorizontalCardRail focusedRail() {
        LinearLayout rows = getField(activity, "results");
        return (HorizontalCardRail)rows.getFocusedChild().getTag();
    }

    private void assertPosterVisible() {
        View viewport = getField(activity, "resultsScroll");
        Rect window = new Rect(), poster = new Rect();
        assertTrue(viewport.getGlobalVisibleRect(window));
        assertTrue(focus().getGlobalVisibleRect(poster));
        assertEquals(focus().getHeight(), poster.height());
        assertTrue(window.contains(poster));
        assertTrue(poster.top >= window.top + 3);
    }

    @Test public void showsWithEmptyTail() throws Exception {
        auto();
        submit("shots");
        press(KEYCODE_DPAD_DOWN);
        assertEquals("series", ((Meta)focus().getTag()).getType());
        if (art != null) {
            var shows = focusedRail().getCards();
            assertEquals(9, shows.size()); // control and eight posters
            until(() -> shows.stream().skip(1).allMatch(card -> ((android.widget.ImageView)getField(card,"image")).getDrawable() != null));
        }
        frame(11);
        assertPosterVisible();
    }

    @Test public void customRowShowingOpensChooser() throws Exception {
        auto();
        submit("gap");
        press(KEYCODE_DPAD_DOWN);
        assertEquals("channel", ((Meta)focus().getTag()).getType());
        press(KEYCODE_BACK);
        assertTrue(focus().performClick());
        assertNotNull(list());
        assertTrue(rowsOf(list()).contains(activity.getString(R.string.ai_row_order)));
        list().dismiss();
    }

    @Test public void skipEmptySiblingAndReturn() throws Exception {
        auto();
        submit("gap");
        View first = focus();
        assertTrue(first instanceof MediaCardView);
        press(KEYCODE_DPAD_DOWN);
        assertEquals("channel", ((Meta)focus().getTag()).getType());
        assertPosterVisible();
        press(KEYCODE_DPAD_UP);
        assertSame(first, focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertSame(first, focus());
    }

    @Test public void singleCatalogHasTopRingAndInstantBar() throws Exception {
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 0f));
        catalogs("movie");
        auto();
        submit("paging");
        assertEquals("50+", sections().get(0).getLabel());
        assertSame(focusedRail().getCards().get(1), focus());
        assertTrue(focus().getTag() instanceof Meta);
        assertTrue(focus().getTop() >= 3);
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertEquals(1f, ((View)getField(activity, "headerBar")).getAlpha(), 0f);
        press(KEYCODE_DPAD_DOWN);
        assertEquals(0f, ((View)getField(activity, "headerBar")).getAlpha(), 0f);
    }

    /** Neon MUST 3 / Fable SHOULD 3: the bell opens the center over Ask AI's results; the bar stays, the list doesn't follow. */
    @Test public void askAiResultsKeepTheBarUnderTheCenter() throws Exception {
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 0f));
        try {
            catalogs("movie");
            auto();
            submit("paging");
            View header = getField(activity, "headerBar");
            Bell bell = getField(activity, "bell");
            bell.getView().requestFocus();
            advance(300);
            assertEquals(1f, header.getAlpha(), 0f);
            float scrolled = ((View) getField(activity, "resultsScroll")).getTranslationY();
            bell.getView().performClick();
            advance(300);
            assertTrue(((NotifyCenter) getField(activity, "center")).getOpen());
            assertEquals(1f, header.getAlpha(), 0f); // the bell the panel hangs from is still there
            assertTrue(bell.getView().isShown());
            assertEquals(scrolled, ((View) getField(activity, "resultsScroll")).getTranslationY(), 0f);
            press(KEYCODE_BACK);
            assertSame(bell.getView(), focus());
            assertEquals(1f, header.getAlpha(), 0f);
        } finally {
            callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 1f));
        }
    }

    @Test public void moviesLinksLeftThroughHomeToSearchWithBingeCat() throws Exception {
        enableSpeech();
        var home = homeBar(false);
        LinearLayout bar = getField(home, "navBar");
        View search = getField(home, "search");
        assertSame(search, bar.getChildAt(0));
        TextView first = bar.findViewById(search.getNextFocusRightId());
        assertEquals("Home", first.getText().toString());
        assertEquals(search.getId(), first.getNextFocusLeftId());
        TextView movies = bar.findViewById(first.getNextFocusRightId());
        assertEquals("Movies", movies.getText().toString());
        assertEquals(first.getId(), movies.getNextFocusLeftId());
    }

    @Test public void cancelAndPage() throws Exception {
        auto();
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
        var movies = focusedRail();
        press(KEYCODE_BACK);
        assertSame(movies.getCards().get(0), focus());
        assertEquals(0, movies.getScroller().getScrollX());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai,"mode"));
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    @Test public void shortPageUsesActualSkip() throws Exception {
        auto();
        submit("short");
        for (int i=0; i<10; i++) press(KEYCODE_DPAD_RIGHT);
        until(() -> sections().get(0).getCount() == 23);
        assertEquals(20, movieSkip);
        for (int i=0; i<3; i++) press(KEYCODE_DPAD_RIGHT);
        until(() -> !sections().get(0).getMore());
        assertEquals(23, movieSkip);
    }

    @Test public void tinyPagesCanFinishWithoutAnotherFocusEvent() throws Exception {
        auto();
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
        auto();
        submit("firstFailure");
        View first = focus();
        press(KEYCODE_DPAD_UP);
        assertRetryVisible();
        press(KEYCODE_DPAD_DOWN);
        assertSame(first, focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
    }

    @Test public void pageRetryScrollsIntoViewBetweenPosters() throws Exception {
        auto();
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
    // Ask AI's Movies · Shows · Auto, round 2 (aifilter-20261216): Search's Sort pill and list, Movies first.
    private AiKind kind() { return getField(ai, "kind"); }
    private AiKind searched() { return getField(ai, "searched"); }
    private void auto() { setField(ai, "kind", AiKind.AUTO); } // rows by kind, as before round 2
    private View pill() { return getField(getField(activity, "sortButton"), "view"); } // the results' Show pill
    private View pill(LinearLayout column) { return column.getChildAt(1); } // No Matches' Show pill, under Ask Again
    private Object idlePill() { return getField(ai, "idlePill"); }
    private String value(Object pill) { return ((TextView)getField(pill, "value")).getText().toString(); }
    private String say(View pill) { return ((TextView)((LinearLayout)pill).getChildAt(0)).getText() + " " + ((TextView)((LinearLayout)pill).getChildAt(1)).getText(); }

    private View inResults(String words) {
        var found = new ArrayList<View>();
        ((View)getField(activity, "results")).findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT);
        return found.isEmpty() ? null : found.get(0);
    }

    private View inStage(String words) {
        var found = new ArrayList<View>();
        activity.getWindow().getDecorView().findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT);
        return found.stream().filter(View::isShown).findFirst().orElse(null);
    }

    private android.app.Dialog list() {
        var dialog = ShadowDialog.getLatestDialog();
        return dialog != null && dialog.isShowing() ? dialog : null;
    }

    /** The kinds the open list offers, top to bottom, and the one ticked. */
    private List<String> rowsOf(android.app.Dialog dialog) {
        var found = new ArrayList<String>();
        collect(dialog.getWindow().getDecorView(), found);
        return found;
    }

    private void collect(View v, List<String> into) {
        if (v instanceof TextView && v.isFocusable()) into.add(((TextView)v).getText().toString());
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup)v).getChildCount(); i++) collect(((android.view.ViewGroup)v).getChildAt(i), into);
    }

    private TextView row(android.app.Dialog dialog, String words) {
        var found = new ArrayList<View>();
        dialog.getWindow().getDecorView().findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT);
        return (TextView)found.stream().filter(View::isFocusable).findFirst().get();
    }

    /** OK on the focused Show pill, then [words]'s row. */
    private void pick(String words) {
        focus().performClick();
        advance(100);
        var dialog = list();
        assertNotNull(dialog);
        row(dialog, words).performClick();
        advance(200);
    }

    private void shot(String name, boolean withToast) throws Exception {
        advance(120);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        activity.getWindow().getDecorView().draw(canvas);
        var dialog = list();
        if (dialog != null) {
            // Robolectric draws no dialog window: the list where its gravity and offsets put it, over Choose's light dim.
            View popup = dialog.getWindow().getDecorView();
            var at = dialog.getWindow().getAttributes();
            canvas.drawColor(0x29000000);
            canvas.save();
            boolean top = (at.gravity & android.view.Gravity.VERTICAL_GRAVITY_MASK) == android.view.Gravity.TOP;
            canvas.translate(at.x, top ? at.y : (1080 - popup.getHeight()) / 2f);
            popup.draw(canvas);
            canvas.restore();
        }
        String note = org.robolectric.shadows.ShadowToast.getTextOfLatestToast();
        if (withToast && note != null) {
            // Robolectric makes no toast window: a stand-in in the Shield's own toast look (light pill, bottom centre).
            var words = new TextView(activity);
            words.setText(note);
            words.setTextSize(15);
            words.setTextColor(0xff303030);
            words.setPadding(64, 0, 64, 0);
            words.setGravity(android.view.Gravity.CENTER);
            var shape = new android.graphics.drawable.GradientDrawable();
            shape.setColor(0xffdcdcdc);
            shape.setCornerRadius(999);
            words.setBackground(shape);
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
        if (question != null) earlier.add(question);
        earlier.remove(question = words);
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

    /** The catalogs asked since [ask]. An earlier question's next page may reach the server after asked.clear(): not counted. */
    private Set<String> askedTypes() {
        var types = new TreeSet<String>();
        synchronized (asked) {
            for (String p : asked) {
                String path = android.net.Uri.decode(p);
                if (earlier.stream().noneMatch(w -> path.contains("/search=" + w + "&skip="))) types.add(p.split("/")[2]);
            }
        }
        return types;
    }

    private Set<String> sectionTypes() {
        var types = new TreeSet<String>();
        for (AiSection s : sections()) types.add(s.getCatalog().getType());
        return types;
    }

    /** From the start page's gallery to its Show pill: Up to Voice, then Right past Keyboard. */
    private void toPill() {
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        press(KEYCODE_DPAD_UP);
        assertText("Voice");
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        assertSame(getField(idlePill(), "view"), focus());
    }

    private void reopen() {
        controller.pause().stop().destroy();
        controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", true)).setup();
        activity = controller.get();
        ai = getField(activity, "ai");
        advance(750);
    }

    /** The card lines of the one-kind grid, above its footer. */
    private List<LinearLayout> lines() {
        LinearLayout results = getField(activity, "results");
        var lines = new ArrayList<LinearLayout>();
        for (int i = 0; i < results.getChildCount(); i++) {
            View v = results.getChildAt(i);
            if (v instanceof LinearLayout && ((LinearLayout)v).getChildCount() > 0 && !(v.getTag() instanceof HorizontalCardRail)
                && (((LinearLayout)v).getChildAt(0) instanceof MediaCardView || ((LinearLayout)v).getChildAt(0) instanceof AiSkeleton)) lines.add((LinearLayout)v);
        }
        return lines;
    }

    private long cards(LinearLayout line) {
        long n = 0;
        for (int i = 0; i < line.getChildCount(); i++) if (line.getChildAt(i) instanceof MediaCardView) n++;
        return n;
    }

    private boolean railsShown() {
        LinearLayout results = getField(activity, "results");
        for (int i = 0; i < results.getChildCount(); i++) if (results.getChildAt(i).getTag() instanceof HorizontalCardRail) return true;
        return false;
    }

    /** The start page's Show pill: Movies on every visit, Search's Sort look; its list is Sort's, and a pick waits for the words. */
    @Test public void kindPillStartsOnMoviesEveryVisit() throws Exception {
        assertEquals(AiKind.MOVIES, kind());
        View view = getField(idlePill(), "view");
        assertEquals(View.VISIBLE, view.getVisibility());
        assertEquals("Show Movies", say(view));
        assertEquals(280, view.getWidth());
        assertEquals(64, view.getHeight()); // as tall as Voice and Keyboard, and as far from Keyboard as they are apart
        View keyboard = ((LinearLayout)view.getParent()).getChildAt(1);
        View voice = ((LinearLayout)view.getParent()).getChildAt(0);
        assertEquals(keyboard.getHeight(), view.getHeight());
        assertEquals(keyboard.getLeft() - voice.getRight(), view.getLeft() - keyboard.getRight());
        assertTrue(((View)getField(ai,"suggestions")).hasFocus());
        shot("r2-idle-pill", false);
        toPill();
        shot("r2-idle-pill-focused", false);
        // Right stays; Left goes back to Keyboard; Up and Down as the row's.
        press(KEYCODE_DPAD_RIGHT);
        assertSame(view, focus());
        press(KEYCODE_DPAD_LEFT);
        assertText("Keyboard");
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertText("Voice");
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        // OK: Sort's list under the pill, headed Show, the kind ticked and the remote on it.
        view.performClick();
        advance(100);
        var dialog = list();
        assertNotNull(dialog);
        assertEquals(List.of("Movies", "Shows", "Auto"), rowsOf(dialog));
        assertTrue(row(dialog, "Movies").isFocused());
        assertNotNull(row(dialog, "Movies"));
        int[] xy = new int[2];
        view.getLocationOnScreen(xy);
        assertEquals(xy[0], dialog.getWindow().getAttributes().x);
        assertEquals(xy[1] + 64 + 12, dialog.getWindow().getAttributes().y);
        shot("r2-idle-list", false);
        asked.clear();
        row(dialog, "Shows").performClick();
        advance(200);
        assertEquals(AiKind.SHOWS, kind());
        assertEquals("Show Shows", say(view));
        assertSame(view, focus());
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        assertTrue(asked.isEmpty());
        // A new visit starts on Movies again.
        reopen();
        assertEquals(AiKind.MOVIES, kind());
        assertEquals("Movies", value(idlePill()));
    }

    @Test public void manualShowsAppliesToNeutralPromptsAndPresets() throws Exception {
        toPill();
        pick("Shows");
        mode = "shots";
        LinearLayout gallery = getField(ai, "suggestions");
        ((LinearLayout)gallery.getChildAt(1)).getChildAt(0).performClick();
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.SHOWS, searched());
        ask("a movie on Apple TV", false);
        assertEquals(AiKind.MOVIES, searched());
        press(KEYCODE_BACK);
        assertEquals("Shows", value(idlePill()));
        String neutral = "show me something about TV repair";
        ask(neutral, false);
        assertEquals(AiKind.SHOWS, searched());
        assertEquals(Set.of("all", "series"), sectionTypes());
        // The previous Movies page may reach the loopback server after asked.clear().
        Set<String> current = new TreeSet<>();
        synchronized (asked) {
            for (String path : asked) {
                String decoded = android.net.Uri.decode(path);
                if (decoded.contains("/search=" + neutral)) current.add(path.split("/")[2]);
                else assertTrue(path, Set.of("movie", "all").contains(path.split("/")[2])
                    && decoded.endsWith("/search=a movie on Apple TV&skip=10.json"));
            }
        }
        assertEquals(Set.of("all", "series"), current);
    }

    @Test public void wordsOverrideThePillForOneRequest() throws Exception {
        mode = "shots";
        // Movies: movie words search movies, the "all" row kept to them; nothing is said, and one kind is one grid.
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.MOVIES, searched());
        assertEquals(Set.of("all", "movie"), askedTypes());
        assertEquals(Set.of("all", "movie"), sectionTypes());
        assertFalse(railsShown());
        assertEquals(10, lines().stream().mapToLong(this::cards).sum()); // the "all" row kept to movies found none
        assertEquals("Show Movies", say(pill()));
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        ask("a documentary about the history of television", false);
        assertEquals(AiKind.MOVIES, searched());
        // A show request flips to Shows and says so; the pill names it.
        ask("a tv show about dragons", true);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.SHOWS, searched());
        assertEquals("Switched to Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(Set.of("all", "series"), askedTypes());
        assertEquals("Show Shows", say(pill()));
        // Only explicit TV intent switches to Shows. A neutral follow-up defaults to Movies.
        org.robolectric.shadows.ShadowToast.reset();
        String followUp = "show me something slow and sad";
        ask(followUp, false);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.MOVIES, searched());
        // The previous Shows grid may finish a page after the next request starts.
        // Reject every unexpected URL and check every catalog used by the new words.
        Set<String> followUpTypes = new TreeSet<>();
        synchronized (asked) {
            for (String path : asked) {
                String decoded = android.net.Uri.decode(path);
                if (decoded.contains("/search=" + followUp)) followUpTypes.add(path.split("/")[2]);
                else assertTrue(path, decoded.contains("/search=a tv show about dragons&skip="));
            }
        }
        assertEquals(Set.of("all", "movie"), followUpTypes);
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        // Both kinds named: both this once (rows by kind), said so; the pill names Auto, the next words go back to Movies.
        ask("movies and shows about space", false);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.AUTO, searched());
        assertTrue(railsShown());
        assertEquals("Searching Movies and Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(Set.of("all", "movie", "series"), askedTypes());
        assertEquals("Show Auto", say(pill()));
        ask("something slow and sad", false);
        assertEquals(AiKind.MOVIES, searched());
        // A hand pick after a both-kinds search asks for that kind at once.
        ask("films or series about lawyers", false);
        assertEquals(AiKind.AUTO, searched());
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        pick("Movies");
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.MOVIES, searched());
        // A movie request on Movies leaves it as it is.
        ask("not a tv show, something short", true);
        assertEquals(AiKind.MOVIES, kind());
        assertEquals(AiKind.MOVIES, searched());
        // From Auto (picked on the start page), both kinds named still say so.
        press(KEYCODE_BACK);
        toPill();
        pick("Auto");
        assertEquals(AiKind.AUTO, kind());
        org.robolectric.shadows.ShadowToast.reset();
        ask("movies and shows about space", false);
        assertEquals(AiKind.AUTO, kind());
        assertEquals("Searching Movies and Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
    }

    /** Over results the list asks again at once: no wait, no note, the results land on the pill; the same kind asks nothing. */
    @Test public void handPickOverResultsAsksAtOnce() throws Exception {
        controller.windowFocusChanged(true);
        advance(600); // past Search's arrival grace for OK
        mode = "shots";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(AiKind.MOVIES, searched());
        assertTrue(focus() instanceof MediaCardView);
        press(KEYCODE_DPAD_RIGHT);
        View poster = focus();
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        until(() -> getField(ai, "holes") == null); // finish the poster's automatic page before counting picks
        asked.clear();
        pick("Movies");
        assertNull(list());
        assertTrue(asked.isEmpty());
        assertSame(pill(), focus());
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        // Remote OK opens the list and Back closes it without a request.
        long now = android.os.SystemClock.uptimeMillis();
        activity.dispatchKeyEvent(new android.view.KeyEvent(now, now, ACTION_DOWN, KEYCODE_DPAD_CENTER, 0));
        activity.dispatchKeyEvent(new android.view.KeyEvent(now, now, ACTION_UP, KEYCODE_DPAD_CENTER, 0));
        advance(100);
        assertNotNull(list());
        var chooser = list();
        chooser.dispatchKeyEvent(new android.view.KeyEvent(ACTION_DOWN, KEYCODE_BACK));
        chooser.dispatchKeyEvent(new android.view.KeyEvent(ACTION_UP, KEYCODE_BACK));
        advance(100);
        assertNull(list());
        assertTrue(asked.isEmpty());
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(poster, focus());
        press(KEYCODE_DPAD_UP);
        // The hand's kind wins over the words: Shows for these movie words, Cancel under the remote while it reads.
        mode = "hold";
        gate = new CountDownLatch(1);
        pick("Shows");
        assertEquals(AiStage.WAIT, getField(ai, "mode"));
        assertText("Cancel");
        mode = "shots";
        gate.countDown();
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.SHOWS, kind());
        assertEquals(AiKind.SHOWS, searched());
        assertEquals("Heist Movies Where the Plan Goes Wrong", getField(ai, "prompt"));
        assertEquals(Set.of("all", "series"), askedTypes());
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertSame(pill(), focus());
        assertEquals("Show Shows", say(pill()));
        // Fix r2-1: the first show fills the top section with the remote still on the pill.
        assertEquals("Arrival", ((TextView)getField(activity, "band")).getText().toString());
        assertEquals(View.VISIBLE, ((View)getField(activity, "infoBody")).getVisibility());
        assertSame(((View)getField(ai, "firstPoster")).getTag(), getField(activity, "shown"));
        if (art != null) {
            advance(600);
            assertSame(getField(activity, "shown"), getField(activity, "heroMeta"));
            assertEquals(View.VISIBLE, ((View)getField(activity, "picture")).getVisibility());
        }
        assertSame(pill(), focus());
        // Ask Again over it: Up to the top bar and back, Down to the pill, then the first poster.
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "heroButton"), focus());
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(getField(activity, "heroButton"), focus());
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertSame(getField(ai, "firstPoster"), focus());
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
    }

    /**
     * One kind wraps into Search's grid: nine 183 × 274 posters a line from x 72, the first line at 552, 290 apart; Up and
     * Down keep the column, the focused line goes to the grid's top, Right stops at a line's end, Up from the first line is
     * the pill. Nearing the last line reads on, with empty posters where the page goes.
     */
    @Test public void oneKindWrapsIntoSearchsGrid() throws Exception {
        catalogs("movie");
        mode = "paging";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(6, lines().size()); // 50 = five lines of 9 and five
        View first = lines().get(0).getChildAt(0);
        assertSame(first, focus());
        int[] xy = new int[2];
        first.getLocationOnScreen(xy);
        assertArrayEquals(new int[]{72, 552}, xy);
        assertEquals(183, first.getWidth());
        assertEquals(274, first.getHeight());
        lines().get(1).getChildAt(0).getLocationOnScreen(xy);
        assertEquals(552 + 290, xy[1]);
        lines().get(0).getChildAt(1).getLocationOnScreen(xy);
        assertEquals(72 + 183 + 16, xy[0]);
        for (int i = 0; i < 9; i++) press(KEYCODE_DPAD_RIGHT);
        assertSame(lines().get(0).getChildAt(8), focus());
        press(KEYCODE_DPAD_LEFT);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertSame(lines().get(2).getChildAt(7), focus());
        focus().getLocationOnScreen(xy);
        assertEquals(552, xy[1]);
        List<MediaCardView> grid = getField(activity, "catalogueCards");
        assertEquals(45, grid.stream().filter(v -> (boolean)getField(v, "wanted")).count());
        assertEquals(50, sections().get(0).getCount()); // two lines short of the end: nothing more read yet
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        until(() -> sections().get(0).getCount() == 55);
        assertEquals(7, lines().size()); // the last line's four places filled, and one on a new line
        assertEquals(9, cards(lines().get(5)));
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertSame(lines().get(6).getChildAt(0), focus()); // the last line's only poster
        press(KEYCODE_DPAD_UP);
        assertSame(lines().get(5).getChildAt(0), focus());
        for (int i = 0; i < 5; i++) press(KEYCODE_DPAD_UP);
        assertSame(lines().get(0).getChildAt(0), focus());
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(lines().get(0).getChildAt(0), focus());
    }

    @Test public void moreLoadsIntoEmptyPosters() throws Exception {
        catalogs("movie");
        mode = "gridMore";
        gate = new CountDownLatch(1);
        ask("Heist Movies Where the Plan Goes Wrong", false);
        // 13 films: the second line's other five places wait empty for the next page, which the first poster asked for.
        until(() -> getField(ai, "holes") != null);
        assertEquals(2, lines().size());
        assertEquals(4, cards(lines().get(1)));
        assertEquals(9, lines().get(1).getChildCount());
        mode = "empty";
        gate.countDown();
        until(() -> getField(ai, "holes") == null);
        assertEquals(4, lines().get(1).getChildCount());
        assertFalse(sections().get(0).getMore());
    }

    /**
     * An "all" row kept to shows reads five pages of movies by itself, then waits: Keep Looking, reached from Ask Again
     * and the pill though the grid has no card yet, reads on to the show.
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
        assertTrue(lines().isEmpty());
        assertSame(getField(activity, "heroButton"), focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_DOWN);
        assertText("Keep Looking");
        focus().performClick();
        until(() -> all.getCount() == 1);
        synchronized (asked) { assertTrue(asked.stream().anyMatch(p -> p.contains("/all/") && p.contains("&skip=120"))); }
        assertNull(inResults("Keep Looking"));
        assertEquals(1, cards(lines().get(0)));
    }

    /** A kept row that fails before keeping a title offers Try Again under the grid of the row that answered. */
    @Test public void keptRowFailureKeepsTryAgain() throws Exception {
        mode = "keptFailure";
        ask("a tv show about dragons", false);
        until(() -> inResults("Try Again") != null);
        assertEquals(5, cards(lines().get(0)));
        assertNotNull(inResults("Try Again"));
        AiSection shows = sections().stream().filter(x -> x.getCatalog().getType().equals("series")).findFirst().get();
        assertEquals(5, shows.getCount());
    }

    private long askedFor(String type, int skip) {
        synchronized (asked) { return asked.stream().filter(p -> p.contains("/" + type + "/") && (skip == 0 ? !p.contains("&skip=") : p.contains("&skip=" + skip + "."))).count(); }
    }

    private int posters() { int n = 0; for (LinearLayout l : lines()) n += cards(l); return n; }

    /** Fix r2-1: one film a page; each Down past the grid's end reads the next page (no new poster to move to). */
    @Test public void downPastTheGridReadsOn() throws Exception {
        catalogs("movie");
        mode = "tiny";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        until(() -> sections().get(0).getCount() == 2); // the first poster asked for the second page
        advance(500);
        assertEquals(2, sections().get(0).getCount());
        assertSame(lines().get(0).getChildAt(0), focus());
        press(KEYCODE_DPAD_DOWN);
        until(() -> sections().get(0).getCount() == 3);
        press(KEYCODE_DPAD_DOWN);
        until(() -> !sections().get(0).getMore());
        assertEquals(3, movieSkip);
        assertEquals(3, posters());
        assertSame(lines().get(0).getChildAt(0), focus());
    }

    /** Fix r2-1: a batch of only another row's titles adds no poster, so the grid reads on by itself. */
    @Test public void repeatsFromAnotherRowReadOn() throws Exception {
        catalogs("movie", "all");
        mode = "dupes";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        until(() -> posters() == 3);
        assertEquals(1, askedFor("movie", 2));
        assertEquals(1, askedFor("all", 2));
        assertSame(lines().get(0).getChildAt(0), focus());
    }

    /**
     * Fix r2-1: a failed row offers Try Again and a kept row Keep Looking side by side; Try Again retries only the failed
     * row, once, and Keep Looking only the kept one.
     */
    @Test public void tryAgainAndKeepLookingBothShow() throws Exception {
        catalogs("series", "all");
        mode = "keptBroken";
        ask("a tv show about dragons", false);
        assertEquals(AiKind.SHOWS, searched());
        assertNotNull(inResults("Try Again"));
        assertNotNull(inResults("Keep Looking"));
        AiSection all = sections().stream().filter(x -> x.getCatalog().getType().equals("all")).findFirst().get();
        long series = askedFor("series", 0);
        inResults("Try Again").performClick();
        until(() -> getField(ai, "holes") == null && inResults("Try Again") != null);
        assertEquals(series + 1, askedFor("series", 0));
        assertEquals(0, askedFor("all", 100));
        assertNotNull(inResults("Keep Looking"));
        inResults("Keep Looking").performClick();
        until(() -> all.getCount() == 1);
        assertEquals(series + 1, askedFor("series", 0));
        assertEquals(1, cards(lines().get(0)));
        assertNotNull(inResults("Try Again"));
        assertNull(inResults("Keep Looking"));
    }

    /** Fix r2-1: Try Again's batch is asked for before the remote reaches the last poster, which mustn't start one first. */
    @Test public void tryAgainRetriesBesideAHealthyRow() throws Exception {
        catalogs("movie", "all");
        mode = "siblingRetry";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        until(() -> getField(ai, "holes") == null && inResults("Try Again") != null);
        assertEquals(1, lines().size());
        press(KEYCODE_DPAD_DOWN);
        assertText("Try Again");
        View retry = focus();
        int reads = asked.size();
        press(KEYCODE_DPAD_DOWN);
        assertSame(retry, focus());
        assertEquals(reads, asked.size());
        focus().performClick();
        until(() -> getField(ai, "holes") == null && sections().get(0).getCount() == 8);
        assertEquals(2, askedFor("movie", 4)); // the failed page, retried once
        assertEquals(1, askedFor("all", 2)); // the healthy row read on in the same batch
        assertSame(lines().get(0).getChildAt(0), focus());
        assertNull(inResults("Try Again"));
    }

    /** Fix r2-1: Keep Looking that ends with nothing, and no poster on the page, is No Matches. */
    @Test public void emptyContinuationIsNoMatches() throws Exception {
        mode = "keptEmpty";
        gate.countDown();
        ask("a tv show about dragons", false);
        assertTrue(lines().isEmpty());
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertText("Keep Looking");
        focus().performClick();
        until(() -> getField(ai, "mode") == AiStage.EMPTY);
        assertNotNull(inStage("No Matches for This Prompt"));
        assertText("Ask Again");
    }

    @Test public void lateEmptyContinuationWaitsForBackFromAskAgain() throws Exception {
        mode = "keptEmpty";
        ask("a tv show about dragons", false);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertText("Keep Looking");
        focus().performClick();
        assertText("Ask Again");
        focus().performClick();
        gate.countDown();
        until(() -> getField(ai, "holes") == null);
        assertEquals(AiStage.LISTEN, getField(ai, "mode"));
        press(KEYCODE_BACK);
        assertEquals(AiStage.EMPTY, getField(ai, "mode"));
        assertText("Ask Again");
    }

    /**
     * Fix r2-1: both loading pulses fade their shapes with no offscreen layer; the grid's holds while Ask Again listens and
     * goes on after Back, and its page landing then leaves the microphone's pulse running.
     */
    @Test public void pulsesUseNoLayersAndKeepTheirOwnAnimators() throws Exception {
        catalogs("movie");
        mode = "hold";
        gate = new CountDownLatch(1);
        callInstanceMethod(ai, "ask", ClassParameter.from(String.class, "Heist Movies Where the Plan Goes Wrong"));
        advance(200);
        assertEquals(AiStage.WAIT, getField(ai, "mode"));
        var shapes = new ArrayList<View>();
        collectShapes(getField(ai, "stage"), shapes);
        assertBounds(focus(), 648, 400, 256, 52);
        assertBounds(shapes.stream().filter(v -> v.getWidth() == 896).findFirst().get(), 952, 24, 896, 504);
        assertEquals(27, shapes.stream().filter(v -> !v.getHasOverlappingRendering()).count()); // plot, faces, trailer, posters
        // The first pages go; the next waits on a new gate.
        CountDownLatch first = gate;
        gate = new CountDownLatch(1);
        mode = "gridMore";
        first.countDown();
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        until(() -> getField(ai, "holes") != null);
        List<View> holes = getField(ai, "holes");
        for (View v : holes) assertFalse(v.getHasOverlappingRendering());
        var events = new ArrayList<String>();
        // Robolectric ends repeating animators early: stand-ins record what the page asks of each pulse.
        setField(ai, "holesMotion", recorder("grid", events));
        // Ask Again: the grid's pulse holds; Back: it goes on.
        ((View)getField(activity, "heroButton")).requestFocus();
        focus().performClick();
        advance(100);
        assertEquals(AiStage.LISTEN, getField(ai, "mode"));
        press(KEYCODE_BACK);
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
        assertEquals(List.of("grid pause", "grid resume"), events);
        // The page lands while the microphone listens: only the grid's pulse stops.
        ((View)getField(activity, "heroButton")).requestFocus();
        focus().performClick();
        advance(100);
        assertNotNull(getField(ai, "motion"));
        android.animation.ValueAnimator mic = recorder("mic", events);
        setField(ai, "motion", mic);
        events.clear();
        mode = "empty";
        gate.countDown();
        until(() -> getField(ai, "holes") == null);
        assertSame(mic, getField(ai, "motion"));
        assertEquals(List.of("grid cancel"), events);
        assertNull(getField(ai, "holesMotion"));
        press(KEYCODE_BACK);
        assertEquals(AiStage.RESULTS, getField(ai, "mode"));
    }

    private android.animation.ValueAnimator recorder(String name, List<String> events) {
        return new android.animation.ValueAnimator() {
            @Override public void pause() { events.add(name + " pause"); }
            @Override public void resume() { events.add(name + " resume"); }
            @Override public void cancel() { events.add(name + " cancel"); }
        };
    }

    private void collectShapes(View v, List<View> into) {
        if (v instanceof AiSkeleton) into.add(v);
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup)v).getChildCount(); i++) collectShapes(((android.view.ViewGroup)v).getChildAt(i), into);
    }

    /** Neutral cards default to Movies. Explicit examples search their own kind without moving the idle pill. */
    @Test public void tryAskingCardsSearchTheirOwnKind() throws Exception {
        LinearLayout gallery = getField(ai, "suggestions");
        AiKind[] expected = {AiKind.MOVIES, AiKind.MOVIES, AiKind.MOVIES, AiKind.SHOWS};
        for (int i = 0; i < 4; i++) {
            if (getField(ai, "mode") != AiStage.IDLE) { press(KEYCODE_BACK); gallery = getField(ai, "suggestions"); }
            asked.clear();
            mode = "shots";
            ((LinearLayout)gallery.getChildAt(1 + i / 2)).getChildAt(i % 2).performClick();
            until(() -> getField(ai, "mode") == AiStage.RESULTS);
            assertEquals(expected[i], searched());
            assertEquals(AiKind.MOVIES, kind());
            assertEquals(Set.of("all", expected[i].getType()), askedTypes());
        }
    }

    @Test public void exampleWithoutItsKindSearchesAuto() throws Exception {
        catalogs("movie", "all"); // Shows disappeared after the start page opened.
        mode = "mixed";
        LinearLayout gallery = getField(ai, "suggestions");
        ((LinearLayout)gallery.getChildAt(2)).getChildAt(1).performClick(); // Animated Shows
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.AUTO, searched());
        assertEquals(AiKind.MOVIES, kind());
        AiSection all = sections().stream().filter(x -> x.getCatalog().getType().equals("all")).findFirst().get();
        assertNull(all.getOnly());
        assertEquals(7, all.getCount()); // includes the shows
    }

    /** Both kinds named search every catalog whatever the pill offers, and "all" rows keep both kinds. */
    @Test public void bothKindsSearchEverythingWhateverThePillOffers() throws Exception {
        for (String[] types : List.of(new String[]{"series", "all"}, new String[]{"movie", "all"})) {
            catalogs(types);
            reopen();
            AiKind manual = types[0].equals("series") ? AiKind.SHOWS : AiKind.MOVIES;
            toPill();
            pick(manual == AiKind.SHOWS ? "Shows" : "Movies");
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
        assertNull(getField(ai, "holes"));
        int reads = asked.size();
        Thread.sleep(1200);
        advance(1000);
        assertEquals(reads, asked.size());
    }

    /** The kind is settled against the catalogs read with the search: a kind the add-on has lost is not picked. */
    @Test public void inventoryReadWithTheSearchDecidesTheKind() throws Exception {
        assertEquals("Movies", value(idlePill()));
        catalogs("series", "all");
        mode = "shots";
        ask("Heist Movies Where the Plan Goes Wrong", false);
        assertEquals(AiKind.AUTO, searched());
        assertEquals(Set.of("all", "series"), askedTypes());
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        focus().performClick();
        advance(100);
        assertEquals(List.of("Shows", "Auto"), rowsOf(list()));
        list().cancel();
        press(KEYCODE_BACK);
        assertEquals("Auto", value(idlePill()));
    }

    @Test public void kindWithoutCatalogIsLeftOut() throws Exception {
        for (String[] types : List.of(new String[]{"series", "all"}, new String[]{"all"})) {
            catalogs(types);
            reopen();
            until(() -> getField(ai, "types") != null);
            assertEquals(Set.of(types), getField(ai, "types"));
            View view = getField(idlePill(), "view");
            if (types.length == 1) { assertEquals(View.GONE, view.getVisibility()); continue; }
            assertEquals(View.VISIBLE, view.getVisibility());
            assertEquals("Show Auto", say(view)); // Movies isn't there: Auto
            toPill();
            focus().performClick();
            advance(100);
            assertEquals(List.of("Shows", "Auto"), rowsOf(list()));
            row(list(), "Shows").performClick();
            advance(200);
            // Movie words don't pick a kind that isn't there.
            mode = "shots";
            ask("Heist Movies Where the Plan Goes Wrong", false);
            assertEquals(AiKind.SHOWS, kind());
            assertEquals(AiKind.SHOWS, searched());
            assertEquals(Set.of("all", "series"), askedTypes());
            press(KEYCODE_BACK);
        }
    }
    /** TMDb's answer for the scenes' first film or show ("tmdb:fixture0"): its cast, with faces when the art is here. */
    private void seedCast(String media, List<String> actors, String face) throws Exception {
        var cast = new JSONArray();
        android.util.LruCache<String,Bitmap> cache = getStaticField(Images.class,"cards");
        for (int i = 0; i < actors.size(); i++) {
            String file = face + i + ".jpg";
            var person = new JSONObject().put("name", actors.get(i));
            if (art != null && new File(art, file).isFile()) {
                person.put("profile_path", "/" + file);
                cache.put("https://image.tmdb.org/t/p/w185/" + file + "#88", android.graphics.BitmapFactory.decodeFile(new File(art, file).getPath()));
            }
            cast.put(person);
        }
        String url = getStaticField(Tmdb.class,"BASE") + "/" + media + "/fixture0?language=" + Locale.getDefault().toLanguageTag()
            + "&api_key=" + getStaticField(Tmdb.class,"KEY") + "&append_to_response=external_ids%2Ccredits%2C"
            + (media.equals("movie") ? "release_dates" : "content_ratings");
        Http.INSTANCE.keep(url, null, new JSONObject().put("credits", new JSONObject().put("cast", cast)).toString());
    }

    private void settle() throws Exception {
        advance(600);
        if (art != null) { Thread.sleep(600); advance(2500); }
    }

    private void assertBounds(View v, int left, int top, int width, int height) {
        assertEquals(left, v.getLeft());
        assertEquals(top, v.getTop());
        assertEquals(width, v.getWidth());
        assertEquals(height, v.getHeight());
    }

    private void assertAiControls(LinearLayout controls) {
        assertBounds(controls, 648, 400, 256, 128);
        assertBounds(controls.getChildAt(0), 0, 0, 256, 52);
        View microphone = ((LinearLayout)controls.getChildAt(0)).getChildAt(0);
        assertTrue(microphone instanceof android.widget.ImageView);
        assertEquals(24, microphone.getWidth());
        assertEquals(24, microphone.getHeight());
        assertBounds(controls.getChildAt(1), 0, 76, 256, 52);
    }

    private void assertCastCards(LinearLayout faces) {
        assertEquals(4, faces.getChildCount());
        for (int i = 0; i < 4; i++) {
            LinearLayout card = (LinearLayout) faces.getChildAt(i);
            assertEquals(View.VISIBLE, card.getVisibility());
            assertBounds(card, i * 144, 0, 128, 168);
            assertNull("Static cast portraits should have no rectangular background", card.getBackground());
            assertBounds(card.getChildAt(0), 20, 12, 88, 88);
            TextView name = (TextView) card.getChildAt(1);
            assertEquals(112, name.getTop());
            assertEquals(22f, name.getTextSize(), 0.01f);
            assertEquals(2, name.getMaxLines());
            assertEquals(android.text.TextUtils.TruncateAt.END, name.getEllipsize());
        }
    }

    /** Search from Home, from a More tile and from Calendar, at Normal and app Large: the same four-person cast row. */
    @Test public void castRowOnSearchPages() throws Exception {
        enableSpeech();
        for (int scale : new int[]{100, 115}) {
            app.getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
            CastRowTest.seed(art, "movie", "fixture0", CastRowTest.CAST, 4);
            for (String route : new String[]{"search", "more", "calendar"}) {
                Intent intent = new Intent(app, SearchActivity.class);
                if (route.equals("more")) intent.putExtra("row", "new").putExtra("type", "movie");
                if (route.equals("calendar")) intent.putExtra("calendar", true);
                var page = Robolectric.buildActivity(SearchActivity.class, intent).create();
                activity = page.get();
                setField(activity, "searched", "");
                page.start().resume().visible().windowFocusChanged(true);
                advance(500);
                var grid = activity.new PosterGrid();
                String[] images = {"dune2","interstellar","shawshank","darkknight","inception","parasite","matrix","oppenheimer",
                    "pulpfiction","arrival","whiplash","knivesout","yourname","getout"};
                for (int i = 0; i < images.length; i++) {
                    var item = new JSONObject().put("name", "Dune: Part Two").put("type", "movie").put("id", "tmdb:fixture" + i)
                        .put("imdbRating", "8.4").put("releaseInfo", "2024").put("genres", new JSONArray().put("Science Fiction")).put("runtime", "167 min")
                        .put("description", "Follow the mythic journey of Paul Atreides as he unites with Chani and the Fremen while on a path of revenge against the conspirators who destroyed his family.");
                    if (art != null) item.put("poster", base() + "/" + images[i] + "-p.jpg").put("background", base() + "/dune2-b.jpg");
                    grid.add(new Meta(item, null), ((LinearLayout) getField(activity, "results")).getChildCount(), 0, null).load(null);
                }
                advance(550);
                if (art != null) Thread.sleep(550);
                advance(500);
                LinearLayout faces = getField(activity, "infoFaces");
                until(() -> faces.getChildAt(0).getVisibility() == View.VISIBLE);
                MediaCardView first = CastRowTest.firstPoster(getField(activity, "results"));
                assertTrue(first.requestFocus());
                advance(1000);
                settle();
                CastRowTest.shoot(activity, route + (scale == 100 ? "" : "-large"));
                CastRowTest.assertRow(faces, 360, CastRowTest.CAST.subList(0, 4), scale != 100);
                CastRowTest.assertAround(activity, faces, 12, 8, scale != 100);
                assertFalse(faces.hasFocus());
                page.pause().stop().destroy();
            }
        }
    }

    /** Ask AI at Normal and app Large: the same row, whose spacing the other pages copy. */
    @Test public void castRowOnAiSearch() throws Exception {
        for (int scale : new int[]{100, 115}) {
            if (scale != 100) {
                controller.pause().stop().destroy();
                app.getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
                controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
                    .putExtra("aiSearch", true)).setup();
                activity = controller.get();
                ai = getField(activity, "ai");
                advance(750);
            }
            CastRowTest.seed(art, "movie", "fixture0", CastRowTest.CAST, 4);
            mode = "grid";
            ask("Slow-Burn Sci-Fi About Grief", false);
            LinearLayout faces = getField(activity, "infoFaces");
            until(() -> faces.getChildAt(0).getVisibility() == View.VISIBLE);
            settle();
            CastRowTest.shoot(activity, scale == 100 ? "ai" : "ai-large");
            CastRowTest.assertRow(faces, 360, CastRowTest.CAST.subList(0, 4), scale != 100);
            CastRowTest.assertAround(activity, faces, 16, 0, scale != 100);
            assertFalse(faces.hasFocus());
        }
    }

    /** Round 2's twelve scenes (airesults-20261216/round2/imp/shots), 1920 × 1080, from fixture data. */
    @Test public void round2Scenes() throws Exception {
        seedCast("movie", List.of("Timothée Chalamet", "Zendaya", "Rebecca Ferguson", "Javier Bardem"), "dune2-c");
        seedCast("tv", List.of("Louis Hofmann"), "dark-c");
        mode = "grid";
        ask("Slow-Burn Sci-Fi About Grief", false);
        LinearLayout faces = getField(activity, "infoFaces");
        until(() -> faces.getChildAt(0).getVisibility() == View.VISIBLE);
        settle();
        assertSame(getField(ai, "firstPoster"), focus());
        assertCastCards(faces);
        int[] xy = new int[2];
        faces.getLocationOnScreen(xy);
        assertArrayEquals(new int[]{72, 360}, xy);
        assertAiControls((LinearLayout) pill().getParent());
        assertBounds(getField(activity, "picture"), 952, 24, 896, 504);
        TextView query = getField(activity, "listName");
        assertEquals(22, ((View) query.getParent().getParent()).getTop());
        assertEquals(66, ((View) getField(activity, "band")).getTop());
        assertEquals(0xfff3d9b1, query.getCurrentTextColor());
        TextView suffix = (TextView) ((LinearLayout) query.getParent()).getChildAt(1);
        assertEquals(HomeStyle.SEP + "AI Search", suffix.getText().toString());
        assertEquals(0xffcfcfcf, suffix.getCurrentTextColor());
        shot("r2-01-movies", false);
        press(KEYCODE_DPAD_UP);
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_UP);
        assertText("Ask Again");
        settle();
        shot("r2-02-ask-again-focused", false);
        press(KEYCODE_DPAD_DOWN);
        shot("r2-03-search-pill-focused", false);
        focus().performClick();
        advance(100);
        row(list(), "Shows").requestFocus();
        shot("r2-04-list-open", false);
        list().cancel();
        advance(100);
        assertSame(pill(), focus());
        press(KEYCODE_DPAD_UP);
        press(KEYCODE_DPAD_UP);
        assertSame(getField(activity, "tabSlot"), focus());
        settle();
        shot("r2-11-top-bar", false);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_DOWN);
        assertSame(lines().get(2).getChildAt(0), focus());
        settle();
        shot("r2-06-down-two-rows", false);
        // Words flip it: "shows like Dark".
        org.robolectric.shadows.ShadowToast.reset();
        ask("shows like Dark", true);
        assertEquals("Switched to Shows", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        settle();
        shot("r2-05-flipped-to-shows", true);
        // Auto, picked by hand: rows by kind; the remote lands on the pill, then Down to the first poster.
        org.robolectric.shadows.ShadowToast.reset();
        callInstanceMethod(ai, "ask", ClassParameter.from(String.class, "Slow-Burn Sci-Fi About Grief"));
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        press(KEYCODE_DPAD_UP);
        pick("Auto");
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        assertSame(pill(), focus());
        settle();
        assertSame(((View)getField(ai, "firstPoster")).getTag(), getField(activity, "shown"));
        if (art != null) assertTrue(((MediaCardView)getField(activity, "picture")).getHasBackdrop());
        shot("r2-auto-before-down", false);
        press(KEYCODE_DPAD_DOWN);
        settle();
        shot("r2-08-auto-rows", false);
        // Movies again, 13 films: the next page's places wait empty.
        mode = "gridMore";
        gate = new CountDownLatch(1);
        press(KEYCODE_DPAD_UP);
        pick("Movies");
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        press(KEYCODE_DPAD_DOWN);
        until(() -> getField(ai, "holes") != null);
        press(KEYCODE_DPAD_DOWN);
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        settle();
        shot("r2-07-loading-more", false);
        gate.countDown();
        // Loading: the top section empty, Cancel in Ask Again's slot.
        mode = "hold";
        gate = new CountDownLatch(1);
        callInstanceMethod(ai, "ask", ClassParameter.from(String.class, "Slow-Burn Sci-Fi About Grief"));
        advance(3500);
        assertText("Cancel");
        shot("r2-09-loading", false);
        mode = "empty";
        gate.countDown();
        until(() -> getField(ai, "mode") == AiStage.EMPTY);
        // No Matches.
        callInstanceMethod(ai, "ask", ClassParameter.from(String.class, "silent musicals set on Mars"));
        until(() -> getField(ai, "mode") == AiStage.EMPTY);
        assertText("Ask Again");
        settle();
        shot("r2-10-no-matches", false);
        // A long question, cut at the plot's width with "AI Search" kept.
        mode = "grid";
        callInstanceMethod(ai, "ask", ClassParameter.from(String.class,
            "Slow-Burn Sci-Fi About Grief Where a Scientist Tries to Reach Her Lost Daughter Through Old Radio Signals"));
        until(() -> getField(ai, "mode") == AiStage.RESULTS);
        settle();
        TextView question = getField(activity, "listName");
        assertTrue(question.getLayout().getEllipsisCount(0) > 0);
        shot("r2-12-long-question", false);
    }
}
