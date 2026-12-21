package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import kotlin.Pair;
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
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/**
 * My Lists, the redesign (mylists-20261219): the rail and the Index over the content, the catalogue of list cards, an opened
 * list, Notify Me's Showing tile, empty states, the hold-OK menu, Show on a Page, a list pinned to My Lists, and Settings ›
 * Customize Home › My Lists. Fixture lists and titles only (no posters: the grey boxes of the mock's grey renders). With
 * -PvoiceFrames=<dir>, each scene is saved at 1920 x 1080 under its reference render's name.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MyListsScenesTest {
    private static final String KEY = "showing:Releases:notify@p1";
    private final Context app = RuntimeEnvironment.getApplication();
    private final long now = System.currentTimeMillis();
    private ActivityController<? extends Screen> controller;
    private Screen screen;
    private String api;

    @Before public void setup() throws Exception {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        JSONArray profiles = new JSONArray().put(new JSONObject().put("id", "p1").put("name", "Dana")
            .put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "ml-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "ml-fixture").commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "ml_http"));
        api = Stremio.INSTANCE.getAPI$app();
        Stremio.INSTANCE.setAPI$app("http://127.0.0.1:9/api/"); // nothing answers: no account is read
    }

    @After public void close() {
        android.app.Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        Stremio.INSTANCE.setAPI$app(api);
    }

    // ---------- the sample: the mock's lists ----------

    private static WatchTitle title(String id, String type, String name, String year) {
        return new WatchTitle(id, type, name, null, null, year, null, List.of(), null, null, null, null);
    }

    private static WatchTitle part(String show, String name, int season, Integer episode) {
        return new WatchTitle(show + ":" + season + (episode == null ? "" : ":" + episode), "series", name, null, null, "2024", null, List.of(),
            null, null, null, new SavedPart(show, season, episode, null, episode == null ? null : "Episode " + episode, 8, null));
    }

    private void seed(Screen s, boolean full) {
        if (!full) return;
        NotifyStore store = NotifyMe.INSTANCE.store(s, KEY);
        long day = LocalDate.now().plusDays(3).toEpochDay();
        List<NotifyFilm> films = List.of(
            new NotifyFilm("tt9000001", "Title 1", now - 1000, "2025", null, null, null, now, now, now, true, true, "Torrentio", "4K · Web"),
            new NotifyFilm("tt9000002", "Title 2", now - 2000, "2025", null, null, null, now, now, now, true, true, "Torrentio", "1080p · Web"),
            new NotifyFilm("tt9000003", "Title 3", now - 3000, "2025", null, null, null, now, now, now, true, true, "Torrentio", "4K · Web"),
            new NotifyFilm("tt9000004", "Title 4", now - 4000, "2026", null, null, day, 0L, 0L, 0L, false, false, null, null));
        assertTrue(store.write(new NotifyList(films, now, 0, 0, Map.of())));
        Watchlists lists = Settings.INSTANCE.watchlists$app(s);
        lists.create("Weekend Movies", null);
        for (int i = 1; i <= 18; i++) lists.toggle("Weekend Movies", title("tt80000" + (10 + i), "movie", "Title " + i, "2025"));
        lists.create("Date Night", null);
        for (int i = 1; i <= 9; i++) lists.toggle("Date Night", title("tt81000" + (10 + i), "movie", "Title " + i, "2024"));
        for (int i = 1; i <= 2; i++) lists.toggleLike(part("tt7000001", "Show One", i, null));
        for (int i = 1; i <= 3; i++) lists.toggleLike(part("tt7000002", "Show Two", 1, i));
    }

    private static List<JSONObject> library() throws Exception {
        List<JSONObject> all = new ArrayList<>();
        for (int i = 1; i <= 12; i++) all.add(Library.INSTANCE.newItem("tt60000" + (10 + i), "movie", "Title " + i, null));
        for (int i = 1; i <= 7; i++) all.add(Library.INSTANCE.newItem("tt61000" + (10 + i), "series", "Show " + i, null));
        for (JSONObject e : all) Library.INSTANCE.setInList(e, true); // liked
        return all;
    }

    /** Letterboxd's lists, as the Stremboxd add-on's saved answers would give them. */
    private void letterboxd(MainActivity home) throws Exception {
        String[][] specs = {{"letterboxd-watchlist", "Watchlist", "87"}, {"letterboxd-watchlist-anna", "Anna", "120"},
            {"letterboxd-watchlist-ben", "Ben", "92"}, {"letterboxd-list-horror", "Horror Essentials", "41"},
            {"letterboxd-list-criterion", "Criterion Gaps", "63"}, {"letterboxd-list-comfort", "Comfort Rewatches", "17"}};
        letterboxd(home, specs);
    }

    private void letterboxd(MainActivity home, String[][] specs) throws Exception {
        JSONObject manifest = new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd").put("catalogs", new JSONArray());
        Addon addon = new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1/manifest.json"));
        List<Pair<Addon.Catalog, List<Meta>>> lists = new ArrayList<>();
        for (String[] spec : specs) {
            List<Meta> metas = new ArrayList<>();
            for (int i = 1; i <= Integer.parseInt(spec[2]); i++)
                metas.add(new Meta(new JSONObject().put("id", "tt5" + spec[0].hashCode() % 1000 + "_" + i).put("type", "movie")
                    .put("name", "Title " + i).put("releaseInfo", "2025"), null));
            lists.add(new Pair<>(new Addon.Catalog(addon, "movie", spec[0], spec[1], false, List.of(), Map.of()), metas));
        }
        Map<String, Long> at = new java.util.HashMap<>();
        for (String[] spec : specs) at.put("lbx:" + spec[0], now - 2 * 3_600_000L);
        setField(home, "lbxAt", at);
        JSONArray seen = new JSONArray();
        for (Meta m : lists.get(0).getSecond().subList(5, lists.get(0).getSecond().size())) seen.put(m.getId());
        for (Pair<Addon.Catalog, List<Meta>> l : lists) if (l != lists.get(0)) {
            JSONArray all = new JSONArray();
            for (Meta m : l.getSecond()) all.put(m.getId());
            app.getSharedPreferences("settings", 0).edit().putString(Settings.INSTANCE.profileKey(app, "showing:MyLists:lbxSeen:lbx:" + l.getFirst().getId()), all.toString()).commit();
        }
        app.getSharedPreferences("settings", 0).edit().putString(Settings.INSTANCE.profileKey(app, "showing:MyLists:lbxSeen:lbx:letterboxd-watchlist"), seen.toString()).commit();
        Object entries = callInstanceMethod(home, "letterboxdEntries", ClassParameter.from(List.class, lists));
        setField(home, "lbxLists", entries);
        setField(home, "lbxLoading", false);
        setField(home, "lbxConnected", true);
    }

    private MainActivity myLists(boolean full, boolean large) throws Exception {
        if (large) app.getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit();
        Settings.INSTANCE.setTabShown(app, "library", true);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class, new Intent().putExtra("page", "My Alder")).setup();
        controller = c;
        MainActivity home = c.get();
        screen = home;
        idle(300);
        seed(home, full);
        callInstanceMethod(home, "readNotify");
        setField(home, "library", full ? library() : List.of());
        if (full) letterboxd(home); else { setField(home, "lbxLists", List.of()); setField(home, "lbxLoading", false); setField(home, "lbxConnected", false); }
        callInstanceMethod(home, "redrawLibrary");
        idle(300);
        View lists = view();
        assertNotNull("My Lists is on screen", lists);
        // Offline here, so the page also says it couldn't load the Stremio library: hidden, as with a signed-in account.
        ViewGroup content = getField(home, "content");
        View slot = getField(home, "librarySlot");
        for (int i = 0; i < content.getChildCount(); i++) if (content.getChildAt(i) != slot) content.getChildAt(i).setVisibility(View.GONE);
        Map<Object, View> nav = getField(home, "navItems");
        Object page = getStaticField(Class.forName("dev.alder.MainActivity$Page"), "LIBRARY");
        assertTrue(nav.get(page).requestFocus()); // the remote starts on My Lists in the top bar
        idle(200);
        if (full) {
            HomeStyle.INSTANCE.setRowOn(home, "Lists:Movies", "notify", true);
            HomeStyle.INSTANCE.setRowOn(home, "Lists:Shows", "notify", true);
            callInstanceMethod(home, "redrawLibrary");
            idle(300);
        }
        return home;
    }

    private MyListsView view() { return getField(screen, "myLists"); }

    // ---------- helpers ----------

    private void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); }

    private void key(int code) {
        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        idle(400);
    }

    private void hold() {
        long t = android.os.SystemClock.uptimeMillis();
        screen.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0));
        screen.dispatchKeyEvent(new KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1));
        screen.dispatchKeyEvent(new KeyEvent(t, t + 600, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0));
        idle(400);
    }

    private View focus() { return screen.getWindow().getDecorView().findFocus(); }

    private Object tag() { View f = focus(); return f == null ? null : f.getTag(); }

    private void focusTag(String tag) {
        View v = view().findViewWithTag(tag);
        assertNotNull(tag, v);
        assertTrue(tag, v.requestFocus());
        idle(400);
    }

    private static String words(View v) {
        if (v instanceof TextView) return ((TextView) v).getText() + "\n";
        StringBuilder b = new StringBuilder();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) b.append(words(((ViewGroup) v).getChildAt(i)));
        return b.toString();
    }

    private void shot(String name) throws Exception {
        idle(500);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View root = screen.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        android.app.Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) { // the menus draw over the dimmed page where the TV puts them (centred unless anchored)
            View dv = d.getWindow().getDecorView();
            android.view.WindowManager.LayoutParams lp = d.getWindow().getAttributes();
            if ((lp.flags & android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0)
                c.drawColor(android.graphics.Color.argb(Math.round(lp.dimAmount * 255), 0, 0, 0));
            int g = android.view.Gravity.getAbsoluteGravity(lp.gravity, View.LAYOUT_DIRECTION_LTR);
            int h = g & android.view.Gravity.HORIZONTAL_GRAVITY_MASK, v = g & android.view.Gravity.VERTICAL_GRAVITY_MASK;
            int x = h == android.view.Gravity.LEFT ? lp.x : h == android.view.Gravity.RIGHT ? root.getWidth() - dv.getWidth() - lp.x
                : (root.getWidth() - dv.getWidth()) / 2 + lp.x;
            int y = v == android.view.Gravity.TOP ? lp.y : v == android.view.Gravity.BOTTOM ? root.getHeight() - dv.getHeight() - lp.y
                : (root.getHeight() - dv.getHeight()) / 2 + lp.y;
            c.save(); c.translate(x, y); dv.draw(c); c.restore();
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    // ---------- scenes and keys ----------

    @Test public void catalogueFilterChangesVisibleCards() throws Exception {
        myLists(true, false);
        String tag = "card:lbx:letterboxd-list-comfort";
        assertNotNull(view().findViewWithTag(tag));
        focusTag("pill:0");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        click(ShadowDialog.getLatestDialog(), "With Updates");
        assertNull(view().findViewWithTag(tag));
        assertNotNull(view().findViewWithTag("card:lbx:letterboxd-watchlist"));
    }

    @Test public void catalogueSortChangesVisibleOrder() throws Exception {
        myLists(true, false);
        focusTag("pill:1");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        click(ShadowDialog.getLatestDialog(), "A–Z");
        View comfort = view().findViewWithTag("card:lbx:letterboxd-list-comfort");
        View horror = view().findViewWithTag("card:lbx:letterboxd-list-horror");
        int[] c = new int[2], h = new int[2];
        comfort.getLocationOnScreen(c);
        horror.getLocationOnScreen(h);
        assertTrue(c[1] < h[1] || (c[1] == h[1] && c[0] < h[0]));
    }

    @Test public void disabledLetterboxdListDisappearsEvenWhenCachedAndPinned() throws Exception {
        MainActivity home = myLists(true, false);
        String id = "letterboxd-list-comfort";
        HomeStyle.INSTANCE.setRowOn(home, "Lists:My Lists", "lbx:" + id, true);
        HomeStyle.INSTANCE.setRowOn(home, "Letterboxd", id, false);
        callInstanceMethod(home, "redrawLibrary");
        idle(300);
        assertNull(view().findViewWithTag("card:lbx:" + id));
        assertNull(view().findViewWithTag("pin:lbx:" + id + ":0"));
        assertNotNull(view().findViewWithTag("card:lbx:letterboxd-watchlist"));
    }

    private void redraw(MainActivity home) {
        callInstanceMethod(home, "redrawLibrary");
        idle(300);
    }

    private static int countTag(View root, String tag) {
        int count = tag.equals(root.getTag()) ? 1 : 0;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++)
            count += countTag(((ViewGroup) root).getChildAt(i), tag);
        return count;
    }

    private void assertPinnedRailAndOneSoftRow() {
        Object side = getField(view(), "side");
        assertEquals(ListSource.PINNED, getField(side, "litGroup"));
        List<?> rows = getField(side, "rows");
        int soft = 0;
        for (Object row : rows) if (Boolean.TRUE.equals(getField(row, "soft"))) {
            soft++;
            assertEquals(ListSource.PINNED, getField(row, "group"));
        }
        assertEquals("Only the current Pinned row is highlighted", 1, soft);
    }

    @Test public void compactPinsAppearOnceAndIndexReturnsFocusToTheirCards() throws Exception {
        MainActivity home = myLists(true, false);
        String id = "lbx:letterboxd-watchlist", other = "wl:Weekend Movies";
        for (String pin : List.of(id, other)) HomeStyle.INSTANCE.setRowOn(home, "Lists:My Lists", pin, true);
        HomeStyle.INSTANCE.saveRowOrder(home, "Lists:My Lists", List.of(id, other));
        redraw(home);
        assertEquals(1, countTag(view(), "head:PINNED"));
        assertEquals(1, countTag(view(), "card:" + id));
        assertEquals(1, countTag(view(), "card:" + other));
        assertNull(view().findViewWithTag("pin:" + id + ":0"));
        View card = view().findViewWithTag("card:" + id);
        String metadata = words((View) card.getParent());
        assertTrue(metadata, metadata.contains("87 Titles · 5 New") && metadata.contains("On My Lists") && metadata.contains("Updated"));
        focusTag("card:" + id);
        shot("17-compact-pins");
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("src:PINNED", tag());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("sub:PINNED:" + id, tag());
        assertNull(view().findViewWithTag("sub:LETTERBOXD:" + id));
        shot("18-compact-pins-index");
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("card:" + id, tag());
        assertPinnedRailAndOneSoftRow();
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("sub:PINNED:" + other, tag());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("card:" + other, tag());
        assertTrue("Index Right scrolls the second pin into view", focus().getGlobalVisibleRect(new android.graphics.Rect()));
        key(KeyEvent.KEYCODE_DPAD_LEFT); // second card to first card
        assertEquals("card:" + id, tag());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // first card to its Index sub-row
        assertEquals("sub:PINNED:" + id, tag());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("poster:0", tag());
        assertTrue(words(view()).contains("1 of 87")); // full list, beyond the old 20-title strip
        assertPinnedRailAndOneSoftRow();
        shot("19-compact-pin-opened");
        key(KeyEvent.KEYCODE_BACK);
        assertEquals("card:" + id, tag());
    }

    @Test public void unpinFromCompactCardRestoresSourceCardAndKeepsFocus() throws Exception {
        MainActivity home = myLists(true, false);
        String id = "wl:Weekend Movies";
        HomeStyle.INSTANCE.setRowOn(home, "Lists:My Lists", id, true);
        redraw(home);
        focusTag("card:" + id);
        hold();
        android.app.Dialog menu = ShadowDialog.getLatestDialog();
        assertTrue(words(menu.getWindow().getDecorView()).contains("Open"));
        shot("20-compact-pin-actions");
        click(menu, "Show on a Page…");
        android.app.Dialog pages = ShadowDialog.getLatestDialog();
        click(pages, "My Lists");
        pages.dismiss();
        idle(300);
        assertFalse(HomeStyle.INSTANCE.rowsOn(home, "Lists:My Lists").optBoolean(id, false));
        assertNull(view().findViewWithTag("head:PINNED"));
        assertNull(view().findViewWithTag("src:PINNED"));
        assertEquals(1, countTag(view(), "card:" + id));
        assertEquals("card:" + id, tag());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("src:WATCHLISTS", tag());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("card:" + id, tag());
        shot("21-unpinned-source-card");
    }

    @Test public void emptyPinHidesUntilPopulatedWithoutLosingPreference() throws Exception {
        MainActivity home = myLists(false, false);
        Watchlists lists = Settings.INSTANCE.watchlists$app(home);
        lists.create("Empty Pin", null);
        String id = "wl:Empty Pin";
        HomeStyle.INSTANCE.setRowOn(home, "Lists:My Lists", id, true);
        redraw(home);
        assertNull(view().findViewWithTag("head:PINNED"));
        assertNull(view().findViewWithTag("src:PINNED"));
        assertNull(view().findViewWithTag("card:" + id));
        assertTrue(HomeStyle.INSTANCE.rowsOn(home, "Lists:My Lists").optBoolean(id, false));
        shot("22-empty-pin-hidden");
        WatchTitle title = title("tt8999999", "movie", "Added Later", "2025");
        lists.toggle("Empty Pin", title);
        redraw(home);
        assertNotNull(view().findViewWithTag("head:PINNED"));
        assertEquals(1, countTag(view(), "card:" + id));
        focusTag("card:" + id);
        shot("23-empty-pin-populated");
        lists.toggle("Empty Pin", title);
        redraw(home);
        assertNull(view().findViewWithTag("head:PINNED"));
        assertNull(view().findViewWithTag("src:PINNED"));
        assertNull(view().findViewWithTag("card:" + id));
        assertTrue(HomeStyle.INSTANCE.rowsOn(home, "Lists:My Lists").optBoolean(id, false));
        assertNotNull("Removing the focused pin leaves usable focus", focus());
        assertTrue("Focus remains attached", focus().isAttachedToWindow());
        shot("24-pin-emptied-again");
    }

    @Test public void letterboxdLikedAndDiaryToggleOffAndOnWithCachedPins() throws Exception {
        MainActivity home = myLists(true, false);
        String[] ids = {"letterboxd-liked", "letterboxd-liked-films", "letterboxd-diary"};
        letterboxd(home, new String[][] {{ids[0], "Liked Movies", "8"}, {ids[1], "Liked Movies", "9"}, {ids[2], "Recent Diary", "7"}});
        Object cached = getField(home, "lbxLists");
        for (String id : ids) HomeStyle.INSTANCE.setRowOn(home, "Lists:My Lists", "lbx:" + id, true);
        redraw(home);
        for (String id : ids) {
            assertEquals(1, countTag(view(), "card:lbx:" + id));
            HomeStyle.INSTANCE.setRowOn(home, "Letterboxd", id, false);
            redraw(home);
            assertNull(view().findViewWithTag("card:lbx:" + id));
            for (String other : ids) if (!other.equals(id)) assertEquals(1, countTag(view(), "card:lbx:" + other));
            assertTrue(HomeStyle.INSTANCE.rowsOn(home, "Lists:My Lists").optBoolean("lbx:" + id, false));
            shot("25-" + id + "-off");
            HomeStyle.INSTANCE.setRowOn(home, "Letterboxd", id, true);
            redraw(home);
            assertSame("Re-enabling uses the existing cache", cached, getField(home, "lbxLists"));
            assertEquals(1, countTag(view(), "card:lbx:" + id));
            focusTag("card:lbx:" + id);
            shot("26-" + id + "-on");
        }
        // Source cards obey the same toggles when these lists are no longer pinned.
        for (String id : ids) HomeStyle.INSTANCE.setRowOn(home, "Lists:My Lists", "lbx:" + id, false);
        redraw(home);
        assertNull(view().findViewWithTag("src:PINNED"));
        for (String id : ids) {
            HomeStyle.INSTANCE.setRowOn(home, "Letterboxd", id, false);
            redraw(home);
            assertNull(view().findViewWithTag("card:lbx:" + id));
            HomeStyle.INSTANCE.setRowOn(home, "Letterboxd", id, true);
            redraw(home);
            assertEquals(1, countTag(view(), "card:lbx:" + id));
        }
        assertSame(cached, getField(home, "lbxLists"));
        focusTag("card:lbx:letterboxd-diary");
        shot("27-letterboxd-source-toggles-restored");
    }

    @Test public void catalogueRailIndexAndOpenedList() throws Exception {
        MainActivity home = myLists(true, false);
        key(KeyEvent.KEYCODE_DPAD_DOWN); // from the top bar to the bar's first pill
        key(KeyEvent.KEYCODE_DPAD_DOWN); // and the first card
        assertEquals("card:notify", tag());
        String page = words(view());
        assertTrue(page, page.contains("Notify Me") && page.contains("Watchlists") && page.contains("Weekend Movies") && page.contains("Liked Movies")
            && page.contains("Friends’ Watchlists") && page.contains("On 2 Pages") && page.contains("1 Waiting · Updated Today")
            && page.contains("Updated Just Now") && page.contains("87 Titles · 5 New"));
        shot("01-my-lists-top");
        shot("14-rail-collapsed");
        // Left: the Index opens over the content on Notify Me; nothing in the content moved.
        View card = view().findViewWithTag("card:notify:waiting"); // not focused either time, so no grow
        int[] before = new int[2];
        card.getLocationOnScreen(before);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("src:NOTIFY", tag());
        int[] after = new int[2];
        card.getLocationOnScreen(after);
        assertArrayEquals(before, after);
        // Down to Letterboxd, OK opens its lists, Down onto the first.
        key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("src:LETTERBOXD", tag());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("sub:LETTERBOXD:lbx:letterboxd-watchlist", tag());
        shot("03-index-jump");
        // OK opens the list; its first poster has the remote and the Index closes.
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("poster:0", tag());
        String list = words(view());
        // The two-hour fixture is on the previous calendar day during overnight runs.
        boolean sameDay = java.time.Instant.ofEpochMilli(now - 2 * 3_600_000L)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate().equals(LocalDate.now());
        String updated = sameDay ? "Updated 2 Hours Ago" : "Updated Yesterday";
        assertTrue(list, list.contains("Watchlist") && list.contains("1 of 87") && list.contains("87 Titles · 5 New · " + updated)
            && list.contains("New"));
        shot("02-list-opened");
        shot("15-rail-list");
        // Down a row: "8 of 87", and the caption keeps its band (the row below doesn't move).
        View below = view().findViewWithTag("poster:7");
        int[] b1 = new int[2];
        below.getLocationOnScreen(b1);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("poster:7", tag());
        key(KeyEvent.KEYCODE_DPAD_UP);
        int[] b2 = new int[2];
        below.getLocationOnScreen(b2);
        assertEquals(b1[0], b2[0]);
        // Left from the first poster: the Index over the list, on its row; Back: the poster again.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("sub:LETTERBOXD:lbx:letterboxd-watchlist", tag());
        shot("16-rail-open");
        key(KeyEvent.KEYCODE_BACK);
        assertEquals("poster:0", tag());
        // Back: the catalogue, on this list's card.
        key(KeyEvent.KEYCODE_BACK);
        assertEquals("card:lbx:letterboxd-watchlist", tag());
    }

    @Test public void notifyMeShowingTileAndShowOnAPage() throws Exception {
        myLists(true, false);
        key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("poster:tile", tag()); // the Showing tile, then the titles
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("poster:1", tag());
        shot("07-notify-me-opened");
        // Hold OK on the Weekend Movies card: Open, Show on a Page…, Rename, Delete.
        key(KeyEvent.KEYCODE_BACK);
        focusTag("card:wl:Weekend Movies");
        hold();
        android.app.Dialog menu = ShadowDialog.getLatestDialog();
        assertTrue(menu.isShowing());
        String rows = words(menu.getWindow().getDecorView());
        assertTrue(rows, rows.contains("Open") && rows.contains("Show on a Page…") && rows.contains("Rename") && rows.contains("Delete"));
        shot("11-hold-ok-menu");
        click(menu, "Show on a Page…");
        shot("04-show-on-a-page");
        android.app.Dialog pages = ShadowDialog.getLatestDialog();
        String pageRows = words(pages.getWindow().getDecorView());
        assertTrue(pageRows, !pageRows.contains("Home\n") && pageRows.contains("Movies") && pageRows.contains("Weekend Movies")
            && pageRows.contains("Customize Home…"));
        click(pages, "My Lists");
        assertTrue(HomeStyle.INSTANCE.rowsOn(screen, "Lists:My Lists").optBoolean("wl:Weekend Movies"));
        shot("04b-my-lists-pinned");
        pages.dismiss();
        idle(300);
        assertNotNull(view().findViewWithTag("src:PINNED"));
        focusTag("card:wl:Weekend Movies");
        shot("12-pinned-row");
    }

    @Test public void plainOkOnUnresolvedNotifyFilmAlignsTitleWithAction() throws Exception {
        MainActivity home = myLists(true, false);
        NotifyFilm film = new NotifyFilm("tmdb:123", "Up", now);
        assertTrue(NotifyMe.INSTANCE.store(home, KEY).write(new NotifyList(List.of(film), now, 0, 0, Map.of())));
        callInstanceMethod(home, "readNotify");
        callInstanceMethod(home, "redrawLibrary");
        idle(300);
        focusTag("card:notify");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        View menu = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        shot("notify-plain-ok");
        assertEquals(textStart((TextView) find(menu, "Stop Notifying")), textStart((TextView) find(menu, "Up")));
    }

    @Test public void likedMovieMenuTitleStartsWithTheActions() throws Exception {
        myLists(true, false);
        focusTag("card:liked:movie");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        hold();
        View menu = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        shot("liked-movie-hold-ok");
        TextView title = (TextView) find(menu, words(menu).split("\n")[0]);
        TextView action = (TextView) find(menu, "Add to a Watchlist");
        assertEquals(textStart(action), textStart(title));
    }

    private static int textStart(TextView v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return at[0] + v.getCompoundPaddingLeft() + Math.round(v.getLayout().getLineLeft(0));
    }

    /** Liked Seasons (variation A): one poster per season, captions always on; Remove on a partial season takes all its episodes. */
    @Test public void likedSeasons() throws Exception {
        myLists(true, false);
        assertNull(view().findViewWithTag("card:liked:episodes"));
        focusTag("card:liked:seasons");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        String page = words(view());
        // Newest like first: Show Two's season 1 carrying its three liked episodes, then Show One's two whole seasons.
        assertTrue(page, page.contains("Liked Seasons") && page.contains("3 Seasons · 1 With Some Episodes")
            && page.contains("Season 1") && page.contains("Season 2") && page.contains("S1 · 3 Episodes"));
        assertEquals("poster:0", tag());
        shot("vA-12-tag-fix");
        hold();
        android.app.Dialog menu = ShadowDialog.getLatestDialog();
        String rows = words(menu.getWindow().getDecorView());
        assertTrue(rows, rows.contains("Show Two · S1, 3 Episodes") && rows.contains("Remove from Liked") && !rows.contains("Add to a Watchlist"));
        shot("vA-13-hold-menu-poster");
        click(menu, "Remove from Liked");
        android.app.Dialog confirm = ShadowDialog.getLatestDialog();
        click(confirm, "Remove");
        idle(300);
        assertTrue(Settings.INSTANCE.watchlists$app(screen).likes().stream().noneMatch(w -> w.getId().startsWith("tt7000002")));
        assertEquals(2, Settings.INSTANCE.watchlists$app(screen).likes().size()); // Show One's seasons stay
    }

    /** Liked Seasons' Filter offers its own choices, not Movies and Shows. */
    @Test public void likedSeasonsFilterOffersWholeSeasonsAndSomeEpisodes() throws Exception {
        myLists(true, false);
        focusTag("card:liked:seasons");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        focusTag("pill:1");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        String rows = words(ShadowDialog.getLatestDialog().getWindow().getDecorView());
        assertTrue(rows, rows.contains("All\n") && rows.contains("Whole Seasons\n") && rows.contains("Some Episodes\n")
            && !rows.contains("Movies") && !rows.contains("Shows"));
        click(ShadowDialog.getLatestDialog(), "Some Episodes");
        String page = words(view());
        assertTrue(page, page.contains("S1 · 3 Episodes") && !page.contains("Season 2"));
    }

    private void click(android.app.Dialog d, String words) {
        View row = find(d.getWindow().getDecorView(), words);
        assertNotNull(words, row);
        row.performClick();
        idle(300);
    }

    private static View find(View v, String words) {
        if (v instanceof android.widget.TextView && words.contentEquals(((android.widget.TextView) v).getText())) {
            for (View p = v; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null) if (p.isClickable()) return p;
            return v;
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { View f = find(g.getChildAt(i), words); if (f != null) return f; }
        }
        return null;
    }

    private ListEntry findEntry(String id) {
        List<ListGroup> groups = callInstanceMethod(screen, "myListGroups");
        for (ListGroup g : groups) for (ListEntry e : g.getEntries()) if (e.getId().equals(id)) return e;
        throw new AssertionError(id);
    }

    @Test public void largeText() throws Exception {
        myLists(true, true);
        key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN);
        shot("06-large-text");
        shot("14-rail-collapsed-large");
        focusTag("card:lbx:letterboxd-watchlist");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        shot("02-list-opened-large");
        shot("15-rail-list-large");
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        shot("16-rail-open-large");
        key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_BACK);
        focusTag("card:notify");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        shot("07-notify-me-opened-large");
    }

    @Test public void emptyStates() throws Exception {
        myLists(false, false);
        key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN);
        String page = words(view());
        assertTrue(page, page.contains("Nothing to Notify Yet") && page.contains("Make Your First One") && page.contains("Nothing Liked Yet")
            && page.contains("Connect Letterboxd"));
        shot("08-empty-states");
        focusTag("card:lbx:none"); // Connect Letterboxd, the page scrolled to it
        shot("09-empty-states-letterboxd");
        // An empty watchlist opened: "Nothing in This List Yet".
        Settings.INSTANCE.watchlists$app(screen).create("Date Night", null);
        callInstanceMethod(screen, "redrawLibrary");
        idle(300);
        focusTag("card:wl:Date Night");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        String empty = words(view());
        assertTrue(empty, empty.contains("Nothing in This List Yet") && !empty.contains("1 of 0"));
        shot("10-empty-list");
        key(KeyEvent.KEYCODE_BACK);
        Settings.INSTANCE.setTabShown(screen, "calendar", false);
        Settings.INSTANCE.setTabShown(screen, "movies", false);
        callInstanceMethod(screen, "redrawLibrary");
        idle(300);
        assertNull(view().findViewWithTag("card:calendar")); // Home still offers Coming This Week.
        Settings.INSTANCE.setTabShown(screen, "home", false);
        callInstanceMethod(screen, "redrawLibrary");
        idle(300);
        String withCalendar = words(view());
        assertTrue(withCalendar, withCalendar.contains("Coming This Week") && withCalendar.contains("Release Calendar"));
        assertNotNull(view().findViewWithTag("card:calendar"));
    }

    @Test public void settingsMyListsPill() throws Exception {
        myLists(true, false); // writes the lists Settings names
        HomeStyle.INSTANCE.setRowOn(screen, "Lists:My Lists", "wl:Weekend Movies", true);
        HomeStyle.INSTANCE.setRowOn(screen, "Lists:My Lists", "lbx:letterboxd-watchlist", true);
        HomeStyle.INSTANCE.saveRowOrder(screen, "Lists:My Lists", List.of("wl:Weekend Movies", "lbx:letterboxd-watchlist"));
        controller.pause().stop().destroy();
        ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class,
            new Intent().putExtra(MyListsKt.CUSTOMIZE_EXTRA, "mylists")).setup();
        controller = c;
        screen = c.get();
        idle(400);
        String panel = words(screen.getWindow().getDecorView());
        assertTrue(panel, panel.contains("Weekend Movies") && panel.contains("Date Night") && panel.contains("WATCHLIST"));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // into On's first row
        shot("13-settings-my-lists");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Off's first row: "Press OK to turn on …"
        assertTrue(words(screen.getWindow().getDecorView()).contains("Press OK to turn on"));
        shot("05-customize-home");
    }
}
