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
            image("cards",base+"w342/"+poster+"#128",bitmap(poster));
            films.put(new JSONObject().put("id",i+1).put("adult",false).put("video",false)
                .put("title",i == 3 ? "Dune: Part Two" : poster).put("original_language","en").put("popularity",21-i)
                .put("genre_ids",new JSONArray().put(878)).put("poster_path","/"+poster)
                .put("backdrop_path","/arrakis").put("release_date",today.plusDays(dates[i]))
                .put("overview","Paul Atreides joins Chani and the Fremen to avenge his family. He must choose between the woman he loves and the fate of the known universe."));
        }
        seed(new ReleaseWindow(today,false,null),films);
        // Switching Popular Movies Only off uses a separate Discover cache entry.
        seed(new ReleaseWindow(today,false,null),films,new ReleaseFilters(false,false,0,false,true,false,true,true));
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

    /** Owner 2026-12-15: the Notify Me count (unread films + episode notices) sits on the Calendar tab, as Letterboxd's does; My Lists has none. */
    @Test public void notifyCountOnTheCalendarTab() throws Exception {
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
        for (int count : new int[]{3,0}) {
            if (count == 0) {
                assertTrue(store.write(new NotifyList(java.util.List.of(),now,0,0,java.util.Map.of(),java.util.List.of())));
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
            TextView badge = getField(home,"notifyBadge"), calendar = mark(header), lists = text(header,"My Lists");
            assertEquals(count > 0 ? View.VISIBLE : View.INVISIBLE,badge.getVisibility());
            assertNull(lists.getContentDescription());
            assertEquals(0,((android.widget.LinearLayout.LayoutParams)lists.getLayoutParams()).getMarginEnd());
            View nav = (View)calendar.getParent();
            if (count > 0) {
                assertEquals(3,list.getUnread()); // two ready films and an episode notice
                assertEquals("3",badge.getText().toString());
                assertEquals("Calendar, 3 New",calendar.getContentDescription());
                float x = badge.getX() - nav.getLeft();
                assertTrue(x > calendar.getLeft() + calendar.getWidth() / 2f && x < calendar.getRight() + ((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
            } else assertEquals("Calendar",calendar.getContentDescription());
        }
        // The Calendar page's own bar: the count from Home on its open (white) tab.
        seed(new ReleaseWindow(today,false,null),new JSONArray().put(new JSONObject().put("id",1).put("adult",false).put("title","Arrival")
            .put("poster_path","/arrival").put("original_language","en").put("popularity",10).put("release_date",today.toString())));
        var shared = NotifyMe.INSTANCE.store(home,Settings.INSTANCE.profileKey(app,NotifyListKt.NOTIFY_KEY)); // the active profile's, as the bar reads it
        assertTrue(shared.write(new NotifyList(films,now,0,0,java.util.Map.of(),java.util.List.of(episode))));
        controller = Robolectric.buildActivity(ReleasesActivity.class,new android.content.Intent().putExtra("tab",true).putExtra("notifyBadge","3")).setup();
        activity = controller.get();
        await(() -> !(boolean)getField(activity,"loading"));
        View root = activity.getWindow().getDecorView();
        frame(root,"badge-calendar-3");
        TextView badge = getField(getField(activity,"barBadges"),"notify"), calendar = getField(activity,"calendarName");
        assertSame(calendar,root.findFocus());
        assertEquals(View.VISIBLE,badge.getVisibility());
        int[] at = new int[2], tab = new int[2];
        badge.getLocationInWindow(at);
        calendar.getLocationInWindow(tab);
        assertTrue(at[0] > tab[0] + calendar.getWidth() / 2);
        // Review re-check 2: Calendar → Notify Me → the notices read → Back: the bar reads the store again (it holds 3).
        assertEquals("Calendar, 3 New",calendar.getContentDescription().toString());
        assertTrue(shared.write(new NotifyList(films.subList(0,1),now,0,0,java.util.Map.of(),java.util.List.of())));
        controller.pause().stop().restart().start().resume();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertEquals("1",badge.getText().toString());
        assertEquals("Calendar, 1 New",calendar.getContentDescription().toString());
        assertEquals("1",activity.getIntent().getStringExtra("notifyBadge"));
        assertTrue(shared.write(new NotifyList(java.util.List.of(),now,0,0,java.util.Map.of(),java.util.List.of())));
        controller.pause().stop().restart().start().resume();
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals("Calendar",calendar.getContentDescription().toString());
        assertEquals(0,((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
        // Review re-check 3: a first notice (0→1) arriving mid-glide waits for the pill to land before the gap opens.
        SearchPill pill = getField(activity,"barPill");
        android.view.ViewGroup nav = (android.view.ViewGroup)calendar.getParent();
        View other = nav.getChildAt(0) == calendar ? nav.getChildAt(1) : nav.getChildAt(0);
        pill.moveTo(other,true);
        assertTrue(pill.getLandsIn() > 0);
        int[] before = new int[2];
        other.getLocationInWindow(before);
        assertTrue(shared.write(new NotifyList(films.subList(0,1),now,0,0,java.util.Map.of(),java.util.List.of())));
        activity.notifyChanged$app();
        assertEquals("1",activity.getIntent().getStringExtra("notifyBadge")); // passed on at once
        assertEquals("Calendar, 1 New",calendar.getContentDescription().toString());
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals(0,((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd());
        root.measure(View.MeasureSpec.makeMeasureSpec(root.getWidth(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(root.getHeight(),View.MeasureSpec.EXACTLY));
        root.layout(0,0,root.getWidth(),root.getHeight());
        int[] still = new int[2];
        other.getLocationInWindow(still);
        assertArrayEquals(before,still); // nothing moved under the gliding pill
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
        assertEquals(0L,pill.getLandsIn());
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertEquals("1",badge.getText().toString());
        assertTrue(((android.widget.LinearLayout.LayoutParams)calendar.getLayoutParams()).getMarginEnd() > 0);
        badge.getLocationInWindow(at);
        calendar.getLocationInWindow(tab);
        assertTrue(at[0] > tab[0] + calendar.getWidth() / 2); // placed on the mark after landing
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
        // Design B: the bar over the page while it has the remote, the page's own headings once Down leaves it.
        assertEquals(View.VISIBLE,((View)getField(activity,"bar")).getVisibility());
        assertEquals(View.INVISIBLE,((View)getField(activity,"heading")).getVisibility());
        frame(root,"tab-calendar");
        key(KeyEvent.KEYCODE_DPAD_DOWN); // straight to the poster
        assertTrue(root.findFocus() instanceof MediaCardView);
        assertEquals(View.INVISIBLE,((View)getField(activity,"bar")).getVisibility());
        assertEquals(View.VISIBLE,((View)getField(activity,"heading")).getVisibility());
        key(KeyEvent.KEYCODE_DPAD_UP); // above the first date: the Movies | TV switch (TV design)
        assertSame(getField(activity,"switch"),root.findFocus());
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

    @Test public void moviesLeftLandsOnSearchInCalendar() throws Exception {
        calendarTab(new android.content.Intent());
        View movies = text(getField(activity,"bar"),"Movies");
        assertSame(getField(activity,"magnifier"), movies.focusSearch(View.FOCUS_LEFT));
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
        await(() -> ((ReleasePage)getField(activity,"page")).getWeekCount() != null);
        ((TextView)getField(activity,"filter")).performClick();
        View popup = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertNotNull(text(popup,"Show 14 Movies"));
        seed(new ReleaseWindow(today,false,null),films,new ReleaseFilters(false,false,0,false,true,false,false,true));
        ((View)text(popup,"Popular Movies Only").getParent()).performClick();
        ((View)text(popup,"Show ").getParent()).performClick();
        await(() -> ((ReleasePage)getField(activity,"page")).getMovies().size() == 15);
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
        new ReleaseFilters(true,false,0,false,true,false,true,true).save(app);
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

    /** Recheck6 must-fix 4: Notify Me from Calendar puts the remote on My Lists' Notify Me row, else on My Lists' name. */
    @Test public void notifyMeLeavesCalendarsName() throws Exception {
        var homeController = Robolectric.buildActivity(MainActivity.class);
        var home = homeController.get();
        org.robolectric.util.ReflectionHelpers.setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        View header = org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"header");
        android.widget.FrameLayout slot = new android.widget.FrameLayout(home);
        android.widget.LinearLayout box = new android.widget.LinearLayout(home);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(header,new android.widget.LinearLayout.LayoutParams(-1,152));
        box.addView(slot,new android.widget.LinearLayout.LayoutParams(-1,300));
        home.setContentView(box);
        homeController.visible();
        var pageClass = Class.forName("dev.alder.MainActivity$Page");
        java.util.Map<Object,TextView> nav = getField(home,"navItems");
        TextView calendar = nav.get(getStaticField(pageClass,"CALENDAR")), lists = nav.get(getStaticField(pageClass,"LIBRARY"));
        org.robolectric.util.ReflectionHelpers.setField(home,"page",getStaticField(pageClass,"LIBRARY"));
        org.robolectric.util.ReflectionHelpers.setField(home,"librarySlot",slot);
        View tile = new View(home);
        tile.setFocusable(true);
        tile.setTag("card:movie:" + HomeStyle.INSTANCE.tileId("notify"));
        // My Lists already open under Calendar, no Notify Me row: its name, not Calendar's.
        org.robolectric.util.ReflectionHelpers.setField(home,"focusedSomething",true);
        assertTrue(calendar.requestFocus());
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"routeNotify");
        assertTrue(lists.isFocused());
        assertFalse((boolean)getField(home,"notifyFocus"));
        // With its row: on it.
        slot.addView(tile,new android.widget.FrameLayout.LayoutParams(100,100));
        assertTrue(calendar.requestFocus());
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"routeNotify");
        assertTrue(tile.isFocused());
        // My Lists still drawing: its name until the row is in, then the row.
        slot.removeView(tile);
        org.robolectric.util.ReflectionHelpers.setField(home,"focusedSomething",false);
        assertTrue(calendar.requestFocus());
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"routeNotify");
        assertTrue(lists.isFocused());
        assertTrue((boolean)getField(home,"notifyFocus"));
        slot.addView(tile,new android.widget.FrameLayout.LayoutParams(100,100));
        ((Runnable)getField(home,"focusTop")).run();
        assertTrue(tile.isFocused());
        assertFalse((boolean)getField(home,"notifyFocus"));
        // Recheck7 must-fix 2: OK on Calendar's name before its hover opened it, then Notify Me to a new My Lists with no
        // Notify Me row: the remote stays on My Lists' name, not its first poster (New Watchlist) 400 ms later.
        slot.removeView(tile);
        org.robolectric.util.ReflectionHelpers.setField(home,"jump",true);
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"openCalendar");
        assertFalse((boolean)getField(home,"jump"));
        assertEquals(ReleasesActivity.class.getName(),shadowOf(home).getNextStartedActivity().getComponent().getClassName());
        org.robolectric.util.ReflectionHelpers.setField(home,"jump",true);
        org.robolectric.util.ReflectionHelpers.setField(home,"focusedSomething",false);
        assertTrue(calendar.requestFocus());
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(home,"routeNotify");
        assertFalse((boolean)getField(home,"jump"));
        ((Runnable)getField(home,"focusTop")).run();
        assertTrue(lists.isFocused());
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
        org.robolectric.util.ReflectionHelpers.setField(activity,"filters",new ReleaseFilters(true,false,0,true,true,false,false,true));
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
        // Design B: the pills are as wide as their words, with no count on Notify Me.
        for (String name : new String[]{"week","filter","notify"}) {
            TextView pill = getField(activity,name);
            assertEquals(1,pill.getLineCount());
            assertEquals(0,pill.getLayout().getEllipsisCount(0));
            int room = pill.getWidth() - pill.getCompoundPaddingLeft() - pill.getCompoundPaddingRight();
            assertTrue(name, pill.getLayout().getLineWidth(0) <= room + 1);
        }
        assertEquals("Notify Me",((TextView)getField(activity,"notify")).getText().toString());
    }

    @Test public void notificationPillAndPosterUpdateInPlace() throws Exception {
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
        TextView pill = text(root,"Notify Me");
        assertEquals("Notify Me",pill.getText().toString());
        assertTrue(pill.requestFocus());
        assertTrue(pill.performClick()); // reads the film's dates first: none, so the list opens
        await(() -> shadowOf(activity).peekNextStartedActivity() != null);
        assertTrue(shadowOf(activity).getNextStartedActivity().getBooleanExtra("notifyRoute",false));
    }

    // Keep Home's refresh local. A real request with the fixture key would send Home to sign-in.
    @org.robolectric.annotation.Implements(value=Stremio.class, isInAndroidSdk=false)
    public static class LocalAccount {
        @org.robolectric.annotation.Implementation
        protected java.util.List<JSONObject> library(String key, java.util.List<String> ids) { return java.util.List.of(); }
        @org.robolectric.annotation.Implementation
        protected java.util.List<Addon> addons(String key, boolean refresh) { return java.util.List.of(); }
    }

    @Test @Config(shadows=LocalAccount.class) public void notifyRouteBackKeepsCalendarAndItsSelection() throws Exception { notifyRoute("back"); }
    @Test @Config(shadows=LocalAccount.class) public void notifyRouteMoviesThenCalendarTab() throws Exception { notifyRoute("tab"); }
    @Test @Config(shadows=LocalAccount.class) public void notifyRouteCalendarShortcut() throws Exception { notifyRoute("tile"); }

    // Robolectric does not reorder tasks. Check each launch, then deliver it to the same two controllers.
    private void notifyRoute(String path) throws Exception {
        boolean tab = path.equals("tab"), tile = path.equals("tile");
        if (tile) {
            Settings.INSTANCE.setTabShown(app,"calendar",false);
            Settings.INSTANCE.setTabShown(app,"movies",false);
        }
        try (var home = Robolectric.buildActivity(MainActivity.class,new Intent().putExtra("page","My Alder")).setup()) {
            MainActivity list = home.get();
            View root = list.getWindow().getDecorView(), header = getField(list,"header");
            // ShadowActivity.getCurrentFocus() is independent of the decor. Mirror it for library refreshes.
            root.getViewTreeObserver().addOnGlobalFocusChangeListener((old, focus) -> shadowOf(list).setCurrentFocus(focus));
            home.pause().stop();
            if (path.equals("back")) {
                calendarTab(new Intent());
                key(KeyEvent.KEYCODE_DPAD_DOWN);
            } else {
                launch(100);
                key(KeyEvent.KEYCODE_DPAD_RIGHT);
            }
            Object movie = getField(activity,"selected"), dates = getField(activity,"dates");
            assertNotNull(movie);
            View pill = getField(activity,"notify");
            for (int visit = 0; visit < 2; visit++) {
                assertTrue(pill.requestFocus());
                if (visit == 0) {
                    assertTrue(pill.performClick()); // no alert source, empty list
                    await(() -> shadowOf(activity).peekNextStartedActivity() != null);
                } else {
                    long now = System.currentTimeMillis();
                    var film = new NotifyFilm("tt101","Fixture",now,null,null,null,null,now,now,0,false,false,null,null);
                    var store = NotifyMe.INSTANCE.store(activity,Settings.INSTANCE.profileKey(activity,NotifyListKt.NOTIFY_KEY));
                    assertTrue(store.write(new NotifyList(java.util.List.of(film),now,0,0,java.util.Map.of())));
                    assertTrue(pill.performLongClick());
                }
                Intent route = shadowOf(activity).getNextStartedActivity();
                assertEquals(MainActivity.class.getName(),route.getComponent().getClassName());
                assertEquals(0,route.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TOP);
                assertTrue("reuse Home", (route.getFlags() & Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0);
                assertFalse(activity.isFinishing());
                controller.pause().stop();
                shadowOf(list).setIsTaskRoot(false);
                home.restart().start().newIntent(route).resume();
                assertTrue((boolean)callInstanceMethod(list,"viaNotify"));
                String tag = "card:movie:" + HomeStyle.INSTANCE.tileId("notify");
                if (visit == 0) await(() -> text(header,"My Lists").isFocused());
                else await(() -> root.findFocus() != null && tag.equals(root.findFocus().getTag()));
                if (tab) {
                    assertTrue(text(header,"Movies").performClick());
                    assertFalse((boolean)callInstanceMethod(list,"viaNotify"));
                    assertTrue(mark(header).performClick());
                } else if (tile) {
                    View shortcut = root.findViewWithTag("card:list:" + HomeStyle.INSTANCE.tileId("calendar"));
                    assertTrue(shortcut.performClick());
                } else {
                    list.overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out);
                    list.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BACK));
                    list.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_BACK));
                }
                Intent back = shadowOf(list).getNextStartedActivity();
                assertFalse(list.isFinishing());
                assertFalse((boolean)callInstanceMethod(list,"viaNotify"));
                assertEquals(ReleasesActivity.class.getName(),back.getComponent().getClassName());
                assertEquals(0,back.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TOP);
                assertTrue("reuse Calendar", (back.getFlags() & Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0);
                assertNull(shadowOf(list).getNextStartedActivity());
                home.pause().stop();
                controller.restart().start().newIntent(back).resume();
                if (tab) assertTrue(((View)getField(activity,"calendarName")).isFocused());
                else assertTrue(pill.isFocused());
                assertSame(movie,getField(activity,"selected"));
                assertSame(dates,getField(activity,"dates"));
            }
            if (path.equals("back")) {
                assertTrue(shadowOf(list).hasCancelledPendingTransitions());
                key(KeyEvent.KEYCODE_BACK); // pill to the Calendar tab
                key(KeyEvent.KEYCODE_BACK); // tab to Home
                assertTrue(activity.isFinishing());
                controller.pause().stop().destroy();
                controller = null;
                shadowOf(list).setIsTaskRoot(true);
                home.restart().start().resume();
                assertTrue(text(header,"My Lists").isFocused());
            }
        }
    }

    /** Review (fix 2): an alert saved by the TMDB id before the IMDb one was known is the one Notify Me OK removes. */
    @Test public void notifyRemovesTheSavedEntryByItsOwnId() throws Exception {
        launch(100);
        View root = activity.getWindow().getDecorView();
        ReleaseMovie movie = (ReleaseMovie) ((MediaCardView) root.findFocus()).getPayload();
        String alias = movie.getMeta().getId();
        long now = System.currentTimeMillis();
        var store = NotifyMe.INSTANCE.store(activity,"showing:Releases:notify@1");
        assertTrue(store.write(new NotifyList(java.util.List.of(new NotifyFilm(alias,"Fixture",now,null,null,null,null,0,0,0,false,false,null,null)),now,0,0,java.util.Map.of())));
        movie.setImdb("tt555"); // resolved after the alert was saved
        movie.setNoted(true);
        TextView pill = text(root,"Notify Me");
        assertTrue(pill.requestFocus());
        assertTrue(pill.performClick());
        assertTrue(store.getList().getFilms().isEmpty());
        assertNull(shadowOf(activity).peekNextStartedActivity());
    }

    /** Review (fix 2): OK on Notify Me before the film's dates are read, then Left and back: the first press is dropped. */
    @Test public void aPendingNotifyOkDiesWithAFocusMove() throws Exception {
        launch(100);
        View root = activity.getWindow().getDecorView();
        TextView pill = text(root,"Notify Me");
        assertTrue(pill.requestFocus());
        assertTrue(pill.performClick());
        assertTrue(((View)getField(activity,"filter")).requestFocus());
        assertTrue(pill.requestFocus());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
        Thread.sleep(300);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
        assertNull(shadowOf(activity).peekNextStartedActivity());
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
        for (int i=0; i<3; i++) key(KeyEvent.KEYCODE_DPAD_DOWN); // a date a press: Thursday's first
        View root = activity.getWindow().getDecorView();
        assertTrue(activity.getWindow().getDecorView().findFocus().getContentDescription().toString().contains("Dune: Part Two"));
        assertEquals(128,activity.getWindow().getDecorView().findFocus().getWidth());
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
        for (int i=0; i<4; i++) key(KeyEvent.KEYCODE_DPAD_UP); // up the dates, then above the first: the switch (TV design)
        assertSame(getField(activity,"switch"),activity.getWindow().getDecorView().findFocus());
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
        assertNotNull(text(popup,"Only Days with Releases"));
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
        assertTrue(activity.getWindow().getDecorView().findFocus().getContentDescription().toString().contains("interstellar")); // the film the remote left for Filters
        seed(new ReleaseWindow(today.plusDays(7),false,null), new JSONArray(), ReleaseFilters.Companion.read(activity));
        View pill = weekPill();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        await(() -> text(root,"No Releases") != null);
        assertSame(pill,root.findFocus());
        assertEquals("",((TextView)getField(activity,"plot")).getText().toString()); // B: the note is in Filters only
    }

    /** This Week, in week selection (OK on it): Left and Right step weeks there. */
    private View weekPill() {
        TextView week = getField(activity,"week");
        week.requestFocus();
        week.performClick();
        assertTrue((boolean)getField(activity,"weekMode"));
        return week;
    }

    @Test public void calendarAndDraft() throws Exception { scene(100); }
    @Test public void largeCalendarAndDraft() throws Exception { scene(115); }

    @Test public void repeatedWeekStepsKeepThePillUntilDown() throws Exception {
        launch(100);
        for (int offset : new int[]{7,14}) {
            LocalDate day = today.plusDays(offset);
            seed(new ReleaseWindow(day,false,null), new JSONArray().put(new JSONObject()
                .put("id",offset).put("adult",false).put("title","Day "+offset).put("release_date",day)
                .put("poster_path","/matrix").put("original_language","en").put("popularity",10)));
        }
        View root = activity.getWindow().getDecorView();
        for (int i=0; i<3; i++) key(KeyEvent.KEYCODE_DPAD_LEFT); // the first poster: Notify Me, Filters, This Week
        View pill = root.findFocus();
        assertSame(getField(activity,"week"),pill);
        key(KeyEvent.KEYCODE_DPAD_LEFT); // Left and Right move along the pills until OK
        assertSame(pill,root.findFocus());
        pill.performClick();
        int previous = 0;
        for (int offset : new int[]{7,14,7}) {
            key(offset < previous ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
            previous = offset;
            await(() -> text(root,"Day "+offset) != null);
            assertSame(pill, root.findFocus());
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(root.findFocus() instanceof MediaCardView);
        assertTrue(root.findFocus().getContentDescription().toString().contains("Day 7"));
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        seed(new ReleaseWindow(today.plusDays(14),false,null), new JSONArray());
        weekPill();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        await(() -> text(root,"No Matches") != null);
        assertNull(text(root,"Show All Releases"));
    }

    @Test public void fiveRapidRightsQueueTheLastWeekAndKeepFocusOnFailure() throws Exception {
        launch(100);
        View root = activity.getWindow().getDecorView();
        View pill = weekPill();
        // Force a fetch for every tap. Only the fifth week has an offline fallback.
        LocalDate day = today.plusWeeks(5);
        seed(new ReleaseWindow(day,false,null),new JSONArray().put(new JSONObject()
            .put("id",35).put("adult",false).put("title","Week Five").put("release_date",day)
            .put("poster_path","/matrix").put("original_language","en").put("popularity",10)));
        for (File f : Http.INSTANCE.getSaved().listFiles())
            assertTrue(f.setLastModified(System.currentTimeMillis() - 30*3600_000L));
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        ThreadPoolExecutor pool = calendarPool();
        CountDownLatch release = new CountDownLatch(1);
        retry.setLong(null, System.currentTimeMillis() + 60_000);
        try {
            for (int i=0; i<2; i++) pool.submit(() -> release.await(10,TimeUnit.SECONDS));
            await(() -> pool.getActiveCount() == 2);
            for (int i=1; i<=5; i++) {
                key(KeyEvent.KEYCODE_DPAD_RIGHT);
                int queued = i;
                await(() -> pool.getQueue().size() == queued);
            }
            release.countDown();
            await(() -> text(root,"Week Five") != null);
            assertSame(pill,root.findFocus());
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            await(() -> text(root,"Couldn’t Load") != null);
            assertSame(pill,root.findFocus());
            key(KeyEvent.KEYCODE_DPAD_DOWN); // no button above the dates (design B): nowhere to go
            assertSame(pill,root.findFocus());
        } finally { release.countDown(); retry.setLong(null,0); }
    }

    private ThreadPoolExecutor calendarPool() throws Exception {
        java.lang.reflect.Field calls = Releases.class.getDeclaredField("calls");
        calls.setAccessible(true);
        return (ThreadPoolExecutor)calls.get(null);
    }

    @Test public void filteredPagesAndCap() throws Exception {
        assertEquals("Film 4",pastEmptyBlocks(4));
    }

    /** Review: pages 1–6 miss and page 7 matches. Pages 4–6 come up empty with more to come: Dates › Later Results goes on. */
    @Test public void laterResultsReachAMatchPastTwoEmptyBlocks() throws Exception {
        assertEquals("Film 7",pastEmptyBlocks(7));
        View menu = openDates();
        assertNotNull(text(menu,"Previous Results"));
        assertNotNull(text(menu,"Later Results")); // TMDB still has more
    }

    /**
     * TV (fix 4): three dates from pages 1–3, more pages to come. Down past the last date adds page 4's film under them, keeps
     * the remote on the poster it was on (the same view: unchanged rows aren't made again), and never shows No Matches.
     */
    @Test public void downPastTheLastDateAddsTheNextPages() throws Exception {
        threeDatesThenMore(true);
        View root = activity.getWindow().getDecorView();
        await(() -> root.findFocus() instanceof MediaCardView);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN); // the last date read
        View last = root.findFocus();
        assertTrue(last.getContentDescription().toString().startsWith("Film 1c"));
        key(KeyEvent.KEYCODE_DPAD_DOWN); // past it: pages 4–6
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(last,root.findFocus());
        assertNotNull(card(root,"Film 1a"));
        assertNotNull(card(root,"Film 4a"));
        assertNull(text(root,"No Matches"));
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(root.findFocus().getContentDescription().toString().startsWith("Film 4a"));
    }

    /** Review (fix 5): Down past the last date, then Left to Notify Me before the answer lands: the remote stays on the pill. */
    @Test public void aMergeLeavesThePillItWasLeftFor() throws Exception { leaveForThePill(false); }

    /** Review (fix 6): the same after Dates › Next Week from the week pill, whose pick asked for the remote and kept it there. */
    @Test public void aMergeAfterNextWeekLeavesThePill() throws Exception { leaveForThePill(true); }

    private void leaveForThePill(boolean nextWeek) throws Exception {
        threeDatesThenMore(false);
        View root = activity.getWindow().getDecorView();
        await(() -> root.findFocus() instanceof MediaCardView);
        if (nextWeek) {
            View week = (View)getField(activity,"week");
            assertTrue(week.requestFocus()); // Hold OK on This Week
            View next = text(openDates(),"Next Week");
            (next.isClickable() ? next : (View)next.getParent()).performClick();
            await(() -> !(boolean)getField(activity,"loading") && ((ReleaseWindow)getField(activity,"dates")).getStart().isAfter(today));
            assertSame(week,root.findFocus());
            key(KeyEvent.KEYCODE_DPAD_DOWN); // to the week's first poster
            assertTrue(root.findFocus() instanceof MediaCardView);
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        // Down past it and Left at once, before the main thread hears back: the answer is late for the poster.
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue((boolean)getField(activity,"loading"));
        View notify = (View)getField(activity,"notify");
        assertTrue(notify.requestFocus());
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(notify,root.findFocus());
        assertNull(card(root,"Film 4a")); // pages 4–6 had none
    }

    /**
     * TV freeze (after fix 6): pages 4–6 add nothing but end the week, which has three dates. Every row and poster stays the
     * view it was, at its size (no rebuild at 80 × 120 under the remote).
     */
    @Test public void anEmptyLastMergeKeepsEveryRow() throws Exception {
        threeDatesThenMore(false);
        View root = activity.getWindow().getDecorView();
        await(() -> root.findFocus() instanceof MediaCardView);
        View a = card(root,"Film 1a"), b = card(root,"Film 1b");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        View last = root.findFocus();
        key(KeyEvent.KEYCODE_DPAD_DOWN); // past it: the week's last pages, no match
        await(() -> !(boolean)getField(activity,"loading"));
        assertFalse(((ReleasePage)getField(activity,"page")).getMore());
        assertSame(last,root.findFocus());
        assertSame(a,card(root,"Film 1a"));
        assertSame(b,card(root,"Film 1b"));
        assertEquals(128,last.getWidth());
    }

    /**
     * TV trace (freeze 2): page 4 adds a film to a date already shown and a new date. The shown date keeps its row, its poster
     * and its count line (now "2 Movies", its lone caption gone); nothing makes a new Inter cut, and equal cuts are one typeface.
     */
    @Test public void aMergeAddsToTheRowsItKeeps() throws Exception {
        threeDatesThenMore(true,true);
        View root = activity.getWindow().getDecorView();
        await(() -> root.findFocus() instanceof MediaCardView);
        View first = card(root,"Film 1a");
        ViewGroup row = (ViewGroup)first.getParent().getParent();
        assertEquals(3,row.getChildCount()); // the date, the posters and, a lone film's, its title beside it
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        View last = root.findFocus();
        ViewGroup index = (ViewGroup)getField(activity,"index");
        assertSame(((TextView)index.getChildAt(2)).getTypeface(),((TextView)index.getChildAt(3)).getTypeface()); // Tue, Wed: 500
        java.util.Map<?,?> made = getStaticField(Class.forName("dev.alder.ReleasesActivityKt"),"interCuts");
        assertTrue(made.containsValue(((TextView)index.getChildAt(2)).getTypeface())); // the kept cut, not a view's own
        int cuts = made.size();
        key(KeyEvent.KEYCODE_DPAD_DOWN); // past it: page 4's two
        await(() -> !(boolean)getField(activity,"loading"));
        assertSame(last,root.findFocus());
        assertSame(first,card(root,"Film 1a"));
        assertSame(row,card(root,"Film 4b").getParent().getParent());
        assertNotNull(text(row,"2 Movies"));
        assertEquals(2,row.getChildCount());
        assertNotNull(card(root,"Film 4a"));
        assertEquals(cuts,((java.util.Map<?,?>)getStaticField(Class.forName("dev.alder.ReleasesActivityKt"),"interCuts")).size());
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
            Http.INSTANCE.keep(url,null,new JSONObject().put("total_pages",999).put("results",films).toString());
        }
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        View root = activity.getWindow().getDecorView();
        // No button above the dates (design B): three pages with no match go on to the next three by themselves, once.
        if (match > 6) {
            await(() -> text(root,"No Matches") != null && !(boolean)getField(activity,"loading"));
            assertSame(getField(activity,"filter"),root.findFocus()); // nothing to go Down from
            View menu = openDates();
            View later = text(menu,"Later Results");
            (later.isClickable() ? later : (View)later.getParent()).performClick();
        }
        await(() -> root.findFocus() instanceof MediaCardView);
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
        // Design B (fix 4): Later Results adds pages 4–5 under pages 1–3 (15 matches); the week is still 15.
        View later = text(openDates(),"Later Results");
        (later.isClickable() ? later : (View)later.getParent()).performClick();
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
        ReleaseFilters filters = new ReleaseFilters(true,false,0,true,true,false,false,true);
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
        for (int i=0; i<2; i++) HomeStyle.INSTANCE.getRowPool().submit(() -> {
            busy.countDown();
            return release.await(15,TimeUnit.SECONDS);
        });
        java.lang.reflect.Field retry = Releases.class.getDeclaredField("retryAt");
        retry.setAccessible(true);
        retry.setLong(null, System.currentTimeMillis() + 60_000);
        try {
            assertTrue(busy.await(2,TimeUnit.SECONDS));
            seed(new ReleaseWindow(today,false,null),new JSONArray());
            File[] saved = Http.INSTANCE.getSaved().listFiles();
            assertEquals(1,saved.length);
            assertTrue(saved[0].setLastModified(System.currentTimeMillis() - 30*3600_000L));
            controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
            activity = controller.get();
            View root = activity.getWindow().getDecorView();
            TextView range = getField(activity,"range");
            await(() -> range.getText().toString().contains("Offline"));
            assertTrue(range.getText().toString().contains("30 h"));
            assertTrue(saved[0].setLastModified(System.currentTimeMillis() - 49*3600_000L));
            View menu = openDates(); // Refresh is in the dates menu
            View refresh = text(menu,"Refresh");
            (refresh.isClickable() ? refresh : (View)refresh.getParent()).performClick();
            await(() -> text(root,"Couldn’t Load") != null);
            assertSame(getField(activity,"filter"),root.findFocus());
            assertTrue(((ThreadPoolExecutor)HomeStyle.INSTANCE.getRowPool()).getQueue().isEmpty());
        } finally { release.countDown(); retry.setLong(null,0); }
    }

    @Test public void backDuringLoad() throws Exception {
        seed(new ReleaseWindow(today,false,null),new JSONArray());
        controller = Robolectric.buildActivity(ReleasesActivity.class).setup();
        activity = controller.get();
        key(KeyEvent.KEYCODE_BACK);
        assertTrue(activity.isFinishing());
    }
}
