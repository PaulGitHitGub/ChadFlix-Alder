package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.SystemClock;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** The staging fault switch from where adb reaches it down to the bytes. Only the link's answer is a fixture. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomFaultTest {
    static final String STAGING = "1.4-chadflix.26-wt-staging14";
    private static final RoomFault fault = RoomFault.INSTANCE;
    private final Application app = RuntimeEnvironment.getApplication();

    /** The installed build's label, as Updates reads it. */
    static void label(Application app, String version) {
        try {
            PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            info.versionName = version;
            shadowOf(app.getPackageManager()).installPackage(info);
        } catch (Exception e) { throw new AssertionError(e); }
    }

    /** What `adb shell am broadcast -a team.cyborgs.chadflix.WT_FAULT …` sends. The shell holds DUMP. */
    static void adb(Application app, String kind, int seconds) {
        shadowOf(app).grantPermissions(RoomFault.SENDER);
        Intent fault = new Intent(RoomFault.ACTION).putExtra("kind", kind);
        if (seconds > 0) fault.putExtra("seconds", seconds);
        app.sendBroadcast(fault);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        shadowOf(app).denyPermissions(RoomFault.SENDER);
    }

    /** A room copy as RoomPreparation opens one: the real RoomRanges over a link that always answers. */
    static DataSource copy() {
        Uri link = Uri.parse("https://fixture.invalid/row");
        DataSource source = new RoomRanges(link, () -> new DataSource() {
            @Override public long open(DataSpec spec) { return 9000 - spec.position; }
            @Override public int read(byte[] buffer, int offset, int length) { return length; }
            @Override public Uri getUri() { return Uri.parse("https://one.fixture.invalid/film"); }
            @Override public void close() {}
            @Override public void addTransferListener(TransferListener listener) {}
        }).createDataSource();
        try { source.open(new DataSpec.Builder().setUri(link).build()); } catch (IOException e) { throw new AssertionError(e); }
        return source;
    }

    private boolean listening() {
        return shadowOf(app).getRegisteredReceivers().stream().anyMatch(it -> it.intentFilter.hasAction(RoomFault.ACTION));
    }

    private List<String> log() {
        return ShadowLog.getLogsForTag(RoomFault.TAG).stream().map(it -> it.msg.replaceFirst("^atMs=\\d+ ", "")).toList();
    }

    @After public void clean() {
        fault.remove(app);
        RoomUi.INSTANCE.setActions(null);
        RoomUi.INSTANCE.setAvailable(false);
    }

    @Test public void aBuildThatIsNotStagingHasNoSwitchAndAFaultSentToItDoesNothing() throws IOException {
        int drops = fault.getDrops();
        for (String version : List.of("1.4-chadflix.26", "1.4-chadflix.26-demo3", "1.4-chadflix.26-exp7demo",
                "1.4-chadflix.26-wt-staging-demo", "1.4-chadflix.26-rc1", "1.4-chadflix.26-exp7", "1.4-chadflix.26-wt-demo")) {
            label(app, version);
            RoomUi.INSTANCE.setActions(null);
            RoomAdapter.Companion.install(app); // what the app does as it starts
            if (version.contains("demo")) assertNull(version, RoomUi.INSTANCE.getActions()); // look-only
            else { // a release, -rc or test build joins production rooms, without the switch
                assertTrue(version, RoomUi.INSTANCE.getActions() instanceof RoomAdapter);
                app.unregisterActivityLifecycleCallbacks((RoomAdapter) RoomUi.INSTANCE.getActions());
            }
            assertFalse(version, fault.armed);
            assertFalse(version, listening());
            DataSource playing = copy();
            adb(app, "stall", 8);
            adb(app, "drop", 0);
            long before = SystemClock.elapsedRealtime();
            assertEquals(100, playing.read(new byte[100], 0, 100));
            assertEquals(before, SystemClock.elapsedRealtime());
            assertEquals(drops, fault.getDrops());
        }
        assertTrue(log().isEmpty());
    }

    // The label pass 10 installs has a build number after it. The room adapter goes by the same check.
    @Test public void aStagingBuildListensOnlyToAdbAndLogsEachFault() throws IOException {
        label(app, STAGING);
        RoomAdapter.Companion.install(app);
        assertTrue(RoomUi.INSTANCE.getActions() instanceof RoomAdapter);
        app.unregisterActivityLifecycleCallbacks((RoomAdapter) RoomUi.INSTANCE.getActions());
        fault.install(app); // a second call adds no second receiver
        assertTrue(fault.armed);
        var receivers = shadowOf(app).getRegisteredReceivers().stream()
            .filter(it -> it.intentFilter.hasAction(RoomFault.ACTION)).toList();
        assertEquals(1, receivers.size());
        assertEquals("android.permission.DUMP", receivers.get(0).broadcastPermission);
        // Another app's broadcast: it does not hold the shell's permission.
        DataSource playing = copy();
        int drops = fault.getDrops();
        app.sendBroadcast(new Intent(RoomFault.ACTION).putExtra("kind", "drop"));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(drops, fault.getDrops());
        assertEquals(100, playing.read(new byte[100], 0, 100));
        adb(app, "freeze", 0);
        adb(app, null, 0);
        assertEquals(100, playing.read(new byte[100], 0, 100));
        assertEquals(List.of("armed", "ignored kind=unknown", "ignored kind=none"), log());
    }

    @Test public void aStallHoldsEveryByteForItsSecondsAndThenTheSameCopyPlaysOn() throws IOException {
        label(app, STAGING);
        fault.install(app);
        DataSource playing = copy();
        adb(app, "stall", 8);
        long before = SystemClock.elapsedRealtime();
        assertEquals(100, playing.read(new byte[100], 0, 100));
        assertEquals(8000, SystemClock.elapsedRealtime() - before);
        assertEquals(100, playing.read(new byte[100], 0, 100));
        assertEquals(8000, SystemClock.elapsedRealtime() - before);
        // A new range asked for during a stall (the seek that lets the buffer go) waits as well.
        adb(app, "stall", 0);
        before = SystemClock.elapsedRealtime();
        copy();
        assertEquals(8000, SystemClock.elapsedRealtime() - before);
        assertEquals(List.of("armed", "fault=stall seconds=8 drain=true", "no room film is open: the fault waits for the next read",
            "stall holds the bytes leftMs=8000", "stall over heldMs=8000", "fault=stall seconds=8 drain=true",
            "no room film is open: the fault waits for the next read", "stall holds the bytes leftMs=8000", "stall over heldMs=8000"), log());
    }

    // A seek or a close cancels the loader's read by interrupting it: a stalled read must let go at once.
    @Test public void aStalledReadGivesWayToACancel() {
        label(app, STAGING);
        fault.install(app);
        DataSource playing = copy();
        adb(app, "stall", 60);
        Thread.currentThread().interrupt();
        long before = SystemClock.elapsedRealtime();
        assertThrows(InterruptedIOException.class, () -> playing.read(new byte[100], 0, 100));
        assertEquals(before, SystemClock.elapsedRealtime());
        assertFalse(Thread.interrupted());
    }

    @Test public void aDropFailsTheOpenCopyForGoodAndTheReopenedOneReads() throws IOException {
        label(app, STAGING);
        fault.install(app);
        DataSource playing = copy();
        adb(app, "drop", 0);
        // Media3 tries a failed load again before it gives the player the error: every try fails.
        for (int i = 0; i < 4; i++)
            assertEquals("WT_FAULT drop", assertThrows(IOException.class, () -> playing.read(new byte[100], 0, 100)).getMessage());
        assertThrows(IOException.class, () -> playing.open(new DataSpec.Builder().setUri(Uri.parse("https://fixture.invalid/row")).setPosition(100).build()));
        assertEquals(100, copy().read(new byte[100], 0, 100));
    }
}
