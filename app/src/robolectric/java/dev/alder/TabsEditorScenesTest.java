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
 * Settings › Customize Home › Tabs UI & scene-capture tests.
 * With -PvoiceFrames=<dir>, saves 1920x1080 scene-1..4.png for design-gate comparison.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TabsEditorScenesTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private ActivityController<SettingsActivity> controller;
    private SettingsActivity activity;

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

        // Seed Stremboxd + Live channel addons so all 9 tabs exist
        JSONObject stremboxd = new JSONObject()
            .put("transportUrl", "http://127.0.0.1/stremboxd/manifest.json")
            .put("manifest", new JSONObject()
                .put("id", "community.stremboxd")
                .put("name", "Stremboxd")
                .put("catalogs", new JSONArray()));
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

    private void openTabsEditor() throws Exception {
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        TextView customizeLabel = findText(root, "Customize Home");
        assertNotNull(customizeLabel);
        ((View) customizeLabel.getParent()).requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        await(() -> findText(root, "Letterboxd") != null && findText(root, "Letterboxd").getVisibility() == View.VISIBLE);
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // General pill
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Tabs pill
        assertEquals("Tabs", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Top Bar
        await(() -> focus() != null && focus().getContentDescription() != null &&
            focus().getContentDescription().toString().startsWith("Home,"));
    }

    @Test public void scenesAndFullInteractions() throws Exception {
        openTabsEditor();
        View root = activity.getWindow().getDecorView();

        // The unread count moved to the bell (notifcenter-20261217): Settings › Tabs' Calendar shows no circle.
        assertNull(findText(root, "2"));

        // Scene 1: focus on Calendar (index 3 -> Position 4 of 7)
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Movies
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Shows
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Calendar
        assertEquals("Calendar, Position 4 of 7", focus().getContentDescription().toString());
        assertNotNull(findText(root, "7 of 9 Shown"));
        TextView hideBtn = findText(root, "Hide");
        assertNotNull(hideBtn);
        assertEquals("Hide Calendar", hideBtn.getContentDescription().toString());
        shot("scene-1");

        // Scene 2: OK picks up Calendar, Left moves it in place to Position 3 of 7
        View pickedView = focus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertSame(pickedView, focus()); // no rebuild / no focus bounce
        assertEquals("Moving Calendar, Position 4 of 7", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(pickedView, focus()); // stays on same view during move
        assertEquals("Moving Calendar, Position 3 of 7", focus().getContentDescription().toString());
        shot("scene-2");

        // Back cancels the move in place and restores Calendar to Position 4 of 7
        key(KeyEvent.KEYCODE_BACK);
        assertSame(pickedView, focus());
        assertEquals("Calendar, Position 4 of 7", focus().getContentDescription().toString());

        // Move Right to Services, Down to Hide, OK hides Services
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Services
        assertEquals("Services, Position 5 of 7", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide button
        assertEquals("Hide Services", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER); // Hide Services
        assertFalse(Settings.INSTANCE.tabShown(app, "services"));
        assertNotNull(findText(root, "6 of 9 Shown"));

        // Scene 3: Down to Hide, Down to Hidden Tabs (+ Services)
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_DOWN); // + Services
        assertEquals("Show Services", focus().getContentDescription().toString());
        shot("scene-3");

        // Blocker #1 regression check: Up from Hidden Tabs MUST return to the Top Bar (not get stuck on GONE Hide)
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue(focus().getContentDescription().toString().contains("Position"));
        // Go back down to + Services for Scene 4 setup
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_DOWN); // + Services

        // Scene 4 state: restore Discover, move Calendar left (drop), focus Reset to Default
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // + Discover
        key(KeyEvent.KEYCODE_DPAD_CENTER); // restores Discover
        assertTrue(Settings.INSTANCE.tabShown(app, "discover"));
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Letterboxd
        key(KeyEvent.KEYCODE_DPAD_LEFT); // My Lists
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Calendar
        assertEquals("Calendar, Position 4 of 7", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER); // pick up
        key(KeyEvent.KEYCODE_DPAD_LEFT); // move to Position 3
        key(KeyEvent.KEYCODE_DPAD_CENTER); // drop
        assertEquals("Calendar, Position 3 of 7", focus().getContentDescription().toString());

        // Verify saved prefs produce the exact bar Home would show
        List<String> available = List.of("home", "movies", "shows", "calendar", "services", "library", "letterboxd", "discover", "live");
        List<String> homeVisible = MainActivityKt.orderTabs(Settings.INSTANCE.tabOrder(app), available)
            .stream().filter(id -> Settings.INSTANCE.tabShown(app, id)).toList();
        assertEquals(List.of("home", "movies", "calendar", "shows", "library", "letterboxd", "discover"), homeVisible);

        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hidden Tabs
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Reset to Default
        assertNotNull(findText(focus(), "Reset to Default"));
        assertNotNull(findText(focus(), "Custom"));
        shot("scene-4");

        // Confirm Reset to Default
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog confirm = ShadowDialog.getLatestDialog();
        assertNotNull(confirm);
        assertTrue(confirm.isShowing());
        View resetOpt = findText(confirm.getWindow().getDecorView(), "Reset");
        assertNotNull(resetOpt);
        resetOpt.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(Settings.INSTANCE.tabShown(app, "services"));
        assertFalse(Settings.INSTANCE.tabShown(app, "discover"));
        assertEquals(List.of(), Settings.INSTANCE.tabOrder(app));
    }

    @Test public void upFromResetWhenNoHiddenTabsAndHiddenDefaultTabShowsHome() throws Exception {
        // Show all tabs so Hidden Tabs is empty
        Settings.INSTANCE.setTabShown(app, "discover", true);
        Settings.INSTANCE.setTabShown(app, "live", true);
        openTabsEditor();
        View root = activity.getWindow().getDecorView();
        // Down -> Hide, Down -> Reset to Default (since Hidden Tabs is empty)
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Reset to Default
        assertNotNull(findText(focus(), "Reset to Default"));
        // Blocker #1: Up from Reset when no hidden tabs lands back on Top Bar
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue(focus().getContentDescription().toString().startsWith("Home,"));

        // Hide Home, then the default tab (Movies). The locked Home fallback must still appear.
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(Settings.INSTANCE.tabShown(app, "home"));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide Movies
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(Settings.INSTANCE.tabShown(app, "movies"));
        assertNotNull(findText(root, "Home"));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_DOWN); // + Movies (idle inspector shows Opens on Home)
        assertNotNull(findText(root, "Opens on Home"));
        // Back when not moving returns focus to the sidebar (Customize Home)
        activity.getWindow().getDecorView().dispatchWindowFocusChanged(true);
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull("focus=" + focus() + " cur=" + activity.getCurrentFocus(), findText(focus(), "Customize Home"));
    }

    @Test public void lastTabCannotBeHiddenInUi() throws Exception {
        for (String id : List.of("calendar", "services", "library", "letterboxd", "discover", "live")) {
            Settings.INSTANCE.setTabShown(app, id, false);
        }
        openTabsEditor();
        View root = activity.getWindow().getDecorView();
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide Home
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(Settings.INSTANCE.tabShown(app, "home"));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide Movies
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(Settings.INSTANCE.tabShown(app, "movies"));
        assertTrue(Settings.INSTANCE.tabShown(app, "shows"));
        TextView hideBtn = findText(root, "Hide");
        assertNotNull(hideBtn);
        assertFalse(hideBtn.isFocusable());
        // Last-tab hint omits "or Down to hide it"
        assertNotNull(findText(root, "Press OK to pick up and move Shows."));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // skips disabled Hide -> lands on Hidden Tabs
        assertEquals("Show Movies", focus().getContentDescription().toString());
        assertTrue(Settings.INSTANCE.tabShown(app, "shows"));
    }

    @Test public void quickSettingsPinnedTabsOpensCustomizeTabs() throws Exception {
        app.getSharedPreferences("settings", 0).edit()
            .putString("quickSettings@p1", "[\"tabs\"]")
            .commit();
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        // Quick Settings starts selected and keeps the pinned Tabs row (did not vanish)
        TextView pinnedTabs = findText(root, "Tabs");
        assertNotNull(pinnedTabs);
        View row = (View) pinnedTabs.getParent().getParent();
        row.requestFocus();
        row.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        await(() -> findText(root, "Top Bar") != null);
        assertEquals("Tabs", ((TextView) focus()).getText().toString());
    }

    /** Returns the editable tab labels in navStrip's exact child order, verifying Search stays at child 0. */
    private List<String> navStripTabNames() {
        ViewGroup wrap = (ViewGroup) focus().getParent();
        ViewGroup navStrip = (ViewGroup) wrap.getParent();
        assertTrue("Search magnifier must remain at child 0", navStrip.getChildAt(0) instanceof android.widget.ImageView);
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (int i = 1; i < navStrip.getChildCount(); i++) {
            View child = navStrip.getChildAt(i);
            if (child instanceof ViewGroup) {
                View pill = ((ViewGroup) child).getChildAt(1);
                String cd = pill.getContentDescription() != null ? pill.getContentDescription().toString() : "";
                names.add(cd.replaceFirst("^Moving ", "").split(",")[0]);
            }
        }
        return names;
    }

    @Test public void cancelAndDropOrderAcrossAllPositionsAndNoFlash() throws Exception {
        openTabsEditor();
        List<String> initial = List.of("Home", "Movies", "Shows", "Calendar", "Services", "My Lists", "Letterboxd");
        assertEquals(initial, navStripTabNames());

        // Test Back-cancel from every position (0..6) moving 1..3 steps Left and Right
        for (int pos = 0; pos < initial.size(); pos++) {
            for (int dir : new int[]{-1, 1}) {
                for (int steps = 1; steps <= 3; steps++) {
                    // Navigate to pos from index 0
                    while (true) {
                        String cur = focus().getContentDescription().toString();
                        int curIdx = Integer.parseInt(cur.replaceAll(".*Position (\\d+) of.*", "$1")) - 1;
                        if (curIdx == pos) break;
                        key(curIdx < pos ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
                    }
                    // Pick up
                    key(KeyEvent.KEYCODE_DPAD_CENTER);
                    for (int s = 0; s < steps; s++) {
                        key(dir < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
                    }
                    // Cancel with Back
                    key(KeyEvent.KEYCODE_BACK);
                    // Must not flash to 0.42f on cancel
                    assertEquals(1.0f, ((View) focus().getParent()).getAlpha(), 0.001f);
                    // Exact DOM order (including Search at 0) must equal initial
                    assertEquals("pos=" + pos + " dir=" + dir + " steps=" + steps, initial, navStripTabNames());
                }
            }
        }

        // Test OK-drop: move Shows (index 2) right 2 times -> index 4, verify exact DOM order and no flash
        while (!focus().getContentDescription().toString().startsWith("Shows,")) {
            String cur = focus().getContentDescription().toString();
            int curIdx = Integer.parseInt(cur.replaceAll(".*Position (\\d+) of.*", "$1")) - 1;
            key(curIdx < 2 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
        }
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_CENTER); // drop
        assertEquals(1.0f, ((View) focus().getParent()).getAlpha(), 0.001f);
        assertEquals(List.of("Home", "Movies", "Calendar", "Services", "Shows", "My Lists", "Letterboxd"), navStripTabNames());
    }

    @Test public void allNineTabsFitInsideCardWithoutOverlap() throws Exception {
        // Turn on all 9 tabs (Home, Movies, Shows, Calendar, Services, My Lists, Letterboxd, Discover, Live)
        Settings.INSTANCE.setTabShown(app, "discover", true);
        Settings.INSTANCE.setTabShown(app, "live", true);
        openTabsEditor();
        shadowOf(Looper.getMainLooper()).idle();
        shot("scene-5-9tabs");

        // Walk up from focused tab pill -> wrap -> navStrip -> topBar -> topBarFrame (card's clipped preview container)
        ViewGroup wrap = (ViewGroup) focus().getParent();
        ViewGroup navStrip = (ViewGroup) wrap.getParent();
        ViewGroup topBar = (ViewGroup) navStrip.getParent();
        ViewGroup topBarFrame = (ViewGroup) topBar.getParent();

        int frameW = topBarFrame.getWidth();
        assertTrue("topBarFrame must be laid out", frameW > 0);
        float s = topBar.getScaleX();
        assertEquals("Uniform scaling required", s, topBar.getScaleY(), 0.0001f);
        assertTrue("Scale must be <= 1f", s > 0f && s <= 1f);

        // Compute visual [left, right] in topBarFrame coordinates for Avatar, Search, all 9 tabs, and Gear
        java.util.ArrayList<View> items = new java.util.ArrayList<>();
        items.add(topBar.getChildAt(0)); // Avatar
        for (int i = 0; i < navStrip.getChildCount(); i++) items.add(navStrip.getChildAt(i)); // Search + 9 tabs
        items.add(topBar.getChildAt(2)); // Gear
        assertEquals(12, items.size()); // Avatar + Search + 9 tabs + Gear

        float prevRight = -1f;
        for (View v : items) {
            // Walk offset from v up to topBar
            float xInTopBar = v.getLeft();
            View p = (View) v.getParent();
            while (p != topBar) {
                xInTopBar += p.getLeft();
                p = (View) p.getParent();
            }
            float visLeft = topBar.getLeft() + topBar.getPivotX() + (xInTopBar - topBar.getPivotX()) * s;
            float visRight = topBar.getLeft() + topBar.getPivotX() + (xInTopBar + v.getWidth() - topBar.getPivotX()) * s;
            assertTrue("Child left " + visLeft + " < 0", visLeft >= -0.5f);
            assertTrue("Child right " + visRight + " > frameW " + frameW, visRight <= frameW + 0.5f);
            assertTrue("Child overlaps previous: " + visLeft + " < " + prevRight, visLeft >= prevRight - 0.5f);
            prevRight = visRight;
        }
    }
}
