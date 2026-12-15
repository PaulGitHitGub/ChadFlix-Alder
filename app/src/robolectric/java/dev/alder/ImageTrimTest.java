package dev.alder;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.util.LruCache;
import android.widget.ImageView;
import java.lang.ref.WeakReference;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static android.content.ComponentCallbacks2.*;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = App.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
public class ImageTrimTest {
    private final MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
    private final LruCache<String, Bitmap> cards = getStaticField(Images.class, "cards");
    private final LruCache<String, Bitmap> screens = getStaticField(Images.class, "screens");
    private final Bitmap poster = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888);
    private final Bitmap art = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888);

    @Test public void onlyCriticalOrBackgroundPressureEvictsBothStores() {
        cards.put("poster#200", poster);
        screens.put("art#640", art);
        for (int level : new int[]{TRIM_MEMORY_RUNNING_MODERATE, TRIM_MEMORY_RUNNING_LOW, TRIM_MEMORY_UI_HIDDEN}) {
            home.getApplication().onTrimMemory(level);
            assertTrue(cards.size() > 0);
            assertTrue(screens.size() > 0);
        }
        for (int level : new int[]{TRIM_MEMORY_RUNNING_CRITICAL, TRIM_MEMORY_BACKGROUND, TRIM_MEMORY_COMPLETE}) {
            home.getApplication().onTrimMemory(level);
            assertEquals(0, cards.size());
            assertEquals(0, screens.size());
            assertSame(poster, cards.get("poster#200"));
            assertSame(art, screens.get("art#640"));
        }
    }

    private MediaCardView card(boolean wide) {
        var card = new MediaCardView(home, "Movie", "poster", "art", 200, 300, false, false,
            0.5f, 0f, false, 0, false, true, true, false, true, true, 640, true, null);
        card.expand(wide, false);
        card.load();
        return card;
    }

    @Test public void rebuiltContinueWatchingShowsPosterAndWideArtWithoutFade() {
        for (boolean wide : new boolean[]{false, true}) {
            cards.put("poster#200", poster);
            screens.put("art#640", art);
            var old = card(wide);
            Images.INSTANCE.trim();
            home.getApplication().onTrimMemory(TRIM_MEMORY_BACKGROUND);
            old.retainForRebuild();
            old.unload();
            assertTrue((wide ? screens : cards).size() > 0);
            var fresh = card(wide);
            ImageView image = getField(fresh, "image");
            assertTrue(fresh.getPictureShown());
            assertEquals(1f, image.getAlpha(), 0f);
            assertSame(wide ? art : poster, ((BitmapDrawable) image.getDrawable()).getBitmap());
            assertFalse((wide ? art : poster).isRecycled());
        }
    }

    @Test public void episodeRebuildKeepsClearAndBlurredStillsSeparate() {
        cards.put("still#320", poster);
        cards.put("still#320#blurred", art);
        var old = new ImageView(home);
        var blur = Images.INSTANCE.getBlurred();
        Images.INSTANCE.load("still", old, 320, null, false, blur, null, false, true, false, null);
        Images.INSTANCE.trim();
        Images.INSTANCE.retainForRebuild(old, false);
        old.setImageDrawable(null);
        assertSame(art, cards.snapshot().get("still#320#blurred"));
        var fresh = new ImageView(home);
        Images.INSTANCE.load("still", fresh, 320, null, false, blur, null, false, true, false, null);
        assertSame(art, ((BitmapDrawable) fresh.getDrawable()).getBitmap());
        assertSame(poster, Images.INSTANCE.cachedBitmap("still", 320, null, false));
    }

    @Test public void clearedOrForgottenReferencesStayMisses() {
        cards.put("poster#200", poster);
        screens.put("art#640", art);
        Images.INSTANCE.trim();
        Map<String, WeakReference<Bitmap>> held = getField(cards, "held");
        held.get("poster#200").clear();
        Images.INSTANCE.forget("art", 640, null, true);
        assertNull(cards.get("poster#200"));
        assertNull(screens.get("art#640"));
    }
}
