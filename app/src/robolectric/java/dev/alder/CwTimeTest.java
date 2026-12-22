package dev.alder;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import kotlin.Lazy;
import kotlin.jvm.functions.Function1;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

/**
 * Owner (2026-12-17): a Continue Watching poster at rest shows no "X Left" in its top-right corner; the widened card keeps its
 * time at the bottom right. A "3 New" count keeps the poster's corner. Fixture titles and pictures only.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CwTimeTest {
    private final Context app = RuntimeEnvironment.getApplication();

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
    }

    private static JSONObject entry(String id, String name) throws Exception {
        JSONObject e = Library.INSTANCE.newItem(id, "movie", name, "https://fixture.test/" + id + ".jpg");
        e.getJSONObject("state").put("timeOffset", 1_800_000L).put("duration", 6_780_000L).put("video_id", id);
        return e;
    }

    @Test public void designPicturesAtLarge() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit();
        String was = System.getProperty("cwFrame");
        System.setProperty("cwFrame", "cw-row-large.png");
        try { restingPostersShowNoTimeAndTheWidenedCardKeepsIt(); }
        finally { if (was == null) System.clearProperty("cwFrame"); else System.setProperty("cwFrame", was); }
    }

    @Test public void restingPostersShowNoTimeAndTheWidenedCardKeepsIt() throws Exception {
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alice", 0, "fixture", null));
        setField(home, "header", new android.widget.FrameLayout(home));
        List<Object> items = new ArrayList<>();
        String[] names = {"Widened", "At Rest", "Three New"};
        for (int i = 0; i < names.length; i++)
            items.add(callInstanceMethod(home, "libraryItem", ClassParameter.from(JSONObject.class, entry("tt000000" + (i + 1), names[i]))));
        Object row = callInstanceMethod(home, "row", ClassParameter.from(String.class, "Continue Watching"),
            ClassParameter.from(List.class, items), ClassParameter.from(Function1.class, null), ClassParameter.from(boolean.class, false),
            ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, true), ClassParameter.from(String.class, null),
            ClassParameter.from(String.class, null), ClassParameter.from(String.class, null));
        ((android.os.Handler) getField(home, "main")).removeCallbacksAndMessages(null);
        List<MediaCardView> cards = new ArrayList<>(callInstanceMethod(row, "getCards"));

        LruCache<String, Bitmap> memory = getField(Images.INSTANCE, "cards");
        memory.evictAll();
        int[] fills = {0xFF5A3A2A, 0xFF2E4A62, 0xFF3F5A3A};
        for (int i = 0; i < cards.size(); i++) {
            MediaCardView card = cards.get(i);
            memory.put(card.getPosterUrl() + "#" + card.getWidthPx(), picture(fills[i], names[i].toUpperCase(), 304, 496));
        }
        cards.get(2).setNewEpisodes(3);
        MediaCardView wide = cards.get(0);
        wide.refresh(wide.getPosterUrl(), "https://fixture.test/art.jpg", true, false, false);
        wide.expand(true, false);
        for (MediaCardView card : cards) card.load(null);
        shadowOf(Looper.getMainLooper()).idle();
        for (MediaCardView card : cards) {
            ImageView image = getField(card, "image");
            if (image.getDrawable() == null) image.setImageBitmap(card == wide ? picture(0xFF5A3A2A, "BACKDROP", 960, 540)
                : picture(fills[cards.indexOf(card)], "POSTER", 304, 496));
            ((View) getField(card, "face")).setAlpha(1f);
            int w = card.getLayoutParams() != null && card.getLayoutParams().width > 0 ? card.getLayoutParams().width : card.getWidthPx();
            unscroll(card); // Robolectric draws a one-line label scrolled out of sight; the TV doesn't
            for (int pass = 0; pass < 2; pass++) { // the corner's words lay out once the card has its size
                card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(card.getHeightPx(), View.MeasureSpec.EXACTLY));
                card.layout(0, 0, w, card.getHeightPx());
                shadowOf(Looper.getMainLooper()).idle();
            }
        }

        String dir = System.getProperty("voiceFrames");
        if (dir != null) {
            // The TV stamps "Ends at" only on a focused card on screen (stampEnds): put it on for the picture.
            LinearLayout stack = ((Lazy<LinearLayout>) getField(wide, "wideMade")).getValue();
            TextView ends = (TextView) stack.getChildAt(1);
            ends.setText(HomeStyle.INSTANCE.endsAt(home, java.time.LocalDate.of(2026, 12, 21).atTime(21, 40)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()));
            ends.setVisibility(View.VISIBLE);
            unscroll(wide);
            wide.measure(View.MeasureSpec.makeMeasureSpec(wide.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(wide.getHeight(), View.MeasureSpec.EXACTLY));
            wide.layout(wide.getLeft(), wide.getTop(), wide.getRight(), wide.getBottom());
            File out = new File(dir);
            out.mkdirs();
            save(new File(out, System.getProperty("cwFrame", "cw-row.png")), frame(cards));
        }

        // At rest: no time in the poster's corner; the count keeps it.
        for (MediaCardView card : cards.subList(1, 3)) {
            Lazy<?> left = getField(card, "leftMade");
            assertTrue(!left.isInitialized() || ((View) left.getValue()).getVisibility() != View.VISIBLE);
        }
        TextView count = (TextView) ((Lazy<?>) getField(cards.get(2), "countMade")).getValue();
        assertEquals(View.VISIBLE, count.getVisibility());
        assertEquals("3 New", count.getText().toString());
        // Widened: the time at the bottom right, as before.
        LinearLayout time = (LinearLayout) ((Lazy<?>) getField(wide, "wideMade")).getValue();
        assertEquals(View.VISIBLE, time.getVisibility());
        assertEquals("1h 23m Left", ((TextView) time.getChildAt(0)).getText().toString());
    }

    /** Astra's review: one counted card at rest, widened, at rest again, then with its count cleared. */
    @Test public void oneCardGoesFromRestToWidenedAndBack() throws Exception {
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alice", 0, "fixture", null));
        setField(home, "header", new android.widget.FrameLayout(home));
        List<Object> items = List.of((Object) callInstanceMethod(home, "libraryItem", ClassParameter.from(JSONObject.class, entry("tt0000003", "Three New"))));
        Object row = callInstanceMethod(home, "row", ClassParameter.from(String.class, "Continue Watching"),
            ClassParameter.from(List.class, items), ClassParameter.from(Function1.class, null), ClassParameter.from(boolean.class, false),
            ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, true), ClassParameter.from(String.class, null),
            ClassParameter.from(String.class, null), ClassParameter.from(String.class, null));
        ((android.os.Handler) getField(home, "main")).removeCallbacksAndMessages(null);
        MediaCardView card = ((List<MediaCardView>) callInstanceMethod(row, "getCards")).get(0);
        card.setNewEpisodes(3);
        card.refresh(card.getPosterUrl(), "https://fixture.test/art.jpg", true, false, false);
        Lazy<?> left = getField(card, "leftMade");
        TextView count = (TextView) ((Lazy<?>) getField(card, "countMade")).getValue();

        // At rest: the count has the corner, no time.
        assertTrue(!left.isInitialized() || ((View) left.getValue()).getVisibility() != View.VISIBLE);
        assertEquals(View.VISIBLE, count.getVisibility());
        assertEquals("3 New", count.getText().toString());

        // Widened: the time and count at the bottom right; nothing in the corner.
        card.expand(true, false);
        shadowOf(Looper.getMainLooper()).idle();
        LinearLayout wide = (LinearLayout) ((Lazy<?>) getField(card, "wideMade")).getValue();
        assertEquals(View.VISIBLE, wide.getVisibility());
        assertEquals(1f, wide.getAlpha(), 0f);
        assertEquals("3 New  •  1h 23m Left", ((TextView) wide.getChildAt(0)).getText().toString());
        assertEquals("Ends at is gold outside the player (design rule 6)", Screen.TUNGSTEN, ((TextView) wide.getChildAt(1)).getCurrentTextColor());
        assertTrue(!left.isInitialized() || ((View) left.getValue()).getVisibility() != View.VISIBLE);
        assertEquals(View.INVISIBLE, count.getVisibility());

        // At rest again: the count is back, the time gone.
        card.expand(false, false);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.INVISIBLE, wide.getVisibility());
        assertTrue(!left.isInitialized() || ((View) left.getValue()).getVisibility() != View.VISIBLE);
        assertEquals(View.VISIBLE, count.getVisibility());
        assertEquals(1f, count.getAlpha(), 0f);

        // No new episodes any more: an empty corner.
        card.setNewEpisodes(0);
        assertEquals(View.INVISIBLE, count.getVisibility());
        assertTrue(!left.isInitialized() || ((View) left.getValue()).getVisibility() != View.VISIBLE);
    }

    private static void unscroll(View v) {
        if (v instanceof TextView) ((TextView) v).setHorizontallyScrolling(false);
        if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) unscroll(((android.view.ViewGroup) v).getChildAt(i));
    }

    private static Bitmap picture(int fill, String name, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, Color.WHITE, fill, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        p.setColor(Color.WHITE);
        p.setTextSize(36f);
        p.setFakeBoldText(true);
        c.drawText(name, (w - p.measureText(name)) / 2, h * 0.6f, p);
        return b;
    }

    private static Bitmap frame(List<MediaCardView> row) {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF101010);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextSize(44f);
        p.setFakeBoldText(true);
        c.drawText("Continue Watching", 88, 210, p);
        int x = 88;
        for (MediaCardView card : row) {
            c.save();
            c.translate(x, 260);
            card.draw(c);
            c.restore();
            x += card.getWidth() + 20;
        }
        return b;
    }

    private static void save(File file, Bitmap b) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
