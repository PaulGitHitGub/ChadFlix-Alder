package dev.alder;

import android.app.Application;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** The name box (New Watchlist, Rename, an add-on's address) and the TV's keyboard: the page behind them keeps its place. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
public class NameBoxTest {
    private final android.content.Context app = RuntimeEnvironment.getApplication();
    private ActivityController<? extends Screen> controller;
    private String api;

    @Before public void setup() throws Exception {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("profiles", new JSONArray().put(new JSONObject().put("id", "p1")
            .put("name", "Dana").put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "box-fixture")).toString())
            .putString("active", "p1").putString("authKey", "box-fixture").commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new java.io.File(app.getCacheDir(), "box_http"));
        api = Stremio.INSTANCE.getAPI$app();
        Stremio.INSTANCE.setAPI$app("http://127.0.0.1:9/api/"); // nothing answers: no account is read
    }

    @After public void close() {
        android.app.Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        Stremio.INSTANCE.setAPI$app(api);
    }

    private <T extends Screen> T open(Class<T> page) {
        ActivityController<T> c = Robolectric.buildActivity(page).setup();
        controller = c;
        idle();
        return c.get();
    }

    private void idle() { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); }

    /** The page behind the box keeps its place when the keyboard opens. */
    @Test public void thePageBehindStaysPut() {
        MainActivity page = open(MainActivity.class);
        page.editWatchlistName$app(null, null, name -> kotlin.Unit.INSTANCE);
        assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            page.getWindow().getAttributes().softInputMode & android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
    }
}
