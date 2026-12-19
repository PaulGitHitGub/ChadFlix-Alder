package dev.alder;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import java.io.File;
import java.io.FileOutputStream;
import org.robolectric.annotation.GraphicsMode;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.widget.TextView;
import kotlin.jvm.functions.Function0;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.setField;

/**
 * White means the remote is on it, and nothing else: the player's buttons are glass at rest and white only when focused, and
 * Pause has the ring (design/playfocus Option B). Since the normal player bar became the dock (owner 2026-12-18) these are the
 * dock's pills (PlayerActivity.pill, ringed as buildDock rings Pause).
 * With -PvoiceArt (the design folder, for still.jpg) and -PvoiceFrames, the button row is saved as build-play/seek/other.png.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayFocusTest {
    private static RoomPill button(PlayerActivity player, boolean primary) {
        return button(player, R.string.player_pause, R.drawable.ic_pause, primary);
    }

    /** A dock pill as buildDock makes it; [primary] is Pause, ringed at rest. */
    private static RoomPill button(PlayerActivity player, int words, int icon, boolean primary) {
        Function0<kotlin.Unit> click = () -> kotlin.Unit.INSTANCE;
        RoomPill pill = callInstanceMethod(player, "pill", ClassParameter.from(int.class, words),
            ClassParameter.from(int.class, icon), ClassParameter.from(Function0.class, click));
        if (primary) pill.setRing(true);
        return pill;
    }

    private static void focus(TextView button, boolean on) { button.getOnFocusChangeListener().onFocusChange(button, on); }

    /** A solid fill in the focus white, or in the cream that passed for it. */
    private static boolean white(Drawable d) {
        if (d instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) d;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) if (white(layers.getDrawable(i))) return true;
            return false;
        }
        if (!(d instanceof GradientDrawable) || ((GradientDrawable) d).getColor() == null) return false;
        int fill = ((GradientDrawable) d).getColor().getDefaultColor();
        return fill == HomeStyle.WHITE || fill == Screen.TEXT;
    }

    /** True when the button's icon is drawn dark (BASE, for a white pill); false when light (white, for glass). */
    private static boolean darkIcon(TextView button) {
        Drawable icon = button.getCompoundDrawablesRelative()[0];
        Bitmap b = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888);
        Rect was = icon.copyBounds();
        icon.setBounds(0, 0, 112, 112);
        icon.draw(new Canvas(b));
        icon.setBounds(was);
        for (int y = 0; y < 112; y++) for (int x = 0; x < 112; x++) {
            int pixel = b.getPixel(x, y);
            if (pixel >>> 24 == 255) return (pixel & 0xFF) < 0x80;
        }
        throw new AssertionError("the icon drew nothing solid");
    }

    @Test public void theIconIsDarkOnWhiteAndLightOnGlass() {
        var player = Robolectric.buildActivity(PlayerActivity.class).get();
        RoomPill playPause = button(player, true), other = button(player, false);
        assertFalse(darkIcon(playPause));
        assertFalse(darkIcon(other));
        focus(other, true);
        assertTrue("a focused secondary button has a light icon on white", darkIcon(other));
        focus(other, false);
        assertFalse(darkIcon(other));

        // Pause becomes Play while the remote is on it: the new icon is dark at once, and light once focus leaves.
        setField(player, "playPause", playPause);
        LinearLayout row = new LinearLayout(player); // a shared parent, so focus can move from one button to the other
        row.addView(playPause);
        row.addView(other);
        playPause.setFocusableInTouchMode(true);
        other.setFocusableInTouchMode(true);
        assertTrue(playPause.requestFocus());
        assertTrue(darkIcon(playPause));
        Drawable pause = playPause.getCompoundDrawablesRelative()[0];
        callInstanceMethod(player, "showPlayIntent", ClassParameter.from(boolean.class, false));
        assertNotSame(pause, playPause.getCompoundDrawablesRelative()[0]);
        assertTrue("Play's new icon is light on the white disc", darkIcon(playPause));
        assertTrue(other.requestFocus());
        assertFalse(playPause.isFocused());
        assertFalse("Play's icon stayed dark on glass", darkIcon(playPause));
        // And swapped at rest, it is light, then dark when focus comes back.
        callInstanceMethod(player, "showPlayIntent", ClassParameter.from(boolean.class, true));
        assertFalse(darkIcon(playPause));
        assertTrue(playPause.requestFocus());
        assertTrue(darkIcon(playPause));
    }

    @Test public void whiteMeansFocusAndNothingElse() {
        var player = Robolectric.buildActivity(PlayerActivity.class).get();
        RoomPill playPause = button(player, true), other = button(player, false);
        assertFalse("Play/Pause is white at rest", white(playPause.getBackground()));
        assertFalse(white(other.getBackground()));

        focus(other, true);
        assertTrue("a focused secondary button is not white", white(other.getBackground()));
        assertFalse(white(playPause.getBackground()));
        focus(other, false);
        assertFalse(white(other.getBackground()));

        Drawable rest = playPause.getBackground();
        // Pause's ring: the others' glass with a layer over it that has no fill, which the others don't have.
        assertEquals(2, ((LayerDrawable) rest).getNumberOfLayers());
        assertEquals("the same glass under the ring", ((LayerDrawable) other.getBackground()).getNumberOfLayers(),
            ((LayerDrawable) ((LayerDrawable) rest).getDrawable(0)).getNumberOfLayers());
        assertTrue("the others are the glass alone", ((LayerDrawable) other.getBackground()).getDrawable(1) instanceof LayerDrawable);
        GradientDrawable ring = (GradientDrawable) ((LayerDrawable) rest).getDrawable(1);
        assertEquals(0, ring.getColor().getDefaultColor());
        focus(playPause, true);
        Drawable lit = playPause.getBackground();
        assertTrue(white(lit));
        focus(playPause, false);
        assertSame(rest, playPause.getBackground()); // cached faces: a focus change builds nothing
        focus(playPause, true);
        assertSame(lit, playPause.getBackground());
    }

    /** The dock's left pills (Pause, Audio & Subtitles, Info) as buildDock lays them out, over the design's film still and bottom
     *  shade, for the design gate. */
    @Test public void frames() throws Exception {
        String dir = System.getProperty("voiceFrames"), art = System.getProperty("voiceArt");
        org.junit.Assume.assumeTrue(dir != null && art != null);
        Bitmap still = BitmapFactory.decodeFile(new File(art, "still.jpg").getPath());
        for (String scene : new String[]{"play", "seek", "other"}) {
            var player = Robolectric.buildActivity(PlayerActivity.class).get();
            float dp = player.getResources().getDisplayMetrics().density;
            RoomPill playPause = button(player, true);
            RoomPill audio = button(player, R.string.player_audio_subtitles, R.drawable.ic_subtitles, false);
            RoomPill info = button(player, R.string.player_info, R.drawable.ic_info, false);
            info.setText("");
            RoomPill stream = button(player, R.string.player_change_stream, R.drawable.ic_sources, false);
            LinearLayout row = new LinearLayout(player);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding((int) (60 * dp), 0, (int) (60 * dp), 0);
            for (RoomPill p : new RoomPill[]{playPause, audio, info}) {
                var lp = new LinearLayout.LayoutParams(-2, -2); lp.setMarginEnd((int) (10 * dp)); row.addView(p, lp);
            }
            row.addView(new View(player), new LinearLayout.LayoutParams(0, 1, 1f));
            row.addView(stream, new LinearLayout.LayoutParams(-2, -2));
            if (scene.equals("play")) focus(playPause, true);
            if (scene.equals("other")) focus(stream, true);
            int w = 1920, h = (int) (76 * dp);
            row.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            row.layout(0, 0, w, h);
            Bitmap out = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawBitmap(still, null, new Rect(0, 0, 1920, 1080), new Paint(Paint.FILTER_BITMAP_FLAG));
            var shade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xBF0E0C0A, 0x590E0C0A, 0x000E0C0A});
            shade.setBounds(0, 1080 - (int) (220 * dp), 1920, 1080);
            shade.draw(c);
            c.translate(0, 1080 - (int) (11 * dp) - h);
            row.draw(c);
            try (FileOutputStream file = new FileOutputStream(new File(dir, "build-" + scene + ".png"))) {
                out.compress(Bitmap.CompressFormat.PNG, 100, file);
            }
        }
    }
}
