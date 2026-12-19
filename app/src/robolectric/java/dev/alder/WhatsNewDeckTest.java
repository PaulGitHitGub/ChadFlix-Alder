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
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "whats-new"));
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        activity = controller.get();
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

    void press(int code) {
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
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
        assertTrue(on("Watch Party"));
        assertTrue(on("New · 5 Parts"));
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
        ImageView picture = pictureView();
        idle(); // the lobby picture was let go at card 2: it decodes again on the pool and lands here
        assertNotNull("Good to Know keeps the story's picture", picture.getDrawable());
        shot("ref-3c-goodtoknow");
        android.graphics.Bitmap shownArt = ((android.graphics.drawable.BitmapDrawable) picture.getDrawable()).getBitmap();
        System.out.println("goodtoknow alpha=" + picture.getAlpha() + " config=" + shownArt.getConfig() + " recycled=" + shownArt.isRecycled()
            + " size=" + shownArt.getWidth() + "x" + shownArt.getHeight());
        assertEquals(1f, picture.getAlpha(), 0f);
        assertFalse(shownArt.isRecycled());
        press(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("5 of 9", count());
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("8 of 9", count());
        assertTrue(on("New Profile Colors"));
        assertFalse("a card with no picture hides the frame", ((View) picture.getParent()).isShown());
        shot("ref-4-textonly");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("9 of 9", count());
        assertFalse("no Next on the last card", on("Next"));
        shot("ref-4b-textonly-last");
        press(KeyEvent.KEYCODE_DPAD_DOWN); // after the last story: Got It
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
        TextView v27 = null;
        for (int i = 0; i < rows.getChildCount(); i++)
            if (rows.getChildAt(i) instanceof TextView && ((TextView) rows.getChildAt(i)).getText().toString().equals("1.4-chadflix.27"))
                v27 = (TextView) rows.getChildAt(i);
        assertNotNull(v27);
        v27.performClick();
        idle();
        assertFalse(picker.isShowing());
        assertEquals("deck", focusName());
        assertTrue(on("Version 1.4-chadflix.27"));
        assertEquals("1 of 6", count());
        assertTrue(on("A Bell for Notifications"));
        assertNotNull(pictureView().getDrawable());
        shot("ref-8-27");
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("6 of 6", count());
        assertTrue(on("Fixes"));
        shot("ref-8b-27-late");

        // Back closes the page.
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(dialog.isShowing());
    }

    ImageView pictureView() {
        List<ImageView> found = new ArrayList<>();
        images(dialog.getWindow().getDecorView(), found);
        for (ImageView i : found) if (i.getWidth() == 1040) return i;
        fail("no picture slot in " + found.size());
        return null;
    }

    static void images(View v, List<ImageView> out) {
        if (v instanceof ImageView) out.add((ImageView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) images(((ViewGroup) v).getChildAt(i), out);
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

    @Test @Config(fontScale=1.3f) public void largeText() throws Exception {
        open("1.4-chadflix.28");
        shot("ref-7b-large-watchparty");
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("3 of 9", count());
        shot("ref-7-large");
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("8 of 9", count());
        shot("ref-7c-large-textonly");
    }
}
