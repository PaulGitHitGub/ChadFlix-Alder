package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.*;

/** Details' actual controls, with local metadata and library fixtures and no fetch or activity startup. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DetailsTimelineScenesTest {
    private static final String ID = "tt1234";
    private static final String AIRED = "2000-01-01";
    private static final String FUTURE = "2099-03-04T23:00:00Z";

    private static JSONObject video(int season, int episode, String released) throws Exception {
        return new JSONObject().put("id", ID + ":" + season + ":" + episode)
            .put("season", season).put("episode", episode).put("released", released);
    }

    private static LinearLayout panel(int scale, JSONArray videos, JSONObject pointer, long offset) throws Exception {
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0)
            .edit().putInt("uiScale", scale).commit();
        var page = Robolectric.buildActivity(DetailsActivity.class,
            new Intent().putExtra("id", ID).putExtra("type", "series")).get();
        var stack = new LinearLayout(page);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setBackgroundColor(Screen.BASE);
        int inset = Math.round(48 * page.getResources().getDisplayMetrics().density);
        stack.setPadding(inset, 0, inset, inset);
        page.setContentView(stack);
        stack.getViewTreeObserver().addOnGlobalFocusChangeListener((old, focused) -> shadowOf(page).setCurrentFocus(focused));
        var meta = new Meta(new JSONObject().put("id", ID).put("type", "series").put("name", "Timeline")
            .put("videos", videos), null);
        setField(page, "meta", meta);
        if (pointer != null) {
            setField(page, "item", new JSONObject().put("_id", ID).put("type", "series")
                .put("state", new JSONObject().put("video_id", pointer.getString("id")).put("timeOffset", offset)));
        }
        callInstanceMethod(page, "addWatch", ClassParameter.from(Meta.class, meta),
            ClassParameter.from(LinearLayout.class, stack));
        int width = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY);
        stack.measure(width, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        stack.layout(0, 0, 1920, stack.getMeasuredHeight());
        return stack;
    }

    private static void assertFocusAndCapture(LinearLayout stack, String primaryLabel, String scene) throws Exception {
        View icons = stack.getChildAt(0);
        var icon = ((LinearLayout) icons).getChildAt(0);
        var actions = (LinearLayout) stack.getChildAt(stack.getChildCount() - 1);
        var primary = (TextView) actions.getChildAt(0);
        assertEquals(primaryLabel, primary.getText().toString());
        icon.setFocusableInTouchMode(true);
        primary.setFocusableInTouchMode(true);
        assertTrue(icon.requestFocus());
        assertSame(primary, icon.focusSearch(View.FOCUS_DOWN));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        capture(stack, scene + "-icon-focus");
        assertTrue(primary.requestFocus());
        assertSame(icon, primary.focusSearch(View.FOCUS_UP));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        capture(stack, scene + "-action-focus");
    }

    private static void capture(View root, String name) throws Exception {
        String dir = System.getProperty("voiceFrames");
        if (dir == null) return;
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(bitmap));
        try (var out = new FileOutputStream(new File(dir, "details-timeline-" + name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            bitmap.recycle();
        }
    }

    @Test public void caughtUpTimelineKeepsItsSlotAndFocusAtBothSizes() throws Exception {
        var previous = video(2, 7, AIRED);
        var next = video(2, 8, FUTURE);
        for (int scale : new int[]{100, 115}) {
            var stack = panel(scale, new JSONArray().put(previous).put(next), next, 1);
            assertEquals(3, stack.getChildCount());
            var line = (TextView) stack.getChildAt(1);
            assertEquals("Next Episode\u2002S2 E8\u2002·\u2002March 4", line.getText().toString());
            assertEquals("Next Episode, S2 E8, March 4", line.getContentDescription().toString());
            assertFalse(line.isFocusable());
            assertFalse(line.isClickable());
            assertTrue(line.isImportantForAccessibility());
            assertEquals(1, line.getLineCount());
            assertEquals(0, line.getLayout().getEllipsisCount(0));
            float density = line.getResources().getDisplayMetrics().density;
            assertEquals((int) (17 * density), line.getHeight());
            assertEquals((int) (15 * density), line.getCompoundDrawablesRelative()[0].getBounds().height());
            assertEquals(Screen.TEXT, line.getCurrentTextColor());
            Spanned text = (Spanned) line.getText();
            var colors = text.getSpans(0, text.length(), ForegroundColorSpan.class);
            assertEquals(3, colors.length);
            assertSpan(text, "Next Episode", Screen.TEXT_2);
            assertSpan(text, "·", Screen.TEXT_3);
            assertSpan(text, "March 4", Screen.TUNGSTEN);
            assertFocusAndCapture(stack, "More Episodes", "dated-" + scale);
        }
    }

    private static void assertSpan(Spanned text, String part, int color) {
        int start = text.toString().indexOf(part);
        var matches = text.getSpans(start, start + part.length(), ForegroundColorSpan.class);
        assertEquals(1, matches.length);
        assertEquals(color, matches[0].getForegroundColor());
        assertEquals(start, text.getSpanStart(matches[0]));
        assertEquals(start + part.length(), text.getSpanEnd(matches[0]));
    }

    @Test public void absentInvalidAndAiredDatesLeaveNoTimelineOrBlankSlot() throws Exception {
        for (int scale : new int[]{100, 115}) {
            for (String date : new String[]{null, "2099-02-30", AIRED}) {
                var next = video(2, 8, date);
                var stack = panel(scale, new JSONArray().put(video(2, 7, AIRED)).put(next), next, 1);
                assertEquals(2, stack.getChildCount());
                if (date == null) assertFocusAndCapture(stack, "Play S2 E8", "absent-" + scale);
            }
        }
    }

    @Test public void aDatedPremiereQualifiesButUnfinishedPlaybackStillResumes() throws Exception {
        var premiere = panel(100, new JSONArray().put(video(1, 1, FUTURE)), null, 0);
        assertEquals("Next Episode, S1 E1, March 4", premiere.getChildAt(1).getContentDescription().toString());
        assertFocusAndCapture(premiere, "More Episodes", "premiere-100");

        var previous = video(2, 7, AIRED);
        var resumed = panel(100, new JSONArray().put(previous).put(video(2, 8, FUTURE)), previous, 120_000);
        assertEquals(2, resumed.getChildCount());
        assertFocusAndCapture(resumed, "Resume S2 E7", "resuming-100");
    }

    @Test public void arabicUsesTheLocalizedLabelEpisodeAndDayInOneLine() throws Exception {
        var settings = RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0);
        settings.edit().putString("appLanguage", "ar").commit();
        var previous = video(2, 7, AIRED);
        var next = video(2, 8, FUTURE);
        var stack = panel(115, new JSONArray().put(previous).put(next), next, 1);
        var line = (TextView) stack.getChildAt(1);
        assertTrue(line.getText().toString(), line.getText().toString().startsWith("الحلقة التالية\u2002م٢ ح٨"));
        assertTrue(line.getText().toString(), line.getText().toString().endsWith("٤ مارس"));
        assertEquals(-1, line.getLayout().getParagraphDirection(0));
        assertEquals(0, line.getLayout().getEllipsisCount(0));
        assertTrue(line.getLayout().getLineRight(0) <= line.getWidth() - line.getCompoundPaddingLeft() + 1);
        assertFocusAndCapture(stack, stack.getResources().getString(R.string.details_more_episodes), "arabic-115");
    }
}
