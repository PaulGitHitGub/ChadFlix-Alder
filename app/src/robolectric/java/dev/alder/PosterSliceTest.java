package dev.alder;

import android.app.Application;
import android.graphics.Bitmap;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.getField;

/**
 * Every Try Asking poster, in every slice, at every card size on TVs of common densities. A poster zoomed so its
 * lettering-free band exactly fills the card once crashed on float rounding: Lovejoy on the compact card at tvdpi
 * (278 × 117 px) and at 2.5× (521 × 220 px).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "tvdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PosterSliceTest {
    @Test public void everyPosterFitsAtEveryDensityAndSize() {
        Application app = RuntimeEnvironment.getApplication();
        Bitmap poster = Bitmap.createBitmap(296, 444, Bitmap.Config.ARGB_8888);
        Bitmap shortPoster = Bitmap.createBitmap(296, 435, Bitmap.Config.ARGB_8888); // Lovejoy's w342 is 342 × 503
        float[] densities = {1f, 1.33125f, 1.5f, 2f, 2.5f, 2.625f, 3f, 4f};
        float[][] cards = {{425f, 124f}, {321.5f, 100f}, {208.5f, 88f}}; // Idle, Typed Entry, No Matches (dp)
        int checked = 0;
        for (float density : densities) for (float[] card : cards) {
            int w = Math.round(card[0] * density), h = Math.round(card[1] * density);
            for (int dh = -1; dh <= 1; dh++) for (AiExample example : AiViewsKt.getAiExamples()) {
                AiPoster[] posters = example.getPosters();
                for (int k = 0; k < posters.length; k++) for (Bitmap bitmap : new Bitmap[]{poster, shortPoster}) {
                    PosterSlice slice = new PosterSlice(app, k, posters[k]);
                    slice.layout(0, 0, w, h + dh); // size first, poster later (a late load)
                    slice.setImageBitmap(bitmap);
                    PosterSlice cached = new PosterSlice(app, k, posters[k]);
                    cached.setImageBitmap(bitmap); // poster first, size later (a cache hit)
                    cached.layout(0, 0, w, h + dh);
                    for (PosterSlice s : new PosterSlice[]{slice, cached}) {
                        assertNotNull(posters[k].getTitle() + " at " + w + "×" + (h + dh), ((android.graphics.Paint)getField(s, "paint")).getShader());
                        assertNull(s.getDrawable());
                    }
                    checked++;
                }
            }
        }
        assertEquals(densities.length * cards.length * 3 * 16 * 2, checked);
    }
}
