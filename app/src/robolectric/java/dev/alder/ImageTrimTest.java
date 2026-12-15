package dev.alder;

import android.content.ComponentCallbacks2;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.util.LruCache;
import android.widget.ImageView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = App.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
public class ImageTrimTest {
    @Test public void trimKeepsVisibleHomeCardAndAllowsReload() {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        var card = new MediaCardView(home, "Movie", "poster", null, 200, 300, false, false,
            0.5f, 0f, false, 0, false, true, true, false, true, true, 0, false, null);
        ImageView image = getField(card, "image");
        LruCache<String, Bitmap> cards = getStaticField(Images.class, "cards");
        LruCache<String, Bitmap> screens = getStaticField(Images.class, "screens");
        var poster = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888);
        var art = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888);
        cards.put("poster#200", poster);
        screens.put("art#1920", art);
        card.load();
        assertSame(poster, ((BitmapDrawable) image.getDrawable()).getBitmap());

        home.getApplication().onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
        assertEquals(0, cards.size());
        assertEquals(0, screens.size());
        assertFalse(poster.isRecycled());
        assertFalse(art.isRecycled());
        card.load();
        assertTrue(card.getPictureShown());
        assertSame(poster, ((BitmapDrawable) image.getDrawable()).getBitmap());

        card.unload();
        var replacement = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888);
        cards.put("poster#200", replacement);
        card.load();
        assertSame(replacement, ((BitmapDrawable) image.getDrawable()).getBitmap());
        home.getApplication().onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW);
        assertEquals(0, cards.size());
    }
}
