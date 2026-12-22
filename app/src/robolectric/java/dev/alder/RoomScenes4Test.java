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
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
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

/**
 * Watch Together slice 4 at 1920 x 1080 with fixture data: the late joiner's lobby (G7), the host's one Leave Room,
 * Movie Finished (H8), Choose Another Movie (H9) and the lobby after it (H10). With -PvoiceFrames (a folder) each scene is saved
 * under the reference's own name; with -PvoiceArt (the design's refs/img folder) the art, logo and posters are the mock's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RoomScenes4Test {
    private final Context app = RuntimeEnvironment.getApplication();
    private final List<String> calls = new ArrayList<>();
    private ActivityController<?> controller;

    private static final int MAYA = 0xFFD2692B, SAM = 0xFF3D76D6, PRIYA = 0xFF2E9A62, JORDAN = 0xFF8B5FD1, ALEX = 0xFFCE4C76;
    private static final String ASK_LEAVE_KEY = RoomFinishKt.ASK_LEAVE;
    private static final List<String> INTERSTELLAR = List.of("2014", "Adventure", "2h 49m", "4K Blu-ray", "Dolby Vision");
    private static final List<String> INCEPTION = List.of("2010", "Sci-Fi", "2h 28m", "4K Blu-ray", "Dolby Vision");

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
        image("screens", "https://art.test/back#1920", art("back.jpg"));
        image("cards", "https://art.test/logo#1000#trimmed", art("logo.png"));
        for (String p : new String[]{"p3", "p5", "p7", "p8"}) image("cards", "https://art.test/" + p + "#304", art(p + ".jpg"));
    }

    @After public void close() {
        Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        RoomUi.INSTANCE.pick(null);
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

    // ---------------------------------------------------------------- helpers (as RoomScenesTest's)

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
        Bitmap b = BitmapFactory.decodeFile(new File(dir, name).getPath());
        return b;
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

    private View tagged(View root, Object tag) {
        if (tag.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View found = tagged(((ViewGroup) root).getChildAt(i), tag);
            if (found != null) return found;
        }
        return null;
    }

    private void tap(Dialog card, String words) {
        View v = find(card.getWindow().getDecorView(), words);
        assertNotNull(words, v);
        while (v != null && !v.isClickable()) v = v.getParent() instanceof View ? (View) v.getParent() : null;
        assertNotNull("something to press on " + words, v);
        v.performClick();
        idle(50);
    }

    /** [view] and then [dialog] (dimmed 60%, its card centred), drawn on 1920 x 1080. */
    private void shot(String name, View view, Dialog dialog) throws Exception {
        idle(600);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        boolean up = dialog != null && dialog.isShowing();
        // The card has the window's focus, as on the TV: the page under it draws as it does then.
        if (up && controller != null) { controller.windowFocusChanged(false); idle(50); }
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        view.draw(c);
        if (up && controller != null) controller.windowFocusChanged(true);
        if (up) {
            c.drawColor(0x99000000);
            View card = ((ViewGroup) dialog.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
            int fixed = dialog.getWindow().getAttributes().width;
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

    private void end() {
        Dialog d = ShadowDialog.getLatestDialog();
        if (d != null && d.isShowing()) d.dismiss();
        if (controller != null) controller.pause().stop().destroy();
        controller = null;
    }

    // ---------------------------------------------------------------- fixtures

    private Seat s(String spec, boolean host, boolean you) {
        Map<String, Object[]> who = Map.of("maya", new Object[]{"Maya", MAYA}, "sam", new Object[]{"Sam", SAM}, "priya", new Object[]{"Priya", PRIYA},
            "jordan", new Object[]{"Jordan", JORDAN}, "alex", new Object[]{"Alex", ALEX});
        String id = spec.split(":")[0];
        Object[] w = who.get(id);
        return new Seat(id, (String) w[0], (Integer) w[1], SeatStatus.valueOf(spec.split(":")[1]), host, you, null);
    }

    /** Maya hosts; [you] is "maya" (the host's TV) or a guest id; [rest] as "id:STATUS", Maya first and Ready. */
    private List<Seat> seats(String you, String... rest) {
        List<Seat> seats = new ArrayList<>(List.of(s("maya:READY", true, you.equals("maya"))));
        for (String r : rest) seats.add(s(r, false, r.startsWith(you + ":")));
        return seats;
    }

    private RoomState room(String title, List<Seat> seats, RoomLate late, RoomFinished finished, RoomLobby.Change change) {
        boolean inception = title.equals("Inception");
        return RoomFixturesKt.roomFixture(title, inception ? INCEPTION : INTERSTELLAR, seats, inception ? null : "https://art.test/logo",
            late, finished, change, false, false);
    }

    private RoomState lateRoom(String alex, boolean paused) {
        return room("Interstellar", seats("alex", "alex:" + alex, "sam:FILE_READY", "priya:READY"), new RoomLate(4_360_000L, paused), null, null);
    }

    private RoomFinished finished() {
        return new RoomFinished(9, false, List.of(new kotlin.Pair<>(2, 14), new kotlin.Pair<>(1, 9), new kotlin.Pair<>(5, 6), new kotlin.Pair<>(3, 4)));
    }

    private Meta meta(String id, String name, String poster, String year) throws Exception {
        return new Meta(new JSONObject().put("id", id).put("type", "movie").put("name", name).put("poster", "https://art.test/" + poster)
            .put("releaseInfo", year), null);
    }

    private List<Meta> movies() throws Exception {
        return List.of(meta("tt1375666", "Inception", "p3", "2010"), meta("tt15398776", "Oppenheimer", "p5", "2023"),
            meta("tt15239678", "Dune: Part Two", "p7", "2024"), meta("tt0468569", "The Dark Knight", "p8", "2008"));
    }

    private RoomMoviePicker.State pick(RoomMoviePicker.Step step, String query, List<Meta> movies) {
        return new RoomMoviePicker.State(step, query, movies, 0);
    }

    private RoomMoviePicker.State pick(RoomMoviePicker.Step step, List<Meta> movies, int focus) {
        return new RoomMoviePicker.State(step, "", movies, focus);
    }

    private <T extends android.app.Activity> T open(Class<T> type, Intent intent) {
        ActivityController<T> c = intent == null ? Robolectric.buildActivity(type).setup() : Robolectric.buildActivity(type, intent).setup();
        controller = c;
        idle(100);
        return c.get();
    }

    private LobbyActivity lobby(RoomState state, String focusSeat) {
        RoomUi.INSTANCE.show(state);
        LobbyActivity a = open(LobbyActivity.class, null);
        if (focusSeat != null) {
            List<RoomSeat> seats = getField(a, "seats");
            seats.get(Integer.parseInt(focusSeat)).requestFocus();
        }
        return a;
    }

    // ---------------------------------------------------------------- G7: the late joiner's lobby

    @Test public void aLateGuestSeesWhereTheMovieIsAndReadyOnly() throws Exception {
        Object[][] scenes = {
            {"G7-late", lateRoom("FILE_READY", false), "Join at 1:12:40", "Source Ready"},
            {"G7-late-paused", lateRoom("FILE_READY", true), "Paused at 1:12:40", "Source Ready"},
            {"G7-late-ready", lateRoom("READY", false), "Join at 1:12:40", "Catching Up"},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], null);
            View root = a.getWindow().getDecorView();
            assertNotNull(find(root, "Movie in Progress"));
            assertNotNull(scene[0].toString(), find(root, (String) scene[2]));
            assertNotNull(scene[0].toString(), find(root, (String) scene[3]));
            assertNull("no Invite People for a guest", find(root, "Invite People"));
            assertNotNull(find(root, "Leave Room"));
            shot((String) scene[0], root, null);
            end();
        }
        // Ready is the guest's only move once the file is ready.
        LobbyActivity a = lobby(lateRoom("FILE_READY", false), null);
        View ready = find(a.getWindow().getDecorView(), "Ready");
        while (!ready.isClickable()) ready = (View) ready.getParent();
        ready.performClick();
        idle(50);
        assertEquals(List.of("toggleReady"), calls);
    }

    // ---------------------------------------------------------------- G7: The Story So Far (design/recap option 1, Card)

    private static final String RECAP = "With crops failing and dust choking the Earth, widowed farmer Cooper learns that NASA is secretly preparing one last journey to find humanity a new home. A strange pattern of dust in his daughter Murph\u2019s room leads him to the hidden base, where he is asked to pilot the mission. Through a wormhole near Saturn, the crew of the Endurance reaches a distant system of possible worlds. On the first, a water planet, a giant wave takes a terrible toll, and years slip away for those left behind.";
    private static final String LONGEST = "With crops failing and dust choking the Earth, widowed farmer Cooper, a former pilot, lives on a corn farm with his father-in-law, his teenage son Tom and his sharp ten-year-old daughter Murph. After a dust storm, a strange pattern of dust falls across Murph\u2019s bedroom floor, and it turns out to be a set of coordinates. They lead Cooper to a hidden NASA base, where Professor Brand explains that the planet is dying and that a wormhole near Saturn has opened a path to other galaxies. Twelve explorers went through it years ago, and three found worlds that may support life. Brand asks Cooper to pilot the Endurance and find a new home for humanity. Cooper leaves Murph behind, promising to return, and she refuses to forgive him. Aboard the ship with Brand\u2019s daughter Amelia, the engineers Doyle and Romilly, and the robots TARS and CASE, he crosses the wormhole and reaches a distant system. On the first planet, a world of shallow water, a huge wave strikes the landing party. Time moves far slower there, and when the crew returns to the ship, decades have passed for everyone waiting back home. Cooper wonders whether he will ever see his children again. Murph keeps his watch.";

    /** Alex arrives late; the room's cut is 1:10:00 (1:12:40 rounded down to 5 minutes). */
    private RoomState lateRecap(String alex, boolean paused, String recap) {
        return room("Interstellar", seats("alex", "alex:" + alex, "sam:FILE_READY", "priya:READY"),
            new RoomLate(4_360_000L, paused, recap, 4_200_000L), null, null);
    }

    private LinearLayout recapCard(LobbyActivity a) { return getField(a, "recap"); }
    private TextView recapBody(LobbyActivity a) { return ((RecapCard) recapCard(a)).getBody(); }
    /** The heading's words: the first view of its row. */
    private static TextView head(LinearLayout card) { return (TextView) ((ViewGroup) card.getChildAt(0)).getChildAt(0); }

    private static boolean anyFocusable(View v) {
        if (v.isFocusable()) return true;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (anyFocusable(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }

    /** The design gate's scenes, each under the reference's own name (card-a … card-e; card-f with -PvoiceArt). */
    @Test public void theStorySoFarScenes() throws Exception {
        boolean art = System.getProperty("voiceArt") != null;
        Object[][] scenes = {
            {"card-a-checking", lateRecap("CHECKING", false, null)},
            {"card-b-ready", lateRecap("FILE_READY", false, RECAP)},
            {"card-c-catching-up", lateRecap("READY", false, RECAP)},
            {"card-d-paused", lateRecap("FILE_READY", true, RECAP)},
            {"card-e-longest", lateRecap("FILE_READY", false, LONGEST)},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], null);
            shot((art ? "art-" : "") + scene[0], a.getWindow().getDecorView(), null);
            end();
        }
    }

    /** The design's own sample (design/recap-persist texts.mjs TYP), "Up to 1:08:00". */
    static final String TYP = "Cooper and the crew of the Endurance are stranded on a water planet near a black hole, where one hour costs seven years. A giant wave has taken one of them, and the rest race back to the ship. Earlier, a widowed farmer and former pilot left his daughter on a dying Earth to lead a mission through a wormhole near Saturn, in search of a new home.";
    static final long TYP_AT = 4_300_000L;

    private RoomState persist(String alex) {
        return room("Interstellar", seats("alex", "alex:" + alex, "sam:FILE_READY", "priya:READY"),
            new RoomLate(4_360_000L, false, TYP, TYP_AT), null, null);
    }

    /** Design gate step 3 (design/recap-persist): r2-lobby-card, r2-lobby-catching and r2-lobby-large, under the references' names. */
    @Test public void persistLobbyScenes() throws Exception {
        LobbyActivity a = lobby(persist("FILE_READY"), null);
        assertEquals("The Story So Far  \u00b7  Up to 1:08:00", head(recapCard(a)).getText().toString());
        assertEquals(0, recapBody(a).getLayout().getEllipsisCount(recapBody(a).getLineCount() - 1));
        shot("r2-lobby-card", a.getWindow().getDecorView(), null);
        end();
        a = lobby(persist("READY"), null);
        shot("r2-lobby-catching", a.getWindow().getDecorView(), null);
        end();
        RuntimeEnvironment.setFontScale(1.15f);
        a = lobby(persist("FILE_READY"), null);
        LinearLayout card = recapCard(a);
        int[] at = new int[2];
        card.getLocationInWindow(at);
        assertEquals("the whole card 1.15 times, from the same corner", 810, card.getWidth(), 1);
        assertEquals(1824, at[0] + card.getWidth());
        assertEquals(96, at[1]);
        shot("r2-lobby-large", a.getWindow().getDecorView(), null);
        end();
    }

    /** Let into the film, the lobby keeps the card as it is (no flash with none) until the player covers the page. */
    @Test public void theCardStaysAsTheFilmTakesOver() throws Exception {
        LobbyActivity a = lobby(persist("READY"), null);
        LinearLayout card = recapCard(a);
        assertEquals(1f, card.getAlpha(), 0f);
        RoomUi.INSTANCE.show(RoomFixturesKt.intoFilm(persist("READY")));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.VISIBLE, card.getVisibility());
        assertEquals(1f, card.getAlpha(), 0f);
    }

    @Test public void noRecapNoCard() throws Exception {
        LobbyActivity a = lobby(lateRoom("FILE_READY", false), null);
        assertEquals(View.GONE, recapCard(a).getVisibility());
        assertTrue(tagged(a.getWindow().getDecorView(), "ready").isFocused());
    }

    @Test public void theRecapShowsInTheCardAndReadyKeepsTheRemote() throws Exception {
        LobbyActivity a = lobby(lateRecap("FILE_READY", false, RECAP), null);
        LinearLayout card = recapCard(a);
        assertEquals(View.VISIBLE, card.getVisibility());
        assertEquals(1f, card.getAlpha(), 0f);
        assertEquals("The Story So Far  \u00b7  Up to 1:06:00", head(card).getText().toString());
        assertEquals("no hint in the lobby", 1, ((ViewGroup) card.getChildAt(0)).getChildCount());
        TextView body = recapBody(a);
        assertEquals(RECAP, body.getText().toString());
        assertEquals("25 px text", 25f, body.getTextSize(), .01f);
        assertEquals("at most eight lines", 8, body.getMaxLines());
        // Where the compact card sits (design/recap-persist): x 1120 to 1824, y 96, clear of the seats (their box starts at 650).
        int[] at = new int[2];
        card.getLocationInWindow(at);
        assertEquals(1120, at[0]);
        assertEquals(96, at[1]);
        assertEquals(704, card.getWidth());
        assertEquals("32 px padding", 32, card.getPaddingLeft());
        assertEquals("16 px from the heading's row to the text", 16, body.getTop() - card.getChildAt(0).getBottom());
        assertEquals("the heading's 40 px line", 40, card.getChildAt(0).getHeight());
        assertTrue("bottom " + (at[1] + card.getHeight()), at[1] + card.getHeight() <= 602);
        // Not a place for the remote: Ready has it, Up and Right from the buttons never reach the card.
        assertFalse(anyFocusable(card));
        View ready = tagged(a.getWindow().getDecorView(), "ready");
        assertTrue(ready.isFocused());
        View leave = tagged(a.getWindow().getDecorView(), "leave");
        View up = ready.focusSearch(View.FOCUS_UP);
        assertTrue("Up from Ready stays on the buttons", up == null || up == ready);
        assertSame(leave, ready.focusSearch(View.FOCUS_RIGHT));
        View right = leave.focusSearch(View.FOCUS_RIGHT), leaveUp = leave.focusSearch(View.FOCUS_UP);
        assertTrue("Right from Leave Room stays", right == null || right == leave);
        assertTrue("Up from Leave Room stays", leaveUp == null || leaveUp == leave);
    }

    @Test public void theLongestRecapEndsInAnEllipsisAtEightLinesInsideTheCard() throws Exception {
        LobbyActivity a = lobby(lateRecap("FILE_READY", false, LONGEST), null);
        TextView body = recapBody(a);
        assertEquals("no step-down", 25f, body.getTextSize(), .01f);
        assertEquals(8, body.getLineCount());
        assertTrue("cut with an ellipsis", body.getLayout().getEllipsisCount(7) > 0);
        LinearLayout card = recapCard(a);
        int[] at = new int[2];
        card.getLocationInWindow(at);
        assertTrue("bottom " + (at[1] + card.getHeight()), at[1] + card.getHeight() <= 602);
        assertTrue("the text ends inside the card", body.getBottom() <= card.getHeight() - card.getPaddingBottom());
    }

    /** Large text: both samples stay inside the card and clear of the seats (the 22 px step and the ellipsis take the rest). */
    @Test public void atLargeTextTheCardStillEndsAboveTheSeats() throws Exception {
        RuntimeEnvironment.setFontScale(1.15f);
        for (String words : new String[] {RECAP, LONGEST}) {
            LobbyActivity a = lobby(lateRecap("FILE_READY", false, words), null);
            LinearLayout card = recapCard(a);
            TextView body = recapBody(a);
            int[] at = new int[2];
            card.getLocationInWindow(at);
            assertTrue("bottom " + (at[1] + card.getHeight()), at[1] + card.getHeight() <= 602);
            assertTrue("the text ends inside the card", body.getBottom() <= card.getHeight() - card.getPaddingBottom());
            TextView facts = getField(a, "factsText");
            int[] f = new int[2];
            facts.getLocationInWindow(f);
            assertTrue("the facts line ends 48 px short of the card, at " + (f[0] + facts.getWidth()), f[0] + facts.getWidth() <= 960);
            TextView head = head(card);
            assertTrue("the heading's line is whole: " + head.getHeight() + " < " + head.getLayout().getHeight(),
                head.getHeight() >= head.getLayout().getHeight());
            assertEquals("no ellipsis in the heading", 0, head.getLayout().getEllipsisCount(0));
            shot(words == RECAP ? "card-b-ready-large" : "card-e-longest-large", a.getWindow().getDecorView(), null);
            end();
        }
    }

    /** The longest recap the prompt asks for (380 characters, about 60 words) keeps Large text's size whole: no step-down, no "…". */
    @Test public void atLargeTextTheLongestAskedForRecapFitsWhole() throws Exception {
        RuntimeEnvironment.setFontScale(1.15f);
        String words = RECAP.substring(0, RECAP.indexOf(" On the first")).replace("secretly", "quietly");
        assertEquals(380, words.codePointCount(0, words.length()));
        LobbyActivity a = lobby(lateRecap("FILE_READY", false, words), null);
        TextView body = recapBody(a);
        assertEquals("Large text's 25 px step, not the 22 px one", 25f * 1.15f, body.getTextSize(), .01f);
        assertEquals("no ellipsis", 0, body.getLayout().getEllipsisCount(body.getLineCount() - 1));
        assertEquals(words, body.getLayout().getText().toString());
        shot("card-g-380-large", a.getWindow().getDecorView(), null);
        end();
    }

    /** Frames at 16 ms that wait for the clock (as RoomScenesTest's count): unpaused, a fade ends in one idle. */
    private static void pacedFrames() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
        callStaticMethod(org.robolectric.shadows.ShadowChoreographer.class, "setNextVsyncTimeNanos", ClassParameter.from(long.class, 0L));
    }

    private static void frames(int ms) { for (int t = 0; t < ms; t += 16) idle(16); }

    @Test public void aRecapThatArrivesFadesInAndGoesAtOnceWithTheFilm() throws Exception {
        pacedFrames();
        LobbyActivity a = lobby(lateRoom("FILE_READY", false), null);
        LinearLayout card = recapCard(a);
        RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, RECAP));
        assertEquals(View.VISIBLE, card.getVisibility());
        assertEquals("from 0", 0f, card.getAlpha(), 0f);
        for (int t = 0; t < 150; t += 16) idle(16);
        assertTrue("halfway, alpha " + card.getAlpha(), card.getAlpha() > 0f && card.getAlpha() < 1f);
        for (int t = 0; t < 300; t += 16) idle(16);
        assertEquals(1f, card.getAlpha(), 0f);
        // Ready while it shows: the card stays, Catching Up.
        RoomUi.INSTANCE.show(lateRecap("READY", false, RECAP));
        idle(50);
        assertEquals(View.VISIBLE, card.getVisibility());
        assertEquals(1f, card.getAlpha(), 0f);
        // A new film or a reconnect: no recap, gone at once.
        RoomUi.INSTANCE.show(lateRoom("FILE_READY", false));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(View.GONE, card.getVisibility());
        assertEquals(0f, card.getAlpha(), 0f);
    }

    /** The sheet: the card shows in any late-page state, also while the TV still checks its file (the recap may come first). */
    @Test public void theRecapShowsWhileTheFileIsStillBeingChecked() throws Exception {
        RoomState checking = RoomFixturesKt.roomFixture("Interstellar", INTERSTELLAR, seats("alex", "alex:CHECKING", "sam:READY"),
            "https://art.test/logo", new RoomLate(4_360_000L, false, RECAP, 4_200_000L), null, null, true, false);
        LobbyActivity a = lobby(checking, null);
        assertEquals(View.VISIBLE, recapCard(a).getVisibility());
        assertEquals(1f, recapCard(a).getAlpha(), 0f);
        // The file found: the same card, no second fade.
        RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, RECAP));
        assertEquals(1f, recapCard(a).getAlpha(), 0f);
        assertTrue(tagged(a.getWindow().getDecorView(), "ready").isFocused());
    }

    /** A note at the top (never on a late page today) hides the card. */
    @Test public void aNoteAtTheTopHidesTheCard() throws Exception {
        RoomState noted = room("Interstellar", seats("alex", "alex:FILE_READY", "sam:READY"),
            new RoomLate(4_360_000L, false, RECAP, 4_200_000L), null, RoomLobby.Change.MOVIE);
        LobbyActivity a = lobby(noted, null);
        assertEquals(View.VISIBLE, ((View) getField(a, "note")).getVisibility());
        assertEquals(View.GONE, recapCard(a).getVisibility());
    }

    @Test public void aRecapClearedMidFadeIsGoneAtOnceWithItsLayer() throws Exception {
        pacedFrames();
        LobbyActivity a = lobby(lateRoom("FILE_READY", false), null);
        LinearLayout card = recapCard(a);
        RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, RECAP));
        frames(100);
        assertTrue("mid-fade, alpha " + card.getAlpha(), card.getAlpha() > 0f && card.getAlpha() < 1f);
        RoomUi.INSTANCE.show(lateRoom("FILE_READY", false));
        assertEquals(View.GONE, card.getVisibility());
        assertEquals(0f, card.getAlpha(), 0f);
        frames(400);
        assertEquals(0f, card.getAlpha(), 0f);
        assertEquals(View.LAYER_TYPE_NONE, card.getLayerType());
    }

    /** A new text or cut on a card that is up swaps in place: never back to 0, never a second fade. */
    @Test public void aChangedRecapSwapsInPlace() throws Exception {
        pacedFrames();
        LobbyActivity a = lobby(lateRoom("FILE_READY", false), null);
        LinearLayout card = recapCard(a);
        TextView head = head(card);
        RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, RECAP));
        frames(400);
        assertEquals(1f, card.getAlpha(), 0f);
        RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, LONGEST));
        assertEquals("no jump", 1f, card.getAlpha(), 0f);
        frames(100);
        assertEquals("no second fade", 1f, card.getAlpha(), 0f);
        assertEquals(LONGEST, recapBody(a).getText().toString());
        assertEquals(25f, recapBody(a).getTextSize(), .01f);
        // Mid-fade: the fade lands at 1 before the words change, so nothing lays out while it runs.
        RoomUi.INSTANCE.show(lateRoom("FILE_READY", false));
        RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, RECAP));
        frames(100);
        assertTrue("mid-fade, alpha " + card.getAlpha(), card.getAlpha() > 0f && card.getAlpha() < 1f);
        RoomUi.INSTANCE.show(room("Interstellar", seats("alex", "alex:FILE_READY", "sam:FILE_READY", "priya:READY"),
            new RoomLate(4_360_000L, false, RECAP, 3_900_000L), null, null));
        assertEquals(1f, card.getAlpha(), 0f);
        assertEquals("The Story So Far  \u00b7  Up to 1:01:00", head.getText().toString());
        frames(100);
        assertEquals(1f, card.getAlpha(), 0f);
        assertEquals(View.VISIBLE, card.getVisibility());
    }

    @Test public void withAnimationsOffTheRecapIsThereAtOnce() throws Exception {
        LobbyActivity a = lobby(lateRoom("FILE_READY", false), null);
        LinearLayout card = recapCard(a);
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 0f));
        try {
            RoomUi.INSTANCE.show(lateRecap("FILE_READY", false, RECAP));
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(View.VISIBLE, card.getVisibility());
            assertEquals(1f, card.getAlpha(), 0f);
        } finally {
            callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 1f));
        }
    }

    // ---------------------------------------------------------------- the host's one Leave Room (no Invite page)

    private RoomState hostRoom(String... rest) { return room("Interstellar", seats("maya", rest), null, null, null); }

    private Dialog pressLeave(LobbyActivity a) {
        View leave = find(a.getWindow().getDecorView(), "Leave Room");
        while (!leave.isClickable()) leave = (View) leave.getParent();
        leave.performClick();
        idle(50);
        return ShadowDialog.getLatestDialog();
    }

    @Test public void hostLeaveRoomAsksStayKeepItGoingOrEndForEveryone() throws Exception {
        LobbyActivity a = lobby(hostRoom("sam:READY", "priya:READY"), null);
        View root = a.getWindow().getDecorView();
        assertNull("no Invite page", find(root, "Invite People"));
        assertNull("End Room is in Leave Room?", find(root, "End Room"));
        assertNotNull("the code is on the lobby", find(root, "5163"));
        Dialog ask = pressLeave(a);
        View card = ask.getWindow().getDecorView();
        assertNotNull(find(card, "Leave Room?"));
        assertTrue("Stay has the remote", find(card, "Stay").isFocused());
        assertNotNull(find(card, "Leave Room"));
        assertNull("the old hand-over words are gone", find(card, "Leave, Keep It Going"));
        assertNotNull(find(card, "End for Everyone"));
        assertNotNull(find(card, "After 30 seconds, the longest-joined guest still here will host."));
        assertEquals(3, PillsWhole.check(card));
        shot("H-leave-host", root, ask);
        tap(ask, "Stay");
        assertTrue(calls.isEmpty());
        tap(pressLeave(a), "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
        calls.clear();
        tap(pressLeave(a), "End for Everyone");
        assertEquals(List.of("endRoom"), calls);
    }

    /** "End for" without "Everyone" on the TV: each card is as wide as its pills' whole labels, in every language. */
    @Test public void everyLeaveRoomPillShowsItsWholeLabelInEveryLanguage() throws Exception {
        for (String lang : new String[] {"en", "de", "es", "fr", "it", "pt", "hi", "ar"}) {
            Settings.INSTANCE.setAppLanguage(RuntimeEnvironment.getApplication(), lang); // the app's own language setting
            for (RoomState state : new RoomState[] {hostRoom("sam:READY"), hostRoom(),
                    room("Interstellar", seats("sam", "sam:READY"), null, null, null)}) {
                LobbyActivity a = lobby(state, null);
                View leave = tagged(a.getWindow().getDecorView(), "leave");
                leave.performClick();
                idle(50);
                Dialog ask = ShadowDialog.getLatestDialog();
                View card = ask.getWindow().getDecorView();
                assertTrue(lang + " pills", PillsWhole.check(card) >= 2);
                if (!"en".equals(lang)) assertNull(lang + " is translated", find(card, "Leave Room?"));
                // The window takes the card's own width, not the TV's narrower preferred dialog width.
                assertTrue(lang, ask.getWindow().getAttributes().width >= ((ViewGroup) card.findViewById(android.R.id.content)).getChildAt(0).getMeasuredWidth());
                if ("de".equals(lang) && state.getSeats().size() > 1 && state.isHost()) shot("H-leave-host-de", a.getWindow().getDecorView(), ask);
                ask.dismiss();
                controller.pause().stop().destroy();
                controller = null;
            }
        }
        Settings.INSTANCE.setAppLanguage(RuntimeEnvironment.getApplication(), "");
    }

    /** Leave Room is decided on the press: a friend who joined behind the open card keeps the room. */
    @Test public void aFriendWhoJoinsBehindTheLoneHostsCardKeepsTheRoom() throws Exception {
        LobbyActivity a = lobby(hostRoom(), null);
        Dialog ask = pressLeave(a);
        RoomUi.INSTANCE.show(hostRoom("sam:FILE_READY"));
        idle(50);
        assertTrue("the open card stays", ask.isShowing());
        tap(ask, "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
    }

    @Test public void hostOnTheirOwnIsAskedStayOrLeaveRoom() throws Exception {
        LobbyActivity a = lobby(hostRoom(), null);
        View root = a.getWindow().getDecorView();
        assertTrue("Start is greyed: the first button that can go has the remote", tagged(root, "change").isFocused());
        assertNotNull("the code to read out", find(root, "5163"));
        shot("H-lobby-host-alone", root, null);
        Dialog ask = pressLeave(a);
        View card = ask.getWindow().getDecorView();
        assertNotNull(find(card, "Leave Room?"));
        assertNull("no body when alone", find(card, "After 30 seconds, the longest-joined guest still here will host."));
        assertNull(find(card, "End for Everyone"));
        assertNull(find(card, "End Room for Everyone?"));
        assertEquals(2, PillsWhole.check(card));
        shot("H-leave-host-alone", root, ask);
        tap(pressLeave(a), "Stay");
        assertTrue(calls.isEmpty());
        tap(pressLeave(a), "Leave Room");
        assertEquals(List.of("endRoom"), calls);
    }

    @Test public void guestLeaveRoomIsUnchanged() throws Exception {
        LobbyActivity a = lobby(room("Interstellar", seats("sam", "sam:READY"), null, null, null), null);
        Dialog ask = pressLeave(a);
        View card = ask.getWindow().getDecorView();
        assertNotNull(find(card, "Everyone else can stay in the room."));
        assertTrue(find(card, "Stay").isFocused());
        assertNull(find(card, "End for Everyone"));
        tap(ask, "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
    }

    @Test public void anOpenSeatIsOnlyOpenSeat() throws Exception {
        LobbyActivity a = lobby(hostRoom("sam:READY"), null);
        List<RoomSeat> seats = getField(a, "seats");
        assertFalse("nothing to open", seats.get(2).isFocusable());
        assertNotNull(find(seats.get(2), "Open Seat"));
        assertNull(find(a.getWindow().getDecorView(), "Invite Someone"));
        seats.get(2).performClick();
        assertNull(shadowOf(a).getNextStartedActivity());
        assertTrue(calls.isEmpty());
    }

    /** A guest whose TV is still finding the file ("Joined") sees Ends at as every lobby does (design A-match). Its frame is the
     *  guest demo's lobby: Maya hosts in green, you are Justin in orange, then Alex and Sam, on the 1080p Blu-ray picked. */
    @Test public void aGuestFindingTheFileSeesEndsAt() throws Exception {
        List<Seat> seats = List.of(new Seat("p0", "Maya", 0xFF2E9A62, SeatStatus.READY, true, false, null),
            new Seat("me", "Justin", 0xFFD2692B, SeatStatus.JOINED, false, true, null),
            new Seat("p1", "Alex", 0xFF3D76D6, SeatStatus.FILE_READY, false, false, null),
            new Seat("p2", "Sam", 0xFF8B5FD1, SeatStatus.READY, false, false, null));
        LobbyActivity a = lobby(RoomFixturesKt.roomFixture("Interstellar", List.of("2014", "Adventure", "2h 49m", "1080p Blu-ray"), seats,
            "https://art.test/logo", null, null, null, true, false), null);
        TextView ends = getField(a, "ends");
        assertEquals(View.VISIBLE, ends.getVisibility());
        assertTrue(ends.getText().toString(), ends.getText().toString().startsWith("Ends at "));
        shot("guest-lobby-colours", a.getWindow().getDecorView(), null);
    }

    /** Right from the last person's seat stays there: past it are only open places (exp12 TV check: it jumped up to Leave Room). */
    @Test public void rightFromTheLastFilledSeatStaysPut() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        LobbyActivity a = lobby(hostRoom("sam:READY", "priya:CHECKING"), "2");
        List<RoomSeat> seats = getField(a, "seats");
        assertTrue(seats.get(2).isFocused());
        assertSame("Right stays on Priya", seats.get(2), seats.get(2).focusSearch(View.FOCUS_RIGHT));
        assertSame("Right from Sam is Priya", seats.get(2), seats.get(1).focusSearch(View.FOCUS_RIGHT));
        assertSame("Left stays on Sam: the host's own seat before him is not one to stop on", seats.get(1), seats.get(1).focusSearch(View.FOCUS_LEFT));
        // Someone joins: the end moves on to them.
        RoomUi.INSTANCE.show(hostRoom("sam:READY", "priya:CHECKING", "jordan:JOINED"));
        idle(50);
        assertSame(seats.get(3), seats.get(2).focusSearch(View.FOCUS_RIGHT));
        assertSame(seats.get(3), seats.get(3).focusSearch(View.FOCUS_RIGHT));
    }

    /** "Checking Source…" is one line under each face, even with a TV's wider glyphs, 8 px inside its seat's focus plate, so
     *  side-by-side seats' words stay clearly apart. */
    @Test public void checkingSourceIsOneLineUnderEverySeat() throws Exception {
        Screen.textWiden = 1.07f;
        try {
            LobbyActivity a = lobby(hostRoom("sam:CHECKING", "priya:CHECKING", "jordan:CHECKING"), null);
            List<RoomSeat> seats = getField(a, "seats");
            int lastRight = Integer.MIN_VALUE;
            for (int i = 1; i <= 3; i++) {
                TextView status = getField(seats.get(i), "status");
                assertEquals("Checking Source…", status.getText().toString());
                assertEquals("seat " + i + " on one line", 1, status.getLineCount());
                int[] at = new int[2];
                status.getLocationInWindow(at);
                float words = status.getLayout().getLineWidth(0);
                int left = at[0] + (int) Math.floor((status.getWidth() - words) / 2), right = at[0] + (int) Math.ceil((status.getWidth() + words) / 2);
                assertTrue("seat " + i + " words clear of the last", left >= lastRight + 24);
                int[] seat = new int[2];
                seats.get(i).getLocationInWindow(seat);
                int seatLeft = seat[0];
                assertTrue("seat " + i + ": 8 px inside its focus plate", left >= seatLeft + 7 && right <= seatLeft + seats.get(i).getWidth() - 7);
                lastRight = right;
            }
            List<String> cut = new ArrayList<>();
            NoneCut.check("lobby-checking-source", a.getWindow().getDecorView(), cut);
            assertTrue(cut.toString(), cut.isEmpty());
            shot("lobby-checking-source", a.getWindow().getDecorView(), null);
        } finally {
            Screen.textWiden = 1f;
        }
    }

    // ---------------------------------------------------------------- H8: Movie Finished

    private MovieFinishedActivity finishedFor(String you) {
        List<Seat> seats = you.equals("maya") ? seats("maya", "sam:JOINED", "priya:JOINED", "jordan:JOINED")
            : seats("alex", "sam:JOINED", "priya:JOINED", "alex:JOINED");
        RoomUi.INSTANCE.show(room("Interstellar", seats, null, finished(), null));
        return open(MovieFinishedActivity.class, null);
    }

    @Test public void movieFinishedForTheHostAndAGuest() throws Exception {
        MovieFinishedActivity a = finishedFor("maya");
        View root = a.getWindow().getDecorView();
        assertNotNull(find(root, "Movie Finished"));
        assertNotNull(find(root, "You watched it together."));
        assertNotNull(find(root, "Host  You"));
        assertNotNull("the count beside Laugh's image", find(root, "14"));
        ImageView laugh = (ImageView) ((ViewGroup) find(root, "14").getParent()).getChildAt(0);
        assertEquals("Apple's artwork, not emoji text", "Laugh", laugh.getContentDescription());
        assertEquals(R.drawable.emoji_laugh, shadowOf(laugh.getDrawable()).getCreatedFromResId());
        assertNotNull(find(root, "Room closes in 9 min."));
        assertTrue("Choose Another Movie has the remote", tagged(root, "again").isFocused());
        shot("H8-finish-host", root, null);
        tagged(root, "again").performClick();
        assertEquals(List.of("chooseAnotherMovie"), calls);
        calls.clear();
        // Back asks Leave Room?; Stay keeps the room.
        press(a, KeyEvent.KEYCODE_BACK);
        Dialog leave = ShadowDialog.getLatestDialog();
        assertNotNull(find(leave.getWindow().getDecorView(), "Leave Room?"));
        tap(leave, "Stay");
        assertTrue(calls.isEmpty());
        end();
        MovieFinishedActivity g = finishedFor("alex");
        View groot = g.getWindow().getDecorView();
        assertNotNull(find(groot, "Waiting for the host to choose a movie."));
        assertNull("a guest can't choose", tagged(groot, "again"));
        assertNull(tagged(groot, "endroom"));
        assertTrue(tagged(groot, "leave").isFocused());
        shot("H8-finish-guest", groot, null);
        // The host's new movie: the room is back in a lobby and Movie Finished goes.
        RoomUi.INSTANCE.show(room("Inception", seats("alex", "sam:CHECKING", "priya:CHECKING", "alex:CHECKING"), null, null, RoomLobby.Change.MOVIE));
        idle(50);
        assertEquals(LobbyActivity.class.getName(), shadowOf(g).getNextStartedActivity().getComponent().getClassName());
        assertTrue(g.isFinishing());
    }

    @Test public void theRoomClosingLeavesNoTimeForAnotherMovie() throws Exception {
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:JOINED"), null, new RoomFinished(0, true, List.of()), null));
        MovieFinishedActivity a = open(MovieFinishedActivity.class, null);
        View root = a.getWindow().getDecorView();
        assertTrue(((RoomPill) tagged(root, "again")).getOff());
        assertNotNull(find(root, app.getString(R.string.room_too_long)));
        tagged(root, "again").performClick();
        assertTrue(calls.isEmpty());
    }

    // ---------------------------------------------------------------- H9: Choose Another Movie

    /** Large text: the last poster is whole when the remote is on it, and the search ring turns mid-screen. */
    @Test public void theMoviePickerFitsThePageAtBothTextSizes() throws Exception {
        List<String> cut = new ArrayList<>();
        for (int scale : new int[]{100, 115}) {
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit();
            for (int count : new int[]{5, 12}) {
                MovieFinishedActivity a = finishedFor("maya");
                View root = a.getWindow().getDecorView();
                RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SEARCHING, "Inception", List.of()));
                idle(50);
                View spinner = getField(a, "spinner");
                int[] at = new int[2];
                spinner.getLocationInWindow(at);
                if (at[0] + spinner.getWidth() / 2 != 960) cut.add(scale + " ring centre " + (at[0] + spinner.getWidth() / 2));
                shot("picker-searching-" + scale, root, null);
                List<Meta> movies = new ArrayList<>();
                for (int i = 0; i < count; i++) movies.add(movies().get(i % 4));
                RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.RESULTS, movies, 0));
                idle(600);
                View last = tagged(root, "r" + (count - 1));
                last.requestFocus(); // as the remote gets there: on a laid-out row, which glides to it
                idle(600);
                assertTrue(last.isFocused());
                shot("picker-last-" + count + "-" + scale, root, null);
                last.getLocationInWindow(at);
                if (at[0] + last.getWidth() > 1920) cut.add(scale + " last of " + count + " ends at " + (at[0] + last.getWidth()));
                RoomUi.INSTANCE.pick(null);
                end();
            }
        }
        assertEquals(List.of(), cut);
    }

    @Test public void choosingAnotherMovieSearchesShowsPostersAndAsksFirst() throws Exception {
        MovieFinishedActivity a = finishedFor("maya");
        View root = a.getWindow().getDecorView();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.INPUT, "", List.of()));
        idle(50);
        EditText search = (EditText) tagged(root, "search");
        assertTrue("Search Movies has the remote", search.isFocused());
        assertNotNull(find(root, "Choose Another Movie"));
        shot("H9-search", root, null);
        // The keyboard's Search sends the words.
        search.setText("Inception");
        search.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        assertEquals(List.of("findMovie Inception"), calls);
        calls.clear();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SEARCHING, "Inception", List.of()));
        idle(50);
        RoomFace spinner = getField(a, "spinner");
        assertEquals("a search out turns the ring", View.VISIBLE, spinner.getVisibility());
        List<Meta> movies = movies();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.RESULTS, "", movies));
        idle(50);
        assertEquals("a hidden ring stops", Ring.NONE, spinner.getRing());
        View first = tagged(root, "r0");
        assertTrue("the first poster has the remote", first.isFocused());
        assertNotNull(find(root, "Dune: Part Two"));
        shot("H9-results", root, null);
        first.performClick();
        assertEquals(List.of("pickMovie 0"), calls);
        calls.clear();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.MOVIE, "", movies));
        idle(50);
        Dialog ask = ShadowDialog.getLatestDialog();
        assertNotNull(find(ask.getWindow().getDecorView(), "Choose Inception?"));
        shot("H9-choose", root, ask);
        tap(ask, "Choose a Source");
        assertEquals(List.of("movieFiles"), calls);
        calls.clear();
        // The release check, then the file list for the chosen movie.
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.CHECKING, "", movies));
        idle(50);
        assertNotNull(find(ShadowDialog.getLatestDialog().getWindow().getDecorView(), "Preparing Movie…"));
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SOURCES, "", movies));
        idle(50);
        Intent files = shadowOf(a).getNextStartedActivity();
        assertEquals(StreamsActivity.class.getName(), files.getComponent().getClassName());
        assertEquals("tt1375666", files.getStringExtra("id"));
        assertTrue(files.getBooleanExtra("together", false));
        assertTrue(files.getBooleanExtra(StreamsActivity.ANOTHER_MOVIE, false));
        // Back on the results is Cancel: one press goes back to Movie Finished (so does Cancel).
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.RESULTS, "", movies));
        idle(50);
        press(a, KeyEvent.KEYCODE_BACK);
        assertEquals(List.of("cancelPicker"), calls);
        calls.clear();
        tagged(root, "cancel").performClick();
        assertEquals(List.of("cancelPicker"), calls);
        RoomUi.INSTANCE.pick(null);
        idle(50);
        assertTrue("Movie Finished is back with its button", tagged(root, "again").isFocused());
    }

    @Test public void aRemotesEnterSearchesOncePerPress() throws Exception {
        MovieFinishedActivity a = finishedFor("maya");
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.INPUT, "", List.of()));
        idle(50);
        EditText search = (EditText) tagged(a.getWindow().getDecorView(), "search");
        search.setText("Inception");
        search.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
        search.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 1)); // held: a repeat
        search.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
        idle(50);
        assertEquals(List.of("findMovie Inception"), calls);
    }

    /** The Sources list is see-through: this page is paused under it, never stopped, and comes back with a resume. */
    @Test public void backFromTheFileListReturnsToThePickerAndItOpensAgain() throws Exception {
        ActivityController<?> c;
        MovieFinishedActivity a = finishedFor("maya");
        c = controller;
        List<Meta> movies = movies();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SOURCES, movies, 0));
        idle(50);
        assertNotNull(shadowOf(a).getNextStartedActivity());
        c.pause();
        // Back on the list (still choosing a file): one step back, to Choose Inception?.
        c.resume();
        idle(50);
        assertEquals(List.of("pickerBack"), calls);
        calls.clear();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.MOVIE, movies, 0));
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "Choose a Source");
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SOURCES, movies, 0));
        idle(50);
        Intent again = shadowOf(a).getNextStartedActivity();
        assertNotNull("the list opens again", again);
        // A file that won't load, then Back to Movies: the list closed itself, nothing more is sent, and another film opens its own list.
        c.pause();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.PREPARING, movies, 0));
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.FAILED, movies, 0));
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.RESULTS, movies, 0));
        calls.clear();
        c.resume();
        idle(50);
        assertTrue(calls.isEmpty());
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SOURCES, movies, 1));
        idle(50);
        Intent other = shadowOf(a).getNextStartedActivity();
        assertNotNull(other);
        assertEquals("tt15398776", other.getStringExtra("id"));
    }

    /** The sheet's focus map: Down from Search Movies is the first poster, from Cancel the third; Up from a poster goes back. */
    @Test public void theSearchPagesUpAndDownGoWhereTheSheetSays() throws Exception {
        MovieFinishedActivity a = finishedFor("maya");
        View root = a.getWindow().getDecorView();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.INPUT, "", List.of()));
        idle(50);
        View search = tagged(root, "search"), cancel = tagged(root, "cancel");
        assertSame("no posters: Down stops", search, search.focusSearch(View.FOCUS_DOWN));
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.RESULTS, "", movies()));
        idle(50);
        assertSame(tagged(root, "r0"), search.focusSearch(View.FOCUS_DOWN));
        assertSame(tagged(root, "r2"), cancel.focusSearch(View.FOCUS_DOWN));
        assertSame(search, tagged(root, "r0").focusSearch(View.FOCUS_UP));
        assertSame(cancel, tagged(root, "r1").focusSearch(View.FOCUS_UP));
        assertSame(cancel, tagged(root, "r3").focusSearch(View.FOCUS_UP));
        assertSame("Down stops on a poster", tagged(root, "r3"), tagged(root, "r3").focusSearch(View.FOCUS_DOWN));
        assertSame(cancel, search.focusSearch(View.FOCUS_RIGHT));
        assertSame(search, cancel.focusSearch(View.FOCUS_LEFT));
        assertSame("Up from the top row stops", cancel, cancel.focusSearch(View.FOCUS_UP));
        // Two results: Cancel goes down to the last one.
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.RESULTS, "", movies().subList(0, 2)));
        idle(50);
        assertSame(tagged(root, "r1"), cancel.focusSearch(View.FOCUS_DOWN));
    }

    /** An open Leave Room? on Movie Finished stays until answered when the new movie comes: the lobby asks it again. */
    @Test public void leaveRoomStaysOpenThroughANewMovie() throws Exception {
        MovieFinishedActivity a = finishedFor("alex");
        tagged(a.getWindow().getDecorView(), "leave").performClick();
        idle(50);
        assertNotNull(find(ShadowDialog.getLatestDialog().getWindow().getDecorView(), "Leave Room?"));
        RoomUi.INSTANCE.show(room("Inception", seats("alex", "sam:CHECKING", "alex:CHECKING"), null, null, RoomLobby.Change.MOVIE));
        idle(50);
        Intent next = shadowOf(a).getNextStartedActivity();
        assertTrue(next.getBooleanExtra(ASK_LEAVE_KEY, false));
        end();
        LobbyActivity lobby = open(LobbyActivity.class, next);
        Dialog ask = ShadowDialog.getLatestDialog();
        assertNotNull(find(ask.getWindow().getDecorView(), "Leave Room?"));
        tap(ask, "Stay");
        assertTrue(calls.isEmpty());
        assertFalse(lobby.isFinishing());
        end();
        lobby = open(LobbyActivity.class, next);
        tap(ShadowDialog.getLatestDialog(), "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
        // No question open: the lobby asks nothing.
        end();
        MovieFinishedActivity b = finishedFor("alex");
        RoomUi.INSTANCE.show(room("Inception", seats("alex", "sam:CHECKING", "alex:CHECKING"), null, null, RoomLobby.Change.MOVIE));
        idle(50);
        assertFalse(shadowOf(b).getNextStartedActivity().getBooleanExtra(ASK_LEAVE_KEY, true));
    }

    /** Leave Room? asked over Preparing Movie… (Back while it sends) stays open when the new movie comes: the lobby asks it again. */
    @Test public void leaveRoomAskedWhileSendingStaysThroughTheNewMovie() throws Exception {
        MovieFinishedActivity done = finishedFor("maya");
        ActivityController<?> under = controller; // Movie Finished stays under the list, as on the TV
        StreamsActivity list = files();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SENDING, "", movies()));
        idle(50);
        press(ShadowDialog.getLatestDialog(), KeyEvent.KEYCODE_BACK);
        Dialog leave = ShadowDialog.getLatestDialog();
        assertNotNull(find(leave.getWindow().getDecorView(), "Leave Room?"));
        shadowOf(done).clearNextStartedActivities();
        // The room takes the new movie with the question still open.
        RoomUi.INSTANCE.show(room("Inception", seats("maya", "sam:CHECKING", "priya:CHECKING", "jordan:CHECKING"), null, null, RoomLobby.Change.MOVIE));
        RoomUi.INSTANCE.pick(null);
        idle(50);
        Intent next = shadowOf(done).getNextStartedActivity();
        assertEquals(LobbyActivity.class.getName(), next.getComponent().getClassName());
        assertTrue("the lobby asks it again", next.getBooleanExtra(ASK_LEAVE_KEY, false));
        assertTrue(list.isFinishing());
        end();
        under.pause().stop().destroy();
        assertFalse("the list's question went with it", leave.isShowing());
        LobbyActivity lobby = open(LobbyActivity.class, next);
        Dialog ask = ShadowDialog.getLatestDialog();
        assertNotNull(find(ask.getWindow().getDecorView(), "Leave Room?"));
        tap(ask, "Stay");
        assertTrue(calls.isEmpty());
        assertFalse(lobby.isFinishing());
        end();
        open(LobbyActivity.class, next);
        tap(ShadowDialog.getLatestDialog(), "Leave Room");
        assertEquals(List.of("leaveRoom"), calls);
        // Answered before the movie came: nothing is asked again.
        end();
        calls.clear();
        MovieFinishedActivity again = finishedFor("maya");
        under = controller;
        list = files();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SENDING, "", movies()));
        idle(50);
        press(ShadowDialog.getLatestDialog(), KeyEvent.KEYCODE_BACK);
        tap(ShadowDialog.getLatestDialog(), "Stay");
        shadowOf(again).clearNextStartedActivities();
        RoomUi.INSTANCE.show(room("Inception", seats("maya", "sam:CHECKING"), null, null, RoomLobby.Change.MOVIE));
        RoomUi.INSTANCE.pick(null);
        idle(50);
        assertFalse(shadowOf(again).getNextStartedActivity().getBooleanExtra(ASK_LEAVE_KEY, true));
        end();
        under.pause().stop().destroy();
    }

    /** The host's Leave Room? can end the room: when the host changes, an open one goes. */
    @Test public void hostLeaveRoomGoesWithTheHost() throws Exception {
        MovieFinishedActivity a = finishedFor("maya");
        assertNull("End Room is in Leave Room?", tagged(a.getWindow().getDecorView(), "endroom"));
        tagged(a.getWindow().getDecorView(), "leave").performClick();
        idle(50);
        Dialog end = ShadowDialog.getLatestDialog();
        assertNotNull(find(end.getWindow().getDecorView(), "End for Everyone"));
        List<Seat> moved = List.of(s("maya:JOINED", false, true), s("sam:JOINED", true, false));
        RoomUi.INSTANCE.show(room("Interstellar", moved, null, finished(), null));
        idle(50);
        assertFalse(end.isShowing());
        assertNull(tagged(a.getWindow().getDecorView(), "endroom"));
    }

    @Test public void nothingFoundAndSearchUnavailableAreCards() throws Exception {
        MovieFinishedActivity a = finishedFor("maya");
        View root = a.getWindow().getDecorView();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.EMPTY, "Inceptoin", List.of()));
        idle(50);
        Dialog none = ShadowDialog.getLatestDialog();
        assertNotNull(find(none.getWindow().getDecorView(), "No Movies Found"));
        assertNotNull(find(none.getWindow().getDecorView(), "Try another title."));
        shot("H9-no-movies", root, none);
        tap(none, "Try Again");
        assertEquals(List.of("pickerBack"), calls);
        calls.clear();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.UNAVAILABLE, "Inception", List.of()));
        idle(50);
        Dialog down = ShadowDialog.getLatestDialog();
        assertNotNull(find(down.getWindow().getDecorView(), "Search Unavailable"));
        shot("H9-search-unavailable", root, down);
        tap(down, "Try Again");
        assertEquals(List.of("findMovie Inception"), calls);
        calls.clear();
        down.cancel(); // Back is Cancel
        idle(50);
        assertEquals(List.of("pickerBack"), calls);
    }

    // ---------------------------------------------------------------- H9 / H10: the chosen movie's file list and its cards

    private Stream file(String name, double gb) {
        return new Stream(name, "", "https://files.test/" + name, java.util.Collections.emptyMap(), (long) (gb * 1_000_000_000L), name, null, null);
    }

    private StreamsActivity files() throws Exception {
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:JOINED", "priya:JOINED", "jordan:JOINED"), null, finished(), null));
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SOURCES, "", movies()));
        Intent intent = new Intent().putExtra("type", "movie").putExtra("id", "tt1375666").putExtra("name", "Inception")
            .putExtra("videoId", "tt1375666").putExtra("pick", true).putExtra("together", true).putExtra("background", "https://art.test/back")
            .putExtra(StreamsActivity.ANOTHER_MOVIE, true);
        StreamsActivity a = open(StreamsActivity.class, intent);
        Thread.sleep(800); // the add-on lookup fails offline; let its answer land before the rows are set
        idle(300);
        LinearLayout rows = getField(a, "rowsShown");
        rows.removeAllViews();
        List<Stream> list = List.of(file("Inception.2010.2160p.UHD.BluRay.REMUX.DV.HDR10.DTS-HD.MA.5.1.mkv", 91),
            file("Inception.2010.2160p.UHD.BluRay.REMUX.HDR10.DTS-HD.MA.5.1.mkv", 86), file("Inception.2010.2160p.UHD.BluRay.REMUX.DV.DDP5.1.mkv", 79),
            file("Inception.2010.2160p.UHD.BluRay.x265.HDR10Plus.Atmos.mkv", 48), file("Inception.2010.1080p.BluRay.REMUX.DTS-HD.MA.5.1.mkv", 42),
            file("Inception.2010.2160p.WEB-DL.HDR10.Atmos.mkv", 28), file("Inception.2010.1080p.WEB-DL.DD5.1.mkv", 9));
        for (int i = 0; i < list.size(); i++) rows.addView((View) callInstanceMethod(a, "streamRow", ClassParameter.from(Stream.class, list.get(i)),
            ClassParameter.from(boolean.class, i == 2), ClassParameter.from(boolean.class, false)));
        ((View) rows.getParent().getParent()).setMinimumHeight(972);
        rows.getChildAt(2).requestFocus();
        return a;
    }

    @Test public void theNewMoviesFileOpensHereThenBringsEveryoneBack() throws Exception {
        StreamsActivity a = files();
        View root = a.getWindow().getDecorView();
        LinearLayout rows = getField(a, "rowsShown");
        // OK on a file: it opens on this TV first; no Use This Source? card.
        rows.getChildAt(2).performClick();
        idle(50);
        assertEquals(List.of("useFile Inception.2010.2160p.UHD.BluRay.REMUX.DV.DDP5.1.mkv"), calls);
        calls.clear();
        List<Meta> movies = movies();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.PREPARING, "", movies));
        idle(50);
        Dialog preparing = ShadowDialog.getLatestDialog();
        assertNotNull(find(preparing.getWindow().getDecorView(), "Preparing Movie…"));
        shot("H9-preparing", root, preparing);
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.FAILED, "", movies));
        idle(50);
        Dialog failed = ShadowDialog.getLatestDialog();
        assertFalse("one card at a time", preparing.isShowing());
        assertNotNull(find(failed.getWindow().getDecorView(), "Couldn’t Load This Movie"));
        assertNotNull(find(failed.getWindow().getDecorView(), "The room stays as it was."));
        shot("H10-load-failed", root, failed);
        tap(failed, "Try Again");
        assertEquals("Try Again opens the same file", List.of("useFile Inception.2010.2160p.UHD.BluRay.REMUX.DV.DDP5.1.mkv"), calls);
        calls.clear();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.CONFIRM, "", movies));
        idle(50);
        Dialog confirm = ShadowDialog.getLatestDialog();
        assertNotNull(find(confirm.getWindow().getDecorView(), "Bring Everyone Back to the Lobby?"));
        assertNotNull(find(confirm.getWindow().getDecorView(), "Everyone will press Ready again."));
        shot("H9-bring-back", root, confirm);
        tap(confirm, "Use This Movie");
        assertEquals(List.of("useMovie"), calls);
        calls.clear();
        // Sent: the list waits under a spinner with nothing to press; Back asks Leave Room? over it and the spinner stays.
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.SENDING, "", movies));
        idle(50);
        Dialog sending = ShadowDialog.getLatestDialog();
        assertNotNull(find(sending.getWindow().getDecorView(), "Preparing Movie…"));
        assertNull(find(sending.getWindow().getDecorView(), "Cancel"));
        press(sending, KeyEvent.KEYCODE_BACK);
        Dialog leave = ShadowDialog.getLatestDialog();
        assertNotSame(sending, leave);
        assertNotNull(find(leave.getWindow().getDecorView(), "Leave Room?"));
        assertTrue("the spinner stays", sending.isShowing());
        assertFalse("the list stays", a.isFinishing());
        tap(leave, "Stay");
        assertTrue(calls.isEmpty());
        // The new movie is the room's: the picker closes and the list goes (Movie Finished opens the lobby).
        RoomUi.INSTANCE.pick(null);
        idle(50);
        assertTrue(a.isFinishing());
    }

    /** The host's Choose Another Source with a copy most of the room can watch: the longer tag fits where Best Match stands. */
    @Test public void theBestForEveryoneTagFitsItsRow() throws Exception {
        StreamsActivity a = files();
        View root = a.getWindow().getDecorView();
        LinearLayout rows = getField(a, "rowsShown");
        setField(a, "bestWords", R.string.streams_best_for_everyone);
        rows.removeViewAt(2);
        rows.addView((View) callInstanceMethod(a, "streamRow", ClassParameter.from(Stream.class, file("Inception.2010.2160p.UHD.BluRay.REMUX.DV.DDP5.1.mkv", 79)),
            ClassParameter.from(boolean.class, true), ClassParameter.from(boolean.class, false)), 2);
        rows.getChildAt(2).requestFocus();
        idle(300);
        TextView tag = (TextView) find(root, "BEST FOR EVERYONE");
        assertNotNull(tag);
        assertEquals("one line, whole", 1, tag.getLineCount());
        assertEquals(0, tag.getLayout().getEllipsisCount(0));
        shot("H3-best-for-everyone", root, null);
    }

    @Test public void aTorrentAsksFirstAndCancelOpensNothing() throws Exception {
        StreamsActivity a = files();
        LinearLayout rows = getField(a, "rowsShown");
        rows.addView((View) callInstanceMethod(a, "streamRow", ClassParameter.from(Stream.class, torrent()),
            ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, false)));
        View row = rows.getChildAt(rows.getChildCount() - 1);
        row.performClick();
        idle(50);
        Dialog ask = ShadowDialog.getLatestDialog();
        assertNotNull(find(ask.getWindow().getDecorView(), app.getString(R.string.room_p2p_note)));
        assertTrue("nothing opens before the answer", calls.isEmpty());
        tap(ask, "Cancel");
        assertTrue(calls.isEmpty());
        row.performClick();
        idle(50);
        tap(ShadowDialog.getLatestDialog(), app.getString(R.string.room_use_file));
        assertEquals(List.of("useFile Inception.2010.1080p.WEB-DL.torrent.mkv"), calls);
    }

    private Stream torrent() throws Exception {
        TorrentSource t = TorrentSource.Companion.from(new JSONObject().put("infoHash", "0123456789abcdef0123456789abcdef01234567").put("fileIdx", "1"));
        String name = "Inception.2010.1080p.WEB-DL.torrent.mkv";
        return new Stream(name, "", "https://files.test/" + name, java.util.Collections.emptyMap(), 9_000_000_000L, name, null, t);
    }

    @Test public void backToMoviesStepsBack() throws Exception {
        StreamsActivity a = files();
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.FAILED, "", movies()));
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "Back to Movies");
        assertEquals(List.of("pickerBack"), calls);
        RoomUi.INSTANCE.pick(pick(RoomMoviePicker.Step.MOVIE, "", movies()));
        idle(50);
        assertTrue("back past the list closes it", a.isFinishing());
    }

    // ---------------------------------------------------------------- H10: the lobby after a new movie or a new file

    /** The late lobby comes after the TV finds its copy: Ready takes the remote then (nothing could be focused before). */
    @Test public void readyTakesTheRemoteWhenTheLateLobbyAppears() throws Exception {
        RoomState finding = RoomFixturesKt.roomFixture("Interstellar", INTERSTELLAR, seats("alex", "alex:CHECKING", "sam:READY"), "https://art.test/logo",
            new RoomLate(4_360_000L, false), null, null, true, false);
        LobbyActivity a = lobby(finding, null);
        RoomUi.INSTANCE.show(lateRoom("FILE_READY", false));
        idle(50);
        assertTrue(tagged(a.getWindow().getDecorView(), "ready").isFocused());
        // Source Changed removes the buttons and recreates them on the same activity.
        RoomUi.INSTANCE.show(finding);
        idle(50);
        RoomUi.INSTANCE.show(lateRoom("FILE_READY", false));
        idle(50);
        assertTrue(tagged(a.getWindow().getDecorView(), "ready").isFocused());
    }

    /** A late guest whose TV can't play the movie: Can't Play This Movie, not Movie in Progress and its place. */
    @Test public void aLateGuestWhoCantPlaySeesCantPlay() throws Exception {
        RoomState s = RoomFixturesKt.roomFixture("Interstellar", INTERSTELLAR, seats("alex", "alex:CHECKING", "sam:READY"), "https://art.test/logo",
            new RoomLate(4_360_000L, false), null, null, true, true);
        LobbyActivity a = lobby(s, null);
        View root = a.getWindow().getDecorView();
        assertNull(find(root, "Movie in Progress"));
        assertNull(find(root, "Join at 1:12:40"));
        assertNotNull(find(ShadowDialog.getLatestDialog().getWindow().getDecorView(), app.getString(R.string.room_cant_play)));
    }

    /** The file list for a file change in the room (the room already exists). */
    private StreamsActivity changeList() {
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:READY"), null, null, null));
        return open(StreamsActivity.class, new Intent().putExtra("type", "movie").putExtra("id", "tt0816692").putExtra("name", "Interstellar")
            .putExtra("videoId", "tt0816692").putExtra("pick", true).putExtra("together", true));
    }

    private List<String> opened(android.app.Activity a) {
        List<String> names = new ArrayList<>();
        for (Intent i; (i = shadowOf(a).getNextStartedActivity()) != null; ) names.add(i.getComponent().getClassName());
        return names;
    }

    /** Cancel (or Back) on Checking Source… forgets its card: the next Checking Source… shows again, and its answer is the lobby. */
    @Test public void checkingAgainAfterCancelShowsItsCardAgain() throws Exception {
        for (boolean back : new boolean[]{false, true}) {
            StreamsActivity a = changeList();
            RoomUi.INSTANCE.step(RoomStep.CHECKING);
            idle(50);
            Dialog first = ShadowDialog.getLatestDialog();
            if (back) press(first, KeyEvent.KEYCODE_BACK); else tap(first, "Cancel");
            idle(50);
            assertEquals(List.of("cancelCreate"), calls);
            assertFalse(first.isShowing());
            assertFalse("still choosing", a.isFinishing());
            RoomUi.INSTANCE.step(RoomStep.CHECKING);
            idle(50);
            Dialog again = ShadowDialog.getLatestDialog();
            assertNotSame(first, again);
            assertTrue("the same step shows its card again", again.isShowing());
            assertNotNull(find(again.getWindow().getDecorView(), "Checking Source…"));
            RoomUi.INSTANCE.step(null);
            idle(50);
            assertTrue(a.isFinishing());
            assertEquals(List.of(LobbyActivity.class.getName()), opened(a));
            end();
            calls.clear();
        }
    }

    /** Retry on Unavailable or Busy in a room: the retry goes first, and only the room's answer opens the lobby, once. */
    @Test public void retryInARoomWaitsForTheAnswer() throws Exception {
        for (RoomStep error : new RoomStep[]{RoomStep.UNAVAILABLE, RoomStep.BUSY}) {
            StreamsActivity a = changeList();
            RoomUi.INSTANCE.step(RoomStep.CHECKING);
            RoomUi.INSTANCE.step(error);
            idle(50);
            tap(ShadowDialog.getLatestDialog(), "Try Again");
            idle(50);
            assertEquals(List.of("retryCreate"), calls);
            assertFalse("no lobby before the answer", a.isFinishing());
            assertEquals(List.of(), opened(a));
            RoomUi.INSTANCE.step(RoomStep.CREATING);
            idle(50);
            assertTrue(ShadowDialog.getLatestDialog().isShowing());
            assertFalse(a.isFinishing());
            RoomUi.INSTANCE.step(null);
            idle(50);
            assertTrue(a.isFinishing());
            assertEquals(List.of(LobbyActivity.class.getName()), opened(a));
            assertEquals("one retry", List.of("retryCreate"), calls);
            end();
            calls.clear();
        }
    }

    /** A Watch Together file list opened while a room already exists (a file change) goes back to the lobby, not Room Created. */
    @Test public void aFileChangeDoesNotSayRoomCreatedAgain() throws Exception {
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:READY"), null, null, null));
        Intent intent = new Intent().putExtra("type", "movie").putExtra("id", "tt0816692").putExtra("name", "Interstellar")
            .putExtra("videoId", "tt0816692").putExtra("pick", true).putExtra("together", true);
        StreamsActivity a = open(StreamsActivity.class, intent);
        // Someone joins while the host still chooses: the list stays.
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:READY", "priya:JOINED"), null, null, null));
        idle(50);
        assertFalse("a roster change doesn't close the list", a.isFinishing());
        assertNull(shadowOf(a).getNextStartedActivity());
        // Cancel on Checking Source… goes back to choosing, and the next roster change leaves the list open too.
        RoomUi.INSTANCE.step(RoomStep.CHECKING);
        idle(50);
        tap(ShadowDialog.getLatestDialog(), "Cancel");
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:READY"), null, null, null));
        idle(50);
        assertFalse("cancelled: still choosing", a.isFinishing());
        // The room takes the file: its answer, the step back to null, is the lobby.
        RoomUi.INSTANCE.step(RoomStep.CREATING);
        RoomUi.INSTANCE.step(null);
        idle(50);
        assertTrue(a.isFinishing());
        List<String> opened = new ArrayList<>();
        for (Intent i; (i = shadowOf(a).getNextStartedActivity()) != null; ) opened.add(i.getComponent().getClassName());
        assertEquals(List.of(LobbyActivity.class.getName()), opened);
    }

    /** The real way in: each new screen is opened by what opens it on the TV, resolved through the app's manifest, and starts. */
    @Test public void theNewScreensAreDeclaredAndOpen() throws Exception {
        shadowOf((Application) app).checkActivities(true); // an undeclared screen throws, as on the TV
        LobbyActivity lobby = lobby(hostRoom("sam:READY"), null);
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:JOINED"), null, finished(), null));
        idle(50);
        Intent toFinished = shadowOf(lobby).getNextStartedActivity();
        assertEquals(MovieFinishedActivity.class.getName(), toFinished.getComponent().getClassName());
        assertNotNull(app.getPackageManager().resolveActivity(toFinished, 0));
        end();
        MovieFinishedActivity done = open(MovieFinishedActivity.class, toFinished);
        assertFalse(done.isFinishing());
        end();
        // A new room: no room yet as the list opens; once made, straight on its lobby.
        RoomUi.INSTANCE.show(null);
        StreamsActivity list = open(StreamsActivity.class, new Intent().putExtra("type", "movie").putExtra("id", "tt0816692")
            .putExtra("name", "Interstellar").putExtra("videoId", "tt0816692").putExtra("pick", true).putExtra("together", true));
        RoomUi.INSTANCE.step(RoomStep.CREATING);
        RoomUi.INSTANCE.show(hostRoom());
        RoomUi.INSTANCE.step(null);
        idle(50);
        List<String> made = new ArrayList<>();
        for (Intent i; (i = shadowOf(list).getNextStartedActivity()) != null; ) {
            made.add(i.getComponent().getClassName());
            assertNotNull(i.toString(), app.getPackageManager().resolveActivity(i, 0));
        }
        assertEquals(List.of(LobbyActivity.class.getName()), made);
    }

    @Test public void theLobbySaysNewMovieOrFileChanged() throws Exception {
        Object[][] scenes = {
            {"H10-new-movie-host", room("Inception", seats("maya", "sam:CHECKING", "priya:CHECKING", "jordan:CHECKING"), null, null, RoomLobby.Change.MOVIE), "1", "New Movie"},
            {"H10-new-movie-guest", room("Inception", seats("alex", "sam:FILE_READY", "priya:FILE_READY", "alex:CHECKING"), null, null, RoomLobby.Change.MOVIE), null, "New Movie"},
            {"H10-file-changed", room("Interstellar", seats("maya", "sam:CHECKING", "priya:CHECKING", "jordan:CHECKING"), null, null, RoomLobby.Change.FILE), "1", "Source Changed"},
        };
        for (Object[] scene : scenes) {
            LobbyActivity a = lobby((RoomState) scene[1], (String) scene[2]);
            View root = a.getWindow().getDecorView();
            assertNotNull(scene[0].toString(), find(root, (String) scene[3]));
            shot((String) scene[0], root, null);
            end();
        }
        LobbyActivity a = lobby(room("Interstellar", seats("maya", "sam:READY"), null, null, RoomLobby.Change.FILE), null);
        assertNotNull(find(a.getWindow().getDecorView(), "Everyone presses Ready again."));
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:READY"), null, null, null));
        idle(50);
        View note = find(a.getWindow().getDecorView(), "Source Changed");
        assertTrue("the note goes with the change", note == null || !note.isShown());
        // The movie ending opens Movie Finished and the lobby goes.
        RoomUi.INSTANCE.show(room("Interstellar", seats("maya", "sam:JOINED"), null, finished(), null));
        idle(50);
        assertEquals(MovieFinishedActivity.class.getName(), shadowOf(a).getNextStartedActivity().getComponent().getClassName());
        assertTrue(a.isFinishing());
    }

    // ---------------------------------------------------------------- the look-only demo room

    @Test public void aPlainBuildLeavesTheDemoOff() throws Exception {
        RoomUi.INSTANCE.setActions(null);
        RoomDemoKt.installRoomDemo((Application) app); // the test app's version has no "demo"
        assertNull(RoomUi.INSTANCE.getActions());
    }

    @Test public void theDemoRoomsLateCodeJoinsAMovieUnderWay() throws Exception {
        RoomDemo.INSTANCE.enable((Application) app);
        RoomUi.INSTANCE.setActions(RoomDemo.INSTANCE);
        RoomDemo.INSTANCE.join("7777");
        idle(1500);
        idle(6000);
        RoomState s = RoomUi.INSTANCE.getState();
        assertNotNull(s);
        assertNotNull("7777 is a movie under way", s.getLate());
        long before = s.getLate().getPosition();
        idle(2000);
        assertNotNull(RoomUi.INSTANCE.getState().getLate());
        assertTrue("the place moves on", RoomUi.INSTANCE.getState().getLate().getPosition() >= before);
        RoomDemo.INSTANCE.leaveRoom();
        assertNull(RoomUi.INSTANCE.getState());
        assertNull(RoomUi.INSTANCE.getPicker());
    }
}
