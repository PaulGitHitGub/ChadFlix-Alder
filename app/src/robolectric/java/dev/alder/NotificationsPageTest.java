package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import static org.robolectric.util.ReflectionHelpers.getField;

/**
 * Settings › Notifications (notifideas-20261219): the page as the Notification Center's gear opens it, each switch's stored
 * value (per profile or for the TV), Pop-up Banner's list, New Episodes moved from Customize Home. With -PvoiceFrames=<dir>,
 * each design scene is saved at 1920 x 1080 under its reference's name.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NotificationsPageTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private ActivityController<SettingsActivity> controller;
    private SettingsActivity activity;
    private SharedPreferences prefs;

    @Before public void setup() {
        new android.app.Instrumentation().setInTouchMode(false);
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "notif-page"));
        Profiles.INSTANCE.add(app, "Belta", "fixture", Profiles.INSTANCE.getCOLORS()[0]); // the references' profile
        prefs = app.getSharedPreferences("settings", 0);
    }

    @After public void close() {
        if (controller != null) controller.pause().stop().destroy();
        addon(false);
    }

    /** The profile's add-ons as loaded: with Stremboxd (the Letterboxd add-on) or without any. */
    private void addon(boolean installed) {
        Map<String, List<Addon>> cache = getField(Stremio.INSTANCE, "addonsCache");
        if (!installed) { cache.remove("fixture"); return; }
        try {
            org.json.JSONObject manifest = new org.json.JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd")
                .put("catalogs", new org.json.JSONArray());
            cache.put("fixture", List.of(new Addon(new org.json.JSONObject().put("manifest", manifest)
                .put("transportUrl", "http://127.0.0.1/manifest.json"))));
        } catch (org.json.JSONException e) { throw new AssertionError(e); }
    }

    /** As the center's gear opens it. */
    private void open() {
        controller = Robolectric.buildActivity(SettingsActivity.class,
            new Intent(app, SettingsActivity.class).putExtra("group", "NOTIFICATIONS")).setup();
        activity = controller.get();
        idle();
    }

    private void idle() { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)); }
    private View focus() { return activity.getWindow().getDecorView().findFocus(); }
    private ViewGroup rows() { return getField(activity, "detailRows"); }
    private View row(String label) {
        for (int i = 0; i < rows().getChildCount(); i++)
            if (label.equals(getField(rows().getChildAt(i), "label"))) return rows().getChildAt(i);
        throw new AssertionError(label);
    }
    private String group() { return String.valueOf((Object) getField(activity, "selectedGroup")); }
    private View menu(String group) {
        Map<?, View> groups = getField(activity, "groupViews");
        for (Map.Entry<?, View> g : groups.entrySet()) if (g.getKey().toString().equals(group)) return g.getValue();
        throw new AssertionError(group);
    }

    private static TextView text(View root, String exact) {
        if (root instanceof TextView && root.isShown() && exact.equals(((TextView) root).getText().toString())) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView t = text(((ViewGroup) root).getChildAt(i), exact);
            if (t != null) return t;
        }
        return null;
    }

    private void key(int code) {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        idle();
    }

    @Test public void theGearsPageHasItsRowsAndTheMenuFocused() throws Exception {
        addon(true);
        open();
        assertEquals("NOTIFICATIONS", group());
        assertSame(menu("NOTIFICATIONS"), focus());
        assertEquals("Notifications", ((TextView) getField(activity, "detailTitle")).getText().toString());
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < rows().getChildCount(); i++) labels.add(getField(rows().getChildAt(i), "label"));
        assertEquals(List.of("Notify Me", "New Episodes", "Letterboxd Friends", "Which Friends", "Which Activity", "App Updates",
            "Pop-up Banner"), labels);
        for (String friends : new String[]{"Letterboxd Friends", "Which Friends", "Which Activity"})
            assertNotNull(friends, text(row(friends), "THIS PROFILE"));
        assertNotNull(text(row("Which Friends"), "All Friends"));
        assertNotNull(text(row("Which Activity"), "3 of 6 On")); // On Your Watchlist, Rated and Reviewed
        // THIS PROFILE on Notify Me and New Episodes; App Updates and Pop-up Banner belong to the TV.
        assertNotNull(text(row("Notify Me"), "THIS PROFILE"));
        assertNotNull(text(row("New Episodes"), "THIS PROFILE"));
        assertNull(text(row("App Updates"), "THIS PROFILE"));
        assertNull(text(row("Pop-up Banner"), "THIS PROFILE"));
        assertNotNull(text(row("Pop-up Banner"), "Notify Me and Episodes"));
        assertEquals(app.getString(R.string.hint_notifications), ((TextView) getField(activity, "hint")).getText().toString());
        shot("01-page-at-rest");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // the first row; Down stops at the last
        assertSame(row("Notify Me"), focus());
        row("Pop-up Banner").requestFocus(); // (Robolectric moves focus between rows only when asked)
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(row("Pop-up Banner"), focus());
        row("App Updates").requestFocus();
        assertTrue(((TextView) getField(activity, "hint")).getText().toString().startsWith(app.getString(R.string.notif_updates_hint)));
        row("Which Activity").requestFocus();
        assertTrue(((TextView) getField(activity, "hint")).getText().toString().startsWith(app.getString(R.string.notif_which_activity_hint)));
        shot("02-row-focused");
        key(KeyEvent.KEYCODE_BACK);
        assertSame(menu("NOTIFICATIONS"), focus());
    }

    @Test public void eachSwitchStoresWhereItBelongs() {
        prefs.edit().putBoolean("episodeAlerts@1", false).commit(); // Customize Home's old New Episode Alerts, off
        open();
        assertNotNull(text(row("New Episodes"), "Off"));
        assertNotNull(text(row("Notify Me"), "On"));
        row("Notify Me").performClick();
        row("New Episodes").performClick();
        row("App Updates").performClick();
        idle();
        assertFalse(prefs.getBoolean("showing:Notifications:notifyAlerts@1", true));
        assertTrue(prefs.getBoolean("episodeAlerts@1", false)); // the same value the episode check reads
        assertFalse(prefs.getBoolean("updateAlerts", true)); // for the TV: no profile in its key
        assertFalse(prefs.contains("updateAlerts@1"));
        assertFalse(prefs.contains("notifyAlerts"));
        assertNotNull(text(row("Notify Me"), "Off"));
        assertNotNull(text(row("New Episodes"), "On"));
        assertNotNull(text(row("App Updates"), "Off"));
        // Read back on a new Settings.
        controller.pause().stop().destroy();
        open();
        assertNotNull(text(row("Notify Me"), "Off"));
        assertNotNull(text(row("App Updates"), "Off"));
        // A removed profile's own switch goes with it; the TV's stays.
        Settings.INSTANCE.forget(app, "1");
        assertFalse(prefs.contains("showing:Notifications:notifyAlerts@1"));
        assertTrue(prefs.contains("updateAlerts"));
    }

    @Test public void customizeHomeHasNoNewEpisodeAlertsRow() throws Exception {
        open();
        menu("CUSTOMIZE").requestFocus();
        idle();
        assertNull(text(rows(), app.getString(R.string.episode_alerts)));
        assertNotNull(text(rows(), app.getString(R.string.blur_thumbnails)));
        assertNotNull(text(rows(), app.getString(R.string.episode_badges)));
        shot("07b-customize-home-after");
    }

    @Test public void popUpBannerPicksOneOfThreeAndSaysWhichIsTheDefault() throws Exception {
        open();
        row("Pop-up Banner").requestFocus();
        idle();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog list = ShadowDialog.getLatestDialog();
        assertTrue(list.isShowing());
        View picker = list.getWindow().getDecorView();
        assertNotNull(text(picker, "Pop-up Banner"));
        assertNotNull(text(picker, "All Alerts"));
        TextView middle = text(picker, "Notify Me and Episodes (Default)");
        assertNotNull(middle);
        assertTrue(middle.isFocused()); // on the current value
        assertNotNull(text(picker, "Bell Only"));
        shot("03c-banner-picker");
        ((View) text(picker, "Bell Only")).performClick();
        idle();
        assertFalse(list.isShowing());
        assertEquals("bell", prefs.getString("popupBanner", null));
        assertNotNull(text(row("Pop-up Banner"), "Bell Only"));
    }

    @Test public void largeTextScrollsByTheExistingRules() throws Exception {
        addon(true);
        prefs.edit().putInt("uiScale", 115).commit();
        open();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        row("Pop-up Banner").requestFocus();
        assertSame(row("Pop-up Banner"), focus());
        shot("06-large-text");
    }

    /** Review M1: ten menu items (Quick Settings shown) at Large Text all sit inside the panel and on screen. */
    @Test public void largeTextWithAPinKeepsAboutInsideThePanel() throws Exception {
        addon(true);
        prefs.edit().putInt("uiScale", 115).putString("quickSettings@1", "[\"episodeAlerts\"]").commit();
        open();
        assertTrue(menu("QUICK").isShown());
        View about = menu("ABOUT");
        View panel = (View) about.getParent();
        int[] a = new int[2], p = new int[2];
        about.getLocationInWindow(a);
        panel.getLocationInWindow(p);
        assertTrue(a[1] + about.getHeight() + " > " + (p[1] + panel.getHeight()), a[1] + about.getHeight() <= p[1] + panel.getHeight());
        assertTrue(a[1] + about.getHeight() <= activity.getWindow().getDecorView().getHeight());
        shot("06b-large-text-pinned");
    }

    // ---------- Letterboxd Friends (notifideas-20261219 step 2) ----------

    @Test public void whichFriendsAndWhichActivityShowOnlyWhileTheSwitchIsOn() {
        addon(true);
        open();
        row("Letterboxd Friends").performClick();
        idle();
        assertFalse(prefs.getBoolean("showing:Notifications:letterboxdFriends@1", true));
        assertFalse(row("Which Friends").isShown());
        assertFalse(row("Which Activity").isShown());
        assertNotNull(text(row("Letterboxd Friends"), "Off"));
        row("Letterboxd Friends").performClick();
        idle();
        assertTrue(prefs.getBoolean("showing:Notifications:letterboxdFriends@1", false));
        assertTrue(row("Which Friends").isShown() && row("Which Activity").isShown());
        // A removed profile's friend settings go with it.
        prefs.edit().putString("showing:Notifications:notifFriends@1", "Maya").putString("showing:Notifications:notifActivity@1", "rated").commit();
        Settings.INSTANCE.forget(app, "1");
        assertFalse(prefs.contains("showing:Notifications:letterboxdFriends@1") || prefs.contains("showing:Notifications:notifFriends@1") || prefs.contains("showing:Notifications:notifActivity@1"));
    }

    @Test public void friendsPinsReturnAfterTheSwitchAndAddonReturn() {
        String who = "showing:Notifications:pin:notifFriends@1";
        String what = "showing:Notifications:pin:notifActivity@1";
        prefs.edit().putString("quickSettings@1", "[\"episodeAlerts\"]")
            .putInt(who, 1).putInt(what, 2).commit();
        addon(true);
        open();
        menu("QUICK").requestFocus();
        idle();
        assertTrue(row("Which Friends").isShown());
        assertTrue(row("Which Activity").isShown());
        menu("NOTIFICATIONS").requestFocus();
        idle();
        row("Letterboxd Friends").performClick();
        idle();
        menu("QUICK").requestFocus();
        idle();
        assertNull(text(rows(), "Which Friends"));
        assertNull(text(rows(), "Which Activity"));

        controller.pause().stop().destroy();
        addon(false);
        open();
        menu("QUICK").requestFocus();
        idle();
        assertNull(text(rows(), "Which Friends"));
        assertNull(text(rows(), "Which Activity"));
        assertEquals(1, prefs.getInt(who, -1));
        assertEquals(2, prefs.getInt(what, -1));
        assertEquals("[\"episodeAlerts\"]", prefs.getString("quickSettings@1", null));

        controller.pause().stop().destroy();
        addon(true);
        open();
        row("Letterboxd Friends").performClick();
        idle();
        menu("QUICK").requestFocus();
        idle();
        assertTrue(row("Which Friends").isShown());
        assertTrue(row("Which Activity").isShown());
    }

    @Test public void whichFriendsTicksFriendsAndAllFriends() throws Exception {
        addon(true);
        prefs.edit().putString("showing:Notifications:notifFriendNames@1", "Maya\nTheo\nPriya\nSam\nJordan\nAna\nLeo")
            .putString("showing:Notifications:notifFriends@1", "Maya\nPriya\nSam").commit();
        open();
        assertNotNull(text(row("Which Friends"), "3 of 7 Friends"));
        row("Which Friends").requestFocus();
        idle();
        assertTrue(((TextView) getField(activity, "hint")).getText().toString().startsWith(app.getString(R.string.notif_which_friends_hint)));
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog list = ShadowDialog.getLatestDialog();
        View picker = list.getWindow().getDecorView();
        assertNotNull(text(picker, "Which Friends"));
        TextView all = text(picker, "All Friends (Default)");
        assertFalse(all.isSelected());
        assertTrue(text(picker, "Maya").isFocused()); // the first ticked
        assertTrue(text(picker, "Maya").isSelected() && text(picker, "Priya").isSelected() && !text(picker, "Theo").isSelected());
        text(picker, "Theo").requestFocus();
        shot("03-friends-picker");
        text(picker, "Theo").performClick();
        idle();
        assertTrue(list.isShowing()); // stays open
        assertEquals("Maya\nPriya\nSam\nTheo", prefs.getString("showing:Notifications:notifFriends@1", null));
        assertNotNull(text(row("Which Friends"), "4 of 7 Friends"));
        all.performClick();
        idle();
        assertTrue(all.isSelected() && !text(picker, "Maya").isSelected());
        assertEquals("", prefs.getString("showing:Notifications:notifFriends@1", null));
        assertNotNull(text(row("Which Friends"), "All Friends"));
    }

    @Test public void whichActivityHasSixChoicesThreeOn() throws Exception {
        addon(true);
        open();
        row("Which Activity").requestFocus();
        idle();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog list = ShadowDialog.getLatestDialog();
        View picker = list.getWindow().getDecorView();
        assertNotNull(text(picker, "Which Activity"));
        String[] names = {"On Your Watchlist", "Rated", "Watched", "Reviewed", "Liked", "Added to Their Watchlist"};
        boolean[] on = {true, true, false, true, false, false};
        for (int i = 0; i < names.length; i++) assertEquals(names[i], on[i], text(picker, names[i]).isSelected());
        assertNull(text(picker, "Watchlist Changes")); // decision 6
        text(picker, "Watched").requestFocus();
        shot("03b-activity-picker");
        text(picker, "Watched").performClick();
        idle();
        assertTrue(list.isShowing());
        assertEquals("list\nrated\nwatched\nreviewed", prefs.getString("showing:Notifications:notifActivity@1", null));
        assertNotNull(text(row("Which Activity"), "4 of 6 On"));
        for (String n : new String[]{"On Your Watchlist", "Rated", "Watched", "Reviewed"}) text(picker, n).performClick();
        idle();
        assertEquals("", prefs.getString("showing:Notifications:notifActivity@1", null)); // none is kept as none, not the defaults
        assertNotNull(text(row("Which Activity"), "0 of 6 On"));
    }

    @Test public void withoutTheAddOnTheRowIsGreyedAndSaysHowToAddIt() throws Exception {
        open();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < rows().getChildCount(); i++) labels.add(getField(rows().getChildAt(i), "label"));
        assertEquals(List.of("Notify Me", "New Episodes", "Letterboxd Friends", "App Updates", "Pop-up Banner"), labels);
        View greyed = row("Letterboxd Friends");
        assertNotNull(text(greyed, "Add-on Needed"));
        assertEquals(Screen.TEXT_3, text(greyed, "Letterboxd Friends").getCurrentTextColor());
        greyed.requestFocus();
        idle();
        assertTrue(greyed.isFocused()); // reachable
        assertTrue(((TextView) getField(activity, "hint")).getText().toString().startsWith(app.getString(R.string.notif_lbx_needed_hint)));
        shot("04-addon-missing");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog message = ShadowDialog.getLatestDialog();
        View box = message.getWindow().getDecorView();
        assertNotNull(text(box, "Letterboxd Add-on Needed"));
        assertNotNull(text(box, app.getString(R.string.notif_addon_message)));
        assertTrue(text(box, "Open Profile & Add-ons").isFocused());
        assertNotNull(text(box, "OK"));
        shot("04b-addon-missing-ok");
        text(box, "Open Profile & Add-ons").performClick();
        idle();
        assertFalse(message.isShowing());
        assertEquals("PROFILE", group());
        assertSame(menu("PROFILE"), focus());
    }

    /** The screen as the TV draws it, and an open list over it on its dim. */
    private void shot(String name) throws Exception {
        idle();
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View root = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        Dialog dialog = ShadowDialog.getLatestDialog();
        if (dialog != null && dialog.isShowing()) {
            View popup = dialog.getWindow().getDecorView();
            android.view.WindowManager.LayoutParams at = dialog.getWindow().getAttributes();
            c.drawColor(((int) (at.dimAmount * 255) << 24));
            c.translate((root.getWidth() - popup.getWidth()) / 2f + at.x, (root.getHeight() - popup.getHeight()) / 2f + at.y);
            popup.draw(c);
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
}
