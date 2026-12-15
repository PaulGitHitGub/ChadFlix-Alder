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
            setField(activity, "notifyFilm", f);
            callInstanceMethod(activity,"addWatch", ClassParameter.from(Meta.class,movie), ClassParameter.from(LinearLayout.class,stack));
            TextView primary = getField(activity,"playButton");
            assertEquals(f == null ? "Notify Me" : f == waiting ? "Notifying" : "Play", primary.getText().toString());
            assertTrue(primary.isFocusable());
            assertEquals(f != ready, words(stack).contains("Sources"));
            if (f == ready) assertTrue(words(stack).contains("4K Web from Torrentio"));
        }
    }

    @Test public void collectionBadgeReadAndHomeRow() throws Exception {
        var home = Robolectric.buildActivity(MainActivity.class).get();
        var pageClass = Class.forName("dev.alder.MainActivity$Page");
        Object library = getStaticField(pageClass, "LIBRARY");
        TextView tab = new TextView(home);
        tab.setText("My Lists");
        Map<Object,TextView> nav = getField(home,"navItems");
        nav.put(library,tab);
        setField(home,"profile",new Profile("1","Alice",0,"fixture",null));
        setField(home,"header",new FrameLayout(home));
        setField(home,"page",library);
        var store = NotifyMe.INSTANCE.store(home,"showing:Releases:notify@1");
        assertTrue(store.write(new NotifyList(List.of(waiting, ready),now,0,0)));
        assertTrue(home.getSharedPreferences("settings",0).contains("showing:Releases:notify@1"));
        NotifyList shown = callInstanceMethod(home,"readNotify");
        assertEquals(1,shown.getUnread());
        assertEquals("My Lists, 1 New", tab.getContentDescription());
        assertNotNull(tab.getCompoundDrawablesRelative()[2]);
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
        assertTrue(store.write(new NotifyList(List.of(due),0,0,0)));
        server.setSoTimeout(4000);
        return screen;
    }

    private java.net.Socket request(TestScreen s, java.net.ServerSocket server) throws Exception {
        NotifyChecks.INSTANCE.start(s,null);
        NotifyChecks.INSTANCE.start(s,null);
        for (int i=0;i<200;i++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20));
            if (NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1").getList().getBatch() > 0) break;
            Thread.sleep(10);
        }
        var client = server.accept();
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

    @Test public void tooManyRequestsStopsTheBatchAcrossRestart() throws Exception {
        try (var server = new java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))) {
            var s = sourceFixture(server);
            try (var client = request(s,server)) {
                client.getOutputStream().write("HTTP/1.1 429 Slow Down\r\nRetry-After: 86400\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
            }
            var store = NotifyMe.INSTANCE.store(s,"showing:Releases:notify@1");
            for (int i=0;i<200 && store.getList().getCooldown()==0;i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            var fresh = new NotifyStore(s.getSharedPreferences("settings",0),store.getKey()).getList();
            assertTrue(fresh.getCooldown() >= now + 86400000);
            assertTrue(fresh.find("tt1").getIncomplete());
            assertEquals(0,fresh.getUnread());
            NotifyMe.INSTANCE.leave(s);
        }
    }

    @Test public void firstUseCancelKeepsListEmpty() {
        var home = Robolectric.buildActivity(TestScreen.class).setup().get();
        home.getSharedPreferences("account",0).edit().putString("authKey","fixture").apply();
        NotifyMe.INSTANCE.setScreen(home);
        assertFalse(NotifyMe.INSTANCE.toggle("tmdb:2"));
        var dialog = ShadowDialog.getLatestDialog();
        assertTrue(words(dialog.getWindow().getDecorView()).contains("movie IDs"));
        dialog.cancel();
        assertFalse(NotifyMe.INSTANCE.isSet("tmdb:2"));
        NotifyMe.INSTANCE.leave(home);
    }
}
