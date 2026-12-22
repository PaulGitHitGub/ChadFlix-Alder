package dev.alder;

import android.app.Application;
import android.graphics.Typeface;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.media3.ui.PlayerView;
import java.util.List;
import kotlin.Unit;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static android.view.KeyEvent.*;
import static dev.alder.RoomExit.Layer.*;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomExitTest extends RoomActivityFixture {
    private long rejectedId;
    @Override public void rejected(long id, String reason) {
        rejectedId = id;
        super.rejected(id, reason);
    }

    private RoomExit room() { return screen.attachRoom$app(getRoom()); }
    private RoomExit.State view() { return room().getState(); }
    private void back() { press(KEYCODE_BACK, true); }
    private void closed(String reason) { getLink().receive("CLOSED", "\"reason\":\"" + reason + "\""); }

    private void empty() {
        assertTrue(getLink().getStopped() && getJobs().isEmpty());
        assertNull(getRoom().getSnapshot());
        assertNull(getRoom().getLobby());
        assertNull(getRoom().getPlayback());
        assertNull(getRoom().getInvitation());
        assertNull(getRoom().getExit());
        assertNull(getField(getRoom(), "observer"));
    }

    @Test public void backUnwindsPeopleThenLeaveAndStayKeepFollowingTheFilm() {
        bind(1);
        room().people();
        room().member(1);
        assertEquals(PEOPLE, view().getLayer());
        room().member(2);
        room().askRemove();
        assertEquals(REMOVE, view().getLayer());
        back();
        assertEquals(MEMBER, view().getLayer());
        back();
        assertEquals(PEOPLE, view().getLayer());
        back();
        assertTrue(playing);
        back();
        assertEquals(LEAVE, view().getLayer());
        assertTrue(playing);
        runningFrom = now();
        assertTrue(view().getCanContinueAlone());
        press(KEYCODE_MEDIA_PLAY, false);
        tick(2000);
        assertTrue(playing);
        assertFalse(phases().contains("catching"));
        assertTrue(sent("PAUSE").isEmpty() && sent("PLAY").isEmpty() && seeks.isEmpty());
        back();
        assertEquals(BASE, view().getLayer());
        assertTrue(seeks.isEmpty());
        tick(500);
        assertTrue(playing);
    }

    @Test public void backClosesPlayerLayersBeforeAskingToLeave() {
        bind(1);
        setField(screen, "view", new PlayerView(screen));
        for (String field : List.of("controls", "menuLayer", "infoLayer"))
            setField(screen, field, new FrameLayout(screen));
        for (String field : List.of("audioButton", "chapterPill", "elapsed", "length", "endsAt"))
            setField(screen, field, new TextView(screen));
        setField(screen, "bar", new SeekBar(screen));
        setField(screen, "shown", true);
        for (String layer : List.of("menuOpen", "infoOpen", "chapterSnapMode")) {
            setField(screen, layer, true);
            back();
            assertFalse(layer, getField(screen, layer));
            assertTrue(getField(screen, "shown"));
            assertEquals(BASE, view().getLayer());
        }
        back();
        assertFalse(getField(screen, "shown"));
        FrameLayout skip = getField(screen, "skip");
        skip.setVisibility(FrameLayout.VISIBLE);
        back();
        assertEquals(FrameLayout.GONE, skip.getVisibility());
        assertTrue(playing && sent("SKIP").isEmpty() && seeks.isEmpty());
        assertEquals(BASE, view().getLayer());
        back();
        assertEquals(LEAVE, view().getLayer());
        assertTrue(playing);
    }

    @Test public void stayAfterRemotePauseDoesNotResumeThisDecoder() {
        bind(2);
        back();
        state(3, "paused", 2, 1);
        back();
        tick(1000);
        assertFalse(playing);
        assertEquals("paused", view().getLobby().getMode());
        assertTrue(sent("PLAY").isEmpty() && sent("PAUSE").isEmpty());
    }

    @Test public void lateOrConflictingClaimDoesNotThrowOrStealPlayback() {
        RoomPlayback current = bind(2);
        assertNull(screen.attachRoom$app(new RoomFixture().getRoom()));
        assertSame(current, getRoom().getPlayback());
        assertTrue(playing);
        screen.finish();
        assertNull(screen.attachRoom$app(getRoom()));
    }

    @Test public void alreadyClosedSessionCannotAttach() {
        online();
        closed("removed");
        assertNull(screen.attachRoom$app(getRoom()));
        assertNull(getRoom().getExit());
    }

    @Test public void badBindTimingCannotReplaceABindingOrRestartPlayback() {
        RoomPlayback current = bind(1);
        assertNull(screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE));
        assertSame(current, getRoom().getPlayback());
        screen.onPause();
        assertNull(screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE));
        screen.onStop();
        screen.onResume();
        assertNull(screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE));
        assertFalse(playing);
    }

    @Test public void subtitleLaterResetsCuesOnceAndKeepsPlayingWithinSteadyTolerance() {
        bind(2);
        callInstanceMethod(screen, "setSubtitleDelay", ClassParameter.from(long.class, 250L));
        assertEquals(List.of(0L), seeks);
        buffering = true;
        tick(300);
        buffering = false;
        runningFrom = now(); // The picture resumes 300 ms behind after the cue reset.
        getRoom().getPlayback().mediaChanged();
        tick(0);
        assertTrue(playing);
        tick(5000);
        assertTrue(playing);
        assertEquals(List.of(0L), seeks);
        assertTrue(sent("SEEK").isEmpty() && sent("PAUSE").isEmpty() && phases().isEmpty());
    }

    @Test public void backDropsScrubBeforeOfferingLeaveAndCountdownHostCancels() {
        bind(1);
        setField(screen, "scrubTo", 14000L);
        back();
        assertTrue(sent("SEEK").isEmpty());
        assertEquals(Long.valueOf(-1), getField(screen, "scrubTo"));
        assertEquals(BASE, view().getLayer());
        timeline(3, "running", "start", 0, 1, 1, 1, now()+4000, "watching", true);
        back();
        assertEquals(1, sent("CANCEL_START").size());
        assertFalse(view().getCanContinueAlone());
        timeline(4, "lobby", "cancelStart", 0, 1, 1, 0, 0, "fileReady", false);
        back();
        tick(4000);
        assertFalse(playing);
        assertEquals(BASE, view().getLayer());
    }

    @Test public void guestBackWithdrawsReadyBeforeCountdownAndNeverResumesOnStay() {
        online();
        timeline(2, "running", "start", 0, 2, 1, 2, now()+4000, "fileReady", true);
        screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE);
        back();
        assertEquals(1, sent("READY").size());
        assertFalse(sent("READY").get(0).optBoolean("value", true));
        assertTrue(view().getReadyAgain());
        assertTrue(sent("CANCEL_START").isEmpty());
        timeline(3, "lobby", "cancelStart", 0, 2, 1, 0, 0, "fileReady", false);
        assertTrue(view().getLobby().getUpdating());
        ack();
        back();
        tick(4000);
        assertFalse(playing);
        assertTrue(view().getLobby().getCanReady());
        assertFalse(view().getReadyAgain());
    }

    /** Back while the link is out asks Leave Room? on the room's screen (RoomAdapterTest). This bare player has none to
     *  ask on, so it leaves: no Back is swallowed any more (pass 13). */
    @Test public void reconnectBackWithNoRoomScreenToAskOnLeaves() {
        bind(2);
        getLink().lose();
        assertEquals(RECONNECT, view().getLayer());
        back();
        assertTrue(screen.isFinishing());
        empty();
    }

    @Test public void stopOfflineWinsOverAllPanelsAndIgnoresLateCallbacks() {
        RoomPlayback previous = bind(1);
        room().people();
        room().askLeave();
        getLink().lose();
        assertEquals(RECONNECT, view().getLayer());
        assertTrue(view().getCanContinueAlone());
        press(KEYCODE_MEDIA_STOP, true);
        assertTrue(screen.isFinishing());
        assertFalse(playing);
        getLink().getEvents().lost();
        previous.mediaChanged();
        previous.sync();
        tick(40000);
        assertEquals(1, getLinks().size());
        assertEquals(1, stops);
        assertTrue(sent("END").isEmpty());
        empty();
    }

    @Test public void continueAloneWhileReconnectingCancelsRetryAndKeepsPosition() {
        RoomPlayback old = bind(2);
        position = 17000;
        getLink().lose();
        assertFalse(playing);
        assertEquals(RECONNECT, view().getLayer());
        assertTrue(view().getCanContinueAlone());
        room().continueAlone(view());
        getLink().getEvents().lost();
        old.sync();
        tick(40000);
        assertTrue(playing && seeks.isEmpty());
        assertNull(getField(screen, "roomExit"));
        assertEquals(Long.valueOf(position), getField(screen, "lastPosition"));
        assertEquals(1, getLinks().size());
        empty();
    }

    @Test public void stopBeforePlayerPreparationClosesPendingOpen() {
        join();
        room();
        press(KEYCODE_MEDIA_STOP, false);
        assertTrue(screen.isFinishing());
        getLink().getEvents().upgraded();
        tick(20000);
        assertTrue(sent("ATTACH").isEmpty());
        empty();
    }

    @Test public void exitFromPeopleLeavesImmediatelyAndNeverEndsOrRecords() {
        bind(1);
        room().people();
        room().askLeave();
        back();
        assertEquals(PEOPLE, view().getLayer());
        room().askLeave();
        room().exit();
        assertFalse(playing);
        assertTrue(screen.isFinishing());
        assertTrue(sent("END").isEmpty());
        assertEquals(1, sent("LEAVE").size());
        assertNull(callInstanceMethod(screen, "record"));
        empty();
    }

    @Test public void aloneLeavesFirstAtExactPositionAndRestoresSoloProgressAndKeys() throws Exception {
        RoomPlayback old = bind(1);
        JSONObject item = Library.INSTANCE.newItem("tt1234567", "movie", "Movie", null);
        setField(screen, "item", item);
        position = 17000;
        assertNull(callInstanceMethod(screen, "record"));
        back();
        RoomExit exit = room();
        exit.continueAlone(view());
        assertTrue(playing);
        assertFalse(screen.isFinishing());
        assertNull(getField(screen, "roomExit"));
        assertEquals(1, sent("LEAVE").size());
        assertTrue(seeks.isEmpty() && stops == 0);
        assertEquals(Long.valueOf(position), getField(screen, "lastPosition"));
        old.sync();
        old.mediaChanged();
        exit.exit();
        tick(40000);
        assertTrue(playing);
        press(KEYCODE_MEDIA_PAUSE, false);
        assertFalse(playing);
        assertTrue(sent("PAUSE").isEmpty());
        position += 1000;
        var face = Typeface.DEFAULT;
        setField(screen, "loadingType", new LoadingType(screen, face, face, face, () -> 0f));
        screen.onPause();
        assertEquals(position, item.getJSONObject("state").getLong("timeOffset"));
        empty();
    }

    @Test public void onlyCurrentConfirmedHostCanEnd() {
        bind(1);
        room().askLeave();
        RoomExit.State old = view();
        back();
        room().confirmEnd(old);
        assertTrue(sent("END").isEmpty() && playing);
        room().askLeave();
        state(2, "running", 2, 2);
        room().confirmEnd(old);
        room().confirmEnd(view()); // Leave Room? stays open, but it can no longer end the room
        assertEquals(LEAVE, view().getLayer());
        assertTrue(sent("END").isEmpty() && playing);
        back();
        state(2, "running", 1, 3);
        room().askLeave();
        RoomExit exit = room();
        RoomExit.State confirm = view();
        exit.confirmEnd(confirm);
        exit.confirmEnd(confirm);
        assertEquals(1, sent("END").size());
        assertTrue(sent("LEAVE").isEmpty());
        assertFalse(playing || screen.isFinishing());
        assertEquals(ENDING, view().getLayer());
        assertNull(screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE));
        tick(1999);
        assertFalse(screen.isFinishing());
        closed("ended");
        assertEquals(List.of("ended"), getCloses());
        assertTrue(screen.isFinishing());
        empty();
    }

    private void endRoom() {
        bind(1);
        room().askLeave();
        room().confirmEnd(view());
    }

    @Test public void endWithoutServerConfirmationTimesOutAndNeverReconnects() {
        endRoom();
        tick(2000);
        closed("ended");
        assertEquals("timeout", view().getReason());
        assertEquals(List.of("timeout"), getCloses());
        assertFalse(playing);
        empty();
    }

    @Test public void endLinkFailureDoesNotClaimSuccess() {
        endRoom();
        getLink().lose();
        tick(30000);
        assertEquals("unavailable", view().getReason());
        assertEquals(1, getLinks().size());
        empty();
    }

    @Test public void backDuringEndNeverWaitsOrSendsLeave() {
        endRoom();
        back();
        assertTrue(screen.isFinishing());
        assertTrue(sent("LEAVE").isEmpty());
        empty();
    }

    @Test public void stopDuringEndNeverWaitsOrSendsLeave() {
        endRoom();
        press(KEYCODE_MEDIA_STOP, false);
        assertTrue(screen.isFinishing());
        assertFalse(playing);
        assertTrue(sent("LEAVE").isEmpty());
        empty();
    }

    @Test public void confirmRemoveBindsMemberAndHostTerm() throws Exception {
        bind(1);
        room().people();
        room().member(2);
        room().askRemove();
        RoomExit.State old = view();
        state(2, "running", 2, 2);
        assertNull(room().confirmRemove(old));
        assertTrue(sent("REMOVE").isEmpty());
        state(2, "running", 1, 3);
        room().people();
        room().member(2);
        room().askRemove();
        room().confirmRemove(view());
        assertEquals(2, sent("REMOVE").get(0).getInt("member"));
        assertEquals(3, sent("REMOVE").get(0).getInt("term"));
        assertEquals(PEOPLE, view().getLayer());
    }

    @Test public void removeRefusalCanBeMatchedToItsConfirmationAndLeavesSeatIntact() {
        bind(1);
        room().people();
        for (String reason : List.of("throttled", "busy")) {
            room().member(2);
            room().askRemove();
            Long id = room().confirmRemove(view());
            assertNotNull(id);
            assertEquals(PEOPLE, view().getLayer());
            int retry = reason.equals("busy") ? 0 : 10000;
            getLink().receive("ERROR", "\"id\":" + id + ",\"reason\":\"" + reason + "\",\"retryMs\":" + retry);
            assertEquals(id.longValue(), rejectedId);
            assertEquals(reason, getError());
            assertEquals(2, view().getLobby().getTotal());
            assertTrue(playing);
        }
    }

    @Test public void removedOverridesPromptAndCannotSwitchToSolo() {
        bind(2);
        back();
        RoomExit.State old = view();
        closed("removed");
        assertEquals("removed", view().getReason());
        assertFalse(view().getCanContinueAlone());
        room().continueAlone(old);
        assertFalse(playing);
        assertEquals(1, stops);
        empty();
        back();
        assertTrue(screen.isFinishing());
    }

    @Test public void closedChoiceUpdatesWhenBufferingEnds() {
        bind(2);
        var choices = new java.util.ArrayList<Boolean>();
        room().setChanged(s -> { choices.add(s.getCanContinueAlone()); return Unit.INSTANCE; });
        buffering = true;
        closed("ended");
        assertFalse(view().getCanContinueAlone());
        buffering = false;
        room().refresh(CLOSED, null);
        assertEquals(List.of(false, true), choices);
        assertTrue(view().getCanContinueAlone());
        room().continueAlone(view());
        assertTrue(playing);
    }

    @Test public void noSuccessorKeepsPlayableFileForTerminalChoice() {
        bind(2);
        closed("noSuccessor");
        assertFalse(playing);
        assertEquals("noSuccessor", view().getReason());
        assertTrue(view().getCanContinueAlone());
        room().continueAlone(view());
        assertTrue(playing);
        empty();
    }

    @Test public void hostEndedDismissesPeopleAndBackExitsWithoutRestart() {
        bind(2);
        room().people();
        closed("ended");
        assertFalse(playing);
        assertEquals(CLOSED, view().getLayer());
        assertTrue(view().getCanContinueAlone());
        back();
        assertTrue(screen.isFinishing());
        assertFalse(playing);
        empty();
    }

    @Test public void hardExpiryClosesEvenWhenNoServerCloseArrives() {
        join();
        getLink().grant();
        getLink().receive("WELCOME", "\"member\":1,\"resume\":\"" + value(5, 16) + "\",\"until\":3000,\"nextId\":1");
        getLink().view(1, 1);
        for (int i = 0; i < 5; i++) {
            if (i > 0) tick(150);
            getLink().pong(1);
        }
        state(2, "running", 2, 1);
        screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE);
        assertTrue(playing);
        tick(900);
        assertFalse(playing);
        assertEquals("expired", view().getReason());
        empty();
    }

    private void grace(boolean running) {
        getLink().receive("HOST", "\"member\":0,\"previous\":2,\"until\":" + (now() + 31000) + ",\"term\":1");
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":4,\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Pat\",\"reconnecting\",false,true]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":2,\"mode\":\"" + (running ? "running" : "paused") +
            "\",\"media\":0,\"at\":" + (now() + 1000) + ",\"until\":" + (running ? now() + 81000 : 0) +
            ",\"cause\":\"" + (running ? "play" : "pause") + "\",\"actor\":1");
    }

    @Test public void graceKeepsPlayingAndPromotionAtThirtyDoesNotSeek() {
        RoomPlayback transport = bind(2);
        runningFrom = now();
        grace(true);
        assertEquals(30, view().getHostSeconds());
        assertEquals(2, view().getPreviousHost());
        assertNull(transport.seek(4000, false));
        tick(15000);
        getLink().pong(2);
        tick(14000);
        assertEquals(1, view().getHostSeconds());
        assertTrue(playing);
        tick(1000);
        assertFalse(view().getHost());
        timeline(2, "running", "play", 0, 1, 2, 1, runningFrom + 1000, "watching", true);
        assertTrue(playing && view().getHost() && transport.getControls().getCanSeek());
        assertTrue(seeks.isEmpty());
    }

    @Test public void pausedThroughGraceAndHostReturnAtTwentyNine() {
        online();
        state(2, "paused", 2, 1);
        screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE);
        grace(false);
        tick(15000);
        getLink().pong(2);
        tick(14000);
        state(2, "paused", 2, 2);
        assertEquals(0, view().getHostSeconds());
        assertFalse(playing || view().getHost());
        assertTrue(seeks.isEmpty());
    }

    @Test public void briefOverlaySilencesHostAndCatchesUpOnSameBinding() {
        RoomPlayback current = bind(1);
        bufferedAhead = 50000; // what it missed is in its buffer, so it lands a second ahead at once
        screen.onPause();
        current.mediaChanged();
        tick(2000);
        assertFalse(playing);
        assertTrue(seeks.isEmpty());
        assertEquals(List.of("catching"), phases());
        assertTrue(view().getHost() && !getLink().getStopped());
        assertEquals(BASE, view().getLayer());
        screen.onResume();
        assertSame(current, getRoom().getPlayback());
        assertEquals(List.of(3000L), seeks);
        tick(1000);
        assertTrue(playing);
        screen.onPause();
        state(3, "paused", 1, 1);
        screen.onResume();
        tick(500);
        assertFalse(playing);
        assertTrue(sent("PAUSE").isEmpty() && sent("PLAY").isEmpty());
        assertEquals(1, getLinks().size());
    }

    @Test public void overlayPreservesGuestReadinessAndSilencesScheduledStart() {
        online();
        timeline(2, "running", "start", 0, 2, 1, 2, now()+4000, "fileReady", true);
        screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE);
        screen.onPause();
        tick(3500);
        assertTrue(view().getLobby().getYou().getReady());
        assertFalse(playing);
        assertTrue(seeks.isEmpty());
        assertEquals(List.of("catching"), phases());
        assertTrue(sent("READY").isEmpty() && !getLink().getStopped());
        screen.onResume();
        tick(1000);
        assertTrue(playing);
        assertEquals(1, getLinks().size());
    }

    @Test public void unreadableRecheckAfterReconnectKeepsVerifiedDecoder() {
        bind(2);
        assertTrue(playing);
        getLink().lose();
        tick(1200);
        getLink().grant();
        getLink().welcome(2);
        getLink().view(1, 2);
        state(2, "running", 2, 1);
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":4,\"members\":[[1,\"Jo\",\"joined\",false,true],[2,\"Pat\",\"watching\",true,true]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":2,\"mode\":\"running\",\"media\":0,\"at\":" + (now() + 1000) +
            ",\"until\":" + (now() + 81000) + ",\"cause\":\"play\",\"actor\":2");
        for (int i = 0; i < 5; i++) {
            if (i > 0) tick(150);
            getLink().pong(2);
        }
        Stream row = new Stream("[TB+] 1080p", "", "bad", java.util.Map.of(), 0, null, null, null);
        RoomIdentity.Copy previous = new RoomIdentity.Copy("tt1234567", row, new RoomTiming(80000, 23976),
            new byte[0], new byte[16], "", null, 0L);
        List<RoomIdentity.Copy> retained = new java.util.ArrayList<>();
        getRoom().matchGuest(getRoom().getSnapshot(), List.of(row), 0, previous, Runnable::run, copy -> {
            retained.add(copy);
            return Unit.INSTANCE;
        });
        tick(0);
        assertEquals(List.of(previous), retained);
        assertFalse(getRoom().getCheckFailed() || getRoom().getClosed());
        assertTrue(sent("LEAVE").isEmpty());
        assertEquals(0, stops);
    }

    @Test public void homeDropsAllJobsAndReturnNeedsFreshVerifiedBinding() {
        RoomPlayback old = bind(1);
        screen.onPause();
        screen.onStop();
        assertFalse(playing);
        assertTrue(getJobs().isEmpty() && getLink().getStopped());
        assertTrue(sent("LEAVE").isEmpty());
        tick(29000);
        screen.onResume();
        assertEquals(2, getLinks().size());
        assertEquals("RESUME", getLink().getRequest().optString("type"));
        getLink().grant();
        getLink().welcome(2);
        getLink().view(1, 2);
        timeline(3, "hold", "continue", 29000, 1, 2, 1, now()+1000, "catching", true);
        for (int i = 0; i < 5; i++) {
            if (i > 0) tick(150);
            getLink().pong(3);
        }
        old.sync();
        assertFalse(playing);
        assertTrue(view().getHost());
        screen.bindRoomPlayback$app(getRoom(), source("First"), c -> Unit.INSTANCE);
        tick(500);
        assertFalse(playing);
        assertEquals(List.of("buffered"), phases());
        timeline(4, "running", "continue", 29000, 1, 2, 0, now()+1500, "catching", true);
        tick(500);
        assertTrue(playing);
        screen.onDestroy();
        empty();
    }

    @Test public void tooLateAfterHomeNeverOpensANewSeat() {
        bind(1);
        screen.onPause();
        screen.onStop();
        tick(30000);
        screen.onResume();
        assertEquals("timeout", view().getReason());
        assertEquals(1, getLinks().size());
        empty();
    }

    private void finishMovie() {
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"finished\",\"media\":80000,\"at\":0,\"until\":600000,\"cause\":\"finish\",\"actor\":1");
    }

    private void nextMovie(int host) {
        getLink().receive("TITLE", "\"movie\":\"tt1234568\",\"g\":2,\"duration\":80000,\"fpsMilli\":25000");
        getLink().receive("HOST", "\"member\":" + host + ",\"previous\":" + host + ",\"term\":1,\"until\":0");
        String ready = "\"fileReady\",true,false]", joined = "\"joined\",false,false]";
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":5,\"members\":[[1,\"Jo\"," + (host == 1 ? ready : joined) +
            ",[2,\"Pat\"," + (host == 2 ? ready : joined) + "]");
        getLink().receive("STATE", "\"g\":2,\"rev\":4,\"mode\":\"lobby\",\"media\":0,\"at\":0,\"until\":610000,\"cause\":\"title\",\"actor\":" + host);
    }

    @Test public void noMatchReleasesTheGuestSeatBeforeTheLocalLeaveButton() {
        bind(2);
        finishMovie();
        nextMovie(2);
        RoomExit exit = room();
        getRoom().matchGuest(getRoom().getSnapshot(), List.of(), 0L, null, Runnable::run,
            copy -> { fail(); return Unit.INSTANCE; });
        tick(0);
        empty();
        assertEquals(CLOSED, exit.getState().getLayer());
        assertEquals("noMatch", exit.getState().getReason());
        assertFalse(exit.getState().getCanContinueAlone());
        assertEquals(1, sent("LEAVE").size());
        exit.back();
        assertTrue(screen.isFinishing());
        assertEquals(1, sent("LEAVE").size());
    }

    @Test public void guestWaitsForHostThenNeedsNewMatchAndConsent() {
        bind(2);
        finishMovie();
        assertTrue(view().getFinished());
        assertFalse(view().getCanChooseMovie());
        assertNull(room().chooseMovie(view(), "tt1234568", new RoomTiming(80000, 25000)));
        nextMovie(2);
        assertEquals(BASE, view().getLayer());
        assertEquals("joined", view().getLobby().getYou().getPhase());
        assertFalse(view().getLobby().getCanReady() || view().getLobby().getYou().getReady());
        assertFalse(playing);
        assertTrue(sent("READY").isEmpty() && sent("SET_TITLE").isEmpty());
    }

    @Test public void finishedReleasesDecoderAndNewTitleResetsConsentUnderLeave() {
        RoomPlayback old = bind(1);
        finishMovie();
        assertTrue(view().getCanChooseMovie());
        assertEquals(10, view().getFinishedMinutes());
        assertFalse(playing);
        assertEquals(1, stops);
        assertNull(getRoom().getPlayback());
        RoomExit.State picker = view();
        assertNull(room().chooseMovie(picker, "tt1234568", new RoomTiming(80000, 25000)));
        assertTrue(sent("SET_TITLE").isEmpty());
        assertTrue(view().getFinished());
        back();
        assertFalse(view().getCanContinueAlone());
        nextMovie(1);
        assertEquals(LEAVE, view().getLayer());
        back();
        assertEquals(BASE, view().getLayer());
        assertEquals(2, view().getLobby().getG());
        assertNull(room().chooseMovie(picker, "tt1234568", new RoomTiming(80000, 25000)));
        assertFalse(view().getFinished());
        old.sync();
        old.ended(false);
        assertTrue(sent("STATUS").isEmpty());
        assertEquals(0, getRoom().positionMs());
        assertFalse(playing);
    }
}
