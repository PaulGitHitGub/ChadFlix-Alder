package dev.alder;

import android.app.Application;
import java.util.List;
import java.util.concurrent.FutureTask;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static android.view.KeyEvent.*;
import static dev.alder.RoomMoviePicker.Step.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomMoviePickerTest extends RoomActivityFixture {
    private RoomExit exit;
    private RoomMoviePicker picker;
    private FutureTask<Void> task;
    private Function1<? super List<Meta>, Unit> reply;

    private Meta movie(String id, String name, String year) throws Exception {
        return new Meta(new JSONObject().put("id", id).put("type", "movie").put("name", name)
            .put("releaseInfo", year).put("poster", "poster"), null);
    }

    private RoomMoviePicker.State view() { return exit.getState().getPicker(); }
    private void back() { press(KEYCODE_BACK, false); }

    private void open() {
        bind(1);
        exit = getRoom().getExit();
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"finished\",\"media\":80000,\"at\":0,\"until\":600000,\"cause\":\"finish\",\"actor\":1");
        assertEquals(1, stops);
        assertFalse(playing);
        exit.openPicker((query, done) -> {
            reply = done;
            return task = new FutureTask<>(() -> null);
        });
        picker = exit.getPicker();
        assertEquals(INPUT, view().getStep());
    }

    private void choose() throws Exception {
        open();
        picker.find("movie");
        reply.invoke(List.of(movie("tt1234567", "One", "1984"), movie("tt1234568", "Two", "1995")));
        assertEquals(RESULTS, view().getStep());
        assertEquals(0, view().getFocus());
        picker.select(view(), 1);
        assertEquals("Two", view().getMovie().getName());
        picker.sources(view());
    }

    private RoomMoviePicker.State prepare() {
        RoomMoviePicker.State opening = picker.prepare(view());
        picker.prepared(opening, 80000, value(8, 16), value(9, 32));
        assertEquals(CONFIRM, view().getStep());
        return view();
    }

    @SuppressWarnings("unchecked")
    @Test public void sharesSearchRankingAndFiltersMissingPostersNonMoviesAndFutureReleases() throws Exception {
        Meta match = movie("tt1234567", "Movie", "1992");
        Meta first = movie("tt1234568", "Movie Two", "2001");
        Meta series = new Meta(new JSONObject().put("id", "tt1234599").put("type", "series")
            .put("name", "Movie").put("poster", "poster"), null);
        Meta stub = new Meta(new JSONObject().put("id", match.getId()).put("type", "movie").put("name", "Movie"), null);
        List<Meta>[] answers = new List[]{List.of(first, stub, series, movie("tt1234569","Future","2999")),
            List.of(match, first, movie("local","Other","1981"))};
        assertEquals(List.of(match, first), RoomMoviePicker.Companion.results(answers, "Movie"));
        assertNull(RoomMoviePicker.Companion.results(new List[]{null}, "Movie"));
    }

    @Test public void emptyFailedRetryTimeoutAndCancelledSearchNeverReplaceTheNextQuery() {
        open();
        picker.find("one");
        reply.invoke(List.of());
        assertEquals(EMPTY, view().getStep());
        picker.find("two");
        reply.invoke(null);
        assertEquals(UNAVAILABLE, view().getStep());
        picker.find(view().getQuery());
        var old = reply;
        back();
        assertTrue(task.isCancelled());
        picker.find("three");
        old.invoke(List.of());
        assertEquals(SEARCHING, view().getStep());
        tick(15000);
        getLink().pong(3);
        tick(15000);
        assertTrue(task.isCancelled());
        assertEquals(UNAVAILABLE, view().getStep());
        reply.invoke(List.of());
        assertEquals(UNAVAILABLE, view().getStep());
        back();
        back();
        assertNull(view());
        assertTrue(exit.getState().getCanChooseMovie());
        assertTrue(sent("SET_TITLE").isEmpty());
    }

    @Test public void cancelDropsDraftOnceRestoresPosterAndIgnoresOldPreparation() throws Exception {
        choose();
        var opening = picker.prepare(view());
        back();
        assertEquals(2, stops);
        picker.prepared(opening, 80000, value(8, 16), value(9, 32));
        assertEquals(SOURCES, view().getStep());
        var confirmation = prepare();
        back();
        assertEquals(3, stops);
        picker.confirm(confirmation);
        back();
        assertEquals(MOVIE, view().getStep());
        back();
        assertEquals(RESULTS, view().getStep());
        assertEquals(1, view().getFocus());
        assertTrue(sent("SET_TITLE").isEmpty());
    }

    @Test public void prepareTimeoutAndStopCancelOnlyTheActiveSource() throws Exception {
        choose();
        var opening = picker.prepare(view());
        for (int i = 0; i < 4; i++) {
            tick(15000);
            getLink().pong(3);
        }
        assertEquals(FAILED, view().getStep());
        assertEquals(2, stops);
        picker.prepare(view());
        picker.prepared(opening, 80000, value(8, 16), value(9, 32));
        assertEquals(PREPARING, view().getStep());
        press(KEYCODE_MEDIA_STOP, true);
        assertEquals(3, stops);
        assertTrue(screen.isFinishing() && getJobs().isEmpty());
    }

    @Test public void retryAfterFailureThenRejectedRuntimeKeepsOriginalRoom() throws Exception {
        choose();
        picker.failed(picker.prepare(view()));
        assertEquals(FAILED, view().getStep());
        var confirmation = prepare();
        picker.confirm(confirmation);
        picker.confirm(confirmation);
        assertEquals(1, sent("SET_TITLE").size());
        assertEquals(SENDING, view().getStep());
        getLink().receive("ERROR", "\"reason\":\"tooLong\",\"id\":1,\"retryMs\":0");
        assertTrue(exit.getState().getTooLong());
        assertTrue(exit.getState().getCanChooseMovie());
        assertNull(view());
        assertEquals(1, getRoom().getLobby().getG());
        assertEquals(3, stops);
    }

    @Test public void unchangedSnapshotAfterMissingReplyReleasesTheDraft() throws Exception {
        choose();
        picker.confirm(prepare());
        tick(3000);
        assertEquals(1, sent("SNAPSHOT").size());
        getLink().receive("TITLE", "\"movie\":\"tt1234567\",\"g\":1,\"duration\":80000,\"salt\":\"" +
            value(6, 16) + "\",\"check\":\"" + value(7, 32) + "\"");
        getLink().receive("HOST", "\"member\":1,\"previous\":1,\"term\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":4,\"members\":[[1,\"Jo\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"finished\",\"media\":80000,\"at\":0,\"until\":600000,\"cause\":\"finish\",\"actor\":1");
        assertEquals(FAILED, view().getStep());
        assertEquals(2, stops);
        assertTrue(exit.getState().getFinished());
    }

    @Test public void matchingTitleKeepsPreparedDecoderUntilExitAndPreservesLeave() throws Exception {
        choose();
        picker.confirm(prepare());
        assertEquals("tt1234568", sent("SET_TITLE").get(0).getString("movie"));
        back();
        assertEquals(RoomExit.Layer.LEAVE, exit.getState().getLayer());
        getLink().receive("TITLE", "\"movie\":\"tt1234568\",\"g\":2,\"duration\":80000,\"salt\":\"" +
            value(8, 16) + "\",\"check\":\"" + value(9, 32) + "\"");
        getLink().receive("HOST", "\"member\":1,\"previous\":1,\"term\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":4,\"members\":[[1,\"Jo\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":4,\"mode\":\"lobby\",\"media\":0,\"at\":0,\"until\":610000,\"cause\":\"title\",\"actor\":1");
        assertEquals(RoomExit.Layer.LEAVE, exit.getState().getLayer());
        assertNull(view());
        assertEquals(1, stops);
        assertFalse(playing);
        back();
        assertEquals(RoomExit.Layer.BASE, exit.getState().getLayer());
        press(KEYCODE_MEDIA_STOP, true);
        assertEquals(2, stops);
        assertTrue(screen.isFinishing() && getJobs().isEmpty());
    }

    @Test public void hostLossDiscardsConfirmationAndStopWorksOffline() throws Exception {
        choose();
        var confirmation = prepare();
        getLink().lose();
        assertEquals(2, stops);
        assertEquals(RoomExit.Layer.RECONNECT, exit.getState().getLayer());
        picker.confirm(confirmation);
        assertTrue(sent("SET_TITLE").isEmpty());
        press(KEYCODE_MEDIA_STOP, true);
        assertTrue(screen.isFinishing() && getJobs().isEmpty());
        assertEquals(2, stops);
    }
}
