package dev.alder;

import android.app.Application;
import android.app.Dialog;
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

    private static final int MAYA = 0xFFD2692B, SAM = 0xFF3D76D6, PRIYA = 0xFF2E9A62, JORDAN = 0xFF8B5FD1, ALEX = 0xFFCE4C76;
    private static long DURATION = 169 * 60_000L, AT = (71 * 60 + 3) * 1000L; // 1:11:03 of 2:49:00 (14-long-film moves them)
    private static long BUFFERED = -1; // where the buffer reaches (-1: where it plays)
    private static boolean TRAILER = false, LIVE = false; // the next player opened is a trailer's; its stream is live
    private static boolean TEXT = false; // a subtitle track is on: the player measures where its cues reach
    private final List<String> calls = new ArrayList<>();
    private final boolean[] playing = {true};
    private FakeDecoder decoder;
    private PlayerActivity player;
    private Host host;
    private View root;

    @Before public void setup() {
        DURATION = 169 * 60_000L; AT = (71 * 60 + 3) * 1000L; BUFFERED = -1; TRAILER = false; LIVE = false; TEXT = false;
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        RoomPlayUi.INSTANCE.setActions(new Recorder());
    }

    @After public void close() {
        Screen.textWiden = 1f;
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
        public void pairYes() { calls.add("pairYes"); }
        public void pairCancel() { calls.add("pairCancel"); }
        public void disconnectPhone() { calls.add("disconnectPhone"); }
        public void mute(Seat seat, boolean on) { calls.add("mute " + seat.getName() + " " + on); }
        public void remove(Seat seat) { calls.add("remove " + seat.getName()); }
        public void leave() { calls.add("leave"); }
        public void continueAlone() { calls.add("continueAlone"); }
        public void endRoom() { calls.add("endRoom"); }
        public void recapClosed() { calls.add("recapClosed"); }
    }

    // ---------------------------------------------------------------- fixture

    private static Seat seat(String name, boolean host, boolean you) {
        int color = name.equals("Maya") ? MAYA : name.equals("Sam") || name.equals("Robin") ? SAM : name.equals("Priya") ? PRIYA : name.equals("Jordan") ? JORDAN : ALEX;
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

    /** The room with the 3b parts: who muted, pairing, the host away, this TV's link, Room Closed. */
    private static RoomPlay with(List<Viewer> v, RoomNotice notice, boolean phone, java.util.Set<String> muted, Pairing pairing,
                                 HostAway away, Link link, boolean closed) {
        return new RoomPlay(v, null, notice, null, List.of(), List.of(), false, false, phone, muted, pairing, away, link, closed);
    }

    private static final Presence W = Presence.WATCHING;

    private static RoomPlay plain(boolean hostView) { return play(people(hostView, Presence.WATCHING), null, null, null, List.of(), List.of(), false, false); }

    /** [plain], with the room's code as the server sends it to the host. */
    private static RoomPlay coded(boolean hostView) {
        return new RoomPlay(people(hostView, Presence.WATCHING), null, null, null, List.of(), List.of(), false, false, false,
            java.util.Set.of(), null, null, null, false, true, false, false, hostView ? "5163" : "");
    }

    // ---------------------------------------------------------------- the rig: the real player's controls over the picture

    private static final class FakeDecoder {
        CueGroup currentCues = CueGroup.EMPTY_TIME_ZERO;
    }

    // Capture this decoder so a later open() cannot change an earlier player's cues.
    private ExoPlayer fakePlayer(FakeDecoder source) {
        return (ExoPlayer) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{ExoPlayer.class}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "getDuration": return DURATION;
                case "getCurrentPosition": case "getContentPosition": return AT;
                case "getBufferedPosition": return BUFFERED >= 0 ? BUFFERED : AT;
                case "getPlayWhenReady": case "isPlaying": return playing[0];
                case "isCurrentMediaItemSeekable": return true;
                case "isCurrentMediaItemLive": return LIVE;
                case "getPlaybackState": return 3;
                case "getPlaybackSuppressionReason": return 0;
                case "getCurrentTracks": return !TEXT ? Tracks.EMPTY : new Tracks(List.of(new Tracks.Group(new androidx.media3.common.TrackGroup(
                    new androidx.media3.common.Format.Builder().setSampleMimeType(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP).build()),
                    false, new int[]{androidx.media3.common.C.FORMAT_HANDLED}, new boolean[]{true})));
                case "getCurrentCues": return source.currentCues;
                case "getPlaybackParameters": return PlaybackParameters.DEFAULT;
                case "getTrackSelectionParameters": return androidx.media3.common.TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT;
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

    private Intent demoLaunch; // the look-only demo: the intent the next player is made from, as the demo's countdown launched it

    /** The player in [state] (null: playing alone), the picture under it, paused or not; laid out on the 1920 x 1080 screen. */
    private void open(RoomPlay state, boolean paused) {
        RoomPlayUi.INSTANCE.show(state);
        playing[0] = !paused;
        player = Robolectric.buildActivity(PlayerActivity.class, new Intent().putExtra("type", "movie").putExtra("id", "tt0816692")
            .putExtra("videoId", "tt0816692").putExtra("name", "Interstellar").putExtra("isTrailer", TRAILER)).get();
        if (demoLaunch != null) { RoomPlayDemo.INSTANCE.start(player, demoLaunch, null); demoLaunch = null; } // as its onCreate asks
        decoder = new FakeDecoder();
        setField(player, "player", fakePlayer(decoder));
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
        screen.addView((View) getField(player, "loading"), new FrameLayout.LayoutParams(-1, -1)); // the room's layer goes over it
        screen.addView((View) getField(player, "skip"), new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        setField(player, "screen", screen);
        if (!((List<?>) getField(player, "roomButtons")).isEmpty()) callInstanceMethod(player, "buildRoom");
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
    private View roomButton(int i) { return (View) ((List<?>) getField(player, "roomButtons")).get(i); }

    /** Subtitles on: they can reach [top] px (from the player's own placing, here the reference's band). */
    private void captionTop(Integer top) {
        setField(layer(), "captionTop", (kotlin.jvm.functions.Function0<Integer>) () -> top);
    }

    /** Subtitles on: the layer is told where they reach (the mock's band, y 874, less the gap), and a caption is drawn there. */
    private TextView captions() {
        captionTop(832);
        TextView line = new TextView(player);
        line.setText("We have to leave before the window closes.");
        line.setTextSize(23);
        line.setTextColor(Screen.TEXT);
        line.setTypeface(((TextView) getField(player, "elapsed")).getTypeface());
        line.setShadowLayer(4, 2, 2, 0xFF000000);
        line.setIncludeFontPadding(false);
        ((ViewGroup) getField(player, "screen")).addView(line, 2, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM) {{ bottomMargin = 96; }});
        line.setGravity(Gravity.CENTER_HORIZONTAL);
        return line;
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

    /** Only the press of [code] to the player: its release would go on to the rig's empty window. */
    private void down(int code) {
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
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

    /** How many discs the faces in [v]'s words draw (a "+N" counts as one). */
    private static int faceCount(View v) {
        CharSequence t = ((TextView) v).getText();
        FaceSpan[] spans = ((android.text.Spanned) t).getSpans(0, t.length(), FaceSpan.class);
        assertEquals("one face stack", 1, spans.length);
        return (Integer) getField(spans[0], "count");
    }

    private View find(View v, String exact) {
        if (v instanceof TextView && exact.equals(((TextView) v).getText().toString()) && v.isShown()) return v;
        if (v instanceof DrainButton && exact.contentEquals(String.valueOf(v.getContentDescription())) && v.isShown()) return v;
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

    /** The card the room has up (slice 2's room card or person menu, or the phone card), or null. */
    private Dialog card() { return getField(layer(), "card"); }

    /** OK on [words] in the card (its row or its button). */
    private void clickInCard(String words) {
        View v = find(card().getWindow().getDecorView(), words);
        assertNotNull(words, v);
        while (!v.isClickable() && v.getParent() instanceof View) v = (View) v.getParent();
        v.performClick();
        idle(50);
    }

    /** As [shot], with the card over the dimmed picture as its window draws it (60% dim, centred, a menu at its own width). */
    private void shotCard(String name) throws Exception { shotOver(name, card()); }

    /** The screen, and [dialog] (if up) centred over it as its window puts it. */
    private void shotOver(String name, Dialog dialog) throws Exception {
        idle(700);
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        root.draw(c);
        if (dialog != null && dialog.isShowing()) {
            root.dispatchWindowFocusChanged(false); // as on the TV: the card's window has the remote
            root.draw(c);
            root.dispatchWindowFocusChanged(true);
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
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    /** The player's Exit and Audio & Subtitles, recorded instead of closing the player or opening its menu. */
    private void recordPlayer() {
        setField(layer(), "exitPlayer", (kotlin.jvm.functions.Function0<kotlin.Unit>) () -> { calls.add("exitPlayer"); return kotlin.Unit.INSTANCE; });
        setField(layer(), "openAudio", (kotlin.jvm.functions.Function0<kotlin.Unit>) () -> { calls.add("openAudio"); return kotlin.Unit.INSTANCE; });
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
        assertNotNull(find(root, "Watch Party · 4"));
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
        shot("P1-controls-guest");
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        down(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
        assertTrue("Fast Forward brings the timeline alone", (Boolean) getField(player, "barOnly"));
        down(KeyEvent.KEYCODE_DPAD_RIGHT);
        idle(700);
        assertFalse("no seek", calls.contains("seekTo"));
        assertTrue("Right brings the timeline up", (Boolean) getField(player, "shown"));
        assertTrue("with no buttons", (Boolean) getField(player, "barOnly"));
        assertFalse("and no focus on Pause", button("playPause").isFocused());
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
        recordPlayer();
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull(find(root, "Leave Room?"));
        assertNotNull(find(root, "Everyone else can keep watching."));
        assertTrue("Stay starts on the remote", find(root, "Stay").isFocused());
        assertTrue(calls.isEmpty());
        assertFalse(player.isFinishing());
        press(KeyEvent.KEYCODE_BACK);
        assertNull("Back is Stay", find(root, "Leave Room?"));
        assertTrue(calls.isEmpty());
        press(KeyEvent.KEYCODE_BACK);
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Exit leaves the room and closes the player", List.of("leave", "exitPlayer"), calls);
        done();
    }

    @Test public void notices() throws Exception {
        Object[][] scenes = {
            {"P1-paused-by", play(people(false, Presence.WATCHING), new Pause(SAM_S, AT), null, null, List.of(), List.of(), false, false), true},
            {"P2-playing", play(people(false, Presence.WATCHING), null, new RoomNotice(1, NoticeKind.PLAYING, SAM_S, null), null, List.of(), List.of(), false, false), false},
            {"P2-stale-seek", play(people(true, Presence.WATCHING), null, new RoomNotice(2, NoticeKind.STALE_SEEK, null, null), null, List.of(), List.of(), false, false), false},
            {"P2-catching", play(people(false, Presence.CATCHING_UP), null, new RoomNotice(3, NoticeKind.CATCHING_UP, SAM_S, (70 * 60 + 40) * 1000L), null, List.of(), List.of(), false, false), false},
            {"P2-buffering-no-hold", play(people(false, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false), false},
            {"P2-peer-reconnecting", play(people(false, Presence.RECONNECTING), null, new RoomNotice(5, NoticeKind.RECONNECTING, SAM_S, null), null, List.of(), List.of(), false, false), false},
            {"P1-solo", play(List.of(), null, new RoomNotice(6, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false), false},
        };
        animations(false);
        for (Object[] s : scenes) {
            open((RoomPlay) s[1], (Boolean) s[2]);
            if (s[0].equals("P2-buffering-no-hold")) { // owner 2026-12-17: the wait alert says it; no pill in the middle
                assertEquals("no middle pill while someone is buffering", View.GONE, ((View) getField(layer(), "waitRow")).getVisibility());
            }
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
        assertNotNull(find(root, "Moved Here"));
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
        assertTrue(((List<?>) getField(player, "roomButtons")).isEmpty());
        host.finish();
    }

    // ---------------------------------------------------------------- fix 1

    /** Hide Chat gives the subtitles the full width back; reaction lines still show (Hide Reactions is their own) and keep clear. */
    @Test public void chatAndReactionsKeepClearOfTheSubtitlesWhereverTheyAre() throws Exception {
        animations(false);
        open(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(), true, false), false);
        View chat = getField(layer(), "chatBox");
        captionTop(700); // High, or a larger size: the stack sits above them
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null,
            List.of(new ChatLine(1, SAM_S, "Look at that.")), List.of(new Reaction(2, PRIYA_S, 1)), true, false));
        idle(50);
        assertEquals("24 px over where they reach", 1080 - 700 + 8, floorOf());
        assertEquals(View.VISIBLE, chat.getVisibility());
        assertEquals("the reaction line alone, above them", 1, ((ViewGroup) chat).getChildCount());
        assertNotNull(find(root, "Priya"));
        // A new cue placed high (or by the file), with no room event: what is up moves off it at once.
        captionTop(300);
        layer().subtitlesMoved(); // what the player's onCues and placeCaptions call
        idle(50);
        assertEquals("chat hides rather than cover them (Q22)", View.INVISIBLE, chat.getVisibility());
        assertNull("and the reaction line goes", find(root, "Priya"));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null,
            List.of(new ChatLine(1, SAM_S, "Look at that."), new ChatLine(3, SAM_S, "Again!")), List.of(new Reaction(2, PRIYA_S, 1), new Reaction(4, PRIYA_S, 2)), true, false));
        idle(50);
        assertEquals(View.INVISIBLE, chat.getVisibility());
        assertNull("no new reaction over them either", find(root, "Priya"));
        done();
    }

    @Test public void peopleLeavesTheLowerCaptionBandClearAsCuesChange() throws Exception {
        animations(false);
        open(plain(true), true);
        captionTop(832);
        layer().openPeople();
        idle(50);
        View panel = ((ViewGroup)getField(layer(),"panelBox")).getChildAt(0);
        assertEquals("flush with the faces' corner: top", 52, panel.getTop());
        assertEquals("and right", 1868, panel.getRight());
        assertEquals("four people hug their rows, clear of the band", 52 + 184 + 4 * 88, panel.getBottom(), 2);
        captionTop(560);
        layer().subtitlesMoved();
        idle(50);
        assertEquals("cut at the band: the rows scroll", 560, panel.getBottom());
        captionTop(null);
        layer().subtitlesMoved();
        idle(50);
        assertEquals("back to its rows' height", 52 + 184 + 4 * 88, panel.getBottom(), 2);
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

    /** The room's pause for a buffering friend is not a viewer's: no shade and no controls, so the host's OK is Continue Without.
     *  (A real room pauses before the layer hears of the hold: RoomKeysTest checks the player reads that from the room's state.) */
    @Test public void theHoldsOwnPauseLeavesThePictureAndTheRemoteToTheAlert() throws Exception {
        {
            String style = "wait";
            calls.clear();
            open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
            RoomPlayUi.INSTANCE.show(waiting(true, false, 10, false)); // the wait, then the pause it brings (as the demo does)
            playing[0] = false;
            callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, false), ClassParameter.from(int.class, 1));
            idle(400);
            assertFalse(style + ": no controls over the picture", (Boolean) getField(player, "shown"));
            assertEquals(style + ": no paused shade", View.GONE, ((View) getField(player, "pausedShade")).getVisibility());
            View pill = getField(layer(), "waitPill");
            assertTrue(style + ": Continue Without has the remote", pill.isFocused());
            pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
            assertEquals("OK is Continue Without", List.of("continueWithout"), calls);
            // A viewer's own pause, with no wait, still brings the shade and the controls.
            RoomPlayUi.INSTANCE.show(plain(true));
            idle(400);
            callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, true), ClassParameter.from(int.class, 1));
            callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, false), ClassParameter.from(int.class, 1));
            idle(50);
            assertTrue((Boolean) getField(player, "shown"));
            assertEquals(View.VISIBLE, ((View) getField(player, "pausedShade")).getVisibility());
            done();
        }
    }

    /** A wait that ends in a pause leaves the movie paused as the wait had it, so the player hears of no new pause: the
     *  paused shade and the controls must still come, or the picture stands frozen with no Play button. */
    @Test public void aWaitThatEndsPausedBringsThePausedShadeAndTheControls() throws Exception {
        open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
        RoomPlayUi.INSTANCE.show(waiting(true, false, 10, false));
        playing[0] = false;
        callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, false), ClassParameter.from(int.class, 1));
        RoomPlayUi.INSTANCE.show(waiting(true, false, 9, false));
        idle(400);
        assertFalse((Boolean) getField(player, "shown"));
        assertEquals(View.GONE, ((View) getField(player, "pausedShade")).getVisibility());
        RoomPlayUi.INSTANCE.show(waiting(true, false, 9, true)); // the host paused during the wait
        idle(400);
        assertEquals(View.VISIBLE, ((View) getField(player, "pausedShade")).getVisibility());
        assertTrue("Play is there to press", (Boolean) getField(player, "shown"));
        done();
        // A wait that ends in the movie playing on brings neither, even before the movie has started again.
        open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
        RoomPlayUi.INSTANCE.show(waiting(true, false, 10, false));
        playing[0] = false;
        callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, false), ClassParameter.from(int.class, 1));
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, List.of(), List.of(), false, false));
        idle(400);
        assertFalse((Boolean) getField(player, "shown"));
        assertEquals(View.GONE, ((View) getField(player, "pausedShade")).getVisibility());
        done();
    }

    /** Fill and remote across a wait's changes: a rebuild mid-second, a second OK after the press, an early end, a handover. */
    @Test public void theWaitAlertKeepsItsFillAndRemoteThroughChanges() throws Exception {
        open(waiting(true, false, 6, false), false);
        idle(400);
        setField(layer(), "waitAt", android.os.SystemClock.uptimeMillis());
        idle(800);
        float before = waitGone();
        RoomPlayUi.INSTANCE.show(waiting(true, true, 6, false)); // Sam starts buffering 0.8 s into the second
        idle(16);
        assertTrue("a rebuild mid-second does not step the fill back", waitGone() >= before);
        DrainButton pill = getField(layer(), "waitPill");
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("continueWithout"), calls);
        RoomPlayUi.INSTANCE.show(waiting(true, true, 5, false)); // the room has not answered yet: the next count
        idle(50);
        assertTrue("pressed, it keeps the remote", pill.isFocused());
        long t = android.os.SystemClock.uptimeMillis();
        assertEquals(Boolean.FALSE, layer().key(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0), false));
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("a second OK does nothing: no pause, no second Continue Without", List.of("continueWithout"), calls);
        // The wait ends early: the fill holds where it was while the alert fades, not full.
        RoomPlayUi.INSTANCE.show(play(List.of(new Viewer(W_MAYA_YOU, W), new Viewer(W_SAM, W), new Viewer(W_JORDAN, W),
            new Viewer(W_PRIYA, Presence.CATCHING_UP)), null, null, null, List.of(), List.of(), false, false));
        assertFalse("the fill stops", pill.getRunning());
        assertTrue("and stays short of full", waitGone() <= 0.6f);
        done();
        // The host hands over mid-wait: the same row, in place, without the button.
        open(waiting(true, false, 6, false), false);
        idle(400);
        ViewGroup row = getField(layer(), "waitRow");
        assertEquals(2, row.getChildCount());
        RoomPlayUi.INSTANCE.show(waiting(false, false, 5, false));
        idle(400);
        assertEquals(View.VISIBLE, row.getVisibility());
        assertEquals("only the words now", 1, row.getChildCount());
        assertEquals("no second entrance", 1f, row.getAlpha(), 0f);
        assertNull("no button for a guest", getField(layer(), "waitPill"));
        done();
    }

    @Test public void theWaitAlertLeavesThePlayerItsKeys() throws Exception {
        open(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 7, 10, false), List.of(), List.of(), false, false), false);
        RoomPlayLayer layer = layer();
        View pill = getField(layer, "waitPill");
        assertTrue("the host's Continue Without has the remote", pill.isFocused());
        assertFalse("nothing is over the picture", layer.getOpen());
        assertFalse("the controls and Skip Intro can come", (Boolean) callInstanceMethod(player, "panelUp", ClassParameter.from(boolean.class, true)));
        assertNull("volume as ever", layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP), false));
        assertNull("Left is the player's", layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT), false));
        assertNull("Back is the player's (Leave Room?)", layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK), false));
        long at = getField(layer, "waitFocusAt");
        assertEquals("an OK that went down before the button came does not press it", Boolean.TRUE,
            layer.key(new KeyEvent(at - 1, at - 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0), false));
        assertEquals(Boolean.TRUE, layer.key(new KeyEvent(at - 1, at, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0), false));
        assertEquals("a new OK goes to it", Boolean.FALSE,
            layer.key(new KeyEvent(at + 1, at + 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0), false));
        controls(button("playPause"));
        assertTrue("the controls come over it", button("playPause").isFocused());
        assertTrue("it stays drawn", pill.isShown());
        assertFalse("but the remote can't land on it", pill.isFocusable());
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        assertTrue("the controls gone, it has the remote again", pill.isFocused());
        assertFalse("and the host's OK did not pause", calls.contains("pause"));
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("continueWithout"), calls);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("pressed once", List.of("continueWithout"), calls);
        done();
    }

    @Test public void continueAloneGivesBackTheOrdinaryRow() throws Exception {
        open(plain(true), false);
        View stream = getField(player, "streamPill");
        assertEquals("the room plays one file", View.GONE, stream.getVisibility());
        RoomPlayUi.INSTANCE.show(play(List.of(), null, new RoomNotice(9, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("Change Source is back", View.VISIBLE, stream.getVisibility());
        for (int i = 0; i < 3; i++) assertEquals(View.GONE, roomButton(i).getVisibility());
        assertEquals("Info walks on to it", stream.getId(), button("infoButton").getNextFocusRightId());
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

    private RoomPlay hostWithCode(List<Viewer> v) {
        return new RoomPlay(v, null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null,
            null, null, false, true, false, false, "5163");
    }

    @Test public void peoplesHeadingIsOneLineAndTheCodeStaysWhole() throws Exception {
        animations(false);
        List<Viewer> four = List.of(new Viewer(MAYA_HOST_YOU, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W));
        for (String lang : new String[]{"en-US", "de", "es", "fr", "it", "pt", "hi", "ar"}) {
            for (float scale : new float[]{1f, 1.3f}) { // the TV's Largest font
                RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", lang).commit();
                RuntimeEnvironment.setFontScale(scale);
                open(hostWithCode(four), false);
                layer().openPeople();
                idle(400);
                ViewGroup panel = (ViewGroup) ((ViewGroup) getField(layer(), "panelBox")).getChildAt(0);
                TextView title = getField(panel, "title");
                ViewGroup code = getField(panel, "code");
                String at = lang + " " + scale + ": ";
                assertEquals(at + "the heading never wraps", 1, title.getLayout().getLineCount());
                for (int i = 0; i < code.getChildCount(); i++) {
                    TextView t = (TextView) code.getChildAt(i);
                    assertEquals(at + t.getText() + " whole", 1, t.getLayout().getLineCount());
                    assertEquals(at + t.getText() + " whole", 0, t.getLayout().getEllipsisCount(0));
                    assertTrue(at + t.getText() + " not squeezed", t.getWidth() >= (int) Math.ceil(t.getPaint().measureText(t.getText().toString())));
                }
                assertTrue(at + "inside the panel", code.getRight() <= panel.getWidth() - panel.getPaddingRight());
                done();
            }
        }
        RuntimeEnvironment.setFontScale(1f);
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        // Short of room, the title gives way first: "…", and the code as it was.
        open(hostWithCode(four), false);
        layer().openPeople();
        idle(400);
        ViewGroup panel = (ViewGroup) ((ViewGroup) getField(layer(), "panelBox")).getChildAt(0);
        TextView title = getField(panel, "title");
        ViewGroup code = getField(panel, "code");
        int codeWidth = code.getWidth(), height = panel.getHeight();
        title.setText("Participants de la soirée (4)");
        idle(50);
        assertEquals(1, title.getLayout().getLineCount());
        assertTrue("the title ends in …", title.getLayout().getEllipsisCount(0) > 0);
        assertEquals("the code keeps its width", codeWidth, code.getWidth());
        assertEquals("the panel keeps its height", height, panel.getHeight());
        done();
    }

    @Test public void theCornerStackHidesWhilePeopleIsOpen() throws Exception {
        animations(false);
        List<Viewer> v = List.of(new Viewer(MAYA_HOST_YOU, W), new Viewer(SAM_S, W), new Viewer(seat("Ava", false, false), Presence.BUFFERING, 0L));
        open(hostWithCode(v), false);
        View stack = getField(layer(), "stackBox");
        assertEquals("the faces and Ava's note in the corner", View.VISIBLE, stack.getVisibility());
        layer().openPeople();
        idle(400);
        assertEquals("no ghost under the panel", View.INVISIBLE, stack.getVisibility());
        RoomPlayUi.INSTANCE.show(hostWithCode(List.of(v.get(0), v.get(1), new Viewer(seat("Ava", false, false), Presence.RECONNECTING, 0L))));
        idle(50);
        assertEquals("a room change keeps it hidden", View.INVISIBLE, stack.getVisibility());
        assertTrue(layer().back());
        idle(50);
        assertEquals("back on close", View.VISIBLE, stack.getVisibility());
        done();
    }

    // ---------------------------------------------------------------- idle faces: Ash

    private RoomFace cornerFace(int i) { return (RoomFace) ((ViewGroup) getField(layer(), "faces")).getChildAt(i); }

    private int disc(int i) { return ((android.graphics.Paint) getField(cornerFace(i), "disc")).getColor(); }

    /** Lit: today's look. Ash: the seat colour's grey, (77r + 150g + 29b) >> 8, and the face at half opacity. */
    private void assertLit(String who, int i, int color) {
        assertEquals(who + " lit", 0f, cornerFace(i).getCalm(), 0f);
        assertEquals(who + " lit", 1f, cornerFace(i).getAlpha(), 0f);
        assertEquals(who + " in colour", color, disc(i));
    }

    private void assertAsh(String who, int i, int grey) {
        assertEquals(who + " at rest", 1f, cornerFace(i).getCalm(), 0f);
        assertEquals(who + " half see-through", 0.5f, cornerFace(i).getAlpha(), 0f);
        assertEquals(who + " grey", grey, disc(i));
    }

    private static final int MAYA_ASH = 0xFF818181, SAM_ASH = 0xFF6F6F6F, PRIYA_ASH = 0xFF737373, JORDAN_ASH = 0xFF797979;

    @Test public void idleFacesGoAshAndABufferingFaceStaysLit() throws Exception {
        animations(false);
        open(play(people(true, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false), false);
        View stack = getField(layer(), "stackBox");
        assertLit("Maya, on first showing", 0, MAYA);
        assertLit("Priya, on first showing", 2, PRIYA);
        idle(2_700); // NOTICE_MS
        assertAsh("Maya", 0, MAYA_ASH);
        assertLit("Sam, buffering", 1, SAM);
        assertEquals("his ring still turns", Ring.CHECKING, cornerFace(1).getRing());
        assertAsh("Priya", 2, PRIYA_ASH);
        assertAsh("Jordan", 3, JORDAN_ASH);
        assertEquals("the stack itself is never dimmed", 1f, stack.getAlpha(), 0f);
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.RECONNECTING), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("Sam away", Ring.AWAY, cornerFace(1).getRing());
        assertEquals("away keeps its own look", 1f, cornerFace(1).getAlpha(), 0f);
        assertAsh("Priya, while Sam is away", 2, PRIYA_ASH);
        RoomPlayUi.INSTANCE.show(plain(true));
        idle(50);
        assertAsh("Sam, back", 1, SAM_ASH);
        done();
    }

    @Test public void theFacesWakeWithTheControlsAJoinAndTheirPillButNotChat() throws Exception {
        animations(false);
        open(plain(true), false);
        idle(2_700);
        assertAsh("Maya", 0, MAYA_ASH);
        controls(button("playPause"));
        for (int i = 0; i < 4; i++) assertEquals("all lit with the controls", 0f, cornerFace(i).getCalm(), 0f);
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(50);
        assertAsh("Maya, controls gone", 0, MAYA_ASH);
        // A chat line or a reaction: nothing in the corner.
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, List.of(new ChatLine(1, SAM_S, "Look at that.")),
            List.of(new Reaction(2, PRIYA_S, 1)), false, false));
        idle(50);
        for (int i = 0; i < 4; i++) assertEquals("chat wakes no face", 1f, cornerFace(i).getCalm(), 0f);
        // Paused by Sam: only Sam, while the pill is up.
        RoomPlayUi.INSTANCE.show(play(people(true, W), new Pause(SAM_S, AT), null, null, List.of(), List.of(), false, false));
        idle(50);
        assertLit("Sam, named by the pill", 1, SAM);
        assertAsh("Maya", 0, MAYA_ASH);
        RoomPlayUi.INSTANCE.show(plain(true));
        idle(50);
        assertAsh("Sam, after play", 1, SAM_ASH);
        // Ana joins: everyone for NOTICE_MS, then rest.
        List<Viewer> five = new ArrayList<>(people(true, W));
        five.add(new Viewer(seat("Ana", false, false), W));
        RoomPlayUi.INSTANCE.show(play(five, null, null, null, List.of(), List.of(), false, false));
        idle(50);
        for (int i = 0; i < 5; i++) assertEquals("all lit on a join", 0f, cornerFace(i).getCalm(), 0f);
        idle(2_700);
        for (int i = 0; i < 5; i++) assertEquals("rest again", 1f, cornerFace(i).getCalm(), 0f);
        done();
    }

    @Test public void theAshFadeIsOneAnimatorThatStopsAtRest() throws Exception {
        animations(true);
        open(plain(true), false);
        android.animation.ValueAnimator calmer = getField(layer(), "calmer");
        assertEquals(Screen.IDLE_MS, calmer.getDuration());
        assertSame(Screen.Companion.getEASE_OUT(), calmer.getInterpolator());
        List<Float> seen = new ArrayList<>();
        RoomFace maya = cornerFace(0);
        calmer.addUpdateListener(a -> seen.add(maya.getCalm()));
        idle(2_600 + 1_000); // the rig's looper may run the whole fade in one go: its frames are recorded instead
        assertTrue("faded through in-between steps: " + seen, seen.stream().anyMatch(c -> c > 0f && c < 1f));
        assertAsh("Maya", 0, MAYA_ASH);
        assertFalse("nothing runs at rest", calmer.isRunning());
        done();
    }

    private int[] drawOrder() {
        ViewGroup f = getField(layer(), "faces");
        int[] o = new int[f.getChildCount()];
        for (int i = 0; i < o.length; i++) o[i] = callInstanceMethod(f, "getChildDrawingOrder",
            ClassParameter.from(int.class, o.length), ClassParameter.from(int.class, i));
        return o;
    }

    @Test public void aLitFaceDrawsAboveItsAshNeighbours() throws Exception {
        animations(false);
        open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
        assertArrayEquals("all lit: today's order", new int[]{0, 1, 2, 3}, drawOrder());
        idle(2_700);
        assertArrayEquals("all ash: today's order", new int[]{0, 1, 2, 3}, drawOrder());
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertArrayEquals("Sam, lit, over Priya's rim", new int[]{0, 2, 3, 1}, drawOrder());
        assertEquals("the layout keeps its order", 1, ((ViewGroup) getField(layer(), "faces")).indexOfChild(cornerFace(1)));
        assertTrue("and its place", cornerFace(1).getLeft() < cornerFace(2).getLeft());
        done();
    }

    @Test public void aTimedPillLightsWhoItNamesInTheSamePass() throws Exception {
        animations(false);
        open(play(people(true, W), new Pause(SAM_S, AT), null, null, List.of(), List.of(), false, false), false);
        idle(2_700);
        assertLit("Sam, paused by", 1, SAM);
        // "Moved to 1:02" by Priya covers the pause: Priya lit, Sam back to ash, in that same render.
        RoomPlayUi.INSTANCE.show(play(people(true, W), new Pause(SAM_S, AT), new RoomNotice(7, NoticeKind.MOVED, PRIYA_S, AT), null,
            List.of(), List.of(), false, false));
        assertLit("Priya, named by the timed pill", 2, PRIYA);
        assertAsh("Sam, under it", 1, SAM_ASH);
        assertAsh("Maya", 0, MAYA_ASH);
        idle(2_700); // NOTICE_MS: the pause's pill is back
        assertAsh("Priya, pill gone", 2, PRIYA_ASH);
        assertLit("Sam, paused by again", 1, SAM);
        done();
    }

    @Test public void aWaitTheLinkPillAndALeaveLightEveryFace() throws Exception {
        animations(false);
        open(plain(true), false);
        idle(2_700);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, new Hold(SAM_S, 8, 10, false), List.of(), List.of(), false, false));
        idle(50);
        for (int i = 0; i < 4; i++) assertEquals("all lit while the room waits", 0f, cornerFace(i).getCalm(), 0f);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, new Hold(SAM_S, 8, 10, true), List.of(), List.of(), false, false));
        idle(50);
        for (int i = 0; i < 4; i++) assertEquals("a paused wait wakes nothing", 1f, cornerFace(i).getCalm(), 0f);
        RoomPlayUi.INSTANCE.show(with(people(true, W), null, false, java.util.Set.of(), null, null, Link.LOST, false));
        idle(50);
        for (int i = 0; i < 4; i++) assertEquals("all lit with this TV's link pill", 0f, cornerFace(i).getCalm(), 0f);
        RoomPlayUi.INSTANCE.show(plain(true));
        idle(50);
        for (int i = 0; i < 4; i++) assertEquals("rest after", 1f, cornerFace(i).getCalm(), 0f);
        RoomPlayUi.INSTANCE.show(play(people(true, W).subList(0, 3), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        for (int i = 0; i < 3; i++) assertEquals("all lit when Jordan leaves", 0f, cornerFace(i).getCalm(), 0f);
        idle(2_700);
        for (int i = 0; i < 3; i++) assertEquals("rest again", 1f, cornerFace(i).getCalm(), 0f);
        done();
    }

    @Test public void oneFaceWakesAloneEvenMidFade() throws Exception {
        animations(true);
        open(plain(true), false);
        android.animation.ValueAnimator calmer = getField(layer(), "calmer");
        RoomFace sam = cornerFace(1);
        float[] from = {-1f};
        // Half-way through the fade to rest, Sam starts buffering: he turns back from where he is, the others carry on.
        calmer.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                if (from[0] >= 0f || sam.getCalm() <= 0f || sam.getCalm() >= 1f) return;
                a.removeUpdateListener(this);
                from[0] = sam.getCalm();
                RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false));
            }
        });
        idle(2_600 + 1_000);
        assertTrue("caught mid-fade: " + from[0], from[0] > 0f && from[0] < 1f);
        assertEquals("Sam turns back from where he was", from[0], sam.getCalmFrom(), 0f);
        assertLit("Sam, buffering", 1, SAM);
        assertAsh("Maya", 0, MAYA_ASH);
        assertAsh("Priya", 2, PRIYA_ASH);
        assertFalse("nothing runs at rest", calmer.isRunning());
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, List.of(), List.of(), false, false));
        idle(1_000);
        assertAsh("Sam, back", 1, SAM_ASH);
        done();
    }

    /** The design's frames (fd/frames, a-*), in the mock's order and colours (Maya, Sam green, Jordan, Priya blue): idle, Paused
     *  by Sam, Priya buffering, controls up; and a lit face in the middle (Sam buffering, Sam away, Priya buffering 3rd). Saved with -PvoiceFrames. */
    @Test public void ashFrames() throws Exception {
        animations(false);
        Seat sam = new Seat("sam", "Sam", PRIYA, SeatStatus.READY, false, false, null);
        Seat priya = new Seat("priya", "Priya", SAM, SeatStatus.READY, false, false, null);
        java.util.function.BiFunction<Presence, Presence, List<Viewer>> mock = (s1, p1) ->
            List.of(new Viewer(MAYA_HOST, W), new Viewer(sam, s1), new Viewer(JORDAN_S, W), new Viewer(priya, p1));
        open(play(mock.apply(W, W), null, null, null, List.of(), List.of(), false, false), false);
        idle(2_700);
        shot("ash-idle");
        RoomPlayUi.INSTANCE.show(play(mock.apply(W, W), new Pause(sam, AT), null, null, List.of(), List.of(), false, false));
        shot("ash-active");
        RoomPlayUi.INSTANCE.show(play(mock.apply(W, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false));
        shot("ash-buffer");
        RoomPlayUi.INSTANCE.show(play(mock.apply(Presence.BUFFERING, W), null, null, null, List.of(), List.of(), false, false));
        shot("ash-buffer-mid");
        RoomPlayUi.INSTANCE.show(play(List.of(new Viewer(MAYA_HOST, W), new Viewer(sam, W), new Viewer(priya, Presence.BUFFERING),
            new Viewer(JORDAN_S, W)), null, null, null, List.of(), List.of(), false, false));
        shot("ash-buffer-p3");
        RoomPlayUi.INSTANCE.show(play(mock.apply(Presence.RECONNECTING, W), null, null, null, List.of(), List.of(), false, false));
        shot("ash-away-mid");
        RoomPlayUi.INSTANCE.show(play(mock.apply(W, W), null, null, null, List.of(), List.of(), false, false));
        controls(button("playPause"));
        shot("ash-controls");
        done();
    }

    // ---------------------------------------------------------------- the corner faces: Cut behind (owner 2026-12-18)

    /** The faces-overlap sheet's room: Maya, Sam (green, Reconnecting), Jordan, Priya (blue). */
    private static List<Viewer> cutRoom() {
        Seat sam = new Seat("sam", "Sam", PRIYA, SeatStatus.READY, false, false, null);
        Seat priya = new Seat("priya", "Priya", SAM, SeatStatus.READY, false, false, null);
        return List.of(new Viewer(MAYA_HOST, W), new Viewer(sam, Presence.RECONNECTING), new Viewer(JORDAN_S, W), new Viewer(priya, W));
    }

    /** The picture under the player: a flat colour, or a still. */
    private void backdrop(android.graphics.drawable.Drawable d) {
        ((ImageView) ((ViewGroup) getField(player, "screen")).getChildAt(1)).setImageDrawable(d);
        idle(50);
    }

    private Bitmap frame() {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        root.draw(c);
        return b;
    }

    /** The same unchanged screen drawn again: 0 at rest; over the controls' top shade (a gradient) up to 2 levels at the circles'
     *  edges. Measured once per picture. */
    private int redrawNoise(String scene, Bitmap b) {
        int noise = 0;
        for (int k = 0; k < 4; k++) { Bitmap again = frame(); for (int y = 0; y < 200; y++) for (int x = 1600; x < 1920; x++) noise = Math.max(noise, levels(again.getPixel(x, y), b.getPixel(x, y))); }
        assertTrue(scene + ": redraw noise " + noise, noise <= 2);
        return noise;
    }

    /** The sheet's measure. Where face [top] lies over its neighbour [under], the lens is [top]'s plain disc: every pixel of
     *  [top] on that side to 24 px from its centre, and 1 px clear of the cut's soft edge, is as it is with [under] not drawn at all, within the
     *  [noise] of a redraw. The controls' top shade makes the picture a gradient, so the face is checked against itself in place,
     *  not against another spot. */
    private void assertLens(String scene, Bitmap b, int noise, int top, int under) {
        cornerFace(under).setVisibility(View.INVISIBLE); // the same layout and cuts, with nothing under [top]
        Bitmap alone = frame();
        cornerFace(under).setVisibility(View.VISIBLE);
        int[] at = at(cornerFace(top));
        int w = cornerFace(top).getWidth();
        float cx = at[0] + w / 2f, cy = at[1] + w / 2f;
        float r = Math.min(24f, cut(top, under) - 1f);
        int side = under < top ? -1 : 1, checked = 0, seen = 0;
        for (int y = at[1]; y < at[1] + w; y++) for (int x = at[0] - w; x < at[0] + 2 * w; x++) {
            float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
            int was = alone.getPixel(x, y), is = b.getPixel(x, y);
            if (dx * side > 0 && dx * dx + dy * dy <= r * r) {
                checked++;
                assertTrue(scene + ": the overlap is the plain disc at " + x + "," + y + ": " + Integer.toHexString(was) + " vs "
                    + Integer.toHexString(is), levels(was, is) <= noise);
            } else if (levels(was, is) > 2) seen++;
        }
        assertTrue(scene + ": the lens was checked", checked > 800);
        assertTrue(scene + ": and the face under it is drawn beside it", seen > 100);
    }

    /** The largest seam excess seen, for the report. */
    private int seamMost = Integer.MIN_VALUE;

    /** How far [top] cuts into [under]: its rim's edge less half a pixel (24.5 px), or an away face's whole circle (26 px). */
    private float cut(int top, int under) {
        float[] cuts = getField(cornerFace(under), "holeAt");
        return under < top ? cuts[4] : cuts[2];
    }

    /** The seam, where [top]'s rim meets the cut in [under]: their two anti-aliased edges. Beyond the cut [under] is meant to
     *  show, so the seam is not compared with the plain disc; a hairline of the picture would instead let more of it through
     *  than on either side. So how much of the picture shows on each seam pixel (the same frame on [bright] less on [dark]) is
     *  at most what shows 2 px inside or 2 px outside the cut, on the same line from [top]'s centre, plus [SEAM] levels. (An away
     *  face has no rim: its cut leaves the picture between its dashed ring and the face behind, by design, so it has no seam.)
     *  Cut at the rim's edge itself, 25 px, this was 17 levels; half a pixel in, 4. */
    private void assertSeam(String scene, Bitmap bright, Bitmap dark, int top, int under) {
        if (cornerFace(top).getRing() == Ring.AWAY) return;
        int[] at = at(cornerFace(top));
        int w = cornerFace(top).getWidth();
        float rc = cut(top, under);
        assertTrue(scene + ": cut", rc > 0f);
        float cx = at[0] + w / 2f, cy = at[1] + w / 2f;
        int side = under < top ? -1 : 1, checked = 0;
        for (int y = at[1] - 1; y < at[1] + w + 1; y++) for (int x = at[0] - w; x < at[0] + 2 * w; x++) {
            float dx = x + 0.5f - cx, dy = y + 0.5f - cy, d = (float) Math.sqrt(dx * dx + dy * dy);
            if (dx * side < 4 || Math.abs(d - rc) > 0.75f) continue; // the lens's side, clear of where the two faces' edges cross
            int in = shows(bright, dark, cx + dx * (rc - 2) / d, cy + dy * (rc - 2) / d);
            int out = shows(bright, dark, cx + dx * (rc + 2) / d, cy + dy * (rc + 2) / d);
            int excess = shows(bright, dark, x + 0.5f, y + 0.5f) - Math.max(in, out);
            seamMost = Math.max(seamMost, excess);
            checked++;
            assertTrue(scene + ": no hairline of the picture on the seam at " + x + "," + y + ": " + excess + " levels more than beside it",
                excess <= SEAM);
        }
        assertTrue(scene + ": the seam was checked", checked > 20);
    }

    /** How much of the picture shows at a point: the most one channel differs between the bright and the dark frame. */
    private static int shows(Bitmap bright, Bitmap dark, float x, float y) {
        return levels(bright.getPixel((int) x, (int) y), dark.getPixel((int) x, (int) y));
    }

    /** How many levels more of the picture a seam pixel may let through than the faces on either side of it. */
    private static final int SEAM = 6;

    /** The largest difference of one colour channel between two pixels. */
    private static int levels(int a, int b) {
        int most = 0;
        for (int sh = 0; sh < 32; sh += 8) most = Math.max(most, Math.abs((a >> sh & 255) - (b >> sh & 255)));
        return most;
    }

    @Test public void cornerFacesOverlapInThePlainColourOfTheFaceOnTop() throws Exception {
        animations(false);
        open(play(cutRoom(), null, null, null, List.of(), List.of(), false, false), false);
        idle(2_700); // NOTICE_MS: at rest; Sam (away) is lit, so drawn over his ash neighbours
        assertArrayEquals("Sam on top", new int[]{0, 2, 3, 1}, drawOrder());
        lenses("at rest", new int[][]{{1, 0}, {1, 2}, {3, 2}});
        controls(button("playPause"));
        assertArrayEquals("all lit: layout order", new int[]{0, 1, 2, 3}, drawOrder());
        lenses("controls up", new int[][]{{1, 0}, {2, 1}, {3, 2}});
        System.out.println("faces seam: at most " + seamMost + " levels more of the picture than beside it");
        done();
    }

    /** Each {top, under} pair's lens on the bright and the dark flat picture, and its seam from the two. */
    private void lenses(String when, int[][] pairs) {
        Bitmap[] by = new Bitmap[2];
        int[] bgs = {0xFFF0F0F0, 0xFF141414};
        for (int k = 0; k < 2; k++) {
            backdrop(new android.graphics.drawable.ColorDrawable(bgs[k]));
            Bitmap b = by[k] = frame();
            String s = when + " on " + Integer.toHexString(bgs[k]);
            int noise = redrawNoise(s, b);
            for (int[] p : pairs) assertLens(s + ", face " + p[0] + " over " + p[1], b, noise, p[0], p[1]);
        }
        for (int[] p : pairs) assertSeam(when + ", face " + p[0] + " over " + p[1], by[0], by[1], p[0], p[1]);
    }

    /** A face is cut only by the faces drawn over it, made again only when that changes: Sam back from away is ash again and
     *  under Jordan; a face that leaves takes its cut with it. */
    @Test public void theCutsFollowTheDrawOrder() throws Exception {
        animations(false);
        open(play(cutRoom(), null, null, null, List.of(), List.of(), false, false), false);
        idle(2_700);
        float[] maya = getField(cornerFace(0), "holeAt"), sam = getField(cornerFace(1), "holeAt"), jordan = getField(cornerFace(2), "holeAt");
        int w = cornerFace(0).getWidth(), step = cornerFace(1).getLeft() - cornerFace(0).getLeft();
        assertEquals("20 dp apart", 40, step);
        assertArrayEquals("Maya: Sam's whole circle (no rim)", new float[]{w, 0, 0, step, w / 2f}, maya, 0f);
        assertArrayEquals("Sam: on top, uncut", new float[]{w, -step, 0, step, 0}, sam, 0f);
        assertArrayEquals("Jordan: Sam's circle and Priya's rim", new float[]{w, -step, w / 2f, step, w / 2f - 1.5f}, jordan, 0f);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, List.of(), List.of(), false, false)); // all back, at rest
        idle(50);
        assertArrayEquals("Maya: Sam's rim", new float[]{w, 0, 0, step, w / 2f - 1.5f}, maya, 0f);
        assertArrayEquals("Sam: under Priya's rim", new float[]{w, -step, 0, step, w / 2f - 1.5f}, sam, 0f);
        RoomPlayUi.INSTANCE.show(play(people(true, W).subList(0, 3), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertArrayEquals("the last face is uncut", new float[]{w, -step, 0, 0, 0}, getField(cornerFace(2), "holeAt"), 0f);
        done();
    }

    /** Each face of [n] cut only by its right neighbour's rim: the stack all ash or all lit (the layout's order). */
    private void assertRowCuts(String when, int n) {
        assertArrayEquals(when + ": the layout's order", java.util.stream.IntStream.range(0, n).toArray(), drawOrder());
        int w = cornerFace(0).getWidth(), step = cornerFace(1).getLeft() - cornerFace(0).getLeft();
        for (int i = 0; i < n; i++) assertArrayEquals(when + ": face " + i + " cut by its right neighbour's rim",
            new float[]{w, i > 0 ? -step : 0, 0, i < n - 1 ? step : 0, i < n - 1 ? w / 2f - 1.5f : 0}, getField(cornerFace(i), "holeAt"), 0f);
    }

    /** With animations on: a fade ends exactly on rest (1.0), so no face stays lit; a face's draw order and its cuts change
     *  together as its calm crosses 1.0 (0.5 and 0.999 are lit, 1.0 is ash); and a join and a leave mid-fade leave every cut right. */
    @Test public void theCutsChangeWithTheOrderMidFade() throws Exception {
        animations(true);
        open(plain(true), false);
        android.animation.ValueAnimator calmer = getField(layer(), "calmer");
        RoomFace maya = cornerFace(0);
        boolean[] joined = {false}, left = {false};
        // Half-way through the first fade to rest, Ana joins.
        calmer.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                if (maya.getCalm() <= 0f || maya.getCalm() >= 1f) return;
                a.removeUpdateListener(this);
                joined[0] = calmer.isRunning();
                List<Viewer> five = new ArrayList<>(people(true, W));
                five.add(new Viewer(seat("Ana", false, false), W));
                RoomPlayUi.INSTANCE.show(play(five, null, null, null, List.of(), List.of(), false, false));
            }
        });
        idle(2_600 + 1_000);
        assertTrue("Ana joined mid-fade", joined[0]);
        for (int i = 0; i < 5; i++) assertEquals("lit on the join, exactly", 0f, cornerFace(i).getCalm(), 0f);
        assertRowCuts("after the join", 5);
        // Half-way through the fade back to rest, Ana leaves.
        calmer.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                if (maya.getCalm() <= 0f || maya.getCalm() >= 1f) return;
                a.removeUpdateListener(this);
                left[0] = calmer.isRunning();
                RoomPlayUi.INSTANCE.show(plain(true));
            }
        });
        idle(2_600 + 1_000);
        assertTrue("Ana left mid-fade", left[0]);
        idle(2_600 + 1_000);
        assertFalse("nothing runs at rest", calmer.isRunning());
        for (int i = 0; i < 4; i++) assertEquals("the fade lands exactly on rest", 1f, cornerFace(i).getCalm(), 0f);
        assertRowCuts("at rest after the leave", 4);
        // One face's calm by hand: its order and its cuts change together, at 1.0 and not before.
        int w = maya.getWidth(), step = cornerFace(1).getLeft() - maya.getLeft();
        float rim = w / 2f - 1.5f;
        RoomFace sam = cornerFace(1);
        float[] samCut = getField(sam, "holeAt"), priyaCut = getField(cornerFace(2), "holeAt");
        for (float c : new float[]{0.5f, 0.999f}) {
            sam.setCalm(c);
            assertArrayEquals("Sam at " + c + ": lit, on top", new int[]{0, 2, 3, 1}, drawOrder());
            assertArrayEquals("Sam at " + c + ": uncut", new float[]{w, -step, 0, step, 0}, samCut, 0f);
            assertArrayEquals("Sam at " + c + ": Priya cut by his rim", new float[]{w, -step, rim, step, rim}, priyaCut, 0f);
        }
        sam.setCalm(1f);
        assertRowCuts("Sam at 1.0: ash again", 4);
        done();
    }

    /** Not a check: it only writes frames (asserts nothing). Design gate step 3: the four reference frames of the faces-overlap sheet (frames/option-1-*), from the build, over its
     *  stills (-PvoiceArt=<the sheet's src>), and over its flat measure colours. Saved with -PvoiceFrames. */
    @Test public void cutFrames() throws Exception {
        animations(false);
        open(play(cutRoom(), null, null, null, List.of(), List.of(), false, false), false);
        idle(2_700);
        for (int pass = 0; pass < 2; pass++) {
            String when = pass == 0 ? "rest" : "controls";
            if (pass == 1) controls(button("playPause"));
            for (String look : new String[]{"bright", "dark"}) {
                Bitmap still = art("still-" + look + ".jpg");
                if (still != null) { backdrop(new android.graphics.drawable.BitmapDrawable(player.getResources(), still)); shotNow("option-1-" + when + "-" + look); }
                backdrop(new android.graphics.drawable.ColorDrawable(look.equals("bright") ? 0xFFF0F0F0 : 0xFF141414));
                shotNow("flat-" + when + "-" + look);
            }
        }
        done();
    }

    // ---------------------------------------------------------------- the look-only demo

    @Test public void theDemoRoomRunsItsScriptAndLeaves() throws Exception {
        animations(false);
        RoomPlayUi.INSTANCE.setActions(null);
        RoomPlayDemo.INSTANCE.setLobbyHost(true); RoomPlayDemo.INSTANCE.setOpening("t"); // as the lobby demo's countdown opens it, the host
        demoLaunch = new Intent().putExtra("demoRoom", "t");
        open(null, false);
        assertTrue("you host the first one", RoomPlayUi.INSTANCE.getState().getCanSeek());
        assertTrue(RoomPlayDemo.INSTANCE.owns(player));
        recordPlayer();
        idle(2_100);
        assertNotNull("a friend's line comes up", find(root, "This part gets me every time"));
        idle(10_000);
        assertNotNull("the host's preferred track is missing here", card());
        clickInCard("Keep Current");
        assertNull(card());
        idle(11_000);
        assertNotNull("the wait alert is up", find(root, "Waiting for \uFFFC"));
        idle(2_000);
        assertTrue("its Continue Without has the remote", ((View) getField(layer(), "waitPill")).isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNull("Continue Without ends it", RoomPlayUi.INSTANCE.getState().getHold());
        idle(1_000);
        assertNull(find(root, "Waiting for \uFFFC"));
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull("Back asks first", find(root, "Leave Room?"));
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("Continue Alone leaves the room", RoomPlayUi.INSTANCE.getState().getAlone());
        idle(RoomPlayKt.NOTICE_MS + 100);
        assertNull("and the room goes", RoomPlayUi.INSTANCE.getState());
        assertNull(layer());
        host.finish();
    }

    /** Review SHOULD 2, at the player's own gate (buildControls and the room layer): a second player made while the demo
     *  room is up in another one (Switch to 1080p makes the new player before the old one is gone) is an ordinary player. */
    @Test public void aSecondPlayerBesideTheDemoRoomsHasNoDockAndNoLayer() throws Exception {
        animations(false);
        RoomPlayUi.INSTANCE.setActions(null);
        Application first = RuntimeEnvironment.getApplication(); // stands for the first player's screen
        RoomPlayDemo.INSTANCE.setLobbyHost(true); RoomPlayDemo.INSTANCE.setOpening("t");
        RoomPlayDemo.INSTANCE.start(first, new Intent().putExtra("demoRoom", "t"), null);
        assertNotNull("the room is up", RoomPlayUi.INSTANCE.getState());
        open(RoomPlayUi.INSTANCE.getState(), false); // a player from a title-page intent, the room's state still up
        assertFalse(RoomPlayDemo.INSTANCE.owns(player));
        assertTrue("no React, Chat or People", ((List<?>) getField(player, "roomButtons")).isEmpty());
        assertNull("no room layer", layer());
        RoomPlayDemo.INSTANCE.stop(player); // its closing leaves the room to the first
        assertNotNull(RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.stop(first);
        assertNull(RoomPlayUi.INSTANCE.getState());
        host.finish();
    }

    // ---------------------------------------------------------------- P2: the wait

    // The design's room (waitcard frames3): Maya hosts with Sam, Jordan and Priya; Priya buffers, Sam too for "two".
    private static final Seat W_MAYA_YOU = new Seat("maya", "Maya", MAYA, SeatStatus.READY, true, true, null),
        W_MAYA = new Seat("maya", "Maya", MAYA, SeatStatus.READY, true, false, null),
        W_SAM = new Seat("sam", "Sam", PRIYA, SeatStatus.READY, false, false, null),
        W_JORDAN = new Seat("jordan", "Jordan", JORDAN, SeatStatus.READY, false, false, null),
        W_JORDAN_YOU = new Seat("jordan", "Jordan", JORDAN, SeatStatus.READY, false, true, null),
        W_PRIYA = new Seat("priya", "Priya", SAM, SeatStatus.READY, false, false, null);

    private static RoomPlay waiting(boolean hostView, boolean samToo, int seconds, boolean paused) {
        return play(List.of(new Viewer(hostView ? W_MAYA_YOU : W_MAYA, W), new Viewer(W_SAM, samToo ? Presence.BUFFERING : W),
            new Viewer(hostView ? W_JORDAN : W_JORDAN_YOU, W), new Viewer(W_PRIYA, Presence.BUFFERING)),
            null, null, new Hold(W_PRIYA, seconds, 10, paused), List.of(), List.of(), false, false);
    }

    private static final Seat W_ANA = new Seat("ana", "Ana", ALEX, SeatStatus.READY, false, false, null),
        W_LEO = new Seat("leo", "Leo", MAYA, SeatStatus.READY, false, false, null),
        W_BART = new Seat("bart", "Bartholomew-Maximilian", SAM, SeatStatus.READY, false, false, null);

    /** The design's wait scenes: Maya hosts (this TV in [hostView], else Jordan's); [waited] buffer, the first held for; [extra] in
     *  the room too. */
    private static RoomPlay waitFor(boolean hostView, List<Seat> waited, List<Seat> extra, boolean paused, RoomNotice notice, HostAway away) {
        List<Viewer> v = new ArrayList<>(List.of(new Viewer(hostView ? W_MAYA_YOU : W_MAYA, W)));
        for (Seat x : List.of(W_SAM, hostView ? W_JORDAN : W_JORDAN_YOU, W_PRIYA)) v.add(new Viewer(x, waited.contains(x) ? Presence.BUFFERING : W));
        for (Seat x : extra) v.add(new Viewer(x, waited.contains(x) ? Presence.BUFFERING : W));
        return new RoomPlay(v, paused ? new Pause(W_SAM, AT) : null, notice, new Hold(waited.get(0), 6, 10, paused), List.of(), List.of(),
            false, false, false, java.util.Set.of(), null, away, null, false);
    }

    private float waitGone() { return (Float) callInstanceMethod(layer(), "waitGone"); }

    /** The scene with the pill [gone] filled, as the design's frames draw it. */
    private void waitShot(String name, float gone) throws Exception {
        idle(400);
        // The whole seconds left, and how far into the current one: 4% is 10 s left, 0.4 s into it (a rounded 10 s would be 0%).
        float left = 10 * (1 - gone);
        int seconds = (int) Math.ceil(left - 1e-4);
        setField(layer(), "waitSeconds", seconds);
        setField(layer(), "waitAt", android.os.SystemClock.uptimeMillis() - Math.round((seconds - left) * 1000));
        shotNow(name);
    }

    private int[] at(View v) { int[] at = new int[2]; v.getLocationInWindow(at); return at; }

    /** The top centre's one statement pill (it holds the paddings; its content is the child that fades). */
    private ViewGroup statement() { return (ViewGroup) ((ViewGroup) getField(layer(), "waitRow")).getChildAt(0); }

    /** Rounds 6 and 8: the statement pill at the top centre, 80 px tall, and the host's Continue Without beside it, Skip Intro's
     *  button (68 px, centred on the pill), 32 px apart. A notice takes the one pill for its time; the button stays. */
    @Test public void theWaitAlert() throws Exception {
        open(play(List.of(new Viewer(W_MAYA_YOU, W), new Viewer(W_SAM, W), new Viewer(W_JORDAN, W), new Viewer(W_PRIYA, W)),
            null, null, null, List.of(), List.of(), false, false), false);
        waitShot("0-play", 0f);
        done();
        // C1: the host, one person.
        calls.clear();
        open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
        idle(400);
        ViewGroup row = getField(layer(), "waitRow");
        ViewGroup words = (ViewGroup) row.getChildAt(0);
        DrainButton pill = getField(layer(), "waitPill");
        assertEquals(1, faceCount(find(row, "Waiting for \uFFFC")));
        assertEquals("Continue Without", pill.getContentDescription());
        assertTrue("the host's button has the remote", pill.isFocused());
        assertEquals("the corner note goes while it shows", View.GONE, ((View) getField(layer(), "offNote")).getVisibility());
        assertEquals("80 px", 80, words.getHeight());
        assertEquals("Skip Intro's 68 px", 68, pill.getHeight());
        assertEquals("y 52", 52, at(words)[1]);
        assertEquals("centred on the pill: y 58", 58, at(pill)[1]);
        assertEquals("32 px apart", 32, at(pill)[0] - at(words)[0] - words.getWidth());
        assertEquals("the row centred on x 960", 960, at(words)[0] + (at(pill)[0] + pill.getWidth() - at(words)[0]) / 2f, 1f);
        assertEquals("17 dp before the words, 7 dp after the faces", 34, words.getPaddingStart());
        assertEquals(14, words.getPaddingEnd());
        assertEquals("16 dp each side of the label (292 px in the design; Android's bold is a little wider)",
            Math.ceil((Float) getField(pill, "labelWidth") + 64), pill.getWidth(), 0);
        assertEquals("one pill and the button: no second row", 2, row.getChildCount());
        waitShot("C1-host-one", 0.4f);
        // The fill: 4 of 10 seconds gone, then smooth on, never past the next second's mark while the room is late.
        setField(layer(), "waitSeconds", 6);
        setField(layer(), "waitAt", android.os.SystemClock.uptimeMillis());
        assertEquals(0.4f, waitGone(), 0.001f);
        idle(500);
        assertEquals(0.45f, waitGone(), 0.01f);
        idle(2_000);
        assertEquals("a late count holds at 50%", 0.5f, waitGone(), 0.001f);
        done();
        // A wait that comes in late starts the pill at its real share.
        open(waiting(true, false, 3, false), false);
        assertTrue("7 of 10 seconds gone, then on to the 8th's mark", waitGone() >= 0.7f && waitGone() <= 0.8f);
        done();
        // C2-C4: two, three, four or more (two faces and "+2").
        Object[][] host = {{"C2-host-two", List.of(W_PRIYA, W_SAM), List.of(), 2}, {"C3-host-three", List.of(W_PRIYA, W_SAM, W_JORDAN), List.of(), 3},
            {"C4-host-many", List.of(W_PRIYA, W_SAM, W_JORDAN, W_ANA), List.of(W_ANA, W_LEO), 3}};
        for (Object[] c : host) {
            @SuppressWarnings("unchecked") List<Seat> w = (List<Seat>) c[1];
            @SuppressWarnings("unchecked") List<Seat> x = (List<Seat>) c[2];
            open(waitFor(true, w, x, false, null, null), false);
            assertEquals((String) c[0], (int) (Integer) c[3], faceCount(find(root, "Waiting for \uFFFC")));
            waitShot((String) c[0], 0.4f);
            done();
        }
        // C5-C7: a guest, the words alone, centred; OK is the player's.
        Object[][] guest = {{"C5-guest-one", List.of(W_PRIYA), List.of()}, {"C6-guest-two", List.of(W_PRIYA, W_SAM), List.of()},
            {"C7-guest-many", List.of(W_PRIYA, W_SAM, W_ANA, W_LEO), List.of(W_ANA, W_LEO)}}; // four others: P, S and "+2"
        for (Object[] c : guest) {
            @SuppressWarnings("unchecked") List<Seat> w = (List<Seat>) c[1];
            @SuppressWarnings("unchecked") List<Seat> x = (List<Seat>) c[2];
            calls.clear();
            open(waitFor(false, w, x, false, null, null), false);
            idle(400);
            row = getField(layer(), "waitRow");
            assertNull("no button for a guest", getField(layer(), "waitPill"));
            assertEquals("the pill alone", 1, row.getChildCount());
            assertEquals("centred", 960, at(row)[0] + row.getWidth() / 2f, 1f);
            assertNull("the remote stays the player's", root.findFocus());
            waitShot((String) c[0], 0f);
            press(KeyEvent.KEYCODE_DPAD_CENTER);
            assertEquals("a guest's OK pauses, as Play/Pause does", List.of("pause"), calls);
            done();
        }
        // C8: paused mid-wait: no wait pill; "Paused by (S)" says to press Play; the corner chip says who is loading.
        open(waitFor(false, List.of(W_PRIYA), List.of(), true, null, null), false);
        idle(400);
        assertNotNull("the pause in the one pill", find(statement(), "Press Play to continue."));
        assertEquals(1, faceCount(find(statement(), "Paused by \uFFFC")));
        assertNull("no button", getField(layer(), "waitPill"));
        assertNotNull("the corner chip", find(root, "\uFFFC Buffering"));
        shotNow("C8-paused");
        // The wait ends: the time comes back.
        RoomPlayUi.INSTANCE.show(new RoomPlay(List.of(new Viewer(W_MAYA, W), new Viewer(W_SAM, W), new Viewer(W_JORDAN_YOU, W), new Viewer(W_PRIYA, W)),
            new Pause(W_SAM, AT)));
        idle(400);
        assertNull(find(root, "Press Play to continue."));
        done();
        // C9: this TV buffering: "Buffering" alone, 17 dp both sides, no button.
        open(play(List.of(new Viewer(W_MAYA_YOU, Presence.BUFFERING), new Viewer(W_SAM, W), new Viewer(W_JORDAN, W), new Viewer(W_PRIYA, W)),
            null, null, new Hold(W_MAYA_YOU, 6, 10, false), List.of(), List.of(), false, false), false);
        idle(400);
        words = statement();
        assertNotNull(find(words, "Buffering"));
        assertEquals(34, words.getPaddingStart());
        assertEquals(34, words.getPaddingEnd());
        assertNull(getField(layer(), "waitPill"));
        shotNow("C9-you");
        done();
        // C10, C11: the drain at 4% and 92%; C13: a long name changes nothing (a face has no length).
        open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
        waitShot("C10-drain-start", 0.04f);
        waitShot("C11-drain-late", 0.92f);
        done();
        open(new RoomPlay(List.of(new Viewer(W_MAYA_YOU, W), new Viewer(W_SAM, W), new Viewer(W_JORDAN, W), new Viewer(W_BART, Presence.BUFFERING)),
            null, null, new Hold(W_BART, 6, 10, false)), false);
        idle(400);
        words = (ViewGroup) ((ViewGroup) getField(layer(), "waitRow")).getChildAt(0);
        int one = words.getWidth();
        waitShot("C13-long-name", 0.4f);
        done();
        open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
        idle(400);
        assertEquals("the same width as Priya's", one, ((ViewGroup) getField(layer(), "waitRow")).getChildAt(0).getWidth());
        // C12: the controls up: the button at rest, not the remote's.
        controls(button("playPause"));
        pill = getField(layer(), "waitPill");
        assertFalse(pill.isFocusable());
        waitShot("C12-controls-open", 0.4f);
        done();
        // C17-C19: a notice during the wait takes the one pill for its time, the button staying beside it; then the wait's words
        // come back. No second row.
        RoomNotice moved = new RoomNotice(7, NoticeKind.MOVED, W_SAM, (72 * 60 + 40) * 1000L);
        open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
        idle(400);
        View before = statement();
        pill = getField(layer(), "waitPill");
        RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA), List.of(), false, moved, null));
        idle(400);
        assertSame("the same pill", before, statement());
        assertNotNull("its words now the notice's", find(statement(), "Moved to 1:12:40"));
        assertNull(find(root, "Waiting for \uFFFC"));
        assertSame("the button stays", pill, getField(layer(), "waitPill"));
        assertTrue("and keeps the remote", pill.isFocused());
        assertEquals("y 52", 52, at(statement())[1]);
        assertEquals(2, ((ViewGroup) getField(layer(), "waitRow")).getChildCount());
        waitShot("C17-host-one-moved", 0.4f);
        idle(2_600);
        assertNotNull("its time up, the wait's words come back", find(statement(), "Waiting for \uFFFC"));
        assertTrue(pill.isFocused());
        done();
        open(waitFor(false, List.of(W_PRIYA), List.of(), false, null, new HostAway(W_JORDAN, true, 25)), false);
        idle(400);
        assertEquals(1, faceCount(find(root, "\uFFFC Left")));
        assertNotNull("its own count", find(root, "New host in 25 seconds."));
        waitShot("C18-guest-left", 0f);
        done();
        open(waitFor(true, List.of(W_PRIYA, W_SAM, W_JORDAN), List.of(), false, null, null), false);
        RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA, W_SAM, W_JORDAN), List.of(), false, new RoomNotice(8, NoticeKind.HOST_BACK, W_JORDAN, null), null));
        idle(400);
        assertEquals(1, faceCount(find(root, "\uFFFC Is Back")));
        waitShot("C19-host-three-back", 0.4f);
        // The wait ends during the notice: the button goes, the notice stays in the pill for the rest of its time.
        RoomPlayUi.INSTANCE.show(new RoomPlay(List.of(new Viewer(W_MAYA_YOU, W), new Viewer(W_SAM, W), new Viewer(W_JORDAN, W), new Viewer(W_PRIYA, W)),
            null, new RoomNotice(8, NoticeKind.HOST_BACK, W_JORDAN, null)));
        idle(400);
        assertNull(getField(layer(), "waitPill"));
        assertEquals(1, ((ViewGroup) getField(layer(), "waitRow")).getChildCount());
        assertEquals(1, faceCount(find(statement(), "\uFFFC Is Back")));
        idle(2_600);
        assertEquals("then the row goes", View.GONE, ((View) getField(layer(), "waitRow")).getVisibility());
        done();
    }

    /** Round 8: one statement pill at the top centre. A new event changes its words in place: the old fade out, the pill takes
     *  the new width, the new fade in; the pill and the choices beside it are never rebuilt, so the remote stays put. */
    @Test public void theOnePillChangesItsWordsInPlace() throws Exception {
        animations(true);
        try {
            open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
            idle(400);
            ViewGroup pill = statement();
            View content = pill.getChildAt(0);
            DrainButton button = getField(layer(), "waitPill");
            int wide = pill.getWidth();
            assertTrue(button.isFocused());
            RoomNotice moved = new RoomNotice(7, NoticeKind.MOVED, W_SAM, (72 * 60 + 40) * 1000L);
            RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA), List.of(), false, moved, null));
            // First the old words fade: still the wait's, the new ones not yet in.
            assertTrue("fading out", (Boolean) getField(layer(), "swapping"));
            assertNotNull(find(pill, "Waiting for \uFFFC"));
            assertNull(find(pill, "Moved to 1:12:40"));
            assertEquals("the pill keeps its width while its words fade", wide, pill.getWidth());
            idle(600);
            assertFalse((Boolean) getField(layer(), "swapping"));
            assertSame("one pill", pill, statement());
            assertSame("its content view reused", content, pill.getChildAt(0));
            assertNotNull("then the new words", find(pill, "Moved to 1:12:40"));
            assertEquals("faded back in", 1f, content.getAlpha(), 0f);
            assertNotEquals("the new width", wide, pill.getWidth());
            assertEquals("never a second pill", 2, ((ViewGroup) getField(layer(), "waitRow")).getChildCount());
            assertSame("the button not rebuilt", button, getField(layer(), "waitPill"));
            assertTrue("the remote where it was", button.isFocused());
            idle(2_600);
            assertNotNull("the notice's time up: the wait again", find(pill, "Waiting for \uFFFC"));
            assertSame(pill, statement());
            done();
        } finally {
            animations(false);
        }
    }

    /** Review fixes (round 8): a second change during the 100 ms fade-out: the latest words come in, once. A change back to the
     *  words still fading out: they come back in place, not refilled (no blink). A count tick during a swap lands in the new words. */
    @Test public void aChangeMidSwapEndsOnTheLatestWords() throws Exception {
        animations(true);
        try {
            open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
            idle(400);
            ViewGroup pill = statement();
            ViewGroup content = (ViewGroup) pill.getChildAt(0);
            View words = find(pill, "Waiting for ￼");
            // Back to the words being faded: no refill.
            RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA, W_SAM), List.of(), false, null, null));
            assertTrue("fading out", (Boolean) getField(layer(), "swapping"));
            RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null));
            assertFalse("the fade-out stops", (Boolean) getField(layer(), "swapping"));
            idle(600);
            assertSame("the same words, never refilled", words, find(pill, "Waiting for ￼"));
            assertEquals(1f, content.getAlpha(), 0f);
            assertEquals("one face", 1, faceCount(words));
            // Two changes in one fade-out: the latest wins. Then a count tick mid-swap lands in it.
            RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA, W_SAM), List.of(), false, null, null));
            RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA), List.of(), false, null, new HostAway(W_SAM, true, 25)));
            assertTrue((Boolean) getField(layer(), "swapping"));
            RoomPlayUi.INSTANCE.show(waitFor(true, List.of(W_PRIYA), List.of(), false, null, new HostAway(W_SAM, true, 24)));
            idle(600);
            assertNull("the middle one never shows", find(pill, "Waiting for ￼"));
            assertNotNull("the latest: the host away", find(pill, "￼ Left"));
            assertNotNull("with the tick that came mid-swap", find(pill, "New host in 24 seconds."));
            assertEquals(1f, content.getAlpha(), 0f);
            done();
        } finally {
            animations(false);
        }
    }

    /** Review fix (round 8): a render that keeps the pill's words (a reaction press while "Paused by (S)" is up) makes nothing:
     *  the words with their faces are made only when they are drawn. */
    @Test public void aRenderWithTheSameWordsMakesNothing() throws Exception {
        animations(false);
        RoomPlay paused = waitFor(true, List.of(W_PRIYA), List.of(), true, null, null);
        open(paused, true);
        idle(50);
        Object said = getField(layer(), "said");
        assertNotNull(find(statement(), "Paused by \uFFFC"));
        for (int i = 1; i <= 5; i++) {
            RoomPlayUi.INSTANCE.show(new RoomPlay(paused.getViewers(), paused.getPausedBy(), null, paused.getHold(), List.of(),
                List.of(new Reaction(i, W_SAM, 1)), false, false, false, java.util.Set.of(), null, null, null, false));
            idle(10);
        }
        assertSame("the same content: nothing new made", said, getField(layer(), "said"));
        done();
    }

    /** Review fix (round 8): the wait ends and the row fades with its dead Continue Without; a pause comes before the fade ends.
     *  The row comes back with the pill alone, not the dead button beside it. */
    @Test public void aPillBackMidFadeLeavesNoDeadChoice() throws Exception {
        animations(true);
        try {
            RoomPlay waiting = waitFor(true, List.of(W_PRIYA), List.of(), false, null, null);
            open(waiting, false);
            idle(400);
            ViewGroup row = getField(layer(), "waitRow");
            assertEquals("the pill and Continue Without", 2, row.getChildCount());
            List<Viewer> v = waiting.getViewers();
            RoomPlayUi.INSTANCE.show(new RoomPlay(v, null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, null, false));
            assertEquals("fading out with it", 2, row.getChildCount());
            RoomPlayUi.INSTANCE.show(new RoomPlay(v, new Pause(W_SAM, AT), null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, null, false));
            idle(600);
            assertEquals(View.VISIBLE, row.getVisibility());
            assertEquals("the pill alone", 1, row.getChildCount());
            assertNotNull(find(row, "Paused by ￼"));
            done();
        } finally {
            animations(false);
        }
    }

    /** Review fix (round 8): "Reconnecting…" to "Couldn't Reconnect" with animations on: the same pill fades its words, the
     *  spinner goes with them, and Exit and Continue Alone come beside it with the remote. */
    @Test public void reconnectingTurnsToCouldntReconnectInPlace() throws Exception {
        animations(true);
        try {
            List<Viewer> me = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(ALEX_YOU, Presence.RECONNECTING));
            open(with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false), false);
            idle(400);
            ViewGroup row = getField(layer(), "waitRow"), pill = statement();
            View content = pill.getChildAt(0);
            RoomPlayUi.INSTANCE.show(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false));
            assertTrue("fading out", (Boolean) getField(layer(), "swapping"));
            assertNotNull("the old words while they fade", find(pill, "Reconnecting…"));
            idle(600);
            assertSame(pill, statement());
            assertSame(content, pill.getChildAt(0));
            assertNotNull(find(pill, "Couldn’t Reconnect"));
            assertEquals("no spinner", 1, ((ViewGroup) content).getChildCount());
            assertEquals(1f, content.getAlpha(), 0f);
            assertEquals("Exit and Continue Alone beside it", 3, row.getChildCount());
            assertTrue("the remote on Continue Alone", find(row, "Continue Alone").isFocused());
            done();
        } finally {
            animations(false);
        }
    }

    /** The owner's example: "(J) Left · New host in 25 seconds." counts down in place; Jordan back before it ends: the same pill
     *  says "(J) Is Back" at once, the count gone, no second pill. Or the count runs out: "Sam Is Now the Host" in it. */
    @Test public void theHostAwayPillCountsAndTurnsInPlace() throws Exception {
        animations(false);
        open(play(people(false, W), null, null, null, List.of(), List.of(), false, false), false);
        RoomPlayUi.INSTANCE.show(new RoomPlay(people(false, W), null, null, null, List.of(), List.of(), false, false, false,
            java.util.Set.of(), null, new HostAway(MAYA_HOST, true, 25), null, false));
        idle(50);
        ViewGroup pill = statement();
        assertEquals(1, faceCount(find(pill, "\uFFFC Left")));
        TextView count = (TextView) find(pill, "New host in 25 seconds.");
        assertNotNull(count);
        RoomPlayUi.INSTANCE.show(new RoomPlay(people(false, W), null, null, null, List.of(), List.of(), false, false, false,
            java.util.Set.of(), null, new HostAway(MAYA_HOST, true, 24), null, false));
        idle(50);
        assertSame("the count changes in place", count, find(pill, "New host in 24 seconds."));
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, new RoomNotice(30, NoticeKind.HOST_BACK, MAYA_HOST, null), null, List.of(), List.of(), false, false));
        idle(50);
        assertSame("the same pill", pill, statement());
        assertEquals(1, faceCount(find(pill, "\uFFFC Is Back")));
        assertNull("the count gone", find(root, "New host in 24 seconds."));
        assertEquals(1, ((ViewGroup) getField(layer(), "waitRow")).getChildCount());
        done();
        open(new RoomPlay(people(false, W), null, null, null, List.of(), List.of(), false, false, false,
            java.util.Set.of(), null, new HostAway(MAYA_HOST, true, 1), null, false), false);
        pill = statement();
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, new RoomNotice(31, NoticeKind.NEW_HOST, SAM_S, null), null, List.of(), List.of(), false, false));
        idle(50);
        assertSame(pill, statement());
        assertNotNull(find(pill, "Sam Is Now the Host"));
        assertNull(find(root, "New host in 1 second."));
        done();
    }

    // ---------------------------------------------------------------- P3: the dock, the React tray, reactions in the chat

    /** The design's room: Maya hosts with Sam, Priya and Jordan; this TV is Maya's (the host's) or Jordan's (a guest's). [six]: Alex
     *  and Robin too. */
    private static List<Viewer> room(boolean hostView, boolean six) {
        List<Viewer> v = new ArrayList<>(List.of(new Viewer(seat("Maya", true, hostView), W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W),
            new Viewer(seat("Jordan", false, !hostView), W)));
        if (six) { v.add(new Viewer(seat("Alex", false, false), W)); v.add(new Viewer(seat("Robin", false, false), W)); }
        return v;
    }

    private static RoomPlay roomPlay(boolean hostView, boolean six, Hold hold, List<ChatLine> chat, List<Reaction> reactions) {
        return play(room(hostView, six), null, null, hold, chat, reactions, false, false);
    }

    /** A key through the window to the focused view (its own key listener first), as the remote's. */
    private void keyFocused(int code) {
        host.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        host.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        idle(50);
    }


    private View tile(int i) { return ((View[]) getField(layer(), "tiles"))[i]; }

    private ViewGroup chatBox() { return getField(layer(), "chatBox"); }
    /** The chat's floor: how far over the bottom its window ends, less the 12 px it reaches under the words for their shadows. */
    private int floorOf() { return ((FrameLayout.LayoutParams) ((View) getField(layer(), "chatWindow")).getLayoutParams()).bottomMargin + 12; }

    /** The reaction lines up now, oldest first. */
    private List<?> rx() { return getField(layer(), "rx"); }

    private ReactionRun run(int i) { return getField(rx().get(i), "run"); }

    @Test public void theDockWalksLeftAndRightAndUpToTheTimelineOrTheTray() throws Exception {
        // A guest: Pause, Audio & Subtitles, Info, React, Chat, People; the host's chip between, never focusable; no timeline.
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        controls(button("playPause"));
        List<View> pills = getField(player, "dockPills");
        View chip = getField(player, "hostChip");
        assertEquals(View.VISIBLE, chip.getVisibility());
        assertFalse(chip.isFocusable());
        assertNotNull("the host's name and tag", find(chip, "Maya"));
        assertNotNull(find(chip, "Host"));
        View pause = button("playPause");
        String[] order = {"playPause", "audioButton", "infoButton"};
        View at = pause;
        for (int i = 1; i < 3; i++) { at = root.findViewById(at.getNextFocusRightId()); assertSame(button(order[i]), at); }
        for (int i = 0; i < 3; i++) { at = root.findViewById(at.getNextFocusRightId()); assertSame(roomButton(i), at); }
        assertEquals("stops at People", at.getId(), at.getNextFocusRightId());
        assertEquals("stops at Pause", pause.getId(), pause.getNextFocusLeftId());
        assertFalse("no dot on a guest's timeline", (Boolean) getField(button("bar"), "dot"));
        // Every word pure white and "Host" small grey (design choice E) (Ends at is the player's own: endsAtIsThePlayersOwnInARoom).
        for (String f : new String[]{"elapsed", "length"})
            assertEquals(f, HomeStyle.WHITE, ((TextView) getField(player, f)).getCurrentTextColor());
        for (View p : pills) if (p != pause) assertEquals(HomeStyle.WHITE, ((TextView) p).getCurrentTextColor());
        assertEquals(Screen.BASE, ((TextView) pause).getCurrentTextColor()); // focused: the white pill's dark words
        assertEquals(Screen.TEXT_2, ((TextView) find(chip, "Host")).getCurrentTextColor());
        keyFocused(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("Up from the row: the tray", layer().getTrayUp());
        assertTrue(tile(0).isFocused());
        done();
        // The host: no chip; Up to the timeline, Up again to the tray; Down from the timeline to Pause.
        open(roomPlay(true, false, null, List.of(), List.of()), false);
        controls(roomButton(1));
        assertEquals(View.GONE, ((View) getField(player, "hostChip")).getVisibility());
        keyFocused(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("Up from Chat: the timeline", button("bar").isFocused());
        assertTrue((Boolean) getField(button("bar"), "dot"));
        assertEquals(button("playPause").getId(), button("bar").getNextFocusDownId());
        keyFocused(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("Up again: the tray", layer().getTrayUp());
        done();
    }

    @Test public void onlyTheHostMovesTheMovieFromThePicture() throws Exception {
        open(roomPlay(true, false, null, List.of(), List.of()), false);
        down(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue("the bar comes up on the timeline", button("bar").isFocused());
        assertEquals("one step on", AT + 10_000L, (long) (Long) getField(player, "scrubTo"));
        idle(2000);
        assertTrue("and it is sought", calls.contains("seekTo"));
        done();
        calls.clear();
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        assertTrue("a guest's timeline comes up alone", (Boolean) getField(player, "barOnly"));
        assertFalse("with no focus on Pause", button("playPause").isFocused());
        assertEquals(-1L, (long) (Long) getField(player, "scrubTo"));
        assertNotNull(find(root, "Only the host can move the movie."));
        idle(2000);
        assertFalse(calls.contains("seekTo"));
        done();
    }

    @Test public void theReactTrayOpensFromReactAndStaysForAnotherPress() throws Exception {
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        controls(roomButton(0));
        roomButton(0).performClick();
        idle(300);
        assertTrue("React opens the tray over the bar", layer().getTrayUp());
        assertTrue("on the first reaction", tile(0).isFocused());
        assertTrue("React shows it is open", (Boolean) getField(roomButton(0), "held"));
        // Apple's artwork in every tile, 68 px; no words on the screen (owner 2026-12-17), only for TalkBack.
        int[] art = {R.drawable.emoji_like, R.drawable.emoji_love, R.drawable.emoji_laugh, R.drawable.emoji_surprised, R.drawable.emoji_sad, R.drawable.emoji_applause};
        for (int i = 0; i < 6; i++) {
            ImageView image = (ImageView) ((ViewGroup) tile(i)).getChildAt(0);
            assertEquals(art[i], shadowOf(image.getDrawable()).getCreatedFromResId());
            assertEquals(68, image.getWidth());
            assertEquals(84, tile(i).getWidth());
        }
        assertEquals("Like", tile(0).getContentDescription());
        assertNull("no emoji text", find(root, "👍"));
        assertNull("no word over the tile", find(root, "Like"));
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue(tile(1).isFocused());
        assertNull(find(root, "Love"));
        keyFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        keyFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("OK sends, again and again", List.of("react 1", "react 1"), calls);
        assertTrue("and the tray stays", layer().getTrayUp());
        keyFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertFalse("Down: back to React", layer().getOpen());
        assertTrue(roomButton(0).isFocused());
        assertFalse((Boolean) getField(roomButton(0), "held"));
        roomButton(0).performClick();
        idle(100);
        assertTrue("it opens on the one sent last", tile(1).isFocused());
        press(KeyEvent.KEYCODE_BACK);
        assertFalse("Back closes it", layer().getOpen());
        assertTrue("the remote back on React", roomButton(0).isFocused());
        done();
    }

    @Test public void upOverThePictureOpensTheTrayAloneUntilFourQuietSeconds() throws Exception {
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        down(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("the tray alone", layer().getOpen());
        assertFalse("no bar", (Boolean) getField(player, "shown"));
        assertFalse(layer().getTrayUp());
        assertTrue(tile(0).isFocused());
        idle(3000);
        assertNull("a key keeps it", layer().key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT), false) == Boolean.FALSE ? null : "?");
        idle(3000);
        assertTrue("4 seconds from the last key", layer().getOpen());
        idle(1100);
        assertFalse("then it goes", layer().getOpen());
        assertFalse((Boolean) getField(player, "shown"));
        // Down closes it too, and Back; OK sends and it stays.
        down(KeyEvent.KEYCODE_DPAD_UP);
        keyFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("react 0"), calls);
        assertTrue(layer().getOpen());
        keyFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertFalse(layer().getOpen());
        assertFalse("still no bar", (Boolean) getField(player, "shown"));
        down(KeyEvent.KEYCODE_DPAD_UP);
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getOpen());
        done();
        // Playing alone, Up wakes the bar as ever.
        open(null, false);
        down(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue((Boolean) getField(player, "shown"));
        host.finish();
    }

    @Test public void reactionsAreLinesOfTheChat() throws Exception {
        animations(false);
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        long id = 1;
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, List.of(), List.of(new Reaction(id++, SAM_S, 2))));
        idle(50);
        assertEquals("one line, Sam's", 1, rx().size());
        assertNotNull(find(chatBox(), "Sam"));
        assertEquals(1, run(0).getCount());
        for (int i = 0; i < 11; i++) { RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, List.of(), List.of(new Reaction(id++, SAM_S, 2)))); idle(100); }
        assertEquals("every press on the same line", 1, rx().size());
        assertEquals(12, run(0).getCount());
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, List.of(), List.of(new Reaction(id++, PRIYA_S, 1))));
        idle(50);
        assertEquals("another person, another line", 2, rx().size());
        assertEquals("not dimmed", 1f, chatBox().getChildAt(0).getAlpha(), 0f);
        idle(2900);
        assertEquals("3 seconds after the last press the line goes", 1, rx().size());
        idle(200);
        assertEquals(0, rx().size());
        // The controls up: typed lines hide, reaction lines stay above the timeline row.
        List<ChatLine> said = List.of(new ChatLine(50, SAM_S, "here we go"));
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, said, List.of(new Reaction(id++, PRIYA_S, 1))));
        idle(50);
        controls(button("playPause"));
        assertEquals("204 px up", 204, floorOf());
        assertNull("typed lines hide", find(chatBox(), "here we go"));
        assertNotNull(find(chatBox(), "Priya"));
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        assertNotNull(find(chatBox(), "here we go"));
        assertEquals("its own place, 56 px up", 56, floorOf());
        // Hide Chat and Hide Reactions each hide only their own.
        RoomPlayUi.INSTANCE.show(play(room(false, false), null, null, null, said, List.of(new Reaction(id++, PRIYA_S, 1)), true, false));
        idle(50);
        assertNull(find(chatBox(), "here we go"));
        assertNotNull(find(chatBox(), "Priya"));
        RoomPlayUi.INSTANCE.show(new RoomPlay(room(false, false), null, null, null, said, List.of(new Reaction(id++, PRIYA_S, 1)), false, true, false));
        idle(50);
        assertEquals("Hide Reactions: none", 0, rx().size());
        assertNotNull(find(chatBox(), "here we go"));
        done();
    }

    /** Review fixes: the tray opened alone over a wait gives Continue Without the remote back as it goes (Back, Down, its own
     *  4 s), not on the room's next tick; a pause over it brings the controls. */
    @Test public void theTrayAloneGivesTheWaitTheRemoteBackAtOnce() throws Exception {
        animations(false);
        for (String how : new String[]{"back", "down", "idle"}) {
            open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
            idle(400);
            View pill = getField(layer(), "waitPill");
            assertTrue(how + ": Continue Without has the remote", pill.isFocused());
            assertTrue(layer().openTray(true));
            idle(50);
            assertTrue(how + ": the tray has it", tile(0).isFocused());
            assertFalse(pill.isFocusable());
            if (how.equals("back")) press(KeyEvent.KEYCODE_BACK);
            else if (how.equals("down")) keyFocused(KeyEvent.KEYCODE_DPAD_DOWN);
            else idle(4100);
            assertFalse(how + ": the tray went", layer().getOpen());
            assertTrue(how + ": the remote back on Continue Without with no new state from the room", pill.isFocused());
            done();
        }
        // A pause (the remote's Play/Pause, or someone in the room) over the tray alone: the controls come and take the remote.
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        down(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("the tray alone", layer().getOpen());
        playing[0] = false;
        callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, false), ClassParameter.from(int.class, 1));
        idle(400);
        assertTrue("paused: the controls up", (Boolean) getField(player, "shown"));
        assertFalse("and the tray gone under them", layer().getOpen());
        done();
    }

    /** Review fix: in Arabic the face padding follows the face (setPaddingRelative already mirrors), not the opposite side. */
    @Test public void facePaddingFollowsTheFaceRightToLeft() throws Exception {
        animations(false);
        RuntimeEnvironment.setQualifiers("+ar-ldrtl");
        java.util.Locale.setDefault(new java.util.Locale("ar"));
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "ar").commit();
        try {
            open(waitFor(false, List.of(W_PRIYA), List.of(), false, null, null), false);
            idle(400);
            ViewGroup words = (ViewGroup) ((ViewGroup) getField(layer(), "waitRow")).getChildAt(0);
            // "في انتظار %1$s": the face is the sentence's end, drawn at the left; 7 dp there, 17 dp on the words' side.
            assertEquals("the face's side", 14, words.getPaddingEnd());
            assertEquals("the words' side", 34, words.getPaddingStart());
            done();
        } finally {
            java.util.Locale.setDefault(java.util.Locale.US);
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit();
        }
    }

    /** Review fix, now with the window (owner 2026-12-17): typed lines hidden under the controls hold no room, so the reaction
     *  lines fill the window by themselves; when the controls go the typed lines are back in their place in time, and the
     *  window shows the newest of everything. */
    @Test public void hiddenTypedLinesHoldNoReactionRoom() throws Exception {
        animations(false);
        List<ChatLine> said = List.of(new ChatLine(100, SAM_S, "one"), new ChatLine(101, PRIYA_S, "two"),
            new ChatLine(102, SAM_S, "three"), new ChatLine(103, PRIYA_S, "four"));
        open(roomPlay(false, true, null, List.of(), List.of()), false);
        RoomPlayUi.INSTANCE.show(roomPlay(false, true, null, said, List.of()));
        idle(50);
        controls(button("playPause"));
        assertNull("typed lines hide", find(chatBox(), "four"));
        Seat[] who = {seat("Maya", true, false), SAM_S, PRIYA_S, seat("Alex", false, false)};
        long id = 1;
        for (Seat s : who) { RoomPlayUi.INSTANCE.show(roomPlay(false, true, null, said, List.of(new Reaction(id++, s, 1)))); idle(10); }
        idle(50);
        assertEquals("the hidden lines are kept", 4, ((java.util.Map<?, ?>) getField(layer(), "rows")).size());
        assertEquals("and take no room", shownHeight(), chatBox().getHeight());
        assertWindowFull("reaction lines alone");
        int kept = rx().size();
        assertEquals("all four reaction lines kept, none dropped for the hidden words", 4, kept);
        System.out.println("chat window controls: top " + at(window())[1] + ", floor " + (1080 - floorOf()));
        shotNow("chat-window-controls");
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(50);
        assertWindowFull("the typed lines back, older than the reactions");
        assertEquals("the newest lines all stay", kept, rx().size());
        done();
    }

    /** Every row left in the chat reaches into its window: none wholly above its top (but a reaction line whose person is
     *  still pressing, which waits there). */
    private void assertWindowFull(String what) {
        ViewGroup box = chatBox();
        int top = at(window())[1];
        java.util.Set<View> live = new java.util.HashSet<>();
        for (Object l : rx()) live.add(getField(l, "row"));
        for (int i = 0; i < box.getChildCount(); i++) {
            View v = box.getChildAt(i);
            if (v.getVisibility() == View.GONE || live.contains(v)) continue;
            assertTrue(what + ": row " + i + " ends at " + (at(v)[1] + v.getHeight()) + ", over the window's top " + top, at(v)[1] + v.getHeight() > top);
        }
    }

    /** The chat stack's rows that take room: each shown row and the gap over it. */
    private int shownHeight() {
        ViewGroup box = chatBox();
        int h = 0;
        for (int i = 0; i < box.getChildCount(); i++) {
            View v = box.getChildAt(i);
            if (v.getVisibility() != View.GONE) h += v.getHeight() + ((ViewGroup.MarginLayoutParams) v.getLayoutParams()).topMargin;
        }
        return h;
    }

    private ViewGroup window() { return getField(layer(), "chatWindow"); }

    /** The slide [ms] in, and the newest row's fade-in with it (240 ms, easing out), as a TV draws them together: the rig's
     *  looper would run both to their end. */
    private void at(long ms) {
        slide().setCurrentPlayTime(ms);
        View row = chatBox().getChildAt(chatBox().getChildCount() - 1);
        row.animate().cancel();
        row.setAlpha(Screen.Companion.getEASE_OUT().getInterpolation(Math.min(1f, ms / 240f)));
    }
    private android.animation.ValueAnimator slide() { return getField(layer(), "slide"); }

    /** Lays the window out now, as the next frame would: the stack's new row is measured and the slide starts. */
    private void layOut() {
        View w = window();
        w.measure(View.MeasureSpec.makeMeasureSpec(w.getWidth(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(w.getHeight(), View.MeasureSpec.EXACTLY));
        w.layout(w.getLeft(), w.getTop(), w.getRight(), w.getBottom());
    }

    private static List<ChatLine> talk(int n) {
        String[] words = {"here we go 🍿", "lights off!", "That was the best scene in the whole movie, I can’t even believe it",
            "wait, what?", "no way", "did you see that??", "again!!", "okay that was fast"};
        Seat[] who = {SAM_S, PRIYA_S, MAYA_HOST, JORDAN_S};
        List<ChatLine> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new ChatLine(i + 1, who[i % who.length], words[i % words.length]));
        return out;
    }

    /** The chat's window (owner 2026-12-17, "like a Twitch chat"), as tall as two two-line messages in full under its 40 px top
     *  fade (chat-height.md): measured from the rows the build draws, so a font or size change cannot quietly cut the top face. */
    @Test public void theChatWindowHoldsTwoTwoLineMessages() throws Exception {
        animations(false);
        open(plain(false), false);
        String two = "That was the best scene in the whole movie, I can’t even believe they kept it in the cut";
        List<ChatLine> said = List.of(new ChatLine(1, SAM_S, SAID[0].substring(0, RoomWire.CHAT_MAX).trim()),
            new ChatLine(2, PRIYA_S, SAID[1].substring(0, RoomWire.CHAT_MAX).trim()), new ChatLine(3, MAYA_HOST, SAID[2].substring(0, RoomWire.CHAT_MAX).trim()));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, said, List.of(), false, false));
        idle(700);
        ViewGroup box = chatBox();
        assertEquals("three rows: one going out above two", 3, box.getChildCount());
        ViewGroup top = (ViewGroup) box.getChildAt(1), newest = (ViewGroup) box.getChildAt(2);
        TextView name = (TextView) ((ViewGroup) top.getChildAt(1)).getChildAt(0), words = (TextView) ((ViewGroup) top.getChildAt(1)).getChildAt(1);
        assertEquals("two lines", 2, words.getLineCount());
        assertEquals(2, ((TextView) ((ViewGroup) newest.getChildAt(1)).getChildAt(1)).getLineCount());
        int gap = ((ViewGroup.MarginLayoutParams) newest.getLayoutParams()).topMargin, fade = 40;
        System.out.println("chat window rule: name " + name.getHeight() + " + words " + words.getHeight() + " = row " + top.getHeight() + ", gap " + gap);
        assertEquals("the rule: fade, a two-line row, the gap, a two-line row", fade + top.getHeight() + gap + newest.getHeight(), window().getHeight() - 12);
        int windowTop = at(window())[1];
        assertEquals("the top message starts where the fade ends: its face and name in full", windowTop + fade, at(top)[1]);
        assertTrue("its face too", at(top.getChildAt(0))[1] >= windowTop + fade);
        View older = box.getChildAt(0);
        assertTrue("the older one only in the fade", at(older)[1] + older.getHeight() <= windowTop + fade && at(older)[1] + older.getHeight() > windowTop);
        shot("chat-height-2x2");
        // A fourth: the oldest of the two goes up into the fade, the first one out.
        animations(true);
        List<ChatLine> more = new ArrayList<>(said);
        more.add(new ChatLine(4, JORDAN_S, two.substring(0, RoomWire.CHAT_MAX).trim()));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, more, List.of(), false, false));
        layOut();
        at(60);
        shotNow("chat-height-scrolling");
        idle(400);
        done();
    }

    /** One message, and the window full: the same window, the newest on its floor, with subtitles off and on. */
    @Test public void aFullChatKeepsItsNewestInTheWindow() throws Exception {
        animations(false);
        for (String subs : new String[]{"", "-subs"}) {
            open(plain(false), false);
            if (!subs.isEmpty()) captions();
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, talk(1), List.of(), false, false));
            idle(50);
            int floor = 1080 - floorOf(), top = at(window())[1];
            assertEquals("the window ends 12 px under the floor, for the words' shadows", floor + 12, top + window().getHeight());
            assertEquals("262 px over its floor", floor - 262, top);
            assertEquals("its floor, its corner with the subtitles beside it", 1080 - 56, floor);
            System.out.println("chat window " + subs + ": top " + top + ", floor " + floor);
            shot("chat-window-one" + subs);
            done();
            open(plain(false), false);
            if (!subs.isEmpty()) captions();
            List<ChatLine> said = new ArrayList<>();
            for (ChatLine l : talk(8)) { said.add(l); RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false)); idle(20); }
            idle(50);
            assertEquals("the same window", top, at(window())[1]);
            assertTrue("taller than the window", shownHeight() > 262);
            assertWindowFull("eight lines");
            assertTrue("the oldest scrolled out", chatBox().getChildCount() < 8);
            assertNotNull("the newest at the bottom", find(chatBox(), "okay that was fast"));
            assertNull(find(chatBox(), "here we go 🍿"));
            ViewGroup box = chatBox();
            View newest = box.getChildAt(box.getChildCount() - 1);
            assertEquals("the newest on the floor", floor, at(newest)[1] + newest.getHeight());
            shot("chat-window-full" + subs);
            done();
        }
    }

    /** A new line joins at the bottom and the stack slides up by its height over 200 ms; a second line mid-slide starts the
     *  slide again from where the stack is. The first, middle and last frames for the report. Nothing lays out meanwhile. */
    @Test public void theChatSlidesUpAndRetargetsMidSlide() throws Exception {
        animations(false);
        open(plain(false), false);
        List<ChatLine> said = new ArrayList<>(talk(3));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
        idle(700);
        animations(true);
        ViewGroup box = chatBox();
        int before = box.getHeight();
        said.add(talk(4).get(3));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
        layOut();
        int grew = box.getHeight() - before;
        assertTrue("a row and its gap", grew > 40);
        android.animation.ValueAnimator slide = slide();
        assertTrue("sliding", slide.isRunning());
        assertEquals("first frame: where it was", grew, box.getTranslationY(), 0.01f);
        assertEquals(200, slide.getDuration());
        View oldest = box.getChildAt(0);
        at(0);
        shotNow("chat-slide-1-first");
        at(100);
        float mid = box.getTranslationY();
        assertTrue("decelerating: more than half way at half time, " + mid, mid > 0 && mid < grew / 2f);
        assertFalse("no layout while it slides", window().isLayoutRequested() || box.isLayoutRequested());
        assertSame("nothing removed during the slide", oldest, box.getChildAt(0));
        shotNow("chat-slide-2-middle");
        // A second line now: from here, up by its height again.
        int mark = box.getHeight();
        said.add(talk(5).get(4));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
        float at = box.getTranslationY();
        layOut();
        int more = box.getHeight() - mark;
        assertEquals("retargeted from where it was", at + more, box.getTranslationY(), 0.01f);
        assertTrue(slide.isRunning());
        assertSame("still nothing removed", oldest, box.getChildAt(0));
        at(200);
        assertEquals("last frame: at rest", 0f, box.getTranslationY(), 0f);
        shotNow("chat-slide-3-last");
        idle(400);
        assertFalse("nothing runs at rest", slide.isRunning());
        done();
    }

    /** A row that has scrolled wholly out of the window goes when the slide ends, not before; with animations off at once. */
    @Test public void scrolledOutRowsGoAfterTheSlide() throws Exception {
        for (boolean animated : new boolean[]{true, false}) {
            animations(false);
            open(plain(false), false);
            List<ChatLine> said = new ArrayList<>(talk(4));
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
            idle(700);
            animations(animated);
            ViewGroup box = chatBox();
            View oldest = box.getChildAt(0);
            for (int n = 5; n <= 8; n++) { // four new rows: more than the window's 262 px
                said.add(talk(n).get(n - 1));
                RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
                layOut();
                }
            if (animated) {
                assertTrue(slide().isRunning());
                assertTrue("out of the window where the slide ends", box.getTop() + oldest.getBottom() <= 0);
                assertSame("kept while the stack slides", oldest, box.getChildAt(0));
                callInstanceMethod(layer(), "prune");
                assertSame("even when asked to go", oldest, box.getChildAt(0));
                idle(400);
            } else {
                assertFalse("animations off: no slide", slide().isRunning());
                assertEquals("at once in its place", 0f, box.getTranslationY(), 0f);
                idle(20);
            }
            assertNull("gone once the stack is still", oldest.getParent());
            assertWindowFull(animated ? "after the slide" : "animations off");
            done();
        }
        animations(true);
    }

    /** Chat window review M1: the room sends only its newest three lines (the demo four). A fourth pushes the first off the list;
     *  the stack still slides up by the new row's own height, and the dropped row stays (fading) until after the slide. */
    @Test public void aCappedListStillSlidesByTheNewRow() throws Exception {
        String[] words = {"here we go", "lights off!", "no way", "wait, what?", "did you see that??"};
        Seat[] who = {SAM_S, PRIYA_S, MAYA_HOST, JORDAN_S, SAM_S};
        for (int cap : new int[]{3, 4}) {
            animations(false);
            open(plain(false), false);
            List<ChatLine> all = new ArrayList<>();
            for (int i = 0; i < cap; i++) {
                all.add(new ChatLine(i + 1, who[i], words[i]));
                RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(all), List.of(), false, false));
                idle(50);
            }
            idle(700);
            animations(true);
            ViewGroup box = chatBox();
            View first = box.getChildAt(0);
            all.add(new ChatLine(cap + 1, who[cap], words[cap]));
            List<ChatLine> sent = new ArrayList<>(all.subList(all.size() - cap, all.size())); // what the room sends: the newest only
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, sent, List.of(), false, false));
            layOut();
            View added = box.getChildAt(box.getChildCount() - 1);
            int by = added.getHeight() + ((ViewGroup.MarginLayoutParams) added.getLayoutParams()).topMargin;
            assertTrue(cap + ": sliding", slide().isRunning());
            assertEquals(cap + ": by the new row and its gap", by, box.getTranslationY(), 0.01f);
            assertSame(cap + ": the dropped row still there mid-slide", first, box.getChildAt(0));
            idle(700);
            assertNull(cap + ": gone after", first.getParent());
            done();
        }
        animations(false);
    }

    /** Chat window review M2 and S3: the top fade is decided from where the stack rests, not from the slide's translation (a TV
     *  does not redraw the window for each frame of the slide, so a decision from it went stale), and it is drawn: the top row's
     *  face, 8 px under the window's top, is faded. Mixed lengths, as the review's sequence: a two-line, then two one-line. */
    @Test public void theTopFadeIsDecidedAtRestAndDrawn() throws Exception {
        animations(false);
        open(plain(false), false);
        List<ChatLine> said = List.of(new ChatLine(1, SAM_S, "Okay I need to pause for a second and grab some snacks, does anybody"),
            new ChatLine(2, PRIYA_S, "lights off!"), new ChatLine(3, MAYA_HOST, "no way"));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, said, List.of(), false, false));
        idle(700);
        ChatWindow window = (ChatWindow) window();
        ViewGroup box = chatBox();
        View top = box.getChildAt(0), face = ((ViewGroup) top).getChildAt(0);
        int faceTop = at(face)[1] - at(window)[1];
        assertTrue("the top row's face reaches into the fade: " + faceTop, faceTop < 8 && faceTop + face.getHeight() > 8);
        assertTrue("faded at rest", window.fades());
        box.setTranslationY(200); // where a slide starts: the old decision (its top plus this) said no fade
        assertTrue("decided from the resting place", window.fades());
        box.setTranslationY(0);
        Bitmap b = Bitmap.createBitmap(window.getWidth(), window.getHeight(), Bitmap.Config.ARGB_8888);
        window.draw(new Canvas(b));
        int x = at(face)[0] - at(window)[0] + face.getWidth() / 2;
        int faded = b.getPixel(x, 8) >>> 24;
        // The same pixel with the stack drawn alone, no fade.
        Bitmap plain = Bitmap.createBitmap(window.getWidth(), window.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas pc = new Canvas(plain);
        pc.translate(box.getLeft(), box.getTop());
        box.draw(pc);
        int bare = plain.getPixel(x, 8) >>> 24;
        System.out.println("fade: alpha at y 8 " + faded + " (unfaded " + bare + ")");
        assertTrue("the disc is there: " + bare, bare > 120);
        assertTrue("8 px down the 40 px fade: about a fifth, " + faded + " of " + bare, faded < bare * 0.35f);
        done();
    }

    /** The review's mixed-length sequence, for the report: two-line, one-line, one-line, two-line, each at rest, and the last
     *  one's slide at its middle. */
    @Test public void mixedLengthFrames() throws Exception {
        String[][] seq = {{"Okay I need to pause for a second and grab some snacks, does anybody"}, {"lights off!"}, {"no way"},
            {"This soundtrack is honestly incredible, the organ in this scene gives"}};
        Seat[] who = {SAM_S, PRIYA_S, MAYA_HOST, JORDAN_S};
        animations(false);
        open(plain(false), false);
        List<ChatLine> said = new ArrayList<>();
        for (int i = 0; i < seq.length; i++) {
            said.add(new ChatLine(i + 1, who[i], seq[i][0]));
            if (i == seq.length - 1) {
                animations(true);
                RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
                layOut();
                at(100);
                assertTrue("the fade drawn mid-slide too", ((ChatWindow) window()).fades());
                shotNow("chat-mixed-4-mid");
                idle(700);
                animations(false);
            } else {
                RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
            }
            idle(700);
            System.out.println("mixed " + (i + 1) + ": fades " + ((ChatWindow) window()).fades());
            shotNow("chat-mixed-" + (i + 1));
        }
        done();
    }

    /** Four people mashing: each keeps one line and its run (the line of one scrolled out above the window stays while they press),
     *  rather than lines scrolling in and out at every press with their runs back to one emoji. */
    @Test public void fourMashersKeepTheirLines() throws Exception {
        List<Seat> four = new ArrayList<>(); for (Viewer v : room(false, false)) four.add(v.getSeat());
        java.util.function.Function<List<Reaction>, RoomPlay> plain = r -> roomPlay(false, false, null, List.of(), r);
        List<long[]> m4 = new ArrayList<>(); mash(m4, 0, 1, 0); mash(m4, 1, 2, 31); mash(m4, 2, 0, 62); mash(m4, 3, 5, 94);
        open(plain.apply(List.of()), false);
        play(plain, four, m4, 1950);
        List<?> lines = rx();
        assertEquals("one line each", 4, lines.size());
        for (Object l : lines) {
            ReactionRun run = getField(l, "run");
            assertTrue("its run kept: " + run.getCount(), run.getCount() >= 15);
        }
        done();
    }

    /** No allocation on a slide's frames: the animator's update allocates nothing, and the window's faded draw adds nothing of its
     *  own over the stack's. */
    @Test public void aSlideFrameAllocatesNothing() throws Exception {
        animations(false);
        open(plain(false), false);
        List<ChatLine> said = new ArrayList<>(talk(4));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
        idle(700);
        animations(true);
        said.add(talk(5).get(4));
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, new ArrayList<>(said), List.of(), false, false));
        layOut();
        android.animation.ValueAnimator slide = slide();
        assertTrue(slide.isRunning());
        // The JVM's per-thread count (the Android jar the test compiles against has no java.lang.management).
        Object mx = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null);
        java.lang.reflect.Method count = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", long.class);
        Long me = Thread.currentThread().getId();
        for (int t = 0; t <= 190; t += 10) slide.setCurrentPlayTime(t); // warm up
        long a = (Long) count.invoke(mx, me);
        for (int i = 0; i < 50; i++) for (int t = 0; t <= 190; t += 10) slide.setCurrentPlayTime(t);
        long b = (Long) count.invoke(mx, me);
        System.out.println("slide frames: " + (b - a) + " bytes over 1000 frames");
        assertTrue("1000 slide frames allocated " + (b - a) + " bytes", b - a < 1000 * 8);
        // The window's faded draw (its layer and gradient), on its own: the rig's canvas and the rows' text are not ours, so this
        // counts only what the window's own draw adds over the stack drawn alone.
        ChatWindow window = (ChatWindow) window();
        assertTrue("a row in the fade", window.fades());
        Canvas canvas = new Canvas(Bitmap.createBitmap(window.getWidth(), window.getHeight(), Bitmap.Config.ARGB_8888));
        View box = chatBox();
        android.graphics.Paint mask = getField(window, "mask");
        int w = window.getWidth(), h = window.getHeight();
        Runnable stack = () -> box.draw(canvas), whole = () -> window.draw(canvas), // the rig's own layer and rect, the window's two calls
            rig = () -> { int l = canvas.saveLayer(0, 0, w, h, null); canvas.drawRect(0, 0, w, 40, mask); canvas.restoreToCount(l); };
        for (int i = 0; i < 50; i++) { stack.run(); whole.run(); rig.run(); } // warm up
        long[] least = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE}; // the least of five tries each: the JIT and the rig add noise
        Runnable[] runs = {stack, whole, rig};
        for (int k = 0; k < 5; k++) for (int j = 0; j < 3; j++) {
            long before = (Long) count.invoke(mx, me);
            for (int i = 0; i < 200; i++) runs[j].run();
            least[j] = Math.min(least[j], (Long) count.invoke(mx, me) - before);
        }
        long own = least[1] - least[0] - least[2];
        System.out.println("draws over 200: the stack alone " + least[0] + " bytes, the window " + least[1] + ", the rig's layer and rect " + least[2] + ": the window's own " + own);
        assertTrue("the window's own draw adds " + own + " bytes over 200", own < 200 * 16);
        done();
    }

    /** "Ends at" in a room is the player's own (owner 2026-12-18): the same view at the top left over the same shade, the same
     *  words, size and colour, shown with the controls; none on the timeline row, which takes the room. Frames: the host's and a
     *  guest's dock and the player's own, controls up, at the same minute. */
    @Test public void endsAtIsThePlayersOwnInARoom() throws Exception {
        open(null, false);
        controls(button("playPause"));
        TextView solo = getField(player, "endsAt");
        assertEquals(View.VISIBLE, solo.getVisibility());
        int[] soloAt = at(solo);
        CharSequence soloWords = solo.getText();
        float soloSize = solo.getTextSize();
        shot("endsat-solo");
        host.finish();
        for (boolean hostView : new boolean[]{true, false}) {
            open(plain(hostView), false);
            controls(button("playPause"));
            String who = hostView ? "host" : "guest";
            TextView ends = getField(player, "endsAt");
            assertEquals(who + ": shown with the controls", View.VISIBLE, ends.getVisibility());
            assertSame(who + ": over the controls, not on the timeline row", getField(player, "controls"), ends.getParent());
            assertArrayEquals(who + ": in the player's place", soloAt, at(ends));
            assertEquals(who + ": its words", soloWords.toString(), ends.getText().toString());
            assertFalse(who + ": no gold time", ends.getText() instanceof android.text.Spanned);
            assertEquals(who + ": its size", soloSize, ends.getTextSize(), 0.01f);
            assertEquals(who + ": its colour", 0xB3FFFFFF, ends.getCurrentTextColor());
            ViewGroup times = getField(player, "timeRow");
            for (int i = 0; i < times.getChildCount(); i++) assertNotSame(who + ": none on the row", ends, times.getChildAt(i));
            View length = button("length");
            assertEquals(who + ": time left at the row's end", at(times)[0] + times.getWidth() - 16, at(length)[0] + length.getWidth());
            clearOfTheRoom(who);
            shot("endsat-room-" + who);
            done();
        }
        // With the top pill and its choices up, and many faces.
        open(waitFor(true, List.of(W_PRIYA, W_SAM, W_JORDAN, W_ANA), List.of(W_ANA, W_LEO), false, null, null), false);
        controls(button("playPause"));
        assertEquals(View.VISIBLE, ((View) getField(player, "endsAt")).getVisibility());
        clearOfTheRoom("waiting");
        shot("endsat-room-waiting");
        done();
    }

    /** Ends at is clear of the top pill and its choices and of the corner faces. */
    private void clearOfTheRoom(String who) {
        TextView ends = getField(player, "endsAt");
        android.graphics.Rect mine = new android.graphics.Rect(at(ends)[0], at(ends)[1], at(ends)[0] + ends.getWidth(), at(ends)[1] + ends.getHeight());
        int seen = 0;
        for (View v : new View[]{(View) getField(layer(), "waitRow"), (View) getField(layer(), "stackBox")}) {
            List<View> shown = new ArrayList<>();
            visibleLeaves(v, shown);
            for (View o : shown) {
                android.graphics.Rect r = new android.graphics.Rect(at(o)[0], at(o)[1], at(o)[0] + o.getWidth(), at(o)[1] + o.getHeight());
                assertFalse(who + ": clear of " + o + " " + r.toShortString(), android.graphics.Rect.intersects(mine, r));
                seen++;
            }
        }
        assertTrue(who + ": the room's top shows", seen > 0);
    }

    private static void visibleLeaves(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0) return;
        if (!(v instanceof ViewGroup) || ((ViewGroup) v).getChildCount() == 0) { out.add(v); return; }
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) visibleLeaves(((ViewGroup) v).getChildAt(i), out);
    }

    /** The player alone has the room's bar (owner 2026-12-18): Pause (ringed at rest), Audio & Subtitles and Info on the left,
     *  Change Source last at the right edge, Next Episode left of it only on an episode with a next one; no room buttons. Focus
     *  starts on Pause and runs left to right, stopping at the ends; Up from the row is the timeline, Down from it Pause. The
     *  track keeps its buffered stretch (a room's does not), and the times are as wide as the film's longest. */
    @Test public void theSoloPlayerHasTheRoomsBar() throws Exception {
        open(null, false);
        controls(button("playPause"));
        assertTrue("Pause first", button("playPause").isFocused());
        assertTrue(button("playPause") instanceof RoomPill);
        assertTrue("the Ring at rest", (Boolean) getField(button("playPause"), "ring"));
        View stream = getField(player, "streamPill"), next = getField(player, "nextCell");
        assertEquals("a film: no Next Episode", View.GONE, next.getVisibility());
        assertEquals(View.VISIBLE, stream.getVisibility());
        assertEquals("Change Source at the right edge", 1920 - 96, at(stream)[0] + stream.getWidth());
        assertTrue(((List<?>) getField(player, "roomButtons")).isEmpty());
        assertNull(find(root, "React"));
        String[] order = {"playPause", "audioButton", "infoButton"};
        View at = button("playPause");
        for (int i = 1; i < 3; i++) { at = root.findViewById(at.getNextFocusRightId()); assertSame(button(order[i]), at); }
        at = root.findViewById(at.getNextFocusRightId());
        assertSame("Info, then Change Source", stream, at);
        assertEquals("stops at Change Source", stream.getId(), stream.getNextFocusRightId());
        assertEquals("stops at Pause", button("playPause").getId(), button("playPause").getNextFocusLeftId());
        assertEquals("Down from the timeline: Pause", button("playPause").getId(), button("bar").getNextFocusDownId());
        assertTrue("the buffered stretch", (Boolean) getField(button("bar"), "buffer"));
        TextView elapsed = getField(player, "elapsed"), length = getField(player, "length");
        assertEquals("1:11:03 as wide as 0:00:00, fixed", (int) Math.ceil(elapsed.getPaint().measureText("0:00:00")), elapsed.getLayoutParams().width, 1);
        assertEquals((int) Math.ceil(length.getPaint().measureText("−0:00:00")), length.getLayoutParams().width, 1);
        // A new second redraws the labels without a layout pass.
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 1920, 1080);
        AT += 1000; callInstanceMethod(player, "updateProgress"); AT -= 1000;
        assertEquals("1:11:04", elapsed.getText().toString());
        assertFalse("no layout for a new second", elapsed.isLayoutRequested() || length.isLayoutRequested());
        View ends = getField(player, "endsAt");
        assertEquals("Ends at up at the top left", Gravity.TOP | Gravity.START, ((FrameLayout.LayoutParams) ends.getLayoutParams()).gravity);
        shot("P1-solo-controls");
        // Right along the row, then Up to the timeline.
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue(button("audioButton").isFocused());
        keyFocused(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("Up: the timeline", button("bar").isFocused());
        done();
        // An episode with a next one: Next Episode left of Change Source, which does not move.
        open(null, false);
        org.json.JSONArray eps = new org.json.JSONArray().put(new org.json.JSONObject().put("id", "tt0816692").put("season", 1).put("episode", 1))
            .put(new org.json.JSONObject().put("id", "tt0816692:1:2").put("season", 1).put("episode", 2).put("released", "2020-01-01T00:00:00.000Z"));
        setField(player, "meta", new Meta(new org.json.JSONObject().put("id", "tt0816692").put("type", "series").put("videos", eps), null));
        callInstanceMethod(player, "showNext");
        controls(button("playPause"));
        next = getField(player, "nextCell"); stream = getField(player, "streamPill");
        assertEquals(View.VISIBLE, next.getVisibility());
        assertSame("Info, then Next Episode", next, root.findViewById(button("infoButton").getNextFocusRightId()));
        assertSame("then Change Source", stream, root.findViewById(next.getNextFocusRightId()));
        assertEquals("Change Source still at the edge", 1920 - 96, at(stream)[0] + stream.getWidth());
        shot("P1-solo-episode");
        done();
        // In a room: no buffered stretch; its Pause has the Ring too.
        open(plain(true), false);
        controls(button("playPause"));
        assertFalse("a room's track: no buffered stretch", (Boolean) getField(button("bar"), "buffer"));
        assertTrue("the room's Pause: the Ring", (Boolean) getField(button("playPause"), "ring"));
        assertEquals("no Change Source in a room", View.GONE, ((View) getField(player, "streamPill")).getVisibility());
        done();
    }

    /** The player bar's reference scenes (playerbar-20261218/frames 02 to 15) from the build, at the designer's moments: [len] and
     *  [at] long, buffered to [buf] % of it. Saved as PB-<scene> for the side-by-side and overlay pictures. */
    private void moment(long len, long at, double buf) { DURATION = len; AT = at; BUFFERED = (long) (len * buf / 100); }

    /** Chapter marks at [ch] % of the length (the third, which holds 45.3 %, is "Wormhole"); an intro over [intro] %. */
    private void marks(double[] ch, double[] intro) {
        String[] names = {"Dust", "Launch", "Wormhole", "Miller", "Mann", "Tesseract", "Saturn"};
        List<MkvChapter> chapters = new ArrayList<>();
        if (ch.length > 0) chapters.add(new MkvChapter(0, "Cornfield"));
        for (int i = 0; i < ch.length; i++) chapters.add(new MkvChapter((long) (DURATION * ch[i] / 100), names[i]));
        setField(player, "mkvChapters", chapters);
        setField(player, "introDbSegments", intro == null ? List.of()
            : List.of(new IntroSegment("Skip intro", (long) (DURATION * intro[0] / 100), (long) (DURATION * intro[1] / 100))));
        callInstanceMethod(player, "reconcileSegments");
    }

    /** As an episode with one after it: Next Episode shows. */
    private void episode() throws Exception {
        org.json.JSONArray eps = new org.json.JSONArray().put(new org.json.JSONObject().put("id", "tt0816692").put("season", 1).put("episode", 1))
            .put(new org.json.JSONObject().put("id", "tt0816692:1:2").put("season", 1).put("episode", 2).put("released", "2020-01-01T00:00:00.000Z"));
        setField(player, "meta", new Meta(new org.json.JSONObject().put("id", "tt0816692").put("type", "series").put("videos", eps), null));
        callInstanceMethod(player, "showNext");
    }

    @Test public void playerBarReferenceScenes() throws Exception {
        double[] ch = {10.5, 21, 30.5, 50, 62, 74.5, 86};
        long film = 169 * 60_000L, at = (71 * 60 + 3) * 1000L, ep = 44 * 60_000L;
        // 02: a film, the bar up on Pause.
        moment(film, at, 47); open(null, false); marks(ch, null); controls(button("playPause")); shot("PB-02-movie"); done();
        // 04: an episode, on Next Episode.
        moment(ep, (21 * 60 + 30) * 1000L, 55); open(null, false); marks(new double[0], new double[]{.7, 4.5}); episode();
        controls((View) getField(player, "nextCell")); shot("PB-04-episode"); done();
        // 06: scrubbing a film, on the timeline, in the Wormhole chapter.
        moment(film, at, 52); open(null, false); marks(ch, null); controls(button("bar"));
        setField(player, "scrubTo", (76 * 60 + 33) * 1000L); callInstanceMethod(player, "updateProgress"); shot("PB-06-scrub");
        setField(player, "scrubTo", -1L); done();
        // 08: paused, on Play.
        moment(film, at, 47); open(null, true); marks(ch, null); controls(button("playPause")); shot("PB-08-paused"); done();
        // 10, 11: Skip Intro over the bar, then Up from the timeline on it.
        for (boolean onSkip : new boolean[]{false, true}) {
            moment(ep, 48_000L, 7); open(null, false); marks(new double[0], new double[]{1.14, 3.98}); episode();
            controls(button("playPause"));
            View skip = getField(player, "skip");
            ((FrameLayout.LayoutParams) skip.getLayoutParams()).setMargins(0, 0, 96, 176);
            skip.requestLayout();
            callInstanceMethod(player, "checkSegments");
            idle(400);
            assertEquals("Skip Intro up", View.VISIBLE, skip.getVisibility());
            if (onSkip) { button("bar").requestFocus(); pressFocused(KeyEvent.KEYCODE_DPAD_UP); assertTrue("Up: Skip Intro", skip.hasFocus()); }
            shot(onSkip ? "PB-11-skip-focus" : "PB-10-skip"); done();
        }
        // 13: a long film near its end, over the bright zoom.
        moment((3 * 3600 + 48 * 60) * 1000L, (3 * 3600 + 31 * 60 + 12) * 1000L, 95); open(null, false); marks(ch, null);
        View picture = ((ViewGroup) getField(player, "screen")).getChildAt(1);
        picture.setPivotX(960); picture.setPivotY(540); picture.setScaleX(1.9f); picture.setScaleY(1.9f);
        picture.setTranslationX(-120); picture.setTranslationY(-140); // where the mock's zoom lands (matched to its frame)
        controls(button("playPause")); shot("PB-13-long"); done();
        // 14: the Info pop-up's place, on Info.
        moment(film, at, 47); open(null, false); marks(ch, null);
        setField(player, "meta", new Meta(new org.json.JSONObject().put("id", "tt0816692").put("type", "movie").put("name", "Interstellar")
            .put("description", "A team of explorers travel through a wormhole in space in an attempt to ensure humanity's survival."), null));
        controls(button("infoButton")); callInstanceMethod(player, "showInfo"); shot("PB-14-info"); done();
        // 15: the stall card, the bar down under it.
        moment(film, at, 47); open(null, false); marks(ch, null); controls(button("playPause"));
        View stall = getField(player, "stallPanel");
        ((ViewGroup) getField(player, "screen")).addView(stall, new FrameLayout.LayoutParams(-1, -1));
        callInstanceMethod(player, "showStall", ClassParameter.from(int.class, 1080));
        idle(1000);
        assertFalse("the bar goes down under the card", (Boolean) getField(player, "shown"));
        shot("PB-15-stall"); done();
    }

    /** A trailer's bar: Pause alone (no Audio & Subtitles, Info, Next Episode or Change Source), Left and Right staying on it, and
     *  no Ends at. */
    @Test public void aTrailerHasPauseAlone() throws Exception {
        TRAILER = true;
        open(null, false);
        controls(button("playPause"));
        for (String f : new String[]{"audioButton", "infoButton", "streamPill"}) assertEquals(f, View.GONE, button(f).getVisibility());
        assertEquals(View.GONE, ((View) getField(player, "nextCell")).getVisibility());
        View pause = button("playPause");
        assertTrue(pause.isFocused());
        assertEquals("Left stays", pause.getId(), pause.getNextFocusLeftId());
        assertEquals("Right stays", pause.getId(), pause.getNextFocusRightId());
        assertNotEquals("no Ends at", View.VISIBLE, ((View) getField(player, "endsAt")).getVisibility());
        done();
    }

    /** Live TV: "Live" where the time so far goes, no time left (the track runs to the row's end), and a timeline the remote never
     *  lands on: Up from Pause stays, rather than light a row that does nothing. */
    @Test public void liveTvHasNoTimelineToLandOn() throws Exception {
        LIVE = true;
        open(null, false);
        controls(button("playPause"));
        TextView elapsed = getField(player, "elapsed");
        assertEquals("Live", elapsed.getText().toString());
        assertEquals("no time left", View.GONE, ((View) getField(player, "length")).getVisibility());
        View bar = button("bar");
        assertFalse("not focusable", bar.isFocusable());
        assertEquals("the track to the row's end", 1920 - 96 + 8, at(bar)[0] + bar.getWidth(), 24);
        keyFocused(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("Up from Pause stays", button("playPause").isFocused());
        done();
    }

    /** The stall card with the bar already down and Skip Intro up: nothing hides it (no blink out and back), and the card opens. */
    @Test public void theStallCardLeavesSkipIntroWhenTheBarIsDown() throws Exception {
        animations(false);
        open(null, false);
        View skip = showSkip();
        View stall = getField(player, "stallPanel");
        ((ViewGroup) getField(player, "screen")).addView(stall, new FrameLayout.LayoutParams(-1, -1));
        callInstanceMethod(player, "showStall", ClassParameter.from(int.class, 1080));
        assertEquals("Skip Intro stays up", View.VISIBLE, skip.getVisibility());
        idle(1000);
        assertEquals("and stays", View.VISIBLE, skip.getVisibility());
        assertEquals(View.VISIBLE, stall.getVisibility());
        done();
    }

    /** Up from Audio & Subtitles with its menu open goes into the menu, not to the timeline. */
    @Test public void upFromAudioWithItsMenuOpenEntersTheMenu() throws Exception {
        open(null, false);
        controls(button("audioButton"));
        callInstanceMethod(player, "openMenu");
        idle(400);
        assertTrue("the menu is open", (Boolean) getField(player, "menuOpen"));
        keyFocused(KeyEvent.KEYCODE_DPAD_UP);
        View focus = root.findFocus();
        assertNotSame("not the timeline", button("bar"), focus);
        assertTrue("in the menu", isInside(focus, getField(player, "menuLayer")));
        done();
    }

    private static boolean isInside(View v, View group) {
        for (View at = v; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) if (at == group) return true;
        return false;
    }

    /** The room ends mid-film: the player is its own again, Change Source back at the right edge and in the chain after Info. */
    @Test public void whenTheRoomEndsChangeSourceIsBack() throws Exception {
        open(plain(false), false);
        controls(button("playPause"));
        View stream = getField(player, "streamPill");
        assertEquals(View.GONE, stream.getVisibility());
        RoomPlayUi.INSTANCE.show(null);
        idle(400);
        assertEquals(View.VISIBLE, stream.getVisibility());
        assertEquals("at the right edge", 1920 - 96, at(stream)[0] + stream.getWidth());
        assertEquals("Info, then Change Source", stream.getId(), button("infoButton").getNextFocusRightId());
        assertTrue("its buffered stretch back", (Boolean) getField(button("bar"), "buffer"));
        done();
    }

    /** Pause's width is measured: its words (the wider of Pause and Play), its start padding, its icon and gap, and its end, so
     *  words a quarter wider (a longer language, the TV's Inter) are never cut. */
    @Test public void thePausePillFitsWiderWords() throws Exception {
        Screen.textWiden = 1.25f;
        open(null, false);
        controls(button("playPause"));
        TextView pause = (TextView) button("playPause");
        float words = Math.max(pause.getPaint().measureText("Pause"), pause.getPaint().measureText("Play"));
        assertEquals("words + 22 + 36 + 10 + 26", (int) Math.ceil(words) + 94, pause.getWidth());
        List<String> cut = new ArrayList<>();
        NoneCut.check("pause wider", pause, cut);
        assertEquals("", String.join("\n", cut));
        callInstanceMethod(player, "showPlayIntent", ClassParameter.from(boolean.class, false));
        idle(100);
        NoneCut.check("play wider", pause, cut);
        assertEquals("", String.join("\n", cut));
        done();
    }

    /** The chapter pill says what .26 and the design sheet (notes.md section 2, row 11) say: "<chapter> · Chapters" on the
     *  timeline (Up opens the chapters), the name alone while scrubbing, "‹  name  ›" in chapter mode (exp10 TV check, 2026-12-18). */
    @Test public void theChapterPillSaysWhatPointSixTwentySixSays() throws Exception {
        open(null, false);
        marks(new double[]{10.5, 21, 30.5, 50, 62, 74.5, 86}, null);
        controls(button("bar"));
        TextView pill = getField(player, "chapterPill");
        assertTrue(button("bar").isFocused());
        callInstanceMethod(player, "updateProgress");
        assertEquals("on the timeline", "Wormhole · Chapters", pill.getText().toString());
        setField(player, "scrubTo", (76 * 60 + 33) * 1000L);
        callInstanceMethod(player, "updateProgress");
        assertEquals("scrubbing", "Wormhole", pill.getText().toString());
        setField(player, "scrubTo", -1L);
        callInstanceMethod(player, "setChapterSnapMode", ClassParameter.from(boolean.class, true));
        assertEquals("chapter mode", "‹  Wormhole  ›", pill.getText().toString());
        done();
    }

    /** Back while paused, as on .26: the bar goes and the paused picture stays under its shade; the next Back asks Exit?. */
    @Test public void backWhilePausedHidesTheBarAsPointSixTwentySixDoes() throws Exception {
        open(null, true);
        controls(button("playPause"));
        press(KeyEvent.KEYCODE_BACK);
        idle(400);
        assertFalse("the bar goes", (Boolean) getField(player, "shown"));
        assertEquals("the paused shade stays", View.VISIBLE, ((View) getField(player, "pausedShade")).getVisibility());
        assertFalse("still paused", playing[0]);
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull("the next Back asks Exit?", getField(player, "exitPanel"));
        done();
    }

    @Test public void facesStandInForNamesWhereASentenceNamesSomeone() throws Exception {
        animations(false);
        // Paused by someone: "Paused by (M)", no face before the words; by you: the word, no face at all.
        open(play(people(false, W), new Pause(MAYA_HOST, AT), null, null, List.of(), List.of(), false, false), false);
        ViewGroup pill = statement();
        assertTrue("the words first", ((ViewGroup) pill.getChildAt(0)).getChildAt(0) instanceof TextView);
        assertEquals(1, faceCount(find(pill, "Paused by \uFFFC")));
        assertEquals("the time after it: 17 dp both ends", 34, pill.getPaddingStart());
        done();
        open(play(people(true, W), new Pause(MAYA_HOST_YOU, AT), null, null, List.of(), List.of(), false, false), false);
        pill = statement();
        assertTrue(((ViewGroup) pill.getChildAt(0)).getChildAt(0) instanceof TextView);
        assertNotNull(find(pill, "Paused by You"));
        done();
        // The corner chip: Sam's face, 20 dp, flush at the chip's start; 40 px tall.
        open(play(people(false, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false), false);
        idle(100);
        TextView chip = getField(layer(), "offNote");
        assertEquals(1, faceCount(find(root, "\uFFFC Buffering")));
        assertEquals(0, chip.getPaddingStart());
        assertEquals(40, chip.getHeight());
        done();
        // Four waited for: two faces and "+2".
        List<Viewer> six = List.of(new Viewer(MAYA_HOST_YOU, W), new Viewer(SAM_S, Presence.BUFFERING), new Viewer(PRIYA_S, Presence.BUFFERING),
            new Viewer(JORDAN_S, Presence.BUFFERING), new Viewer(seat("Alex", false, false), Presence.BUFFERING), new Viewer(seat("Robin", false, false), W));
        open(play(six, null, null, new Hold(PRIYA_S, 6, 10, false), List.of(), List.of(), false, false), false);
        View title = find(root, "Waiting for \uFFFC");
        assertEquals("never more than three discs", 3, faceCount(title));
        FaceSpan span = ((android.text.Spanned) ((TextView) title).getText()).getSpans(0, 13, FaceSpan.class)[0];
        assertEquals("+2", getField(span, "more"));
        assertEquals("Continue Without", ((View) getField(layer(), "waitPill")).getContentDescription());
        shotNow("W-four");
        done();
    }

    // ---------------------------------------------------------------- the design gate: the final frames and option E

    /** Presses at 8 a second from [start] ms for 2 s, as the design's mash: one person each, the given emoji. */
    private static void mash(List<long[]> out, int who, int emoji, long start) {
        for (long t = start; t < start + 2000; t += 125) out.add(new long[]{t, who, emoji});
    }

    /** [state] with [events] ({ms, who's index in [people], emoji}) sent at their times, the last at [until] ms; then held. */
    private void play(java.util.function.Function<List<Reaction>, RoomPlay> state, List<Seat> people, List<long[]> events, long until) {
        // Fed with animations off: a running animator makes the rig's looper step its clock in whole frames, far past the time
        // asked. Each press keeps its time, so with them back on for the shot the run is drawn as at [until].
        animations(false);
        events.sort((x, y) -> Long.compare(x[0], y[0]));
        long now = 0, id = 1000;
        for (long[] e : events) {
            if (e[0] > until) break;
            if (e[0] > now) { idle(e[0] - now); now = e[0]; }
            RoomPlayUi.INSTANCE.show(state.apply(List.of(new Reaction(id++, people.get((int) e[1]), (int) e[2]))));
        }
        if (until > now) idle(until - now);
        animations(true);
    }

    @Test public void finalFramesFromTheBuild() throws Exception {
        List<Seat> four = new ArrayList<>(); for (Viewer v : room(false, false)) four.add(v.getSeat());
        // 01, 02: the bar up on Pause.
        open(roomPlay(false, false, null, List.of(), List.of()), false); controls(button("playPause")); shot("01-guest-bar"); done();
        open(roomPlay(true, false, null, List.of(), List.of()), false); controls(button("playPause")); shot("02-host-bar"); done();
        // 03: the host scrubbing.
        open(roomPlay(true, false, null, List.of(), List.of()), false); controls(button("bar"));
        setField(player, "scrubTo", (76 * 60 + 33) * 1000L); callInstanceMethod(player, "updateProgress"); shot("03-host-scrub");
        setField(player, "scrubTo", -1L); done();
        // 04, 05: the tray, with the bar on Love; alone on Like.
        open(roomPlay(false, false, null, List.of(), List.of()), false); setField(layer(), "lastSent", 1);
        controls(roomButton(0)); roomButton(0).performClick(); shot("04-tray-with-bar"); done();
        open(roomPlay(false, false, null, List.of(), List.of()), false); down(KeyEvent.KEYCODE_DPAD_UP); shot("05-tray-alone"); done();
        // 06-15 as the build shows them with option E: the reactions are lines of the chat.
        java.util.function.BiFunction<Boolean, Hold, java.util.function.Function<List<Reaction>, RoomPlay>> base =
            (hostView, hold) -> r -> roomPlay(hostView, false, hold, List.of(), r);
        open(roomPlay(false, false, null, List.of(), List.of()), false);
        play(base.apply(false, null), four, new ArrayList<>(List.of(new long[]{0, 1, 2})), 900); shot0("06-react-one"); done();
        List<long[]> burst = new ArrayList<>(List.of(new long[]{0, 3, 2}, new long[]{120, 2, 1}, new long[]{240, 1, 5}, new long[]{360, 0, 0}));
        open(roomPlay(false, false, null, List.of(), List.of()), false); play(base.apply(false, null), four, new ArrayList<>(burst), 1000); shot0("07-react-burst-four"); done();
        List<long[]> m = new ArrayList<>(); for (int i = 0; i < 4; i++) m.add(new long[]{i * 125, 2, 1}); m.add(new long[]{0, 3, 2});
        open(roomPlay(false, false, null, List.of(), List.of()), false); play(base.apply(false, null), four, m, 1100); shot0("08-react-mash"); done();
        List<long[]> three = new ArrayList<>(burst.subList(0, 3));
        Hold wait = new Hold(JORDAN_S, 7, 10, false);
        open(roomPlay(false, false, wait, List.of(), List.of()), false); play(base.apply(false, wait), four, new ArrayList<>(three), 1000); shot0("09-react-wait-guest"); done();
        List<Seat> fourHost = new ArrayList<>(); for (Viewer v : room(true, false)) fourHost.add(v.getSeat());
        open(roomPlay(true, false, wait, List.of(), List.of()), false); play(base.apply(true, wait), fourHost, new ArrayList<>(three), 1000); shot0("10-react-wait-host"); done();
        open(roomPlay(false, false, null, List.of(), List.of()), false); controls(button("playPause"));
        play(base.apply(false, null), four, new ArrayList<>(burst), 1000); shot0("11-react-note"); done();
        List<ChatLine> chat4 = List.of(new ChatLine(1, JORDAN_S, "that score though"), new ChatLine(2, SAM_S, "here we go"),
            new ChatLine(3, PRIYA_S, "lights off!"), new ChatLine(4, MAYA_HOST, "did you see that??"));
        open(roomPlay(false, false, null, List.of(), List.of()), false); captions();
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, chat4, List.of())); idle(100);
        play(r -> roomPlay(false, false, null, chat4, r), four, new ArrayList<>(List.of(new long[]{0, 3, 2}, new long[]{120, 2, 1}, new long[]{240, 1, 5}, new long[]{900, 0, 3})), 1640);
        shot0("12-react-subs"); done();
        open(roomPlay(false, false, null, List.of(), List.of()), false); controls(roomButton(0)); setField(layer(), "lastSent", 2);
        roomButton(0).performClick(); idle(100);
        play(base.apply(false, null), four, new ArrayList<>(List.of(new long[]{0, 3, 2}, new long[]{300, 1, 1})), 1000); shot0("13-react-tray-open"); done();
        DURATION = (3 * 3600 + 48 * 60) * 1000L; AT = (3 * 3600 + 31 * 60 + 12) * 1000L;
        open(roomPlay(true, false, null, List.of(), List.of()), false); controls(button("playPause"));
        play(base.apply(true, null), fourHost, new ArrayList<>(List.of(new long[]{0, 1, 5})), 900); shot0("14-long-film"); done();
        DURATION = 169 * 60_000L; AT = (71 * 60 + 3) * 1000L;
        List<Seat> six = new ArrayList<>(); for (Viewer v : room(false, true)) six.add(v.getSeat());
        open(roomPlay(false, true, null, List.of(), List.of()), false);
        play(r -> roomPlay(false, true, null, List.of(), r), six, new ArrayList<>(List.of(new long[]{0, 5, 2}, new long[]{120, 4, 1}, new long[]{240, 3, 5}, new long[]{360, 2, 0})), 1000);
        shot0("15-react-six"); done();
    }

    @Test public void optionEFramesFromTheBuild() throws Exception {
        List<Seat> four = new ArrayList<>(); for (Viewer v : room(false, false)) four.add(v.getSeat());
        java.util.function.Function<List<Reaction>, RoomPlay> plain = r -> roomPlay(false, false, null, List.of(), r);
        open(plain.apply(List.of()), false);
        play(plain, four, new ArrayList<>(List.of(new long[]{0, 1, 2})), 700); shot0("E-1-one"); done();
        List<long[]> m4 = new ArrayList<>(); mash(m4, 0, 1, 0); mash(m4, 1, 2, 31); mash(m4, 2, 0, 62); mash(m4, 3, 5, 94);
        open(plain.apply(List.of()), false); play(plain, four, new ArrayList<>(m4), 1950); shot0("E-3-mash4"); done();
        // The designer's fix 2: two mashing, so each run slides; the oldest emoji leaves past the run's left end, fading, not cut.
        for (int at : new int[]{1950, 1990, 2030}) {
            List<long[]> m2 = new ArrayList<>(); mash(m2, 0, 1, 0); mash(m2, 1, 2, 31);
            open(plain.apply(List.of()), false); play(plain, four, m2, at); shot0("F2-mash2-" + at); done();
        }
        // E-5: the four with subtitles and two typed lines from before.
        List<ChatLine> typed = List.of(new ChatLine(1, PRIYA_S, "lights off!"), new ChatLine(2, MAYA_HOST, "did you see that??"));
        open(plain.apply(List.of()), false); captions();
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, typed.subList(0, 1), List.of())); idle(1600);
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, typed, List.of())); idle(1000);
        play(r -> roomPlay(false, false, null, typed, r), four, new ArrayList<>(m4), 1950);
        shot0("E-5-subs"); done();
        // E-6: the bar up and the tray open on Love.
        open(plain.apply(List.of()), false); setField(layer(), "lastSent", 1); controls(roomButton(0)); roomButton(0).performClick(); idle(100);
        play(plain, four, new ArrayList<>(m4), 1950); shot0("E-6-bar"); done();
        List<Seat> six = new ArrayList<>(); for (Viewer v : room(false, true)) six.add(v.getSeat());
        int[] def = {1, 2, 0, 5, 3, 4};
        List<long[]> m6 = new ArrayList<>(); for (int i = 0; i < 6; i++) mash(m6, i, def[i], i * 21);
        java.util.function.Function<List<Reaction>, RoomPlay> sixPlay = r -> roomPlay(false, true, null, List.of(), r);
        open(sixPlay.apply(List.of()), false); play(sixPlay, six, m6, 1950); shot0("E-7-six"); done();
    }

    /** As [shotNow]: the moment asked for, not settled. */
    private void shot0(String name) throws Exception { shotNow(name); }

    /** The seek bar's ball was cut at the start (owner, exp9 on the TV): it draws in its own layer, which cuts whatever passes the
     *  view's ends, and the dock's track ran end to end. Now the view reaches past the track on both sides, by the ball's radius
     *  and its shadow, and the track lies exactly where it did: the dock's 24 px from the times, the player's at the margins. */
    @Test public void theSeekBallIsWholeAtBothEnds() throws Exception {
        float dp = 2f;
        for (boolean dock : new boolean[]{true, false}) for (long at : new long[]{0, DURATION}) {
            AT = at;
            open(dock ? plain(true) : null, false);
            View bar = button("bar");
            controls(bar);
            assertTrue(bar.isFocused());
            String what = (dock ? "dock" : "player") + (at == 0 ? " at the start" : " at the end");
            float x = (Float) callInstanceMethod(bar, "xAt", ClassParameter.from(long.class, at));
            float ball = (8 + 3) * dp; // focused: the dot and its shadow (the player's bar is the room's since 2026-12-18)
            assertTrue(what + ": room left of the ball", x - ball >= 0);
            assertTrue(what + ": room right of the ball", bar.getWidth() - x - ball >= 0);
            float start = at(bar)[0] + (Float) callInstanceMethod(bar, "xAt", ClassParameter.from(long.class, 0L));
            float end = at(bar)[0] + (Float) callInstanceMethod(bar, "xAt", ClassParameter.from(long.class, DURATION));
            View elapsed = button("elapsed"), length = button("length");
            assertEquals(what + ": the track 24 px after the time", at(elapsed)[0] + elapsed.getWidth() + 24, start, 0.01f);
            assertEquals(what + ": and 24 px before the time left", at(length)[0] - 24, end, 0.01f);
            shot("clip-seek-" + (dock ? "dock" : "player") + (at == 0 ? "-start" : "-end"));
            done();
        }
    }

    // ---------------------------------------------------------------- nothing cut on the TV

    /** The scene now, laid out, checked by [NoneCut]; a card up is checked in its own window as it draws (shotCard). */
    private final List<String> cut = new ArrayList<>();

    private void noneCut(String scene) {
        idle(400);
        NoneCut.check(scene, root, cut);
        noneCut(scene + " (card)", card());
    }

    /** As [noneCut], for [d] (if up) at its own width as its window lays it out. */
    private void noneCut(String scene, Dialog d) {
        if (d == null || !d.isShowing()) return;
        View card = ((ViewGroup) d.getWindow().getDecorView().findViewById(android.R.id.content)).getChildAt(0);
        int fixed = d.getWindow().getAttributes().width;
        card.measure(fixed > 0 ? View.MeasureSpec.makeMeasureSpec(fixed, View.MeasureSpec.EXACTLY) : View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST));
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
        NoneCut.check(scene, card, cut);
    }

    /** A TV draws Inter 4 to 7% wider than the rig: with every word 8% wider, nothing in the top pill, its choices, the dock, the
     *  corner, People, a question or a card ends in "…", outgrows its view, or is cut by its parent (owner, exp9 on the TV); and
     *  chat at its RoomWire.CHAT_MAX-character limit keeps to two lines with them 10% wider. */
    @Test public void widerWordsCutNothing() throws Exception {
        // The rig rounds each letter's advance, so one size can come out at 5 or 10%: over the room's sizes it is 8%.
        float wider = 0;
        for (int size = 22; size <= 40; size++) {
            android.graphics.Paint probe = new TextView(RuntimeEnvironment.getApplication()).getPaint();
            probe.setTextSize(size);
            float narrow = probe.measureText("Continue Without");
            probe.setTextScaleX(1.08f);
            wider += probe.measureText("Continue Without") / narrow / 19;
        }
        assertEquals("the rig widens the words", 1.08f, wider, 0.005f);
        Screen.textWiden = 1.08f;
        animations(false);
        // The dock: the host's, paused (Play), a guest's with the host's chip, and the React tray over it.
        for (boolean hostView : new boolean[]{true, false}) for (boolean paused : new boolean[]{false, true}) {
            open(plain(hostView), paused);
            controls(button("playPause"));
            noneCut("dock " + (hostView ? "host" : "guest") + (paused ? " paused" : ""));
            done();
        }
        open(plain(true), false);
        controls(roomButton(0));
        roomButton(0).performClick();
        noneCut("tray");
        done();
        // The top pill and its choices.
        open(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), false);
        noneCut("wait host");
        done();
        open(waitFor(true, List.of(W_PRIYA, W_SAM, W_JORDAN, W_ANA), List.of(W_ANA, W_LEO), false, null, null), false);
        noneCut("wait host many");
        done();
        open(waitFor(false, List.of(W_PRIYA, W_SAM), List.of(), false, null, null), false);
        noneCut("wait guest");
        done();
        open(waitFor(true, List.of(W_PRIYA), List.of(), true, null, null), false);
        noneCut("wait paused");
        done();
        List<Viewer> me = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(ALEX_YOU, Presence.RECONNECTING));
        open(with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false), false);
        noneCut("reconnecting");
        RoomPlayUi.INSTANCE.show(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false));
        noneCut("couldn't reconnect");
        done();
        List<Viewer> away = List.of(new Viewer(MAYA_HOST, Presence.RECONNECTING, AT), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(ALEX_YOU, W));
        for (boolean left : new boolean[]{false, true}) {
            open(with(away, null, false, java.util.Set.of(), null, new HostAway(MAYA_HOST, left, 24), null, false), false);
            noneCut(left ? "host left" : "host reconnecting");
            done();
        }
        Object[][] notices = {{NoticeKind.HOST_BACK, MAYA_HOST}, {NoticeKind.NEW_HOST, SAM_S}, {NoticeKind.ONLY_HOST, null},
            {NoticeKind.STALE_SEEK, null}, {NoticeKind.CATCHING_UP, null}, {NoticeKind.BACK_IN_ROOM, null}, {NoticeKind.PLAYING, SAM_S}};
        for (Object[] n : notices) {
            open(with(people(false, W), new RoomNotice(20, (NoticeKind) n[0], (Seat) n[1], AT), false, java.util.Set.of(), null, null, null, false), false);
            noneCut("notice " + n[0]);
            done();
        }
        // People, the host's and a guest's; a person's menu and Remove Sam?
        for (boolean hostView : new boolean[]{true, false}) {
            open(coded(hostView), false);
            controls(roomButton(2));
            roomButton(2).performClick();
            noneCut("people " + (hostView ? "host" : "guest"));
            if (hostView) {
                pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
                noneCut("person menu");
                clickInCard("Remove");
                noneCut("remove sam");
            }
            done();
        }
        // The questions: Leave Room?, the host's and a guest's.
        for (boolean hostView : new boolean[]{true, false}) {
            open(plain(hostView), false);
            press(KeyEvent.KEYCODE_BACK);
            noneCut("leave " + (hostView ? "host" : "guest"));
            done();
        }
        // Chat, paired or not, and the phone's cards.
        for (boolean paired : new boolean[]{false, true}) {
            open(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(), false, paired), false);
            controls(roomButton(1));
            roomButton(1).performClick();
            noneCut("chat menu" + (paired ? " paired" : ""));
            done();
        }
        open(plain(false), false);
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        RoomPlayUi.INSTANCE.show(with(people(false, W), null, false, java.util.Set.of(), new Pairing(PairStep.SCAN, "chadflix-demo-pairing-0000-0000-0000-0000-0000-0000", ""), null, null, false));
        noneCut("pair scan");
        RoomPlayUi.INSTANCE.show(with(people(false, W), null, false, java.util.Set.of(), new Pairing(PairStep.CHECK, "", "4827"), null, null, false));
        noneCut("pair check");
        done();
        // Chat Position: its list of the four corners; with the chat on the right, the faces and "Watch Party · 4" at the top left.
        open(plain(false), false);
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        root.findFocus().performClick();
        idle(300);
        Dialog corners = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertNotNull(find(corners.getWindow().getDecorView(), "Bottom Right"));
        noneCut("chat position list", corners);
        corners.dismiss();
        done();
        open(plain(false), false);
        layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
        controls(button("playPause"));
        assertNotNull(find(root, "Watch Party · 4"));
        noneCut("faces at the top left");
        done();
        // Chat at the 50-character limit (RoomWire.CHAT_MAX), its letters 10% wider, in each corner: still two lines, none cut.
        Screen.textWiden = 1.10f;
        for (ChatCorner c : ChatCorner.values()) for (int i = 0; i < SAID.length; i++) {
            open(plain(false), false);
            layer().pickCorner(c);
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(new ChatLine(1, SAM_S, SAID[i].substring(0, RoomWire.CHAT_MAX).trim())), List.of(), false, false));
            noneCut("chat " + c + " " + i);
            done();
        }
        assertEquals("nothing cut", "", String.join("\n", cut));
    }

    // ---------------------------------------------------------------- subtitles beside the chat while it shows (owner 2026-12-18)

    /** The subtitles' own view with [lines] as one cue, drawn by Media3 as the player gives it: PlayerView's cues first, then the
     *  player's own listener ([PlayerActivity.cuesCame]). No lines: the cue has ended. */
    private androidx.media3.ui.SubtitleView subs(String... lines) {
        return subs(lines.length == 0 ? null : new Cue.Builder().setText(String.join("\n", lines)).build());
    }

    private androidx.media3.ui.SubtitleView subs(Cue cue, Cue... more) {
        return subs(0, cue, more);
    }

    private androidx.media3.ui.SubtitleView subs(long presentationTimeUs, Cue cue, Cue... more) {
        PlayerView v = getField(player, "view");
        androidx.media3.ui.SubtitleView sv = v.getSubtitleView();
        callInstanceMethod(player, "useSubtitleAppearance", ClassParameter.from(androidx.media3.ui.SubtitleView.class, sv)); // the app's look
        View shutter = v.findViewById(androidx.media3.ui.R.id.exo_shutter);
        if (shutter != null) shutter.setVisibility(View.GONE);
        ViewGroup screen = getField(player, "screen");
        if (screen.indexOfChild(v) == 0) { // over the still that stands in for the picture
            screen.removeView(v);
            screen.addView(v, 1, new FrameLayout.LayoutParams(-1, -1));
            v.setBackgroundColor(0);
            callInstanceMethod(player, "placeCaptions"); // as the frame's first layout does on the TV (its listener is onCreate's)
        }
        List<Cue> cues = new ArrayList<>();
        if (cue != null) cues.add(cue);
        cues.addAll(Arrays.asList(more));
        CueGroup group = new CueGroup(cues, presentationTimeUs);
        decoder.currentCues = group;
        sv.setCues(group.cues);
        callInstanceMethod(player, "cuesCame", ClassParameter.from(List.class, group.cues));
        idle(20);
        return sv;
    }

    /** The subtitles' box, in screen px: where Media3 lays out their cues. */
    private int[] subsBox(androidx.media3.ui.SubtitleView sv) {
        int x = at(sv)[0];
        return new int[]{x + sv.getPaddingLeft(), x + sv.getWidth() - sv.getPaddingRight()};
    }

    /** Where Media3 drew the words of cue [n] (its lines' outer edges), in screen px, from its painter after a draw. */
    private int[] ink(androidx.media3.ui.SubtitleView sv, int n) {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        View out = sv.getChildAt(0);
        Object painter = ((List<?>) getField(out, "painters")).get(n);
        android.text.StaticLayout t = getField(painter, "textLayout");
        int left = getField(painter, "textLeft"), l = Integer.MAX_VALUE, r = Integer.MIN_VALUE;
        for (int i = 0; i < t.getLineCount(); i++) { l = Math.min(l, left + (int) t.getLineLeft(i)); r = Math.max(r, left + (int) Math.ceil(t.getLineRight(i))); }
        int x = at(out)[0];
        return new int[]{x + l, x + r};
    }
    private int[] ink(androidx.media3.ui.SubtitleView sv) { return ink(sv, 0); }

    private static void assertCentred(String what, int[] ink) {
        System.out.println(what + ": " + Arrays.toString(ink));
        assertEquals(what + ": centred on the screen " + Arrays.toString(ink), 960, (ink[0] + ink[1]) / 2f, 2);
    }

    /** The design's chat (sonnet-5-5-xhigh, short-c-centre-unless-touching.png): one going out, two at 50 characters or less. */
    private static List<ChatLine> designChat(long from) {
        return List.of(new ChatLine(from, SAM_S, "here we go"), new ChatLine(from + 1, PRIYA_S, "did you see the clock on the wall behind him?"),
            new ChatLine(from + 2, MAYA_HOST, "pausing for snacks, does anybody want some?"));
    }

    private RoomPlay chatting(List<ChatLine> chat) { return play(people(false, W), null, null, null, chat, List.of(), false, false); }

    /** The owner's look for the design frames: yellow, no box. */
    private static void yellow() {
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("subColor", "yellow").putBoolean("subBackground", false).commit();
    }

    /** No chat on screen: a room's subtitles are the normal player's, full width, centred, at both bottom corners; the same frame
     *  as the player on its own. */
    @Test public void withNoChatTheSubtitlesAreTheNormalPlayers() throws Exception {
        animations(false);
        yellow();
        String[] two = {"Cooper, this is no time for caution.", "We have to leave now."};
        int[] alone;
        open(null, false);
        androidx.media3.ui.SubtitleView sv = subs(two);
        alone = ink(sv);
        assertCentred("the normal player", alone);
        assertArrayEquals(new int[]{0, 1920}, subsBox(sv));
        shot("subs-c-normal-player");
        host.finish();
        for (ChatCorner c : new ChatCorner[]{ChatCorner.BOTTOM_LEFT, ChatCorner.BOTTOM_RIGHT}) {
            open(plain(false), false);
            layer().pickCorner(c);
            sv = subs(two);
            assertArrayEquals(c + ": full width", new int[]{0, 1920}, subsBox(sv));
            assertArrayEquals(c + ": where the normal player draws them", alone, ink(sv));
            assertEquals(c + ": the cue as the file has it", Cue.DIMEN_UNSET, ((Cue) ((List<?>) getField(sv.getChildAt(0), "cues")).get(0)).position, 0);
            if (c == ChatCorner.BOTTOM_LEFT) shot("subs-c-nochat");
            done();
        }
    }

    /** A message while a cue that stays clear of the chat is up: it shows at once and that cue does not move; the next cue goes by
     *  rule (c), centred unless that reaches into the zone (64 px right of the chat to 56 px from the right), then its left edge on
     *  the zone's; a short one stays centred. The design's frames, two lines and one. */
    @Test public void aMessageMovesOnlyTheNextCue() throws Exception {
        animations(false);
        yellow();
        TEXT = true; // a subtitle track on, as on the TV: the chat has no shade and the tight shadow
        open(plain(false), false);
        androidx.media3.ui.SubtitleView sv = subs("He's here.");
        int[] before = ink(sv);
        assertCentred("a short cue", before);
        assertFalse("clear of the chat: nothing waits", layer().getSubsTouch());
        RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
        idle(50);
        assertNotNull("the message shows at once", find(chatBox(), "pausing for snacks, does anybody want some?"));
        assertArrayEquals("the cue up did not move", before, ink(sv));
        assertTrue(layer().getChatUp());
        // The next cue: two lines, wider than the centre allows.
        sv = subs("Cooper, this is no time for caution.", "We have to leave now.");
        int[] two = ink(sv);
        System.out.println("two lines beside the chat: " + Arrays.toString(two));
        assertTrue("its left edge on the zone's, 64 px from the chat (576) " + Arrays.toString(two), two[0] >= 640 && two[0] <= 640 + 20);
        assertTrue("clear of the far inset", two[1] <= 1920 - 56);
        View window = getField(layer(), "chatWindow");
        assertEquals("the chat keeps its corner", 0f, window.getTranslationY(), 0);
        shot("subs-c-2line");
        sv = subs("Gentlemen, what are the four pillars?");
        int[] one = ink(sv);
        System.out.println("one line beside the chat: " + Arrays.toString(one));
        assertTrue("one line: on the zone's edge " + Arrays.toString(one), one[0] >= 640 && one[0] <= 640 + 20);
        shot("subs-c-1line");
        sv = subs("He's here.");
        assertCentred("a short cue with the chat up", ink(sv));
        done();
    }

    /** A message while a cue that reaches into the chat's corner is up: it waits for that cue to end and shows as it does, and the
     *  next cue goes beside it. Never longer than 4 s: then it shows, the chat raised just over that cue until it ends. */
    @Test public void aCueThatReachesTheChatHoldsTheNewLine() throws Exception {
        animations(false);
        open(plain(false), false);
        androidx.media3.ui.SubtitleView sv = subs("We have to leave before the window closes.");
        int[] wide = ink(sv);
        assertCentred("the wide cue", wide);
        assertTrue("it reaches past 640", wide[0] < 640);
        assertTrue(layer().getSubsTouch());
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(1500);
        assertNull("waiting for the cue", find(chatBox(), "did you see that??"));
        assertTrue("the chat counts as up", layer().getChatUp());
        assertArrayEquals("the cue did not move", wide, ink(sv));
        subs(); // the cue ends
        assertNotNull("shown as the cue ends", find(chatBox(), "did you see that??"));
        sv = subs("We have to leave before the window closes.");
        int[] next = ink(sv);
        assertTrue("the next one beside it " + Arrays.toString(next), next[0] >= 640);
        assertFalse(layer().getSubsTouch());
        done();
        // The cap: a long cue, 4 s.
        open(plain(false), false);
        sv = subs("We have to leave before the window closes.");
        int top = 1080 - 120; // where the cue's words start, its gap included (the rig has no tracks to measure)
        captionTop(top);
        cueTop(top, top);
        View window = getField(layer(), "chatWindow");
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(3900);
        assertNull("still waiting at 3.9 s", find(chatBox(), "did you see that??"));
        setField(layer(), "touchTop", top); // the player's measure of the cue that reaches the chat (the rig has no track to measure)
        idle(200);
        assertNotNull("shown at 4 s", find(chatBox(), "did you see that??"));
        int floor = window.getBottom() - 12;
        assertEquals("raised to end 24 px over the cue's words", top - 8, floor + (int) window.getTranslationY());
        sv = subs("Cooper, this is no time for caution.");
        assertTrue("the next one beside it", ink(sv)[0] >= 640);
        assertEquals("and the chat back down", 0f, window.getTranslationY(), 0);
        done();
    }

    /** A line that waited for a cue gets its own 6 s on screen from when it shows (review M1): the room keeps it 6 s and the 4 s
     *  a wait can take (RoomSocialTest), and the layer times the row itself. Here it waits 3 s, so it is up until 9 s. */
    @Test public void aLineThatWaitedIsUpItsOwnSixSeconds() throws Exception {
        animations(false);
        open(plain(false), false);
        subs("We have to leave before the window closes.");
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(3_000);
        subs(); // the cue ends: the line shows
        assertNotNull(find(chatBox(), "did you see that??"));
        idle(5_800);
        assertNotNull("still up 5.8 s after it showed (8.8 s after it came)", find(chatBox(), "did you see that??"));
        idle(800);
        assertNull("gone 6 s after it showed", rowOf("did you see that??"));
        done();
    }

    /** The row for [words] while it is up and not fading out. */
    private View rowOf(String words) {
        View v = find(chatBox(), words);
        while (v != null && v.getParent() != chatBox()) v = (View) v.getParent();
        return v == null || v.getAlpha() < 1f || ((List<?>) getField(layer(), "fading")).contains(v) ? null : v;
    }

    /** The chat rises only over the foot cues that reach it, measured on their own (review M2): a sign at the top up with them
     *  does not throw it up the screen. Never higher than it ever rose over subtitles: past the middle of the screen it keeps its
     *  corner. A sign placed in the lower half above the chat window is not in its way: no raise, no move. */
    @Test public void theChatRisesOnlyOverTheFootCueThatReachesIt() throws Exception {
        animations(false);
        yellow();
        TEXT = true;
        open(plain(false), false);
        View window = getField(layer(), "chatWindow");
        androidx.media3.ui.SubtitleView sv = subs(topCue("[ COOPER STATION, 2091 ]"), new Cue.Builder().setText("We have to leave before the window closes.").build());
        assertTrue(layer().getSubsTouch());
        Integer foot = layer().getTouchTop();
        System.out.println("touching foot cue starts at " + foot + "; all cues up start at " + getField(layer(), "nowTop"));
        assertNotNull(foot);
        assertTrue("the foot cue's own top, not the sign's " + foot, foot > 1080 / 2);
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, List.of(), List.of(new Reaction(1, PRIYA_S, 1)), false, false));
        idle(50);
        int floor = window.getBottom() - 12;
        assertEquals("just over the foot cue", foot - 8, floor + (int) window.getTranslationY());
        shot("subs-c-raised");
        done();
        // A foot cue so tall it starts above the middle: the chat keeps its corner.
        open(plain(false), false);
        window = getField(layer(), "chatWindow");
        // Dialogue prefixes preserve the file's ten lines through caption reflow.
        subs("- We have to leave before the window closes.", "- Is the hatch ready?", "- Almost.", "- How much time?",
            "- Ten seconds.", "- Check your helmet.", "- It’s locked.", "- Take my hand.", "- Ready?", "- Go.");
        assertTrue(layer().getSubsTouch());
        assertTrue("it starts above the middle " + layer().getTouchTop(), layer().getTouchTop() < 1080 / 2);
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, List.of(), List.of(new Reaction(1, PRIYA_S, 1)), false, false));
        idle(50);
        assertEquals("no raise past the middle", 0f, window.getTranslationY(), 0);
        done();
        // A sign the file puts at 60% (above the chat window, which starts at y 762): not in the chat's way.
        open(plain(false), false);
        window = getField(layer(), "chatWindow");
        Cue sign = new Cue.Builder().setText("ENDURANCE MISSION CONTROL, LEVEL FOUR").setLine(0.6f, Cue.LINE_TYPE_FRACTION)
            .setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE).build();
        sv = subs(sign);
        assertFalse("a sign above the chat window reaches nothing", layer().getSubsTouch());
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, designChat(1), List.of(new Reaction(1, PRIYA_S, 1)), false, false));
        idle(50);
        assertNotNull("lines show at once", find(chatBox(), "pausing for snacks, does anybody want some?"));
        assertEquals("no raise", 0f, window.getTranslationY(), 0);
        sv = subs(sign);
        assertCentred("with the chat up, the sign stays as the file has it", ink(sv));
        Cue low = sign.buildUpon().setLine(0.9f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build();
        assertTrue("one the file puts at the foot goes beside it", ink(subs(low))[0] >= 640);
        done();
    }

    /** A cue up keeps its place while another joins it (review S1): a wide cue up, a message waiting for it, and a second
     *  speaker's line joining it: the first does not move. The next cue on its own goes beside the chat. */
    @Test public void aCueUpKeepsItsPlaceWhenAnotherJoinsIt() throws Exception {
        animations(false);
        open(plain(false), false);
        String wide = "We have to leave before the window closes.";
        androidx.media3.ui.SubtitleView sv = subs(wide);
        int[] first = ink(sv);
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(50);
        assertTrue("the chat counts as up (a line waits)", layer().getChatUp());
        sv = subs(new Cue.Builder().setText(wide).build(), new Cue.Builder().setText("No. We wait.").build()); // the same cue, a new object
        assertArrayEquals("the first stays where it was", first, ink(sv, 0));
        subs(new Cue.Builder().setText("No. We wait.").build()); // the first ends
        assertNotNull("the line shows as it ends", find(chatBox(), "did you see that??"));
        sv = subs(wide);
        assertTrue("the next cue on its own goes beside it", ink(sv)[0] >= 640);
        done();
    }

    /** The chat hidden under the controls is not up for the subtitles (review S3): 2 s after they come, cues are centred. */
    @Test public void cuesAreCentredWhileTheControlsHideTheChat() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(50);
        assertTrue(layer().getChatUp());
        controls(button("playPause"));
        idle(2_100);
        assertFalse("hidden under the controls: not up", layer().getChatUp());
        assertCentred("a cue now", ink(subs("We have to leave before the window closes.")));
        done();
    }

    /** A reaction line raising the chat over the cue ends a message's wait (review S6); a waiting message that leaves the room's
     *  list ends it too (N5). */
    @Test public void aReactionEndsTheWait() throws Exception {
        animations(false);
        open(plain(false), false);
        subs("We have to leave before the window closes.");
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(500);
        assertNull("waiting", find(chatBox(), "did you see that??"));
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, List.of(new ChatLine(1, PRIYA_S, "did you see that??")),
            List.of(new Reaction(2, SAM_S, 1)), false, false));
        idle(50);
        assertNotNull("shown with the reaction", find(chatBox(), "did you see that??"));
        done();
        open(plain(false), false);
        subs("We have to leave before the window closes.");
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(500);
        assertTrue((long) getField(layer(), "holdTill") > 0);
        RoomPlayUi.INSTANCE.show(chatting(List.of())); // its sender muted
        idle(50);
        assertEquals("nothing waits any more", 0L, (long) getField(layer(), "holdTill"));
        done();
    }

    /** The chat's last line goes (6 s) and 2 s more: cues after that are centred again; one in those 2 s still goes beside it. */
    @Test public void theChatGoingPutsTheNextCueBackInTheCentre() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
        idle(50);
        androidx.media3.ui.SubtitleView sv = subs("We have to leave before the window closes.");
        assertTrue(ink(sv)[0] >= 640);
        idle(6_000 + 1_000);
        assertNull("the line has gone", find(chatBox(), "did you see that??"));
        subs();
        sv = subs("We have to leave before the window closes.");
        assertTrue("1 s after: still beside it", ink(sv)[0] >= 640);
        idle(1_200);
        assertFalse(layer().getChatUp());
        subs(); // that cue ends (the same words with no gap are the same cue, and keep their place)
        sv = subs("We have to leave before the window closes.");
        assertCentred("2 s after: centred again", ink(sv));
        done();
    }

    /** Bottom Right mirrors it: a wide cue's right edge on the zone's, 64 px left of the chat (x 1344); a short one centred. The
     *  design's frame, the picture mirrored as the design's is. */
    @Test public void bottomRightMirrorsTheRule() throws Exception {
        animations(false);
        yellow();
        TEXT = true;
        String[] cues = {"Cooper, this is no time for caution.\nWe have to leave now.", "Gentlemen, what are the four pillars?"};
        for (int n = 0; n < 2; n++) {
            open(plain(false), false);
            layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
            Bitmap still = art("back.jpg");
            if (still != null) {
                android.graphics.Matrix flip = new android.graphics.Matrix();
                flip.setScale(-1, 1);
                ImageView picture = (ImageView) ((ViewGroup) getField(player, "screen")).getChildAt(1);
                picture.setImageBitmap(Bitmap.createBitmap(still, 0, 0, still.getWidth(), still.getHeight(), flip, false));
            }
            RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
            idle(50);
            androidx.media3.ui.SubtitleView sv = subs(cues[n]);
            int[] i = ink(sv);
            System.out.println("Bottom Right, cue " + n + ": " + Arrays.toString(i));
            assertTrue("its right edge on the zone's " + Arrays.toString(i), i[1] <= 1280 && i[1] >= 1280 - 20);
            assertTrue("clear of the far inset", i[0] >= 56);
            shot("subs-c-bottom-right-" + (n == 0 ? "2line" : "1line"));
            done();
        }
        open(plain(false), false);
        layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
        RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
        idle(50);
        assertCentred("Bottom Right, a short cue", ink(subs("He's here.")));
        done();
    }

    /** Hide Chat: lines never show, so nothing waits and every cue is the normal player's. On your own and with the chat at the top
     *  the same. */
    @Test public void hideChatAndTheTopCornersLeaveTheSubtitlesAlone() throws Exception {
        animations(false);
        open(play(people(false, W), null, null, null, List.of(), List.of(), true, false), false);
        androidx.media3.ui.SubtitleView sv = subs("We have to leave before the window closes.");
        assertFalse("Hide Chat: nothing to keep clear of", layer().getSubsTouch());
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, List.of(new ChatLine(1, PRIYA_S, "did you see that??")), List.of(), true, false));
        idle(50);
        assertCentred("Hide Chat", ink(subs("We have to leave before the window closes.")));
        done();
        for (ChatCorner c : new ChatCorner[]{ChatCorner.TOP_LEFT, ChatCorner.TOP_RIGHT}) {
            open(plain(false), false);
            layer().pickCorner(c);
            RoomPlayUi.INSTANCE.show(chatting(List.of(new ChatLine(1, PRIYA_S, "did you see that??"))));
            idle(50);
            assertNotNull(c + ": shown", find(chatBox(), "did you see that??"));
            assertCentred(c.toString(), ink(subs("We have to leave before the window closes.")));
            done();
        }
        open(new RoomPlay(List.of()), false);
        assertCentred("on your own", ink(subs("We have to leave before the window closes.")));
        done();
    }

    /** A cue the file puts at the top is never moved sideways by the chat (the design's one-line fix): centred on the screen, while
     *  the bottom cue beside it goes by the rule. */
    @Test public void aTopCueIsNeverPushedSideways() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
        idle(50);
        androidx.media3.ui.SubtitleView sv = subs(topCue("[ COOPER STATION, 2091 ]"), new Cue.Builder().setText("We have to leave before the window closes.").build());
        assertCentred("the top cue", ink(sv, 0));
        assertTrue("the bottom one beside the chat", ink(sv, 1)[0] >= 640);
        done();
    }

    /** A picture cue (PGS) at the foot moves into the zone the same way, smaller only when wider than the zone; one at the top stays. */
    @Test public void aPictureCueMovesIntoTheZone() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
        idle(50);
        Bitmap pic = Bitmap.createBitmap(40, 4, Bitmap.Config.ARGB_8888);
        Cue pgs = new Cue.Builder().setBitmap(pic).setPosition(0.25f).setPositionAnchor(Cue.ANCHOR_TYPE_START)
            .setLine(0.85f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).setSize(0.5f).setBitmapHeight(0.05f).build();
        androidx.media3.ui.SubtitleView sv = subs(pgs);
        Cue shown = (Cue) ((List<?>) getField(sv.getChildAt(0), "cues")).get(0);
        assertEquals("its left edge on the zone's", 640f / 1920, shown.position, 0.001f);
        assertEquals("its own width", 0.5f, shown.size, 0.001f);
        assertEquals("its own height", 0.05f, shown.bitmapHeight, 0.001f);
        Cue wide = pgs.buildUpon().setPosition(0.05f).setSize(0.9f).build();
        shown = (Cue) ((List<?>) getField(subs(wide).getChildAt(0), "cues")).get(0);
        float zone = (1920 - 56 - 640) / 1920f;
        assertEquals("as wide as the zone", zone, shown.size, 0.001f);
        assertEquals("the same shape", 0.05f * zone / 0.9f, shown.bitmapHeight, 0.001f);
        assertEquals("its foot where it was", 0.85f + 0.05f, shown.line + shown.bitmapHeight, 0.001f);
        Cue high = pgs.buildUpon().setLine(0.1f, Cue.LINE_TYPE_FRACTION).build();
        assertEquals("one at the top: as the file has it", 0.25f, ((Cue) ((List<?>) getField(subs(high).getChildAt(0), "cues")).get(0)).position, 0);
        done();
    }

    /** The party over with a cue beside the chat up: an equal gapless update stays there; a new cue returns to the middle. */
    @Test public void theNextCueIsCentredWhenThePartyEnds() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
        idle(50);
        Cue first = new Cue.Builder().setText("We have to leave before the window closes.").build();
        androidx.media3.ui.SubtitleView sv = subs(1_000_000L, first);
        int[] beside = ink(sv);
        assertTrue(beside[0] >= 640);
        RoomPlayUi.INSTANCE.show(null);
        idle(50);
        assertArrayEquals("the cue up stays", beside, ink(sv));
        subs(4_000_000L, first.buildUpon().build());
        assertArrayEquals("the equal cue without a gap stays", beside, ink(sv));
        subs(7_000_000L, first.buildUpon().setText("We have to leave before the doors close.").build());
        assertCentred("the next one", ink(sv));
        host.finish();
    }

    /** Beside the chat in a pillarboxed picture (a 4:3 film, its frame 1440 px wide from x 240): the zone still starts 640 px from
     *  the screen's left, and ends at the frame's own right edge. */
    @Test public void subtitlesBesideTheChatInAPillarbox() throws Exception {
        animations(false);
        open(plain(false), false);
        androidx.media3.ui.AspectRatioFrameLayout frame = ((View) getField(player, "view")).findViewById(androidx.media3.ui.R.id.exo_content_frame);
        frame.setAspectRatio(4f / 3);
        idle(100);
        callInstanceMethod(player, "placeCaptions"); // what the frame's resize sets off in the player (its listener is onCreate's)
        idle(50);
        assertEquals("the frame, pillarboxed", 240, at(frame)[0]);
        assertEquals(1440, frame.getWidth());
        RoomPlayUi.INSTANCE.show(chatting(designChat(1)));
        idle(50);
        int[] i = ink(subs("We have to leave before the window closes."));
        assertTrue("beside the chat, in the frame " + Arrays.toString(i), i[0] >= 640 && i[0] <= 660 && i[1] <= 240 + 1440);
        done();
    }

    // ---------------------------------------------------------------- Chat Position (owner 2026-12-17)

    private android.graphics.Rect boxOf(View v) { int[] a = at(v); return new android.graphics.Rect(a[0], a[1], a[0] + v.getWidth(), a[1] + v.getHeight()); }

    /** Each corner: the chat window 56 px in from its two edges (at the top, 24 px under the pill row, so a wait pill never covers
     *  it); the faces on the far side, mirrored to the top left under "Ends at" for the right corners, with the controls up and
     *  down; the subtitles beside a bottom chat (mirrored for Bottom Right) and full width for a top one. Frames for each: a full
     *  window with subtitles on, the same with a wait pill up, and the controls up. */
    @Test public void chatPositions() throws Exception {
        animations(false);
        List<ChatLine> talk = new ArrayList<>(talk(8));
        int i = 0;
        for (ChatCorner c : ChatCorner.values()) {
            String name = new String[]{"bottom-left", "bottom-right", "top-left", "top-right"}[i++];
            // A full window, subtitles on.
            open(play(people(false, W), null, null, null, List.of(), List.of(), false, false), false);
            layer().pickCorner(c);
            captionTop(832);
            List<ChatLine> said = new ArrayList<>();
            for (ChatLine l : talk) { said.add(l); RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, new ArrayList<>(said), List.of(), false, false)); idle(20); }
            androidx.media3.ui.SubtitleView sv = subs("Cooper, this is no time for caution."); // a cue that comes while the chat shows
            idle(50);
            View window = getField(layer(), "chatWindow");
            android.graphics.Rect w = boxOf(window);
            assertEquals(c + ": the window's size", 2 * (260 + 6), w.width());
            if (c.getRight()) assertEquals(c + ": the words 56 px from the right", 1920 - 56, w.right - 12);
            else assertEquals(c + ": 53 px from the left (its discs 56)", 53, w.left);
            if (c.getTop()) assertEquals(c + ": 24 px under the pill row", 52 + 80 + 24, w.top);
            else assertEquals(c + ": its floor 56 px up", 1080 - 56, w.bottom - 12);
            assertEquals(View.VISIBLE, chatBox().getVisibility());
            View faces = getField(layer(), "stackBox");
            android.graphics.Rect f = boxOf(faces);
            if (c.getRight()) { assertEquals(c + ": faces at the left", 52, f.left); assertEquals(c + ": under Ends at", 112, f.top); }
            else { assertEquals(c + ": faces at the right", 1920 - 52, f.right); assertEquals(52, f.top); }
            assertFalse(c + ": chat clear of the faces", android.graphics.Rect.intersects(w, f));
            assertArrayEquals(c + ": the subtitles' view full width", new int[]{0, 1920}, subsBox(sv));
            int[] words = ink(sv);
            if (c.getTop()) assertCentred(c + ": subtitles centred", words);
            else if (c.getRight()) assertTrue(c + ": beside it, mirrored " + Arrays.toString(words), words[1] <= 1280);
            else assertTrue(c + ": beside it " + Arrays.toString(words), words[0] >= 640);
            shot("chatpos-" + name);
            done();
            // A wait pill up: never over the chat.
            open(waitFor(true, List.of(W_PRIYA, W_SAM, W_JORDAN, W_ANA), List.of(W_ANA, W_LEO), false, null, null), false);
            layer().pickCorner(c);
            captionTop(832);
            subs("Cooper, this is no time for caution.");
            said.clear();
            for (ChatLine l : talk) { said.add(l); RoomPlay p = waitFor(true, List.of(W_PRIYA, W_SAM, W_JORDAN, W_ANA), List.of(W_ANA, W_LEO), false, null, null);
                RoomPlayUi.INSTANCE.show(new RoomPlay(p.getViewers(), null, null, p.getHold(), new ArrayList<>(said), List.of(), false, false, false, java.util.Set.of(), null, null, null, false)); idle(20); }
            idle(50);
            View row = getField(layer(), "waitRow");
            window = getField(layer(), "chatWindow");
            assertTrue(c + ": the chat up with the wait", chatBox().isShown());
            assertEquals(View.VISIBLE, row.getVisibility());
            assertTrue(c + ": under the pill row", boxOf(row).bottom + 24 <= boxOf(window).top || !c.getTop());
            for (int k = 0; k < ((ViewGroup) row).getChildCount(); k++) {
                View pill = ((ViewGroup) row).getChildAt(k);
                if (pill.getVisibility() == View.VISIBLE)
                    assertFalse(c + ": no pill over the chat " + boxOf(pill) + " " + boxOf(window), android.graphics.Rect.intersects(boxOf(pill), boxOf(window)));
            }
            shot("chatpos-" + name + "-wait");
            done();
            // The controls up: the faces stay where they were; Ends at clear of them.
            open(play(people(false, W), null, null, null, List.of(), List.of(), false, false), false);
            layer().pickCorner(c);
            idle(50);
            android.graphics.Rect before = boxOf(getField(layer(), "stackBox"));
            RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, List.of(), List.of(new Reaction(1, PRIYA_S, 1)), false, false));
            controls(button("playPause"));
            View ends = getField(player, "endsAt");
            View disc = ((ViewGroup) getField(layer(), "faces")).getChildAt(0);
            assertEquals(c + ": the faces did not move", before.top, boxOf(getField(layer(), "stackBox")).top);
            assertFalse(c + ": Ends at clear of the faces", android.graphics.Rect.intersects(boxOf(ends), boxOf(disc)));
            shot("chatpos-" + name + "-controls");
            done();
        }
    }

    /** The Chat menu's third row, Chat Position: the four corners in the app's list with the current one ticked; a pick is kept for
     *  this TV's profile and a new player opens with it. */
    @Test public void chatPositionIsPickedInTheChatMenuAndKept() throws Exception {
        open(plain(false), false);
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        TextView row = (TextView) root.findFocus();
        assertEquals("Chat Position", row.getText().toString());
        shot("chatpos-menu");
        row.performClick();
        idle(300);
        Dialog list = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(list.isShowing());
        for (String w : new String[]{"Chat Position", "Bottom Left", "Bottom Right", "Top Left", "Top Right"})
            assertNotNull(w, find(list.getWindow().getDecorView(), w));
        shotOver("chatpos-menu-list", list);
        ((View) find(list.getWindow().getDecorView(), "Top Right")).performClick();
        idle(300);
        assertEquals(ChatCorner.TOP_RIGHT, layer().getCorner());
        assertEquals("kept", "topRight", Settings.INSTANCE.chatPosition(player));
        done();
        open(plain(false), false);
        assertEquals("a new player opens with it", ChatCorner.TOP_RIGHT, layer().getCorner());
        done();
    }

    /** A second profile on this TV still gets Bottom Left; the first keeps its own pick. */
    @Test public void chatPositionIsPerProfile() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        Profile maya = Profiles.INSTANCE.add(app, "Maya", "key-m", Profiles.INSTANCE.getCOLORS()[0]);
        Profile sam = Profiles.INSTANCE.add(app, "Sam", "key-s", Profiles.INSTANCE.getCOLORS()[2]);
        Profiles.INSTANCE.setActive(app, maya.getId());
        open(plain(false), false);
        layer().pickCorner(ChatCorner.TOP_RIGHT);
        done();
        Profiles.INSTANCE.setActive(app, sam.getId());
        open(plain(false), false);
        assertEquals("another profile: Bottom Left", ChatCorner.BOTTOM_LEFT, layer().getCorner());
        done();
        Profiles.INSTANCE.setActive(app, maya.getId());
        open(plain(false), false);
        assertEquals("the first keeps its own", ChatCorner.TOP_RIGHT, layer().getCorner());
        done();
    }

    /** At the top, subtitles placed high on the picture (a sign, up into the chat's window) hide it; back down, it shows again. */
    @Test public void aHighSubtitleHidesATopChat() throws Exception {
        animations(false);
        List<ChatLine> two = talk(2);
        for (ChatCorner c : new ChatCorner[]{ChatCorner.TOP_LEFT, ChatCorner.TOP_RIGHT}) {
            open(play(people(false, W), null, null, null, List.of(), List.of(), false, false), false);
            layer().pickCorner(c);
            captionTop(832);
            RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, two, List.of(), false, false));
            idle(50);
            assertTrue(c + ": a low cue, the chat shows", chatBox().isShown());
            captionTop(300); // over the window (156 to 430 px)
            layer().subtitlesMoved();
            idle(50);
            assertFalse(c + ": a cue up in its window hides it", chatBox().isShown());
            captionTop(832);
            layer().subtitlesMoved();
            idle(50);
            assertTrue(c + ": back when it goes", chatBox().isShown());
            done();
        }
    }

    /** The chat's shade, subtitles off, in each corner: it starts at that corner's two edges, behind the words; frames for the
     *  designer. */
    @Test public void theChatShadeInEachCorner() throws Exception {
        animations(false);
        String[] names = {"bottom-left", "bottom-right", "top-left", "top-right"};
        for (ChatCorner c : ChatCorner.values()) {
            open(play(people(false, W), null, null, null, List.of(), List.of(), false, false), false);
            layer().pickCorner(c);
            RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, talk(3), List.of(), false, false));
            idle(600);
            View shade = getField(layer(), "chatShade");
            assertEquals(c + ": shown", View.VISIBLE, shade.getVisibility());
            // Its layout box (at() would follow the mirroring, which keeps the same box).
            android.graphics.Rect r = new android.graphics.Rect(shade.getLeft(), shade.getTop(), shade.getRight(), shade.getBottom());
            android.graphics.Rect w = boxOf(getField(layer(), "chatWindow"));
            assertEquals(c + ": from its side", c.getRight() ? 1920 : 0, c.getRight() ? r.right : r.left);
            assertEquals(c + ": from its edge", c.getTop() ? 0 : 1080, c.getTop() ? r.top : r.bottom);
            assertTrue(c + ": behind the words " + r + " " + w, r.contains(w.centerX(), w.centerY()));
            shot("chatpos-" + names[c.ordinal()] + "-shade");
            done();
        }
    }

    /** At Bottom Right the chat window rises over what is in that corner (lead, 2026-12-18): Skip Intro while it shows (raised with
     *  the controls), and the open React tray, with the controls up or down; the two never move for it, and it never overlaps
     *  either. Back down when they go. At Bottom Left nothing rises. One float, slid as the subtitles' lift is, without layout. */
    @Test public void bottomRightChatRisesOverSkipIntroAndTheTray() throws Exception {
        animations(false);
        List<ChatLine> said = List.of(new ChatLine(1, SAM_S, SAID[0].substring(0, RoomWire.CHAT_MAX).trim()), new ChatLine(2, PRIYA_S, "lights off!"));
        List<Reaction> love = List.of(new Reaction(1, PRIYA_S, 1));
        java.util.function.BiConsumer<String, View[]> clear = (what, over) -> {
            View window = getField(layer(), "chatWindow");
            assertTrue(what + ": the chat shows", chatBox().isShown());
            for (View v : over) if (v != null && v.isShown())
                assertFalse(what + ": the chat " + boxOf(window) + " clear of " + boxOf(v), android.graphics.Rect.intersects(boxOf(window), boxOf(v)));
        };
        // Skip Intro, the controls down: the chat's floor 28 px over its top.
        open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
        layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
        View skip = showSkip();
        int[] skipAt = box(skip);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, said, List.of(), false, false));
        idle(50);
        clear.accept("skip", new View[]{skip});
        assertEquals("28 px over Skip Intro", skipAt[1] - 28, at(chatBox())[1] + chatBox().getHeight());
        assertArrayEquals("Skip Intro did not move", skipAt, box(skip));
        shot("chatpos-bottom-right-skip");
        // The controls up: Skip Intro rises over the bar, and the reaction line over it.
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, said, love, false, false));
        controls(button("playPause"));
        clear.accept("skip, controls", new View[]{skip});
        shot("chatpos-bottom-right-skip-controls");
        // The tray over the dock (Skip Intro beside it): over both.
        layer().openTray(false);
        idle(50);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, said, List.of(love.get(0), new Reaction(2, SAM_S, 2)), false, false));
        idle(50);
        clear.accept("tray, controls", new View[]{tray(), skip});
        shot("chatpos-bottom-right-tray-controls");
        // Skip Intro gone, the tray closed: back down to its corner.
        layer().back();
        callInstanceMethod(player, "closeSkip", ClassParameter.from(boolean.class, true), ClassParameter.from(boolean.class, false),
            ClassParameter.from(boolean.class, true));
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        View window = getField(layer(), "chatWindow");
        assertEquals("down again", 0f, window.getTranslationY(), 0f);
        // The tray alone, the controls down: over it.
        layer().openTray(true);
        idle(50);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, said, love, false, false));
        idle(50);
        clear.accept("tray alone", new View[]{tray()});
        assertEquals("the tray did not move", 1080 - 40, box(tray())[3]);
        shot("chatpos-bottom-right-tray");
        // The slide: one animator on the window's translation, no layout while it runs.
        animations(true);
        callInstanceMethod(layer(), "closeAlone"); // the tray alone goes (no idle: the rig's looper would run the slide through)
        android.animation.ValueAnimator lift = getField(layer(), "lift");
        assertTrue("sliding down", lift.isRunning());
        assertFalse("no layout while it slides", window.isLayoutRequested());
        idle(400);
        assertEquals(0f, window.getTranslationY(), 0f);
        done();
        // Bottom Left, Skip Intro and the tray up: nothing to rise over there.
        animations(false);
        open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
        layer().pickCorner(ChatCorner.BOTTOM_LEFT);
        showSkip();
        layer().openTray(true);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, said, List.of(), false, false));
        idle(50);
        assertEquals("Bottom Left: no rise", 0f, ((View) getField(layer(), "chatWindow")).getTranslationY(), 0f);
        done();
    }

    /** Chat at Bottom Right beside one- and two-line subtitles (chat-subs.md's frames). */
    @Test public void bottomRightBesideSubtitleFrames() throws Exception {
        animations(false);
        String[][] cues = {{"Cooper, this is no time for caution."}, {"Cooper, this is no time for caution.", "We have to leave now."}};
        for (int n = 0; n < 2; n++) {
            open(play(people(false, W), null, null, null, List.of(), List.of(), false, false), false);
            layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
            captionTop(832);
            RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, talk(3), List.of(), false, false));
            idle(50);
            androidx.media3.ui.SubtitleView sv = subs(cues[n]);
            assertTrue(ink(sv)[1] <= 1280);
            shot("chatpos-bottom-right-" + (n + 1) + "line");
            done();
        }
    }

    // ---------------------------------------------------------------- Skip Intro beside the React tray (owner 2026-12-17)

    /** Skip Intro up, in the player's own place (PAD, PAD + 40 dp from the bottom right): the host's, in the intro. */
    private View showSkip() {
        View skip = getField(player, "skip");
        ((FrameLayout.LayoutParams) skip.getLayoutParams()).setMargins(0, 0, 96, 176);
        skip.requestLayout();
        setField(player, "segments", List.of(new IntroSegment("Intro", AT - 10_000, AT + 60_000)));
        callInstanceMethod(player, "checkSegments");
        idle(400);
        assertEquals("Skip Intro up", View.VISIBLE, skip.getVisibility());
        return skip;
    }

    private View tray() { return callInstanceMethod(layer(), "getTray"); }

    /** Skip Intro's box on the screen: left, top, right, bottom. */
    private int[] box(View v) { int[] a = at(v); return new int[]{a[0], a[1], a[0] + v.getWidth(), a[1] + v.getHeight()}; }

    /** Where Skip Intro sits beside the tray: its right edge 16 px left of the tray's, centred on it. */
    private void assertBesideTray(String what, View skip) {
        int[] s = box(skip), t = box(tray());
        assertEquals(what + ": 16 px left of the tray", t[0] - 16, s[2]);
        assertEquals(what + ": centred on it", (t[1] + t[3]) / 2, (s[1] + s[3]) / 2, 1);
        System.out.println("skip beside " + what + ": skip " + Arrays.toString(s) + ", tray " + Arrays.toString(t));
    }

    @Test public void skipIntroSitsLeftOfTheOpenTray() throws Exception {
        animations(false);
        open(plain(true), false);
        controls(button("playPause"));
        View skip = showSkip();
        int[] raised = box(skip);
        assertEquals("raised over the bar, as the room's dock always had it", 1080 - 176 - 98 - skip.getHeight(), raised[1]);
        assertEquals(1824, raised[2]);
        shot("skip-left-0-closed");
        // The tray over the dock: at once with animations off.
        layer().openTray(false);
        int[] now = box(skip);
        idle(1200); // the skip task's ticks: the tray no longer hides it
        assertEquals("still up", View.VISIBLE, skip.getVisibility());
        assertArrayEquals("there at once", now, box(skip));
        assertBesideTray("with the bar", skip);
        shot("skip-left-1-tray");
        // Closed: back where it was.
        layer().back();
        assertArrayEquals("its usual place", raised, box(skip));
        // The tray alone, the controls down.
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        int[] rest = box(skip);
        assertEquals("over the picture", 1080 - 176 - skip.getHeight(), rest[1]);
        layer().openTray(true);
        idle(50);
        assertBesideTray("alone", skip);
        shot("skip-left-2-tray-alone");
        keyFocused(KeyEvent.KEYCODE_DPAD_DOWN); // the tray alone goes
        assertArrayEquals("its usual place", rest, box(skip));
        done();
        animations(true);
    }

    /** Left from the first reaction reaches Skip Intro; Right from it goes back; OK on it skips as usual. */
    @Test public void leftFromTheFirstReactionReachesSkipIntro() throws Exception {
        animations(false);
        for (boolean alone : new boolean[]{false, true}) {
            open(plain(true), false);
            if (!alone) controls(button("playPause"));
            View skip = showSkip();
            layer().openTray(alone);
            idle(50);
            assertTrue("on the first reaction", tile(0).isFocused());
            keyFocused(KeyEvent.KEYCODE_DPAD_LEFT);
            View button = ((ViewGroup) skip).getChildAt(0);
            assertTrue((alone ? "alone" : "with the bar") + ": Left reaches Skip Intro", button.isFocused());
            assertEquals("the tray stays open", tray(), ((ViewGroup) getField(layer(), "panelBox")).getChildAt(0));
            keyFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
            assertTrue("Right goes back to the first reaction", tile(0).isFocused());
            keyFocused(KeyEvent.KEYCODE_DPAD_LEFT);
            assertTrue(button.isFocused());
            calls.clear();
            keyFocused(KeyEvent.KEYCODE_DPAD_CENTER);
            assertTrue("OK skips as usual", calls.contains("seekTo"));
            assertTrue("and the remote stays on the tray", tile(0).isFocused());
            done();
        }
        animations(true);
    }

    /** The move is one 150 ms animation, decelerating, retargeted from where it is when the tray closes mid-way; first and last
     *  frames for the report. */
    @Test public void skipIntroSlidesBesideTheTray() throws Exception {
        animations(false);
        open(plain(true), false);
        controls(button("playPause"));
        View skip = showSkip();
        int[] raised = box(skip);
        animations(true);
        layer().openTray(false);
        android.animation.ValueAnimator slide = callInstanceMethod(player, "getSkipSlide");
        assertTrue("sliding", slide.isRunning());
        assertEquals(150, slide.getDuration());
        slide.setCurrentPlayTime(0);
        tray().animate().cancel(); tray().setAlpha(0f); tray().setTranslationY(18); // the tray's own rise, at its start
        assertArrayEquals("first frame: where it was", raised, box(skip));
        shotNow("skip-left-slide-first");
        slide.setCurrentPlayTime(75);
        float midX = skip.getTranslationX();
        assertTrue("decelerating: past half way at half time, " + midX, midX < (16 + 1256 - 16 - 1824) / 2f && midX > 1256 - 16 - 1824);
        assertFalse("no layout while it slides", skip.isLayoutRequested());
        // The tray closes mid-slide: back from here.
        layer().back();
        assertTrue(slide.isRunning());
        assertEquals("from where it was", midX, skip.getTranslationX(), 0.5f);
        slide.setCurrentPlayTime(150);
        assertArrayEquals("back in its place", raised, box(skip));
        layer().openTray(false);
        slide.setCurrentPlayTime(150);
        idle(20);
        tray().animate().cancel(); tray().setAlpha(1f); tray().setTranslationY(0);
        assertBesideTray("last frame", skip);
        shotNow("skip-left-slide-last");
        idle(400);
        assertFalse("nothing runs at rest", slide.isRunning());
        done();
    }

    // ---------------------------------------------------------------- P4: chat

    private static List<ChatLine> lines(int n) {
        Object[][] all = {{MAYA_HOST, "wait, what?"}, {SAM_S, "no way"}, {PRIYA_S, "That was the best scene in the whole movie, I can’t even"},
            {SAM_S, "here we go 🍿"}, {PRIYA_S, "lights off!"}, {MAYA_HOST, "did you see that??"}};
        List<ChatLine> out = new ArrayList<>();
        if (n == 6) { // the burst: six lines, more than the window holds
            Object[][] burst = {{SAM_S, "here we go 🍿"}, {PRIYA_S, "lights off!"}, {MAYA_HOST, "wait, what?"}, {SAM_S, "no way"},
                {PRIYA_S, "That was the best scene in the whole movie, I can’t even"}, {MAYA_HOST, "again!!"}};
            for (int i = 0; i < 6; i++) out.add(new ChatLine(i + 1, (Seat) burst[i][0], (String) burst[i][1]));
        } else for (int i = 0; i < n; i++) out.add(new ChatLine(i + 1, (Seat) all[3 + i][0], (String) all[3 + i][1]));
        return out;
    }

    /** Realistic sentences, each cut to the chat's limit (RoomWire.CHAT_MAX, 50 characters) where it is used. */
    private static final String[] SAID = {
        "Wait, did anyone else notice the clock on the wall behind him? It was stopped at the exact same time as before, I swear.",
        "Okay I need to pause for a second and grab some snacks, does anybody want me to wait or should I just catch up later on?",
        "This soundtrack is honestly incredible, the organ in this scene gives me chills every single time I watch it with friends.",
        "I still don't understand how the time dilation works on that planet, can someone explain it to me after the movie ends?",
        "Matthew McConaughey crying while watching the messages from his kids is the saddest scene in the whole film, no question.",
        "Remember when we saw this in the theater and the bass was so loud that the seats were shaking during the launch sequence?",
        "My favorite character is definitely TARS, the robot with the adjustable humor setting, he steals every scene he's in here.",
        "Who thought it was a good idea to send them through a wormhole with only a few months of supplies and a robot for company?",
        "Hold on, my internet just dropped for a moment, did I miss anything important while the screen was frozen on my end here?",
        "The docking scene is coming up soon and it's my favorite part of the movie, get ready everyone, it's absolutely incredible.",
        "Honestly the visual effects still hold up today, which is wild considering how many years ago this movie came out in 2014.",
        "Brand's speech about love being the one thing that transcends time and space always divides people, what do you all think?"};

    /** Chat at 50 characters, 2 lines (owner 2026-12-18, the column 260 dp): realistic sentences cut to the limit all fit in the
     *  column's two lines (472 px of 29 px words) with no ellipsis; with letters 10% wider they fit up to 54, with 8% (a TV's are
     *  4 to 7%) 30 sentences, two of them in capitals, up to 50 (the measure, in the report). Three at the limit, with subtitles on,
     *  for the report's height. */
    @Test public void chatAtTheLimit() throws Exception {
        animations(false);
        String[] said = SAID;
        for (String full : said) {
            String t = full.substring(0, RoomWire.CHAT_MAX).trim();
            open(plain(false), false);
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(new ChatLine(1, SAM_S, t)), List.of(), false, false));
            idle(50);
            TextView v = (TextView) find(root, t);
            assertTrue(t + ": two lines at most", v.getLineCount() <= 2);
            assertEquals(t + ": not cut", 0, v.getLayout().getEllipsisCount(v.getLineCount() - 1));
            if (full == said[0]) shot("P4-chat-limit");
            done();
        }
        for (String subs : new String[]{"", "-subs"}) {
            open(plain(false), false);
            if (!subs.isEmpty()) captions();
            List<ChatLine> three = List.of(new ChatLine(1, SAM_S, said[0].substring(0, RoomWire.CHAT_MAX).trim()),
                new ChatLine(2, PRIYA_S, said[1].substring(0, RoomWire.CHAT_MAX).trim()), new ChatLine(3, MAYA_HOST, said[2].substring(0, RoomWire.CHAT_MAX).trim()));
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, three, List.of(), false, false));
            idle(50);
            View box = chatBox();
            assertEquals("three 2-line messages: 351 px", 351, box.getHeight());
            assertEquals("ends on its floor, its corner (the subtitles are beside it)", 1080 - 56, at(box)[1] + box.getHeight());
            shot("P4-chat-3xlimit" + subs);
            done();
        }
    }

    @Test public void chatLines() throws Exception {
        for (String subs : new String[]{"", "-subs"}) for (int n : new int[]{1, 3, 6}) {
            open(plain(false), false);
            if (!subs.isEmpty()) captions();
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, lines(n), List.of(), false, false));
            shot("P4-chat-A-" + (n == 6 ? "burst" : String.valueOf(n)) + subs);
            // The chat mirrors the corner faces: its discs 56 px from the left (the 36 px face, 53 px in, has a 3 px inset), and
            // with no subtitles the last line's box (its ink) ends 56 px over the bottom.
            ViewGroup last = (ViewGroup) chatBox().getChildAt(chatBox().getChildCount() - 1);
            assertEquals("53 px in", 53, at(last.getChildAt(0))[0]);
            if (subs.isEmpty()) assertEquals("56 px up", 1080 - 56, at(last)[1] + last.getHeight());
            if (n == 6) {
                assertNull("the oldest scrolled out of the window", find(root, "lights off!"));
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

    /** Legibility: white names over the picture, on a soft shade that shows only while lines do. */
    @Test public void chatShadeShowsOnlyWithTheLines() throws Exception {
        List<Viewer> four = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, Presence.BUFFERING), new Viewer(JORDAN_S, W));
        open(play(four, null, null, null, List.of(), List.of(), false, false), false);
        View shade = getField(layer(), "chatShade");
        assertEquals("no lines, no shade", View.INVISIBLE, shade.getVisibility());
        List<ChatLine> lines = List.of(new ChatLine(1, JORDAN_S, "that score though"), new ChatLine(2, SAM_S, "here we go 🍿"),
            new ChatLine(3, PRIYA_S, "lights off!"), new ChatLine(4, MAYA_HOST, "did you see that??"));
        RoomPlayUi.INSTANCE.show(play(four, new Pause(MAYA_HOST, AT), null, null, lines, List.of(), false, false));
        idle(500);
        assertEquals(View.VISIBLE, shade.getVisibility());
        assertEquals(1f, shade.getAlpha(), 0f);
        assertEquals(980, shade.getWidth());
        assertEquals(560, shade.getHeight());
        assertEquals("flush with the bottom", 1080, shade.getBottom());
        assertEquals("names in white", HomeStyle.WHITE, ((TextView) find(root, "Maya")).getCurrentTextColor());
        shot("L4-over-picture");
        idle(7000);
        assertNull(find(root, "did you see that??"));
        assertEquals("it goes with the last line", View.INVISIBLE, shade.getVisibility());
        done();
    }

    /** Where the subtitles' words start for the chat (gap included): for one line, and for the cues up now. */
    private void cueTop(Integer rest, Integer now) {
        setField(layer(), "cueTop", (kotlin.jvm.functions.Function1<Boolean, Integer>) up -> up ? now : rest);
    }

    /** The subtitle line's top on screen, once laid out. */
    private int topOf(View v) { int[] at = new int[2]; v.getLocationOnScreen(at); return at[1]; }

    /** Alpha of the shade as drawn at ([x], [y]) of its own box. */
    private static int[][] drawnShade(View shade) {
        Bitmap b = Bitmap.createBitmap(shade.getWidth(), shade.getHeight(), Bitmap.Config.ARGB_8888);
        shade.getBackground().setBounds(0, 0, shade.getWidth(), shade.getHeight()); // as its view sets them when it draws
        shade.getBackground().draw(new android.graphics.Canvas(b));
        int[][] a = new int[b.getWidth()][b.getHeight()];
        for (int x = 0; x < b.getWidth(); x += 1) for (int y = 0; y < b.getHeight(); y++) a[x][y] = android.graphics.Color.alpha(b.getPixel(x, y));
        return a;
    }

    /** With subtitles on, beside them (owner 2026-12-17), the chat keeps its corner and a two-line cue does not raise it. No
     *  shade while they are on: the words get a tight shadow drawn twice; with them off, the shade and the usual shadow are
     *  back. The controls coming up hide it at once with the chat. (Hide Chat's reaction lines still rise over a tall cue:
     *  reactionLinesRiseOverATallCueUnderHideChat.) */
    @Test public void chatSitsBesideTheSubtitlesAndNeverRises() throws Exception {
        List<ChatLine> lines = List.of(new ChatLine(1, JORDAN_S, "that score though"), new ChatLine(2, SAM_S, "here we go 🍿"),
            new ChatLine(3, PRIYA_S, "lights off!"), new ChatLine(4, MAYA_HOST, "did you see that??"));
        open(plain(false), false);
        TextView cue = captions();
        idle(50);
        int words = topOf(cue), rest = words - 16; // the player's own 8 dp gap over the words
        cueTop(rest, rest);
        View shade = getField(layer(), "chatShade"), chat = getField(layer(), "chatWindow"), box = getField(layer(), "chatBox");
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, lines, List.of(), false, false));
        idle(500);
        assertEquals("in its corner, 56 px up", 1080 - 56, chat.getBottom() - 12 + (int) chat.getTranslationY());
        assertEquals(View.VISIBLE, box.getVisibility());
        assertEquals("no shade with subtitles on", View.INVISIBLE, shade.getVisibility());
        for (TextView t : chatTexts(box)) {
            assertTrue(t.getText() + ": drawn twice", getField(t, "twice"));
            assertEquals("a tight shadow: 2 px", 2f, t.getShadowRadius(), 0.01f);
            assertEquals(0f, t.getShadowDx(), 0f);
            assertEquals("1 px down", 1f, t.getShadowDy(), 0.01f);
            assertEquals(0xFF000000, t.getShadowColor());
        }
        shot("L4-over-picture-subs");
        // A two-line cue: beside them, nothing to rise over.
        cue.setText("We have to leave before the window closes.\nIt won't open again for years.");
        idle(50);
        int two = topOf(cue) - 16;
        cueTop(rest, two);
        layer().subtitlesMoved();
        idle(300);
        assertEquals("not raised", 0f, chat.getTranslationY(), 0);
        assertEquals("still no shade", View.INVISIBLE, shade.getVisibility());
        assertEquals("its bottom margin did not move", 1080 - 56, chat.getBottom() - 12);
        shot("L4-over-picture-subs2");
        // Subtitles off: the shade is back as built (980 x 560, flush with the bottom), and the words' usual soft shadow.
        captionTop(null);
        cueTop(null, null);
        layer().subtitlesMoved();
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(new ChatLine(5, SAM_S, "back to normal"),
            new ChatLine(6, PRIYA_S, "nice")), List.of(), false, false));
        idle(500);
        assertEquals(View.VISIBLE, shade.getVisibility());
        assertEquals(1f, shade.getAlpha(), 0f);
        assertEquals(560, shade.getHeight());
        assertEquals(1080, shade.getBottom());
        assertEquals(0f, shade.getTranslationY(), 0f);
        for (TextView t : chatTexts(box)) {
            assertFalse(t.getText() + ": drawn once", getField(t, "twice"));
            assertEquals("the usual 8 px shadow", 8f, t.getShadowRadius(), 0.01f);
        }
        controls(button("playPause"));
        assertEquals(View.INVISIBLE, box.getVisibility());
        assertEquals("gone at once with the chat", View.INVISIBLE, shade.getVisibility());
        done();
    }

    /** Every chat row's name and words. */
    private static List<TextView> chatTexts(View chat) {
        List<TextView> out = new ArrayList<>();
        ViewGroup box = (ViewGroup) chat;
        for (int i = 0; i < box.getChildCount(); i++) {
            ViewGroup words = (ViewGroup) ((ViewGroup) box.getChildAt(i)).getChildAt(1);
            for (int j = 0; j < words.getChildCount(); j++) out.add((TextView) words.getChildAt(j));
        }
        assertFalse(out.isEmpty());
        return out;
    }

    /** The chat with subtitles on over the designer's four scenes (sign-off 1): dark, mirrored, mid grey, very bright flat. */
    @Test public void chatWithSubtitlesOverFourScenes() throws Exception {
        List<ChatLine> lines = List.of(new ChatLine(1, JORDAN_S, "that score though"), new ChatLine(2, SAM_S, "here we go 🍿"),
            new ChatLine(3, PRIYA_S, "lights off!"), new ChatLine(4, MAYA_HOST, "did you see that??"));
        Bitmap still = art("back.jpg");
        android.graphics.Matrix flip = new android.graphics.Matrix();
        flip.setScale(-1, 1);
        Object[][] scenes = {
            {"dark", still},
            {"flip", still == null ? null : Bitmap.createBitmap(still, 0, 0, still.getWidth(), still.getHeight(), flip, false)}, // no art: the plain run
            {"mid", 0xFF7D7482},
            {"flat", 0xFFCFD0D8},
        };
        for (Object[] sc : scenes) {
            open(plain(false), false);
            ViewGroup screen = getField(player, "screen");
            ImageView picture = (ImageView) screen.getChildAt(1);
            if (sc[1] == null || sc[1] instanceof Bitmap) picture.setImageBitmap((Bitmap) sc[1]);
            else { picture.setImageDrawable(null); picture.setBackgroundColor((Integer) sc[1]); }
            TextView cue = captions();
            idle(50);
            int rest = topOf(cue) - 16;
            cueTop(rest, rest);
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, lines, List.of(), false, false));
            idle(500);
            assertEquals(View.INVISIBLE, ((View) getField(layer(), "chatShade")).getVisibility());
            shot("L4-chat-subs-" + sc[0]);
            done();
        }
    }

    /** Beside the subtitles, a sign placed by the file high on the picture neither hides the chat nor raises it. Under Hide Chat a
     *  reaction line hides for it (Q22) and takes no raise from it, as the chat did before. */
    @Test public void aHighSubtitleNeverLeavesTheChatRaised() throws Exception {
        List<ChatLine> lines = List.of(new ChatLine(1, JORDAN_S, "that score though"), new ChatLine(2, SAM_S, "here we go 🍿"));
        for (boolean animated : new boolean[]{true, false}) {
            animations(animated);
            open(plain(false), false);
            TextView cue = captions();
            idle(50);
            int rest = topOf(cue) - 16;
            cueTop(rest, rest);
            View chat = getField(layer(), "chatWindow"), box = getField(layer(), "chatBox");
            RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, lines, List.of(), false, false));
            idle(300);
            captionTop(80);
            cueTop(rest, 80);
            layer().subtitlesMoved();
            idle(300);
            assertEquals("beside them: still shown", View.VISIBLE, box.getVisibility());
            assertEquals("and not raised", 0f, chat.getTranslationY(), 0);
            cueTop(rest, rest - 56);
            layer().subtitlesMoved();
            idle(300);
            assertEquals("a tall cue: not raised", 0f, chat.getTranslationY(), 0);
            done();
        }
        animations(true);
    }

    /** Under Hide Chat the subtitles are full width again: a reaction line rises by a tall cue's extra line, holds 2 s after the last
     *  one, then comes back down; a sign placed high hides it with no raise left over. */
    @Test public void reactionLinesRiseOverATallCueUnderHideChat() throws Exception {
        animations(false);
        open(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(), true, false), false);
        TextView cue = captions();
        idle(50);
        int rest = topOf(cue) - 16;
        cueTop(rest, rest);
        View chat = getField(layer(), "chatWindow"), box = getField(layer(), "chatBox");
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(new Reaction(1, PRIYA_S, 1)), true, false));
        idle(50);
        assertEquals(View.VISIBLE, box.getVisibility());
        assertEquals("24 px over a one-line cue", topOf(cue) - 24, chat.getBottom() - 12);
        cueTop(rest, rest - 56);
        layer().subtitlesMoved();
        idle(50);
        assertEquals("raised by the extra line", -56f, chat.getTranslationY(), 0);
        cueTop(rest, rest);
        layer().subtitlesMoved();
        idle(1000);
        assertEquals("held 1 s later", -56f, chat.getTranslationY(), 0);
        idle(1100);
        assertEquals("then back down", 0f, chat.getTranslationY(), 0);
        captionTop(80);
        cueTop(rest, 80);
        layer().subtitlesMoved();
        idle(50);
        assertEquals("a high sign: hidden", View.INVISIBLE, box.getVisibility());
        assertEquals("no raise while hidden", 0f, chat.getTranslationY(), 0);
        done();
        animations(true);
    }

    @Test public void chatMenu() throws Exception {
        for (boolean paired : new boolean[]{false, true}) {
            open(play(people(false, Presence.WATCHING), null, null, null, List.of(), List.of(), false, paired), false);
            controls(roomButton(1));
            roomButton(1).performClick();
            idle(300);
            TextView hint = (TextView) find(root, paired ? "Type on your phone." : "Pair your phone to chat.");
            ViewGroup menu = (ViewGroup) hint.getParent();
            assertEquals("as wide as its pills, 20 px each side", menu.getChildAt(1).getWidth() + 40, menu.getWidth());
            assertEquals("the pills match", menu.getChildAt(1).getWidth(), menu.getChildAt(2).getWidth());
            assertEquals("the pills match", menu.getChildAt(1).getWidth(), menu.getChildAt(3).getWidth());
            // Chat Position (the third pill) is the widest when no phone is paired: the menu hugs it, and the hint then fits on one line.
            assertEquals("the hint on one line", 1, hint.getLineCount());
            for (int i = 1; i <= 3; i++) assertEquals("each pill's words on one line", 1, ((TextView) menu.getChildAt(i)).getLineCount());
            assertEquals("as measured (245 before Chat Position)", paired ? 344 : 343, menu.getWidth());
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
        open(coded(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertFalse("the controls make way", (Boolean) getField(player, "shown"));
        assertEquals("the host's opens on Sam", "p-sam", root.findFocus().getTag());
        assertNull("no Invite People", find(root, "Invite People"));
        assertNull("End Room is in Leave Room?", find(root, "End Room"));
        assertNotNull("the host's code for late friends", find(root, "Room Code"));
        assertNotNull(find(root, "5163"));
        shot("P7-people-host");
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull("OK opens Sam's menu", card());
        card().cancel();
        idle(50);
        assertNull(card());
        // A change in someone's TV is bound in place: the remote stays on Sam.
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.RECONNECTING), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("p-sam", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("the last row goes down to Hide Reactions", "rx", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("then Leave Room", "leave", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull("Leave Room asks first", find(root, "End for Everyone"));
        playing[0] = false; // paused, so the controls stay up to be looked at
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getOpen());
        assertTrue("Stay puts the remote on People", roomButton(2).isFocused());
        assertTrue(calls.isEmpty());
        roomButton(2).performClick();
        idle(400);
        playing[0] = false;
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getOpen());
        assertTrue("Back puts the remote on People", roomButton(2).isFocused());
        done();
        open(coded(false), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertEquals("p-maya", root.findFocus().getTag());
        assertNull("no code for a guest", find(root, "Room Code"));
        shot("P7-people-guest");
        done();
    }

    /** People A + code: 540 px wide at the faces' corner, 184 + 88 px a person tall (host or guest); the host's code on the
     *  heading's baseline, right-aligned with "In Sync"; a guest's heading is just "People (N)". */
    @Test public void peopleHugsItsRowsWithTheCodeOnTheHeading() throws Exception {
        animations(false);
        long at = (45 * 60 + 12) * 1000L;
        Seat theo = new Seat("theo", "Theo", MAYA, SeatStatus.READY, false, false, null);
        List<Viewer> all = List.of(new Viewer(MAYA_HOST_YOU, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W),
            new Viewer(seat("Ava", false, false), Presence.BUFFERING, at), new Viewer(theo, Presence.CATCHING_UP, at));
        Seat mayaHost = MAYA_HOST, samYou = seat("Sam", false, true);
        Object[][] scenes = new Object[9][];
        for (int n = 1; n <= 6; n++) scenes[n - 1] = new Object[]{"A2-" + n, all.subList(0, n), null, n};
        scenes[6] = new Object[]{"A2-4-guest", List.of(new Viewer(mayaHost, W), new Viewer(samYou, W), new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W)), null, 4};
        scenes[7] = new Object[]{"A2-4-long", List.of(new Viewer(new Seat("christopher", "Christopher", MAYA, SeatStatus.READY, true, true, null), W),
            new Viewer(new Seat("bart", "Bartholomew-Maximilian Fitzgerald", SAM, SeatStatus.READY, false, false, null), W),
            new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W)), null, 4};
        scenes[8] = new Object[]{"A2-4-away", List.of(new Viewer(mayaHost, Presence.RECONNECTING, at), new Viewer(samYou, W), new Viewer(PRIYA_S, W),
            new Viewer(JORDAN_S, W)), new HostAway(mayaHost, false, 25), 4};
        for (Object[] sc : scenes) {
            @SuppressWarnings("unchecked") List<Viewer> v = (List<Viewer>) sc[1];
            RoomPlay state = new RoomPlay(v, null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null,
                (HostAway) sc[2], null, false, true, false, false, "5163");
            boolean host = state.getCanSeek();
            open(state, false);
            layer().openPeople();
            idle(400);
            View panel = ((ViewGroup) getField(layer(), "panelBox")).getChildAt(0);
            int n = (Integer) sc[3];
            assertEquals(sc[0] + ": 540 wide", 540, panel.getWidth());
            assertEquals(52, panel.getTop());
            assertEquals(1868, panel.getRight());
            assertEquals(sc[0] + ": 184 + 88 a person", 184 + 88 * n + (sc[2] != null ? 35 : 0), panel.getHeight(), 3);
            TextView title = (TextView) find(root, "People  ·  " + n); // design choice F: the count smaller and grey
            android.text.Spanned words = (android.text.Spanned) title.getText();
            assertEquals(Screen.TEXT_3, words.getSpans(0, words.length(), android.text.style.ForegroundColorSpan.class)[0].getForegroundColor());
            View code = find(root, "5163");
            if (host) {
                assertNotNull(sc[0] + ": the host's code is on the heading", code);
                int[] t = new int[2], c = new int[2];
                title.getLocationOnScreen(t); code.getLocationOnScreen(c);
                assertEquals("one baseline", t[1] + title.getBaseline(), c[1] + ((TextView) code).getBaseline(), 1);
                assertEquals("right edge 32 px in, with In Sync", 1868 - 32, c[0] + code.getWidth(), 2);
            } else {
                assertNull(sc[0] + ": no code for a guest", find(root, "Room Code"));
                View sam = root.findViewWithTag("p-sam");
                if (sam != null) sam.requestFocus(); // as the reference draws it: the remote on the second row
                idle(50);
            }
            if (sc[0].equals("A2-4-long")) {
                TextView name = (TextView) find(root, "Bartholomew-Maximilian Fitzgerald");
                assertTrue("the long name ends in …", name.getLayout().getEllipsisCount(0) > 0);
                View sync = ((ViewGroup) root.findViewWithTag("p-bart")).getChildAt(2);
                int[] nm = new int[2], sy = new int[2];
                name.getLocationOnScreen(nm); sync.getLocationOnScreen(sy);
                assertTrue("and stops 16 px before In Sync", nm[0] + name.getWidth() + 16 <= sy[0]);
                TextView chris = (TextView) find(root, "Christopher");
                int[] c = new int[2], y = new int[2];
                chris.getLocationOnScreen(c);
                View you = ((ViewGroup) chris.getParent()).getChildAt(1);
                you.getLocationOnScreen(y);
                assertEquals("You follows the name, 12 px after it", c[0] + chris.getWidth() + 12, y[0], 1);
            }
            shot((String) sc[0]);
            done();
        }
    }

    // ---------------------------------------------------------------- slice 3b, P4: pairing a phone

    private View inCard(String words) { return find(card().getWindow().getDecorView(), words); }
    private int cardW() { return card().getWindow().getAttributes().width; }

    /** A person's menu hugs the Mute row's sub-line, with as much room after it as before. */
    private void assertPersonMenuHugs() {
        assertEquals("the longest line plus the rows' and card's sides", 577, cardW());
        View row = inCard("Hide their messages and reactions on this TV");
        while (!row.isFocusable()) row = (View) row.getParent();
        assertEquals("the row's padding is even", row.getPaddingLeft(), row.getPaddingRight());
    }

    /** Leave Room? and Room Closed: each pill its words and 16 dp a side, no 120 dp minimum; the row as wide as measured. */
    private void assertPillsHug(int rowW, String first) {
        View exit = find(root, first);
        assertTrue(first + " is narrower than the old 240 px minimum", exit.getWidth() < 240);
        assertEquals("the button row", rowW, ((View) exit.getParent()).getWidth());
    }

    @Test public void pairingAPhone() throws Exception {
        animations(false);
        open(plain(false), false);
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("Pair Phone asks the session, and the Chat card stays", List.of("pairPhone"), calls);
        assertTrue(layer().getOpen());
        calls.clear();
        RoomPlayUi.INSTANCE.show(with(people(false, W), null, false, java.util.Set.of(), new Pairing(PairStep.SCAN, "chadflix-demo-pairing-0000-0000-0000-0000-0000-0000", ""), null, null, false));
        idle(50);
        assertNotNull(inCard("Scan to Pair"));
        assertNotNull(inCard("Only pair your own phone."));
        assertEquals("the 360 px code and the card's 64 px sides", 488, card().getWindow().getAttributes().width);
        shotCard("P4-pair-scan");
        clickInCard("Cancel");
        assertEquals(List.of("pairCancel"), calls);
        RoomPlayUi.INSTANCE.show(with(people(false, W), null, false, java.util.Set.of(), new Pairing(PairStep.CHECK, "", "4827"), null, null, false));
        idle(50);
        assertNotNull("the digits spaced as drawn", inCard("4 8 2 7"));
        assertTrue("Cancel first", inCard("Cancel").isFocused());
        TextView check = (TextView) inCard("Your phone should show the same number.");
        assertEquals("the sentence wraps to the number and the buttons", 2, check.getLineCount());
        assertTrue("line 1 centred like the title and the number, not at the band's left", check.getLayout().getLineLeft(0) > 20);
        assertEquals("the number's and buttons' band and the card's 64 px sides (the design measured 414)", 415, cardW());
        shotCard("P4-pair-check");
        clickInCard("Pair");
        assertEquals(List.of("pairCancel", "pairYes"), calls);
        RoomPlayUi.INSTANCE.show(with(people(false, W), null, false, java.util.Set.of(), new Pairing(PairStep.EXPIRED, "", ""), null, null, false));
        idle(50);
        assertNotNull(inCard("The code expired."));
        assertTrue("Try Again first", inCard("Try Again").isFocused());
        assertEquals("the title and buttons set it", 492, cardW());
        shotCard("P4-pair-expired");
        clickInCard("Try Again");
        assertEquals(List.of("pairCancel", "pairYes", "pairPhone"), calls);
        card().cancel(); // Back
        idle(50);
        assertEquals("Back is Cancel", "pairCancel", calls.get(calls.size() - 1));
        // Paired: the phone card and the Chat card have said their piece; the remote is back on Chat.
        RoomPlayUi.INSTANCE.show(with(people(false, W), null, true, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertNull(card());
        assertFalse(layer().getOpen());
        assertTrue(roomButton(1).isFocused());
        done();
    }

    @Test public void disconnectPhoneAsksFirst() throws Exception {
        open(play(people(false, W), null, null, null, List.of(), List.of(), false, true), false);
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(inCard("Disconnect Phone?"));
        assertTrue("Cancel first", inCard("Cancel").isFocused());
        assertEquals("the sentence wraps to the title and buttons", 522, cardW());
        shotCard("P4-disconnect");
        clickInCard("Cancel");
        assertNull(card());
        assertTrue("the Chat card is still up", layer().getOpen());
        assertTrue(calls.isEmpty());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        clickInCard("Disconnect");
        assertEquals(List.of("disconnectPhone"), calls);
        assertFalse(layer().getOpen());
        assertTrue("the remote is back on Chat", roomButton(1).isFocused());
        done();
    }

    // ---------------------------------------------------------------- P7: a person's menu

    @Test public void aPersonsMenuAndRemove() throws Exception {
        open(plain(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertEquals("p-sam", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(inCard("Sam"));
        assertNotNull(inCard("Watching"));
        assertNotNull("the host can remove", inCard("Remove"));
        assertPersonMenuHugs();
        shotCard("P7-person-menu-host");
        clickInCard("Mute");
        assertEquals(List.of("mute Sam true"), calls);
        assertNull(card());
        assertEquals("the remote stays on Sam", "p-sam", root.findFocus().getTag());
        RoomPlayUi.INSTANCE.show(with(people(true, W), null, false, java.util.Set.of("sam"), null, null, null, false));
        idle(50);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull("muted: the menu says Unmute", inCard("Unmute"));
        clickInCard("Unmute");
        assertEquals(List.of("mute Sam true", "mute Sam false"), calls);
        RoomPlayUi.INSTANCE.show(plain(true));
        idle(50);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        clickInCard("Remove");
        assertNotNull("Remove asks first", inCard("Remove Sam?"));
        assertTrue("Cancel first", inCard("Cancel").isFocused());
        assertEquals("the sentence is under 40 dp over the buttons: one line", 512, cardW());
        shotCard("P7-remove-confirm");
        clickInCard("Cancel");
        assertEquals(2, calls.size());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        clickInCard("Remove");
        clickInCard("Remove");
        assertEquals("remove Sam", calls.get(2));
        done();
        open(plain(false), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals("p-sam", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(inCard("Mute"));
        assertNull("a guest only mutes", inCard("Remove"));
        assertPersonMenuHugs();
        shotCard("P7-person-menu-guest");
        done();
    }

    // ---------------------------------------------------------------- P8: Leave Room? (the host's ends the room too)

    @Test public void leaveAndEndAskOverTheWholePicture() throws Exception {
        animations(false); // the question drawn when its fade is done, as on the TV a moment later
        open(plain(false), false);
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull(find(root, "Continue Alone"));
        assertPillsHug(654, "Leave Room");
        shot("P8-exit-guest");
        done();
        open(plain(true), false);
        recordPlayer();
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull(find(root, "After 30 seconds, the longest-joined guest still here will host."));
        assertNotNull("the host's Leave Room? also ends the room", find(root, "End for Everyone"));
        PillsWhole.check(root);
        assertPillsHug(963, "Leave Room");
        shot("P8-exit-host");
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("continueAlone"), calls);
        done();
        calls.clear();
        open(plain(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        ((View) root.findViewWithTag("leave")).requestFocus();
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(find(root, "End for Everyone"));
        assertEquals("People makes way", 0, ((ViewGroup) getField(layer(), "panelBox")).getChildCount());
        shot("P8-end-room");
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("endRoom"), calls);
        done();
        // The host with nobody else here: Stay or Exit, no body.
        calls.clear();
        open(play(List.of(new Viewer(MAYA_HOST_YOU, Presence.WATCHING)), null, null, null, List.of(), List.of(), false, false), false);
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull(find(root, "Leave Room?"));
        assertNotNull(find(root, "Stay"));
        assertNotNull(find(root, "Leave Room"));
        assertNull(find(root, "Continue Alone"));
        assertNull(find(root, "End for Everyone"));
        assertNull("no body when alone", find(root, "After 30 seconds, the longest-joined guest still here will host."));
        shot("P8-exit-host-alone");
        done();
        // On your own after Continue Alone: the player's own Exit?.
        animations(false);
        open(play(List.of(), null, new RoomNotice(6, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false), false);
        callInstanceMethod(player, "showExitConfirm");
        idle(400);
        shot("P8-exit-solo");
        done();
    }

    /** The player's own Loading, as it shows while the movie buffers mid-play, in the rig's screen where its stand-in was. */
    private View loading() {
        ViewGroup screen = getField(player, "screen");
        int at = screen.indexOfChild((View) getField(player, "loading"));
        screen.removeViewAt(at);
        View loading = callInstanceMethod(player, "buildLoading");
        setField(player, "loading", loading);
        screen.addView(loading, at, new FrameLayout.LayoutParams(-1, -1));
        LoadingType type = getField(player, "loadingType");
        loading.setVisibility(View.VISIBLE);
        type.show(true, "Interstellar", "", "", "1:11:03", null, "");
        idle(50);
        return loading;
    }

    /** Fix 18: "LOADING 29 %" drew over Leave Room? on the TV. The room's layer is over the player's loading words, so its
     *  panels are never under them, and they are not drawn at all while a question is up (its scrim would let them through). */
    @Test public void theRoomsQuestionAndPanelsAreOverThePlayersLoading() throws Exception {
        animations(false);
        open(plain(true), false);
        View loading = loading();
        ViewGroup screen = getField(player, "screen");
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull(find(root, "Leave Room?"));
        assertTrue("still loading under it", loading.isShown());
        assertEquals("but not drawn while the question is up", 0f, loading.getAlpha(), 0f);
        View stall = getField(player, "stallPanel");
        assertEquals("nor the player's corner cards, which sit over the room's layer", 0f, stall.getAlpha(), 0f);
        if (System.getProperty("voiceFrames") != null) { // as it was: the layer just over the controls, under the loading words
            screen.removeView(layer());
            screen.addView(layer(), screen.indexOfChild(loading), new FrameLayout.LayoutParams(-1, -1));
            loading.setAlpha(1f);
            shot("fix18-leave-over-loading-before");
            loading.setAlpha(0f);
            screen.removeView(layer());
            screen.addView(layer(), screen.indexOfChild(loading) + 1, new FrameLayout.LayoutParams(-1, -1));
        }
        assertTrue("the room's layer is over the loading words", screen.indexOfChild(layer()) > screen.indexOfChild(loading));
        shot("fix18-leave-over-loading");
        find(root, "Stay").requestFocus(); // the before frame took the layer out and back
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNull(find(root, "Leave Room?"));
        assertEquals("the loading words are back with the picture", 1f, loading.getAlpha(), 0f);
        assertEquals("and the stall card", 1f, stall.getAlpha(), 0f);
        // Review MUST: loading's own shade fades out with the question's scrim fading in, so the picture never brightens between
        // them; closing brings it back in the same frame.
        animations(true);
        layer().askLeave();
        assertEquals("not dropped at once: it fades as the scrim comes", 1f, loading.getAlpha(), 0.05f);
        assertEquals(0f, ((View) getField(layer(), "askBox")).getAlpha(), 0.05f);
        find(root, "Stay").performClick(); // answered before the fade is done: back at once
        assertEquals("interrupted", 1f, loading.getAlpha(), 0f);
        idle(400);
        assertEquals("and it stays", 1f, loading.getAlpha(), 0f);
        layer().askLeave();
        idle(400); // the rig runs a started animation to its end
        assertEquals(0f, loading.getAlpha(), 0f);
        find(root, "Stay").performClick();
        assertEquals(1f, loading.getAlpha(), 0f);
        animations(false);
        // People over the loading words: the panel is drawn on top of them.
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertEquals(1, ((ViewGroup) getField(layer(), "panelBox")).getChildCount());
        assertEquals(1f, loading.getAlpha(), 0f);
        done();
    }

    // ---------------------------------------------------------------- P9: losing the host

    @Test public void losingTheHost() throws Exception {
        animations(false);
        List<Viewer> away = List.of(new Viewer(MAYA_HOST, Presence.RECONNECTING, AT), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(ALEX_YOU, W));
        open(with(away, null, false, java.util.Set.of(), null, new HostAway(MAYA_HOST, false, 24), null, false), false);
        assertNotNull(find(root, "\uFFFC Is Reconnecting"));
        assertNotNull(find(root, "New host in 24 seconds."));
        shot("P9-host-reconnecting");
        RoomPlayUi.INSTANCE.show(with(away, null, false, java.util.Set.of(), null, new HostAway(MAYA_HOST, false, 23), null, false));
        idle(50);
        assertNotNull("the count runs in place", find(root, "New host in 23 seconds."));
        done();
        open(with(away, null, false, java.util.Set.of(), null, new HostAway(MAYA_HOST, true, 24), null, false), false);
        assertNotNull(find(root, "\uFFFC Left"));
        shot("P9-host-left");
        done();
        open(with(people(false, W), new RoomNotice(10, NoticeKind.HOST_BACK, MAYA_HOST, null), false, java.util.Set.of(), null, null, null, false), false);
        assertNotNull(find(root, "\uFFFC Is Back"));
        shot("P9-host-back");
        done();
        Seat samHost = new Seat("sam", "Sam", SAM, SeatStatus.READY, true, false, null);
        open(with(List.of(new Viewer(samHost, W), new Viewer(PRIYA_S, W), new Viewer(ALEX_YOU, W)), new RoomNotice(11, NoticeKind.NEW_HOST, samHost, null),
            false, java.util.Set.of(), null, null, null, false), false);
        assertNotNull(find(root, "Sam Is Now the Host"));
        shot("P9-new-host-other");
        done();
        Seat alexHost = new Seat("alex", "Alex", ALEX, SeatStatus.READY, true, true, null);
        open(with(List.of(new Viewer(alexHost, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W)), new RoomNotice(12, NoticeKind.NEW_HOST, alexHost, null),
            false, java.util.Set.of(), null, null, null, false), false);
        assertNotNull(find(root, "You’re Now the Host"));
        assertTrue("and the timeline is yours", RoomPlayUi.INSTANCE.getState().getCanSeek());
        shot("P9-new-host-you");
        done();
        open(with(away, null, false, java.util.Set.of(), null, new HostAway(MAYA_HOST, false, 24), null, false), false);
        layer().openPeople();
        idle(400);
        assertEquals("p-maya", root.findFocus().getTag());
        assertNotNull("where the host's TV was", find(root, "1:11:03"));
        shot("P9-people-host-away");
        done();
        open(with(people(false, W), null, false, java.util.Set.of(), null, null, null, true), true); // the room is over: the movie stopped
        recordPlayer();
        assertNotNull(find(root, "Room Closed"));
        assertNotNull(find(root, "The host ended the room."));
        assertTrue("Exit first", find(root, "Exit").isFocused());
        assertPillsHug(399, "Exit");
        shot("P9-room-closed");
        press(KeyEvent.KEYCODE_BACK);
        assertEquals("Back is Exit", List.of("leave", "exitPlayer"), calls);
        done();
        calls.clear();
        open(with(people(false, W), null, false, java.util.Set.of(), null, null, null, true), false);
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("continueAlone"), calls);
        done();
    }

    // ---------------------------------------------------------------- recovery: this TV's connection, a missing track

    /** Fix 22's Connection Lost check (the name is the old card's; the card is gone), on the pill this branch shows in its place: on the host's TV and on a guest's,
     *  "Reconnecting…" has no card and nothing to press, so the remote is on neither way out of the room (pass 13). */
    @Test public void connectionLostOpensOnNeitherButtonForHostAndGuest() throws Exception {
        animations(false);
        for (String who : List.of("host", "guest")) {
            boolean hostView = who.equals("host");
            calls.clear();
            open(with(List.of(new Viewer(hostView ? MAYA_HOST_YOU : MAYA_HOST, hostView ? Presence.RECONNECTING : W), new Viewer(SAM_S, W),
                new Viewer(PRIYA_S, W), new Viewer(hostView ? JORDAN_S : ALEX_YOU, hostView ? W : Presence.RECONNECTING)),
                null, false, java.util.Set.of(), null, null, Link.LOST, false), true);
            ViewGroup row = getField(layer(), "waitRow");
            assertEquals(who + ": no card", 0, showing());
            assertNotNull(who + ": Reconnecting…", find(row, "Reconnecting…"));
            assertNull(who + ": nothing to press", row.findFocus());
            assertNull(who + ": no Exit", find(row, "Exit"));
            assertNull(who + ": no Continue Alone", find(row, "Continue Alone"));
            assertEquals(who + ": nothing sent", List.of(), calls);
            // One Back asks, with the remote on Stay; Back again is Stay.
            press(KeyEvent.KEYCODE_BACK);
            idle(50);
            assertNotNull(who + ": Leave Room?", find(root, "Leave Room?"));
            assertTrue(who + ": the remote on Stay", find(root, "Stay").isFocused());
            press(KeyEvent.KEYCODE_BACK);
            assertNull(who + ": Stay", find(root, "Leave Room?"));
            assertEquals(who + ": asking sends nothing", List.of(), calls);
            // Pass 13's stray OK, and the arrows: none of them reaches a way out of the room, and no card comes up.
            // OK over the picture is the film's Play in this rig (no room behind it; on a TV the room answers it by saying the
            // link is out: RoomAdapterTest.okOverThePictureWhileALostLinkIsNotYetSaidSaysItAtOnce).
            press(KeyEvent.KEYCODE_DPAD_CENTER);
            // The arrows to the room's own key handling, which the player asks first (with nothing up, the player itself
            // passes an arrow on to its window, which this rig does not have).
            for (int key : new int[]{KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT}) for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                layer().key(new KeyEvent(action, key), false);
                idle(50);
            }
            calls.removeAll(List.of("play"));
            assertEquals(who + ": still nothing sent", List.of(), calls);
            assertEquals(who + ": still no card", 0, showing());
            assertNull(who + ": no question", find(root, "Leave Room?"));
            done();
        }
    }

    /** Rounds 7 and 8: this TV's connection in the one pill at the top centre: a spinner and "Reconnecting…" (nothing to press),
     *  then "Couldn't Reconnect" in the same pill, with Exit and Continue Alone beside it as Skip Intro's buttons. */
    @Test public void thisTvLosingTheRoomAndAMissingTrack() throws Exception {
        animations(false);
        List<Viewer> me = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(ALEX_YOU, Presence.RECONNECTING));
        open(with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false), false);
        recordPlayer();
        ViewGroup row = getField(layer(), "waitRow");
        assertEquals("no card", 0, showing());
        assertEquals("one pill", 1, row.getChildCount());
        ViewGroup pill = (ViewGroup) row.getChildAt(0);
        ViewGroup said = (ViewGroup) pill.getChildAt(0);
        assertTrue("the spinner first", said.getChildAt(0) instanceof RoomFace);
        assertSame(said.getChildAt(1), find(row, "Reconnecting…"));
        assertEquals("y 52", 52, at(pill)[1]);
        assertEquals(80, pill.getHeight());
        assertEquals("centred", 960, at(pill)[0] + pill.getWidth() / 2f, 1f);
        assertNull("nothing to press", row.findFocus());
        assertEquals("the corner chip goes while it shows", View.GONE, ((View) getField(layer(), "offNote")).getVisibility());
        shot("D1-reconnecting");
        // Couldn't Reconnect: the same row, Exit and Continue Alone beside it, the remote on Continue Alone.
        RoomPlayUi.INSTANCE.show(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false));
        idle(50);
        assertEquals(0, showing());
        assertEquals(3, row.getChildCount());
        assertSame("the same pill", pill, row.getChildAt(0));
        assertEquals("no spinner", 1, said.getChildCount());
        assertSame(said.getChildAt(0), find(row, "Couldn’t Reconnect"));
        View exit = find(row, "Exit"), alone = find(row, "Continue Alone");
        assertSame(exit, row.getChildAt(1));
        assertSame(alone, row.getChildAt(2));
        assertTrue("Skip Intro's button", alone instanceof DrainButton);
        assertTrue("the remote on Continue Alone", alone.isFocused());
        assertEquals("68 px, centred on the pill: y 58", 58, at(exit)[1]);
        assertEquals(58, at(alone)[1]);
        assertEquals(68, alone.getHeight());
        assertEquals("32 px from the statement", 32, at(exit)[0] - at(pill)[0] - pill.getWidth());
        assertEquals("16 px between the choices", 16, at(alone)[0] - at(exit)[0] - exit.getWidth());
        assertEquals("the row centred", 960, at(pill)[0] + (at(alone)[0] + alone.getWidth() - at(pill)[0]) / 2f, 1f);
        shot("D2-failed");
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertTrue("Right stops at the end", alone.isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("Up stays", alone.isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue("Down stays", alone.isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_LEFT);
        assertTrue("Left to Exit", exit.isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_LEFT);
        assertTrue("and stops there", exit.isFocused());
        RoomPlayLayer layer = layer();
        assertEquals("the arrows go to the buttons, not the player", Boolean.FALSE, layer.key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT), false));
        long at = getField(layer, "waitFocusAt");
        assertEquals("an OK that went down before the buttons came does not press one", Boolean.TRUE,
            layer.key(new KeyEvent(at - 1, at - 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0), false));
        assertEquals(Boolean.FALSE, layer.key(new KeyEvent(at + 1, at + 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0), false));
        shot("D2b-failed-exit-focus");
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("leave", "exitPlayer"), calls);
        assertFalse("pressed: both go still", exit.isEnabled());
        assertFalse(alone.isEnabled());
        done();
        // Continue Alone.
        calls.clear();
        open(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false), false);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals("once", List.of("continueAlone"), calls);
        RoomPlayUi.INSTANCE.show(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false)); // the room answers late
        idle(50);
        assertNotEquals("the row goes and does not come back", View.VISIBLE, ((View) getField(layer(), "waitRow")).getVisibility());
        done();
        // No one to watch on with: Exit alone, and the remote on it.
        calls.clear();
        open(new RoomPlay(people(false, W), null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null,
            Link.FAILED, false, false), false);
        row = getField(layer(), "waitRow");
        assertEquals(2, row.getChildCount());
        assertNull(find(row, "Continue Alone"));
        assertTrue(find(row, "Exit").isFocused());
        shot("D2c-failed-exit-only");
        done();
        // The controls up over it: drawn at rest, out of the remote's reach; back to Continue Alone when they go.
        open(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false), true);
        row = getField(layer(), "waitRow");
        alone = find(row, "Continue Alone");
        controls(button("playPause"));
        assertTrue(button("playPause").isFocused());
        assertTrue(alone.isShown());
        assertFalse(alone.isFocusable());
        assertFalse(find(row, "Exit").isFocusable());
        shot("D2d-failed-controls-open");
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        assertTrue(alone.isFocused());
        done();
        // Someone else reconnecting: their face in the pill, no choices.
        open(with(people(false, W), new RoomNotice(12, NoticeKind.RECONNECTING, SAM_S, null), false, java.util.Set.of(), null, null, null, false), false);
        assertEquals(1, faceCount(find(statement(), "\uFFFC Is Reconnecting")));
        assertEquals(1, ((ViewGroup) getField(layer(), "waitRow")).getChildCount());
        shot("D3-other-reconnecting");
        done();
        // Back in the room: the same pill says "You're back in the room." at y 52, then goes.
        open(with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false), false);
        pill = statement();
        RoomPlayUi.INSTANCE.show(with(people(false, W), new RoomNotice(13, NoticeKind.BACK_IN_ROOM, ALEX_YOU, null), false, java.util.Set.of(), null, null, null, false));
        idle(400);
        View back = find(root, "You’re back in the room.");
        assertNotNull(back);
        assertSame("the same pill", pill, statement());
        assertNull(find(root, "Reconnecting…"));
        assertEquals("y 52", 52, at(statement())[1]);
        shot("D6-back");
        idle(2_600);
        assertEquals("its time up, the row goes", View.GONE, ((View) getField(layer(), "waitRow")).getVisibility());
        done();
        // Back in the room, this TV still catching up: the notice has the pill for its time, then "Buffering".
        List<Viewer> v = List.of(new Viewer(MAYA_HOST_YOU, Presence.BUFFERING), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W));
        open(new RoomPlay(v, null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, Link.LOST, false), false);
        RoomPlayUi.INSTANCE.show(new RoomPlay(v, null, new RoomNotice(13, NoticeKind.BACK_IN_ROOM, MAYA_HOST_YOU, null), new Hold(MAYA_HOST_YOU, 6, 10, false),
            List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, null, false));
        idle(400);
        row = getField(layer(), "waitRow");
        assertNull(find(row, "Reconnecting…"));
        assertNotNull("the notice first", find(statement(), "You’re back in the room."));
        assertEquals("one pill", 1, row.getChildCount());
        assertNull("nothing to press", getField(layer(), "waitPill"));
        shot("D5-back-under-wait");
        idle(2_600);
        assertNotNull("then the wait", find(statement(), "Buffering"));
        done();
        open(with(people(false, W), new RoomNotice(14, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, null, false), false);
        recordPlayer();
        assertNotNull(inCard("Track Unavailable"));
        assertNotNull(inCard("Your preferred track isn’t available. Choose another track on this TV."));
        assertTrue(inCard("Audio & Subtitles").isFocused());
        assertEquals("the two pills set it under the short title", 675, cardW());
        shotCard("R-track-missing");
        clickInCard("Audio & Subtitles");
        assertEquals(List.of("openAudio"), calls);
        assertNull(card());
        done();
        open(new RoomPlay(people(false, W), null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, null,
            false, true, true), false); // this TV's file failed: Try Again or Leave Room
        recordPlayer();
        assertNotNull(inCard("Source Unavailable"));
        assertTrue("Try Again first", inCard("Try Again").isFocused());
        assertEquals("the title and two pills set it (the design measured 519 with Retry)", 559, cardW());
        shotCard("R-source-unavailable");
        done();
    }

    // ---------------------------------------------------------------- slice 3b fix 1: one card at a time, and the remote's keys

    /** Room windows showing now (the room's cards are dialogs). */
    private static int showing() {
        int n = 0;
        for (Dialog d : org.robolectric.shadows.ShadowDialog.getShownDialogs()) if (d.isShowing()) n++;
        return n;
    }

    private static RoomPlay pairing(Pairing p, boolean phone) { return with(people(false, W), null, phone, java.util.Set.of(), p, null, null, false); }

    private static final Pairing SCAN = new Pairing(PairStep.SCAN, "chadflix-demo-pairing", ""), CHECK = new Pairing(PairStep.CHECK, "", "4827");

    @Test public void pairingWithTheControlsUpOpensOneCardAtATime() throws Exception {
        animations(false);
        open(plain(false), true); // paused: the controls stay up
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        RoomPlayUi.INSTANCE.show(pairing(SCAN, false));
        idle(50);
        assertEquals("one Scan to Pair", 1, showing());
        RoomPlayUi.INSTANCE.show(pairing(CHECK, false));
        idle(50);
        assertEquals("Check the Number in its place", 1, showing());
        assertNotNull(inCard("4 8 2 7"));
        clickInCard("Pair");
        clickInCard("Pair"); // sent once: the card waits for the room
        assertEquals(List.of("pairYes"), calls);
        RoomPlayUi.INSTANCE.show(pairing(null, true));
        idle(50);
        assertEquals("paired: nothing left on screen", 0, showing());
        assertFalse("and the Chat card has said its piece", layer().getOpen());
        assertTrue(roomButton(1).isFocused());
        // Cancel, with a room that answers late: the card does not come back.
        calls.clear();
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        RoomPlayUi.INSTANCE.show(pairing(SCAN, true));
        idle(50);
        assertEquals(1, showing());
        clickInCard("Cancel");
        assertEquals(List.of("pairCancel"), calls);
        assertEquals("cancelled, still SCAN in the room's state", 0, showing());
        RoomPlayUi.INSTANCE.show(pairing(SCAN, true)); // the room says the same again before it hears
        idle(50);
        assertEquals(0, showing());
        assertTrue("the Chat card is still up", layer().getOpen());
        RoomPlayUi.INSTANCE.show(pairing(null, true));
        idle(50);
        RoomPlayUi.INSTANCE.show(pairing(SCAN, true)); // a new pairing after that one ended
        idle(50);
        assertEquals(1, showing());
        card().cancel(); // Back is Cancel, once
        idle(50);
        assertEquals(List.of("pairCancel", "pairCancel"), calls);
        assertEquals(0, showing());
        done();
    }

    @Test public void aLinkTooLongForTheQrIsRecoverable() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(pairing(new Pairing(PairStep.SCAN, "x".repeat(107), ""), false));
        idle(50);
        assertNotNull("Pairing Expired, not a crash", inCard("Pairing Expired"));
        clickInCard("Try Again");
        assertEquals(List.of("pairPhone"), calls);
        done();
    }

    @Test public void backOnTheConnectionRowAsksAndStayBringsItBack() throws Exception {
        animations(false);
        List<Viewer> me = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(ALEX_YOU, Presence.RECONNECTING));
        RoomPlay lost = with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false);
        open(lost, false);
        recordPlayer();
        View row = getField(layer(), "waitRow");
        press(KeyEvent.KEYCODE_BACK);
        assertNotNull("Leave Room? on top", find(root, "Leave Room?"));
        assertEquals("and no card", 0, showing());
        RoomPlayUi.INSTANCE.show(lost); // the same state again
        idle(50);
        assertTrue(find(root, "Stay").isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER); // Stay
        assertNull(find(root, "Leave Room?"));
        assertNotNull("still out of reach: the row says so", find(row, "Reconnecting…"));
        // Couldn't Reconnect under Leave Room?: its buttons out of reach, then the remote back on Continue Alone.
        RoomPlayUi.INSTANCE.show(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false));
        idle(50);
        press(KeyEvent.KEYCODE_BACK);
        assertTrue(find(root, "Stay").isFocused());
        View alone = find(row, "Continue Alone");
        assertFalse(alone.isFocusable());
        press(KeyEvent.KEYCODE_BACK); // Back on the question is Stay too
        assertNull(find(root, "Leave Room?"));
        assertTrue(alone.isFocused());
        assertTrue(calls.isEmpty());
        // Continue Alone on Leave Room? with a room that answers late: the row does not come back over the movie.
        press(KeyEvent.KEYCODE_BACK);
        assertTrue(find((View) getField(layer(), "askBox"), "Continue Alone").requestFocus());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        RoomPlayUi.INSTANCE.show(lost);
        idle(50);
        assertNotEquals(View.VISIBLE, row.getVisibility());
        assertEquals(List.of("continueAlone"), calls);
        done();
    }

    @Test public void roomClosedOnceAndOnlyOnce() throws Exception {
        animations(false);
        RoomPlay closedEmpty = new RoomPlay(List.of(), null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, null, true);
        open(closedEmpty, false); // no one left in it: no endless open and close
        recordPlayer();
        assertNotNull(find(root, "Room Closed"));
        pressFocused(KeyEvent.KEYCODE_DPAD_RIGHT);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER); // Continue Alone; the room has not answered yet
        RoomPlayUi.INSTANCE.show(closedEmpty);
        idle(50);
        assertNull("not asked again", find(root, "Room Closed"));
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER); // a second quick OK does not exit
        assertEquals(List.of("continueAlone"), calls);
        done();
        calls.clear();
        RoomPlay closed = with(people(false, W), null, false, java.util.Set.of(), SCAN, null, Link.LOST, true);
        open(closed, false);
        recordPlayer();
        assertNotNull(find(root, "Room Closed"));
        assertNotNull("what a guest reads after the host's End for Everyone", find(root, "The host ended the room."));
        assertEquals("Room Closed owns the screen: no pairing card", 0, showing());
        assertNotEquals("and no connection row", View.VISIBLE, ((View) getField(layer(), "waitRow")).getVisibility());
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)); // a release whose press was elsewhere
        player.dispatchKeyEvent(KeyEvent.changeFlags(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK), 0));
        player.dispatchKeyEvent(KeyEvent.changeFlags(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK), KeyEvent.FLAG_CANCELED));
        idle(50);
        assertTrue("neither exits", calls.isEmpty());
        assertNotNull(find(root, "Room Closed"));
        press(KeyEvent.KEYCODE_BACK);
        assertEquals("a whole Back is Exit", List.of("leave", "exitPlayer"), calls);
        done();
    }

    @Test public void theWaitNeverTakesTheRemoteFromAQuestion() throws Exception {
        animations(false);
        open(plain(true), false);
        press(KeyEvent.KEYCODE_BACK);
        assertTrue(find(root, "Stay").isFocused());
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 8, 10, false), List.of(), List.of(), false, false));
        idle(50);
        assertTrue("Stay keeps the remote", find(root, "Stay").isFocused());
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 8, 10, true), List.of(), List.of(), false, false));
        idle(50);
        assertTrue(find(root, "Stay").isFocused());
        RoomPlayUi.INSTANCE.show(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 7, 10, false), List.of(), List.of(), false, false));
        idle(50);
        assertTrue("a new count under it: Stay still has it", find(root, "Stay").isFocused());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("OK was Stay, not Continue Without", calls.isEmpty());
        assertNull(find(root, "Leave Room?"));
        assertNotNull("Continue Without has the remote after", root.findFocus());
        assertSame(getField(layer(), "waitPill"), root.findFocus());
        done();
    }

    @Test public void stopLeavesAtOnceAndPlayPauseWorksFromACard() throws Exception {
        animations(false);
        open(pairing(SCAN, false), false);
        Dialog d = card();
        d.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        d.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        idle(50);
        assertEquals("Play/Pause from the card, once", List.of("pause"), calls);
        assertTrue(d.isShowing());
        calls.clear();
        d.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
        assertEquals("Stop: out of the room, silent, on the first press", List.of("pause", "leave"), calls);
        assertTrue(player.isFinishing());
        assertEquals(0, showing());
        done();
        // Offline, on Couldn't Reconnect, with the controls up.
        calls.clear();
        open(with(people(false, W), null, false, java.util.Set.of(), null, null, Link.FAILED, false), true);
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
        assertEquals(List.of("pause", "leave"), calls);
        assertTrue(player.isFinishing());
        done();
        // Over the picture and over a question too.
        calls.clear();
        open(plain(true), false);
        press(KeyEvent.KEYCODE_BACK);
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
        assertEquals(List.of("pause", "leave"), calls);
        done();
        // On your own: the player's Stop as before (the room does not take it).
        calls.clear();
        open(play(List.of(), null, new RoomNotice(6, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false), false);
        assertNull("the player's as ever", layer().key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP), false));
        assertFalse(calls.contains("leave"));
        done();
    }

    @Test public void theTrackCardWaitsItsTurn() throws Exception {
        animations(false);
        open(plain(true), false);
        recordPlayer();
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), SCAN, null, null, false));
        idle(50);
        assertNotNull("pairing first", inCard("Scan to Pair"));
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, Link.LOST, false));
        idle(50);
        assertEquals("the row says it, no card", 0, showing());
        assertNotNull(find(root, "Reconnecting…"));
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertEquals(1, showing());
        assertNotNull("then the track, still owed", inCard("Track Unavailable"));
        clickInCard("Keep Current");
        RoomPlayUi.INSTANCE.show(plain(true));
        idle(50);
        assertEquals("answered: once", 0, showing());
        done();
    }

    @Test public void aPersonsMenuGoesWithThePerson() throws Exception {
        animations(false);
        open(plain(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        assertEquals("p-sam", root.findFocus().getTag());
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(inCard("Mute"));
        List<Viewer> noSam = List.of(new Viewer(MAYA_HOST_YOU, W), new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W));
        RoomPlayUi.INSTANCE.show(play(noSam, null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertNull("Sam left: their menu goes", card());
        assertEquals("the remote on the next person", "p-priya", root.findFocus().getTag());
        // Remove Priya?, then this TV is no longer the host: the question goes and Remove does nothing.
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        clickInCard("Remove");
        assertNotNull(inCard("Remove Priya?"));
        View remove = inCard("Remove");
        Seat mayaGuest = seat("Maya", false, true), priyaHost = seat("Priya", true, false);
        RoomPlayUi.INSTANCE.show(play(List.of(new Viewer(mayaGuest, W), new Viewer(priyaHost, W), new Viewer(JORDAN_S, W)), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertNull(card());
        remove.performClick();
        idle(50);
        assertTrue("nothing removed", calls.isEmpty());
        done();
        // The host's Leave Room?, then no longer the host: asked again without End for Everyone.
        open(plain(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        ((View) root.findViewWithTag("leave")).requestFocus();
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertNotNull(find(root, "End for Everyone"));
        RoomPlayUi.INSTANCE.show(plain(false));
        idle(50);
        assertNull(find(root, "End for Everyone"));
        assertNotNull(find(root, "Leave Room?"));
        assertTrue(calls.isEmpty());
        done();
    }

    // ---------------------------------------------------------------- slice 3b fix 2

    @Test public void stopOnAnEmptyRoomClosed() throws Exception {
        animations(false);
        open(new RoomPlay(List.of(), null, null, null, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, null, true), false);
        assertNotNull(find(root, "Room Closed"));
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
        assertEquals("silent first, then the room is told", List.of("pause", "leave"), calls);
        assertTrue(player.isFinishing());
        done();
    }

    @Test public void heldPlayPauseOverAQuestionOrTheWaitTogglesOnce() throws Exception {
        animations(false);
        open(plain(true), false);
        press(KeyEvent.KEYCODE_BACK); // Leave Room?
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        for (int i = 1; i <= 3; i++) player.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, i));
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        assertEquals("over the question", List.of("pause"), calls);
        done();
        calls.clear();
        open(play(people(true, Presence.BUFFERING), null, null, new Hold(SAM_S, 7, 10, false), List.of(), List.of(), false, false), false);
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        for (int i = 1; i <= 3; i++) player.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, i));
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        assertEquals("over the wait card", List.of("pause"), calls);
        done();
    }

    @Test public void theConnectionTakesTheWaitsRowAndGivesItBack() throws Exception {
        animations(false);
        List<Viewer> v = people(true, Presence.BUFFERING);
        Hold hold = new Hold(SAM_S, 7, 10, false);
        open(play(v, null, null, hold, List.of(), List.of(), false, false), false);
        ViewGroup box = getField(layer(), "waitRow");
        DrainButton pill = getField(layer(), "waitPill");
        assertEquals(View.VISIBLE, box.getVisibility());
        RoomPlayUi.INSTANCE.show(new RoomPlay(v, null, null, hold, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, Link.LOST, false));
        idle(50);
        assertEquals("no card", 0, showing());
        assertEquals("Reconnecting… in the wait's place", 1, box.getChildCount());
        assertNotNull(find(box, "Reconnecting…"));
        assertNull(getField(layer(), "waitPill"));
        assertNull("Continue Without gone with the wait's words", pill.getParent());
        assertEquals("no second entrance", 1f, box.getAlpha(), 0f);
        RoomPlayUi.INSTANCE.show(play(v, null, null, new Hold(SAM_S, 5, 10, false), List.of(), List.of(), false, false));
        idle(50);
        assertEquals(View.VISIBLE, box.getVisibility());
        assertNull(find(box, "Reconnecting…"));
        DrainButton again = getField(layer(), "waitPill");
        assertSame("the wait back, Continue Without has the remote", again, root.findFocus());
        done();
        // Continue Alone, Leave Room?'s over Reconnecting… or the row's own on Couldn't Reconnect, the room slow to answer:
        // nothing of the room's comes back (wait, line at the top, chat, reactions, corner, panels).
        for (Link link : new Link[]{Link.LOST, Link.FAILED}) {
            calls.clear();
            open(new RoomPlay(v, null, null, hold, List.of(), List.of(), false, false, false, java.util.Set.of(), null, null, link, false), false);
            box = getField(layer(), "waitRow");
            if (link == Link.LOST) {
                press(KeyEvent.KEYCODE_BACK);
                find(root, "Continue Alone").requestFocus();
            } else assertTrue(link + ": the remote on Continue Alone", find(box, "Continue Alone").isFocused());
            pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
            RoomPlayUi.INSTANCE.show(new RoomPlay(v, null, new RoomNotice(70, NoticeKind.PLAYING, SAM_S, null), new Hold(SAM_S, 6, 10, false),
                List.of(new ChatLine(71, SAM_S, "Still there?")), List.of(new Reaction(72, PRIYA_S, 1)), false, false, false, java.util.Set.of(), null, null, link, false));
            idle(50);
            assertEquals(link + ": no card", 0, showing());
            assertNotEquals(link + ": no row", View.VISIBLE, box.getVisibility());
            View g = root.findFocus();
            assertTrue(link + ": not the remote on Continue Without", !(g instanceof DrainButton));
            assertNull(find(root, "Still there?"));
            assertNull(find(root, "Playing"));
            assertEquals(View.GONE, ((View) getField(layer(), "stackBox")).getVisibility());
            pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
            layer().openPeople();
            assertFalse("no panel", layer().getOpen());
            assertEquals(link + ": one choice, and OK can't continue without Sam", List.of("continueAlone"), calls);
            done();
        }
    }

    @Test public void leavingFromLeaveRoomKeepsTheRecoveryCardDown() throws Exception {
        animations(false);
        List<Viewer> me = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(ALEX_YOU, Presence.RECONNECTING));
        RoomNotice track = new RoomNotice(40, NoticeKind.TRACK_MISSING, null, null);
        // Nothing else pending, a missing track owed, a pairing step held: none comes up while the room answers late.
        RoomPlay[] lost = {
            with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false),
            with(me, track, false, java.util.Set.of(), null, null, Link.LOST, false),
            with(me, null, false, java.util.Set.of(), SCAN, null, Link.LOST, false)};
        String[] pending = {"nothing", "a track", "a pairing step"};
        for (int k = 0; k < lost.length; k++) for (String choice : new String[]{"Continue Alone", "Leave Room"}) {
            String what = choice + " with " + pending[k] + " pending";
            calls.clear();
            open(lost[k], false);
            recordPlayer();
            assertNotNull(what, find(root, "Reconnecting…"));
            press(KeyEvent.KEYCODE_BACK); // Leave Room?
            View b = find(root, choice);
            b.requestFocus();
            pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
            assertEquals(what, 0, showing());
            RoomPlayUi.INSTANCE.show(lost[k]); // the room has not answered yet
            idle(50);
            assertEquals(what + ": nothing while the room answers", 0, showing());
            assertEquals(choice.equals("Leave Room") ? List.of("leave", "exitPlayer") : List.of("continueAlone"), calls);
            if (choice.equals("Continue Alone")) {
                RoomPlayUi.INSTANCE.show(play(List.of(), null, new RoomNotice(41, NoticeKind.ALONE, null, null), null, List.of(), List.of(), false, false));
                idle(50);
                assertEquals(what + ": answered, on your own", 0, showing());
            }
            done();
        }
        // Back in the room before it answered: what is still owed comes up, the card its key names.
        calls.clear();
        open(lost[1], false);
        recordPlayer();
        press(KeyEvent.KEYCODE_BACK);
        find(root, "Continue Alone").requestFocus();
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        RoomPlayUi.INSTANCE.show(with(me, track, false, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertEquals(1, showing());
        assertNotNull(inCard("Track Unavailable"));
        assertNull("and no row", find(root, "Reconnecting…"));
        done();
    }

    @Test public void pairPhoneIsSentOnceUntilTheRoomAnswers() throws Exception {
        animations(false);
        open(plain(false), false);
        controls(roomButton(1));
        roomButton(1).performClick();
        idle(300);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(List.of("pairPhone"), calls);
        RoomPlayUi.INSTANCE.show(pairing(SCAN, false));
        idle(50);
        clickInCard("Cancel");
        RoomPlayUi.INSTANCE.show(pairing(null, false));
        idle(50);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER); // answered: Pair Phone works again
        assertEquals(List.of("pairPhone", "pairCancel", "pairPhone"), calls);
        done();
    }

    @Test public void theTrackCardFollowsAMenuThatWent() throws Exception {
        animations(false);
        open(plain(true), false);
        controls(roomButton(2));
        roomButton(2).performClick();
        idle(400);
        pressFocused(KeyEvent.KEYCODE_DPAD_CENTER); // Sam's menu
        assertNotNull(inCard("Mute"));
        RoomNotice track = new RoomNotice(30, NoticeKind.TRACK_MISSING, null, null);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, track, null, List.of(), List.of(), false, false));
        idle(50);
        assertNotNull("the track waits for the menu", inCard("Mute"));
        List<Viewer> noSam = List.of(new Viewer(MAYA_HOST_YOU, W), new Viewer(PRIYA_S, W), new Viewer(JORDAN_S, W));
        RoomPlayUi.INSTANCE.show(play(noSam, null, track, null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals(1, showing());
        assertNotNull("Sam left: his menu went and the track card is up", inCard("Track Unavailable"));
        done();
    }

    // ---------------------------------------------------------------- Main Shield TV fixes (2026-12-18)

    /** The open React tray: in every chat position the subtitles' box ends 16 px left of it, as Skip Intro moves left of it; Bottom
     *  Right's box (beside the chat, on the left) is already clear and stays. Closed, the box is as before. */
    @Test public void theSubtitlesEndLeftOfTheOpenTray() throws Exception {
        animations(false);
        TEXT = true; // a subtitle track on, as on the TV
        String[] names = {"bottom-left", "bottom-right", "top-left", "top-right"};
        for (ChatCorner c : ChatCorner.values()) {
            open(play(people(true, W), null, null, null, List.of(), List.of(), false, false), false);
            layer().pickCorner(c);
            captionTop(832);
            androidx.media3.ui.SubtitleView sv = subs("As you know, that is the first rule we teach here, every year.");
            idle(50);
            int[] before = subsBox(sv);
            layer().openTray(true);
            idle(50);
            int trayLeft = box(tray())[0];
            int[] open = subsBox(sv);
            assertTrue(c + ": ends 16 px left of the tray " + open[1] + " " + trayLeft, open[1] <= trayLeft - 16);
            assertEquals(c + ": 96 px in, as the dock", 96, open[0]);
            assertEquals(c + ": exactly there", trayLeft - 16, open[1]);
            View output = sv.getChildAt(0);
            assertTrue(c + ": Media3 draws in that box", at(output)[0] + output.getWidth() <= trayLeft - 16);
            shot("tray-subs-" + names[c.ordinal()]);
            callInstanceMethod(layer(), "closeAlone");
            idle(400);
            assertArrayEquals(c + ": closed, as before", before, subsBox(sv));
            done();
        }
        // With the controls up (the tray over the dock) too.
        open(plain(true), false);
        androidx.media3.ui.SubtitleView sv = subs("As you know, that is the first rule we teach here, every year.");
        controls(roomButton(0));
        int[] before = subsBox(sv);
        layer().openTray(false);
        idle(50);
        assertArrayEquals("over the dock they sit above it and keep their width (owner 2026-12-22)", before, subsBox(sv));
        done();
        // The chat up too: a cue that comes goes in the zone from 640 px to 16 px left of the tray (the design's tray-open rule).
        open(plain(true), false);
        layer().pickCorner(ChatCorner.BOTTOM_LEFT); // the loop above left Top Right picked
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, designChat(1), List.of(), false, false));
        idle(50);
        layer().openTray(true);
        idle(50);
        int trayLeft = box(tray())[0];
        int[] words = ink(subs("As you know, that is the first rule we teach here, every year."));
        System.out.println("tray open, chat up: " + Arrays.toString(words) + ", tray " + trayLeft);
        assertTrue("in the zone " + Arrays.toString(words), words[0] >= 640 && words[1] <= trayLeft - 16);
        assertEquals("wrapped, it is centred on the screen as the zone allows " + Arrays.toString(words), 960, (words[0] + words[1]) / 2, 8);
        shot("tray-subs-chat");
        // A cue too short to reach the zone's edge goes to the screen's middle too, not the box's (review 2, N3).
        assertCentredNear("tray open, a short cue", ink(subs("Oh.")));
        // A centred picture cue goes to the screen's middle as far as the zone allows, as text does (review 2, S2).
        int inner = subsBox(subs())[1] - subsBox(subs())[0];
        Cue pgs = new Cue.Builder().setBitmap(Bitmap.createBitmap(40, 4, Bitmap.Config.ARGB_8888)).setPosition(0.5f)
            .setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE).setLine(0.85f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START)
            .setSize(300f / inner).setBitmapHeight(0.05f).build();
        androidx.media3.ui.SubtitleView psv = subs(pgs);
        Cue shown = (Cue) ((List<?>) getField(psv.getChildAt(0), "cues")).get(0);
        float pl = subsBox(psv)[0] + shown.position * inner;
        assertEquals("a picture: centred on the screen, as wide as it was", 960, pl + shown.size * inner / 2, 2);
        assertEquals(300f, shown.size * inner, 1);
        done();
        // Bottom Right, the tray open: a short cue and a long one are both on the screen's middle as far as the zone allows (review 2, S1).
        open(plain(true), false);
        layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
        RoomPlayUi.INSTANCE.show(play(people(true, W), null, null, null, designChat(1), List.of(), false, false));
        idle(50);
        layer().openTray(true);
        idle(50);
        trayLeft = box(tray())[0];
        assertCentredNear("Bottom Right, tray open, a short cue", ink(subs("He's here.")));
        words = ink(subs("Cooper, this is no time for caution, we have to leave before the window closes on all of us."));
        System.out.println("Bottom Right, tray open, a long cue: " + Arrays.toString(words) + ", tray " + trayLeft);
        assertTrue("in the zone " + Arrays.toString(words), words[0] >= 96 && words[1] <= trayLeft - 16);
        int mid = (words[0] + words[1]) / 2;
        assertTrue("on the screen's middle, or as near as the zone allows (its right edge on the zone's) " + Arrays.toString(words),
            Math.abs(mid - 960) <= 8 || mid < 960 && words[1] >= trayLeft - 16 - 16);
        done();
    }

    private static void assertCentredNear(String what, int[] ink) {
        System.out.println(what + ": " + Arrays.toString(ink));
        assertEquals(what + ": centred on the screen " + Arrays.toString(ink), 960, (ink[0] + ink[1]) / 2f, 8);
    }

    private static Cue topCue(String text) {
        return new Cue.Builder().setText(text).setLine(0.08f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START) // as SubRip's {\an8}
            .setPosition(0.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE).build();
    }

    @SuppressWarnings("unchecked")
    private List<Cue> lowered(List<Cue> cues) { return (List<Cue>) callInstanceMethod(player, "lowered", ClassParameter.from(List.class, cues)); }

    /** Where a fraction-placed START cue starts, in screen px. */
    private int cueTopPx(androidx.media3.ui.SubtitleView sv, Cue cue) {
        int box = sv.getHeight() - sv.getPaddingTop() - sv.getPaddingBottom();
        return at(sv)[1] + sv.getPaddingTop() + Math.round(cue.line * box);
    }

    /** A cue the film places at the top: while the pill row (with Continue Without) or the chip under the faces shows, it starts 16
     *  px under the lower of them; a bottom cue never moves, and with nothing at the top neither does the top one. */
    @Test public void topPlacedSubtitlesClearThePillAndTheChip() throws Exception {
        animations(false);
        Cue top = topCue("One hundred years ago, in 1859,");
        Cue foot = new Cue.Builder().setText("In her first year,").build();
        // The host's wait: the pill and Continue Without.
        open(waiting(true, false, 6, false), false);
        androidx.media3.ui.SubtitleView sv = subs("x");
        idle(50);
        ViewGroup row = getField(layer(), "waitRow");
        assertEquals(View.VISIBLE, row.getVisibility());
        List<Cue> moved = lowered(List.of(top, foot));
        assertEquals("under the pill row", at(row)[1] + row.getHeight() + 16, cueTopPx(sv, moved.get(0)), 1);
        assertEquals("its anchor kept", Cue.ANCHOR_TYPE_START, moved.get(0).lineAnchor);
        assertSame("the bottom cue as it was", foot, moved.get(1));
        // Two cues on two top lines (WebVTT line:0 and line:1): they move together and keep their spacing.
        Cue second = new Cue.Builder().setText("in her second year,").setLine(0.15f, Cue.LINE_TYPE_FRACTION)
            .setLineAnchor(Cue.ANCHOR_TYPE_START).setPosition(0.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE).build();
        List<Cue> both = lowered(List.of(top, second));
        assertEquals("the higher under the pill row", at(row)[1] + row.getHeight() + 16, cueTopPx(sv, both.get(0)), 1);
        assertEquals("the spacing kept", 0.15f - 0.08f, both.get(1).line - both.get(0).line, 1e-4f);
        callInstanceMethod(player, "showCues", ClassParameter.from(List.class, List.of(top)),
            ClassParameter.from(boolean.class, false));
        shot("top-subs-under-continue-without");
        // The wait over: back where the film puts it.
        RoomPlayUi.INSTANCE.show(plain(true));
        idle(400);
        assertSame("nothing at the top: no change", top, lowered(List.of(top)).get(0));
        done();
        // Sam buffering, no wait: the chip under the faces at the top right.
        open(play(people(true, Presence.BUFFERING), null, null, null, List.of(), List.of(), false, false), false);
        sv = subs("x");
        idle(50);
        View stack = getField(layer(), "stackBox");
        assertEquals(View.VISIBLE, ((View) getField(layer(), "offNote")).getVisibility());
        moved = lowered(List.of(top));
        assertEquals("under the chip", at(stack)[1] + stack.getHeight() + 16, cueTopPx(sv, moved.get(0)), 1);
        callInstanceMethod(player, "showCues", ClassParameter.from(List.class, List.of(top)),
            ClassParameter.from(boolean.class, false));
        shot("top-subs-under-face-chip");
        done();
        // The normal player: as the film places it.
        open(null, false);
        subs("x");
        idle(50);
        assertSame(top, lowered(List.of(top)).get(0));
        callInstanceMethod(player, "showCues", ClassParameter.from(List.class, List.of(top)),
            ClassParameter.from(boolean.class, false));
        shot("top-subs-normal-player"); // where the film puts it, for comparison
        host.finish();
    }

    /** "Your preferred track isn't available." answers itself after 8 s, keeping the current track as Keep Current does, and never
     *  comes back for this title in this room. */
    @Test public void theTrackCardKeepsTheCurrentTrackAfterEightSeconds() throws Exception {
        animations(false);
        open(plain(true), false);
        recordPlayer();
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertNotNull(inCard("Track Unavailable"));
        idle(7_900);
        assertEquals("still up at 7.9 s", 1, showing());
        idle(200);
        assertEquals("gone at 8 s", 0, showing());
        assertFalse("the current track kept: no menu", (Boolean) getField(player, "menuOpen"));
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(21, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertEquals("never again for this title", 0, showing());
        done();
        // Answered at 2 s: its timer is dead, and a card that comes after it stays past the 8 s.
        open(plain(true), false);
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, null, false));
        idle(2_000);
        clickInCard("Keep Current");
        idle(50);
        RoomPlayUi.INSTANCE.show(with(people(true, W), null, false, java.util.Set.of(), SCAN, null, null, false));
        idle(50);
        assertNotNull(inCard("Scan to Pair"));
        idle(7_000);
        assertNotNull("the pairing card stays", inCard("Scan to Pair"));
        assertEquals(1, showing());
        done();
        // The room left at 2 s: nothing fires after.
        open(plain(true), false);
        RoomPlayUi.INSTANCE.show(with(people(true, W), new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null), false, java.util.Set.of(), null, null, null, false));
        idle(2_000);
        RoomPlayUi.INSTANCE.show(null);
        idle(8_000);
        assertEquals("the card went with the room", 0, showing());
        assertNull(getField(player, "room"));
        done();
    }

    /** While the Catching Up notice says it at the top, the corner chip "Catching Up" goes, and stays away after it (exp12). */
    @Test public void theCatchingUpNoticeTakesTheCornerChip() throws Exception {
        animations(false);
        open(play(people(false, Presence.CATCHING_UP), null, new RoomNotice(3, NoticeKind.CATCHING_UP, SAM_S, 4_263_000L), null, List.of(), List.of(), false, false), false);
        View chip = getField(layer(), "offNote");
        assertNotNull(find(root, "Catching Up"));
        assertEquals("the pill says it: no chip", View.GONE, chip.getVisibility());
        shot("catching-up-no-chip");
        idle(3_000);
        assertEquals("the notice over, the same catch-up: still no chip", View.GONE, chip.getVisibility());
        done();
    }

    /** The people-count note under the faces with the controls up: "Watch Party · 4" (owner's rename). Frame for the designer. */
    @Test public void thePeopleCountSaysWatchParty() throws Exception {
        animations(false);
        open(plain(true), false);
        controls(button("playPause"));
        idle(400);
        assertNotNull(find(root, "Watch Party · 4"));
        assertNull(find(root, "Watching Together · 4"));
        shot("watch-party-count");
        done();
    }

    /** The track card's 8 s are time on screen: Reconnecting hides it at 3 s, and it comes back for the 5 s left, not 8. */
    @Test public void theTrackCardComesBackOnlyForItsTimeLeft() throws Exception {
        animations(false);
        open(plain(true), false);
        RoomNotice track = new RoomNotice(20, NoticeKind.TRACK_MISSING, null, null);
        RoomPlayUi.INSTANCE.show(with(people(true, W), track, false, java.util.Set.of(), null, null, null, false));
        idle(3_000);
        assertEquals(1, showing());
        RoomPlayUi.INSTANCE.show(with(people(true, W), track, false, java.util.Set.of(), null, null, Link.LOST, false));
        idle(5_000);
        assertEquals("Reconnecting… has the screen", 0, showing());
        RoomPlayUi.INSTANCE.show(with(people(true, W), track, false, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertNotNull("back", inCard("Track Unavailable"));
        idle(4_800);
        assertEquals("up for what was left", 1, showing());
        idle(300);
        assertEquals("gone at 8 s on screen", 0, showing());
        done();
        // Hidden at 7.5 s: under 1 s left, so it does not come back (the current track is kept).
        open(plain(true), false);
        RoomPlayUi.INSTANCE.show(with(people(true, W), track, false, java.util.Set.of(), null, null, null, false));
        idle(7_500);
        RoomPlayUi.INSTANCE.show(with(people(true, W), track, false, java.util.Set.of(), null, null, Link.LOST, false));
        idle(2_000);
        RoomPlayUi.INSTANCE.show(with(people(true, W), track, false, java.util.Set.of(), null, null, null, false));
        idle(50);
        assertEquals("not back for half a second", 0, showing());
        assertFalse("the current track kept: no menu", (Boolean) getField(player, "menuOpen"));
        done();
    }

    /** The Catching Up chip never shows for a catch-up the pill has said: not under the pill, not as it fades, not in the moment
     *  between the pill going and the catch-up ending (exp12 TV check: 0.2 s as the demo's catch-up ends). Still on 2 s after the
     *  pill has gone, the catch-up gets its chip back (fixes-tv-main N2). A later catch-up nobody announced has its chip. */
    @Test public void theCatchingUpChipWaitsForThePillToGo() throws Exception {
        animations(false);
        RoomPlay catching = play(people(false, Presence.CATCHING_UP), null, new RoomNotice(3, NoticeKind.CATCHING_UP, SAM_S, 4_263_000L), null, List.of(), List.of(), false, false);
        open(catching, false);
        View chip = getField(layer(), "offNote");
        View row = getField(layer(), "waitRow");
        for (int t = 0; row.getVisibility() != View.GONE; t += 50) {
            assertTrue("the pill goes", t < 4_000);
            idle(50);
            assertEquals("no chip at " + t + " ms", View.GONE, chip.getVisibility());
        }
        long gone = android.os.SystemClock.uptimeMillis();
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.CATCHING_UP), null, null, null, List.of(), List.of(), false, false));
        idle(200);
        assertEquals("still catching up, the pill gone: no chip", View.GONE, chip.getVisibility());
        shot("catching-up-no-chip-after-pill");
        idle(gone + 1_800 - android.os.SystemClock.uptimeMillis()); // 1.8 s after the pill went (the shot above waits too)
        assertEquals("not yet", View.GONE, chip.getVisibility());
        idle(300);
        assertEquals("still catching up 2 s on: the chip back", View.VISIBLE, chip.getVisibility());
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("caught up", View.GONE, chip.getVisibility());
        RoomPlayUi.INSTANCE.show(play(people(false, Presence.CATCHING_UP), null, null, null, List.of(), List.of(), false, false));
        idle(50);
        assertEquals("a new catch-up with no pill: its chip", View.VISIBLE, chip.getVisibility());
        done();
    }

    /** "Watch Party · 4" stays under the faces with the bar up while the wait alert shows (waitcard Round 3: only the chip goes). */
    @Test public void thePeopleCountStaysThroughAWait() throws Exception {
        animations(false);
        open(waiting(false, false, 10, false), false);
        controls(button("playPause"));
        idle(400);
        View note = getField(layer(), "together");
        assertEquals(View.VISIBLE, note.getVisibility());
        assertNotNull(find(root, "Watch Party · 4"));
        done();
    }

    /** Info's words never run under the subtitles: with it open the subtitles end over it, as over an open menu, and go back
     *  where they were when it closes. */
    @Test public void subtitlesClearTheInfoPopUp() throws Exception {
        animations(false);
        open(plain(false), false);
        setField(player, "meta", new Meta(new org.json.JSONObject().put("id", "tt0816692").put("type", "movie").put("name", "Interstellar")
            .put("description", "A team of explorers travel through a wormhole in space in an attempt to ensure humanity's survival."), null));
        androidx.media3.ui.SubtitleView sv = subs("Cooper, this is no time for caution.", "We have to leave now.");
        controls(button("playPause"));
        idle(50);
        float before = getField(sv, "bottomPaddingFraction");
        callInstanceMethod(player, "showInfo");
        idle(400);
        View stack = ((ViewGroup) getField(player, "infoLayer")).getChildAt(0);
        float fraction = getField(sv, "bottomPaddingFraction");
        int cuesBottom = at(sv)[1] + sv.getHeight() - Math.round(fraction * sv.getHeight());
        assertTrue("the subtitles end over Info (" + cuesBottom + " vs " + at(stack)[1] + ")", cuesBottom <= at(stack)[1]);
        shot("info-under-subtitles");
        callInstanceMethod(player, "hideInfo", ClassParameter.from(boolean.class, true));
        idle(400);
        assertEquals("back where they were", before, (Float) getField(sv, "bottomPaddingFraction"), 0.001f);
        done();
    }

    /** A menu opened while the room is paused stays while it is paused, and goes 5 s after the room plays again. */
    @Test public void aMenuOpenedWhilePausedGoesFiveSecondsAfterPlay() throws Exception {
        animations(false);
        open(plain(true), true);
        controls(button("audioButton"));
        callInstanceMethod(player, "openMenu");
        idle(6_000);
        assertTrue("paused: it stays", (Boolean) getField(player, "menuOpen"));
        playing[0] = true;
        callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, true), ClassParameter.from(int.class, 1));
        idle(4_800);
        assertTrue((Boolean) getField(player, "menuOpen"));
        idle(400);
        assertFalse("5 s after play: gone", (Boolean) getField(player, "menuOpen"));
        done();
    }

    /** In a room an open Audio & Subtitles menu or Info goes with the bar after 5 s with no key (a key keeps it up); the player
     *  alone keeps it up until a key, as .26 does. */
    @Test public void aMenuInARoomGoesWithTheBarsTimer() throws Exception {
        animations(false);
        open(plain(true), false);
        controls(button("audioButton"));
        callInstanceMethod(player, "openMenu");
        idle(4_000);
        assertTrue((Boolean) getField(player, "menuOpen"));
        // A key in the menu, as the player first sees it (the rest of its way ends in the rig's empty window).
        try { player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)); }
        catch (NullPointerException rigWindow) { assertTrue("only the rig's empty window", String.valueOf(rigWindow.getMessage()).contains("mDecor")); }
        idle(4_500);
        assertTrue("a key keeps it up", (Boolean) getField(player, "menuOpen"));
        idle(700);
        assertFalse("5 s with no key: gone", (Boolean) getField(player, "menuOpen"));
        assertFalse("with the bar", (Boolean) getField(player, "shown"));
        controls(button("infoButton"));
        callInstanceMethod(player, "showInfo");
        idle(5_200);
        assertFalse("Info too", (Boolean) getField(player, "infoOpen"));
        done();
        open(null, false);
        controls(button("audioButton"));
        callInstanceMethod(player, "openMenu");
        idle(12_000);
        assertTrue("the player alone: up until a key", (Boolean) getField(player, "menuOpen"));
        done();
    }

    /** Closing Audio & Subtitles or Info: the subtitles stay over it while it fades and move back once it has gone, never
     *  through it (exp12 TV check). */
    @Test public void subtitlesMoveBackOnlyOnceThePanelHasGone() throws Exception {
        animations(false);
        open(plain(false), false);
        setField(player, "meta", new Meta(new org.json.JSONObject().put("id", "tt0816692").put("type", "movie").put("name", "Interstellar")
            .put("description", "A team of explorers travel through a wormhole in space in an attempt to ensure humanity's survival."), null));
        androidx.media3.ui.SubtitleView sv = subs("Ladies and gentlemen, boys,", "the light of knowledge.");
        controls(button("playPause"));
        idle(50);
        float resting = getField(sv, "bottomPaddingFraction");
        callInstanceMethod(player, "openMenu");
        idle(400);
        float above = getField(sv, "bottomPaddingFraction");
        assertTrue("over the menu", above > resting);
        callInstanceMethod(player, "closeMenu", ClassParameter.from(boolean.class, false), ClassParameter.from(boolean.class, true),
            ClassParameter.from(boolean.class, false));
        assertEquals("the menu still fading: still over it", above, (Float) getField(sv, "bottomPaddingFraction"), 0.001f);
        idle(400);
        assertEquals("gone: back", resting, (Float) getField(sv, "bottomPaddingFraction"), 0.001f);
        callInstanceMethod(player, "showInfo");
        idle(400);
        above = getField(sv, "bottomPaddingFraction");
        assertTrue("over Info", above > resting);
        callInstanceMethod(player, "hideInfo", ClassParameter.from(boolean.class, true));
        assertEquals("Info still fading: still over it", above, (Float) getField(sv, "bottomPaddingFraction"), 0.001f);
        idle(400);
        assertEquals("gone: back", resting, (Float) getField(sv, "bottomPaddingFraction"), 0.001f);
        done();
    }

    /** The menu open as the controls hide (5 s with no key in a room): the subtitles go down once the controls have gone, not
     *  before them, and end where they sit with no controls. */
    @Test public void subtitlesGoDownWithTheControlsWhenAMenuGoesWithThem() throws Exception {
        animations(false);
        open(plain(true), false);
        androidx.media3.ui.SubtitleView sv = subs("Ladies and gentlemen, boys,", "the light of knowledge.");
        controls(button("playPause"));
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        float bare = getField(sv, "bottomPaddingFraction"); // the controls gone, no menu
        controls(button("audioButton"));
        callInstanceMethod(player, "openMenu");
        idle(400);
        assertTrue("over the menu", (Float) getField(sv, "bottomPaddingFraction") > bare);
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        assertEquals(View.GONE, ((View) getField(player, "controls")).getVisibility());
        assertEquals("where they sit with no controls", bare, (Float) getField(sv, "bottomPaddingFraction"), 0.001f);
        done();
    }

    // ---------------------------------------------------------------- the host's move on a guest's TV (guest-view.md item 1)

    private static final long MOVED_AT = (72 * 60 + 40) * 1000L;
    /** The host's seek has just come (the room plays on): Maya moved it to 1:12:40. */
    private static RoomPlay hostMoved(boolean host) {
        return play(people(host, W), null, new RoomNotice(7, NoticeKind.MOVED, host ? SAM_S : MAYA_HOST, MOVED_AT), null, List.of(), List.of(), false, false);
    }
    /** The landing pauses this TV's decoder for a moment, then it plays on (as RoomPlayback does). */
    private void landing(boolean play) {
        playing[0] = play;
        callInstanceMethod(player, "playIntent", ClassParameter.from(boolean.class, play), ClassParameter.from(int.class, 1));
    }
    private View dockRow() { return getField(player, "dockRow"); }
    private boolean barOnly() { return getField(player, "barOnly"); }
    private boolean shown() { return getField(player, "shown"); }
    private int[] where(View v) { int[] at = new int[2]; v.getLocationInWindow(at); return at; }

    /** The host's skip on a guest's TV that shows nothing: the timeline alone (times, bar, thumb), no buttons, no focus, no shade;
     *  it goes after the usual 5 s once the film plays on. The top pill and Ends at are as with the controls up. */
    @Test public void aHostsMoveGivesAGuestTheBarOnly() throws Exception {
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        idle(400);
        assertTrue(shown());
        assertTrue(barOnly());
        assertEquals(View.VISIBLE, ((View) getField(player, "controls")).getVisibility());
        assertEquals("no buttons", View.INVISIBLE, dockRow().getVisibility());
        assertTrue("the timeline", ((View) getField(player, "timeRow")).isShown());
        assertNull("no focus on the controls", ((ViewGroup) getField(player, "controls")).findFocus());
        assertEquals("no paused shade: nobody paused", View.GONE, ((View) getField(player, "pausedShade")).getVisibility());
        assertNotNull("the pill says the move", find(root, "Moved to 1:12:40"));
        landing(true);
        idle(400);
        assertTrue("still up while it plays on", shown() && barOnly());
        idle(5_000);
        assertFalse("the usual timeout", shown());
        assertFalse(barOnly());
        // The next time the controls come (a key), they are whole again.
        down(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(shown());
        assertEquals(View.VISIBLE, dockRow().getVisibility());
        done();
    }

    /** A second host move while the first one's landing still holds this TV paused: the timeline alone stays 5 s from the
     *  second move, not the first (Opus S3). */
    @Test public void aSecondHostMoveDuringTheLandingRestartsTheBarsTimeout() throws Exception {
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        idle(3_000);
        assertTrue(shown() && barOnly());
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, new RoomNotice(8, NoticeKind.MOVED, MAYA_HOST, MOVED_AT + 30_000),
            null, List.of(), List.of(), false, false));
        idle(3_000);
        assertTrue("5 s from the second move", shown() && barOnly());
        idle(2_100);
        assertFalse(shown());
        done();
    }

    /** The guest's own key over the timeline alone: what it is with nothing up. Left or Down bring the full controls with the remote
     *  on Play; Back only takes the timeline away (no Leave Room?); a room pause brings the row too. */
    @Test public void aGuestKeyOverTheBarOnlyGivesTheFullControls() throws Exception {
        for (int code : new int[]{KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER}) {
            open(plain(false), false);
            RoomPlayUi.INSTANCE.show(hostMoved(false));
            landing(false);
            landing(true);
            idle(400);
            assertTrue(barOnly());
            down(code);
            idle(400);
            assertTrue(shown());
            assertFalse(barOnly());
            assertEquals(View.VISIBLE, dockRow().getVisibility());
            assertEquals(1f, dockRow().getAlpha(), 0f);
            assertTrue("the remote on Play", button("playPause").isFocused());
            done();
        }
        // Left over it: the timeline alone again, now with why (owner 2026-12-19).
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        landing(true);
        idle(400);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        idle(400);
        assertTrue(shown());
        assertTrue(barOnly());
        assertFalse(button("playPause").isFocused());
        assertNotNull(find(root, "Only the host can move the movie."));
        done();
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        landing(true);
        idle(400);
        press(KeyEvent.KEYCODE_BACK);
        idle(400);
        assertFalse("Back takes the timeline away", shown());
        assertFalse("and asks nothing", layer().getAsking());
        done();
        // The host pauses while it is up: the paused controls, whole.
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        idle(400);
        assertTrue(barOnly());
        RoomPlayUi.INSTANCE.show(play(people(false, W), new Pause(MAYA_HOST, MOVED_AT), null, null, List.of(), List.of(), false, false));
        landing(true);
        landing(false);
        idle(400);
        assertFalse(barOnly());
        assertEquals(View.VISIBLE, dockRow().getVisibility());
        assertTrue(button("playPause").isFocused());
        done();
    }

    /** The guest's own controls already up when the move comes: as today (whole, the remote on Play). */
    @Test public void aMoveOverAGuestsOwnControlsChangesNothingElse() throws Exception {
        open(plain(false), false);
        controls(button("playPause"));
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        idle(400);
        assertFalse(barOnly());
        assertEquals(View.VISIBLE, dockRow().getVisibility());
        assertTrue(button("playPause").isFocused());
        done();
    }

    /** The host's own TV: unchanged (a pause there brings the whole controls, the remote on Play). */
    @Test public void theHostsOwnTvIsUnchanged() throws Exception {
        open(plain(true), false);
        RoomPlayUi.INSTANCE.show(hostMoved(true));
        landing(false);
        idle(400);
        assertTrue(shown());
        assertFalse(barOnly());
        assertEquals(View.VISIBLE, dockRow().getVisibility());
        assertTrue(button("playPause").isFocused());
        done();
    }

    /** Owner 2026-12-19: a guest's Left, Right, Fast Forward or Rewind over the picture gives the timeline alone (no buttons, no
     *  focus on Pause) with "Only the host can move the movie.", gone after the usual 5 s. OK and Down still bring the full
     *  controls with the remote on Pause. */
    @Test public void aGuestsSeekKeysGiveTheBarOnlyWithTheNotice() throws Exception {
        for (int code : new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND}) {
            String name = KeyEvent.keyCodeToString(code);
            open(plain(false), false);
            down(code);
            idle(400);
            assertTrue(name, shown());
            assertTrue(name, barOnly());
            assertEquals(name + ": no buttons", View.INVISIBLE, dockRow().getVisibility());
            assertNull(name + ": no focus", ((ViewGroup) getField(player, "controls")).findFocus());
            assertNotNull(name + ": the notice", find(root, "Only the host can move the movie."));
            assertFalse(name + ": nothing moved", calls.stream().anyMatch(c -> c.startsWith("seek")));
            idle(5_000);
            assertFalse(name + ": the usual timeout", shown());
            done();
        }
        for (int code : new int[]{KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_DOWN}) {
            open(plain(false), false);
            down(code);
            idle(400);
            assertTrue(shown());
            assertFalse(barOnly());
            assertEquals(View.VISIBLE, dockRow().getVisibility());
            assertTrue("the remote on Pause", button("playPause").isFocused());
            done();
        }
        // The host's own Left is unchanged: the timeline with the remote on it, one step on.
        open(plain(true), false);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        idle(400);
        assertTrue(shown());
        assertFalse(barOnly());
        assertEquals(View.VISIBLE, dockRow().getVisibility());
        done();
    }

    /** For the owner: a guest's Left, before (the whole controls, the remote on Pause, the notice) and now. */
    @Test public void guestLeftRightFrames() throws Exception {
        open(plain(false), false);
        callInstanceMethod(player, "showControls", ClassParameter.from(View.class, button("playPause"))); // what Left did before
        layer().say(NoticeKind.ONLY_HOST);
        idle(400);
        shot("guestlr-before");
        done();
        open(plain(false), false);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        idle(400);
        shot("guestlr-after");
        done();
    }

    /** For the owner: a guest just after the host's skip, before (the whole controls, as the pause path brought them) and now. */
    @Test public void guestSeekFrames() throws Exception {
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        idle(400);
        callInstanceMethod(player, "showControls", ClassParameter.from(View.class, button("playPause"))); // what the landing did before
        idle(400);
        shot("guestseek-before");
        done();
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        landing(true);
        idle(400);
        shot("guestseek-after");
        done();
    }

    // ---------------------------------------------------------------- the timeline alone, lower; review-guestbar.md

    private View timeRow() { return getField(player, "timeRow"); }
    private int bottomOf(View v) { return where(v)[1] + v.getHeight(); }

    /** Owner 2026-12-19: alone, the timeline sits where the row's bottom is (40 px over the screen's bottom, 92 px lower than
     *  with the row), with the room's mark of who moved it; the full dock is as ever. No slide: it draws there. */
    @Test public void theTimelineAloneSitsOnTheRowsBottom() throws Exception {
        open(plain(false), false);
        controls(button("playPause"));
        idle(400);
        int rowBottom = bottomOf(dockRow()), barBottom = bottomOf(timeRow());
        assertEquals("the row: 40 px over the bottom", 1040, rowBottom);
        assertEquals("the timeline with the row: 132 px over the bottom", 948, barBottom);
        done();
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        idle(400);
        assertTrue(barOnly());
        assertEquals("alone, 92 px lower", 92f, timeRow().getTranslationY(), 0f);
        assertEquals("on the row's bottom", rowBottom, bottomOf(timeRow()));
        assertEquals("the mark of who moved it goes with it", 92f, layer().getBarDrop(), 0f);
        down(KeyEvent.KEYCODE_DPAD_DOWN);
        idle(400);
        assertFalse(barOnly());
        assertEquals("the full dock as ever", barBottom, bottomOf(timeRow()));
        assertEquals(rowBottom, bottomOf(dockRow()));
        assertEquals(0f, layer().getBarDrop(), 0f);
        done();
        // A guest's Left: the same place; a room pause over it brings the row and the timeline back up.
        open(plain(false), false);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        idle(400);
        assertEquals(rowBottom, bottomOf(timeRow()));
        callInstanceMethod(player, "showControls", ClassParameter.from(View.class, button("playPause")));
        idle(400);
        assertEquals(barBottom, bottomOf(timeRow()));
        done();
    }

    /** M1: the host skips again while the timeline is up alone: it stays alone (no shade, no row, no focus) and times out. */
    @Test public void aSecondHostMoveKeepsTheTimelineAlone() throws Exception {
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        landing(true);
        idle(2_000);
        landing(false);
        idle(50);
        assertTrue(shown());
        assertTrue("still alone", barOnly());
        assertEquals(View.INVISIBLE, dockRow().getVisibility());
        assertEquals("no shade", View.GONE, ((View) getField(player, "pausedShade")).getVisibility());
        assertNull("no focus", ((ViewGroup) getField(player, "controls")).findFocus());
        landing(true);
        idle(4_000);
        assertTrue("the 5 s start again from the second landing", shown());
        idle(1_500);
        assertFalse(shown());
        done();
    }

    /** M2: a held Right (or Fast Forward): its repeats leave the timeline alone up, and it goes 5 s on. */
    @Test public void aHeldSeekKeyLeavesTheTimelineUp() throws Exception {
        for (int code : new int[]{KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD}) {
            open(plain(false), false);
            down(code);
            for (int i = 1; i <= 6; i++) {
                player.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, i));
                idle(100);
            }
            idle(400);
            assertTrue(KeyEvent.keyCodeToString(code) + ": still up", shown() && barOnly());
            assertEquals(1f, ((View) getField(player, "controls")).getAlpha(), 0f);
            idle(5_000);
            assertFalse(shown());
            done();
        }
    }

    /** S1: a guest's Left in a paused room, after Back took the controls away: the timeline alone, gone after 5 s all the same. */
    @Test public void aGuestsLeftInAPausedRoomTimesOut() throws Exception {
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(play(people(false, W), new Pause(MAYA_HOST, AT), null, null, List.of(), List.of(), false, false));
        landing(false);
        idle(400);
        assertTrue("the paused controls", shown() && !barOnly());
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        idle(400);
        assertTrue(shown() && barOnly());
        idle(5_000);
        assertFalse("the usual timeout, paused too", shown());
        done();
    }

    /** S2: with animations off, the row comes back whole at once over the timeline alone, and the timeline alone ends gone. */
    @Test public void theTimelineAloneWithAnimationsOff() throws Exception {
        animations(false);
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        idle(50);
        assertTrue(barOnly());
        callInstanceMethod(player, "showControls", ClassParameter.from(View.class, button("playPause")));
        idle(20);
        assertEquals(View.VISIBLE, dockRow().getVisibility());
        assertEquals(1f, dockRow().getAlpha(), 0f);
        assertEquals(0f, timeRow().getTranslationY(), 0f);
        done();
        open(plain(false), false);
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        idle(5_100);
        assertFalse(shown());
        assertEquals(View.GONE, ((View) getField(player, "controls")).getVisibility());
        done();
    }

    /** The lowest edge Media3 drew cue [n]'s words at, in screen px. */
    /** TV check 2026-12-19: a two-line cue the file puts at the foot (as SSA does) clears the timeline alone by 16 px while it is up;
     *  once it has gone the cue is back where the file has it, and with the whole dock up it stays there, as ever. */
    @Test public void aFootPlacedCueClearsTheTimelineAlone() throws Exception {
        Cue foot = new Cue.Builder().setText("Don't you know what a phlegm-wad is?\nphlegm-wad?")
            .setLine(0.98f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build();
        open(plain(false), false);
        androidx.media3.ui.SubtitleView sv = subs(foot);
        idle(400);
        int bare = inkBottom(sv);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        landing(false);
        landing(true);
        idle(400);
        assertTrue(barOnly());
        int barTop = where(timeRow())[1];
        assertTrue("where the file has it, it reaches the timeline alone", bare > barTop);
        assertTrue("lifted clear, 16 px over it", inkBottom(sv) <= barTop - 16);
        idle(6_000);
        assertFalse(shown());
        assertEquals("the timeline gone: back", bare, inkBottom(sv));
        controls(button("playPause"));
        idle(400);
        assertFalse(barOnly());
        assertEquals("the whole dock: unchanged", bare, inkBottom(sv));
        done();
    }

    private int inkBottom(androidx.media3.ui.SubtitleView sv) {
        Bitmap b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        View out = sv.getChildAt(0);
        Object painter = ((List<?>) getField(out, "painters")).get(0);
        android.text.StaticLayout t = getField(painter, "textLayout");
        int top = getField(painter, "textTop");
        return at(out)[1] + top + t.getHeight();
    }

    /** For the owner: the timeline alone, lower, with a subtitle up and with the chat at Bottom Left (its typed lines step aside
     *  while the controls show, as ever; a reaction line stays above the timeline row). Subtitles keep their controls-up place. */
    @Test public void theTimelineAloneLowerFrames() throws Exception {
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(hostMoved(false));
        androidx.media3.ui.SubtitleView sv = subs("We have to leave before the window closes.");
        landing(false);
        landing(true);
        idle(400);
        assertTrue(barOnly());
        assertTrue("the subtitle clears the timeline", inkBottom(sv) < where(timeRow())[1]);
        shot("guestseek-after-sub");
        done();
        open(plain(false), false);
        layer().pickCorner(ChatCorner.BOTTOM_LEFT);
        RoomPlayUi.INSTANCE.show(play(people(false, W), null, new RoomNotice(7, NoticeKind.MOVED, MAYA_HOST, MOVED_AT), null,
            designChat(1), List.of(new Reaction(4, PRIYA_S, 1)), false, false));
        idle(400);
        landing(false);
        landing(true);
        idle(400);
        assertTrue(barOnly());
        assertTrue("what shows of the chat ends above the timeline", inkAbove(chatBox(), where(timeRow())[1]));
        shot("guestseek-after-chat");
        done();
    }

    /** Every child of [box] that shows ends above [y]. */
    private boolean inkAbove(View box, int y) {
        if (!(box instanceof ViewGroup)) return bottomOf(box) <= y;
        ViewGroup g = (ViewGroup) box;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getVisibility() == View.VISIBLE && c.getAlpha() > 0f && c.getHeight() > 0 && bottomOf(c) > y && !(c instanceof ViewGroup && inkAbove(c, y))) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- The Story So Far in the film (design/recap-persist)

    private static RoomRecap recap(long at, boolean handoff) { return new RoomRecap(RoomScenes4Test.TYP, at, handoff); }
    private static final RoomRecap STORY = recap(RoomScenes4Test.TYP_AT, false);
    /** A late guest's film (Alex is this TV) with the card. */
    private static RoomPlay story(RoomRecap r) { return RoomFixturesKt.withRecap(plain(false), r); }
    private RecapCard storyCard() { return getField(layer(), "story"); }
    private boolean storyUp() { return getField(layer(), "storyShown") != null; }
    /** Frames at 16 ms that wait for the clock (as RoomScenes4Test's): unpaused, a fade ends in one idle. */
    private static void pacedFrames() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
        callStaticMethod(org.robolectric.shadows.ShadowChoreographer.class, "setNextVsyncTimeNanos", ClassParameter.from(long.class, 0L));
    }
    private static void frames(int ms) { for (int t = 0; t < ms; t += 16) idle(16); }

    /** No recap: nothing of it is built, and OK, Back and Down over the picture are what they were. */
    @Test public void noStoryNoChange() throws Exception {
        open(plain(false), false);
        assertNull(storyCard());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("OK pauses, as before", calls.contains("pause"));
        done();
        open(RoomFixturesKt.withRecap(roomPlay(false, false, null, talk(2), List.of()), null), false);
        idle(400);
        assertEquals(View.VISIBLE, chatBox().getVisibility());
        assertTrue(chatTexts(chatBox()).stream().anyMatch(t -> t.getText().toString().equals("here we go 🍿")));
        down(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue("Down brings the controls, as before", shown());
        done();
    }

    /** The card in the film: the compact card at 52 / 52 with "OK to Close", fading in over 300 ms from 0. */
    @Test public void theStoryShowsTopLeftAndFadesIn() throws Exception {
        pacedFrames();
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(story(STORY));
        RecapCard c = storyCard();
        assertNotNull(c);
        assertEquals(View.VISIBLE, c.getVisibility());
        assertEquals("from 0", 0f, c.getAlpha(), 0f);
        frames(150);
        assertTrue("halfway, alpha " + c.getAlpha(), c.getAlpha() > 0f && c.getAlpha() < 1f);
        frames(300);
        assertEquals(1f, c.getAlpha(), 0f);
        assertArrayEquals(new int[]{52, 52}, where(c));
        assertEquals(704, c.getWidth());
        assertNotNull("OK to Close on the heading's row", find(c, "OK to Close"));
        assertTrue("under the top centre's row", layer().indexOfChild(c) < layer().indexOfChild((View) getField(layer(), "waitRow")));
        assertFalse(c.isFocusable());
        assertEquals(8, c.getBody().getMaxLines());
        done();
    }

    @Test public void theStoryKeysWhileItIsUp() throws Exception {
        open(story(STORY), false);
        idle(400);
        // OK: it closes (300 ms), the room does not pause, no controls; its release does nothing more.
        RecapCard c = storyCard();
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(storyUp());
        assertFalse("OK never pauses the room", calls.contains("pause"));
        assertTrue(playing[0]);
        assertFalse("no controls", shown());
        assertTrue(calls.contains("recapClosed"));
        idle(400);
        assertEquals(View.GONE, c.getVisibility());
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue("then OK is the player's again", calls.contains("pause"));
        playing[0] = true;
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(400);
        // Down: it closes, and the controls do not come.
        RoomPlayUi.INSTANCE.show(story(recap(4_400_000L, false)));
        idle(400);
        assertTrue(storyUp());
        press(KeyEvent.KEYCODE_DPAD_DOWN);
        assertFalse(storyUp());
        assertFalse(shown());
        // Back: the card first, then Leave Room?.
        RoomPlayUi.INSTANCE.show(story(recap(4_500_000L, false)));
        idle(400);
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(storyUp());
        assertFalse("no Leave Room? yet", layer().getAsking());
        press(KeyEvent.KEYCODE_BACK);
        assertTrue("then Leave Room?", layer().getAsking());
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getAsking());
        // Up: the React tray opens and the card stays; Back closes the tray, then the card.
        RoomPlayUi.INSTANCE.show(story(recap(4_600_000L, false)));
        idle(400);
        down(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue(layer().getTrayUp() || layer().getOpen());
        assertTrue("the tray leaves the card up", storyUp());
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(layer().getOpen());
        assertTrue(storyUp());
        // Left: the controls come and the card stays (over Ends at); Back hides them, the next Back closes the card.
        down(KeyEvent.KEYCODE_DPAD_LEFT);
        assertTrue(shown());
        assertTrue(storyUp());
        assertNull("with the controls up OK is the player's", layer().key(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER), true));
        assertTrue(storyUp());
        press(KeyEvent.KEYCODE_BACK);
        idle(400);
        assertFalse(shown());
        assertTrue(storyUp());
        assertTrue("the guest's Left said Only the Host: the card steps aside for that pill", (Boolean) getField(layer(), "storyAside"));
        idle(8_000); // the pill goes: the card is back
        assertFalse((Boolean) getField(layer(), "storyAside"));
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(storyUp());
        assertFalse(layer().getAsking());
        done();
    }

    /** A held OK: its repeats and release after the press that closed the card do nothing (no pause, no controls). */
    @Test public void aHeldOkClosesTheStoryOnly() throws Exception {
        open(story(STORY), false);
        idle(400);
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER));
        for (int i = 1; i <= 5; i++)
            player.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, i));
        player.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER));
        idle(50);
        assertFalse(storyUp());
        assertFalse(calls.contains("pause"));
        assertFalse(shown());
        done();
    }

    /** A reaction sent from this TV closes the card (its own reaction then shows); other people's, under it, are not shown. */
    @Test public void sendingAReactionClosesTheStory() throws Exception {
        open(story(STORY), false);
        idle(400);
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(roomPlay(false, false, null, List.of(), List.of(new Reaction(1, SAM_S, 2))), STORY));
        idle(50);
        assertTrue("no reaction line under the card", ((List<?>) getField(layer(), "rx")).isEmpty());
        down(KeyEvent.KEYCODE_DPAD_UP);
        tile(0).performClick();
        idle(50);
        assertTrue(calls.contains("react 0"));
        assertTrue(calls.indexOf("recapClosed") < calls.indexOf("react 0"));
        assertFalse(storyUp());
        RoomPlayUi.INSTANCE.show(roomPlay(false, false, null, List.of(), List.of(new Reaction(2, ALEX_YOU, 0))));
        idle(50);
        assertEquals("this TV's own reaction shows", 1, ((List<?>) getField(layer(), "rx")).size());
        done();
    }

    /** 30 s of picture playing, then a 700 ms fade: paused time does not count. */
    @Test public void theStoryFadesAfterThirtySecondsOfPicture() throws Exception {
        pacedFrames();
        open(story(STORY), false);
        frames(400);
        RecapCard c = storyCard();
        idle(19_600); // 20 s
        assertTrue(storyUp());
        playing[0] = false; layer().picture(); // the room pauses
        idle(60_000);
        assertTrue("paused: the count waits", storyUp());
        playing[0] = true; layer().picture();
        idle(9_900);
        assertTrue(storyUp());
        assertEquals(1f, c.getAlpha(), 0f);
        frames(200);
        assertFalse("30 s of picture", storyUp());
        assertTrue(calls.contains("recapClosed"));
        frames(350);
        assertTrue("mid-fade, alpha " + c.getAlpha(), c.getAlpha() > 0f && c.getAlpha() < 1f);
        assertEquals(View.VISIBLE, c.getVisibility());
        frames(500);
        assertEquals(View.GONE, c.getVisibility());
        // Once gone it stays gone for this recap.
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(roomPlay(false, false, null, talk(1), List.of()), STORY));
        idle(400);
        assertEquals(View.GONE, c.getVisibility());
        done();
    }

    /** While the card is up the chat waits; once it goes, every line the room kept for it shows. */
    @Test public void theChatIsHeldThenShowsEveryQueuedLine() throws Exception {
        open(story(STORY), false);
        idle(400);
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(roomPlay(false, false, null, talk(2), List.of()), STORY));
        idle(100);
        for (int i = 0; i < chatBox().getChildCount(); i++) assertNotEquals("held", View.VISIBLE, chatBox().getChildAt(i).getVisibility());
        press(KeyEvent.KEYCODE_BACK);
        assertFalse(storyUp());
        // The room's kept lines (RoomSocial's hold) come as the card goes: all of them show, oldest first.
        List<ChatLine> kept = new ArrayList<>();
        for (int i = 0; i < 8; i++) kept.add(new ChatLine(100 + i, i % 2 == 0 ? SAM_S : PRIYA_S, "kept " + (i + 1)));
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(roomPlay(false, false, null, kept, List.of()), STORY));
        java.util.Map<Long, Long> seen = getField(layer(), "chatSeen");
        for (ChatLine l : kept) assertTrue("line " + l.getId() + " shows", seen.get(l.getId()) >= 0);
        assertEquals(8, ((java.util.Map<?, ?>) getField(layer(), "rows")).size());
        idle(400);
        assertEquals(View.VISIBLE, chatBox().getVisibility());
        done();
    }

    /** The card takes the top corner on the chat's side: mirrored to x 1164 with the chat on the right. */
    @Test public void theStoryMirrorsWithTheChatOnTheRight() throws Exception {
        for (ChatCorner corner : ChatCorner.values()) {
            open(plain(false), false);
            layer().pickCorner(corner);
            RoomPlayUi.INSTANCE.show(story(STORY));
            idle(400);
            int[] at = where(storyCard());
            assertEquals(corner.name(), corner.getRight() ? 1164 : 52, at[0]);
            assertEquals(corner.name(), 52, at[1]);
            done();
        }
        Settings.INSTANCE.setChatPosition(RuntimeEnvironment.getApplication(), ChatCorner.BOTTOM_LEFT.getKey());
    }

    /** A menu, People, a question or a room card closes it for good; it never comes back after. */
    @Test public void aPanelClosesTheStoryForGood() throws Exception {
        open(story(STORY), false);
        idle(400);
        layer().openPeople();
        idle(50);
        assertFalse(storyUp());
        assertTrue(calls.contains("recapClosed"));
        layer().back();
        idle(400);
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(roomPlay(false, false, null, List.of(), List.of()), STORY));
        idle(400);
        assertEquals(View.GONE, storyCard().getVisibility());
        done();
        // A recap that comes while a menu is open is not shown at all.
        open(plain(false), false);
        controls(button("audioButton"));
        callInstanceMethod(player, "openMenu");
        idle(400);
        RoomPlayUi.INSTANCE.show(story(STORY));
        idle(400);
        assertFalse(storyUp());
        assertTrue(storyCard() == null || storyCard().getVisibility() != View.VISIBLE);
        done();
    }

    /** The host's Waiting for row (with Continue Without) would touch it: it steps aside, and back when the row goes. */
    @Test public void theStoryStepsAsideForThePillRow() throws Exception {
        open(RoomFixturesKt.withRecap(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), STORY), false);
        idle(600);
        assertTrue((Boolean) getField(layer(), "storyAside"));
        assertEquals(0f, storyCard().getAlpha(), 0f);
        assertTrue("still held, not closed", storyUp());
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(plain(true), STORY));
        idle(800);
        assertFalse((Boolean) getField(layer(), "storyAside"));
        assertEquals(1f, storyCard().getAlpha(), 0f);
        done();
    }

    /** Fix round 1 (review M1): the player's own menu or Info opening (with the controls up, the card stays under them) closes
     *  it for good, at once: no room update needed. */
    @Test public void aMenuOrInfoOpeningClosesTheStory() throws Exception {
        for (String open : List.of("openMenu", "showInfo")) {
            open(story(STORY), false);
            idle(400);
            controls(button("playPause"));
            assertTrue(open + ": the controls leave it up", storyUp());
            callInstanceMethod(player, open);
            idle(50);
            assertFalse(open, storyUp());
            assertTrue(open, calls.contains("recapClosed"));
            done();
        }
    }

    /** Review S1: with the chat in a top corner the chat waits for the card's fade to end (it would rise through it); in a
     *  bottom corner it comes back at once. */
    @Test public void aTopCornerChatWaitsForTheStoryFadeToEnd() throws Exception {
        pacedFrames();
        for (ChatCorner corner : List.of(ChatCorner.TOP_LEFT, ChatCorner.BOTTOM_LEFT)) {
            open(plain(false), false);
            layer().pickCorner(corner);
            RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(roomPlay(false, false, null, talk(2), List.of()), STORY));
            frames(400);
            assertTrue((Boolean) callInstanceMethod(layer(), "storyHolds"));
            down(KeyEvent.KEYCODE_DPAD_CENTER);
            assertFalse(storyUp());
            frames(100);
            assertTrue("mid-fade " + storyCard().getAlpha(), storyCard().getAlpha() > 0f);
            assertEquals(corner.name(), corner.getTop(), (Boolean) callInstanceMethod(layer(), "storyHolds"));
            frames(400);
            assertEquals(View.GONE, storyCard().getVisibility());
            assertFalse(corner.name(), (Boolean) callInstanceMethod(layer(), "storyHolds"));
            done();
        }
        Settings.INSTANCE.setChatPosition(RuntimeEnvironment.getApplication(), ChatCorner.BOTTOM_LEFT.getKey());
    }

    /** Review S2: it steps aside only when the row really overlaps it. Paused by at Normal text sits beside it (as r2-b-pill);
     *  at Large text that pill reaches into it (r2-large-pill). */
    @Test public void aPausedByPillBesideTheStoryKeepsIt() throws Exception {
        List<Viewer> v = List.of(new Viewer(MAYA_HOST, W), new Viewer(ALEX_YOU, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, Presence.CATCHING_UP));
        RoomPlay paused = RoomFixturesKt.withRecap(play(v, new Pause(MAYA_HOST, 4_360_000L), null, null, List.of(), List.of(), false, false), STORY);
        open(paused, false);
        idle(600);
        View row = getField(layer(), "waitRow");
        assertTrue("the pill is up", row.getVisibility() == View.VISIBLE && row.getWidth() > 0);
        assertTrue("beside it: " + row.getLeft(), row.getLeft() >= where(storyCard())[0] + storyCard().getWidth());
        assertFalse((Boolean) getField(layer(), "storyAside"));
        assertEquals(1f, storyCard().getAlpha(), 0f);
        done();
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit();
        try {
            open(paused, false);
            idle(600);
            assertTrue("Large: the pill reaches into it", (Boolean) getField(layer(), "storyAside"));
            assertTrue("held, not closed", storyUp());
            done();
        } finally {
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", 100).commit();
        }
    }

    /** Review S4: a fresh press after a close whose release never came is a new key, not swallowed. */
    @Test public void aLostReleaseDoesNotSwallowTheNextPress() throws Exception {
        open(story(STORY), false);
        idle(400);
        down(KeyEvent.KEYCODE_DPAD_CENTER); // closes it; its release never reaches the layer
        assertFalse(storyUp());
        idle(400);
        RoomPlayUi.INSTANCE.show(story(recap(4_400_000L, false)));
        idle(400);
        assertTrue(storyUp());
        down(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse("the next OK closes the new card", storyUp());
        assertFalse(calls.contains("pause"));
        done();
    }

    /** Review S5 (sub-lead ruling): the missing-track card answers itself, so the card stays under it and its 30 s wait; the
     *  count resumes when the track card goes. A Chat card or a question still closes it. */
    @Test public void theTrackCardLeavesTheStoryUp() throws Exception {
        open(story(STORY), false);
        idle(400);
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(with(people(false, W), new RoomNotice(14, NoticeKind.TRACK_MISSING, null, null), false,
            java.util.Set.of(), null, null, null, false), STORY));
        idle(50);
        assertNotNull(inCard("Your preferred track isn’t available. Choose another track on this TV."));
        assertTrue("the track card leaves it up", storyUp());
        assertEquals("its count waits", 0L, (long) (Long) getField(layer(), "storySince"));
        idle(8_500); // the track card answers itself after 8 s on screen
        assertNull(card());
        assertTrue(storyUp());
        assertTrue("counting again", (Long) getField(layer(), "storySince") != 0L);
        idle(28_000);
        assertTrue("the track card's 8 s did not count", storyUp());
        idle(2_000);
        assertFalse("30 s of picture", storyUp());
        done();
        open(story(STORY), false);
        idle(400);
        layer().openChatMenu();
        idle(50);
        assertFalse("the Chat card closes it", storyUp());
        done();
    }

    @Test public void persistThirtySecondsToTheMillisecond() throws Exception {
        open(story(STORY), false);
        idle(400);
        long since = getField(layer(), "storySince");
        assertTrue("counting", since != 0L);
        idle(29_999 - (android.os.SystemClock.uptimeMillis() - since));
        assertTrue("a millisecond short of 30 s of picture", storyUp());
        idle(1);
        assertFalse("30 s of picture", storyUp());
        done();
    }

    /** A guest's Left and Right still bring the timeline alone with the card up. Their "Only the host" pill reaches into the
     *  card's corner, so the card steps aside under it and comes back when it goes. */
    @Test public void persistCardAndAGuestsTimeline() throws Exception {
        for (int key : new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT}) {
            open(story(STORY), false);
            idle(400);
            down(key);
            idle(400);
            assertTrue("the timeline alone", barOnly());
            assertTrue("not closed", storyUp());
            assertTrue("aside under the pill", (Boolean) getField(layer(), "storyAside"));
            idle(3_000); // the pill goes (NOTICE_MS)
            assertFalse("back", (Boolean) getField(layer(), "storyAside"));
            assertEquals(1f, storyCard().getAlpha(), 0f);
            shot("persist-guest-bar-back-" + key);
            done();
        }
    }

    /** Design gate item 7: the 700 ms self-fade, the step-aside fade, and the host's Waiting for and the failure rows beside it. */
    @Test public void persistMotionScenes() throws Exception {
        pacedFrames();
        open(story(STORY), false);
        frames(400);
        idle(29_600);
        frames(16);
        assertFalse(storyUp());
        shotNow("persist-selffade-000");
        frames(350); shotNow("persist-selffade-350");
        assertTrue(storyCard().getAlpha() > 0f && storyCard().getAlpha() < 1f);
        frames(400); shotNow("persist-selffade-700");
        assertEquals(View.GONE, storyCard().getVisibility());
        done();
        open(RoomFixturesKt.withRecap(plain(true), STORY), false);
        frames(400);
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(waitFor(true, List.of(W_PRIYA), List.of(), false, null, null), STORY));
        frames(16); shotNow("persist-aside-000");
        frames(150); shotNow("persist-aside-150");
        assertTrue(storyCard().getAlpha() > 0f && storyCard().getAlpha() < 1f);
        frames(200); shotNow("persist-aside-300");
        assertEquals(0f, storyCard().getAlpha(), 0f);
        frames(600);
        shot("persist-waiting-row");
        done();
        List<Viewer> me = List.of(new Viewer(MAYA_HOST, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, W), new Viewer(ALEX_YOU, Presence.RECONNECTING));
        open(RoomFixturesKt.withRecap(with(me, null, false, java.util.Set.of(), null, null, Link.LOST, false), STORY), false);
        frames(600);
        shot("persist-reconnecting-row");
        RoomPlayUi.INSTANCE.show(RoomFixturesKt.withRecap(with(me, null, false, java.util.Set.of(), null, null, Link.FAILED, false), STORY));
        frames(600);
        assertTrue("the failure row reaches into it", (Boolean) getField(layer(), "storyAside"));
        shot("persist-failure-row");
        done();
    }

    /** From the lobby: its card fades out in its own place (top right) as the film's fades in (top left), 300 ms, alpha only. */
    @Test public void theLobbyCardCrossFadesToTheFilmCorner() throws Exception {
        pacedFrames();
        open(plain(false), false);
        RoomPlayUi.INSTANCE.show(story(recap(RoomScenes4Test.TYP_AT, true)));
        RecapCard ghost = getField(layer(), "ghost");
        assertNotNull(ghost);
        frames(16);
        int[] at = where(ghost);
        assertEquals(1120, at[0]);
        assertEquals(96, at[1]);
        shotNow("persist-handoff-000");
        frames(100); shotNow("persist-handoff-100");
        assertTrue("lobby card " + ghost.getAlpha(), ghost.getAlpha() > 0f && ghost.getAlpha() < 1f);
        assertTrue("film card " + storyCard().getAlpha(), storyCard().getAlpha() > 0f && storyCard().getAlpha() < 1f);
        frames(100); shotNow("persist-handoff-200");
        // As r2-handoff: at 200 ms the film's card about .67 and the lobby's copy about .33, a true cross-fade (they sum to 1).
        assertEquals("film card at 200 ms", .67f, storyCard().getAlpha(), .08f);
        assertEquals("lobby card at 200 ms", .33f, ghost.getAlpha(), .08f);
        assertEquals(1f, storyCard().getAlpha() + ghost.getAlpha(), .02f);
        frames(150); shotNow("persist-handoff-300");
        assertEquals(View.GONE, ghost.getVisibility());
        assertEquals(1f, storyCard().getAlpha(), 0f);
        done();
    }

    @Test public void withAnimationsOffTheStoryIsAtOnce() throws Exception {
        animations(false);
        open(story(recap(RoomScenes4Test.TYP_AT, true)), false);
        assertEquals(1f, storyCard().getAlpha(), 0f);
        RecapCard ghost = getField(layer(), "ghost");
        assertTrue("no hand-off copy", ghost == null || ghost.getVisibility() != View.VISIBLE);
        press(KeyEvent.KEYCODE_DPAD_CENTER);
        assertEquals(View.GONE, storyCard().getVisibility());
        done();
    }

    /** Design gate step 3 (design/recap-persist, option B): the film scenes under the references' names. */
    @Test public void persistFilmScenes() throws Exception {
        open(story(STORY), false);
        shot("r2-b-playing");
        captions();
        shot("r2-b-subs");
        done();
        open(story(STORY), false);
        idle(400);
        controls(button("playPause"));
        shot("r2-b-controls");
        done();
        List<Viewer> v = List.of(new Viewer(MAYA_HOST, W), new Viewer(ALEX_YOU, W), new Viewer(SAM_S, W), new Viewer(PRIYA_S, Presence.CATCHING_UP));
        open(RoomFixturesKt.withRecap(play(v, new Pause(MAYA_HOST, 4_360_000L), null, null, List.of(), List.of(), false, false), STORY), false);
        shot("r2-b-pill");
        done();
        open(plain(false), false);
        layer().pickCorner(ChatCorner.BOTTOM_RIGHT);
        RoomPlayUi.INSTANCE.show(story(STORY));
        idle(400);
        controls(button("playPause"));
        shot("r2-chat-br-mirror");
        done();
        Settings.INSTANCE.setChatPosition(RuntimeEnvironment.getApplication(), ChatCorner.BOTTOM_LEFT.getKey());
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit();
        try {
            open(story(STORY), false);
            idle(400);
            int[] at = where(storyCard());
            assertEquals("Large: the whole card 1.15 times from the same corner", 60, at[0], 1);
            assertEquals(60, at[1], 1);
            assertEquals(810, storyCard().getWidth(), 1);
            shot("r2-b-large");
            done();
        } finally {
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", 100).commit();
        }
    }

    // ---------------------------------------------------------------- the React tray and the captions (owner 2026-12-22)

    private static final String LONG_CUE = "This cue is far too long to fit on two balanced lines at any size,\nso it keeps the breaks that the file gave it.";

    private RoomPlay chatting() {
        return play(people(false, Presence.WATCHING), null, null, null, List.of(new ChatLine(1, SAM_S, "Look at that.")), List.of(), false, false);
    }

    private void caption(Cue cue) {
        decoder.currentCues = new CueGroup(List.of(cue), 0);
        callInstanceMethod(player, "placeCaptions");
        idle(100);
    }

    /** Where the captions are drawn, in the window: the box round every pixel the subtitle view paints. */
    private android.graphics.Rect captionBox() {
        View subs = ((PlayerView) getField(player, "view")).getSubtitleView();
        Bitmap b = Bitmap.createBitmap(subs.getWidth(), subs.getHeight(), Bitmap.Config.ARGB_8888);
        subs.draw(new Canvas(b));
        android.graphics.Rect out = new android.graphics.Rect();
        int[] px = new int[b.getWidth() * b.getHeight()];
        b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        for (int i = 0; i < px.length; i++) if ((px[i] >>> 24) != 0) out.union(i % b.getWidth(), i / b.getWidth(), i % b.getWidth() + 1, i / b.getWidth() + 1);
        int[] at = new int[2];
        subs.getLocationInWindow(at);
        out.offset(at[0], at[1]);
        assertFalse("captions are drawn", out.isEmpty());
        return out;
    }

    private android.graphics.Rect trayRect() {
        android.graphics.Rect tray = new android.graphics.Rect();
        assertTrue("the tray is open", layer().trayAt(tray));
        return tray;
    }

    private void clear(String why, android.graphics.Rect captions) {
        assertFalse(why + ": captions " + captions + ", tray " + trayRect(), android.graphics.Rect.intersects(captions, trayRect()));
    }

    /** The black scenes' picture would cover the captions in the drawn frame. */
    private void captionScene(RoomPlay state, int size) {
        dev.alder.Settings.INSTANCE.setSubtitleSize(RuntimeEnvironment.getApplication(), size);
        open(state, false);
        ViewGroup screen = getField(player, "screen");
        screen.getChildAt(1).setVisibility(View.GONE);
    }

    /** Not re-wrapped: as wide and as tall as before, its feet up by no more than clears the tray's top. */
    private static void sameLines(String why, android.graphics.Rect before, android.graphics.Rect now) {
        assertEquals(why + ": left", before.left, now.left);
        assertEquals(why + ": right", before.right, now.right);
        assertEquals(why + ": the same lines", before.height(), now.height());
        assertTrue(why + ": " + before + " to " + now, now.bottom <= before.bottom && before.bottom - now.bottom <= 16);
    }

    /** No chat line that shows is under a caption. */
    private void clearOfChat(ViewGroup box, android.graphics.Rect captions) {
        if (box.getVisibility() != View.VISIBLE || box.getAlpha() == 0f) return;
        for (int i = 0; i < box.getChildCount(); i++) {
            View line = box.getChildAt(i);
            if (line.getVisibility() != View.VISIBLE || line.getAlpha() == 0f || line.getWidth() == 0) continue;
            int[] at = new int[2];
            line.getLocationInWindow(at);
            assertFalse("chat " + at[0] + "," + at[1] + " under captions " + captions,
                android.graphics.Rect.intersects(captions, new android.graphics.Rect(at[0], at[1], at[0] + line.getWidth(), at[1] + line.getHeight())));
        }
    }

    private void trayOverTheButtons(int size, String name) throws Exception {
        captionScene(chatting(), size);
        controls(roomButton(0));
        caption(new Cue.Builder().setText(LONG_CUE).build());
        android.graphics.Rect before = captionBox();
        roomButton(0).performClick();
        idle(400);
        assertTrue(layer().getTrayUp());
        shot(name);
        sameLines("size " + size, before, captionBox());
        clear("over the buttons, size " + size, captionBox());
        clearOfChat((ViewGroup) getField(layer(), "chatBox"), captionBox());
        done();
    }

    @Test public void theTrayOverTheButtonsLeavesTheCaptionsAsTheyWere() throws Exception { trayOverTheButtons(100, "tray-with-controls"); }

    @Test public void theTrayOverTheButtonsLeavesLargeCaptionsAsTheyWere() throws Exception { trayOverTheButtons(130, "tray-with-controls-large"); }

    private void trayAloneNarrows(int size, String name) throws Exception {
        captionScene(chatting(), size);
        caption(new Cue.Builder().setText(LONG_CUE).build());
        android.graphics.Rect before = captionBox();
        down(KeyEvent.KEYCODE_DPAD_UP);
        idle(400);
        assertFalse((Boolean) getField(player, "shown"));
        shot(name);
        clear("the tray alone, size " + size, captionBox());
        assertTrue("narrowed beside it", captionBox().right <= trayRect().left);
        assertNotEquals(before, captionBox());
        done();
    }

    @Test public void theTrayAloneStillNarrowsTheCaptions() throws Exception { trayAloneNarrows(100, "tray-alone"); }

    @Test public void theTrayAloneStillNarrowsLargeCaptions() throws Exception { trayAloneNarrows(130, "tray-alone-large"); }

    @Test public void controlsGoingAndComingUnderAnOpenTray() throws Exception {
        captionScene(chatting(), 100);
        controls(roomButton(0));
        caption(new Cue.Builder().setText(LONG_CUE).build());
        android.graphics.Rect full = captionBox();
        roomButton(0).performClick();
        idle(400);
        callInstanceMethod(player, "hideControls", ClassParameter.from(boolean.class, true));
        idle(800);
        assertFalse((Boolean) getField(player, "shown"));
        assertTrue("the tray stays open", layer().getOpen());
        clear("the controls gone, the tray still up", captionBox());
        controls(roomButton(0));
        sameLines("the controls back", full, captionBox());
        done();
    }

    /** A cue the file places at the foot is not lifted by the controls' padding: it must not end up under the tray either way. */
    @Test public void aCueTheFilePlacesAtTheFootStaysClearOfTheTray() throws Exception {
        captionScene(chatting(), 100);
        controls(roomButton(0));
        caption(new Cue.Builder().setText(LONG_CUE).setLine(0.95f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build());
        roomButton(0).performClick();
        idle(400);
        shot("tray-file-placed");
        clear("a file-placed cue", captionBox());
        press(KeyEvent.KEYCODE_BACK);
        idle(400);
        assertEquals("back where the file puts it once the tray closes", 0.95 * 1080, captionBox().bottom, 30);
        done();
    }

    /** The Story So Far stays up while React opens (design/recap-persist): with the card, the buttons and the tray up, a long caption is clear of both. */
    private void storyAndTrayOverTheButtons(int size, String name) throws Exception {
        captionScene(story(STORY), size);
        controls(roomButton(0));
        caption(new Cue.Builder().setText(LONG_CUE).build());
        android.graphics.Rect before = captionBox();
        roomButton(0).performClick();
        idle(400);
        assertTrue(layer().getTrayUp());
        assertTrue("the tray leaves the card up", storyUp());
        assertFalse("and in place", (Boolean) getField(layer(), "storyAside"));
        shot(name);
        android.graphics.Rect now = captionBox();
        sameLines("size " + size, before, now);
        clear("card and tray, size " + size, now);
        int[] card = box(storyCard());
        assertFalse("captions " + now + " under the card " + java.util.Arrays.toString(card),
            android.graphics.Rect.intersects(now, new android.graphics.Rect(card[0], card[1], card[2], card[3])));
        done();
    }

    @Test public void theStoryAndTheTrayBothStayClearOfTheCaptions() throws Exception { storyAndTrayOverTheButtons(100, "story-tray-controls"); }

    @Test public void theStoryAndTheTrayBothStayClearOfLargeCaptions() throws Exception { storyAndTrayOverTheButtons(130, "story-tray-controls-large"); }
}
