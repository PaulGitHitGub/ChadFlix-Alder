package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Who's Here Tonight? in the Jewel palette: white initials on each colour, and a profile saved in the old palette keeps its slot. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ProfilePickerPaletteTest {
    @Test public void initialsAreWhiteOnTheJewelColours() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        String[] names = {"Maya", "Sam", "Priya", "Jordan", "Alex"};
        int[] saved = {0xFFF3D9B1, 0xFF2E9A62, 0xFF3D76D6, 0xFFA6A2BD, 0xFFCE4C76}; // Maya and Jordan still in the old palette
        JSONArray list = new JSONArray();
        for (int i = 0; i < names.length; i++)
            list.put(new JSONObject().put("id", "p" + i).put("name", names[i]).put("color", saved[i]).put("authKey", "k" + i));
        app.getSharedPreferences("account", Context.MODE_PRIVATE).edit().putString("profiles", list.toString()).putString("active", "p0").commit();
        ProfilesActivity a = Robolectric.buildActivity(ProfilesActivity.class, new Intent().putExtra("pick", true)).setup().get();
        shadowOf(Looper.getMainLooper()).idle();
        List<TextView> faces = new ArrayList<>();
        collect(a.getWindow().getDecorView(), names, faces);
        assertEquals(5, faces.size());
        int[] colours = Profiles.INSTANCE.getCOLORS();
        for (int i = 0; i < faces.size(); i++) {
            assertEquals(names[i] + " white letter", Screen.TEXT, faces.get(i).getCurrentTextColor());
            GradientDrawable disc = (GradientDrawable) faces.get(i).getBackground();
            assertEquals(names[i] + " in its slot's Jewel colour", colours[i], disc.getColor().getDefaultColor());
        }
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        a.getWindow().getDecorView().draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(new File(dir, "H-profile-picker.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    /** The new-profile page's colour row: the picked swatch ticked in white, the focused one ringed in gold. */
    @Test public void swatchRowTicksWhiteAndRingsGold() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("account", Context.MODE_PRIVATE).edit().clear().commit();
        ProfilesActivity a = Robolectric.buildActivity(ProfilesActivity.class).setup().get();
        shadowOf(Looper.getMainLooper()).idle();
        List<View> swatches = new ArrayList<>();
        swatches(a.getWindow().getDecorView(), swatches);
        int[] colours = Profiles.INSTANCE.getCOLORS();
        assertEquals(5, swatches.size());
        swatches.get(2).performClick(); // blue picked
        swatches.get(3).requestFocus(); // the remote on violet
        shadowOf(Looper.getMainLooper()).idle();
        for (int i = 0; i < 5; i++) {
            assertEquals(colours[i], ((GradientDrawable) swatches.get(i).getBackground()).getColor().getDefaultColor());
            assertEquals("only the picked one is ticked", i == 2, swatches.get(i).getForeground() != null);
        }
        assertTrue(swatches.get(3).isFocused());
        assertFalse("no grey focus square behind the ring", swatches.get(3).getDefaultFocusHighlightEnabled());
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        a.getWindow().getDecorView().draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(new File(dir, "H-profile-swatches.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    /** The colour row's swatches, in order: plain focusable views on a profile colour. */
    private static void swatches(View v, List<View> out) {
        if (!(v instanceof ViewGroup) && !(v instanceof TextView) && v.isFocusable() && v.getBackground() instanceof GradientDrawable) out.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) swatches(((ViewGroup) v).getChildAt(i), out);
    }

    /** The tiles' initials, in order: one-letter TextViews that are a name's first letter. */
    private static void collect(View v, String[] names, List<TextView> out) {
        if (v instanceof TextView && out.size() < names.length
                && ((TextView) v).getText().toString().equals(names[out.size()].substring(0, 1))) out.add((TextView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), names, out);
    }
}
