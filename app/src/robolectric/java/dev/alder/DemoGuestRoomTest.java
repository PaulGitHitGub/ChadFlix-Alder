package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import androidx.media3.exoplayer.ExoPlayer;
import java.io.File;
import java.io.FileOutputStream;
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
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

/**
 * Demo as Guest (exp11 TV, 2026-12-18): the file you picked is the room's, the pretend host never wears your colour, the room
 * has the lobby's people, and Room Closed stops the film behind it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DemoGuestRoomTest {
    private final Application app = RuntimeEnvironment.getApplication();
    private ExoPlayer player;
    private ActivityController<LobbyActivity> lobby;

    @After public void off() {
        if (lobby != null) lobby.pause().stop().destroy();
        RoomPlayDemo.INSTANCE.stop(app);
        RoomPlayDemo.INSTANCE.setOnClosed(null);
        RoomPlayDemo.INSTANCE.setOpening(null);
        RoomPlayDemo.INSTANCE.setLobbyHost(true);
        RoomPlayUi.INSTANCE.setActions(null);
        RoomDemo.INSTANCE.leaveRoom();
        setField(RoomDemo.INSTANCE, "lastStream", null);
        RoomUi.INSTANCE.setActions(null);
        RoomUi.INSTANCE.setAvailable(false);
        RoomUi.INSTANCE.setMovie(null);
        if (player != null) player.release();
    }

    private void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    private RoomPlay play() { return RoomPlayUi.INSTANCE.getState(); }

    /** Justin, in the palette's first colour (the pretend host's before), picks a file with Demo as Guest On. */
    private Stream pickAsGuest() {
        app.getSharedPreferences("settings", 0).edit().putBoolean("demoGuest", true).commit();
        Profiles.INSTANCE.add(app, "Justin", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        RoomDemo.INSTANCE.enable(app);
        RoomUi.INSTANCE.setMovie(new RoomMovie("tt0816692", "Interstellar", "PG-13", List.of("2014", "Adventure", "2h 49m"), null, null));
        Stream picked = new Stream("1080p Blu-ray", "8 GB", "https://example.invalid/film-1080p.mkv", java.util.Map.of(), 8L << 30,
            "Film.1080p.BluRay.mkv", null, null);
        RoomDemo.INSTANCE.useFile(picked);
        idle(1_600); // Checking Source…, then the pretend host's lobby
        return picked;
    }

    private static List<String> names(List<Seat> seats) {
        List<String> out = new ArrayList<>();
        for (Seat s : seats) out.add(s.getName());
        return out;
    }

    @Test public void theGuestsPickIsTheRoomsFile() {
        Stream picked = pickAsGuest();
        assertFalse(RoomUi.INSTANCE.getState().isHost());
        assertSame("the file this TV plays when the countdown ends", picked, getField(RoomDemo.INSTANCE, "lastStream"));
        assertTrue("the lobby line names it", RoomUi.INSTANCE.getState().getFacts().contains("1080p Blu-ray"));
    }

    @Test public void theHostNeverWearsYourColourAndTheRoomHasTheLobbysPeople() throws Exception {
        Stream picked = pickAsGuest();
        List<Seat> seats = RoomUi.INSTANCE.getState().getSeats();
        Seat you = null;
        for (Seat s : seats) if (s.getYou()) you = s;
        assertNotNull(you);
        assertTrue(seats.get(0).getHost());
        for (Seat s : seats) if (!s.getYou()) assertNotEquals(s.getName() + " in your colour", you.getColor(), s.getColor());
        lobby = Robolectric.buildActivity(LobbyActivity.class).setup();
        idle(600);
        frame("guest-lobby-colours", lobby.get().getWindow().getDecorView());
        // The countdown opens the player: the room is the lobby's people, in the lobby's colours.
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        idle(10_100);
        Intent started = shadowOf(app).getNextStartedActivity();
        assertNotNull(started);
        // End to end (exp12, review SHOULD 3): the file picked in the lobby is the one the room's player loads, straight to the
        // player as the file list's pick, not a Best Match of its own. PlayerActivity.onCreate reads "sources" this way.
        assertEquals("straight to the player", PlayerActivity.class.getName(), started.getComponent().getClassName());
        org.json.JSONArray sources = new org.json.JSONArray(started.getStringExtra("sources"));
        assertEquals("that file alone", 1, sources.length());
        Stream loaded = Stream.Companion.read(sources.getJSONObject(0));
        assertEquals("the lobby's pick", picked.getUrl(), loaded.getUrl());
        assertEquals(picked.getFilename(), loaded.getFilename());
        player = new ExoPlayer.Builder(app).build();
        RoomPlayDemo.INSTANCE.start(app, started, player);
        List<Seat> room = new ArrayList<>();
        for (Viewer v : play().getViewers()) room.add(v.getSeat());
        assertEquals(names(seats), names(room));
        for (int i = 0; i < seats.size(); i++) assertEquals(seats.get(i).getName(), seats.get(i).getColor(), room.get(i).getColor());
        assertTrue("the lobby's host hosts the room", room.get(0).getHost());
    }

    @Test public void roomClosedStopsTheFilmAndContinueAlonePlaysIt() {
        app.getSharedPreferences("settings", 0).edit().putBoolean("demoGuest", true).commit();
        player = new ExoPlayer.Builder(app).build();
        player.setPlayWhenReady(true);
        RoomPlayDemo.INSTANCE.setOnClosed(ended -> kotlin.Unit.INSTANCE);
        RoomPlayDemo.INSTANCE.setOpening("t");
        RoomPlayDemo.INSTANCE.start(app, new Intent().putExtra("demoRoom", "t"), player);
        idle(271_000); // the second time round, just before its host ends the room (272 s)
        assertFalse(play().getClosed());
        assertTrue("playing up to then", player.getPlayWhenReady());
        idle(1_600);
        assertTrue("Room Closed", play().getClosed());
        assertFalse("the film stops behind the card", player.getPlayWhenReady());
        RoomPlayDemo.INSTANCE.continueAlone();
        assertTrue("Continue Alone plays it on", player.getPlayWhenReady());
    }

    /** A lobby of two others: the room adds one more whose name is not already there. */
    @Test public void aSmallLobbyIsPaddedWithANewName() {
        RoomUi.INSTANCE.show(RoomFixturesKt.roomFixture("Interstellar", List.of("2014"), List.of(
            new Seat("p0", "Alex", 0xFF2E9A62, SeatStatus.READY, true, false, null),
            new Seat("me", "Justin", 0xFFD2692B, SeatStatus.READY, false, true, null),
            new Seat("p1", "Priya", 0xFF3D76D6, SeatStatus.READY, false, false, null)), null, null, null, null, false, false));
        RoomPlayDemo.INSTANCE.setLobbyHost(false);
        RoomPlayDemo.INSTANCE.setOnClosed(ended -> kotlin.Unit.INSTANCE);
        RoomPlayDemo.INSTANCE.setOpening("t");
        RoomPlayDemo.INSTANCE.start(app, new Intent().putExtra("demoRoom", "t"), null);
        List<String> names = new ArrayList<>();
        for (Viewer v : play().getViewers()) if (!v.getSeat().getYou()) names.add(v.getSeat().getName());
        assertEquals(3, names.size());
        assertEquals(List.of("Alex", "Priya"), names.subList(0, 2));
        assertEquals("no name twice", 3, new java.util.HashSet<>(names).size());
    }

    /** [view] at 1920 x 1080, into -PvoiceFrames. */
    private static void frame(String name, View view) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        view.draw(c);
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }
}
