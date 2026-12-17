package dev.alder;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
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
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

/**
 * Owner (.25): a Continue Watching card for a title opened from Ask AI showed Ask AI's poster, its ratings printed on, unlike
 * every other card. Home's card for it must draw the same plain poster a normal title's does. Fixture titles and pictures only.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CwPosterTest {
    private static final String NORMAL = "https://images.metahub.space/poster/small/tt0000001/img";
    private static final String AI_PLAIN = "https://images.metahub.space/poster/small/tt0000002/img";
    private static final String AI_RATED = "https://posters.example/rated/tt0000002.jpg";
    private static final String OTHER = "https://images.metahub.space/poster/small/tt0000003/img";

    private final Context app = RuntimeEnvironment.getApplication();

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
    }

    private static JSONObject entry(String id, String name, String poster, long offset) throws Exception {
        JSONObject e = Library.INSTANCE.newItem(id, "movie", name, poster);
        e.getJSONObject("state").put("timeOffset", offset).put("duration", 6_000_000L).put("video_id", id);
        return e;
    }

    private MainActivity home() {
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alice", 0, "fixture", null));
        return home;
    }

    private static Object item(MainActivity home, JSONObject entry) {
        return callInstanceMethod(home, "libraryItem", ClassParameter.from(JSONObject.class, entry));
    }

    @Test public void askAiTitlesCardMatchesANormalOne() throws Exception {
        MainActivity home = home();
        Object normal = item(home, entry("tt0000001", "Normal Title", NORMAL, 1_000_000L));
        Object fromAi = item(home, entry("tt0000002", "Asked Title", AI_RATED, 1_000_000L));
        // The saved entry keeps Ask AI's address (nothing saved is changed); the card draws MetaHub's, as the normal one does.
        assertEquals(NORMAL, getField(normal, "poster"));
        assertEquals(AI_PLAIN, getField(fromAi, "poster"));
        assertEquals(((String) getField(normal, "poster")).replace("tt0000001", "tt0000002"), getField(fromAi, "poster"));
        for (String field : new String[] {"showRowRating", "progress", "timeLeft", "resume", "finished"})
            assertEquals(field, (Object) getField(normal, field), getField(fromAi, field));

        // Rendered as Home's Continue Watching cards: the Ask AI title shows the plain fixture picture, not the rated one.
        Bitmap plain = poster(0xFF2E4A62, "ASKED", false);
        Bitmap rated = poster(0xFF2E4A62, "ASKED", true);
        List<MediaCardView> after = row(home, List.of(NORMAL, (String) getField(fromAi, "poster"), OTHER), plain, rated);
        assertSame(plain, shown(after.get(1)));
        List<MediaCardView> before = row(home, List.of(NORMAL, AI_RATED, OTHER), plain, rated);
        assertSame(rated, shown(before.get(1)));

        String dir = System.getProperty("voiceFrames");
        if (dir != null) {
            File out = new File(dir);
            out.mkdirs();
            save(new File(out, "cw-before.png"), frame(before, "Before: the Ask AI title shows Ask AI's rated poster"));
            save(new File(out, "cw-after.png"), frame(after, "After: every card shows the plain poster"));
        }
    }

    private static Bitmap shown(MediaCardView card) {
        ImageView image = getField(card, "image");
        return ((BitmapDrawable) image.getDrawable()).getBitmap();
    }

    /** Home's Continue Watching cards for [urls], their pictures put in the image memory as if already downloaded. */
    private List<MediaCardView> row(MainActivity home, List<String> urls, Bitmap aiPlain, Bitmap aiRated) {
        float d = home.getResources().getDisplayMetrics().density;
        int w = (int) (HomeStyle.CARD_W * d), h = (int) (HomeStyle.CARD_H * d);
        LruCache<String, Bitmap> cards = getField(Images.INSTANCE, "cards");
        cards.evictAll();
        List<MediaCardView> row = new ArrayList<>();
        String[] names = {"NORMAL", "ASKED", "OTHER"};
        int[] fills = {0xFF5A3A2A, 0xFF2E4A62, 0xFF3F5A3A};
        for (int i = 0; i < urls.size(); i++) {
            String url = urls.get(i);
            MediaCardView card = new MediaCardView(home, names[i], url, null, w, h, false, false, 0f, 0.4f, false, 0, false, true,
                false, true, true, true, 0, true, null, HomeStyle.CARD_RADIUS);
            Bitmap picture = url.equals(AI_PLAIN) ? aiPlain : url.equals(AI_RATED) ? aiRated : poster(fills[i], names[i], false);
            Object look = callInstanceMethod(card, "getPictureLook");
            String key = callInstanceMethod(Images.INSTANCE, "key", ClassParameter.from(String.class, url),
                ClassParameter.from(int.class, w), ClassParameter.from(Images.Look.class, look));
            cards.put(key, picture);
            card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            card.layout(0, 0, w, h);
            card.load(null);
            row.add(card);
        }
        return row;
    }

    /** A fixture poster: a plain fill and a name, and with [rated] a strip of ratings printed along its foot, as Ask AI's has. */
    private static Bitmap poster(int fill, String name, boolean rated) {
        Bitmap b = Bitmap.createBitmap(304, 496, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, 496, fill, Color.BLACK, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 304, 496, p);
        p.setShader(null);
        p.setColor(Color.WHITE);
        p.setTextSize(40f);
        p.setFakeBoldText(true);
        c.drawText(name, (304 - p.measureText(name)) / 2, 300, p);
        if (rated) {
            p.setColor(0xCC000000);
            c.drawRect(0, 440, 304, 496, p);
            p.setColor(Color.WHITE);
            p.setTextSize(22f);
            c.drawText("IMDb 6.6   RT 89%   MC 78", 18, 476, p);
        }
        return b;
    }

    private static Bitmap frame(List<MediaCardView> row, String label) {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF101010);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextSize(44f);
        p.setFakeBoldText(true);
        c.drawText("Continue Watching", 88, 210, p);
        p.setTextSize(24f);
        p.setFakeBoldText(false);
        p.setColor(0xFF9A9A9A);
        c.drawText(label, 88, 1000, p);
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
