package dev.alder;

import android.app.Activity;
import android.app.Application;
import android.content.pm.PackageInfo;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static android.view.KeyEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Esc is Back in a "demo" build only (RoomDemo.kt): any other build gets the key as it was sent. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class DemoEscBackTest {
    public static class Keys extends Activity {
        final List<String> seen = new ArrayList<>();
        int backs;
        @Override public boolean dispatchKeyEvent(KeyEvent e) {
            seen.add(e.getAction() + ":" + e.getKeyCode() + ":" + e.getRepeatCount() + ":" + (e.getFlags() & FLAG_LONG_PRESS));
            return super.dispatchKeyEvent(e);
        }
        @Override public void onBackPressed() { backs++; }
    }

    private Keys screen(String version) throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
        info.versionName = version;
        shadowOf(app.getPackageManager()).installPackage(info);
        RoomDemoKt.installRoomDemo(app);
        return Robolectric.buildActivity(Keys.class).setup().get();
    }

    private static void press(Activity a, int code) {
        a.getWindow().getCallback().dispatchKeyEvent(new KeyEvent(1, 1, ACTION_DOWN, code, 0));
        a.getWindow().getCallback().dispatchKeyEvent(new KeyEvent(1, 2, ACTION_DOWN, code, 1, 0, 0, 0, FLAG_LONG_PRESS));
        a.getWindow().getCallback().dispatchKeyEvent(new KeyEvent(1, 3, ACTION_UP, code, 0));
    }

    @After public void off() { RoomUi.INSTANCE.setActions(null); RoomUi.INSTANCE.setAvailable(false); }

    @Test public void demoBuildTurnsEscIntoBack() throws Exception {
        Keys esc = screen("1.4-chadflix.26-wtdemo");
        press(esc, KEYCODE_ESCAPE);
        Keys back = Robolectric.buildActivity(Keys.class).setup().get();
        press(back, KEYCODE_BACK);
        assertEquals(back.seen, esc.seen); // down, the long-press repeat and up, exactly as Back's
        assertEquals(ACTION_DOWN + ":" + KEYCODE_BACK + ":0:0", esc.seen.get(0));
        assertEquals(1, esc.backs);
        press(esc, KEYCODE_DPAD_CENTER); // every other key is untouched
        assertEquals(ACTION_DOWN + ":" + KEYCODE_DPAD_CENTER + ":0:0", esc.seen.get(3));
    }

    @Test public void plainBuildLeavesEscAlone() throws Exception {
        Keys plain = screen("1.4-chadflix.26");
        assertSame(plain, plain.getWindow().getCallback());
        press(plain, KEYCODE_ESCAPE);
        assertEquals(ACTION_DOWN + ":" + KEYCODE_ESCAPE + ":0:0", plain.seen.get(0));
        assertEquals(ACTION_UP + ":" + KEYCODE_ESCAPE + ":0:0", plain.seen.get(2));
        assertEquals(0, plain.backs);
        assertNull(RoomUi.INSTANCE.getActions());
    }
}
