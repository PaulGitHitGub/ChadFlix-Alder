package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.Looper;
import android.speech.SpeechRecognizer;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowSpeechRecognizer;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static android.view.KeyEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/** TV focus and optional native frames using simulated speech and a loopback add-on. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HorizontalAiScenesTest {
    private static final String PROMPT = "Sci-fi movies and shows about survival";
    private static final List<String> MOVIES = List.of("Dune: Part Two", "Interstellar", "The Martian", "Arrival",
        "Mad Max: Fury Road", "The Matrix", "Alien", "A Quiet Place", "Inception", "Oppenheimer", "Parasite", "Get Out");
    private static final List<String> SHOWS = List.of("The Last of Us", "Dark", "Severance", "Stranger Things",
        "The Mandalorian", "Arcane", "Attack on Titan", "Squid Game", "Game of Thrones");
    private static final List<String> HORROR = List.of("Alien", "A Quiet Place", "Get Out");
    private static final String[] MOVIE_YEARS = {"2024", "2014", "2015", "2016", "2015", "1999", "1979", "2018", "2010", "2023", "2019", "2017"};
    private static final String[] SHOW_YEARS = {"2023–", "2017–2020", "2022–", "2016–", "2019–", "2021–2024", "2013–2023", "2021–2025", "2011–2019"};
    private static final List<String> LATE_SHOWS = List.of("Andor", "Adolescence", "The Pitt", "Paradise",
        "Dept. Q", "Duster", "The Studio", "The Eternaut");
    private static final int SHARED_OFFSET = MOVIES.size() + SHOWS.size();

    private enum Pages { TYPED_CATALOGS, MIXED_SHORT, MOVIES_ONLY_NEXT, NEWER_SHOWS_NEXT, NEWER_MOVIE_WITH_SHOW_PILL, NOTHING }

    private final Application app = RuntimeEnvironment.getApplication();
    private final String art = System.getProperty("voiceArt");
    private final List<String> reads = new CopyOnWriteArrayList<>();
    private final CountDownLatch laterPage = new CountDownLatch(1);
    private final Map<AiExample, String> exampleArt = new HashMap<>();
    private final Map<AiPoster, String> examplePosters = new HashMap<>();
    private ActivityController<SearchActivity> controller;
    private SearchActivity activity;
    private Object ai;
    private ServerSocket server;
    private Thread serverThread;
    private volatile Exception serverFailure;
    private Pages pages;

    @Test public void normal() throws Exception { exerciseRows(100, "normal"); }

    @Test public void large() throws Exception { exerciseRows(115, "large"); }

    private void exerciseRows(int size, String prefix) throws Exception {
        start(size, Pages.TYPED_CATALOGS);
        ask();
        assertEquals(MOVIES, titles("Movies"));
        assertEquals(SHOWS, titles("Shows"));
        assertEquals(MOVIES.get(0), focusedTitle());
        assertTrue(rail(tile("Movies")).getTop() < rail(tile("Shows")).getTop());
        assertEquals(2, reads.size());
        assertTileDimensions("Movies");
        assertTileDimensions("Shows");

        if (art != null && System.getProperty("voiceFrames") != null) {
            MediaCardView hero = getField(activity, "picture");
            ViewGroup faces = getField(activity, "infoFaces");
            until("Dune backdrop and poster in " + art,
                () -> hero.getHasBackdrop() && ((MediaCardView) focus()).getDisplayedBitmap() != null);
            until("Dune cast from the seeded TMDb answer", () -> faces.getChildAt(3).getVisibility() == View.VISIBLE);
        }
        shot(prefix + "-01-entry");

        press(KEYCODE_BACK);
        assertSame(tile("Movies"), focus());
        assertEquals(0, rail(tile("Movies")).getScrollX());
        assertEquals(MOVIES.get(0), ((Meta) getField(activity, "shown")).getName());
        if (size == 115) assertLargeMoviesCaptionAndCount();
        shot(prefix + "-02-movies-card");

        ok();
        assertMenuFocus("AI Order");
        shot(prefix + "-03-showing");
        press(KEYCODE_DPAD_UP);
        assertMenuFocus("Year");
        press(KEYCODE_DPAD_RIGHT);
        assertMenuFocus("All");
        shot(prefix + "-04-year");
        press(KEYCODE_DPAD_LEFT);
        assertMenuFocus("Year");
        press(KEYCODE_DPAD_UP);
        assertMenuFocus("Genre");
        press(KEYCODE_DPAD_RIGHT);
        assertMenuFocus("All");
        shot(prefix + "-05-genre");
        moveMenuDown("Horror");
        ok();
        assertMenuFocus("Genre");
        assertEquals(HORROR, titles("Movies"));
        assertEquals(SHOWS, titles("Shows"));
        assertEquals("Movies 3", tile("Movies").getContentDescription().toString());

        press(KEYCODE_BACK);
        assertSame(tile("Movies"), focus());
        shot(prefix + "-06-filtered");
        ok();
        assertMenuFocus("AI Order");
        moveMenuDown("Reset");
        ok();
        assertSame(tile("Movies"), focus());
        assertEquals(MOVIES, titles("Movies"));
        assertEquals(2, reads.size());

        press(KEYCODE_DPAD_RIGHT);
        assertEquals(MOVIES.get(0), focusedTitle());
        press(KEYCODE_DPAD_DOWN);
        assertEquals(SHOWS.get(0), focusedTitle());
        shot(prefix + "-07-shows-entry");
        for (int i = 1; i < SHOWS.size(); i++) press(KEYCODE_DPAD_RIGHT);
        assertEquals(SHOWS.get(SHOWS.size() - 1), focusedTitle());
        press(KEYCODE_BACK);
        assertSame(tile("Shows"), focus());
        assertEquals(0, rail(tile("Shows")).getScrollX());
        shot(prefix + "-08-shows-card");
        press(KEYCODE_BACK);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        assertFalse(activity.isFinishing());
        assertEquals(2, reads.size());
    }

    @Test public void mixedCatalogAppendsByTypeAtRawSkip() throws Exception {
        start(100, Pages.MIXED_SHORT);
        ask();
        assertEquals(MOVIES, titles("Movies"));
        assertEquals(SHOWS.subList(0, 2), titles("Shows"));
        assertEquals(MOVIES.get(0), focusedTitle());
        for (int i = 1; i < MOVIES.size() && !reads.contains("all:15"); i++) press(KEYCODE_DPAD_RIGHT);
        until("shared catalog requests raw slot 15", () -> reads.contains("all:15"));
        press(KEYCODE_BACK);
        assertSame(tile("Movies"), focus());
        laterPage.countDown();
        until("the next page fills Shows", () -> titles("Shows").equals(SHOWS));
        assertEquals(MOVIES, titles("Movies"));
        assertSame(tile("Movies"), focus());
        assertEquals(1, reads.stream().filter("all:15"::equals).count());
        assertTrue(reads.stream().allMatch(read -> read.equals("all:0") || read.equals("all:15") || read.equals("all:23")));
        shot("normal-09-mixed-catalog-append");
    }

    @Test public void moviesOnlyPageKeepsLastShowAndItsContinuationReachable() throws Exception {
        start(100, Pages.MOVIES_ONLY_NEXT);
        ask();
        press(KEYCODE_DPAD_DOWN);
        assertEquals(SHOWS.get(0), focusedTitle());
        for (int i = 1; i < SHOWS.size(); i++) press(KEYCODE_DPAD_RIGHT);
        String lastShow = SHOWS.get(SHOWS.size() - 1);
        assertEquals(lastShow, focusedTitle());
        until("Shows requested the shared next page", () -> reads.contains("all:" + SHARED_OFFSET));

        laterPage.countDown();
        until("Movies received a title", () -> titles("Movies").size() == MOVIES.size() + 1);
        assertEquals(SHOWS, titles("Shows"));
        assertEquals(lastShow, focusedTitle());
        assertEquals(List.of("all:0", "all:" + SHARED_OFFSET), reads);

        press(KEYCODE_DPAD_DOWN);
        assertTrue("Keep Looking should take focus beneath Shows", focus() instanceof TextView);
        assertEquals(app.getString(R.string.ai_keep_looking), ((TextView) focus()).getText().toString());
        ok();
        until("Keep Looking reads from the new raw offset", () -> reads.contains("all:" + (SHARED_OFFSET + 1)));
        until("Keep Looking receives a Show", () -> titles("Shows").size() == SHOWS.size() + 1);
    }

    @Test public void sortedShowsKeepTheFocusedIdVisibleAfterSharedPageReordersThem() throws Exception {
        start(100, Pages.NEWER_SHOWS_NEXT);
        ask();
        press(KEYCODE_DPAD_DOWN);
        assertEquals(SHOWS.get(0), focusedTitle());
        until("Shows requested the shared next page", () -> reads.contains("all:" + SHARED_OFFSET));
        press(KEYCODE_BACK);
        assertSame(tile("Shows"), focus());
        ok();
        moveMenuDown("Newest");
        ok();
        assertSame(tile("Shows"), focus());
        for (int i = 0; i < SHOWS.size(); i++) press(KEYCODE_DPAD_RIGHT);
        assertEquals("Game of Thrones", focusedTitle());
        String selectedId = ((Meta) focus().getTag()).getId();
        var showRail = rail(tile("Shows"));
        int previousRightEdge = showRail.getScrollX() + showRail.getWidth();

        laterPage.countDown();
        until("The page reorders Shows", () -> titles("Shows").size() == SHOWS.size() + LATE_SHOWS.size());
        assertEquals(LATE_SHOWS, titles("Shows").subList(0, LATE_SHOWS.size()));
        assertEquals("Game of Thrones", focusedTitle());
        assertEquals(selectedId, ((Meta) focus().getTag()).getId());
        assertTrue("Fixture moves the selected Show beyond its old viewport", focus().getLeft() >= previousRightEdge);
        until("Selected Show is fully visible after reordering", () -> focus().getLeft() >= showRail.getScrollX()
            && focus().getRight() <= showRail.getScrollX() + showRail.getWidth());
    }

    @Test public void downFromShowReturnsToTheSortedPosterAfterSharedPageReordersIt() throws Exception {
        start(100, Pages.NEWER_MOVIE_WITH_SHOW_PILL);
        ask();
        press(KEYCODE_DPAD_RIGHT);
        press(KEYCODE_DPAD_RIGHT);
        until("Movies requested the shared next page", () -> reads.contains("all:" + SHARED_OFFSET));
        press(KEYCODE_BACK);
        assertSame(tile("Movies"), focus());
        ok();
        moveMenuDown("Newest");
        ok();
        for (int i = 0; i < 3; i++) press(KEYCODE_DPAD_RIGHT);
        assertEquals("Parasite", focusedTitle());
        String selectedId = ((Meta) focus().getTag()).getId();
        int previousIndex = titles("Movies").indexOf("Parasite");

        View showPill = getField(getField(activity, "sortButton"), "view");
        press(KEYCODE_DPAD_UP);
        assertSame(showPill, focus());
        laterPage.countDown();
        until("The newer movie moves the selected poster down in the sort", () ->
            titles("Movies").indexOf("Parasite") == previousIndex + 1);
        assertEquals("Whiplash", titles("Movies").get(0));
        assertSame(showPill, focus());

        press(KEYCODE_DPAD_DOWN);
        assertEquals("Parasite", focusedTitle());
        assertEquals(selectedId, ((Meta) focus().getTag()).getId());
    }

    @Test public void emptyAutoSearchDoesNotShiftTheNextResultsAtLargeText() throws Exception {
        start(115, Pages.NOTHING);
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        press(KEYCODE_DPAD_UP);
        assertTrue(focus().performClick());
        advance(100);
        var speech = new Bundle();
        speech.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of(PROMPT)));
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(speech);
        for (int i = 0; i < 150 && getField(ai, "mode") != AiStage.EMPTY; i++) { Thread.sleep(20); advance(40); }
        assertEquals("reads " + reads + " " + serverFailure, AiStage.EMPTY, getField(ai, "mode"));
        View scroll = getField(activity, "resultsScroll");
        assertNotEquals("the empty Auto search left no shift to reset", 0f, scroll.getTranslationX(), 0f);
        callInstanceMethod(ai, "cancelRequests");
        assertEquals(0f, scroll.getTranslationX(), 0f);
    }

    private void start(int size, Pages fixturePages) throws Exception {
        pages = fixturePages;
        new Instrumentation().setInTouchMode(false);
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        Profiles.INSTANCE.update(app, Profiles.INSTANCE.active(app).getId(), "D", null, false, null);
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", size).putBoolean("trailerPreviews", false).commit();
        SearchPillKt.searchTabs(app, MainActivityKt.tabsFor(List.of(), true));
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "horizontal-ai-answers"));

        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        serverThread = new Thread(this::serve, "horizontal-ai-fixture");
        serverThread.setDaemon(true);
        serverThread.start();
        JSONArray catalogs = new JSONArray();
        List<String> types = List.of("all");
        if (pages == Pages.TYPED_CATALOGS) types = List.of("movie", "series");
        // The extra catalog keeps the results' Show pill available.
        if (pages == Pages.NEWER_MOVIE_WITH_SHOW_PILL) types = List.of("all", "movie");
        for (String type : types) {
            JSONArray extras = new JSONArray().put("search");
            if (type.equals("all")) extras.put("skip");
            catalogs.put(new JSONObject().put("type", type).put("id", "test_" + type)
                .put("name", "AI-Assisted Search").put("extraSupported", extras));
        }
        var manifest = new JSONObject().put("id", "com.aicat.fixture").put("catalogs", catalogs);
        Map<String, List<Addon>> cache = getField(Stremio.INSTANCE, "addonsCache");
        cache.put("fixture", List.of(new Addon(new JSONObject().put("transportUrl", base() + "/manifest.json").put("manifest", manifest))));
        for (AiExample example : AiViewsKt.getAiExamples()) {
            exampleArt.put(example, example.getArt());
            setField(example, "art", base() + "/b-dune-part-two.jpg");
            for (AiPoster poster : example.getPosters()) {
                examplePosters.put(poster, poster.getUrl());
                setField(poster, "url", base() + "/p-" + slug(poster.getTitle()) + ".jpg");
            }
        }
        controller = Robolectric.buildActivity(SearchActivity.class, new Intent(app, SearchActivity.class)
            .putExtra("aiSearch", true)).setup();
        activity = controller.get();
        ai = getField(activity, "ai");
        assertEquals(size == 100 ? 320 : 368, activity.getResources().getDisplayMetrics().densityDpi);
        seedDuneCast();
        advance(750);
    }

    @After public void stop() throws Exception {
        laterPage.countDown();
        if (controller != null) controller.pause().stop().destroy();
        exampleArt.forEach((example, url) -> setField(example, "art", url));
        examplePosters.forEach((poster, url) -> setField(poster, "url", url));
        if (server != null) server.close();
        if (serverThread != null) serverThread.join(3000);
        if (serverFailure != null) throw new AssertionError("Loopback fixture failed", serverFailure);
    }

    private void seedDuneCast() throws Exception {
        List<String> names = List.of("Timothée Chalamet", "Zendaya", "Rebecca Ferguson", "Javier Bardem");
        var cast = new JSONArray();
        LruCache<String, Bitmap> cache = getStaticField(Images.class, "cards");
        int width = Math.round(44 * activity.getResources().getDisplayMetrics().density);
        for (int i = 0; i < names.size(); i++) {
            var person = new JSONObject().put("name", names.get(i));
            String file = "dune2-c" + i + ".jpg";
            if (art != null && new File(art, file).isFile()) {
                person.put("profile_path", "/" + file);
                cache.put("https://image.tmdb.org/t/p/w185/" + file + "#" + width,
                    BitmapFactory.decodeFile(new File(art, file).getPath()));
            }
            cast.put(person);
        }
        String url = Tmdb.INSTANCE.exploreUrl$app("movie/horizontal-dune", Map.of("append_to_response", "external_ids,credits,release_dates"));
        Http.INSTANCE.keep(url, null, new JSONObject().put("credits", new JSONObject().put("cast", cast)).toString());
    }

    private void ask() throws Exception {
        assertEquals(AiStage.IDLE, getField(ai, "mode"));
        press(KEYCODE_DPAD_UP);
        assertTrue(focus().performClick()); // Start Voice. Robolectric supplies the result below.
        advance(100);
        var speech = new Bundle();
        speech.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of(PROMPT)));
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(speech);
        until("AI results", () -> getField(ai, "mode") == AiStage.RESULTS);
        assertEquals(AiKind.AUTO, getField(ai, "searched"));
    }

    private String base() { return "http://127.0.0.1:" + server.getLocalPort(); }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket client = server.accept()) {
                client.setSoTimeout(3000);
                var reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                String requestLine = reader.readLine();
                if (requestLine == null) continue;
                String path = requestLine.split(" ")[1];
                for (String line; (line = reader.readLine()) != null && !line.isEmpty(); ) { }
                byte[] body = null;
                if (path.startsWith("/catalog/")) {
                    body = catalogPage(path).getBytes(StandardCharsets.UTF_8);
                } else if (art != null && path.matches("/[a-z0-9-]+[.]jpg")) {
                    Path file = Path.of(art, path.substring(1));
                    if (Files.isRegularFile(file)) body = Files.readAllBytes(file);
                }
                String status = body == null ? "404 Not Found" : "200 OK";
                var output = client.getOutputStream();
                output.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Length: "
                    + (body == null ? 0 : body.length) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                if (body != null) output.write(body);
            } catch (IOException ignored) {
                // A request may be cancelled by Back or fixture teardown.
            } catch (Exception e) {
                serverFailure = e;
                return;
            }
        }
    }

    private String catalogPage(String path) throws Exception {
        String type = path.split("/")[2];
        int offset = path.contains("&skip=") ? Integer.parseInt(path.split("&skip=")[1].split("[.]")[0]) : 0;
        reads.add(type + ":" + offset);
        var items = new JSONArray();
        if (pages == Pages.NOTHING) {
            // No title of either kind.
        } else if (type.equals("all") && pages != Pages.MIXED_SHORT) {
            sharedPage(items, offset);
        } else if (offset == 0 && type.equals("all")) {
            items.put(title("movie", 0)).put(title("series", 0)).put(title("movie", 1)).put(title("series", 1));
            for (int i = 2; i < MOVIES.size(); i++) items.put(title("movie", i));
            items.put(new JSONObject().put("id", "extra").put("type", "channel").put("name", "Unsupported type"));
        } else if (offset == 15 && type.equals("all")) {
            awaitLaterPage();
            items.put(title("movie", 0)); // Repeat; this still consumes a raw provider slot.
            for (int i = 2; i < SHOWS.size(); i++) items.put(title("series", i));
        } else if (offset == 0 && pages == Pages.TYPED_CATALOGS) {
            int count = type.equals("movie") ? MOVIES.size() : SHOWS.size();
            for (int i = 0; i < count; i++) items.put(title(type, i));
        }
        return new JSONObject().put("metas", items).toString();
    }

    private void sharedPage(JSONArray items, int offset) throws Exception {
        if (offset == 0) {
            for (int i = 0; i < MOVIES.size(); i++) items.put(title("movie", i));
            for (int i = 0; i < SHOWS.size(); i++) items.put(title("series", i));
        } else if (offset == SHARED_OFFSET) {
            awaitLaterPage();
            if (pages == Pages.NEWER_SHOWS_NEXT) {
                for (String name : LATE_SHOWS) items.put(laterTitle("series", name));
            } else {
                items.put(laterTitle("movie", "Whiplash"));
            }
        } else if (pages == Pages.MOVIES_ONLY_NEXT && offset == SHARED_OFFSET + 1) {
            items.put(laterTitle("series", LATE_SHOWS.get(0)));
        }
    }

    private void awaitLaterPage() throws InterruptedException {
        if (!laterPage.await(12, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out waiting to release fixture page");
    }

    private JSONObject laterTitle(String type, String name) throws Exception {
        return new JSONObject().put("id", "later-" + slug(name)).put("type", type).put("name", name).put("releaseInfo", "2025");
    }

    private JSONObject title(String type, int index) throws Exception {
        boolean film = type.equals("movie");
        String name = (film ? MOVIES : SHOWS).get(index);
        String id = name.equals(MOVIES.get(0)) ? "tmdb:horizontal-dune" : "local-" + index;
        var item = new JSONObject().put("id", id).put("type", type).put("name", name)
            .put("releaseInfo", (film ? MOVIE_YEARS : SHOW_YEARS)[index])
            .put("genres", new JSONArray().put(HORROR.contains(name) ? "Horror" : "Science Fiction"))
            .put("imdbRating", index == 0 ? "8.5" : "7.9")
            .put("runtime", film ? "166 min" : "52 min").put("certification", film ? "PG-13" : "TV-MA");
        if (name.equals(MOVIES.get(0))) item.put("description", "Paul Atreides unites with Chani and the Fremen to avenge his family. As war spreads across Arrakis, he must choose between the woman he loves and the fate of the universe.");
        if (art != null) item.put("poster", base() + "/p-" + slug(name) + ".jpg")
            .put("background", base() + "/b-" + slug(name) + ".jpg");
        return item;
    }

    private String slug(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private MediaCardView tile(String label) {
        View results = getField(activity, "results");
        ArrayList<View> found = new ArrayList<>();
        results.findViewsWithText(found, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return (MediaCardView) found.stream().filter(v -> v instanceof MediaCardView && !(v.getTag() instanceof Meta))
            .findFirst().orElseThrow(() -> new AssertionError("Missing " + label + " tile"));
    }

    private android.widget.HorizontalScrollView rail(View tile) {
        for (View v = tile; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v instanceof android.widget.HorizontalScrollView) return (android.widget.HorizontalScrollView) v;
        throw new AssertionError("Tile is outside a rail");
    }

    private List<MediaCardView> posters(String label) {
        ViewGroup strip = (ViewGroup) rail(tile(label)).getChildAt(0);
        assertSame(tile(label), strip.getChildAt(0));
        var cards = new ArrayList<MediaCardView>();
        for (int i = 1; i < strip.getChildCount(); i++) {
            View next = strip.getChildAt(i);
            if (next.getTag() instanceof Meta) cards.add((MediaCardView) next);
        }
        return cards;
    }

    private List<String> titles(String label) {
        var titles = new ArrayList<String>();
        for (MediaCardView card : posters(label)) {
            Meta item = (Meta) card.getTag();
            assertEquals(label.equals("Movies") ? "movie" : "series", item.getType());
            titles.add(item.getName());
        }
        return titles;
    }

    private void assertTileDimensions(String label) {
        MediaCardView tile = tile(label);
        MediaCardView poster = posters(label).get(0);
        assertEquals(poster.getWidthPx(), tile.getWidthPx());
        assertEquals(poster.getHeightPx(), tile.getHeightPx());
    }

    private void assertLargeMoviesCaptionAndCount() {
        var card = tile("Movies");
        var words = (ViewGroup) card.getChildAt(0);
        var caption = (TextView) words.getChildAt(0);
        var count = (TextView) words.getChildAt(1);
        View mark = card.getChildAt(1);
        assertEquals("MOVIES", caption.getText().toString());
        assertEquals("Large Movies caption fits on one line", 1, caption.getLineCount());
        assertEquals("Large Movies caption is whole", 0, caption.getLayout().getEllipsisCount(0));
        assertEquals("12", count.getText().toString());
        assertEquals(View.VISIBLE, mark.getVisibility());
        assertTrue("Large Movies count clears the red mark", words.getTop() + count.getBottom() <= mark.getTop());
    }

    private String focusedTitle() {
        assertTrue("Expected a poster: " + focus(), focus().getTag() instanceof Meta);
        return ((Meta) focus().getTag()).getName();
    }

    private Dialog dialog() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        return dialog != null && dialog.isShowing() ? dialog : null;
    }

    private View focus() {
        Dialog dialog = dialog();
        return (dialog == null ? activity.getWindow() : dialog.getWindow()).getDecorView().findFocus();
    }

    private String menuWords() {
        assertNotNull("Expected a chooser", dialog());
        assertTrue("Expected a focused menu row: " + focus(), focus() instanceof TextView);
        return ((TextView) focus()).getText().toString();
    }

    private void assertMenuFocus(String prefix) {
        String label = menuWords();
        assertTrue("Expected " + prefix + ", focused " + label, label.startsWith(prefix));
    }

    private void moveMenuDown(String words) {
        for (int i = 0; i < 10 && !menuWords().equals(words); i++) press(KEYCODE_DPAD_DOWN);
        assertEquals(words, menuWords());
    }

    private void ok() {
        // As in VoiceTest, invoke the focused view's click. Headless Decor can consume a centre key without clicking.
        assertTrue("Expected a clickable focus: " + focus(), focus().performClick());
        advance(300);
    }

    private void press(int code) {
        Dialog dialog = dialog();
        View focused = focus();
        boolean down = dispatch(dialog, new KeyEvent(ACTION_DOWN, code));
        dispatch(dialog, new KeyEvent(ACTION_UP, code));
        if (!down && focused != null) {
            // Like VoiceTest, emulate ViewRoot's focus search when Robolectric dispatch leaves an arrow unhandled.
            int direction = code == KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : code == KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT
                : code == KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : code == KEYCODE_DPAD_UP ? View.FOCUS_UP : 0;
            View next = direction == 0 ? null : focused.focusSearch(direction);
            if (next != null) next.requestFocus();
        }
        advance(300);
    }

    private boolean dispatch(Dialog dialog, KeyEvent event) {
        return dialog == null ? activity.dispatchKeyEvent(event) : dialog.dispatchKeyEvent(event);
    }

    private void advance(int ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    private void until(String message, BooleanSupplier ready) throws Exception {
        for (int i = 0; i < 150 && !ready.getAsBoolean(); i++) {
            Thread.sleep(20);
            advance(40);
        }
        assertTrue(message, ready.getAsBoolean());
        advance(100);
    }

    private void shot(String name) throws IOException {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        advance(120);
        View decor = activity.getWindow().getDecorView();
        Bitmap frame = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        decor.draw(canvas);
        Dialog dialog = dialog();
        if (dialog != null) {
            // Compose the chooser window over the activity, as VoiceTest does for headless Android.
            View popup = dialog.getWindow().getDecorView();
            var at = dialog.getWindow().getAttributes();
            canvas.drawColor(Math.round(at.dimAmount * 255) << 24);
            int x = (at.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.LEFT ? at.x : (frame.getWidth() - popup.getWidth()) / 2 + at.x;
            int y = (at.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP ? at.y : (frame.getHeight() - popup.getHeight()) / 2 + at.y;
            canvas.save();
            canvas.translate(x, y);
            popup.draw(canvas);
            canvas.restore();
        }
        Files.createDirectories(Path.of(dir));
        try (var out = Files.newOutputStream(Path.of(dir, name + ".png"))) {
            assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            frame.recycle();
        }
    }
}
