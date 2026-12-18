package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import java.util.List;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Pass 12: a guest sent Home that opened the app by its icon again was on the app's Home, its seat in the room given up. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
public class RoomLauncherTest {
    private final Context app = RuntimeEnvironment.getApplication();
    private final Intent icon = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

    @Before public void oneProfile() {
        app.getSharedPreferences("account", Context.MODE_PRIVATE).edit().clear().commit();
        Profiles.INSTANCE.add(app, "Vega", "key-v", Profiles.INSTANCE.getCOLORS()[0]);
        RoomUi.INSTANCE.show(null);
    }

    @After public void noRoom() { RoomUi.INSTANCE.show(null); }

    private static RoomState room(boolean noMatch) {
        return new RoomState("Dune", "PG-13", List.of("2021"), "", List.of(), null, null, 0, false, false, null, false, noMatch,
            java.util.Collections.emptySet(), null, null, null);
    }

    /** The profile screen as Android starts it: on top of the app's other screens ([over]), or as the app's first. */
    private ProfilesActivity open(Intent intent, boolean over) {
        ActivityController<ProfilesActivity> screen = Robolectric.buildActivity(ProfilesActivity.class, intent);
        shadowOf(screen.get()).setIsTaskRoot(!over);
        return screen.create().get();
    }

    private static void opensHome(String what, ProfilesActivity a) {
        Intent home = shadowOf(a).getNextStartedActivity();
        assertNotNull(what, home);
        assertEquals(what, MainActivity.class.getName(), home.getComponent().getClassName());
        int fresh = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
        assertEquals(what, fresh, home.getFlags() & fresh);
    }

    @Test public void theIconWhileThisTvHoldsItsSeatReturnsToTheRoom() {
        RoomUi.INSTANCE.show(room(false));
        returnsToTheRoom();
        // Two profiles, one behind a PIN: no Who's Watching and no PIN on the way back, as when the app is brought forward.
        Profile nova = Profiles.INSTANCE.add(app, "Nova", "key-n", Profiles.INSTANCE.getCOLORS()[1]);
        Profiles.INSTANCE.update(app, nova.getId(), null, "1234", false, null);
        returnsToTheRoom();
    }

    private void returnsToTheRoom() {
        for (Intent launch : List.of(icon, new Intent())) { // the icon, and the same entry started bare (adb)
            ProfilesActivity a = open(launch, true);
            assertTrue(a.isFinishing());
            assertNull("Home is not opened over the room", shadowOf(a).getNextStartedActivity());
        }
    }

    @Test public void withNoRoomTheIconOpensHomeAsItDid() {
        opensHome("no room", open(icon, true));
        opensHome("the app's first screen", open(icon, false));
        // A room this TV has no seat in any more (no copy matched), and a room with nothing of it behind this screen.
        RoomUi.INSTANCE.show(room(true));
        opensHome("no seat", open(icon, true));
        RoomUi.INSTANCE.show(room(false));
        opensHome("nothing behind", open(icon, false));
    }

    @Test public void theAppsOwnWaysInAreNotTheIcon() {
        RoomUi.INSTANCE.show(room(false));
        // Continue Watching on the Google TV home: that title, as before.
        ProfilesActivity title = open(new Intent(icon).putExtra("id", "tt1160419"), true);
        java.util.Set<String> started = new java.util.HashSet<>();
        for (Intent next; (next = shadowOf(title).getNextStartedActivity()) != null;) started.add(next.getComponent().getClassName());
        assertEquals(java.util.Set.of(MainActivity.class.getName(), DetailsActivity.class.getName()), started);
        // Home's sign-in again, Switch Profile and Clear Storage's PIN question are the app's own, and stay.
        opensHome("signIn", open(new Intent().putExtra("signIn", "nobody"), true));
        assertFalse(open(new Intent().putExtra("pick", true), true).isFinishing());
        ProfilesActivity unlock = open(new Intent().putExtra(ProfilesActivity.UNLOCK, true), true);
        assertTrue("no PIN set: answered at once", unlock.isFinishing());
        assertEquals(android.app.Activity.RESULT_OK, shadowOf(unlock).getResultCode());
    }
}
