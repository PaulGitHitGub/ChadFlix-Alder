package dev.alder;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;

/** The owner's Settings order (2026-12-16): each page's rows top to bottom. Shots go to -PvoiceFrames when given. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SettingsOrderTest {
    ActivityController<SettingsActivity> controller;

    @After public void close() { if (controller != null) controller.pause().stop().destroy(); }

    @Test public void everyPageListsItsRowsInTheOwnersOrder() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "settings-order"));
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        app.getSharedPreferences("settings", 0).edit().putStringSet("hiddenRows@1", Set.of("Popular")).commit();
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        SettingsActivity activity = controller.get();
        Map<?, View> groups = getField(activity, "groupViews");
        java.util.LinkedHashMap<String, List<String>> pages = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, View> group : groups.entrySet()) {
            String name = group.getKey().toString();
            if (name.equals("QUICK")) continue;
            group.getValue().requestFocus(); // as Down on the page list: focus opens the page
            shadowOf(Looper.getMainLooper()).idle();
            List<String> labels = new ArrayList<>();
            labels(getField(activity, "detailRows"), labels);
            pages.put(name, labels);
            shot(activity, name);
        }
        assertEquals(List.of(s(app, R.string.play_press), s(app, R.string.source_choice), s(app, R.string.confirm_before_exit),
            s(app, R.string.max_size), s(app, R.string.max_quality), s(app, R.string.display_resolution)), pages.get("STREAMS"));
        // Clear Dialogue last: the owner's list left it out (decision.md).
        assertEquals(List.of(s(app, R.string.trailer_previews), s(app, R.string.highlight_reduction), s(app, R.string.ui_size),
            s(app, R.string.background_wash), s(app, R.string.clear_dialogue)), pages.get("PICTURE"));
        // Beside the small TV the look rows use their short names.
        assertEquals(List.of(s(app, R.string.subs_default), s(app, R.string.subtitle_language), s(app, R.string.streams_size),
            s(app, R.string.appearance_background), s(app, R.string.position), s(app, R.string.color)), pages.get("SUBTITLES"));
        assertEquals(List.of(s(app, R.string.audio_language), s(app, R.string.dubbed), s(app, R.string.audio_fallback),
            s(app, R.string.app_language)), pages.get("LANGUAGE"));
        assertEquals(List.of(s(app, R.string.default_tab), s(app, R.string.hide_watched),
            s(app, R.string.blur_thumbnails), s(app, R.string.episode_alerts), s(app, R.string.episode_badges),
            s(app, R.string.featured_home), s(app, R.string.ratings_source), s(app, R.string.hide_foreign),
            s(app, R.string.hidden_rows), s(app, R.string.hidden_continue)), pages.get("CUSTOMIZE"));
        assertEquals(List.of(s(app, R.string.menu_switch_profile), s(app, R.string.my_addons), s(app, R.string.reload_addons),
            s(app, R.string.share_streams)), pages.get("PROFILE"));
        assertEquals(List.of(s(app, R.string.hdr_choice), s(app, R.string.audio_output), s(app, R.string.frame_rate),
            s(app, R.string.video_player), s(app, R.string.release_type), s(app, R.string.source_list),
            s(app, R.string.trailer_quality), s(app, R.string.preview_quality), s(app, R.string.mdblist_key),
            s(app, R.string.show_fps), s(app, R.string.clear_storage)), pages.get("ADVANCED"));
        assertEquals(List.of(s(app, R.string.updates), s(app, R.string.whats_new), s(app, R.string.app_name),
            s(app, R.string.about_credit)), pages.get("ABOUT"));
    }

    @Test public void movedRowsKeepTheirQuickSettingsPins() {
        Context app = RuntimeEnvironment.getApplication();
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        new QuickSettings(app.getSharedPreferences("settings", 0), "quickSettings@1", id -> true)
            .add("trailerQuality");
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        shadowOf(Looper.getMainLooper()).idle();
        List<String> labels = new ArrayList<>();
        labels(getField(controller.get(), "detailRows"), labels);
        assertEquals(List.of(s(app, R.string.quick_reorder), s(app, R.string.trailer_quality)), labels);
    }

    /** Reload to "4 Installed", remove one in My Add-ons, Back: Reload no longer shows the old count. */
    @Test public void backFromMyAddonsClearsTheReloadCount() {
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "settings-order"));
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        SettingsActivity activity = controller.get();
        Map<?, View> groups = getField(activity, "groupViews");
        for (Map.Entry<?, View> group : groups.entrySet())
            if (group.getKey().toString().equals("PROFILE")) group.getValue().requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        android.widget.TextView reload = getField(activity, "reloadValue");
        assertNotNull(reload);
        reload.setText("4 Installed");
        controller.pause().resume();
        assertEquals("", reload.getText().toString());
    }

    /** Wait Alert: only in a trial build (its versionName has "demo", "exp" or "wt-staging"), pinned to Quick Settings once,
     *  and Card or Top Bar picks the wait's look; a release build never shows it and always uses the card. */
    @Test public void waitAlertIsATrialSetting() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "settings-order"));
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        RoomUi.INSTANCE.setAvailable(true);
        try {
            for (String version : new String[]{"1.4-chadflix.26", "1.4-chadflix.26-wtdemo", "1.4-chadflix.26-exp1", "1.4-chadflix.26-wt-staging"}) {
                boolean trial = !version.equals("1.4-chadflix.26");
                RoomPlayScenesTest.build(version, "bar");
                assertEquals(version + ": the saved Top Bar counts only in a trial build", trial, Settings.INSTANCE.waitBar(app));
                app.getSharedPreferences("settings", 0).edit().remove("waitAlert").commit();
                assertFalse("Card by default", Settings.INSTANCE.waitBar(app));
                controller = Robolectric.buildActivity(SettingsActivity.class).setup();
                SettingsActivity activity = controller.get();
                QuickSettings quick = callInstanceMethod(activity, "getQuick");
                assertEquals(version + ": pinned to Quick Settings", trial, quick.getIds().contains("waitAlert"));
                View row = page(activity, "PROFILE", s(app, R.string.wait_alert));
                assertEquals(version + ": in Profile & Add-ons", trial, row != null);
                if (trial) {
                    row.performClick();
                    shadowOf(Looper.getMainLooper()).idle();
                    android.app.Dialog list = org.robolectric.shadows.ShadowDialog.getLatestDialog();
                    View bar = text(list.getWindow().getDecorView(), s(app, R.string.wait_alert_bar));
                    while (!bar.isClickable()) bar = (View) bar.getParent();
                    bar.performClick();
                    shadowOf(Looper.getMainLooper()).idle();
                    assertTrue("Top Bar picked", Settings.INSTANCE.waitBar(app));
                    assertEquals("bar", app.getSharedPreferences("settings", 0).getString("waitAlert", null));
                    // Unpinned, it stays so: the pin is placed once.
                    quick.remove("waitAlert");
                    controller.pause().stop().destroy();
                    controller = Robolectric.buildActivity(SettingsActivity.class).setup();
                    QuickSettings again = callInstanceMethod(controller.get(), "getQuick");
                    assertFalse(again.getIds().contains("waitAlert"));
                }
                controller.pause().stop().destroy();
                controller = null;
                app.getSharedPreferences("settings", 0).edit().remove("waitAlertPinned@1").commit();
            }
        } finally { RoomUi.INSTANCE.setAvailable(false); }
    }

    /** The row labelled [label] on [group]'s page, or null. */
    private static View page(SettingsActivity activity, String group, String label) {
        Map<?, View> groups = getField(activity, "groupViews");
        for (Map.Entry<?, View> g : groups.entrySet()) if (g.getKey().toString().equals(group)) g.getValue().requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        return row(getField(activity, "detailRows"), label);
    }

    private static View row(View v, String label) {
        if (v.getClass().getName().endsWith("$SettingView")) return label.equals(getField(v, "label")) ? v : null;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View r = row(((ViewGroup) v).getChildAt(i), label);
            if (r != null) return r;
        }
        return null;
    }

    private static View text(View v, String words) {
        if (v instanceof android.widget.TextView && words.equals(((android.widget.TextView) v).getText().toString())) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View r = text(((ViewGroup) v).getChildAt(i), words);
            if (r != null) return r;
        }
        return null;
    }

    private static String s(Context c, int id) { return c.getString(id); }

    private static void labels(View v, List<String> out) {
        if (v.getClass().getName().endsWith("$SettingView")) { out.add(getField(v, "label")); return; }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) labels(((ViewGroup) v).getChildAt(i), out);
    }

    private static void shot(SettingsActivity activity, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        ScrollView scroll = getField(activity, "rowsScroll");
        View rows = getField(activity, "detailRows");
        save(activity, new File(dir, name + "-top.png"));
        if (rows.getHeight() > scroll.getHeight()) {
            scroll.scrollTo(0, rows.getHeight());
            shadowOf(Looper.getMainLooper()).idle();
            save(activity, new File(dir, name + "-end.png"));
            scroll.scrollTo(0, 0);
        }
    }

    private static void save(SettingsActivity activity, File file) throws Exception {
        View root = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(file)) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
}
