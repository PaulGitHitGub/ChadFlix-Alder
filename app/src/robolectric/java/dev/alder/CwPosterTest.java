package dev.alder;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import kotlin.jvm.functions.Function1;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

/**
 * Owner (.25): a Continue Watching card for a title opened from Ask AI showed Ask AI's poster with its ratings printed on. Only a
 * rated-poster address is swapped, for MetaHub's, and the saved one stays the card's fallback; every other picture is left alone.
 * Fixture titles and pictures only. Ask AI's own hand-offs are in [VoiceTest.askAiHandsOnThePlainPoster].
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CwPosterTest {
    private static final String NORMAL = "https://images.metahub.space/poster/small/tt0000001/img";
    // A rated wrapper whose query carries a TMDB address: matched from its start, so it's still rated.
    private static final String RATED = "https://api.ratingposterdb.com/k/imdb/poster-default/tt0000002.jpg?fallback=https://image.tmdb.org/t/p/w342/a.jpg";
    private static final String PLAIN = "https://images.metahub.space/poster/small/tt0000002/img";
    private static final String LETTERBOXD = "https://a.ltrbxd.com/resized/film-poster/3/tt0000003-0-230-0-345-crop.jpg";
    private static final String CUSTOM = "https://art.example.org/tt0000004.jpg?src=https://api.ratingposterdb.com/k/imdb/poster-default/tt0000004.jpg";

    private final Context app = RuntimeEnvironment.getApplication();

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
    }

    private static JSONObject entry(String id, String name, String poster) throws Exception {
        JSONObject e = Library.INSTANCE.newItem(id, "movie", name, poster);
        e.getJSONObject("state").put("timeOffset", 1_000_000L).put("duration", 6_000_000L).put("video_id", id);
        return e;
    }

    private MainActivity home() {
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alice", 0, "fixture", null));
        setField(home, "header", new android.widget.FrameLayout(home)); // the top bar, which row() asks about focus
        return home;
    }

    private static Object item(MainActivity home, JSONObject entry) {
        return callInstanceMethod(home, "libraryItem", ClassParameter.from(JSONObject.class, entry));
    }

    @Test public void onlyRatedPostersGiveWayAndNothingSavedChanges() throws Exception {
        MainActivity home = home();
        List<JSONObject> entries = List.of(entry("tt0000001", "Normal", NORMAL), entry("tt0000002", "Asked", RATED),
            entry("tt0000003", "Liked From Letterboxd", LETTERBOXD), entry("tt0000004", "Custom Art", CUSTOM),
            entry("ttlocal:42", "Add-on Only", RATED), entry("kitsu:1", "Anime", RATED), entry("tt0000006", "No Poster", null));
        List<String> before = new ArrayList<>();
        for (JSONObject e : entries) before.add(e.toString());
        List<Object> items = new ArrayList<>();
        for (JSONObject e : entries) items.add(item(home, e));
        for (int i = 0; i < entries.size(); i++) assertEquals("saved entry " + i + " untouched", before.get(i), entries.get(i).toString());

        // posterhd: a title saved without a poster gets MetaHub's for its IMDb id (Library.newItem), not the 16:9 art.
        String[] shown = {NORMAL, PLAIN, LETTERBOXD, CUSTOM, RATED, RATED, "https://images.metahub.space/poster/small/tt0000006/img"};
        String[] fallback = {null, RATED, null, null, null, null, null};
        for (int i = 0; i < shown.length; i++) {
            assertEquals("poster " + i, shown[i], getField(items.get(i), "poster"));
            assertEquals("fallback " + i, fallback[i], getField(items.get(i), "posterFallback"));
        }
        // Everything else on the swapped card matches the normal one.
        for (String field : new String[] {"showRowRating", "progress", "timeLeft", "leftMs", "resume", "resumeAt", "finished"})
            assertEquals(field, (Object) getField(items.get(0), field), getField(items.get(1), field));
    }

    @Test public void continueWatchingCardsDrawThePlainPosterAndFallBack() throws Exception {
        MainActivity home = home();
        List<Object> items = List.of(item(home, entry("tt0000001", "Normal", NORMAL)), item(home, entry("tt0000002", "Asked", RATED)),
            item(home, entry("tt0000003", "Liked From Letterboxd", LETTERBOXD)));
        List<MediaCardView> cards = continueRow(home, items);
        assertEquals(List.of(NORMAL, PLAIN, LETTERBOXD), List.of(cards.get(0).getPosterUrl(), cards.get(1).getPosterUrl(), cards.get(2).getPosterUrl()));
        assertNull(cards.get(0).getPosterFallback());
        assertEquals(RATED, cards.get(1).getPosterFallback());
        assertNull(cards.get(2).getPosterFallback());

        Bitmap plain = poster(0xFF2E4A62, "ASKED", false), rated = poster(0xFF2E4A62, "ASKED", true);
        Map<String, Bitmap> pictures = Map.of(NORMAL, poster(0xFF5A3A2A, "NORMAL", false), PLAIN, plain, RATED, rated,
            LETTERBOXD, poster(0xFF3F5A3A, "LETTERBOXD", false));
        show(cards, pictures);
        assertSame(plain, shown(cards.get(1)));
        // A Letterboxd picture is asked for under its own address, as before: a warm copy is used, nothing new is fetched.
        assertSame(pictures.get(LETTERBOXD), shown(cards.get(2)));

        // .25 drew the saved address as it was: the same cards with it, for the before picture.
        List<MediaCardView> old = continueRow(home, items);
        for (MediaCardView c : old) if (c.getPosterFallback() != null) { c.setPosterUrl(c.getPosterFallback()); c.setPosterFallback(null); }
        show(old, pictures);
        assertSame(rated, shown(old.get(1)));

        // MetaHub without that poster: the card falls back to the saved picture instead of showing only the name.
        List<MediaCardView> missing = continueRow(home, items);
        failInFlight(PLAIN, missing.get(1));
        show(missing, Map.of(NORMAL, pictures.get(NORMAL), RATED, rated, LETTERBOXD, pictures.get(LETTERBOXD)));
        for (int i = 0; i < 100 && shown(missing.get(1)) == null; i++) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle(); }
        assertSame(rated, shown(missing.get(1)));

        String dir = System.getProperty("voiceFrames");
        if (dir != null) {
            File out = new File(dir);
            out.mkdirs();
            save(new File(out, "cw-before.png"), frame(old, "Before (.25): the Ask AI title shows Ask AI's rated poster"));
            save(new File(out, "cw-after.png"), frame(cards, "After: the plain poster; the Letterboxd picture is left as it was"));
            save(new File(out, "cw-fallback.png"), frame(missing, "After, MetaHub without that poster: the saved one shows"));
        }
    }

    /**
     * Fix 3 (Astra, Fable's NIT): Watch Next hands the saved poster on, as .25 did, so a watchlist add from the title it opens keeps
     * the working one; the launcher draws MetaHub's backdrop for an IMDb title, never the rated poster.
     */
    @Test public void watchNextHandsOnTheSavedPoster() throws Exception {
        List<ContentValues> rows = new ArrayList<>();
        ContentProvider provider = new ContentProvider() {
            @Override public boolean onCreate() { return true; }
            @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
            @Override public String getType(Uri u) { return null; }
            @Override public Uri insert(Uri u, ContentValues v) { rows.add(v); return Uri.withAppendedPath(u, String.valueOf(rows.size())); }
            @Override public int delete(Uri u, String s, String[] a) { return 0; }
            @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
        };
        ShadowContentResolver.registerProviderInternal(TvContract.AUTHORITY, provider);
        Map<String, List<Addon>> addons = getField(Stremio.INSTANCE, "addonsCache");
        addons.put("fixture", List.of());
        Profile me = Profiles.INSTANCE.active(app);
        assertEquals("fixture", me.getAuthKey());
        // sync returns a Result, so Kotlin gives it a mangled name: the 4-argument one.
        java.lang.reflect.Method sync = java.util.Arrays.stream(WatchNext.class.getDeclaredMethods())
            .filter(m -> m.getName().startsWith("sync-") && m.getParameterCount() == 4).findFirst().orElseThrow();
        sync.invoke(WatchNext.INSTANCE, app, "fixture", List.of(entry("tt0000002", "Asked", RATED), entry("tt0000003", "Liked", LETTERBOXD)), false);
        assertEquals(2, rows.size());
        Intent asked = Intent.parseUri(rows.get(0).getAsString(TvContract.WatchNextPrograms.COLUMN_INTENT_URI), Intent.URI_INTENT_SCHEME);
        Intent liked = Intent.parseUri(rows.get(1).getAsString(TvContract.WatchNextPrograms.COLUMN_INTENT_URI), Intent.URI_INTENT_SCHEME);
        assertEquals(Images.INSTANCE.sharp(RATED), asked.getStringExtra("poster"));
        assertEquals(Images.INSTANCE.sharp(LETTERBOXD), liked.getStringExtra("poster"));
        String art = rows.get(0).getAsString(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI);
        assertTrue(art, art.startsWith("https://images.metahub.space/background/") && art.contains("/tt0000002/"));
        assertEquals(TvContract.WatchNextPrograms.ASPECT_RATIO_16_9,
            (int) rows.get(0).getAsInteger(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO));
    }

    /** Fable's NIT: a named watchlist's page and its cover draw a rated poster plain, with the saved one behind it. */
    @Test public void watchlistPageAndCoverDrawPlainWithTheSavedBehind() throws Exception {
        WatchTitle asked = new WatchTitle("tt0000002", "movie", "Asked", RATED, null, null, null, List.of(), null, null, null, null);
        WatchTitle liked = new WatchTitle("tt0000003", "movie", "Liked", LETTERBOXD, null, null, null, List.of(), null, null, null, null);
        MainActivity home = home();
        MediaCardView cover = continueRow(home, List.of(item(home, entry("tt0000001", "Normal", NORMAL)))).get(0);
        cover.showWatchlist(new Watchlist("Fixture", List.of(asked, liked)), "2 Titles", null, null);
        List<?> pictures = getField(cover, "watchlistPictures");
        assertEquals(PLAIN, getField(pictures.get(0), "url"));
        assertEquals(RATED, getField(pictures.get(0), "fallback"));
        assertEquals(LETTERBOXD, getField(pictures.get(1), "url"));
        assertNull(getField(pictures.get(1), "fallback"));

        Watchlists store = Settings.INSTANCE.watchlists$app(app);
        assertTrue(store.create("Fixture", asked));
        store.toggle("Fixture", liked);
        var page = Robolectric.buildActivity(LetterboxdListActivity.class,
            new Intent(app, LetterboxdListActivity.class).putExtra(LetterboxdListActivity.WATCHLIST, "Fixture")).setup();
        try {
            List<MediaCardView> cards = new ArrayList<>();
            for (int i = 0; i < 100 && cards.size() < 2; i++) {
                Thread.sleep(20);
                shadowOf(Looper.getMainLooper()).idle();
                cards = getField(page.get(), "catalogueCards");
            }
            assertEquals(2, cards.size());
            MediaCardView first = cards.stream().filter(c -> ((Meta) c.getTag()).getId().equals("tt0000002")).findFirst().orElseThrow();
            MediaCardView second = cards.stream().filter(c -> ((Meta) c.getTag()).getId().equals("tt0000003")).findFirst().orElseThrow();
            assertEquals(PLAIN, first.getPosterUrl());
            assertEquals(RATED, first.getPosterFallback());
            assertEquals(LETTERBOXD, second.getPosterUrl());
            assertNull(second.getPosterFallback());
            assertEquals(RATED, store.all().get(0).getItems().get(0).getPoster()); // nothing saved is changed
        } finally {
            page.pause().stop().destroy();
        }
    }

    /**
     * Astra's re-check: once MetaHub's poster is found missing (a 404 marks it, Images.kt), it isn't asked for again this session:
     * a card loaded again goes straight to the saved picture, a prefetch does nothing, and Home's next build shows the saved one.
     */
    @Test public void aMissingPlainPosterIsNotAskedForAgain() throws Exception {
        java.util.Set<String> gone = getField(Images.INSTANCE, "gone");
        java.util.concurrent.ThreadPoolExecutor pool = getField(Images.INSTANCE, "pool"), ahead = getField(Images.INSTANCE, "aheadPool");
        MainActivity home = home();
        Bitmap rated = poster(0xFF2E4A62, "ASKED", true);
        try {
            List<MediaCardView> cards = continueRow(home, List.of(item(home, entry("tt0000002", "Asked", RATED))));
            MediaCardView card = cards.get(0);
            assertEquals(PLAIN, card.getPosterUrl());
            gone.add(PLAIN);
            long asked = pool.getTaskCount(), ahead0 = ahead.getTaskCount();
            show(cards, Map.of(RATED, rated));
            assertSame(rated, shown(card)); // straight from memory: no request for MetaHub's
            card.unload();
            card.load(null);
            shadowOf(Looper.getMainLooper()).idle();
            assertSame(rated, shown(card));
            Images.INSTANCE.prefetch(PLAIN, card.getWidthPx(), false, null, false, null);
            assertEquals(asked, pool.getTaskCount());
            assertEquals(ahead0, ahead.getTaskCount());
            Object again = item(home, entry("tt0000002", "Asked", RATED));
            assertEquals(RATED, getField(again, "poster"));
            assertNull(getField(again, "posterFallback"));
            // Fix 3 (Astra): a copy already in memory at this size still shows; only asking again is skipped.
            Bitmap plain = poster(0xFF2E4A62, "PLAIN", false);
            card.unload();
            show(cards, Map.of(PLAIN, plain, RATED, rated));
            assertSame(plain, shown(card));
        } finally {
            gone.remove(PLAIN);
        }
    }

    /**
     * posterhd (owner, .26): two Continue Watching cards showed the title's 16:9 art, decoded at the poster's width and stretched
     * about 2.9x, because their saved poster was empty or failed. MetaHub's poster now comes first; the art only when it fails too.
     */
    private static final String SAVED7 = "https://image.tmdb.org/t/p/w342/gone7.jpg";
    private static final String PLAIN7 = "https://images.metahub.space/poster/small/tt0000007/img";
    private static final String ART7 = "https://images.metahub.space/background/large/tt0000007/img";

    @Test public void aTitleSavedWithoutAPosterKeepsMetaHubs() throws Exception {
        assertEquals(PLAIN7, Library.INSTANCE.newItem("tt0000007:1:2", "series", "Seven", null).getString("poster"));
        assertEquals(PLAIN7, Library.INSTANCE.newItem("tt0000007", "movie", "Seven", " ").getString("poster"));
        assertEquals(SAVED7, Library.INSTANCE.newItem("tt0000007", "movie", "Seven", SAVED7).getString("poster"));
        assertEquals("", Library.INSTANCE.newItem("kitsu:1", "movie", "Anime", null).getString("poster"));
    }

    @Test public void anEmptySavedPosterShowsMetaHubsNotTheArt() throws Exception {
        MainActivity home = home();
        JSONObject e = entry("tt0000007", "Seven", SAVED7).put("poster", ""); // saved by a build before this one
        Object item = item(home, e);
        assertEquals(PLAIN7, getField(item, "poster"));
        assertNull(getField(item, "posterFallback"));
        MediaCardView card = continueRow(home, List.of(item)).get(0);
        card.setArtUrl(ART7);
        Bitmap plain = poster(0xFF2E4A62, "SEVEN", false);
        show(List.of(card), Map.of(PLAIN7, plain, ART7, poster(0xFF101040, "ART", false)));
        assertSame(plain, shown(card));
        assertEquals("", e.getString("poster")); // nothing saved is changed
    }

    @Test public void aFailingSavedPosterShowsMetaHubsThenTheArt() throws Exception {
        java.util.Set<String> gone = getField(Images.INSTANCE, "gone");
        MainActivity home = home();
        Object item = item(home, entry("tt0000007", "Seven", SAVED7));
        assertEquals(SAVED7, getField(item, "poster"));
        assertEquals(PLAIN7, getField(item, "posterBackup"));
        Bitmap plain = poster(0xFF2E4A62, "SEVEN", false), art = poster(0xFF101040, "ART", false);

        // The saved poster fails: MetaHub's shows, without the name drawn over it.
        MediaCardView failing = continueRow(home, List.of(item)).get(0);
        failing.setArtUrl(ART7);
        failInFlight(SAVED7, failing);
        show(List.of(failing), Map.of(PLAIN7, plain, ART7, art));
        for (int i = 0; i < 100 && shown(failing) == null; i++) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle(); }
        assertSame(plain, shown(failing));
        kotlin.Lazy<View> name = getField(failing, "nameMade");
        if (name.isInitialized()) assertNotEquals(View.VISIBLE, name.getValue().getVisibility());
        ((Map<?, ?>) getField(Images.INSTANCE, "inFlight")).clear();

        try {
            // Found missing earlier this session (the 'gone' set holds that address only): MetaHub's at once, no request.
            gone.add(SAVED7);
            MediaCardView known = continueRow(home, List.of(item)).get(0);
            known.setArtUrl(ART7);
            show(List.of(known), Map.of(PLAIN7, plain, ART7, art));
            assertSame(plain, shown(known));
            assertFalse(gone.contains(PLAIN7));

            // MetaHub's fails too: only then the art.
            MediaCardView both = continueRow(home, List.of(item)).get(0);
            both.setArtUrl(ART7);
            failInFlight(PLAIN7, both);
            show(List.of(both), Map.of(ART7, art));
            for (int i = 0; i < 100 && shown(both) == null; i++) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle(); }
            assertSame(art, shown(both));
        } finally {
            gone.remove(SAVED7);
            ((Map<?, ?>) getField(Images.INSTANCE, "inFlight")).clear();
        }
    }

    /**
     * Fable's MUST: a Continue Watching card starts with no art. Its empty saved poster gives MetaHub's, MetaHub has none, so
     * the card asks for the title's details; when the art arrives the card shows it (before the fix it stayed on the name).
     */
    @Test public void noArtYetAndMetaHubMissingAsksForTheArtAndShowsIt() throws Exception {
        MainActivity home = home();
        Object item = item(home, entry("tt0000007", "Seven", SAVED7).put("poster", ""));
        MediaCardView card = continueRow(home, List.of(item)).get(0);
        assertNull(card.getArtUrl());
        int[] asked = {0};
        card.setOnRequestMeta(() -> { asked[0]++; return kotlin.Unit.INSTANCE; });
        Bitmap art = poster(0xFF101040, "ART", false);
        try {
            failInFlight(PLAIN7, card);
            show(List.of(card), Map.of(ART7, art));
            for (int i = 0; i < 100 && asked[0] == 0; i++) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle(); }
            assertNull(shown(card));
            assertTrue("the card asks for its details", asked[0] > 0);
            // The details came with the art (Home's onFill -> refresh): the card loads again and shows it.
            card.refresh(PLAIN7, ART7, card.getSettled(), false, false);
            for (int i = 0; i < 100 && shown(card) == null; i++) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle(); }
            assertSame(art, shown(card));
        } finally {
            ((Map<?, ?>) getField(Images.INSTANCE, "inFlight")).clear();
        }
    }

    /**
     * Fable's re-check R1: the poster fails, the details bring no art. Scrolling past the card (Home's loadRest calls load()
     * on every card in the window) neither asks for the failed poster again nor blinks the card's name off.
     */
    @Test public void aFailedPosterWithNoArtIsNotAskedForAgainWhenScrolledPast() throws Exception {
        java.util.concurrent.ThreadPoolExecutor pool = getField(Images.INSTANCE, "pool"), joiners = getField(Images.INSTANCE, "joiners");
        MainActivity home = home();
        MediaCardView card = continueRow(home, List.of(item(home, entry("tt0000007", "Seven", SAVED7).put("poster", "")))).get(0);
        int[] asked = {0};
        card.setOnRequestMeta(() -> { asked[0]++; return kotlin.Unit.INSTANCE; }); // the details come back with no art
        try {
            failInFlight(PLAIN7, card);
            show(List.of(card), Map.of());
            for (int i = 0; i < 100 && asked[0] == 0; i++) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle(); }
            assertEquals(1, asked[0]);
            assertNull(shown(card));
            View face = getField(card, "face");
            assertEquals(1f, face.getAlpha(), 0f); // its name shows
            long cardJobs = pool.getTaskCount(), joined = joiners.getTaskCount();
            for (int pass = 0; pass < 2; pass++) { // scrolled past, there and back
                card.load(null);
                assertEquals("no blink on pass " + pass, 1f, face.getAlpha(), 0f);
                shadowOf(Looper.getMainLooper()).idle();
            }
            assertEquals(cardJobs, pool.getTaskCount());
            assertEquals(joined, joiners.getTaskCount());
            assertEquals(1, asked[0]);
        } finally {
            ((Map<?, ?>) getField(Images.INSTANCE, "inFlight")).clear();
        }
    }

    /** Fable's SHOULD: a saved poster that loads never asks MetaHub for its copy. */
    @Test public void aGoodSavedPosterNeverAsksMetaHub() throws Exception {
        java.util.concurrent.ThreadPoolExecutor pool = getField(Images.INSTANCE, "pool"), ahead = getField(Images.INSTANCE, "aheadPool");
        MainActivity home = home();
        Object item = item(home, entry("tt0000007", "Seven", SAVED7));
        MediaCardView card = continueRow(home, List.of(item)).get(0);
        assertEquals(PLAIN7, card.getPosterBackup());
        Bitmap saved = poster(0xFF2E4A62, "SEVEN", false);
        long asked = pool.getTaskCount(), ahead0 = ahead.getTaskCount();
        show(List.of(card), Map.of(SAVED7, saved));
        assertSame(saved, shown(card));
        assertTrue(card.prefetch(() -> true) == false); // already in memory: nothing asked for ahead
        assertEquals(asked, pool.getTaskCount());
        assertEquals(ahead0, ahead.getTaskCount());
        Map<String, ?> inFlight = getField(Images.INSTANCE, "inFlight");
        for (String k : inFlight.keySet()) assertFalse(k, k.startsWith(PLAIN7));
    }

    // ---------- helpers ----------

    /** Home's Continue Watching row for [items], built by Home's own row and card code. */
    private static List<MediaCardView> continueRow(MainActivity home, List<Object> items) {
        Object row = callInstanceMethod(home, "row", ClassParameter.from(String.class, "Continue Watching"),
            ClassParameter.from(List.class, items), ClassParameter.from(Function1.class, null), ClassParameter.from(boolean.class, false),
            ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, true), ClassParameter.from(String.class, null),
            ClassParameter.from(String.class, null), ClassParameter.from(String.class, null));
        // Home's follow-up work for a live page (image window, next row, focus) needs its whole screen: not part of this check.
        ((android.os.Handler) getField(home, "main")).removeCallbacksAndMessages(null);
        return new ArrayList<>(callInstanceMethod(row, "getCards"));
    }

    private static String key(MediaCardView card, String url) {
        Object look = callInstanceMethod(card, "getPictureLook");
        int width = ART7.equals(url) ? Math.max(card.getWidthPx(), Math.min(1000, (card.getHeightPx() * 16 + 8) / 9)) : card.getWidthPx();
        return callInstanceMethod(Images.INSTANCE, "key", ClassParameter.from(String.class, url),
            ClassParameter.from(int.class, width), ClassParameter.from(Images.Look.class, look), ClassParameter.from(boolean.class, false));
    }

    /** Puts [pictures] in the image memory as if already downloaded, then lays out and loads each card. */
    private static void show(List<MediaCardView> cards, Map<String, Bitmap> pictures) {
        LruCache<String, Bitmap> memory = getField(Images.INSTANCE, "cards");
        memory.evictAll();
        for (MediaCardView card : cards) {
            pictures.forEach((url, b) -> memory.put(key(card, url), b));
            card.measure(View.MeasureSpec.makeMeasureSpec(card.getWidthPx(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(card.getHeightPx(), View.MeasureSpec.EXACTLY));
            card.layout(0, 0, card.getWidthPx(), card.getHeightPx());
            card.load(null);
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** MetaHub answering without a picture for [url]: the loader's own in-flight answer, finished empty. */
    private static void failInFlight(String url, MediaCardView card) {
        Map<String, FutureTask<Bitmap>> inFlight = getField(Images.INSTANCE, "inFlight");
        FutureTask<Bitmap> none = new FutureTask<>(() -> null);
        none.run();
        inFlight.put(key(card, url), none);
    }

    private static Bitmap shown(MediaCardView card) {
        ImageView image = getField(card, "image");
        return image.getDrawable() instanceof BitmapDrawable ? ((BitmapDrawable) image.getDrawable()).getBitmap() : null;
    }

    /** A fixture poster: a plain fill and a name, and with [rated] a strip of ratings along its foot, as Ask AI's has. */
    private static Bitmap poster(int fill, String name, boolean rated) {
        Bitmap b = Bitmap.createBitmap(304, 496, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, 496, fill, Color.BLACK, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 304, 496, p);
        p.setShader(null);
        p.setColor(Color.WHITE);
        p.setTextSize(name.length() > 8 ? 30f : 40f);
        p.setFakeBoldText(true);
        c.drawText(name, (304 - p.measureText(name)) / 2, 300, p);
        if (rated) {
            p.setColor(0xCC000000);
            c.drawRect(0, 440, 304, 496, p);
            p.setColor(Color.WHITE);
            p.setTextSize(22f);
            c.drawText("IMDb 6.6   RT 89%   MC 78", 18, 476, p);
        }
        return b;
    }

    private static Bitmap frame(List<MediaCardView> row, String label) {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF101010);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextSize(44f);
        p.setFakeBoldText(true);
        c.drawText("Continue Watching", 88, 210, p);
        p.setTextSize(24f);
        p.setFakeBoldText(false);
        p.setColor(0xFF9A9A9A);
        c.drawText(label, 88, 1000, p);
        int x = 88;
        for (MediaCardView card : row) {
            c.save();
            c.translate(x, 260);
            card.draw(c);
            c.restore();
            x += card.getWidth() + 20;
        }
        return b;
    }

    private static void save(File file, Bitmap b) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
