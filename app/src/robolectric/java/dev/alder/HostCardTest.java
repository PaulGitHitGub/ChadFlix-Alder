package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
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
        assertTrue("Choose a File starts focused", focusable(card, "Choose a File").isFocused());
        press(card, "Choose a File");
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
        View choose = focusable(card, "Choose a File");
        assertTrue("Choose a File still starts focused", choose.isFocused());
        assertEquals("down from the chip is Choose a File", choose.getId(), chip.getNextFocusDownId());
        assertEquals("the chip stops Left and Right", chip.getId(), chip.getNextFocusRightId());
        chip.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        Dialog list = ShadowDialog.getLatestDialog();
        assertNotSame(card, list);
        TextView mine = (TextView) find(list.getWindow().getDecorView(), "Justin");
        assertNotNull(mine.getCompoundDrawablesRelative()[0]);
        assertNotNull("the host now is checked", mine.getCompoundDrawablesRelative()[2]);
        press(list, "Katie");
        assertFalse(list.isShowing());
        assertTrue(card.isShowing());
        assertNotNull(find(root, "Hosting as Katie"));
        press(card, "Choose a File");
        assertEquals(1, chosen);
        assertEquals("Katie", RoomUi.INSTANCE.getHost().getName());
        assertEquals("the app's own profile stays", justin.getId(), Profiles.INSTANCE.active(app).getId());
    }
}
