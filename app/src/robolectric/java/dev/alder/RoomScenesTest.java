package dev.alder;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import static org.robolectric.util.ReflectionHelpers.*;

/**
 * Watch Together's first screens at 1920 x 1080 with fixture data: Home's Join Room, the title page's Watch Together, Host
 * Movie, Join Room, the lobby and its countdown. With -PvoiceFrames (a folder) each scene is saved under the reference's own
 * name (G2-join-partial.png ...); with -PvoiceArt (the design's refs/img folder) the title's backdrop and logo are the mock's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RoomScenesTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private final List<String> calls = new ArrayList<>();
    private ActivityController<?> controller;

    private static final int MAYA = 0xFFF3D9B1, SAM = 0xFF8FA39A, PRIYA = 0xFFC98E6A, JORDAN = 0xFFA6A2BD, ALEX = 0xFFD3A66B,
        CASEY = 0xFF8FA39A, ROBIN = 0xFFC98E6A;

    @Before public void setup() throws Exception {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        JSONArray profiles = new JSONArray().put(new JSONObject()
            .put("id", "p1").put("name", "Alex").put("color", ALEX).put("authKey", "room-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "room-fixture").commit();
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "room_http"));
        RoomUi.INSTANCE.setAvailable(true);
        RoomUi.INSTANCE.setActions(new Recorder());
    }

    @After public void close() {
        Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        RoomUi.INSTANCE.show(null);
        RoomUi.INSTANCE.setAvailable(false);
        RoomUi.INSTANCE.setActions(null);
    }

    /** Every call the screens make on the room, in order. */
    private class Recorder implements RoomActions {
        public void join(String code) { calls.add("join " + code); }
        public void chooseFile() { calls.add("chooseFile"); }
        public void toggleReady(RoomState shown) { calls.add("toggleReady"); }
        public void start(RoomState shown) { calls.add("start"); }
        public void startWithout(RoomState shown) { calls.add("startWithout"); }
        public void cancelStart(RoomState shown) { calls.add("cancelStart"); }
        public void invitePeople() { calls.add("invitePeople"); }
        public void chooseAnotherFile() { calls.add("chooseAnotherFile"); }
        public void audioAndSubtitles() { calls.add("audioAndSubtitles"); }
        public void leaveRoom() { calls.add("leaveRoom"); }
        public void endRoom() { calls.add("endRoom"); }
    }

    // ---------------------------------------------------------------- helpers

    private static void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); }

    private void press(Object target, int code) {
        KeyEvent down = new KeyEvent(KeyEvent.ACTION_DOWN, code), up = new KeyEvent(KeyEvent.ACTION_UP, code);
        if (target instanceof android.app.Activity) {
            ((android.app.Activity) target).dispatchKeyEvent(down); ((android.app.Activity) target).dispatchKeyEvent(up);
        } else { ((Dialog) target).dispatchKeyEvent(down); ((Dialog) target).dispatchKeyEvent(up); }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private Bitmap art(String name) {
        String dir = System.getProperty("voiceArt");
        if (dir == null) return null;
        for (String file : new String[]{name, name + ".jpg", name + ".png"}) {
            Bitmap b = BitmapFactory.decodeFile(new File(dir, file).getPath());
            if (b != null) return b;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void image(String cache, String key, Bitmap b) throws Exception {
        if (b == null) return;
        java.lang.reflect.Field f = Images.class.getDeclaredField(cache);
        f.setAccessible(true);
        ((android.util.LruCache<String, Bitmap>) f.get(null)).put(key, b);
    }

    private View find(View root, String exact) {
        if (root instanceof TextView && exact.equals(((TextView) root).getText().toString())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = find(((ViewGroup) root).getChildAt(i), exact);
            if (found != null) return found;
        }
        return null;
    }

    private int count(View root, String exact) {
        int n = root instanceof TextView && exact.equals(((TextView) root).getText().toString()) ? 1 : 0;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) n += count(((ViewGroup) root).getChildAt(i), exact);
        return n;
    }

    private View tagged(View root, Object tag) {
        if (tag.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = tagged(((ViewGroup) root).getChildAt(i), tag);
            if (found != null) return found;
        }
        return null;
    }

    /** [view] and then [dialog] (dimmed 60%, its card centred), drawn on 1920 x 1080. */
    private void shot(String name, View view, Dialog dialog) throws Exception {
        idle(600);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        view.draw(c);
        if (dialog != null && dialog.isShowing()) {
            c.drawColor(0x99000000);
            View card = ((ViewGroup) dialog.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
            card.measure(View.MeasureSpec.makeMeasureSpec(760, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST));
            card.layout(0, 0, 760, card.getMeasuredHeight());
            c.save();
            c.translate(580, (1080 - card.getMeasuredHeight()) / 2f);
            card.draw(c);
            c.restore();
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    // ---------------------------------------------------------------- Join Room (G2)

    private ActivityController<JoinRoomActivity> join() {
        ActivityController<JoinRoomActivity> c = Robolectric.buildActivity(JoinRoomActivity.class).setup();
        controller = c;
        idle(50);
        return c;
    }

    private void type(JoinRoomActivity a, String digits) {
        for (char d : digits.toCharArray()) press(a, KeyEvent.KEYCODE_0 + (d - '0'));
    }

    @Test public void joinRoomTypesFourDigitsAndJoinsOnlyWhenComplete() throws Exception {
        JoinRoomActivity a = join().get();
        View root = a.getWindow().getDecorView();
        shot("G2-join-empty", root, null);
        assertEquals("Join Room", ((TextView) find(root, "Join Room")).getText().toString());
        assertTrue("Join Room waits for four digits", ((RoomPill) tagged(root, "join")).getOff());
        // Number keys type into the tiles; the pad's keys and Delete do the same by remote.
        type(a, "51");
        assertEquals("two tiles still empty", 2, count(root, "•"));
        View six = find(root, "6");
        six.requestFocus();
        shot("G2-join-partial", root, null);
        press(a, KeyEvent.KEYCODE_DEL);
        assertEquals("the deleted digit's tile is empty again", 3, count(root, "•"));
        type(a, "163");
        assertTrue("the fourth digit lands on Join Room", ((RoomPill) a.getWindow().getDecorView().findFocus()).isFocused());
        assertEquals("a four-digit code is all it takes", 0, calls.size());
        shot("G2-join-full", root, null);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("join 5163"), calls);
        // A second OK, and any digit, wait for the room's answer; a refusal lets the viewer try again.
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        type(a, "7");
        assertEquals("one join until the room answers", List.of("join 5163"), calls);
        assertTrue(((RoomPill) tagged(root, "join")).getOff());
        RoomUi.INSTANCE.step(RoomStep.NO_ROOM);
        idle(50);
        assertFalse("an answer ends the wait", ((RoomPill) tagged(root, "join")).getOff());
        RoomUi.INSTANCE.step(null);
        calls.clear();
        // Five digits are never taken.
        type(a, "9");
        press(a, KeyEvent.KEYCODE_DEL); // 516: Join Room keeps the remote, short of the fourth digit
        ((RoomPill) tagged(root, "join")).requestFocus();
        shot("G2-join-disabled", root, null);
        calls.clear();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("Join Room does nothing short of four digits", calls.isEmpty());
    }

    // ---------------------------------------------------------------- lobby (H6, G6, H7)

    private Seat s(String id, String status, boolean host, boolean you) {
        Map<String, Object[]> who = Map.of("maya", new Object[]{"Maya", MAYA}, "sam", new Object[]{"Sam", SAM}, "priya", new Object[]{"Priya", PRIYA},
            "jordan", new Object[]{"Jordan", JORDAN}, "alex", new Object[]{"Alex", ALEX}, "casey", new Object[]{"Casey", CASEY},
            "robin", new Object[]{"Robin", ROBIN});
        Object[] w = who.get(id);
        Integer hold = status.equals("RECONNECTING") ? Integer.valueOf(24) : null;
        return new Seat(id, (String) w[0], (Integer) w[1], SeatStatus.valueOf(status), host, you, hold);
    }

    /** The host's room: Maya (you), then [rest] as "id:STATUS". */
    private RoomState host(int seconds, boolean cancelled, String... rest) {
        List<Seat> seats = new ArrayList<>(List.of(s("maya", "READY", true, true)));
        for (String r : rest) seats.add(s(r.split(":")[0], r.split(":")[1], false, false));
        return room(seats, seconds, cancelled);
    }

    /** A guest's room: Maya hosts, Alex is you at the second place. */
    private RoomState guest(int seconds, boolean cancelled, String alex, String... rest) {
        List<Seat> seats = new ArrayList<>(List.of(s("maya", "READY", true, false), s("alex", alex, false, true)));
        for (String r : rest) seats.add(s(r.split(":")[0], r.split(":")[1], false, false));
        return room(seats, seconds, cancelled);
    }

    private RoomState room(List<Seat> seats, int seconds, boolean cancelled) {
        return new RoomState("Interstellar", "PG-13", List.of("2014", "Adventure", "2h 49m", "4K Blu-ray", "Dolby Vision"), "5163",
            seats, "https://art.test/logo", "https://art.test/back", seconds, cancelled, false, null);
    }

    private LobbyActivity lobby(RoomState state, String focusKey) throws Exception {
        image("screens", "https://art.test/back#1920", art("back.jpg"));
        image("cards", "https://art.test/logo#1000#trimmed", art("logo.png"));
        RoomUi.INSTANCE.show(state);
        ActivityController<LobbyActivity> c = Robolectric.buildActivity(LobbyActivity.class).setup();
        controller = c;
        idle(100);
        LobbyActivity a = c.get();
        if (focusKey != null) {
            View v = tagged(a.getWindow().getDecorView(), focusKey);
            assertNotNull(focusKey, v);
            v.requestFocus();
        }
        return a;
    }

    @Test public void hostLobbyScenes() throws Exception {
        Object[][] scenes = {
            {"H6-lobby-alone", host(0, false), null},
            {"H6-lobby-waiting", host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null},
            {"H6-lobby-waiting-disabled", host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), "start"},
            {"H6-lobby-all-ready", host(0, false, "sam:READY", "priya:READY", "jordan:READY"), null},
            {"H6-lobby-stuck", host(0, false, "sam:READY", "priya:READY", "jordan:UNAVAILABLE"), "without"},
            {"H6-lobby-stuck-two", host(0, false, "sam:READY", "priya:UNAVAILABLE", "jordan:UNAVAILABLE"), "without"},
            {"H6-lobby-reconnecting", host(0, false, "sam:READY", "priya:READY", "jordan:RECONNECTING"), null},
            {"H6-lobby-full", host(0, false, "sam:READY", "priya:READY", "jordan:FILE_READY", "casey:CHECKING", "robin:JOINED"), null},
            {"H7-cancelled-host", host(0, true, "sam:FILE_READY", "priya:READY", "jordan:READY"), null},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], (String) scene[2]);
            shot((String) scene[0], a.getWindow().getDecorView(), null);
            controller.pause().stop().destroy();
            controller = null;
        }
    }

    @Test public void guestLobbyScenes() throws Exception {
        Object[][] scenes = {
            {"G6-lobby-checking", guest(0, false, "CHECKING", "sam:FILE_READY", "priya:READY")},
            {"G6-lobby-file-ready", guest(0, false, "FILE_READY", "sam:FILE_READY", "priya:READY")},
            {"G6-lobby-ready", guest(0, false, "READY", "sam:FILE_READY", "priya:READY")},
            {"G6-lobby-all-ready", guest(0, false, "READY", "sam:READY", "priya:READY")},
            {"H7-cancelled-guest", guest(0, true, "FILE_READY", "sam:READY", "priya:READY")},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], null);
            shot((String) scene[0], a.getWindow().getDecorView(), null);
            controller.pause().stop().destroy();
            controller = null;
        }
    }

    @Test public void countdownCardAndItsButtons() throws Exception {
        LobbyActivity a = lobby(host(3, false, "sam:READY", "priya:READY", "jordan:READY"), null);
        Dialog card = ShadowDialog.getLatestDialog();
        assertTrue(card.isShowing());
        shot("H7-starting-host", a.getWindow().getDecorView(), card);
        // The digit follows the state in place; the same card stays up.
        RoomUi.INSTANCE.show(host(2, false, "sam:READY", "priya:READY", "jordan:READY"));
        idle(50);
        assertSame(card, ShadowDialog.getLatestDialog());
        assertNotNull(find(card.getWindow().getDecorView(), "2"));
        press(card, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("cancelStart"), calls);
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY", "jordan:READY"));
        idle(50);
        assertFalse("the card goes when the start stops", card.isShowing());
        controller.pause().stop().destroy();
        // A guest's card says Not Ready, and Back there steps back the same way.
        calls.clear();
        LobbyActivity g = lobby(guest(3, false, "READY", "sam:READY", "priya:READY"), null);
        Dialog guestCard = ShadowDialog.getLatestDialog();
        shot("H7-starting-guest", g.getWindow().getDecorView(), guestCard);
        press(guestCard, KeyEvent.KEYCODE_BACK);
        idle(50);
        assertEquals(List.of("toggleReady"), calls);
        assertTrue("the card stays until the room answers", guestCard.isShowing());
    }

    @Test public void anOpenPlaceAsksTheHostToInviteAndAPersonsSeatDoesNothingYet() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY"), null);
        List<RoomSeat> seats = getField(a, "seats");
        assertTrue("a person's seat can be reached", seats.get(1).isFocusable());
        assertFalse("your own seat has nothing to open", seats.get(0).isFocusable());
        seats.get(1).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(calls.isEmpty());
        assertTrue("an open place is the host's to fill", seats.get(2).isFocusable());
        seats.get(2).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("invitePeople"), calls);
        controller.pause().stop().destroy();
        LobbyActivity g = lobby(guest(0, false, "READY", "sam:READY"), null);
        List<RoomSeat> theirs = getField(g, "seats");
        assertFalse("a guest cannot invite anyone", theirs.get(3).isFocusable());
    }

    @Test public void lobbyButtonsFollowWhoYouAreAndWhatIsStillOpen() throws Exception {
        // Host, one guest still checking: Start for Everyone waits, and the remote starts on that guest's place.
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:CHECKING"), null);
        View root = a.getWindow().getDecorView();
        assertTrue(((RoomPill) tagged(root, "start")).getOff());
        assertTrue("first focus is the first person still short of Ready", root.findFocus() instanceof RoomSeat);
        press(a, KeyEvent.KEYCODE_DPAD_UP);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER); // on a pill of the row above
        assertEquals("a disabled Start never starts", List.of(), calls.stream().filter(c -> c.equals("start")).toList());
        // The guest turns Ready: the same lobby lets the host go, with no rebuild losing the focus.
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY"));
        idle(50);
        assertFalse(((RoomPill) tagged(root, "start")).getOff());
        assertNull("no Start Without for a guest who is only slow", tagged(root, "without"));
        View start = tagged(root, "start");
        start.requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("start"), calls.subList(calls.size() - 1, calls.size()));
        // A guest: Ready is off until the file is ready, then reads Not Ready once pressed.
        controller.pause().stop().destroy();
        LobbyActivity g = lobby(guest(0, false, "CHECKING", "sam:READY"), null);
        View groot = g.getWindow().getDecorView();
        assertTrue(((RoomPill) tagged(groot, "ready")).getOff());
        RoomUi.INSTANCE.show(guest(0, false, "FILE_READY", "sam:READY"));
        idle(50);
        assertFalse(((RoomPill) tagged(groot, "ready")).getOff());
        assertEquals("Ready", ((TextView) tagged(groot, "ready")).getText().toString());
        RoomUi.INSTANCE.show(guest(0, false, "READY", "sam:READY"));
        idle(50);
        assertEquals("Not Ready", ((TextView) tagged(groot, "ready")).getText().toString());
    }

    @Test public void theRemoteIsNotLostWhenItsButtonGoesAndTheRowsEndsStop() throws Exception {
        // Jordan's file is gone: Start Without Jordan is on offer, and the remote is on it.
        LobbyActivity a = lobby(host(0, false, "sam:READY", "jordan:UNAVAILABLE"), null);
        View root = a.getWindow().getDecorView();
        View without = tagged(root, "without");
        assertNotNull(without);
        without.requestFocus();
        // Jordan turns Ready: the button is gone, and the remote lands on the one now in its place.
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "jordan:READY"));
        idle(50);
        assertNull(tagged(root, "without"));
        assertNotNull("the remote stays on the row", root.findFocus());
        assertTrue(root.findFocus() instanceof RoomPill);
        // Right from the last button stops: it never drops to the sixth seat below it.
        View end = tagged(root, "end");
        end.requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertSame(end, root.findFocus());
        View first = tagged(root, "start");
        first.requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_LEFT);
        assertSame(first, root.findFocus());
    }

    @Test public void startForEveryoneActsOnceUntilTheStateMovesOn() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY"), null);
        View root = a.getWindow().getDecorView();
        tagged(root, "start").requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("start"), calls);
        RoomUi.INSTANCE.show(host(3, false, "sam:READY", "priya:READY"));
        idle(50);
        // Back on the countdown is its button's press: the card stays (the button off) until the room answers, so it
        // never vanishes and comes back with the next second.
        Dialog card = ShadowDialog.getLatestDialog();
        press(card, KeyEvent.KEYCODE_BACK);
        idle(50);
        assertEquals(List.of("start", "cancelStart"), calls);
        assertTrue(card.isShowing());
        press(card, KeyEvent.KEYCODE_BACK);
        press(card, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("once", List.of("start", "cancelStart"), calls);
        RoomUi.INSTANCE.show(host(2, false, "sam:READY", "priya:READY"));
        idle(50);
        assertSame("the same card, still up", card, ShadowDialog.getLatestDialog());
        assertTrue(card.isShowing());
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY"));
        idle(50);
        assertFalse("the card goes when the room has stopped the start", card.isShowing());
    }

    @Test public void leftFromSevenOnThePadReachesCancelAndTheOtherEdgesStop() throws Exception {
        JoinRoomActivity a = join().get();
        View root = a.getWindow().getDecorView();
        List<View> keys = getField(a, "keys");
        // Where the remote's Left would go (the framework's own search, which a key sent to the activity does not run).
        assertEquals("Cancel", ((TextView) keys.get(6).focusSearch(View.FOCUS_LEFT)).getText().toString());
        assertSame("Left from 1 stops", keys.get(0), keys.get(0).focusSearch(View.FOCUS_LEFT));
        assertSame("Left from 4 stops", keys.get(3), keys.get(3).focusSearch(View.FOCUS_LEFT));
        assertSame("Left from Clear stops", keys.get(9), keys.get(9).focusSearch(View.FOCUS_LEFT));
        assertSame("Right from 3 stops", keys.get(2), keys.get(2).focusSearch(View.FOCUS_RIGHT));
    }

    // ---------------------------------------------------------------- Home (G1), title page (H1) and Host Movie (H2)

    private static void layoutHeader(View header) {
        header.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(152, View.MeasureSpec.EXACTLY));
        header.layout(0, 0, 1920, 152);
    }

    @Test public void homeBarHasJoinRoomBesideTheGear() throws Exception {
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alex", ALEX, "fixture", null));
        setField(home, "lastAddons", List.of());
        View header = callInstanceMethod(home, "header");
        layoutHeader(header);
        TextView join = (TextView) find(header, "Join Room");
        assertNotNull(join);
        join.setFocusableInTouchMode(true);
        join.requestFocus();
        assertTrue(join.isFocused());
        layoutHeader(header);
        View gear = getField(home, "settingsGear");
        assertEquals(gear.getId(), join.getNextFocusRightId());
        assertEquals(join.getId(), gear.getNextFocusLeftId());
        shot("G1-home", header, null);
        // More tabs than the design's bar (or Large text): the names move left, clear of Join Room, never under it.
        android.widget.LinearLayout nav = getField(home, "navBar");
        int before = nav.getRight();
        for (int i = 0; i < 1; i++) {
            TextView more = new TextView(home);
            more.setText("Another Tab");
            more.setTextSize(13);
            more.setPadding(32, 10, 32, 10);
            nav.addView(more);
        }
        callInstanceMethod(home, "arrangeTabs");
        layoutHeader(header);
        assertTrue("the names end before Join Room starts", nav.getRight() <= join.getLeft());
        assertTrue("and are still clear of the avatar", nav.getLeft() > 60 + 30);
        RoomUi.INSTANCE.setAvailable(false);
        MainActivity bare = Robolectric.buildActivity(MainActivity.class).get();
        setField(bare, "profile", new Profile("1", "Alex", ALEX, "fixture", null));
        setField(bare, "lastAddons", List.of());
        assertNull("no Join Room until the room service is wired in", find((View) callInstanceMethod(bare, "header"), "Join Room"));
    }

    /** A Home bar showing exactly [tabs] (Settings › Tabs ids; Home is always there, as the open page), at Settings' text size [scale]. */
    private MainActivity homeBar(int scale, boolean room, String... tabs) throws Exception {
        RoomUi.INSTANCE.setAvailable(room);
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
        List<String> shown = java.util.Arrays.asList(tabs);
        for (String id : new String[]{"movies", "shows", "calendar", "services", "library", "letterboxd", "discover", "live", "type:anime"})
            Settings.INSTANCE.setTabShown(app, id, shown.contains(id));
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alex", ALEX, "fixture", null));
        JSONObject manifest = new JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd").put("catalogs", new JSONArray()
            .put(new JSONObject().put("type", "movie").put("id", "letterboxd-friends"))
            .put(new JSONObject().put("type", "tv").put("id", "live1")).put(new JSONObject().put("type", "anime").put("id", "anime1")));
        setField(home, "lastAddons", List.of(new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "https://tabs.test/manifest.json"))));
        return home;
    }

    private static final String[] SIX = {"movies", "shows", "calendar", "services", "library"};
    private static final String[] EIGHT = {"movies", "shows", "calendar", "services", "library", "discover", "live"};
    private static final String[] ALL = {"movies", "shows", "calendar", "services", "library", "letterboxd", "discover", "live", "type:anime"};

    private static boolean says(View v, String words) {
        return v instanceof TextView && (words.contentEquals(((TextView) v).getText()) || (v.getContentDescription() != null && words.contentEquals(v.getContentDescription())));
    }

    private static TextView named(View root, String words) {
        if (says(root, words)) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView found = named(((ViewGroup) root).getChildAt(i), words);
            if (found != null) return found;
        }
        return null;
    }

    /** The bar as the activity lays it out at 1920 x 152, with Join Room (null when there is none), the names and the frame saved. */
    private View barFrame(MainActivity home, String frame) throws Exception {
        View header = callInstanceMethod(home, "header");
        layoutHeader(header);
        if (frame != null) {
            shot(frame, header, null);
            java.nio.file.Files.copy(new File(System.getProperty("voiceFrames"), frame + ".png").toPath(),
                new File(new File(System.getProperty("voiceFrames")).getParentFile(), "pairs/" + frame + "-build.png").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return header;
    }

    private static android.widget.LinearLayout navOf(MainActivity home) { return getField(home, "navBar"); }

    @Test public void homeBarMarksKeepTheirOwnPaddingWhateverTheTabs() throws Exception {
        // The Calendar and Letterboxd marks are the magnifier's 44 dp slot with or without Join Room, at any size.
        for (int scale : new int[]{100, 115}) {
            View bare = barFrame(homeBar(scale, false, ALL), null);
            View with = barFrame(homeBar(scale, true, ALL), null);
            for (String mark : new String[]{"Calendar", "Letterboxd"}) {
                assertEquals(mark + " keeps its padding at " + scale, named(bare, mark).getPaddingStart(), named(with, mark).getPaddingStart());
                assertEquals(mark + " keeps its width at " + scale, named(bare, mark).getWidth(), named(with, mark).getWidth());
            }
        }
    }

    @Test public void joinRoomIsItsWordsWhileTheyFitAndTheGlyphWhenTheNamesNeedTheRoom() throws Exception {
        // The design's bar, at normal size and in Large: the words.
        for (int scale : new int[]{100, 115}) {
            TextView words = named(barFrame(homeBar(scale, true, SIX), scale == 100 ? null : "G1-home-large"), "Join Room");
            assertTrue("words at " + scale, words.getText().length() > 0);
        }
        // Eight tabs still have room for the words, clear of the last name.
        MainActivity eight = homeBar(100, true, EIGHT);
        View eightHeader = barFrame(eight, "G1-home-8-tabs");
        TextView eightJoin = named(eightHeader, "Join Room");
        assertTrue("words with eight tabs", eightJoin.getText().length() > 0);
        assertTrue("the names end before the words start", navOf(eight).getRight() <= eightJoin.getLeft());
        // Every tab on (nine names and marks, with Home the open page): the names would touch the words, so Join Room is only the
        // glyph, 44 dp like the magnifier, read out as its words, and the names end before it.
        MainActivity all = homeBar(100, true, ALL);
        View allHeader = barFrame(all, "G1-home-all-tabs");
        TextView glyph = named(allHeader, "Join Room");
        assertEquals("only the glyph", 0, glyph.getText().length());
        assertEquals("Join Room", glyph.getContentDescription().toString());
        assertEquals("the magnifier's 44 dp", (int) (44 * allHeader.getResources().getDisplayMetrics().density), glyph.getWidth());
        assertTrue("the names end before it starts", navOf(all).getRight() <= glyph.getLeft());
        assertTrue("and stay clear of the avatar", navOf(all).getLeft() > 60 + 30);
        // Every tab at Large fills the bar even without Join Room (the names reach into the gear's slot): they sit no further
        // right than they did before Watch Together, and Join Room is the glyph.
        MainActivity large = homeBar(115, true, ALL);
        View largeHeader = barFrame(large, "G1-home-all-tabs-large");
        assertEquals(0, named(largeHeader, "Join Room").getText().length());
        MainActivity before = homeBar(115, false, ALL);
        barFrame(before, null);
        assertTrue("no further right than before", navOf(large).getRight() <= navOf(before).getRight());
        assertTrue("nor further left", navOf(large).getLeft() > 60 + 30);
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", 100).commit();
    }

    /** The profile in use: the host's name (Maya) where the reference's host is the viewer, Alex everywhere else. */
    private void profile(String name, int color) throws Exception {
        JSONArray profiles = new JSONArray().put(new JSONObject().put("id", "p1").put("name", name).put("color", color).put("authKey", "room-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).commit();
    }

    private DetailsActivity details() throws Exception {
        image("screens", "https://art.test/back#1920", art("back.jpg"));
        Intent intent = new Intent().putExtra("id", "tt0816692").putExtra("type", "movie").putExtra("name", "Interstellar");
        DetailsActivity a = Robolectric.buildActivity(DetailsActivity.class, intent).setup().get();
        controller = null;
        Meta movie = new Meta(new JSONObject().put("type", "movie").put("id", "tt0816692").put("name", "Interstellar").put("releaseInfo", "2014")
            .put("runtime", "169 min").put("genres", new JSONArray().put("Adventure"))
            .put("trailers", new JSONArray().put(new JSONObject().put("source", "yt1").put("type", "Trailer")))
            .put("description", "The adventures of a group of explorers who make use of a newly discovered wormhole to surpass the limitations on human space travel and conquer the vast distances involved in an interstellar voyage."), null);
        setField(a, "meta", movie);
        setField(a, "logoSettled", true);
        callInstanceMethod(a, "showHero", ClassParameter.from(Meta.class, movie), ClassParameter.from(Failure.class, null), ClassParameter.from(HeroFocusState.class, null));
        callInstanceMethod(a, "revealHero", ClassParameter.from(boolean.class, true));
        callInstanceMethod(a, "cancelStreamResolution");
        View column = getField(a, "heroColumn");
        column.animate().cancel();
        column.setAlpha(1f);
        ((View) getField(a, "loadingView")).setVisibility(View.GONE);
        return a;
    }

    @Test public void titlePageOffersWatchTogetherAfterPlayAndOpensHostMovie() throws Exception {
        profile("Maya", MAYA);
        DetailsActivity a = details();
        View root = a.getWindow().getDecorView();
        idle(300);
        TextView together = getField(a, "togetherButton");
        assertNotNull(together);
        TextView play = getField(a, "playButton");
        assertEquals("Watch Together", together.getText().toString());
        assertTrue("after Play, before Trailer", together.getLeft() > play.getLeft() && together.getLeft() < ((View) getField(a, "trailerButton")).getLeft());
        together.setFocusableInTouchMode(true);
        play.setFocusableInTouchMode(true);
        together.requestFocus();
        shot("H1-details", root, null);
        together.performClick();
        idle(50);
        Dialog card = ShadowDialog.getLatestDialog();
        assertTrue(card.isShowing());
        assertNotNull(find(card.getWindow().getDecorView(), "Hosting as"));
        assertNotNull(find(card.getWindow().getDecorView(), "Everyone needs the same file."));
        shot("H2-consent", root, card);
        press(card, KeyEvent.KEYCODE_DPAD_CENTER); // Choose a File has the first focus
        assertEquals(List.of("chooseFile"), calls);
        assertFalse(card.isShowing());
    }

    @Test public void noWatchTogetherWhileTheRoomServiceIsOff() throws Exception {
        RoomUi.INSTANCE.setAvailable(false);
        assertNull(getField(details(), "togetherButton"));
    }
}
