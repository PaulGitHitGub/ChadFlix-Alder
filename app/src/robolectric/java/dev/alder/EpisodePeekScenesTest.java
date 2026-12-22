package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.Looper;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.callStaticMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;
import static org.robolectric.util.ReflectionHelpers.setField;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EpisodePeekScenesTest {
    private static final String ID = "peek:series";
    private static final String ART = "fixture://episode/";
    private static final String PLOT = ("In the old observatory, the courier discovers who has been relaying the midnight signal. "
        + "The hidden archive changes everything she knows about her family. ").repeat(5);
    private static final int RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT;
    private static final int LEFT = KeyEvent.KEYCODE_DPAD_LEFT;
    private static final int DOWN = KeyEvent.KEYCODE_DPAD_DOWN;

    @Test public void normalGuideTransitionsAndWatchedStates() throws Exception {
        exerciseGuide(false);
    }

    @Test public void largeGuideTransitionsAndWatchedStates() throws Exception {
        exerciseGuide(true);
    }

    private void exerciseGuide(boolean large) throws Exception {
        try (Scene scene = new Scene(large, true)) {
            String size = large ? "large" : "normal";
            Object first = scene.select(0);
            scene.key(RIGHT);
            assertFalse(peeked(first));
            assertFalse(hintVisible(first));
            assertEquals("Watched", corner(first));
            scene.frame(size + "-watched");

            Object second = scene.select(1);
            scene.key(RIGHT);
            assertFalse(peeked(second));
            assertFalse(hintVisible(second));
            assertTrue(corner(second).contains("Left"));
            scene.frame(size + "-started");

            Object third = scene.select(2);
            assertEquals("Watched", corner(third));
            assertFalse(hintVisible(third));
            assertFalse(peeked(third));

            Object hidden = scene.select(3);
            assertTrue(hintVisible(hidden));
            TextView cue = getField(hidden, "hint");
            FrameLayout stillFrame = getField(hidden, "frame");
            assertFalse(cue.isFocusable());
            assertNotNull("on the episode chip", cue.getBackground());
            assertEquals("Right to Show", cue.getText().toString());
            assertEquals(stillFrame.getWidth(), 2 * cue.getLeft() + cue.getWidth(), 1);
            assertEquals(scene.dp(8), cue.getTop() + cue.getPaddingTop());
            View bars = getField(hidden, "hidden");
            TextView story = getField(hidden, "story");
            View slot = getField(hidden, "storySlot");
            assertEquals("Story hidden", bars.getContentDescription());
            assertEquals(View.INVISIBLE, story.getVisibility());
            assertEquals("", story.getText().toString());
            int lines = large ? 3 : 4;
            assertEquals(lines - 1, ((ViewGroup) bars).getChildCount());
            assertEquals(story.getLineHeight() * lines, slot.getHeight());
            View words = (View) slot.getParent();
            int oldColumnHeight = words.getHeight() - story.getLineHeight();
            int oldTop = (((View) hidden).getHeight() - oldColumnHeight) / 2;
            assertEquals(scene.dp(8), oldTop - words.getY(), 1);
            assertSame(scene.blurred[3], picture(hidden));
            List<Integer> before = scene.rowGeometry();
            scene.frame(size + "-focused-hidden");

            scene.repeatRight();
            assertFalse(peeked(hidden));
            scene.key(RIGHT);
            assertTrue(peeked(hidden));
            assertEquals(View.VISIBLE, story.getVisibility());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, bars.getImportantForAccessibility());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, cue.getImportantForAccessibility());
            assertTrue(story.getText().toString().endsWith("…"));
            assertEquals(lines, story.getLayout().getLineCount());
            assertEquals(before, scene.rowGeometry());
            TransitionDrawable art = (TransitionDrawable) ((ImageView) getField(hidden, "still")).getDrawable();
            assertSame(scene.sharp[3], ((BitmapDrawable) art.getDrawable(1)).getBitmap());
            scene.frame(size + "-focused-revealed");

            scene.repeatRight();
            scene.key(RIGHT);
            assertTrue(peeked(hidden));
            scene.key(DOWN);
            assertSame(scene.blurred[3], picture(hidden));
            assertEquals("", story.getText().toString());
            Object next = scene.rows.getSelectedView();
            assertNotSame(hidden, next);
            assertFalse(peeked(next));
            assertTrue(hintVisible(next));
            scene.frame(size + "-moved-rehidden");

            scene.key(RIGHT);
            assertTrue(peeked(next));
            scene.key(LEFT);
            assertSame(scene.season(), scene.activity.getCurrentFocus());
            assertFalse(peeked(next));
            assertFalse(hintVisible(next));
            scene.key(RIGHT);
            assertSame(scene.rows, scene.activity.getCurrentFocus());
            assertFalse(peeked(scene.rows.getSelectedView()));

            Object opened = scene.select(3);
            scene.key(RIGHT);
            scene.rows.performItemClick((View) opened, 3, 3);
            Intent source = shadowOf(scene.activity).getNextStartedActivity();
            assertNotNull(source);
            assertEquals(StreamsActivity.class.getName(), source.getComponent().getClassName());
            assertFalse(source.getBooleanExtra("blurStill", true));
            assertFalse(peeked(opened));
            scene.select(3);
            scene.rows.performItemClick(scene.rows.getSelectedView(), 3, 3);
            assertTrue(shadowOf(scene.activity).getNextStartedActivity().getBooleanExtra("blurStill", false));

            opened = scene.select(3);
            scene.key(RIGHT);
            assertTrue(peeked(opened));
            scene.activity.onBackPressed();
            assertFalse(peeked(opened));
            assertTrue(scene.activity.isFinishing());
        }
    }

    /** The hint reads on any still: it sits on the episode chip's dark fill, where it was. */
    @Test public void theHintHasItsLabelOnlyWhereItsWordsWouldBeHardToRead() throws Exception {
        // 0x6c is 4.53:1 under TEXT, 0x6e is 4.40:1: either side of the limit.
        var tones = new java.util.LinkedHashMap<Integer, Boolean>();
        tones.put(0xfffaf7f0, true);
        tones.put(0xff101418, false);
        tones.put(0xff6c6c6c, false);
        tones.put(0xff6e6e6e, true);
        try {
            for (boolean large : new boolean[] { false, true }) {
                List<Integer> place = null;
                for (var tone : tones.entrySet()) {
                    Scene.tone = tone.getKey();
                    String name = Integer.toHexString(tone.getKey()) + (large ? " large" : " normal");
                    try (Scene scene = new Scene(large, true)) {
                        Object row = scene.select(3);
                        TextView cue = getField(row, "hint");
                        assertEquals(name, tone.getValue(), labelled(cue));
                        // The words are in the same place with or without the label.
                        var here = List.of(cue.getLeft(), cue.getTop(), cue.getWidth(), cue.getHeight(), cue.getPaddingLeft(),
                            cue.getPaddingTop(), cue.getPaddingRight(), cue.getPaddingBottom());
                        if (place == null) place = here;
                        assertEquals(name, place, here);
                        assertEquals(scene.dp(8), cue.getPaddingLeft());
                        assertEquals(scene.dp(8), cue.getTop() + cue.getPaddingTop());
                        assertNoSpill(name, scene, cue, tone.getValue());
                    }
                }
            }
        } finally {
            Scene.tone = null;
        }
    }

    /** Around the label nothing changes the still (no shadow), and inside it only when the label is there. */
    private static void assertNoSpill(String name, Scene scene, TextView cue, boolean label) {
        Bitmap drawn = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        Bitmap still = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        scene.activity.getWindow().getDecorView().draw(new Canvas(drawn));
        cue.setVisibility(View.INVISIBLE);
        scene.activity.getWindow().getDecorView().draw(new Canvas(still));
        cue.setVisibility(View.VISIBLE);
        int[] at = new int[2];
        cue.getLocationInWindow(at);
        int left = at[0] + scene.dp(4), top = at[1] + scene.dp(8);
        int right = at[0] + cue.getWidth() - scene.dp(4), bottom = at[1] + cue.getHeight() - scene.dp(8);
        for (int y = at[1]; y < at[1] + cue.getHeight(); y++) {
            for (int x = at[0]; x < at[0] + cue.getWidth(); x++) {
                if (x >= left && x < right && y >= top && y < bottom) continue;
                assertEquals(name + " outside the label at " + x + "," + y, still.getPixel(x, y), drawn.getPixel(x, y));
            }
        }
        // Left of the cross, inside where the label is.
        int x = at[0] + scene.dp(5), y = at[1] + cue.getHeight() / 2;
        assertEquals(name + " behind the words", label, still.getPixel(x, y) != drawn.getPixel(x, y));
    }

    private static boolean labelled(TextView cue) {
        int alpha = cue.getBackground().getAlpha();
        assertTrue("shown whole or not at all: " + alpha, alpha == 0 || alpha == 255);
        return alpha == 255;
    }

    @Test public void onlyThePictureBehindTheHintDecidesInEitherDirection() throws Exception {
        RuntimeEnvironment.getApplication().getApplicationInfo().flags |= android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL;
        try {
            for (boolean large : new boolean[] { false, true }) {
                for (boolean behind : new boolean[] { true, false }) {
                    // A patch behind the hint on the other shade: fractions of the frame, wider than the words.
                    Scene.art = canvas -> {
                        canvas.drawColor(behind ? 0xff101418 : 0xfffaf7f0);
                        Paint paint = new Paint();
                        paint.setColor(behind ? 0xfffaf7f0 : 0xff101418);
                        canvas.drawRect(canvas.getWidth() * .15f, 0, canvas.getWidth() * .85f, canvas.getHeight() * .3f, paint);
                    };
                    for (boolean rtl : new boolean[] { false, true }) {
                        try (Scene scene = new Scene(large, true)) {
                            if (rtl) scene.root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                            TextView cue = getField(scene.select(3), "hint");
                            assertEquals("large " + large + " rtl " + rtl, behind, labelled(cue));
                            assertEquals("centred", cue.getLeft(), ((View) cue.getParent()).getWidth() - cue.getRight(), 1);
                        }
                    }
                }
            }
        } finally {
            Scene.art = null;
        }
    }

    @Test public void aStillThatArrivesLateDecidesWhenItIsSet() throws Exception {
        Scene.tone = 0xfffaf7f0;
        try (Scene scene = new Scene(false, true)) {
            String key = ART + 3 + "#" + scene.dp(216) + "#blurred";
            LruCache<String, Bitmap> cache = getStaticField(Images.class, "cards");
            Map<String, java.util.concurrent.FutureTask<Bitmap>> inFlight = getStaticField(Images.class, "inFlight");
            var fetch = new java.util.concurrent.FutureTask<>(() -> scene.blurred[3]);
            cache.remove(key);
            inFlight.put(key, fetch); // still on its way: the row waits for it
            ((android.widget.BaseAdapter) scene.rows.getAdapter()).notifyDataSetChanged();
            scene.layout();
            Object row = scene.select(3);
            TextView cue = getField(row, "hint");
            assertTrue(hintVisible(row));
            ImageView still = getField(row, "still");
            assertNull(still.getDrawable());
            assertFalse("plain on the dark placeholder", labelled(cue));
            fetch.run();
            for (int i = 0; i < 300 && still.getDrawable() == null; i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            inFlight.remove(key);
            assertSame(scene.blurred[3], picture(row));
            assertTrue(labelled(cue));
        } finally {
            Scene.tone = null;
        }
    }

    @Test public void aRowRecycledToAWatchedEpisodeReadsNothingForTheHintNobodySees() throws Exception {
        try (Scene scene = new Scene(false, true)) {
            View row = (View) scene.select(3);
            assertTrue(hintVisible(row));
            scene.select(4); // the remote moves on; the row keeps its hint, unseen
            Map<Bitmap, Object> glares = getStaticField(EpisodePeekCueKt.class, "glares");
            assertFalse(glares.containsKey(scene.sharp[2]));
            scene.rows.getAdapter().getView(2, row, scene.rows); // recycled to a watched episode: its still is clear
            assertSame(scene.sharp[2], picture(row));
            assertFalse("the clear still's pixels were read", glares.containsKey(scene.sharp[2]));
        }
    }

    @Test public void theDecodeThreadReadsTheGlareOfTheBlurredCopy() {
        Bitmap still = Bitmap.createBitmap(432, 242, Bitmap.Config.ARGB_8888);
        still.eraseColor(0xfffaf7f0);
        Bitmap soft = EpisodePeekCueKt.getPeekStill().getPaint().invoke(still);
        assertEquals("blurred", EpisodePeekCueKt.getPeekStill().getName());
        assertEquals(120, soft.getWidth());
        Map<Bitmap, Object> glares = getStaticField(EpisodePeekCueKt.class, "glares");
        assertTrue("read before the row ever asks", glares.containsKey(soft));
    }

    /** The hidden row with the remote on it, for review: a dark, a mixed and a near-white still, blurred as the TV blurs them. */
    @Test public void picturesOfTheHintOnDarkMixedAndNearWhiteStills() throws Exception {
        var scenes = new java.util.LinkedHashMap<String, int[]>(); // sky, ground, window
        scenes.put("dark", new int[] { 0xff14202e, 0xff0b0f16, 0xff3c5570 });
        scenes.put("mixed", new int[] { 0xff1d2430, 0xff6b3f2a, 0xfffff1d0 });
        scenes.put("near-white", new int[] { 0xfff4f6f8, 0xffdfe4e8, 0xffaab6c2 });
        try {
            for (var one : scenes.entrySet()) {
                int[] c = one.getValue();
                Scene.art = canvas -> {
                    float w = canvas.getWidth(), h = canvas.getHeight();
                    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    canvas.drawColor(c[0]);
                    paint.setColor(c[1]);
                    canvas.drawRect(0, h * .62f, w, h, paint);
                    paint.setColor(c[2]);
                    canvas.drawRect(w * .66f, h * .3f, w * .94f, h * .7f, paint);
                    canvas.drawCircle(w * .28f, h * .72f, h * .2f, paint);
                };
                Scene.frosted = true;
                try (Scene scene = new Scene(false, true)) {
                    TextView cue = getField(scene.select(3), "hint");
                    assertEquals(one.getKey(), one.getKey().equals("near-white"), labelled(cue));
                    scene.frame("adaptive-" + one.getKey());
                }
            }
        } finally {
            Scene.art = null;
            Scene.frosted = false;
        }
    }

    @Test public void talkBackReadsTheStoryOnceWhenShownAndSaysWhenItHides() throws Exception {
        var manager = shadowOf((android.view.accessibility.AccessibilityManager) RuntimeEnvironment.getApplication()
            .getSystemService(android.content.Context.ACCESSIBILITY_SERVICE));
        manager.setEnabled(true);
        try (Scene scene = new Scene(false, true)) {
            View row = (View) scene.select(3);
            assertTrue(words(row), words(row).contains("Story hidden"));
            assertFalse(words(row), words(row).contains("observatory, the courier"));
            assertEquals(List.of(), said(manager, 0));
            int before = manager.getSentAccessibilityEvents().size();
            scene.key(RIGHT);
            scene.key(RIGHT); // already shown: not read again
            assertEquals(List.of(PLOT), said(manager, before));
            // The row holds the story as drawn: cut at its last line.
            assertTrue(words(row), words(row).contains("In the old observatory, the courier discovers"));
            assertFalse(words(row), words(row).contains("Story hidden"));
            assertFalse(words(row), words(row).contains("Right to Show"));

            // Hidden again with the remote still on the row.
            before = manager.getSentAccessibilityEvents().size();
            callInstanceMethod(row, "hidePeek");
            scene.layout();
            assertEquals(List.of("Story hidden"), said(manager, before));
            assertTrue(words(row), words(row).contains("Story hidden"));
            assertFalse(words(row), words(row).contains("observatory, the courier"));

            // Moving on, leaving the rows and losing the window hide it without a word: what has the remote reads itself.
            for (int way = 0; way < 3; way++) {
                row = (View) scene.select(3);
                scene.key(RIGHT);
                before = manager.getSentAccessibilityEvents().size();
                if (way == 0) scene.key(KeyEvent.KEYCODE_DPAD_DOWN);
                else if (way == 1) scene.key(KeyEvent.KEYCODE_DPAD_LEFT);
                else { scene.controller.windowFocusChanged(false); scene.layout(); }
                assertFalse("way " + way, peeked(row));
                assertEquals("way " + way, List.of(), said(manager, before));
                if (way == 2) scene.controller.windowFocusChanged(true);
            }

            // Watched elsewhere while shown: the row is filled in anew with its story in the open, so nothing is "hidden".
            row = (View) scene.select(3);
            scene.key(RIGHT);
            before = manager.getSentAccessibilityEvents().size();
            Meta meta = getField(scene.activity, "meta");
            callInstanceMethod(row, "bindStory", ClassParameter.from(Video.class, meta.getVideos().get(3)),
                ClassParameter.from(boolean.class, false));
            scene.layout();
            assertEquals(List.of(), said(manager, before));
            assertTrue(words(row), words(row).contains("In the old observatory, the courier discovers"));
        }
    }

    /** What a row's reading is made of: the words on it that a screen reader can reach. */
    private static String words(View view) {
        if (view.getVisibility() != View.VISIBLE
            || view.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) return "";
        boolean own = view.getImportantForAccessibility() != View.IMPORTANT_FOR_ACCESSIBILITY_NO;
        if (own && view.getContentDescription() != null) return view.getContentDescription() + "\n";
        if (view instanceof TextView) return own ? ((TextView) view).getText() + "\n" : "";
        var out = new StringBuilder();
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) out.append(words(((ViewGroup) view).getChildAt(i)));
        }
        return out.toString();
    }

    private static List<String> said(org.robolectric.shadows.ShadowAccessibilityManager manager, int from) {
        var events = manager.getSentAccessibilityEvents();
        return events.subList(from, events.size()).stream()
            .filter(e -> e.getEventType() == android.view.accessibility.AccessibilityEvent.TYPE_ANNOUNCEMENT)
            .map(e -> String.join(", ", e.getText())).collect(java.util.stream.Collectors.toList());
    }

    @Test public void windowLossAndRebindClearRevealAndRtlKeepsPhysicalRight() throws Exception {
        RuntimeEnvironment.getApplication().getApplicationInfo().flags |= android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL;
        try (Scene scene = new Scene(false, true)) {
            scene.root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            Object row = scene.select(3);
            TextView cue = getField(row, "hint");
            assertEquals(View.LAYOUT_DIRECTION_RTL, cue.getLayoutDirection());
            assertNotNull(cue.getCompoundDrawables()[2]);
            scene.key(RIGHT);
            assertTrue(peeked(row));
            scene.controller.windowFocusChanged(false);
            assertFalse(peeked(row));
            assertFalse(hintVisible(row));
            assertSame(scene.blurred[3], picture(row));
            scene.controller.windowFocusChanged(true);
            scene.layout();
            assertTrue(hintVisible(scene.rows.getSelectedView()));
            scene.key(RIGHT);
            callInstanceMethod(scene.activity, "fillGuide");
            scene.layout();
            assertFalse(peeked(scene.rows.getSelectedView()));
        }
    }

    @Test public void arabicGuideKeepsItsLayoutAndShowsThePhysicalRightCue() throws Exception {
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("appLanguage", "ar").commit();
        try (Scene scene = new Scene(false, true)) {
            Object row = scene.select(3);
            TextView cue = getField(row, "hint");
            assertEquals(View.LAYOUT_DIRECTION_LTR, scene.rows.getLayoutDirection());
            assertEquals("اضغط يمينًا للإظهار", cue.getText().toString());
            assertNotNull(cue.getCompoundDrawables()[2]);
            scene.key(RIGHT);
            assertTrue(peeked(row));
            scene.key(LEFT);
            assertSame(scene.season(), scene.activity.getCurrentFocus());
            assertFalse(peeked(row));
        }
    }

    @Test public void animatorScaleZeroRevealsAndHidesBeforeDrawing() throws Exception {
        callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 0f));
        try (Scene scene = new Scene(false, true)) {
            Object row = scene.select(3);
            scene.activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, RIGHT));
            assertSame(scene.sharp[3], picture(row));
            assertEquals(1f, ((View) getField(row, "story")).getAlpha(), 0f);
            scene.activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, LEFT));
            assertSame(scene.blurred[3], picture(row));
            assertEquals(View.INVISIBLE, ((View) getField(row, "story")).getVisibility());
        } finally {
            callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale", ClassParameter.from(float.class, 1f));
        }
    }

    @Test public void blurOffAndMissingContentHaveNoPeek() throws Exception {
        try (Scene scene = new Scene(false, false)) {
            Object row = scene.select(3);
            scene.key(RIGHT);
            assertFalse(hintVisible(row));
            assertFalse(peeked(row));
            assertSame(scene.sharp[3], picture(row));
        }
        try (Scene scene = new Scene(false, true)) {
            Object row = scene.select(5);
            scene.key(RIGHT);
            assertFalse(hintVisible(row));
            assertFalse(peeked(row));
        }
    }

    @Test public void rewatchKeepsWatchedAndBackReturnsToMoreEpisodes() throws Exception {
        try (Scene scene = new Scene(false, true, false)) {
            JSONObject item = getField(scene.activity, "item");
            item.getJSONObject("state").put("video_id", ID + ":1:3");
            callInstanceMethod(scene.activity, "fillGuide");
            Object watched = scene.select(2);
            assertEquals("Watched", corner(watched));
            assertNotNull(getField(watched, "progress"));
            scene.key(RIGHT);
            assertFalse(peeked(watched));
            assertFalse(hintVisible(watched));

            Object row = scene.select(3);
            scene.key(RIGHT);
            assertTrue(peeked(row));
            scene.activity.onBackPressed();
            assertFalse(peeked(row));
            scene.layout();
            assertFalse(scene.activity.isFinishing());
            assertSame(getField(scene.activity, "guideButton"), scene.activity.getCurrentFocus());
        }
    }

    private static boolean peeked(Object row) { return getField(row, "peeked"); }

    private static boolean hintVisible(Object row) {
        TextView cue = getField(row, "hint");
        return cue != null && cue.getVisibility() == View.VISIBLE && cue.getAlpha() > 0.95f;
    }

    private static String corner(Object row) {
        ViewGroup corner = getField(row, "corner");
        return ((TextView) corner.getChildAt(0)).getText().toString();
    }

    private static Bitmap picture(Object row) {
        return ((BitmapDrawable) ((ImageView) getField(row, "still")).getDrawable()).getBitmap();
    }

    private static final class Scene implements AutoCloseable {
        /** A flat still of this colour, instead of the usual drawing. */
        static Integer tone;
        /** A drawing of a test's own, instead of the usual one. */
        static java.util.function.Consumer<Canvas> art;
        /** The hidden copies are the real blur of the drawing. */
        static boolean frosted;
        final ActivityController<DetailsActivity> controller;
        final DetailsActivity activity;
        final FrameLayout root;
        final ListView rows;
        final Bitmap[] sharp = new Bitmap[5];
        final Bitmap[] blurred = new Bitmap[5];

        Scene(boolean large, boolean hide) throws Exception {
            this(large, hide, true);
        }

        Scene(boolean large, boolean hide, boolean direct) throws Exception {
            new android.app.Instrumentation().setInTouchMode(false);
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit()
                .putBoolean("blurThumbnails", hide).putBoolean("alwaysList", true)
                .putInt("uiScale", large ? 115 : 100).commit();
            Intent intent = new Intent().putExtra("id", ID).putExtra("type", "series")
                .putExtra("name", "The Observatory");
            if (direct) intent.putExtra("savedSeason", 1);
            // Supply the existing guide entry point with local metadata. The normal onCreate fetches from add-ons.
            controller = Robolectric.buildActivity(DetailsActivity.class, intent);
            activity = controller.get();
            JSONObject item = Library.INSTANCE.newItem(ID, "series", "The Observatory", null);
            var videos = new JSONArray();
            for (int i = 0; i < 6; i++) {
                JSONObject episode = new JSONObject().put("id", ID + ":1:" + (i + 1))
                    .put("title", List.of("After the Storm", "The Decoder", "A Second Signal",
                        "The Hidden Archive", "Empty Skies", "No Description").get(i))
                    .put("season", 1).put("episode", i + 1).put("runtime", "50")
                    .put("released", "2024-01-0" + (i + 1));
                if (i < 5) {
                    episode.put("thumbnail", ART + i).put("overview", i < 3 ? "The station tracks a new signal." : PLOT);
                    sharp[i] = still(i, false);
                    blurred[i] = frosted ? EpisodePeekCueKt.getPeekStill().getPaint().invoke(still(i, false)) : still(i, true);
                    LruCache<String, Bitmap> cache = getStaticField(Images.class, "cards");
                    cache.put(ART + i + "#" + dp(216), sharp[i]);
                    cache.put(ART + i + "#" + dp(216) + "#blurred", blurred[i]);
                }
                videos.put(episode);
            }
            Meta meta = new Meta(new JSONObject().put("id", ID).put("type", "series")
                .put("name", "The Observatory").put("releaseInfo", "2024").put("videos", videos), null);
            Library.INSTANCE.setWatched(item, meta.getVideos(), Set.of(ID + ":1:1", ID + ":1:3"));
            JSONObject state = item.getJSONObject("state");
            state.put("video_id", ID + ":1:2").put("timeOffset", 120_000).put("duration", 3_000_000);
            root = new FrameLayout(activity);
            root.setBackgroundColor(0xff17120f);
            FrameLayout hero = new FrameLayout(activity);
            root.addView(hero, new FrameLayout.LayoutParams(-1, -1));
            setField(activity, "root", root);
            setField(activity, "hero", hero);
            TextView guideButton = new TextView(activity);
            guideButton.setFocusable(true);
            hero.addView(guideButton);
            setField(activity, "guideButton", guideButton);
            setField(activity, "heroArt", new ImageView(activity));
            setField(activity, "meta", meta);
            setField(activity, "item", item);
            activity.setContentView(root);
            controller.visible().windowFocusChanged(true);
            // Robolectric's ShadowActivity stores currentFocus separately from the actual View focus.
            root.getViewTreeObserver().addOnGlobalFocusChangeListener((old, focused) -> shadowOf(activity).setCurrentFocus(focused));
            callInstanceMethod(activity, "buildGuide", ClassParameter.from(List.class, meta.getVideos()));
            if (!direct) callInstanceMethod(activity, "showGuide");
            rows = getField(activity, "guideRows");
            layout();
        }

        int dp(int value) { return (int) (value * activity.getResources().getDisplayMetrics().density); }

        TextView season() {
            Map<Integer, TextView> buttons = getField(activity, "seasonButtons");
            return buttons.get(1);
        }

        Object select(int position) {
            rows.requestFocus();
            rows.setSelection(position);
            layout();
            assertSame(rows, activity.getCurrentFocus());
            assertEquals(position, rows.getSelectedItemPosition());
            assertNotNull(rows.getSelectedView());
            return rows.getSelectedView();
        }

        void key(int code) {
            activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            layout();
        }

        void repeatRight() {
            activity.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, RIGHT, 1));
            layout();
        }

        void layout() {
            int exact = View.MeasureSpec.EXACTLY;
            View decor = activity.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(1920, exact), View.MeasureSpec.makeMeasureSpec(1080, exact));
            decor.layout(0, 0, 1920, 1080);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        }

        List<Integer> rowGeometry() {
            var geometry = new java.util.ArrayList<Integer>();
            for (int i = 0; i < rows.getChildCount(); i++) {
                geometry.add(rows.getChildAt(i).getTop());
                geometry.add(rows.getChildAt(i).getBottom());
            }
            return geometry;
        }

        void frame(String name) throws Exception {
            String path = System.getProperty("voiceFrames");
            if (path == null) return;
            File dir = new File(path, "episode-peek");
            dir.mkdirs();
            Bitmap frame = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
            View decor = activity.getWindow().getDecorView();
            Canvas canvas = new Canvas(frame);
            decor.draw(canvas); // TransitionDrawable starts its clock on the first draw.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
            decor.draw(canvas);
            try (var out = new FileOutputStream(new File(dir, name + ".png"))) {
                assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }

        @Override public void close() {
            controller.windowFocusChanged(false);
            controller.destroy();
        }

        private static Bitmap still(int i, boolean soft) {
            Bitmap bitmap = Bitmap.createBitmap(432, 242, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            if (art != null) {
                art.accept(canvas);
                return bitmap;
            }
            if (tone != null) {
                canvas.drawColor(tone);
                return bitmap;
            }
            canvas.drawColor(i % 2 == 0 ? 0xff73513a : 0xff173557);
            Paint paint = new Paint();
            paint.setShader(new android.graphics.RadialGradient(340, 30, 205, 0xfffff5e3,
                0x00fff5e3, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawPaint(paint);
            if (!soft) {
                paint.setShader(null);
                paint.setColor(0xff1b1e24);
                canvas.drawRect(115, 58, 155, 190, paint);
                canvas.drawRect(82, 94, 194, 116, paint);
            }
            return bitmap;
        }
    }
}
