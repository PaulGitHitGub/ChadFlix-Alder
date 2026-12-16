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
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;

/**
 * The slimmer Calendar (calslim-20261216/design): the Movies reference scenes 1–3 and 7–9, with the mock's posters, backdrops
 * and facts as kept TMDB answers (TV's 4–6 are in CalendarTvTest). With -PvoiceArt (the mock's img folder) and -PvoiceFrames,
 * each scene is saved as scene-N.png.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CalendarScenesTest {
    private final LocalDate today = LocalDate.now();
    private final Context app = RuntimeEnvironment.getApplication();
    private ActivityController<ReleasesActivity> controller;
    private ReleasesActivity activity;
    private static final String BASE = "https://image.tmdb.org/t/p/";
    private static final String DUNE = "Paul Atreides joins Chani and the Fremen to avenge his family. On Arrakis, a vision of the future forces him to question the cost of victory.";
    private static final String ARRIVAL = "When twelve spacecraft appear around the world, a linguist races to decipher the visitors’ language before fear turns into war.";
    private int id;

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        app.getSharedPreferences("settings",0).edit().putString("appLanguage","en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(),"cal"));
    }

    @After public void close() {
        Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
    }

    private Bitmap art(String file) {
        String dir = System.getProperty("voiceArt");
        Bitmap b = dir == null ? null : BitmapFactory.decodeFile(new File(dir, file).getPath());
        return b != null ? b : Bitmap.createBitmap(20,30,Bitmap.Config.ARGB_8888);
    }

    @SuppressWarnings("unchecked")
    private void image(String cache, String key, Bitmap b) throws Exception {
        java.lang.reflect.Field f = Images.class.getDeclaredField(cache);
        f.setAccessible(true);
        ((LruCache<String,Bitmap>)f.get(null)).put(key,b);
    }

    /** A release [days] from today, its poster [poster] (the mock's file name), kept with its details as TMDB gives them. */
    private JSONObject film(String poster, String title, int days, int genre, int runtime, String year, String cert, String backdrop,
                            String overview) throws Exception {
        int tmdb = ++id;
        LocalDate day = today.plusDays(days);
        for (int w : new int[]{148,192}) image("cards",BASE+"w342/"+poster+"#"+w,art(poster+".webp"));
        JSONObject t = new JSONObject().put("id",tmdb).put("adult",false).put("video",false).put("title",title)
            .put("original_language","en").put("popularity",100-tmdb).put("genre_ids",new JSONArray().put(genre))
            .put("poster_path","/"+poster).put("release_date",day.toString()).put("overview",overview == null ? "" : overview);
        if (backdrop != null) {
            t.put("backdrop_path","/"+backdrop);
            image("screens",BASE+"w1280/"+backdrop+"#640",art(backdrop+".jpg"));
        }
        JSONObject us = new JSONObject().put("iso_3166_1","US").put("release_dates",new JSONArray().put(new JSONObject()
            .put("type",4).put("certification",cert).put("release_date",day+"T00:00:00.000Z")));
        Http.INSTANCE.keep(ExploreCatalogue.INSTANCE.movieDetailsUrl(tmdb),null,new JSONObject().put("id",tmdb).put("adult",false)
            .put("video",false).put("runtime",runtime).put("release_date",year+"-01-01").put("imdb_id","tt"+(9000+tmdb))
            .put("release_dates",new JSONObject().put("results",new JSONArray().put(us))).toString());
        return t;
    }

    private JSONObject plain(String poster, int days) throws Exception {
        return film(poster,poster,days,18,110,"2020","PG-13",null,null);
    }

    private void dense() throws Exception {
        JSONArray films = new JSONArray()
            .put(film("dune","Dune: Part Two",0,878,166,"2024","PG-13","backdrop-dune2",DUNE))
            .put(plain("whiplash",0)).put(plain("martian",0)).put(plain("knight",0)).put(plain("parasite",0)).put(plain("future",0))
            .put(plain("oppenheimer",1)).put(plain("pulp",1))
            .put(film("samurai","Seven Samurai",2,12,207,"1954","NR",null,null))
            .put(plain("matrix",3)).put(plain("hereditary",3)).put(plain("topgun",3)).put(plain("inception",3)).put(plain("shawshank",3))
            .put(plain("interstellar",6))
            .put(film("arrival","Arrival",6,878,116,"2016","PG-13","backdrop-arrival",ARRIVAL));
        seed(films);
    }

    /** Three dates (ref-2): the large posters. */
    private void few() throws Exception {
        seed(new JSONArray()
            .put(plain("martian",0)).put(plain("whiplash",0))
            .put(film("dune","Dune: Part Two",3,878,166,"2024","PG-13","backdrop-dune2",DUNE))
            .put(plain("matrix",3)).put(plain("interstellar",3)).put(plain("parasite",3))
            .put(film("arrival","Arrival",6,878,116,"2016","PG-13","backdrop-arrival",ARRIVAL)));
    }

    private void quiet() throws Exception {
        JSONArray films = new JSONArray()
            .put(plain("martian",0)).put(plain("whiplash",0))
            .put(film("dune","Dune: Part Two",3,878,166,"2024","PG-13","backdrop-dune2",DUNE))
            .put(plain("matrix",3)).put(plain("arrival",3)).put(plain("parasite",3))
            .put(film("interstellar","Interstellar",6,878,169,"2014","PG-13",null,null));
        seed(films);
    }

    private void seed(JSONArray films) throws Exception {
        String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(new ReleaseWindow(today,false,null),1));
        Http.INSTANCE.keep(url, null, new JSONObject().put("total_pages",1).put("results",films).toString());
    }

    private void launch(boolean days) throws Exception {
        new ReleaseFilters(true,false,0,false,true,false,false,days).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"selected") != null);
        assertSame(getField(activity,"filter"),focus()); // from a tile: Filters through the first results, no jump
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Right from Filters: the poster selected
        assertTrue(focus() instanceof MediaCardView);
    }

    private void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + 8_000_000_000L;
        do {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(25));
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        fail("Timeout, focus " + focus());
    }

    private View focus() { return activity.getWindow().getDecorView().findFocus(); }

    private void key(int code) {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private String focused() { return focus().getContentDescription().toString().split(",")[0]; }

    /** The page as the TV draws it (and the Filters panel over it, the page dimmed 40%), settled. */
    private void shot(String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)); // focus growth and the facts' wait
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View root = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        Dialog dialog = ShadowDialog.getLatestDialog();
        if (dialog != null && dialog.isShowing()) {
            View popup = dialog.getWindow().getDecorView();
            android.view.WindowManager.LayoutParams at = dialog.getWindow().getAttributes();
            c.drawColor(0x66000000);
            c.translate((root.getWidth() - popup.getWidth()) / 2f + at.x, at.y);
            popup.draw(c);
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name+".png"))) {
            b.compress(Bitmap.CompressFormat.PNG,100,out);
        }
    }

    private TextView text(View root, String prefix) {
        if (root instanceof TextView && ((TextView)root).getText().toString().startsWith(prefix)) return (TextView)root;
        if (root instanceof ViewGroup) for (int i=0; i<((ViewGroup)root).getChildCount(); i++) {
            TextView found = text(((ViewGroup)root).getChildAt(i),prefix);
            if (found != null) return found;
        }
        return null;
    }

    /** Where [v] sits in the window, before its focus growth. */
    private int[] at(View v) {
        int[] xy = new int[2];
        ((View)v.getParent()).getLocationInWindow(xy);
        return new int[]{xy[0] + v.getLeft(), xy[1] + v.getTop()};
    }

    private String heading(int days) {
        return today.plusDays(days).format(java.time.format.DateTimeFormatter.ofPattern("EEE d",java.util.Locale.US));
    }

    private boolean shown(View v) { return v.isShown(); }

    /** Scenes 1, 3 and 7: a busy week, the first poster; the switch; scrolled to the last date. */
    @Test public void denseWeek() throws Exception {
        dense();
        launch(true);
        View root = activity.getWindow().getDecorView();
        assertEquals("Dune: Part Two",focused());
        assertEquals(148,focus().getWidth());
        assertEquals(222,focus().getHeight());
        assertArrayEquals(new int[]{976,48},at(focus()));
        assertArrayEquals(new int[]{96,48},at(getField(activity,"art")));
        assertArrayEquals(new int[]{96,440},at(getField(activity,"name")));
        assertEquals("2024 · Science Fiction · 2h 46m · PG-13",((TextView)getField(activity,"facts")).getText().toString());
        assertNull(text(root,"Digital")); // no date line under the title
        assertEquals("",((TextView)getField(activity,"range")).getText().toString()); // no date range, no US
        assertNotNull(text(root,"6 Movies"));
        assertNotNull(text(root,"1 Movie"));
        assertNull(text(root,"Seven Samurai")); // a lone poster has no caption
        // Five posters a row: the sixth waits off the shelf.
        ViewGroup strip = (ViewGroup)focus().getParent();
        assertEquals(6,strip.getChildCount());
        for (int i=0; i<6; i++) assertEquals(i < 5,shown(strip.getChildAt(i)));
        assertArrayEquals(new int[]{976 + 4*172,48},at(strip.getChildAt(4)));
        // The bar: the pills over the switch.
        assertArrayEquals(new int[]{96,880},at((View)((View)getField(activity,"week")).getParent()));
        assertArrayEquals(new int[]{96,952},at(getField(activity,"switch")));
        shot("scene-1");
        // Left to Filters, Down to the switch (stays on Down), Up to This Week; OK on the switch back to the poster.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(getField(activity,"filter"),focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        View sw = getField(activity,"switch");
        assertSame(sw,focus());
        assertEquals("Dune: Part Two",((TextView)getField(activity,"name")).getText().toString());
        // Fix 3: no Android focus highlight over the page's own focus looks.
        for (String v : new String[]{"switch","week","filter"}) assertFalse(v,((View)getField(activity,v)).getDefaultFocusHighlightEnabled());
        assertFalse(strip.getChildAt(0).getDefaultFocusHighlightEnabled());
        shot("scene-3");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(sw,focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"week"),focus());
        key(KeyEvent.KEYCODE_DPAD_UP); // no tab bar (opened from a tile): stays
        assertSame(getField(activity,"week"),focus());
        // Stepping weeks, then Up where the remote stays: stepping ends, so Right goes to Filters, the week kept.
        Object week = getField(activity,"dates");
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue((boolean)getField(activity,"weekMode"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertFalse((boolean)getField(activity,"weekMode"));
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(getField(activity,"filter"),focus());
        assertEquals(week,getField(activity,"dates"));
        assertFalse((boolean)getField(activity,"loading"));
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Dune: Part Two",focused());
        for (int i=0; i<4; i++) key(KeyEvent.KEYCODE_DPAD_DOWN); // Wednesday, Thursday, Friday, then Monday's first
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Arrival",focused());
        assertArrayEquals(new int[]{1148,786},at(focus()));
        assertEquals("Arrival",((TextView)getField(activity,"name")).getText().toString());
        shot("scene-7");
        for (int i=0; i<4; i++) key(KeyEvent.KEYCODE_DPAD_UP); // back up the dates: Tuesday scrolls back
        assertArrayEquals(new int[]{976,48},at(focus()));
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first, no tab bar: stays
        assertEquals("Dune: Part Two",focused());
    }

    /** Scene 2: three dates, the large posters; the last date's lone poster. Then Filters' Only Days with Releases. */
    @Test public void quietWeek() throws Exception {
        few();
        launch(true);
        View root = activity.getWindow().getDecorView();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Arrival",focused());
        assertEquals(192,focus().getWidth()); // three dates: the large posters
        assertEquals(288,focus().getHeight());
        assertArrayEquals(new int[]{976,720},at(focus()));
        assertNull(text(root,"7 Movies")); // no week's total
        assertEquals(2,((ViewGroup)focus().getParent().getParent()).getChildCount()); // the lone poster alone: the date and it
        // Only days with releases: no empty days, and no date strip.
        for (int day=1; day<7; day++) assertNull(text(root,heading(day)));
        shot("scene-2");
        // Left from the day's first poster to Filters, the day and Arrival kept; Left again to This Week.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        TextView filter = getField(activity,"filter");
        assertSame(filter,focus());
        assertEquals(2,((ViewGroup)filter.getParent()).getChildCount());
        assertEquals("Arrival",((TextView)getField(activity,"name")).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(getField(activity,"week"),focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(filter,focus());
        filter.performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        View popup = dialog.getWindow().getDecorView();
        assertTrue(text(popup,"Dates").getParent() == dialog.getCurrentFocus()); // the panel opens on Dates
        View days = (View)text(popup,"Only Days with Releases").getParent();
        ViewGroup panel = (ViewGroup)days.getParent();
        assertEquals(panel.indexOfChild((View)text(popup,"Dates").getParent()) + 1,panel.indexOfChild(days)); // second, under Dates
        days.requestFocus();
        assertNotNull(text(days,"On"));
        assertNotNull(text(popup,"Show 7 Movies"));
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)); // the panel settled
        days.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT));
        assertNotNull(text(days,"Off"));
        assertNotNull(text(popup,"Show 7 Movies")); // only dates hidden: the same movies
        assertTrue(ReleaseFilters.Companion.read(activity).getDays()); // still a draft
        ((View)text(popup,"Show ").getParent()).performClick();
        await(() -> focus() instanceof MediaCardView);
        assertEquals("Arrival",focused());
        assertFalse(ReleaseFilters.Companion.read(activity).getDays());
        assertNotNull(text(root,"No Releases"));
        assertEquals(148,focus().getWidth());
    }

    /** Scene 8: Only Days with Releases off, every date; the empty ones a quiet line of their own. */
    @Test public void quietWeekWithEveryDay() throws Exception {
        quiet();
        launch(false);
        View root = activity.getWindow().getDecorView();
        key(KeyEvent.KEYCODE_DPAD_DOWN); // past the two empty days after today
        assertEquals("Dune: Part Two",focused());
        assertEquals(148,focus().getWidth());
        assertArrayEquals(new int[]{976,410},at(focus()));
        TextView empty = text(root,heading(1));
        assertArrayEquals(new int[]{800,290 + 5},at(empty));
        assertArrayEquals(new int[]{976,290 + 5},at(text(root,"No Releases")));
        shot("scene-8");
    }

    /** Scene 9: the Calendar tab, the top bar with the remote: the page 96 px lower, the status hidden, the bar where it was. */
    @Test public void tabBarLowersThePage() throws Exception {
        dense();
        new ReleaseFilters(true,false,0,false,true,false,false,true).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true)).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading"));
        View calendar = getField(activity,"calendarName");
        assertSame(calendar,focus());
        assertEquals("Dune: Part Two",((TextView)getField(activity,"name")).getText().toString());
        assertEquals(96f,((View)getField(activity,"agenda")).getTranslationY(),0.01f);
        assertEquals(96f,((View)getField(activity,"art")).getTranslationY(),0.01f);
        assertEquals(View.INVISIBLE,((View)getField(activity,"range")).getVisibility());
        assertArrayEquals(new int[]{96,952},at(getField(activity,"switch")));
        shot("scene-9");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Dune: Part Two",focused());
        assertArrayEquals(new int[]{976,48},at(focus()));
        assertEquals(0f,((View)getField(activity,"agenda")).getTranslationY(),0.01f);
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first date: the tab bar
        assertSame(calendar,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Filters; Up from it: the tab bar
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(calendar,focus());
    }

    /** Fix 1: opened from a tile, the remote stays on Filters when the first results land; OK there opens the panel. */
    @Test public void tileEntryStaysOnFilters() throws Exception {
        dense();
        new ReleaseFilters(true,false,0,false,true,false,false,true).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View filter = getField(activity,"filter");
        assertSame(filter,focus());
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"selected") != null);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
        assertSame(filter,focus());
        assertEquals("Dune: Part Two",((TextView)getField(activity,"name")).getText().toString()); // selected, not focused
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog panel = ShadowDialog.getLatestDialog();
        assertTrue(panel != null && panel.isShowing());
        assertNotNull(text(panel.getWindow().getDecorView(),"Only Days with Releases"));
    }

    /**
     * Fix 1: a fresh layout with the selection on the seventh date loads only the rows shown around it, never the first four
     * on the way (each poster load is one look in the posters' memory cache).
     */
    @Test public void aLateSelectionLoadsOnlyItsRows() throws Exception {
        JSONArray films = new JSONArray();
        for (int day=0; day<7; day++) for (int i=0; i<2; i++) { // 14 films: one results page
            String poster = "p"+day+i;
            int tmdb = ++id;
            image("cards",BASE+"w342/"+poster+"#148",Bitmap.createBitmap(20,30,Bitmap.Config.ARGB_8888));
            films.put(new JSONObject().put("id",tmdb).put("adult",false).put("video",false).put("title","Film "+day+i)
                .put("original_language","en").put("popularity",100-tmdb).put("genre_ids",new JSONArray().put(18))
                .put("poster_path","/"+poster).put("release_date",today.plusDays(day).toString()).put("overview",""));
        }
        seed(films);
        launch(true);
        for (int i=0; i<6; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Film 60",focused());
        // Only Days with Releases off: the same movies laid out afresh, the selection kept on the last date.
        ((View)getField(activity,"filter")).performClick();
        View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        View days = (View)text(popup,"Only Days with Releases").getParent();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        days.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT));
        LruCache<?,?> cards = getStaticField(Images.class,"cards");
        int looks = cards.hitCount() + cards.missCount();
        ((View)text(popup,"Show ").getParent()).performClick();
        await(() -> focus() instanceof MediaCardView);
        assertEquals("Film 60",focused());
        int shown = 0;
        for (Object d : (java.util.List<?>)getField(activity,"days"))
            for (Object card : (java.util.List<?>)getField(d,"cards")) if (((View)card).getVisibility() == View.VISIBLE) shown++;
        assertEquals(8,shown); // the last four dates, two each
        int loads = cards.hitCount() + cards.missCount() - looks;
        assertEquals(shown,loads); // one look a shown poster, none for the rows above
    }

    /** Fix 2: from a tile, Filters applied before the first results are in: the results that land take the remote. */
    @Test public void filtersAppliedBeforeTheFirstResultsFocusThem() throws Exception {
        dense();
        new ReleaseFilters(true,false,0,false,true,false,false,true).save(app);
        java.util.concurrent.ThreadPoolExecutor pool = getStaticField(Screen.class,"pool"); // the page's reads
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        try {
            for (int i=0; i<pool.getMaximumPoolSize(); i++) pool.submit(() -> release.await(10,java.util.concurrent.TimeUnit.SECONDS));
            await(() -> pool.getActiveCount() == pool.getMaximumPoolSize()); // the first read waits
            controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
            activity = controller.get();
            View filter = getField(activity,"filter");
            assertSame(filter,focus());
            assertTrue((boolean)getField(activity,"loading"));
            filter.performClick();
            View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
            View days = (View)text(popup,"Only Days with Releases").getParent();
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
            days.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT));
            ((View)text(popup,"Show ").getParent()).performClick(); // read again, in place of the first read
            release.countDown();
            await(() -> !(boolean)getField(activity,"loading") && focus() instanceof MediaCardView);
            assertEquals("Dune: Part Two",focused());
        } finally { release.countDown(); }
    }
}
