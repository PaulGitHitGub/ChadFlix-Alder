package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/**
 * Watch Together over the movie, slice 3: the player's own controls with the room's buttons, the corner faces, the notices, the
 * wait card, chat lines (layout A), reactions and People, at 1920 x 1080 with fixture data (no room server). With -PvoiceFrames
 * each scene is saved under its reference's name; with -PvoiceArt the picture is the mock's (refs/img/back.jpg).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RoomPlayScenesTest {
    public static class Host extends Screen {}

    private static final int MAYA = 0xFFF3D9B1, SAM = 0xFF8FA39A, PRIYA = 0xFFC98E6A, JORDAN = 0xFFA6A2BD, ALEX = 0xFFD3A66B;
    private static final long DURATION = 169 * 60_000L, AT = (71 * 60 + 3) * 1000L; // 1:11:03 of 2:49:00
    private final List<String> calls = new ArrayList<>();
    private final boolean[] playing = {true};
    private PlayerActivity player;
    private Host host;
    private View root;

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        RoomPlayUi.INSTANCE.setActions(new Recorder());
    }

    @After public void close() {
        animations(true);
        RoomPlayUi.INSTANCE.show(null);
        RoomPlayUi.INSTANCE.setActions(null);
    }

    private class Recorder implements RoomPlayActions {
        public void continueWithout() { calls.add("continueWithout"); }
        public void react(int emoji) { calls.add("react " + emoji); }
        public void hideChat(boolean hide) { calls.add("hideChat " + hide); }
        public void hideReactions(boolean hide) { calls.add("hideReactions " + hide); }
        public void pairPhone() { calls.add("pairPhone"); }
        public void disconnectPhone() { calls.add("disconnectPhone"); }
        public void openPerson(Seat seat) { calls.add("openPerson " + seat.getName()); }
        public void invitePeople() { calls.add("invitePeople"); }
        public void askLeave() { calls.add("askLeave"); }
        public void askEnd() { calls.add("askEnd"); }
    }

    // ---------------------------------------------------------------- fixture

    private static Seat seat(String name, boolean host, boolean you) {
        int color = name.equals("Maya") ? MAYA : name.equals("Sam") ? SAM : name.equals("Priya") ? PRIYA : name.equals("Jordan") ? JORDAN : ALEX;
        return new Seat(name.toLowerCase(), name, color, SeatStatus.READY, host, you, null);
    }

    private static final Seat MAYA_HOST_YOU = seat("Maya", true, true), MAYA_HOST = seat("Maya", true, false),
        SAM_S = seat("Sam", false, false), PRIYA_S = seat("Priya", false, false), JORDAN_S = seat("Jordan", false, false),
        ALEX_YOU = seat("Alex", false, true);

    /** Maya hosts with Sam, Priya and Jordan (Maya's TV); or Maya hosts and Alex is you (a guest's TV). [sam]: how Sam's TV is. */
    private static List<Viewer> people(boolean hostView, Presence sam) {
        return List.of(new Viewer(hostView ? MAYA_HOST_YOU : MAYA_HOST, Presence.WATCHING), new Viewer(SAM_S, sam),
            new Viewer(PRIYA_S, Presence.WATCHING), new Viewer(hostView ? JORDAN_S : ALEX_YOU, Presence.WATCHING));
    }

    private static RoomPlay play(List<Viewer> v, Pause paused, RoomNotice notice, Hold hold, List<ChatLine> chat, List<Reaction> reactions,
                                 boolean hideChat, boolean phone) {
        return new RoomPlay(v, paused, notice, hold, chat, reactions, hideChat, false, phone);
    }

    private static RoomPlay plain(boolean hostView) { return play(people(hostView, Presence.WATCHING), null, null, null, List.of(), List.of(), false, false); }

    // ---------------------------------------------------------------- the rig: the real player's controls over the picture

    private ExoPlayer fakePlayer() {
        return (ExoPlayer) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{ExoPlayer.class}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "getDuration": return DURATION;
                case "getCurrentPosition": case "getBufferedPosition": case "getContentPosition": return AT;
                case "getPlayWhenReady": case "isPlaying": return playing[0];
                case "isCurrentMediaItemSeekable": return true;
                case "isCurrentMediaItemLive": return false;
                case "getPlaybackState": return 3;
                case "getPlaybackSuppressionReason": return 0;
                case "getCurrentTracks": return Tracks.EMPTY;
                case "getCurrentCues": return CueGroup.EMPTY_TIME_ZERO;
                case "getPlaybackParameters": return PlaybackParameters.DEFAULT;
                case "pause": playing[0] = false; calls.add("pause"); return null;
                case "play": playing[0] = true; calls.add("play"); return null;
                case "seekTo": calls.add("seekTo"); return null;
                case "hashCode": return 1;
                case "equals": return proxy == args[0];
                default:
                    Class<?> r = m.getReturnType();
                    if (r == boolean.class) return false;
                    if (r == int.class) return 0;
                    if (r == long.class) return 0L;
                    if (r == float.class) return 0f;
                    return null;
            }
        });
    }

    private Bitmap art(String name) {
        String dir = System.getProperty("voiceArt");
        return dir == null ? null : BitmapFactory.decodeFile(new File(dir, name).getPath());
    }

    /** The player in [state] (null: playing alone), the picture under it, paused or not; laid out on the 1920 x 1080 screen. */
    private void open(RoomPlay state, boolean paused) {
        RoomPlayUi.INSTANCE.show(state);
        playing[0] = !paused;
        player = Robolectric.buildActivity(PlayerActivity.class, new Intent().putExtra("type", "movie").putExtra("id", "tt0816692")
            .putExtra("videoId", "tt0816692").putExtra("name", "Interstellar")).get();
        setField(player, "player", fakePlayer());
        setField(player, "view", new PlayerView(player));
        setField(player, "started", true);
        for (String panel : new String[]{"loading", "skip", "upNextPanel", "stillPanel", "stallPanel"}) {
            FrameLayout f = new FrameLayout(player);
            f.setVisibility(View.GONE);
            setField(player, panel, f);
        }
        View shade = new View(player);
        shade.setBackgroundColor(0x4D000000);
        shade.setVisibility(paused ? View.VISIBLE : View.GONE);
        setField(player, "pausedShade", shade);
        View controls = callInstanceMethod(player, "buildControls");
        setField(player, "controls", controls);
        if (paused) callInstanceMethod(player, "showPlayIntent", ClassParameter.from(boolean.class, false));
        HighlightLayout screen = new HighlightLayout(player);
        ImageView picture = new ImageView(player);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setImageBitmap(art("back.jpg"));
        screen.addView((View) getField(player, "view"), new FrameLayout.LayoutParams(-1, -1)); // the video surface (black here)
        screen.addView(picture, new FrameLayout.LayoutParams(-1, -1)); // and the mock's still in its place
        screen.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(controls, new FrameLayout.LayoutParams(-1, -1));
        screen.addView((View) getField(player, "skip"), new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        setField(player, "screen", screen);
        if (!((List<?>) getField(player, "roomCells")).isEmpty()) callInstanceMethod(player, "buildRoom");
        host = Robolectric.buildActivity(Host.class).setup().get();
        host.setContentView(screen);
        root = host.getWindow().getDecorView();
        idle(50);
    }

    private RoomPlayLayer layer() { return getField(player, "room"); }

    private void controls(View focus) {
        callInstanceMethod(player, "showControls", ClassParameter.from(View.class, focus));
        idle(400);
    }

    private View button(String field) { return getField(player, field); }

    /** The room's button [i] (0 React, 1 Chat, 2 People). */
    private View roomButton(int i) { return ((ViewGroup) ((List<?>) getField(player, "roomCells")).get(i)).getChildAt(0); }

    /** Subtitles on: they can reach [top] px (from the player's own placing, here the reference's band). */
    private void captionTop(Integer top) {
        setField(layer(), "captionTop", (kotlin.jvm.functions.Function0<Integer>) () -> top);
    }

    /** Subtitles on: the layer is told where they reach (the mock's band, y 874, less the gap), and a caption is drawn there. */
    private void captions() {
        captionTop(832);
        TextView line = new TextView(player);
        line.setText("We have to leave before the window closes.");
        line.setTextSize(23);
        line.setTextColor(Screen.TEXT);
        line.setTypeface(((TextView) getField(player, "elapsed")).getTypeface());
        line.setShadowLayer(4, 2, 2, 0xFF000000);
        line.setIncludeFontPadding(false);
        ((ViewGroup) getField(player, "screen")).addView(line, 2, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM) {{ bottomMargin = 96; }});
    }

    /** Animations off (or back on): the rig's looper runs a turning ring or a started animation past the time asked, so a
     *  scene that has to be caught within a notice's seconds is drawn with them off, as a TV with animations off shows it. */
    private static void animations(boolean on) {
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, on ? 1f : 0f));
    }

    private static void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); }

    private void press(int code) {
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        idle(50);
    }

    /** A key to the views in focus (the player's own super.dispatchKeyEvent reaches its own, empty window here). Arrows move the
     *  focus as the window would (by the views' own next-focus ids first). */
    private void pressFocused(int code) {
        int dir = code == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : code == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP
            : code == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : code == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : 0;
        if (dir != 0) {
            View next = root.findFocus().focusSearch(dir);
            if (next != null) next.requestFocus(dir);
            idle(50);
            return;
        }
        host.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        host.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        idle(50);
    }

    private View find(View v, String exact) {
        if (v instanceof TextView && exact.equals(((TextView) v).getText().toString()) && v.isShown()) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = find(((ViewGroup) v).getChildAt(i), exact);
            if (f != null) return f;
        }
        return null;
    }

    private void shot(String name) throws Exception {
        idle(700);
        shotNow(name);
    }

    /** As it is now, without waiting for things to settle (a reaction is only up for 1.2 seconds). */
    private void shotNow(String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        root.draw(c);
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    private void done() {
        RoomPlayUi.INSTANCE.show(null);
        idle(50);
        host.finish();
    }

    // ---------------------------------------------------------------- P1: controls and who may move the movie

    @Test public void hostControlsHaveTheRoomButtonsAndAFocusableTimeline() throws Exception {
        open(plain(true), false);
        controls(button("playPause"));
        assertNotNull("React, Chat and People join the row", layer());
        assertTrue(((View) getField(player, "bar")).isFocusable());
        assertNotNull(find(root, "Watching Together · 4"));
        shot("P1-controls-host");
        ((View) getField(player, "bar")).requestFocus();
        shot("P1-controls-host-timeline");
        // People shows the count when the remote is on it.
        roomButton(2).requestFocus();
        idle(200);
        assertNotNull(find(root, "People (4)"));
        done();
    }

    @Test public void aGuestsTimelineIsReadOnlyAndSeekKeysOnlySayWhy() throws Exception {
        open(plain(false), false);
        controls(button("playPause"));
        View bar = getField(player, "bar");
        assertFalse("a guest cannot reach the timeline", bar.isFocusable());
        assertEquals("Up from the buttons stops", button("playPause").getId(), button("playPause").getNextFocusUpId());
        shot("P1-controls-guest");
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        press(KeyEvent.KEYCODE_DPAD_RIGHT);
        press(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
        assertFalse("no seek", calls.contains("seekTo"));
        assertFalse("and the controls stay down", (Boolean) getField(player, "shown"));
        assertNotNull(find(root, "Only the host can move the movie."));
        shot("P1-seek-blocked");
        idle(3200);
        assertNull("the notice clears itself", find(root, "Only the host can move the movie."));
        // Pause is anyone's.
        press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        assertTrue(calls.contains("pause"));
        done();
    }

    @Test public void backOverThePictureAsksToLeaveTheRoom() throws Exception {
        open(plain(false), false);
        press(KeyEvent.KEYCODE_BACK);
        assertEquals(List.of("askLeave"), calls);
        assertFalse(player.isFinishing());
        done();
    }

    @Test public void notices() throws Exception {
        Object[][] scenes = {
            {"P1-paused-by", play(people(false, Presence.WATCHING), new Pause(SAM_S, AT), null, null, List.of(), List.of(), false, false), true},
            {"P2-playing", play(people(false, Presence.WATCHING), null, new RoomNotice(1, NoticeKind.PLAYING, SAM_S, null), null, List.of(), List.of(), false, false), false},
            {"P2-stale-seek", play(people(true, Presence.WATCHING), null, new RoomNotice(2, NoticeKind.STALE_SEEK, null, null), null, List.of(), List.of(), false, false), false},
            {"P2-catching", play(people(false, Presence.CATCHING_UP), null, new RoomNotice(3, NoticeKind.CATCHING_UP, SAM_S, (70 * 60 + 40) * 1000L), null, List.of(), List.of(), false, false), false},
            {"P2-buffering-no-hold", play(people(false, Presence.BUFFERING), null, new RoomNotice(4, NoticeKind.BUFFERING, SAM_S, null), null, List.of(), List.of(), false, false), false},
            {"P2-peer-reconnecting", play(people(false, Presence.RECONNECTING), null, new RoomNotice(5, NoticeKind.RECONNECTING, SAM_S, null), null, List.of(), List.of(), false, false), false},
            {"P1-solo", play(List.of(), null, new RoomNotice(6, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false), false},
        };
        animations(false);
        for (Object[] s : scenes) {
            open((RoomPlay) s[1], (Boolean) s[2]);
            shot((String) s[0]);
            done();
        }
    }

    @Test public void theHostsMoveIsMarkedOnTheTimeline() throws Exception {
        open(plain(false), false);
        controls(button("playPause"));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, new RoomNotice(7, NoticeKind.MOVED, MAYA_HOST, (72 * 60 + 40) * 1000L),
            null, List.of(), List.of(), false, false));
        idle(50);
        assertNotNull(find(root, "Moved to 1:12:40"));
        assertNotNull(find(root, "Maya Moved Here"));
        shot("P1-moved");
        done();
    }

    @Test public void theRoomGoingLeavesAnOrdinaryPlayer() throws Exception {
        open(plain(true), false);
        controls(roomButton(2));
        RoomPlayUi.INSTANCE.show(play(List.of(), null, new RoomNotice(8, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false));
        idle(50);
        for (int i = 0; i < 3; i++) assertFalse("the room's buttons go", roomButton(i).isShown());
        assertTrue("the remote is not lost with them", button("playPause").isFocused());
        RoomPlayUi.INSTANCE.show(null);
        idle(50);
        assertNull("and so does the layer", layer());
        host.finish();
        // Playing alone from the start: none of it is built.
        open(null, false);
        assertNull(layer());
        assertTrue(((List<?>) getField(player, "roomCells")).isEmpty());
        host.finish();
    }

    // ---------------------------------------------------------------- fix 1

    @Test public void chatAndReactionsKeepClearOfTheSubtitlesWhereverTheyAre() throws Exception {
        animations(false);
        open(plain(false), false);
        View chat = getField(layer(), "chatBox");
        captionTop(700); // High, or a larger size: the stack sits above them
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null,
            List.of(new ChatLine(1, SAM_S, "Look at that.")), List.of(new Reaction(2, PRIYA_S, 1)), false, false));
        idle(50);
        assertEquals(1080 - 700 + 12, ((FrameLayout.LayoutParams) chat.getLayoutParams()).bottomMargin);
        assertEquals(View.VISIBLE, chat.getVisibility());
        View burst = ((ViewGroup) getField(layer(), "reactBox")).getChildAt(0);
        assertTrue("the reaction ends above them", burst.getBottom() <= 700);
        assertEquals("(the reaction is still up)", View.VISIBLE, burst.getVisibility());
        // A new cue placed high (or by the file), with no room event: what is up moves off it at once.
        captionTop(300);
        layer().subtitlesMoved(); // what the player's onCues and placeCaptions call
        idle(50);
        assertEquals("chat hides rather than cover them (Q22)", View.INVISIBLE, chat.getVisibility());
        assertEquals("and the reaction on its way goes", View.GONE, burst.getVisibility());
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null,
            List.of(new ChatLine(1, SAM_S, "Look at that."), new ChatLine(3, SAM_S, "Again!")), List.of(new Reaction(2, PRIYA_S, 1), new Reaction(4, PRIYA_S, 2)), false, false));
        idle(50);
        assertEquals(View.INVISIBLE, chat.getVisibility());
        assertEquals("no new reaction over them either", View.GONE, burst.getVisibility());
        done();
    }

    @Test public void subtitlesTopFollowsWhereEachCueReallyIs() {
        // A 1920 x 1080 picture, 40 px lines (52 the first), 10 px a character wrapped at 1872 px, an 8 px gap.
        kotlin.jvm.functions.Function1<Cue, Integer> measure = c -> {
            int n = 0;
            for (String part : c.text.toString().split("\n", -1)) n += Math.max(1, (int) Math.ceil(part.length() * 10 / 1872.0));
            return n;
        };
        Cue two = new Cue.Builder().setText("short line\nsecond line").build();
        Cue five = new Cue.Builder().setText("1\n2\n3\n4\n5").build();
        int foot = 1080 - (int) (0.08f * 1080) - 52 - 2 * 40 - 8; // three lines kept clear above Standard
        assertEquals(foot, RoomPlayKt.subtitlesTop(List.of(), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        assertEquals(foot, RoomPlayKt.subtitlesTop(List.of(two), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        assertEquals("a five-line cue reaches higher", foot - 2 * 40,
            RoomPlayKt.subtitlesTop(List.of(five), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        Cue wide = new Cue.Builder().setText(new String(new char[400]).replace('\0', 'x')).build(); // 4000 px: three lines at 1872
        assertEquals(foot, RoomPlayKt.subtitlesTop(List.of(wide), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        Cue middle = new Cue.Builder().setText("placed by the file").setLine(0.5f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE).build();
        assertEquals("a mid-screen cue counts where it is", 540 - 26 - 8,
            RoomPlayKt.subtitlesTop(List.of(middle), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        Cue low = new Cue.Builder().setText("low").setLine(0.9f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build();
        assertEquals("a cue at 90% ending there is measured by its anchor too", Math.min(972 - 52, foot + 8) - 8,
            RoomPlayKt.subtitlesTop(List.of(low), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        Cue picture = new Cue.Builder().setBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)).build();
        assertEquals("a picture cue with no place is the top", 0,
            RoomPlayKt.subtitlesTop(List.of(picture), 0, 1080, false, 0.08f, 2, 14, 52, 40, 8, measure));
        // Black Bar under an 800 px picture (140 to 940): two lines stay in the bar; three go into the picture, a margin above its edge.
        assertEquals(940 - 8, RoomPlayKt.subtitlesTop(List.of(two), 140, 940, true, 0.9f, 2, 14, 52, 40, 8, measure));
        Cue three = new Cue.Builder().setText("1\n2\n3").build();
        assertEquals(940 - 14 - 52 - 2 * 40 - 8, RoomPlayKt.subtitlesTop(List.of(three), 140, 940, true, 0.9f, 2, 14, 52, 40, 8, measure));
    }

    @Test public void blackBarClearanceCountsLinesAsThePlayerDoes() throws Exception {
        open(plain(true), false);
        android.text.TextPaint paint = getField(player, "captionPaint");
        paint.setTextSize(48);
        int pad = (int) (48 * 0.125f + 0.5f);
        float wrap = 0.9f * (1920 - 2 * pad); // the player's bar width: 90% of the padded width
        setField(player, "barTextWidth", wrap);
        setField(player, "barLines", 2);
        // A hard break after a span wider than 90% of the bar but narrower than all of it: 2 + 1 lines to the player.
        StringBuilder first = new StringBuilder();
        while (paint.measureText(first.toString()) <= wrap + 40) first.append('x');
        assertTrue("(narrower than the whole bar)", paint.measureText(first.toString()) < 1920 - 2 * pad);
        Cue cue = new Cue.Builder().setText(first + "\nshort").build();
        List<Cue> placed = callInstanceMethod(player, "barCues", ClassParameter.from(List.class, List.of(cue)));
        assertEquals("the player moves it into the picture", Cue.ANCHOR_TYPE_END, placed.get(0).lineAnchor);
        kotlin.jvm.functions.Function1<Cue, Integer> lines = c -> callInstanceMethod(player, "shownLinesAt",
            ClassParameter.from(Cue.class, c), ClassParameter.from(float.class, wrap));
        assertEquals("and chat keeps clear of it there, three lines up from a margin over the picture's edge",
            940 - 14 - 52 - 2 * 40 - 8, RoomPlayKt.subtitlesTop(List.of(cue), 140, 940, true, 0.9f, 2, 14, 52, 40, 8, lines));
        done();
    }

    @Test public void backInChapterModeDropsTheChapterSeekInARoom() throws Exception {
        open(plain(true), false);
        controls(button("bar"));
        callInstanceMethod(player, "setChapterSnapMode", ClassParameter.from(boolean.class, true));
        setField(player, "scrubTo", AT + 600_000L); // Right on the next chapter
        android.os.Handler main = getField(player, "main");
        main.postDelayed((Runnable) getField(player, "seekTask"), 600);
        press(KeyEvent.KEYCODE_BACK);
        idle(1_000);
        assertFalse("Back leaves chapters and drops the seek", calls.contains("seekTo"));
        assertFalse((Boolean) getField(player, "chapterSnapMode"));
        done();
    }

    @Test public void sixPeopleAtLargeSizeScrollToTheRemote() throws Exception {
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "fr").putInt("uiScale", 115).commit();
        List<Viewer> six = new ArrayList<>(people(true, Presence.WATCHING));
        six.add(new Viewer(seat("Riley", false, false), Presence.WATCHING));
        six.add(new Viewer(seat("Casey", false, false), Presence.WATCHING));
        open(play(six, null, null, null, List.of(), List.of(), false, false), true);
        layer().openPeople();
        idle(400);
        View last = root.findViewWithTag("p-casey");
        last.requestFocus();
        idle(400);
        ViewGroup scroll = (ViewGroup) last.getParent().getParent();
        int[] at = new int[2], box = new int[2];
        last.getLocationInWindow(at); scroll.getLocationInWindow(box);
        assertTrue("the sixth person is wholly in view", at[1] >= box[1] && at[1] + last.getHeight() <= box[1] + scroll.getHeight());
        done();
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").putInt("uiScale", 100).commit();
    }

    @Test public void aScrubNotYetSoughtIsDroppedByBackAndByLosingTheTimeline() throws Exception {
        open(plain(true), false);
        controls(button("bar"));
        callInstanceMethod(player, "scrub", ClassParameter.from(long.class, 10_000L));
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, false)); // what Back does
        idle(1_000);
        assertFalse("Back discards it", calls.contains("seekTo"));
        controls(button("bar"));
        callInstanceMethod(player, "scrub", ClassParameter.from(long.class, 10_000L));
        RoomPlayUi.INSTANCE.show(plain(false)); // the host is a guest now
        idle(1_000);
        assertFalse("a guest's TV never seeks", calls.contains("seekTo"));
        RoomPlayUi.INSTANCE.show(plain(true));
        controls(button("bar"));
        callInstanceMethod(player, "scrub", ClassParameter.from(long.class, 10_000L));
        idle(1_000);
        assertTrue("the host's scrub still lands", calls.contains("seekTo"));
        done();
    }

    @Test public void theWaitCardHoldsOnlyTheKeysItNeeds() throws Exception {
        open(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 7, 10, false), List.of(), List.of(), false, false), false);
        RoomPlayLayer layer = layer();
        assertNull("volume as ever", layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP), false));
        assertNull("Stop as ever", layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP), false));
        assertEquals(Boolean.TRUE, layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT), false));
        assertTrue("it covers the picture like a panel: no controls or Skip Intro over it", (Boolean) callInstanceMethod(player, "panelUp"));
        controls(button("playPause")); // the remote wandered off the card
        assertTrue("(the rig moved it)", button("playPause").isFocused());
        assertEquals(Boolean.TRUE, layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER), false));
        layer.key(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER), false);
        assertTrue("OK first puts it back on Continue Without", root.findFocus() != null && "continue".equals(root.findFocus().getTag()));
        assertFalse("and the host's OK does not pause", calls.contains("pause"));
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("continueWithout"), calls);
        done();
    }

    @Test public void continueAloneGivesBackTheOrdinaryRow() throws Exception {
        open(plain(true), false);
        View stream = getField(player, "streamCell");
        assertEquals("React in its place", View.GONE, stream.getVisibility());
        RoomPlayUi.INSTANCE.show(play(List.of(), null, new RoomNotice(9, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("Change Stream is back", View.VISIBLE, stream.getVisibility());
        ViewGroup half = (ViewGroup) stream.getParent();
        assertEquals("the row as it always is", 1f, ((android.widget.LinearLayout.LayoutParams) half.getLayoutParams()).weight, 0f);
        for (int i = 0; i < 3; i++) assertEquals(View.GONE, ((View) ((List<?>) getField(player, "roomCells")).get(i)).getVisibility());
        done();
    }

    @Test public void peoplesButtonsFitInEveryLanguage() throws Exception {
        for (String lang : new String[]{"en-US", "de", "es", "fr", "it", "pt", "hi", "ar"}) {
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", lang).commit();
            for (boolean hidden : new boolean[]{false, true}) {
                open(play(people(true, Presence.WATCHING), null, null, null, List.of(), List.of(), false, false), true);
                if (hidden) RoomPlayUi.INSTANCE.show(new RoomPlay(people(true, Presence.WATCHING), null, null, null, List.of(), List.of(), false, true, false));
                layer().openPeople();
                idle(400);
                ViewGroup panel = (ViewGroup) ((ViewGroup) getField(layer(), "panelBox")).getChildAt(0);
                ViewGroup foot = (ViewGroup) panel.getChildAt(panel.getChildCount() - 1);
                int room = panel.getWidth() - panel.getPaddingLeft() - panel.getPaddingRight();
                for (int r = 0; r < foot.getChildCount(); r++) {
                    ViewGroup row = (ViewGroup) foot.getChildAt(r);
                    View last = row.getChildAt(row.getChildCount() - 1);
                    assertTrue(lang + ": row " + r + " fits", last.getRight() <= room);
                    for (int i = 0; i < row.getChildCount(); i++) {
                        TextView pill = (TextView) row.getChildAt(i);
                        assertEquals(lang + ": " + pill.getText() + " is whole", 1, pill.getLayout().getLineCount());
                        assertEquals(lang + ": " + pill.getText() + " is whole", 0, pill.getLayout().getEllipsisCount(0));
                    }
                }
                done();
            }
        }
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
    }

    // ---------------------------------------------------------------- the look-only demo

    @Test public void theDemoRoomRunsItsScriptAndLeaves() throws Exception {
        animations(false);
        RoomPlayUi.INSTANCE.setActions(null);
        RoomPlayDemo.INSTANCE.begin(RuntimeEnvironment.getApplication(), true);
        assertTrue("you host the first one", RoomPlayUi.INSTANCE.getState().getCanSeek());
        open(RoomPlayUi.INSTANCE.getState(), false);
        idle(2_100);
        assertNotNull("a friend's line comes up", find(root, "This part gets me every time"));
        idle(21_000);
        assertNotNull("the wait card counts down", find(root, "Continuing in 10 seconds."));
        idle(2_000);
        assertNotNull(find(root, "Continuing in 8 seconds."));
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNull("Continue Without ends it", RoomPlayUi.INSTANCE.getState().getHold());
        idle(1_000);
        assertNull(find(root, "Continuing in 7 seconds."));
        press(KeyEvent.KEYCODE_BACK);
        assertTrue("Back leaves at once", RoomPlayUi.INSTANCE.getState().getAlone());
        idle(RoomPlayKt.NOTICE_MS + 100);
        assertNull("and the room goes", RoomPlayUi.INSTANCE.getState());
        assertNull(layer());
        host.finish();
    }

    // ---------------------------------------------------------------- P2: the wait

    @Test public void theWaitCard() throws Exception {
        Hold hold = new Hold(SAM_S, 7, 10, false);
        open(play(people(true, Presence.BUFFERING), null, null, hold, List.of(), List.of(), false, false), false);
        assertNotNull(find(root, "Continuing in 7 seconds."));
        shot("P2-hold-host");
        // The count runs on the same card.
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 6, 10, false), List.of(), List.of(), false, false));
        idle(50);
        assertNotNull(find(root, "Continuing in 6 seconds."));
        press(KeyEvent.KEYCODE_DPAD_LEFT); // nothing else moves under it
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("continueWithout"), calls);
        press(KeyEvent.KEYCODE_BACK);
        assertEquals(List.of("continueWithout", "askLeave"), calls);
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 6, 10, true), List.of(), List.of(), false, false));
        shot("P2-hold-paused");
        done();
        calls.clear();
        open(play(people(false, Presence.BUFFERING), null, null, hold, List.of(), List.of(), false, false), false);
        assertNotNull(find(root, "Maya can continue without Sam."));
        assertNull("no button for a guest", find(root, "Continue Without Sam"));
        shot("P2-hold-guest");
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("a guest's OK pauses, as Play/Pause does", List.of("pause"), calls);
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(), false, false));
        idle(400);
        assertNull("the card goes with the wait", find(root, "Waiting for Sam…"));
        done();
    }

    // ---------------------------------------------------------------- P3: reactions

    @Test public void reactPickerAndReactions() throws Exception {
        open(plain(false), false);
        controls(roomButton(0));
        ((View) roomButton(0)).performClick();
        idle(300);
        assertTrue("React opens on the first reaction", layer().getOpen());
        shot("P3-react-picker");
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("react 1"), calls);
        assertFalse(layer().getOpen());
        assertTrue("the remote is back on React", roomButton(0).isFocused());
        // Back closes it the same way.
        ((View) roomButton(0)).performClick();
        idle(100);
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getOpen());
        assertTrue(roomButton(0).isFocused());
        done();
        // With animations off a reaction is simply up for its 1.2 seconds (the rig's looper also runs a started animation to its
        // end in one idle, so this is the way to catch one on screen here).
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(),
            List.of(new Reaction(1, SAM_S, 2), new Reaction(2, PRIYA_S, 1)), false, false));
        idle(300);
        assertNotNull("a reaction shows who sent it", find(root, "Sam"));
        shotNow("P3-react-shown");
        idle(1500);
        assertNull("gone after 1.2 seconds", find(root, "Sam"));
        animations(true);
        done();
    }

    // ---------------------------------------------------------------- P4: chat

    private static List<ChatLine> lines(int n) {
        Object[][] all = {{MAYA_HOST, "wait, what?"}, {SAM_S, "no way"}, {PRIYA_S, "That was the best scene in the whole movie, I can’t even"},
            {SAM_S, "here we go 🍿"}, {PRIYA_S, "lights off!"}, {MAYA_HOST, "did you see that??"}};
        List<ChatLine> out = new ArrayList<>();
        if (n == 6) { // the burst: six lines, the newest four up
            Object[][] burst = {{SAM_S, "here we go 🍿"}, {PRIYA_S, "lights off!"}, {MAYA_HOST, "wait, what?"}, {SAM_S, "no way"},
                {PRIYA_S, "That was the best scene in the whole movie, I can’t even"}, {MAYA_HOST, "again!!"}};
            for (int i = 0; i < 6; i++) out.add(new ChatLine(i + 1, (Seat) burst[i][0], (String) burst[i][1]));
        } else for (int i = 0; i < n; i++) out.add(new ChatLine(i + 1, (Seat) all[3 + i][0], (String) all[3 + i][1]));
        return out;
    }

    @Test public void chatLines() throws Exception {
        for (String subs : new String[]{"", "-subs"}) for (int n : new int[]{1, 3, 6}) {
            open(plain(false), false);
            if (!subs.isEmpty()) captions();
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, lines(n), List.of(), false, false));
            shot("P4-chat-A-" + (n == 6 ? "burst" : String.valueOf(n)) + subs);
            if (n == 6) {
                assertNull("only the newest four", find(root, "lights off!"));
                assertNotNull(find(root, "again!!"));
                idle(6000);
                assertNull("each goes after six seconds", find(root, "again!!"));
            }
            done();
        }
        // Your own line stays on your phone; nothing shows while the controls are up or Hide Chat is on.
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(new ChatLine(1, ALEX_YOU, "mine")), List.of(), false, false));
        idle(300);
        assertNull(find(root, "mine"));
        controls(button("playPause"));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(new ChatLine(2, SAM_S, "while the controls are up")), List.of(), false, false));
        idle(300);
        assertNull(find(root, "while the controls are up"));
        done();
    }

    @Test public void chatMenu() throws Exception {
        for (boolean paired : new boolean[]{false, true}) {
            open(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(), false, paired), false);
            controls(roomButton(1));
            roomButton(1).performClick();
            idle(300);
            assertNotNull(find(root, paired ? "Type on your phone." : "Pair your phone to type messages."));
            shot(paired ? "P4-chat-menu-paired" : "P4-chat-menu");
            pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
            pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
            assertEquals(List.of("hideChat true"), calls);
            assertTrue("the remote is back on Chat", roomButton(1).isFocused());
            calls.clear();
            done();
        }
    }

    // ---------------------------------------------------------------- P7: People

    @Test public void people() throws Exception {
        open(plain(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertFalse("the controls make way", (Boolean) getField(player, "shown"));
        assertEquals("the host's opens on Sam", "p-sam", root.findFocus().getTag());
        shot("P7-people-host");
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("openPerson Sam"), calls);
        // A change in someone's TV is bound in place: the remote stays on Sam.
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.RECONNECTING), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("p-sam", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("the last row goes down to Hide Reactions", "rx", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("then to End Room", "end", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("openPerson Sam", "askEnd"), calls);
        playing[0] = false; // paused, so the controls stay up to be looked at
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getOpen());
        assertTrue("Back puts the remote on People", roomButton(2).isFocused());
        done();
        open(plain(false), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertEquals("p-maya", root.findFocus().getTag());
        assertNull("no Invite or End Room for a guest", find(root, "End Room"));
        shot("P7-people-guest");
        done();
    }
}
