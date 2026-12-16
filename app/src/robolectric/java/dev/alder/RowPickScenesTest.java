package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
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
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/**
 * Customize Home's Movies, Shows, Services and Letterboxd rows: the Tabs editor's pick-up, move and drop
 * (hold OK picks up, Up / Down move, OK drops and saves, Back puts it back). With -PvoiceFrames=<dir>, saves
 * 1920x1080 <page>-1-picked / -2-moved / -3-dropped.png for the design gate.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RowPickScenesTest {
    private static final String[] PAGES = {"Movies", "Shows", "Services", "Letterboxd"};
    private final Context app = RuntimeEnvironment.getApplication();
    private ActivityController<SettingsActivity> controller;
    private SettingsActivity activity;

    private static JSONArray stremboxdCatalogs() throws Exception {
        JSONArray all = new JSONArray();
        for (String id : new String[] {"letterboxd-watchlist", "letterboxd-diary", "letterboxd-liked-films", "letterboxd-popular", "letterboxd-recommended"})
            all.put(new JSONObject().put("type", "movie").put("id", id).put("name", id));
        return all;
    }

    @Before public void setup() throws Exception {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        JSONArray profiles = new JSONArray().put(new JSONObject()
            .put("id", "p1").put("name", "Alex").put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "tabs-editor-fixture"));
        app.getSharedPreferences("account", 0).edit()
            .putString("profiles", profiles.toString())
            .putString("active", "p1")
            .putString("authKey", "tabs-editor-fixture")
            .commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "tabs_http"));

        // Seed Stremboxd + Live channel addons so all 8 tabs exist
        JSONObject stremboxd = new JSONObject()
            .put("transportUrl", "http://127.0.0.1/stremboxd/manifest.json")
            .put("manifest", new JSONObject()
                .put("id", "community.stremboxd")
                .put("name", "Stremboxd")
                .put("catalogs", stremboxdCatalogs()));
        JSONObject liveAddon = new JSONObject()
            .put("transportUrl", "http://127.0.0.1/live/manifest.json")
            .put("manifest", new JSONObject()
                .put("id", "community.live")
                .put("name", "Live TV")
                .put("catalogs", new JSONArray().put(new JSONObject().put("type", "tv").put("id", "channels").put("name", "Channels"))));
        String addonsBody = new JSONObject().put("type", "AddonCollectionGet").put("authKey", "tabs-editor-fixture").put("update", true).toString();
        String addonsAnswer = new JSONObject().put("result", new JSONObject().put("addons", new JSONArray().put(stremboxd).put(liveAddon))).toString();
        Http.INSTANCE.keep("https://api.strem.io/api/addonCollectionGet", addonsBody, addonsAnswer);

        // Seed 2 real verified unread Calendar alerts matching NotifyList.decode's schema (v=1)
        JSONArray films = new JSONArray()
            .put(new JSONObject().put("id", "tt1000001").put("name", "Film A").put("added", 1L)
                .put("attempt", 1L).put("checked", 1L).put("match", 1L).put("alerted", true).put("unread", true))
            .put(new JSONObject().put("id", "tt1000002").put("name", "Film B").put("added", 2L)
                .put("attempt", 1L).put("checked", 1L).put("match", 1L).put("alerted", true).put("unread", true));
        JSONObject notifyDoc = new JSONObject()
            .put("v", 1).put("films", films).put("batch", 0L).put("cooldown", 0L).put("rotation", 0);
        app.getSharedPreferences("settings", 0).edit()
            .putString("showing:Releases:notify@p1", notifyDoc.toString())
            .commit();
    }

    @After public void close() {
        Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
    }

    private void await(BooleanSupplier cond) throws Exception {
        long deadline = System.nanoTime() + 8_000_000_000L;
        do {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(25));
            if (cond.getAsBoolean()) return;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        fail("Timeout waiting for condition; current focus=" + focus());
    }

    private View focus() { return activity.getWindow().getDecorView().findFocus(); }

    private void key(int code) {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private TextView findText(View root, String exact) {
        if (root instanceof TextView && exact.equals(((TextView) root).getText().toString())) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                TextView found = findText(vg.getChildAt(i), exact);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void shot(String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View root = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private void hold(int code) {
        long t = android.os.SystemClock.uptimeMillis();
        activity.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        activity.dispatchKeyEvent(new KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, code, 1));
        activity.dispatchKeyEvent(new KeyEvent(t, t + 550, KeyEvent.ACTION_DOWN, code, 2));
        activity.dispatchKeyEvent(new KeyEvent(t, t + 600, KeyEvent.ACTION_UP, code, 0));
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Opens Customize Home on [page] and focuses its first On row; returns the On list. */
    private ViewGroup openPage(String page) throws Exception {
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        TextView customizeLabel = findText(root, "Customize Home");
        assertNotNull(customizeLabel);
        ((View) customizeLabel.getParent()).requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        await(() -> findText(root, "Letterboxd") != null && findText(root, "Letterboxd").getVisibility() == View.VISIBLE);
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // General
        for (int i = 0; i <= java.util.Arrays.asList(PAGES).indexOf(page) + 1; i++) key(KeyEvent.KEYCODE_DPAD_RIGHT); // Tabs, then the pages
        assertEquals(page, ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the first On row
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
        assertTrue(focus().getTag() instanceof String);
        return (ViewGroup) focus().getParent();
    }

    private static List<View> rows(ViewGroup on) {
        List<View> all = new java.util.ArrayList<>();
        for (int i = 0; i < on.getChildCount(); i++) if (on.getChildAt(i).getTag() instanceof String) all.add(on.getChildAt(i));
        return all;
    }

    private static List<Object> titles(ViewGroup on) {
        List<Object> all = new java.util.ArrayList<>();
        for (View v : rows(on)) all.add(v.getTag());
        return all;
    }

    private String description() {
        CharSequence d = focus().getContentDescription();
        return d == null ? null : d.toString();
    }

    private List<String> saved(String page) throws Exception {
        String raw = app.getSharedPreferences("settings", 0).getString(Settings.INSTANCE.profileKey(app, "rowOrder:" + page), "[]");
        JSONArray a = new JSONArray(raw);
        List<String> all = new java.util.ArrayList<>();
        for (int i = 0; i < a.length(); i++) all.add(a.getString(i));
        return all;
    }

    private void setAnimationScale(float s) throws Exception {
        java.lang.reflect.Method scale = android.animation.ValueAnimator.class.getDeclaredMethod("setDurationScale", float.class);
        scale.setAccessible(true);
        scale.invoke(null, s);
    }

    private TextView hint() { return findHint(activity.getWindow().getDecorView()); }

    private TextView findHint(View root) {
        if (root instanceof TextView && ((TextView) root).getText().toString().startsWith("Use Up or Down to move ")) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView t = findHint(((ViewGroup) root).getChildAt(i));
            if (t != null) return t;
        }
        return null;
    }

    /** Every page: each start, Up and Down 1–3 times, Back puts order and focus back; OK saves; the ends hold. */
    @Test public void pickUpMoveBackAndDropOnEveryPage() throws Exception {
        for (String page : PAGES) {
            if (controller != null) { controller.pause().stop().destroy(); controller = null; }
            ViewGroup on = openPage(page);
            List<Object> start = titles(on);
            int n = start.size();
            assertTrue(page + " has rows to move: " + start, n >= 3);
            for (int i = 0; i < n; i++) for (int dir : new int[] {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN}) for (int steps = 1; steps <= 3; steps++) {
                View carried = rows(on).get(i);
                carried.requestFocus();
                shadowOf(Looper.getMainLooper()).idle();
                assertNull(description());
                hold(KeyEvent.KEYCODE_DPAD_CENTER);
                assertSame(carried, focus());
                assertTrue(description(), description().startsWith("Moving ") && description().endsWith("Position " + (i + 1) + " of " + n));
                assertNotNull(page + ": the carry hint", hint());
                for (int k = 0; k < steps; k++) {
                    key(dir);
                    assertSame("the remote stays on the carried row", carried, focus());
                }
                int end = Math.max(0, Math.min(n - 1, i + (dir == KeyEvent.KEYCODE_DPAD_UP ? -steps : steps)));
                assertEquals(end, rows(on).indexOf(carried)); // the first and last rows stop at the edges
                assertTrue(description().endsWith("Position " + (end + 1) + " of " + n));
                key(KeyEvent.KEYCODE_BACK);
                assertSame(page + " start " + i + " dir " + dir + " steps " + steps, carried, focus());
                assertEquals(start, titles(on));
                assertNull(description());
                assertEquals(i, rows(on).indexOf(carried));
            }
            assertEquals(List.of(), saved(page)); // Back saved nothing

            // OK drops: the second row two places down, saved in the page's order with Off after it.
            View carried = rows(on).get(1);
            carried.requestFocus();
            hold(KeyEvent.KEYCODE_DPAD_CENTER);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            assertSame(carried, focus());
            assertNull(description());
            List<Object> expected = new java.util.ArrayList<>(start);
            expected.add(3, expected.remove(1));
            assertEquals(expected, titles(on));
            assertEquals(page, expected, new java.util.ArrayList<Object>(saved(page).subList(0, n)));
            assertNull(hint());
        }
    }

    /** Animations off: picked up and put back at once, with nothing left running. */
    @Test public void animationsOffIsInstant() throws Exception {
        setAnimationScale(0f);
        try {
            ViewGroup on = openPage("Movies");
            View carried = rows(on).get(2);
            View other = rows(on).get(0);
            carried.requestFocus();
            hold(KeyEvent.KEYCODE_DPAD_CENTER);
            assertEquals(1.03f, carried.getScaleX(), 0.0001f);
            assertEquals(0.42f, other.getAlpha(), 0.0001f);
            key(KeyEvent.KEYCODE_DPAD_UP);
            assertEquals(1.03f, carried.getScaleX(), 0.0001f);
            assertEquals(0.42f, rows(on).get(2).getAlpha(), 0.0001f); // the row it passed
            key(KeyEvent.KEYCODE_BACK);
            assertEquals(1f, carried.getScaleX(), 0.0001f);
            assertEquals(1f, other.getAlpha(), 0.0001f);
        } finally { setAnimationScale(1f); }
    }

    /** With animations on, the carry eases in and out over the Tabs editor's focus time. */
    @Test public void animationsOnEaseInAndOut() throws Exception {
        ViewGroup on = openPage("Shows");
        View carried = rows(on).get(1);
        View other = rows(on).get(0);
        carried.requestFocus();
        hold(KeyEvent.KEYCODE_DPAD_CENTER);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertEquals(1.03f, carried.getScaleX(), 0.0001f);
        assertEquals(0.42f, other.getAlpha(), 0.0001f);
        key(KeyEvent.KEYCODE_DPAD_CENTER); // drop
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertEquals(1f, carried.getScaleX(), 0.0001f);
        assertEquals(1f, other.getAlpha(), 0.0001f);
    }

    /** Design gate: per page, a row picked up, moved one place down, and dropped. */
    @Test public void scenes() throws Exception {
        for (String page : PAGES) {
            if (controller != null) { controller.pause().stop().destroy(); controller = null; }
            ViewGroup on = openPage(page);
            rows(on).get(1).requestFocus();
            hold(KeyEvent.KEYCODE_DPAD_CENTER);
            shot(page.toLowerCase() + "-1-picked");
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            shot(page.toLowerCase() + "-2-moved");
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            shot(page.toLowerCase() + "-3-dropped");
        }
    }
}
