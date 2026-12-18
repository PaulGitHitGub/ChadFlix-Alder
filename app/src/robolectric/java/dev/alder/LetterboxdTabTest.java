package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LetterboxdTabTest {
    private final Context app = RuntimeEnvironment.getApplication();

    @Before public void setup() {
        java.util.Locale.setDefault(java.util.Locale.US);
        new android.app.Instrumentation().setInTouchMode(false);
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
    }

    private Addon stremboxd() throws Exception {
        JSONObject manifest = new JSONObject()
            .put("id", "community.stremboxd")
            .put("name", "Stremboxd")
            .put("catalogs", new JSONArray());
        return new Addon(new JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1/manifest.json"));
    }

    private MainActivity buildHome() throws Exception {
        Settings.INSTANCE.setTabShown(app, "services", true);
        Settings.INSTANCE.setTabShown(app, "calendar", true);
        Settings.INSTANCE.setTabShown(app, "letterboxd", true);
        MainActivity home = Robolectric.buildActivity(MainActivity.class).get();
        setField(home, "profile", new Profile("1", "Alice", 0, "fixture", null));
        setField(home, "lastAddons", List.of(stremboxd()));
        return home;
    }

    private void layout(View header) {
        header.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(152, View.MeasureSpec.EXACTLY));
        header.layout(0, 0, 1920, 152);
    }

    private Bitmap drawHeader(View header) {
        layout(header);
        Bitmap b = Bitmap.createBitmap(1920, 152, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        header.draw(c);
        return b;
    }

    private TextView findByContentDesc(View root, String prefix) {
        if (root instanceof TextView) {
            CharSequence cd = root.getContentDescription();
            if (cd != null && cd.toString().startsWith(prefix)) return (TextView) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView found = findByContentDesc(g.getChildAt(i), prefix);
                if (found != null) return found;
            }
        }
        return null;
    }

    private TextView findByText(View root, String text) {
        if (root instanceof TextView && text.equals(((TextView) root).getText().toString())) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView found = findByText(g.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private Rect boundsInHeader(View v, View header) {
        int x = 0, y = 0;
        View cur = v;
        while (cur != null && cur != header) {
            x += cur.getLeft();
            y += cur.getTop();
            cur = (View) cur.getParent();
        }
        return new Rect(x, y, x + v.getWidth(), y + v.getHeight());
    }

    private void save(File dir, String name, Bitmap b) throws Exception {
        try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private Bitmap stackCompare(Bitmap built, String builtLabel, Bitmap preview, String previewLabel) {
        int sep = 2;
        Bitmap out = Bitmap.createBitmap(1920, built.getHeight() + sep + preview.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF000000);
        c.drawBitmap(built, 0, 0, null);
        Paint line = new Paint();
        line.setColor(0xFF333333);
        c.drawRect(0, built.getHeight(), 1920, built.getHeight() + sep, line);
        c.drawBitmap(preview, 0, built.getHeight() + sep, null);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF888888);
        p.setTextSize(20f);
        c.drawText(builtLabel, 16, 24, p);
        c.drawText(previewLabel, 16, built.getHeight() + sep + 24, p);
        return out;
    }

    /** Owner 2026-12-15: Letterboxd tab shows its 18 dp logo in a 44 dp slot, keeps TalkBack, focus order, and friend count circle. */
    @Test public void letterboxdTabInHomesBar() throws Exception {
        MainActivity home = buildHome();
        View header = callInstanceMethod(home, "header");
        layout(header);

        View search = getField(home, "search");
        View gear = getField(home, "settingsGear");
        TextView lb = findByContentDesc(header, "Letterboxd");
        TextView cal = findByContentDesc(header, "Calendar");
        TextView lists = findByText(header, "My Lists");
        assertNotNull(lb);
        assertNotNull(cal);
        assertNotNull(lists);

        // Icon-only slot: matches magnifier and Calendar width/height; TalkBack keeps "Letterboxd".
        assertEquals("", lb.getText().toString());
        assertEquals("Letterboxd", lb.getContentDescription().toString());
        assertEquals("Letterboxd", SearchPillKt.words(lb).toString());
        assertEquals("Calendar", SearchPillKt.words(cal).toString());
        assertEquals(search.getWidth(), lb.getWidth());
        assertEquals(cal.getWidth(), lb.getWidth());
        assertEquals(lists.getHeight(), lb.getHeight());

        // Left/Right focus order: My Lists <-> Letterboxd <-> the bell (notifcenter-20261217) <-> Settings gear.
        View bell = ((Bell) getField(home, "bell")).getView();
        assertEquals(lb.getId(), lists.getNextFocusRightId());
        assertEquals(lists.getId(), lb.getNextFocusLeftId());
        assertEquals(bell.getId(), lb.getNextFocusRightId());
        assertEquals(lb.getId(), bell.getNextFocusLeftId());
        assertEquals(gear.getId(), bell.getNextFocusRightId());
        assertEquals(bell.getId(), gear.getNextFocusLeftId());

        // Friend count circle: 3 -> visible, "Letterboxd, 3 New"; 0 -> invisible, "Letterboxd".
        int rev = getField(home, "badgeRevision");
        TextView badge = getField(home, "friendBadge");
        callInstanceMethod(home, "showFriendCount",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, 3),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, rev));
        layout(header);
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals("3", badge.getText().toString());
        assertEquals("Letterboxd, 3 New", lb.getContentDescription().toString());
        assertEquals(3, (int) getField(home, "friendsNew")); // passed on to the off-Home bars
        View nav = (View) lb.getParent();
        float bx = badge.getX() - nav.getLeft();
        assertTrue(bx > lb.getLeft() + lb.getWidth() / 2f);

        callInstanceMethod(home, "showFriendCount",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, 0),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, rev));
        assertEquals(View.INVISIBLE, badge.getVisibility());
        assertEquals("Letterboxd", lb.getContentDescription().toString());

        // Optional design-gate shots comparing built bar vs approved preview/1-3.
        String shotDir = System.getProperty("voiceFrames");
        if (shotDir != null) {
            File out = new File(shotDir);
            out.mkdirs();
            File prev = new File("/Users/justin/ChadFlix/chadflix-alder/lbicon-20261215/preview");

            // Scene 1: Home bar unfocused
            Bitmap builtUn = drawHeader(header);
            Bitmap prev1Full = BitmapFactory.decodeFile(new File(prev, "1-home-unfocused.png").getPath());
            Bitmap prev1Prop = Bitmap.createBitmap(prev1Full, 0, 154, 1920, 152);
            save(out, "scene-1-side.png", stackCompare(builtUn, "Built (unfocused)", prev1Prop, ""));

            // Scene 2: Letterboxd focused on white pill (rendered via real NameInk black tint + white pill)
            Bitmap builtFoc = renderFocused(0);
            Bitmap prev2 = BitmapFactory.decodeFile(new File(prev, "2-focused-pill.png").getPath());
            save(out, "scene-2-side.png", stackCompare(builtFoc, "Built (focused pill)", prev2, "Approved preview"));

            // Scene 3: Friend count 3 unfocused + focused
            callInstanceMethod(home, "showFriendCount",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, 3),
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, rev));
            Bitmap builtBadgeUn = drawHeader(header);
            Bitmap builtBadgeFoc = renderFocused(3);
            Bitmap built3 = stackCompare(builtBadgeUn, "Built unfocused (count 3)", builtBadgeFoc, "Built focused (count 3)");
            Bitmap prev3 = BitmapFactory.decodeFile(new File(prev, "3-badge-count-3.png").getPath());
            save(out, "scene-3-side.png", stackCompare(built3, "", prev3, ""));
        }
    }

    private Bitmap renderFocused(int badgeCount) throws Exception {
        MainActivity home = buildHome();
        View header = callInstanceMethod(home, "header");
        SearchPill pill = getField(home, "launchPill");
        if (pill != null) ((ViewGroup) header).removeView(pill);
        setField(home, "launchPill", null);
        ImageView search = getField(home, "search");
        search.setBackground(null);
        search.setColorFilter(HomeStyle.WHITE);
        search.setImageAlpha(255);
        Map<?, TextView> navItems = getField(home, "navItems");
        for (TextView tv : navItems.values()) {
            tv.setBackground(null);
            tv.setTextColor(HomeStyle.WHITE);
        }
        TextView lb = findByContentDesc(header, "Letterboxd");
        lb.setTextColor(HomeStyle.BLACK); // triggers real NameInk black pre-tinted drawable
        TextView badge = getField(home, "friendBadge");
        if (badgeCount > 0) {
            int rev = getField(home, "badgeRevision");
            callInstanceMethod(home, "showFriendCount",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, badgeCount),
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, rev));
        }
        layout(header);
        Rect lbRect = boundsInHeader(lb, header);
        int extra = 0;
        if (badgeCount > 0) {
            int dp4 = (int) (4 * home.getResources().getDisplayMetrics().density);
            int dp8 = (int) (8 * home.getResources().getDisplayMetrics().density);
            extra = FriendsBadge.INSTANCE.pillExtension(lb.getPaddingEnd() - dp4, badge.getWidth(), dp8, false);
        }
        View pillBg = new View(home);
        pillBg.setBackground(HomeStyle.INSTANCE.pill(HomeStyle.WHITE));
        ((ViewGroup) header).addView(pillBg, 0);
        layout(header);
        pillBg.layout(lbRect.left, lbRect.top, lbRect.right + extra, lbRect.bottom);
        Bitmap b = Bitmap.createBitmap(1920, 152, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        header.draw(c);
        return b;
    }

    /** Off-Home bars (Calendar, Search, Ask AI): Letterboxd tab uses its mark and keeps the friend count badge. */
    @Test public void letterboxdTabOnOffHomeBars() throws Exception {
        Settings.INSTANCE.setTabShown(app, "services", true);
        Settings.INSTANCE.setTabShown(app, "calendar", true);
        Settings.INSTANCE.setTabShown(app, "letterboxd", true);
        SearchPillKt.searchTabs(app, List.of("movies", "shows", "calendar", "services", "library", "letterboxd"));

        // Calendar page bar (uses SearchPill + BarBadges)
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "lbcal"));
        ActivityController<ReleasesActivity> calCtrl = Robolectric.buildActivity(ReleasesActivity.class,
            new Intent().putExtra("tab", true).putExtra("friendsBadge", 12)).setup();
        try {
            ReleasesActivity calAct = calCtrl.get();
            View root = calAct.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1920, 1080);
            TextView lb = findByContentDesc(root, "Letterboxd");
            TextView cal = findByContentDesc(root, "Calendar");
            assertNotNull(lb);
            assertNotNull(cal);
            assertEquals("", lb.getText().toString());
            // TalkBack says the exact count, as on Home, while the circle caps at 9+.
            assertEquals("Letterboxd, 12 New", lb.getContentDescription().toString());
            assertNotNull(findByText(root, "9+"));
            assertEquals(cal.getWidth(), lb.getWidth());
            // Verify real SearchPill draws Letterboxd black on white pill without error
            SearchPill barPill = getField(calAct, "barPill");
            barPill.restOn(lb, true);
            Bitmap shot = Bitmap.createBitmap(1920, 152, Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(shot));
        } finally {
            calCtrl.pause().stop().destroy();
        }
        // A reused Calendar (REORDER_TO_FRONT) takes Home's current count: past nine, 12 -> 10 under the same 9+, cleared to zero.
        ActivityController<ReleasesActivity> reCtrl = Robolectric.buildActivity(ReleasesActivity.class,
            new Intent().putExtra("tab", true).putExtra("friendsBadge", 3)).setup();
        try {
            View root = reCtrl.get().getWindow().getDecorView();
            TextView lb = findByContentDesc(root, "Letterboxd");
            assertEquals("Letterboxd, 3 New", lb.getContentDescription().toString());
            Object badges = getField(reCtrl.get(), "barBadges");
            TextView circle = getField(badges, "friends");
            int[][] steps = {{12, 1}, {10, 1}, {0, 0}};
            for (int[] step : steps) {
                Intent next = new Intent().putExtra("friendsBadge", step[0]);
                if (step[0] > 0) next.putExtra("tab", true); // zero: the Back route from Notify Me carries no tab
                reCtrl.pause().newIntent(next).resume();
                assertEquals(step[0] > 0 ? "Letterboxd, " + step[0] + " New" : "Letterboxd", lb.getContentDescription().toString());
                assertEquals(step[0] > 0 ? "9+" : "", circle.getText().toString());
                root.layout(0, 0, 1920, 1080);
                assertEquals(step[1] == 1 ? View.VISIBLE : View.INVISIBLE, circle.getVisibility());
            }
            // Ask AI's return to Calendar carries no count: the circle keeps Home's.
            reCtrl.pause().newIntent(new Intent().putExtra("friendsBadge", 12).putExtra("tab", true)).resume();
            reCtrl.pause().newIntent(new Intent()).resume();
            assertEquals("Letterboxd, 12 New", lb.getContentDescription().toString());
        } finally {
            reCtrl.pause().stop().destroy();
        }
        // No count: the plain name.
        ActivityController<ReleasesActivity> zeroCtrl = Robolectric.buildActivity(ReleasesActivity.class,
            new Intent().putExtra("tab", true)).setup();
        try {
            TextView lb = findByContentDesc(zeroCtrl.get().getWindow().getDecorView(), "Letterboxd");
            assertNotNull(lb);
            assertEquals("Letterboxd", lb.getContentDescription().toString());
        } finally {
            zeroCtrl.pause().stop().destroy();
        }
    }
}
