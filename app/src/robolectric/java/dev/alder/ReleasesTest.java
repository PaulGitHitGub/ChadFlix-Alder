package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReleasesTest {
    private final LocalDate today = LocalDate.now();
    private ActivityController<ReleasesActivity> controller;
    private ReleasesActivity activity;
    private final Context app = RuntimeEnvironment.getApplication();

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(),"cal"));
    }

    @After public void close() {
        Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
    }

    private void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + 8_000_000_000L;
        do {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(25));
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        frame(activity.getWindow().getDecorView(),"timeout"); fail("Timeout, focus " + activity.getWindow().getDecorView().findFocus() + ", touch=" + activity.getWindow().getDecorView().isInTouchMode() + ", finishing=" + activity.isFinishing());
    }

    private Bitmap bitmap(String file) {
        String dir = System.getProperty("voiceArt");
        return dir == null ? Bitmap.createBitmap(20,30,Bitmap.Config.ARGB_8888)
            : BitmapFactory.decodeFile(new File(dir, file + ".webp").getPath());
    }

    @SuppressWarnings("unchecked")
    private void image(String field, String key, Bitmap art) throws Exception {
        java.lang.reflect.Field cache = Images.class.getDeclaredField(field);
        cache.setAccessible(true);
        ((LruCache<String,Bitmap>)cache.get(null)).put(key,art);
    }

    private void seed(ReleaseWindow window, JSONArray films) throws Exception {
        String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(window,1));
        Http.INSTANCE.keep(url, null, new JSONObject().put("total_pages",1).put("results",films).toString());
    }

    private void launch(int scale) throws Exception {
        app.getSharedPreferences("settings",0).edit().putInt("uiScale",scale).putString("appLanguage","en-US").commit();
        String base = "https://image.tmdb.org/t/p/";
        Bitmap art = bitmap("arrakis");
        image("screens", base+"w1280/arrakis#882",art);
        image("cards", base+"w1280/arrakis#120#wash",Images.INSTANCE.frost(art,120));
        String[] posters = {"interstellar","parasite","arrival","dune","knight","matrix","pulp","shawshank","whiplash","future","topgun","hereditary"};
        int[] dates = {0,1,2,3,4,5,6,0,2,3,4,6};
        JSONArray films = new JSONArray();
        for (int i = 0; i < dates.length; i++) {
            String poster = posters[i];
            image("cards",base+"w342/"+poster+"#240",bitmap(poster));
            films.put(new JSONObject().put("id",i+1).put("adult",false).put("video",false)
                .put("title",i == 3 ? "Dune: Part Two" : poster).put("popularity",18-i)
                .put("genre_ids",new JSONArray().put(878)).put("poster_path","/"+poster)
                .put("backdrop_path","/arrakis").put("release_date",today.plusDays(dates[i]))
                .put("overview","Paul Atreides joins Chani and the Fremen to avenge his family. He must choose between the woman he loves and the fate of the known universe."));
        }
        seed(new ReleaseWindow(today,false,null),films);
        seed(new ReleaseWindow(today.plusDays(7),false,null), new JSONArray());
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
    }

    private void key(int code) {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void frame(View v, String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50));
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(new File(dir, name+".png"))) {
            b.compress(Bitmap.CompressFormat.PNG,100,out);
        }
    }

    private TextView text(View root, String prefix) {
        if (root instanceof TextView && ((TextView)root).getText().toString().startsWith(prefix)) return (TextView)root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)root;
            for (int i=0; i<group.getChildCount(); i++) {
                TextView found = text(group.getChildAt(i),prefix);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void scene(int scale) throws Exception {
        launch(scale);
        for (int i=0; i<3; i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
        View root = activity.getWindow().getDecorView();
        assertTrue(activity.getWindow().getDecorView().findFocus().getContentDescription().toString().contains("Dune: Part Two"));
        assertEquals(240,activity.getWindow().getDecorView().findFocus().getWidth());
        frame(root,"page-"+scale);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        View second = activity.getWindow().getDecorView().findFocus();
        assertTrue(second.getContentDescription().toString().contains("future"));
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(second,activity.getWindow().getDecorView().findFocus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_UP);
        View filter = activity.getWindow().getDecorView().findFocus();
        assertTrue(((TextView)filter).getText().toString().startsWith("Filters"));
        filter.performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        View popup = dialog.getWindow().getDecorView();
        frame(popup,"filters-"+scale);
        assertNotNull(text(popup,"Release Type"));
        assertNotNull(text(popup,"Show Movies"));
        int[] location = new int[2];
        TextView show = text(popup,"Show Movies");
        show.getLocationInWindow(location);
        assertTrue("Apply fully visible", location[1] + show.getHeight() <= popup.getHeight());
        dialog.getCurrentFocus().performClick();
        assertNotNull(text(popup,"‹  Theatrical"));
        dialog.cancel();
        assertSame(filter,activity.getWindow().getDecorView().findFocus());
        assertTrue(((TextView)filter).getText().toString().contains("Digital"));
        filter.performClick();
        popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        ((View)text(popup,"Showing").getParent()).performClick();
        assertNotNull(text(popup,"‹  All Releases"));
        text(popup,"Show Movies").performClick();
        await(() -> activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
        assertEquals(ReleasePreset.ALL,ReleaseFilters.Companion.read(activity).getPreset());
        assertTrue(activity.getWindow().getDecorView().findFocus().getContentDescription().toString().contains("Dune: Part Two"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        await(() -> text(root,"No Releases") != null);
        assertSame(filter,activity.getWindow().getDecorView().findFocus());
    }

    @Test public void calendarAndDraft() throws Exception { scene(100); }
    @Test public void largeCalendarAndDraft() throws Exception { scene(115); }

    @Test public void filteredPagesAndCap() throws Exception {
        ReleaseWindow window = new ReleaseWindow(today,false,null);
        ReleaseFilters filters = new ReleaseFilters();
        for (int page = 1; page <= 4; page++) {
            String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie",filters.params(window,page));
            JSONArray films = new JSONArray().put(new JSONObject().put("id",page).put("adult",false)
                .put("title","Film").put("poster_path","/poster").put("popularity",page==4 ? 5 : 0)
                .put("release_date",today.toString()));
            Http.INSTANCE.keep(url,null,new JSONObject().put("total_pages",999).put("results",films).toString());
        }
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        await(() -> text(root,"No Matches") != null);
        assertTrue(text(root,"Selection").getText().toString().contains("More Releases"));
        image("cards","https://image.tmdb.org/t/p/w342/poster#240",bitmap("matrix"));
        String last = Tmdb.INSTANCE.exploreUrl$app("discover/movie",filters.params(window,4));
        JSONObject fourth = new JSONObject(Http.INSTANCE.savedAnswer(last,null,null));
        Http.INSTANCE.keep(last,null,fourth.put("total_pages",4).toString());
        text(root,"Selection").performClick();
        await(() -> root.findFocus() instanceof MediaCardView);
        assertTrue(root.findFocus().getContentDescription().toString().contains("Film"));
    }

    @Test public void staleThenExpiredDuringRateLimit() throws Exception {
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        retry.setLong(null, System.currentTimeMillis() + 60_000);
        try {
            seed(new ReleaseWindow(today,false,null),new JSONArray());
            File[] saved = Http.INSTANCE.getSaved().listFiles();
            assertEquals(1,saved.length);
            assertTrue(saved[0].setLastModified(System.currentTimeMillis() - 30*3600_000L));
            controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
            activity = controller.get();
            View root = activity.getWindow().getDecorView();
            await(() -> text(root,"Offline") != null);
            assertTrue(text(root,"Offline").getText().toString().contains("30 h"));
            assertTrue(saved[0].setLastModified(System.currentTimeMillis() - 49*3600_000L));
            text(root,"Offline").performClick();
            await(() -> text(root,"Couldn’t Load") != null);
            assertTrue(((TextView)root.findFocus()).getText().toString().contains("Try Again"));
        } finally { retry.setLong(null,0); }
    }

    @Test public void backDuringLoad() throws Exception {
        seed(new ReleaseWindow(today,false,null),new JSONArray());
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        key(KeyEvent.KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }
}
