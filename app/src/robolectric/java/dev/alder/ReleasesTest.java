package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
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
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.setField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;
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
        // Upcoming (calr2 addendum 4) reads on a week at a time, a year ahead, and the week before on Up from the top: none
        // with a film, unless a test keeps some. Rule C gives Popular Movies Only off its own Discover entry: kept empty too.
        try {
            for (int w=-1; w<=54; w++) if (w != 0) for (ReleaseFilters f : new ReleaseFilters[]{new ReleaseFilters(),
                    new ReleaseFilters(false,false,0,false,true,false,false)})
                seed(new ReleaseWindow(today.plusDays(7L*w),false,null),new JSONArray(),f);
        } catch (Exception e) { throw new RuntimeException(e); }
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
        if (activity == null) fail("Timeout waiting for Movies");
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
        seed(window, films, new ReleaseFilters());
    }

    private void seed(ReleaseWindow window, JSONArray films, ReleaseFilters filters) throws Exception {
        String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", filters.params(window,1));
        Http.INSTANCE.keep(url, null, new JSONObject().put("total_pages",1).put("results",films).toString());
    }

    private void launch(int scale) throws Exception {
        app.getSharedPreferences("settings",0).edit().putInt("uiScale",scale).putString("appLanguage","en-US").commit();
        String base = "https://image.tmdb.org/t/p/";
        Bitmap art = bitmap("arrakis");
        // Without the optional screenshot artwork, give the wash a visible source for the scrim regression test.
        if (System.getProperty("voiceArt") == null) art.eraseColor(0xffdc8538);
        image("screens", base+"w1280/arrakis#640",art);
        String[] posters = {"interstellar","parasite","arrival","dune","knight","matrix","pulp","shawshank","whiplash","future","topgun","hereditary"};
        int[] dates = {0,1,2,3,4,5,6,0,2,3,4,6};
        JSONArray films = new JSONArray();
        for (int i = 0; i < dates.length; i++) {
            String poster = posters[i];
            image("cards",base+"w342/"+poster+"#148",bitmap(poster));
            films.put(new JSONObject().put("id",i+1).put("adult",false).put("video",false)
                .put("title",i == 3 ? "Dune: Part Two" : poster).put("original_language","en").put("popularity",21-i)
                .put("genre_ids",new JSONArray().put(878)).put("poster_path","/"+poster)
                .put("backdrop_path","/arrakis").put("release_date",today.plusDays(dates[i]))
                .put("overview","Paul Atreides joins Chani and the Fremen to avenge his family. He must choose between the woman he loves and the fate of the known universe."));
        }
        seed(new ReleaseWindow(today,false,null),films);
        // Switching Popular Movies Only off uses a separate Discover cache entry.
        seed(new ReleaseWindow(today,false,null),films,new ReleaseFilters(false,false,0,false,true,false,true));
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"selected") != null);
        assertSame(getField(activity,"filter"),activity.getWindow().getDecorView().findFocus()); // from a tile: Filters, no jump
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Right: the poster selected
        assertTrue(activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
    }

    /** From a tile the remote stays on Filters through the first results: Right takes it to the poster selected. */
    private void toPoster(View root) throws Exception {
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"selected") != null);
        if (root.findFocus() == getField(activity,"filter")) key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue(root.findFocus() instanceof MediaCardView);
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

    /** The page with the panel over it, as the TV shows them: the page dimmed 20%, the panel's window where it's placed. */
    private void screen(View root, Dialog dialog, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        View popup = dialog.getWindow().getDecorView();
        android.view.WindowManager.LayoutParams at = dialog.getWindow().getAttributes();
        Bitmap b = Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        c.drawColor(0x33000000);
        c.translate((root.getWidth() - popup.getWidth()) / 2f + at.x, at.y);
        popup.draw(c);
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

    /** The Calendar tab: its mark, no words, "Calendar" for TalkBack (owner 2026-12-15). */
    private TextView mark(View root) {
        if (root instanceof TextView && ((TextView)root).length() == 0 && root.getContentDescription() != null
                && root.getContentDescription().toString().startsWith("Calendar")) { // "Calendar" or "Calendar, 3 New"
            assertEquals("",((TextView)root).getText().toString());
            return (TextView)root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)root;
            for (int i=0; i<group.getChildCount(); i++) {
                TextView found = mark(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Owner note 4: Home's top bar with the Calendar tab after Shows, and without it once hidden in Settings › Tabs. */
    @Test public void calendarTabInHomesBar() throws Exception {
        Settings.INSTANCE.setTabShown(app,"services",true);
        var home = Robolectric.buildActivity(MainActivity.class).get();
        org.robolectric.util.ReflectionHelpers.setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        for (boolean shown : new boolean[]{true,false}) {
            Settings.INSTANCE.setTabShown(app,"calendar",shown);
            View header = org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"header");
            header.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(152,View.MeasureSpec.EXACTLY));
            header.layout(0,0,1920,152);
            TextView calendar = mark(header), shows = text(header,"Shows"), services = text(header,"Services");
            assertEquals(shown ? View.VISIBLE : View.GONE,calendar.getVisibility());
            if (shown) {
                // Owner 2026-12-15: the mark in the word's place, as wide as the magnifier, as tall as the names, same gaps.
                View search = getField(home,"search");
                assertEquals(search.getWidth(),calendar.getWidth());
                assertEquals(shows.getHeight(),calendar.getHeight());
                assertEquals(calendar.getLeft() - shows.getRight(),services.getLeft() - calendar.getRight());
            }
            ViewGroup nav = (ViewGroup)calendar.getParent();
            assertEquals(nav.indexOfChild(shows)+1,nav.indexOfChild(calendar));
            assertEquals(nav.indexOfChild(calendar)+1,nav.indexOfChild(services));
            Bitmap b = Bitmap.createBitmap(1920,152,Bitmap.Config.ARGB_8888);
            new Canvas(b).drawColor(0xFF000000);
            header.draw(new Canvas(b));
            String dir = System.getProperty("voiceFrames");
            if (dir != null) try (FileOutputStream out = new FileOutputStream(new File(dir,"tab-bar-"+(shown ? "with" : "without")+".png"))) {
                b.compress(Bitmap.CompressFormat.PNG,100,out);
            }
        }
    }

    /**
     * The Notify Me count (unread films + episode notices) moved from the Calendar tab to the bell (Notification Center,
     * notifcenter-20261217): Home's and the Calendar page's bars both carry it; the Calendar tab is the plain icon again.
     */
    @Test public void notifyCountOnTheBell() throws Exception {
        Settings.INSTANCE.setTabShown(app,"services",true);
        var home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        View header = callInstanceMethod(home,"header");
        long now = System.currentTimeMillis();
        var films = new java.util.ArrayList<NotifyFilm>();
        for (int i = 1; i <= 2; i++) films.add(new NotifyFilm("tt"+i,"Movie "+i,now,"2026",null,null,null,now,now,now,true,true,"4K","4K"));
        var episode = new EpisodeNotice(new TvEpisode("tt9",9,"Show",null,1,1,null,today),now,true,false);
        var store = NotifyMe.INSTANCE.store(home,NotifyListKt.NOTIFY_KEY + "@1");
        assertTrue(store.write(new NotifyList(films,now,0,0,java.util.Map.of(),java.util.List.of(episode))));
        NotifyList list = callInstanceMethod(home,"readNotify");
        String dir = System.getProperty("voiceFrames");
        Bell homeBell = getField(home,"bell");
        for (int count : new int[]{3,0}) {
            if (count == 0) {
                NotifyLog.INSTANCE.seen(store, NotifyLog.INSTANCE.panelIds(NotifyLog.INSTANCE.rows(store))); // read in the center (owner 2026-12-17: its own state)
                callInstanceMethod(home,"readNotify");
            }
            header.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(152,View.MeasureSpec.EXACTLY));
            header.layout(0,0,1920,152);
            Bitmap b = Bitmap.createBitmap(1920,152,Bitmap.Config.ARGB_8888);
            new Canvas(b).drawColor(0xFF000000);
            header.draw(new Canvas(b));
            if (dir != null) try (FileOutputStream out = new FileOutputStream(new File(dir,"badge-home-"+count+".png"))) {
                b.compress(Bitmap.CompressFormat.PNG,100,out);
            }
            TextView badge = getField(homeBell,"badge"), calendar = mark(header), lists = text(header,"My Lists");
            assertEquals(count > 0 ? View.VISIBLE : View.INVISIBLE,badge.getVisibility());
            assertNull(lists.getContentDescription());
            assertEquals(0,((android.widget.LinearLayout.LayoutParams)lists.getLayoutParams()).getMarginEnd());
            assertEquals("Calendar",calendar.getContentDescription());
            assertEquals(0,((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
            if (count > 0) {
                assertEquals(3,list.getUnread()); // two ready films and an episode notice
                assertEquals(3,NotifyLog.INSTANCE.unread(store)); // three rows
                assertEquals("3",badge.getText().toString());
                assertEquals("Notifications, 3 New",homeBell.getView().getContentDescription());
                View bell = homeBell.getView();
                assertEquals(bell.getLeft() + 46,(int)badge.getX()); // the bell's top corner: 23 dp in, 2 dp up
                assertEquals(bell.getTop() - 4,(int)badge.getY());
            } else assertEquals("Notifications",homeBell.getView().getContentDescription());
        }
        // The Calendar page's own bar: the bell and its count, read on open and again on every return.
        seed(new ReleaseWindow(today,false,null),new JSONArray().put(new JSONObject().put("id",1).put("adult",false).put("title","Arrival")
            .put("poster_path","/arrival").put("original_language","en").put("popularity",10).put("release_date",today.toString())));
        var shared = NotifyMe.INSTANCE.store(home,Settings.INSTANCE.profileKey(app,NotifyListKt.NOTIFY_KEY)); // the active profile's, as the bar reads it
        assertTrue(shared.write(new NotifyList(films,now,0,0,java.util.Map.of(),java.util.List.of(episode))));
        var cards = new java.util.ArrayList<NotifyFilm>(films);
        cards.add(episode.card());
        assertTrue(NotifyLog.INSTANCE.writeStock(shared,cards)); // the center's history: three unread rows
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true)).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading"));
        View root = activity.getWindow().getDecorView();
        frame(root,"badge-calendar-3");
        Bell bell = getField(activity,"bell");
        TextView badge = getField(bell,"badge"), calendar = getField(activity,"calendarName");
        assertSame(calendar,root.findFocus());
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertEquals("3",badge.getText().toString());
        assertEquals(1620,bell.getView().getLeft());
        assertEquals("Calendar",calendar.getContentDescription().toString());
        // The bell opens the center over Calendar: the bar stays, the page doesn't move (Fable review MUST 1).
        View bar = getField(activity,"bar"), art = getField(activity,"art");
        float lowered = art.getTranslationY();
        bell.getView().requestFocus();
        bell.getView().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        NotifyCenter center = getField(activity,"center");
        assertTrue(center.getOpen());
        assertEquals(View.VISIBLE,bar.getVisibility());
        assertTrue(bell.getView().isShown());
        assertEquals(lowered,art.getTranslationY(),0f);
        activity.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_BACK));
        activity.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,android.view.KeyEvent.KEYCODE_BACK));
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertSame(bell.getView(),root.findFocus());
        assertEquals(View.VISIBLE,bar.getVisibility());
        calendar.requestFocus();
        // Calendar → Notify Me → two rows read in the center elsewhere → Back: the bar reads the history again.
        NotifyLog.INSTANCE.seen(shared,java.util.Set.of("tt2",episode.getEpisode().getKey()));
        controller.pause().stop().restart().start().resume();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertEquals("1",badge.getText().toString());
        assertNull(activity.getIntent().getStringExtra("notifyBadge")); // nothing passed on any more
        NotifyLog.INSTANCE.seen(shared, NotifyLog.INSTANCE.panelIds(NotifyLog.INSTANCE.rows(shared)));
        controller.pause().stop().restart().start().resume();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals(0,((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
        // A first notice arriving mid-glide: the bell's circle shows at once; nothing in the bar moves (it has no gap any more).
        SearchPill pill = getField(activity,"barPill");
        android.view.ViewGroup nav = (android.view.ViewGroup)calendar.getParent();
        View other = nav.getChildAt(0) == calendar ? nav.getChildAt(1) : nav.getChildAt(0);
        pill.moveTo(other,true);
        assertTrue(pill.getLandsIn() > 0);
        int[] before = new int[2];
        other.getLocationInWindow(before);
        NotifyLog.INSTANCE.add(shared,films.subList(0,1));
        activity.notifyChanged$app();
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertEquals("1",badge.getText().toString());
        root.measure(View.MeasureSpec.makeMeasureSpec(root.getWidth(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(root.getHeight(),View.MeasureSpec.EXACTLY));
        root.layout(0,0,root.getWidth(),root.getHeight());
        int[] still = new int[2];
        other.getLocationInWindow(still);
        assertArrayEquals(before,still); // nothing moved under the gliding pill
        assertEquals(0,((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
    }

    /** Owner note 4: the calendar inside its tab: the bar on top, Up from the pills to Calendar, Down back, Back up then out. */
    @Test public void calendarInsideItsTab() throws Exception {
        seed(new ReleaseWindow(today,false,null),new JSONArray().put(new JSONObject().put("id",1).put("adult",false).put("title","Arrival")
            .put("poster_path","/arrival").put("original_language","en").put("popularity",10).put("release_date",today.toString())));
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true)).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        TextView calendar = getField(activity,"calendarName");
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(calendar,root.findFocus()); // arrived from the bar: the remote stays on Calendar
        assertSame(calendar,mark(root));
        assertEquals(((View)getField(activity,"magnifier")).getWidth(),calendar.getWidth());
        assertNotNull(text(root,"Movies"));
        // The bar over the page while it has the remote: the art, its words and the rows 96 px lower,
        // the status hidden, the pills where they are; all back at once when Down leaves it.
        assertEquals(View.VISIBLE,((View)getField(activity,"bar")).getVisibility());
        assertEquals(View.INVISIBLE,((View)getField(activity,"range")).getVisibility());
        for (String lowered : new String[]{"art","name","plot","agenda"}) assertEquals(lowered,96f,((View)getField(activity,lowered)).getTranslationY(),0.01f);
        for (String pill : new String[]{"switch","week","blur"}) assertEquals(pill,0f,((View)((View)getField(activity,pill)).getParent()).getTranslationY() + ((View)getField(activity,pill)).getTranslationY(),0.01f);
        frame(root,"tab-calendar");
        key(KeyEvent.KEYCODE_DPAD_DOWN); // straight to the poster
        assertTrue(root.findFocus() instanceof MediaCardView);
        assertEquals(View.INVISIBLE,((View)getField(activity,"bar")).getVisibility());
        assertEquals(View.VISIBLE,((View)getField(activity,"range")).getVisibility());
        for (String lowered : new String[]{"art","name","plot","agenda"}) assertEquals(lowered,0f,((View)getField(activity,lowered)).getTranslationY(),0.01f);
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first line: the week before read (no films), and on to the tab bar
        await(() -> calendar.isFocused());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Filters, the top line: Up from it the tab bar
        assertSame(getField(activity,"filter"),root.findFocus());
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertSame(calendar,root.findFocus());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(root.findFocus() instanceof MediaCardView);
        key(KeyEvent.KEYCODE_BACK);
        assertSame(calendar,root.findFocus());
        assertEquals(View.VISIBLE,((View)getField(activity,"bar")).getVisibility());
        assertFalse(activity.isFinishing());
        // Another name: its page opens on Home, with no screen change (resting on it does too, once the window has focus).
        text((View)getField(activity,"bar"),"Movies").performClick(); // the bar's, not the switch's
        android.content.Intent next = shadowOf(activity).getNextStartedActivity();
        assertEquals("Movies",next.getStringExtra("page"));
        assertTrue(activity.isFinishing());
    }

    private ReleasesActivity calendarTab(android.content.Intent intent) throws Exception {
        seed(new ReleaseWindow(today,false,null),new JSONArray().put(new JSONObject().put("id",1).put("adult",false).put("title","Arrival")
            .put("poster_path","/arrival").put("original_language","en").put("popularity",10).put("release_date",today.toString())));
        controller = Robolectric.buildActivity(ReleasesActivity.class,intent.putExtra("tab",true)).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading"));
        return activity;
    }

    /** Recheck5 Neon: Search from the Calendar tab comes back to it, and choosing Calendar there stacks no second one. */
    @Test public void searchFromCalendarComesBackToIt() throws Exception {
        calendarTab(new android.content.Intent());
        View root = activity.getWindow().getDecorView();
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(root.findFocus() instanceof MediaCardView);
        ((View)getField(activity,"magnifier")).performClick();
        android.content.Intent next = shadowOf(activity).getNextStartedActivity();
        assertEquals(SearchActivity.class.getName(),next.getComponent().getClassName());
        assertTrue(next.getBooleanExtra("calendar",false));
        assertFalse(next.hasExtra("aiSearch"));
        assertFalse(activity.isFinishing()); // under Search, for Back
        controller.pause();
        SearchActivity search = Robolectric.buildActivity(SearchActivity.class,next).setup().get();
        SearchPillKt.openTab(search,"calendar");
        assertTrue(search.isFinishing());
        assertNull(shadowOf(search).getNextStartedActivity()); // no second Calendar
        controller.resume();
        assertSame(getField(activity,"calendarName"),root.findFocus()); // back on Calendar, as Back from Search leaves it
    }

    @Test public void moviesLeftLandsOnHomeThenSearchInCalendar() throws Exception {
        calendarTab(new android.content.Intent());
        View movies = text(getField(activity,"bar"),"Movies");
        View home = text(getField(activity,"bar"),"Home");
        assertSame(home, movies.focusSearch(View.FOCUS_LEFT));
        assertSame(getField(activity,"magnifier"), home.focusSearch(View.FOCUS_LEFT));
    }

    /** Recheck6 visual follow-up: names built again while the remote is in the grid: the pill rests on the new Calendar. */
    @Test public void rebuiltNamesMoveThePill() throws Exception {
        calendarTab(new android.content.Intent());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        TextView old = getField(activity,"calendarName");
        Settings.INSTANCE.setTabShown(app,"discover",true); // a tab added in Settings: the centred names shift
        controller.pause().resume();
        TextView now = getField(activity,"calendarName");
        assertNotSame(old,now);
        View root = activity.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
        root.layout(0,0,1920,1080);
        shadowOf(Looper.getMainLooper()).idle();
        assertSame(now,getField(getField(activity,"barPill"),"on"));
        assertFalse((boolean)getField(activity,"renamed"));
    }

    private MainActivity movies() throws Exception {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        setField(home,"page",getStaticField(Class.forName("dev.alder.MainActivity$Page"),"MOVIES"));
        callInstanceMethod(home,"header");
        setField(home,"scroller",new android.widget.ScrollView(home));
        setField(home,"content",new android.widget.LinearLayout(home));
        setField(home,"nextRowHint",new TextView(home));
        return home;
    }

    @Test public void moviesBuildsPostersAndCountsBeforeFirstFocus() throws Exception {
        var home = movies();
        JSONArray films = new JSONArray();
        for (int i = 1; i <= 15; i++) films.put(new JSONObject().put("id",i).put("adult",false).put("title","Movie "+i)
            .put("release_date",today).put("poster_path","/poster").put("original_language","en").put("popularity",i == 15 ? 9 : 10));
        seed(new ReleaseWindow(today,false,null),films);
        setField(home,"resumedNow",true);
        setField(home,"catalogsPending",true);
        Object row = callInstanceMethod(home,"calendarRow");
        java.util.List<View> cards = callInstanceMethod(row,"getCards");
        TextView count = getField(row,"calendarCount");
        assertEquals(1,cards.size());
        // The hero may still refer to the tile after focus leaves. Re-running showHero would cancel its pending task.
        setField(home,"heroItem",getField(cards.get(0),"payload"));
        Runnable pending = () -> {};
        setField(home,"heroTask",pending);
        callInstanceMethod(home,"openingSettled",org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class,false));
        await(() -> "14 This Week".contentEquals(count.getText()));
        assertEquals(13,cards.size()); // Calendar tile + 12 posters, count covers the whole week
        assertTrue(cards.get(1).getContentDescription().toString().startsWith("Movie "));
        assertFalse(cards.get(0).hasFocus());
        assertFalse((boolean)getField(home,"touched"));
        assertSame(pending,getField(home,"heroTask"));
        assertSame(getField(cards.get(0),"payload"),callInstanceMethod(row,"getLanding"));
        setField(home,"touched",true);
        callInstanceMethod(row,"fetchMore");
        assertFalse((boolean)getField(row,"fetching"));
        assertTrue(cards.get(0).performClick());
        assertEquals(ReleasesActivity.class.getName(),shadowOf(home).getNextStartedActivity().getComponent().getClassName());
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        // Upcoming's count is known once all its weeks are read (calr2): then the panel opens on it at once.
        await(() -> !(boolean)getField(activity,"loading") && callInstanceMethod(activity,"getKnown") != null);
        assertEquals(14,(int)(Integer)callInstanceMethod(activity,"getKnown"));
        ((TextView)getField(activity,"filter")).performClick();
        View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertNotNull(text(popup,"Show 14 Movies"));
        seed(new ReleaseWindow(today,false,null),films,new ReleaseFilters(false,false,0,false,true,false,false));
        ((View)text(popup,"Popular Movies Only").getParent()).performClick();
        ((View)text(popup,"Show ").getParent()).performClick();
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getMovies().size() == 15
            && callInstanceMethod(activity,"getKnown") != null);
        assertEquals(15,(int)(Integer)callInstanceMethod(activity,"getKnown"));
        ((TextView)getField(activity,"filter")).performClick();
        assertNotNull(text(ShadowDialog.getLatestDialog().getWindow().getDecorView(),"Show 15 Movies"));
        ShadowDialog.getLatestDialog().dismiss();
    }

    @Test public void releaseCaptionsFollowLocaleChanges() {
        LocalDate date = LocalDate.of(2026,12,15);
        assertEquals("Dec 15",ReleasesActivityKt.releaseDate(date,"MMMd"));
        assertEquals("Tue, Dec 15",ReleasesActivityKt.releaseDate(date,"EMMMd"));
        try {
            java.util.Locale.setDefault(java.util.Locale.FRANCE);
            assertNotEquals("Dec 15",ReleasesActivityKt.releaseDate(date,"MMMd"));
        } finally {
            java.util.Locale.setDefault(java.util.Locale.US);
        }
        assertEquals("Dec 15",ReleasesActivityKt.releaseDate(date,"MMMd"));
    }

    /** Recheck6 must-fix 2: Home's week count asked while it's behind Calendar waits for Home to be back. */
    @Test public void homeCountsTheWeekOnlyOnScreen() throws Exception {
        var home = movies();
        Object row = callInstanceMethod(home,"calendarRow");
        TextView count = new TextView(home);
        ReleasePage week = new ReleasePage(java.util.List.of(),2,1,false,false,null,false); // the whole week, 0 films
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(row,"countWeek",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(TextView.class,count),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(ReleasePage.class,week));
        assertFalse((boolean)getField(row,"counting")); // Home paused: nothing started
        assertSame(count,getField(row,"uncounted"));
        // The preview counts by popularity even with browse filtering off and Calendar set to Show.
        app.getSharedPreferences("settings",0).edit().putInt(Settings.INSTANCE.profileKey(app,"foreignVotes"),0).commit();
        new ReleaseFilters(true,false,0,false,true,false,true).save(app);
        JSONArray films = new JSONArray();
        for (int i = 0; i < 2; i++) films.put(new JSONObject().put("id",i+1).put("adult",false).put("title","Upcoming "+i)
            .put("release_date",today).put("poster_path","/poster").put("original_language","ko").put("popularity",24+i));
        seed(new ReleaseWindow(today,false,null), films);
        org.robolectric.util.ReflectionHelpers.setField(home,"resumedNow",true);
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(row,"retryCount"); // back on screen
        assertTrue((boolean)getField(row,"counting")); // started now
        await(() -> !(boolean)getField(row,"counting")); // finish before the next test measures the shared pool
        assertNull(getField(row,"uncounted"));
        assertEquals("1 This Week",count.getText().toString());
    }

    /** Recheck7 must-fix 2: OK on Calendar's name before its hover opened it: no row of the page under it takes the remote later. */
    @Test public void openingCalendarDropsThePendingJump() throws Exception {
        var homeController = Robolectric.buildActivity(MainActivity.class);
        var home = homeController.get();
        org.robolectric.util.ReflectionHelpers.setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        View header = org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"header");
        android.widget.LinearLayout box = new android.widget.LinearLayout(home);
        box.addView(header,new android.widget.LinearLayout.LayoutParams(-1,152));
        home.setContentView(box);
        homeController.visible();
        org.robolectric.util.ReflectionHelpers.setField(home,"jump",true);
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"openCalendar");
        assertFalse((boolean)getField(home,"jump"));
        assertEquals(ReleasesActivity.class.getName(),shadowOf(home).getNextStartedActivity().getComponent().getClassName());
    }

    /** Recheck5 must-fix 5: Settings › Tabs hid Calendar while it was open: back to it, it goes, opening nothing else. */
    @Test public void hidingCalendarInSettingsClosesIt() throws Exception {
        calendarTab(new android.content.Intent());
        controller.pause();
        Settings.INSTANCE.setTabShown(app,"calendar",false);
        controller.resume();
        assertTrue(activity.isFinishing());
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    /** Recheck5 must-fix 3: a watchlist edited from a poster's menu, with My Watchlists Only, counts the week again. */
    @Test public void aWatchlistEditCountsTheWeekAgain() throws Exception {
        calendarTab(new android.content.Intent());
        org.robolectric.util.ReflectionHelpers.setField(activity,"filters",new ReleaseFilters(true,false,0,true,true,false,false));
        Object counted = new kotlin.Pair<>(new kotlin.Pair<>(getField(activity,"dates"),getField(activity,"filters")),12);
        org.robolectric.util.ReflectionHelpers.setField(activity,"weekTotal",counted);
        int generation = getField(activity,"generation");
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"listsEdited");
        assertNull(getField(activity,"weekTotal"));
        assertEquals(generation + 1,(int)getField(activity,"generation"));
        await(() -> !(boolean)getField(activity,"loading"));
        org.robolectric.util.ReflectionHelpers.setField(activity,"filters",new ReleaseFilters());
        org.robolectric.util.ReflectionHelpers.setField(activity,"weekTotal",counted);
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(activity,"listsEdited"); // without the filter, nothing changes
        assertSame(counted,getField(activity,"weekTotal"));
    }

    /** The day numbers show whole: digits end on the baseline, which must lie inside the number's box and the head's. */
    @Test public void dayNumbersKeepTheirFeetAtLargeText() throws Exception {
        launch(115);
        android.view.ViewGroup agenda = getField(activity,"agenda");
        int heads = 0;
        for (int i = 0; i < agenda.getChildCount(); i++) {
            if (!(agenda.getChildAt(i) instanceof android.widget.LinearLayout) || ((android.widget.LinearLayout) agenda.getChildAt(i)).getChildCount() != 4) continue;
            android.widget.LinearLayout head = (android.widget.LinearLayout) agenda.getChildAt(i);
            TextView number = (TextView) head.getChildAt(1);
            assertTrue(number.getBaseline() + " in " + number.getHeight(), number.getBaseline() <= number.getHeight());
            assertTrue(number.getTop() + number.getBaseline() <= head.getHeight());
            heads++;
        }
        assertTrue(heads > 0);
    }

    @Test public void savedCountFits100() throws Exception { savedCountFits(100); }
    @Test public void savedCountFits115() throws Exception { savedCountFits(115); }

    private void savedCountFits(int scale) throws Exception {
        launch(scale);
        for (int i=0; i<3; i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
        long now = System.currentTimeMillis();
        var films = new java.util.ArrayList<NotifyFilm>();
        for (int i = 1; i <= 12; i++) {
            films.add(new NotifyFilm("tt100"+i,"Fixture "+i,now,null,null,null,null,now,now,0,false,false,null,null));
        }
        var store = NotifyMe.INSTANCE.store(activity,"showing:Releases:notify@1");
        assertTrue(store.write(new NotifyList(films,now,0,0,java.util.Map.of())));
        activity.notifyChanged$app();
        View root = activity.getWindow().getDecorView();
        frame(root,"notify-12-"+scale);
        // Design B: the pills are as wide as their words; no Notify Me pill (owner 2026-12-16: only on the title page).
        assertEquals(2,((android.view.ViewGroup)((View)getField(activity,"filter")).getParent()).getChildCount());
        for (String name : new String[]{"week","filter"}) {
            TextView pill = getField(activity,name);
            assertEquals(1,pill.getLineCount());
            assertEquals(0,pill.getLayout().getEllipsisCount(0));
            int room = pill.getWidth() - pill.getCompoundPaddingLeft() - pill.getCompoundPaddingRight();
            assertTrue(name, pill.getLayout().getLineWidth(0) <= room + 1);
        }
    }

    @Test public void notificationPosterUpdatesInPlace() throws Exception {
        launch(100);
        View root = activity.getWindow().getDecorView();
        MediaCardView card = (MediaCardView) root.findFocus();
        ReleaseMovie movie = (ReleaseMovie) card.getPayload();
        String alias = movie.getMeta().getId();
        assertFalse(NotifyMe.INSTANCE.isSet(alias));
        long now = System.currentTimeMillis();
        var store = NotifyMe.INSTANCE.store(activity,"showing:Releases:notify@1");
        var film = new NotifyFilm("tt101","Fixture",now,null,null,alias,null,now,now,0,false,false,null,null);
        assertTrue(store.write(new NotifyList(java.util.List.of(film),now,0,0,java.util.Map.of())));
        activity.notifyChanged$app();
        assertTrue(NotifyMe.INSTANCE.isSet(alias));
        View bell = card.findViewWithTag("bellBadge");
        assertNotNull(bell);
        controller.pause().resume();
        assertSame(card,root.findFocus());
        assertSame(bell,card.findViewWithTag("bellBadge"));
        assertTrue(store.write(new NotifyList()));
        activity.notifyChanged$app();
        assertTrue(card.findViewWithTag("bellBadge") == null || card.findViewWithTag("bellBadge").getVisibility() != View.VISIBLE);
    }

    /** Review (fix 2, now the hold menu's): a film saved by its TMDB id before the IMDb one was known reads Stop Notifying and that entry goes. */
    @Test public void holdMenuStopsTheEntrySavedByItsTmdbId() throws Exception {
        launch(100);
        View root = activity.getWindow().getDecorView();
        ReleaseMovie movie = (ReleaseMovie) ((MediaCardView) root.findFocus()).getPayload();
        String alias = movie.getMeta().getId();
        long now = System.currentTimeMillis();
        var store = NotifyMe.INSTANCE.store(activity,"showing:Releases:notify@1");
        assertTrue(store.write(new NotifyList(java.util.List.of(new NotifyFilm(alias,"Fixture",now,null,null,null,null,0,0,0,false,false,null,null)),now,0,0,java.util.Map.of())));
        var title = new WatchTitle("tt555","movie","Fixture",null,null,null,null,java.util.List.of(),null,null,null,null); // resolved after the alert was saved
        activity.holdMenu$app(title,null,alias,() -> kotlin.Unit.INSTANCE,null);
        Dialog menu = ShadowDialog.getLatestDialog();
        View popup = menu.getWindow().getDecorView();
        assertNull(text(popup,"Notify Me"));
        View stop = text(popup,"Stop Notifying");
        (stop.isClickable() ? stop : (View)stop.getParent()).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(store.getList().getFilms().isEmpty()); // the same entry removed, never a second one added
    }

    /** Review (fix 2): Back from a single date brings the week's pages back as they were, not page 1 read again. */
    @Test public void singleDateBackKeepsThePages() throws Exception {
        launch(100);
        Object week = getField(activity,"page");
        String day = callInstanceMethod(activity,"dayLabel",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(LocalDate.class,today.plusDays(1)));
        View pick = text(openDates(),day);
        (pick.isClickable() ? pick : (View)pick.getParent()).performClick();
        await(() -> !(boolean)getField(activity,"loading") && getField(activity,"page") != week);
        key(KeyEvent.KEYCODE_BACK);
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(week,getField(activity,"page"));
    }

    /**
     * Review (fix 3): today's film selected, tomorrow alone, then midnight moves the week on before Back. The film's row is
     * gone: Back lands on the nearest date, never a missing row; and a resume drops the week kept for Back.
     */
    @Test public void singleDateBackAfterMidnight() throws Exception {
        launch(100);
        View root = activity.getWindow().getDecorView();
        assertEquals(today,((ReleaseMovie)((MediaCardView)root.findFocus()).getPayload()).getDay());
        pickDay(today.plusDays(1));
        assertNotNull(getField(activity,"previousPage"));
        setField(activity,"dates",new ReleaseWindow(today.plusDays(1),false,today.plusDays(2))); // the week as after midnight
        key(KeyEvent.KEYCODE_BACK);
        await(() -> !(boolean)getField(activity,"loading") && root.findFocus() instanceof MediaCardView);
        assertEquals(today.plusDays(1),((ReleaseMovie)((MediaCardView)root.findFocus()).getPayload()).getDay());
        pickDay(today.plusDays(2));
        controller.pause().resume(); // a new day, or a list edited meanwhile: the kept week is no longer the week
        assertNull(getField(activity,"previousPage"));
    }

    private void pickDay(LocalDate pick) throws Exception {
        String day = callInstanceMethod(activity,"dayLabel",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(LocalDate.class,pick));
        View option = text(openDates(),day);
        (option.isClickable() ? option : (View)option.getParent()).performClick();
        await(() -> !(boolean)getField(activity,"loading"));
    }

    private void scene(int scale) throws Exception {
        launch(scale);
        key(KeyEvent.KEYCODE_DPAD_DOWN); // Date Spans: Saturday's first starts line two, under today's
        View root = activity.getWindow().getDecorView();
        assertTrue(activity.getWindow().getDecorView().findFocus().getContentDescription().toString().contains("Dune: Part Two"));
        assertEquals(148,activity.getWindow().getDecorView().findFocus().getWidth());
        frame(root,"page-"+scale);
        // Design B: the page's glow is the menu brown, from the top left, with no wash.
        Bitmap shot = Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(shot));
        int glow = shot.getPixel(root.getWidth() * 20 / 1920, root.getHeight() * 540 / 1080);
        assertTrue(Integer.toHexString(glow), android.graphics.Color.red(glow) > 12 && android.graphics.Color.red(glow) > android.graphics.Color.blue(glow));
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        View second = activity.getWindow().getDecorView().findFocus();
        assertTrue(second.getContentDescription().toString().contains("future"));
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(second,activity.getWindow().getDecorView().findFocus());
        for (int i=0; i<3; i++) key(KeyEvent.KEYCODE_DPAD_UP); // up the lines; above the first (the week before read), no tab bar: stays
        await(() -> !(boolean)getField(activity,"loading"));
        assertTrue(activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
        String left = activity.getWindow().getDecorView().findFocus().getContentDescription().toString().split(",")[0];
        View filter = getField(activity,"filter");
        filter.requestFocus();
        assertTrue(((TextView)filter).getText().toString().startsWith("Filters"));
        filter.performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        View popup = dialog.getWindow().getDecorView();
        frame(popup,"filters-"+scale);
        screen(root,dialog,"cal2-"+scale);
        assertNotNull(text(popup,"Release Type"));
        assertSame(text(popup,"Dates").getParent(),dialog.getCurrentFocus()); // design B: the panel opens on Dates
        assertNull(text(popup,"Only Days with Releases")); // owner, calr2 addendum 1
        // Design B: the draft is what's showing, so the count is known.
        assertNotNull(text(popup,"Show 12 Movies"));
        for (String gone : new String[]{"Sort","Original Language","Length","Clear"}) assertNull(gone,text(popup,gone));
        int[] location = new int[2];
        TextView show = text(popup,"Show ");
        show.getLocationInWindow(location);
        assertTrue("Apply fully visible", location[1] + show.getHeight() <= popup.getHeight());
        ((View)text(popup,"Release Type").getParent()).performClick();
        assertNotNull(text(popup,"Theatrical")); // between B's drawn chevrons
        assertNotNull(text(popup,"Show Movies")); // a changed draft's count isn't known
        dialog.cancel();
        assertSame(filter,activity.getWindow().getDecorView().findFocus());
        assertEquals("Filters",((TextView)filter).getText().toString()); // owner: the default shows no word (the chevron is drawn)
        filter.performClick();
        popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        View foreign = (View)text(popup,"Lesser-Known Foreign Films").getParent();
        assertNotNull(text(foreign,"Hide"));
        foreign.performClick();
        assertNotNull(text(foreign,"Show"));
        assertFalse(ReleaseFilters.Companion.read(activity).getForeign()); // still a draft
        ((View)text(popup,"Popular Movies Only").getParent()).performClick();
        assertNotNull(text(popup,"Off"));
        ((View)text(popup,"Show ").getParent()).performClick();
        await(() -> activity.getWindow().getDecorView().findFocus() instanceof MediaCardView);
        assertFalse(ReleaseFilters.Companion.read(activity).getPopular());
        assertTrue(ReleaseFilters.Companion.read(activity).getForeign());
        assertEquals(300, Settings.INSTANCE.foreignVotes(activity));
        app.getSharedPreferences("settings",0).edit().putInt(Settings.INSTANCE.profileKey(app,"foreignVotes"),1000).commit();
        assertTrue(ReleaseFilters.Companion.read(activity).getForeign());
        assertTrue(activity.getWindow().getDecorView().findFocus().getContentDescription().toString().startsWith(left)); // the film the remote left for Filters
        // Upcoming (calr2 addendum 4): OK on the pill opens the Dates menu, Upcoming first; no week stepping. Next Week (no films
        // for a year from it): No Releases, the remote kept on the pill.
        TextView week = getField(activity,"week");
        assertEquals("Upcoming",week.getText().toString());
        week.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // Right: the poster selected, never a week on
        assertTrue(root.findFocus() instanceof MediaCardView);
        week.requestFocus();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        View menu = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertNotNull(text(menu,"Upcoming"));
        assertNull(text(menu,"Previous Week")); // Upcoming starts today
        pick(menu,"Next Week");
        await(() -> !(boolean)getField(activity,"loading") && text(root,"No Releases") != null);
        assertSame(week,root.findFocus()); // the pick's control keeps the remote
        assertEquals(today.plusDays(7).format(java.time.format.DateTimeFormatter.ofPattern("MMM d")),week.getText().toString());
        assertEquals("",((TextView)getField(activity,"plot")).getText().toString()); // B: the note is in Filters only
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // no posters, no empty-week pill (Movies): Right from Upcoming goes to Filters
        assertSame(filter,root.findFocus());
    }

    private void pick(View menu, String row) {
        View option = text(menu,row);
        (option.isClickable() ? option : (View)option.getParent()).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void calendarAndDraft() throws Exception { scene(100); }
    @Test public void largeCalendarAndDraft() throws Exception { scene(115); }

    // (Week stepping and its tests went with calr2 addendum 4: OK on the week pill opens the Dates menu.)

    private ThreadPoolExecutor calendarPool() throws Exception {
        java.lang.reflect.Field calls = Releases.class.getDeclaredField("calls");
        calls.setAccessible(true);
        return (ThreadPoolExecutor)calls.get(null);
    }

    @Test public void filteredPagesAndCap() throws Exception {
        assertEquals("Film 4",pastEmptyBlocks(4));
    }

    /**
     * Review: pages 1–6 miss and page 7 matches. Fix 1 (review, empty batches): Upcoming reads on through the week by itself,
     * never stopping at No Matches for a Later Results pick; the pages are one block (no Previous Results), all read.
     */
    @Test public void laterResultsReachAMatchPastTwoEmptyBlocks() throws Exception {
        assertEquals("Film 7",pastEmptyBlocks(7));
        await(() -> !(boolean)getField(activity,"loading"));
        assertEquals(1,(int)getField(activity,"block"));
        View menu = openDates();
        assertNull(text(menu,"Previous Results"));
        assertNull(text(menu,"Later Results")); // pages 8–9 read under the remote
    }

    /**
     * Upcoming (calr2 addendum 4): three dates from pages 1–3, more pages to come. The remote near the last line, pages 4–6 come
     * in on their own: page 4's film on a fourth date, the remote kept on its poster, never No Matches.
     */
    @Test public void theNextPagesComeOnTheirOwn() throws Exception {
        threeDatesThenMore(true);
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        View first = root.findFocus();
        assertTrue(first.getContentDescription().toString().startsWith("Film 1a"));
        assertNotNull(card(root,"Film 4a"));
        assertFalse(((ReleasePage)getField(activity,"page")).getMore()); // the week read to its end
        assertNull(text(root,"No Matches"));
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT); // one line: Wednesday to Saturday
        assertTrue(root.findFocus().getContentDescription().toString().startsWith("Film 4a"));
    }

    /** Review (fix 5): a read under way, then Left to Filters before the answer lands: the remote stays on the pill. */
    @Test public void aMergeLeavesThePillItWasLeftFor() throws Exception { leaveForThePill(false); }

    /** Review (fix 6): the same after Dates › Next Week from the week pill, whose pick asked for the remote and kept it there. */
    @Test public void aMergeAfterNextWeekLeavesThePill() throws Exception { leaveForThePill(true); }

    private void leaveForThePill(boolean nextWeek) throws Exception {
        threeDatesThenMore(false);
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        if (nextWeek) {
            View week = (View)getField(activity,"week");
            assertTrue(week.requestFocus()); // Hold OK on This Week
            View next = text(openDates(),"Next Week");
            (next.isClickable() ? next : (View)next.getParent()).performClick();
            await(() -> !(boolean)getField(activity,"loading") && ((ReleaseWindow)getField(activity,"dates")).getStart().isAfter(today));
            assertSame(week,root.findFocus());
            key(KeyEvent.KEYCODE_DPAD_RIGHT); // Right: the week's first poster
            assertTrue(root.findFocus() instanceof MediaCardView);
        }
        await(() -> !(boolean)getField(activity,"loading"));
        // Up above the first line (the week before asked) and Left at once, before the main thread hears back: the answer is
        // late for the poster, and the remote stays on Filters.
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP));
        assertTrue((boolean)getField(activity,"loading"));
        View filter = (View)getField(activity,"filter");
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_LEFT)); // the line's first poster: Filters, the read still out
        assertTrue((boolean)getField(activity,"loading"));
        assertSame(filter,root.findFocus());
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(filter,root.findFocus());
        assertNull(card(root,"Film 4a")); // pages 4–6 had none
    }

    /**
     * TV freeze (after fix 6): a read that adds nothing (the week before, on Up). Every poster stays the view it was, at its size
     * (no rebuild under the remote).
     */
    @Test public void anEmptyLastMergeKeepsEveryRow() throws Exception {
        threeDatesThenMore(false);
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        assertFalse(((ReleasePage)getField(activity,"page")).getMore()); // pages 4–6 read on their own, no match
        View a = card(root,"Film 1a"), b = card(root,"Film 1b");
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        View last = root.findFocus();
        int size = last.getWidth();
        key(KeyEvent.KEYCODE_DPAD_UP); // the week before: no films
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(last,root.findFocus());
        assertSame(a,card(root,"Film 1a"));
        assertSame(b,card(root,"Film 1b"));
        assertEquals(size,last.getWidth());
    }

    /**
     * Rule 7 and the week before (calr2 addendum 4): Up from the top line reads the 7 days before; its films come in above, the
     * posters and heads shown stay the same views (re-placed, at their size), the remote goes up into the new line, and nothing
     * makes a new Inter cut.
     */
    @Test public void theWeekBeforeKeepsTheViewsShown() throws Exception {
        ReleaseWindow before = new ReleaseWindow(today.minusDays(7),false,null);
        seed(before,new JSONArray().put(new JSONObject().put("id",90).put("adult",false).put("title","Film Earlier")
            .put("poster_path","/poster").put("original_language","en").put("popularity",10).put("release_date",today.minusDays(2).toString())));
        threeDatesThenMore(false);
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        View first = card(root,"Film 1a"), second = card(root,"Film 1b");
        int size = first.getWidth();
        java.util.Map<?,?> made = getStaticField(Class.forName("dev.alder.ReleasesActivityKt"),"interCuts");
        int cuts = made.size();
        assertNull(card(root,"Film Earlier")); // not read until Up asks
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> !(boolean)getField(activity,"loading"));
        assertTrue(root.findFocus().getContentDescription().toString().startsWith("Film Earlier")); // up into it
        assertSame(first,card(root,"Film 1a"));
        assertSame(second,card(root,"Film 1b"));
        assertEquals(size,first.getWidth());
        assertEquals(cuts,((java.util.Map<?,?>)getStaticField(Class.forName("dev.alder.ReleasesActivityKt"),"interCuts")).size());
        key(KeyEvent.KEYCODE_DPAD_UP); // once only: above it, no tab bar, stays
        assertTrue(root.findFocus().getContentDescription().toString().startsWith("Film Earlier"));
        assertFalse((boolean)getField(activity,"loading"));
    }

    // Fix 1: the review's MUST-FIX items, each held by a test.

    /** Page [page] of [pages] of [window]'s results; [answer] null: [films]. */
    private void seedPage(ReleaseWindow window, int page, int pages, JSONArray films) throws Exception {
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/movie",new ReleaseFilters().params(window,page)),null,
            new JSONObject().put("total_pages",pages).put("results",films).toString());
    }

    /** A page TMDB answered with nothing usable: the read of it fails (no network asked). */
    private void refuse(ReleaseWindow window, int page) throws Exception {
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/movie",new ReleaseFilters().params(window,page)),null,"{}");
    }

    /** A film on [day]; [match]: Popular Movies Only lets it in. */
    private JSONObject film(int id, String title, LocalDate day, boolean match) throws Exception {
        return new JSONObject().put("id",id).put("adult",false).put("title",title).put("poster_path","/poster")
            .put("original_language","en").put("popularity",match ? 10 : 0).put("release_date",day.toString());
    }

    private JSONArray films(JSONObject... films) { JSONArray a = new JSONArray(); for (JSONObject f : films) a.put(f); return a; }

    /** Whether the page read holds [name]. */
    private boolean has(String name) {
        for (ReleaseMovie m : ((ReleasePage)getField(activity,"page")).getMovies()) if (m.getMeta().getName().equals(name)) return true;
        return false;
    }

    private String focusedName() {
        View v = activity.getWindow().getDecorView().findFocus();
        return v == null || v.getContentDescription() == null ? String.valueOf(v) : v.getContentDescription().toString().split(",")[0];
    }

    private Reach reach() { return getField(activity,"movieReach"); }

    /** This week on four full lines (six films on each of four dates): the remote on the first reads nothing ahead yet. */
    private void fourLines() throws Exception {
        JSONArray all = new JSONArray();
        for (int d = 0; d < 4; d++) for (int i = 0; i < 6; i++) all.put(film(100 + d*10 + i,"Film "+d+(char)('a'+i),today.plusDays(d),true));
        seedPage(new ReleaseWindow(today,false,null),1,1,all);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        toPoster(activity.getWindow().getDecorView());
        await(() -> !(boolean)getField(activity,"loading"));
    }

    private void toLastLine() {
        int[] lines = getField(activity,"lineOf");
        for (int i = 0; i < lines[lines.length - 1]; i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
    }

    /** MUST-FIX 1: Up (the week before), then down into a week of two snapshots: its pages 4–6 are read, never skipped. */
    @Test public void aWeekAfterTheWeekBeforeReadsAllItsPages() throws Exception {
        ReleaseWindow next = new ReleaseWindow(today.plusDays(7),false,null);
        for (int p = 1; p <= 6; p++) seedPage(next,p,6,films(film(200 + p,"Next "+p,next.getStart().plusDays(p % 2),p == 1 || p == 4)));
        fourLines();
        key(KeyEvent.KEYCODE_DPAD_UP); // the week before (no films)
        await(() -> !(boolean)getField(activity,"loading") && reach().getPast());
        toLastLine(); // the next week read on
        await(() -> has("Next 4"));
        assertTrue(has("Next 1"));
    }

    /**
     * Merge .25: rule C (calpop) on a later Upcoming batch (calr2's endless paging): the next week is read with rule C's Discover
     * query (no TV movies, released within the year) and its films kept only at 10 popularity or 50 votes, music alone left out.
     */
    @Test public void aLaterUpcomingWeekKeepsRuleC() throws Exception {
        ReleaseWindow next = new ReleaseWindow(today.plusDays(7),false,null);
        java.util.Map<String,String> query = new ReleaseFilters().params(next,1);
        assertEquals("10770",query.get("without_genres"));
        assertEquals(next.getStart().minusDays(365).toString(),query.get("primary_release_date.gte"));
        LocalDate day = next.getStart().plusDays(1);
        JSONArray films = new JSONArray();
        Object[][] rows = { // title, popularity, votes, genres
            {"Rule C Popular",10,0,new int[]{878}}, {"Rule C Votes",1,50,new int[]{878}}, {"Under Ten",9,49,new int[]{878}},
            {"Music Only",40,500,new int[]{10402,99}}, {"Music Drama",40,500,new int[]{10402,18}}};
        for (int i = 0; i < rows.length; i++) {
            JSONArray genres = new JSONArray();
            for (int g : (int[])rows[i][3]) genres.put(g);
            films.put(new JSONObject().put("id",700 + i).put("adult",false).put("title",rows[i][0]).put("poster_path","/poster")
                .put("original_language","en").put("popularity",rows[i][1]).put("vote_count",rows[i][2]).put("genre_ids",genres)
                .put("release_date",day.toString()));
        }
        seedPage(next,1,1,films);
        fourLines();
        toLastLine(); // the next week read on
        await(() -> !(boolean)getField(activity,"loading") && has("Rule C Popular"));
        assertTrue(has("Rule C Votes"));
        assertTrue(has("Music Drama"));
        assertFalse(has("Under Ten")); // the old 5/25 bar would keep it
        assertFalse(has("Music Only"));
    }

    /**
     * Rule C (calpop), restored after the calr2 merge: an empty Upcoming at the US At Home defaults says No Matches (rule C
     * may have left films out), never No Releases; Popular Movies Only off keeps No Releases ([scene]).
     */
    @Test public void anEmptyDefaultUpcomingSaysNoMatches() throws Exception {
        seed(new ReleaseWindow(today,false,null),new JSONArray()); // the weeks after: empty from setup
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading") && !((ReleasePage)getField(activity,"page")).getMore()
            && ((TextView)getField(activity,"name")).getText().length() > 0);
        View root = activity.getWindow().getDecorView();
        assertTrue(ReleaseFilters.Companion.read(activity).getPopularAtHome());
        assertFalse(((ReleasePage)getField(activity,"page")).getFound());
        assertEquals("No Matches",((TextView)getField(activity,"name")).getText().toString());
        assertNull(text(root,"No Releases"));
    }

    /** MUST-FIX 2, Down: the next week refused partway: the page stays this week's, none of that week's films, and Down asks for it again. */
    @Test public void aWeekRefusedPartwayIsAskedAgainWhole() throws Exception {
        ReleaseWindow first = new ReleaseWindow(today,false,null), next = new ReleaseWindow(today.plusDays(7),false,null);
        for (int p = 2; p <= 6; p++) seedPage(first,p,1,new JSONArray()); // what a mixed cursor would read instead
        seedPage(next,1,6,films(film(301,"Next 1",next.getStart(),true)));
        seedPage(next,2,6,new JSONArray());
        refuse(next,3);
        fourLines();
        toLastLine();
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getFailed());
        ReleasePage page = getField(activity,"page");
        assertFalse(has("Next 1")); // never part of a week
        assertEquals(2,page.getNext()); // this week's own cursor
        assertEquals(1,page.getLast());
        assertEquals(first,reach().getReading());
        seedPage(next,3,6,films(film(303,"Next 3",next.getStart().plusDays(1),true)));
        for (int p = 4; p <= 6; p++) seedPage(next,p,6,new JSONArray());
        key(KeyEvent.KEYCODE_DPAD_DOWN); // again: the next week from its first page
        await(() -> has("Next 3"));
        assertTrue(has("Next 1"));
    }

    /** MUST-FIX 2, Up: the week before refused partway: nothing of it shown, this week's cursor kept; Up again reads it. */
    @Test public void theWeekBeforeRefusedPartwayIsAskedAgain() throws Exception {
        ReleaseWindow before = new ReleaseWindow(today.minusDays(7),false,null);
        seedPage(before,1,3,films(film(401,"Film Earlier",today.minusDays(2),true)));
        refuse(before,2);
        fourLines();
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> !(boolean)getField(activity,"loading"));
        assertFalse(has("Film Earlier"));
        assertFalse(reach().getPast());
        assertEquals(1,((ReleasePage)getField(activity,"page")).getLast()); // this week's, never the week before's
        assertTrue(focusedName().startsWith("Film 0a")); // the remote stays
        // Fix 2: the failure is the week before's, never put on this week's pages (no read on held back by it).
        assertFalse(((ReleasePage)getField(activity,"page")).getFailed());
        assertTrue((boolean)getField(reach(),"refused"));
        assertEquals("Couldn’t Load",((TextView)getField(activity,"range")).getText().toString());
        seedPage(before,2,3,new JSONArray());
        seedPage(before,3,3,new JSONArray());
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> focusedName().startsWith("Film Earlier"));
        // Read the second time: no failure left anywhere (re-check 1: the old one was copied back).
        assertFalse(((ReleasePage)getField(activity,"page")).getFailed());
        assertFalse((boolean)getField(reach(),"refused"));
        assertEquals("",((TextView)getField(activity,"range")).getText().toString());
    }

    /** Fix 2 (re-check 1): an Up queued while the next week is read, that read refused: the Up is still done. */
    @Test public void aQueuedUpOutlivesARefusedNextWeek() throws Exception {
        ReleaseWindow next = new ReleaseWindow(today.plusDays(7),false,null);
        seedPage(new ReleaseWindow(today.minusDays(7),false,null),1,1,films(film(611,"Film Earlier",today.minusDays(2),true)));
        seedPage(new ReleaseWindow(today,false,null),1,1,films(film(612,"Film A",today,true),film(613,"Film B",today,true)));
        refuse(next,1);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        toPoster(activity.getWindow().getDecorView());
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getFailed());
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // the next week again: refused again
        assertTrue((boolean)getField(activity,"loading"));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP));
        await(() -> focusedName().startsWith("Film Earlier"));
        assertTrue(((ReleasePage)getField(activity,"page")).getFailed()); // the next week's failure stays the next week's
    }

    /**
     * Fix 3 (re-check 2): Up refused on a one-line week; then, while the next week is read, Up again. The next week's
     * landing keeps that new ask (never the refusal from before it): the week before is read and the remote goes up into it.
     */
    @Test public void anUpRetriedDuringTheNextWeekIsKept() throws Exception {
        ReleaseWindow before = new ReleaseWindow(today.minusDays(7),false,null), next = new ReleaseWindow(today.plusDays(7),false,null);
        refuse(before,1);
        seedPage(new ReleaseWindow(today,false,null),1,1,films(film(621,"Film A",today,true),film(622,"Film B",today,true)));
        refuse(next,1); // the read ahead stops here, so the next one waits for a press
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        toPoster(activity.getWindow().getDecorView());
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getFailed());
        key(KeyEvent.KEYCODE_DPAD_UP); // refused
        await(() -> !(boolean)getField(activity,"loading") && (boolean)getField(reach(),"refused"));
        assertEquals("Couldn’t Load",((TextView)getField(activity,"range")).getText().toString());
        seedPage(before,1,1,films(film(623,"Film Earlier",today.minusDays(2),true)));
        seedPage(next,1,1,new JSONArray());
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // the next week, read now
        assertTrue((boolean)getField(activity,"loading"));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP)); // Up again meanwhile
        await(() -> focusedName().startsWith("Film Earlier"));
        assertEquals("",((TextView)getField(activity,"range")).getText().toString());
    }

    private void keys(int code, int times) { for (int i = 0; i < times; i++) key(code); }

    private void mode(boolean tv) {
        callInstanceMethod(activity,"mode",org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class,tv));
    }

    /**
     * Fix 2 (re-check, MUST-FIX): three weeks read (the fourth refused), the remote on week 3's film; TV and back: the Movies
     * page is laid out as it was, all three weeks and the same film, its reach kept, nothing read again. The same with a read
     * out at the switch.
     */
    @Test public void aModeSwitchAndBackKeepsThreeWeeksRead() throws Exception {
        for (int w = 0; w < 3; w++) {
            ReleaseWindow window = new ReleaseWindow(today.plusDays(7L*w),false,null);
            seedPage(window,1,1,films(film(800 + w,"Week "+(w + 1),window.getStart().plusDays(1),true)));
        }
        refuse(new ReleaseWindow(today.plusDays(21),false,null),1);
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        toPoster(activity.getWindow().getDecorView());
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getFailed());
        Reach read = reach();
        assertEquals(today.plusDays(20),read.getReach());
        keys(KeyEvent.KEYCODE_DPAD_RIGHT,2);
        assertEquals("Week 3",focusedName());
        mode(true);
        await(() -> !(boolean)getField(activity,"loading"));
        mode(false);
        assertFalse((boolean)getField(activity,"loading")); // laid out again, not read
        assertTrue(has("Week 1") && has("Week 3"));
        assertEquals(read,reach());
        assertEquals("Week 3",((ReleaseMovie)getField(activity,"selected")).getMeta().getName());
        // A read out at the switch (week 4 asked again): the page shown stays, and is read on from where it was.
        ((View)callInstanceMethod(activity,"currentCard")).requestFocus();
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue((boolean)getField(activity,"loading"));
        mode(true);
        mode(false);
        assertFalse((boolean)getField(activity,"loading"));
        assertTrue(has("Week 1") && has("Week 3"));
        assertEquals(read.getReach(),reach().getReach());
        assertEquals(read.getReading(),reach().getReading());
        assertEquals("Week 3",((ReleaseMovie)getField(activity,"selected")).getMeta().getName());
    }

    /** Fix 2 (re-check, outstanding): the week before with pages still unread: no total claimed for the page. */
    @Test public void noTotalWhileTheWeekBeforeHasPagesLeft() throws Exception {
        ReleaseWindow before = new ReleaseWindow(today.minusDays(7),false,null);
        for (int p = 1; p <= 6; p++) seedPage(before,p,6,films(film(820 + p,"Earlier "+p,today.minusDays(3),p == 1)));
        seedPage(new ReleaseWindow(today,false,null),1,1,films(film(831,"Film A",today,true),film(832,"Film B",today,true)));
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        await(() -> !(boolean)getField(activity,"loading"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> focusedName().startsWith("Earlier 1") && !(boolean)getField(activity,"loading"));
        assertNotNull(reach().getRest()); // pages 4–6 unread
        ((View)getField(activity,"filter")).performClick();
        View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertNotNull(text(popup,"Show Movies"));
        assertNull(text(popup,"Show 3 Movies"));
    }

    /** The poster with the remote, made to look mid-grow (its animation stopped short of full size). */
    private View growing() {
        View card = activity.getWindow().getDecorView().findFocus();
        card.animate().cancel();
        card.setScaleX(1f);
        card.setScaleY(1f);
        return card;
    }

    private int[] afterGrow(int token) {
        int[] ran = {0};
        callInstanceMethod(activity,"afterGrow",org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class,token),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class,true),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(kotlin.jvm.functions.Function0.class,
                (kotlin.jvm.functions.Function0<kotlin.Unit>) () -> { ran[0]++; return kotlin.Unit.INSTANCE; }));
        return ran;
    }

    /**
     * Fix 2 (re-check 1): a read landing on a growing poster waits at most that grow (150 ms), however the remote moves
     * meanwhile (held Right: each poster grows in turn); a read superseded meanwhile never lands; animations off: at once.
     */
    @Test public void aLandingWaitsOnlyTheGrowUnderWay() throws Exception {
        fourLines();
        growing();
        int[] ran = afterGrow((int)getField(activity,"generation"));
        assertEquals(0,ran[0]); // it waits while the poster grows
        // Held Right and Left: each poster grows in turn, never finishing; the read still lands, once.
        long t0 = android.os.SystemClock.uptimeMillis();
        for (int i = 0; ran[0] == 0 && android.os.SystemClock.uptimeMillis() - t0 < 3000; i++) {
            if (i % 3 == 2) activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,i % 2 == 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT));
            growing();
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10));
        }
        assertEquals(1,ran[0]);
        growing();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertEquals(1,ran[0]);
        // Superseded while it waits (a mode switch, a new read, the page left): never.
        int[] dropped = afterGrow((int)getField(activity,"generation"));
        setField(activity,"generation",(int)getField(activity,"generation") + 1);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertEquals(0,dropped[0]);
        // Animations off (the TV's setting): nothing grows, so nothing waits.
        java.lang.reflect.Method scale = android.animation.ValueAnimator.class.getDeclaredMethod("setDurationScale",float.class);
        scale.setAccessible(true);
        try {
            scale.invoke(null,0f);
            growing();
            assertEquals(1,afterGrow((int)getField(activity,"generation"))[0]);
        } finally { scale.invoke(null,1f); }
    }

    /**
     * MUST-FIX 3 (and the second review's 2): an empty first week, then a later week whose first snapshot has no match: read on
     * in that week by itself (never the first week's page 4), to its film; one block, the reach from today.
     */
    @Test public void aLaterWeekWithAnEmptySnapshotReadsOnInItself() throws Exception {
        ReleaseWindow first = new ReleaseWindow(today,false,null), next = new ReleaseWindow(today.plusDays(7),false,null);
        for (int p = 1; p <= 6; p++) seedPage(first,p,1,new JSONArray()); // this week empty (page 4: what a reset would read)
        for (int p = 1; p <= 6; p++) seedPage(next,p,6,films(film(500 + p,"Next "+p,next.getStart().plusDays(2),p == 4)));
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        assertEquals("Next 4",focusedName());
        assertEquals(1,(int)getField(activity,"block"));
        assertEquals(today,((ReleaseWindow)getField(activity,"dates")).getStart());
        assertEquals(today,reach().getSince());
        assertNull(text(root,"No Matches"));
    }

    /** MUST-FIX 4: Up pressed while the next week is read, on a one-line week: kept, and done once that read lands. */
    @Test public void anUpWhileTheNextWeekReadsIsKept() throws Exception {
        ReleaseWindow next = new ReleaseWindow(today.plusDays(7),false,null);
        seedPage(new ReleaseWindow(today.minusDays(7),false,null),1,1,films(film(601,"Film Earlier",today.minusDays(2),true)));
        seedPage(new ReleaseWindow(today,false,null),1,1,films(film(602,"Film A",today,true),film(603,"Film B",today,true)));
        refuse(next,1); // the read ahead stops here
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        toPoster(activity.getWindow().getDecorView());
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getFailed());
        seedPage(next,1,1,new JSONArray());
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // past the end: the next week
        assertTrue((boolean)getField(activity,"loading"));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP)); // meanwhile, Up
        await(() -> focusedName().startsWith("Film Earlier"));
    }

    /** MUST-FIX 5: the week before's first snapshot has no match, its page 4 one: read on by itself, and the remote goes up into it. */
    @Test public void theWeekBeforeIsReadToItsEnd() throws Exception {
        ReleaseWindow before = new ReleaseWindow(today.minusDays(7),false,null);
        for (int p = 1; p <= 6; p++) seedPage(before,p,6,films(film(700 + p,"Earlier "+p,today.minusDays(3),p == 4)));
        seedPage(new ReleaseWindow(today,false,null),1,1,films(film(711,"Film A",today,true),film(712,"Film B",today,true)));
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        toPoster(activity.getWindow().getDecorView());
        await(() -> !(boolean)getField(activity,"loading"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        await(() -> focusedName().startsWith("Earlier 4"));
        assertNull(reach().getBefore()); // all of it read
    }

    /** Upcoming's loading line: only when the remote goes past the end while a read is out; gone when it lands. */
    @Test public void aLoadingLineOnlyAtTheEnd() throws Exception {
        threeDatesThenMore(false);
        View root = activity.getWindow().getDecorView();
        toPoster(root);
        await(() -> !(boolean)getField(activity,"loading"));
        TextView range = getField(activity,"range");
        assertEquals("",range.getText().toString());
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP)); // a read out (the week before)
        assertTrue((boolean)getField(activity,"loading"));
        assertEquals("",range.getText().toString()); // not at the end: nothing said
        int[] lines = getField(activity,"lineOf");
        for (int i=(int)getField(activity,"at"); lines[i] < lines[lines.length - 1]; i=(int)getField(activity,"at"))
            activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // down to the last line
        assertEquals("",range.getText().toString());
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)); // past it meanwhile
        assertEquals("Loading",range.getText().toString());
        await(() -> !(boolean)getField(activity,"loading"));
        assertEquals("",range.getText().toString());
    }

    /** This week and next: pages 1–3 three dates; pages 4–6 page 4's film on a fourth date if [match], else nothing. */
    private void threeDatesThenMore(boolean match) throws Exception { threeDatesThenMore(match,false); }

    /** With [onToday], page 4 also has a film on the first date, after its lone one. */
    private void threeDatesThenMore(boolean match, boolean onToday) throws Exception {
        ReleaseWindow first = new ReleaseWindow(today,false,null);
        ReleaseFilters filters = new ReleaseFilters();
        for (ReleaseWindow window : new ReleaseWindow[] {first, first.step(1,today)}) for (int page = 1; page <= 6; page++) {
            JSONArray films = new JSONArray();
            int n = page == 1 || page == 4 && onToday ? 3 - (page == 4 ? 1 : 0) : 1;
            for (int i = 0; i < n; i++) films.put(new JSONObject().put("id",page*10+i).put("adult",false)
                .put("title","Film "+page+(char)('a'+i)).put("poster_path","/poster").put("original_language","en")
                .put("popularity",page == 1 || page == 4 && match ? 10 : 0).put("release_date",window.getStart().plusDays(page == 4 ? (i == 0 ? 3 : 0) : i).toString()));
            Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/movie",filters.params(window,page)),null,
                new JSONObject().put("total_pages",6).put("results",films).toString());
        }
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
    }

    private View card(View v, String name) {
        if (v instanceof MediaCardView && v.getContentDescription().toString().startsWith(name)) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)v).getChildCount(); i++) {
            View found = card(((ViewGroup)v).getChildAt(i),name);
            if (found != null) return found;
        }
        return null;
    }

    private View openDates() {
        callInstanceMethod(activity,"datesMenu"); // Hold OK on This Week
        return ShadowDialog.getLatestDialog().getWindow().getDecorView();
    }

    private String pastEmptyBlocks(int match) throws Exception {
        ReleaseWindow window = new ReleaseWindow(today,false,null);
        ReleaseFilters filters = new ReleaseFilters();
        for (int page = 1; page <= 9; page++) {
            String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie",filters.params(window,page));
            JSONArray films = new JSONArray().put(new JSONObject().put("id",page).put("adult",false)
                .put("title","Film "+page).put("poster_path","/poster").put("original_language","en").put("popularity",page==match ? 10 : 0)
                .put("release_date",today.toString()));
            Http.INSTANCE.keep(url,null,new JSONObject().put("total_pages",9).put("results",films).toString());
        }
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        // No button above the dates (design B): pages with no match go on to the next by themselves (Upcoming: to the week's end).
        toPoster(root);
        assertNull(text(root,"Selection"));
        return root.findFocus().getContentDescription().toString().split(",")[0];
    }

    /** Owner (tv3-cal): the count is the whole week's when TMDB has more pages than the first snapshot. */
    @Test public void showMoviesCountsTheWholeWeek() throws Exception {
        ReleaseWindow window = new ReleaseWindow(today,false,null);
        ReleaseFilters filters = new ReleaseFilters();
        for (int page = 1; page <= 5; page++) {
            JSONArray films = new JSONArray();
            for (int i = 0; i < 6; i++) films.put(new JSONObject().put("id",page*10+i).put("adult",false).put("title","Film "+page+i)
                .put("poster_path","/poster").put("original_language","en").put("popularity",i < 3 ? 10 : 9).put("release_date",today.toString()));
            Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/movie",filters.params(window,page)),null,
                new JSONObject().put("total_pages",5).put("results",films).toString());
        }
        ReleasePage first = Releases.INSTANCE.load(app,window,filters,new ReleasePage(),false,System.nanoTime() + 10_000_000_000L,() -> true);
        assertNull(first.getWeekCount()); // 9 from pages 1–3, two pages to go
        assertEquals(Integer.valueOf(15),Releases.INSTANCE.whole(app,window,filters,first,() -> true).getWeekCount());
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        await(() -> getField(activity,"weekTotal") != null);
        ((TextView)getField(activity,"filter")).performClick();
        View panel = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertNotNull(text(panel,"Show 15 Movies"));
        ShadowDialog.getLatestDialog().dismiss();
        // Upcoming (calr2 addendum 4): pages 4–5 come in under pages 1–3 on their own (15 matches); the week is still 15.
        await(() -> !(boolean)getField(activity,"loading") && ((ReleasePage)getField(activity,"page")).getMovies().size() == 15);
        assertEquals(1,(int)getField(activity,"block"));
        ((TextView)getField(activity,"filter")).performClick();
        assertNotNull(text(ShadowDialog.getLatestDialog().getWindow().getDecorView(),"Show 15 Movies"));
        ShadowDialog.getLatestDialog().dismiss();
        // Refresh after page 5 gains three matches, TMDB unreachable: page 1's kept answer, marked stale, and no total claimed
        // (the stale rule; before fix 4 this ran from Later Results' page 4, which counted from scratch).
        JSONArray more = new JSONArray();
        for (int i = 0; i < 6; i++) more.put(new JSONObject().put("id",50+i).put("adult",false).put("title","Film 5"+i)
            .put("poster_path","/poster").put("original_language","en").put("popularity",10).put("release_date",today.toString()));
        Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("discover/movie",filters.params(window,5)),null,
            new JSONObject().put("total_pages",5).put("results",more).toString());
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        retry.setLong(null, System.currentTimeMillis() + 60_000);
        try {
            View refresh = text(openDates(),"Refresh");
            (refresh.isClickable() ? refresh : (View)refresh.getParent()).performClick();
            await(() -> !(boolean)getField(activity,"loading"));
            ((TextView)getField(activity,"filter")).performClick();
            View open = ShadowDialog.getLatestDialog().getWindow().getDecorView();
            assertNotNull(((ReleasePage)getField(activity,"page")).getStaleHours());
            assertNotNull(text(open,"Show Movies"));
        } finally { retry.setLong(null,0); }
    }

    @Test public void watchlistsLimitColdLookupsAndStillReadLaterCachedIds() throws Exception {
        JSONArray titles = new JSONArray();
        for (int i=1; i<=6; i++) titles.put(new JSONObject().put("type","movie").put("id","tt"+i).put("name","Film "+i));
        String lists = new JSONArray().put(new JSONObject().put("name","Saved").put("items",titles)).toString();
        app.getSharedPreferences("settings",0).edit().putString(Settings.INSTANCE.profileKey(app,"watchlists"),lists).commit();
        Http.INSTANCE.keep(Tmdb.INSTANCE.findUrl$app("tt6"),null,"{\"movie_results\":[{\"id\":17}]}");
        ReleaseWindow window = new ReleaseWindow(today,false,null);
        ReleaseFilters filters = new ReleaseFilters(true,false,0,true,true,false,false);
        seed(window,new JSONArray().put(new JSONObject().put("id",17).put("adult",false).put("title","Film 6")
            .put("release_date",today).put("poster_path","/matrix").put("original_language","en").put("popularity",8)),filters);
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        ThreadPoolExecutor pool = calendarPool();
        long before = pool.getTaskCount();
        retry.setLong(null, System.currentTimeMillis() + 60_000);
        try {
            ReleasePage page = Releases.INSTANCE.load(app,window,filters,new ReleasePage(),false,System.nanoTime() + 10_000_000_000L,() -> true);
            assertEquals(3, pool.getTaskCount() - before);
            assertTrue(page.getPartialLists());
            assertEquals(1,page.getMovies().size());
        } finally { retry.setLong(null,0); }
    }

    @Test public void staleThenExpiredDuringRateLimit() throws Exception {
        CountDownLatch busy = new CountDownLatch(2), release = new CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Boolean>> rows = new java.util.ArrayList<>();
        for (int i=0; i<2; i++) rows.add(HomeStyle.INSTANCE.getRowPool().submit(() -> {
            busy.countDown();
            return release.await(15,TimeUnit.SECONDS);
        }));
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        retry.setLong(null, System.currentTimeMillis() + 60_000);
        CountDownLatch quiet = new CountDownLatch(1);
        try {
            assertTrue(busy.await(15,TimeUnit.SECONDS)); // the row pool's two threads, once whatever came before is done
            // Earlier tests' reads may still be keeping answers: hold the calendar's pools, every task before ours done, while
            // the kept answers are cleared (a write landing between the listing and the delete failed it now and then).
            java.util.List<java.util.concurrent.Future<Boolean>> held = hold(getStaticField(Screen.class,"pool"),6,quiet);
            held.addAll(hold(calendarPool(),2,quiet));
            // Explore's popular people (an earlier screen's, its asking task cancelled) go on in a pool of their own and keep
            // their credits answers here: held too (merge .25, it failed 1 in 3 full runs on a .tmp renamed away).
            held.addAll(hold(getStaticField(ExploreCatalogue.class,"peopleAsks"),3,quiet));
            for (File f : Http.INSTANCE.getSaved().listFiles()) assertTrue(f.delete()); // only this week's answer kept
            seed(new ReleaseWindow(today,false,null),new JSONArray());
            quiet.countDown();
            for (java.util.concurrent.Future<Boolean> f : held) assertTrue(f.get(15,TimeUnit.SECONDS)); // held until here, not timed out
            String url = Tmdb.INSTANCE.exploreUrl$app("discover/movie", new ReleaseFilters().params(new ReleaseWindow(today,false,null),1));
            StringBuilder name = new StringBuilder();
            for (byte b : java.security.MessageDigest.getInstance("SHA-1").digest((url + "\n").getBytes("UTF-8"))) name.append(String.format("%02x",b));
            File saved = new File(Http.INSTANCE.getSaved(),name.toString()); // this week's answer (an earlier test's stray write aside)
            assertTrue(saved.exists());
            assertTrue(saved.setLastModified(System.currentTimeMillis() - 30*3600_000L));
            controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
            activity = controller.get();
            View root = activity.getWindow().getDecorView();
            TextView range = getField(activity,"range");
            await(() -> range.getText().toString().contains("Offline"));
            assertTrue(range.getText().toString().contains("30 h"));
            assertTrue(saved.setLastModified(System.currentTimeMillis() - 49*3600_000L));
            View menu = openDates(); // Refresh is in the dates menu
            View refresh = text(menu,"Refresh");
            (refresh.isClickable() ? refresh : (View)refresh.getParent()).performClick();
            await(() -> text(root,"Couldn’t Load") != null);
            assertSame(getField(activity,"filter"),root.findFocus());
            assertTrue(((ThreadPoolExecutor)HomeStyle.INSTANCE.getRowPool()).getQueue().isEmpty());
            release.countDown();
            // Both row threads were held the whole test: their waits ended by the release, not by timing out first.
            for (java.util.concurrent.Future<Boolean> f : rows) assertTrue(f.get(15,TimeUnit.SECONDS));
        } finally { quiet.countDown(); release.countDown(); retry.setLong(null,0); }
    }

    /**
     * Fills [pool]'s [threads] threads with waits on [until], and returns once all run: every task queued before them done.
     * Each wait's result (true: ended by [until], not timed out) is for the caller to check.
     */
    private static java.util.List<java.util.concurrent.Future<Boolean>> hold(java.util.concurrent.ExecutorService pool, int threads,
                                                                            CountDownLatch until) throws Exception {
        CountDownLatch running = new CountDownLatch(threads);
        java.util.List<java.util.concurrent.Future<Boolean>> waits = new java.util.ArrayList<>();
        for (int i=0; i<threads; i++) waits.add(pool.submit(() -> { running.countDown(); return until.await(15,TimeUnit.SECONDS); }));
        assertTrue(running.await(15,TimeUnit.SECONDS));
        return waits;
    }

    @Test public void backDuringLoad() throws Exception {
        seed(new ReleaseWindow(today,false,null),new JSONArray());
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        key(KeyEvent.KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }
}
