package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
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
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;

/**
 * The Calendar's TV mode (episodes-20261215/design/sheet-tv.md): the six reference scenes with the mock's shows as kept TMDB
 * answers and a kept library, the switch's focus order, Filters, the empty week and the Notify Me follow or mute. With
 * -PvoiceArt (the design's img folder) and -PvoiceFrames each scene is saved as tv-N.png.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CalendarTvTest {
    private final LocalDate today = LocalDate.now();
    private final Context app = RuntimeEnvironment.getApplication();
    private ActivityController<ReleasesActivity> controller;
    private ReleasesActivity activity;
    private static final String BASE = "https://image.tmdb.org/t/p/";
    private static final String SEVERANCE = "Mark and Helly return to the office to find their team divided. Irving follows a clue that leads him beyond the severed floor.";
    private static final String ARCANE = "Two sisters cross the river for a job in Piltover. A discovery in an inventor’s workshop puts their whole neighborhood in danger.";
    private static final String DUNE = "Paul Atreides joins Chani and the Fremen to avenge his family. On Arrakis, a vision of the future forces him to question the cost of victory.";
    private static final String ARRIVAL = "When twelve spacecraft appear around the world, a linguist races to decipher the visitors’ language before fear turns into war.";
    private int id;
    private int genre = 18; // the next [episode]'s TV genre

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        app.getSharedPreferences("settings",0).edit().putString("appLanguage","en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(),"caltv"));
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

    /** A show's episode [days] from today, kept as TMDB gives the show and its season ([type] "finale" for a finale). */
    private void episode(int tmdb, String name, String poster, String backdrop, String network, int season, int number, int days,
                         String title, String overview, String type) throws Exception {
        LocalDate day = today.plusDays(days);
        for (int w : new int[]{128,160}) image("cards",BASE+"w342/"+poster+"#"+w,art(poster));
        JSONObject show = new JSONObject().put("id",tmdb).put("adult",false).put("status","Returning Series").put("name",name)
            .put("poster_path","/"+poster).put("networks",new JSONArray().put(new JSONObject().put("name",network)))
            .put("genres",new JSONArray().put(new JSONObject().put("id",genre)))
            .put("seasons",new JSONArray().put(new JSONObject().put("season_number",season)
                .put("air_date",(number == 1 ? day : day.minusDays(28)).toString())))
            .put("next_episode_to_air",new JSONObject().put("air_date",day.toString()).put("season_number",season)
                .put("episode_number",number).put("name",title));
        if (backdrop != null) {
            show.put("backdrop_path","/"+backdrop);
            image("screens",BASE+"w1280/"+backdrop+"#640",art(backdrop));
        }
        Map<String,String> details = new LinkedHashMap<>();
        details.put("append_to_response","external_ids");
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("tv/"+tmdb,details),null,show.toString());
        JSONObject row = new JSONObject().put("episode_number",number).put("season_number",season).put("air_date",day.toString())
            .put("name",title).put("episode_type",type == null ? "standard" : type);
        if (overview != null) row.put("overview",overview);
        Http.INSTANCE.keep(Tmdb.INSTANCE.seasonUrl$app(tmdb,season),null,new JSONObject().put("season_number",season)
            .put("episodes",new JSONArray().put(row)).toString());
    }

    private void severance() throws Exception {
        episode(101,"Severance","p-severance.jpg","b-severance.jpg","Apple TV",2,5,3,"Trojan’s Horse",SEVERANCE,null);
    }
    private void shogun() throws Exception {
        episode(102,"Shōgun","p-shogun.jpg",null,"FX",2,1,4,"The Regent",null,null);
    }

    /** The profile's library, kept: [ids] watched yesterday. */
    private void library(int... ids) throws Exception {
        JSONArray items = new JSONArray();
        for (int i : ids) items.put(new JSONObject().put("_id","tmdb:"+i).put("type","series").put("name","Show "+i)
            .put("removed",false).put("temp",false).put("state",new JSONObject().put("video_id","tmdb:"+i+":1:1")
                .put("timeOffset",12000).put("lastWatched",java.time.Instant.now().minusSeconds(86400).toString())));
        keepLibrary(items);
    }

    private void keepLibrary(JSONArray items) throws Exception {
        String body = new JSONObject().put("authKey","fixture").put("collection","libraryItem").put("ids",new JSONArray())
            .put("all",true).toString();
        Http.INSTANCE.keep("https://api.strem.io/api/datastoreGet",body,new JSONObject().put("result",items).toString());
    }

    private void popular(int... ids) throws Exception { page(1,1,ids); }

    /** All Upcoming TV's discover [page] of [pages], [ids] in popularity order. */
    private void page(int page, int pages, int... ids) throws Exception { page(today,today.plusDays(6),page,pages,ids); }

    private void page(LocalDate first, LocalDate last, int page, int pages, int... ids) throws Exception {
        Map<String,String> q = new LinkedHashMap<>();
        q.put("air_date.gte",first.toString());
        q.put("air_date.lte",last.toString());
        q.put("include_adult","false");
        q.put("sort_by","popularity.desc");
        q.put("page",String.valueOf(page));
        JSONArray results = new JSONArray();
        for (int i : ids) results.put(new JSONObject().put("id",i).put("adult",false));
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/tv",q),null,new JSONObject().put("total_pages",pages).put("results",results).toString());
    }

    private void watching() throws Exception {
        severance();
        shogun();
        episode(103,"The Bear","poster-bear.jpg",null,"Hulu",4,10,5,"Goodbye",null,"finale");
        library(101,102,103);
    }

    private void upcoming() throws Exception {
        shogun();
        episode(201,"Dark","p-dark.jpg",null,"Netflix",1,1,1,"Secrets",null,null);
        episode(202,"Stranger Things","p-strangerthings.jpg",null,"Netflix",5,1,1,"The Crawl",null,null);
        episode(203,"Sherlock","p-sherlock.jpg",null,"BBC One",5,1,2,"The Visitor",null,null);
        episode(204,"Arcane","p-arcane.jpg","b-arcane.jpg","Netflix",1,1,3,"Welcome to the Playground",ARCANE,null);
        episode(205,"The Last of Us","p-lastofus.jpg",null,"HBO",3,1,4,"The Coast",null,null);
        popular(201,202,203,204,205,102);
        library();
    }

    // --- Movies, as CalendarScenesTest keeps them ---

    private JSONObject film(String poster, String title, int days, int genre, int runtime, String year, String cert, String backdrop,
                            String overview) throws Exception {
        int tmdb = ++id;
        LocalDate day = today.plusDays(days);
        for (int w : new int[]{128,160}) image("cards",BASE+"w342/"+poster+"#"+w,art(poster+".webp"));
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

    private void movies(JSONArray films) throws Exception {
        String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(new ReleaseWindow(today,false,null),1));
        Http.INSTANCE.keep(url, null, new JSONObject().put("total_pages",1).put("results",films).toString());
    }

    private void dense() throws Exception {
        movies(new JSONArray()
            .put(film("dune","Dune: Part Two",0,878,166,"2024","PG-13","backdrop-dune2",DUNE))
            .put(plain("whiplash",0)).put(plain("martian",0)).put(plain("knight",0)).put(plain("parasite",0)).put(plain("future",0))
            .put(plain("oppenheimer",1)).put(plain("pulp",1))
            .put(film("samurai","Seven Samurai",2,12,207,"1954","NR",null,null))
            .put(plain("matrix",3)).put(plain("hereditary",3)).put(plain("topgun",3)).put(plain("inception",3)).put(plain("shawshank",3))
            .put(plain("interstellar",6))
            .put(film("arrival","Arrival",6,878,116,"2016","PG-13","backdrop-arrival",ARRIVAL)));
    }

    // --- The page ---

    private void launch(boolean watching) throws Exception {
        new ReleaseFilters(true,false,0,false,true,false,false,true).save(app);
        new TvFilters(watching,false,true,0).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && focus() != null);
    }

    /** From wherever the remote is on the page: up to the switch, Right to TV, read. */
    private void toTv() throws Exception {
        ((View)getField(activity,"switch")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue((boolean)getField(activity,"tv"));
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(getField(activity,"switch"),focus()); // the remote stays on the switch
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

    private void key(int code) { key(code,0); }

    private void key(int code, int repeat) {
        activity.dispatchKeyEvent(new KeyEvent(0,0,KeyEvent.ACTION_DOWN,code,repeat));
        activity.dispatchKeyEvent(new KeyEvent(0,0,KeyEvent.ACTION_UP,code,0));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private String focused() { return focus().getContentDescription().toString().split(",")[0]; }

    private String hero(String field) { return ((TextView)getField(activity,field)).getText().toString(); }

    /** The page as the TV draws it, and a dialog over it (the page dimmed 40%) where its gravity puts it. */
    private void shot(String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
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
            float y = (at.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.CENTER_VERTICAL ? (root.getHeight() - popup.getHeight()) / 2f : at.y;
            c.translate((root.getWidth() - popup.getWidth()) / 2f + at.x, y);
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

    private int[] at(View v) {
        int[] xy = new int[2];
        ((View)v.getParent()).getLocationInWindow(xy);
        return new int[]{xy[0] + v.getLeft(), xy[1] + v.getTop()};
    }

    private void pick(String row) {
        Dialog dialog = ShadowDialog.getLatestDialog();
        View option = text(dialog.getWindow().getDecorView(),row);
        (option.isClickable() ? option : (View)option.getParent()).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Notify Me's OK: Episode Alerts once the show's viewing history is read. */
    private Dialog alerts(TextView notify) throws Exception {
        notify.requestFocus();
        Dialog before = ShadowDialog.getLatestDialog();
        notify.performClick();
        await(() -> ShadowDialog.getLatestDialog() != before && ShadowDialog.getLatestDialog().isShowing());
        return ShadowDialog.getLatestDialog();
    }

    /** Scenes 1 and 3: Shows I'm Watching, three dates and large posters; Filters' TV rows; Notify Me's mute and unmute. */
    @Test public void watchingWeek() throws Exception {
        watching();
        movies(new JSONArray());
        launch(true);
        toTv();
        View root = activity.getWindow().getDecorView();
        assertNotNull(text(root,"Shows I'm Watching")); // the scope at the index's end
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the switch: down to the first poster
        assertEquals("Severance",focused());
        assertEquals(160,focus().getWidth());
        assertArrayEquals(new int[]{976,144},at(focus()));
        assertEquals("New Episode " + today.plusDays(3).getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL,java.util.Locale.US) + ", "
            + today.plusDays(3).getMonth().getDisplayName(java.time.format.TextStyle.SHORT,java.util.Locale.US) + " " + today.plusDays(3).getDayOfMonth(),
            hero("date"));
        assertEquals("S2 · E5 · Trojan’s Horse",hero("facts"));
        assertEquals("Apple TV",hero("network"));
        assertEquals(SEVERANCE,hero("plot"));
        assertNotNull(text(root,"S2 · E1 · FX"));
        assertNotNull(text(root,"Season Premiere"));
        assertNotNull(text(root,"Finale"));
        assertNotNull(text(root,"1 Show"));
        shot("tv-1");
        // Down a date, Up back, Up past the first date to the switch, Down to the poster the remote left.
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Shōgun",focused());
        assertEquals("Episode details aren’t available yet.",hero("plot"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"switch"),focus());
        key(KeyEvent.KEYCODE_DPAD_UP); // no tab bar: stays
        assertSame(getField(activity,"switch"),focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Severance",focused());
        // Left from the first poster: Notify Me, then Filters; Up from a pill: the switch.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(getField(activity,"notify"),focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Right from Notify Me: the poster
        assertEquals("Severance",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        TextView filter = getField(activity,"filter");
        assertSame(filter,focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"switch"),focus());
        filter.requestFocus();
        filter.performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        View popup = dialog.getWindow().getDecorView();
        View shows = (View)text(popup,"TV Shows").getParent();
        assertSame(shows,dialog.getCurrentFocus()); // the panel opens on TV Shows
        assertNotNull(text(shows,"Shows I'm Watching"));
        assertNotNull(text(popup,"Only Days with Releases"));
        assertNotNull(text(popup,"All Upcoming TV includes series premieres"));
        assertNull(text(popup,"Release Type"));
        assertNotNull(text(popup,"Show 3 Episodes"));
        assertEquals(Gravity.CENTER,dialog.getWindow().getAttributes().gravity);
        shot("tv-3");
        shows.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT));
        assertNotNull(text(shows,"All Upcoming TV"));
        assertNotNull(text(popup,"Show Episodes")); // another scope: never this week's count
        assertTrue(TvFilters.Companion.read(activity).getWatching()); // still a draft
        dialog.dismiss();
        // Notify Me on a show being watched: Episode Alerts, On focused; Off mutes it, On again unmutes.
        TextView notify = getField(activity,"notify");
        notify.requestFocus();
        Dialog alerts = alerts(notify);
        assertNotNull(text(alerts.getWindow().getDecorView(),"Episode Alerts"));
        assertEquals("On",((TextView)alerts.getCurrentFocus()).getText().toString());
        pick("Off");
        assertTrue(NotifyMe.INSTANCE.isMuted(activity,"tmdb:101","tmdb:101"));
        alerts(notify);
        assertEquals("Off",((TextView)ShadowDialog.getLatestDialog().getCurrentFocus()).getText().toString());
        pick("On");
        assertFalse(NotifyMe.INSTANCE.isMuted(activity,"tmdb:101","tmdb:101"));
        assertFalse(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:101","tmdb:101"));
    }

    /** Scenes 2 and 4: All Upcoming TV's premieres, two shows to a row; Notify Me follows a show not being watched. */
    @Test public void allUpcoming() throws Exception {
        upcoming();
        movies(new JSONArray());
        launch(false);
        toTv();
        View root = activity.getWindow().getDecorView();
        assertNotNull(text(root,"All Upcoming TV"));
        assertNotNull(text(root,"2 Shows"));
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Dark",focused());
        assertEquals(128,focus().getWidth());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Stranger Things",focused());
        assertArrayEquals(new int[]{1424,144},at(focus()));
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // the date's last: stays
        assertEquals("Stranger Things",focused());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the column clamped to Thursday's one show
        assertEquals("Sherlock",focused());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Arcane",focused());
        assertArrayEquals(new int[]{976,592},at(focus()));
        assertEquals("Series Premiere " + today.plusDays(3).getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL,java.util.Locale.US) + ", "
            + today.plusDays(3).getMonth().getDisplayName(java.time.format.TextStyle.SHORT,java.util.Locale.US) + " " + today.plusDays(3).getDayOfMonth(),
            hero("date"));
        assertEquals("S1 · E1 · Welcome to the Playground",hero("facts"));
        assertEquals("Netflix",hero("network"));
        shot("tv-2");
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        TextView notify = getField(activity,"notify");
        assertSame(notify,focus());
        assertEquals("Arcane",hero("name"));
        shot("tv-4");
        // Not being watched: Off focused; On follows it, and its poster wears the bell.
        alerts(notify);
        assertEquals("Off",((TextView)ShadowDialog.getLatestDialog().getCurrentFocus()).getText().toString());
        pick("On");
        assertTrue(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Arcane",focused());
        notify.requestFocus();
        alerts(notify);
        assertEquals("On",((TextView)ShadowDialog.getLatestDialog().getCurrentFocus()).getText().toString());
        pick("Off");
        assertFalse(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        assertFalse(NotifyMe.INSTANCE.isMuted(activity,"tmdb:204","tmdb:204"));
        // OK on a poster: the show's page at that season and episode.
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        focus().performClick();
        android.content.Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(1,opened.getIntExtra("savedSeason",0));
        assertEquals(1,opened.getIntExtra("savedEpisode",0));
    }

    /** Scene 5: nothing from the shows being watched; the pill offers All Upcoming TV for the same week. */
    @Test public void emptyWatching() throws Exception {
        upcoming();
        movies(new JSONArray());
        launch(true);
        toTv();
        View root = activity.getWindow().getDecorView();
        assertNotNull(text(root,"No Upcoming Episodes"));
        assertNotNull(text(root,"None of the shows you’re watching have episodes scheduled for this week."));
        assertNotNull(text(root,"Shows I'm Watching"));
        assertEquals(View.GONE,((View)getField(activity,"notify")).getVisibility());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the switch: down to the pill
        TextView action = getField(activity,"action");
        assertSame(action,focus());
        assertArrayEquals(new int[]{818,566},at(action));
        shot("tv-5");
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"switch"),focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the pill: down to Filters
        assertSame(getField(activity,"filter"),focus());
        action.requestFocus();
        action.performClick();
        await(() -> !(boolean)getField(activity,"loading") && focus() instanceof MediaCardView);
        assertFalse(TvFilters.Companion.read(activity).getWatching());
        assertEquals("Dark",focused());
        assertEquals(View.VISIBLE,((View)getField(activity,"notify")).getVisibility());
        assertNull(text(root,"No Upcoming Episodes"));
    }

    /** Scene 6, and the switch: Movies on entry, TV and back with the week kept and each mode's page laid out once, unread. */
    @Test public void moviesAndSwitch() throws Exception {
        dense();
        watching();
        launch(true);
        assertFalse((boolean)getField(activity,"tv"));
        await(() -> focus() instanceof MediaCardView);
        assertEquals("Dune: Part Two",focused());
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first date: the switch
        View sw = getField(activity,"switch");
        assertSame(sw,focus());
        assertEquals("Dune: Part Two",hero("name"));
        shot("tv-6");
        Object movies = getField(activity,"page");
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT,1); // a held key's repeats: once a press
        int gen = getField(activity,"generation");
        key(KeyEvent.KEYCODE_DPAD_RIGHT,2);
        assertEquals(gen,(int)getField(activity,"generation"));
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(sw,focus());
        assertEquals("Severance",hero("name"));
        Object dates = getField(activity,"dates");
        key(KeyEvent.KEYCODE_DPAD_LEFT); // back to Movies: the same page, not read again
        assertFalse((boolean)getField(activity,"loading"));
        assertSame(movies,getField(activity,"page"));
        assertEquals(dates,getField(activity,"dates"));
        assertEquals("Dune: Part Two",hero("name"));
        Object tvPage = getField(activity,"tvPage");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // and TV again, as it was
        assertFalse((boolean)getField(activity,"loading"));
        assertSame(tvPage,getField(activity,"tvPage"));
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Severance",focused());
    }

    private void retryAt(long at) throws Exception {
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        retry.setLong(null,at);
    }

    /**
     * Fix 1: paging All Upcoming TV's second discover page from a populated row, Right and Down, each first failing (TMDB
     * refused) then retried: kept rows keep their posters and the remote, the new date and show come in. Single-date Back
     * brings the paged week back as it was.
     */
    @Test public void pagingWithARetry() throws Exception {
        for (int i=0; i<8; i++) episode(401+i,"Show "+(401+i),"p-dark.jpg",null,"Netflix",1,1,i/2,"Pilot",null,null);
        page(1,2,401,402,403,404,405,406,407,408);
        library();
        movies(new JSONArray());
        launch(false);
        toTv();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Show 401",focused());
        assertTrue(((TvPage)getField(activity,"tvPage")).getMore());
        try {
            retryAt(System.currentTimeMillis() + 60_000);
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            assertEquals("Show 402",focused());
            key(KeyEvent.KEYCODE_DPAD_RIGHT); // the date's last: the next page, refused
            await(() -> !(boolean)getField(activity,"loading"));
            assertTrue(((TvPage)getField(activity,"tvPage")).getFailed());
            assertEquals("Show 402",focused());
            assertTrue(((TextView)getField(activity,"range")).getText().toString().contains("Couldn’t Load"));
            retryAt(0);
            episode(409,"Show 409","p-dark.jpg",null,"Netflix",1,1,0,"Pilot",null,null);
            episode(410,"Show 410","p-dark.jpg",null,"Netflix",1,1,5,"Pilot",null,null);
            page(2,2,409,410);
            key(KeyEvent.KEYCODE_DPAD_RIGHT); // again: read, added after the kept posters
            await(() -> !(boolean)getField(activity,"loading"));
            assertEquals("Show 402",focused());
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            assertEquals("Show 409",focused());
            assertNotNull(text(activity.getWindow().getDecorView(),"3 Shows"));
            for (int i=0; i<4; i++) key(KeyEvent.KEYCODE_DPAD_DOWN); // down the dates to the new one
            assertEquals("Show 410",focused());
            key(KeyEvent.KEYCODE_DPAD_DOWN); // the last date, nothing more: stays
            assertEquals("Show 410",focused());
        } finally { retryAt(0); }
        Object paged = getField(activity,"tvPage");
        page(today.plusDays(1),today.plusDays(1),1,1,403,404);
        callInstanceMethod(activity,"datesMenu");
        String day = callInstanceMethod(activity,"dayLabel",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(LocalDate.class,today.plusDays(1)));
        pick(day);
        await(() -> !(boolean)getField(activity,"loading"));
        assertNotSame(paged,getField(activity,"tvPage"));
        key(KeyEvent.KEYCODE_BACK); // the week as it was: its two pages, not read again
        assertFalse((boolean)getField(activity,"loading"));
        assertSame(paged,getField(activity,"tvPage"));
        assertEquals("Show 410",hero("name")); // and the show it was on
    }

    /** Fix 1: Down past the last date into a refused second page, then retried. */
    @Test public void pagingDownWithARetry() throws Exception {
        for (int i=0; i<8; i++) episode(401+i,"Show "+(401+i),"p-dark.jpg",null,"Netflix",1,1,i/2,"Pilot",null,null);
        page(1,2,401,402,403,404,405,406,407,408);
        library();
        movies(new JSONArray());
        launch(false);
        toTv();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        for (int i=0; i<3; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Show 407",focused());
        try {
            retryAt(System.currentTimeMillis() + 60_000);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading"));
            assertTrue(((TvPage)getField(activity,"tvPage")).getFailed());
            assertEquals("Show 407",focused());
            retryAt(0);
            episode(410,"Show 410","p-dark.jpg",null,"Netflix",1,1,5,"Pilot",null,null);
            page(2,2,410);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading"));
            assertEquals("Show 407",focused()); // the remote stays; the new date under it
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            assertEquals("Show 410",focused());
        } finally { retryAt(0); }
    }

    /** Fix 1: the week kept both ways across the switch, This Month's TV filters included, while it fits this month. */
    @Test public void switchKeepsTheWeekBothWays() throws Exception {
        LocalDate next = today.plusDays(7);
        String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(new ReleaseWindow(next,false,null),1));
        Http.INSTANCE.keep(url, null, new JSONObject().put("total_pages",1).put("results",new JSONArray()).toString());
        movies(new JSONArray());
        library();
        new ReleaseFilters(true,false,0,false,true,false,false,true).save(app);
        new TvFilters(true,true,true,0).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && focus() != null);
        TextView week = getField(activity,"week");
        week.requestFocus();
        week.performClick(); // stepping weeks
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        await(() -> !(boolean)getField(activity,"loading"));
        assertEquals(next,((ReleaseWindow)getField(activity,"dates")).getStart());
        toTv();
        ReleaseWindow tvWeek = getField(activity,"dates");
        assertTrue(tvWeek.getMonth());
        LocalDate kept = next.getMonth() == today.getMonth() ? next : today; // This Month's weeks: next week while it's this month
        assertEquals(kept,tvWeek.getStart());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // back to Movies: the same start, a whole week again
        await(() -> !(boolean)getField(activity,"loading"));
        ReleaseWindow moviesWeek = getField(activity,"dates");
        assertFalse(moviesWeek.getMonth());
        assertEquals(kept,moviesWeek.getStart());
    }

    /** Fix 1: follow a show not watched, start watching it, then Off: one write, a mute (automatic alerts would go on). */
    @Test public void followThenWatchThenOffMutes() throws Exception {
        upcoming();
        movies(new JSONArray());
        launch(false);
        toTv();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        for (int i=0; i<2; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Arcane",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        TextView notify = getField(activity,"notify");
        alerts(notify);
        pick("On");
        assertTrue(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        library(204); // watched since (its page, another device): the page's read is older
        Dialog dialog = alerts(notify);
        assertEquals("On",((TextView)dialog.getCurrentFocus()).getText().toString());
        pick("Off");
        assertTrue(NotifyMe.INSTANCE.isMuted(activity,"tmdb:204","tmdb:204"));
        assertFalse(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        assertEquals(1,NotifyMe.INSTANCE.store(activity,Settings.INSTANCE.profileKey(activity,NotifyListKt.NOTIFY_KEY)).getList().getShows().size());
    }

    /** Fix 1 (deviation 6 refined): a day's two episodes show the first; OK opens the first not yet watched. */
    @Test public void sameDayDropOpensTheFirstUnwatched() throws Exception {
        LocalDate day = today.plusDays(2);
        image("cards",BASE+"w342/p-severance.jpg#160",art("p-severance.jpg"));
        Map<String,String> details = new LinkedHashMap<>();
        details.put("append_to_response","external_ids");
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("tv/301",details),null,new JSONObject().put("id",301).put("adult",false)
            .put("status","Returning Series").put("name","Severance").put("poster_path","/p-severance.jpg")
            .put("networks",new JSONArray().put(new JSONObject().put("name","Apple TV")))
            .put("seasons",new JSONArray().put(new JSONObject().put("season_number",2).put("air_date",day.minusDays(28).toString())))
            .put("next_episode_to_air",new JSONObject().put("air_date",day.toString()).put("season_number",2).put("episode_number",5).put("name","Trojan’s Horse"))
            .toString());
        JSONArray rows = new JSONArray();
        for (int n : new int[]{5,6}) rows.put(new JSONObject().put("episode_number",n).put("season_number",2).put("air_date",day.toString())
            .put("name",n == 5 ? "Trojan’s Horse" : "Attila"));
        Http.INSTANCE.keep(Tmdb.INSTANCE.seasonUrl$app(301,2),null,new JSONObject().put("season_number",2).put("episodes",rows).toString());
        // Episode 5 watched to its end on another device already: its progress points past it.
        keepLibrary(new JSONArray().put(new JSONObject().put("_id","tmdb:301").put("type","series").put("name","Severance")
            .put("removed",false).put("temp",false).put("state",new JSONObject().put("video_id","tmdb:301:2:5")
                .put("timeOffset",12000).put("lastWatched",java.time.Instant.now().minusSeconds(86400).toString()))));
        movies(new JSONArray());
        launch(true);
        toTv();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("Severance",focused());
        assertNotNull(text(activity.getWindow().getDecorView(),"S2 · E5 · Apple TV"));
        assertNotNull(text(activity.getWindow().getDecorView(),"Trojan’s Horse  +1 More"));
        focus().performClick();
        android.content.Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(2,opened.getIntExtra("savedSeason",0));
        assertEquals(6,opened.getIntExtra("savedEpisode",0)); // 5 under way: the next one
    }

    /** Fix 1: Shows I'm Watching with no viewing history on this device: Couldn't Load, never "No Upcoming Episodes". */
    @Test public void noHistoryIsNotAnEmptyWeek() throws Exception {
        movies(new JSONArray());
        launch(true);
        toTv();
        View root = activity.getWindow().getDecorView();
        assertNotNull(text(root,"Couldn’t Load"));
        assertNull(text(root,"No Upcoming Episodes"));
    }

    /** Neon fix: All Upcoming TV with a genre reads on until shows of that genre are found, not stopping at premieres of others. */
    @Test public void genreCountsOnlyItsShows() throws Exception {
        genre = 35;
        for (int i=0; i<6; i++) episode(501+i,"Comedy "+i,"p-dark.jpg",null,"Netflix",1,1,i % 3,"Pilot",null,null);
        genre = 18;
        for (int i=0; i<3; i++) episode(507+i,"Drama "+i,"p-dark.jpg",null,"Netflix",1,1,i,"Pilot",null,null);
        page(1,2,501,502,503,504,505,506,507,508);
        page(2,2,509);
        library();
        movies(new JSONArray());
        new ReleaseFilters(true,false,0,false,true,false,false,true).save(app);
        new TvFilters(false,false,true,18).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && focus() != null);
        toTv();
        assertEquals(3,((java.util.List<?>)getField(activity,"shows")).size()); // both pages read: three dramas
        assertFalse(((TvPage)getField(activity,"tvPage")).getMore());
    }
}
