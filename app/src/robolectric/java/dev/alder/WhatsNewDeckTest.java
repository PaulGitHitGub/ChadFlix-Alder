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
import android.widget.ImageView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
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
 * What's New B, "Tour" (2026-12-19): the deck's key table, Back, Earlier Versions, and its 1920x1080 frames for the
 * designer's references (written to -PvoiceFrames when given, named as the refs).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WhatsNewDeckTest {
    ActivityController<SettingsActivity> controller;
    SettingsActivity activity;
    Dialog dialog;

    @After public void close() {
        if (dialog != null) dialog.dismiss();
        if (controller != null) controller.pause().stop().destroy();
    }

    void open(String version) {
        if (controller == null) { // one Settings screen per test; the page can open on it again
            new android.app.Instrumentation().setInTouchMode(false);
            Context app = RuntimeEnvironment.getApplication();
            Http.INSTANCE.setSaved(new File(app.getCacheDir(), "whats-new"));
            Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
            controller = Robolectric.buildActivity(SettingsActivity.class).setup();
            activity = controller.get();
        }
        activity.whatsNew(version, false);
        idle();
        dialog = ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
    }

    void idle() {
        for (int i = 0; i < 20; i++) { // pictures decode on the pool: let them land
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50));
            try { Thread.sleep(10); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** A key held down: one of its repeats (repeatCount 1). */
    void hold(int code) {
        long now = android.os.SystemClock.uptimeMillis();
        dialog.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 1));
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** The page's ambient colour: the first stop of the root's gradient. */
    int ambient() {
        View root = ((ViewGroup) dialog.findViewById(android.R.id.content)).getChildAt(0);
        return ((android.graphics.drawable.GradientDrawable) root.getBackground()).getColors()[0];
    }

    void dispatch(int code) {
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    void press(int code) {
        dispatch(code);
        shadowOf(Looper.getMainLooper()).idle();
    }

    static void texts(View v, List<TextView> out) {
        if (v instanceof TextView && v.isShown()) out.add((TextView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) texts(((ViewGroup) v).getChildAt(i), out);
    }

    TextView find(String words) {
        List<TextView> all = new ArrayList<>();
        texts(dialog.getWindow().getDecorView(), all);
        for (TextView t : all) if (t.getText().toString().replace('\u00a0', ' ').replaceAll(" +", " ").equals(words)) return t;
        return null;
    }

    String count() {
        List<TextView> all = new ArrayList<>();
        texts(dialog.getWindow().getDecorView(), all);
        for (TextView t : all) if (t.getText().toString().matches("\\d+ of \\d+")) return t.getText().toString();
        return null;
    }

    boolean on(String words) { TextView t = find(words); return t != null && t.isShown(); }

    View focus() { return dialog.getCurrentFocus(); }

    String focusName() {
        View f = focus();
        return f instanceof TextView ? ((TextView) f).getText().toString() : f == null ? "none" : "deck";
    }

    void shot(String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        idle();
        if (dir == null) return;
        View root = dialog.getWindow().getDecorView();
        assertEquals(1920, root.getWidth());
        assertEquals(1080, root.getHeight());
        Bitmap bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(0xff0e0c0a);
        root.draw(canvas);
        Dialog top = ShadowDialog.getLatestDialog();
        if (top != dialog && top.isShowing()) { // Earlier Versions over the page, as the TV dims under a list
            canvas.drawColor(0x99000000);
            View list = top.getWindow().getDecorView();
            canvas.save();
            canvas.translate((1920 - list.getWidth()) / 2f, (1080 - list.getHeight()) / 2f);
            list.draw(canvas);
            canvas.restore();
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    @Test public void keysWalkTheDeck() throws Exception {
        open("1.4-chadflix.28");
        assertEquals("deck", focusName());
        assertEquals("1 of 9", count());
        assertEquals("the pictures of .28 have left the app: no glow", 0xFF34271F, ambient());
        assertTrue(on("Watch Party"));
        assertTrue(on("New · 5 Parts"));
        assertEquals("1 Part", activity.getResources().getQuantityString(R.plurals.whats_new_parts, 1, 1));
        assertTrue(on("Host a Watch Party")); // in the contents and in Next
        shot("ref-1-top");
        shot("ref-2-watchparty");
        press(KeyEvent.KEYCODE_DPAD_LEFT); // nothing before the first card
        assertEquals("1 of 9", count());
        press(KeyEvent.KEYCODE_DPAD_UP); // no story before the first
        assertEquals("1 of 9", count());
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("2 of 9", count());
        assertTrue(on("Part 1 of 5 · Watch Party"));
        press(KeyEvent.KEYCODE_DPAD_CENTER); // OK is Right
        assertEquals("3 of 9", count());
        assertTrue(on("Join with a Code"));
        assertTrue(on("Settings › Profile & Add-ons › Join Room"));
        shot("ref-3b-part-path");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("4 of 9", count());
        assertTrue(on("Part 3 of 5 · Watch Party"));
        shot("ref-3-part");
        press(KeyEvent.KEYCODE_DPAD_UP); // inside parts: the story's own card
        assertEquals("1 of 9", count());
        press(KeyEvent.KEYCODE_DPAD_DOWN); // the next story, past the parts
        assertEquals("7 of 9", count());
        assertTrue(on("Player Buttons Sit Lower"));
        assertTrue(on("Easier to Use"));
        press(KeyEvent.KEYCODE_DPAD_UP); // on a story card: the story before
        assertEquals("1 of 9", count());
        for (int i = 0; i < 5; i++) press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("6 of 9", count());
        assertTrue(on("Part 5 of 5 · Watch Party"));
        press(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("5 of 9", count());
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("8 of 9", count());
        assertTrue(on("New Profile Colors"));
        shot("ref-4-textonly");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("9 of 9", count());
        assertFalse("no Next on the last card", on("Next"));
        shot("ref-4b-textonly-last");
        hold(KeyEvent.KEYCODE_DPAD_RIGHT); // a held Right stops at the last card
        hold(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("deck", focusName());
        press(KeyEvent.KEYCODE_DPAD_DOWN); // after the last story: Got It
        assertEquals("Got It", focusName());
        hold(KeyEvent.KEYCODE_DPAD_RIGHT); // nor does a held key move along the footer
        assertEquals("Got It", focusName());
        assertEquals("9 of 9", count());
        shot("ref-5-last-gotit");
        press(KeyEvent.KEYCODE_DPAD_LEFT); // nothing left of Got It
        assertEquals("Got It", focusName());
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Got It", focusName());
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Earlier Versions", focusName());
        press(KeyEvent.KEYCODE_DPAD_RIGHT); // nothing right of it
        assertEquals("Earlier Versions", focusName());
        shot("ref-5b-earlier-focus");
        press(KeyEvent.KEYCODE_DPAD_UP); // back to the deck, on the same card
        assertEquals("deck", focusName());
        assertEquals("9 of 9", count());
        press(KeyEvent.KEYCODE_DPAD_RIGHT); // Right on the last card: Got It
        assertEquals("Got It", focusName());
        press(KeyEvent.KEYCODE_DPAD_UP);
        press(KeyEvent.KEYCODE_DPAD_CENTER); // OK on the last card: Got It, and the page stays open
        assertEquals("Got It", focusName());
        assertTrue(dialog.isShowing());
        press(KeyEvent.KEYCODE_DPAD_RIGHT);

        // Earlier Versions: the picker, Back to the pill, a pick reads that version on this page.
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog picker = ShadowDialog.getLatestDialog();
        assertNotSame(dialog, picker);
        assertTrue(picker.isShowing());
        TextView current = (TextView) picker.getCurrentFocus();
        assertEquals("1.4-chadflix.28", current.getText().toString());
        shot("ref-6-versions");
        picker.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        picker.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(picker.isShowing());
        assertTrue(dialog.isShowing());
        assertEquals("Earlier Versions", focusName());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        picker = ShadowDialog.getLatestDialog();
        ViewGroup rows = (ViewGroup) picker.getCurrentFocus().getParent();
        TextView v30 = null;
        for (int i = 0; i < rows.getChildCount(); i++)
            if (rows.getChildAt(i) instanceof TextView && ((TextView) rows.getChildAt(i)).getText().toString().equals("1.4-chadflix.30"))
                v30 = (TextView) rows.getChildAt(i);
        assertNotNull(v30);
        v30.performClick();
        idle();
        assertFalse(picker.isShowing());
        assertEquals("deck", focusName());
        assertTrue(on("Version 1.4-chadflix.30"));
        assertEquals("1 of 15", count());
        assertTrue(on("My Lists"));
        assertNotNull(pictureView().getDrawable());
        assertNotEquals("a picked version's card 1 glows with its picture", 0xFF34271F, ambient());
        shot("ref-8-30");
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("9 of 15", count()); // four stories on, past My Lists' and Notifications' parts
        assertTrue(on("Watch Party Icon"));
        shot("ref-8b-30-late");

        // Back closes the page.
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(dialog.isShowing());
    }

    /** The newest version's cards and their pictures; its one card without a picture. */
    @Test public void picturesFollowTheDeck() throws Exception {
        open("1.4-chadflix.30");
        assertEquals("1 of 15", count());
        assertTrue(on("My Lists"));
        assertNotEquals("card 1 glows with its picture, not the neutral brown", 0xFF34271F, ambient());
        shot("ref-9-30");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        idle();
        assertTrue(on("Part 1 of 2 · My Lists"));
        ImageView picture = pictureView();
        Bitmap shownArt = art(picture);
        assertEquals(1f, picture.getAlpha(), 0f);
        assertFalse(shownArt.isRecycled());
        press(KeyEvent.KEYCODE_DPAD_LEFT);
        // The card before is kept too: Left shows its picture at once, never an empty frame.
        assertNotSame(shownArt, art(picture));
        for (int i = 2; i <= 15; i++) {
            press(KeyEvent.KEYCODE_DPAD_RIGHT);
            idle();
            assertEquals(i + " of 15", count());
            assertEquals(i + ": only Stop has no picture", i != 14, ((View) picture.getParent()).isShown());
            shot("ref-9-30-" + i);
        }
    }

    /** From .31 on the notes are English only: another language shows every card in English, and .30 still in its own words. */
    @Test @Config(qualifiers="de-rDE-w960dp-h540dp-land-xhdpi") public void notesWithoutATranslationShowInEnglish() throws Exception {
        open("1.4-chadflix.31");
        List<Change> english = ScreenKt.changesFor(new String(activity.getAssets().open("CHANGELOG.md").readAllBytes(),
            java.nio.charset.StandardCharsets.UTF_8), "1.4-chadflix.31");
        assertFalse(english.isEmpty());
        assertNotNull(pictureView().getDrawable());
        shot("ref-10-31-de");
        for (Change c : english) {
            assertTrue(c.getTitle(), on(c.getTitle()));
            press(KeyEvent.KEYCODE_DPAD_DOWN);
        }
        dialog.dismiss();
        open("1.4-chadflix.30");
        assertTrue(on("Meine Listen"));
        assertFalse(on("My Lists"));
    }

    ImageView pictureView() {
        List<ImageView> found = new ArrayList<>();
        images(dialog.getWindow().getDecorView(), found);
        for (ImageView i : found) if (i.getWidth() == 1040) return (ImageView) ((ViewGroup) i.getParent()).getChildAt(1);
        fail("no picture slot in " + found.size());
        return null;
    }

    static void images(View v, List<ImageView> out) {
        if (v instanceof ImageView) out.add((ImageView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) images(((ViewGroup) v).getChildAt(i), out);
    }

    static Bitmap art(ImageView view) {
        return ((android.graphics.drawable.BitmapDrawable) view.getDrawable()).getBitmap();
    }

    @Test public void crossfadeBothWays() throws Exception {
        java.lang.reflect.Method scale = android.animation.ValueAnimator.class.getDeclaredMethod("setDurationScale", float.class);
        scale.setAccessible(true);
        open("1.4-chadflix.30");
        scale.invoke(null, 1f);
        assertTrue(android.animation.ValueAnimator.areAnimatorsEnabled());
        ImageView top = pictureView(), under = (ImageView) ((ViewGroup) top.getParent()).getChildAt(0);
        for (int key : new int[]{KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT}) {
            Bitmap old = art(top);
            dispatch(key);
            assertSame(old, art(under));
            assertNotSame(old, art(top));
            assertEquals(1f, under.getAlpha(), 0f);
            assertTrue(top.getAlpha() < 1f);
            idle();
            assertNull(under.getDrawable());
            assertEquals(1f, top.getAlpha(), 0f);
        }
        Bitmap lobby = art(top);
        dispatch(KeyEvent.KEYCODE_DPAD_RIGHT);
        dispatch(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(lobby, art(under));
        dispatch(KeyEvent.KEYCODE_DPAD_RIGHT);
        Bitmap host = art(top);
        top.setAlpha(0.6f);
        dispatch(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(host, art(under));
        idle();
        scale.invoke(null, 0f);
        try {
            dispatch(KeyEvent.KEYCODE_DPAD_RIGHT);
            assertNotSame(lobby, art(top));
            assertNull(under.getDrawable());
            assertEquals(1f, top.getAlpha(), 0f);
        } finally { scale.invoke(null, 1f); }
    }

    @org.robolectric.annotation.Implements(android.graphics.BitmapFactory.class)
    public static class Decoder {
        static volatile boolean fail;
        @org.robolectric.annotation.Implementation
        protected static Bitmap decodeStream(java.io.InputStream in, android.graphics.Rect pad, android.graphics.BitmapFactory.Options opts) {
            if (fail) return null;
            return Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
        }
    }

    /** A TV's full screenshot, whatever file is asked for: its bounds, then its pixels at the size asked for. */
    @org.robolectric.annotation.Implements(android.graphics.BitmapFactory.class)
    public static class FullScreenshot {
        static volatile Thread thread; // the page's: only it asks for the bounds
        static final java.util.concurrent.atomic.AtomicInteger now = new java.util.concurrent.atomic.AtomicInteger();
        static final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        static final java.util.concurrent.atomic.AtomicInteger most = new java.util.concurrent.atomic.AtomicInteger();
        @org.robolectric.annotation.Implementation
        protected static Bitmap decodeStream(java.io.InputStream in, android.graphics.Rect pad, android.graphics.BitmapFactory.Options opts) {
            if (opts == null) return Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888); // the page's other art
            opts.outWidth = 1920;
            opts.outHeight = 1080;
            if (opts.inJustDecodeBounds) { thread = Thread.currentThread(); return null; }
            // Only the page's own reads: Settings decodes its subtitle scene behind it.
            if (java.util.Arrays.stream(new Throwable().getStackTrace()).anyMatch(s -> s.getMethodName().contains("whatsNew"))) {
                reads.incrementAndGet();
                most.accumulateAndGet(now.incrementAndGet(), Math::max);
                try { Thread.sleep(60); } catch (InterruptedException e) { throw new AssertionError(e); }
                now.decrementAndGet();
            }
            int by = Math.max(1, opts.inSampleSize);
            Bitmap still = Bitmap.createBitmap(1920 / by, 1080 / by, Bitmap.Config.ARGB_8888);
            try { still.eraseColor(android.graphics.Color.HSVToColor(new float[]{in.available() % 360, 0.9f, 0.9f})); } // each file its own color
            catch (java.io.IOException e) { throw new AssertionError(e); }
            return still;
        }
    }

    /** What's New ships 1920 x 1080 pictures: shown pixel for pixel in the slot, never stretched, and never kept whole. */
    @Test @Config(shadows=FullScreenshot.class) public void aFullScreenshotIsKeptAtTheSlotsSize() {
        FullScreenshot.thread = null;
        open("1.4-chadflix.31");
        ImageView shown = pictureView();
        Bitmap art = art(shown);
        assertNotNull(FullScreenshot.thread);
        assertNotSame("off the main thread", Looper.getMainLooper().getThread(), FullScreenshot.thread);
        assertEquals("the slot", 1040, shown.getWidth());
        assertEquals("not halved to 960 and stretched", 1042, art.getWidth()); // 16:9 over the slot's 1040 x 586: a pixel cut at each side
        assertEquals(586, art.getHeight());
        float[] drawn = new float[9];
        shown.getImageMatrix().getValues(drawn);
        assertEquals("pixel for pixel", 1f, drawn[android.graphics.Matrix.MSCALE_X] * shown.getDrawable().getIntrinsicWidth() / art.getWidth(), 0.001f);
    }

    /** Paging quickly: whole screenshots are decoded one after the other, never several in memory at once. */
    @Test @Config(shadows=FullScreenshot.class) public void quickPagingDecodesOneAtATime() {
        FullScreenshot.most.set(0);
        open("1.4-chadflix.30");
        idle();
        int first = ambient();
        FullScreenshot.reads.set(0);
        for (int i = 0; i < 11; i++) press(KeyEvent.KEYCODE_DPAD_RIGHT);
        for (int i = 0; i < 3; i++) idle();
        assertEquals("12 of 15", count());
        assertEquals(1, FullScreenshot.most.get());
        assertTrue("the cards passed on the way are skipped: " + FullScreenshot.reads, FullScreenshot.reads.get() <= 5);
        int twelfth = ambient();
        assertNotEquals("the twelfth card's own picture", first, twelfth);
        for (int i = 0; i < 11; i++) press(KeyEvent.KEYCODE_DPAD_LEFT);
        for (int i = 0; i < 3; i++) idle();
        assertEquals("1 of 15", count());
        assertEquals("back on the first card: its own picture", first, ambient());
        for (int i = 0; i < 11; i++) press(KeyEvent.KEYCODE_DPAD_RIGHT);
        press(KeyEvent.KEYCODE_DPAD_LEFT);
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        for (int i = 0; i < 3; i++) idle();
        assertEquals("a card left and come back to gets its picture", twelfth, ambient());
    }

    @Test @Config(shadows=Decoder.class) public void failedJumpClearsBothLayers() {
        open("1.4-chadflix.30");
        ImageView top = pictureView();
        assertNotNull(top.getDrawable());
        Decoder.fail = true;
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        idle();
        assertTrue(on("Notifications"));
        assertNull(top.getDrawable());
        assertNull(((ImageView) ((ViewGroup) top.getParent()).getChildAt(0)).getDrawable());
    }

    @Test public void gotItCloses() {
        open("1.4-chadflix.28");
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Got It", focusName());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(dialog.isShowing());
    }

    /** A new keyboard or display makes Android rebuild the page: a deck left behind stopped the app (Main, 2026-12-22). */
    @Test public void aRebuiltPageClosesIt() {
        open("1.4-chadflix.30");
        controller.recreate();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(dialog.isShowing());
    }

    /** Home's requests can hold every shared thread (a TV just woken, no network yet): the deck's pictures don't wait for them. */
    @Test public void picturesDoNotWaitForHomesRequests() throws Exception {
        java.util.concurrent.CountDownLatch answered = new java.util.concurrent.CountDownLatch(1);
        try {
            for (int i = 0; i < 6; i++) Screen.Companion.getPool$app().execute(() -> {
                try { answered.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
            });
            open("1.4-chadflix.30");
            assertNotNull("card 1's picture", pictureView().getDrawable());
        } finally { answered.countDown(); }
    }

    void homeWaits() {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_600));
        idle();
    }

    /** After an update Home opens it by itself: seen once drawn, back on its card if Android rebuilt the page, never once closed. */
    @Test public void aRebuiltHomeOpensItOnceMore() {
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "whats-new"));
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        android.content.SharedPreferences prefs = app.getSharedPreferences("app", 0);
        String version = Updates.INSTANCE.mine(app);
        prefs.edit().putString("seenVersion", "1.4-chadflix.29").commit();
        app.getSharedPreferences("updates", 0).edit().putLong("checked", System.currentTimeMillis()).commit();
        String api = Stremio.INSTANCE.getAPI$app();
        Stremio.INSTANCE.setAPI$app("http://127.0.0.1:9/api/"); // nothing answers: no account is read
        ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            assertEquals("not seen before it shows", "1.4-chadflix.29", prefs.getString("seenVersion", null));
            homeWaits();
            dialog = ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            assertEquals(version, prefs.getString("seenVersion", null));
            press(KeyEvent.KEYCODE_DPAD_RIGHT);
            String card = count();
            assertTrue(card, card.startsWith("2 of "));
            Dialog first = dialog;
            home.recreate();
            assertFalse(first.isShowing());
            home.recreate(); // again before it is back: a keyboard added, then removed
            homeWaits();
            dialog = ShadowDialog.getLatestDialog();
            assertNotSame(first, dialog);
            assertTrue(dialog.isShowing());
            assertEquals(card, count());
            Dialog second = dialog;
            second.onBackPressed();
            assertFalse(second.isShowing());
            home.recreate();
            homeWaits();
            assertSame("closed by the viewer: it stays closed", second, ShadowDialog.getLatestDialog());
            homeWaits();
            assertFalse(second.isShowing());
        } finally {
            dialog.dismiss();
            home.pause().stop().destroy();
            Stremio.INSTANCE.setAPI$app(api);
        }
    }

    /** The TV's own Largest text (font scale 1.3), as the refs ref-7* draw it. */
    @Test @Config(fontScale=1.3f) public void largeText() throws Exception {
        largeScenes("");
        fits("tv-largest");
    }

    /** Largest text with glyphs 7 % wider, as a TV draws Inter beside this rig (Screen.textWiden). */
    @Test @Config(fontScale=1.3f) public void largeTextWide() throws Exception {
        Screen.textWiden = 1.07f;
        try {
            open("1.4-chadflix.28");
            press(KeyEvent.KEYCODE_DPAD_RIGHT);
            press(KeyEvent.KEYCODE_DPAD_RIGHT);
            shot("ref-7-large@wide");
            dialog.dismiss();
            open("1.4-chadflix.29");
            assertTrue(on("Home Is Back"));
            shot("ref-7d-large-29-home@wide");
            dialog.dismiss();
            ends("tv-largest-wide");
        } finally {
            Screen.textWiden = 1f;
        }
    }

    /** The app's own Large Text (Settings › Text and Poster Size, 115 %): the refs' layout, bigger words. */
    @Test public void appLargeText() throws Exception {
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("uiScale", 115).commit();
        try {
            largeScenes("@ui115");
            open("1.4-chadflix.28");
            View gotIt = find("Got It");
            int[] at = new int[2];
            gotIt.getLocationInWindow(at);
            assertTrue("Got It sits inside the page, " + (at[1] + gotIt.getHeight()) + " px", at[1] + gotIt.getHeight() <= 1080 - 64);
            assertTrue("Got It where the refs have it", Math.abs(at[0] - 96) <= 2);
            dialog.dismiss();
            fits("app-large");
        } finally {
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("uiScale").commit();
        }
    }

    void largeScenes(String tag) throws Exception {
        open("1.4-chadflix.28");
        shot("ref-7b-large-watchparty" + tag);
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("3 of 9", count());
        shot("ref-7-large" + tag);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("8 of 9", count());
        shot("ref-7c-large-textonly" + tag);
        dialog.dismiss();
        open("1.4-chadflix.29");
        assertTrue(on("Home Is Back"));
        shot("ref-7d-large-29-home" + tag);
        dialog.dismiss();
    }

    /** Every English card of .31, .30 and .29 keeps its words above the limit (none cut); writes where each column ends. */
    void fits(String label) throws Exception {
        for (String cut : ends(label)) fail("words cut at the limit: " + cut);
    }

    /** Where each card's words end, in the refs' dp of the page (limit 339 beside a picture, 298 on a text-only card). */
    List<String> ends(String label) throws Exception {
        StringBuilder out = new StringBuilder(label + "\n");
        List<String> cut = new ArrayList<>();
        for (String version : new String[] {"1.4-chadflix.31", "1.4-chadflix.30", "1.4-chadflix.29"}) {
            open(version);
            String total = count().replaceAll(".* of ", "");
            for (int n = 1; n <= Integer.parseInt(total); n++) {
                if (n > 1) press(KeyEvent.KEYCODE_DPAD_RIGHT);
                android.widget.ScrollView column = column(dialog.getWindow().getDecorView());
                View words = column.getChildAt(0);
                float end = (column.getTop() + words.getHeight()) / 2f, limit = column.getBottom() / 2f;
                String title = ((TextView) ((ViewGroup) words).getChildAt(0)).getText().toString().replace('\u00a0', ' ');
                out.append(String.format(java.util.Locale.US, "  %s %d %s: ends %.1f, limit %.0f, spare %.1f%n",
                    version.substring(13), n, title, end, limit, limit - end));
                if (words.getHeight() > column.getHeight()) cut.add(version + " " + title);
            }
            dialog.dismiss();
        }
        String dir = System.getProperty("voiceFrames");
        if (dir != null) try (java.io.FileWriter w = new java.io.FileWriter(new File(dir, "column-ends.txt"), true)) { w.write(out.toString()); }
        return cut;
    }

    static android.widget.ScrollView column(View v) {
        if (v instanceof android.widget.ScrollView) return (android.widget.ScrollView) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            android.widget.ScrollView found = column(((ViewGroup) v).getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }
}
