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
 * White means the remote is on it, and nothing else: the player's buttons are glass at rest and white only when focused.
 * With -PvoiceArt (the design folder, for still.jpg) and -PvoiceFrames, the button row is saved as build-play/seek/other.png.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayFocusTest {
    private static TextView button(PlayerActivity player, boolean primary) {
        return button(player, "Pause", R.drawable.ic_pause, primary);
    }

    private static TextView button(PlayerActivity player, String label, int icon, boolean primary) {
        Function0<kotlin.Unit> click = () -> kotlin.Unit.INSTANCE;
        return callInstanceMethod(player, "button", ClassParameter.from(String.class, label),
            ClassParameter.from(int.class, icon), ClassParameter.from(boolean.class, primary),
            ClassParameter.from(Function0.class, click));
    }

    private static View cell(PlayerActivity player, TextView button, boolean primary) {
        return callInstanceMethod(player, "buttonCell", ClassParameter.from(TextView.class, button),
            ClassParameter.from(boolean.class, primary));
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

    /** True when the button's icon is drawn dark (BASE, for a white disc); false when light (TEXT, for glass). */
    private static boolean darkIcon(TextView button) {
        Drawable icon = button.getForeground();
        Bitmap b = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, 112, 112);
        icon.draw(new Canvas(b));
        for (int y = 0; y < 112; y++) for (int x = 0; x < 112; x++) {
            int pixel = b.getPixel(x, y);
            if (pixel >>> 24 == 255) return (pixel & 0xFF) < 0x80;
        }
        throw new AssertionError("the icon drew nothing solid");
    }

    @Test public void theIconIsDarkOnWhiteAndLightOnGlass() {
        var player = Robolectric.buildActivity(PlayerActivity.class).get();
        TextView playPause = button(player, true), other = button(player, false);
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
        Drawable pause = playPause.getForeground();
        callInstanceMethod(player, "showPlayIntent", ClassParameter.from(boolean.class, false));
        assertNotSame(pause, playPause.getForeground());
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
        TextView playPause = button(player, true), other = button(player, false);
        assertFalse("Play/Pause is white at rest", white(playPause.getBackground()));
        assertFalse(white(other.getBackground()));

        focus(other, true);
        assertTrue("a focused secondary button is not white", white(other.getBackground()));
        assertFalse(white(playPause.getBackground()));
        focus(other, false);
        assertFalse(white(other.getBackground()));

        Drawable rest = playPause.getBackground();
        // The main control's ring: a third layer with no fill, which the others don't have.
        assertEquals(3, ((LayerDrawable) rest).getNumberOfLayers());
        assertEquals(2, ((LayerDrawable) other.getBackground()).getNumberOfLayers());
        GradientDrawable ring = (GradientDrawable) ((LayerDrawable) rest).getDrawable(2);
        assertEquals(0, ring.getColor().getDefaultColor());
        focus(playPause, true);
        Drawable lit = playPause.getBackground();
        assertTrue(white(lit));
        focus(playPause, false);
        assertSame(rest, playPause.getBackground()); // cached faces: a focus change builds nothing
        focus(playPause, true);
        assertSame(lit, playPause.getBackground());
    }

    /** The button row as buildControls lays it out, over the design's film still and bottom shade, for the design gate. */
    @Test public void frames() throws Exception {
        String dir = System.getProperty("voiceFrames"), art = System.getProperty("voiceArt");
        org.junit.Assume.assumeTrue(dir != null && art != null);
        Bitmap still = BitmapFactory.decodeFile(new File(art, "still.jpg").getPath());
        for (String scene : new String[]{"play", "seek", "other"}) {
            var player = Robolectric.buildActivity(PlayerActivity.class).get();
            float dp = player.getResources().getDisplayMetrics().density;
            TextView stream = button(player, player.getString(R.string.player_change_stream), R.drawable.ic_sources, false);
            TextView audio = button(player, player.getString(R.string.player_audio_subtitles), R.drawable.ic_subtitles, false);
            TextView playPause = button(player, player.getString(R.string.player_pause), R.drawable.ic_pause, true);
            TextView info = button(player, player.getString(R.string.player_info), R.drawable.ic_info, false);
            LinearLayout row = new LinearLayout(player), left = new LinearLayout(player), right = new LinearLayout(player);
            for (LinearLayout l : new LinearLayout[]{row, left, right}) { l.setClipChildren(false); l.setClipToPadding(false); }
            row.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            left.setGravity(Gravity.END | Gravity.TOP);
            right.setGravity(Gravity.START | Gravity.TOP);
            left.addView(cell(player, stream, false));
            left.addView(cell(player, audio, false));
            var rule = new LinearLayout.LayoutParams((int) dp, (int) (22 * dp));
            rule.topMargin = (int) (14 * dp); rule.setMarginEnd((int) (10 * dp));
            View a = new View(player); a.setBackgroundColor(Screen.GLASS_EDGE); left.addView(a, rule);
            rule = new LinearLayout.LayoutParams((int) dp, (int) (22 * dp));
            rule.topMargin = (int) (14 * dp); rule.setMarginStart((int) (10 * dp));
            View b = new View(player); b.setBackgroundColor(Screen.GLASS_EDGE); right.addView(b, rule);
            right.addView(cell(player, info, false));
            row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
            row.addView(cell(player, playPause, true));
            row.addView(right, new LinearLayout.LayoutParams(0, -2, 1f));
            if (scene.equals("play")) { focus(playPause, true); playPause.setScaleX(1.06f); playPause.setScaleY(1.06f); }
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
