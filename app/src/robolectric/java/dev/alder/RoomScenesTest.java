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
import android.widget.LinearLayout;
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
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/**
 * Watch Party's first screens at 1920 x 1080 with fixture data: Quick Settings' Join Room, the title page's Watch Party, Host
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

    private static final int MAYA = 0xFFD2692B, SAM = 0xFF3D76D6, PRIYA = 0xFF2E9A62, JORDAN = 0xFF8B5FD1, ALEX = 0xFFCE4C76,
        CASEY = 0xFF3D76D6, ROBIN = 0xFF2E9A62;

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
        if (zone != null) java.util.TimeZone.setDefault(zone);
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
        public void cancelJoin() { calls.add("cancelJoin"); }
        public void useFile(Stream stream) { calls.add("useFile " + stream.getFilename()); }
        public void cancelCreate() { calls.add("cancelCreate"); }
        public void retryCreate() { calls.add("retryCreate"); }
        public void mute(String id, boolean mute) { calls.add((mute ? "mute " : "unmute ") + id); }
        public void remove(String id) { calls.add("remove " + id); }
        public void toggleReady(RoomState shown) { calls.add("toggleReady"); }
        public void start(RoomState shown) { calls.add("start"); }
        public void cancelStart(RoomState shown) { calls.add("cancelStart"); }
        public void chooseAnotherFile() { calls.add("chooseAnotherFile"); }
        public void leaveRoom() { calls.add("leaveRoom"); }
        public void endRoom() { calls.add("endRoom"); }
        public void chooseAnotherMovie() { calls.add("chooseAnotherMovie"); }
        public void findMovie(String query) { calls.add("findMovie " + query); }
        public void pickMovie(RoomMoviePicker.State shown, int index) { calls.add("pickMovie " + index); }
        public void movieFiles(RoomMoviePicker.State shown) { calls.add("movieFiles"); }
        public void useMovie(RoomMoviePicker.State shown) { calls.add("useMovie"); }
        public void pickerBack() { calls.add("pickerBack"); }
        public void cancelPicker() { calls.add("cancelPicker"); }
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
            int fixed = dialog.getWindow().getAttributes().width; // a menu has its own width; a card is as wide as its words
            card.measure(fixed > 0 ? View.MeasureSpec.makeMeasureSpec(fixed, View.MeasureSpec.EXACTLY) : View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST));
            card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
            c.save();
            c.translate((1920 - card.getMeasuredWidth()) / 2f, (1080 - card.getMeasuredHeight()) / 2f);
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

    @Test public void theNumberPadStaysOnThePageAtBothTextSizes() throws Exception {
        for (int scale : new int[]{100, 115}) {
            app.getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
            JoinRoomActivity a = join().get();
            View root = a.getWindow().getDecorView();
            type(a, "6226");
            shot("G2-join-pad-" + scale, root, null);
            List<View> keys = getField(a, "keys");
            float density = a.getResources().getDisplayMetrics().density;
            View tiles = ((List<View>) getField(a, "tiles")).get(3), cancel = (View) find(root, "Cancel");
            int[] at = new int[2], left = new int[2], stop = new int[2];
            tiles.getLocationInWindow(left);
            cancel.getLocationInWindow(stop);
            int used = Math.max(left[0] + tiles.getWidth(), stop[0] + cancel.getWidth());
            for (int i = 0; i < 12; i++) {
                View key = keys.get(i);
                key.getLocationInWindow(at);
                if (scale == 100) {
                    assertArrayEquals("key " + i + " has not moved", new int[]{1148 + i % 3 * 192, 150 + i / 3 * 164, 176, 148},
                        new int[]{at[0], at[1], key.getWidth(), key.getHeight()});
                } else {
                    assertEquals((int) (88 * density), key.getWidth());
                    assertEquals((int) (74 * density), key.getHeight());
                    assertTrue("key " + i + " ends at " + (at[0] + key.getWidth()), at[0] + key.getWidth() <= 1920 - (int) (48 * density));
                    assertTrue("clear of the code and buttons", at[0] > used);
                    assertTrue("bottom row on screen", at[1] + key.getHeight() <= 1080);
                }
            }
            controller.pause().stop().destroy();
            controller = null;
        }
        app.getSharedPreferences("settings", 0).edit().remove("uiScale").commit();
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

    private RoomState room(List<Seat> seats, int seconds, boolean cancelled) { return room(seats, seconds, cancelled, false, false); }

    private RoomState room(List<Seat> seats, int seconds, boolean cancelled, boolean matching, boolean noMatch) {
        return new RoomState("Interstellar", "PG-13", List.of("2014", "Adventure", "2h 49m", "4K Blu-ray", "Dolby Vision"), "5163",
            seats, "https://art.test/logo", "https://art.test/back", seconds, cancelled, false, null, matching, noMatch,
            java.util.Collections.emptySet(), null, null, null);
    }

    /** A guest's TV still finding its own copy of the room's movie (G5): Maya hosts, Alex is you, Sam and Priya are Ready. */
    private RoomState matching(String alex, boolean noMatch) {
        return room(List.of(s("maya", "READY", true, false), s("alex", alex, false, true), s("sam", "READY", false, false),
            s("priya", "READY", false, false)), 0, false, true, noMatch);
    }

    private LobbyActivity lobby(RoomState state, String focusKey) throws Exception {
        Bitmap logo = art("logo.png");
        return lobby(state, focusKey, logo);
    }

    private LobbyActivity lobby(RoomState state, String focusKey, Bitmap logo) throws Exception {
        image("screens", "https://art.test/back#1920", art("back.jpg"));
        if (logo != null) image("cards", "https://art.test/logo#1000#trimmed", Images.INSTANCE.getTrimmedLogo().getPaint().invoke(logo));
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

    @Test public void certificateOnlyHasNoTrailingSeparator() throws Exception {
        RoomState state = host(0, false);
        setField(state, "facts", List.of());
        LobbyActivity a = lobby(state, null);
        TextView facts = getField(a, "factsText");
        assertEquals("", facts.getText().toString());
        TextView cert = getField(a, "cert");
        assertEquals("PG-13", cert.getText().toString());
    }

    /** A host waiting for friends: the TV's screensaver must not stop the lobby, or the room drops them. */
    @Test public void theLobbyKeepsTheScreenOn() throws Exception {
        LobbyActivity a = lobby(host(0, false), null);
        android.view.ViewGroup content = a.findViewById(android.R.id.content);
        assertTrue(content.getChildAt(0).getKeepScreenOn());
    }

    @Test public void trimmedLogosStayLeftAndCentreOnTheSameLine() throws Exception {
        for (int[] size : new int[][]{{480, 62}, {204, 136}}) {
            Bitmap padded = Bitmap.createBitmap(size[0]+20, size[1]+40, Bitmap.Config.ARGB_8888);
            android.graphics.Paint ink = new android.graphics.Paint();
            ink.setColor(android.graphics.Color.WHITE);
            new Canvas(padded).drawRect(10, 20, 10+size[0], 20+size[1], ink);
            LobbyActivity a = lobby(host(0, false), null, padded);
            android.widget.ImageView logo = getField(a, "logo");
            android.graphics.RectF drawn = new android.graphics.RectF(logo.getDrawable().getBounds());
            logo.getImageMatrix().mapRect(drawn);
            drawn.offset(logo.getLeft(), logo.getTop());
            assertEquals(96, drawn.left, 1);
            assertEquals(148, drawn.centerY(), 1);
            assertEquals(size[0], drawn.width(), 1);
            assertEquals(size[1], drawn.height(), 1);
            controller.pause().stop().destroy();
            controller = null;
        }
    }

    @Test public void hostLobbyScenes() throws Exception {
        Object[][] scenes = {
            {"H6-lobby-alone", host(0, false), null},
            {"H6-lobby-waiting", host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null},
            {"H6-lobby-waiting-disabled", host(0, false, "sam:FILE_READY", "priya:CHECKING", "jordan:CHECKING"), "start"},
            {"H6-lobby-all-ready", host(0, false, "sam:READY", "priya:READY", "jordan:READY"), null},
            {"H6-lobby-reconnecting", host(0, false, "sam:READY", "priya:READY", "jordan:RECONNECTING"), null},
            {"H6-lobby-full", host(0, false, "sam:READY", "priya:READY", "jordan:FILE_READY", "casey:CHECKING", "robin:JOINED"), null},
            {"H7-cancelled-host", host(0, true, "sam:FILE_READY", "priya:READY", "jordan:READY"), null},
            {"H6-lobby-long-facts", withFacts(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), List.of("2014", "Adventure",
                "Science Fiction", "2h 49m", "4K Blu-ray", "Dolby Vision", "Dolby Atmos", "IMAX Enhanced"), null), null},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], (String) scene[2]);
            shot((String) scene[0], a.getWindow().getDecorView(), null);
            controller.pause().stop().destroy();
            controller = null;
        }
    }

    /** The line under the count, as read: the status words, then " • Ends at …" (or Ends at alone); null when it's hidden. */
    private String statusLine(LobbyActivity a) {
        View status = getField(a, "status");
        if (status.getVisibility() != View.VISIBLE) return null;
        TextView sub = getField(a, "sub"), ends = getField(a, "ends");
        return (sub.getVisibility() == View.VISIBLE ? sub.getText().toString() : "") + (ends.getVisibility() == View.VISIBLE ? ends.getText().toString() : "");
    }

    private RoomState withFacts(RoomState s, List<String> facts, RoomLate late) {
        return new RoomState(s.getTitle(), s.getCert(), facts, s.getCode(), s.getSeats(), s.getLogo(), s.getArt(), s.getSeconds(),
            s.getCancelled(), s.getUpdating(), s.getRef(), s.getMatching(), s.getNoMatch(), s.getMuted(), late, null, null);
    }

    @Test public void everyLobbyStateEndsItsLineWithEndsAt() throws Exception {
        String ends = HomeStyle.INSTANCE.endsAt(RuntimeEnvironment.getApplication(), System.currentTimeMillis() + 169 * 60_000L);
        RoomState late = withFacts(guest(0, false, "FILE_READY", "sam:READY"), List.of("2014", "Adventure", "2h 49m"), new RoomLate(4_360_000L, true));
        Object[][] states = {
            {host(0, false), "Waiting for someone to join. • " + ends},
            {host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), ends},
            {host(0, false, "sam:READY", "priya:READY", "jordan:READY"), "Everyone is ready. • " + ends},
            {room(new ArrayList<>(List.of(s("maya", "CHECKING", true, true), s("sam", "READY", false, false))), 0, false), "Checking Source… • " + ends},
            {guest(0, false, "CHECKING", "sam:READY"), "Checking Source… • " + ends},
            {guest(0, false, "FILE_READY", "sam:READY"), "Press Ready when you’re set. • " + ends},
            {guest(0, false, "READY", "sam:READY"), "Waiting for the host to start. • " + ends},
            {late, null}, // checked below: its own words, from where the group is
            {matching("CHECKING", false), ends}, // finding the file: Ends at alone (design A-match, exp11 review)
        };
        for (Object[] st : states) {
            LobbyActivity a = lobby((RoomState) st[0], null);
            if (st[0] == late) {
                String line = statusLine(a);
                String fromGroup = HomeStyle.INSTANCE.endsAt(a, System.currentTimeMillis() + 169 * 60_000L - 4_360_000L);
                assertTrue(line, line.endsWith(" • " + fromGroup));
                assertFalse(line.startsWith(" • "));
            } else assertEquals(st[1], statusLine(a));
            controller.pause().stop().destroy();
            controller = null;
        }
    }

    @Test public void endsAtSizesAndStyle() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:READY"), null);
        TextView count = getField(a, "count"), sub = getField(a, "sub"), ends = getField(a, "ends");
        assertEquals(64, count.getTextSize(), .5);
        assertEquals(29, sub.getTextSize(), .5);
        assertEquals(36, ends.getTextSize(), .5);
        assertEquals(Screen.TUNGSTEN & 0xCCFFFFFF, ends.getCurrentTextColor());
        assertEquals("tnum", ends.getFontFeatureSettings());
        android.text.Spanned line = (android.text.Spanned) ends.getText();
        android.text.style.ForegroundColorSpan[] spans = line.getSpans(0, line.length(), android.text.style.ForegroundColorSpan.class);
        assertEquals("the bullet white, the time gold", 2, spans.length);
        assertEquals(HomeStyle.WHITE, spans[0].getForegroundColor());
        assertEquals(" • ", line.subSequence(line.getSpanStart(spans[0]), line.getSpanEnd(spans[0])).toString());
        assertEquals(Screen.TUNGSTEN, spans[1].getForegroundColor());
        assertEquals(line.length(), line.getSpanEnd(spans[1]));
        assertEquals("one baseline", sub.getTop() + sub.getBaseline(), ends.getTop() + ends.getBaseline());
        // The title page's Play and Trailer: 68 px tall, 8 dp apart; the seats and the code line moved down by the 12 px.
        LinearLayout pills = getField(a, "pills");
        assertEquals(68, pills.getChildAt(0).getHeight());
        assertEquals(16, pills.getChildAt(1).getLeft() - pills.getChildAt(0).getRight());
        assertEquals(27.5, ((TextView) pills.getChildAt(0)).getTextSize(), .5);
        assertEquals(500, pills.getTop());
        assertEquals(LobbyActivity.SEATS_TOP_PX, ((View) ((List<RoomSeat>) getField(a, "seats")).get(0).getParent()).getTop());
    }

    @Test public void aLongSeatStatusIsOneLineAndNeverCut() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:FILE_READY", "jordan:CHECKING", "casey:RECONNECTING"), null);
        List<RoomSeat> seats = getField(a, "seats");
        for (int i = 0; i < 6; i++) {
            TextView status = getField(seats.get(i), "status");
            String words = status.getText().toString();
            android.text.Layout l = status.getLayout();
            assertEquals(words + ": never cut", 0, l.getEllipsisCount(0));
            for (int n = 0; n < l.getLineCount(); n++) assertTrue(words + " fits its seat", l.getLineWidth(n) <= status.getWidth() + 0.5f);
            // One line each (exp11 TV check), "Checking Source…" and "Reconnecting 0:24" set a touch smaller to fit the seat.
            assertEquals(words, 1, l.getLineCount());
            assertEquals("the seats keep their pitch", 78 + 248 * i, seats.get(i).getLeft() + ((View) seats.get(i).getParent()).getLeft(), 1);
        }
    }

    @Test public void endsAtIsLeftOutWhenTheRuntimeIsUnknown() throws Exception {
        LobbyActivity a = lobby(withFacts(host(0, false, "sam:READY", "jordan:CHECKING"), List.of("2014", "Adventure"), null), null);
        assertNull("nothing under the count: no Ends at with nothing after it", statusLine(a));
        controller.pause().stop().destroy();
        LobbyActivity b = lobby(withFacts(host(0, false), List.of("2014"), null), null);
        assertEquals("the status alone, no bullet", "Waiting for someone to join.", statusLine(b));
        controller.pause().stop().destroy();
        // A late guest past the runtime: unknown too.
        LobbyActivity c = lobby(withFacts(guest(0, false, "FILE_READY", "sam:READY"), List.of("1h 10m"), new RoomLate(4_360_000L, true)), null);
        assertFalse(statusLine(c).contains("Ends at"));
    }

    @Test public void endsAtTurnsWithTheEndTimesMinuteAndStopsOffScreen() throws Exception {
        // A clock on the test's own time: the end time's minute turns exactly 1 s from now.
        LobbyActivity a = lobby(host(0, false, "sam:READY", "jordan:CHECKING"), null);
        long base = 59_000 - android.os.SystemClock.uptimeMillis();
        long whole = 169 * 60_000L;
        int[] shown = {0};
        View host = a.getWindow().getDecorView();
        EndsTick tick = new EndsTick(() -> host, () -> whole, () -> base + android.os.SystemClock.uptimeMillis(),
            () -> { shown[0]++; return kotlin.Unit.INSTANCE; });
        tick.run();
        assertEquals("shown at once", 1, shown[0]);
        idle(999);
        assertEquals("not before the minute turns", 1, shown[0]);
        idle(1);
        assertEquals("at the turn", 2, shown[0]);
        tick.run(); tick.run();
        assertEquals(4, shown[0]);
        idle(59_999);
        assertEquals("one post at a time, for the next turn", 4, shown[0]);
        idle(1);
        assertEquals(5, shown[0]);
        tick.stop();
        idle(120_000);
        assertEquals("none after stop", 5, shown[0]);
        // The lobby's own, on the wall clock: stopped while it is off screen, drawn again on its return.
        long now = System.currentTimeMillis();
        long left = whole + (59_000 - now % 60_000 + 60_000) % 60_000;
        setField(a, "endsLeftMs", left);
        ((Runnable) getField(a, "endsTick")).run();
        String before = statusLine(a);
        setField(a, "endsLeftMs", left + 3_600_000L);
        controller.pause();
        idle(1_500);
        assertEquals("no tick while off screen", before, statusLine(a));
        controller.resume();
        idle(10);
        assertEquals(HomeStyle.INSTANCE.endsAt(a, System.currentTimeMillis() + left + 3_600_000L), statusLine(a));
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

    // ---------------------------------------------------------------- the countdown ("Held Breath", design/countdown option 1)

    private long clock; // ms since the start (the first state with seconds > 0), as the design's timeline counts
    private java.util.TimeZone zone; // the machine's, put back after a count that set the fixture's

    /** The designer's room (design/countdown option-1): Justin hosts, then Alex, Sam, Priya and Jordan, all Ready, one Open Seat.
     *  The host's TV is Justin's, a guest's Alex's; [yours] is that seat's status. */
    private RoomState reference(boolean asHost, int seconds, boolean cancelled, String yours) {
        String[] names = {"Justin", "Alex", "Sam", "Priya", "Jordan"};
        int[] colors = {MAYA, SAM, JORDAN, ALEX, PRIYA}; // the references' discs, in their order
        List<Seat> seats = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            boolean you = i == (asHost ? 0 : 1);
            String status = you ? yours : "READY";
            seats.add(new Seat(names[i].toLowerCase(), names[i], colors[i], SeatStatus.valueOf(status), i == 0, you, null));
        }
        return room(seats, seconds, cancelled);
    }

    private RoomState reference(boolean asHost, int seconds, boolean cancelled) { return reference(asHost, seconds, cancelled, "READY"); }

    /** The clock read so that the room (2h 49m from now) "Ends at 9:42 PM", as in the references. */
    private void endsAtNineFortyTwo() {
        if (zone == null) zone = java.util.TimeZone.getDefault();
        long day = 86_400_000L, end = System.currentTimeMillis() + 169 * 60_000L;
        long offset = Math.floorMod((21 * 60 + 42) * 60_000L + 30_000L - Math.floorMod(end, day), day);
        if (offset > day / 2) offset -= day;
        java.util.TimeZone.setDefault(new java.util.SimpleTimeZone((int) offset, "Fixture"));
    }

    /** Moves the main looper on to [t] ms after the start, a frame (16 ms) at a time: the rig's vsync fires only as the clock
     *  passes it, so one long idle would draw a single frame. */
    private void until(long t) {
        while (clock < t) { long step = Math.min(16, t - clock); idle(step); clock += step; }
    }

    private float alpha(LobbyActivity a, String field) { return ((View) getField(a, field)).getAlpha(); }

    private TextView digit(LobbyActivity a) {
        List<TextView> digits = getField(a, "digits");
        return digits.get((Integer) getField(a, "digitOn"));
    }

    private String phase(LobbyActivity a) { return String.valueOf((Object) getField(a, "phase")); }

    /** Exactly what is on screen now (no waiting), drawn on 1920 x 1080 as -PvoiceFrames' countdown/[name].png. */
    private void frame(LobbyActivity a, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        File out = new File(dir, "countdown");
        out.mkdirs();
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        a.getWindow().getDecorView().draw(c);
        try (FileOutputStream o = new FileOutputStream(new File(out, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    /** The host's (or a guest's) lobby, everyone Ready, then Start: the room's 10 at t = 0. The frosted art is in the cache, as it
     *  is minutes before a real start. */
    private LobbyActivity startCount(boolean asHost) throws Exception {
        // Frames at 16 ms that wait for the clock: unpaused, the rig runs a started animation to its end in one idle.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
        // The next vsync is static and outlives a test: one left far ahead by an earlier test would hold every frame here.
        callStaticMethod(org.robolectric.shadows.ShadowChoreographer.class, "setNextVsyncTimeNanos", ClassParameter.from(long.class, 0L));
        Bitmap back = art("back.jpg");
        if (back != null) image("screens", "https://art.test/back#1920#blurred",
            Images.INSTANCE.getBlurred().getPaint().invoke(back.copy(Bitmap.Config.ARGB_8888, false)));
        endsAtNineFortyTwo();
        LobbyActivity a = lobby(reference(asHost, 0, false), null);
        if (asHost) tagged(a.getWindow().getDecorView(), "start").requestFocus();
        clock = -300;
        frame(a, asHost ? "01-lobby" : "01-lobby-guest");
        until(0);
        RoomUi.INSTANCE.show(reference(asHost, 10, false));
        return a;
    }

    /** The room's second [n], at its time (10 at 0, 9 at 1000 … 0 at 10000). */
    private void second(boolean asHost, int n) {
        until((10 - n) * 1000L);
        RoomUi.INSTANCE.show(reference(asHost, n, false));
    }

    @Test public void theCountdownFadesTheLobbyToItsBlurredArtCountsAndHandsOffToThePlayersFirstFrame() throws Exception {
        LobbyActivity a = startCount(true);
        ViewGroup page = getField(a, "page");
        assertNull("no card any more", ShadowDialog.getLatestDialog());
        assertEquals("nothing invisible can take the remote", ViewGroup.FOCUS_BLOCK_DESCENDANTS, page.getDescendantFocusability());
        assertSame("the sleeping pill holds it", getField(a, "hint"), a.getWindow().getDecorView().findFocus());
        until(230);
        frame(a, "02-mid-fade");
        assertTrue("the page is going", alpha(a, "page") > 0f && alpha(a, "page") < 1f);
        assertTrue("the scrim has barely begun to lift: the frost comes in under it first", alpha(a, "scrimView") > .9f);
        until(700);
        frame(a, "03-bloom");
        assertEquals(0f, alpha(a, "page"), .001f);
        assertEquals(1f, alpha(a, "blur"), .001f);
        assertEquals("10", digit(a).getText().toString());
        assertEquals(1f, digit(a).getAlpha(), .001f);
        until(800);
        assertEquals(0f, alpha(a, "scrimView"), .001f);
        assertEquals("the veil", .4f, alpha(a, "veil"), .001f);
        for (int n = 9; n >= 5; n--) second(true, n);
        until(5700);
        frame(a, "04-countdown-nokey");
        assertEquals("5", digit(a).getText().toString());
        assertEquals(1f, digit(a).getAlpha(), .001f);
        assertEquals("no key, no pill", 0f, alpha(a, "hint"), .001f);
        second(true, 4);
        second(true, 3);
        second(true, 2);
        second(true, 1);
        until(9380);
        frame(a, "06-last-second");
        assertTrue("the picture is clearing to the player's shade", alpha(a, "shade") > 0f && alpha(a, "shade") < 1f);
        until(9900);
        assertEquals(1f, alpha(a, "shade"), .001f);
        assertEquals(0f, alpha(a, "blur"), .001f);
        assertEquals(0f, alpha(a, "veil"), .001f);
        assertEquals("1 has gone before 0", 0f, digit(a).getAlpha(), .001f);
        second(true, 0);
        until(10300);
        frame(a, "07-handoff");
        assertEquals("HANDOFF", phase(a));
        assertEquals("no lobby words come back while the player opens", 0f, alpha(a, "page"), .001f);
        assertEquals(1f, alpha(a, "shade"), .001f);
        assertEquals(0f, alpha(a, "scrimView"), .001f);
        assertNull(ShadowDialog.getLatestDialog());
        // The player came up over it and closed again: the lobby as it is, at once.
        controller.pause();
        controller.resume();
        assertEquals("LOBBY", phase(a));
        assertEquals(1f, alpha(a, "page"), .001f);
        assertEquals(1f, alpha(a, "scrimView"), .001f);
        assertEquals(0f, alpha(a, "shade"), .001f);
        assertEquals(ViewGroup.FOCUS_AFTER_DESCENDANTS, page.getDescendantFocusability());
    }


    @Test public void anyKeyWakesTheWayOutWithoutPressingItAndItSleepsAfterFourSeconds() throws Exception {
        LobbyActivity a = startCount(true);
        View hint = getField(a, "hint");
        for (int n = 9; n >= 6; n--) second(true, n);
        until(4200);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER); // asleep: OK only wakes it
        assertTrue("the waking key presses nothing", calls.isEmpty());
        second(true, 5);
        until(5100);
        frame(a, "05-countdown-hint"); // 6 leaving, 5 a beat away
        assertEquals("Cancel", ((TextView) hint).getText().toString());
        assertEquals(1f, hint.getAlpha(), .001f);
        assertEquals(0f, hint.getTranslationY(), .001f);
        assertSame(hint, a.getWindow().getDecorView().findFocus());
        until(5700);
        frame(a, "04-countdown"); // the reference's 04 has the woken pill too (its key at 4200)
        until(6000);
        press(a, KeyEvent.KEYCODE_DPAD_DOWN); // each key gives it 4 s more
        second(true, 4);
        second(true, 3);
        until(9900);
        assertEquals("still up 3.9 s after the last key", 1f, hint.getAlpha(), .001f);
        until(10400);
        assertEquals("gone 4 s after it", 0f, hint.getAlpha(), .001f);
        assertTrue(calls.isEmpty());
    }

    @Test public void okOnTheWokenCancelStopsTheStartAndTheLobbyComesBack() throws Exception {
        LobbyActivity a = startCount(true);
        View hint = getField(a, "hint");
        for (int n = 9; n >= 6; n--) second(true, n);
        until(4200);
        press(a, KeyEvent.KEYCODE_DPAD_UP);
        second(true, 5);
        second(true, 4);
        until(6280);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("cancelStart"), calls);
        until(6340);
        frame(a, "09-stop-pressed");
        assertTrue("it presses in " + hint.getScaleX(), hint.getScaleX() < 1f);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        press(a, KeyEvent.KEYCODE_BACK);
        assertEquals("once", List.of("cancelStart"), calls);
        until(6400);
        RoomUi.INSTANCE.show(reference(true, 0, true)); // the room says so: Start Cancelled
        until(6700);
        frame(a, "10-stop-mid");
        assertEquals("LOBBY", phase(a));
        assertTrue("the scrim is coming back", alpha(a, "scrimView") > .3f);
        until(7700);
        frame(a, "11-stopped");
        assertEquals(1f, alpha(a, "page"), .001f);
        assertEquals(1f, alpha(a, "scrimView"), .001f);
        assertEquals(0f, alpha(a, "blur"), .001f);
        assertEquals(0f, alpha(a, "veil"), .001f);
        assertEquals(0f, hint.getAlpha(), .001f);
        assertEquals(0f, digit(a).getAlpha(), .001f);
        View note = getField(a, "note");
        assertEquals(View.VISIBLE, note.getVisibility());
        assertEquals(1f, note.getAlpha(), .001f);
        assertFalse("the pill is out of the way", hint.isFocusable());
        assertSame("the remote is where the lobby's first focus is", tagged(a.getWindow().getDecorView(), "start"), a.getWindow().getDecorView().findFocus());
        Dialog latest = ShadowDialog.getLatestDialog();
        assertTrue("OK asks nothing more", latest == null || !latest.isShowing());
    }

    @Test public void aGuestsWayOutIsNotReadyAndBackStopsThenAsksToLeave() throws Exception {
        LobbyActivity a = startCount(false);
        for (int n = 9; n >= 6; n--) second(false, n);
        until(4200);
        press(a, KeyEvent.KEYCODE_DPAD_LEFT);
        second(false, 5);
        until(5600);
        frame(a, "12-guest-hint");
        assertEquals("Not Ready", ((TextView) getField(a, "hint")).getText().toString());
        assertEquals(1f, alpha(a, "hint"), .001f);
        press(a, KeyEvent.KEYCODE_BACK);
        assertEquals(List.of("toggleReady"), calls);
        assertEquals("the picture holds until the room answers", "COUNTING", phase(a));
        press(a, KeyEvent.KEYCODE_BACK);
        assertEquals("once", List.of("toggleReady"), calls);
        until(6000);
        RoomUi.INSTANCE.show(reference(false, 4, false, "FILE_READY"));
        until(6700);
        assertEquals("LOBBY", phase(a));
        assertNull("not over a lobby still coming back", ShadowDialog.getLatestDialog());
        until(6850);
        assertEquals(1f, alpha(a, "page"), .001f);
        Dialog ask = ShadowDialog.getLatestDialog();
        assertTrue("Back's question follows once the lobby is back: Leave Room?", ask.isShowing());
        assertNotNull(find(ask.getWindow().getDecorView(), "Leave Room?"));
    }

    @Test public void withAnimationsOffEveryStepLandsAtOnce() throws Exception {
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 0f));
        try {
            LobbyActivity a = startCount(true);
            idle(0);
            assertEquals(0f, alpha(a, "page"), .001f);
            assertEquals(1f, alpha(a, "blur"), .001f);
            assertEquals(0f, alpha(a, "scrimView"), .001f);
            assertEquals(.4f, alpha(a, "veil"), .001f);
            assertEquals("10", digit(a).getText().toString());
            assertEquals(1f, digit(a).getAlpha(), .001f);
            assertEquals(1f, digit(a).getScaleX(), .001f);
            second(true, 9);
            assertEquals("9", digit(a).getText().toString());
            assertEquals("on the tick, no gap", 1f, digit(a).getAlpha(), .001f);
            List<TextView> digits = getField(a, "digits");
            assertEquals(1, digits.stream().filter(d -> d.getAlpha() > 0f).count());
            press(a, KeyEvent.KEYCODE_DPAD_DOWN);
            assertEquals(1f, alpha(a, "hint"), .001f);
            for (int n = 8; n >= 1; n--) second(true, n);
            assertEquals("the last second lands at tick 1", 1f, alpha(a, "shade"), .001f);
            assertEquals(0f, alpha(a, "blur"), .001f);
            assertEquals("1", digit(a).getText().toString());
            until(9500);
            RoomUi.INSTANCE.show(reference(true, 0, true));
            assertEquals(1f, alpha(a, "page"), .001f);
            assertEquals(1f, alpha(a, "scrimView"), .001f);
            assertEquals(0f, alpha(a, "shade"), .001f);
            assertEquals(0f, digit(a).getAlpha(), .001f);
            assertEquals(1f, ((View) getField(a, "note")).getAlpha(), .001f);
        } finally {
            callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 1f));
        }
    }

    @Test public void aLobbyOpenedDuringTheCountStartsInTheCountingLook() throws Exception {
        LobbyActivity a = lobby(host(5, false, "sam:READY", "priya:READY"), null);
        assertEquals("COUNTING", phase(a));
        assertEquals("no fade", 0f, alpha(a, "page"), .001f);
        assertEquals(1f, alpha(a, "blur"), .001f);
        assertEquals("5", digit(a).getText().toString());
        assertEquals(1f, digit(a).getAlpha(), .001f);
        assertNull("no card", ShadowDialog.getLatestDialog());
    }

    /** The page, back in full: words, scrim, no frost, no shade, no digit. */
    private void lobbyBack(LobbyActivity a) {
        assertEquals("LOBBY", phase(a));
        assertEquals(View.VISIBLE, ((View) getField(a, "page")).getVisibility());
        assertEquals(1f, alpha(a, "page"), .001f);
        assertEquals(1f, alpha(a, "scrimView"), .001f);
        assertEquals(0f, alpha(a, "blur"), .001f);
        assertEquals(0f, alpha(a, "veil"), .001f);
        assertEquals(0f, alpha(a, "shade"), .001f);
        assertEquals(0f, digit(a).getAlpha(), .001f);
    }

    @Test public void aHostsOwnLinkDroppingMidCountBringsBackTheLobbyWithTheReconnectingSeat() throws Exception { ownLinkDrops(true); }

    @Test public void aGuestsOwnLinkDroppingMidCountBringsBackTheLobbyWithTheReconnectingSeat() throws Exception { ownLinkDrops(false); }

    /** One count per test: the rig's paused frame clock does not carry over to a second lobby in the same test. */
    private void ownLinkDrops(boolean asHost) throws Exception {
        LobbyActivity a = startCount(asHost);
        for (int n = 9; n >= 6; n--) second(asHost, n);
        until(4300);
        assertEquals("the count is on", 0f, alpha(a, "page"), .001f);
        // What RoomAdapter publishes when the socket drops: 0 s, and your seat Reconnecting.
        RoomUi.INSTANCE.show(reference(asHost, 0, false, "RECONNECTING"));
        until(5300);
        lobbyBack(a);
        ViewGroup page = getField(a, "page");
        assertNotNull("your seat says so", find(page, "Reconnecting"));
        assertNull("no question", ShadowDialog.getLatestDialog());
        // The link is back and the room still counts: the count starts again, with its fade.
        RoomUi.INSTANCE.show(reference(asHost, 4, false));
        until(5500);
        assertEquals("COUNTING", phase(a));
        assertTrue("it fades again " + alpha(a, "page"), alpha(a, "page") > 0f && alpha(a, "page") < 1f);
        until(6300);
        assertEquals(0f, alpha(a, "page"), .001f);
        assertEquals("4", digit(a).getText().toString());
        assertEquals(1f, digit(a).getAlpha(), .001f);
    }

    @Test public void aHandOffWithNoPlayerGivesWayToTheLobbyAfterSixSeconds() throws Exception {
        LobbyActivity a = startCount(true);
        for (int n = 9; n >= 0; n--) second(true, n);
        until(15900);
        assertEquals("the player still has time", "HANDOFF", phase(a));
        until(16900);
        lobbyBack(a);
        assertNull("it asks nothing", ShadowDialog.getLatestDialog());
        assertSame(tagged(a.getWindow().getDecorView(), "start"), a.getWindow().getDecorView().findFocus());
    }

    @Test public void aHeldBackDuringTheCountStopsTheStartOnceAndNeverClosesTheLobby() throws Exception {
        LobbyActivity a = startCount(true);
        second(true, 9);
        until(1500);
        for (int r = 0; r < 6; r++) a.dispatchKeyEvent(new KeyEvent(0, r * 50L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, r));
        a.dispatchKeyEvent(new KeyEvent(0, 300, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0));
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse("the lobby stays", a.isFinishing());
        assertEquals("once", List.of("cancelStart"), calls);
        assertEquals("COUNTING", phase(a));
    }

    @Test public void aBackHeldWhileTheRoomAnswersNeverClosesTheLobbyAndAsksOnce() throws Exception {
        LobbyActivity a = startCount(true);
        second(true, 9);
        until(1500);
        a.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0));
        until(1700);
        RoomUi.INSTANCE.show(reference(true, 0, true)); // the room answers before the remote's repeats start
        until(2000);
        assertEquals("LOBBY", phase(a));
        for (int r = 1; r < 6; r++) a.dispatchKeyEvent(new KeyEvent(0, 500 + r * 50L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, r));
        a.dispatchKeyEvent(new KeyEvent(0, 800, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0));
        until(3000);
        assertFalse("the lobby stays", a.isFinishing());
        assertEquals("once", List.of("cancelStart"), calls);
        assertEquals("one Leave Room?", 1, ShadowDialog.getShownDialogs().size());
        Dialog ask = ShadowDialog.getLatestDialog();
        assertTrue(ask.isShowing());
        assertNotNull(find(ask.getWindow().getDecorView(), "Leave Room?"));
    }

    @Test public void backAgainWhileTheLobbyComesBackKeepsItsOwnLeaveRoom() throws Exception {
        LobbyActivity a = startCount(true);
        for (int n = 9; n >= 4; n--) second(true, n);
        until(6200);
        press(a, KeyEvent.KEYCODE_BACK);
        until(6400);
        RoomUi.INSTANCE.show(reference(true, 0, true));
        until(6700);
        assertEquals("LOBBY", phase(a));
        press(a, KeyEvent.KEYCODE_BACK); // before the page's fade ends
        Dialog first = ShadowDialog.getLatestDialog();
        assertTrue(first.isShowing());
        until(7500);
        assertSame("the page's end does not open a second one", first, ShadowDialog.getLatestDialog());
        assertTrue("and the user's card stays", first.isShowing());
        assertEquals(1, ShadowDialog.getShownDialogs().size());
    }

    @Test public void yourLinkDroppingAfterZeroLeavesThePlayerOpening() throws Exception {
        LobbyActivity a = startCount(true);
        for (int n = 9; n >= 0; n--) second(true, n);
        until(10200);
        assertEquals("HANDOFF", phase(a));
        RoomUi.INSTANCE.show(reference(true, 0, false, "RECONNECTING"));
        until(11200);
        assertEquals("no lobby over the opening player", "HANDOFF", phase(a));
        assertEquals(0f, alpha(a, "page"), .001f);
        until(16900);
        assertEquals("the 6 s net still covers a player that never opens", "LOBBY", phase(a));
    }

    @Test public void aHostChangeMidCountMovesTheWayOutToNotReady() throws Exception {
        LobbyActivity a = startCount(true);
        TextView hint = getField(a, "hint");
        for (int n = 9; n >= 6; n--) second(true, n);
        assertEquals("Cancel", hint.getText().toString());
        until(4300);
        RoomUi.INSTANCE.show(reference(false, 6, false)); // Justin left: this TV is a guest's now (the room's own case)
        assertEquals("Not Ready", hint.getText().toString());
        assertEquals("COUNTING", phase(a));
        press(a, KeyEvent.KEYCODE_DPAD_CENTER); // wakes it
        press(a, KeyEvent.KEYCODE_DPAD_CENTER); // presses it
        assertEquals("a guest's way out", List.of("toggleReady"), calls);
        RoomUi.INSTANCE.show(reference(true, 5, false)); // and back
        assertEquals("Cancel", hint.getText().toString());
    }

    @Test public void aStartComingRightAfterAStopCountsAgainWithNoQuestionAndTheRemoteOnTheWayOut() throws Exception {
        LobbyActivity a = startCount(true);
        for (int n = 9; n >= 4; n--) second(true, n);
        until(6200);
        press(a, KeyEvent.KEYCODE_BACK);
        until(6400);
        RoomUi.INSTANCE.show(reference(true, 0, true));
        until(6700);
        assertEquals("LOBBY", phase(a));
        clock = -50; // the new start's 10 comes 350 ms after the stop, its page still on its way back
        until(0);
        RoomUi.INSTANCE.show(reference(true, 10, false));
        assertEquals("COUNTING", phase(a));
        until(1000);
        assertEquals(0f, alpha(a, "page"), .001f);
        assertEquals("the page's lobby is put away again", View.INVISIBLE, ((View) getField(a, "page")).getVisibility());
        assertEquals("10", digit(a).getText().toString());
        assertEquals(1f, digit(a).getAlpha(), .001f);
        assertSame(getField(a, "hint"), a.getWindow().getDecorView().findFocus());
        assertNull("the stopped start's Leave Room? does not follow", ShadowDialog.getLatestDialog());
    }

    @Test public void backInTheLastSecondThenAStopGoesBackDarkWithNoBrightSharpArt() throws Exception {
        LobbyActivity a = startCount(true);
        for (int n = 9; n >= 1; n--) second(true, n);
        until(9300);
        float shade0 = alpha(a, "shade");
        assertTrue("the shade is partly in " + shade0, shade0 > .2f && shade0 < .9f);
        press(a, KeyEvent.KEYCODE_BACK);
        assertEquals(List.of("cancelStart"), calls);
        until(9400);
        RoomUi.INSTANCE.show(reference(true, 0, true));
        float dark0 = 1 - (1 - alpha(a, "scrimView")) * (1 - alpha(a, "shade")), lastBlur = alpha(a, "blur");
        while (clock < 10600) {
            until(clock + 16);
            float scrim = alpha(a, "scrimView"), shade = alpha(a, "shade"), blur = alpha(a, "blur");
            float dark = 1 - (1 - scrim) * (1 - shade);
            assertTrue("never lighter than at the stop: " + dark + " < " + dark0 + " at " + clock, dark >= dark0 - .05f);
            if (blur < lastBlur - .001f) assertTrue("the frost goes only under the returning scrim: " + scrim + " at " + clock, scrim > .6f);
            lastBlur = blur;
        }
        lobbyBack(a);
    }

    @Test public void aStopThatArrivesAfterZeroBringsTheHeldPictureBackToTheLobby() throws Exception {
        LobbyActivity a = startCount(true);
        for (int n = 9; n >= 0; n--) second(true, n);
        until(10200);
        assertEquals("HANDOFF", phase(a));
        RoomUi.INSTANCE.show(reference(true, 0, true));
        until(11200);
        lobbyBack(a);
        assertEquals(1f, ((View) getField(a, "note")).getAlpha(), .001f);
        until(17000);
        assertEquals("the hand-off's own way back does not run as well", "LOBBY", phase(a));
    }

    /** Ready is white (its word pure white, its ring and tick badge the warm white); the remote's ring stands off it, on the seat's lit tile. */
    @Test public void readyIsWhiteAndTheRemoteStillShows() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:FILE_READY"), null);
        List<RoomSeat> seats = getField(a, "seats");
        RoomFace sam = getField(seats.get(1), "face");
        assertEquals(Screen.TEXT, ((android.graphics.Paint) getField(sam, "line")).getColor());
        assertEquals(Screen.TEXT, ((android.graphics.Paint) getField(sam, "badge")).getColor());
        assertEquals(HomeStyle.WHITE, ((TextView) find(seats.get(1), "Ready")).getCurrentTextColor());
        seats.get(1).requestFocus();
        assertTrue(sam.getPicked());
        assertNotNull("the lit tile", seats.get(1).getBackground());
        assertNull(seats.get(2).getBackground());
        shot("H5-ready-white-focused", a.getWindow().getDecorView(), null);
    }

    @Test public void anOpenPlaceHasNothingToOpenAndAPersonsSeatOpensTheirMenu() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY"), null);
        List<RoomSeat> seats = getField(a, "seats");
        assertTrue("a person's seat can be reached", seats.get(1).isFocusable());
        assertFalse("your own seat has nothing to open", seats.get(0).isFocusable());
        seats.get(1).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("OK on a person opens their menu, nothing is sent yet", calls.isEmpty());
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        ShadowDialog.getLatestDialog().dismiss();
        assertFalse("an open place has nothing to open", seats.get(2).isFocusable());
        controller.pause().stop().destroy();
        LobbyActivity g = lobby(guest(0, false, "READY", "sam:READY"), null);
        List<RoomSeat> theirs = getField(g, "seats");
        assertFalse("nor for a guest", theirs.get(3).isFocusable());
    }

    @Test public void lobbyButtonsFollowWhoYouAreAndWhatIsStillOpen() throws Exception {
        // Host, nobody else Ready yet: Start waits, and the remote starts on the first guest's place.
        LobbyActivity a = lobby(host(0, false, "sam:CHECKING", "priya:CHECKING"), null);
        View root = a.getWindow().getDecorView();
        assertTrue(((RoomPill) tagged(root, "start")).getOff());
        assertTrue("first focus is the first person still short of Ready", root.findFocus() instanceof RoomSeat);
        press(a, KeyEvent.KEYCODE_DPAD_UP);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER); // on a pill of the row above
        assertEquals("a disabled Start never starts", List.of(), calls.stream().filter(c -> c.equals("start")).toList());
        // One guest turns Ready: the same lobby lets the host go (the other joins late), with no rebuild losing the focus.
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:CHECKING"));
        idle(50);
        assertFalse(((RoomPill) tagged(root, "start")).getOff());
        assertNull("no Start Without for anyone", tagged(root, "without"));
        assertTrue(root.findFocus() instanceof RoomSeat);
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
        // A guest's row is Ready (Not Ready once pressed) and Leave Room, nothing between: the languages are the host's, and the
        // player's own Audio & Subtitles changes them (owner 2026-12-18).
        LobbyActivity a = lobby(guest(0, false, "READY", "sam:READY"), null);
        View root = a.getWindow().getDecorView();
        LinearLayout row = getField(a, "pills");
        assertEquals(2, row.getChildCount());
        assertEquals(List.of("ready", "leave"), List.of(row.getChildAt(0).getTag(), row.getChildAt(1).getTag()));
        assertNull(tagged(root, "audio"));
        assertNull(find(root, "Audio & Subtitles"));
        View ready = tagged(root, "ready"), leave = tagged(root, "leave");
        assertSame(leave, ready.focusSearch(View.FOCUS_RIGHT));
        assertSame("Right stops on the last", leave, leave.focusSearch(View.FOCUS_RIGHT));
        assertSame(ready, leave.focusSearch(View.FOCUS_LEFT));
        assertSame("Left stops on the first", ready, ready.focusSearch(View.FOCUS_LEFT));
        ready.requestFocus();
        // A guest on Not Ready becomes the host (the old host left): the buttons are the host's, and the remote lands on one.
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "jordan:READY"));
        idle(50);
        assertNull(tagged(root, "ready"));
        assertNotNull("the remote stays on the row", root.findFocus());
        assertTrue(root.findFocus() instanceof RoomPill);
        // Right from the last button stops: it never drops to the sixth seat below it.
        View end = tagged(root, "leave");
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
        // Back on the countdown stops the start: the picture holds until the room answers, so the lobby never comes back
        // and goes again with the next second.
        press(a, KeyEvent.KEYCODE_BACK);
        idle(50);
        assertEquals(List.of("start", "cancelStart"), calls);
        assertEquals("COUNTING", phase(a));
        press(a, KeyEvent.KEYCODE_BACK);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("once", List.of("start", "cancelStart"), calls);
        RoomUi.INSTANCE.show(host(2, false, "sam:READY", "priya:READY"));
        idle(50);
        assertEquals("still counting", "COUNTING", phase(a));
        RoomUi.INSTANCE.show(host(0, true, "sam:READY", "priya:READY")); // stopped: the room says so (Start Cancelled)
        idle(800);
        assertEquals("the lobby comes back when the room has stopped the start", "LOBBY", phase(a));
        Dialog leave = ShadowDialog.getLatestDialog();
        assertTrue("and Back's question follows: Leave Room?", leave.isShowing());
        assertNotNull(find(leave.getWindow().getDecorView(), "Leave Room?"));
    }

    @Test public void backOnTheCountdownAsksNothingWhenTheStopCameTooLateAndTheMovieStarts() throws Exception {
        LobbyActivity a = lobby(host(3, false, "sam:READY", "priya:READY"), null);
        press(a, KeyEvent.KEYCODE_BACK);
        idle(50);
        assertEquals(List.of("cancelStart"), calls);
        // The room refused (it was too late): the countdown ends without a cancel, the movie is starting.
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY"));
        idle(50);
        assertEquals("HANDOFF", phase(a));
        assertEquals("no lobby words while the player opens", 0f, alpha(a, "page"), .001f);
        Dialog latest = ShadowDialog.getLatestDialog();
        assertTrue("no Leave Room? as the movie begins", latest == null || !latest.isShowing());
        controller.pause().stop().destroy();
        calls.clear();
        // A guest's Not Ready that landed (they are no longer Ready) is a stop too.
        LobbyActivity g = lobby(guest(3, false, "READY", "sam:READY"), null);
        press(g, KeyEvent.KEYCODE_BACK);
        idle(50);
        assertEquals(List.of("toggleReady"), calls);
        RoomUi.INSTANCE.show(guest(0, false, "FILE_READY", "sam:READY"));
        idle(800);
        Dialog ask = ShadowDialog.getLatestDialog();
        assertTrue(ask.isShowing());
        assertNotNull(find(ask.getWindow().getDecorView(), "Leave Room?"));
    }

    @Test public void aMenuOrQuestionOpenWhenTheCountdownStartsGoesAndSoDoesTheOneForSomeoneWhoLeaves() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        Dialog menu = openSeat(a, 3);
        assertTrue(menu.isShowing());
        RoomUi.INSTANCE.show(host(3, false, "sam:READY", "priya:READY", "jordan:READY"));
        idle(50);
        assertFalse("the menu does not wait under the countdown", menu.isShowing());
        RoomUi.INSTANCE.show(host(0, true, "sam:READY", "priya:READY", "jordan:READY"));
        idle(50);
        controller.pause().stop().destroy();
        // Jordan's menu goes when Jordan does.
        LobbyActivity b = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        Dialog theirs = openSeat(b, 3);
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY"));
        idle(50);
        assertFalse(theirs.isShowing());
        // Another seat's menu stays.
        LobbyActivity c = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        Dialog sams = openSeat(c, 1);
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY"));
        idle(50);
        assertTrue(sams.isShowing());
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

    @Test public void homeTabsLeadStraightToSettingsRegardlessOfRoomAvailability() throws Exception {
        for (boolean enabled : new boolean[]{false,true}) for (String[] tabs : new String[][]{SIX,ALL}) {
            MainActivity home = homeBar(100,enabled,tabs);
            View header = callInstanceMethod(home,"header");
            layoutHeader(header);
            assertNull(named(header,"Join Room"));
            LinearLayout nav = getField(home,"navBar");
            View gear = getField(home,"settingsGear");
            int i = nav.getChildCount() - 1;
            while (nav.getChildAt(i).getVisibility() != View.VISIBLE) i--;
            // The Notification Center bell sits between the last tab and the gear: tab → bell → gear.
            View bell = ((Bell) getField(home,"bell")).getView();
            assertEquals(View.VISIBLE,bell.getVisibility());
            assertEquals(bell.getId(),nav.getChildAt(i).getNextFocusRightId());
            assertEquals(nav.getChildAt(i).getId(),bell.getNextFocusLeftId());
            assertEquals(gear.getId(),bell.getNextFocusRightId());
            assertEquals(bell.getId(),gear.getNextFocusLeftId());
        }
    }

    @Test public void quickJoinOpensAsActiveProfileAndBackKeepsFocus() {
        ActivityController<SettingsActivity> settings = Robolectric.buildActivity(SettingsActivity.class).setup();
        SettingsActivity a = settings.get();
        ViewGroup rows = getField(a,"detailRows");
        View reorder = rows.getChildAt(0);
        assertNotNull(find(reorder,"Reorder"));
        View row = rows.getChildAt(1);
        assertEquals("joinRoom",row.getTag());
        assertNotNull(find(row,"Join Room"));
        press(a,KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue(reorder.isFocused());
        assertSame(row,reorder.focusSearch(View.FOCUS_DOWN));
        assertTrue(row.requestFocus());
        row.performClick();
        Intent intent = shadowOf(a).getNextStartedActivity();
        assertEquals(JoinRoomActivity.class.getName(),intent.getComponent().getClassName());
        settings.pause().stop();
        ActivityController<JoinRoomActivity> join = Robolectric.buildActivity(JoinRoomActivity.class,intent).setup();
        assertNotNull(find(join.get().getWindow().getDecorView(),"Joining as Alex"));
        press(join.get(),KeyEvent.KEYCODE_BACK);
        assertTrue(join.get().isFinishing());
        join.pause().stop().destroy();
        settings.restart().start().resume();
        assertTrue(row.isFocused());
        settings.pause().stop().destroy();
    }

    private void togglePin(View row) {
        idle(100);
        assertTrue(row.requestFocus());
        idle(100);
        int ok = KeyEvent.KEYCODE_DPAD_CENTER;
        row.dispatchKeyEvent(new KeyEvent(0,0,KeyEvent.ACTION_DOWN,ok,0));
        assertTrue(row.dispatchKeyEvent(new KeyEvent(0,900,KeyEvent.ACTION_DOWN,ok,1)));
        row.dispatchKeyEvent(new KeyEvent(0,950,KeyEvent.ACTION_UP,ok,0));
        idle(100);
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertTrue(ShadowDialog.getLatestDialog().getCurrentFocus().performClick());
        idle(100);
    }

    @Test public void quickJoinCanBeRemovedAndRepinnedFromProfileAndIsHiddenWhenOff() {
        app.getSharedPreferences("settings",0).edit().putString("quickSettings@p1","[\"tabs\"]").commit();
        for (int pass=0; pass<3; pass++) {
            boolean enabled = pass != 1;
            RoomUi.INSTANCE.setAvailable(enabled);
            ActivityController<SettingsActivity> settings = Robolectric.buildActivity(SettingsActivity.class).setup();
            SettingsActivity a = settings.get();
            ViewGroup rows = getField(a,"detailRows");
            View row = rows.findViewWithTag("joinRoom");
            assertEquals(pass == 0,row != null);
            if (pass == 0) {
                assertSame(rows.getChildAt(1),row);
                togglePin(row);
            }
            assertNull(rows.findViewWithTag("joinRoom"));
            assertNotNull(rows.findViewWithTag("tabs"));
            Map<?,View> groups = getField(a,"groupViews");
            for (Map.Entry<?,View> entry : groups.entrySet())
                if ("PROFILE".equals(entry.getKey().toString())) entry.getValue().requestFocus();
            View full = rows.findViewWithTag("joinRoom");
            assertEquals(enabled,full != null);
            if (pass == 2) {
                togglePin(full);
                for (Map.Entry<?,View> entry : groups.entrySet())
                    if ("QUICK".equals(entry.getKey().toString())) entry.getValue().requestFocus();
                assertEquals("tabs", rows.getChildAt(1).getTag());
                assertEquals("joinRoom", rows.getChildAt(2).getTag());
                idle(100);
                rows.getChildAt(0).performClick(); // Reorder
                assertTrue((Boolean)getField(a,"reordering"));
                View join = rows.getChildAt(2);
                assertTrue(join.requestFocus());
                join.performClick();
                assertSame(join,getField(a,"pickedSetting"));
                assertSame(join,a.getWindow().getDecorView().findFocus());
                shadowOf(a).setCurrentFocus(join); // Robolectric keeps Activity.currentFocus separate from the real view focus.
                press(a,KeyEvent.KEYCODE_DPAD_UP);
                assertSame(join,rows.getChildAt(1));
                assertSame(rows.getChildAt(0),getField(a,"firstDetail"));
                assertNull(shadowOf(a).getNextStartedActivity());
            }
            settings.pause().stop().destroy();
        }
    }

    /** The profile in use: the host's name (Maya) where the reference's host is the viewer, Alex everywhere else. */
    private void profile(String name, int color) throws Exception {
        JSONArray profiles = new JSONArray().put(new JSONObject().put("id", "p1").put("name", name).put("color", color).put("authKey", "room-fixture"));
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).commit();
    }

    private DetailsActivity details() throws Exception {
        image("cards", "https://art.test/title#1000#trimmed", art("logo.png"));
        image("screens", "https://art.test/back#1920", art("back.jpg"));
        Intent intent = new Intent().putExtra("id", "tt0816692").putExtra("type", "movie").putExtra("name", "Interstellar");
        DetailsActivity a = Robolectric.buildActivity(DetailsActivity.class, intent).setup().get();
        controller = null;
        Meta movie = new Meta(new JSONObject().put("logo", "https://art.test/title").put("type", "movie").put("id", "tt0816692").put("name", "Interstellar").put("releaseInfo", "2014")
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

    @Test public void titlePageOffersWatchPartyIconAndOpensHostMovie() throws Exception {
        profile("Maya", MAYA);
        DetailsActivity a = details();
        View root = a.getWindow().getDecorView();
        idle(300);
        TextView together = getField(a, "togetherButton");
        assertNotNull(together);
        TextView play = getField(a, "playButton");
        TextView trailer = getField(a, "trailerButton");
        TextView similar = getField(a, "similarButton");
        ViewGroup row = getField(a, "buttonRow");
        assertSame(getField(a, "listButton"), row.getChildAt(0));
        assertSame(getField(a, "watchlistButton"), row.getChildAt(1));
        assertSame(together, row.getChildAt(2));
        assertSame(similar, row.getChildAt(3));
        assertEquals(View.INVISIBLE, similar.getVisibility());
        assertEquals(together.getId(), together.getNextFocusRightId());
        assertEquals("Watch Party", together.getContentDescription());
        assertNull(getField(a, "guideButton"));
        for (View button : List.of(play, trailer, together)) assertFalse(button.getDefaultFocusHighlightEnabled());
        assertSame(trailer, play.focusSearch(View.FOCUS_RIGHT));
        assertSame(play, trailer.focusSearch(View.FOCUS_LEFT));
        assertSame(row.getChildAt(1), together.focusSearch(View.FOCUS_LEFT));
        // ShadowActivity stores currentFocus separately from the actual window focus.
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((old, now) -> shadowOf(a).setCurrentFocus(now));
        together.setFocusableInTouchMode(true);
        play.setFocusableInTouchMode(true);
        // Ends at, top left, in the Home facts line's gold: the words at 80%, the time full TUNGSTEN.
        setField(a, "endsLeftMs", 169 * 60_000L);
        callInstanceMethod(a, "showEnds");
        assertTrue(play.requestFocus());
        shot("rest", root, null);
        assertTrue(together.requestFocus());
        HeroFocusState saved = callInstanceMethod(a, "captureHeroFocus");
        assertEquals(HeroControlFocus.TOGETHER, saved.getControl());
        assertTrue(play.requestFocus());
        View target = callInstanceMethod(a, "heroFocusView", ClassParameter.from(HeroFocusState.class, saved));
        callInstanceMethod(a, "restoreHeroFocus", ClassParameter.from(View.class, target));
        shot("focused", root, null);
        assertTrue(together.hasFocus());
        assertEquals("Watch Party", ((TextView) getField(a, "rowWords")).getText().toString());
        callInstanceMethod(a, "revealSimilar", ClassParameter.from(TextView.class, similar));
        idle(300);
        assertSame(similar, together.focusSearch(View.FOCUS_RIGHT));
        assertTrue(together.hasFocus());
        TextView ends = (TextView) ((kotlin.Lazy<?>) getField(a, "endsAt$delegate")).getValue();
        assertEquals(View.VISIBLE, ends.getVisibility());
        assertEquals(Screen.TUNGSTEN & 0xCCFFFFFF, ends.getCurrentTextColor());
        assertEquals("tnum", ends.getFontFeatureSettings());
        android.text.Spanned line = (android.text.Spanned) ends.getText();
        assertTrue(line.toString().startsWith("Ends at "));
        android.text.style.ForegroundColorSpan[] gold = line.getSpans(0, line.length(), android.text.style.ForegroundColorSpan.class);
        assertEquals(1, gold.length);
        assertEquals(Screen.TUNGSTEN, gold[0].getForegroundColor());
        assertEquals("Ends at ".length(), line.getSpanStart(gold[0]));
        assertEquals(line.length(), line.getSpanEnd(gold[0]));
        shot("H1-details", root, null);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        idle(50);
        Dialog card = ShadowDialog.getLatestDialog();
        assertTrue(card.isShowing());
        assertNotNull(find(card.getWindow().getDecorView(), "Host a Watch Party!"));
        assertNull(find(card.getWindow().getDecorView(), "Everyone needs a copy of this movie."));
        shot("H2-consent", root, card);
        press(card, KeyEvent.KEYCODE_DPAD_CENTER); // Choose a Source has the first focus
        assertFalse(card.isShowing());
        // The file list opens in pick mode for this title (the room service is asked only once a file is chosen).
        Intent list = shadowOf(a).getNextStartedActivity();
        assertEquals(StreamsActivity.class.getName(), list.getComponent().getClassName());
        assertTrue(list.getBooleanExtra("together", false));
        assertTrue(list.getBooleanExtra("pick", false));
        assertEquals("tt0816692", list.getStringExtra("id"));
        assertEquals("Interstellar", RoomUi.INSTANCE.getMovie().getTitle());
        assertTrue(calls.isEmpty());
    }

    @Test public void noWatchTogetherWhileTheRoomServiceIsOff() throws Exception {
        RoomUi.INSTANCE.setAvailable(false);
        DetailsActivity a = details();
        assertNull(getField(a, "togetherButton"));
        assertSame(getField(a, "playButton"), callInstanceMethod(a, "heroFocusView",
            ClassParameter.from(HeroFocusState.class, new HeroFocusState(HeroControlFocus.TOGETHER, 0))));
        assertNull(getField(a, "guideButton"));
    }

    // ---------------------------------------------------------------- slice 2: menus, confirmations, errors, the file list

    private static kotlin.jvm.functions.Function0<kotlin.Unit> run(Runnable r) { return () -> { r.run(); return kotlin.Unit.INSTANCE; }; }

    /** Opens the menu of the person in seat [index] (the lobby's focus goes to the seat first). */
    private Dialog openSeat(LobbyActivity a, int index) {
        List<RoomSeat> seats = getField(a, "seats");
        seats.get(index).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog menu = ShadowDialog.getLatestDialog();
        assertTrue(menu.isShowing());
        return menu;
    }

    private void tap(Dialog card, String words) {
        View v = find(card.getWindow().getDecorView(), words);
        assertNotNull(words, v);
        View row = v;
        while (row != null && !row.isClickable()) row = row.getParent() instanceof View ? (View) row.getParent() : null;
        assertNotNull("something to press on " + words, row);
        row.performClick();
        idle(50);
    }

    @Test public void aHostsMenuOnSomeoneCheckingIsMuteAndRemove() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        Dialog menu = openSeat(a, 3);
        View m = menu.getWindow().getDecorView();
        assertNotNull(find(m, "Jordan"));
        assertNotNull(find(m, "Checking Source…"));
        assertNotNull(find(m, "Hide their messages and reactions on this TV"));
        assertNotNull(find(m, "The room code will change"));
        assertNull("nobody is started without", find(m, "Start Without Jordan"));
        assertNull("no per-person file items", find(m, "Choose Another Source"));
        assertEquals("the lobby's person menu hugs its longest line too", 577, menu.getWindow().getAttributes().width);
        shot("H6-person-menu", a.getWindow().getDecorView(), menu);
        // Remove asks first, naming them, and Cancel is the safe first button.
        tap(menu, "Remove");
        Dialog ask = ShadowDialog.getLatestDialog();
        assertNotSame(menu, ask);
        assertFalse("the menu makes way for the question", menu.isShowing());
        assertNotNull(find(ask.getWindow().getDecorView(), "Remove Jordan?"));
        shot("H6-remove-confirm", a.getWindow().getDecorView(), ask);
        press(ask, KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("Cancel removes nobody", calls.isEmpty());
        openSeat(a, 3);
        tap(ShadowDialog.getLatestDialog(), "Remove");
        tap(ShadowDialog.getLatestDialog(), "Remove");
        assertEquals(List.of("remove jordan"), calls);
        calls.clear();
        // Mute acts on the spot, with no question, and Back only closes the menu.
        Dialog again = openSeat(a, 3);
        press(again, KeyEvent.KEYCODE_DPAD_CENTER); // Mute has the first focus
        assertEquals(List.of("mute jordan"), calls);
        Dialog last = openSeat(a, 3);
        last.cancel();
        idle(50);
        assertFalse(last.isShowing());
        assertTrue("focus returns to the circle", ((List<RoomSeat>) getField(a, "seats")).get(3).isFocused());
    }

    @Test public void aGuestWithoutAFileGetsTheSameMenuAndNoStartWithoutAnywhere() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:UNAVAILABLE"), null);
        View root = a.getWindow().getDecorView();
        assertNull("no Start Without pill", find(root, "Start Without Jordan"));
        assertNull(find(root, "Start Without Them"));
        assertNull("no names line under the count", find(root, "Jordan · Source Unavailable"));
        assertNull("the count says it: no Waiting for", find(root, "Waiting for 1 Person"));
        Dialog menu = openSeat(a, 3);
        View m = menu.getWindow().getDecorView();
        assertNotNull(find(m, "Jordan"));
        assertNull("no 'doesn’t have this file' line", find(m, "Jordan doesn’t have this file."));
        assertNull(find(m, "Start Without Jordan"));
        assertNull(find(m, "Choose Another Source"));
        assertNotNull(find(m, "Mute"));
        assertNotNull(find(m, "Remove"));
        // Design choice C: the selected row is soft grey, not the app's white.
        assertEquals(Screen.ROW_FOCUSED, ((android.graphics.drawable.GradientDrawable) m.findFocus().getBackground()).getColor().getDefaultColor());
        menu.dismiss();
    }

    @Test public void startGoesWithWhoeverIsReadyAndHasTheFirstFocus() throws Exception {
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:CHECKING", "jordan:FILE_READY"), null);
        View start = tagged(a.getWindow().getDecorView(), "start");
        assertTrue("Start has the first focus when it can go", start.isFocused());
        assertEquals("Ends at", statusLine(a).substring(0, 7));
        start.performClick();
        assertEquals(List.of("start"), calls);
        controller.pause().stop().destroy();
        calls.clear();
        // Nobody else Ready yet: Start is off and the first person still short of Ready has the focus.
        LobbyActivity b = lobby(host(0, false, "sam:FILE_READY", "priya:CHECKING"), null);
        assertTrue(((RoomPill) tagged(b.getWindow().getDecorView(), "start")).getOff());
        assertTrue(((List<RoomSeat>) getField(b, "seats")).get(1).isFocused());
        tagged(b.getWindow().getDecorView(), "start").performClick();
        assertTrue("a Start that can't go does nothing", calls.isEmpty());
    }

    /** Pass 10: the host opened the lobby alone, so the remote began on Choose Another Source (Start could not go, as drawn),
     *  and it was still there when the guest was Ready: OK opened the sources. Start takes the remote once it can go,
     *  unless a key was pressed meanwhile. */
    @Test public void startTakesTheRemoteOnceItCanGoIfTheHostHasNotMovedIt() throws Exception {
        LobbyActivity a = lobby(host(0, false), null);
        View root = a.getWindow().getDecorView();
        assertTrue("alone, as drawn: Choose Another Source", tagged(root, "change").isFocused());
        RoomUi.INSTANCE.show(host(0, false, "sam:FILE_READY"));
        idle(100);
        assertTrue("Start still can't go", tagged(root, "change").isFocused());
        RoomUi.INSTANCE.show(host(0, false, "sam:READY"));
        idle(100);
        assertTrue(tagged(root, "start").isFocused());
        assertFalse(((RoomPill) tagged(root, "start")).getOff());
        controller.pause().stop().destroy();
        // The host pressed a key: the remote stays where they have it.
        LobbyActivity b = lobby(host(0, false), null);
        View theirs = b.getWindow().getDecorView();
        press(b, KeyEvent.KEYCODE_DPAD_UP);
        RoomUi.INSTANCE.show(host(0, false, "sam:READY"));
        idle(100);
        assertTrue(tagged(theirs, "change").isFocused());
        controller.pause().stop().destroy();
        // Not a move: the OK that opened the lobby being let go, and the volume.
        LobbyActivity c = lobby(host(0, false), null);
        c.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER));
        press(c, KeyEvent.KEYCODE_VOLUME_UP);
        press(c, KeyEvent.KEYCODE_VOLUME_MUTE);
        RoomUi.INSTANCE.show(host(0, false, "sam:READY"));
        idle(100);
        assertTrue(tagged(c.getWindow().getDecorView(), "start").isFocused());
    }

    @Test public void aGuestsMenuIsMuteOnly() throws Exception {
        LobbyActivity a = lobby(guest(0, false, "FILE_READY", "sam:FILE_READY", "priya:READY"), null);
        Dialog menu = openSeat(a, 2);
        View m = menu.getWindow().getDecorView();
        assertNotNull(find(m, "Sam hasn’t pressed Ready."));
        assertNotNull(find(m, "Mute"));
        assertNull("a guest can't remove anyone", find(m, "Remove"));
        shot("G6-person-menu", a.getWindow().getDecorView(), menu);
        menu.dismiss();
        // The host's circle, seen by a guest, says Host.
        Dialog host = openSeat(a, 0);
        assertNotNull(find(host.getWindow().getDecorView(), "Host"));
        assertNull(find(host.getWindow().getDecorView(), "Remove"));
    }

    @Test public void backAsksToLeaveAndEndsOnlyWhenAsked() throws Exception {
        // A host with guests: Stay is first, then Leave Room and End for Everyone.
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        press(a, KeyEvent.KEYCODE_BACK);
        Dialog leave = ShadowDialog.getLatestDialog();
        assertTrue(leave.isShowing());
        assertNotNull(find(leave.getWindow().getDecorView(), "Leave Room?"));
        assertNotNull(find(leave.getWindow().getDecorView(), "End for Everyone"));
        shot("H6-leave-host", a.getWindow().getDecorView(), leave);
        press(leave, KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("Stay stays", calls.isEmpty());
        assertFalse(leave.isShowing());
        press(a, KeyEvent.KEYCODE_BACK);
        tap(ShadowDialog.getLatestDialog(), "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
        calls.clear();
        assertNull("End Room is in Leave Room?", tagged(a.getWindow().getDecorView(), "end"));
        tagged(a.getWindow().getDecorView(), "leave").performClick();
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "End for Everyone");
        assertEquals(List.of("endRoom"), calls);
        controller.pause().stop().destroy();
        calls.clear();
        // A host alone: Stay or Leave Room, which ends it (no one to hand it to).
        LobbyActivity alone = lobby(host(0, false), null);
        press(alone, KeyEvent.KEYCODE_BACK);
        Dialog only = ShadowDialog.getLatestDialog();
        assertNotNull(find(only.getWindow().getDecorView(), "Leave Room?"));
        assertNull(find(only.getWindow().getDecorView(), "After 30 seconds, the longest-joined guest still here will host."));
        assertEquals("491 px as drawn, no minimum", 491, HostCardTest.hugs(only), 30);
        shot("H6-leave-host-alone", alone.getWindow().getDecorView(), only);
        tap(only, "Leave Room");
        assertEquals(List.of("endRoom"), calls);
        controller.pause().stop().destroy();
        calls.clear();
        // A guest: everyone else stays.
        LobbyActivity g = lobby(guest(0, false, "FILE_READY", "sam:FILE_READY", "priya:READY"), null);
        press(g, KeyEvent.KEYCODE_BACK);
        Dialog guestLeave = ShadowDialog.getLatestDialog();
        assertNotNull(find(guestLeave.getWindow().getDecorView(), "Everyone else can stay in the room."));
        shot("G6-leave", g.getWindow().getDecorView(), guestLeave);
        tap(guestLeave, "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
    }

    @Test public void aCardHasThePageBehindItAtRestAndTheFocusLookComesBackWhenTheLastOneCloses() throws Exception {
        // Start is lit (dark on white) while the remote is on it; behind any card it is drawn at rest, though the remote has not moved.
        LobbyActivity a = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        TextView start = (TextView) tagged(a.getWindow().getDecorView(), "start");
        assertTrue(start.isFocused());
        assertEquals(Screen.BASE, start.getCurrentTextColor());
        press(a, KeyEvent.KEYCODE_BACK);
        Dialog leave = ShadowDialog.getLatestDialog();
        assertTrue("the remote is still on Start", start.isFocused());
        assertEquals("behind Leave Room? Start is at rest", HomeStyle.WHITE, start.getCurrentTextColor());
        // The room refreshes under the card (every state change redraws the buttons): still at rest.
        RoomUi.INSTANCE.show(host(0, false, "sam:READY", "priya:READY", "jordan:READY"));
        idle(100);
        assertEquals(HomeStyle.WHITE, start.getCurrentTextColor());
        press(leave, KeyEvent.KEYCODE_DPAD_CENTER); // Stay
        assertFalse(leave.isShowing());
        assertEquals("the look is back when the card closes", Screen.BASE, start.getCurrentTextColor());
        controller.pause().stop().destroy();
        // A person's menu, then the question it opens: the seat is at rest through both, lit again after both.
        LobbyActivity b = lobby(host(0, false, "sam:READY", "priya:READY", "jordan:CHECKING"), null);
        List<RoomSeat> seats = getField(b, "seats");
        Dialog menu = openSeat(b, 3);
        assertTrue("the remote is still on Jordan", seats.get(3).isFocused());
        assertNull("behind the menu Jordan's seat is at rest", seats.get(3).getBackground());
        tap(menu, "Remove");
        Dialog remove = ShadowDialog.getLatestDialog();
        assertNotSame(menu, remove);
        assertNull("the menu going and the question coming does not light the page", seats.get(3).getBackground());
        tap(remove, "Cancel");
        assertNotNull(seats.get(3).getBackground());
        controller.pause().stop().destroy();
        // A button that is rebuilt under a card (a guest's Ready becomes Not Ready) comes up at rest.
        LobbyActivity g = lobby(guest(0, false, "FILE_READY", "sam:READY"), null);
        press(g, KeyEvent.KEYCODE_BACK);
        Dialog guestLeave = ShadowDialog.getLatestDialog();
        RoomUi.INSTANCE.show(guest(0, false, "READY", "sam:READY"));
        idle(100);
        TextView ready = (TextView) tagged(g.getWindow().getDecorView(), "ready");
        assertEquals("Not Ready", ready.getText().toString());
        assertTrue(ready.isFocused());
        assertEquals(HomeStyle.WHITE, ready.getCurrentTextColor());
        guestLeave.dismiss();
        idle(50); // a dialog tells its listener on the next message
        assertEquals(Screen.BASE, ready.getCurrentTextColor());
    }

    @Test public void aGuestsFileMatchPagesHaveNothingToPress() throws Exception {
        Object[][] scenes = {
            {"G5-joined", matching("JOINED", false)},
            {"G5-checking", matching("CHECKING", false)},
            {"G5-file-ready", matching("FILE_READY", false)},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], null);
            View root = a.getWindow().getDecorView();
            assertNull(scene[0] + ": nothing to press while the TV finds its copy", tagged(root, "leave"));
            assertNull(find(root, "Try Again"));
            for (RoomSeat seat : (List<RoomSeat>) getField(a, "seats")) assertFalse(scene[0] + ": the circles are only to look at", seat.isFocusable());
            assertNull(scene[0] + ": no focus", root.findFocus());
            shot((String) scene[0], root, null);
            controller.pause().stop().destroy();
            controller = null;
        }
        // Back opens Leave Room? even with nothing focusable.
        calls.clear();
        LobbyActivity a = lobby(matching("CHECKING", false), null);
        press(a, KeyEvent.KEYCODE_BACK);
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertNotNull(find(ShadowDialog.getLatestDialog().getWindow().getDecorView(), "Leave Room?"));
    }

    @Test public void cantPlayThisMovieHasOneButtonThatLeavesAndBackDoesTheSame() throws Exception {
        LobbyActivity a = lobby(matching("CHECKING", true), null);
        Dialog card = ShadowDialog.getLatestDialog();
        assertTrue(card.isShowing());
        View c = card.getWindow().getDecorView();
        assertNotNull(find(c, "Can’t Play This Movie"));
        assertNotNull(find(c, "None of your copies match the host’s."));
        assertNull("one button only", find(c, "Cancel"));
        assertNull(find(c, "Try Again"));
        shot("G5-cant-play", a.getWindow().getDecorView(), card);
        // The state arriving again keeps the same card.
        RoomUi.INSTANCE.show(matching("CHECKING", true));
        idle(50);
        assertSame(card, ShadowDialog.getLatestDialog());
        // Back is Leave Room, with no question after it.
        card.cancel();
        idle(50);
        assertEquals(List.of("leaveRoom"), calls);
        calls.clear();
        // The button is the same; and once the state no longer says so the card goes.
        LobbyActivity b = lobby(matching("CHECKING", true), null);
        tap(ShadowDialog.getLatestDialog(), "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
        RoomUi.INSTANCE.show(matching("CHECKING", false));
        idle(50);
        assertFalse(ShadowDialog.getLatestDialog() != null && ShadowDialog.getLatestDialog().isShowing());
    }

    // ---- Join Room's errors and Joining Room… (G2, G4)

    private JoinRoomActivity joined(String code) throws Exception {
        JoinRoomActivity a = join().get();
        type(a, code);
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        return a;
    }

    @Test public void joinErrorsAreCardsWithTheirOwnButtons() throws Exception {
        Object[][] cases = {
            {"G2-error-unavailable", RoomStep.NO_ROOM, "Room Unavailable", "Check the code or ask for a new invite.", "Edit Code", "Cancel"},
            {"G2-error-expired", RoomStep.EXPIRED, "Invite Expired", "Check the code or ask for a new invite.", "Edit Code", "Cancel"},
            {"G2-error-full", RoomStep.FULL, "Room Full", "This room has six people.", "Back to Join Room", null},
            {"G2-error-removed", RoomStep.REMOVED, "You Were Removed", "The host removed you from this room.", "Back to Join Room", null},
            {"G2-error-limit", RoomStep.TOO_MANY, "Too Many Tries", "Try again in a few minutes.", "Back to Join Room", null},
            {"G2-service-down", RoomStep.SERVICE_DOWN, "Watch Party Is Unavailable", "Try again later.", "Try Again", "Cancel"},
        };
        for (Object[] c : cases) {
            calls.clear();
            JoinRoomActivity a = joined("0000");
            assertEquals(List.of("join 0000"), calls);
            RoomUi.INSTANCE.step((RoomStep) c[1]);
            idle(50);
            Dialog card = ShadowDialog.getLatestDialog();
            assertTrue(c[0] + " shows a card", card.isShowing());
            View root = card.getWindow().getDecorView();
            assertNotNull(c[2].toString(), find(root, (String) c[2]));
            assertNotNull(c[3].toString(), find(root, (String) c[3]));
            assertNotNull(find(root, (String) c[4]));
            if (c[5] != null) assertNotNull(find(root, (String) c[5])); else assertNull("one button only", find(root, "Cancel"));
            shot((String) c[0], a.getWindow().getDecorView(), card);
            assertEquals("the first button starts focused", find(root, (String) c[4]), root.findFocus());
            controller.pause().stop().destroy();
            controller = null;
            card.dismiss();
            RoomUi.INSTANCE.step(null);
        }
    }

    @Test public void editCodeBackToJoinCancelAndRetryDoWhatTheyName() throws Exception {
        // Room Unavailable: Edit Code clears the code and gives the pad back; Back is Edit Code.
        JoinRoomActivity a = joined("5164");
        View root = a.getWindow().getDecorView();
        RoomUi.INSTANCE.step(RoomStep.NO_ROOM);
        idle(50);
        Dialog card = ShadowDialog.getLatestDialog();
        card.cancel(); // Back
        idle(50);
        assertNull("the card is gone", RoomUi.INSTANCE.getStep());
        assertEquals("the code is cleared", 4, count(root, "•"));
        assertFalse(((RoomPill) tagged(root, "join")).isFocused());
        assertTrue("the remote lands on the pad", root.findFocus() instanceof TextView);
        type(a, "5165");
        calls.clear();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("a second code can be tried", List.of("join 5165"), calls);
        // Room Unavailable's Cancel leaves Join Room.
        RoomUi.INSTANCE.step(RoomStep.NO_ROOM);
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "Cancel");
        assertTrue(a.isFinishing());
        controller.pause().stop().destroy();
        controller = null;
        // Service down: Retry asks again with the same code; Cancel and Back only close the card.
        calls.clear();
        JoinRoomActivity b = joined("5163");
        RoomUi.INSTANCE.step(RoomStep.SERVICE_DOWN);
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "Try Again");
        assertEquals(List.of("join 5163", "join 5163"), calls);
        // Retry is Join Room's own press: it waits for the answer, and a second press asks nothing more.
        assertTrue("Join Room waits", ((RoomPill) tagged(b.getWindow().getDecorView(), "join")).getOff());
        tagged(b.getWindow().getDecorView(), "join").performClick();
        assertEquals(List.of("join 5163", "join 5163"), calls);
        RoomUi.INSTANCE.step(RoomStep.SERVICE_DOWN);
        idle(50);
        ShadowDialog.getLatestDialog().cancel();
        idle(50);
        assertNull(RoomUi.INSTANCE.getStep());
        assertFalse(b.isFinishing());
        // Room Full: Back to Join Room gives the pad back.
        RoomUi.INSTANCE.step(RoomStep.FULL);
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "Back to Join Room");
        assertEquals(4, count(b.getWindow().getDecorView(), "•"));
    }

    @Test public void joiningRoomIsAPageWithOnlyCancel() throws Exception {
        JoinRoomActivity a = joined("5163");
        View root = a.getWindow().getDecorView();
        // The spinner turns only while its page is shown: no frame loop for the whole of Join Room.
        android.animation.ValueAnimator turner = getField(((ViewGroup) getField(a, "joining")).getChildAt(1), "turner");
        assertFalse("no spinner while the page is hidden", turner.isStarted());
        RoomUi.INSTANCE.step(RoomStep.JOINING);
        assertTrue("it turns as soon as the page shows", turner.isStarted()); // (not after an idle: Robolectric's fake frames end an endless animator)
        // The remote's Volume and Mute (and the media keys) are the window's; only the pad, the digits and Delete are swallowed.
        for (int key : new int[]{KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE})
            assertFalse("key " + key + " goes on to the window", a.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
        for (int key : new int[]{KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_2})
            assertTrue("key " + key + " reaches nothing under the page", a.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
        assertNotNull(find(root, "Joining Room…"));
        shot("G4-joining", root, null);
        View cancelPill = (View) ((View) getField(a, "joining")).getTag();
        assertTrue("Cancel has the remote", cancelPill.isFocused());
        calls.clear();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("cancelJoin"), calls);
        calls.clear();
        press(a, KeyEvent.KEYCODE_BACK);
        assertEquals("Back is Cancel", List.of("cancelJoin"), calls);
        RoomUi.INSTANCE.step(null);
        idle(50);
        assertNotNull("Join Room is back", tagged(root, "join"));
        assertFalse("and the spinner stops with its page", turner.isStarted());
    }

    @Test public void aCardLeftUpWhenJoinRoomWasClosedDoesNotComeBackWithTheNextVisit() throws Exception {
        RoomUi.INSTANCE.step(RoomStep.NO_ROOM); // Home closed Join Room with its error card up
        JoinRoomActivity a = join().get();
        assertNull("the step is cleared when the screen opens", RoomUi.INSTANCE.getStep());
        Dialog latest = ShadowDialog.getLatestDialog();
        assertTrue("no stale card", latest == null || !latest.isShowing());
        assertNotNull(tagged(a.getWindow().getDecorView(), "join"));
        RoomUi.INSTANCE.step(RoomStep.TOO_MANY); // a refusal during this visit still shows
        idle(50);
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
    }

    // ---- Choose a Source (H3) and its cards (H4)

    private Stream file(String name, double gb, boolean p2p) throws Exception {
        TorrentSource torrent = p2p ? TorrentSource.Companion.from(new JSONObject().put("infoHash", "0123456789abcdef0123456789abcdef01234567").put("fileIdx", "1")) : null;
        return new Stream(name, "", "https://files.test/" + name, java.util.Collections.emptyMap(), (long) (gb * 1_000_000_000L), name, null, torrent);
    }

    private List<Stream> files() throws Exception {
        return List.of(
            file("Interstellar.2014.2160p.UHD.BluRay.REMUX.DV.HDR10.DTS-HD.MA.5.1.mkv", 91, false),
            file("Interstellar.2014.2160p.UHD.BluRay.REMUX.HDR10.DTS-HD.MA.5.1.mkv", 86, false),
            file("Interstellar.2014.2160p.UHD.BluRay.REMUX.DV.DDP5.1.mkv", 79, false),
            file("Interstellar.2014.2160p.UHD.BluRay.x265.HDR10Plus.Atmos.mkv", 48, false),
            file("Interstellar.2014.1080p.BluRay.REMUX.DTS-HD.MA.5.1.mkv", 42, false),
            file("Interstellar.2014.2160p.WEB-DL.HDR10.Atmos.mkv", 28, false),
            file("Interstellar.2014.1080p.WEB-DL.DD5.1.mkv", 9, true));
    }

    private StreamsActivity list(List<Stream> files) throws Exception {
        image("screens", "https://art.test/back#1920", art("back.jpg"));
        Intent intent = new Intent().putExtra("type", "movie").putExtra("id", "tt0816692").putExtra("name", "Interstellar")
            .putExtra("videoId", "tt0816692").putExtra("pick", true).putExtra("together", true).putExtra("background", "https://art.test/back");
        ActivityController<StreamsActivity> c = Robolectric.buildActivity(StreamsActivity.class, intent).setup();
        controller = c;
        Thread.sleep(800); // the add-on lookup fails offline; let its answer land before the rows are set
        idle(300);
        StreamsActivity a = c.get();
        LinearLayout rows = getField(a, "rowsShown");
        rows.removeAllViews();
        for (int i = 0; i < files.size(); i++) {
            rows.addView((View) callInstanceMethod(a, "streamRow", ClassParameter.from(Stream.class, files.get(i)),
                ClassParameter.from(boolean.class, i == 2), ClassParameter.from(boolean.class, false)));
        }
        // The design's panel is as tall as a long list makes it.
        ((View) rows.getParent().getParent()).setMinimumHeight(972);
        rows.getChildAt(2).requestFocus();
        return a;
    }

    @After public void clearMatch() { RoomUi.INSTANCE.setMovie(null); RoomUi.INSTANCE.step(null); }

    @Test public void chooseAFileIsTheNormalListAndAsksBeforeUsingOne() throws Exception {
        StreamsActivity a = list(files());
        View root = a.getWindow().getDecorView();
        LinearLayout rows = getField(a, "rowsShown");
        assertNotNull(find(root, "Choose a Source"));
        assertNull("no line about matching", find(root, "Pick a file everyone can match."));
        assertEquals("no match tags", 0, count(root, "Can Match") + count(root, "Can’t Match"));
        assertEquals("BEST MATCH as in the normal list", 1, count(root, "BEST MATCH"));
        assertEquals("a torrent says Slow Start as in the normal list", 1, count(root, "Slow Start"));
        assertEquals(0, count(root, "Peer to Peer"));
        for (int i = 0; i < rows.getChildCount(); i++) assertEquals("row " + i + " is not dimmed", 1f, rows.getChildAt(i).getAlpha(), 0f);
        shot("H3-sources", root, null);
        // OK on any file asks first; Use Source is the first button.
        rows.getChildAt(2).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog ask = ShadowDialog.getLatestDialog();
        View c = ask.getWindow().getDecorView();
        assertNotNull(find(c, "Use This Source?"));
        assertNotNull(find(c, "Playback starts at the beginning."));
        assertNull(find(c, "This source can share your network address."));
        assertEquals("the sentence is under 40 dp over the buttons: one line", 581, ask.getWindow().getAttributes().width);
        shot("H3-confirm", root, ask);
        press(ask, KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("useFile " + files().get(2).getFilename()), calls);
        calls.clear();
        // A file no tag marked is asked about the same way (nothing here is refused beforehand).
        rows.getChildAt(4).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(find(ShadowDialog.getLatestDialog().getWindow().getDecorView(), "Use This Source?"));
        tap(ShadowDialog.getLatestDialog(), "Cancel");
        assertTrue(calls.isEmpty());
        // A peer-to-peer file also says it can share the network address; Cancel uses nothing.
        rows.getChildAt(6).requestFocus();
        press(a, KeyEvent.KEYCODE_DPAD_CENTER);
        Dialog p2p = ShadowDialog.getLatestDialog();
        assertNotNull(find(p2p.getWindow().getDecorView(), "This source can share your network address."));
        assertEquals("both sentences wrap to the buttons", 516, p2p.getWindow().getAttributes().width);
        shot("H3-confirm-p2p", root, p2p);
        tap(p2p, "Cancel");
        assertTrue(calls.isEmpty());
        assertTrue("the row keeps the remote", rows.getChildAt(6).isFocused());
    }

    @Test public void creatingARoomShowsItsStepsOverTheList() throws Exception {
        StreamsActivity a = list(files());
        View root = a.getWindow().getDecorView();
        Object[][] cases = {
            {"H4-checking", RoomStep.CHECKING, "Checking Source…", "Cancel"},
            {"H4-creating", RoomStep.CREATING, "Creating Room…", "Cancel"},
            {"H4-unavailable", RoomStep.UNAVAILABLE, "Watch Party Is Unavailable", "Try Again"},
            {"H4-busy", RoomStep.BUSY, "Rooms Are Busy", "Try Again"},
        };
        for (Object[] c : cases) {
            RoomUi.INSTANCE.step((RoomStep) c[1]);
            idle(50);
            Dialog card = ShadowDialog.getLatestDialog();
            assertTrue(c[0].toString(), card.isShowing());
            assertNotNull(find(card.getWindow().getDecorView(), (String) c[2]));
            assertNotNull(find(card.getWindow().getDecorView(), (String) c[3]));
            shot((String) c[0], root, card);
            card.dismiss();
            RoomUi.INSTANCE.step(null);
            idle(50);
        }
        // Cancel lets the file go; Retry asks again; Back is Cancel (Cancel, after Retry).
        calls.clear();
        RoomUi.INSTANCE.step(RoomStep.CHECKING);
        idle(50);
        press(ShadowDialog.getLatestDialog(), KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("cancelCreate"), calls);
        assertNull(RoomUi.INSTANCE.getStep());
        calls.clear();
        RoomUi.INSTANCE.step(RoomStep.CREATING);
        idle(50);
        ShadowDialog.getLatestDialog().cancel();
        idle(50);
        assertEquals("Back on a step with Cancel only is Cancel", List.of("cancelCreate"), calls);
        calls.clear();
        RoomUi.INSTANCE.step(RoomStep.UNAVAILABLE);
        idle(50);
        press(ShadowDialog.getLatestDialog(), KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("retryCreate"), calls);
        RoomUi.INSTANCE.step(RoomStep.BUSY);
        idle(50);
        ShadowDialog.getLatestDialog().cancel();
        idle(50);
        assertEquals("Back after Retry is Cancel: nothing is sent", List.of("retryCreate"), calls);
        assertNull(RoomUi.INSTANCE.getStep());
        // A copy that failed its check: the source's fault, in the source's words. No Retry; its button and Back go back to the list.
        for (boolean back : new boolean[]{false, true}) {
            calls.clear();
            RoomUi.INSTANCE.step(RoomStep.BAD_FILE);
            idle(50);
            Dialog card = ShadowDialog.getLatestDialog();
            View words = card.getWindow().getDecorView();
            assertNotNull(find(words, "Source Unavailable"));
            assertNotNull(find(words, "Try another source."));
            assertNull(find(words, "Try Again"));
            assertEquals("Choose Another Source", ((TextView) card.getCurrentFocus()).getText().toString());
            if (!back) shot("H4-bad-file", root, card);
            if (back) card.cancel(); else press(card, KeyEvent.KEYCODE_DPAD_CENTER);
            idle(50);
            assertFalse(card.isShowing());
            assertEquals("nothing is asked of the room", List.of(), calls);
            assertNull(RoomUi.INSTANCE.getStep());
            assertFalse("the list stays", a.isFinishing());
        }
        // The room is made: the lobby opens and the list goes.
        RoomUi.INSTANCE.step(RoomStep.CREATING);
        idle(50);
        RoomUi.INSTANCE.show(host(0, false));
        RoomUi.INSTANCE.step(null);
        idle(50);
        // Straight on the lobby: no Room Created page.
        List<String> opened = new ArrayList<>();
        for (Intent i; (i = shadowOf(a).getNextStartedActivity()) != null; ) opened.add(i.getComponent().getClassName());
        assertEquals(List.of(LobbyActivity.class.getName()), opened);
        assertTrue(a.isFinishing());
    }

    @Test public void updateRequiredHasOnlyExit() throws Exception {
        profile("Maya", MAYA);
        DetailsActivity a = details();
        idle(300);
        Dialog card = RoomCardsKt.stepCard(a, RoomStep.UPDATE, run(() -> calls.add("exit")), run(() -> { }));
        assertNotNull(find(card.getWindow().getDecorView(), "Update Required"));
        assertNotNull(find(card.getWindow().getDecorView(), "Everyone needs a compatible version of ChadFlix."));
        assertNull(find(card.getWindow().getDecorView(), "Cancel"));
        shot("H4-update", a.getWindow().getDecorView(), card);
        card.cancel(); // Back is Exit
        idle(50);
        assertEquals(List.of("exit"), calls);
    }

    // ---- the look-only demo room (RoomDemo.kt)

    @Test public void theDemoRoomAnswersEveryCodeAndFillsTheHostsLobby() throws Exception {
        RoomDemo.INSTANCE.enable((Application) app);
        Object[][] refusals = {{"0000", RoomStep.NO_ROOM}, {"1111", RoomStep.EXPIRED}, {"2222", RoomStep.FULL}, {"3333", RoomStep.REMOVED},
            {"4444", RoomStep.SERVICE_DOWN}, {"6666", RoomStep.TOO_MANY}};
        for (Object[] r : refusals) {
            RoomUi.INSTANCE.setActions(RoomDemo.INSTANCE);
            RoomDemo.INSTANCE.join((String) r[0]);
            assertEquals("Joining Room… first", RoomStep.JOINING, RoomUi.INSTANCE.getStep());
            idle(1500);
            assertEquals(r[0].toString(), r[1], RoomUi.INSTANCE.getStep());
            RoomUi.INSTANCE.step(null);
        }
        // Retry on 4444 gets in; 5164 has no copy that matches the host's.
        RoomDemo.INSTANCE.join("4444");
        idle(1500);
        assertNotNull("the second try joins", RoomUi.INSTANCE.getState());
        RoomDemo.INSTANCE.leaveRoom();
        RoomDemo.INSTANCE.join("5164");
        idle(1500);
        assertTrue(RoomUi.INSTANCE.getState().getMatching());
        assertNull(RoomUi.INSTANCE.getStep());
        idle(3500);
        assertTrue("Can’t Play This Movie", RoomUi.INSTANCE.getState().getNoMatch());
        RoomDemo.INSTANCE.leaveRoom();
        RoomDemo.INSTANCE.join("5163");
        idle(1500 + 3500 + 100);
        assertFalse(RoomUi.INSTANCE.getState().getNoMatch());
        assertEquals(SeatStatus.FILE_READY, RoomUi.INSTANCE.getState().getYou().getStatus());
        idle(2500);
        assertFalse("the lobby after Source Ready", RoomUi.INSTANCE.getState().getMatching());
        // Ready; the others are Ready already, so the host starts by itself: 10, 9 … 1.
        RoomDemo.INSTANCE.toggleReady(RoomUi.INSTANCE.getState());
        assertEquals(SeatStatus.READY, RoomUi.INSTANCE.getState().getYou().getStatus());
        idle(3100);
        assertEquals(10, RoomUi.INSTANCE.getState().getSeconds());
        RoomDemo.INSTANCE.toggleReady(RoomUi.INSTANCE.getState()); // Not Ready stops it
        assertEquals(0, RoomUi.INSTANCE.getState().getSeconds());
        assertTrue(RoomUi.INSTANCE.getState().getCancelled());
        RoomDemo.INSTANCE.leaveRoom();
        assertNull(RoomUi.INSTANCE.getState());
        // The host's room: the answers come in turn, the room fills (one guest never presses Ready), and Remove changes the code.
        profile("Maya", MAYA);
        Stream file = file("demo.mkv", 9, false);
        RoomDemo.INSTANCE.useFile(file);
        assertEquals(RoomStep.CHECKING, RoomUi.INSTANCE.getStep());
        idle(1500);
        assertEquals(RoomStep.CREATING, RoomUi.INSTANCE.getStep());
        idle(1500);
        assertNull(RoomUi.INSTANCE.getStep());
        assertEquals(1, RoomUi.INSTANCE.getState().getSeats().size());
        idle(13000);
        assertEquals(SeatStatus.FILE_READY, RoomUi.INSTANCE.getState().getSeats().get(4).getStatus());
        assertNull("Start can go with one guest not Ready", RoomUi.INSTANCE.getState().getStartBlock());
        String before = RoomUi.INSTANCE.getState().getCode();
        RoomDemo.INSTANCE.remove("p4");
        assertNotEquals("the code changes", before, RoomUi.INSTANCE.getState().getCode());
        assertEquals(4, RoomUi.INSTANCE.getState().getSeats().size());
        RoomDemo.INSTANCE.mute("p1", true);
        assertTrue(RoomUi.INSTANCE.getState().getMuted().contains("p1"));
        RoomDemo.INSTANCE.leaveRoom();
        // The next Use Source shows the service errors, Retry makes the room.
        RoomDemo.INSTANCE.useFile(file);
        idle(3000);
        assertEquals(RoomStep.UNAVAILABLE, RoomUi.INSTANCE.getStep());
        RoomDemo.INSTANCE.retryCreate();
        idle(1600);
        assertNotNull(RoomUi.INSTANCE.getState());
        RoomDemo.INSTANCE.leaveRoom();
        RoomUi.INSTANCE.step(null);
    }
}
