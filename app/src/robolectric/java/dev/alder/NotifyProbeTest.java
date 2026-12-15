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
public class NotifyProbeTest {
    public static class TestScreen extends Screen {}
    private final long now = System.currentTimeMillis();
    private final NotifyFilm ready = new NotifyFilm("tt2","Movie Two",now,"2026",null,null,null,now,now,now,true,true,"4K Web from Torrentio");
    private final NotifyFilm waiting = new NotifyFilm("tt1","Movie One",now,"2026",null,null,20802L,now,now,0,false,false,null);

    private static String words(View v) {
        if (v instanceof TextView) return ((TextView)v).getText().toString();
        var s = new StringBuilder();
        if (v instanceof ViewGroup) {
            var group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) s.append(words(group.getChildAt(i))).append('\n');
        }
        return s.toString();
    }

    @Test public void titlePillsAndSourceRestore() throws Exception {
        var activity = Robolectric.buildActivity(DetailsActivity.class, new Intent().putExtra("id","tt1")).get();
        var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Movie One"), null);
        for (NotifyFilm f : new NotifyFilm[]{null, waiting, ready}) {
            var stack = new LinearLayout(activity);
            setField(activity, "awaiting", f != ready);
            setField(activity, "reserveNote", true);
            setField(activity, "notifyFilm", f);
            callInstanceMethod(activity,"addWatch", ClassParameter.from(Meta.class,movie), ClassParameter.from(LinearLayout.class,stack));
            TextView primary = getField(activity,"playButton");
            assertEquals(f == null ? "Notify Me" : f == waiting ? "Notifying" : "Play", primary.getText().toString());
            assertTrue(primary.isFocusable());
            assertEquals(f != ready, words(stack).contains("Sources"));
            if (f == ready) assertTrue(words(stack).contains("4K Web from Torrentio"));
        }
    }

    @Test public void stableFocusedButtonAndReleaseDates() throws Exception {
        var a = Robolectric.buildActivity(DetailsActivity.class, new Intent().putExtra("id","tt1")).get();
        var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Movie One"),null);
        var stack = new LinearLayout(a);
        a.setContentView(stack);
        callInstanceMethod(a,"movieLayout");
        callInstanceMethod(a,"addWatch",ClassParameter.from(Meta.class,movie),ClassParameter.from(LinearLayout.class,stack));
        TextView bell = getField(a,"guideButton"), play = getField(a,"playButton");
        bell.setFocusableInTouchMode(true);
        assertTrue(bell.requestFocus());
        setField(a,"notifyFilm",waiting);
        callInstanceMethod(a,"updateMovieStatus");
        callInstanceMethod(a,"movieLayout");
        assertSame(bell, getField(a,"guideButton"));
        assertSame(play, getField(a,"playButton"));
        assertTrue(bell.isFocused());
        assertEquals("Notifying",bell.getText().toString());
        assertEquals("Play",play.getText().toString());
        String far = callInstanceMethod(a,"digitalDate",ClassParameter.from(long.class,java.time.LocalDate.of(2027,3,16).toEpochDay()),
                ClassParameter.from(long.class,java.time.LocalDate.of(2026,12,14).toEpochDay()));
        assertEquals("Mar 16, 2027 (In 3 Months)",far);
    }

    @Test public void cinemaDayAndUpcomingDoNotContradictTheFacts() throws Exception {
        var movie = new Meta(new JSONObject().put("type","movie").put("id","tt1").put("name","Movie One"),null);
        Map<String,CinemaOnly.Check> checks = getField(CinemaOnly.INSTANCE,"checks");
        long today = java.time.LocalDate.now().toEpochDay();
        for (int state=0;state<3;state++) {
            var a = Robolectric.buildActivity(DetailsActivity.class,new Intent().putExtra("id","tt1")).get();
            checks.put("tt1",new CinemaOnly.Check("cinema",state==0?today+5:null,now,1,2026,state==2?null:today-1));
            callInstanceMethod(a,"movieLayout");
            var stack = new LinearLayout(a);
            callInstanceMethod(a,"addWatch",ClassParameter.from(Meta.class,movie),ClassParameter.from(LinearLayout.class,stack));
            TextView ends = callInstanceMethod(a,"getEndsAt");
            String label = ends.getText().toString();
            if (state==0) assertTrue(label,label.startsWith("Digital Release · ") && !label.contains("TBD"));
            else assertEquals(state==1?"Digital Release TBD":"Release Date TBD",label);
            assertEquals(state!=2,words(stack).contains("Sources"));
            LinearLayout facts = callInstanceMethod(a,"buildMetadataRow",ClassParameter.from(Meta.class,movie),
                ClassParameter.from(LinearLayout.class,null),ClassParameter.from(List.class,null));
            assertTrue(words(facts),words(facts).contains(state==2?"Upcoming":"In Theaters Only"));
        }
        checks.remove("tt1");
    }

    @Test public void hiddenTabShortcutLastsOnlyForThatVisit() throws Exception {
        var source = Robolectric.buildActivity(TestScreen.class).setup().get();
        Settings.INSTANCE.setTabShown(source,"library",false);
        NotifyMe.INSTANCE.open(source);
        Intent route = shadowOf(source).getNextStartedActivity();
        assertEquals("My Alder",route.getStringExtra("page"));
        var home = Robolectric.buildActivity(MainActivity.class,route).get();
        var page = Class.forName("dev.alder.MainActivity$Page");
        setField(home,"page",getStaticField(page,"LIBRARY"));
        assertTrue((boolean)callInstanceMethod(home,"viaNotify"));
        assertFalse(Settings.INSTANCE.tabShown(home,"library"));
        setField(home,"page",getStaticField(page,"HOME"));
        assertFalse((boolean)callInstanceMethod(home,"viaNotify"));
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
        TextView tab = nav.get(library);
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
        assertEquals("My Lists, 1 New", tab.getContentDescription());
        TextView badge = getField(home,"notifyBadge"), other = getField(home,"friendBadge");
        assertEquals(View.VISIBLE,badge.getVisibility());
        assertTrue(params.getMarginEnd()>0);
        assertSame(badge.getTypeface(),other.getTypeface());
        assertEquals(badge.getTextSize(),other.getTextSize(),0);
        assertNull(tab.getCompoundDrawablesRelative()[2]);
        header.measure(spec,View.MeasureSpec.makeMeasureSpec(120,View.MeasureSpec.EXACTLY));
        header.layout(0,0,1920,120);
        assertTrue(width>0);
        assertEquals(width,tab.getWidth());
        assertEquals(before,tab.getLeft());
        var column = new LinearLayout(home);
        callInstanceMethod(home,"drawNotifyList",ClassParameter.from(LinearLayout.class,column),ClassParameter.from(Object.class,null));
        String list = words(column);
        assertTrue(list, list.contains("Notify Me") && list.contains("1 Ready") && list.contains("1 Waiting"));
        assertTrue(list, list.indexOf("Watch Now") < list.lastIndexOf("Waiting"));
        MediaCardView first = column.findViewWithTag("notify:tt2"), second = column.findViewWithTag("notify:tt1");
        assertEquals(Images.CardLook.COLOUR,first.getLook());
        assertEquals(Images.CardLook.GREY,second.getLook());
        assertTrue(first.getContentDescription().toString().contains("4K Web from Torrentio"));
        assertTrue(second.getContentDescription().toString().contains("2026"));
        setField(home,"page",getStaticField(pageClass,"HOME"));
        var host = new FrameLayout(home);
        var content = new LinearLayout(home);
        content.addView(host);
        setField(home,"content",content);
        setField(home,"notifyHome",host);
        callInstanceMethod(home,"drawNotifyHome");
        assertTrue(words(host).contains("Ready from Notify Me"));
        assertNull(host.findViewWithTag("notify:tt1"));
        assertTrue(store.write(store.getList().read("tt2")));
        callInstanceMethod(home,"readNotify");
        callInstanceMethod(home,"drawNotifyHome");
        assertNull(tab.getCompoundDrawablesRelative()[2]);
        assertEquals(View.INVISIBLE,badge.getVisibility());
        assertEquals(0,params.getMarginEnd());
        assertEquals(0,content.getChildCount());
        assertEquals(2,store.getList().getFilms().size());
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
        assertTrue(words(root).contains("NOW WATCHABLE") && words(root).contains("+1"));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertFalse(words(root).contains("NOW WATCHABLE"));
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
        var store = NotifyMe.INSTANCE.store(screen,"showing:Releases:notify@1");
        var due = new NotifyFilm("tt1","Movie One",now,"2026",null,null,20802L,0,0,0,false,false,null);
        assertTrue(store.write(new NotifyList(List.of(due),0,0,0,Map.of())));
        server.setSoTimeout(4000);
        return screen;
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
                String body = "{\"streams\":[{\"url\":\"https://media.invalid/secret-marker\",\"name\":\"4K WEB-DL\"}]}";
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
                    String body = hit ? "{\"streams\":[{\"url\":\"https://media.invalid/play\",\"name\":\"1080p WEB-DL\"}]}" : "{\"streams\":[]}";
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
                if (!hit) assertEquals("Check Incomplete",org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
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

    @Test public void secondProviderWinsAfterAuthOrRateLimit() throws Exception {
        for (int code : new int[]{401,403,429}) {
            try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
                var s = sourceFixture(server);
                addSecond(server);
                try (var failed = request(s,server)) {
                    failed.getOutputStream().write(("HTTP/1.1 "+code+" Failed\r\nRetry-After: 31536000\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes());
                }
                try (var ok = receive(server)) {
                    String body = "{\"streams\":[{\"url\":\"https://media.invalid/play\",\"name\":\"1080p WEB-DL\"}]}";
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

    @Test public void firstUseCancelKeepsListEmpty() {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        home.getSharedPreferences("account",0).edit().putString("authKey","fixture").apply();
        NotifyMe.INSTANCE.setScreen(home);
        assertFalse(NotifyMe.INSTANCE.toggle("tmdb:2"));
        var dialog = ShadowDialog.getLatestDialog();
        String privacy = words(dialog.getWindow().getDecorView());
        assertTrue(privacy.contains("movie IDs"));
        assertTrue(privacy.contains("My Lists or the Release Calendar"));
        dialog.cancel();
        assertFalse(NotifyMe.INSTANCE.isSet("tmdb:2"));
        NotifyMe.INSTANCE.leave(home);
    }
}
