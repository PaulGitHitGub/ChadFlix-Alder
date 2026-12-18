package dev.alder;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Looper;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;

/** The lobby demo's countdown ends in the player for the room's movie (as Play on the title page), not in Movie Finished. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class DemoCountdownPlaysTest {
    @After public void off() {
        RoomPlayDemo.INSTANCE.setOpening("t"); // whichever screen had the room, the app takes it, to close it
        RoomPlayDemo.INSTANCE.start(RuntimeEnvironment.getApplication(), new Intent().putExtra("demoRoom", "t"), null);
        RoomPlayDemo.INSTANCE.stop(RuntimeEnvironment.getApplication());
        RoomDemo.INSTANCE.leaveRoom();
        RoomUi.INSTANCE.setActions(null); RoomPlayUi.INSTANCE.setActions(null); RoomPlayDemo.INSTANCE.setOnClosed(null);
    }

    /** What Play on a title page, Continue Watching, Next Episode or a resume starts: the title, and no `demoRoom` token. */
    private static Intent titlePage(String id) { return new Intent().putExtra("type", "movie").putExtra("id", id).putExtra("videoId", id); }

    /** The lobby demo's countdown runs out and opens its player: the intent it started. */
    private static Intent countdownLaunch(Application app) {
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10_100));
        Intent started = shadowOf(app).getNextStartedActivity();
        assertNotNull("the countdown's launch carries the room's token", started.getStringExtra("demoRoom"));
        return started;
    }

    /** Owner, 2026-12-17: a demo build's ordinary Play (title page, Continue Watching, Next Episode) is not in the pretend room. */
    @Test public void onlyThePlayerTheDemoRoomOpensIsInTheRoom() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        RoomPlayDemo.INSTANCE.start(app, titlePage("tt0816692"), null); // Play on the title page, as PlayerActivity.onCreate asks
        assertNull("an ordinary movie: no room", RoomPlayUi.INSTANCE.getState());
        assertNull(RoomPlayUi.INSTANCE.getActions());
        Intent started = countdownLaunch(app);
        RoomPlayDemo.INSTANCE.start(app, titlePage("tt0111161"), null); // some other movie meanwhile
        assertNull(RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.start(app, started, null); // the player the countdown opened
        assertNotNull("the demo room's own movie is in the room", RoomPlayUi.INSTANCE.getState());
        assertSame(RoomPlayDemo.INSTANCE, RoomPlayUi.INSTANCE.getActions());
        RoomPlayDemo.INSTANCE.stop(app); // it closes
        assertNull(RoomPlayUi.INSTANCE.getState());
        assertNotNull("Movie Finished in the lobby", RoomUi.INSTANCE.getState().getFinished());
        RoomPlayDemo.INSTANCE.start(app, titlePage("tt0816692"), null); // the same title from its title page afterwards
        assertNull("an ordinary movie again", RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.start(app, started, null); // that player made again from the same intent
        assertNull("the token is used up", RoomPlayUi.INSTANCE.getState());
        started = countdownLaunch(app); // a countdown whose player never opened, then the room is left
        RoomDemo.INSTANCE.leaveRoom();
        RoomPlayDemo.INSTANCE.start(app, started, null);
        assertNull("leaving the room clears it", RoomPlayUi.INSTANCE.getState());
    }

    /** Review MUST 1: the countdown's player never opens (Home on the Sources list or during the countdown) and you stay in
     *  the room. The mark stays armed, and still no other Play of that title picks the room up, however often. */
    @Test public void aLaunchThatNeverOpenedLeavesNoRoomForTheTitlePage() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        Intent started = countdownLaunch(app);
        assertEquals("tt0816692", started.getStringExtra("id"));
        assertNotNull("still armed", RoomPlayDemo.INSTANCE.getOpening());
        for (int i = 0; i < 3; i++) {
            RoomPlayDemo.INSTANCE.start(app, titlePage("tt0816692"), null); // the same title: title page, Continue Watching, resume
            assertNull("an ordinary movie: no room", RoomPlayUi.INSTANCE.getState());
            assertNull(RoomPlayUi.INSTANCE.getActions());
            assertFalse(RoomPlayDemo.INSTANCE.owns(app));
        }
        Intent older = started;
        started = countdownLaunch(app); // the next countdown's launch has its own token
        assertNotEquals(older.getStringExtra("demoRoom"), started.getStringExtra("demoRoom"));
        RoomPlayDemo.INSTANCE.start(app, older, null);
        assertNull("the launch that never opened is not the room's any more", RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.start(app, started, null);
        assertNotNull(RoomPlayUi.INSTANCE.getState());
    }

    /** Review SHOULD 2: a second player made while the room is up (the player asks [RoomPlayDemo#owns] before it builds the
     *  room's dock and layer) has nothing of the room, and its closing leaves the room alone. */
    @Test public void aSecondPlayerBesideTheRoomsIsNotInTheRoom() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        Context first = new ContextWrapper(app), second = new ContextWrapper(app);
        RoomPlayDemo.INSTANCE.start(first, countdownLaunch(app), null);
        assertNotNull(RoomPlayUi.INSTANCE.getState());
        assertTrue(RoomPlayDemo.INSTANCE.owns(first));
        RoomPlayDemo.INSTANCE.start(second, titlePage("tt0816692"), null); // made beside it, the room's state still up
        assertNotNull(RoomPlayUi.INSTANCE.getState());
        assertFalse("no dock, no room layer", RoomPlayDemo.INSTANCE.owns(second));
        assertTrue(RoomPlayDemo.INSTANCE.owns(first));
        RoomPlayDemo.INSTANCE.handOff(second); RoomPlayDemo.INSTANCE.stop(second); // and it can neither hand the room on nor end it
        assertNull(RoomPlayDemo.INSTANCE.getOpening());
        assertNotNull(RoomPlayUi.INSTANCE.getState());
        assertNull(RoomUi.INSTANCE.getState().getFinished());
        RoomPlayDemo.INSTANCE.stop(first);
        assertNull(RoomPlayUi.INSTANCE.getState());
        assertNotNull(RoomUi.INSTANCE.getState().getFinished());
    }

    /** Review SHOULD 3: the room's player hands its movie to a new player (the Sources list, Switch to 1080p), which copies
     *  its intent's extras: the room goes with it and the lobby is not at Movie Finished meanwhile. An exit still ends it. */
    @Test public void aHandOffKeepsTheRoom() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        Context first = new ContextWrapper(app), second = new ContextWrapper(app), third = new ContextWrapper(app);
        Intent started = countdownLaunch(app);
        RoomPlayDemo.INSTANCE.start(first, started, null);
        // To the Sources list: the first player is gone before the next one exists.
        RoomPlayDemo.INSTANCE.handOff(first); RoomPlayDemo.INSTANCE.stop(first);
        assertNull(RoomPlayUi.INSTANCE.getState());
        assertNull("the lobby is not at Movie Finished while you pick a source", RoomUi.INSTANCE.getState().getFinished());
        RoomPlayDemo.INSTANCE.start(app, titlePage("tt0816692"), null); // a title-page Play meanwhile is still ordinary
        assertNull(RoomPlayUi.INSTANCE.getState());
        RoomPlayDemo.INSTANCE.start(second, new Intent().putExtras(started).putExtra("pick", true), null);
        assertNotNull("the new player is in the room", RoomPlayUi.INSTANCE.getState());
        assertTrue(RoomPlayDemo.INSTANCE.owns(second));
        // Switch to 1080p: the new player is made before the old one is destroyed.
        RoomPlayDemo.INSTANCE.handOff(second);
        RoomPlayDemo.INSTANCE.start(third, new Intent().putExtras(started).putExtra("maxHeight", 1080), null);
        RoomPlayDemo.INSTANCE.stop(second);
        assertNotNull(RoomPlayUi.INSTANCE.getState());
        assertTrue(RoomPlayDemo.INSTANCE.owns(third));
        assertFalse(RoomPlayDemo.INSTANCE.owns(second));
        assertNull(RoomUi.INSTANCE.getState().getFinished());
        RoomPlayDemo.INSTANCE.stop(third); // Back: a normal exit
        assertNull(RoomPlayUi.INSTANCE.getState());
        assertNotNull("Movie Finished", RoomUi.INSTANCE.getState().getFinished());
        RoomPlayDemo.INSTANCE.start(app, new Intent().putExtras(started), null);
        assertNull("and nothing is left armed", RoomPlayUi.INSTANCE.getState());
        // Continue Alone, then a hand-off: the room was left, so the new player is ordinary.
        started = countdownLaunch(app);
        RoomPlayDemo.INSTANCE.start(first, started, null);
        RoomPlayDemo.INSTANCE.continueAlone();
        RoomPlayDemo.INSTANCE.handOff(first); RoomPlayDemo.INSTANCE.stop(first);
        assertNull(RoomPlayDemo.INSTANCE.getOpening());
    }

    @Test public void countdownEndStartsThePlayerForTheRoomsMovie() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RoomDemo.INSTANCE.enable(app);
        callInstanceMethod(RoomDemo.INSTANCE, "countdown");
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(9_900));
        assertEquals("still counting at 1", 1, RoomUi.INSTANCE.getState().getSeconds());
        assertNull("not yet", shadowOf(app).getNextStartedActivity());
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200));
        assertEquals("10 down to 0", 0, RoomUi.INSTANCE.getState().getSeconds());
        Intent started = shadowOf(app).getNextStartedActivity();
        assertNotNull("the countdown ends by opening the movie", started);
        assertEquals(PlayerActivity.class.getName(), started.getComponent().getClassName());
        assertEquals("tt0816692", started.getStringExtra("id"));
        assertEquals("Interstellar", started.getStringExtra("name"));
    }
}
