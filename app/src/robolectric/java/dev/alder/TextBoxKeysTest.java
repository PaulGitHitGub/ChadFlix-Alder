package dev.alder;

import android.app.Application;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;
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
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/**
 * Leaving a text box with the arrows once Back has closed the TV's keyboard. On the Google TV Streamer (2026-12-21) the
 * closed keyboard still kept every Down, so New Watchlist's Cancel and Create were out of reach. Here the keyboard takes
 * each arrow the page does not take before it, as it did there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
public class TextBoxKeysTest {
    private final android.content.Context app = RuntimeEnvironment.getApplication();
    private ActivityController<? extends Screen> controller;
    private Window window;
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
        window = c.get().getWindow();
        return c.get();
    }

    private void idle() { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); }

    /** An arrow as Android sends it: the page's early look first, then the TV's keyboard, which keeps it. */
    private void arrow(int code) {
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            window.getDecorView().dispatchKeyEventPreIme(new KeyEvent(action, code));
        idle();
    }

    private View focus() { return window.getDecorView().findFocus(); }

    private String focused() { return focus() instanceof TextView ? ((TextView) focus()).getText().toString() : String.valueOf(focus()); }

    private static EditText box(View v) {
        if (v instanceof EditText) return (EditText) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            EditText e = box(((ViewGroup) v).getChildAt(i));
            if (e != null) return e;
        }
        return null;
    }

    /** The remote in the newest dialog's box, [words] typed, the keyboard closed. */
    private void type(String words) {
        window = ShadowDialog.getLatestDialog().getWindow();
        EditText box = box(window.getDecorView());
        box.requestFocus();
        box.setText(words);
        box.setSelection(words.length());
        idle();
    }

    /** Down to a button, along the buttons, and Up into the box again. */
    private void leaves(String action) {
        arrow(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(focused(), focused().equals("Cancel") || focused().equals(action));
        assertTrue(focus().focusSearch(View.FOCUS_UP) instanceof EditText);
    }

    @Test public void newWatchlist() {
        open(MainActivity.class).editWatchlistName$app(null, null, name -> kotlin.Unit.INSTANCE);
        type("Weekend");
        leaves("Create");
    }

    @Test public void addOnAddress() {
        callInstanceMethod(open(AddonsActivity.class), "askUrl");
        type("https://example.org/manifest.json");
        leaves("Add");
    }

    @Test public void profileName() {
        ProfilesActivity page = open(ProfilesActivity.class);
        callInstanceMethod(page, "showName");
        EditText name = getField(page, "nameInput");
        name.requestFocus(); // as the keyboard key does, for the TV's own keyboard
        name.setText("Dana");
        name.setSelection(4);
        idle();
        arrow(KeyEvent.KEYCODE_DPAD_DOWN);
        assertNotSame(name, focus());
        assertTrue(focused(), focused().length() == 1); // one of our own keys
    }

    @Test public void searchWords() {
        SearchActivity page = open(SearchActivity.class);
        EditText words = getField(page, "input");
        callInstanceMethod(page, "append", ClassParameter.from(String.class, "heat"));
        idle();
        words.requestFocus(); // Down from the profile picture
        assertSame(words, focus());
        arrow(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(page, "keyboardButton"), focus());
        words.requestFocus();
        arrow(KeyEvent.KEYCODE_DPAD_DOWN);
        assertNotSame(words, focus());
    }

    /** Typed on a real keyboard from Filters, which goes: the remote is on Keyboard, not the profile picture. */
    @Test public void typingFromFilters() {
        SearchActivity page = open(SearchActivity.class);
        View filters = getField(page, "heroButton");
        assertTrue(filters.requestFocus());
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) page.dispatchKeyEvent(new KeyEvent(action, KeyEvent.KEYCODE_H));
        idle();
        assertEquals("h", ((EditText) getField(page, "input")).getText().toString());
        assertSame(getField(page, "keyboardButton"), focus());
    }

    /** Android itself would move: without a keyboard in the way the box lets go of Down at the end of its words. */
    @Test public void theBoxItselfLetsGo() {
        open(MainActivity.class).editWatchlistName$app(null, null, name -> kotlin.Unit.INSTANCE);
        type("Weekend");
        assertFalse(focus().onKeyDown(KeyEvent.KEYCODE_DPAD_DOWN, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)));
        View next = focus().focusSearch(View.FOCUS_DOWN);
        assertTrue(String.valueOf(next), next instanceof TextView && !(next instanceof EditText));
    }

    /** With the keyboard open, the arrows walk its keys: the box leaves them alone. */
    @Test public void anOpenKeyboardKeepsItsArrows() {
        RemoteField box = new RemoteField(open(MainActivity.class)) { @Override protected boolean keyboardOpen() { return true; } };
        assertFalse(box.onKeyPreIme(KeyEvent.KEYCODE_DPAD_DOWN, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)));
    }

    /** The page behind the box keeps its place when the keyboard opens. */
    @Test public void thePageBehindStaysPut() {
        MainActivity page = open(MainActivity.class);
        page.editWatchlistName$app(null, null, name -> kotlin.Unit.INSTANCE);
        assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            page.getWindow().getAttributes().softInputMode & android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
    }
}
