package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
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
 * My Lists when the Stremio library cannot load: the error card heads the list column and the arrows reach it, nothing
 * untrue shows under it, and the highlight lands well after Try Again. Stremio and Stremboxd are a loopback fixture that can
 * drop the library answer, the add-on answers, or both. With -PvoiceFrames=<dir>, the scenes are saved at 1920 x 1080.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MyListsOfflineScenesTest {
    private static final String ERROR = "Couldn't Load Your Stremio Library";
    private static final String NEW_WATCHLIST = "card:wl:\u0000new";
    private final Context app = RuntimeEnvironment.getApplication();
    private ActivityController<MainActivity> controller;
    private MainActivity home;
    private Fixture server;
    private String api;

    @Before public void setup() throws Exception {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        JSONArray profiles = new JSONArray().put(new JSONObject().put("id", "p1").put("name", "Dana")
            .put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "ml-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "ml-fixture").commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "ml_offline_http"));
        Http.INSTANCE.forget();
        ((Map<?, ?>) getField(Stremio.INSTANCE, "addonsCache")).clear(); // an earlier test's add-ons point at its closed server
        server = new Fixture();
        api = Stremio.INSTANCE.getAPI$app();
        Stremio.INSTANCE.setAPI$app(server.base + "/api/");
    }

    @After public void close() throws Exception {
        if (controller != null) controller.pause().stop().destroy();
        Stremio.INSTANCE.setAPI$app(api);
        server.close();
    }

    // ---------- the loopback Stremio and Stremboxd ----------

    private static final String[][] LBX = {{"letterboxd-watchlist", "Watchlist", "12"}, {"letterboxd-list-horror", "Horror Essentials", "8"}};

    private static final class Fixture implements AutoCloseable {
        final ServerSocket socket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        final String base = "http://127.0.0.1:" + socket.getLocalPort();
        volatile boolean libraryDown = true, addonsDown = true;
        volatile int libraryAsked;
        volatile CountDownLatch hold; // the library's answer waits for this: a slow network

        Fixture() throws Exception {
            Thread t = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket s = socket.accept();
                        new Thread(() -> serve(s)).start();
                    } catch (Exception e) { return; }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        private static String line(InputStream in) throws Exception {
            StringBuilder b = new StringBuilder();
            for (int c = in.read(); c >= 0 && c != '\n'; c = in.read()) if (c != '\r') b.append((char) c);
            return b.toString();
        }

        private void serve(Socket s) {
            try (s) {
                InputStream in = s.getInputStream();
                String[] request = line(in).split(" ");
                if (request.length < 2) return;
                int length = 0;
                for (String h = line(in); !h.isEmpty(); h = line(in))
                    if (h.toLowerCase().startsWith("content-length:")) length = Integer.parseInt(h.substring(15).trim());
                in.readNBytes(length);
                String path = request[1];
                String answer = null;
                if (path.equals("/api/datastoreGet")) {
                    libraryAsked++;
                    CountDownLatch wait = hold;
                    if (wait != null) wait.await(15, TimeUnit.SECONDS);
                    if (libraryDown) return; // the connection drops without an answer
                    answer = libraryAnswer();
                } else if (path.equals("/api/addonCollectionGet")) {
                    if (addonsDown) return;
                    answer = addonsAnswer(base);
                } else if (path.startsWith("/catalog/")) {
                    if (addonsDown) return;
                    for (String[] l : LBX) if (path.contains("/" + l[0] + ".json")) answer = catalogAnswer(l);
                }
                byte[] body = (answer == null ? "{}" : answer).getBytes(StandardCharsets.UTF_8);
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 " + (answer == null ? "404 Not Found" : "200 OK") + "\r\nContent-Type: application/json\r\nContent-Length: "
                    + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(body);
                out.flush();
            } catch (Exception ignored) { }
        }

        @Override public void close() throws Exception { socket.close(); }
    }

    private static String libraryAnswer() {
        try {
            JSONArray all = new JSONArray();
            for (int i = 1; i <= 12; i++) all.put(liked(Library.INSTANCE.newItem("tt60000" + (10 + i), "movie", "Title " + i, null)));
            for (int i = 1; i <= 7; i++) all.put(liked(Library.INSTANCE.newItem("tt61000" + (10 + i), "series", "Show " + i, null)));
            return new JSONObject().put("result", all).toString();
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject liked(JSONObject item) { Library.INSTANCE.setInList(item, true); return item; }

    private static String addonsAnswer(String base) {
        try {
            JSONArray catalogs = new JSONArray();
            for (String[] l : LBX) catalogs.put(new JSONObject().put("type", "movie").put("id", l[0]).put("name", l[1]));
            JSONObject addon = new JSONObject().put("transportUrl", base + "/manifest.json")
                .put("manifest", new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd").put("catalogs", catalogs));
            return new JSONObject().put("result", new JSONObject().put("addons", new JSONArray().put(addon))).toString();
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static String catalogAnswer(String[] spec) {
        try {
            JSONArray metas = new JSONArray();
            for (int i = 1; i <= Integer.parseInt(spec[2]); i++) metas.put(new JSONObject().put("id", "tt5" + Math.abs(spec[0].hashCode() % 1000) + i)
                .put("type", "movie").put("name", "Title " + i).put("releaseInfo", "2025"));
            return new JSONObject().put("metas", metas).toString();
        } catch (Exception e) { throw new AssertionError(e); }
    }

    /** One title Notify Me has found, kept on the TV. */
    private void notifyTitle() {
        long now = System.currentTimeMillis();
        NotifyFilm film = new NotifyFilm("tt9000001", "Title 1", now - 1000, "2025", null, null, null, now, now, now, true, true, "Torrentio", "4K · Web");
        assertTrue(new NotifyStore(app.getSharedPreferences("settings", 0), "showing:Releases:notify@p1").write(new NotifyList(List.of(film), now, 0, 0, Map.of())));
    }

    /** What a good visit leaves on the TV: the library, the add-on list and Letterboxd's answers, plus local lists and pins. */
    private void saved() throws Exception {
        server.libraryDown = false;
        server.addonsDown = false;
        Stremio.INSTANCE.library("ml-fixture", List.of());
        for (Addon a : Stremio.INSTANCE.addons("ml-fixture", true))
            for (Addon.Catalog c : a.getCatalogs()) Http.INSTANCE.keep(server.base + "/catalog/movie/" + c.getId() + ".json", null,
                catalogAnswer(LBX[c.getId().equals(LBX[0][0]) ? 0 : 1]));
        assertNotNull("cached library", Stremio.INSTANCE.savedLibrary("ml-fixture"));
        Watchlists lists = Settings.INSTANCE.watchlists$app(app);
        lists.create("Weekend Movies", null);
        for (int i = 1; i <= 6; i++) lists.toggle("Weekend Movies", new WatchTitle("tt80000" + (10 + i), "movie", "Title " + i, null, null, "2025",
            null, List.of(), null, null, null, null));
        HomeStyle.INSTANCE.setRowOn(app, "Lists:My Lists", "wl:Weekend Movies", true);
        HomeStyle.INSTANCE.setRowOn(app, "Lists:My Lists", "lbx:letterboxd-watchlist", true);
        HomeStyle.INSTANCE.saveRowOrder(app, "Lists:My Lists", List.of("wl:Weekend Movies", "lbx:letterboxd-watchlist"));
        notifyTitle();
        server.libraryDown = true;
        server.addonsDown = true;
    }

    // ---------- opening the page ----------

    /** [viaTopBar]: from Home, the remote moves onto My Lists in the top bar and rests there, as a viewer arrives. */
    private void open(boolean large, boolean viaTopBar) throws Exception {
        if (large) app.getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit();
        Settings.INSTANCE.setTabShown(app, "library", true);
        controller = Robolectric.buildActivity(MainActivity.class, new Intent().putExtra("page", viaTopBar ? "Home" : "My Alder")).setup();
        home = controller.get();
        idle(600);
        if (viaTopBar) {
            assertTrue(nav().requestFocus());
            idle(1500); // the top bar opens the page the remote rests on
        }
        await("My Lists", () -> view() != null);
    }

    private void openFailed(boolean large, boolean viaTopBar) throws Exception {
        open(large, viaTopBar);
        await("the error card", () -> cards() > 0);
        settle();
    }

    /** Background answers (cache, network) land in real time; then the looper catches up. */
    private void settle() throws Exception {
        for (int i = 0; i < 25; i++) { idle(100); Thread.sleep(30); }
    }

    private void await(String what, BooleanSupplier done) throws Exception {
        for (int i = 0; i < 400 && !done.getAsBoolean(); i++) { idle(50); Thread.sleep(20); }
        assertTrue("Timed out waiting for " + what, done.getAsBoolean());
    }

    // ---------- helpers ----------

    private void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); }

    private MyListsView view() { return getField(home, "myLists"); }

    private Map<Object, View> bar() { return getField(home, "navItems"); }

    private View nav() {
        try { return bar().get(getStaticField(Class.forName("dev.alder.MainActivity$Page"), "LIBRARY")); }
        catch (ClassNotFoundException e) { throw new AssertionError(e); }
    }

    private static int count(View v, String start) {
        if (v.getVisibility() != View.VISIBLE) return 0;
        if (v instanceof TextView) return ((TextView) v).getText().toString().startsWith(start) ? 1 : 0;
        int n = 0;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) n += count(((ViewGroup) v).getChildAt(i), start);
        return n;
    }

    /** Error cards on screen. */
    private int cards() { return count(home.getWindow().getDecorView(), ERROR); }

    private static TextView find(View v, String start) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView) return ((TextView) v).getText().toString().startsWith(start) ? (TextView) v : null;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            TextView f = find(((ViewGroup) v).getChildAt(i), start);
            if (f != null) return f;
        }
        return null;
    }

    private ViewGroup card() {
        TextView words = find(home.getWindow().getDecorView(), ERROR);
        assertNotNull("The error card is on screen", words);
        return (ViewGroup) words.getParent();
    }

    private View focus() { return home.getWindow().getDecorView().findFocus(); }

    private String where() {
        View f = focus();
        if (f == null) return "nothing";
        if (bar().containsValue(f)) return "top bar: " + ((TextView) f).getText();
        if (cards() > 0 && f == card().getChildAt(1)) return "Try Again";
        if (f.getTag() instanceof String && !((String) f.getTag()).isEmpty()) return (String) f.getTag();
        return f.getClass().getSimpleName();
    }

    private void press(int code) {
        long t = android.os.SystemClock.uptimeMillis();
        // An arrow nothing used goes to Android's own focus search, as ViewRootImpl does on the TV.
        if (!home.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))) {
            int way = code == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : code == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN
                : code == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : code == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : 0;
            View f = focus();
            View next = way == 0 || f == null ? null : f.focusSearch(way);
            if (next != null && next != f) next.requestFocus(way);
        }
        home.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
        idle(400);
    }

    private void expect(int code, String there) {
        press(code);
        assertEquals(there, where());
    }

    private void up(String there) { expect(KeyEvent.KEYCODE_DPAD_UP, there); }
    private void down(String there) { expect(KeyEvent.KEYCODE_DPAD_DOWN, there); }

    /** The arrows around the card: the tab, Try Again, Filter and back; Left to the Index; Back to the tab. */
    private void walkTheCard() {
        String tab = "top bar: My Lists";
        assertEquals("Arriving leaves the remote in the top bar", tab, where());
        down("Try Again");
        down("pill:0");
        up("Try Again");
        up(tab);
        down("Try Again");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Try Again", where());
        press(KeyEvent.KEYCODE_DPAD_LEFT);
        assertTrue(where(), where().startsWith("src:"));
        expect(KeyEvent.KEYCODE_BACK, "Try Again");
        expect(KeyEvent.KEYCODE_BACK, tab);
    }

    /** Every place the four arrows lead to from My Lists in the top bar. */
    private boolean arrowsReachTryAgain() {
        Set<View> seen = new HashSet<>();
        ArrayDeque<View> next = new ArrayDeque<>();
        next.add(nav());
        boolean reached = false;
        while (!next.isEmpty()) {
            View from = next.poll();
            int[] keys = from == nav() ? new int[] {KeyEvent.KEYCODE_DPAD_DOWN}
                : new int[] {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT};
            for (int code : keys) {
                if (!from.isAttachedToWindow() || !from.requestFocus()) continue;
                idle(400);
                press(code);
                View to = focus();
                if (to == null || bar().containsValue(to) || !seen.add(to)) continue;
                reached |= "Try Again".equals(where());
                next.add(to);
            }
        }
        return reached;
    }

    private void assertNothingUntrue() {
        View page = home.getWindow().getDecorView();
        for (String claim : List.of("Nothing Here Yet", "Nothing Liked Yet", "Nothing to Notify Yet")) assertEquals(claim, 0, count(page, claim));
    }

    private boolean shows(String tag) { return view().findViewWithTag(tag) != null; }

    private Rect rect(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    /** The card heads the list column: level with Filter, above it, not over it. */
    private void assertCardHeadsTheColumn() {
        Rect card = rect(card()), filter = rect(view().findViewWithTag("pill:1"));
        Rect heading = rect(find(view(), "Watchlists"));
        assertTrue(card + " above " + filter, card.bottom < filter.top);
        assertEquals("The card starts where the column does", heading.left, card.left);
    }

    private void shot(String name) throws Exception {
        idle(700);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View root = home.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    private void ok() {
        assertTrue(card().getChildAt(1).requestFocus());
        idle(400);
        press(KeyEvent.KEYCODE_DPAD_CENTER);
    }

    // ---------- reach ----------

    private void nothingSavedReach(boolean large) throws Exception {
        openFailed(large, true);
        walkTheCard();
        assertTrue(arrowsReachTryAgain());
    }

    @Test public void nothingSavedReach() throws Exception { nothingSavedReach(false); }

    @Test public void nothingSavedReachLarge() throws Exception { nothingSavedReach(true); }

    @Test public void startPageHasTheSameArrows() throws Exception {
        openFailed(false, false);
        assertEquals("Try Again", where());
        down("pill:0");
        up("Try Again");
        up("top bar: My Lists");
        down("Try Again");
    }

    // ---------- nothing untrue, saved lists stay ----------

    private void nothingSaved(boolean large) throws Exception {
        openFailed(large, true);
        assertNothingUntrue();
        assertEquals(1, cards());
        assertTrue("New Watchlist works offline", shows(NEW_WATCHLIST));
        assertFalse(shows("card:notify:none"));
        assertCardHeadsTheColumn();
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        shot("nothing-saved" + (large ? "-large" : ""));
    }

    @Test public void nothingSavedSaysNothingUntrue() throws Exception { nothingSaved(false); }

    @Test public void nothingSavedSaysNothingUntrueLarge() throws Exception { nothingSaved(true); }

    private void savedLists(boolean large) throws Exception {
        saved();
        openFailed(large, true);
        await("the saved library", () -> shows("card:liked:movie"));
        assertNothingUntrue();
        assertEquals(1, cards());
        for (String kept : List.of("card:wl:Weekend Movies", "card:lbx:letterboxd-watchlist", "card:notify", "card:liked:movie",
                "card:liked:series", "card:lbx:letterboxd-list-horror", NEW_WATCHLIST)) assertTrue(kept, shows(kept));
        assertNotNull("The pins stay", view().findViewWithTag("head:PINNED"));
        assertCardHeadsTheColumn();
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        shot("saved-lists" + (large ? "-large" : ""));
        assertEquals("Try Again", where());
        down("pill:0");
        down("card:wl:Weekend Movies");
        up("pill:0");
        up("Try Again");
        // A list opened and closed again: the card is back at the top, the remote on the list it came from.
        down("pill:0");
        down("card:wl:Weekend Movies");
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(OpenedListActivity.class.getName(), shadowOf(home).getNextStartedActivity().getComponent().getClassName());
        controller.pause().stop().restart().start().resume(); // its own page came and went
        idle(300);
        assertEquals("card:wl:Weekend Movies", where());
        assertEquals(1, cards());
        assertTrue(arrowsReachTryAgain());
    }

    @Test public void savedListsStay() throws Exception { savedLists(false); }

    @Test public void savedListsStayLarge() throws Exception { savedLists(true); }

    @Test public void aNotifyListWithTitlesStays() throws Exception {
        notifyTitle();
        openFailed(false, true);
        assertTrue(shows("card:notify"));
        assertNothingUntrue();
    }

    @Test public void onlyLetterboxdLoads() throws Exception {
        server.addonsDown = false;
        openFailed(false, true);
        await("Letterboxd", () -> shows("card:lbx:letterboxd-watchlist"));
        settle();
        assertNothingUntrue();
        assertEquals(1, cards());
        assertTrue(shows(NEW_WATCHLIST));
        assertCardHeadsTheColumn();
        walkTheCard();
        assertTrue(arrowsReachTryAgain());
    }

    /** With Updates and nothing new leaves one "No Matches" card: the page above it claims nothing either. */
    @Test public void withUpdatesFilterSaysNothingUntrue() throws Exception {
        openFailed(false, true);
        down("Try Again");
        down("pill:0");
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        android.app.Dialog menu = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        TextView choice = find(menu.getWindow().getDecorView(), "With Updates");
        assertNotNull(choice);
        View row = choice;
        while (!row.isClickable()) row = (View) row.getParent();
        row.performClick();
        settle();
        assertTrue(shows("card:empty:updates"));
        assertNothingUntrue();
        assertEquals(1, cards());
        down("card:empty:updates");
        up("pill:0");
        up("Try Again");
    }

    /** The failure arrives while a saved list is open: its page has no card, and in My Lists the remote stays on the list's card with the failure above the lists. */
    @Test public void aFailureWhileAListIsOpenLeavesItAlone() throws Exception {
        saved();
        CountDownLatch slow = server.hold = new CountDownLatch(1);
        open(false, true);
        await("the first ask", () -> server.libraryAsked > 0);
        await("the saved watchlist", () -> shows("card:wl:Weekend Movies"));
        down("pill:0");
        down("card:wl:Weekend Movies");
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(OpenedListActivity.class.getName(), shadowOf(home).getNextStartedActivity().getComponent().getClassName());
        slow.countDown(); // My Lists is behind the list's own page
        for (int i = 0; i < 100; i++) { idle(50); Thread.sleep(20); }
        assertEquals("card:wl:Weekend Movies", where());
        assertEquals(1, cards());
        assertNothingUntrue();
    }

    // ---------- Try Again ----------

    @Test public void failedRetryKeepsTheRemoteOnOneCard() throws Exception {
        openFailed(false, true);
        for (int i = 1; i <= 2; i++) {
            int asked = server.libraryAsked;
            ok();
            await("another try", () -> server.libraryAsked > asked && cards() > 0);
            settle();
            assertEquals(1, cards());
            assertEquals("Try Again", where());
        }
        assertNothingUntrue();
    }

    private void retrySucceeds(boolean viaTopBar, boolean cached) throws Exception {
        if (cached) saved();
        openFailed(false, viaTopBar);
        server.libraryDown = false;
        server.addonsDown = false;
        ok();
        await("the library", () -> shows("card:liked:movie") && shows("card:lbx:letterboxd-watchlist"));
        settle();
        assertEquals(0, cards());
        assertEquals("pill:0", where());
        if (!cached) assertTrue("Once loaded, empty Notify Me says so again", shows("card:notify:none"));
    }

    @Test public void successfulRetryLandsOnFilter() throws Exception { retrySucceeds(true, false); }

    @Test public void successfulRetryLandsOnFilterFromTheStartPage() throws Exception { retrySucceeds(false, false); }

    @Test public void successfulRetryLandsOnFilterWithSavedLists() throws Exception { retrySucceeds(true, true); }

    /** Coming back from a title asks again: the card goes by itself, and the remote on it moves to Filter. */
    @Test public void laterSuccessTakesTheCardAway() throws Exception {
        openFailed(false, true);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Try Again", where());
        server.libraryDown = false;
        kotlin.jvm.functions.Function0<?> again = getField(home, "refreshLibrary");
        again.invoke();
        await("the library", () -> shows("card:liked:movie"));
        settle();
        assertEquals(0, cards());
        assertEquals("pill:0", where());
    }

    /** A slow network: a remote already down in the lists stays there; the card arrives above, reachable by Up. */
    @Test public void aLateFailureLeavesTheRemoteWhereItIs() throws Exception {
        CountDownLatch slow = server.hold = new CountDownLatch(1);
        open(false, true);
        await("the first ask", () -> server.libraryAsked > 0);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("pill:0", where());
        assertEquals(0, cards());
        slow.countDown();
        await("the error card", () -> cards() > 0);
        settle();
        assertEquals("pill:0", where());
        up("Try Again");
        // And while a retry waits, the highlight rests on Filter until the answer.
        CountDownLatch again = server.hold = new CountDownLatch(1);
        int asked = server.libraryAsked;
        ok();
        await("the retry", () -> server.libraryAsked > asked);
        assertEquals("pill:0", where());
        again.countDown();
        await("the error card", () -> cards() > 0);
        settle();
        assertEquals("Try Again", where());
    }
}
