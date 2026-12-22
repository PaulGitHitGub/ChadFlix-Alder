package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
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
        // Home must use the fixture's update state, even on an older demo version with a newer live release.
        app.getSharedPreferences("updates", 0).edit().putLong("checked", System.currentTimeMillis()).commit();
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

    private boolean writeLog(NotifyStore store, List<NotifyFilm> cards) {
        List<NotifyFilm> stock = new ArrayList<>(), extras = new ArrayList<>();
        for (NotifyFilm card : cards) {
            if (card.getFriend() != null || card.getId().equals("signin:letterboxd") || NotifyCenterKt.getUpdate(card) != null)
                extras.add(card);
            else stock.add(card);
        }
        String profile = store.getKey().substring(store.getKey().lastIndexOf('@') + 1);
        store.getPrefs().edit().remove("showing:Notifications:extraLog@" + profile).apply();
        return NotifyLog.INSTANCE.writeStock(store, stock) &&
            NotifyLog.INSTANCE.editExtras(store, store.getPrefs().edit(), null, extras);
    }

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
        assertTrue(writeLog(store, NotifyLog.INSTANCE.merged(List.of(), cards)));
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

    @Test public void returningThroughAllActivityRefreshesReadyRowAndBell() throws Exception {
        MainActivity home = home("home.png", false);
        assertNotNull("Ready row", getField(home, "notifyHome"));
        assertTrue(String.valueOf(bell().getView().getContentDescription()).contains("New"));
        JSONObject manifest = new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd");
        Addon addon = new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1:9/manifest.json"));
        callInstanceMethod(home, "openActivityFeed", ClassParameter.from(Addon.Catalog.class,
            new Addon.Catalog(addon, "movie", "friends", "All Activity", false, List.of(), Map.of())));
        idle(300);

        // Another screen takes everything out of Notify Me and reads the center, then the viewer comes back to this one.
        controller.pause().stop();
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(new NotifyList(List.of(), now, 0, 0, Map.of(), List.of(), List.of())));
        assertTrue(writeLog(store, List.of()));
        View focused = focus();
        int generation = getField(home, "generation");
        controller.restart().resume();
        idle(300);
        assertNotNull("All Activity stays open", getField(home, "activityCatalog"));
        assertSame(focused, focus());
        assertEquals(generation, (int) getField(home, "generation"));

        key(KeyEvent.KEYCODE_BACK);
        Object page = getStaticField(Class.forName("dev.alder.MainActivity$Page"), "HOME");
        callInstanceMethod(home, "showPage", ClassParameter.from((Class<Object>) page.getClass(), page));
        idle(300);
        assertNull(getField(home, "activityCatalog"));
        assertNull("stale Ready row", getField(home, "notifyHome"));
        assertEquals("Notifications", String.valueOf(bell().getView().getContentDescription()));
    }

    @Test public void theCountIsOnTheBellNotTheCalendarTab() throws Exception {
        MainActivity home = home("home.png", true);
        View bellView = bell().getView();
        assertEquals(1620, bellView.getLeft());
        assertEquals(32, bellView.getTop());
        assertEquals(88, bellView.getWidth());
        TextView badge = getField(bell(), "badge");
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals("3", badge.getText().toString()); // rows (owner 2026-12-17): a film, The Bear's three as one, The Last of Us
        assertEquals("Notifications, 3 New", bellView.getContentDescription().toString());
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
        // Read on Home's Ready row: the center keeps its own state (owner 2026-12-17); read in the center: the bell goes.
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(store.getList().read("tt9000001")));
        changed(home);
        assertEquals("3", badge.getText().toString());
        NotifyLog.INSTANCE.seen(store, NotifyLog.INSTANCE.panelIds(NotifyLog.INSTANCE.rows(store)));
        changed(home);
        assertEquals(View.INVISIBLE, badge.getVisibility());
        assertEquals("Notifications", bellView.getContentDescription().toString());
        assertEquals(View.VISIBLE, bellView.getVisibility()); // the bell stays at zero
    }

    /** lbbadge-20261217 (owner): Letterboxd's friend count sits on its mark's corner exactly as the bell's count does. */
    @Test public void theFriendCountSitsOnItsMarkAsTheBellsDoes() throws Exception {
        MainActivity home = home("home.png", true);
        Class<?> page = Class.forName("dev.alder.MainActivity$Page");
        Map<Object, TextView> nav = getField(home, "navItems");
        TextView lb = nav.get(getStaticField(page, "LETTERBOXD"));
        View bellView = bell().getView();
        TextView circle = getField(home, "friendBadge");
        TextView bellCircle = getField(bell(), "badge");
        assertSame(bellCircle.getParent(), circle.getParent());
        assertEquals(0, ((android.widget.LinearLayout.LayoutParams) lb.getLayoutParams()).getMarginEnd()); // no room kept beside it
        assertEquals("Letterboxd, 4 New", lb.getContentDescription().toString());
        assertSamePlace(lb, circle, bellView, bellCircle);
        shot("lbbadge-01-home");
        lb.requestFocus();
        idle(400);
        assertSamePlace(lb, circle, bellView, bellCircle);
        assertEquals(View.VISIBLE, circle.getVisibility());
        assertEquals(1f, circle.getAlpha(), 0f);
        shot("lbbadge-02-letterboxd-focused");
        bellView.requestFocus();
        shot("lbbadge-03-bell-focused");
        // Past nine, deferred while the rows move (BADGE_DEFER_MS), then on the same corner; TalkBack says the exact count.
        setField(home, "homeFocused", true);
        setField(home, "verticalHeld", true);
        callInstanceMethod(home, "showFriendCount", ClassParameter.from(int.class, 12), ClassParameter.from(int.class, (int) getField(home, "badgeRevision")));
        assertEquals("4", circle.getText().toString());
        setField(home, "verticalHeld", false);
        idle(500);
        assertEquals("9+", circle.getText().toString());
        assertEquals("Letterboxd, 12 New", lb.getContentDescription().toString());
        assertSamePlace(lb, circle, bellView, bellCircle);
        lb.requestFocus();
        shot("lbbadge-04-nine-plus");
        callInstanceMethod(home, "showFriendCount", ClassParameter.from(int.class, 0), ClassParameter.from(int.class, (int) getField(home, "badgeRevision")));
        assertEquals(View.INVISIBLE, circle.getVisibility());
        assertEquals("Letterboxd", lb.getContentDescription().toString());
        bellView.requestFocus();
        idle(400);
        home.getWindow().getDecorView().clearFocus();
        shot("lbbadge-05-no-badge");
    }

    /** Large text too: the circle keeps its offset from the 18 dp mark's top-end corner however tall the tab grows. */
    @Test public void theFriendCountSitsOnItsMarkWithLargeText() throws Exception {
        RuntimeEnvironment.setFontScale(1.3f);
        try {
            MainActivity home = home("home.png", true);
            TextView lb = ((Map<Object, TextView>) getField(home, "navItems")).get(getStaticField(Class.forName("dev.alder.MainActivity$Page"), "LETTERBOXD"));
            View bellView = bell().getView();
            assertTrue(lb.getHeight() > bellView.getHeight());
            assertSamePlace(lb, getField(home, "friendBadge"), bellView, getField(bell(), "badge"));
        } finally { RuntimeEnvironment.setFontScale(1f); }
    }

    /** Both circles: one size, and one offset from their 18 dp mark's top-end corner. */
    private void assertSamePlace(TextView tab, TextView circle, View bellView, TextView bellCircle) {
        int mark = (int) (18 * tab.getResources().getDisplayMetrics().density);
        View bar = (View) tab.getParent();
        int tabEnd = bar.getLeft() + tab.getLeft() + tab.getPaddingLeft() + mark;
        int tabTop = bar.getTop() + tab.getTop() + (tab.getHeight() - mark) / 2;
        int bellEnd = bellView.getLeft() + bellView.getPaddingLeft() + mark;
        int bellTop = bellView.getTop() + bellView.getPaddingTop();
        assertEquals(View.VISIBLE, bellCircle.getVisibility());
        assertEquals(bellCircle.getHeight(), circle.getHeight());
        assertEquals(bellCircle.getX() - bellEnd, circle.getX() - tabEnd, 0f);
        assertEquals(bellCircle.getY() - bellTop, circle.getY() - tabTop, 0f);
        assertEquals(-16f, circle.getX() - tabEnd, 0f); // 8 dp in from the mark's end
        assertEquals(-18f, circle.getY() - tabTop, 0f); // 9 dp above it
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
        assertNotNull(text(root(), "New Episodes  •  S5 E1 – E3"));
        assertNotNull(text(root(), "Ready Now  •  4K  •  Web"));
        assertNotNull(text(root(), "New Episode  •  S2 E7  •  Convergence"));
        assertNotNull(text(root(), "12m Ago"));
        assertNotNull(text(root(), "Yesterday"));
        assertNotNull(text(root(), "Today"));
        assertNotNull(text(root(), "Earlier"));
        assertNotNull(text(root(), "· 3 New")); // as the bell and the dots: rows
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
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        NotifyList list = store.getList();
        assertTrue(list.find("tt9000001").getUnread()); // Home's Ready row keeps it (owner 2026-12-17)
        assertEquals(3, list.getFilms().size());
        assertFalse(logged(store, "tt9000001").getUnread()); // read in the center
        assertEquals("2", ((TextView) getField(bell(), "badge")).getText().toString());
        // The Bear's three: the show's page on the oldest unread one (the first is read in the center already).
        String first = list.getEpisodes().get(0).getEpisode().getKey();
        NotifyLog.INSTANCE.seen(store, java.util.Set.of(first));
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
        for (EpisodeNotice e : list.getEpisodes()) if (e.getEpisode().getTmdb() == 1001) {
            assertTrue(e.getUnread()); assertFalse(e.getRemoved()); // Notify Me as it was
            assertFalse(logged(store, e.getEpisode().getKey()).getUnread());
        }
    }

    @Test public void okOnAPretendDemoFilmOpensItsTitlePage() throws Exception {
        MainActivity home = home("home-plain.png", true);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(writeLog(store, List.of())); // an empty log at app start
        NotifyDemo.INSTANCE.reset();
        assertTrue(NotifyDemo.INSTANCE.seed(store, true, now, 8));
        changed(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_CENTER); // the newest: Dune: Part Two
        Intent film = shadowOf(home).getNextStartedActivity();
        assertEquals(DetailsActivity.class.getName(), film.getComponent().getClassName());
        assertEquals("movie", film.getStringExtra("type"));
        assertEquals("tt15239678", film.getStringExtra("id"));
        assertEquals(3, NotifyMe.INSTANCE.store(home, KEY).getList().getFilms().size()); // Notify Me untouched
    }

    // ---------- demo builds: the real start path (MainActivity.readNotify), the versionName as the TV's ----------

    private void version(String name) {
        shadowOf(app.getPackageManager()).getInternalMutablePackageInfo(app.getPackageName()).versionName = name;
    }

    private NotifyStore demoStore() { return new NotifyStore(app.getSharedPreferences("settings", 0), KEY); }

    /** The pretend rows' real posters (build/art/<tmdb file>, fetched from TMDB), as the TV loads them. */
    private void demoPosters() throws Exception {
        for (NotifyFilm c : NotifyDemo.INSTANCE.cards(now, 8)) {
            String file = c.getPath().substring(1);
            for (int w : new int[]{66, 72}) image(POSTER + file + "#" + w, art(file));
        }
    }

    private MainActivity start() {
        NotifyMe.INSTANCE.hide();
        if (controller != null) controller.pause().stop().destroy();
        NotifyDemo.INSTANCE.reset(); // a new process
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        c.windowFocusChanged(true); // as on a TV: Robolectric's setup() leaves the window without focus
        controller = c;
        screen = c.get();
        idle(300);
        return c.get();
    }

    private TextView bannerSays(String name) {
        View n = getField(NotifyMe.INSTANCE, "notice");
        return n == null ? null : text(n, name);
    }

    /**
     * TV 2026-12-17: ten stills over two starts of a demo build and no banner. The pretend rows outlive the process, so every
     * start after the first seeded nothing, and the banner only came with a seed. First launch after install, then a later
     * start with the rows already there: both show it about 4 s after Home opens, once per start.
     */
    @Test public void aDemoStartShowsTheBannerEvenWithRowsFromAnEarlierStart() throws Exception {
        version("1.4-chadflix.27-demo");
        demoPosters();
        assertTrue(NotifyLog.INSTANCE.read(demoStore()).isEmpty()); // just installed
        MainActivity home = start();
        assertEquals(8, NotifyLog.INSTANCE.rows(demoStore()).size());
        backdrop(home, "home.png");
        idle(3_400);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        idle(600);
        assertNotNull(bannerSays("Dune: Part Two"));
        View was = focus();
        if (was != null) was.clearFocus();
        shot("demo-12-banner-home");
        // The center over Home: every pretend row with its poster, then scrolled to the end.
        NotifyMe.INSTANCE.hide();
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(center().getOpen());
        assertEquals(8, rows().size());
        for (int i = 0; i < rows().size(); i++) {
            FrameLayout poster = getField(rows().get(i), "poster");
            ImageView img = null;
            for (int k = 0; k < poster.getChildCount(); k++) if (poster.getChildAt(k) instanceof ImageView) { img = (ImageView) poster.getChildAt(k); break; }
            assertNotNull(rowTitle(i), img == null ? null : img.getDrawable()); // The Bear's was blank on the TV
        }
        shot("demo-03-center-open");
        for (int i = 0; i < 7; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(rowView(7), focus());
        shot("demo-05-center-scrolled");
        key(KeyEvent.KEYCODE_BACK);
        // Once per start: Home again (a page change, a check) brings no second banner.
        changed(home);
        idle(6_000);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        // A later start: the rows are there from before (nothing seeded), the banner still comes.
        NotifyLog.INSTANCE.seen(demoStore(), java.util.Set.of("tt15239678")); // Dune read: the next unread film leads
        start();
        assertEquals(8, NotifyLog.INSTANCE.rows(demoStore()).size());
        idle(4_100);
        assertNotNull(bannerSays("Inception"));
    }

    /** Home not in front at 4 s (a title page over it), or a dialog on it (What's New): the banner waits for Home. */
    @Test public void theDemoBannerWaitsForHomeToHaveTheRemote() throws Exception {
        version("1.4-chadflix.27-demo");
        start();
        controller.pause(); // a title page opened before 4 s
        idle(8_000);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        controller.resume();
        idle(1_100);
        assertNotNull(bannerSays("Dune: Part Two"));
        start();
        controller.windowFocusChanged(false); // What's New over Home
        idle(8_000);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        controller.windowFocusChanged(true);
        idle(1_100);
        assertNotNull(bannerSays("Dune: Part Two"));
        // The center opened before 4 s (the open-cost run): the banner waits for Back instead of being lost for the start.
        start();
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(center().getOpen());
        idle(8_000);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        key(KeyEvent.KEYCODE_BACK);
        idle(1_100);
        assertNotNull(bannerSays("Dune: Part Two"));
    }

    @Test public void aReleaseBuildHasNoPretendRowsAndNoBanner() throws Exception {
        version("1.4-chadflix.27");
        start();
        idle(8_000);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        assertTrue(NotifyLog.INSTANCE.read(demoStore()).isEmpty());
        version("1.4-chadflix.27-rc1-nc50"); // "-nc50" without "demo": still a real build
        start();
        idle(8_000);
        assertNull(getField(NotifyMe.INSTANCE, "notice"));
        assertTrue(NotifyLog.INSTANCE.read(demoStore()).isEmpty());
    }

    /** "-nc50" demo builds (the TV's open-cost check): 50 rows, opened and walked to the end. */
    @Test public void anNc50DemoBuildStartsWithFiftyRows() throws Exception {
        version("1.4-chadflix.27-demo-nc50");
        start();
        assertEquals(50, NotifyLog.INSTANCE.rows(demoStore()).size());
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("· 4 New", ((TextView) getField(center(), "count")).getText().toString());
        idle(1_000);
        assertEquals(50, rows().size());
        for (int i = 0; i < 49; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(rowView(49), focus());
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
        assertTrue(store.getList().find("tt9000001").getNews()); // still on Home's Ready row (owner 2026-12-17)
        for (NotifyFilm c : NotifyLog.INSTANCE.read(store)) assertNotEquals("tt9000001", c.getId());
        assertEquals("2", ((TextView) getField(bell(), "badge")).getText().toString());
        // Mark All Read: the count goes, the pill hides, the remote on Clear All.
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals("Mark All Read", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        idle(400);
        assertEquals(5, store.getList().getUnread()); // Notify Me and Home's Ready row untouched
        assertEquals(5, (int) getField(home, "notifyCount"));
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
        assertEquals(5, store.getList().getUnread());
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

    private NotifyStore openFriendsOverFullStockHistory() throws Exception {
        MainActivity home = home("home-plain.png", true);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        List<NotifyFilm> cards = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String id = "tt" + (9200000 + i);
            cards.add(film(id, "Stock " + i, "godzilla", now - 1000 - i, true, "4K · Web"));
            cards.add(friend(id, "Friend " + i, "inception", now - i, true, note("Maya", "rated", id, "★★★★", null, false)));
        }
        assertTrue(writeLog(store, cards));
        List<List<NotifyFilm>> visible = NotifyLog.INSTANCE.rows(store);
        assertEquals(50, visible.size());
        assertTrue(visible.stream().flatMap(List::stream).allMatch(card -> card.getFriend() != null));
        assertTrue(bell().getView().performClick());
        assertTrue(center().getOpen());
        // Act before the panel builds its delayed rows so the bulk action must include pending IDs.
        List<?> pending = getField(center(), "pending");
        assertFalse(pending.isEmpty());
        assertEquals(50, rows().size() + pending.size());
        assertEquals("Friend 0", rowTitle(0));
        return store;
    }

    private String rawStockHistory(NotifyStore store) {
        String raw = store.getPrefs().getString("showing:Releases:notify:log@p1", null);
        assertNotNull(raw);
        List<NotifyFilm> stock = NotifyLog.INSTANCE.readStock(new NotifyStore(store.getPrefs(), KEY), false);
        assertEquals(50, stock.size());
        assertTrue(stock.stream().allMatch(card -> card.getFriend() == null && card.getUnread()));
        return raw;
    }

    @Test public void markAllReadLeavesStockHistoryOutsideThePanelUnread() throws Exception {
        NotifyStore store = openFriendsOverFullStockHistory();
        String before = rawStockHistory(store);
        TextView action = text(root(), "Mark All Read");
        assertNotNull(action);
        assertTrue(action.performClick());
        assertEquals(before, rawStockHistory(store));
        List<NotifyFilm> visible = NotifyLog.INSTANCE.read(store);
        assertEquals(50, visible.size());
        assertTrue(visible.stream().allMatch(card -> card.getFriend() != null && !card.getUnread()));
    }

    @Test public void clearAllLeavesStockHistoryOutsideThePanelIntact() throws Exception {
        NotifyStore store = openFriendsOverFullStockHistory();
        String before = rawStockHistory(store);
        TextView action = text(root(), "Clear All");
        assertNotNull(action);
        assertTrue(action.performClick());
        assertEquals(before, rawStockHistory(store));
        List<NotifyFilm> exposed = NotifyLog.INSTANCE.read(store);
        assertEquals(50, exposed.size());
        assertTrue(exposed.stream().allMatch(card -> card.getFriend() == null && card.getUnread()));
        List<?> pending = getField(center(), "pending");
        assertEquals(50, rows().size() + pending.size());
        assertEquals("Stock 0", rowTitle(0));
        assertEquals("9+", ((TextView) getField(bell(), "badge")).getText().toString());
        assertTrue(text(root(), "Mark All Read").isShown());
    }

    @Test public void emptyStateWithNothingYet() throws Exception {
        MainActivity home = home("home-plain.png", true);
        writeLog(NotifyMe.INSTANCE.store(home, KEY), List.of());
        changed(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        assertNotNull(text(root(), "Titles that are ready, new episodes and friend activity show up here."));
        assertNull(text(root(), "Clear All"));
        View panel = getField(center(), "panel");
        assertTrue(panel.getHeight() < 600); // wraps its content
        shot("09-empty-state");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_UP); // the gear, the only header control (notifideas-20261219)
        assertSame(getField(center(), "gear"), focus());
    }

    @Test public void theBannerIsAWayInAndTheCenterTakesArrivals() throws Exception {
        MainActivity home = home("home.png", true);
        NotifyFilm ray = film("tt9000009", "Ray Gunn", "raygunn", now, true, "1080p");
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(store.write(store.getList().copy(appendFilm(store.getList(), ray), 0, 0, 0, Map.of(), store.getList().getEpisodes(), List.of(), List.of())));
        arrive(home, store, List.of(ray));
        TextView link = text(home.findViewById(android.R.id.content), "Notifications ›");
        assertNotNull(link);
        assertEquals(Screen.TUNGSTEN, link.getCurrentTextColor());
        assertEquals("4", ((TextView) getField(bell(), "badge")).getText().toString()); // as the reference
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
        assertTrue(store.write(store.getList().copy(store.getList().getFilms(), 0, 0, 0, Map.of(), appendEpisode(store.getList(), next), List.of(), List.of())));
        arrive(home, store, List.of(next.card()));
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
        assertTrue(store.write(store.getList().copy(store.getList().getFilms(), 0, 0, 0, Map.of(), appendEpisode(store.getList(), shogun), List.of(), List.of())));
        idle(300);
        arrive(title, store, List.of(shogun.card()));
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

    // ---------- fix pass (owner decisions 2, reviews, designer pre-check) ----------

    /** Only [cards] in the center's history, as the check would have logged them. */
    private void only(Screen s, NotifyFilm... cards) {
        assertTrue(writeLog(NotifyMe.INSTANCE.store(s, KEY), NotifyLog.INSTANCE.merged(List.of(), List.of(cards))));
        try { changed(s); } catch (Exception e) { throw new AssertionError(e); }
    }

    private void down(int code) { screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code)); }

    @Test public void clearingTheLastRowGivesTheRemoteToOpenNotifyMe() throws Exception {
        MainActivity home = home("home-plain.png", true);
        only(home, godzilla);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(rowClear(0), focus());
        down(KeyEvent.KEYCODE_DPAD_CENTER); // × on the only row: the empty state takes the remote at once, not after the fade
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        idle(400);
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        assertNotNull(text(root(), "All Caught Up"));
        key(KeyEvent.KEYCODE_BACK);
        // Clear All on a one-row list: the whole-list path, the remote on Open Notify Me with no wait.
        only(home, godzilla);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Clear All", ((TextView) focus()).getText().toString());
        down(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(0, ((ViewGroup) getField(center(), "list")).getChildCount());
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        assertTrue(NotifyMe.INSTANCE.store(home, KEY).getList().find("tt9000001").getNews()); // Notify Me untouched
    }

    @Test public void aLostSourceTakesItsRowAwayEvenWhileOpen() throws Exception {
        MainActivity home = home("home-plain.png", true);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Godzilla Minus Zero", rowTitle(0));
        assertSame(rowView(0), focus());
        // A check finds Godzilla's source gone while the center is open: its row goes, the count with it.
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        NotifyList list = store.getList();
        NotifyFilm g = list.find("tt9000001");
        assertTrue(store.write(list.replace(g, g.checked(System.currentTimeMillis(), false, null, null))));
        NotifyCenterKt.notifyChecked(home);
        idle(300);
        assertEquals("The Bear", rowTitle(0));
        assertSame(rowView(0), focus());
        assertNotNull(text(root(), "· 2 New"));
        assertEquals("2", ((TextView) getField(bell(), "badge")).getText().toString());
        assertEquals(2, NotifyLog.INSTANCE.unread(store));
    }

    @Test public void theCirclePopsFromZeroToOne() throws Exception {
        MainActivity home = home("home-plain.png", true);
        only(home);
        TextView badge = getField(bell(), "badge");
        assertEquals(View.INVISIBLE, badge.getVisibility());
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        NotifyLog.INSTANCE.add(store, List.of(godzilla));
        bell().show(NotifyLog.INSTANCE.unread(store));
        android.animation.ObjectAnimator pop = getField(bell(), "pop");
        assertNotNull(pop);
        assertTrue(pop.isStarted());
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals("1", badge.getText().toString());
    }

    @Test public void thePanelIsOpaqueAndTheEmptyStateCentred() throws Exception {
        MainActivity home = home("home-plain.png", true);
        only(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        View panel = getField(center(), "panel");
        android.graphics.drawable.GradientDrawable under =
            (android.graphics.drawable.GradientDrawable) ((android.graphics.drawable.LayerDrawable) panel.getBackground()).getDrawable(0);
        assertEquals(0xFF1E1A16, under.getColor().getDefaultColor()); // F3: nothing on the page shows through
        TextView caught = text(root(), "All Caught Up");
        int[] t = new int[2], p = new int[2];
        caught.getLocationInWindow(t);
        panel.getLocationInWindow(p);
        float mid = t[0] + caught.getTotalPaddingLeft() + caught.getLayout().getLineLeft(0) + caught.getLayout().getLineWidth(0) / 2f;
        assertEquals(p[0] + panel.getWidth() / 2f, mid, 3f); // F1: on the panel's centre, as the mock
        ViewGroup empty = getField(center(), "empty");
        ImageView bellArt = (ImageView) empty.getChildAt(0);
        Object mode = getField(bellArt.getColorFilter(), "mMode");
        assertEquals(android.graphics.PorterDuff.Mode.SRC_IN, mode); // F2: TEXT_3's grey, not white
    }

    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-xhdpi")
    public void longGermanPillsWrapUnderTheTitle() throws Exception {
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "de").commit();
        java.util.Locale.setDefault(java.util.Locale.GERMANY);
        MainActivity home = home("home-plain.png", true);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        View pills = getField(center(), "pills"), line = getField(center(), "titleLine"), count = getField(center(), "count");
        View clearAll = getField(center(), "clearAll"), panel = getField(center(), "panel");
        assertNotSame(line, pills.getParent()); // under the title
        assertTrue(count.getWidth() > 0); // "• 3 Neu" not squeezed out
        int[] c = new int[2], p = new int[2];
        clearAll.getLocationInWindow(c);
        panel.getLocationInWindow(p);
        assertTrue(c[0] + clearAll.getWidth() <= p[0] + panel.getWidth());
        assertTrue(((TextView) clearAll).getLayout().getEllipsisCount(0) == 0);
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(center(), "readAll"), focus()); // the order is the same
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(rowView(0), focus());
        // Mark All Read: the pills fit beside the title again and move there; the remote stays on Clear All (Fable re-check MUST).
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertSame(line, pills.getParent());
        assertSame(clearAll, focus());
        key(KeyEvent.KEYCODE_DPAD_CENTER); // OK acts in the center, never on the page under it
        assertTrue(center().getOpen());
        assertSame(getField(center(), "openNotifyMe"), focus()); // Clear All acted: the empty state
    }

    @Test public void inAMirroredLayoutTheArrowsAndTheSlideMirror() throws Exception {
        // The app doesn't mirror today (no supportsRtl), so Arabic lays out as English; were it to, the center follows.
        app.getApplicationInfo().flags |= android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL;
        try { mirrored(); } finally { app.getApplicationInfo().flags &= ~android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL; }
    }

    private void mirrored() throws Exception {
        MainActivity home = home("home-plain.png", true);
        View content = home.findViewById(android.R.id.content);
        content.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        content.requestLayout();
        idle(100);
        assertEquals(View.LAYOUT_DIRECTION_RTL, content.getLayoutDirection());
        bell().getView().requestFocus();
        bell().getView().performClick();
        View panel = getField(center(), "panel");
        assertTrue(panel.getTranslationX() < 0); // in from the left, where the panel hangs
        idle(400);
        assertSame(rowView(0), focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // toward the page's start: nothing
        assertSame(rowView(0), focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // the × is on the left
        assertSame(rowClear(0), focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(rowView(0), focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(getField(center(), "clearAll"), focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(getField(center(), "readAll"), focus());
    }

    @Test @Config(qualifiers = "ar-w960dp-h540dp-land-xhdpi")
    public void inArabicTheCircleStaysOnTheBellsCorner() throws Exception {
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "ar").commit();
        home("home-plain.png", true);
        View bellView = bell().getView();
        TextView badge = getField(bell(), "badge");
        assertEquals(View.LAYOUT_DIRECTION_LTR, bellView.getLayoutDirection()); // no supportsRtl: laid out as English
        assertEquals(bellView.getLeft() + 46, (int) badge.getX()); // so the circle sits where it does in English
    }

    /** A screen that steers Up itself (Home's rows, a title page's sections): from [from] to [to], whatever is above. */
    public static class SteerScreen extends Screen {
        View from, to;
        @Override public boolean dispatchKeyEvent(KeyEvent e) {
            if (notifyKeys$app(e)) return true;
            if (from != null && from.isFocused() && e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && e.getAction() == KeyEvent.ACTION_DOWN) {
                to.requestFocus();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
    }

    @Test public void theBannerTakesUpOnlyAfterTheScreenDeclines() throws Exception {
        ActivityController<SteerScreen> c = Robolectric.buildActivity(SteerScreen.class).setup();
        controller = c;
        SteerScreen s = c.get();
        screen = s;
        FrameLayout content = s.findViewById(android.R.id.content);
        View top = new View(s), lower = new View(s);
        for (View v : new View[]{top, lower}) v.setFocusable(true);
        FrameLayout.LayoutParams a = new FrameLayout.LayoutParams(100, 60), b = new FrameLayout.LayoutParams(100, 60);
        a.topMargin = 400; b.topMargin = 700; b.leftMargin = 600;
        content.addView(top, a);
        content.addView(lower, b);
        s.from = top; s.to = lower;
        top.requestFocus();
        NotifyStore store = seed(s, false);
        idle(300);
        arrive(s, store, List.of(godzilla));
        View banner = getField(NotifyMe.INSTANCE, "notice");
        assertNotNull(banner);
        key(KeyEvent.KEYCODE_DPAD_UP); // the screen moves the remote: it stays where the screen put it
        assertSame(lower, focus());
        assertFalse(banner.isFocused());
        assertFalse((boolean) getField(s, "asked")); // went through the center's keys once, then the screen's
        s.from = null;
        top.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_UP); // the screen declines: nothing above, the banner takes it
        assertSame(banner, focus());
    }

    @Test public void aLiftThatNeverCameIsForgotten() throws Exception {
        MainActivity home = home("home-plain.png", true);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        down(KeyEvent.KEYCODE_DPAD_CENTER); // OK on a row: the title page starts; its lift goes to that page, not here
        assertFalse(center().getOpen());
        shadowOf(home).getNextStartedActivity();
        // Back on Home: the next OK is a whole press, its lift not eaten.
        assertFalse(home.notifyKeys$app(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)));
        assertFalse(home.notifyKeys$app(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)));
    }

    @Test public void aRecreateKeepsTheRemoteOnTheBell() throws Exception {
        home("home-plain.png", true);
        bell().getView().requestFocus();
        controller.recreate();
        screen = controller.get();
        idle(500);
        assertSame(bell().getView(), focus());
    }

    /**
     * Fable SHOULD 5: the open with a full history (50 rows), timed here on the JVM (not a Shield: see build/report.md for the
     * on-TV measure). Prints the open (fill + attach), the first frame (measure, layout, draw) and each of 8 Downs.
     */
    @Test public void openCostWithFiftyRows() throws Exception {
        MainActivity home = home("home-plain.png", true);
        View decor = home.getWindow().getDecorView();
        for (int size : new int[]{8, 50}) {
        List<NotifyFilm> fifty = new ArrayList<>();
        for (int i = 0; i < size; i++) fifty.add(film(String.format("tt97%05d", i), "Film " + i, "x" + i, now - i * 3600_000L, i % 3 == 0, "4K · Web"));
        only(home, fifty.toArray(new NotifyFilm[0]));
        Bitmap frame = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        bell().getView().requestFocus();
        for (int warm = 0; warm < 2; warm++) { // the first open pays for class loading: time the second, as a TV would after one
            long t0 = System.nanoTime();
            bell().getView().performClick();
            long t1 = System.nanoTime();
            decor.measure(View.MeasureSpec.makeMeasureSpec(decor.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(decor.getHeight(), View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, decor.getWidth(), decor.getHeight());
            decor.draw(canvas);
            long t2 = System.nanoTime();
            decor.invalidate();
            decor.draw(canvas);
            long floor = System.nanoTime() - t2; // a frame with nothing new, for scale
            System.out.printf("OPENCOST rows=%d pass=%d plainFrame=%.1fms%n", size, warm, floor / 1e6);
            assertEquals(Math.min(size, 8), rows().size()); // a first screenful; the rest after the slide-in
            assertEquals(size > 8 ? "· 17 New" : "· 3 New", ((TextView) getField(center(), "count")).getText().toString()); // all counted
            long chunkWorst = 0;
            while (rows().size() < size) { // what the frames after the slide-in run: six rows each
                long r0 = System.nanoTime();
                callInstanceMethod(center(), "build", ClassParameter.from(int.class, 6));
                chunkWorst = Math.max(chunkWorst, System.nanoTime() - r0);
            }
            System.out.printf("OPENCOST rows=%d pass=%d restChunkWorst=%.1fms%n", size, warm, chunkWorst / 1e6);
            assertEquals(size, rows().size());
            idle(250);
            long worst = 0, over = 0;
            for (int i = 0; i < 8; i++) {
                long d0 = System.nanoTime();
                down(KeyEvent.KEYCODE_DPAD_DOWN);
                screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN));
                decor.measure(View.MeasureSpec.makeMeasureSpec(decor.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(decor.getHeight(), View.MeasureSpec.EXACTLY));
                decor.layout(0, 0, decor.getWidth(), decor.getHeight());
                decor.draw(canvas);
                long d = System.nanoTime() - d0;
                worst = Math.max(worst, d);
                if (d > 16_700_000L) over++;
                idle(200);
            }
            assertSame(rowView(Math.min(8, size - 1)), focus());
            System.out.printf("OPENCOST rows=%d pass=%d open=%.1fms firstFrame=%.1fms downWorst=%.1fms downsOver16.7=%d%n",
                size, warm, (t1 - t0) / 1e6, (t2 - t1) / 1e6, worst / 1e6, over);
            key(KeyEvent.KEYCODE_BACK);
        }
        }
    }

    // ---------- Settings › Notifications (notifideas-20261219) ----------

    private View gear() { return getField(center(), "gear"); }
    private static final String READY = "1.4-chadflix.27";

    /** As the update check leaves it: [version] waiting on GitHub (null: none, or installed). */
    private void available(String version) {
        android.content.SharedPreferences.Editor e = app.getSharedPreferences("updates", 0).edit();
        if (version == null) e.remove("available_version").remove("available_apk");
        else e.putString("available_version", version).putString("available_apk", "https://github.com/x/y.apk");
        e.commit();
    }

    @Test public void theGearIsAfterClearAllAndAloneOnceEmpty() throws Exception {
        MainActivity home = home("home-plain.png", true);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(gear().isShown());
        assertEquals("Notification Settings", gear().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals("Mark All Read", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(gear(), focus());
        shot("08-center-gear-focused");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // the end: it stays
        assertSame(gear(), focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("Clear All", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(rowView(0), focus());
        // Empty: Mark All Read and Clear All go, the gear stays; Up from Open Notify Me reaches it, Down comes back.
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_CENTER); // Clear All
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        assertNull(text(root(), "Clear All"));
        assertNull(text(root(), "Mark All Read"));
        assertTrue(gear().isShown());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(gear(), focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(gear(), focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Open Notify Me", ((TextView) focus()).getText().toString());
        gear().requestFocus(); // the reference shows it at rest: the remote on Open Notify Me
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        shot("08b-center-empty");
    }

    @Test public void theGearOpensSettingsNotificationsAndBackFindsTheBell() throws Exception {
        MainActivity home = home("home-plain.png", true);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        gear().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(center().getOpen());
        assertNull(root().getParent()); // no close animation: gone at once
        Intent next = shadowOf(home).getNextStartedActivity();
        assertEquals(SettingsActivity.class.getName(), next.getComponent().getClassName());
        assertEquals("NOTIFICATIONS", next.getStringExtra("group"));
        assertSame(bell().getView(), focus());
        // Back from Settings: Home again, the remote on the bell.
        controller.pause().stop();
        controller.restart().start().resume();
        idle(500);
        assertSame(bell().getView(), focus());
    }

    @Test public void aNewVersionIsOneRowOncePerVersionAndOpensAbout() throws Exception {
        version("1.4-chadflix.29");
        MainActivity home = home("home-plain.png", true);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        int before = NotifyLog.INSTANCE.read(store).size();
        available(READY);
        assertFalse(NotifyCenterKt.logUpdate(home)); // the design's .27 is older than the installed .29
        available("1.4-chadflix.30");
        assertTrue(NotifyCenterKt.logUpdate(home));
        assertFalse(NotifyCenterKt.logUpdate(home)); // once per version
        assertEquals(before + 1, NotifyLog.INSTANCE.read(store).size());
        NotifyFilm row = logged(store, "update:1.4-chadflix.30");
        assertEquals("ChadFlix 1.4-chadflix.30", row.getName());
        assertTrue(row.getUnread());
        // Cleared, it never comes back for that version.
        NotifyLog.INSTANCE.clear(store, java.util.Set.of(row.getId()));
        assertFalse(NotifyCenterKt.logUpdate(home));
        assertEquals(before, NotifyLog.INSTANCE.read(store).size());
        // A newer one: its own row. Installed (nothing newer waits): the row goes.
        available("1.4-chadflix.31");
        assertTrue(NotifyCenterKt.logUpdate(home));
        logged(store, "update:1.4-chadflix.31");
        available(null);
        assertTrue(NotifyCenterKt.logUpdate(home));
        for (NotifyFilm c : NotifyLog.INSTANCE.read(store)) assertNull(c.getId(), NotifyCenterKt.getUpdate(c));
        // App Updates off: nothing logged for a new version.
        app.getSharedPreferences("settings", 0).edit().putBoolean("updateAlerts", false).commit();
        available("1.4-chadflix.32");
        NotifyCenterKt.logUpdate(home);
        for (NotifyFilm c : NotifyLog.INSTANCE.read(store)) assertNull(c.getId(), NotifyCenterKt.getUpdate(c));
        // Switched on again with that version still waiting: its row now (review S2).
        app.getSharedPreferences("settings", 0).edit().putBoolean("updateAlerts", true).commit();
        assertTrue(NotifyCenterKt.logUpdate(home));
        logged(store, "update:1.4-chadflix.32");
        // On: the row reads as the design's and OK opens Settings › About (where the update dot leads).
        app.getSharedPreferences("settings", 0).edit().putBoolean("updateAlerts", true).commit();
        available("1.4-chadflix.33");
        assertTrue(NotifyCenterKt.logUpdate(home));
        changed(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("ChadFlix 1.4-chadflix.33", rowTitle(0));
        assertNotNull(text(root(), "Update Available  •  Install from Settings"));
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Intent next = shadowOf(home).getNextStartedActivity();
        assertEquals(SettingsActivity.class.getName(), next.getComponent().getClassName());
        assertEquals("ABOUT", next.getStringExtra("group"));
        assertFalse(logged(store, "update:1.4-chadflix.33").getUnread());
    }

    @Test public void theCenterWithTodaysKindsAndAnUpdate() throws Exception {
        MainActivity home = home("home-plain.png", true);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        List<NotifyFilm> log = new ArrayList<>(NotifyLog.INSTANCE.read(store));
        log.add(NotifyKinds.INSTANCE.updateCard("ChadFlix", READY, now - 3 * 3600_000L));
        assertTrue(writeLog(store, NotifyLog.INSTANCE.merged(List.of(), log)));
        changed(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(text(root(), "Update Available  •  Install from Settings"));
    }

    /** Review S3: a profile that never used Notify Me still sees the bell count an update's row. */
    @Test public void theBellCountsARowWithNoNotifyMeList() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        controller = c;
        MainActivity home = c.get();
        screen = home;
        idle(300);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        assertTrue(writeLog(store, List.of(NotifyKinds.INSTANCE.updateCard("ChadFlix", READY, now))));
        changed(home);
        assertEquals(1, (int) getField(bell(), "count"));
    }

    // ---------- Letterboxd friends and sign-in (notifideas-20261219 steps 2 and 3) ----------

    private NotifyFilm friend(String film, String name, String poster, long at, boolean unread, FriendNote note) {
        String id = note.getCount() > 1 ? "friend:*:" + note.getWho() + ":" + at : "friend:" + film + ":" + note.getWho();
        return new NotifyFilm(id, name, at, null, poster == null ? null : "/p-" + poster + ".jpg", null, null, at, at, at, true, unread,
            null, null, null, null, 0L, note);
    }

    private static FriendNote note(String who, String act, String film, String stars, String quote, boolean list) {
        return new FriendNote(who, act, film, stars, quote, list, 1, null, null);
    }

    /** Scene 5's friend rows and sign-in row with the kinds this build has (no AI Search, Airs Today or Paused). */
    private NotifyStore friendsLog(MainActivity home) {
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        long h = 3600_000L;
        List<NotifyFilm> log = new ArrayList<>();
        log.add(friend("tt9000003", "Inception", "inception", now - 12 * 60_000, true, note("Maya", "rated", "tt9000003", "★★★★½", null, false)));
        log.add(friend("tt9000002", "Dune: Part Two", "dune2", now - 40 * 60_000, true, note("Priya", "watched", "tt9000002", null, null, true)));
        log.add(friend("tt9000001", "Godzilla Minus Zero", "godzilla", now - 3 * h, true,
            note("Theo", "reviewed", "tt9000001", null, "Gorgeous and bleak.", false)));
        log.add(episode("tt8000002", 1002, "The Last of Us", "lastofus", 2, 7, "Convergence", now - 5 * h, true).card());
        log.add(film("tt9000009", "Ray Gunn", "raygunn", midnight - 6 * h, false, "1080p · Web"));
        log.add(friend("tt9000010", "Jordan", null, midnight - 7 * h, false,
            new FriendNote("Jordan", "rated", "tt9000010", null, null, false, 4, "Past Lives", null)));
        log.add(film("tt9000004", "Dune: Part Two", "dune2", midnight - 8 * h, false, "4K · Web"));
        log.add(NotifyKinds.INSTANCE.updateCard("ChadFlix", READY, midnight - 2 * 86_400_000L + 10 * h));
        log.add(FriendAlerts.INSTANCE.signedOut("Letterboxd", midnight - 3 * 86_400_000L + 10 * h));
        List<NotifyFilm> read = new ArrayList<>();
        for (NotifyFilm c : log) read.add(c);
        assertTrue(store.write(new NotifyList(List.of(), now, 0, 0, Map.of(), List.of(), List.of())));
        assertTrue(writeLog(store, NotifyLog.INSTANCE.merged(List.of(), read)));
        return store;
    }

    @Test public void theCenterWithFriendsAndASignInProblem() throws Exception {
        MainActivity home = home("home-plain.png", true);
        NotifyStore store = friendsLog(home);
        changed(home);
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Inception", rowTitle(0));
        assertNotNull(text(root(), "Maya Rated  •  4½ Stars"));
        assertNotNull(text(root(), "On Your Watchlist  •  Priya Watched It"));
        assertNotNull(text(root(), "Theo Reviewed  •  “Gorgeous and bleak.”"));
        shot("05-center-new-types");
        for (int i = 0; i < rows().size() - 1; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Letterboxd", rowTitle(rows().size() - 1));
        assertSame(rowView(rows().size() - 1), focus());
        assertNotNull(text(root(), "Jordan"));
        assertNotNull(text(root(), "Rated 4 Films  •  Past Lives and 3 More"));
        assertNotNull(text(root(), "Signed Out  •  Sign In to Keep Checking"));
        shot("05b-center-scrolled");
        // OK: the sign-in row opens Profile & Add-ons.
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Intent next = shadowOf(home).getNextStartedActivity();
        assertEquals(SettingsActivity.class.getName(), next.getComponent().getClassName());
        assertEquals("PROFILE", next.getStringExtra("group"));
        // A friend's row opens the film's title page; the burst its newest film.
        bell().getView().requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        next = shadowOf(home).getNextStartedActivity();
        assertEquals("tt9000003", next.getStringExtra("id"));
        assertFalse(logged(store, "friend:tt9000003:Maya").getUnread());
    }

    private void waitFor(java.util.function.BooleanSupplier done) throws Exception {
        for (int i = 0; i < 100 && !done.getAsBoolean(); i++) { Thread.sleep(20); idle(20); }
        assertTrue(done.getAsBoolean());
    }

    private static Meta entry(String id, String name, String header) throws Exception {
        return new Meta(new JSONObject().put("id", id).put("name", name).put("description", header), "letterboxd-friends");
    }

    private void friendsSource(MainActivity home, String path) throws Exception {
        JSONObject catalog = new JSONObject().put("type", "movie").put("id", "letterboxd-friends");
        JSONObject manifest = new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd")
            .put("catalogs", new JSONArray().put(catalog));
        Addon addon = new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1/" + path + "/manifest.json"));
        setField(home, "lastAddons", List.of(addon));
        callInstanceMethod(home, "configureBadge");
        assertNotNull(getField(home, "badgeSource"));
    }

    // The real serial cache queue has posted its answer, but the paused main looper hasn't delivered it.
    private void finishScan() throws Exception {
        ExecutorService reads = getStaticField(MainActivity.class, "cacheReads");
        reads.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }

    private MainActivity friendsHome() throws Exception {
        assertEquals("1", Profiles.INSTANCE.add(app, "Alex", "original", 0).getId());
        MainActivity home = home("home-plain.png", true);
        friendsSource(home, "first");
        app.getSharedPreferences("settings", 0).edit().putString("showing:Notifications:notifFriendSeen@1", "old").apply();
        return home;
    }

    private void visit(MainActivity home, List<Meta> row) {
        callInstanceMethod(home, "friendCount", ClassParameter.from(List.class, row), ClassParameter.from(boolean.class, true));
    }

    private MainActivity pendingFriends() throws Exception {
        MainActivity home = friendsHome();
        SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        feed(home, List.of(entry("tt9100001", "Film One", "Rated ★★★★ by Maya on 2026-12-12")));
        finishScan();
        assertEquals("old", prefs.getString("showing:Notifications:notifFriendSeen@1", null));
        assertFalse(prefs.contains("showing:Notifications:notifFriendNames@1"));
        assertFalse(app.getSharedPreferences("home", 0).contains("letterboxdSeen:1"));
        return home;
    }

    private void assertNoDelivery(String seen) {
        shadowOf(Looper.getMainLooper()).idle();
        SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        assertEquals(seen, prefs.getString("showing:Notifications:notifFriendSeen@1", null));
        assertFalse(prefs.contains("showing:Notifications:notifFriendNames@1"));
        assertFalse(prefs.getString("showing:Notifications:extraLog@1", "").contains("Maya"));
        assertFalse(app.getSharedPreferences("home", 0).contains("letterboxdSeen:1"));
    }

    @Test public void delayedFriendsCannotRestoreARemovedProfile() throws Exception {
        pendingFriends();
        Profiles.INSTANCE.remove(app, "1");
        assertNoDelivery(null);
    }

    @Test public void delayedFriendsCannotCrossIntoAReusedNumber() throws Exception {
        pendingFriends();
        Profiles.INSTANCE.remove(app, "1");
        assertEquals("1", Profiles.INSTANCE.add(app, "Bo", "replacement", 0).getId());
        assertNoDelivery(null);
    }

    @Test public void deletingAndReaddingEvenTheSameAccountStartsClean() throws Exception {
        pendingFriends();
        Profiles.INSTANCE.remove(app, "1");
        assertEquals("1", Profiles.INSTANCE.add(app, "Alex", "original", 0).getId());
        assertNoDelivery(null);
    }

    @Test public void switchingProfilesDropsTheAnswerAndSwitchingBackCanStillLogIt() throws Exception {
        MainActivity home = pendingFriends();
        Profiles.INSTANCE.setActive(app, "p1");
        assertNoDelivery("old");
        SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        assertFalse(prefs.contains("showing:Notifications:notifFriendSeen@p1"));
        assertFalse(prefs.contains("showing:Notifications:notifFriendNames@p1"));
        Profiles.INSTANCE.setActive(app, "1");
        feed(home, List.of(entry("tt9100001", "Film One", "Rated ★★★★ by Maya on 2026-12-12")));
        finishScan();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Maya", prefs.getString("showing:Notifications:notifFriendNames@1", null));
        assertTrue(prefs.getString("showing:Notifications:extraLog@1", "").contains("Maya"));
        assertTrue(app.getSharedPreferences("home", 0).contains("letterboxdSeen:1"));
    }

    @Test public void replacingTheFriendsSourceDropsItsPendingResult() throws Exception {
        MainActivity home = pendingFriends();
        friendsSource(home, "replacement");
        assertNoDelivery("old");
    }

    @Test public void signingBackInWithANewKeyDropsTheOldAnswer() throws Exception {
        pendingFriends();
        Profiles.INSTANCE.signIn(app, "1", "replacement");
        assertNoDelivery("old");
    }

    @Test public void finishingHomeDropsItsPendingResult() throws Exception {
        pendingFriends().finish();
        assertNoDelivery("old");
    }

    @Test public void aNewerFeedSupersedesTheScanButVisitingTheRowOnlyClearsTheBadge() throws Exception {
        MainActivity home = pendingFriends();
        List<Meta> next = List.of(entry("tt9100002", "Film Two", "Rated ★★★ by Theo on 2026-12-13"));
        feed(home, next);
        visit(home, next);
        finishScan();
        shadowOf(Looper.getMainLooper()).idle();
        SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        assertEquals("Theo", prefs.getString("showing:Notifications:notifFriendNames@1", null));
        assertFalse(prefs.getString("showing:Notifications:notifFriendSeen@1", "").contains("Maya"));
        String log = prefs.getString("showing:Notifications:extraLog@1", "");
        assertTrue(log.contains("Theo"));
        assertFalse(log.contains("Maya"));
        assertTrue(app.getSharedPreferences("home", 0).getString("letterboxdSeen:1", "").contains("Theo"));
        assertEquals(0, (int) getField(home, "friendsNew"));
    }

    @Test public void aRefreshQueuedAfterAVisitCountsOnlyTheUnvisitedFilm() throws Exception {
        MainActivity home = friendsHome();
        SharedPreferences visits = app.getSharedPreferences("home", 0);
        visits.edit().putString("letterboxdSeen:1", "earlier").apply();
        Meta maya = entry("tt9100001", "Film One", "Rated ★★★★ by Maya on 2026-12-12");
        Meta theo = entry("tt9100002", "Film Two", "Rated ★★★ by Theo on 2026-12-13");
        visit(home, List.of(maya));
        feed(home, List.of(theo, maya));
        finishScan();
        assertEquals("earlier", visits.getString("letterboxdSeen:1", null));
        shadowOf(Looper.getMainLooper()).idle();
        String seen = visits.getString("letterboxdSeen:1", "");
        assertTrue(seen.contains("earlier"));
        assertTrue(seen.contains("Maya"));
        assertFalse(seen.contains("Theo"));
        assertEquals(1, (int) getField(home, "friendsNew"));
        String log = app.getSharedPreferences("settings", 0).getString("showing:Notifications:extraLog@1", "");
        assertTrue(log.contains("Maya"));
        assertTrue(log.contains("Theo"));
    }

    @Test public void aQueuedVisitCannotRestoreADeletedProfilesBadge() throws Exception {
        MainActivity home = friendsHome();
        visit(home, List.of(entry("tt9100001", "Film One", "Rated ★★★★ by Maya on 2026-12-12")));
        finishScan();
        Profiles.INSTANCE.remove(app, "1");
        assertEquals("1", Profiles.INSTANCE.add(app, "Alex", "original", 0).getId());
        assertNoDelivery(null);
    }

    @Test public void hidingAndReshowingTheSameCatalogDropsAPendingVisit() throws Exception {
        MainActivity home = friendsHome();
        Object source = getField(home, "badgeSource");
        visit(home, List.of(entry("tt9100001", "Film One", "Rated ★★★★ by Maya on 2026-12-12")));
        finishScan();
        Settings.INSTANCE.setTabShown(home, "letterboxd", false);
        callInstanceMethod(home, "configureBadge");
        assertNull(getField(home, "badgeSource"));
        Settings.INSTANCE.setTabShown(home, "letterboxd", true);
        callInstanceMethod(home, "configureBadge");
        assertSame(source, getField(home, "badgeSource"));
        assertNoDelivery("old");
    }

    @Test public void homesFriendFeedFillsTheBellOnceAndTheBannerOnlyAtAllAlerts() throws Exception {
        MainActivity home = home("home-plain.png", true);
        friendsSource(home, "first");
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        android.content.SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        int rows = NotifyLog.INSTANCE.rows(store).size();
        Meta maya = entry("tt9100001", "Film One", "Rated ★★★★ by Maya on 2026-12-12");
        Meta theo = entry("tt9100002", "Film Two", "Rated ★★★ by Theo on 2026-12-13");
        Meta sam = entry("tt9100003", "Film Three", "Rated ★★½ by Sam on 2026-12-14");
        feed(home, List.of(maya)); // first sight: marked, no rows
        waitFor(() -> prefs.contains("showing:Notifications:notifFriendSeen@p1"));
        assertEquals(rows, NotifyLog.INSTANCE.rows(store).size());
        feed(home, List.of(theo, maya));
        waitFor(() -> NotifyLog.INSTANCE.rows(store).size() == rows + 1);
        assertEquals("Film Two", NotifyLog.INSTANCE.read(store).get(0).getName());
        assertNull(notification()); // the default level: no banner for a friend
        feed(home, List.of(theo, maya)); // the same feed again: nothing new
        idle(300);
        assertEquals(rows + 1, NotifyLog.INSTANCE.rows(store).size());
        prefs.edit().putString("popupBanner", "all").commit();
        feed(home, List.of(sam, theo, maya));
        waitFor(() -> notification() != null);
        NotifyMe.INSTANCE.hide();
        // Signed out: one row, and at All Alerts its banner (review S2); signed in again, it goes.
        feed(home, List.of(entry("letterboxd-session-expired", "Session Expired", "Sign in again")));
        waitFor(() -> find(store, "signin:letterboxd") != null);
        waitFor(() -> notification() != null);
        NotifyMe.INSTANCE.hide();
        feed(home, List.of(sam, theo, maya));
        waitFor(() -> find(store, "signin:letterboxd") == null);
    }

    /** The notification in the corner; Home here is offline, and its own error card shares the place. */
    private Object notification() { return NotifyMe.INSTANCE.getErrorUp() ? null : getField(NotifyMe.INSTANCE, "notice"); }

    private void feed(MainActivity home, List<Meta> metas) {
        callInstanceMethod(home, "friendCount", ClassParameter.from(List.class, metas), ClassParameter.from(boolean.class, false));
    }

    @Test public void aKindSwitchedOffShowsNoRowAndNoBannerAndBellOnlyKeepsTheRow() throws Exception {
        MainActivity home = home("home.png", true);
        NotifyStore store = NotifyMe.INSTANCE.store(home, KEY);
        android.content.SharedPreferences prefs = app.getSharedPreferences("settings", 0);
        NotifyFilm ray = film("tt9000009", "Ray Gunn", "raygunn", now, true, "1080p");
        int rows = NotifyLog.INSTANCE.rows(store).size();
        prefs.edit().putBoolean("showing:Notifications:notifyAlerts@p1", false).commit();
        arrive(home, store, List.of(ray));
        assertNull(notification());
        assertNull(find(store, "tt9000009"));
        // Off also hides the films already in the center, and the bell follows; nothing is deleted (review S1).
        for (NotifyFilm f : NotifyLog.INSTANCE.read(store)) if (f.getEpisode() == null) assertFalse(visibleIn(store, f));
        EpisodeNotice ep = episode("tt8000005", 1005, "Shōgun", "shogun", 2, 1, "Rising Tide", now, true);
        prefs.edit().putBoolean("showing:Notifications:notifyAlerts@p1", true).putBoolean("episodeAlerts@p1", false).commit();
        arrive(home, store, List.of(ep.card()));
        assertNull(notification());
        assertNull(find(store, ep.card().getId()));
        // Bell Only: the row and the count, no banner. The default level: the banner too.
        prefs.edit().putBoolean("episodeAlerts@p1", true).putString("popupBanner", "bell").commit();
        arrive(home, store, List.of(ray));
        assertNull(notification());
        assertEquals("Ray Gunn", logged(store, "tt9000009").getName());
        assertEquals(rows + 1, NotifyLog.INSTANCE.rows(store).size());
        prefs.edit().putString("popupBanner", "default").commit();
        arrive(home, store, List.of(ep.card()));
        assertNotNull(notification());
        NotifyMe.INSTANCE.hide();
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
    /** As a check delivers: the history first, then the bell and an open center, then the banner. */
    private static void arrive(Screen s, NotifyStore store, List<NotifyFilm> arrivals) {
        NotifyLog.INSTANCE.add(store, arrivals);
        NotifyCenterKt.notifyChecked(s);
        NotifyKt_nowWatchable(s, arrivals);
    }

    private static boolean visibleIn(NotifyStore store, NotifyFilm f) {
        for (List<NotifyFilm> r : NotifyLog.INSTANCE.rows(store)) for (NotifyFilm c : r) if (c.getId().equals(f.getId())) return true;
        return false;
    }

    private static NotifyFilm find(NotifyStore store, String id) {
        for (NotifyFilm c : NotifyLog.INSTANCE.read(store)) if (c.getId().equals(id)) return c;
        return null;
    }

    private static NotifyFilm logged(NotifyStore store, String id) {
        for (NotifyFilm c : NotifyLog.INSTANCE.read(store)) if (c.getId().equals(id)) return c;
        throw new AssertionError(id);
    }

    private static void NotifyKt_nowWatchable(Screen s, List<NotifyFilm> arrivals) { NotifyMeKt.nowWatchable(s, arrivals); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); }
}
