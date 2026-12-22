package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import kotlin.Unit;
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

/** Host a Watch Party!: its title, the one-line "Hosting as" chip, and the chip's drop-down of profiles when there are two. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HostCardTest {
    private ActivityController<RoomPlayScenesTest.Host> controller;
    private Context app;
    private int chosen;

    @Before public void setup() {
        new android.app.Instrumentation().setInTouchMode(false); // a TV: the remote, never touch
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("account", Context.MODE_PRIVATE).edit().clear().commit();
        RoomUi.INSTANCE.setHost(null);
        chosen = 0;
    }

    @After public void tearDown() {
        if (controller != null) controller.pause().stop().destroy();
        RoomUi.INSTANCE.setHost(null);
    }

    private Dialog open(Profile me) {
        controller = Robolectric.buildActivity(RoomPlayScenesTest.Host.class).setup();
        RoomViewsKt.hostMovieCard(controller.get(), me, () -> { chosen++; return Unit.INSTANCE; });
        shadowOf(Looper.getMainLooper()).idle();
        return ShadowDialog.getLatestDialog();
    }

    private static View find(View root, String exact) {
        if (root instanceof TextView && exact.equals(((TextView) root).getText().toString())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = find(((ViewGroup) root).getChildAt(i), exact);
            if (found != null) return found;
        }
        return null;
    }

    /** A room card is as wide as its widest line plus its own padding: no minimum width. */
    static int hugs(Dialog d) {
        ViewGroup card = (ViewGroup) ((ViewGroup) d.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
        int widest = 0;
        for (int i = 0; i < card.getChildCount(); i++) widest = Math.max(widest, card.getChildAt(i).getMeasuredWidth());
        assertEquals("hugs its widest line", widest + card.getPaddingLeft() + card.getPaddingRight(), card.getMeasuredWidth());
        return card.getMeasuredWidth();
    }

    private static void windowFocus(View in, boolean has) {
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(in.getViewTreeObserver(), "dispatchOnWindowFocusChange",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, has));
    }

    private static View focusable(Dialog d, String words) {
        View v = find(d.getWindow().getDecorView(), words);
        assertNotNull(words, v);
        while (!v.isClickable()) v = (View) v.getParent();
        return v;
    }

    private static void press(Dialog d, String words) {
        focusable(d, words).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void oneProfileIsAPlainChipUnderTheNewTitle() {
        Profile justin = Profiles.INSTANCE.add(app, "Justin", "key-j", Profiles.INSTANCE.getCOLORS()[0]);
        Dialog card = open(justin);
        View root = card.getWindow().getDecorView();
        assertNotNull(find(root, "Host a Watch Party!"));
        assertNull("no copy line", find(root, "Everyone needs a copy of this movie."));
        View words = find(root, "Hosting as Justin");
        assertNotNull("one line, one space", words);
        LinearLayout chip = (LinearLayout) words.getParent();
        assertEquals("no chevron", 2, chip.getChildCount());
        assertFalse("nothing to pick", chip.isFocusable());
        assertTrue("Choose a Source starts focused", focusable(card, "Choose a Source").isFocused());
        assertEquals("540 px as drawn, plus \"Choose a Source\" over \"Choose a File\"", 588, hugs(card), 20);
        shot("H-host-card", card, null);
        press(card, "Choose a Source");
        assertEquals(1, chosen);
        assertEquals("Justin", RoomUi.INSTANCE.getHost().getName());
    }

    @Test public void twoProfilesPickTheHostWithoutSwitchingTheApp() {
        Profile justin = Profiles.INSTANCE.add(app, "Justin", "key-j", Profiles.INSTANCE.getCOLORS()[0]);
        Profiles.INSTANCE.add(app, "Katie", "key-k", Profiles.INSTANCE.getCOLORS()[2]);
        Profiles.INSTANCE.setActive(app, justin.getId());
        Dialog card = open(justin);
        View root = card.getWindow().getDecorView();
        LinearLayout chip = (LinearLayout) find(root, "Hosting as Justin").getParent();
        assertEquals("a chevron after the name", 3, chip.getChildCount());
        assertTrue(chip.isFocusable());
        View choose = focusable(card, "Choose a Source");
        assertTrue("Choose a Source still starts focused", choose.isFocused());
        int wide = hugs(card);
        assertEquals(588, wide, 20);
        assertEquals("down from the chip is Choose a Source", choose.getId(), chip.getNextFocusDownId());
        assertEquals("the chip stops Left and Right", chip.getId(), chip.getNextFocusRightId());
        shot("H-host-card-two", card, null);
        int rest = chip.getWidth();
        chip.requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the name is semibold lit or not, so the chip keeps its width", rest, chip.getWidth());
        shot("H-host-card-lit", card, null);
        chip.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        Dialog list = ShadowDialog.getLatestDialog();
        assertNotSame(card, list);
        TextView mine = (TextView) find(list.getWindow().getDecorView(), "Justin");
        assertNotNull(mine.getCompoundDrawablesRelative()[0]);
        assertNotNull("the host now is checked", mine.getCompoundDrawablesRelative()[2]);
        // As drawn: no heading, 182 dp wide, rows 38 dp with a 22 dp circle; the focused row is soft grey (design choice C).
        float dp = app.getResources().getDisplayMetrics().density;
        assertFalse("no heading", find(list.getWindow().getDecorView(), "Hosting as").isShown());
        assertEquals(Math.round(182 * dp), list.getWindow().getAttributes().width);
        assertEquals(Math.round(38 * dp), mine.getMinHeight());
        assertEquals(Math.round(22 * dp), mine.getCompoundDrawablesRelative()[0].getBounds().width());
        mine.requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(mine.isFocused());
        assertEquals("the profile in use stays gold on the grey row", Screen.TUNGSTEN, mine.getCurrentTextColor());
        View drop = ((ViewGroup) list.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
        assertTrue("the drop-down fits inside the narrower card", drop.getWidth() < wide);
        // Fix 18: the list is narrower than the button row, so the buttons go while it is open ("C" and "el" showed beside it).
        View buttons = (View) choose.getParent();
        assertEquals("gone with the click, before the list's first frame", View.INVISIBLE, buttons.getVisibility());
        if (System.getProperty("voiceFrames") != null) { // as it was: the buttons' ends beside the list
            buttons.setVisibility(View.VISIBLE);
            shot("H-host-card-dropdown-before", card, list);
            buttons.setVisibility(View.INVISIBLE);
        }
        shot("H-host-card-dropdown", card, list);
        press(list, "Katie");
        assertFalse(list.isShowing());
        assertTrue(card.isShowing());
        windowFocus(chip, true); // the card has the remote again (the rig's windows don't pass focus on themselves)
        assertEquals("the buttons are back with the remote", View.VISIBLE, buttons.getVisibility());
        assertNotNull(find(root, "Hosting as Katie"));
        press(card, "Choose a Source");
        assertEquals(1, chosen);
        assertEquals("Katie", RoomUi.INSTANCE.getHost().getName());
        assertEquals("the app's own profile stays", justin.getId(), Profiles.INSTANCE.active(app).getId());
    }

    @Test public void aLongNameEndsInAnEllipsisBeforeTheChevron() {
        Profile longName = Profiles.INSTANCE.add(app, "Bartholomew-Maximilian Featherstonehaugh", "key-l", Profiles.INSTANCE.getCOLORS()[0]);
        Profiles.INSTANCE.add(app, "Katie", "key-k", Profiles.INSTANCE.getCOLORS()[2]);
        Dialog card = open(longName);
        TextView words = findChipWords(card.getWindow().getDecorView());
        assertNotNull(words);
        Layout layout = words.getLayout();
        assertEquals("one line", 1, layout.getLineCount());
        assertTrue("ends in …", layout.getEllipsisCount(0) > 0);
        LinearLayout chip = (LinearLayout) words.getParent();
        assertEquals("the chevron still shows", View.VISIBLE, chip.getChildAt(2).getVisibility());
        float dp = app.getResources().getDisplayMetrics().density;
        View chevron = chip.getChildAt(2);
        assertEquals("a 22 px chevron", Math.round(11 * dp), chevron.getLayoutParams().width);
        // Laid out, not only VISIBLE: its full width, inside the pill, after the words (the 81cc4ab2 frame drew none).
        assertEquals("drawn at its full width", Math.round(11 * dp), chevron.getWidth());
        assertTrue("inside the pill", chevron.getRight() <= chip.getWidth() - chip.getPaddingRight());
        assertTrue("after the words", chevron.getLeft() >= words.getRight());
        assertEquals("the chip is the widest line", chip.getMeasuredWidth(), hugs(card) - 2 * Math.round(32 * dp));
        chip.requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        shot("H-host-card-long-name", card, null);
    }

    @Test public void pickingALongerNameWidensTheCardAndKeepsTheChevron() {
        Profile justin = Profiles.INSTANCE.add(app, "Justin", "key-j", Profiles.INSTANCE.getCOLORS()[0]);
        String longName = "Bartholomew-Maximilian Featherstonehaugh";
        Profiles.INSTANCE.add(app, longName, "key-l", Profiles.INSTANCE.getCOLORS()[2]);
        Dialog card = open(justin);
        int before = hugs(card);
        LinearLayout chip = (LinearLayout) find(card.getWindow().getDecorView(), "Hosting as Justin").getParent();
        chip.requestFocus();
        chip.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        press(ShadowDialog.getLatestDialog(), longName);
        float dp = app.getResources().getDisplayMetrics().density;
        TextView words = findChipWords(card.getWindow().getDecorView());
        assertTrue("ends in …", words.getLayout().getEllipsisCount(0) > 0);
        View chevron = chip.getChildAt(2);
        assertEquals("the chevron at its full width", Math.round(11 * dp), chevron.getWidth());
        assertTrue("inside the pill", chevron.getRight() <= chip.getWidth() - chip.getPaddingRight());
        assertTrue("after the words", chevron.getLeft() >= words.getRight());
        int after = hugs(card);
        assertTrue("the card widened", after > before);
        assertEquals("its window too", after, card.getWindow().getAttributes().width);
        shot("H-host-card-picked-long", card, null);
    }

    private static TextView findChipWords(View root) {
        if (root instanceof TextView && ((TextView) root).getText().toString().startsWith("Hosting as")) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView found = findChipWords(((ViewGroup) root).getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /** The title page's stand-in, the card centred over it dimmed 60%, and the drop-down where its window sits, on 1920 x 1080. */
    private void shot(String name, Dialog card, Dialog list) {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF0E0C0A);
        c.drawColor(0x99000000);
        View face = ((ViewGroup) card.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
        float x = (1920 - face.getWidth()) / 2f, y = (1080 - face.getHeight()) / 2f;
        c.save(); c.translate(x, y); face.draw(c); c.restore();
        if (list != null) {
            c.drawColor(0x29000000);
            View drop = ((ViewGroup) list.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
            // Under the chip, as on the TV (here the card's window is not where the TV puts it, so the window's own x and y are off).
            View chip = (View) findChipWords(face).getParent();
            float cx = x, cy = y;
            for (View v = chip; v != face; v = (View) v.getParent()) { cx += v.getLeft(); cy += v.getTop(); }
            c.save(); c.translate(cx, cy + chip.getHeight() + 12); drop.draw(c); c.restore();
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
    }
}
