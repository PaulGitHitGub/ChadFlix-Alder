package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/**
 * The Notification Center (notifcenter-20261217, imp design) on a real Home: the bell and its count, open and close, the focus
 * order, OK routing, ×, Mark All Read, Clear All, the empty state and the banner's way in. With -PvoiceFrames=<dir> and
 * -PvoiceArt=<dir> (build/art: the mock's posters and the references' page art, which isn't part of this build), each design
 * scene is saved at 1920 x 1080 under the reference's name.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NotifyCenterScenesTest {
    public static class TitleScreen extends Screen {}
    private static final String KEY = "showing:Releases:notify@p1";
    private static final String POSTER = "https://image.tmdb.org/t/p/w342/";
    private final Context app = RuntimeEnvironment.getApplication();
    private final long now = System.currentTimeMillis();
    private final long midnight = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
    private ActivityController<? extends Screen> controller;
    private Screen screen;

    @Before public void setup() throws Exception {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        JSONArray profiles = new JSONArray().put(new JSONObject().put("id", "p1").put("name", "Dana")
            .put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "nc-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "nc-fixture").commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "nc_http"));
        api = Stremio.INSTANCE.getAPI$app();
        Stremio.INSTANCE.setAPI$app("http://127.0.0.1:9/api/"); // nothing answers: Home never reads a signed-out session
        for (String p : new String[]{"godzilla", "dune2", "inception", "bear", "lastofus", "severance", "shogun", "raygunn"})
            for (int w : new int[]{66, 72}) image(POSTER + "p-" + p + ".jpg#" + w, art("p-" + p + ".jpg"));
    }

    private String api;

    @After public void close() {
        if (controller != null) controller.pause().stop().destroy();
        Stremio.INSTANCE.setAPI$app(api);
    }

    private Bitmap art(String name) {
        String dir = System.getProperty("voiceArt");
        Bitmap b = dir == null ? null : BitmapFactory.decodeFile(new File(dir, name).getPath());
        return b != null ? b : Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888);
    }

    @SuppressWarnings("unchecked")
    private void image(String key, Bitmap b) throws Exception {
        java.lang.reflect.Field f = Images.class.getDeclaredField("cards");
        f.setAccessible(true);
        ((LruCache<String, Bitmap>) f.get(null)).put(key, b);
    }

    // ---------- the sample (the mock's, without its suggested extras) ----------

    private NotifyFilm film(String id, String name, String poster, long at, boolean unread, String tier) {
        return new NotifyFilm(id, name, at, "2026", "/p-" + poster + ".jpg", null, null, at, at, at, true, unread, "Torrentio", tier);
    }

    private EpisodeNotice episode(String show, int tmdb, String name, String poster, int season, int number, String title, long at, boolean unread) {
        return new EpisodeNotice(new TvEpisode(show, tmdb, name, "/p-" + poster + ".jpg", season, number, title, LocalDate.now()), at, unread, false);
    }

    private final NotifyFilm godzilla = film("tt9000001", "Godzilla Minus Zero", "godzilla", now - 12 * 60_000, true, "4K · Web");
    private NotifyFilm dune() { return film("tt9000002", "Dune: Part Two", "dune2", midnight - 6 * 3600_000L, false, "1080p · Web"); }
    private NotifyFilm inception() { return film("tt9000003", "Inception", "inception", midnight - 8 * 86_400_000L, false, "4K · Web"); }

    /** Writes Notify Me and the center's history: [unread] says whether today's four are still new. */
    private NotifyStore seed(Screen s, boolean full) {
        NotifyStore store = NotifyMe.INSTANCE.store(s, KEY);
        List<NotifyFilm> films = full ? List.of(godzilla, dune(), inception()) : List.of(godzilla);
        List<EpisodeNotice> episodes = new ArrayList<>();
        for (int n = 1; n <= 3; n++) episodes.add(episode("tt8000001", 1001, "The Bear", "bear", 5, n, "Part " + n, now - 2 * 3600_000L, true));
        episodes.add(episode("tt8000002", 1002, "The Last of Us", "lastofus", 2, 7, "Convergence", now - 5 * 3600_000L, true));
        if (full) {
            episodes.add(episode("tt8000003", 1003, "Severance", "severance", 2, 10, "Cold Harbor", midnight - 2 * 86_400_000L - 3600_000L, false));
            episodes.add(episode("tt8000004", 1004, "Shōgun", "shogun", 1, 10, "A Dream of a Dream", midnight - 4 * 86_400_000L - 3600_000L, false));
        }
        assertTrue(store.write(new NotifyList(films, now, 0, 0, Map.of(), episodes, List.of())));
        List<NotifyFilm> cards = new ArrayList<>(films);
        for (EpisodeNotice e : episodes) cards.add(e.card());
        assertTrue(NotifyLog.INSTANCE.write(store, NotifyLog.INSTANCE.merged(List.of(), cards)));
        return store;
    }

    // ---------- Home ----------

    private MainActivity home(String backdrop, boolean full) throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        controller = c;
        MainActivity home = c.get();
        screen = home;
        idle(300);
        // The mock's bar: Letterboxd's tab and its friend count of 4.
        JSONObject manifest = new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd").put("catalogs", new JSONArray());
        setField(home, "lastAddons", List.of(new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1/manifest.json"))));
        Settings.INSTANCE.setTabShown(home, "letterboxd", true);
        callInstanceMethod(home, "arrangeTabs");
        callInstanceMethod(home, "showFriendCount", ClassParameter.from(int.class, 4), ClassParameter.from(int.class, (int) getField(home, "badgeRevision")));
        seed(home, full);
        changed(home);
        backdrop(home, backdrop);
        idle(300);
        return home;
    }

    /** The page under the feature, from the references; Home's own art layer shows it, its shades off. */
    private void backdrop(Screen s, String name) {
        ViewGroup root = (ViewGroup) ((ViewGroup) s.findViewById(android.R.id.content)).getChildAt(0);
        ImageView art = (ImageView) root.getChildAt(1);
        art.setScaleType(ImageView.ScaleType.FIT_XY);
        art.setImageBitmap(art(name));
        art.setAlpha(1f);
        art.setVisibility(View.VISIBLE);
        // Only the art and the top bar: Home's own rows (empty here, or its Ready row) would draw over the reference's page.
        View header = s instanceof MainActivity ? (View) getField(s, "header") : null;
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v != art && v != header) v.setVisibility(View.INVISIBLE);
        }
    }

    private void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); }

    private void key(int code) {
        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        idle(400);
    }

    private View focus() { return screen.getWindow().getDecorView().findFocus(); }
    private Bell bell() { return getField(screen, "bell"); }
    private NotifyCenter center() { return getField(screen, "center"); }
    private FrameLayout root() { return getField(center(), "root"); }

    private TextView text(View root, String exact) {
        if (root instanceof TextView && exact.equals(((TextView) root).getText().toString()) && root.isShown()) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) { TextView t = text(g.getChildAt(i), exact); if (t != null) return t; }
        }
        return null;
    }

    private List<?> rows() { return getField(center(), "rows"); }
    private View rowView(int i) { return getField(rows().get(i), "view"); }
    private View rowClear(int i) { return getField(rows().get(i), "clear"); }
    private String rowTitle(int i) { return ((TextView) getField(rows().get(i), "title")).getText().toString(); }

    private void shot(String name) throws Exception {
        idle(500);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View root = screen.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    // ---------- behaviour ----------

    @Test public void theCountIsOnTheBellNotTheCalendarTab() throws Exception {
        MainActivity home = home("home.png", true);
        View bellView = bell().getView();
        assertEquals(1620, bellView.getLeft());
        assertEquals(32, bellView.getTop());
        assertEquals(88, bellView.getWidth());
        TextView badge = getField(bell(), "badge");
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals("5", badge.getText().toString()); // Notify Me's unread: a film and four episodes
        assertEquals("Notifications, 5 New", bellView.getContentDescription().toString());
        Map<Object, TextView> nav = getField(home, "navItems");
        TextView calendar = nav.get(getStaticField(Class.forName("dev.alder.MainActivity$Page"), "CALENDAR"));
        assertEquals("Calendar", calendar.getContentDescription().toString());
        assertEquals(0, ((android.widget.LinearLayout.LayoutParams) calendar.getLayoutParams()).getMarginEnd());
        // Right from the last name: the bell, then the gear; Left from the gear: the bell.
        View gear = getField(home, "settingsGear");
        assertEquals(gear.getId(), bellView.getNextFocusRightId());
        assertEquals(bellView.getId(), gear.getNextFocusLeftId());
        assertEquals(bellView.getId(), nav.get(getStaticField(Class.forName("dev.alder.MainActivity$Page"), "LETTERBOXD")).getNextFocusRightId());
        shot("01-home-entry");
        bellView.requestFocus();
        shot("02-bell-focused");
        // Read elsewhere (Home's Ready row, a title page): the bell follows.
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(NotifyCenterKt.readCards(store.getList(), null)));
        changed(home);
        assertEquals(View.INVISIBLE, badge.getVisibility());
        assertEquals("Notifications", bellView.getContentDescription().toString());
        assertEquals(View.VISIBLE, bellView.getVisibility()); // the bell stays at zero
    }

    @Test public void theBellOpensItAndBackPutsEverythingBack() throws Exception {
        MainActivity home = home("home-plain.png", true);
        Object page = getField(home, "page");
        assertNull(center());
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(center().getOpen());
        assertNotNull(root().getParent());
        assertSame(rowView(0), focus());
        assertEquals("Godzilla Minus Zero", rowTitle(0));
        assertEquals("The Bear", rowTitle(1)); // three episodes the same day: one row
        assertNotNull(text(root(), "New Episodes · S5 E1 – E3"));
        assertNotNull(text(root(), "Now Watchable · 4K · Web"));
        assertNotNull(text(root(), "New Episode · S2 E7 · Convergence"));
        assertNotNull(text(root(), "12m Ago"));
        assertNotNull(text(root(), "Yesterday"));
        assertNotNull(text(root(), "Today"));
        assertNotNull(text(root(), "Earlier"));
        assertNotNull(text(root(), "• 5 New"));
        shot("03-center-open");
        key(KeyEvent.KEYCODE_DPAD_LEFT); // nothing to the left: the bar is out of reach
        assertSame(rowView(0), focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(rowView(1), focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(rowClear(1), focus());
        assertEquals(1f, rowClear(1).getAlpha(), 0.01f);
        assertEquals(0f, rowClear(0).getAlpha(), 0.01f);
        shot("06-row-clear-focused");
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the × column stays
        assertSame(rowClear(2), focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(rowView(2), focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals("Mark All Read", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Clear All", ((TextView) focus()).getText().toString());
        shot("07-clear-all-focused");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(rowView(0), focus());
        // One Back, even from a ×: closed, the remote on the bell, the page as it was.
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_BACK);
        assertFalse(center().getOpen());
        assertNull(root().getParent());
        assertSame(bell().getView(), focus());
        assertSame(page, getField(home, "page"));
        assertNull(shadowOf(home).getNextStartedActivity());
        assertFalse(home.isFinishing());
        assertEquals(5, NotifyMe.INSTANCE.store(home, KEY).getList().getUnread()); // looking reads nothing
        // Again: the same rows, the first focused.
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(center().getOpen());
        assertSame(rowView(0), focus());
        key(KeyEvent.KEYCODE_BACK);
        assertSame(bell().getView(), focus());
    }

    @Test public void okGoesToTheFilmOrTheShowOnItsEpisode() throws Exception {
        MainActivity home = home("home-plain.png", true);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_CENTER); // Godzilla Minus Zero
        Intent film = shadowOf(home).getNextStartedActivity();
        assertEquals(DetailsActivity.class.getName(), film.getComponent().getClassName());
        assertEquals("movie", film.getStringExtra("type"));
        assertEquals("tt9000001", film.getStringExtra("id"));
        assertFalse(center().getOpen());
        assertNull(root().getParent()); // cut away before the launch
        assertSame(bell().getView(), focus()); // Back from the title page lands here
        NotifyList list = NotifyMe.INSTANCE.store(home, KEY).getList();
        assertFalse(list.find("tt9000001").getUnread());
        assertEquals(3, list.getFilms().size());
        // The Bear's three: the show's page on the oldest unread one (the first is read already).
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(EpisodeNoticeKt.readEpisode(store.getList(), "episode:1001:5:1", false)));
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("The Bear", rowTitle(1));
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Intent show = shadowOf(home).getNextStartedActivity();
        assertEquals("series", show.getStringExtra("type"));
        assertEquals("tt8000001", show.getStringExtra("id"));
        assertEquals(5, show.getIntExtra("savedSeason", -1));
        assertEquals(2, show.getIntExtra("savedEpisode", -1));
        list = NotifyMe.INSTANCE.store(home, KEY).getList();
        for (EpisodeNotice e : list.getEpisodes()) if (e.getEpisode().getTmdb() == 1001) { assertFalse(e.getUnread()); assertFalse(e.getRemoved()); }
    }

    @Test public void clearAndMarkAllReadNeverTouchNotifyMe() throws Exception {
        MainActivity home = home("home-plain.png", true);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        int before = rows().size();
        // × on the first row: it goes, read; the remote on the next row; the film stays in Notify Me.
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(before - 1, rows().size());
        assertEquals("The Bear", rowTitle(0));
        assertSame(rowView(0), focus());
        assertEquals("tt9000001", store.getList().find("tt9000001").getId());
        assertFalse(store.getList().find("tt9000001").getUnread());
        assertTrue(store.getList().find("tt9000001").getVerified());
        for (NotifyFilm c : NotifyLog.INSTANCE.read(store)) assertNotEquals("tt9000001", c.getId());
        assertEquals("4", ((TextView) getField(bell(), "badge")).getText().toString());
        // Mark All Read: the count goes, the pill hides, the remote on Clear All.
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals("Mark All Read", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        idle(400);
        assertEquals(0, store.getList().getUnread());
        assertEquals("Clear All", ((TextView) focus()).getText().toString());
        assertNull(text(root(), "Mark All Read"));
        assertEquals(View.INVISIBLE, ((TextView) getField(bell(), "badge")).getVisibility());
        assertEquals(0f, ((View) getField(rows().get(0), "dot")).getAlpha(), 0.01f);
        // Clear All: the empty state, Open Notify Me focused; every film and episode still in Notify Me.
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(0, rows().size());
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        assertNotNull(text(root(), "All Caught Up"));
        assertTrue(NotifyLog.INSTANCE.read(store).isEmpty());
        assertEquals(3, store.getList().getFilms().size());
        assertEquals(6, store.getList().getEpisodes().size());
        for (EpisodeNotice e : store.getList().getEpisodes()) assertFalse(e.getRemoved());
        // Back, then again: still empty (cleared notices don't come back), the list in My Lists untouched.
        key(KeyEvent.KEYCODE_BACK);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(0, rows().size());
        key(KeyEvent.KEYCODE_DPAD_CENTER); // Open Notify Me: My Lists
        Intent lists = shadowOf(home).getNextStartedActivity();
        assertEquals(MainActivity.class.getName(), lists.getComponent().getClassName());
        assertEquals("My Alder", lists.getStringExtra("page"));
        assertFalse(center().getOpen());
    }

    @Test public void emptyStateWithNothingYet() throws Exception {
        MainActivity home = home("home-plain.png", true);
        NotifyLog.INSTANCE.write(NotifyMe.INSTANCE.store(home, KEY), List.of());
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(NotifyCenterKt.readCards(store.getList(), null)));
        changed(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        assertNotNull(text(root(), "Now Watchable films and new episodes from Notify Me show up here."));
        assertNull(text(root(), "Clear All"));
        View panel = getField(center(), "panel");
        assertTrue(panel.getHeight() < 600); // wraps its content
        shot("09-empty-state");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
    }

    @Test public void theBannerIsAWayInAndTheCenterTakesArrivals() throws Exception {
        MainActivity home = home("home.png", true);
        NotifyFilm ray = film("tt9000009", "Ray Gunn", "raygunn", now, true, "1080p");
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(store.getList().copy(appendFilm(store.getList(), ray), 0, 0, 0, Map.of(), store.getList().getEpisodes(), List.of())));
        changed(home);
        NotifyKt_nowWatchable(home, List.of(ray));
        TextView link = text(home.findViewById(android.R.id.content), "Notifications ›");
        assertNotNull(link);
        assertEquals(Screen.TUNGSTEN, link.getCurrentTextColor());
        assertEquals("6", ((TextView) getField(bell(), "badge")).getText().toString());
        View was = focus();
        if (was != null) was.clearFocus(); // as the reference: the remote on the page below, not in the bar
        shot("12-banner-home");
        // Up from the bar (nothing above it): the banner; Down gives the remote back.
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_UP);
        View banner = getField(NotifyMe.INSTANCE, "notice");
        assertSame(banner, focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(bell().getView(), focus());
        assertNotNull(banner.getParent()); // its 6 s go on
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(center().getOpen());
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        assertEquals("Ray Gunn", rowTitle(0));
        assertSame(rowView(0), focus());
        // An arrival while it's open: in at the top with its dot, no banner, the remote where it was.
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        String on = rowTitle(1);
        EpisodeNotice next = episode("tt8000005", 1005, "Shōgun", "shogun", 2, 1, "Rising Tide", System.currentTimeMillis(), true);
        assertTrue(store.write(store.getList().copy(store.getList().getFilms(), 0, 0, 0, Map.of(), appendEpisode(store.getList(), next), List.of())));
        NotifyKt_nowWatchable(home, List.of(next.card()));
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        assertEquals("Shōgun", rowTitle(0));
        assertEquals(on, ((TextView) getField(rows().get(2), "title")).getText().toString());
        assertSame(rowView(2), focus());
        key(KeyEvent.KEYCODE_BACK);
        assertSame(bell().getView(), focus());
    }

    @Test public void onATitlePageTheBannerIsTheWayIn() throws Exception {
        ActivityController<TitleScreen> c = Robolectric.buildActivity(TitleScreen.class).setup();
        controller = c;
        TitleScreen title = c.get();
        screen = title;
        FrameLayout content = title.findViewById(android.R.id.content);
        ImageView page = new ImageView(title);
        page.setScaleType(ImageView.ScaleType.FIT_XY);
        page.setImageBitmap(art("title.png"));
        content.addView(page, new FrameLayout.LayoutParams(-1, -1));
        View play = new View(title); // where the title page's Play is: the top-most stop
        play.setFocusable(true);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(118, 64);
        at.leftMargin = 156; at.topMargin = 614;
        content.addView(play, at);
        play.requestFocus();
        NotifyStore store = seed(title, false);
        assertTrue(store.write(store.getList().read("tt9000001"))); // its own page: read
        EpisodeNotice shogun = episode("tt8000005", 1005, "Shōgun", "shogun", 2, 1, "Rising Tide", System.currentTimeMillis(), true);
        assertTrue(store.write(store.getList().copy(store.getList().getFilms(), 0, 0, 0, Map.of(), appendEpisode(store.getList(), shogun), List.of())));
        idle(300);
        NotifyKt_nowWatchable(title, List.of(shogun.card()));
        assertNull(getField(title, "bell"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(NotifyMe.INSTANCE, "notice"), focus());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(center().getOpen());
        assertEquals(0, ((FrameLayout.LayoutParams) ((View) getField(center(), "scrim")).getLayoutParams()).topMargin); // no bar: all dimmed
        assertEquals("Shōgun", rowTitle(0));
        shot("16-center-over-title-page");
        key(KeyEvent.KEYCODE_BACK);
        assertSame(play, focus());
    }

    // ---------- helpers for Kotlin data ----------

    /** Screen.notifyChanged (internal: its JVM name carries the module's). */
    private static void changed(Screen s) throws Exception {
        for (java.lang.reflect.Method m : s.getClass().getMethods())
            if (m.getName().startsWith("notifyChanged") && m.getParameterCount() == 0) { m.invoke(s); break; }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
    }

    private static List<NotifyFilm> appendFilm(NotifyList list, NotifyFilm f) { List<NotifyFilm> l = new ArrayList<>(list.getFilms()); l.add(f); return l; }
    private static List<EpisodeNotice> appendEpisode(NotifyList list, EpisodeNotice e) { List<EpisodeNotice> l = new ArrayList<>(list.getEpisodes()); l.add(e); return l; }
    private static void NotifyKt_nowWatchable(Screen s, List<NotifyFilm> arrivals) { NotifyMeKt.nowWatchable(s, arrivals); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); }
}
