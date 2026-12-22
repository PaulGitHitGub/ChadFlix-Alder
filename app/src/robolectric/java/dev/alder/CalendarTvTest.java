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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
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
import org.robolectric.shadows.ShadowToast;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;

/**
 * The Calendar's TV mode (episodes-20261215/design/sheet-tv.md): the six reference scenes with the mock's shows as kept TMDB
 * answers and a kept library, the switch's focus order, Filters, the empty week, no Notify Me pill and a poster's hold menu. With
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
    private String imdbNext; // the next [episode]'s IMDb id (its external_ids), once

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        app.getSharedPreferences("settings",0).edit().putString("appLanguage","en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(),"caltv"));
        // Empty weeks for Movies and TV's Up. Forward All Upcoming TV reads by date (see dayPage).
        try {
            for (int w=-1; w<=54; w++) if (w != 0) {
                LocalDate first = today.plusDays(7L*w);
                if (w < 0) page(first,first.plusDays(6),1,1);
                Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/movie",new ReleaseFilters().params(new ReleaseWindow(first,false,null),1)),
                    null,"{\"total_pages\":1,\"results\":[]}");
            }
        } catch (Exception e) { throw new RuntimeException(e); }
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
        for (int w : new int[]{148,192}) image("cards",BASE+"w342/"+poster+"#"+w,art(poster));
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
        if (imdbNext != null) { show.put("external_ids",new JSONObject().put("imdb_id",imdbNext)); imdbNext = null; }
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
        for (int i : ids) items.put(watched(i));
        keepLibrary(items);
    }

    private JSONObject watched(int i) throws Exception {
        return new JSONObject().put("_id","tmdb:"+i).put("type","series").put("name","Show "+i)
            .put("removed",false).put("temp",false).put("state",new JSONObject().put("video_id","tmdb:"+i+":1:1")
                .put("timeOffset",12000).put("lastWatched",java.time.Instant.now().minusSeconds(86400).toString()));
    }

    /** Whether the saved choices alert for [tmdb] with this library and New Episode Alerts [automatic]. */
    private boolean alerts(int tmdb, java.util.List<JSONObject> library, boolean automatic) {
        NotifyList list = NotifyMe.INSTANCE.store(activity,Settings.INSTANCE.profileKey(activity,NotifyListKt.NOTIFY_KEY)).getList();
        return ShowAlertKt.targets(list,library,automatic,System.currentTimeMillis()).stream().anyMatch(t -> t.getId().equals("tmdb:"+tmdb));
    }

    private void keepLibrary(JSONArray items) throws Exception { keepLibrary(new JSONObject().put("result",items).toString()); }

    private void keepLibrary(String answer) throws Exception {
        String body = new JSONObject().put("authKey","fixture").put("collection","libraryItem").put("ids",new JSONArray())
            .put("all",true).toString();
        Http.INSTANCE.keep("https://api.strem.io/api/datastoreGet",body,answer);
    }

    private static final long LENGTH = 3_000_000L, DONE = 2_900_000L; // an episode's length; stopped past its credits

    /** A library item: [tmdb]'s S[season]E[episode] stopped at [offset] of [duration] (0: none kept), [ago] seconds ago. */
    private JSONObject watched(int tmdb, int season, int episode, long offset, long duration, long ago) throws Exception {
        JSONObject state = new JSONObject().put("video_id","tmdb:"+tmdb+":"+season+":"+episode).put("timeOffset",offset)
            .put("lastWatched",java.time.Instant.now().minusSeconds(ago).toString());
        if (duration > 0) state.put("duration",duration);
        return new JSONObject().put("_id","tmdb:"+tmdb).put("type","series").put("name","Show "+tmdb).put("removed",false)
            .put("temp",false).put("state",state);
    }

    /** [name]'s season 2 episodes 5 and 6, both [days] from today. */
    private void drop(int tmdb, String name, int days) throws Exception {
        LocalDate day = today.plusDays(days);
        for (int w : new int[]{148,192}) image("cards",BASE+"w342/p-severance.jpg#"+w,art("p-severance.jpg"));
        Map<String,String> details = new LinkedHashMap<>();
        details.put("append_to_response","external_ids");
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("tv/"+tmdb,details),null,new JSONObject().put("id",tmdb).put("adult",false)
            .put("status","Returning Series").put("name",name).put("poster_path","/p-severance.jpg")
            .put("networks",new JSONArray().put(new JSONObject().put("name","Apple TV")))
            .put("seasons",new JSONArray().put(new JSONObject().put("season_number",2).put("air_date",day.minusDays(28).toString())))
            .put("next_episode_to_air",new JSONObject().put("air_date",day.toString()).put("season_number",2).put("episode_number",5).put("name","Trojan’s Horse"))
            .toString());
        JSONArray rows = new JSONArray();
        for (int n : new int[]{5,6}) rows.put(new JSONObject().put("episode_number",n).put("season_number",2).put("air_date",day.toString())
            .put("name",n == 5 ? "Trojan’s Horse" : "Attila"));
        Http.INSTANCE.keep(Tmdb.INSTANCE.seasonUrl$app(tmdb,2),null,new JSONObject().put("season_number",2).put("episodes",rows).toString());
    }

    private int discoverGenre, dailyGenre = -1;
    private void dayPage(int days, int number, int pages, int... ids) throws Exception {
        if (dailyGenre != discoverGenre) {
            dailyGenre = discoverGenre;
            for (int d=0; d<53*7; d++) page(today.plusDays(d),today.plusDays(d),1,1);
        }
        LocalDate day = today.plusDays(days);
        page(day,day,number,pages,ids);
    }

    /** All Upcoming TV's discover [page] of [pages], [ids] in popularity order. */
    private void page(int page, int pages, int... ids) throws Exception { dayPage(0,page,pages,ids); }

    private void page(LocalDate first, LocalDate last, int page, int pages, int... ids) throws Exception {
        JSONArray results = new JSONArray();
        for (int i : ids) results.put(new JSONObject().put("id",i).put("adult",false));
        Http.INSTANCE.keep(discover(first,last,page),null,new JSONObject().put("total_pages",pages).put("results",results).toString());
    }

    private String discover(LocalDate first, LocalDate last, int page) {
        Map<String,String> q = new LinkedHashMap<>();
        q.put("air_date.gte",first.toString());
        q.put("air_date.lte",last.toString());
        q.put("include_adult","false");
        q.put("sort_by","popularity.desc");
        q.put("page",String.valueOf(page));
        if (discoverGenre != 0) q.put("with_genres",String.valueOf(discoverGenre));
        return Tmdb.INSTANCE.exploreUrl$app("discover/tv",q);
    }

    /** The file [Http] keeps [url]'s answer in. */
    private File kept(String url) throws Exception {
        StringBuilder name = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("SHA-1").digest((url + "\n").getBytes("UTF-8"))) name.append(String.format("%02x",b));
        return new File(Http.INSTANCE.getSaved(),name.toString());
    }

    private void watching() throws Exception {
        severance();
        shogun();
        episode(103,"The Bear","poster-bear.jpg",null,"Hulu",4,10,5,"Goodbye",null,"finale");
        library(101,102,103);
    }

    private void upcoming() throws Exception {
        upcomingShows();
        library();
    }

    /** Scene s4's 11 premieres: Thu 2, Fri 1, Sat 4, Sun 3, Mon 1, in popularity order. */
    private void upcomingShows() throws Exception { upcomingShows(false); }

    /** [withCast]: Arcane with its IMDb id and cast (its alerts then go by that id, so the hold menu tests go without). */
    private void upcomingShows(boolean withCast) throws Exception {
        episode(201,"Dark","p-dark.jpg",null,"Netflix",1,1,1,"Secrets",null,null);
        episode(202,"Stranger Things","p-strangerthings.jpg",null,"Netflix",5,1,1,"The Crawl",null,null);
        episode(203,"Sherlock","p-sherlock.jpg",null,"BBC One",5,1,2,"The Visitor",null,null);
        if (withCast) {
            imdbNext = "tt11126994";
            cast(imdbNext,"Hailee Steinfeld","Ella Purnell","Kevin Alejandro","Katie Leung","Jason Spisak");
        }
        episode(204,"Arcane","p-arcane.jpg","b-arcane.jpg","Netflix",1,1,3,"Welcome to the Playground",ARCANE,null);
        episode(206,"Severance","p-severance.jpg",null,"Apple TV",3,1,3,"Cold Harbor",null,null);
        episode(102,"Shōgun","p-shogun.jpg",null,"FX",2,1,3,"The Regent",null,null);
        episode(205,"The Last of Us","p-lastofus.jpg",null,"HBO",3,1,3,"The Coast",null,null);
        episode(207,"Chernobyl","p-chernobyl.jpg",null,"HBO",1,1,4,"1:23:45",null,null);
        episode(208,"The Bear","poster-bear.jpg",null,"FX",5,1,4,"Tomorrow",null,null);
        episode(209,"Succession","p-succession.jpg",null,"HBO",5,1,4,"Return",null,null);
        episode(210,"Breaking Bad","p-breakingbad.jpg",null,"AMC",6,1,5,"Pilot",null,null);
        dayPage(1,1,1,201,202);
        dayPage(2,1,1,203);
        dayPage(3,1,1,204,206,102,205);
        dayPage(4,1,1,207,208,209);
        dayPage(5,1,1,210);
    }

    // --- Movies, as CalendarScenesTest keeps them ---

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
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        new TvFilters(watching,false,0).save(app);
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

    /** OK on the switch (Down there stays): the selected poster, else the empty week's pill, else Filters. */
    private void ok() { key(KeyEvent.KEYCODE_DPAD_CENTER); }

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
        for (int i=0; i<100 && getField(activity,"castKey") != null && !(boolean)getField(activity,"castShown"); i++) { // a cast on its way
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

    private void pick(String row) { pick(row, ShadowDialog.getLatestDialog().getWindow().getDecorView()); }

    private void pick(String row, View menu) {
        View option = text(menu,row);
        (option.isClickable() ? option : (View)option.getParent()).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** The focused poster's hold menu. */
    private View holdMenu() {
        Dialog before = ShadowDialog.getLatestDialog();
        assertTrue(focus().performLongClick());
        Dialog menu = ShadowDialog.getLatestDialog();
        assertTrue(menu != before && menu.isShowing());
        return menu.getWindow().getDecorView();
    }

    /** The bar's controls: This Week and Filters only, no Notify Me (owner 2026-12-16: Notify Me only on the title page). */
    private void noNotifyPill() throws Exception {
        ViewGroup controls = (ViewGroup)((View)getField(activity,"filter")).getParent();
        assertEquals(2,controls.getChildCount());
        assertNull(text(controls,"Notify Me"));
    }

    /** The selected show's regular cast, as [Tmdb.cast] keeps it in memory: names only, so initials (as the mock). */
    @SuppressWarnings("unchecked")
    private void cast(String imdb, String... names) throws Exception {
        java.util.List<CastMember> people = new java.util.ArrayList<>();
        for (String n : names) people.add(new CastMember(n,null,null,"actor",null));
        java.lang.reflect.Field f = Tmdb.class.getDeclaredField("memoryCache");
        f.setAccessible(true);
        ((Map<String,java.util.List<CastMember>>)f.get(Tmdb.INSTANCE)).put(imdb,people);
    }

    /** Right along the posters until [name] has the remote. */
    private void to(String name) {
        for (int i=0; i<16 && !name.equals(focused()); i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(name,focused());
    }

    private ViewGroup faces() { return getField(activity,"cast"); }

    /**
     * Scenes s3, s8 and top-2…top-4: Shows I'm Watching, three shows (large, text beside); the pills on two lines with Blur Spoilers
     * (owner, 2026-12-17) with its focus order; cast A for a show; no Notify Me pill; Filters' TV rows.
     */
    @Test public void designPicturesAtLarge() throws Exception {
        app.getSharedPreferences("settings",0).edit().putInt("uiScale",115).commit();
        imdbNext = "tt11280740";
        watching();
        movies(new JSONArray());
        launch(true);
        toTv();
        shot("design-calendar-tv-large");
    }

    @Test public void watchingWeek() throws Exception {
        imdbNext = "tt11280740";
        watching();
        cast("tt11280740","Adam Scott","Britt Lower","Zach Cherry","Tramell Tillman","John Turturro");
        movies(new JSONArray());
        launch(true);
        toTv();
        View root = activity.getWindow().getDecorView();
        TextView filter = getField(activity,"filter");
        TextView blur = getField(activity,"blur");
        View sw = getField(activity,"switch");
        TextView week = getField(activity,"week");
        assertEquals("Shows I'm Watching",filter.getText().toString()); // the scope on the Filters pill
        assertEquals(View.VISIBLE,blur.getVisibility());
        assertEquals("Blur Spoilers",blur.getText().toString());
        assertEquals("Blur Spoilers, Off",blur.getContentDescription().toString());
        // The pills two by two (owner, 2026-12-17): Movies | TV and Filters over Blur Spoilers and Upcoming.
        assertArrayEquals(new int[]{96,880},at(sw));
        assertArrayEquals(new int[]{96 + 256 + 16,880},at(filter));
        assertArrayEquals(new int[]{96,952},at(blur));
        assertArrayEquals(new int[]{96 + blur.getWidth() + 16,952},at(week));
        // Each line ends 8 short of the agenda (784 px) however long its last words: "…" instead.
        assertEquals(688 - 16 - blur.getWidth(),week.getMaxWidth());
        assertEquals(688 - 16 - 256,filter.getMaxWidth());
        week.setText("Upcoming Upcoming Upcoming Upcoming");
        filter.setText("Shows I'm Watching Shows I'm Watching");
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(at(week)[0] + week.getWidth() <= 784);
        assertTrue(at(filter)[0] + filter.getWidth() <= 784);
        week.setText("Upcoming");
        filter.setText("Shows I'm Watching");
        shadowOf(Looper.getMainLooper()).idle();
        // The switch: Up stays (no tab bar), Down to Blur Spoilers under it (Down and Left stay there), Up back; Blur Spoilers'
        // Right to Upcoming, its Left back; Upcoming's Up to Filters over it, Down back; the switch's Right on TV to Filters,
        // Left back, the mode kept.
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(sw,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(blur,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(blur,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(blur,focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(sw,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(blur,focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(filter,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(week,focus());
        sw.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(filter,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(sw,focus());
        assertTrue((boolean)getField(activity,"tv"));
        ok(); // OK: the first poster
        assertEquals("Severance",focused());
        assertEquals(192,focus().getWidth());
        assertArrayEquals(new int[]{800,104},at(focus()));
        assertEquals(800 + 192 + 24,at(text(root,"S2 E5  •  Apple TV"))[0]); // the words 24 after the poster
        assertEquals("S2 E5  •  Trojan’s Horse",hero("facts"));
        assertEquals("Apple TV",hero("network"));
        assertEquals(SEVERANCE,hero("plot"));
        assertArrayEquals(new int[]{96,48},at(getField(activity,"art")));
        assertNotNull(text(root,"S2 E1  •  FX"));
        assertNotNull(text(root,"Season Premiere"));
        assertNotNull(text(root,"Finale"));
        assertNull(text(root,"1 Show")); // no counts per date
        await(() -> faces().getChildAt(8).getVisibility() == View.VISIBLE); // the remote rested: the series' cast
        assertEquals("John Turturro",((TextView)faces().getChildAt(9)).getText().toString().replace('\n',' '));
        assertEquals("AS",((TextView)((ViewGroup)faces().getChildAt(0)).getChildAt(0)).getText().toString());
        assertArrayEquals(new int[]{96,712},at(faces().getChildAt(0)));
        shot("s3");
        shot("top-2");
        shot("cast-tv");
        // Right along the line to Shōgun (no story: no cast either until it rests), Down from Severance to The Bear.
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Shōgun",focused());
        assertArrayEquals(new int[]{800 + 532,104},at(focus()));
        assertEquals("Episode details aren’t available yet.",hero("plot"));
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("The Bear",focused());
        assertArrayEquals(new int[]{800,504},at(focus()));
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_UP); // the week before read (nothing), no tab bar: stays
        await(() -> !(boolean)getField(activity,"loading"));
        assertEquals("Severance",focused());
        noNotifyPill();
        // Left from the first poster: Filters (s8): Up (no tab bar) stays, Down to Upcoming; Right from Upcoming: the poster;
        // Blur Spoilers under the switch.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(filter,focus());
        shot("s8");
        key(KeyEvent.KEYCODE_DPAD_UP); // the top line: stays
        assertSame(filter,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Severance",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(sw,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(blur,focus());
        // OK flips the profile's Blur Episode Thumbnails: the story becomes two blank bars, the remote stays (top-4).
        TextView plot = getField(activity,"plot");
        int gen = getField(activity,"generation");
        ok();
        assertSame(blur,focus());
        assertTrue(Settings.INSTANCE.blurThumbnails(activity));
        assertEquals(gen,(int)getField(activity,"generation")); // nothing read again
        assertEquals("",plot.getText().toString());
        assertNotNull(plot.getBackground());
        assertEquals("Story hidden",plot.getContentDescription().toString());
        assertEquals("Blur Spoilers, On",blur.getContentDescription().toString());
        shot("top-4");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Right: Upcoming, and Right again the poster selected (top-3)
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Severance",focused());
        shot("top-3");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // no story at all: the words, never bars
        assertEquals("Episode details aren’t available yet.",hero("plot"));
        assertNull(plot.getBackground());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("",plot.getText().toString());
        // Settings turned it off meanwhile: read again on the way back.
        app.getSharedPreferences("settings",0).edit().putBoolean(Settings.INSTANCE.profileKey(activity,"blurThumbnails"),false).commit();
        controller.pause().resume();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(SEVERANCE,hero("plot"));
        assertEquals("Blur Spoilers, Off",blur.getContentDescription().toString());
        filter.requestFocus();
        filter.performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        View popup = dialog.getWindow().getDecorView();
        View shows = (View)text(popup,"TV Shows").getParent();
        assertSame(shows,dialog.getCurrentFocus()); // the panel opens on TV Shows
        assertNotNull(text(shows,"Shows I'm Watching"));
        assertNull(text(popup,"Only Days with Releases")); // owner, calr2 addendum 1
        assertNotNull(text(popup,"All Upcoming TV includes series premieres"));
        assertNull(text(popup,"Release Type"));
        assertEquals(Gravity.CENTER,dialog.getWindow().getAttributes().gravity);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)); // the panel settled
        shows.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT));
        assertNotNull(text(shows,"All Upcoming TV"));
        assertNotNull(text(popup,"Show Episodes")); // another scope: never this week's count
        assertTrue(TvFilters.Companion.read(activity).getWatching()); // still a draft
        dialog.dismiss();
    }

    /**
     * Fix 1 (review MUST-FIX 5): thirteen watched shows, only the last (watched longest ago) with an episode in the week before.
     * Up reads the first twelve (three batches), finds none, and reads on to the thirteenth by itself; the remote goes up into it.
     */
    @Test public void theWeekBeforeReadsEveryWatchedShow() throws Exception {
        JSONArray items = new JSONArray();
        for (int i = 0; i < 13; i++) {
            int id = 801 + i;
            episode(id,"Show "+id,"p-dark.jpg",null,"Netflix",1,2,i < 12 ? 2 : -3,i < 12 ? "Next" : "Earlier",null,null);
            items.put(watched(id,1,1,12000,0,86400 + i * 600));
        }
        keepLibrary(items);
        movies(new JSONArray());
        launch(true);
        toTv();
        await(() -> !(boolean)getField(activity,"loading"));
        ok();
        assertTrue(focus() instanceof MediaCardView);
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> "Show 813".equals(focused()));
        assertNull(((Reach)getField(activity,"tvReach")).getBefore()); // every show read for it
    }

    private Reach tvReach() { return getField(activity,"tvReach"); }
    private String status() { return ((TextView)getField(activity,"range")).getText().toString(); }

    /** Fix 2 (re-check 1), TV: the week before refused, then read: its failure never sits on the forward batches, and none is left. */
    @Test public void aRefusedWeekBeforeThenAGoodOneLeavesNoFailure() throws Exception {
        episode(901,"Show 901","p-dark.jpg",null,"Netflix",1,1,1,"Pilot",null,null);
        episode(902,"Show 902","p-dark.jpg",null,"Netflix",1,1,-3,"Pilot",null,null);
        library();
        movies(new JSONArray());
        dayPage(1,1,1,901);
        LocalDate before = today.minusDays(7);
        Http.INSTANCE.keep(discover(before,before.plusDays(6),1),null,"{}"); // refused
        launch(false);
        toTv();
        ok();
        assertEquals("Show 901",focused());
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> !(boolean)getField(activity,"loading") && (boolean)getField(tvReach(),"refused"));
        assertFalse(((TvPage)getField(activity,"tvPage")).getFailed());
        assertEquals("Couldn’t Load",status());
        assertEquals("Show 901",focused());
        page(before,before.plusDays(6),1,1,902);
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> "Show 902".equals(focused()));
        assertFalse((boolean)getField(tvReach(),"refused"));
        assertFalse(((TvPage)getField(activity,"tvPage")).getFailed());
        assertEquals("",status());
    }

    /** Fix 2 (re-check 1), TV: an Up queued while the next week is read, that read refused: the Up is still done. */
    @Test public void aQueuedUpOutlivesARefusedNextWeek() throws Exception {
        episode(911,"Show 911","p-dark.jpg",null,"Netflix",1,1,0,"Pilot",null,null);
        episode(912,"Show 912","p-dark.jpg",null,"Netflix",1,1,-3,"Pilot",null,null);
        library();
        movies(new JSONArray());
        page(1,1,911);
        LocalDate before = today.minusDays(7), next = today.plusDays(7);
        page(before,before.plusDays(6),1,1,912);
        Http.INSTANCE.keep(discover(next,next,1),null,"{}"); // refused
        launch(false);
        toTv();
        await(() -> !(boolean)getField(activity,"loading") && ((TvPage)getField(activity,"tvPage")).getFailed());
        ok();
        assertEquals("Show 911",focused());
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // the next week again: refused again
        assertTrue((boolean)getField(activity,"loading"));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP));
        await(() -> "Show 912".equals(focused()));
    }

    /** Fix 3 (re-check 2), TV: Up refused, then Up again while the next week is read: kept through that landing, and done. */
    @Test public void anUpRetriedDuringTheNextWeekIsKept() throws Exception {
        episode(931,"Show 931","p-dark.jpg",null,"Netflix",1,1,0,"Pilot",null,null);
        episode(932,"Show 932","p-dark.jpg",null,"Netflix",1,1,-3,"Pilot",null,null);
        library();
        movies(new JSONArray());
        page(1,1,931);
        LocalDate before = today.minusDays(7), next = today.plusDays(7);
        Http.INSTANCE.keep(discover(before,before.plusDays(6),1),null,"{}"); // refused
        Http.INSTANCE.keep(discover(next,next,1),null,"{}"); // the read ahead stops here
        launch(false);
        toTv();
        await(() -> !(boolean)getField(activity,"loading") && ((TvPage)getField(activity,"tvPage")).getFailed());
        ok();
        assertEquals("Show 931",focused());
        key(KeyEvent.KEYCODE_DPAD_UP); // refused
        await(() -> !(boolean)getField(activity,"loading") && (boolean)getField(tvReach(),"refused"));
        assertEquals("Couldn’t Load",status());
        page(before,before.plusDays(6),1,1,932);
        page(next,next,1,1);
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // the next week, read now
        assertTrue((boolean)getField(activity,"loading"));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP)); // Up again meanwhile
        await(() -> "Show 932".equals(focused()));
        assertEquals("",status());
    }

    /**
     * Fix 2 (re-check, MUST-FIX), TV's side: three weeks of premieres read (the fourth refused); Movies and back: the same
     * shows, reach and selection, nothing read again. Each poster's bell comes from the page's own store: no profile read.
     */
    @Test public void aModeSwitchAndBackKeepsTvsWeeks() throws Exception {
        for (int w = 0; w < 3; w++) {
            episode(921 + w,"Show "+(921 + w),"p-dark.jpg",null,"Netflix",1,1,7 * w + 1,"Pilot",null,null);
            dayPage(7*w+1,1,1,921 + w);
        }
        LocalDate fourth = today.plusDays(21);
        Http.INSTANCE.keep(discover(fourth,fourth,1),null,"{}");
        library();
        movies(new JSONArray());
        launch(false);
        toTv();
        await(() -> !(boolean)getField(activity,"loading") && ((TvPage)getField(activity,"tvPage")).getFailed());
        Reach read = tvReach();
        assertEquals(today.plusDays(20),read.getReach());
        ok();
        Object selected = getField(activity,"show");
        callInstanceMethod(activity,"mode",org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class,false));
        await(() -> !(boolean)getField(activity,"loading"));
        callInstanceMethod(activity,"mode",org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class,true));
        assertFalse((boolean)getField(activity,"loading"));
        assertNotNull(show(923));
        assertEquals(read,tvReach());
        assertSame(selected,getField(activity,"show"));
        // The bell (re-check 1): a poster made after a line scroll asks the page's kept store, never the profiles.
        java.lang.reflect.Field cached = NotifyMe.class.getDeclaredField("cached");
        cached.setAccessible(true);
        ((View)callInstanceMethod(activity,"currentCard")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        cached.set(null,null);
        callInstanceMethod(activity,"followed",org.robolectric.util.ReflectionHelpers.ClassParameter.from(CalShow.class,show(923)));
        assertNull(cached.get(null));
    }

    /** Scene s3b: five shows, one date with two: 148×222 beside their words, Sunday's two across both columns. */
    @Test public void watchingFive() throws Exception {
        episode(202,"Stranger Things","p-strangerthings.jpg",null,"Netflix",5,4,1,"The Sorcerer",null,null);
        imdbNext = "tt11280740"; // Severance's cast, as the reference shows it (designer pre-check)
        cast(imdbNext,"Adam Scott","Britt Lower","Zach Cherry","Tramell Tillman","John Turturro");
        severance();
        episode(102,"Shōgun","p-shogun.jpg",null,"FX",2,1,4,"The Regent",null,null);
        episode(205,"The Last of Us","p-lastofus.jpg",null,"HBO",3,3,4,"The Coast",null,null);
        episode(103,"The Bear","poster-bear.jpg",null,"Hulu",4,10,6,"Goodbye",null,"finale");
        library(202,101,102,205,103);
        movies(new JSONArray());
        launch(true);
        toTv();
        ok();
        assertEquals("Stranger Things",focused());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Severance",focused());
        assertEquals(148,focus().getWidth());
        assertArrayEquals(new int[]{800 + 532,104},at(focus()));
        shot("s3b");
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Sunday starts the next line: stays
        assertEquals("Severance",focused());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("The Last of Us",focused());
        assertArrayEquals(new int[]{800 + 532,104 + 332},at(focus()));
    }

    /** Scene s11, stress: watching 8 shows (1, 3, 1, 1, 2): poster lines with one label each, a long name, a premiere, a finale. */
    @Test public void watchingEight() throws Exception {
        imdbNext = "tt7631058";
        cast(imdbNext,"Morfydd Clark","Robert Aramayo","Owain Arthur","Charlie Vickers","Ismael Cruz Córdova");
        episode(501,"The Lord of the Rings: The Rings of Power","p-rings.jpg",null,"Prime Video",3,4,0,"",
            "The rings begin to change the people who wear them, while an army gathers in the south.",null);
        episode(101,"Severance","p-severance.jpg","b-severance.jpg","Apple TV",2,5,1,"Trojan’s Horse",SEVERANCE,null);
        episode(102,"Shōgun","p-shogun.jpg",null,"FX",2,1,1,"The Regent",null,null);
        episode(103,"The Bear","poster-bear.jpg",null,"Hulu",4,10,1,"Goodbye",null,"finale");
        episode(202,"Stranger Things","p-strangerthings.jpg",null,"Netflix",5,4,2,"The Sorcerer",null,null);
        episode(205,"The Last of Us","p-lastofus.jpg",null,"HBO",3,3,3,"The Coast",null,null);
        episode(203,"Sherlock","p-sherlock.jpg",null,"BBC One",5,2,6,"",null,null);
        episode(209,"Succession","p-succession.jpg",null,"HBO",4,9,6,"",null,null);
        library(501,101,102,103,202,205,203,209);
        movies(new JSONArray());
        launch(true);
        toTv();
        ok();
        View root = activity.getWindow().getDecorView();
        assertEquals("The Lord of the Rings: The Rings of Power",focused());
        assertEquals(192,focus().getWidth()); // two large lines of five
        assertArrayEquals(new int[]{800,104},at(focus()));
        assertNotNull(text(root,"Season Premiere"));
        assertNotNull(text(root,"Finale"));
        assertNotNull(text(root,"S5 E4"));
        await(() -> faces().getChildAt(8).getVisibility() == View.VISIBLE);
        shot("s11");
    }

    /** Scene top-5: TV, the tab bar with the remote: the top controls drop 96 px with the page, the cast hides. */
    @Test public void tabBarTv() throws Exception {
        imdbNext = "tt11280740";
        watching();
        cast("tt11280740","Adam Scott","Britt Lower","Zach Cherry","Tramell Tillman","John Turturro");
        movies(new JSONArray());
        app.getSharedPreferences("settings",0).edit().putBoolean(Settings.INSTANCE.profileKey(app,"blurThumbnails"),true).commit();
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        new TvFilters(true,false,0).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true)).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && focus() != null);
        View calendar = getField(activity,"calendarName");
        toTv();
        ok();
        assertEquals("Severance",focused());
        await(() -> faces().getChildAt(8).getVisibility() == View.VISIBLE);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Filters, Upcoming, Blur Spoilers, the switch, the tab bar
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(getField(activity,"blur"),focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(calendar,focus());
        assertEquals(0f,((View)getField(activity,"switch")).getTranslationY(),0.01f); // with the pills: never lowered
        assertEquals(0f,((View)getField(activity,"blur")).getTranslationY(),0.01f);
        assertEquals(96f,((View)getField(activity,"agenda")).getTranslationY(),0.01f);
        assertEquals(View.INVISIBLE,faces().getVisibility());
        assertEquals("Story hidden",((View)getField(activity,"plot")).getContentDescription().toString());
        shot("top-5");
        key(KeyEvent.KEYCODE_DPAD_DOWN); // all back at once
        assertEquals("Severance",focused());
        assertEquals(0f,((View)getField(activity,"switch")).getTranslationY(),0.01f);
        assertEquals(View.VISIBLE,faces().getVisibility());
    }

    /** Scene s4: All Upcoming TV's 11 premieres as poster lines, one label each; Saturday split 2 + 2. */
    @Test public void allUpcomingScene() throws Exception {
        upcomingShows(true);
        library();
        movies(new JSONArray());
        launch(false);
        toTv();
        View root = activity.getWindow().getDecorView();
        assertEquals("Filters",((TextView)getField(activity,"filter")).getText().toString()); // All Upcoming TV: not named on the page
        assertNull(text(root,"2 Shows"));
        ok();
        assertEquals("Dark",focused());
        // The first batch (7 of the 11, through Saturday) fits two large lines, and later batches keep the
        // size (rule 7): large, where the mock, with all 11 at once, is normal (deviations.md).
        assertEquals(192,focus().getWidth());
        to("Arcane");
        assertArrayEquals(new int[]{800 + 3*208,104},at(focus()));
        assertEquals("S1 E1  •  Welcome to the Playground",hero("facts"));
        assertEquals("Netflix",hero("network"));
        assertNotNull(text(root,"Series Premiere"));
        await(() -> !(boolean)getField(activity,"loading") && faces().getChildAt(8).getVisibility() == View.VISIBLE);
        assertNotNull(text(root,"Season 5"));
        shot("s4");
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Saturday goes on across the break
        assertEquals("Shōgun",focused());
        assertArrayEquals(new int[]{800,104 + 400},at(focus()));
        await(() -> !(boolean)getField(activity,"loading")); // the rest of the week read under the remote
        assertNotNull(cardOf("Breaking Bad"));
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("Arcane",focused());
        noNotifyPill();
    }

    /** The hold menu on All Upcoming TV: Notify Me follows a show not being watched. */
    @Test public void allUpcoming() throws Exception {
        upcoming();
        movies(new JSONArray());
        launch(false);
        toTv();
        ok();
        to("Arcane");
        noNotifyPill();
        // The poster's hold menu, a show not being watched: Notify Me follows it, and keeps alerting with New Episode Alerts
        // off; Stop Notifying saves a mute, which stays stopped once it's watched with the alerts on.
        assertNotNull(text(holdMenu(),"Notify Me"));
        pick("Notify Me");
        assertEquals("Notifying",ShadowToast.getTextOfLatestToast());
        assertTrue(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        assertTrue(alerts(204,java.util.List.of(),false));
        assertTrue(alerts(204,java.util.List.of(watched(204)),false));
        assertNotNull(text(holdMenu(),"Stop Notifying"));
        pick("Stop Notifying");
        assertEquals("Not Notifying",ShadowToast.getTextOfLatestToast()); // never "Muted" for a show not being watched
        assertFalse(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        assertTrue(NotifyMe.INSTANCE.isMuted(activity,"tmdb:204","tmdb:204"));
        assertFalse(alerts(204,java.util.List.of(watched(204)),true)); // started watching, alerts on: still stopped
        assertNotNull(text(holdMenu(),"Notify Me"));
        pick("Notify Me");
        assertTrue(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
        assertNotNull(text(holdMenu(),"Stop Notifying"));
        pick("Stop Notifying");
        // OK on a poster: the show's page at that season and episode.
        assertEquals("Arcane",focused());
        focus().performClick();
        android.content.Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(1,opened.getIntExtra("savedSeason",0));
        assertEquals(1,opened.getIntExtra("savedEpisode",0));
    }

    /** A watched show's hold menu with New Episode Alerts [automatic]: the row says what OK does, and does it. */
    private void watchedHoldMenu(boolean automatic) throws Exception {
        upcomingShows();
        library(204);
        app.getSharedPreferences("settings",0).edit().putBoolean("episodeAlerts@" + Profiles.INSTANCE.active(app).getId(),automatic).commit();
        movies(new JSONArray());
        launch(false);
        toTv();
        ok();
        to("Arcane");
        if (automatic) {
            // Notifying already: Stop Notifying mutes it; Notify Me then follows it, so turning New Episode Alerts off keeps it on.
            assertNull(text(holdMenu(),"Notify Me"));
            pick("Stop Notifying");
            assertTrue(NotifyMe.INSTANCE.isMuted(activity,"tmdb:204","tmdb:204"));
            assertFalse(alerts(204,java.util.List.of(watched(204)),true));
            pick("Notify Me", holdMenu());
            assertFalse(NotifyMe.INSTANCE.isMuted(activity,"tmdb:204","tmdb:204"));
            assertTrue(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
            assertTrue(alerts(204,java.util.List.of(watched(204)),false));
            assertNotNull(text(holdMenu(),"Stop Notifying"));
        } else {
            // Alerts off: Notify Me follows it (never a mute); Stop Notifying mutes it, so turning the alerts on keeps it stopped.
            assertNull(text(holdMenu(),"Stop Notifying"));
            pick("Notify Me");
            assertTrue(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
            pick("Stop Notifying", holdMenu());
            assertFalse(NotifyMe.INSTANCE.isFollowed(activity,"tmdb:204","tmdb:204"));
            assertTrue(NotifyMe.INSTANCE.isMuted(activity,"tmdb:204","tmdb:204"));
            assertFalse(alerts(204,java.util.List.of(watched(204)),true));
        }
    }

    @Test public void watchedShowWithAlertsOnStopsAndResumes() throws Exception { watchedHoldMenu(true); }
    @Test public void watchedShowWithAlertsOffFollows() throws Exception { watchedHoldMenu(false); }

    /** Scene 5: nothing from the shows being watched; the pill offers All Upcoming TV for the same week. */
    @Test public void emptyWatching() throws Exception {
        upcoming();
        movies(new JSONArray());
        launch(true);
        toTv();
        View root = activity.getWindow().getDecorView();
        assertNotNull(text(root,"No Upcoming Episodes"));
        // Upcoming reads on to a year from today: the year's words (owner, deviation 2), never "this week".
        assertNotNull(text(root,"None of the shows you’re watching have episodes scheduled in the next year."));
        assertEquals("Shows I'm Watching",((TextView)getField(activity,"filter")).getText().toString());
        ok(); // the switch: OK to the pill
        TextView action = getField(activity,"action");
        assertSame(action,focus());
        assertArrayEquals(new int[]{818,566},at(action));
        key(KeyEvent.KEYCODE_DPAD_UP); // Up: no tab bar, stays
        assertSame(action,focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // stays
        assertSame(action,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the pill: down to Filters
        View filter = getField(activity,"filter"), week = getField(activity,"week"), blur = getField(activity,"blur");
        assertSame(filter,focus());
        // With the pill shown, every pill is still reached: Filters' Down to Upcoming, its Left to Blur Spoilers (Left there
        // stays), Up to Movies | TV, Right to Filters; Right from Filters and from Upcoming: the pill.
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(week,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(blur,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(blur,focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(getField(activity,"switch"),focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(filter,focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(action,focus());
        week.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(action,focus());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Left: back to the pills, at Filters
        assertSame(filter,focus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(action,focus());
        action.requestFocus();
        action.performClick();
        await(() -> !(boolean)getField(activity,"loading") && focus() instanceof MediaCardView);
        assertFalse(TvFilters.Companion.read(activity).getWatching());
        assertEquals("Dark",focused());
        assertNull(text(root,"No Upcoming Episodes"));
    }

    /** Scene 6, and the switch: Movies on entry, TV and back with the week kept and each mode's page laid out once, unread. */
    @Test public void moviesAndSwitch() throws Exception {
        dense();
        watching();
        launch(true);
        assertFalse((boolean)getField(activity,"tv"));
        assertNull(getField(activity,"tvFiltersRead")); // Movies' first frame: TV's filters unread, its empty week unmade
        assertNull(getField(activity,"blank"));
        assertSame(getField(activity,"filter"),focus()); // from a tile: Filters through the first results
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Dune: Part Two",focused());
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Filters, then Left: the switch
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        View sw = getField(activity,"switch");
        assertSame(sw,focus());
        assertEquals("Dune: Part Two",hero("name"));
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
        ok();
        assertEquals("Severance",focused());
    }

    private void retryAt(long at) throws Exception {
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        retry.setLong(null,at);
    }

    @Test public void switchingToAllStartsAtUpcomingEvenWhenWatchingStartsLater() throws Exception {
        quiet();
        episode(722,"Later","p-dark.jpg",null,"Netflix",1,1,3,"Pilot",null,null);
        library(722);
        page(1,1,721);
        dayPage(3,1,1,722);
        launch(true);
        toTv();
        ok();
        assertEquals("Later",focused());
        callInstanceMethod(activity,"applyTv",org.robolectric.util.ReflectionHelpers.ClassParameter.from(TvFilters.class,new TvFilters(false,false,0)));
        await(() -> !(boolean)getField(activity,"loading"));
        assertEquals("Show 721",focused());
    }

    /** Popularity page one has later premieres. Today's first match is on page two, beyond the first five reads. */
    @Test public void upcomingStartsWithTodayEvenWhenItRanksBelowLaterPremieres() throws Exception {
        quiet();
        episode(701,"Later","p-dark.jpg",null,"Netflix",1,1,2,"Pilot",null,null);
        page(1,2,QUIET);
        page(2,2,721);
        dayPage(2,1,1,701);
        // The old week query would expose Later first and select it again when Show 721 arrived.
        page(today,today.plusDays(6),1,2,QUIET);
        page(today,today.plusDays(6),2,2,721);
        launch(false);
        toTv();
        ok();
        assertEquals("Show 721",focused());
        assertEquals(today,show(721).getDay());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Later",focused());
    }

    @Test public void thisMonthStartsTodayAndDownOnlyAppends() throws Exception {
        // Pin a four-day window at month end even when this test runs on the last day.
        LocalDate last = today.withDayOfMonth(today.lengthOfMonth()), start = last.minusDays(3);
        int offset = start.getDayOfMonth() - today.getDayOfMonth();
        for (int i=1; i<=17; i++) episode(i,"Show "+i,"p-dark.jpg",null,"Netflix",1,1,
            offset + (i<=8 ? 0 : i<=10 ? 1 : i<=13 ? 2 : 3),"Pilot",null,null);
        page(start,last,1,2,9,10,11,12,13,14,15,16,17); // the old popularity query ranks today last
        page(start,last,2,2,1,2,3,4,5,6,7,8);
        page(start,start,1,1,1,2,3,4,5,6,7,8);
        page(start.plusDays(1),start.plusDays(1),1,1,9,10);
        page(start.plusDays(2),start.plusDays(2),1,1,11,12,13);
        page(last,last,1,2,14,15,16);
        page(last,last,2,2,17);
        library();
        movies(new JSONArray());
        launch(false);
        org.robolectric.util.ReflectionHelpers.setField(activity,"today",start);
        org.robolectric.util.ReflectionHelpers.setField(activity,"dates",new ReleaseWindow(start,false,null));
        new TvFilters(false,true,0).save(app);
        toTv();
        ok();
        assertTrue(((ReleaseWindow)getField(activity,"dates")).getMonth());
        assertEquals("Show 1",focused());
        assertEquals(start,show(1).getDay());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // second line of today
        for (int count : new int[]{16,17}) {
            java.util.List<?> before = getField(activity,"order");
            View held = focus();
            int[] position = at(held);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading"));
            java.util.List<?> after = getField(activity,"order");
            assertEquals(count,after.size());
            assertEquals(before,after.subList(0,before.size()));
            assertSame(held,focus());
            assertArrayEquals(position,at(held));
            if (count == 16) {
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                key(KeyEvent.KEYCODE_DPAD_DOWN); // last date grows from three to four, which would change its line break
                assertEquals("Show 14",focused());
            }
        }
        assertFalse(((TvPage)getField(activity,"tvPage")).getMore());
    }

    /**
     * Fix 1, Upcoming (calr2 addendum 4): All Upcoming TV's second discover page is read on its own once the remote is near the
     * last line; refused (TMDB's wait), the remote and the posters stay and it's read again only on a press past the end (Right
     * after the very last, or Down below the last line); then the new date and show come in. Single-date Back brings the paged week
     * back as it was.
     */
    @Test public void pagingWithARetry() throws Exception {
        for (int i=0; i<8; i++) episode(401+i,"Show "+(401+i),"p-dark.jpg",null,"Netflix",1,1,i/4,"Pilot",null,null);
        page(1,1,401,402,403,404);
        dayPage(1,1,2,405,406,407,408);
        library();
        movies(new JSONArray());
        try {
            retryAt(System.currentTimeMillis() + 60_000); // page 1 is kept; page 2, asked of TMDB, is refused
            launch(false);
            toTv();
            assertTrue(((TvPage)getField(activity,"tvPage")).getFailed()); // read ahead already, refused
            ok();
            assertEquals("Show 401",focused());
            assertTrue(((TextView)getField(activity,"range")).getText().toString().contains("Couldn’t Load"));
            int gen = getField(activity,"generation");
            to("Show 404"); // moving about never asks again
            assertEquals(gen,(int)getField(activity,"generation"));
            key(KeyEvent.KEYCODE_DPAD_DOWN); // the last line, the same column
            assertEquals("Show 408",focused());
            key(KeyEvent.KEYCODE_DPAD_RIGHT); // the very last: asked again, refused again
            await(() -> !(boolean)getField(activity,"loading"));
            assertTrue(((TvPage)getField(activity,"tvPage")).getFailed());
            assertEquals("Show 408",focused());
            retryAt(0);
            episode(409,"Show 409","p-dark.jpg",null,"Netflix",1,1,1,"Pilot",null,null);
            episode(410,"Show 410","p-dark.jpg",null,"Netflix",1,1,5,"Pilot",null,null);
            dayPage(1,2,2,409);
            dayPage(5,1,1,410);
            View held = focus();
            int[] position = at(held);
            key(KeyEvent.KEYCODE_DPAD_RIGHT); // again: read, added among the kept posters
            await(() -> !(boolean)getField(activity,"loading"));
            assertFalse(((TvPage)getField(activity,"tvPage")).getFailed());
            assertEquals("Show 408",focused());
            assertSame(held,focus());
            assertArrayEquals(position,at(held));
            key(KeyEvent.KEYCODE_DPAD_DOWN); // 409 fills the line, the next date starts below
            assertEquals("Show 410",focused());
            assertNotNull(cardOf("Show 409"));
            key(KeyEvent.KEYCODE_DPAD_DOWN); // the last date, the next weeks empty: stays
            await(() -> !(boolean)getField(activity,"loading"));
            assertEquals("Show 410",focused());
        } finally { retryAt(0); }
        Object paged = getField(activity,"tvPage");
        dayPage(1,1,1,405,406);
        callInstanceMethod(activity,"datesMenu");
        String day = callInstanceMethod(activity,"dayLabel",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(LocalDate.class,today.plusDays(1)));
        pick(day);
        await(() -> !(boolean)getField(activity,"loading"));
        assertNotSame(paged,getField(activity,"tvPage"));
        key(KeyEvent.KEYCODE_BACK); // the week as it was: its pages and the weeks read after it, not read again
        await(() -> !(boolean)getField(activity,"loading")); // (the kept page still comes back through the worker)
        assertSame(paged,getField(activity,"tvPage"));
        assertEquals("Show 410",hero("name")); // and the show it was on
    }

    /** The poster (made or not) whose words start with [name]. */
    private View cardOf(String name) {
        for (Object c : (Object[])getField(activity,"cards"))
            if (c != null && ((View)c).getContentDescription().toString().startsWith(name)) return (View)c;
        return null;
    }

    /** Fix 1: Down below the last line asks for a refused page again; the new date comes in under the remote. */
    @Test public void pagingDownWithARetry() throws Exception {
        for (int i=0; i<8; i++) episode(401+i,"Show "+(401+i),"p-dark.jpg",null,"Netflix",1,1,i/4,"Pilot",null,null);
        page(1,1,401,402,403,404);
        dayPage(1,1,2,405,406,407,408);
        library();
        movies(new JSONArray());
        try {
            retryAt(System.currentTimeMillis() + 60_000);
            launch(false);
            toTv();
            ok();
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            assertEquals("Show 405",focused());
            key(KeyEvent.KEYCODE_DPAD_DOWN); // below the last line: asked again, refused
            await(() -> !(boolean)getField(activity,"loading"));
            assertTrue(((TvPage)getField(activity,"tvPage")).getFailed());
            assertEquals("Show 405",focused());
            retryAt(0);
            episode(410,"Show 410","p-dark.jpg",null,"Netflix",1,1,5,"Pilot",null,null);
            dayPage(1,2,2);
            dayPage(5,1,1,410);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading"));
            assertEquals("Show 405",focused()); // the remote stays; the new date under it
            to("Show 410"); // its date after 408's, on the same line
            assertEquals(1,((int[])getField(activity,"lineOf"))[(int)getField(activity,"at")]);
        } finally { retryAt(0); }
    }

    /** Fix 1: the week kept both ways across the switch, This Month's TV filters included, while it fits this month. */
    @Test public void switchKeepsTheWeekBothWays() throws Exception {
        LocalDate next = today.plusDays(7);
        String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(new ReleaseWindow(next,false,null),1));
        Http.INSTANCE.keep(url, null, new JSONObject().put("total_pages",1).put("results",new JSONArray()).toString());
        movies(new JSONArray());
        library();
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        new TvFilters(true,true,0).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && focus() != null);
        TextView week = getField(activity,"week");
        week.requestFocus();
        ok(); // OK on Upcoming: the Dates menu (no week stepping, calr2 addendum 4)
        assertNotNull(text(ShadowDialog.getLatestDialog().getWindow().getDecorView(),"Upcoming"));
        pick("Next Week");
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

    /** Fix 2 (deviation 6): a day's two episodes show the first; OK opens the first not finished, by Library's resume rule. */
    private int opens(int episode, long offset, long duration) throws Exception {
        return opens(watched(301,2,episode,offset,duration,86400));
    }

    private int opens(JSONObject item) throws Exception {
        drop(301,"Severance",2);
        keepLibrary(new JSONArray().put(item));
        movies(new JSONArray());
        launch(true);
        toTv();
        ok();
        assertEquals("Severance",focused());
        assertNotNull(text(activity.getWindow().getDecorView(),"S2 E5  •  Apple TV"));
        assertNotNull(text(activity.getWindow().getDecorView(),"Trojan’s Horse  +1 More"));
        focus().performClick();
        android.content.Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(2,opened.getIntExtra("savedSeason",0));
        return opened.getIntExtra("savedEpisode",0);
    }

    @Test public void sameDayDropOpensAnUnfinishedEpisode() throws Exception {
        assertEquals(5,opens(5,12_000,LENGTH)); // 12 s into E5: E5 again
    }

    @Test public void sameDayDropOpensTheNextAfterAFinishedOne() throws Exception {
        assertEquals(6,opens(5,DONE,LENGTH)); // E5 stopped past its credits: E6
    }

    @Test public void sameDayDropOpensAQueuedEpisode() throws Exception {
        assertEquals(6,opens(6,1,0)); // E6 queued next (a 1 ms offset), nothing played: E6
    }

    @Test public void sameDayDropAllWatchedOpensTheFirst() throws Exception {
        assertEquals(5,opens(6,DONE,LENGTH)); // both finished: the day's first
    }

    /** E4 finished, then E5 ticked in its show page (Mark Watched); with [unwatched], E5 then unticked (Mark Unwatched). */
    private JSONObject marked(boolean unwatched) throws Exception {
        java.util.List<Video> videos = new java.util.ArrayList<>();
        for (int n=4; n<=6; n++) videos.add(new Video("tmdb:301:2:"+n,"E"+n,2,n,null,null,null,null));
        JSONObject item = watched(301,2,4,DONE,LENGTH,86400);
        Library.INSTANCE.markEpisode(item,videos,videos.get(1));
        if (unwatched) { // as Details' Mark Unwatched
            Library.INSTANCE.markUnwatched(item,videos,"tmdb:301:2:5");
            item.getJSONObject("state").put("video_id","tmdb:301:2:5").put("timeOffset",0L).put("flaggedWatched",0);
        }
        return item;
    }

    @Test public void sameDayDropMarkWatchedOpensTheNext() throws Exception {
        assertEquals(6,opens(marked(false))); // E5 marked: the show moved on to E6, not started
    }

    @Test public void sameDayDropMarkUnwatchedOpensIt() throws Exception {
        assertEquals(5,opens(marked(true)));
    }

    // --- Shows I'm Watching reading on: thirteen shows, the thirteenth asked of TMDB, held ---

    private ThreadPoolExecutor pool;

    /** Thirteen shows being watched, Severance last (E4 finished; E5 and E6 tomorrow): twelve read at once, all kept; the
     *  thirteenth's TMDB answers not, so reading on asks the network ([hold]). */
    private JSONArray thirteen() throws Exception {
        drop(601,"Severance",1);
        JSONArray items = new JSONArray().put(watched(601,2,4,DONE,LENGTH,60));
        for (int i=1; i<13; i++) {
            if (i < 12) episode(601+i,"Show "+(601+i),"p-dark.jpg",null,"Netflix",1,2,i % 5,"Next",null,null);
            items.put(watched(601+i,1,1,DONE,LENGTH,3600L*i));
        }
        keepLibrary(items);
        movies(new JSONArray());
        return items;
    }

    /** Both of the calendar's network threads busy and TMDB refusing: a read asking it waits, then fails. */
    private CountDownLatch hold() throws Exception {
        java.lang.reflect.Field calls = Releases.class.getDeclaredField("calls");
        calls.setAccessible(true);
        pool = (ThreadPoolExecutor)calls.get(null);
        CountDownLatch release = new CountDownLatch(1);
        retryAt(System.currentTimeMillis() + 120_000);
        for (int i=0; i<2; i++) pool.submit(() -> release.await(20,TimeUnit.SECONDS));
        await(() -> pool.getActiveCount() == 2);
        return release;
    }

    private void release(CountDownLatch release) throws Exception {
        release.countDown();
        await(() -> pool.getActiveCount() == 0 && pool.getQueue().isEmpty()); // every call held refused, never sent
        retryAt(0);
    }

    private boolean readingOn() {
        return (boolean)getField(activity,"loading") && (boolean)getField(activity,"tvMerge");
    }

    /** Up to the switch, Right to TV: the first twelve shown, the thirteenth being asked for. */
    private void toTvReadingOn() throws Exception {
        ((View)getField(activity,"switch")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        await(() -> readingOn() && show(601) != null && pool.getQueue().size() > 0);
    }

    @SuppressWarnings("unchecked")
    private CalShow show(int tmdb) {
        for (CalShow s : (java.util.List<CalShow>)getField(activity,"shows")) if (s.getEpisode().getTmdb() == tmdb) return s;
        return null;
    }

    /** Fix 2: Details and back while reading on: it goes on with nothing watched; an episode watched there reads the week again. */
    @Test public void detailsBackMidMergeReadsAgainWhenWatched() throws Exception {
        JSONArray items = thirteen();
        CountDownLatch release = hold();
        try {
            launch(true);
            toTvReadingOn();
            CalShow severance = show(601);
            assertEquals(5,severance.getOpens().getNumber());
            controller.pause().resume(); // nothing watched
            await(this::readingOn);
            assertSame(severance,show(601));
            controller.pause();
            items.put(0,watched(601,2,5,DONE,LENGTH,30)); // E5 watched to its end there
            keepLibrary(items);
            controller.resume();
            await(() -> show(601) != null && show(601).getOpens().getNumber() == 6);
            assertEquals(5,((java.util.List<ShowProgress>)getField(activity,"tvProgress")).get(0).getEpisode());
        } finally { release(release); }
    }

    /** Fix 2: a single date picked while reading on, Details from it and back: Back brings the week as it was, and reads on. */
    @Test public void singleDateBackKeepsTheWeekReadingOn() throws Exception {
        thirteen();
        CountDownLatch release = hold();
        try {
            launch(true);
            toTvReadingOn();
            Object week = getField(activity,"tvPage");
            CalShow severance = show(601);
            callInstanceMethod(activity,"datesMenu");
            pick(callInstanceMethod(activity,"dayLabel",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(LocalDate.class,today.plusDays(1))));
            await(() -> ((ReleaseWindow)getField(activity,"dates")).getDay() != null && show(601) != null && show(601) != severance);
            controller.pause().resume(); // Details from the date, nothing watched
            await(this::readingOn);
            key(KeyEvent.KEYCODE_BACK);
            await(() -> getField(activity,"tvPage") == week);
            assertNull(((ReleaseWindow)getField(activity,"dates")).getDay());
            assertSame(severance,show(601));
            await(this::readingOn);
        } finally { release(release); }
    }

    /** The Calendar tab, the remote on its name in the bar. */
    private void launchTab(boolean watching) throws Exception {
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        new TvFilters(watching,false,0).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true)).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading"));
    }

    /** The Calendar tab on TV's empty week: Down from the bar to its pill, Up from the pill back to the bar. */
    @Test public void emptyWeekPillUpToTheBar() throws Exception {
        upcoming();
        movies(new JSONArray());
        launchTab(true);
        toTv();
        View calendar = getField(activity,"calendarName");
        TextView action = getField(activity,"action");
        ok();
        assertSame(action,focus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(calendar,focus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertSame(action,focus());
    }

    /**
     * The mode stays per profile while the app runs (TV check, 2026-12-18): a tab change or a Home tile makes the page again
     * on TV, another profile on its own (Movies), then back on Movies once flipped.
     */
    @Test public void aTabChangeKeepsTheMode() throws Exception {
        upcoming();
        movies(new JSONArray());
        launchTab(true);
        toTv();
        controller.pause().stop().destroy(); // another tab: this page goes, a new one comes back
        launchTab(true);
        await(() -> !(boolean)getField(activity,"loading"));
        assertTrue((boolean)getField(activity,"tv"));
        assertEquals(View.VISIBLE,((View)getField(activity,"blur")).getVisibility());
        assertEquals("Shows I'm Watching",((TextView)getField(activity,"filter")).getText().toString());
        assertNotNull(text(activity.getWindow().getDecorView(),"No Upcoming Episodes"));
        // From a Home tile: TV too, its empty week's pill given the remote as on TV's first read.
        controller.pause().stop().destroy();
        launch(true);
        assertTrue((boolean)getField(activity,"tv"));
        assertSame(getField(activity,"action"),focus());
        // Another profile: its own mode, Movies; back to the first: TV again.
        String first = Profiles.INSTANCE.active(app).getId();
        controller.pause().stop().destroy();
        Profiles.INSTANCE.setActive(app,Profiles.INSTANCE.add(app,"Other","fixture",Profiles.INSTANCE.getCOLORS()[0]).getId());
        launch(true);
        assertFalse((boolean)getField(activity,"tv"));
        controller.pause().stop().destroy();
        Profiles.INSTANCE.setActive(app,first);
        launch(true);
        assertTrue((boolean)getField(activity,"tv"));
        ((View)getField(activity,"switch")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_LEFT); // back to Movies, and so it stays
        controller.pause().stop().destroy();
        launchTab(true);
        await(() -> !(boolean)getField(activity,"loading"));
        assertFalse((boolean)getField(activity,"tv"));
        assertEquals(View.GONE,((View)getField(activity,"blur")).getVisibility());
    }

    /** Fix 2: Up to the tab's bar stops reading on (nothing chained after it); Down goes on. */
    @Test public void theBarStopsReadingOn() throws Exception {
        thirteen();
        CountDownLatch release = hold();
        try {
            launchTab(true);
            toTvReadingOn();
            assertSame(getField(activity,"switch"),focus());
            assertTrue(readingOn());
            int gen = getField(activity,"generation");
            key(KeyEvent.KEYCODE_DPAD_UP); // the switch, the top line: Up to the bar
            assertSame(getField(activity,"calendarName"),focus());
            assertFalse((boolean)getField(activity,"loading"));
            assertTrue((int)getField(activity,"generation") > gen);
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
            assertFalse((boolean)getField(activity,"loading"));
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            assertTrue(readingOn());
        } finally { release(release); }
    }

    // --- All Upcoming TV with no premieres for a while: twenty shows a page, none new ---

    private static final int[] QUIET = java.util.stream.IntStream.rangeClosed(701,720).toArray();

    private void quiet() throws Exception {
        for (int n : QUIET) episode(n,"Show "+n,"p-dark.jpg",null,"Netflix",1,2,n % 7,"Next",null,null);
        episode(721,"Show 721","p-dark.jpg",null,"Netflix",1,1,0,"Pilot",null,null);
        library();
        movies(new JSONArray());
    }

    /** Fix 3: up to the bar while All Upcoming TV reads page 2 (page 1 no premieres): Nothing Found Yet, not Loading; Down reads on. */
    @Test public void theBarDuringAllUpcomingsPageTwo() throws Exception {
        quiet();
        page(1,2,QUIET); // page 2 not kept: asked of TMDB, held
        CountDownLatch release = hold();
        try {
            launchTab(false);
            ((View)getField(activity,"switch")).requestFocus();
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            await(() -> readingOn() && pool.getQueue().size() > 0);
            key(KeyEvent.KEYCODE_DPAD_UP); // This Week, then the bar
            key(KeyEvent.KEYCODE_DPAD_UP);
            assertSame(getField(activity,"calendarName"),focus());
            assertFalse((boolean)getField(activity,"loading"));
            assertNotNull(text(activity.getWindow().getDecorView(),"Nothing Found Yet"));
            page(2,2,721);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading") && focus() instanceof MediaCardView);
            assertEquals("Show 721",focused());
        } finally { release(release); }
    }

    /** Fix 3: up to the bar before page 1 (no premieres) is in: page 2 isn't read at the bar; Nothing Found Yet; Down reads it. */
    @Test public void theBarBeforeAllUpcomingsPageOne() throws Exception {
        quiet();
        page(1,2,QUIET); // page 2 not kept, TMDB refusing: read at the bar, it would fail
        try {
            retryAt(System.currentTimeMillis() + 120_000);
            launchTab(false);
            ((View)getField(activity,"switch")).requestFocus();
            activity.dispatchKeyEvent(new KeyEvent(0,0,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT,0));
            activity.dispatchKeyEvent(new KeyEvent(0,0,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_RIGHT,0));
            assertTrue((boolean)getField(activity,"loading")); // page 1 asked, not in yet
            key(KeyEvent.KEYCODE_DPAD_UP); // This Week, then the bar
            key(KeyEvent.KEYCODE_DPAD_UP);
            assertSame(getField(activity,"calendarName"),focus());
            View root = activity.getWindow().getDecorView();
            await(() -> !(boolean)getField(activity,"loading") && text(root,"Nothing Found Yet") != null);
            assertFalse(((TvPage)getField(activity,"tvPage")).getFailed());
            assertEquals(2,((TvPage)getField(activity,"tvPage")).getNext());
            page(2,2,721);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading") && focus() instanceof MediaCardView);
            assertEquals("Show 721",focused());
        } finally { retryAt(0); }
    }

    /** Fix 3: a single date's kept week is dropped when the day changes while away (its dates have moved). */
    @Test public void aNewDayDropsTheKeptWeek() throws Exception {
        watching();
        movies(new JSONArray());
        launch(true);
        toTv();
        callInstanceMethod(activity,"datesMenu");
        pick(callInstanceMethod(activity,"dayLabel",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(LocalDate.class,today.plusDays(3))));
        await(() -> !(boolean)getField(activity,"loading") && ((ReleaseWindow)getField(activity,"dates")).getDay() != null);
        assertNotNull(getField(activity,"previousTv"));
        controller.pause();
        org.robolectric.util.ReflectionHelpers.setField(activity,"today",today.minusDays(1)); // left yesterday
        controller.resume();
        assertNull(getField(activity,"previousTv"));
    }

    /**
     * Fix 2: Refresh reads each answer once (a discover page kept since the press serves all its four-show batches) and still
     * holds when the page reads on by itself (page 2, kept from before it, asked again: TMDB refusing here).
     */
    @Test public void refreshReadsEachAnswerOnceAndCarriesOn() throws Exception {
        quiet();
        page(1,2,QUIET);
        page(2,2,721);
        launch(false);
        ((View)getField(activity,"switch")).requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        await(() -> !(boolean)getField(activity,"loading") && show(721) != null); // page 1 none: on to page 2 by itself
        long now = System.currentTimeMillis();
        for (File f : Http.INSTANCE.getSaved().listFiles()) assertTrue(f.setLastModified(now + 60_000)); // as if read just after the press
        assertTrue(kept(discover(today,today,2)).setLastModified(now - 60_000)); // but page 2, from before it
        try {
            retryAt(now + 120_000);
            callInstanceMethod(activity,"datesMenu");
            pick("Refresh");
            await(() -> !(boolean)getField(activity,"loading"));
            TvPage read = getField(activity,"tvPage");
            assertEquals(2,read.getNext()); // page 1's five batches from the one answer
            assertTrue(read.getFailed()); // page 2 asked again
            assertNull(show(721));
        } finally { retryAt(0); }
    }

    /**
     * Fix 1 (review, empty batches): All Upcoming TV with two pages of batches that add nothing reads on by itself to page 3's
     * show, never stopping at Nothing Found Yet and Later Results.
     */
    @Test public void allUpcomingReadsOnPastEmptyBatches() throws Exception {
        quiet();
        page(1,3,QUIET);
        page(2,3,QUIET);
        page(3,3,721);
        launch(false);
        View sw = getField(activity,"switch");
        sw.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        View root = activity.getWindow().getDecorView();
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"show") != null);
        assertEquals("Show 721",hero("name"));
        assertNull(text(root,"Nothing Found Yet"));
        assertSame(sw,focus()); // the remote stays where it was
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("Show 721",focused());
    }

    /** This Month: the first premiere is in batch six. No Later Results press between the switch and the first poster. */
    @Test public void thisMonthReadsUntilTheFirstPremiere() throws Exception {
        quiet();
        for (int p=1; p<6; p++) page(p,6,QUIET);
        page(6,6,721);
        launch(false);
        new TvFilters(false,true,0).save(app);
        toTv();
        assertTrue(((ReleaseWindow)getField(activity,"dates")).getMonth());
        assertEquals("Show 721",hero("name"));
        assertNotNull(cardOf("Show 721"));
        assertNull(text(activity.getWindow().getDecorView(),"Nothing Found Yet"));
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

    /** First drama premiere at rank 107 overall, still in batch three at rank 47 after narrowing. */
    @Test public void deepGenreThisMonth() throws Exception {
        quiet();
        genre = 35;
        episode(722,"Comedy","p-dark.jpg",null,"Netflix",1,2,0,"Next",null,null);
        int[] comedy = new int[20];
        java.util.Arrays.fill(comedy,722);
        for (int p=1; p<=3; p++) page(p,6,comedy);
        page(4,6,QUIET);
        page(5,6,QUIET);
        page(6,6,701,702,703,704,705,706,721);
        discoverGenre = 18;
        page(1,3,QUIET);
        page(2,3,QUIET);
        page(3,3,701,702,703,704,705,706,721);
        launch(false);
        new TvFilters(false,true,18).save(app);
        int start = getField(activity,"generation");
        toTv();
        assertEquals(3,(int)getField(activity,"generation") - start - 1); // exclude mode switch
        assertNotNull(cardOf("Show 721"));
    }

    /** Shield 4: switching from Upcoming to This Month lost the only War & Politics premiere after week one. */
    @Test public void thisMonthKeepsLateGenrePremiereFromUpcoming() throws Exception {
        LocalDate start = LocalDate.of(2026,12,16);
        int offset = (int)(start.toEpochDay() - today.toEpochDay());
        genre = discoverGenre = 10768;
        episode(722,"Call the Midwife","p-dark.jpg",null,"BBC",16,1,offset+9,"Christmas",null,null);
        episode(723,"January","p-dark.jpg",null,"BBC",1,1,offset+16,"Pilot",null,null);
        // Upcoming can prefetch the rest of the year from a short first line.
        for (int d=0; d<53*7; d++) page(start.plusDays(d),start.plusDays(d),1,1);
        page(start.plusDays(9),start.plusDays(9),1,1,722);
        page(start.plusDays(16),start.plusDays(16),1,1,723);
        library();
        movies(new JSONArray());
        launch(false);
        org.robolectric.util.ReflectionHelpers.setField(activity,"today",start);
        org.robolectric.util.ReflectionHelpers.setField(activity,"dates",new ReleaseWindow(start,false,null));
        new TvFilters(false,false,genre).save(app);
        toTv();
        assertNotNull(cardOf("Call the Midwife"));
        callInstanceMethod(activity,"applyTv",org.robolectric.util.ReflectionHelpers.ClassParameter.from(TvFilters.class,new TvFilters(false,true,genre)));
        await(() -> !(boolean)getField(activity,"loading"));
        assertNotNull(cardOf("Call the Midwife"));
        assertNull(text(activity.getWindow().getDecorView(),"No Matches"));
        assertEquals(start.plusDays(9),show(722).getDay());
        for (int i=0; i<2; i++) {
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> !(boolean)getField(activity,"loading"));
        }
        TvPage december = getField(activity,"tvPage");
        assertEquals(LocalDate.of(2026,12,31),december.getDay());
        assertFalse(december.getMore());
        assertNull(show(723));
    }

    @Test public void emptyGenreThisMonth() throws Exception {
        quiet();
        for (int p=1; p<=100; p++) page(p,100,QUIET);
        discoverGenre = 35;
        page(1,0);
        launch(false);
        new TvFilters(false,true,35).save(app);
        int start = getField(activity,"generation");
        toTv();
        int days = today.lengthOfMonth()-today.getDayOfMonth()+1;
        assertEquals((days+4)/5,(int)getField(activity,"generation") - start - 1);
        assertNotNull(text(activity.getWindow().getDecorView(),"No Matches"));
        assertNull(text(activity.getWindow().getDecorView(),"Later Results"));
        assertFalse(((TvPage)getField(activity,"tvPage")).getMore());
    }

    @Test public void longGenreSearchResumesWithinDay() throws Exception {
        quiet();
        discoverGenre = 18;
        for (int p=1; p<=8; p++) page(p,9,QUIET);
        page(9,9,721);
        launch(false);
        new TvFilters(false,true,18).save(app);
        toTv();
        assertEquals(9,((TvPage)getField(activity,"tvPage")).getNext());
        laterResults();
        assertEquals("Show 721",focused());
    }

    @Test public void longGenreSearchResumesAcrossWeeks() throws Exception {
        quiet();
        discoverGenre = 18;
        episode(722,"Week Five","p-dark.jpg",null,"Netflix",1,1,28,"Pilot",null,null);
        dayPage(28,1,1,722);
        launch(false);
        new TvFilters(false,false,18).save(app);
        toTv();
        assertEquals(today.plusDays(27),tvReach().getReach());
        laterResults();
        assertEquals("Week Five",focused());
    }

    private void laterResults() throws Exception {
        assertNotNull(text(activity.getWindow().getDecorView(),"Nothing Found Yet"));
        assertNull(text(activity.getWindow().getDecorView(),"No Matches"));
        ok();
        assertSame(text(activity.getWindow().getDecorView(),"Later Results"),focus());
        ok();
        await(() -> !(boolean)getField(activity,"loading"));
    }

    /** Neon fix: All Upcoming TV with a genre reads on until shows of that genre are found, not stopping at premieres of others. */
    @Test public void genreCountsOnlyItsShows() throws Exception {
        genre = 35;
        for (int i=0; i<6; i++) episode(501+i,"Comedy "+i,"p-dark.jpg",null,"Netflix",1,1,i % 3,"Pilot",null,null);
        genre = 18;
        for (int i=0; i<3; i++) episode(507+i,"Drama "+i,"p-dark.jpg",null,"Netflix",1,1,0,"Pilot",null,null);
        discoverGenre = 18;
        page(1,2,501,502,503,504,505,506,507,508);
        page(2,2,509);
        library();
        movies(new JSONArray());
        new ReleaseFilters(true,false,0,false,true,false,false).save(app);
        new TvFilters(false,false,18).save(app);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && focus() != null);
        toTv();
        assertEquals(3,((java.util.List<?>)getField(activity,"shows")).size()); // both pages read: three dramas
        assertFalse(((TvPage)getField(activity,"tvPage")).getMore());
    }
}
