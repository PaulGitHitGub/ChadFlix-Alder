package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class NotifyProbeTest {
    public static class TestScreen extends Screen {}
    private final long now = System.currentTimeMillis();
    private final NotifyFilm ready = new NotifyFilm("tt2","Movie Two",now,"2026",null,null,null,now,now,now,true,true,"4K Web from Torrentio","4K · Web");
    private final NotifyFilm waiting = new NotifyFilm("tt1","Movie One",now,"2026",null,null,20802L,now,now,0,false,false,null,null);

    private static String words(View v) {
        if (v instanceof TextView) return ((TextView)v).getText().toString();
        var s = new StringBuilder();
        if (v instanceof ViewGroup) {
            var group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) s.append(words(group.getChildAt(i))).append('\n');
        }
        return s.toString();
    }

    /** My Lists' Notify Me list (mylists-20261219), as the page gets it. */
    private static ListEntry notifyEntry(MainActivity home) {
        java.util.List<ListGroup> groups = callInstanceMethod(home, "myListGroups");
        for (ListGroup g : groups) if (g.getSource() == ListSource.NOTIFY) return g.getEntries().get(0);
        throw new AssertionError("no Notify Me group");
    }

    private static ListTitle notifyTitle(ListEntry list, String name) {
        for (ListTitle t : list.getTitles()) if (t.getName().equals(name)) return t;
        throw new AssertionError(name + " not in Notify Me");
    }

    @Test public void titlePillsAndSourceRestore() throws Exception {
        var activity = Robolectric.buildActivity(DetailsActivity.class, new Intent().putExtra("id","tt1")).get();
        var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Movie One"), null);
        for (NotifyFilm f : new NotifyFilm[]{null, waiting, ready}) {
            var stack = new LinearLayout(activity);
            setField(activity, "awaiting", f != ready);
            setField(activity, "notifyFilm", f);
            callInstanceMethod(activity,"addWatch", ClassParameter.from(Meta.class,movie), ClassParameter.from(LinearLayout.class,stack));
            TextView primary = getField(activity,"playButton");
            assertEquals(f == null ? "Notify Me" : f == waiting ? "Notifying" : "Play", primary.getText().toString());
            assertTrue(primary.isFocusable());
            // Design C 3: Notify Me, Trailer, Sources while waiting; a watchable film has no Notify Me pill.
            assertEquals(f != ready, words(stack).contains("Sources"));
            assertEquals(f == ready, !words(stack).contains("Notify"));
            if (f == ready) assertTrue(words(stack).contains("4K Web from Torrentio"));
            if (f == null) assertTrue(words(stack), words(stack).contains("No non-cam source found from your add-ons yet."));
            if (f == waiting) assertFalse(words(stack), words(stack).contains("alert you")); // the Notifying button says it; the note is empty
        }
    }

    private static Map<String,CinemaOnly.Slate> slates() { return getField(CinemaOnly.INSTANCE,"slates"); }

    @Test public void lateDatesSwapPlayForNotifyMeAndNotifyingKeepsItsPlace() throws Exception {
        var a = Robolectric.buildActivity(DetailsActivity.class, new Intent().putExtra("id","tt1")).get();
        var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Movie One"),null);
        long today = java.time.LocalDate.now().toEpochDay();
        // Owner issue 1: a calendar film's first visit has no dates yet; once they come, Notify Me takes Play's place.
        slates().remove("tt1");
        assertFalse((boolean)callInstanceMethod(a,"movieLayout"));
        slates().put("tt1",new CinemaOnly.Slate(true,today+5,today-1));
        assertTrue((boolean)callInstanceMethod(a,"movieLayout"));
        assertTrue((boolean)getField(a,"awaiting"));
        var stack = new LinearLayout(a);
        a.setContentView(stack);
        callInstanceMethod(a,"addWatch",ClassParameter.from(Meta.class,movie),ClassParameter.from(LinearLayout.class,stack));
        TextView bell = getField(a,"playButton");
        assertEquals("Notify Me",bell.getText().toString());
        int spec = View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED);
        bell.measure(spec,spec);
        int width = bell.getMeasuredWidth();
        bell.setFocusableInTouchMode(true);
        assertTrue(bell.requestFocus());
        // Owner issue 3: setting it changes the words in place; nothing beside it moves.
        setField(a,"notifyFilm",waiting);
        callInstanceMethod(a,"updateMovieStatus");
        assertSame(bell, getField(a,"playButton"));
        assertTrue(bell.isFocused());
        assertEquals("Notifying",bell.getText().toString());
        bell.measure(spec,spec);
        assertEquals(width,bell.getMeasuredWidth());
        slates().remove("tt1");
    }

    @Test public void releaseDatesReadAsTheDesigns() {
        var a = Robolectric.buildActivity(TestScreen.class).setup().get();
        long dec14 = java.time.LocalDate.of(2026,12,14).toEpochDay();
        assertEquals("Mar 16, 2027 (In 3 Months)",NotifyMeKt.digitalDate(a,java.time.LocalDate.of(2027,3,16).toEpochDay(),dec14));
        assertEquals("Tue, Dec 15 (Tomorrow)",NotifyMeKt.digitalDate(a,dec14+1,dec14));
        assertEquals("Fri, Dec 18 (In 4 Days)",NotifyMeKt.digitalDate(a,dec14+4,dec14));
        assertEquals("In 5 Weeks",NotifyMeKt.relativeDay(a,dec14+35,dec14));
        var film = new NotifyFilm("tt9","Movie",now,"2026",null,null,dec14+1,now,now,0,false,false,null,null);
        kotlin.Pair<String,String> corner = NotifyMeKt.notifyCorner(a,film,false,dec14);
        assertEquals("Dec 15",corner.getFirst());
        assertEquals("Tomorrow",corner.getSecond());
    }

    @Test public void cinemaDayAndUpcomingDoNotContradictTheFacts() throws Exception {
        var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Movie One"),null);
        long today = java.time.LocalDate.now().toEpochDay();
        Map<String,CinemaOnly.Check> checks = getField(CinemaOnly.INSTANCE,"checks");
        try {
            checks.put("tt1",new CinemaOnly.Check(CinemaOnly.HIDDEN,null,System.currentTimeMillis(),0,0,today-1,null,true,null,0));
            for (int state=0;state<3;state++) {
                var a = Robolectric.buildActivity(DetailsActivity.class,new Intent().putExtra("id","tt1")).get();
                slates().put("tt1",new CinemaOnly.Slate(true,state==0?today+5:null,state==2?null:today-1));
                callInstanceMethod(a,"movieLayout");
                var stack = new LinearLayout(a);
                callInstanceMethod(a,"addWatch",ClassParameter.from(Meta.class,movie),ClassParameter.from(LinearLayout.class,stack));
                TextView ends = callInstanceMethod(a,"getEndsAt");
                String label = ends.getText().toString();
                // Owner: no "Digital" anywhere; "Out Fri, Dec 18 (In 3 Days)", else "Release Date TBD".
                if (state==0) assertTrue(label,label.startsWith("Out ") && !label.contains("TBD"));
                else assertEquals("Release Date TBD",label);
                assertEquals(state!=2,words(stack).contains("Sources"));
                LinearLayout facts = callInstanceMethod(a,"buildMetadataRow",ClassParameter.from(Meta.class,movie),
                    ClassParameter.from(LinearLayout.class,null),ClassParameter.from(List.class,null));
                assertTrue(words(facts),words(facts).contains(state==2?"Upcoming":"In Theaters Only"));
            }
            // "In Theaters Only" is the verdict's (hidden, as the film's card says), not the dates' alone: with none, the page says nothing.
            checks.remove("tt1");
            slates().put("tt1",new CinemaOnly.Slate(true,null,today-1));
            var a = Robolectric.buildActivity(DetailsActivity.class,new Intent().putExtra("id","tt1")).get();
            callInstanceMethod(a,"movieLayout");
            LinearLayout facts = callInstanceMethod(a,"buildMetadataRow",ClassParameter.from(Meta.class,movie),
                ClassParameter.from(LinearLayout.class,null),ClassParameter.from(List.class,null));
            assertFalse(words(facts),words(facts).contains("In Theaters Only"));
            kotlin.Pair<String,Integer> note = callInstanceMethod(a,"movieNote");
            assertEquals("",note.getFirst());
        } finally {
            checks.remove("tt1");
            slates().remove("tt1");
        }
    }

    @Test public void collectionBadgeReadAndHomeRow() throws Exception {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        var pageClass = Class.forName("dev.alder.MainActivity$Page");
        Object library = getStaticField(pageClass, "LIBRARY");
        setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        setField(home,"page",library);
        Settings.INSTANCE.setTabShown(home,"discover",true); // Exercise the gap before a visible neighbour.
        View header = callInstanceMethod(home,"header");
        Map<Object,TextView> nav = getField(home,"navItems");
        TextView tab = nav.get(getStaticField(pageClass, "CALENDAR")), lists = nav.get(library); // the count is the bell's (notifcenter-20261217)
        int spec = View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY);
        header.measure(spec,View.MeasureSpec.makeMeasureSpec(120,View.MeasureSpec.EXACTLY));
        header.layout(0,0,1920,120);
        int width = tab.getWidth(), before = tab.getLeft();
        var params = (LinearLayout.LayoutParams) tab.getLayoutParams();
        assertEquals(0,params.getMarginEnd());
        var store = NotifyMe.INSTANCE.store(home,"showing:Releases:notify@1");
        assertTrue(store.write(new NotifyList(List.of(waiting, ready),now,0,0,Map.of())));
        assertTrue(home.getSharedPreferences("settings",0).contains("showing:Releases:notify@1"));
        NotifyList shown = callInstanceMethod(home,"readNotify");
        assertEquals(1,shown.getUnread());
        assertEquals("Calendar", tab.getContentDescription());
        assertNull(lists.getContentDescription()); // My Lists has no count any more
        assertEquals(0,((LinearLayout.LayoutParams)lists.getLayoutParams()).getMarginEnd());
        Bell bell = getField(home,"bell");
        TextView badge = getField(bell,"badge"), other = getField(home,"friendBadge");
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertEquals("Notifications, 1 New", bell.getView().getContentDescription());
        assertEquals(0,params.getMarginEnd()); // Calendar's gap went with its count
        assertSame(badge.getTypeface(),other.getTypeface());
        assertEquals(badge.getTextSize(),other.getTextSize(),0);
        assertNull(tab.getCompoundDrawablesRelative()[2]);
        header.measure(spec,View.MeasureSpec.makeMeasureSpec(120,View.MeasureSpec.EXACTLY));
        header.layout(0,0,1920,120);
        assertTrue(width>0);
        assertEquals(width,tab.getWidth());
        assertEquals(before,tab.getLeft());
        // My Lists' Notify Me (mylists-20261219): its counts, ready titles before the waiting one, each with its facts.
        ListEntry notify = notifyEntry(home);
        String meta = notify.getMeta().toString();
        assertTrue(meta, meta.contains("1 Ready") && meta.contains("1 Waiting"));
        assertEquals("tt2", notify.getTitles().get(0).getKey());
        assertEquals("tt1", notify.getTitles().get(1).getKey());
        assertTrue(notify.getTitles().get(0).getReady());
        assertTrue(notify.getTitles().get(1).getWaiting());
        assertTrue(String.valueOf(notify.getTitles().get(0).getLine2()).contains("4K  •  Web"));
        assertEquals("Movie One", notify.getTitles().get(1).getName());
        setField(home,"page",getStaticField(pageClass,"HOME"));
        var host = new FrameLayout(home);
        var content = new LinearLayout(home);
        content.addView(host);
        setField(home,"content",content);
        setField(home,"notifyHome",host);
        callInstanceMethod(home,"drawNotifyHome");
        assertTrue(words(host).contains("Ready from Notify Me"));
        // Design rule 4: a heading's detail is smaller, after the small dot.
        String heading = words(host);
        assertTrue(heading, heading.contains("Ready from Notify Me  ·  ") && !heading.contains("Ready from Notify Me · "));
        assertNull(host.findViewWithTag("notify:tt1"));
        assertTrue(store.write(store.getList().read("tt2")));
        NotifyLog.INSTANCE.seen(store, NotifyLog.INSTANCE.panelIds(NotifyLog.INSTANCE.rows(store))); // and in the center, whose read state is its own (owner 2026-12-17)
        callInstanceMethod(home,"readNotify");
        callInstanceMethod(home,"drawNotifyHome");
        assertNull(tab.getCompoundDrawablesRelative()[2]);
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals(0,params.getMarginEnd());
        assertEquals("Calendar",tab.getContentDescription());
        assertEquals("Notifications", bell.getView().getContentDescription());
        assertEquals(0,content.getChildCount());
        assertEquals(2,store.getList().getFilms().size());
    }

    @Test public void myListsCheckUsesAiredEpisodesOnlyAndDoesNotRepeatAfterSixHours() throws Exception {
        checkSeries(false);
    }

    @Test public void followedSeriesStillAlertsWithAutomaticOffAndNoLibrary() throws Exception {
        checkSeries(true);
    }

    private void checkSeries(boolean followed) throws Exception {
        var screen = Robolectric.buildActivity(TestScreen.class).setup().get();
        var profile = Profiles.INSTANCE.add(screen,"Alice","fixture",0);
        var dir = java.nio.file.Files.createTempDirectory("episode-check").toFile();
        var previous = Http.INSTANCE.getSaved();
        try {
            Http.INSTANCE.setSaved(dir);
            var today = java.time.LocalDate.now();
            var state = new JSONObject().put("video_id","tt2:3:3").put("timeOffset",2000)
                .put("lastWatched",java.time.Instant.now().minus(Duration.ofDays(1)).toString());
            var item = new JSONObject().put("_id","tt2").put("type","series").put("state",state);
            var aired = new JSONObject().put("season_number",3).put("episode_number",4).put("name","Today").put("air_date",today.toString());
            var next = new JSONObject().put("season_number",3).put("episode_number",5).put("air_date",today.plusDays(1).toString());
            var tv = new JSONObject().put("id",2).put("name","Series").put("adult",false)
                .put("last_episode_to_air",aired).put("next_episode_to_air",next);
            Http.INSTANCE.keep(Tmdb.INSTANCE.findUrl$app("tt2"),null,"{\"tv_results\":[{\"id\":2}]}");
            Http.INSTANCE.keep(Tmdb.INSTANCE.exploreUrl$app("tv/2",Map.of("append_to_response","external_ids")),null,tv.toString());
            Http.INSTANCE.keep(Tmdb.INSTANCE.seasonUrl$app(2,3),null,new JSONObject().put("season_number",3)
                .put("episodes",new org.json.JSONArray().put(aired).put(next)).toString());
            // No add-on: the alert goes by the air date.
            Map<String,List<Addon>> addons = getField(Stremio.INSTANCE,"addonsCache");
            addons.put("fixture", List.of());
            var store = NotifyMe.INSTANCE.store(screen,"showing:Releases:notify@" + profile.getId());
            if (followed) {
                screen.getSharedPreferences("settings",0).edit().putBoolean("episodeAlerts@" + profile.getId(),false).apply();
                var choice = new ShowAlert("tt2","tmdb:2","Series",null,false,today.minusDays(1).toEpochDay());
                assertTrue(store.write(new NotifyList(List.of(),0,0,0,Map.of(),List.of(),List.of(choice))));
            }
            for (int pass=0; pass<2; pass++) {
                screen.getSharedPreferences("settings",0).edit().remove("showing:Releases:notify:batch@" + profile.getId()).apply();
                NotifyChecks.INSTANCE.startEpisodes(screen,profile,followed ? List.of() : List.of(item));
                kotlinx.coroutines.Job job = getField(NotifyChecks.INSTANCE,"episodes");
                for (int i=0; i<200 && job.isActive(); i++) { Thread.sleep(5); idle(10); }
                assertTrue(job.isCompleted());
                assertEquals(1,store.getList().getUnread());
                assertEquals(4,store.getList().getEpisodes().get(0).getEpisode().getNumber());
                assertEquals(pass == 0,words(screen.findViewById(android.R.id.content)).contains("NEW EPISODE"));
                idle(6100);
            }
        } finally {
            Http.INSTANCE.setSaved(previous);
            for (var f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    @Test public void posterActionSavesEachChoiceAsMade() throws Exception {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        var profile = Profiles.INSTANCE.add(home,"Alice","fixture",0);
        setField(home,"profile",profile);
        setField(home,"resumedNow",true);
        setField(home,"page",getStaticField(Class.forName("dev.alder.MainActivity$Page"),"DISCOVER"));
        var title = new WatchTitle("tt2","series","Watching",null,null,null,null,List.of(),null,null,null,null);
        var state = new JSONObject().put("video_id","tt2:3:3").put("timeOffset",2000)
            .put("lastWatched",java.time.Instant.now().minus(Duration.ofDays(1)).toString());
        var item = new JSONObject().put("_id","tt2").put("type","series").put("state",state);
        setField(home,"scroller",new android.widget.ScrollView(home));
        setField(home,"content",new LinearLayout(home));
        setField(home,"libraryById",Map.of("tt2",item));
        // Watching unknown to the menu: Notify Me follows it, Stop Notifying mutes it, Notify Me follows it again.
        String[][] steps = {{"Notify Me","followed"},{"Stop Notifying","muted"},{"Notify Me","followed"}};
        for (String[] step : steps) {
            List<kotlin.Pair<String,kotlin.jvm.functions.Function0<kotlin.Unit>>> rows =
                callInstanceMethod(home,"notifyRow",ClassParameter.from(WatchTitle.class,title),ClassParameter.from(String.class,null),
                    ClassParameter.from(Boolean.class,null));
            assertEquals(step[0],rows.get(0).getFirst());
            rows.get(0).getSecond().invoke();
            boolean muted = step[1].equals("muted"), followed = step[1].equals("followed");
            for (int i=0; i<100 && (NotifyMe.INSTANCE.isMuted(home,"tt2",null) != muted || NotifyMe.INSTANCE.isFollowed(home,"tt2",null) != followed); i++) { Thread.sleep(5); idle(10); }
            assertEquals(muted,NotifyMe.INSTANCE.isMuted(home,"tt2",null));
            assertEquals(followed,NotifyMe.INSTANCE.isFollowed(home,"tt2",null));
        }
    }

    @Test public void showChoicesAppearInNotifyMeAndFlipAsMade() throws Exception {
        var screen = Robolectric.buildActivity(TestScreen.class).setup().get();
        var profile = Profiles.INSTANCE.add(screen,"Alice","fixture",0);
        var follow = new WatchTitle("tt1","series","Unseen",null,null,null,null,List.of(),null,null,null,null);
        var mute = new WatchTitle("tt2","series","Watching",null,null,null,null,List.of(),null,null,null,null);
        var api = NotifyMe.INSTANCE;
        api.set(screen,follow,"tmdb:1",true);
        api.set(screen,mute,"tmdb:2",false);
        assertTrue(api.isFollowed(screen,"tmdb:1",null));
        assertTrue(api.isMuted(screen,"tt2",null));
        var home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home,"profile",profile);
        setField(home,"page",getStaticField(Class.forName("dev.alder.MainActivity$Page"),"LIBRARY"));
        callInstanceMethod(home,"header");
        NotifyList list = callInstanceMethod(home,"readNotify");
        assertEquals(0,list.getUnread());
        ListEntry notify = notifyEntry(home);
        assertTrue(String.valueOf(notifyTitle(notify, "Unseen").getLine2()).contains("Followed"));
        assertTrue(String.valueOf(notifyTitle(notify, "Watching").getLine2()).contains("Muted"));
        api.set(screen,follow,"tmdb:1",false);
        api.set(screen,mute,"tmdb:2",true);
        assertTrue(api.isMuted(screen,"tt1",null));
        assertTrue(api.isFollowed(screen,"tt2",null));
        assertEquals(2,api.store(screen,"showing:Releases:notify@" + profile.getId()).getList().getShows().size()); // replaced, never added
    }

    /** Re-check 2: a show saved twice (by its IMDb id from Search, by TMDB's from Calendar) becomes one choice with both ids. */
    @Test public void bothIdsGiveWayToOneChoice() throws Exception {
        var screen = Robolectric.buildActivity(TestScreen.class).setup().get();
        var profile = Profiles.INSTANCE.add(screen,"Alice","fixture",0);
        var api = NotifyMe.INSTANCE;
        var byImdb = new WatchTitle("tt9","series","Show",null,null,null,null,List.of(),null,null,null,null);
        var byTmdb = new WatchTitle("tmdb:9","series","Show",null,null,null,null,List.of(),null,null,null,null);
        var store = api.store(screen,"showing:Releases:notify@" + profile.getId());
        api.set(screen,byImdb,null,true);
        api.set(screen,byTmdb,"tmdb:9",true);
        assertEquals(2,store.getList().getShows().size());
        var state = new JSONObject().put("video_id","tmdb:9:1:1").put("timeOffset",12000)
            .put("lastWatched",java.time.Instant.now().minus(Duration.ofDays(1)).toString());
        List<JSONObject> library = List.of(new JSONObject().put("_id","tmdb:9").put("type","series").put("state",state));
        for (boolean want : new boolean[]{false,true}) { // Stop Notifying, then Notify Me, from Calendar with both ids
            api.set(screen,byImdb,"tmdb:9",want);
            var shows = store.getList().getShows();
            assertEquals(1,shows.size());
            assertEquals("tt9",shows.get(0).getId());
            assertEquals("tmdb:9",shows.get(0).getTmdb());
            assertEquals(!want,shows.get(0).getMuted());
            long now = System.currentTimeMillis();
            assertEquals(want,ShowAlertKt.targets(store.getList(),library,true,now).stream().anyMatch(t -> t.getId().equals("tt9") || t.getId().equals("tmdb:9")));
        }
        api.set(screen,byImdb,null,false); // one id known: the other kept
        assertEquals("tmdb:9",store.getList().getShows().get(0).getTmdb());
        assertEquals(1,store.getList().getShows().size());
    }

    @Test public void alertsOffNeverStartsAJobOrReadsTheLibrary() {
        var screen = Robolectric.buildActivity(TestScreen.class).setup().get();
        var profile = Profiles.INSTANCE.add(screen,"Alice","fixture",0);
        var prefs = screen.getSharedPreferences("settings",0);
        prefs.edit().putBoolean("episodeAlerts@" + profile.getId(), false).apply();
        NotifyChecks.INSTANCE.cancel();
        NotifyChecks.INSTANCE.startEpisodes(screen,profile,new java.util.AbstractList<JSONObject>() {
            public int size() { return 1; }
            public JSONObject get(int i) { throw new AssertionError("read while off"); }
        });
        assertNull(getField(NotifyChecks.INSTANCE,"episodes"));
        assertFalse(prefs.contains("showing:Releases:notify:batch@" + profile.getId()));
    }

    @Test public void episodeBannerAndCardOpenTheExactGuideRowAndClearOnlyItsBadge() throws Exception {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        var profile = Profiles.INSTANCE.add(home,"Alice","fixture",0);
        setField(home,"profile",profile);
        setField(home,"page",getStaticField(Class.forName("dev.alder.MainActivity$Page"),"LIBRARY"));
        callInstanceMethod(home,"header");
        var store = NotifyMe.INSTANCE.store(home,"showing:Releases:notify@" + profile.getId());
        var episode = new TvEpisode("tt2",2,"Show",null,3,4,"Another Day",java.time.LocalDate.now());
        var entry = new EpisodeNotice(episode,now,true,false);
        assertTrue(store.write(new NotifyList(List.of(ready),now,0,0,Map.of(),List.of(entry))));
        callInstanceMethod(home,"readNotify");
        ListTitle card = notifyTitle(notifyEntry(home), "Show");
        assertTrue(String.valueOf(card.getLine2()), String.valueOf(card.getLine2()).contains("New Episode") && String.valueOf(card.getLine2()).contains("S3 E4"));
        NotifyMeKt.nowWatchable(home,List.of(entry.card()));
        String banner = words(home.findViewById(android.R.id.content));
        assertTrue(banner,banner.contains("NEW EPISODE") && banner.contains("S3 E4  •  Another Day"));
        MyListsView.Host lists = getField(home,"myListsHost");
        lists.openTitle(card, home); // OK on its poster in My Lists
        Intent details = shadowOf(home).getNextStartedActivity();
        assertEquals(DetailsActivity.class.getName(),details.getComponent().getClassName());
        assertEquals("series",details.getStringExtra("type"));
        assertEquals("tt2",details.getStringExtra("id"));
        assertEquals(3,details.getIntExtra("savedSeason",-1));
        assertEquals(4,details.getIntExtra("savedEpisode",-1));
        assertEquals(1,store.getList().getUnread());
        assertTrue(store.getList().find("tt2").getUnread());
    }

    @Test public void arrivalDoesNotTakeFocusAndExpires() {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        var focus = new TextView(home);
        focus.setFocusableInTouchMode(true);
        home.setContentView(focus);
        assertTrue(focus.requestFocus());
        var root = home.findViewById(android.R.id.content);
        NotifyMeKt.nowWatchable(home,List.of(ready,ready));
        assertTrue(focus.hasFocus());
        assertTrue(words(root).contains("READY NOW") && words(root).contains("+1"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertFalse(words(root).contains("READY NOW"));
        assertTrue(focus.hasFocus());
    }

    // Keep every socket on the fixture server. A separate unit test proves the real loopback exclusion.
    private TestScreen sourceFixture(java.net.ServerSocket server) throws Exception {
        var screen = Robolectric.buildActivity(TestScreen.class).setup().get();
        screen.getSharedPreferences("account",0).edit().putString("authKey","fixture").apply();
        setStaticField(Device.class, "known", new Device(true,true,false,false,1080));
        var manifest = new JSONObject().put("id","fixture" + server.getLocalPort()).put("name","Torrentio")
            .put("resources",new org.json.JSONArray().put("stream")).put("types",new org.json.JSONArray().put("movie"));
        var addon = new Addon(new JSONObject().put("transportUrl","https://fixture.invalid/manifest.json").put("manifest",manifest));
        setField(addon,"base","http://127.0.0.1:" + server.getLocalPort());
        Map<String,List<Addon>> cache = getField(Stremio.INSTANCE,"addonsCache");
        cache.put("fixture", List.of(addon));
        // No verdict or TMDB answer for it: Notify Me needs two release groups agreeing ([CinemaOnly.goodRule], 2026-12-19).
        ((Map<String,?>)getField(CinemaOnly.INSTANCE,"checks")).remove("tt1");
        ((Map<String,?>)getField(CinemaOnly.INSTANCE,"answers")).remove("tt1");
        var store = NotifyMe.INSTANCE.store(screen,"showing:Releases:notify@1");
        var due = new NotifyFilm("tt1","Movie One",now,"2026",null,null,20802L,0,0,0,false,false,null,null);
        assertTrue(store.write(new NotifyList(List.of(due),0,0,0,Map.of())));
        server.setSoTimeout(4000);
        return screen;
    }

    /** An add-on's answer: a good copy, big enough for any film, from each of [groups], all named [name] at [url]. */
    private static String goodBody(String name, String url, String... groups) throws Exception {
        var streams = new org.json.JSONArray();
        for (String g : groups) streams.put(new JSONObject().put("url",url).put("name",name)
            .put("description","Film.2026." + (name.startsWith("4K") ? "2160p" : "1080p") + ".WEB-DL-" + g)
            .put("behaviorHints",new JSONObject().put("videoSize",40_000_000_000L)));
        return new JSONObject().put("streams",streams).toString();
    }

    private static void reply(java.net.Socket client, String body) throws Exception {
        client.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body).getBytes());
    }

    private java.net.Socket request(TestScreen s, java.net.ServerSocket server) throws Exception {
        NotifyChecks.INSTANCE.start(s,null);
        NotifyChecks.INSTANCE.start(s,null);
        return receive(server);
    }

    private java.net.Socket receive(java.net.ServerSocket server) throws Exception {
        server.setSoTimeout(20);
        java.net.Socket client = null;
        for (int i=0;i<150 && client==null;i++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40));
            try { client=server.accept(); } catch (java.net.SocketTimeoutException pending) {}
        }
        assertNotNull(client);
        client.setSoTimeout(3000);
        var input = new java.io.BufferedReader(new java.io.InputStreamReader(client.getInputStream()));
        assertEquals("GET /stream/movie/tt1.json HTTP/1.1",input.readLine());
        while (!input.readLine().isEmpty()) {}
        return client;
    }

    @Test public void automaticCheckIsPrivateAndCoalesced() throws Exception {
        try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
            var s = sourceFixture(server);
            var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
            try (var client = request(s,server)) {
                String body = goodBody("4K WEB-DL","https://media.invalid/secret-marker","FLUX","BYNDR");
                client.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body).getBytes());
            }
            for (int i=0;i<200 && store.getList().getUnread()==0;i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            assertEquals(1,store.getList().getUnread());
            assertEquals("4K Web from Torrentio",store.getList().find("tt1").getSource());
            assertFalse(store.getList().encode().contains("secret-marker"));
            assertFalse(store.getList().encode().contains("Torrentio"));
            NotifyChecks.INSTANCE.start(s,"tt1");
            server.setSoTimeout(150);
            assertThrows(java.net.SocketTimeoutException.class,server::accept);
            NotifyMe.INSTANCE.leave(s);
        }
    }

    /** Neon MUST 2 / Fable MUST 2: the first film found, the check cut short before the next: the center has it, as the bell says. */
    @Test public void aCheckCutShortStillLogsWhatItFound() throws Exception {
        try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
            var s = sourceFixture(server);
            var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
            var first = store.getList().getFilms().get(0);
            var second = new NotifyFilm("tt2","Movie Two",now + 1,"2026",null,null,20802L,0,0,0,false,false,null,null);
            assertTrue(store.write(new NotifyList(List.of(first,second),0,0,0,Map.of())));
            assertTrue(NotifyLog.INSTANCE.writeStock(store,List.of())); // a history already there: nothing migrates to cover a miss
            try (var client = request(s,server)) {
                String body = goodBody("1080p WEB-DL","https://media.invalid/play","FLUX","BYNDR");
                client.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body).getBytes());
            }
            for (int i=0;i<200 && store.getList().getUnread()==0;i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            assertEquals(1,store.getList().getUnread());
            assertEquals(0,store.getList().find("tt2").getAttempt()); // waiting its turn
            NotifyMe.INSTANCE.leave(s); // a title page opened: the check stops before the second film
            assertNull(getField(NotifyChecks.INSTANCE,"active"));
            var log = NotifyLog.INSTANCE.read(store);
            assertEquals(1,log.size());
            assertEquals("tt1",log.get(0).getId());
            assertTrue(log.get(0).getUnread());
            assertEquals(1,NotifyLog.INSTANCE.unread(store)); // the bell's 1 has its row
        }
    }

    @Test public void cancelDuringTrickleDoesNotDeliverALateMatch() throws Exception {
        try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
            var s = sourceFixture(server);
            try (var client = request(s,server)) {
                client.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 400\r\n\r\n{".getBytes());
                Thread.sleep(30);
                NotifyMe.INSTANCE.leave(s);
                assertNull(getField(NotifyChecks.INSTANCE,"active"));
                // The provider keeps trickling bytes, so the inactivity timeout alone cannot save us.
                for (int i=0;i<20;i++) {
                    Thread.sleep(25);
                    try { client.getOutputStream().write(' '); } catch (java.net.SocketException closed) { break; }
                }
                try { assertEquals(-1,client.getInputStream().read()); }
                catch (java.net.SocketException closed) { assertEquals("Connection reset", closed.getMessage()); }
            }
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0,NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1").getList().getUnread());
        }
    }

    @Test public void cancelStalledHeadersClosesWithoutWaitingForBytes() throws Exception {
        stalledResponse(false);
    }

    @Test public void cancelDuringBlockedBodyReturnsImmediatelyWithoutOverlappingRequests() throws Exception {
        stalledResponse(true);
    }

    private void stalledResponse(boolean body) throws Exception {
        try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
            var s = sourceFixture(server);
            try (var client = request(s,server)) {
                if (body) {
                    client.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 400\r\n\r\n{".getBytes());
                    Thread.sleep(50);
                }
                long start = System.nanoTime();
                NotifyMe.INSTANCE.leave(s);
                assertTrue(System.nanoTime()-start < 250_000_000L);
                assertNull(getField(NotifyChecks.INSTANCE,"active"));
                if (body) {
                    // The host JDK synchronizes close with read. Assert immediate cancellation above and
                    // exclusion of new work during that lock, then measure peer EOF against the read timeout.
                    java.util.concurrent.atomic.AtomicBoolean busy = getField(NotifyChecks.INSTANCE,"inFlight");
                    if (busy.get()) {
                        NotifyChecks.INSTANCE.start(s,"tt1");
                        assertNull(getField(NotifyChecks.INSTANCE,"active"));
                    }
                    client.setSoTimeout(9000);
                }
                try { assertEquals(-1,client.getInputStream().read()); }
                catch (java.net.SocketException closed) { assertEquals("Connection reset",closed.getMessage()); }
            }
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0,NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1").getList().getUnread());
        }
    }

    @Test public void timeoutWaitsForSocketThenChecksNextProviderAndFinishesManualCheck() throws Exception {
        for (boolean hit : new boolean[]{true,false}) {
            try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
                var s = sourceFixture(server);
                addSecond(server);
                var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
                NotifyChecks.INSTANCE.start(s,"tt1");
                try (var slow = receive(server)) {
                    slow.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 400\r\n\r\n{".getBytes());
                    Thread.sleep(60);
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(8200));
                    assertNotNull(getField(NotifyChecks.INSTANCE,"active"));
                }
                try (var ok = receive(server)) {
                    String body = hit ? goodBody("1080p WEB-DL","https://media.invalid/play","FLUX","BYNDR") : "{\"streams\":[]}";
                    ok.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body).getBytes());
                }
                for (int i=0;i<200 && getField(NotifyChecks.INSTANCE,"active")!=null;i++) {
                    Thread.sleep(10);
                    shadowOf(Looper.getMainLooper()).idle();
                }
                var film = store.getList().find("tt1");
                assertTrue(film.getAttempt()>0);
                assertEquals(hit,film.getReady());
                assertEquals(!hit,film.getIncomplete());
                assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast()); // design C: no check toasts
                NotifyMe.INSTANCE.leave(s);
            }
        }
    }

    private void addSecond(java.net.ServerSocket server) throws Exception {
        Map<String,List<Addon>> cache = getField(Stremio.INSTANCE,"addonsCache");
        var first = cache.get("fixture").get(0);
        var second = new Addon(new JSONObject(first.getDescriptor().toString()).put("transportUrl","https://second.invalid/manifest.json"));
        setField(second,"base","http://127.0.0.1:"+server.getLocalPort());
        cache.put("fixture",List.of(first,second));
    }

    /** 2026-12-19: with no home date known, two add-ons' different groups make a match; the same group from both is a clean miss. */
    @Test public void notifyNeedsTwoGroupsAgreeingAcrossAddOns() throws Exception {
        for (boolean two : new boolean[]{true,false}) {
            try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
                var s = sourceFixture(server);
                addSecond(server);
                var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
                NotifyChecks.INSTANCE.start(s,"tt1");
                try (var first = receive(server)) { reply(first,goodBody("1080p WEB-DL","https://media.invalid/play","FLUX")); }
                try (var second = receive(server)) { reply(second,goodBody("1080p WEB-DL","https://media.invalid/play",two ? "BYNDR" : "FLUX")); }
                for (int i=0;i<200 && getField(NotifyChecks.INSTANCE,"active")!=null;i++) {
                    Thread.sleep(10);
                    shadowOf(Looper.getMainLooper()).idle();
                }
                var film = store.getList().find("tt1");
                assertTrue(film.getAttempt()>0);
                assertEquals(two,film.getReady());
                assertFalse(film.getIncomplete()); // both answered in full: a clean miss, not unknown
                if (two) assertEquals("1080p Web from Torrentio",film.getSource());
                NotifyMe.INSTANCE.leave(s);
            }
        }
    }

    @Test public void secondProviderWinsAfterAuthOrRateLimit() throws Exception {
        for (int code : new int[]{401,403,429}) {
            try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
                var s = sourceFixture(server);
                addSecond(server);
                try (var failed = request(s,server)) {
                    failed.getOutputStream().write(("HTTP/1.1 "+code+" Failed\r\nRetry-After: 31536000\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes());
                }
                try (var ok = receive(server)) {
                    String body = goodBody("1080p WEB-DL","https://media.invalid/play","FLUX","BYNDR");
                    ok.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body).getBytes());
                }
                var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
                for (int i=0;i<200 && store.getList().getUnread()==0;i++) {
                    Thread.sleep(10);
                    shadowOf(Looper.getMainLooper()).idle();
                }
                assertEquals(1,store.getList().getUnread());
                assertTrue(store.getList().getBatch()>0);
                assertEquals(0,store.getList().getCooldown());
                assertNull(getField(NotifyChecks.INSTANCE,"accountBlocked"));
                NotifyMe.INSTANCE.leave(s);
            }
        }
    }

    @Test public void providerCooldownSurvivesRestartWithoutBlockingProfile() throws Exception {
        try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
            var s = sourceFixture(server);
            try (var client = request(s,server)) {
                client.getOutputStream().write("HTTP/1.1 429 Slow Down\r\nRetry-After: 86400\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
            }
            var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
            for (int i=0;i<200 && store.getList().getRetries().isEmpty();i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            var fresh = new NotifyStore(s.getSharedPreferences("settings",0),store.getKey()).getList();
            assertEquals(0,fresh.getCooldown());
            assertTrue(fresh.getRetries().values().iterator().next() >= now + 86400000);
            assertTrue(fresh.find("tt1").getIncomplete());
            assertEquals(0,fresh.getUnread());
            NotifyChecks.INSTANCE.inventoryChanged("fixture");
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(store.getList().getRetries().isEmpty());
            NotifyMe.INSTANCE.leave(s);
        }
    }

    @Test public void notifyMeSetsAtOnceWithNoPrompt() {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        home.getSharedPreferences("account",0).edit().putString("authKey","fixture").apply();
        NotifyMe.INSTANCE.setScreen(home);
        slates().put("tmdb:2",new CinemaOnly.Slate(true,java.time.LocalDate.now().toEpochDay()+5,null)); // still to come
        NotifyMeKt.notifyToggle(home,new WatchTitle("tmdb:2","movie","Movie Two",null,null,"2026",null,List.of(),null,null,null,null),"tmdb:2");
        assertNull(ShadowDialog.getLatestDialog());
        assertTrue(NotifyMe.INSTANCE.isSet("tmdb:2"));
        NotifyMeKt.notifyToggle(home,new WatchTitle("tmdb:2","movie","Movie Two",null,null,"2026",null,List.of(),null,null,null,null),"tmdb:2");
        assertFalse(NotifyMe.INSTANCE.isSet("tmdb:2"));
        slates().remove("tmdb:2");
        NotifyMe.INSTANCE.leave(home);
    }

    private static void click(View root, String words) {
        View row = find(root, words);
        assertNotNull(words, row);
        (row.isClickable() ? row : (View)row.getParent()).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static TextView find(View v, String words) {
        if (v instanceof TextView && ((TextView)v).getText().toString().equals(words)) return (TextView)v;
        if (v instanceof ViewGroup) for (int i=0;i<((ViewGroup)v).getChildCount();i++) {
            TextView t = find(((ViewGroup)v).getChildAt(i),words);
            if (t != null) return t;
        }
        return null;
    }

    private static NotifyStore own(Screen s) { return NotifyMe.INSTANCE.store(s,Settings.INSTANCE.profileKey(s,"showing:Releases:notify")); }

    private static void press(android.app.Activity a, int code) {
        a.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,code));
        a.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,code));
    }

    private static void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    /** A title page with its column built (hidden until its reveal), as the app's first details answer builds it. */
    private DetailsActivity column(String id, boolean waiting) throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        var app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("account",0).edit().putString("authKey","fixture").commit();
        var a = Robolectric.buildActivity(DetailsActivity.class,new Intent().putExtra("id",id).putExtra("type","movie").putExtra("name","Arrival")).setup().get();
        var movie = new Meta(new JSONObject().put("type","movie").put("id",id).put("name","Arrival").put("releaseInfo","2026")
            .put("trailers",new org.json.JSONArray().put(new JSONObject().put("source","yt1").put("type","Trailer"))),null);
        setField(a,"meta",movie);
        setField(a,"waitingForCinema",waiting);
        setField(a,"logoSettled",true);
        callInstanceMethod(a,"showHero",ClassParameter.from(Meta.class,movie),ClassParameter.from(Failure.class,null),ClassParameter.from(HeroFocusState.class,null));
        return a;
    }

    /** Review must-fix 1: Sources, Back and a player that never starts keep a ready film in Notify Me; only a started one leaves. */
    @Test public void onlyAStartedPlayerTakesAFilmOutOfNotifyMe() throws Exception {
        var app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("account",0).edit().putString("authKey","fixture").commit();
        var a = Robolectric.buildActivity(DetailsActivity.class,new Intent().putExtra("id","tt2").putExtra("type","movie")).setup().get();
        assertTrue(own(a).write(new NotifyList(List.of(ready),now,0,0,Map.of())));
        setField(a,"notifyFilm",ready);
        // The title page: held Play (Sources, then Back) and Play (a player that fails, or is left before its picture).
        for (boolean pick : new boolean[]{true,false}) {
            callInstanceMethod(a,"openSources",ClassParameter.from(String.class,"tt2"),ClassParameter.from(boolean.class,false),
                ClassParameter.from(String.class,null),ClassParameter.from(String.class,null),ClassParameter.from(boolean.class,pick),
                ClassParameter.from(boolean.class,false), ClassParameter.from(boolean.class, false));
            Intent next = shadowOf(a).getNextStartedActivity();
            assertEquals(pick ? StreamsActivity.class.getName() : PlayerActivity.class.getName(),next.getComponent().getClassName());
            assertNotNull(own(a).getList().find("tt2"));
        }
        // My Lists' Play Now: the same.
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        boolean[] played = {false};
        NotifyMeKt.notifyMenu(home,new WatchTitle("tt2","movie","Movie Two",null,null,"2026",null,List.of(),null,null,null,null),
            () -> { played[0] = true; return kotlin.Unit.INSTANCE; });
        click(ShadowDialog.getLatestDialog().getWindow().getDecorView(),"Play Now");
        assertTrue(played[0]);
        assertNotNull(own(home).getList().find("tt2"));
        // The player's first picture, whichever route reached it: only then does it leave.
        NotifyMeKt.notifyPlayed(home,"tt2");
        assertNull(own(home).getList().find("tt2"));
    }

    /**
     * Review must-fix 2 and owner note 3: the dates on either side of the 400 ms deadline. Before it, the unseen Play does
     * nothing and the column opens on Notify Me; after it (a certificate rebuild at 350 ms keeps the one deadline), Play shows
     * and the dates swap it in place, Trailer keeping the focus, and Back still leaves.
     */
    @Test public void datesOnEitherSideOfTheDeadline() throws Exception {
        long today = java.time.LocalDate.now().toEpochDay();
        for (int at : new int[]{250,600}) {
            slates().remove("tt1");
            var a = column("tt1",true);
            idle(100);
            assertFalse((boolean)getField(a,"revealed"));
            assertTrue(((View)getField(a,"playButton")).requestFocus()); // the column opens on it
            press(a,android.view.KeyEvent.KEYCODE_DPAD_CENTER); // the provisional, unseen Play
            assertNull(shadowOf(a).getNextStartedActivity());
            if (at == 600) {
                idle(250);
                setField(a,"certificate","PG-13");
                callInstanceMethod(a,"showHero",ClassParameter.from(Meta.class,getField(a,"meta")),ClassParameter.from(Failure.class,null),ClassParameter.from(HeroFocusState.class,null));
                idle(60); // 410 ms: the first column's deadline, not 750
                assertTrue((boolean)getField(a,"revealed"));
                assertEquals("Play",((TextView)getField(a,"playButton")).getText().toString());
                View trailer = getField(a,"trailerButton");
                assertTrue(trailer.requestFocus());
                idle(190);
            } else {
                idle(150);
                assertFalse((boolean)getField(a,"revealed"));
            }
            slates().put("tt1",new CinemaOnly.Slate(true,today+5,today-1));
            callInstanceMethod(a,"cinemaAnswered");
            idle(50);
            assertTrue((boolean)getField(a,"revealed"));
            TextView primary = getField(a,"playButton");
            assertEquals("Notify Me",primary.getText().toString());
            if (at == 250) assertTrue(primary.isFocused());
            else assertTrue(((View)getField(a,"trailerButton")).isFocused());
            press(a,android.view.KeyEvent.KEYCODE_BACK);
            idle(50);
            assertTrue(a.isFinishing());
        }
        slates().remove("tt1");
    }

    /** Movies retain the release-date gate. The owner now offers recurring alerts for series. */
    @Test public void notifyMeOnlyForReleasesStillToCome() throws Exception {
        long today = java.time.LocalDate.now().toEpochDay();
        slates().put("tt5",new CinemaOnly.Slate(false,null,today-40)); // out: its date reached (I Play Rocky), add-ons or not
        slates().put("tt6",new CinemaOnly.Slate(true,today+3,today-10)); // in theaters, out in three days (Frostbite)
        slates().put("tt8",new CinemaOnly.Slate(true,today,today-10)); // its date is today: out
        slates().put("tt7",new CinemaOnly.Slate(true,today+3,null));
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        for (String id : new String[]{"tt5","tt6","tt7","tt8"}) {
            var title = new WatchTitle(id,id.equals("tt7") ? "series" : "movie","Film",null,null,"2026",null,List.of(),null,null,null,null);
            List<kotlin.Pair<String,?>> rows = callInstanceMethod(home,"posterActions$app",ClassParameter.from(WatchTitle.class,title),
                ClassParameter.from(kotlin.Pair.class,null),ClassParameter.from(String.class,null),ClassParameter.from(String.class,null),
                ClassParameter.from(Boolean.class,null),ClassParameter.from(kotlin.jvm.functions.Function0.class,(kotlin.jvm.functions.Function0<kotlin.Unit>)() -> kotlin.Unit.INSTANCE));
            assertEquals(id,id.equals("tt6") || id.equals("tt7"),rows.stream().anyMatch(r -> r.getFirst().equals("Notify Me")));
        }
        for (String id : new String[]{"tt5","tt6","tt8"}) {
            assertFalse(CinemaOnly.INSTANCE.waitsForDates$app(id,2026)); // known dates: no wait
            var a = column(id,false);
            // At once, by the dates alone: no verdict and no late swap.
            assertEquals(id,id.equals("tt6") ? "Notify Me" : "Play",((TextView)getField(a,"playButton")).getText().toString());
        }
        for (String id : new String[]{"tt5","tt6","tt7","tt8"}) slates().remove(id);
    }

    /** Review must-fix 4: a hit kept through an add-on change or an unfinished check is marked until it's confirmed again. */
    @Test public void aSourceNotReconfirmedIsMarkedAndGivesWayToTheDates() throws Exception {
        long today = java.time.LocalDate.now().toEpochDay();
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        var changed = new NotifyFilm("tt2","Movie Two",now,"2026",null,null,null,0,now,now,true,false,null,"4K · Web"); // add-ons changed
        var unfinished = new NotifyFilm("tt2","Movie Two",now,"2026",null,null,null,now+1,now,now,true,false,null,"4K · Web");
        assertTrue(ready.getVerified());
        assertTrue(changed.getLastKnown() && unfinished.getLastKnown());
        assertEquals("Ready Now",NotifyMeKt.notifyCorner(home,ready,false,today).getFirst());
        kotlin.Pair<String,String> corner = NotifyMeKt.notifyCorner(home,changed,false,today);
        assertEquals("Last Found",corner.getFirst());
        assertEquals("4K  •  Web",corner.getSecond());
        var a = Robolectric.buildActivity(DetailsActivity.class,new Intent().putExtra("id","tt2")).get();
        slates().put("tt2",new CinemaOnly.Slate(true,today+5,today-1));
        setField(a,"notifyFilm",ready);
        callInstanceMethod(a,"movieLayout");
        assertTrue((boolean)getField(a,"awaiting")); // owner: the date alone, even with a confirmed early copy
        setField(a,"notifyFilm",changed);
        callInstanceMethod(a,"movieLayout");
        assertTrue((boolean)getField(a,"awaiting"));
        slates().remove("tt2");
        callInstanceMethod(a,"movieLayout");
        kotlin.Pair<String,Integer> note = callInstanceMethod(a,"movieNote");
        assertEquals("Last found 4K  •  Web. Not confirmed since.",note.getFirst());
    }

    /**
     * Recheck must-fix 2 (owner: TMDB's date alone): a confirmed early copy keeps Notify Me while the date is to come, with
     * Sources beside it; the minute tick past midnight swaps in Play; a menu left open adds nothing then, and removes still.
     */
    @Test public void theDateAloneDecidesPastMidnightToo() throws Exception {
        long today = java.time.LocalDate.now().toEpochDay();
        slates().put("tt2",new CinemaOnly.Slate(true,today+1,null));
        var a = column("tt2",false);
        setField(a,"notifyFilm",ready);
        callInstanceMethod(a,"updateMovieStatus");
        assertEquals("Notify Me",((TextView)getField(a,"playButton")).getText().toString().replace("Notifying","Notify Me"));
        assertTrue((boolean)getField(a,"upcoming"));
        assertNotNull(getField(a,"guideButton")); // the early copy stays one press away
        slates().put("tt2",new CinemaOnly.Slate(true,today,null)); // midnight: the date is reached
        ((Runnable)getField(a,"endsTick")).run();
        assertEquals("Play",((TextView)getField(a,"playButton")).getText().toString());
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        var title = new WatchTitle("tt2","movie","Movie Two",null,null,"2026",null,List.of(),null,null,null,null);
        NotifyMeKt.notifyToggle(home,title,null); // the menu's Notify Me, pressed after midnight
        assertNull(own(home).getList().find("tt2"));
        slates().put("tt2",new CinemaOnly.Slate(true,today+1,null));
        NotifyMeKt.notifyToggle(home,title,null);
        assertNotNull(own(home).getList().find("tt2"));
        slates().put("tt2",new CinemaOnly.Slate(true,today,null));
        NotifyMeKt.notifyToggle(home,title,null); // Stop Notifying works whatever the date
        assertNull(own(home).getList().find("tt2"));
        slates().remove("tt2");
    }

    /** Recheck must-fix 5: OK does nothing while the column is unseen for any reason (here its certificate), dates in or not. */
    @Test public void okWaitsForTheWholeColumn() throws Exception {
        var a = column("tt1",false);
        setField(a,"revealed",false);
        assertTrue(((View)getField(a,"playButton")).requestFocus());
        press(a,android.view.KeyEvent.KEYCODE_DPAD_CENTER);
        assertNull(shadowOf(a).getNextStartedActivity());
    }

    /** Design rule 7: a Hold OK menu's heading sits at the left, in line with its choices. */
    @Test public void holdMenuHeadingsSitLeft() throws Exception {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        assertTrue(own(home).write(new NotifyList(List.of(waiting),0,0,0,Map.of())));
        var title = new WatchTitle("tt1","movie","Movie One",null,null,"2026",null,List.of(),null,null,null,null);
        NotifyMeKt.notifyMenu(home,title,() -> kotlin.Unit.INSTANCE);
        assertHeadingLeft("Movie One");
        NotifyMeKt.notifyEpisodeMenu(home,waiting,() -> kotlin.Unit.INSTANCE);
        assertHeadingLeft("Movie One");
        home.holdMenu$app(title,null,null,() -> kotlin.Unit.INSTANCE,null);
        assertHeadingLeft("Movie One");
    }

    private static void assertHeadingLeft(String name) {
        var dialog = ShadowDialog.getLatestDialog();
        var queue = new java.util.ArrayDeque<View>(List.of(dialog.getWindow().getDecorView()));
        while (!queue.isEmpty()) {
            View v = queue.remove();
            if (v instanceof TextView && ((TextView)v).getText().toString().startsWith(name)) {
                assertNotEquals(android.view.Gravity.CENTER_HORIZONTAL, ((TextView)v).getGravity() & android.view.Gravity.HORIZONTAL_GRAVITY_MASK);
                dialog.dismiss();
                return;
            }
            if (v instanceof ViewGroup) for (int i=0; i<((ViewGroup)v).getChildCount(); i++) queue.add(((ViewGroup)v).getChildAt(i));
        }
        fail("no heading " + name);
    }

    /** Recheck must-fix 6: a hit not reconfirmed (Last Found) is no Ready count, dot, Ready from Notify Me or Play Now. */
    @Test public void aLastFoundHitClaimsNothing() throws Exception {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        var kept = new NotifyFilm("tt4","Movie Four",now,"2026",null,null,null,0,now,now,true,true,null,"4K · Web");
        var list = new NotifyList(List.of(kept,ready),0,0,0,Map.of());
        assertEquals(1,list.getUnread()); // ready's alone
        assertSame(ready,list.sorted().get(0));
        assertTrue(own(home).write(list));
        NotifyMeKt.notifyMenu(home,new WatchTitle("tt4","movie","Movie Four",null,null,"2026",null,List.of(),null,null,null,null),
            () -> kotlin.Unit.INSTANCE);
        String menu = words(ShadowDialog.getLatestDialog().getWindow().getDecorView());
        assertFalse(menu,menu.contains("Play Now"));
        assertTrue(menu,menu.contains("Last found 4K  •  Web. Not confirmed since."));
    }

    /** Review must-fix 5: another film's verdict leaves this column alone; this film's own new date redraws its lines. */
    @Test public void unrelatedVerdictsLeaveTheColumnAlone() throws Exception {
        long today = java.time.LocalDate.now().toEpochDay();
        slates().put("tt1",new CinemaOnly.Slate(true,today+5,today-1));
        var a = column("tt1",false);
        LinearLayout facts = getField(a,"heroMetadata");
        View line = facts.getChildAt(0);
        TextView dateLine = callInstanceMethod(a,"getEndsAt");
        String previousDate = dateLine.getText().toString();
        slates().put("tt9",new CinemaOnly.Slate(true,today+2,null));
        callInstanceMethod(a,"verdictsChanged$app");
        assertSame(line,facts.getChildAt(0));
        assertEquals(previousDate, dateLine.getText().toString());
        slates().put("tt1",new CinemaOnly.Slate(true,today+6,today-1));
        callInstanceMethod(a,"verdictsChanged$app");
        // The title date now changes in place, independently of ratings and facts.
        assertSame(line,facts.getChildAt(0));
        assertFalse(previousDate.equals(dateLine.getText().toString()));
        TextView ends = callInstanceMethod(a,"getEndsAt");
        assertTrue(ends.getText().toString(),ends.getText().toString().contains(java.time.LocalDate.ofEpochDay(today+6).getDayOfMonth()+""));
        slates().remove("tt1"); slates().remove("tt9");
    }

    private static void frame(View v, String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600));
        still(v, name);
    }

    /** No idling: a home screen built without setup() can't run its posted work. */
    private static void still(View v, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        if (v.getWidth() == 0) {
            v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.AT_MOST));
            v.layout(0,0,1920,v.getMeasuredHeight());
        }
        var b = android.graphics.Bitmap.createBitmap(1920,1080,android.graphics.Bitmap.Config.ARGB_8888);
        var canvas = new android.graphics.Canvas(b);
        canvas.drawColor(0xFF000000);
        v.draw(canvas);
        try (var out = new java.io.FileOutputStream(new java.io.File(dir,name+".png"))) {
            b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
        }
    }

    /** Design C 3 and tbd-C a, b, c at 1920 × 1080: the title column in each waiting state, then Notifying. */
    @Test public void titleFrames() throws Exception {
        long today = java.time.LocalDate.now().toEpochDay();
        String[] names = {"c2-notify","c2-notifying","t0-theaters","t1-upcoming","t2-far"};
        for (int i = 0; i < names.length; i++) {
            var app = org.robolectric.RuntimeEnvironment.getApplication();
            app.getSharedPreferences("account",0).edit().putString("authKey","fixture").commit();
            var a = Robolectric.buildActivity(DetailsActivity.class, new Intent().putExtra("id","tt1").putExtra("type","movie").putExtra("name","Arrival")).setup().get();
            Long digital = i <= 1 ? Long.valueOf(today + 1) : i == 4 ? Long.valueOf(today + 92) : null;
            Long opens = i == 3 ? null : Long.valueOf(today - 30); // tbd-C c: in theaters, its date months away
            slates().put("tt1",new CinemaOnly.Slate(true,digital,opens));
            if (i == 1) setField(a,"notifyFilm",new NotifyFilm("tt1","Arrival",now,"2026",null,null,digital,0,0,0,false,false,null,null));
            var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Arrival").put("releaseInfo","2026")
                .put("runtime","116 min").put("genres",new org.json.JSONArray().put("Drama"))
                .put("description","Taking place after alien crafts land around the world, an expert linguist is recruited by the military to determine whether they come in peace or are a threat."),null);
            setField(a,"meta",movie);
            callInstanceMethod(a,"showHero",ClassParameter.from(Meta.class,movie),ClassParameter.from(Failure.class,null),ClassParameter.from(HeroFocusState.class,null));
            callInstanceMethod(a,"revealHero",ClassParameter.from(boolean.class,true));
            callInstanceMethod(a,"cancelStreamResolution"); // the loading veil the fixture's missing add-ons leave up
            TextView primary = getField(a,"playButton");
            primary.setFocusableInTouchMode(true);
            primary.requestFocus();
            assertEquals(i == 1 ? "Notifying" : "Notify Me", primary.getText().toString());
            View column = getField(a,"heroColumn");
            column.animate().cancel();
            column.setAlpha(1f);
            View loading = getField(a,"loadingView");
            loading.setVisibility(View.GONE);
            frame(a.getWindow().getDecorView(),"build-"+names[i]); // over black: the fixture has no art
            slates().remove("tt1");
        }
    }

    /** Design C 4 (My Lists' Notify Me row) and C 5 (the arrival notice), at 1920 × 1080. */
    @Test public void listAndNoticeFrames() throws Exception {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        var root = (FrameLayout) home.findViewById(android.R.id.content);
        NotifyMeKt.nowWatchable(home,List.of(ready,ready));
        frame(home.getWindow().getDecorView(),"build-c4-notice");
    }
}
