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
        // Seed active profile "Alex" (Profiles reads "profiles" + "active" from "account" prefs)
        JSONArray profiles = new JSONArray().put(new JSONObject()
            .put("id", "p1").put("name", "Alex").put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "tabs-editor-fixture"));
        app.getSharedPreferences("account", 0).edit()
            .putString("profiles", profiles.toString())
            .putString("active", "p1")
            .putString("authKey", "tabs-editor-fixture")
            .commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "tabs_http"));

        // Seed Stremboxd + Live channel addons in Http saved answers so all 8 tabs exist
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

        // Seed 2 unread Calendar notifications so Calendar's count circle matches the preview
        String notifyKey = "showing:Releases:notify@p1";
        JSONArray items = new JSONArray()
            .put(new JSONObject().put("tmdb", 101).put("title", "Film A").put("poster", "").put("digital", "2026-12-16").put("seen", false))
            .put(new JSONObject().put("tmdb", 102).put("title", "Film B").put("poster", "").put("digital", "2026-12-16").put("seen", false));
        app.getSharedPreferences("settings", 0).edit()
            .putString(notifyKey, new JSONObject().put("items", items).toString())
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
        // Navigate left sidebar down to Customize Home
        TextView customizeLabel = findText(root, "Customize Home");
        assertNotNull(customizeLabel);
        ((View) customizeLabel.getParent()).requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        // Wait for addons to populate Letterboxd + Live
        await(() -> findText(root, "Letterboxd") != null && findText(root, "Letterboxd").getVisibility() == View.VISIBLE);
        // Move Right to General pill, then Right to Tabs pill, then Down to Top Bar
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Tabs", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        await(() -> focus() != null && focus().getContentDescription() != null &&
            focus().getContentDescription().toString().startsWith("Movies,"));
    }

    @Test public void scenesAndFullInteractions() throws Exception {
        openTabsEditor();
        View root = activity.getWindow().getDecorView();

        // Scene 1: focus on Calendar (index 2 -> Position 3 of 6)
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Shows
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Calendar
        assertEquals("Calendar, Position 3 of 6", focus().getContentDescription().toString());
        assertNotNull(findText(root, "6 of 8 Shown"));
        shot("scene-1");

        // Scene 2: OK picks up Calendar, Left moves it to Position 2 of 6
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Moving Calendar, Position 3 of 6", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("Moving Calendar, Position 2 of 6", focus().getContentDescription().toString());
        shot("scene-2");

        // Back cancels the move and restores Calendar to Position 3 of 6
        key(KeyEvent.KEYCODE_BACK);
        assertEquals("Calendar, Position 3 of 6", focus().getContentDescription().toString());

        // Move Right to Services, Down to Hide, OK hides Services
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Services
        assertEquals("Services, Position 4 of 6", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide button
        assertEquals("Hide", ((TextView) focus()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER); // Hide Services
        assertFalse(Settings.INSTANCE.tabShown(app, "services"));
        assertNotNull(findText(root, "5 of 8 Shown"));

        // Scene 3: Down to Hide, Down to Hidden Tabs (+ Services)
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_DOWN); // + Services
        assertNotNull(findText(focus(), "Services"));
        shot("scene-3");

        // Now build Scene 4 state: restore Discover (Right -> OK), move Calendar left (drop), focus Reset to Default
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // + Discover
        key(KeyEvent.KEYCODE_DPAD_CENTER); // restores Discover to end of top bar
        assertTrue(Settings.INSTANCE.tabShown(app, "discover"));
        // Move Left to Calendar (index 2), pick up, move Left to index 1, drop with OK
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Letterboxd
        key(KeyEvent.KEYCODE_DPAD_LEFT); // My Lists
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Calendar
        assertEquals("Calendar, Position 3 of 6", focus().getContentDescription().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER); // pick up
        key(KeyEvent.KEYCODE_DPAD_LEFT); // move to Position 2
        key(KeyEvent.KEYCODE_DPAD_CENTER); // drop
        assertEquals("Calendar, Position 2 of 6", focus().getContentDescription().toString());

        // Down to Hide -> Down to Hidden Tabs -> Down to Reset to Default
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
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

    @Test public void lastTabCannotBeHiddenInUi() throws Exception {
        // Pre-hide all but Movies and Shows
        for (String id : List.of("calendar", "services", "library", "letterboxd", "discover", "live")) {
            Settings.INSTANCE.setTabShown(app, id, false);
        }
        openTabsEditor();
        // Hide Movies -> only Shows remains
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Hide
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(Settings.INSTANCE.tabShown(app, "movies"));
        assertTrue(Settings.INSTANCE.tabShown(app, "shows"));
        // Down from Shows skips disabled Hide button and goes to Hidden Tabs
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertNotEquals("Hide", focus() instanceof TextView ? ((TextView) focus()).getText().toString() : "");
        assertTrue(Settings.INSTANCE.tabShown(app, "shows"));
    }
}
