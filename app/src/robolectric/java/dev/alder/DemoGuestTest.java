package dev.alder;

import android.app.Application;
import android.content.pm.PackageInfo;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;

/** Quick Settings › Demo as Guest (RoomDemo.kt): a row in a "demo" build only; On, the whole demo is a guest's. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
public class DemoGuestTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private ActivityController<SettingsActivity> controller;

    @After public void off() {
        if (controller != null) controller.pause().stop().destroy();
        RoomPlayDemo.INSTANCE.stop(app);
        RoomPlayDemo.INSTANCE.setOnClosed(null);
        RoomPlayDemo.INSTANCE.setOpening(null);
        RoomPlayDemo.INSTANCE.setLobbyHost(true);
        RoomPlayUi.INSTANCE.setActions(null);
        RoomDemo.INSTANCE.leaveRoom();
        RoomUi.INSTANCE.setActions(null);
        RoomUi.INSTANCE.setAvailable(false);
    }

    private void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    private void guest(boolean on) { app.getSharedPreferences("settings", 0).edit().putBoolean("demoGuest", on).commit(); }

    private RoomPlay play() { return RoomPlayUi.INSTANCE.getState(); }

    /** Settings as [version] opens it: the rows of Quick Settings, then (after "/") Advanced's. */
    private List<String> rows(String version) throws Exception {
        PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
        info.versionName = version;
        shadowOf(app.getPackageManager()).installPackage(info);
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        controller = Robolectric.buildActivity(SettingsActivity.class).setup();
        shadowOf(Looper.getMainLooper()).idle();
        SettingsActivity activity = controller.get();
        List<String> labels = new ArrayList<>();
        java.util.Map<?, View> groups = getField(activity, "groupViews");
        for (java.util.Map.Entry<?, View> group : groups.entrySet()) {
            String name = group.getKey().toString();
            if (!name.equals("QUICK") && !name.equals("ADVANCED")) continue;
            if (name.equals("QUICK") && group.getValue().getVisibility() != View.VISIBLE) { labels.add("/"); continue; }
            group.getValue().requestFocus();
            shadowOf(Looper.getMainLooper()).idle();
            labels(getField(activity, "detailRows"), labels);
            if (name.equals("QUICK")) labels.add("/");
        }
        return labels;
    }

    private static void labels(View v, List<String> out) {
        if (v.getClass().getName().endsWith("$SettingView")) { out.add(getField(v, "label")); return; }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) labels(((ViewGroup) v).getChildAt(i), out);
    }

    @Test public void aReleaseBuildHasNoSwitchEvenWhenItWasLeftOn() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        guest(true);
        List<String> rows = rows("1.4-chadflix.26");
        assertFalse(rows.toString(), rows.contains(app.getString(R.string.demo_guest)));
        assertEquals("no Quick Settings page for it either", "/", rows.get(0));
        RoomDemoKt.installRoomDemo(app);
        assertNull("and no demo to read it", RoomUi.INSTANCE.getActions());
    }

    @Test public void aDemoBuildShowsTheSwitchInQuickSettingsOffAtFirst() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        List<String> rows = rows("1.4-chadflix.26-wt-demo17");
        String label = app.getString(R.string.demo_guest);
        assertEquals("Demo as Guest", label);
        assertEquals(List.of(app.getString(R.string.quick_reorder), label, "/"), rows.subList(0, 3));
        assertEquals("and at the end of Advanced", label, rows.get(rows.size() - 2));
        assertFalse(RoomDemoKt.demoAsGuest(app));
        // OK on the row in Quick Settings turns it on.
        java.util.Map<?, View> groups = getField(controller.get(), "groupViews");
        for (java.util.Map.Entry<?, View> group : groups.entrySet()) if (group.getKey().toString().equals("QUICK")) group.getValue().requestFocus();
        shadowOf(Looper.getMainLooper()).idle();
        ((ViewGroup) getField(controller.get(), "detailRows")).findViewWithTag("demoGuest").performClick();
        assertTrue(RoomDemoKt.demoAsGuest(app));
    }

    @Test public void onTheRoomsMovieIsAGuestsAndStaysOneUntilTheRoomCloses() {
        guest(true);
        Boolean[] closed = {null};
        RoomPlayDemo.INSTANCE.setOnClosed(ended -> { closed[0] = ended; return kotlin.Unit.INSTANCE; }); // as the lobby demo's host
        RoomPlayDemo.INSTANCE.setOpening("tt1"); RoomPlayDemo.INSTANCE.start(app, new android.content.Intent().putExtra("demoRoom", "tt1"), null);
        assertTrue("a guest, even from a lobby you hosted", play().getGuest());
        assertFalse(play().getCanSeek());
        Seat first = play().getHost();
        assertFalse(first.getYou());
        assertEquals("no room code for a guest", "", play().getCode());
        idle(20_100);
        assertEquals("the host paused", first.getId(), play().getPausedBy().getWho().getId());
        idle(6_000);
        assertNull("and plays again", play().getPausedBy());
        idle(9_500); // 35.6 s
        assertFalse("the room waits for a friend", play().getHold().getWho().getYou());
        idle(17_000); // 52.6 s
        assertTrue("then for you", play().getHold().getWho().getYou());
        idle(6_000); // 58.6 s
        assertNull(play().getHold());
        idle(6_000); // 64.6 s
        assertEquals(NoticeKind.TRACK_MISSING, play().getNotice().getKind());
        idle(8_000); // 72.6 s
        assertEquals(Link.LOST, play().getLink());
        idle(5_000); // 77.6 s
        assertNull(play().getLink());
        assertEquals(NoticeKind.BACK_IN_ROOM, play().getNotice().getKind());
        idle(7_000); // 84.6 s
        assertFalse("the host is reconnecting", play().getHostAway().getLeft());
        idle(8_000); // 92.6 s
        assertNull(play().getHostAway());
        assertEquals(NoticeKind.HOST_BACK, play().getNotice().getKind());
        idle(12_000); // 104.6 s
        assertTrue("the host left", play().getHostAway().getLeft());
        assertEquals(25, play().getHostAway().getSeconds());
        idle(25_000); // 129.6 s
        assertEquals(NoticeKind.NEW_HOST, play().getNotice().getKind());
        assertFalse("a friend is the new host, not you", play().getHost().getYou());
        assertNotEquals(first.getId(), play().getHost().getId());
        assertTrue(play().getGuest());
        assertFalse(play().getClosed());
        idle(136_000); // the second time round: its host leaves too
        assertTrue(play().getGuest());
        assertFalse(play().getClosed());
        idle(7_000); // 272.6 s
        assertTrue("the host ended the room", play().getClosed());
        assertTrue(play().getGuest());
        RoomPlayDemo.INSTANCE.leave(); // Exit on Room Closed
        RoomPlayDemo.INSTANCE.stop(app);
        assertEquals("the lobby hears the room is gone", Boolean.TRUE, closed[0]);
    }

    @Test public void offTheLobbysRoleGoesIntoThePlayer() {
        RoomPlayDemo.INSTANCE.setOnClosed(ended -> kotlin.Unit.INSTANCE);
        RoomPlayDemo.INSTANCE.setLobbyHost(false); // a room joined with a code
        RoomPlayDemo.INSTANCE.setOpening("tt1"); RoomPlayDemo.INSTANCE.start(app, new android.content.Intent().putExtra("demoRoom", "tt1"), null);
        assertTrue(play().getGuest());
        idle(130_000);
        assertTrue("Off: you are the new host when the host leaves, as before", play().getCanSeek());
        RoomPlayDemo.INSTANCE.stop(app);
        RoomPlayUi.INSTANCE.setActions(null);
        RoomPlayDemo.INSTANCE.setOnClosed(ended -> kotlin.Unit.INSTANCE);
        RoomPlayDemo.INSTANCE.setLobbyHost(true); // a room you made
        RoomPlayDemo.INSTANCE.setOpening("tt1"); RoomPlayDemo.INSTANCE.start(app, new android.content.Intent().putExtra("demoRoom", "tt1"), null);
        assertTrue(play().getCanSeek());
    }

    @Test public void onHostMovieOpensAPretendHostsRoom() throws Exception {
        guest(true);
        Profiles.INSTANCE.add(app, "Alice", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        RoomDemo.INSTANCE.enable(app);
        RoomDemo.INSTANCE.useFile(new Stream("demo.mkv", "", "https://files.test/demo.mkv", java.util.Collections.emptyMap(), 9_000_000_000L, "demo.mkv", null, null));
        assertEquals(RoomStep.CHECKING, RoomUi.INSTANCE.getStep());
        idle(1_500);
        assertNull(RoomUi.INSTANCE.getStep());
        RoomState room = RoomUi.INSTANCE.getState();
        assertFalse("a guest in the lobby", room.isHost());
        assertTrue("of a friend's room", room.getSeats().get(0).getHost() && !room.getSeats().get(0).getYou());
        guest(false);
        RoomDemo.INSTANCE.leaveRoom();
        RoomDemo.INSTANCE.useFile(new Stream("demo.mkv", "", "https://files.test/demo.mkv", java.util.Collections.emptyMap(), 9_000_000_000L, "demo.mkv", null, null));
        idle(3_000);
        assertTrue("Off: your own room, as before", RoomUi.INSTANCE.getState().isHost());
    }
}
