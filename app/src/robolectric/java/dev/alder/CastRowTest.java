package dev.alder;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static android.view.KeyEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;

/**
 * The one cast row of every results page: four places of one size and spacing, round faces, nothing drawn behind them.
 * The list and watchlist pages are here; Search and Ask AI use [assertRow] from VoiceTest, which has their fixtures.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CastRowTest {
    static final List<String> CAST = List.of("Timothée Chalamet", "Zendaya", "Rebecca Ferguson", "Josh Brolin", "Dave Bautista");
    private static final List<String> SURNAMES = List.of("Benedict Cumberbatch", "Matthew McConaughey", "Christopher Nolan",
        "Scarlett Johansson");
    private static final List<String> PARTS = List.of("Helena Bonham Carter", "Jean-Claude Van Damme",
        "Rosie Huntington-Whiteley", "Zendaya");
    private final String art = System.getProperty("voiceArt");
    private final Application app = RuntimeEnvironment.getApplication();
    private ServerSocket server;
    private ActivityController<LetterboxdListActivity> controller;
    private LetterboxdListActivity activity;

    @Before public void fixture() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "answers"));
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        new Thread(() -> {
            while (!server.isClosed()) try (Socket client = server.accept()) {
                client.setSoTimeout(3000);
                var reader = new java.io.BufferedReader(new java.io.InputStreamReader(client.getInputStream()));
                String path = reader.readLine().split(" ")[1];
                while (!reader.readLine().isEmpty()) {}
                File file = art == null ? null : new File(art, path.substring(path.lastIndexOf('/') + 1));
                byte[] data = file != null && file.isFile() ? Files.readAllBytes(file.toPath()) : new byte[0];
                OutputStream out = client.getOutputStream();
                out.write(("HTTP/1.1 " + (data.length == 0 ? "404 Not Found" : "200 OK") + "\r\nConnection: close\r\nContent-Length: "
                    + data.length + "\r\n\r\n").getBytes());
                out.write(data);
            } catch (Exception e) { /* A cancelled request can close first. */ }
        }).start();
        seed(art, "movie", "fixture0", CAST, 4);
        seed(art, "movie", "fixture1", List.of("Amy Adams"), 0);
        seed(art, "movie", "fixture2", SURNAMES, 0);
        seed(art, "movie", "fixture3", PARTS, 0);
    }

    @After public void close() throws Exception {
        if (controller != null) controller.pause().stop().destroy();
        server.close();
    }

    // ---------- shared with VoiceTest ----------

    /** TMDb's saved answer for a title: its cast, the first [photos] with a picture (the sample art when it's here). */
    static void seed(String art, String media, String id, List<String> names, int photos) throws Exception {
        var cast = new JSONArray();
        android.util.LruCache<String, Bitmap> cache = getStaticField(Images.class, "cards");
        for (int i = 0; i < names.size(); i++) {
            var person = new JSONObject().put("name", names.get(i));
            String file = "dune2-c" + i + ".jpg";
            if (i < photos && art != null && new File(art, file).isFile()) {
                person.put("profile_path", "/" + file);
                // 44 dp at Normal and at app Large.
                for (int px : new int[]{88, 101}) cache.put("https://image.tmdb.org/t/p/w185/" + file + "#" + px,
                    BitmapFactory.decodeFile(new File(art, file).getPath()));
            }
            cast.put(person);
        }
        String url = getStaticField(Tmdb.class, "BASE") + "/" + media + "/" + id + "?language=" + Locale.getDefault().toLanguageTag()
            + "&api_key=" + getStaticField(Tmdb.class, "KEY") + "&append_to_response=external_ids%2Ccredits%2C"
            + (media.equals("movie") ? "release_dates" : "content_ratings");
        Http.INSTANCE.keep(url, null, new JSONObject().put("credits", new JSONObject().put("cast", cast)).toString());
    }

    static float scale(View view) {
        float scale = 1;
        for (Object v = view; v instanceof View; v = ((View) v).getParent()) scale *= ((View) v).getScaleX();
        return scale;
    }

    /** Where [view] is on the 1920 × 1080 screen, whatever the hero is drawn back down by. */
    static RectF onScreen(View view) {
        int[] xy = new int[2];
        view.getLocationOnScreen(xy);
        float scale = scale(view);
        return new RectF(xy[0], xy[1], xy[0] + view.getWidth() * scale, xy[1] + view.getHeight() * scale);
    }

    private static void near(String what, float expected, float actual, float tolerance) {
        assertEquals(what, expected, actual, tolerance);
    }

    /** Four 128 × 168 px places, 16 px apart from x 72, with [names] in the first ones; [top] is the row's screen y. */
    static void assertRow(LinearLayout faces, float top, List<String> names, boolean large) {
        float t = large ? 3 : 0.5f;
        assertEquals(View.VISIBLE, faces.getVisibility());
        assertEquals(4, faces.getChildCount());
        for (int i = 0; i < 4; i++) {
            LinearLayout card = (LinearLayout) faces.getChildAt(i);
            assertEquals("card " + i, i < names.size() ? View.VISIBLE : View.INVISIBLE, card.getVisibility());
            assertFalse(card.isFocusable());
            RectF at = onScreen(card);
            near("left " + i, 72 + i * 144, at.left, t);
            near("top " + i, top, at.top, t);
            near("width " + i, 128, at.width(), t);
            near("height " + i, 168, at.height(), t);
            View face = card.getChildAt(0);
            assertTrue(face instanceof FaceView);
            assertFalse(face.isFocusable());
            assertTrue(face.getClipToOutline());
            assertEquals(GradientDrawable.OVAL, ((GradientDrawable) face.getBackground()).getShape());
            RectF portrait = onScreen(face);
            near("face x " + i, at.left + 20, portrait.left, t);
            near("face y " + i, at.top + 12, portrait.top, t);
            near("face width " + i, 88, portrait.width(), t);
            near("face height " + i, 88, portrait.height(), t);
            TextView name = (TextView) card.getChildAt(1);
            assertFalse(name.isFocusable());
            near("name y " + i, at.top + 112, onScreen(name).top, t);
            near("name x " + i, at.left, onScreen(name).left, t);
            near("name width " + i, 128, onScreen(name).width(), t);
            near("name size " + i, 22, name.getTextSize() * scale(name), 0.5f);
            assertEquals(2, name.getMaxLines());
            assertEquals(TextUtils.TruncateAt.END, name.getEllipsize());
            if (i < names.size()) {
                assertEquals(names.get(i), name.getContentDescription().toString());
                assertWholeWords(name);
                assertBothLinesShow(card);
            }
            assertNull("no card or border behind a cast member", card.getBackground());
            assertNull(card.getForeground());
        }
        assertNamesApart(faces);
    }

    /** A second line starts a word: after a space, a hyphen, or a word that was cut. */
    static void assertWholeWords(TextView name) {
        android.text.Layout layout = name.getLayout();
        CharSequence shown = layout.getText();
        for (int line = 1; line < Math.min(2, layout.getLineCount()); line++) {
            char before = shown.charAt(layout.getLineStart(line) - 1);
            assertTrue("a break inside a word: " + name.getText(), before == ' ' || before == '-' || before == '\u2026');
        }
    }

    /** Both of a name's lines are whole inside its 84 dp place. */
    static void assertBothLinesShow(LinearLayout card) {
        TextView name = (TextView) card.getChildAt(1);
        assertTrue("second line cut off: " + name.getHeight() + " of " + name.getLayout().getHeight(),
            name.getHeight() >= 2 * name.getLineHeight());
        assertTrue("name leaves its place: " + name.getBottom() + " of " + card.getHeight(), name.getBottom() <= card.getHeight());
    }

    /** No name's ink comes within 6 dp of its neighbour's. */
    static void assertNamesApart(LinearLayout faces) {
        float end = -Float.MAX_VALUE;
        for (int i = 0; i < faces.getChildCount(); i++) {
            LinearLayout card = (LinearLayout) faces.getChildAt(i);
            if (card.getVisibility() != View.VISIBLE) continue;
            TextView name = (TextView) card.getChildAt(1);
            android.text.Layout layout = name.getLayout();
            float start = Float.MAX_VALUE, last = -Float.MAX_VALUE, x = onScreen(name).left, scale = scale(name);
            for (int line = 0; line < Math.min(2, layout.getLineCount()); line++) {
                start = Math.min(start, x + layout.getLineLeft(line) * scale);
                last = Math.max(last, x + layout.getLineRight(line) * scale);
            }
            assertTrue("names " + (i - 1) + " and " + i + ": " + (start - end), start - end >= 12);
            end = last;
        }
    }

    /** The two lines a name is drawn as. */
    static List<String> lines(LinearLayout faces, int i) {
        android.text.Layout layout = ((TextView) ((LinearLayout) faces.getChildAt(i)).getChildAt(1)).getLayout();
        var lines = new ArrayList<String>();
        for (int line = 0; line < Math.min(2, layout.getLineCount()); line++) {
            int cut = layout.getEllipsisCount(line), from = layout.getLineStart(line);
            String words = layout.getText().subSequence(from, cut > 0 ? from + layout.getEllipsisStart(line) : layout.getLineEnd(line)).toString();
            lines.add((cut > 0 ? words + "\u2026" : words).replace("\uFEFF", "").trim());
        }
        return lines;
    }

    static MediaCardView firstPoster(View root) {
        if (root instanceof MediaCardView) return (MediaCardView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            MediaCardView found = firstPoster(((ViewGroup) root).getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /** The row's gaps: [beside] px to the block of buttons, ending [above] px over the row's foot; 24 px to the posters. */
    static void assertAround(Activity page, LinearLayout faces, float beside, float above, boolean large) {
        float t = large ? 3 : 0.5f;
        Object sort = getField(page, "sortButton");
        View block = (View) ((View) getField(sort, "view")).getParent();
        RectF last = onScreen(faces.getChildAt(3));
        near("row to buttons", beside, onScreen(block).left - last.right, t);
        near("buttons' foot", above, last.bottom - onScreen(block).bottom, t);
        View results = getField(page, "results");
        near("row to posters", 24, onScreen(firstPoster(results)).top - last.bottom, t);
    }

    /** Pictures only: the offline renderer ignores the faces' oval clip, so paint each portrait with production's circle. */
    static void circles(LinearLayout faces) {
        for (int i = 0; i < faces.getChildCount(); i++) {
            ImageView face = (ImageView) ((LinearLayout) faces.getChildAt(i)).getChildAt(0);
            if (!(face.getDrawable() instanceof BitmapDrawable) || face.getWidth() == 0) continue;
            Bitmap copy = ((BitmapDrawable) face.getDrawable()).getBitmap().copy(Bitmap.Config.ARGB_8888, false);
            face.setImageBitmap(FaceView.Companion.circle$app(copy, face.getWidth()).copy(Bitmap.Config.ARGB_8888, false));
        }
    }

    static void shoot(Activity page, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        circles(getField(page, "infoFaces"));
        Bitmap frame = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        page.getWindow().getDecorView().draw(new Canvas(frame));
        try (var out = new FileOutputStream(new File(dir, name + ".png"))) {
            frame.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    // ---------- the list and watchlist pages ----------

    private void advance(int ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    private void until(BooleanSupplier ready) throws Exception {
        for (int i = 0; i < 200 && !ready.getAsBoolean(); i++) { Thread.sleep(20); advance(40); }
        assertTrue(ready.getAsBoolean());
        advance(600);
        if (art != null) { Thread.sleep(700); advance(2500); }
    }

    private static final String PLOT = "Follow the mythic journey of Paul Atreides as he unites with Chani and the Fremen while on "
        + "a path of revenge against the conspirators who destroyed his family. Facing a choice between the love of his life and "
        + "the fate of the known universe, he endeavors to prevent a terrible future only he can foresee.";
    private static final String[] FILMS = {"dune2", "arrival", "interstellar", "inception", "matrix", "oppenheimer", "parasite",
        "shawshank", "darkknight", "getout", "knivesout", "pulpfiction", "whiplash", "yourname"};

    private JSONObject film(int i) throws Exception {
        String base = "http://127.0.0.1:" + server.getLocalPort() + "/";
        return new JSONObject().put("id", "tmdb:fixture" + i).put("type", "movie")
            .put("name", i == 0 ? "Dune: Part Two" : FILMS[i % FILMS.length]).put("releaseInfo", "2024").put("runtime", "167 min")
            .put("genres", new JSONArray().put("Science Fiction")).put("imdbRating", "8.4").put("letterboxdScore", "4.4")
            .put("description", PLOT).put("poster", base + FILMS[i % FILMS.length] + "-p.jpg").put("background", base + "dune2-b.jpg");
    }

    private void openList(int scale) throws Exception {
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
        String base = "http://127.0.0.1:" + server.getLocalPort();
        String url = base + "/manifest.json";
        var catalog = new JSONObject().put("id", "list").put("type", "movie") // with orders, so the page has Sort
            .put("genres", new JSONArray().put("Film Name").put("Popularity"));
        var manifest = new JSONObject().put("id", "community.stremboxd").put("catalogs", new JSONArray().put(catalog));
        var addon = new JSONObject().put("transportUrl", url).put("manifest", manifest);
        Http.INSTANCE.keep("https://api.strem.io/api/addonCollectionGet",
            new JSONObject().put("type", "AddonCollectionGet").put("authKey", "fixture").put("update", true).toString(),
            new JSONObject().put("result", new JSONObject().put("addons", new JSONArray().put(addon))).toString());
        var films = new JSONArray();
        for (int i = 0; i < 14; i++) films.put(film(i));
        Http.INSTANCE.keep(base + "/catalog/movie/list.json", null, new JSONObject().put("metas", films).toString());
        open(new Intent(app, LetterboxdListActivity.class).putExtra("addon", url).putExtra("catalog", "list")
            .putExtra("type", "movie").putExtra("name", "Science Fiction Essentials"));
    }

    private void openWatchlist(int scale, boolean mixed) throws Exception {
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
        Watchlists store = Settings.INSTANCE.watchlists$app(app);
        for (int i = 11; i >= 0; i--) { // newest first on the page: fixture0 last
            JSONObject film = film(i);
            SavedPart part = mixed && i == 1 ? new SavedPart("tt0903747", 1, 1, "tt0903747:1:1", "Pilot", 0, null) : null;
            WatchTitle title = new WatchTitle(film.getString("id"), "movie", film.getString("name"), film.getString("poster"),
                film.getString("background"), "2024", "167 min", List.of("Science Fiction"), PLOT, "4.4", "8.4", part);
            if (i == 11) store.create("Weekend Movies", title);
            else store.toggle("Weekend Movies", title);
        }
        open(new Intent(app, LetterboxdListActivity.class).putExtra(LetterboxdListActivity.WATCHLIST, "Weekend Movies"));
    }

    private void open(Intent intent) throws Exception {
        controller = Robolectric.buildActivity(LetterboxdListActivity.class, intent).setup();
        activity = controller.get();
        controller.windowFocusChanged(true);
        until(() -> firstPoster(activity.getResults()) != null);
    }

    private View focus() { return activity.getWindow().getDecorView().findFocus(); }

    private void press(int key) {
        if (!activity.dispatchKeyEvent(new KeyEvent(ACTION_DOWN, key)) && focus() != null) {
            int direction = key == KEYCODE_DPAD_UP ? View.FOCUS_UP : key == KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN
                : key == KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : key == KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : 0;
            View next = direction == 0 ? null : focus().focusSearch(direction);
            if (next != null) next.requestFocus();
        }
        activity.dispatchKeyEvent(new KeyEvent(ACTION_UP, key));
        advance(300);
    }

    private LinearLayout faces() { return getField(activity, "infoFaces"); }

    private int visiblePeople() {
        int n = 0;
        for (int i = 0; i < faces().getChildCount(); i++) if (faces().getChildAt(i).getVisibility() == View.VISIBLE) n++;
        return n;
    }

    private void rest(int column, int people) throws Exception {
        LinearLayout row = (LinearLayout) activity.getResults().getChildAt(0);
        assertTrue(row.getChildAt(column).requestFocus());
        String name = ((Meta) row.getChildAt(column).getTag()).getName();
        advance(600);
        until(() -> name.contentEquals(((TextView) getField(activity, "band")).getText()) && visiblePeople() == people
            && ((View) getField(activity, "infoBody")).getVisibility() == View.VISIBLE);
    }

    /** The page as built: the row, its gaps, a four-line plot, and the remote's way up to Sort and back, and out. */
    private void checkPage(boolean large, String shot) throws Exception {
        rest(0, 4);
        shoot(activity, shot);
        assertRow(faces(), 424, CAST.subList(0, 4), large);
        assertAround(activity, faces(), 16, 0, large);
        TextView plot = getField(activity, "infoOverview");
        assertEquals(4, plot.getMaxLines());
        assertEquals(4, plot.getLineCount());
        assertTrue("plot ends above the cast", onScreen(plot).bottom <= onScreen(faces()).top);
        View poster = focus();
        View sort = getField(getField(activity, "sortButton"), "view");
        press(KEYCODE_DPAD_UP);
        assertSame(sort, focus());
        press(KEYCODE_DPAD_LEFT);
        assertSame(sort, focus());
        press(KEYCODE_DPAD_DOWN);
        assertSame(poster, focus());
        assertFalse(faces().hasFocus());
        press(KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }

    @Test public void letterboxdListNormal() throws Exception {
        openList(100);
        checkPage(false, "list");
    }

    @Test public void letterboxdListLarge() throws Exception {
        openList(115);
        assertEquals(1.15f, activity.getResources().getDisplayMetrics().density / 2, 0.01f);
        checkPage(true, "list-large");
    }

    @Test public void watchlistNormal() throws Exception {
        openWatchlist(100, false);
        checkPage(false, "watchlist");
    }

    @Test public void watchlistLarge() throws Exception {
        openWatchlist(115, false);
        checkPage(true, "watchlist-large");
    }

    /** A mixed watchlist has section headings and no cast row; its plot and its Sort stay as they were. */
    @Test public void mixedWatchlistHasNoRow() throws Exception {
        openWatchlist(100, true);
        advance(1000);
        shoot(activity, "watchlist-mixed");
        assertEquals(View.GONE, faces().getVisibility());
        TextView plot = getField(activity, "infoOverview");
        assertEquals(5, plot.getMaxLines());
        assertEquals(5, plot.getLineCount());
        View block = (View) ((View) getField(getField(activity, "sortButton"), "view")).getParent();
        // Where it was before the lists' block moved: x 36 dp, its top the 26 and 12 dp above Sort's 218.
        assertEquals(72, onScreen(block).left, 0.5f);
        assertEquals((218 - 26 - 12) * 2, onScreen(block).top, 0.5f);
    }

    @Test public void missingPeopleAndPortraitsKeepThePlaces() throws Exception {
        openList(100);
        rest(0, 4);
        rest(1, 1); // one credit: the other three places stay, empty
        assertRow(faces(), 424, List.of("Amy Adams"), false);
        ImageView bare = (ImageView) ((LinearLayout) faces().getChildAt(0)).getChildAt(0);
        assertNull(bare.getDrawable()); // no portrait: the plain round placeholder
        rest(4, 0); // no saved answer: no one shows, and no one's left from the title before
    }

    @Test public void longSurnamesAreCutNotSplit() throws Exception {
        openList(100);
        rest(2, 4);
        shoot(activity, "names");
        assertEquals(List.of("Christopher", "Nolan"), lines(faces(), 2));
        assertEquals("Benedict", lines(faces(), 0).get(0));
        assertEquals("Matthew", lines(faces(), 1).get(0));
        assertTrue(lines(faces(), 1).get(1), lines(faces(), 1).get(1).matches("McCon\\p{L}*\u2026"));
        assertTrue(lines(faces(), 0).get(1), lines(faces(), 0).get(1).matches("Cumber\\p{L}*\u2026"));
        assertEquals(List.of("Scarlett", "Johansson"), lines(faces(), 3));
        assertRow(faces(), 424, SURNAMES, false);
    }

    @Test public void oneWordThreeWordsAndHyphens() throws Exception {
        openList(100);
        rest(3, 4);
        shoot(activity, "parts");
        assertRow(faces(), 424, PARTS, false);
        assertEquals("Helena", lines(faces(), 0).get(0));
        assertTrue(lines(faces(), 0).get(1), lines(faces(), 0).get(1).startsWith("Bonham"));
        // A hyphenated word too wide is cut like any other, and the surname keeps its line.
        assertTrue(lines(faces(), 1).get(0), lines(faces(), 1).get(0).matches("Jean-\\p{L}+\u2026"));
        // Two short words too wide for one line together end in the line's own "…", as before.
        assertTrue(lines(faces(), 1).get(1), lines(faces(), 1).get(1).startsWith("Van Da"));
        assertEquals("Rosie", lines(faces(), 2).get(0));
        assertTrue(lines(faces(), 2).get(1), lines(faces(), 2).get(1).startsWith("Hunting"));
        assertEquals(List.of("Zendaya"), lines(faces(), 3));
    }

    /**
     * The TV's own Large and Largest text: the places and faces' size stay, both lines of a name show, and only the room
     * over and under a face gives way (at Normal it is 6 and 6 dp, [assertRow]).
     */
    private void systemText(float font, int uiScale) throws Exception {
        RuntimeEnvironment.setFontScale(font);
        openList(uiScale);
        String frame = Math.round(font * 100) + (uiScale > 100 ? "-large" : "");
        rest(2, 4);
        shoot(activity, "text-names-" + frame);
        rest(0, 4);
        shoot(activity, "text-" + frame);
        float t = uiScale > 100 ? 3 : 0.5f;
        for (int i = 0; i < 4; i++) {
            LinearLayout card = (LinearLayout) faces().getChildAt(i);
            RectF at = onScreen(card);
            near("left", 72 + i * 144, at.left, t);
            near("top", 424, at.top, t);
            near("width", 128, at.width(), t);
            near("height", 168, at.height(), t);
            RectF face = onScreen(card.getChildAt(0));
            near("face width", 88, face.width(), t);
            assertTrue("face " + (face.top - at.top), face.top - at.top >= 4 && face.top - at.top <= 12 + t);
            TextView name = (TextView) card.getChildAt(1);
            near("name size", 22 * font, name.getTextSize() * scale(name), 0.5f);
            assertTrue("name under the face", onScreen(name).top >= face.bottom + 3);
            assertWholeWords(name);
            assertBothLinesShow(card);
        }
        assertEquals(List.of("Timothée", "Chalamet"), lines(faces(), 0));
        assertNamesApart(faces());
        assertAround(activity, faces(), 16, 0, uiScale > 100);
        TextView facts = getField(activity, "infoFacts");
        View row = (View) facts.getParent();
        assertTrue(facts.getLayout().getLineBottom(0) + " in " + facts.getHeight(),
            facts.getLayout().getLineBottom(0) <= facts.getHeight() && facts.getHeight() <= row.getHeight());
    }

    @Test public void systemTextLarge() throws Exception { systemText(1.15f, 100); }

    @Test public void systemTextLargest() throws Exception { systemText(1.3f, 100); }

    @Test public void systemTextLargestWithAppLarge() throws Exception { systemText(1.3f, 115); }
}
