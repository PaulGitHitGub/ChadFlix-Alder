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
import android.widget.ImageView;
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
 * The Calendar's Date Spans (calr2, round2/s-fd): the Movies reference scenes s1, s2, s5, s6, s9 and s10 and cast A's film
 * (TV's are in CalendarTvTest), with the mock's posters, backdrops and facts as kept TMDB answers. With -PvoiceArt (the mock's
 * img folder) and -PvoiceFrames, each scene is saved as sN.png.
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
    private static final String DUNE_LONG = "Paul Atreides unites with Chani and the Fremen on a path of revenge against the conspirators who destroyed his family. Facing a choice between the love of his life and the fate of the known universe, he fights to prevent a terrible future that only he can foresee, while the Emperor and House Harkonnen close in on Arrakis.";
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

    /** The mock's picture [name] (a .webp poster, a .jpg backdrop or a p-*.jpg poster), else a blank one. */
    private Bitmap art(String name) {
        String dir = System.getProperty("voiceArt");
        if (dir != null) for (String file : new String[]{name, name+".webp", name+".jpg"}) {
            Bitmap b = BitmapFactory.decodeFile(new File(dir, file).getPath());
            if (b != null) return b;
        }
        return Bitmap.createBitmap(20,30,Bitmap.Config.ARGB_8888);
    }

    @SuppressWarnings("unchecked")
    private void image(String cache, String key, Bitmap b) throws Exception {
        java.lang.reflect.Field f = Images.class.getDeclaredField(cache);
        f.setAccessible(true);
        ((LruCache<String,Bitmap>)f.get(null)).put(key,b);
    }

    private JSONArray cast; // the next [film]'s credits

    /** The mock's cast for each film it shows one for (names only: initials, as drawn). */
    private static final java.util.Map<String,String[]> CASTS = java.util.Map.of(
        "dune",new String[]{"Timothée Chalamet","Zendaya","Rebecca Ferguson","Javier Bardem","Josh Brolin"},
        "arrival",new String[]{"Amy Adams","Jeremy Renner","Forest Whitaker","Michael Stuhlbarg","Tzi Ma"},
        "matrix",new String[]{"Keanu Reeves","Laurence Fishburne","Carrie-Anne Moss","Hugo Weaving","Joe Pantoliano"},
        "shawshank",new String[]{"Tim Robbins","Morgan Freeman","Bob Gunton","William Sadler","Clancy Brown"},
        "future",new String[]{"Michael J. Fox","Christopher Lloyd","Lea Thompson","Crispin Glover","Thomas F. Wilson"});

    /**
     * A release [days] from today, its poster [poster] (the mock's file name), kept with its details as TMDB gives them. A film
     * the mock shows with no backdrop of its own ([backdrop] null, but [overview] given) gets its poster as the backdrop, as the
     * mock crops it.
     */
    private JSONObject film(String poster, String title, int days, int genre, int runtime, String year, String cert, String backdrop,
                            String overview) throws Exception {
        int tmdb = ++id;
        LocalDate day = today.plusDays(days);
        for (int w : new int[]{148,192}) image("cards",BASE+"w342/"+poster+"#"+w,art(poster));
        JSONObject t = new JSONObject().put("id",tmdb).put("adult",false).put("video",false).put("title",title)
            .put("original_language","en").put("popularity",100-tmdb).put("genre_ids",new JSONArray().put(genre))
            .put("poster_path","/"+poster).put("release_date",day.toString()).put("overview",overview == null ? "" : overview);
        boolean cropped = backdrop == null && overview != null;
        if (cropped) backdrop = poster;
        if (backdrop != null) {
            t.put("backdrop_path","/"+backdrop);
            Bitmap b = art(backdrop);
            if (cropped) { // as the mock: the poster's middle at 16:9
                int h = Math.min(b.getHeight(), b.getWidth() * 9 / 16);
                b = Bitmap.createBitmap(b, 0, (b.getHeight() - h) / 2, b.getWidth(), h);
            }
            image("screens",BASE+"w1280/"+backdrop+"#640",b);
        }
        if (cast == null && CASTS.containsKey(poster)) {
            cast = new JSONArray();
            for (String n : CASTS.get(poster)) cast.put(new JSONObject().put("name",n).put("profile_path",JSONObject.NULL));
        }
        JSONObject us = new JSONObject().put("iso_3166_1","US").put("release_dates",new JSONArray().put(new JSONObject()
            .put("type",4).put("certification",cert).put("release_date",day+"T00:00:00.000Z")));
        JSONObject details = new JSONObject().put("id",tmdb).put("adult",false)
            .put("video",false).put("runtime",runtime).put("release_date",year+"-01-01").put("imdb_id","tt"+(9000+tmdb))
            .put("release_dates",new JSONObject().put("results",new JSONArray().put(us)));
        if (cast != null) { details.put("credits",new JSONObject().put("cast",cast)); cast = null; }
        Http.INSTANCE.keep(ExploreCatalogue.INSTANCE.movieDetailsUrl(tmdb),null,details.toString());
        return t;
    }

    private JSONObject plain(String poster, int days) throws Exception {
        return film(poster,poster,days,18,110,"2020","PG-13",null,null);
    }

    private JSONObject dune(String plot) throws Exception {
        return film("dune","Dune: Part Two",0,878,166,"2024","PG-13","backdrop-dune2",plot);
    }
    private JSONObject arrival(int days) throws Exception {
        return film("arrival","Arrival",days,878,116,"2016","PG-13","backdrop-arrival",ARRIVAL);
    }

    /** The mock's busy week (s1, s5, s6, s9): 6, 2, 1, 5, 2 films. */
    private void busy() throws Exception { busy(DUNE); }

    private void busy(String plot) throws Exception {
        seed(new JSONArray().put(dune(plot))
            .put(plain("whiplash",0)).put(plain("martian",0)).put(plain("knight",0)).put(plain("parasite",0)).put(plain("future",0))
            .put(plain("oppenheimer",1)).put(plain("pulp",1))
            .put(film("samurai","Seven Samurai",2,12,207,"1954","NR",null,null))
            .put(film("matrix","The Matrix",3,878,136,"1999","R",null,"A programmer learns the world around him is a simulation, and joins the people fighting it."))
            .put(plain("hereditary",3)).put(plain("topgun",3)).put(plain("inception",3))
            .put(film("shawshank","The Shawshank Redemption",3,18,142,"1994","R",null,"A banker sent to prison for life builds a friendship and keeps a plan to himself."))
            .put(plain("interstellar",6)).put(arrival(6)));
    }

    /** The quiet week (s2): 2, 2, 1. */
    private void quiet() throws Exception {
        seed(new JSONArray().put(plain("martian",0)).put(plain("whiplash",0))
            .put(film("dune","Dune: Part Two",3,878,166,"2024","PG-13","backdrop-dune2",DUNE)).put(arrival(3))
            .put(plain("interstellar",6)));
    }

    /** Stress S1 (s10): 1, 7, 2, 1, 4, 1, 3 films. */
    private void lopsided() throws Exception {
        seed(new JSONArray().put(dune(DUNE))
            .put(plain("whiplash",1)).put(plain("martian",1)).put(plain("knight",1)).put(plain("parasite",1))
            .put(film("future","Back to the Future",1,12,116,"1985","PG",null,"A teenager lands thirty years in the past and has to make sure his parents still meet."))
            .put(plain("oppenheimer",1)).put(plain("pulp",1))
            .put(plain("samurai",2)).put(plain("matrix",2)).put(plain("hereditary",3))
            .put(plain("topgun",4)).put(plain("inception",4)).put(plain("shawshank",4)).put(plain("interstellar",4))
            .put(arrival(5)).put(plain("p-knivesout.jpg",6)).put(plain("p-getout.jpg",6)).put(plain("p-spiderverse.jpg",6)));
    }

    private void seed(JSONArray films) throws Exception {
        Http.INSTANCE.keep(week(0), null, new JSONObject().put("total_pages",1).put("results",films).toString());
        // Upcoming reads on a week at a time, a year ahead, and the week before on Up from the top: none of them have titles.
        for (int w=-1; w<=54; w++) if (w != 0) Http.INSTANCE.keep(week(w), null, "{\"total_pages\":1,\"results\":[]}");
    }

    private String week(int w) {
        return Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(new ReleaseWindow(today.plusDays(7L*w),false,null),1));
    }

    private void launch() throws Exception {
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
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

    private void keys(int code, int times) { for (int i=0; i<times; i++) key(code); }

    private String focused() { return focus().getContentDescription().toString().split(",")[0]; }

    /** The page as the TV draws it (and the Filters panel over it, the page dimmed 40%), settled. */
    private void shot(String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)); // focus growth and the facts' wait
        ViewGroup faces = getField(activity,"cast");
        for (int i=0; i<100 && faces.isShown() && faces.getChildAt(8).getVisibility() != View.VISIBLE; i++) { // a cast on its way
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20));
            Thread.sleep(10);
        }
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
        if (root instanceof TextView && root.isShown() && ((TextView)root).getText().toString().startsWith(prefix)) return (TextView)root;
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

    /** The posters shown (and so loaded). */
    private int shownPosters() {
        int shown = 0;
        for (Object card : (Object[])getField(activity,"cards")) if (card != null && ((View)card).getVisibility() == View.VISIBLE) shown++;
        return shown;
    }

    private String hero(String field) { return ((TextView)getField(activity,field)).getText().toString(); }

    /** Scenes s1, s5 and s6: the busy week, three lines of six; Right follows Saturday over the break; Down by column. */
    @Test public void designPicturesAtLarge() throws Exception {
        app.getSharedPreferences("settings",0).edit().putInt("uiScale",115).commit();
        busy();
        launch();
        shot("design-calendar-large");
    }

    @Test public void busyWeek() throws Exception {
        busy();
        launch();
        View root = activity.getWindow().getDecorView();
        assertEquals("Dune: Part Two",focused());
        assertEquals(148,focus().getWidth());
        assertEquals(222,focus().getHeight());
        assertArrayEquals(new int[]{800,104},at(focus())); // under its date's head at 48
        assertArrayEquals(new int[]{96,48},at(getField(activity,"art"))); // the agenda's top: the switch went down to Filters
        assertArrayEquals(new int[]{96,440},at(getField(activity,"name")));
        assertEquals("2024  •  Science Fiction  •  2h 46m  •  PG-13",hero("facts"));
        assertEquals(3,((TextView)getField(activity,"plot")).getMaxLines()); // cast A: three lines of plot
        assertNull(text(root,"6 Movies")); // no counts per date
        assertNull(text(root,"1 Movie"));
        assertEquals(16,shownPosters()); // every title on one screen
        TextView today = text(root,"Today");
        assertArrayEquals(new int[]{0xFFF3D9B1,0xFFF3D9B1},new int[]{today.getCurrentTextColor(),((TextView)((ViewGroup)today.getParent().getParent()).getChildAt(1)).getCurrentTextColor()});
        // The pills two by two (owner, 2026-12-17): Movies | TV and Filters over Upcoming, in Blur Spoilers' place on Movies.
        assertArrayEquals(new int[]{96,880},at(getField(activity,"switch")));
        assertArrayEquals(new int[]{96 + 256 + 16,880},at(getField(activity,"filter")));
        assertArrayEquals(new int[]{96,952},at(getField(activity,"week")));
        assertEquals(View.GONE,((View)getField(activity,"blur")).getVisibility()); // Blur Spoilers: TV only
        assertEquals(688,((TextView)getField(activity,"week")).getMaxWidth()); // the line's own: to 8 short of the agenda
        assertEquals("Upcoming",((TextView)getField(activity,"week")).getText().toString());
        // Design rule 8: the Dates menu's pill has a down arrow (a square glyph); Filters opens a panel and keeps the right one.
        android.graphics.Rect menu=((TextView)getField(activity,"week")).getCompoundDrawablesRelative()[2].getBounds();
        android.graphics.Rect panel=((TextView)getField(activity,"filter")).getCompoundDrawablesRelative()[2].getBounds();
        assertEquals(menu.width(),menu.height());
        assertTrue(panel.width()<panel.height());
        assertFalse(focus().getDefaultFocusHighlightEnabled());
        shot("s1");
        shot("top-1");
        // Down by column: Oppenheimer under Dune; Right along the line into Friday, then Saturday.
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("oppenheimer",focused());
        assertArrayEquals(new int[]{800,436},at(focus()));
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,3);
        assertEquals("The Matrix",focused());
        assertArrayEquals(new int[]{1326,436},at(focus()));
        shot("s5");
        // Right twice more, then over the break: Saturday goes on to the next line (its head there muted, behind a lead-in).
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,3);
        assertEquals("inception",focused());
        assertArrayEquals(new int[]{800,768},at(focus()));
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("The Shawshank Redemption",focused());
        assertEquals("1994  •  Drama  •  2h 22m  •  R",hero("facts"));
        shot("s6");
        // Left walks back over the break; Left from a line's first that isn't the same date: Filters.
        keys(KeyEvent.KEYCODE_DPAD_LEFT,2);
        assertEquals("topgun",focused());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the nearest poster below: Arrival under Top Gun? the column is kept
        assertEquals("arrival",focused().toLowerCase());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // the very last title: more results (none), the remote stays
        assertEquals("arrival",focused().toLowerCase());
        key(KeyEvent.KEYCODE_DPAD_UP); // back up by the kept column: Top Gun
        assertEquals("topgun",focused());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals("future",focused());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // the line's end, a date that doesn't go on: stays
        assertEquals("future",focused());
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first line: the week before read (no titles), no tab bar: stays
        assertEquals("future",focused());
        key(KeyEvent.KEYCODE_DPAD_UP); // once only
        assertEquals("future",focused());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the week before still reading: the remote moves on, and stays there when it lands
        assertEquals("topgun",focused());
        await(() -> !(boolean)getField(activity,"loading"));
        assertEquals("topgun",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Top Gun's left: Hereditary, same line
        keys(KeyEvent.KEYCODE_DPAD_LEFT,4);
        assertEquals("oppenheimer",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // the line's first, Thursday starts here: Filters
        assertSame(getField(activity,"filter"),focus());
        // Filters: Up stays (no tab bar), Left to the switch (Up stays), Down to Upcoming under it (Down and Left stay), Up
        // back to the switch; Down from Filters: Upcoming too (the only pill under the top line on Movies), Right on to the
        // poster; OK on the switch: the poster.
        View sw = getField(activity,"switch");
        View week = getField(activity,"week");
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"filter"),focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(sw,focus());
        key(KeyEvent.KEYCODE_DPAD_UP); // stays
        assertSame(sw,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // stays
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // stays
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(sw,focus());
        ((View)getField(activity,"filter")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // the line's last pill on Movies: Right to the poster selected, as Filters'
        assertEquals("oppenheimer",focused());
        for (String v : new String[]{"switch","week","filter"}) assertFalse(v,((View)getField(activity,v)).getDefaultFocusHighlightEnabled());
        sw.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("oppenheimer",focused());
    }

    /** Scene s2: a quiet week, large posters, three dates on one line. */
    @Test public void quietWeek() throws Exception {
        quiet();
        launch();
        View root = activity.getWindow().getDecorView();
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,3);
        assertEquals("Arrival",focused());
        assertEquals(192,focus().getWidth());
        assertEquals(288,focus().getHeight());
        assertArrayEquals(new int[]{800 + 3*208,104},at(focus()));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // nothing below: stays
        assertEquals("Arrival",focused());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // into Tuesday
        assertEquals("interstellar",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertNull(text(root,"No Releases")); // never an empty date
        shot("s2");
        // The Filters panel: no Only Days with Releases (owner, calr2 addendum 1).
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        keys(KeyEvent.KEYCODE_DPAD_LEFT,3);
        TextView filter = getField(activity,"filter");
        assertSame(filter,focus());
        filter.performClick();
        View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertNull(text(popup,"Only Days with Releases"));
        assertNotNull(text(popup,"Release Type"));
        assertNotNull(text(popup,"Show 5 Movies"));
    }

    /** Scene s10, stress S1 (1, 7, 2, 1, 4, 1, 3): Thursday's 7 split 5 + 2; Right from its 5th goes on to its 6th, line two. */
    @Test public void lopsidedWeek() throws Exception {
        lopsided();
        launch();
        View root = activity.getWindow().getDecorView();
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,5);
        assertEquals("Back to the Future",focused());
        assertArrayEquals(new int[]{1676,104},at(focus()));
        assertEquals(6 + 5 + 5,shownPosters()); // three whole lines; Tuesday's line waits below
        shot("s10");
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("oppenheimer",focused());
        assertArrayEquals(new int[]{800,436},at(focus()));
        keys(KeyEvent.KEYCODE_DPAD_DOWN,2); // the fourth line: one line scrolls
        assertEquals("p-knivesout.jpg",focused());
        assertArrayEquals(new int[]{800,436 + 332},at(focus()));
        assertEquals(5 + 5 + 3,shownPosters());
        keys(KeyEvent.KEYCODE_DPAD_UP,3); // back to the top line: it scrolls back
        assertArrayEquals(new int[]{800,104},at(focus()));
    }

    /** Scene s9: the Calendar tab, the top bar with the remote: the page 96 px lower, the status and cast hidden. */
    @Test public void tabBarLowersThePage() throws Exception {
        busy();
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true)).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading"));
        View calendar = getField(activity,"calendarName");
        assertSame(calendar,focus());
        assertEquals("Dune: Part Two",hero("name"));
        assertEquals(96f,((View)getField(activity,"agenda")).getTranslationY(),0.01f);
        assertEquals(96f,((View)getField(activity,"art")).getTranslationY(),0.01f);
        assertEquals(View.INVISIBLE,((View)getField(activity,"range")).getVisibility());
        assertEquals(View.INVISIBLE,((View)getField(activity,"cast")).getVisibility());
        assertArrayEquals(new int[]{96,880},at(getField(activity,"switch")));
        assertEquals(0f,((View)getField(activity,"switch")).getTranslationY(),0.01f); // with the pills: never lowered
        shot("s9");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Dune: Part Two",focused());
        assertArrayEquals(new int[]{800,104},at(focus()));
        assertEquals(0f,((View)getField(activity,"agenda")).getTranslationY(),0.01f);
        assertEquals(View.VISIBLE,((View)getField(activity,"cast")).getVisibility());
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first line: the week before read (no titles), and on to the tab bar
        await(() -> calendar.isFocused());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Filters: Up from it the tab bar; from Upcoming, Up to the switch and Up again the bar
        assertSame(getField(activity,"filter"),focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(calendar,focus());
        ((View)getField(activity,"week")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"switch"),focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(calendar,focus());
    }

    /** Cast A on a film: the first 5 of its credits under a 3-line plot, once the remote rests; none while moving on. */
    @Test public void filmCast() throws Exception {
        cast = new JSONArray();
        for (String n : new String[]{"Timothée Chalamet","Zendaya","Rebecca Ferguson","Javier Bardem","Josh Brolin","Austin Butler"})
            cast.put(new JSONObject().put("name",n).put("profile_path",JSONObject.NULL));
        busy(DUNE_LONG); // Dune's details with its credits, and the mock's long plot
        launch();
        assertEquals(View.INVISIBLE,((ViewGroup)getField(activity,"cast")).getChildAt(0).getVisibility()); // not yet rested
        View root = activity.getWindow().getDecorView();
        ViewGroup faces = getField(activity,"cast");
        assertFalse(faces.isFocusable());
        assertEquals(10,faces.getChildCount()); // five faces and five names, made once
        await(() -> faces.getChildAt(8).getVisibility() == View.VISIBLE); // the remote rested: the details' cast
        shot("cast-film");
        assertEquals(View.VISIBLE,faces.getChildAt(8).getVisibility());
        assertEquals("Josh Brolin",((TextView)faces.getChildAt(9)).getText().toString().replace('\n',' ')); // as wrapped, a word a line
        assertEquals("TC",((TextView)((ViewGroup)faces.getChildAt(0)).getChildAt(0)).getText().toString());
        assertEquals(View.VISIBLE,((ViewGroup)faces.getChildAt(0)).getChildAt(0).getVisibility()); // no photo: initials
        assertArrayEquals(new int[]{96,712},at(faces.getChildAt(0)));
        assertArrayEquals(new int[]{96 + 4*128,800},at(faces.getChildAt(9)));
        assertNull(text(root,"Austin Butler")); // five only
    }

    /**
     * Fix 1 (review MUST-FIX 7, designer): the faces are asked for only once the remote rests on the poster, never while it's on
     * Filters; back on the same poster they're still there, never blanked and asked for again.
     */
    @Test public void castOnlyOnThePosterAndKept() throws Exception {
        busy();
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"selected") != null);
        ViewGroup faces = getField(activity,"cast");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
        Thread.sleep(100);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertSame(getField(activity,"filter"),focus()); // from a tile: Filters
        assertEquals(View.INVISIBLE,faces.getChildAt(0).getVisibility()); // no faces asked for
        assertNull(getField(activity,"castKey"));
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Dune: Part Two",focused());
        await(() -> faces.getChildAt(8).getVisibility() == View.VISIBLE);
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Filters, and back
        assertSame(getField(activity,"filter"),focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Dune: Part Two",focused());
        assertEquals(View.VISIBLE,faces.getChildAt(0).getVisibility()); // kept: the same title
        assertEquals("Timothée Chalamet",((TextView)faces.getChildAt(1)).getText().toString().replace('\n',' '));
    }

    /**
     * Fix 5: cast photos come painted into their circles once ([FaceView#circle]), drawn with no live oval clip. Seeds each
     * photo under both its plain key (as calr2d read it) and its circle's key, so this scene renders on either build for a
     * pixel comparison (cast-photos.png). The circle: transparent at its corners, the photo whole across its width and
     * cut from the top by the same 15% trim, nothing left to clip or scale.
     */
    @Test public void castPhotosDrawnAsTheyCome() throws Exception {
        String[] names = {"Timothée Chalamet","Zendaya","Rebecca Ferguson","Javier Bardem","Josh Brolin"};
        String[] art = {"p-severance","p-dark","p-sherlock","p-shogun","p-arcane"};
        java.lang.reflect.Method circle = null; // by reflection: calr2d has none, and its companion is private
        java.lang.reflect.Field companion = FaceView.class.getDeclaredField("Companion");
        companion.setAccessible(true);
        Object faceCompanion = companion.get(null);
        for (java.lang.reflect.Method m : faceCompanion.getClass().getDeclaredMethods())
            if (m.getName().startsWith("circle")) circle = m;
        cast = new JSONArray();
        for (int i = 0; i < 5; i++) {
            cast.put(new JSONObject().put("name",names[i]).put("profile_path","/face"+i+".jpg"));
            Bitmap src = art(art[i]);
            if (src.getWidth() < 40) { // no art folder: a portrait drawn here
                src = Bitmap.createBitmap(185,278,Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(src);
                c.drawColor(0xFF3050A0 + i * 0x101010);
                android.graphics.Paint skin = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                skin.setColor(0xFFE0B090);
                c.drawCircle(92,90,50,skin);
            }
            Bitmap decoded = Bitmap.createScaledBitmap(src,80,80 * src.getHeight() / src.getWidth(),true); // as Images decodes it, 40 dp wide
            String url = "https://image.tmdb.org/t/p/w185/face"+i+".jpg";
            image("cards",url+"#80",decoded);
            if (circle != null) {
                circle.setAccessible(true);
                image("cards",url+"#80#calendar-face",(Bitmap)circle.invoke(faceCompanion,decoded.copy(Bitmap.Config.ARGB_8888,false),80));
            }
        }
        busy(DUNE_LONG);
        launch();
        ViewGroup faces = getField(activity,"cast");
        await(() -> faces.getChildAt(8).getVisibility() == View.VISIBLE);
        for (int i = 0; i < 5; i++) {
            ViewGroup face = (ViewGroup)faces.getChildAt(i * 2);
            assertEquals(80,face.getWidth());
            ImageView photo = (ImageView)face.getChildAt(1);
            await(() -> photo.getDrawable() != null);
            assertEquals(View.INVISIBLE,face.getChildAt(0).getVisibility()); // the photo, not the initials
        }
        shot("cast-photos");
        if (circle == null) return; // calr2d: the render only
        ViewGroup face = (ViewGroup)faces.getChildAt(0);
        ImageView photo = (ImageView)face.getChildAt(1);
        assertFalse(face.getClipToOutline()); // no live clip
        Bitmap round = ((android.graphics.drawable.BitmapDrawable)photo.getDrawable()).getBitmap();
        assertEquals(80,round.getWidth());
        assertEquals(80,round.getHeight());
        assertEquals(80,photo.getDrawable().getIntrinsicWidth()); // drawn 1:1, unscaled
        Bitmap soft = round.copy(Bitmap.Config.ARGB_8888,false);
        assertEquals(0,soft.getPixel(1,1) >>> 24); // outside the circle: clear
        assertEquals(255,soft.getPixel(40,40) >>> 24);
    }

    /**
     * The focused title's five names: one size shared by all, from 22 px down to no less than 18; each in its two lines (fitting
     * their width, broken between words), whole, or for a name in [cut] ending in "…". The shared size.
     */
    private float names(String[] names, String cut) throws Exception { return names(names,cut,22f); }

    /** [names], the shared size from [full] px (the cast-name size at this text size) down. */
    private float names(String[] names, String cut, float full) throws Exception {
        ViewGroup faces = getField(activity,"cast");
        await(() -> faces.getChildAt(8).getVisibility() == View.VISIBLE);
        float size = ((TextView)faces.getChildAt(1)).getTextSize();
        assertTrue(String.valueOf(size),size >= 18f && size <= full + 0.01f);
        for (int i = 0; i < 5; i++) {
            TextView who = (TextView)faces.getChildAt(i * 2 + 1);
            String text = who.getText().toString();
            assertEquals(text,size,who.getTextSize(),0.01f); // one size
            android.text.Layout layout = who.getLayout();
            assertTrue(text,layout.getLineCount() <= 2);
            assertEquals(text,0,layout.getEllipsisCount(layout.getLineCount() - 1)); // its own lines, as given
            String[] lines = text.split("\\n");
            assertTrue(text,lines.length <= 2);
            for (String line : lines) assertTrue(line,who.getPaint().measureText(line) <= who.getWidth());
            if (names[i].equals(cut)) assertTrue(text,text.endsWith("…"));
            else assertEquals(names[i],text.replace('\n',' ')); // whole
        }
        return size;
    }

    /** Fix 6 (Fable's re-check): ordinary names, cut by fix 4's fixed size, are whole again at one shared size (s5, s10). */
    @Test public void ordinaryCastNamesShowWhole() throws Exception {
        busy();
        launch();
        keys(KeyEvent.KEYCODE_DPAD_DOWN,1);
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,3);
        assertEquals("The Matrix",focused());
        assertTrue(names(new String[]{"Keanu Reeves","Laurence Fishburne","Carrie-Anne Moss","Hugo Weaving","Joe Pantoliano"},null) < 22f);
        keys(KeyEvent.KEYCODE_DPAD_UP,1);
        for (int i = 0; i < 6 && !"future".equals(focused()); i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("future",focused());
        names(new String[]{"Michael J. Fox","Christopher Lloyd","Lea Thompson","Crispin Glover","Thomas F. Wilson"},null);
    }

    /**
     * Fix 7 (Astra's re-check 5): with Large text (115%) the names start larger (25.3 px), but the floor stays 18 px at 1080p,
     * not 115% of it: "Carrie-Anne" and "Christopher" are whole in their 104 px.
     */
    @Test public void ordinaryCastNamesShowWholeWithLargeText() throws Exception {
        app.getSharedPreferences("settings",0).edit().putInt("uiScale",115).commit();
        busy();
        launch();
        keys(KeyEvent.KEYCODE_DPAD_DOWN,1);
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,3);
        assertEquals("The Matrix",focused());
        float matrix = names(new String[]{"Keanu Reeves","Laurence Fishburne","Carrie-Anne Moss","Hugo Weaving","Joe Pantoliano"},null,25.3f);
        assertTrue(String.valueOf(matrix),matrix < 20.7f); // under the old, scaled floor
        keys(KeyEvent.KEYCODE_DPAD_UP,1);
        for (int i = 0; i < 6 && !"future".equals(focused()); i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("future",focused());
        names(new String[]{"Michael J. Fox","Christopher Lloyd","Lea Thompson","Crispin Glover","Thomas F. Wilson"},null,25.3f);
    }

    /**
     * Fix 6 (and the designer's sign-off): one very long name ("Nuttawatt Thanathaveeprasert", the Shield's) takes the five down
     * to 18 px and no further; it alone ends in "…", the rest whole.
     */
    @Test public void aVeryLongCastNameStopsAt18() throws Exception {
        String[] names = {"Timothée Chalamet","Zendaya","Nuttawatt Thanathaveeprasert","Javier Bardem","Josh Brolin"};
        cast = new JSONArray();
        for (String n : names) cast.put(new JSONObject().put("name",n).put("profile_path",JSONObject.NULL));
        busy(); // Dune's details with these credits
        launch();
        assertEquals("Dune: Part Two",focused());
        assertEquals(18f,names(names,"Nuttawatt Thanathaveeprasert"),0.01f);
        shot("cast-long");
        ViewGroup faces = getField(activity,"cast");
        assertTrue(((TextView)faces.getChildAt(5)).getText().toString().startsWith("Nuttawatt\n")); // its first name whole
    }

    /** Opened from a tile, the remote stays on Filters when the first results land; OK there opens the panel. */
    @Test public void tileEntryStaysOnFilters() throws Exception {
        busy();
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View filter = getField(activity,"filter");
        assertSame(filter,focus());
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"selected") != null);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
        assertSame(filter,focus());
        assertEquals("Dune: Part Two",hero("name")); // selected, not focused
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog panel = ShadowDialog.getLatestDialog();
        assertTrue(panel != null && panel.isShowing());
        assertNotNull(text(panel.getWindow().getDecorView(),"Release Type"));
    }

    /**
     * A fresh layout with the selection on the fourth line loads only the lines shown around it, never the first on the way (each
     * poster load is one look in the posters' memory cache).
     */
    @Test public void aLateSelectionLoadsOnlyItsLines() throws Exception {
        JSONArray films = new JSONArray();
        for (int day=0; day<4; day++) for (int i=0; i<5; i++) { // 20 films: one results page; 5 a date, a line each
            String poster = "p"+day+i;
            int tmdb = ++id;
            image("cards",BASE+"w342/"+poster+"#148",Bitmap.createBitmap(20,30,Bitmap.Config.ARGB_8888));
            films.put(new JSONObject().put("id",tmdb).put("adult",false).put("video",false).put("title","Film "+day+i)
                .put("original_language","en").put("popularity",100-tmdb).put("genre_ids",new JSONArray().put(18))
                .put("poster_path","/"+poster).put("release_date",today.plusDays(day).toString()).put("overview",""));
        }
        seed(films);
        launch();
        keys(KeyEvent.KEYCODE_DPAD_DOWN,3);
        assertEquals("Film 30",focused());
        assertArrayEquals(new int[]{800,436 + 332},at(focus()));
        // The same filters applied: the same movies laid out afresh, the selection kept on the last line.
        ((View)getField(activity,"filter")).performClick();
        View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        LruCache<?,?> cards = getStaticField(Images.class,"cards");
        int looks = cards.hitCount() + cards.missCount();
        ((View)text(popup,"Show ").getParent()).performClick();
        await(() -> focus() instanceof MediaCardView);
        assertEquals("Film 30",focused());
        assertEquals(15,shownPosters()); // the last three lines
        assertEquals(15,cards.hitCount() + cards.missCount() - looks); // one look a shown poster, none for the line above
    }

    /** From a tile, Filters applied before the first results are in: the results that land take the remote. */
    @Test public void filtersAppliedBeforeTheFirstResultsFocusThem() throws Exception {
        busy();
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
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
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
            ((View)text(popup,"Show ").getParent()).performClick(); // read again, in place of the first read
            release.countDown();
            await(() -> !(boolean)getField(activity,"loading") && focus() instanceof MediaCardView);
            assertEquals("Dune: Part Two",focused());
        } finally { release.countDown(); }
    }
}
