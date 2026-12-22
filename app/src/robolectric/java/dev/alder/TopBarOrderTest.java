package dev.alder;

import android.app.Application;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import java.io.File;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.ParameterizedRobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/** Home's top bar keeps each tab's own spacing when tabs move while the bar is squeezed. */
@RunWith(ParameterizedRobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths: without them ten tabs fit
public class TopBarOrderTest {
    @ParameterizedRobolectricTestRunner.Parameters(name = "{0}%")
    public static Collection<Object[]> sizes() { return List.of(new Object[]{100}, new Object[]{115}); }
    private static final String[] MORE = {"letterboxd", "discover", "live", "type:anime"}; // tabs 7 to 10

    private final Context app = RuntimeEnvironment.getApplication();
    private final int scale;
    private String api;
    private final List<ActivityController<MainActivity>> open = new ArrayList<>();
    public TopBarOrderTest(int scale) { this.scale = scale; }

    @Before public void setup() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        JSONArray profiles = new JSONArray().put(new JSONObject().put("id", "p1").put("name", "Dana")
            .put("color", Profiles.INSTANCE.getCOLORS()[0]).put("authKey", "bar-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "bar-fixture").commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en").putInt("uiScale", scale).commit();
        app.getSharedPreferences("updates", 0).edit().putLong("checked", System.currentTimeMillis()).commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "bar_http"));
        api = Stremio.INSTANCE.getAPI$app();
        Stremio.INSTANCE.setAPI$app("http://127.0.0.1:9/api/"); // nothing answers: no account is read
        for (String id : new String[]{"services", "calendar"}) Settings.INSTANCE.setTabShown(app, id, true);
    }

    @After public void close() {
        for (var c : open) c.pause().stop().destroy();
        Stremio.INSTANCE.setAPI$app(api);
    }

    private MainActivity home(boolean ten) throws Exception {
        for (String id : MORE) Settings.INSTANCE.setTabShown(app, id, ten);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        open.add(controller);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900));
        JSONArray catalogs = new JSONArray();
        for (String type : new String[]{"tv", "anime"}) catalogs.put(new JSONObject().put("type", type).put("id", "c-" + type).put("name", type));
        JSONObject manifest = new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd").put("catalogs", catalogs);
        setField(controller.get(), "lastAddons", List.of(new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1:9/manifest.json"))));
        return controller.get();
    }

    /** The bar once laid out: its width, then each shown tab's side padding and gap, by tab. */
    private Map<String, String> bar(MainActivity home) {
        callInstanceMethod(home, "arrangeTabs");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900));
        ViewGroup nav = getField(home, "navBar");
        Map<String, String> out = new TreeMap<>();
        out.put("(width)", "" + nav.getWidth());
        Map<?, View> items = getField(home, "navItems");
        items.forEach((page, tab) -> {
            if (tab.getVisibility() == View.VISIBLE)
                out.put(getField(page, "label"), tab.getPaddingLeft() + " " + ((ViewGroup.MarginLayoutParams) tab.getLayoutParams()).getMarginStart());
        });
        return out;
    }

    private List<Object> order(MainActivity home) {
        ViewGroup nav = getField(home, "navBar");
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < nav.getChildCount(); i++) out.add(nav.getChildAt(i));
        return out;
    }

    @Test public void movedTabsKeepTheirOwnSpacing() throws Exception {
        MainActivity six = home(false);
        Map<String, String> fresh = bar(six);
        assertEquals("six tabs and the width", 7, fresh.size());

        MainActivity home = home(true);
        Map<String, String> ten = bar(home);
        assertEquals("ten tabs and the width", 11, ten.size());
        assertNotEquals("ten tabs are squeezed", fresh.get("Home"), ten.get("Home"));
        for (List<String> ids : List.of(
            List.of("type:anime", "live", "shows", "home", "movies", "discover"),
            List.of("calendar", "letterboxd", "library", "type:anime", "home", "services"),
            List.of("home", "movies", "shows"))) {
            List<Object> before = order(home);
            Settings.INSTANCE.setTabOrder(app, ids);
            Map<String, String> moved = bar(home);
            assertNotEquals("the tabs moved: " + ids, before, order(home));
            assertEquals("after moving: " + ids, ten, moved);
        }
        for (String id : MORE) Settings.INSTANCE.setTabShown(app, id, false);
        assertEquals("back to six, as a fresh bar of six", fresh, bar(home));
    }
}
