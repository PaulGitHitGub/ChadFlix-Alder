package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.View;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.List;
import java.util.Map;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;

/** Real screen events, session, clock, lobby and playback. Only the network and media open are fixtures. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS-w960dp-h540dp-land-xhdpi")
public class RoomAdapterTest extends RoomActivityFixture {
    private final RoomUi ui = RoomUi.INSTANCE;
    private final Application app = RuntimeEnvironment.getApplication();
    private RoomAdapter adapter;
    private RoomSession session;
    private ActivityController<LobbyActivity> lobby;
    private Function1<? super RoomMovie, Unit> metadata;
    private Function1<? super RoomFile, Unit> complete;
    private int cancelled, released;
    private Stream openingRow;
    private final RoomMovie film = new RoomMovie("tt1234567", "Film", null, List.of(), null, "https://art.test/film");

    @Before public void setupAdapter() {
        Profiles.INSTANCE.add(app, "Jo", "fixture", Profiles.INSTANCE.getCOLORS()[0]);
        adapter = new RoomAdapter(app, listener -> {
            session = new RoomSession(this, events -> {
                Fake next = new Fake(events);
                getLinks().add(next);
                return next;
            }, listener, "https://fixture.invalid");
            return session;
        }, (movie, stream, room, view, player, info, done) -> {
            openingRow = stream;
            metadata = info;
            complete = done;
            return () -> cancelled++;
        });
        ui.setActions(adapter);
        ui.setAvailable(true);
        app.registerActivityLifecycleCallbacks(adapter);
    }

    @After public void clean() {
        if (mounted != null) mounted.pause().stop().destroy();
        if (session != null) session.leave();
        if (lobby != null) lobby.pause().stop().destroy();
        app.unregisterActivityLifecycleCallbacks(adapter);
        ui.setActions(null);
        ui.setAvailable(false);
        ui.setMovie(null);
        ui.show(null);
        ui.step(null);
        ui.pick(null);
        RoomPlayUi.INSTANCE.show(null);
        RoomPlayUi.INSTANCE.setActions(null);
        RoomFault.INSTANCE.remove(app);
    }

    private Stream openingRowAfterPlay() { return session.getPlayback() == null ? openingRow : null; }

    private RoomFile prepared() {
        ExoPlayer decoder = getField(screen, "player");
        return new RoomFile(film, source("First"), new Opened("", Map.of(), null, 8000,
            () -> { released++; return Unit.INSTANCE; }), decoder, new DialogueAudioProcessor(), null, true,
            new RoomTiming(80000, 23976), null);
    }

    private void handshake(boolean host) {
        getLink().setLevel(level);
        getLink().grant();
        getLink().welcome(1);
        getLink().view(1, 1);
        if (host) getLink().receive("INVITATION", "\"code\":\"0042\",\"until\":1000000");
        roster(host, host ? "fileReady" : "joined", host, 4);
        for (int i = 0; i < 5; i++) { if (i > 0) tick(150); getLink().pong(1); }
        assertSame(session.getLobby(), ui.getState().getRef());
        assertNull(ui.getStep());
        lobby = Robolectric.buildActivity(LobbyActivity.class).setup();
    }

    private void roster(boolean host, String phase, boolean ready, int seq) {
        getLink().receive("HOST", "\"member\":" + (host ? 1 : 2) + ",\"term\":1,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":" + seq + ",\"members\":[[1,\"Jo\",\"" + phase + "\"," +
            ready + ",false],[2,\"Jo\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":1,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"create\"");
    }

    private View button(String tag) { return lobby.get().getWindow().getDecorView().findViewWithTag(tag); }
    private void host() {
        ui.setMovie(film);
        adapter.useFile(source("First").getStream());
        assertEquals(RoomStep.CHECKING, ui.getStep());
        complete.invoke(prepared());
        assertEquals(RoomStep.CREATING, ui.getStep());
        handshake(true);
    }

    @Test public void hostCountdownTransfersOnePausedSourceAndStopLeavesImmediately() throws Exception {
        host();
        assertEquals("0042", ui.getState().getCode());
        assertEquals(2, ui.getState().getReadyCount());
        RoomState old = ui.getState();
        roster(true, "fileReady", true, 5);
        adapter.start(old);
        assertTrue(sent("START").isEmpty());
        button("start").performClick();
        assertEquals(5, sent("START").get(0).getInt("seq"));
        assertTrue(((RoomPill)button("start")).getOff());
        timeline(2, "running", "start", 0, 1, 1, 1, now()+4000, "fileReady", true);
        assertEquals(3, ui.getState().getSeconds());
        assertEquals("the lobby counts over its art", "COUNTING", phase());
        tick(2000);
        assertEquals(1, ui.getState().getSeconds());
        tick(1000);
        assertEquals("0 holds the player's first frame: no lobby words come back", "HANDOFF", phase());
        org.robolectric.shadows.ShadowActivity.IntentForResult opened = shadowOf(lobby.get()).getNextStartedActivityForResult();
        Intent intent = opened.intent;
        assertEquals(PlayerActivity.class.getName(), intent.getComponent().getClassName());
        assertNoWindowAnimation(opened);
        assertNull(intent.getStringExtra("sources"));
        assertEquals("the player opens on the lobby's art", "https://art.test/film", intent.getStringExtra("background"));
        screen.setIntent(intent);
        RoomFile file = adapter.take(screen);
        assertNotNull(file);
        assertNull(adapter.take(screen));
        adapter.bind(screen, file);
        assertSame(file.getSource(), ((List<?>)getField(screen, "sources")).get(0));
        assertNotNull(session.getPlayback());
        tick(500);
        assertTrue(playing);
        press(KeyEvent.KEYCODE_MEDIA_STOP, false);
        assertFalse(playing);
        assertTrue(session.getClosed());
        assertNull(ui.getState());
        assertTrue(getJobs().isEmpty());
    }

    /** Pass 14, report item 3: the host's picks in the room's player (Italian, then subtitles Off) go to the room once they settle, so a
     *  TV that joins or comes back mid-film starts in them, not in the film's start languages. One TRACKS for a run of picks. */
    @Test public void theHostsPicksMidFilmAreWhatALateTvStartsIn() throws Exception {
        level = 4;
        host();
        roster(true, "fileReady", true, 5);
        button("start").performClick();
        timeline(2, "running", "start", 0, 1, 1, 1, now()+4000, "fileReady", true);
        alive(3000);
        Intent intent = shadowOf(lobby.get()).getNextStartedActivity();
        screen.setIntent(intent);
        adapter.bind(screen, adapter.take(screen));
        alive(2000);
        callInstanceMethod(screen, "pickAudio", ClassParameter.from(androidx.media3.common.Tracks.Group.class,
            track(androidx.media3.common.MimeTypes.AUDIO_AAC, "it")), ClassParameter.from(String.class, "it"));
        alive(500);
        callInstanceMethod(screen, "pickSubtitle", ClassParameter.from(int.class, 0), ClassParameter.from(List.class, List.of()),
            ClassParameter.from(androidx.media3.common.Tracks.Group.class, null)); // Off
        alive(900);
        assertTrue("not while the host is still picking", sent("TRACKS").isEmpty());
        alive(200);
        assertEquals(1, sent("TRACKS").size());
        org.json.JSONObject tracks = sent("TRACKS").get(0);
        assertEquals("it", tracks.getString("audio"));
        assertEquals("subtitles off", "", tracks.getString("subs"));
        assertFalse(session.getClosed());
    }

    /** Pass 14, report item 4: the host's lobby and count showed the film's title-free backdrop and the guest's the add-on's art
     *  (the poster-like key art), and the guest's facts had no rating. Every TV shows the room's one picture ([RoomAdapter.roomArt]),
     *  under the lobby, the count and the player's first frame, and the rating its title lookup found. */
    @Test public void everyTvShowsTheRoomsOnePictureAndTheRating() {
        String kept = "https://image.tmdb.org/t/p/w1280/titlefree.jpg";
        java.util.Map<String, String> backdrops = org.robolectric.util.ReflectionHelpers.getStaticField(Tmdb.class, "backdrops");
        backdrops.put(film.getId(), kept);
        try {
            setting("audioLang", "fr");
            level = 3;
            adapter.join("0042");
            handshake(false);
            metadata.invoke(new RoomMovie(film.getId(), "Film", "PG-13", List.of("2021", "Science Fiction", "2h 35m"), null, "https://art.test/poster"));
            assertEquals("the room's picture, not the add-on's", kept, ui.getState().getArt());
            assertEquals("PG-13", ui.getState().getCert());
            complete.invoke(new RoomFile(film, source("First"), new Opened("", Map.of(), null, 8000, () -> Unit.INSTANCE),
                copy(List.of("fr"), List.of("de")), new DialogueAudioProcessor(), null, true, new RoomTiming(80000, 23976), null));
            roster(false, "fileReady", true, 5);
            filmStarts(2, "");
            Intent intent = shadowOf(lobby.get()).getNextStartedActivity();
            assertEquals("the player opens on the lobby's picture", kept, intent.getStringExtra("background"));
        } finally { backdrops.remove(film.getId()); }
    }

    @Test public void theHostsLobbyShowsTheKeptPictureToo() {
        String kept = "https://image.tmdb.org/t/p/w1280/titlefree.jpg";
        java.util.Map<String, String> backdrops = org.robolectric.util.ReflectionHelpers.getStaticField(Tmdb.class, "backdrops");
        backdrops.put(film.getId(), kept);
        try {
            host();
            assertEquals(kept, ui.getState().getArt());
            roster(true, "fileReady", true, 5);
            button("start").performClick();
            timeline(2, "running", "start", 0, 1, 1, 1, now()+4000, "fileReady", true);
            alive(3000);
            assertEquals(kept, shadowOf(lobby.get()).getNextStartedActivity().getStringExtra("background"));
        } finally { backdrops.remove(film.getId()); }
    }

    /** Review 14 (S1), through roomMetadata as a guest's check runs it: the add-on's art comes at once (pass 14 left a guest's
     *  lobby bare until TMDb answered), with the rating the session knows; a kept title-free backdrop is the art when there is
     *  one; and a title whose rating was asked and missed is not asked again (each reopen used to wait on it). */
    @Test public void roomMetadataGivesTheAddonsArtAtOnceThenTheKeptPicture() throws Exception {
        String id = film.getId(), addonArt = "https://addon.test/bg.jpg", kept = "https://image.tmdb.org/t/p/w1280/titlefree.jpg";
        Http.INSTANCE.setSaved(new java.io.File(app.getCacheDir(), "room_meta"));
        Map<String, List<Addon>> addons = getField(Stremio.INSTANCE, "addonsCache");
        org.json.JSONObject manifest = new org.json.JSONObject().put("id", "fixture.meta")
            .put("resources", new org.json.JSONArray().put("meta")).put("types", new org.json.JSONArray().put("movie"))
            .put("idPrefixes", new org.json.JSONArray().put("tt")).put("catalogs", new org.json.JSONArray());
        addons.put("metakey", List.of(new Addon(new org.json.JSONObject().put("transportUrl", "https://meta.test/manifest.json")
            .put("manifest", manifest))));
        Http.INSTANCE.keep("https://meta.test/meta/movie/" + id + ".json", null, new org.json.JSONObject().put("meta",
            new org.json.JSONObject().put("id", id).put("type", "movie").put("name", "Dune").put("background", addonArt)).toString());
        Map<String, String> certificates = org.robolectric.util.ReflectionHelpers.getStaticField(AddonKt.class, "imdbCertificateCache");
        java.util.Set<String> certAsked = org.robolectric.util.ReflectionHelpers.getStaticField(AddonKt.class, "imdbCertificateAsked");
        java.util.Map<String, String> backdrops = org.robolectric.util.ReflectionHelpers.getStaticField(Tmdb.class, "backdrops");
        java.util.Set<String> backdropAsked = org.robolectric.util.ReflectionHelpers.getStaticField(Tmdb.class, "backdropsAsked");
        backdropAsked.add(id); // TMDb's answer is still on its way: no picture of its own yet
        certificates.put(id, "PG-13");
        try {
            List<RoomMovie> posts = metadataPosts(id, 2);
            assertEquals("the add-on's art at once", addonArt, posts.get(0).getArt());
            assertEquals("PG-13", posts.get(0).getCert());
            assertEquals("no better picture: no change", addonArt, posts.get(1).getArt());
            backdrops.put(id, kept);
            posts = metadataPosts(id, 1);
            assertEquals("the kept picture", kept, posts.get(0).getArt());
            assertEquals("PG-13", posts.get(0).getCert());
            // A rating asked and missed this session: no rating, and no wait for IMDb.
            certificates.remove(id);
            certAsked.add(id);
            long began = System.currentTimeMillis();
            posts = metadataPosts(id, 2);
            assertNull(posts.get(1).getCert());
            assertTrue(System.currentTimeMillis() - began < 2000);
        } finally {
            backdrops.remove(id);
            backdropAsked.remove(id);
            certificates.remove(id);
            certAsked.remove(id);
            addons.remove("metakey");
        }
    }

    private List<RoomMovie> metadataPosts(String id, int count) throws InterruptedException {
        List<RoomMovie> posts = new java.util.ArrayList<>();
        RoomPreparationKt.roomMetadata(new android.os.Handler(android.os.Looper.getMainLooper()), "metakey", id, info -> {
            posts.add(info);
            return Unit.INSTANCE;
        });
        for (int i = 0; i < 250 && posts.size() < count; i++) {
            Thread.sleep(20);
            shadowOf(android.os.Looper.getMainLooper()).idle();
        }
        Thread.sleep(100);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(count, posts.size());
        return posts;
    }

    /** Review 14 (S1): the guest's lobby shows the add-on's art, swaps once to the room's picture when it is kept before the
     *  count, and from the count on keeps it: a picture kept mid-count changes neither the count nor the hand-off. */
    @Test public void theRoomsArtChangesOnceBeforeTheCountAndNeverAfter() {
        String first = "https://image.tmdb.org/t/p/w1280/titlefree.jpg", late = "https://image.tmdb.org/t/p/w1280/other.jpg";
        java.util.Map<String, String> backdrops = org.robolectric.util.ReflectionHelpers.getStaticField(Tmdb.class, "backdrops");
        try {
            setting("audioLang", "fr");
            level = 3;
            adapter.join("0042");
            handshake(false);
            metadata.invoke(new RoomMovie(film.getId(), "Film", "PG-13", List.of("2021"), null, "https://art.test/poster"));
            assertEquals("the add-on's art at once", "https://art.test/poster", ui.getState().getArt());
            backdrops.put(film.getId(), first);
            complete.invoke(new RoomFile(film, source("First"), new Opened("", Map.of(), null, 8000, () -> Unit.INSTANCE),
                copy(List.of("fr"), List.of("de")), new DialogueAudioProcessor(), null, true, new RoomTiming(80000, 23976), null));
            roster(false, "fileReady", true, 5);
            assertEquals("the room's picture, before the count", first, ui.getState().getArt());
            getLink().receive("HOST", "\"member\":2,\"term\":1,\"previous\":1,\"until\":0");
            getLink().receive("PEOPLE", "\"g\":1,\"seq\":6,\"members\":[[1,\"Jo\",\"fileReady\",true,true],[2,\"Jo\",\"fileReady\",true,true]]");
            getLink().receive("STATE", "\"g\":1,\"rev\":2,\"mode\":\"running\",\"cause\":\"start\",\"media\":0,\"actor\":2" +
                ",\"at\":" + (now() + 4000) + ",\"until\":" + (now() + 84000));
            tick(1000);
            backdrops.put(film.getId(), late); // kept mid-count
            getLink().receive("PEOPLE", "\"g\":1,\"seq\":7,\"members\":[[1,\"Jo\",\"fileReady\",true,true],[2,\"Jo\",\"fileReady\",true,true]]");
            assertEquals("the count keeps its picture", first, ui.getState().getArt());
            tick(3000);
            Intent intent = shadowOf(lobby.get()).getNextStartedActivity();
            assertEquals("so does the hand-off", first, intent.getStringExtra("background"));
        } finally { backdrops.remove(film.getId()); }
    }

    /** Countdown deviation 8 (owner): a film that never opens gives way to the lobby after 6 s, and the viewer stays in the room.
     *  The adapter's own give-up on the untaken hand-off used to leave the room at 5 s, before the lobby's net. One more try at
     *  opening the player follows on the next room update, and no more after that. */
    @Test public void aPlayerThatNeverOpensBringsTheLobbyBackAndStaysInTheRoom() {
        long at = handOffWithNoPlayer();
        assertEquals("the lobby is back", "LOBBY", phase());
        assertFalse(session.getClosed());
        assertNotNull(ui.getState());
        assertFalse(lobby.get().isFinishing());
        // The next room update tries once more; a further one does not.
        timeline(3, "running", "start", 0, 1, 1, 1, at, "fileReady", true);
        Intent again = shadowOf(lobby.get()).getNextStartedActivity();
        assertNotNull("one more try", again);
        assertEquals(PlayerActivity.class.getName(), again.getComponent().getClassName());
        assertNull(shadowOf(lobby.get()).getNextStartedActivity());
        alive(LobbyActivity.NO_PLAYER_MS); // the retry's own 6 s, with the lobby still up
        timeline(4, "running", "start", 0, 1, 1, 1, at, "fileReady", true);
        timeline(5, "running", "start", 0, 1, 1, 1, at, "fileReady", true);
        assertNull("no more tries", shadowOf(lobby.get()).getNextStartedActivity());
        assertFalse("still in the room", session.getClosed());
        assertNotNull(ui.getState());
        assertEquals("LOBBY", phase());
    }

    /** A slow player whose screen comes up after the net still takes the film, and the lobby goes as on any hand-off. */
    @Test public void aPlayerThatComesAfterTheNetStillTakesTheFilm() {
        handOffWithNoPlayer();
        assertEquals("LOBBY", phase());
        screen.setIntent(started);
        RoomFile file = adapter.take(screen);
        assertNotNull("the late player takes it", file);
        assertTrue("the lobby goes", lobby.get().isFinishing());
        assertFalse(session.getClosed());
    }

    private Intent started;

    /** Host, Start, 0: the player is started and never comes. The 6 s net, pinned: still held at 5.9 s, the lobby at 6.1 s. */
    private long handOffWithNoPlayer() {
        host();
        roster(true, "fileReady", true, 5);
        button("start").performClick();
        long at = now()+4000;
        timeline(2, "running", "start", 0, 1, 1, 1, at, "fileReady", true);
        alive(3000);
        assertEquals("HANDOFF", phase());
        started = shadowOf(lobby.get()).getNextStartedActivity();
        assertNotNull(started);
        alive(5900); // the adapter's clock: past the old 5 s leave
        assertFalse("still in the room past the old 5 s", session.getClosed());
        idle(5900); // the lobby's clock
        assertEquals("HANDOFF", phase());
        alive(200);
        idle(200);
        assertEquals("LOBBY", phase());
        assertFalse(session.getClosed());
        return at;
    }

    private static void idle(long ms) { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)); }

    /** [ms] on the room's clock with the link answering every heartbeat and command, so it stays up. */
    private void alive(long ms) {
        for (long t = 0; t < ms; t += 100) {
            tick(Math.min(100, ms - t));
            for (org.json.JSONObject m : new java.util.ArrayList<>(getLink().getSent())) {
                if (m.has("id") && !"SNAPSHOT".equals(m.optString("type")) && acked.add(m.optLong("id")))
                    getLink().receive("ACK", "\"id\":"+m.optLong("id")); // a command answered, as the room does
                if (!"PING".equals(m.optString("type")) || !pinged.add(m.optLong("a"))) continue;
                long a = m.optLong("a");
                getLink().receive("PONG", "\"a\":"+a+",\"b\":"+(a+1000)+",\"c\":"+(a+1000)+",\"rev\":"+m.optLong("rev"));
            }
        }
    }
    private final java.util.Set<Long> pinged = new java.util.HashSet<>(), acked = new java.util.HashSet<>();

    /** A new room starts where the room says, the beginning, even when the host's copy of the film sits at their own saved place
     *  (10:18, the A/B's Continue Watching point): the player opened for a room reads no resume point, and the room moves it. */
    @Test public void aNewRoomStartsAtTheBeginningNotTheSavedPlace() throws Exception {
        host();
        roster(true, "fileReady", true, 5);
        button("start").performClick();
        timeline(2, "running", "start", 0, 1, 1, 1, now()+4000, "fileReady", true);
        tick(3000);
        Intent intent = shadowOf(lobby.get()).getNextStartedActivity();
        assertEquals("no resume point asked", -1L, intent.getLongExtra("resumeAt", -1L));
        screen.setIntent(intent);
        RoomFile file = adapter.take(screen);
        position = 618_000; // the decoder where the viewer left it
        adapter.bind(screen, file);
        tick(1500);
        // The room moves the decoder to its own place, a little ahead of its half second in (the seek's lead), and holds it there.
        assertFalse("moved: " + seeks, seeks.isEmpty());
        assertTrue("from the beginning, not 10:18: " + position, position < 10_000);
        assertFalse("never at the saved place", seeks.contains(618_000L));
    }

    @Test public void joinPadAndGuestConsentKeepACheckedCopyUntilDeparture() throws Exception {
        ActivityController<JoinRoomActivity> join = Robolectric.buildActivity(JoinRoomActivity.class).setup();
        for (char d : "0042".toCharArray()) {
            int key = KeyEvent.KEYCODE_0 + d - '0';
            join.get().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key));
            join.get().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key));
        }
        join.get().getWindow().getDecorView().findViewWithTag("join").performClick();
        assertEquals(RoomStep.JOINING, ui.getStep());
        assertEquals("0042", getLink().getRequest().getString("code"));
        handshake(false);
        assertTrue(join.get().isFinishing());
        join.pause().stop().destroy();
        assertEquals("", ui.getState().getCode());
        assertTrue(ui.getState().getMatching());
        assertEquals("checking", phases().get(0));
        complete.invoke(prepared());
        assertEquals("fileReady", phases().get(1));
        assertTrue(sent("READY").isEmpty());
        roster(false, "fileReady", false, 5);
        assertFalse(ui.getState().getMatching());
        button("ready").performClick();
        button("ready").performClick();
        assertEquals(1, sent("READY").size());
        assertTrue(ui.getState().getUpdating());
        assertTrue(sent("READY").get(0).getBoolean("value"));
        getLink().receive("ACK", "\"id\":" + sent("READY").get(0).getLong("id"));
        roster(false, "fileReady", true, 6);
        button("ready").performClick();
        assertFalse(sent("READY").get(1).getBoolean("value"));
        getLink().lose();
        assertEquals(SeatStatus.RECONNECTING, ui.getState().getYou().getStatus());
        assertNull(ui.getState().getRef());
        assertEquals(0, released);
        adapter.leaveRoom();
        assertEquals(1, released);
        assertTrue(lobby.get().isFinishing());
    }

    @Test public void onlyServerRemovalChangesRosterAndCode() throws Exception {
        host();
        adapter.mute("2",true);
        assertTrue(ui.getState().getMuted().contains("2"));
        adapter.remove("2");
        assertEquals(2, sent("REMOVE").get(0).getLong("member"));
        assertEquals(2, ui.getState().getSeats().size());
        getLink().receive("INVITATION", "\"code\":\"1234\",\"until\":1000000");
        assertEquals("1234", ui.getState().getCode());
        adapter.endRoom();
        assertEquals(1, sent("END").size());
        assertTrue(sent("LEAVE").isEmpty());
        assertTrue(ui.getState().getUpdating());
        assertNull(ui.getState().getRef());
        getLink().receive("CLOSED", "\"reason\":\"ended\"");
        assertNull(ui.getState());
    }

    @Test public void stalePreparationAndThrottledJoinNeverOpenAnotherSocket() {
        ui.setMovie(film);
        adapter.useFile(source("First").getStream());
        adapter.cancelCreate();
        complete.invoke(prepared());
        assertEquals(1, cancelled);
        assertEquals(1, released);
        assertTrue(getLinks().isEmpty());
        adapter.join("0042");
        getLink().receive("ERROR", "\"reason\":\"throttled\",\"retryMs\":60000");
        assertEquals(RoomStep.TOO_MANY, ui.getStep());
        adapter.join("1234");
        assertEquals(1, getLinks().size());
    }

    @Test public void cancelStartIsBoundToTheSameCountdownAndTheRoomCanStartAgain() throws Exception {
        host();
        adapter.start(ui.getState());
        getLink().receive("ERROR", "\"id\":1,\"reason\":\"throttled\",\"retryMs\":800");
        assertFalse(ui.getState().getUpdating());
        button("start").performClick();
        assertEquals(2, sent("START").size());
        timeline(2, "running", "start", 0, 1, 1, 1, now()+4000, "fileReady", true);
        RoomState first = ui.getState();
        tick(1000);
        adapter.cancelStart(first);
        assertTrue(sent("CANCEL_START").isEmpty());
        adapter.cancelStart(ui.getState());
        adapter.cancelStart(ui.getState());
        assertEquals(1, sent("CANCEL_START").size());
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"lobby\",\"cause\":\"cancelStart\",\"media\":0,\"actor\":1,\"at\":0,\"until\":80000");
        assertTrue(ui.getState().getCancelled());
        assertEquals(0, ui.getState().getSeconds());
        assertEquals("the stopped start brings the lobby back", "LOBBY", phase());
    }

    private String phase() { return String.valueOf((Object) getField(lobby.get(), "phase")); }

    @Test public void checkedSourceFromAnEarlierTitleIsClosedWithoutConsentOrPlayback() {
        adapter.join("0042");
        handshake(false);
        Function1<? super RoomFile, Unit> earlier = complete;
        getLink().receive("TITLE", "\"movie\":\"tt1234568\",\"g\":2,\"duration\":90000,\"fpsMilli\":23976");
        assertNull(ui.getState().getRef());
        assertEquals(1, cancelled);
        getLink().receive("HOST", "\"member\":2,\"term\":1,\"previous\":2,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":5,\"members\":[[1,\"Jo\",\"joined\",false,false],[2,\"Jo\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":2,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":2,\"cause\":\"title\"");
        assertNotSame(earlier, complete);
        earlier.invoke(prepared());
        assertEquals(1, released);
        assertTrue(ui.getState().getMatching());
        assertEquals(List.of("checking","checking"), phases());
        assertNull(session.getPlayback());
        assertTrue(sent("READY").isEmpty());
    }

    @Test public void guestFailureRetryUsesFreshCheckAndRemovalReturnsToJoin() {
        adapter.join("0042");
        handshake(false);
        Function1<? super RoomFile, Unit> first = complete;
        first.invoke(null);
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertEquals(List.of("checking","loading"), phases());
        ShadowDialog.getLatestDialog().getCurrentFocus().performClick();
        assertNotSame(first, complete);
        complete.invoke(prepared());
        roster(false,"fileReady",false,5);
        assertFalse(ui.getState().getNoMatch());
        getLink().receive("CLOSED", "\"reason\":\"removed\"");
        assertNull(ui.getState());
        assertEquals(RoomStep.REMOVED, ui.getStep());
        Intent result = shadowOf(lobby.get()).getNextStartedActivity();
        assertEquals(JoinRoomActivity.class.getName(), result.getComponent().getClassName());
        ActivityController<JoinRoomActivity> returned = Robolectric.buildActivity(JoinRoomActivity.class, result).setup();
        assertEquals(RoomStep.REMOVED, ui.getStep());
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        returned.pause().stop().destroy();
        assertEquals(1,released);
    }

    // ---- The lobby's Audio & Subtitles is gone (owner 2026-12-18): a guest's film starts in the host's languages.

    private void setting(String key, String value) {
        app.getSharedPreferences("settings", 0).edit().putString(Settings.INSTANCE.profileKey(app, key), value).commit();
    }

    @Test public void theGuestsLobbyHasReadyAndLeaveRoomAndNoAudioAndSubtitles() {
        adapter.join("0042");
        handshake(false);
        complete.invoke(prepared());
        roster(false, "fileReady", false, 5);
        assertNotNull(button("ready"));
        assertNotNull(button("leave"));
        assertNull(button("audio"));
        assertEquals(2, ((android.view.ViewGroup) button("ready").getParent()).getChildCount());
        assertTrue("the paused copy's tracks are left alone", trackChoices.overrides.isEmpty() && trackChoices.disabledTrackTypes.isEmpty());
    }

    private RoomLanguages starts(String id) { return Settings.INSTANCE.startLanguages(app, id); }

    /** What the host's own player starts in: picked for the title before, else Settings. Off is "". Foreign Only is its own
     *  mode in the Settings language, whatever the audio's, and never off. */
    @Test public void theHostsStartLanguagesAreItsPlayersOwn() {
        setting("audioLang", "fr");
        setting("subLang", "de");
        assertEquals(new RoomLanguages("fr", "de", false), starts(film.getId()));
        setting("subPref", "off");
        assertEquals(new RoomLanguages("fr", "", false), starts(film.getId()));
        setting("subPref", "foreign");
        assertEquals(new RoomLanguages("fr", "de", true), starts(film.getId()));
        setting("subLang", "fr");
        assertEquals("the audio's own language: forced lines, not off", new RoomLanguages("fr", "fr", true), starts(film.getId()));
        Settings.INSTANCE.pickedInPlayer(app, film.getId(), "ja", null, null, null, null);
        assertEquals(new RoomLanguages("ja", "fr", true), starts(film.getId()));
        Settings.INSTANCE.pickedInPlayer(app, film.getId(), null, "pt-BR", null, null, null);
        assertEquals("picked for the title: full subtitles", new RoomLanguages("ja", "pt-BR", false), starts(film.getId()));
        Settings.INSTANCE.pickedInPlayer(app, film.getId(), null, "", null, null, null);
        assertEquals("Off picked for this title", new RoomLanguages("ja", "", false), starts(film.getId()));
        assertEquals("another title: Settings", new RoomLanguages("fr", "fr", true), starts("tt7654321"));
    }

    /** A track that names no language, picked for this film: the host's player shows it, so Start never says off. */
    @Test public void aSubtitlePickedWithNoLanguageIsNotSentAsOff() {
        setting("audioLang", "fr");
        setting("subLang", "de");
        setting("subPref", "off");
        Settings.INSTANCE.pickedInPlayer(app, film.getId(), null, null, film.getId(), "file:7", null);
        assertEquals(new RoomLanguages("fr", "de", false), starts(film.getId()));
        // Off picked earlier for the title, then the unnamed track: the same.
        Settings.INSTANCE.pickedInPlayer(app, "tt7654321", null, "", "tt7654321", "", null);
        assertEquals(new RoomLanguages("fr", "", false), starts("tt7654321"));
        Settings.INSTANCE.pickedInPlayer(app, "tt7654321", null, null, "tt7654321", "file:7", null);
        assertEquals(new RoomLanguages("fr", "de", false), starts("tt7654321"));
        setting("subPref", "foreign");
        assertEquals("the exact track plays in full", new RoomLanguages("fr", "de", false), starts("tt7654321"));
    }

    @Test public void theHostsStartCarriesItsLanguagesAndItsOwnPlayerKeepsItsOwn() throws Exception {
        level = 3;
        Settings.INSTANCE.pickedInPlayer(app, film.getId(), "ja", "", null, null, null);
        host();
        assertEquals(3, getLink().getSent().get(0).getInt("level"));
        roster(true, "fileReady", true, 5);
        button("start").performClick();
        assertEquals("ja", sent("START").get(0).getString("audio"));
        assertEquals("", sent("START").get(0).getString("subs"));
        filmStarts(1, ",\"audio\":\"ja\",\"subs\":\"\"");
        assertNotNull(session.getSnapshot().getLanguages());
        assertNull("the host follows nobody", adapter.hostLanguages());
    }

    @Test public void anOlderServiceGetsAPlainStart() throws Exception {
        Settings.INSTANCE.pickedInPlayer(app, film.getId(), "ja", "", null, null, null);
        host(); // the fixture's service is level 2
        assertFalse(getLink().getSent().get(0).has("level"));
        roster(true, "fileReady", true, 5);
        button("start").performClick();
        assertEquals(1, sent("START").size());
        assertFalse(sent("START").get(0).has("audio") || sent("START").get(0).has("subs"));
    }

    private int level = 2;
    private ExoPlayer real;
    private ActivityController<PlayerActivity> watching;

    @After public void closeGuestPlayer() {
        if (watching != null) watching.destroy();
        if (real != null) real.release();
    }

    /** A track as a file names it: its language tag ("jpn", "es-419", "und"), then "forced" for the forced flag or else its
     *  label ("SDH", "Signs (Forced)"). The whole of [named] is the track's id, which the tests tell the picked track by. */
    private static androidx.media3.common.Tracks.Group track(String mime, String named) {
        String[] parts = named.split(" ", 2);
        androidx.media3.common.Format.Builder format = new androidx.media3.common.Format.Builder().setId(named)
            .setSampleMimeType(mime).setLanguage(parts[0]);
        if (parts.length > 1 && parts[1].equals("forced")) format.setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_FORCED);
        else if (parts.length > 1) format.setLabel(parts[1]);
        return new androidx.media3.common.Tracks.Group(new androidx.media3.common.TrackGroup(format.build()), false,
            new int[]{androidx.media3.common.C.FORMAT_HANDLED}, new boolean[]{false});
    }

    private androidx.media3.common.Tracks copyTracks;
    private final List<androidx.media3.common.Player.Listener> copyListeners = new java.util.ArrayList<>();

    private final List<Long> copySeeks = new java.util.ArrayList<>();

    /** A guest's own paused copy: a real decoder but for what a file would give it, its length and these tracks. */
    private ExoPlayer copy(List<String> audio, List<String> subtitles) {
        real = new ExoPlayer.Builder(app).build();
        List<androidx.media3.common.Tracks.Group> groups = new java.util.ArrayList<>();
        for (String named : audio) groups.add(track(androidx.media3.common.MimeTypes.AUDIO_AAC, named));
        for (String named : subtitles) groups.add(track(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP, named));
        androidx.media3.common.Tracks tracks = copyTracks = new androidx.media3.common.Tracks(groups);
        return (ExoPlayer) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ExoPlayer.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getCurrentTracks": return tracks;
                    case "getDuration": return 80000L;
                    case "getPlaybackState": return androidx.media3.common.Player.STATE_READY;
                    case "isCurrentMediaItemSeekable": return true;
                    case "isCurrentMediaItemLive": return false;
                    case "addListener": copyListeners.add((androidx.media3.common.Player.Listener) args[0]); break;
                    case "removeListener": copyListeners.remove(args[0]); break;
                    case "seekTo": copySeeks.add((Long) args[args.length - 1]); break;
                }
                try { return method.invoke(real, args); }
                catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
            });
    }

    /** The id ([track]) of the track the player chose of this type; null with the type switched off or nothing chosen. */
    private String chosen(int type) {
        androidx.media3.common.TrackSelectionParameters choices = real.getTrackSelectionParameters();
        if (choices.disabledTrackTypes.contains(type)) return null;
        for (androidx.media3.common.TrackSelectionOverride override : choices.overrides.values())
            if (override.getType() == type) return override.mediaTrackGroup.getFormat(0).id;
        return null;
    }

    /**
     * The real pick: the copy's tracks reach every listener of the guest's player, as a file's do, so the player's own
     * choice of audio and subtitle track runs on them. [audioTrack] and [subtitleTrack] are the ids ([track]) it must land on;
     * a null [subtitleTrack] is no subtitles showing.
     */
    private PlayerActivity assertPlays(String languages, List<String> audio, List<String> subtitles, String audioTrack, String subtitleTrack) {
        PlayerActivity player = guestStarts(languages, audio, subtitles);
        for (androidx.media3.common.Player.Listener listener : new java.util.ArrayList<>(copyListeners)) listener.onTracksChanged(copyTracks);
        assertEquals(audioTrack, chosen(androidx.media3.common.C.TRACK_TYPE_AUDIO));
        assertEquals(subtitleTrack, chosen(androidx.media3.common.C.TRACK_TYPE_TEXT));
        return player;
    }

    /** The lobby has gone back to the film's key frame already ([leaveLobbySurface]): the player screen does not seek for it. */
    @Test public void theFilmFromTheLobbyIsNotSeekedOnTheHandOver() {
        guestStarts("", List.of("fr"), List.of());
        watching.start().resume();
        assertNotNull(session.getPlayback());
        watching.pause().resume();
        tick(2000);
        assertFalse("the lobby's own seek is not repeated: " + copySeeks, copySeeks.contains(1L));
    }

    /** The countdown runs out on a start by [host]; [languages] is what the service adds to STATE for a TV that takes it. */
    private void filmStarts(int host, String languages) {
        getLink().receive("HOST", "\"member\":" + host + ",\"term\":1,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":6,\"members\":[[1,\"Jo\",\"fileReady\",true,true],[2,\"Jo\",\"fileReady\",true,true]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":2,\"mode\":\"running\",\"cause\":\"start\",\"media\":0,\"actor\":" + host +
            ",\"at\":" + (now() + 4000) + ",\"until\":" + (now() + 84000) + languages);
        tick(4000);
    }

    /** A guest whose Settings say French audio and German subtitles, with a copy holding these tracks, as the room's film starts. */
    private PlayerActivity guestStarts(String languages, List<String> audio, List<String> subtitles) {
        setting("audioLang", "fr");
        setting("subLang", "de");
        level = 3;
        adapter.join("0042");
        handshake(false);
        complete.invoke(new RoomFile(film, source("First"), new Opened("", Map.of(), null, 8000, () -> Unit.INSTANCE),
            copy(audio, subtitles), new DialogueAudioProcessor(), null, true, new RoomTiming(80000, 23976), null));
        roster(false, "fileReady", true, 5);
        filmStarts(2, languages);
        org.robolectric.shadows.ShadowActivity.IntentForResult opened = shadowOf(lobby.get()).getNextStartedActivityForResult();
        Intent intent = opened.intent;
        assertEquals(PlayerActivity.class.getName(), intent.getComponent().getClassName());
        assertNoWindowAnimation(opened);
        watching = Robolectric.buildActivity(PlayerActivity.class, intent).create();
        assertFalse("the room's player is up", watching.get().isFinishing());
        return watching.get();
    }

    /** Pass 14, report item 2: the lobby's held picture went to black (the player's window style dims the screen behind it, then
     *  fades the player up), then the player's art came back for a few frames and went. The hand-off is two equal pictures:
     *  no window animation, ActivityOptions' custom animation with no enter or exit animation. */
    private static void assertNoWindowAnimation(org.robolectric.shadows.ShadowActivity.IntentForResult opened) {
        assertNotNull("the player is started with its own options", opened.options);
        assertEquals("a custom window animation", 1 /* ActivityOptions.ANIM_CUSTOM */, opened.options.getInt("android:activity.animType"));
        assertEquals("no enter animation", 0, opened.options.getInt("android:activity.animEnterRes", -1));
        assertEquals("no exit animation", 0, opened.options.getInt("android:activity.animExitRes", -1));
    }

    /** Pass 14, report item 2: the room's player opens on the lobby's picture (its art under the loading shade) and keeps it until the
     *  film's first frame is on screen, as any start does. It used to start fading the art in onCreate, so the art was gone by
     *  the time the window showed and the paused black frame was left. */
    @Test public void theRoomsPlayerHoldsTheLobbysPictureUntilTheFilmsFirstFrame() {
        PlayerActivity player = guestStarts(JA_ES, List.of("jpn", "en"), List.of("spa"));
        watching.start().resume().visible(); // on screen: a view's animations run only once it is attached
        assertEquals("the lobby's art", "https://art.test/film", player.getIntent().getStringExtra("background"));
        View art = getField(player, "backdropArt"), shade = getField(player, "backdropShade");
        idle(1500); // far past the 300 ms fade that used to start in onCreate
        assertEquals(View.VISIBLE, art.getVisibility());
        assertEquals(1f, art.getAlpha(), 0f);
        assertEquals(View.VISIBLE, shade.getVisibility());
        assertEquals("the loading shade, as the lobby's last second", 1f, shade.getAlpha(), 0f);
        for (androidx.media3.common.Player.Listener listener : new java.util.ArrayList<>(copyListeners)) listener.onRenderedFirstFrame();
        idle(400); // the player's own fade from the art (instant on this rig)
        assertEquals(View.GONE, art.getVisibility());
        assertEquals(View.GONE, shade.getVisibility());
    }

    /** Review 14 (M2): the film's first frame went to the lobby's surface before the player had one. If Media3 never reports
     *  it again, the art still goes: as soon as the film plays, or 3 s after it is set running (re-check 14: not 3 s after
     *  the hand-off, which bared a late TV's black player while it caught up). */
    @Test public void theRoomsPlayerArtGoes3sAfterTheFilmRunsWithNoFirstFrame() {
        PlayerActivity player = guestStarts(JA_ES, List.of("jpn", "en"), List.of("spa"));
        watching.start().resume().visible();
        View art = getField(player, "backdropArt"), shade = getField(player, "backdropShade");
        // The room plays on from the frame this copy holds, half a second from now.
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"running\",\"cause\":\"play\",\"media\":" + real.getCurrentPosition() +
            ",\"actor\":2,\"at\":" + (now() + 500) + ",\"until\":" + (now() + 80500));
        alive(600);
        assertTrue("running", real.getPlayWhenReady());
        idle(2700);
        assertEquals(View.VISIBLE, art.getVisibility());
        idle(400);
        assertEquals(View.GONE, art.getVisibility());
        assertEquals(View.GONE, shade.getVisibility());
    }

    /** Re-check 14 (S1): a TV the room is not running yet (here it holds 6 s for the others' landing, as it does for a late TV
     *  catching up) shows a player that is black until its first frame: the art stays until the film plays. It used to go
     *  3 s after the hand-off. */
    @Test public void aLateGuestCatchingUpKeepsTheArtUntilItPlays() {
        PlayerActivity player = guestStarts(JA_ES, List.of("jpn", "en"), List.of("spa"));
        watching.start().resume().visible();
        View art = getField(player, "backdropArt");
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"hold\",\"cause\":\"seek\",\"media\":" + real.getCurrentPosition() + ",\"actor\":2,\"at\":" +
            now() + ",\"until\":" + (now() + 15000));
        StringBuilder seen = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            alive(500); // the room's clock
            idle(500); // the player's
            seen.append(real.getPlayWhenReady() ? "P" : "-").append(art.getVisibility() == View.VISIBLE ? "V" : "g")
                .append(session.getPlayback() != null ? "b " : "u ");
        }
        assertEquals("held 6 s, bound, the art up", "-Vb -Vb -Vb -Vb -Vb -Vb -Vb -Vb -Vb -Vb -Vb -Vb ", seen.toString());
        // The room runs: the art's 3 s count from now (it used to have run out during the hold, and the art then stayed).
        getLink().receive("STATE", "\"g\":1,\"rev\":4,\"mode\":\"running\",\"cause\":\"continue\",\"media\":" + real.getCurrentPosition() +
            ",\"actor\":2,\"at\":" + (now() + 500) + ",\"until\":" + (now() + 80500));
        alive(600);
        assertTrue("running", real.getPlayWhenReady());
        idle(2700);
        assertEquals(View.VISIBLE, art.getVisibility());
        idle(400);
        assertEquals(View.GONE, art.getVisibility());
    }

    @Test public void theRoomsPlayerArtGoesWhenTheFilmPlays() {
        PlayerActivity player = guestStarts(JA_ES, List.of("jpn", "en"), List.of("spa"));
        watching.start().resume().visible();
        View art = getField(player, "backdropArt");
        idle(500);
        assertEquals(View.VISIBLE, art.getVisibility());
        for (androidx.media3.common.Player.Listener listener : new java.util.ArrayList<>(copyListeners)) listener.onIsPlayingChanged(true);
        idle(400);
        assertEquals(View.GONE, art.getVisibility());
    }

    private void assertStartsIn(String audio, String subtitles, PlayerActivity player) {
        androidx.media3.common.TrackSelectionParameters choices = real.getTrackSelectionParameters();
        assertEquals(List.of(audio), choices.preferredAudioLanguages);
        assertEquals(audio, getField(player, "wantAudio"));
        boolean subsOn = getField(player, "subsOn");
        assertEquals(!subtitles.isEmpty(), subsOn);
        assertEquals(subtitles.isEmpty(), choices.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_TEXT));
        if (!subtitles.isEmpty()) {
            assertEquals(List.of(subtitles), choices.preferredTextLanguages);
            assertEquals(subtitles, getField(player, "wantSub"));
        }
    }

    private static final String JA_ES = ",\"audio\":\"ja\",\"subs\":\"es\"", JA_OFF = ",\"audio\":\"ja\",\"subs\":\"\"";

    @Test public void aGuestsFilmStartsInTheHostsAudioAndSubtitleLanguages() {
        // The copy has the host's Japanese and Spanish, and neither of the guest's own French and German.
        PlayerActivity player = guestStarts(JA_ES, List.of("jpn", "en"), List.of("spa"));
        assertEquals(new RoomLanguages("ja", "es", false), adapter.hostLanguages());
        assertStartsIn("ja", "es", player);
        assertFalse("what plays is there: no Your Preferred Track Isn't Available", trackMissing());
    }

    @Test public void theHostsSubtitlesOffIsCarriedToAGuestWhoHasThemOn() {
        assertStartsIn("ja", "", guestStarts(JA_OFF, List.of("fr", "ja"), List.of("de", "es")));
        assertFalse(trackMissing());
    }

    @Test public void aCopyWithoutTheHostsLanguagesStartsInTheGuestsOwn() {
        PlayerActivity player = guestStarts(JA_ES, List.of("fr", "en"), List.of("de", "en"));
        assertStartsIn("fr", "de", player);
        assertFalse("its own are there", trackMissing());
    }

    @Test public void eachLanguageFallsBackByItself() {
        // The host's Japanese is in this copy, their Spanish subtitles are not: Japanese with the guest's own German.
        assertStartsIn("ja", "de", guestStarts(JA_ES, List.of("fr", "ja"), List.of("de", "en")));
    }

    @Test public void aCopyWithNeitherTheHostsNorTheGuestsLanguagesSaysATrackIsMissing() {
        PlayerActivity player = guestStarts(JA_ES, List.of("en"), List.of("en"));
        assertStartsIn("fr", "de", player);
        assertTrue(trackMissing());
    }

    @Test public void anOlderHostOrServiceLeavesTheGuestItsOwnLanguages() {
        PlayerActivity player = guestStarts("", List.of("fr", "ja"), List.of("de", "es"));
        assertNull(adapter.hostLanguages());
        assertStartsIn("fr", "de", player);
    }

    /** After the start the player's own Audio & Subtitles changes this TV alone: nothing goes to the room, and the room's later
     *  states (they still carry the languages the film started in) change nothing here. */
    @Test public void aChangeInThePlayersMenuStaysOnThisTvAndTheRoomNeverUndoesIt() {
        PlayerActivity player = guestStarts(JA_ES, List.of("fr", "ja"), List.of("de", "es"));
        assertStartsIn("ja", "es", player);
        int frames = getLink().getSent().size();
        callInstanceMethod(player, "pickSubtitle", ClassParameter.from(int.class, 0), ClassParameter.from(List.class, List.of()),
            ClassParameter.from(androidx.media3.common.Tracks.Group.class, null)); // Off, in the menu
        callInstanceMethod(player, "pickAudio", ClassParameter.from(androidx.media3.common.Tracks.Group.class,
            track(androidx.media3.common.MimeTypes.AUDIO_AAC, "fr")), ClassParameter.from(String.class, "fr"));
        assertTrue(real.getTrackSelectionParameters().disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_TEXT));
        assertEquals("fr", getField(player, "wantAudio"));
        assertEquals("nothing sent to the room", frames, getLink().getSent().size());
        // The host pauses: the state still says ja and es.
        getLink().receive("STATE", "\"g\":1,\"rev\":3,\"mode\":\"paused\",\"cause\":\"pause\",\"media\":2000,\"actor\":2,\"at\":" + now() + ",\"until\":0" + JA_ES);
        assertEquals(new RoomLanguages("ja", "es", false), adapter.hostLanguages());
        assertTrue(real.getTrackSelectionParameters().disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_TEXT));
        assertEquals("fr", getField(player, "wantAudio"));
        assertEquals(1, real.getTrackSelectionParameters().overrides.size());
        assertFalse(session.getClosed());
    }

    // ---- The player's own pick, on tracks named as files name them (review S3). The guest's Settings: French, German, On.

    private static final String JA_EN = ",\"audio\":\"ja\",\"subs\":\"en\"", EN_FOREIGN = ",\"audio\":\"en\",\"subs\":\"en:foreign\"";

    @Test public void theGuestsPlayerPicksTheTracksInTheHostsLanguages() {
        assertPlays(JA_ES, List.of("fre", "jpn", "eng"), List.of("ger", "spa", "eng"), "jpn", "spa");
    }

    @Test public void aRegionalTrackIsTheHostsLanguage() {
        assertPlays(JA_ES, List.of("fr", "ja-JP"), List.of("de", "es-419"), "ja-JP", "es-419");
    }

    @Test public void portugalsTrackFollowsAHostInBrazilian() {
        assertPlays(",\"audio\":\"pt-BR\",\"subs\":\"pt-BR\"", List.of("fre", "por"), List.of("ger", "por"), "por", "por");
    }

    @Test public void aTrackThatNamesNoLanguageIsNotTheHosts() {
        assertPlays(JA_ES, List.of("und", "fre"), List.of("und", "ger"), "fre", "ger");
    }

    @Test public void aForcedTrackAloneIsNotTheHostsFullSubtitles() {
        // The host has English subtitles on. This copy's only English track is the forced one: the guest's own German, in full.
        assertPlays(JA_EN, List.of("jpn"), List.of("eng forced", "ger"), "jpn", "ger");
    }

    @Test public void aTrackLabelledForcedAloneIsNotTheHostsFullSubtitlesEither() {
        assertPlays(JA_EN, List.of("jpn"), List.of("eng Signs & Songs (Forced)", "ger"), "jpn", "ger");
    }

    @Test public void aForcedTrackAloneWithoutTheGuestsOwnSaysATrackIsMissing() {
        assertPlays(JA_EN, List.of("jpn"), List.of("eng forced"), "jpn", null);
        assertTrue(trackMissing());
    }

    @Test public void theHostsFullSubtitlesAreTheFullTrackNotTheForcedOne() {
        assertPlays(JA_EN, List.of("jpn"), List.of("eng forced", "eng", "ger"), "jpn", "eng");
    }

    @Test public void anSdhTrackIsTheHostsLanguage() {
        PlayerActivity player = assertPlays(JA_EN, List.of("jpn"), List.of("ger", "eng SDH"), "jpn", "eng SDH");
        assertStartsIn("ja", "en", player);
        assertFalse(trackMissing());
    }

    // ---- The host's Foreign Only is its own mode (review S1): this TV applies it to its own audio, in the host's language.

    @Test public void theHostsForeignOnlyShowsItsForcedLinesNotOff() {
        PlayerActivity player = assertPlays(EN_FOREIGN, List.of("fre", "eng"), List.of("ger", "eng", "eng forced"), "eng", "eng forced");
        assertEquals(new RoomLanguages("en", "en", true), adapter.hostLanguages());
        assertStartsIn("en", "en", player);
    }

    @Test public void theHostsForeignOnlyTakesAForcedTrackAlone() {
        assertPlays(EN_FOREIGN, List.of("eng"), List.of("ger", "eng forced"), "eng", "eng forced");
        assertFalse(trackMissing());
    }

    @Test public void theHostsForeignOnlyWithNoForcedTrackShowsNothingAsOnTheHostsTv() {
        assertPlays(EN_FOREIGN, List.of("eng"), List.of("ger", "eng"), "eng", null);
    }

    @Test public void theHostsForeignOnlyShowsTheFullLinesWhenThisTvsAudioIsAnotherLanguage() {
        // No English audio in this copy: the guest's own French plays, so English subtitles show in full.
        assertPlays(EN_FOREIGN, List.of("fre"), List.of("ger", "eng forced", "eng"), "fre", "eng");
    }

    @Test public void theHostsForeignOnlyFallsBackToTheGuestsOwnSetting() {
        // No English subtitles at all: the guest's own German, On.
        assertStartsIn("en", "de", assertPlays(EN_FOREIGN, List.of("eng"), List.of("ger", "ger forced"), "eng", "ger"));
    }

    @Test public void theHostsFullSubtitlesStandOverTheGuestsOwnForeignOnly() {
        setting("subPref", "foreign");
        assertPlays(",\"audio\":\"de\",\"subs\":\"de\"", List.of("fre", "ger"), List.of("ger forced", "ger"), "ger", "ger");
    }

    @Test public void theGuestsOwnForeignOnlyStandsWhereTheCopyLacksTheHostsSubtitles() {
        setting("subPref", "foreign");
        // The host's Spanish isn't here. The guest's own: Foreign Only in German, and German is what plays, so the forced lines.
        assertPlays(",\"audio\":\"de\",\"subs\":\"es\"", List.of("fre", "ger"), List.of("ger", "ger forced"), "ger", "ger forced");
    }

    @Test public void theHostsSubtitlesOffShowNoneWhateverTheCopyHas() {
        assertPlays(JA_OFF, List.of("fre", "jpn"), List.of("ger", "eng forced", "jpn"), "jpn", null);
    }

    private boolean trackMissing() {
        RoomPlay play = RoomPlayUi.INSTANCE.getState();
        return play != null && play.getNotice() != null && play.getNotice().getKind() == NoticeKind.TRACK_MISSING;
    }

    @Test public void hostPreparationReusesThePlayersMatchingPausedSource() {
        host();
        RoomFile held = getField(adapter, "file");
        org.robolectric.util.ReflectionHelpers.setField(screen, "boundRoomFile", held);
        org.robolectric.util.ReflectionHelpers.setField(screen, "opened", held.getOpened());
        RoomFile[] checked = { null };
        RoomPreparation check = new RoomPreparation(app, film, held.getSource().getStream(), session,
            session.getSnapshot(), screen, unused -> Unit.INSTANCE, result -> { checked[0] = result; return Unit.INSTANCE; });
        check.begin();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertSame(held.getOpened(), checked[0].getOpened());
        assertSame(held.getDecoder(), checked[0].getDecoder());
        assertSame(held.getAudio(), checked[0].getAudio());
        assertFalse(checked[0].getOwnsDecoder());
        assertEquals(0, stops);
        assertEquals(0, released);
    }

    @Test public void returningGuestKeepsTheSameVerifiedDecoderAcrossSocketLoss() {
        adapter.join("0042");
        handshake(false);
        RoomFile held = prepared();
        complete.invoke(held);
        timeline(5,"running","play",0,2,1,2,now()+1000,"watching",true);
        screen.setIntent(shadowOf(lobby.get()).getNextStartedActivity());
        adapter.bind(screen,adapter.take(screen));
        assertTrue(playing);
        getLink().lose();
        assertFalse(playing);
        tick(1300);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,5);
        getLink().receive("HOST","\"member\":2,\"term\":2,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE","\"g\":1,\"seq\":6,\"members\":[[1,\"Jo\",\"joined\",false,true],[2,\"Pat\",\"watching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":6,\"mode\":\"hold\",\"media\":4000,\"at\":3000,\"until\":18000,\"actor\":2,\"cause\":\"continue\"");
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(6); }
        assertEquals(List.of("checking"), phases());
        RoomPreparation check = new RoomPreparation(app, film, null, session, session.getSnapshot(), screen,
            unused -> Unit.INSTANCE, complete);
        check.begin();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        RoomFile kept = getField(adapter, "file");
        assertSame(held.getOpened(), kept.getOpened());
        assertSame(held.getDecoder(), kept.getDecoder());
        assertFalse(kept.getOwnsDecoder());
        assertFalse(playing);
        assertEquals(List.of("checking","fileReady"), phases());
        timeline(6,"hold","continue",4000,2,2,2,3000,"catching",true);
        tick(500);
        assertEquals(List.of("checking","fileReady","buffered"), phases());
        assertFalse(playing);
        timeline(7,"running","continue",4000,2,2,0,now()+1500,"catching",true);
        tick(500);
        assertTrue(playing);
        assertEquals(List.of(4000L), seeks);
        assertEquals(0, stops);
        assertEquals(0, released);
    }

    @Test public void hostReusesPausedFileAndKeepsItsCodeAfterLobbyReconnect() throws Exception {
        host();
        RoomFile before = getField(adapter, "file");
        getLink().lose();
        tick(1300);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,1);
        roster(true,"joined",false,5);
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(1); }
        assertSame(before, getField(adapter, "file"));
        assertEquals(0, released);
        assertEquals(List.of("fileReady"), phases());
        // The server never resends the code on RESUME: the TV keeps it, and never asks for a new one (that would replace it).
        assertEquals(View.VISIBLE, ((View)getField(lobby.get(), "codeLine")).getVisibility());
        assertEquals("0042", ui.getState().getCode());
        assertTrue(sent("INVITE").isEmpty());
        tick(20000);
        assertTrue(sent("INVITE").isEmpty());
    }

    @Test public void homeAndBackKeepsTheHostsCode() throws Exception {
        host();
        session.background();
        assertEquals("0042", session.getInvitation());
        session.foreground();
        tick(1300);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,1);
        roster(true,"joined",false,5);
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(1); }
        assertEquals("0042", ui.getState().getCode());
        assertTrue(sent("INVITE").isEmpty());
    }

    @Test public void aThrottledRemoveIsSentOnceMore() throws Exception {
        host();
        Seat guest = null;
        for (Seat x : ui.getState().getSeats()) if (!x.getYou()) guest = x;
        adapter.remove(guest.getId());
        long first = sent("REMOVE").get(0).getLong("id");
        getLink().receive("ERROR", "\"id\":" + first + ",\"reason\":\"throttled\",\"retryMs\":800");
        assertEquals(1, sent("REMOVE").size());
        tick(800);
        assertEquals(2, sent("REMOVE").size());
        long second = sent("REMOVE").get(1).getLong("id");
        getLink().receive("ERROR", "\"id\":" + second + ",\"reason\":\"throttled\",\"retryMs\":800");
        tick(5000);
        assertEquals("never a second retry", 2, sent("REMOVE").size());
    }

    @Test public void theRoomsOwnHostNeverAsksForANewCode() {
        host();
        assertTrue(sent("INVITE").isEmpty());
        assertNull(button("invite"));
    }

    private Stream sentReplacement() {
        host();
        button("change").performClick();
        shadowOf(lobby.get()).getNextStartedActivity();
        Stream row = source("Chosen row").getStream();
        adapter.useFile(row);
        complete.invoke(prepared());
        assertEquals(1, sent("SET_TITLE").size());
        adapter.cancelCreate(); // closed list, command already sent
        return row;
    }

    /** Pass 11: a copy that failed its check said "Watch Party Is Unavailable · Try again later." with a Retry that could not help. */
    @Test public void aCopyThatFailsItsCheckIsTheSourcesFaultNotTheRooms() {
        ui.setMovie(film);
        // A row that is no film at all (an add-on's 27 KB "Mark Watched") is the source's fault the same way.
        adapter.useFile(new Stream("Mark Watched", "", "", Map.of(), 27000, null, null, null));
        assertEquals(RoomStep.BAD_FILE, ui.getStep());
        ui.step(null);
        adapter.useFile(source("Bad copy").getStream());
        complete.invoke(null);
        assertEquals(RoomStep.BAD_FILE, ui.getStep());
        assertTrue("the room service was never asked", getLinks().isEmpty());
        ui.step(null); // Choose Another Source
        adapter.useFile(source("First").getStream());
        assertEquals(RoomStep.CHECKING, ui.getStep());
        complete.invoke(prepared());
        assertEquals(RoomStep.CREATING, ui.getStep());
        handshake(true);
        // Another source for the room that fails its check: the same card, and the room keeps the copy it had.
        button("change").performClick();
        shadowOf(lobby.get()).getNextStartedActivity();
        adapter.useFile(source("Bad copy").getStream());
        complete.invoke(null);
        assertEquals(RoomStep.BAD_FILE, ui.getStep());
        assertTrue(sent("SET_TITLE").isEmpty());
        assertEquals(0, released);
        assertTrue(adapter.getPicking());
        ui.step(null);
        adapter.useFile(source("Chosen row").getStream());
        complete.invoke(prepared());
        assertEquals(1, sent("SET_TITLE").size());
    }

    @Test public void refusalAfterBackingOutRestoresStartAndChange() throws Exception {
        sentReplacement();
        long id = sent("SET_TITLE").get(0).getLong("id");
        getLink().receive("ERROR", "\"id\":"+id+",\"reason\":\"tooLong\",\"retryMs\":0");
        assertFalse(adapter.getPicking());
        assertNull(ui.getStep());
        assertEquals(1, released);
        button("change").performClick();
        assertTrue(adapter.getPicking());
        adapter.cancelCreate();
        button("start").performClick();
        assertEquals(1, sent("START").size());
    }

    @Test public void lateTitleReopensTheSentRowEvenWhenOldTimingMatches() {
        Stream row = sentReplacement();
        tick(5000);
        assertFalse(adapter.getPicking());
        assertNull(ui.getStep());
        assertEquals(1,released);
        Function1<? super RoomFile, Unit> old = complete;
        getLink().view(2,2);
        assertNotSame(old,complete);
        assertSame(row,openingRow);
        complete.invoke(null);
        adapter.retryMatch();
        assertSame(row,openingRow);
    }

    @Test public void acceptedReplacementAcrossReconnectReopensOnlyThatRow() {
        Stream row = sentReplacement();
        getLink().lose();
        assertFalse(adapter.getPicking());
        tick(1300);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(2,2);
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(2); }
        assertEquals(2,released);
        assertSame(row, openingRow);
        assertEquals(List.of("checking"), phases());
    }

    @Test public void matchingGuestKeepsPausedCopyThroughReconnectAndReplacementWithoutConsent() {
        adapter.join("0042");
        handshake(false);
        RoomFile copy = prepared();
        complete.invoke(copy);
        roster(false,"fileReady",false,5);
        Function1<? super RoomFile, Unit> check = complete;
        getLink().lose();
        tick(1300);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,1);
        roster(false,"joined",false,6);
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(1); }
        assertSame(copy, getField(adapter,"file"));
        assertEquals(List.of("fileReady"),phases());
        for (int g=2; g<=3; g++) {
            getLink().receive("TITLE", "\"movie\":\"tt1234567\",\"g\":"+g+",\"duration\":"+(g==2 ? 80500 : 83000)+",\"fpsMilli\":23976");
            getLink().receive("HOST","\"member\":2,\"term\":1,\"previous\":1,\"until\":0");
            getLink().receive("PEOPLE","\"g\":"+g+",\"seq\":7,\"members\":[[1,\"Jo\",\"joined\",false,false],[2,\"Jo\",\"fileReady\",true,false]]");
            getLink().receive("STATE","\"g\":"+g+",\"rev\":"+g+",\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":2,\"cause\":\"title\"");
            if (g==2) {
                assertSame(check,complete);
                assertSame(copy,getField(adapter,"file"));
                assertEquals(0,released);
            }
        }
        assertNotSame(check,complete);
        assertEquals(1,released);
        assertEquals(List.of("fileReady","fileReady","checking"),phases());
        assertTrue(sent("READY").isEmpty());
    }

    @Test public void promotedHostEndsWithoutGuestClosureCard() {
        adapter.join("0042");
        handshake(false);
        complete.invoke(prepared());
        getLink().receive("HOST","\"member\":1,\"term\":2,\"previous\":2,\"until\":0");
        getLink().receive("STATE","\"g\":1,\"rev\":1,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"create\"");
        assertTrue(ui.getState().isHost());
        adapter.endRoom();
        assertEquals(1,sent("END").size());
        getLink().receive("CLOSED","\"reason\":\"ended\"");
        assertNull(ui.getStep());
        assertNull(shadowOf(lobby.get()).getNextStartedActivity());
    }

    @Test public void playerLaunchUsesTitleThatArrivedAfterFileCheck() {
        adapter.join("0042");
        handshake(false);
        complete.invoke(prepared());
        metadata.invoke(new RoomMovie(film.getId(),"Resolved title",null,List.of(),null,null));
        timeline(5,"paused","pause",0,2,1,2,now()+1000,"watching",true);
        assertEquals("Resolved title",shadowOf(lobby.get()).getNextStartedActivity().getStringExtra("name"));
    }

    @Test public void cancelReplacementKeepsTheOriginalAndDisposesALateResult() {
        host();
        RoomFile original = getField(adapter, "file");
        button("change").performClick();
        adapter.useFile(source("Other").getStream());
        adapter.cancelCreate();
        complete.invoke(prepared());
        assertSame(original, getField(adapter, "file"));
        assertEquals(1, released);
        assertFalse(adapter.getPicking());
        assertTrue(sent("SET_TITLE").isEmpty());
    }

    @Test public void hostReplacesOnlyThroughTheFileListAndCommitsOnTheNewTitle() throws Exception {
        host();
        button("change").performClick();
        Intent list = shadowOf(lobby.get()).getNextStartedActivity();
        assertEquals(StreamsActivity.class.getName(), list.getComponent().getClassName());
        assertEquals(film.getId(), list.getStringExtra("videoId"));
        assertTrue(list.getBooleanExtra("pick", false) && list.getBooleanExtra("together", false));
        assertTrue(list.getBooleanExtra("roomReplace", false));
        adapter.useFile(source("Other").getStream());
        assertEquals(RoomStep.CHECKING, ui.getStep());
        complete.invoke(null);
        assertTrue(sent("SET_TITLE").isEmpty());
        assertEquals(0, released);
        adapter.retryCreate();
        RoomFile next = new RoomFile(film, source("Other"), new Opened("", Map.of(), null, 8000,
            () -> { released++; return Unit.INSTANCE; }), getField(screen, "player"), new DialogueAudioProcessor(),
            null, true, new RoomTiming(80500, 25000), null);
        complete.invoke(next);
        assertEquals(1, sent("SET_TITLE").size());
        org.json.JSONObject change = sent("SET_TITLE").get(0);
        assertEquals(film.getId(), change.getString("movie"));
        assertEquals(80500, change.getLong("duration"));
        assertEquals(25000, change.getInt("fpsMilli"));
        assertEquals(1, change.getInt("g"));
        assertEquals(0, released);
        getLink().receive("TITLE", "\"movie\":\"tt1234567\",\"g\":2,\"duration\":80500,\"fpsMilli\":25000");
        getLink().receive("HOST", "\"member\":1,\"term\":1,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":5,\"members\":[[1,\"Jo\",\"fileReady\",true,false],[2,\"Jo\",\"joined\",false,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":2,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"title\"");
        assertSame(next, getField(adapter, "file"));
        assertEquals(RoomLobby.Change.FILE, ui.getState().getChange());
        assertEquals(1, released);
        assertFalse(adapter.getPicking());
        assertNull(ui.getStep());
        assertEquals(1, ui.getState().getReadyCount());
        assertEquals(1, getLinks().size());
    }

    // Level 5, the host's TV: its own copies are of the room's cut and of a 25 fps one, already read.
    private final Stream longer = new Stream("[RD+] 1080p", "", "https://fixture.invalid/longer.mkv", Map.of(), 0, null, null, null);
    private void hostWithTwoCuts() {
        level = 5;
        host();
        openingRow = null;
        RoomIdentity.Copy ours = new RoomIdentity.Copy(film.getId(), source("First").getStream(), new RoomTiming(80000, 23976),
            new byte[0], new byte[16], "a", null, 0L);
        RoomIdentity.Copy other = new RoomIdentity.Copy(film.getId(), longer, new RoomTiming(90000, 25000), new byte[0], new byte[16], "b", null, 0L);
        org.robolectric.util.ReflectionHelpers.setField((Object) getField(adapter, "autoSwitch"), "copies", List.of(ours, other));
    }
    private void guests(int seq, String... phases) {
        StringBuilder rows = new StringBuilder("[1,\"Jo\",\"fileReady\",true,false]");
        for (int i = 0; i < phases.length; i++) rows.append(",[").append(i + 2).append(",\"Pat\",\"").append(phases[i]).append("\",false,false]");
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":" + seq + ",\"members\":[" + rows + "]");
        getLink().receive("STATE", "\"g\":1,\"rev\":1,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"create\"");
    }
    private void cuts(int member, String copies) { getLink().receive("COPIES", "\"g\":1,\"member\":" + member + ",\"copies\":" + copies); }
    /** The copy the host's TV began to open by itself, once its pool and main threads have run. */
    private Stream switching() throws Exception {
        for (int i = 0; i < 50 && openingRow == null; i++) {
            Thread.sleep(10);
            shadowOf(android.os.Looper.getMainLooper()).idle();
        }
        return openingRow;
    }
    private RoomFile longerFile() {
        return new RoomFile(film, new PlaybackSource(longer, null), new Opened("", Map.of(), null, 8000,
            () -> { released++; return Unit.INSTANCE; }), getField(screen, "player"), new DialogueAudioProcessor(),
            null, true, new RoomTiming(90000, 25000), null);
    }

    @Test public void aGuestWithoutTheRoomsCutMovesTheHostsTvToOneItHas() throws Exception {
        hostWithTwoCuts();
        guests(5, "checking");
        cuts(2, "[[90000,25000,1]]");
        alive(4900);
        assertNull("TVs joining together cause one switch", switching());
        alive(200);
        assertSame(longer, switching());
        assertTrue("not before the copy has opened", sent("SET_TITLE").isEmpty());
        assertNull("nothing over the lobby", ui.getStep());
        complete.invoke(longerFile());
        assertEquals(1, sent("SET_TITLE").size());
        org.json.JSONObject change = sent("SET_TITLE").get(0);
        assertEquals(film.getId(), change.getString("movie"));
        assertEquals(90000, change.getLong("duration"));
        assertEquals(25000, change.getInt("fpsMilli"));
        getLink().receive("TITLE", "\"movie\":\"tt1234567\",\"g\":2,\"duration\":90000,\"fpsMilli\":25000");
        getLink().receive("HOST", "\"member\":1,\"term\":1,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":6,\"members\":[[1,\"Jo\",\"fileReady\",true,false],[2,\"Pat\",\"joined\",false,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":2,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":90000,\"actor\":1,\"cause\":\"title\"");
        assertEquals("the lobby says Source Changed", RoomLobby.Change.FILE, ui.getState().getChange());
        assertEquals("the first copy is closed", 1, released);
        assertFalse(session.getClosed());
    }

    @Test public void aGuestReadyOnTheRoomsCutKeepsIt() throws Exception {
        hostWithTwoCuts();
        guests(5, "checking", "fileReady");
        cuts(2, "[[90000,25000,1]]");
        cuts(3, "[[80000,23976,1]]");
        alive(20000);
        assertNull(switching());
    }

    @Test public void aGuestStillCheckingHoldsTheSwitchForAWhile() throws Exception {
        hostWithTwoCuts();
        guests(5, "checking", "checking", "checking");
        cuts(2, "[[90000,25000,1]]");
        cuts(3, "[[90000,25000,1]]");
        alive(14900);
        assertNull("the third may have the room's cut", switching());
        guests(6, "checking", "checking", "loading");
        assertNull(switching());
        alive(200);
        assertSame("a check that never ends holds nobody for good", longer, switching());
    }

    /** The first guest without the room's cut waits 40 s in all: a later report must not start the hold again. */
    @Test public void aLaterReportDoesNotStartTheHoldAgain() throws Exception {
        hostWithTwoCuts();
        guests(5, "checking", "checking", "checking");
        cuts(2, "[[90000,25000,1]]");
        alive(14000);
        cuts(3, "[[90000,25000,1]]");
        alive(4900);
        assertNull("TVs joining together still cause one switch", switching());
        alive(200);
        assertSame(longer, switching());
    }

    @Test public void aReportOfTheRoomsCutDoesNotStartTheHoldAgain() throws Exception {
        hostWithTwoCuts();
        guests(5, "checking", "checking", "loading");
        cuts(2, "[[90000,25000,1]]");
        cuts(3, "[[90000,25000,1]]");
        alive(12000);
        cuts(4, "[[80000,23976,1]]");
        alive(4900);
        assertNull(switching());
        alive(200);
        assertSame(longer, switching());
    }

    @Test public void aGuestThatTurnsReadyWhileTheOthersWaitIsNotDropped() throws Exception {
        hostWithTwoCuts();
        guests(5, "checking", "checking", "checking");
        cuts(2, "[[90000,25000,1]]");
        cuts(3, "[[90000,25000,1]]");
        alive(8000);
        guests(6, "checking", "checking", "fileReady");
        alive(20000);
        assertNull(switching());
        assertTrue(sent("SET_TITLE").isEmpty());
    }

    @Test public void theHostsOwnChoiceStays() throws Exception {
        hostWithTwoCuts();
        button("change").performClick();
        adapter.useFile(source("Other").getStream());
        complete.invoke(null);
        adapter.cancelCreate();
        openingRow = null;
        guests(5, "checking");
        cuts(2, "[[90000,25000,1]]");
        alive(20000);
        assertNull(switching());
        assertTrue(sent("SET_TITLE").isEmpty());
    }

    /** Choose Another Source, on the host: the copy most of the room can watch has the one tag, in Best Match's place. */
    @Test public void chooseAnotherSourceMarksTheCopyBestForEveryone() throws Exception {
        hostWithTwoCuts();
        Object auto = getField(adapter, "autoSwitch");
        Map<String, List<Addon>> addons = getField(Stremio.INSTANCE, "addonsCache");
        String body = "{\"streams\":[{\"name\":\"[RD+] 2160p\",\"url\":\"https://fixture.invalid/first.mkv\"}," +
            "{\"name\":\"[RD+] 1080p\",\"url\":\"" + longer.getUrl() + "\"}]}";
        try (java.net.ServerSocket server = new java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))) {
            Thread answers = new Thread(() -> {
                while (true) try (java.net.Socket c = server.accept()) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()));
                    for (String line; (line = in.readLine()) != null && !line.isEmpty(); );
                    c.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body).getBytes());
                } catch (java.io.IOException e) { if (server.isClosed()) return; }
            });
            answers.setDaemon(true);
            answers.start();
            Addon addon = new Addon(new org.json.JSONObject().put("transportUrl", "https://fixture.invalid/manifest.json")
                .put("manifest", new org.json.JSONObject().put("id", "fixture.sources").put("name", "Sources")
                    .put("resources", new org.json.JSONArray().put("stream")).put("types", new org.json.JSONArray().put("movie"))));
            org.robolectric.util.ReflectionHelpers.setField(addon, "base", "http://127.0.0.1:" + server.getLocalPort());
            addons.put("fixture", List.of(addon));
            button("change").performClick();
            Intent asked = shadowOf(lobby.get()).getNextStartedActivity();
            for (String best : new String[]{longer.getUrl(), null}) {
                org.robolectric.util.ReflectionHelpers.setField(auto, "best", best);
                ActivityController<StreamsActivity> list = Robolectric.buildActivity(StreamsActivity.class, asked).setup();
                android.widget.LinearLayout rows = getField(list.get(), "rowsShown");
                for (int i = 0; i < 300 && words(rows).stream().noneMatch(w -> w.startsWith("BEST")); i++) {
                    Thread.sleep(10);
                    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20));
                }
                assertEquals("" + words(rows), best != null ? 1 : 0, java.util.Collections.frequency(words(rows), "BEST FOR EVERYONE"));
                assertEquals("" + words(rows), best != null ? 0 : 1, java.util.Collections.frequency(words(rows), "BEST MATCH"));
                if (best != null) assertTrue("on that copy's own row", words(rows.getChildAt(1)).contains("BEST FOR EVERYONE"));
                list.pause().stop().destroy();
            }
        } finally { addons.remove("fixture"); }
    }
    private static List<String> words(View v) {
        List<String> all = new java.util.ArrayList<>();
        if (v instanceof android.widget.TextView) all.add(((android.widget.TextView) v).getText().toString());
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++)
            all.addAll(words(((android.view.ViewGroup) v).getChildAt(i)));
        return all;
    }

    @Test public void startGoesWithReadyGuestsAndExcludesOnlyWaitingSeats() throws Exception {
        host();
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":5,\"members\":[[1,\"Jo\",\"fileReady\",true,false],[2,\"Ready\",\"fileReady\",true,false],[3,\"Late\",\"checking\",false,false]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":1,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"create\"");
        button("start").performClick();
        assertEquals("[3]", sent("START").get(0).getJSONArray("exclude").toString());
    }

    @Test public void conclusiveMissDropsSeatBeforeShowingTheGuestOnlyCard() {
        adapter.join("0042");
        handshake(false);
        assertNotEquals(film.getId(), ui.getState().getTitle());
        metadata.invoke(film);
        assertEquals("Film", ui.getState().getTitle());
        session.matchGuest(session.getSnapshot(),List.of(),0L,null,Runnable::run, copy -> {
            fail("Unexpected copy");
            return Unit.INSTANCE;
        });
        tick(1);
        assertTrue(session.getClosed());
        assertTrue(ui.getState().getNoMatch());
        assertEquals("Film", ui.getState().getTitle());
        metadata.invoke(new RoomMovie(film.getId(), "Late title", null, List.of(), null, null));
        assertEquals("Late title", ui.getState().getTitle());
        assertNull(ui.getState().getRef());
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        ShadowDialog.getLatestDialog().cancel();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNull(ui.getState());
        assertTrue(lobby.get().isFinishing());
    }

    @Test public void uncheckedGuestNeverConsentsByPressingBackDuringCountdown() {
        adapter.join("0042");
        handshake(false);
        complete.invoke(prepared());
        roster(false, "fileReady", false, 5);
        getLink().receive("STATE", "\"g\":1,\"rev\":2,\"mode\":\"running\",\"at\":" + (now()+4000) +
            ",\"media\":0,\"until\":80000,\"actor\":2,\"cause\":\"start\"");
        assertEquals(3, ui.getState().getSeconds());
        adapter.toggleReady(ui.getState());
        button("ready").performClick();
        lobby.get().onKeyDown(KeyEvent.KEYCODE_BACK, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertTrue(sent("READY").isEmpty());
    }

    @Test public void guestSeesClosureAndKeepsResolvedTitleOnFailedCheck() {
        adapter.join("0042");
        handshake(false);
        metadata.invoke(film);
        complete.invoke(null);
        assertEquals("Film", ui.getState().getTitle());
        getLink().receive("CLOSED", "\"reason\":\"ended\"");
        Intent result = shadowOf(lobby.get()).getNextStartedActivity();
        ActivityController<JoinRoomActivity> returned = Robolectric.buildActivity(JoinRoomActivity.class, result).setup();
        assertEquals(RoomStep.CLOSED, ui.getStep());
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        returned.pause().stop().destroy();
    }

    @Test public void busyReleasesDecoderAndRetryDoesAFreshOpen() {
        ui.setMovie(film);
        adapter.useFile(source("First").getStream());
        complete.invoke(prepared());
        getLink().receive("ERROR", "\"reason\":\"busy\",\"retryMs\":0");
        assertEquals(RoomStep.BUSY, ui.getStep());
        assertEquals(1, released);
        adapter.retryCreate();
        assertEquals(RoomStep.CHECKING, ui.getStep());
        assertEquals(1, getLinks().size());
        complete.invoke(prepared());
        assertEquals(2, getLinks().size());
        adapter.cancelCreate();
        assertTrue(session.getClosed());
        assertEquals(2, released);
    }

    @Test public void demoBuildAndLostHandoffNeverStartPlayback() {
        ui.setActions(null);
        ui.setAvailable(false);
        RoomFaultTest.label(app, "1.4-chadflix.28-demo");
        RoomAdapter.Companion.install(app);
        RoomDemoKt.installRoomDemo(app);
        assertSame(RoomDemo.INSTANCE, ui.getActions()); // look-only: no real room
        ActivityController<PlayerActivity> abandoned = Robolectric.buildActivity(PlayerActivity.class,
            new Intent().putExtra(RoomAdapter.ENTRY,true).putExtra("id",film.getId()).putExtra("videoId",film.getId())).create();
        assertTrue(abandoned.get().isFinishing());
        assertNull(getField(abandoned.get(),"player"));
        abandoned.destroy();
        assertTrue(getLinks().isEmpty());
    }

    /** A guest in its room with no network for [ms]: every try to resume fails; then the next one is on its way. */
    private void guestOffline(long ms) throws Exception {
        adapter.join("0042");
        handshake(false);
        complete.invoke(prepared());
        roster(false,"fileReady",false,5);
        getLink().lose();
        for (long left = ms; left > 0; left -= 500) { tick(500); if (!getLink().getStopped()) getLink().lose(); }
        assertNotNull("still its room", ui.getState());
        assertEquals(SeatStatus.RECONNECTING, ui.getState().getYou().getStatus());
        assertNull(ui.getStep());
        for (int i = 0; i < 40 && getLink().getStopped(); i++) tick(500);
        assertEquals("RESUME", getLink().getRequest().getString("type"));
    }

    /** Pass 11: a guest a minute without Wi-Fi got Couldn't Reconnect and had to join by code, with the room still open. */
    @Test public void aGuestAMinuteWithoutNetworkIsBackInItsRoomByItself() throws Exception {
        guestOffline(60000);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,1);
        roster(false,"joined",false,7);
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(1); }
        assertSame(session.getLobby(), ui.getState().getRef());
        assertNull(ui.getStep());
        assertFalse(session.getClosed());
        complete.invoke(prepared()); // its copy is checked again, as after a short drop
        assertEquals("fileReady", phases().get(phases().size() - 1));
    }

    @Test public void aGuestBackAfterItsRoomWentIsToldSo() throws Exception {
        guestOffline(60000);
        getLink().receive("ERROR","\"reason\":\"expired\",\"retryMs\":0");
        assertTrue(session.getClosed());
        assertNull(ui.getState());
        assertEquals(RoomStep.CLOSED, ui.getStep());
    }

    @Test public void disconnectWhileCheckingInvalidatesOldCallbackAndRequiresNewConsent() {
        adapter.join("0042");
        handshake(false);
        Function1<? super RoomFile, Unit> lost = complete;
        getLink().lose();
        assertEquals(1, cancelled);
        assertNull(ui.getState().getRef());
        lost.invoke(prepared());
        assertEquals(1, released);
        tick(1300);
        assertEquals(2, getLinks().size());
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,1);
        roster(false,"joined",false,5);
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(1); }
        assertNotSame(lost, complete);
        complete.invoke(prepared());
        roster(false,"fileReady",false,6);
        assertEquals(List.of("checking","fileReady"), phases());
        assertTrue(sent("READY").isEmpty());
        assertEquals(SeatStatus.FILE_READY, ui.getState().getYou().getStatus());
    }

    @Test public void transferTimesOutAndAnOldPlayerIntentCannotConsumeIt() {
        host();
        timeline(2, "running", "start", 0, 1, 1, 1, now()+4000, "fileReady", true);
        tick(3000);
        Intent intent = shadowOf(lobby.get()).getNextStartedActivity();
        assertNotNull(intent);
        lobby.pause().stop(); // nothing to come back to: the player covered the lobby and then never took the film
        tick(5900);
        assertFalse(session.getClosed());
        tick(100);
        assertTrue(session.getClosed());
        assertEquals(1,released);
        screen.setIntent(intent);
        assertNull(adapter.take(screen));
        assertFalse(playing);
    }

    @Test public void lateGuestFollowsTheGroupUntilPausedAndMustConsent() {
        adapter.join("0042");
        handshake(false);
        complete.invoke(prepared());
        timeline(5, "running", "play", 18000, 2, 1, 2, now()+1000, "fileReady", false);
        assertFalse(ui.getState().getLate().getPaused());
        assertEquals(18000, ui.getState().getLate().getPosition());
        tick(2000);
        assertEquals(20000, ui.getState().getLate().getPosition());
        timeline(6, "paused", "pause", 21234, 2, 1, 2, now()+1000, "fileReady", false);
        tick(2000);
        assertTrue(ui.getState().getLate().getPaused());
        assertEquals(21234, ui.getState().getLate().getPosition());
        assertTrue(sent("READY").isEmpty());
        button("ready").performClick();
        assertEquals(1, sent("READY").size());
    }

    private final RoomPlayUi playUI = RoomPlayUi.INSTANCE;

    private RoomPlayerBridge playFilm() {
        host();
        timeline(5,"running","play",0,1,1,1,now()+1000,"watching",true);
        screen.setIntent(shadowOf(lobby.get()).getNextStartedActivity());
        RoomFile file = adapter.take(screen);
        assertTrue(playUI.getState().getCanSeek()); // before the player builds its controls
        adapter.bind(screen,file);
        assertTrue(playUI.getState().getCanContinueAlone());
        return (RoomPlayerBridge)playUI.getActions();
    }

    @Test public void lateSeatNeedsConsentAndDecoderSyncBeforeWatching() {
        playFilm();
        int seq = 5;
        for (String phase : List.of("fileReady","catching","watching")) {
            boolean included = !phase.equals("fileReady");
            getLink().receive("PEOPLE","\"g\":1,\"seq\":"+ (++seq) +",\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Pat\",\""+
                phase+"\","+included+","+included+"]]");
            getLink().receive("STATE","\"g\":1,\"rev\":5,\"mode\":\"running\",\"media\":0,\"at\":1000,\"until\":81000,\"actor\":1,\"cause\":\"play\"");
            assertEquals(!included ? Presence.WAITING : phase.equals("catching") ? Presence.CATCHING_UP : Presence.WATCHING,
                playUI.getState().getViewers().get(1).getPresence());
            if (!included) {
                RoomPlay play = playUI.getState();
                assertNull(play.getOff());
                Viewer reconnecting = new Viewer(play.getViewers().get(0).getSeat(), Presence.RECONNECTING);
                assertSame(reconnecting, new RoomPlay(List.of(play.getViewers().get(1), reconnecting)).getOff());
            }
        }
    }

    @Test public void slowPeerStillShowsInPeopleWithoutACatchingCornerOnTheFastTv() {
        playFilm();
        getLink().receive("PEOPLE","\"g\":1,\"seq\":6,\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Pat\",\"catching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":6,\"mode\":\"running\",\"media\":0,\"at\":"+(now()+1500)+",\"until\":81000,\"actor\":0,\"cause\":\"continue\"");
        assertEquals(Presence.CATCHING_UP, playUI.getState().getViewers().get(1).getPresence());
        assertNull(playUI.getState().getOff());
    }

    @Test public void playerProjectsRealRemoteCommandsSocialAndPhoneApproval() throws Exception {
        RoomPlayerBridge actions = playFilm();
        actions.safe(true,true);
        getLink().receive("MESSAGE","\"seq\":20,\"member\":2,\"name\":\"Pat\",\"text\":\"hello\"");
        getLink().receive("MESSAGE","\"seq\":21,\"member\":1,\"name\":\"Jo\",\"text\":\"mine\"");
        assertEquals(1,playUI.getState().getChat().size());
        actions.react(2);
        assertEquals(2,sent("REACT").get(0).getInt("emoji"));
        assertTrue(playUI.getState().getReactions().isEmpty());
        getLink().receive("REACTION","\"seq\":22,\"member\":1,\"name\":\"Jo\",\"emoji\":2");
        assertEquals(1,playUI.getState().getReactions().size());
        Seat pat = playUI.getState().getViewers().get(1).getSeat();
        actions.mute(pat,true);
        assertTrue(playUI.getState().getChat().isEmpty());
        actions.hideReactions(true);
        assertTrue(playUI.getState().getReactions().isEmpty());
        actions.remove(pat);
        assertEquals(2,sent("REMOVE").get(0).getLong("member"));
        assertEquals(2,playUI.getState().getViewers().size());
        actions.pairPhone();
        long offer = sent("PHONE").get(0).getLong("id");
        getLink().receive("PAIR_OFFER","\"id\":"+offer+",\"challenge\":\""+value(11,16)+"\",\"until\":7000");
        assertEquals(PairStep.SCAN,playUI.getState().getPairing().getStep());
        getLink().receive("PAIR_CHECK","\"request\":9,\"comparison\":\"0012\",\"until\":7000");
        assertEquals(PairStep.CHECK,playUI.getState().getPairing().getStep());
        assertFalse(playUI.getState().toString().contains("0012"));
        actions.pairYes();
        actions.pairYes();
        assertEquals(1,sent("CONFIRM").size());
        getLink().receive("PAIRED","\"member\":1,\"active\":true");
        assertTrue(playUI.getState().getPhonePaired());
        assertNull(playUI.getState().getPairing());
        actions.disconnectPhone();
        assertFalse(playUI.getState().getPhonePaired());
        assertEquals("revoke",sent("PHONE").get(1).getString("action"));
    }

    /** The adapter the app installs hands its build's service to the session: the phone's link is on it. */
    @Test public void theInstalledAdapterPairsThePhoneOnItsBuildsService() {
        for (String[] build : new String[][]{{"1.4-chadflix.28-rc1", "https://chadflix-watch.chadflix-watch.workers.dev"},
                {"1.4-chadflix.28-wt-staging", "https://chadflix-watch-staging.chadflix-watch.workers.dev"}}) {
            ui.setActions(null);
            RoomFaultTest.label(app, build[0]);
            RoomAdapter.Companion.install(app);
            RoomAdapter installed = (RoomAdapter) ui.getActions();
            app.unregisterActivityLifecycleCallbacks(installed);
            Function1<RoomSession.Listener, RoomSession> connect = getField(installed, "connect");
            RoomSession real = connect.invoke(this);
            // Its link and clock are the fixture's; the origin is what install() gave it.
            org.robolectric.util.ReflectionHelpers.setField(real, "loop", this);
            org.robolectric.util.ReflectionHelpers.setField(real, "connect",
                (Function1<RoomLink.Events, RoomLink>) events -> { Fake next = new Fake(events); getLinks().add(next); return next; });
            org.robolectric.util.ReflectionHelpers.setField(this, "room", real);
            real.join("Jo", "0042");
            getLink().online(1);
            real.getPair().offer();
            getLink().receive("PAIR_OFFER", "\"id\":1,\"challenge\":\"" + value(11,16) + "\",\"until\":4100");
            getLink().receive("ACK", "\"id\":1");
            assertEquals(build[0], build[1] + "/#1.p." + value(1,16) + "." + value(11,16), real.getPair().getState().getLink());
            real.leave();
            RoomFault.INSTANCE.remove(app);
        }
    }

    @Test public void pairingFitsBothOriginsWithoutChangingOrdinaryQrLimits() {
        String origin = RoomAdapter.Companion.origin("1.4-chadflix.28-wt-staging");
        String text = origin + "/#1.p." + value(1,16) + "." + value(2,16);
        assertEquals(108,text.length());
        assertEquals(41,Qr.INSTANCE.encode(text,true).length);
        assertThrows(IllegalArgumentException.class,() -> Qr.INSTANCE.encode(text));
        String production = RoomAdapter.Companion.origin("1.4-chadflix.28") + "/#1.p." + value(1,16) + "." + value(2,16);
        assertEquals(100,production.length());
        assertEquals(41,Qr.INSTANCE.encode(production,true).length); // the ordinary 6-M: the same size
        assertThrows(IllegalArgumentException.class,() -> Qr.INSTANCE.encode("x".repeat(135),true));
    }

    private ActivityController<RoomPlayScenesTest.Host> mounted;

    private RoomPlayLayer mountLayer() {
        RoomPlayLayer layer = new RoomPlayLayer(screen, () -> false, () -> false, () -> null, ms -> null,
            which -> Unit.INSTANCE, () -> Unit.INSTANCE, state -> Unit.INSTANCE,
            () -> Unit.INSTANCE, () -> Unit.INSTANCE, (words, size) -> null);
        org.robolectric.util.ReflectionHelpers.setField(screen, "room", layer);
        mounted = Robolectric.buildActivity(RoomPlayScenesTest.Host.class).setup();
        mounted.get().setContentView(layer);
        return layer;
    }

    private RoomPlayerBridge promotedHost() {
        RoomPlayerBridge actions = playFilm();
        timeline(6,"running","play",0,2,2,2,now()+1000,"watching",true);
        timeline(7,"running","play",0,1,3,1,now()+1000,"watching",true);
        tick(1000);
        assertTrue(playing);
        mountLayer();
        return actions;
    }

    @Test public void promotedHostAsksForACodeOnceAndPeopleShowsIt() throws Exception {
        promotedHost();
        assertEquals(1,sent("INVITE").size());
        assertEquals("new",sent("INVITE").get(0).getString("action"));
        assertEquals("",playUI.getState().getCode());
        getLink().receive("INVITATION", "\"code\":\"1089\",\"until\":1000000");
        assertEquals("1089",playUI.getState().getCode());
        timeline(8,"running","play",1000,1,4,1,now()+1000,"watching",true);
        assertEquals(1,sent("INVITE").size());
    }

    /** [ms] on the clock, the link answering every probe so it stays up. */
    private void live(long ms) {
        int pings = sent("PING").size();
        for (long t = 0; t < ms; t += 500) {
            tick(500);
            if (sent("PING").size() > pings) { pings = sent("PING").size(); getLink().pong(1); }
        }
    }

    /** A guest in the lobby made host: the old host (2) left. */
    private void promotedInLobby() throws Exception {
        adapter.join("0042");
        handshake(false);
        getLink().receive("HOST", "\"member\":1,\"term\":2,\"previous\":2,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":1,\"seq\":5,\"members\":[[1,\"Jo\",\"fileReady\",true,false],[2,\"Pat\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":1,\"rev\":2,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"create\"");
        for (org.json.JSONObject status : sent("STATUS")) getLink().receive("ACK", "\"id\":" + status.getLong("id")); // the fake room answers
    }

    @Test public void aRefusedCodeRequestIsTriedOnceMore() throws Exception {
        promotedInLobby();
        assertEquals(1,sent("INVITE").size());
        long first = sent("INVITE").get(0).getLong("id");
        getLink().receive("ERROR", "\"id\":" + first + ",\"reason\":\"throttled\",\"retryMs\":10000");
        live(10000);
        assertEquals(1,sent("INVITE").size());
        live(1000);
        assertEquals("once more past the cooldown",2,sent("INVITE").size());
        assertEquals(1,getLinks().size());
        long second = sent("INVITE").get(1).getLong("id");
        getLink().receive("ERROR", "\"id\":" + second + ",\"reason\":\"busy\",\"retryMs\":10000");
        live(30000);
        assertEquals("never a third",2,sent("INVITE").size());
        assertEquals("",ui.getState().getCode());
        getLink().receive("INVITATION", "\"code\":\"7310\",\"until\":1000000");
        assertEquals("7310",ui.getState().getCode());
    }

    @Test public void toggleWorksOverLeave() {
        RoomPlayerBridge actions = playFilm();
        mountLayer();
        press(KeyEvent.KEYCODE_BACK,false);
        press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,true);
        assertEquals(1,sent("PAUSE").size());
        assertEquals(RoomExit.Layer.LEAVE,session.getExit().getState().getLayer());
        timeline(6,"paused","pause",0,1,1,1,now()+1000,"watching",true);
        assertEquals(RoomExit.Layer.LEAVE,session.getExit().getState().getLayer());
    }

    @Test public void backOverTheRealLayerAsksAndStopSilencesWithoutAnotherKey() {
        playFilm();
        tick(1000);
        assertTrue(playing);
        RoomPlayLayer layer = mountLayer();
        press(KeyEvent.KEYCODE_BACK,false);
        assertEquals(RoomExit.Layer.LEAVE,session.getExit().getState().getLayer());
        assertTrue(layer.getOpen());
        assertTrue(playing);
        press(KeyEvent.KEYCODE_BACK,false);
        assertEquals(RoomExit.Layer.BASE,session.getExit().getState().getLayer());
        assertFalse(layer.getOpen());
        press(KeyEvent.KEYCODE_BACK,false);
        press(KeyEvent.KEYCODE_MEDIA_STOP,false);
        assertTrue(session.getClosed());
        assertFalse(playing);
        assertTrue(screen.isFinishing());
        assertNull(playUI.getState());
    }

    @Test public void holdPauseAuthorityAndHostRecoveryFollowTheServer() throws Exception {
        RoomPlayerBridge actions = playFilm();
        timeline(6,"hold","buffer",1000,1,1,2,now()+1000,"watching",true);
        assertEquals("Pat",playUI.getState().getHold().getWho().getName());
        assertEquals(10,playUI.getState().getHold().getSeconds());
        tick(1000);
        assertEquals(9,playUI.getState().getHold().getSeconds());
        actions.continueWithout();
        assertEquals(1,sent("CONTINUE").size());
        timeline(7,"paused","pause",1000,1,1,2,now()+1000,"watching",true);
        assertTrue(playUI.getState().getHold().getPaused());
        assertEquals("Pat",playUI.getState().getPausedBy().getWho().getName());
        timeline(8,"running","play",1000,1,1,2,now()+1000,"watching",true);
        assertNull(playUI.getState().getHold());
        assertEquals(NoticeKind.PLAYING,playUI.getState().getNotice().getKind());
        getLink().receive("HOST","\"member\":0,\"term\":2,\"previous\":1,\"until\":"+(now()+31000));
        getLink().receive("PEOPLE","\"g\":1,\"seq\":9,\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Pat\",\"watching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":8,\"mode\":\"running\",\"media\":1000,\"at\":1000,\"until\":80000,\"actor\":2,\"cause\":\"play\"");
        assertEquals(30,playUI.getState().getHostAway().getSeconds());
        assertFalse(playUI.getState().getCanSeek());
        timeline(9,"running","play",1500,2,3,2,now()+1000,"watching",true);
        assertEquals(NoticeKind.NEW_HOST,playUI.getState().getNotice().getKind());
        assertNull(playUI.getState().getHostAway());
        actions.remove(playUI.getState().getHost());
        assertTrue(sent("REMOVE").isEmpty());
        session.getPlayback().allowSeek();
        assertEquals(NoticeKind.ONLY_HOST,playUI.getState().getNotice().getKind());
    }

    @Test public void sourceDiagnosticsExposeOnlyKnownMessages() {
        int code = androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED;
        for (String message : List.of("Connection reset", "Connection reset\\nprivate", "arbitrary private detail")) {
            var error = androidx.media3.exoplayer.ExoPlaybackException.createForSource(new java.io.IOException(message), code);
            String safe = message.equals("Connection reset") ? message : error.getErrorCodeName();
            assertEquals("source class=ExoPlaybackException/IOException message="+safe+
                    " at=RoomAdapterTest.sourceDiagnosticsExposeOnlyKnownMessages posMs=371",
                PlayerActivityKt.roomSourceError(error,371));
        }
    }

    private String lastPhase() { return phases().get(phases().size()-1); }
    // The room's answer to this TV's last report, on the same timeline.
    private void back(String mine) { back(mine, "watching"); }
    private void back(String mine, String other) {
        ack();
        org.json.JSONObject at = session.getSnapshot().getState();
        getLink().receive("PEOPLE","\"g\":1,\"seq\":"+(++seq)+",\"members\":[[1,\"Jo\",\""+mine+"\","+
            !mine.equals("loading")+",true],[2,\"Pat\",\""+other+"\","+!other.equals("loading")+",true]]");
        try {
            getLink().receive("STATE","\"g\":1,\"rev\":"+at.getLong("rev")+",\"mode\":\""+at.getString("mode")+
                "\",\"media\":"+at.getLong("media")+",\"at\":"+at.getLong("at")+",\"until\":"+at.getLong("until")+
                ",\"actor\":"+at.getLong("actor")+",\"cause\":\""+at.getString("cause")+"\"");
        } catch (org.json.JSONException e) { throw new AssertionError(e); }
    }
    private int seq = 5, answered = 5;
    // Time with the link's heartbeat answered, or a long wait would read as a lost link.
    private void pass(long ms) {
        while (ms > 0) {
            long step = Math.min(ms, 50); // a late answer would read as a clock jump
            tick(step);
            ms -= step;
            int pings = sent("PING").size();
            if (pings > answered) getLink().pong((int) session.getSnapshot().getRev());
            answered = pings;
        }
    }

    // Pass 7, 9:01 PM, 9:10 PM and 9:11 PM: a file error reopened the copy and the room stood still
    // for 12.4, 12.1 and 7.7 s. The room is no longer asked to wait, and the copy opens ahead of it.
    @Test public void aFileErrorReopensTheSameRowAheadOfTheRoomAndAsksNobodyToWait() {
        playFilm();
        tick(1000);
        assertTrue(playing);
        RoomFile copy = getField(screen, "boundRoomFile");
        openingRow = null;
        session.getPlayback().ended(true);
        assertSame(copy.getSource().getStream(), openingRow);
        assertNull(session.getPlayback());
        assertEquals("loading", lastPhase());
        assertFalse(playing || playUI.getState().getRetry());
        back("loading");
        RoomPreparation check = new RoomPreparation(app, film, openingRow, session, session.getSnapshot(), screen,
            unused -> Unit.INSTANCE, unused -> Unit.INSTANCE);
        // No reopen measured yet on this TV: 6 s and a second ahead of where the room is now.
        position = check.reopenPosition();
        assertEquals(session.positionMs() + 7000, position);
        pass(6000);
        complete.invoke(prepared());
        assertEquals("fileReady", lastPhase());
        back("catching");
        assertNotNull(session.getPlayback());
        tick(999);
        assertFalse(playing);
        tick(1);
        assertTrue(playing);
        assertEquals(session.positionMs(), position);
        assertTrue(seeks.isEmpty());
        assertEquals("watching", lastPhase());
    }

    // Fix 17. What a tester's `am broadcast … WT_FAULT --es kind stall --ei seconds 8` does to a TV in
    // the film: the copy gives no bytes for 8 s, the player runs dry, and the room waits for this TV.
    // The fixture player has no loader of its own, so it is told it is buffering while a read is held.
    @Test public void aStagingStallStarvesThePlayerSoTheRoomHoldsAndShowsTheWait() throws Exception {
        RoomFaultTest.label(app, RoomFaultTest.STAGING);
        RoomFault.INSTANCE.install(app);
        playFilm();
        tick(3000);
        assertTrue(playing);
        androidx.media3.datasource.DataSource copy = RoomFaultTest.copy();
        RoomFault.INSTANCE.setClock(() -> now());
        boolean[] asked = {false};
        long[] began = {now()};
        RoomFault.INSTANCE.setNap(ms -> {
            if (!buffering) {
                buffering = true;
                runningFrom = 0; // a starved player stands where the fault's seek put it
                session.getPlayback().mediaChanged();
            }
            pass(ms);
            // The server's answer to this TV's buffering report: everyone waits for it.
            if (!asked[0] && phases().contains("buffering")) {
                asked[0] = true;
                assertEquals("the report waits out a 1.5 s blip", 1500L, now() - began[0]);
                ack();
                timeline(6,"hold","buffer",session.positionMs(),1,1,1,now()+1000,"buffering",true);
                assertFalse("the room's wait pauses the film", playing);
                assertEquals("Jo", playUI.getState().getHold().getWho().getName());
                assertEquals(10, playUI.getState().getHold().getSeconds());
            }
            return Unit.INSTANCE;
        });
        long room = session.positionMs();
        runningFrom = now() - room; // the fixture player is where the room is
        RoomFaultTest.adb(app, "stall", 8);
        // The buffer is let go: one seek half a second back makes the player ask for a new range.
        assertEquals(List.of(room - 500), seeks);
        long before = now();
        assertEquals(100, copy.read(new byte[100], 0, 100));
        assertEquals(8000, now() - before);
        assertTrue(asked[0]);
        assertNotNull("no reopen: the stall ended inside the wait", session.getPlayback());
        assertNull(openingRowAfterPlay());
        // Bytes again: the player fills, lands on the frame the room held and this TV says so.
        buffering = false;
        session.getPlayback().mediaChanged();
        tick(0);
        assertEquals(List.of(room - 500, room + 1500), seeks);
        tick(50);
        assertEquals("buffered", lastPhase());
    }

    // `--es kind drop`: the open copy fails as a source failing mid-film does, the player gives the
    // room the error, and the copy is reopened ahead of the room by fix 15's aim.
    @Test public void aStagingDropFailsTheCopyAndItReopensAheadOfTheRoomByItsAim() throws Exception {
        RoomFaultTest.label(app, RoomFaultTest.STAGING);
        RoomFault.INSTANCE.install(app);
        playFilm();
        tick(3000);
        RoomFile copy = getField(screen, "boundRoomFile");
        androidx.media3.datasource.DataSource bytes = RoomFaultTest.copy();
        openingRow = null;
        long at = session.positionMs();
        runningFrom = now() - at; // the fixture player is where the room is
        RoomFaultTest.adb(app, "drop", 0);
        assertEquals(List.of(at - 500), seeks);
        java.io.IOException failure = assertThrows(java.io.IOException.class, () -> bytes.read(new byte[100], 0, 100));
        // PlayerActivity's onPlayerError for a room film, with the error Media3 makes of that failure.
        var error = androidx.media3.exoplayer.ExoPlaybackException.createForSource(failure,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        assertTrue(PlayerActivityKt.roomSourceError(error, at).startsWith("source class=ExoPlaybackException/IOException message=ERROR_CODE_IO_UNSPECIFIED"));
        session.getPlayback().ended(true);
        assertSame(copy.getSource().getStream(), openingRow);
        assertEquals("loading", lastPhase());
        back("loading");
        RoomPreparation check = new RoomPreparation(app, film, openingRow, session, session.getSnapshot(), screen,
            unused -> Unit.INSTANCE, unused -> Unit.INSTANCE);
        assertEquals(session.positionMs() + 7000, check.reopenPosition()); // 6 s cold and a second
        session.getLandings().record(11279, true);
        session.getLandings().record(6236, true);
        assertEquals(session.positionMs() + 7236, check.reopenPosition()); // the middle of its opens and a second
        // The reopened copy is a new one: it reads, and the old one stays dead.
        assertEquals(100, RoomFaultTest.copy().read(new byte[100], 0, 100));
        assertThrows(java.io.IOException.class, () -> bytes.read(new byte[100], 0, 100));
        // The room is not playing on this player now: a fault sent meanwhile moves nothing on it.
        assertNull(session.getPlayback());
        RoomFaultTest.adb(app, "stall", 1);
        assertEquals(List.of(at - 500), seeks);
    }

    @Test public void withNobodyElseInTheFilmTheRoomIsAskedToHoldItsPlace() {
        playFilm();
        tick(1000);
        back("watching", "loading");
        session.getPlayback().ended(true);
        assertEquals("checking", lastPhase());
        RoomPreparation check = new RoomPreparation(app, film, openingRow, session, session.getSnapshot(), screen,
            unused -> Unit.INSTANCE, unused -> Unit.INSTANCE);
        // Pass 8, 11:41 PM: the open began before the hold arrived and aimed 13 s past the frame the
        // room then held, for a second landing back on it. It opens where the room is.
        assertEquals("running", session.getLobby().getMode());
        assertEquals(session.positionMs(), check.reopenPosition());
        getLink().receive("STATE","\"g\":1,\"rev\":6,\"mode\":\"hold\",\"media\":17343,\"at\":2100,\"until\":17100,\"actor\":1,\"cause\":\"continue\"");
        assertEquals(17343L, check.reopenPosition());
    }

    // Real streams drop more than once. Pass 14 item 5b: three quick tries (at once, after 1 and 2 s), then Source Unavailable
    // stays: the tries used to go on every 15 s and then every minute for good, each on a new decoder, with the remote
    // swallowed. Review 14: the card tries once more by itself 30 s on (a Wi-Fi dip, nobody near), and that is all. Retry on
    // the card is one more try by hand.
    @Test public void aCopyThatKeepsFailingIsTriedThreeTimesQuicklyThenSourceUnavailableStays() {
        RoomPlayerBridge actions = playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        long[] waits = {1000, 2000};
        for (int i = 0; i < waits.length; i++) {
            Function1<? super RoomFile, Unit> open = complete;
            complete.invoke(null);
            assertFalse("Source Unavailable only after the three quick tries", playUI.getState().getRetry());
            pass(waits[i] - 1);
            assertSame(open, complete);
            pass(1);
            assertNotSame(open, complete);
        }
        Function1<? super RoomFile, Unit> third = complete;
        complete.invoke(null);
        assertTrue("Source Unavailable", playUI.getState().getRetry());
        pass(29999);
        assertSame(third, complete);
        pass(1);
        assertNotSame("30 s on, one try more", third, complete);
        assertFalse(playUI.getState().getRetry());
        third = complete;
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        pass(60000);
        pass(60000);
        assertSame("nothing more is opened", third, complete);
        assertTrue(playUI.getState().getRetry());
        assertFalse(session.getClosed());
        assertEquals("loading", lastPhase());
        // Retry on the card: one more try, which plays.
        actions.retry();
        assertNotSame(third, complete);
        complete.invoke(prepared());
        back("catching");
        assertNotNull(session.getPlayback());
        assertFalse(playUI.getState().getRetry());
    }

    /** Review 14 (M1): only failed tries count. Four drops in a row whose reopens all play on for 10 s are each reopened at
     *  once, and three failed tries still end on the card. (A reopen that played used to count, and the fourth drop showed
     *  the card.) */
    @Test public void reopensThatPlayDoNotCountTowardTheCard() throws Exception {
        playFilm();
        tick(1000);
        for (int i = 1; i <= 4; i++) {
            Function1<? super RoomFile, Unit> open = complete;
            session.getPlayback().ended(true);
            assertNotSame("drop " + i + " is reopened at once", open, complete);
            assertFalse(playUI.getState().getRetry());
            back("loading");
            complete.invoke(prepared());
            back("catching");
            assertNotNull(session.getPlayback());
            runningFrom = session.getSnapshot().getState().getLong("at") - 1000; // this decoder now follows the room
            tick(100);
            back("watching");
            pass(RoomAdapter.HELD_MS);
        }
        session.getPlayback().ended(true);
        back("loading");
        complete.invoke(null);
        pass(1000);
        complete.invoke(null);
        pass(2000);
        assertFalse(playUI.getState().getRetry());
        complete.invoke(null);
        assertTrue("three failed tries: Source Unavailable", playUI.getState().getRetry());
    }

    /** Re-check 14 (M1): a copy that binds and never plays (still Catching Up 11 s on) is the decoder wedging too. Time since
     *  the bind never counts as working: the fourth failure ends on Source Unavailable. */
    @Test public void aCopyThatBindsAndNeverPlaysEndsOnTheCard() {
        playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        for (int i = 1; i <= 3; i++) {
            if (i > 1) alive(3000); // the try's wait, 1 or 2 s
            complete.invoke(prepared());
            back("catching");
            assertNotNull(session.getPlayback());
            alive(11000); // bound, never playing: this decoder stays behind the room (the room answers it all along)
            if (session.getPlayback() != null) session.getPlayback().ended(true);
            assertNull(session.getPlayback());
            assertEquals("failure " + (i + 1), i == 3, playUI.getState().getRetry());
        }
    }

    /** Re-check 14b: a copy that plays a second and then wedges (no frame, no bytes) fails at its stuck timer, more than 10 s
     *  after it first played. Only 10 s of play in one go counts as working: the fourth failure ends on Source Unavailable. */
    @Test public void aCopyThatPlaysASecondThenFreezesEndsOnTheCard() throws Exception {
        playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        for (int i = 1; i <= 3; i++) {
            if (i > 1) alive(3000); // the try's wait, 1 or 2 s
            complete.invoke(prepared());
            back("catching");
            runningFrom = session.getSnapshot().getState().getLong("at") - 1000; // this decoder now follows the room
            tick(100);
            back("watching");
            alive(1000);
            assertTrue("it plays a second", playing);
            position = now() - runningFrom; // then the decoder wedges on that frame, with nothing more coming
            runningFrom = 0;
            buffering = true;
            session.getPlayback().mediaChanged();
            alive(11000);
            if (session.getPlayback() != null) session.getPlayback().ended(true);
            assertNull(session.getPlayback());
            buffering = false;
            assertEquals("failure " + (i + 1), i == 3, playUI.getState().getRetry());
        }
    }

    /** A copy that binds and fails at once, again and again, is the decoder wedging: each of those binds is a failed try, and
     *  the fourth failure ends on Source Unavailable instead of reopening forever. */
    @Test public void aCopyThatBindsThenFailsAtOnceEndsOnTheCard() {
        playFilm();
        tick(1000);
        long[] waits = {0, 1000, 2000};
        for (long wait : waits) {
            Function1<? super RoomFile, Unit> open = complete;
            session.getPlayback().ended(true);
            back("loading");
            pass(wait);
            assertNotSame("reopened", open, complete);
            assertFalse(playUI.getState().getRetry());
            complete.invoke(prepared());
            back("catching");
            assertNotNull(session.getPlayback());
            pass(500); // fails well inside 10 s of the bind
        }
        Function1<? super RoomFile, Unit> last = complete;
        session.getPlayback().ended(true);
        assertTrue("the fourth failure: Source Unavailable", playUI.getState().getRetry());
        assertSame("no fourth reopen", last, complete);
    }

    /** Review 14 (S3): after Source Unavailable, the room's link coming back is one try more by itself, with the same row.
     *  Re-check 14 (S2), the blip: the link drops 10 s into the card's wait (which ends its 30 s try) and comes back; its try
     *  fails too, so the 30 s try is armed once more, and that is all. */
    @Test public void sourceUnavailableTriesOnceMoreWhenTheLinkComesBack() throws Exception {
        playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        Stream row = openingRow;
        complete.invoke(null);
        pass(1000);
        complete.invoke(null);
        pass(2000);
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        Function1<? super RoomFile, Unit> card = complete;
        org.json.JSONObject at = session.getSnapshot().getState();
        pass(10000);
        getLink().lose();
        tick(1300);
        getLink().grant();
        getLink().welcome(5);
        getLink().view(1,5);
        getLink().receive("HOST","\"member\":1,\"term\":1,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE","\"g\":1,\"seq\":"+(++seq)+",\"members\":[[1,\"Jo\",\"loading\",false,true],[2,\"Pat\",\"watching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":"+at.getLong("rev")+",\"mode\":\"running\",\"media\":"+at.getLong("media")+
            ",\"at\":"+at.getLong("at")+",\"until\":"+at.getLong("until")+",\"actor\":1,\"cause\":\"play\"");
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong((int)at.getLong("rev")); }
        assertNotSame("the link is back: one try", card, complete);
        assertSame(row, openingRow);
        card = complete;
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        pass(29999);
        assertSame(card, complete);
        pass(1);
        assertNotSame("30 s after the link's try: one more", card, complete);
        card = complete;
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        pass(30000);
        pass(60000);
        assertSame("and no more", card, complete);
    }

    @Test public void aCopyThatHeldAMinuteStartsItsQuickTriesAgain() throws Exception {
        playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        complete.invoke(null);
        pass(1000);
        complete.invoke(null);
        pass(2000);
        complete.invoke(prepared());
        back("catching");
        runningFrom = session.getSnapshot().getState().getLong("at") - 1000; // this decoder now follows the room
        tick(100);
        back("watching");
        pass(60000);
        assertTrue(playing);
        Function1<? super RoomFile, Unit> open = complete;
        session.getPlayback().ended(true);
        assertNotSame("tried at once, not after 15 s", open, complete);
        assertFalse(playUI.getState().getRetry());
    }

    @Test public void stopOnTheCardStillExits() {
        playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        complete.invoke(null);
        tick(1000);
        complete.invoke(null);
        tick(2000);
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        assertFalse(playing);
        press(KeyEvent.KEYCODE_MEDIA_STOP, false);
        assertTrue(session.getClosed());
        tick(15000);
        assertFalse(playing);
    }

    @Test public void retryEvidenceOnlyAppliesToTheBoundGuestRow() {
        adapter.join("0042");
        handshake(false);
        RoomFile base = prepared();
        Stream row = base.getSource().getStream();
        RoomIdentity.Copy proof = new RoomIdentity.Copy(film.getId(), row, base.getTiming(),
            new byte[0], new byte[16], "", null, 0L);
        RoomFile bound = new RoomFile(film, base.getSource(), base.getOpened(), base.getDecoder(),
            base.getProcessor(), null, true, base.getTiming(), proof);
        org.robolectric.util.ReflectionHelpers.setField(screen, "boundRoomFile", bound);
        for (Stream selected : List.of(row, source("Other").getStream())) {
            RoomPreparation check = new RoomPreparation(app, film, selected, session, session.getSnapshot(), screen,
                unused -> Unit.INSTANCE, unused -> Unit.INSTANCE);
            check.begin();
            check.cancel();
            assertSame(selected == row ? proof : null, getField(check, "chosen"));
        }
    }

    @Test public void guestReopenKeepsItsRowAndProofAndLandsAtTheLatestPause() {
        adapter.join("0042");
        handshake(false);
        RoomFile base = prepared();
        Stream row = base.getSource().getStream();
        RoomIdentity.Copy proof = new RoomIdentity.Copy(film.getId(), row, base.getTiming(),
            new byte[0], new byte[16], "", null, 0L);
        RoomFile copy = new RoomFile(film, base.getSource(), base.getOpened(), base.getDecoder(),
            base.getProcessor(), null, true, base.getTiming(), proof);
        complete.invoke(copy);
        timeline(5,"running","play",0,2,1,2,now()+1000,"watching",true);
        screen.setIntent(shadowOf(lobby.get()).getNextStartedActivity());
        adapter.bind(screen,adapter.take(screen));
        openingRow = null;
        session.getPlayback().ended(true);
        // Its own verified row again, never a new match that could find nothing and leave the room.
        assertSame(row,openingRow);
        assertEquals("loading",phases().get(phases().size()-1));
        assertFalse(playing || playUI.getState().getRetry());
        // The reopen takes the bound copy off the player. A second try still carries its proof.
        screen.roomDecoder$app();
        complete.invoke(null);
        tick(1000);
        assertSame(row,openingRow);
        assertSame(proof,screen.roomEvidence$app(row,session.getSnapshot()));
        timeline(7,"paused","pause",48471,2,1,2,now()+1000,"loading",false);
        RoomFile replacement = prepared();
        complete.invoke(replacement);
        timeline(8,"paused","pause",48471,2,1,2,now()+1000,"catching",true);
        tick(100);
        assertEquals(List.of(48471L),seeks);
        assertFalse(playUI.getState().getRetry());
    }

    @Test public void retryOnTheCardChecksAtOnceAndTheCardReturnsIfThatFailsToo() {
        RoomPlayerBridge actions = playFilm();
        tick(1000);
        session.getPlayback().ended(true);
        back("loading");
        complete.invoke(null);
        tick(1000);
        complete.invoke(null);
        tick(2000);
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        Function1<? super RoomFile, Unit> old = complete;
        actions.retry();
        assertNotSame(old,complete);
        assertFalse(playUI.getState().getRetry());
        old = complete;
        complete.invoke(null);
        assertTrue(playUI.getState().getRetry());
        assertFalse(session.getClosed());
        // Pass 14 item 5b: no automatic tries after it.
        pass(15000);
        pass(60000);
        assertSame(old,complete);
        assertTrue(playUI.getState().getRetry());
    }

    @Test public void refusedHostSeekShowsTheStaleNotice() {
        playFilm();
        tick(1000);
        Long id = session.getPlayback().seek(10000,false);
        assertNotNull(id);
        getLink().receive("ERROR","\"reason\":\"stale\",\"retryMs\":0,\"id\":"+id);
        assertEquals(NoticeKind.STALE_SEEK,playUI.getState().getNotice().getKind());
    }

    @Test public void playerQuestionsKeepPlayingUntilConfirmedEndAndStopDoesNotWait() {
        RoomPlayerBridge actions = playFilm();
        tick(1000);
        assertTrue(playing);
        actions.question();
        assertTrue(playing);
        assertEquals(RoomExit.Layer.LEAVE,session.getExit().getState().getLayer());
        actions.stay();
        assertEquals(RoomExit.Layer.BASE,session.getExit().getState().getLayer());
        actions.question();
        assertTrue(playing);
        actions.endRoom();
        assertFalse(playing);
        assertEquals(1,sent("END").size());
        press(KeyEvent.KEYCODE_MEDIA_STOP,false);
        assertTrue(session.getClosed());
        assertTrue(screen.isFinishing());
        assertNull(playUI.getState());
    }

    @Test public void reconnectAndTerminalRecoveryKeepTheVerifiedSoloChoice() {
        RoomPlayerBridge actions = playFilm();
        getLink().lose();
        assertEquals(Link.LOST,playUI.getState().getLink());
        assertSame(playUI.getState().getYou(), playUI.getState().getOff());
        assertEquals(Presence.RECONNECTING, playUI.getState().getOff().getPresence());
        tick(32000);
        assertEquals(Link.FAILED,playUI.getState().getLink());
        actions.continueAlone();
        assertTrue(playUI.getState().getAlone());
        assertTrue(playing);
        assertNull(getField(screen,"roomExit"));
        assertFalse(screen.isFinishing());
    }

    @Test public void stopSilencesSoloPlaybackWhileContinueAloneNoticeIsAttached() {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        tick(1000);
        assertTrue("the room started playback", playing);
        timeline(6, "paused", "pause", 0, 1, 1, 1, now() + 1000, "watching", true);
        tick(1000);
        assertFalse("the room paused playback", playing);

        press(KeyEvent.KEYCODE_BACK, false);
        View continueAlone = find(layer, screen.getString(R.string.rp_continue_alone));
        assertNotNull(continueAlone);
        assertTrue(continueAlone.performClick());
        assertTrue(session.getClosed());
        assertNull(getField(screen, "roomExit"));
        assertTrue("Continue Alone resumes playback", playing);
        assertFalse(screen.isFinishing());
        assertSame(layer, getField(screen, "room"));
        assertTrue(layer.isAttachedToWindow());
        assertEquals(NoticeKind.ALONE, playUI.getState().getNotice().getKind());

        // Send key-down before the Continue Alone notice goes away.
        assertTrue(screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP)));
        assertFalse("the first Stop down pauses the solo movie", playing);
        assertTrue(screen.isFinishing());
    }

    /** Fix 18: the host's End for Everyone in the movie ends the room and closes the player, with nothing left playing. */
    @Test public void endForEveryoneClosesTheHostsPlayerOnceTheRoomAnswers() {
        RoomPlayerBridge actions = playFilm();
        tick(1000);
        actions.question();
        actions.endRoom();
        assertEquals(1,sent("END").size());
        assertFalse(playing);
        assertFalse(screen.isFinishing());
        getLink().receive("CLOSED","\"reason\":\"ended\"");
        assertTrue(screen.isFinishing());
        assertFalse(playing);
        assertNull(playUI.getState());
        assertNull(ui.getState());
        assertNull(session.getExit());
        assertTrue(session.getClosed());
    }

    /** The guests' side of it: Room Closed ("The host ended the room."), the player still open, Continue Alone on offer. */
    @Test public void aGuestInTheMovieGetsRoomClosedWhenTheHostEndsIt() {
        RoomPlayerBridge actions = playFilm();
        tick(1000);
        getLink().receive("HOST","\"member\":2,\"term\":2,\"previous\":1,\"until\":0"); // Pat hosts now: this TV is a guest
        getLink().receive("PEOPLE","\"g\":1,\"seq\":6,\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Pat\",\"watching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":5,\"mode\":\"running\",\"media\":0,\"at\":1000,\"until\":81000,\"actor\":1,\"cause\":\"play\"");
        assertFalse(playUI.getState().getCanSeek());
        getLink().receive("CLOSED","\"reason\":\"ended\"");
        assertTrue(playUI.getState().getClosed());
        assertNull("not a connection card", playUI.getState().getLink());
        assertTrue(playUI.getState().getCanContinueAlone());
        assertFalse(screen.isFinishing());
        actions.continueAlone();
        assertTrue(playUI.getState().getAlone());
        assertTrue(playing);
        assertFalse(screen.isFinishing());
    }

    /** Pass 11: a host alone under a paused film was shown Connection Lost for a link that was back by itself, with no key. */
    @Test public void aLinkThatDropsUnderAPausedFilmIsOnlySaidAfterFourSeconds() {
        playFilm();
        android.os.Looper main = android.os.Looper.getMainLooper();
        timeline(6,"paused","pause",0,1,1,1,now()+1000,"watching",true);
        RoomPlay paused = playUI.getState();
        assertNotNull(paused.getPausedBy());
        getLink().lose();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(2500));
        assertSame("nothing on screen changed, so nothing is said yet", paused, playUI.getState());
        // Back by itself, as it was in two seconds on the TV: the paused film as it stood, and no "Back in the Room".
        tick(1300);
        getLink().grant();
        getLink().welcome(9);
        getLink().view(1,1);
        getLink().receive("HOST","\"member\":1,\"term\":2,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE","\"g\":1,\"seq\":9,\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Jo\",\"watching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":6,\"mode\":\"paused\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"pause\"");
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(6); }
        shadowOf(main).idleFor(java.time.Duration.ofMillis(5000));
        assertNull(playUI.getState().getLink());
        // Still out after four seconds: said, as before. Given up on meanwhile: said at once.
        getLink().lose();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(3900));
        assertNull(playUI.getState().getLink());
        shadowOf(main).idleFor(java.time.Duration.ofMillis(200));
        assertEquals(Link.LOST,playUI.getState().getLink());
        tick(31000);
        assertEquals(Link.FAILED,playUI.getState().getLink());
    }

    private static View find(View v, String words) {
        if (v instanceof android.widget.TextView && v.isShown() && words.contentEquals(((android.widget.TextView)v).getText())) return v;
        if (v instanceof android.view.ViewGroup) for (int i=0;i<((android.view.ViewGroup)v).getChildCount();i++) {
            View f = find(((android.view.ViewGroup)v).getChildAt(i),words);
            if (f != null) return f;
        }
        return null;
    }

    /** Back with the lost link said. This build says it in the "Reconnecting…" pill at the top, which has nothing to press, so
     *  Back always reaches the player ([saidInPill]: the pill must be up). The tests' "Connection Lost" names the old card, which
     *  is gone: the check below only makes sure it never comes back. */
    private void backOnLost(boolean saidInPill) {
        android.os.Looper main = android.os.Looper.getMainLooper();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(50)); // a card's window would be up
        android.app.Dialog card = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertFalse("no Connection Lost card",
            card != null && card.isShowing() && find(card.getWindow().getDecorView(),"Connection Lost") != null);
        if (saidInPill) assertNotNull("the Reconnecting… pill is up",find(mounted.get().getWindow().getDecorView(),"Reconnecting…"));
        press(KeyEvent.KEYCODE_BACK,false);
        shadowOf(main).idle();
    }

    /** A paused film whose link has been out [ms], with nothing yet said of it. */
    private RoomPlayLayer quietlyLost(boolean host, long ms) {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        if (!host) timeline(6,"running","play",0,2,2,2,now()+1000,"watching",true);
        timeline(7,"paused","pause",0,host?1:2,host?1:2,host?1:2,now()+1000,"watching",true);
        assertNotNull(playUI.getState().getPausedBy());
        getLink().lose();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms));
        assertNull(playUI.getState().getLink());
        assertEquals(RoomExit.Layer.RECONNECT,session.getExit().getState().getLayer());
        return layer;
    }

    /** Review of fix 20: Back in those four seconds left the room at once, with nothing on screen to say why. */
    @Test public void backWhileAHostsLostLinkIsNotYetSaidAsksLeaveRoom() {
        RoomPlayLayer layer = quietlyLost(true,1500);
        RoomPlayerBridge actions = (RoomPlayerBridge)playUI.getActions();
        press(KeyEvent.KEYCODE_BACK,false);
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
        assertTrue(layer.getOpen());
        for (String words : List.of("Leave Room?","After 30 seconds, the longest-joined guest still here will host.",
            "Stay","Leave Room","Continue Alone","End for Everyone")) assertNotNull(words,find(layer,words));
        assertNull("still nothing said of the link",playUI.getState().getLink());
        // End for Everyone cannot reach the room: Connection Lost says why, and the host is still in it.
        find(layer,"End for Everyone").performClick();
        assertEquals(Link.LOST,playUI.getState().getLink());
        assertTrue(sent("END").isEmpty());
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
        // A Back right behind the card is not lost and does not leave: it asks again.
        assertNull(find(layer,"Leave Room?"));
        backOnLost(true);
        assertNotNull(find(layer,"Leave Room?"));
        assertFalse(session.getClosed());
    }

    @Test public void backWhileAGuestsLostLinkIsNotYetSaidAsksLeaveRoom() {
        RoomPlayLayer layer = quietlyLost(false,1500);
        press(KeyEvent.KEYCODE_BACK,false);
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
        for (String words : List.of("Leave Room?","Everyone else can keep watching.","Stay","Leave Room","Continue Alone"))
            assertNotNull(words,find(layer,words));
        assertNull(find(layer,"End for Everyone"));
        // Back again is Stay: still in the room, and the lost link is said when its four seconds are up.
        press(KeyEvent.KEYCODE_BACK,false);
        assertFalse(layer.getOpen());
        assertFalse(session.getClosed());
        assertNull(playUI.getState().getLink());
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2600));
        assertEquals(Link.LOST,playUI.getState().getLink());
        assertFalse(screen.isFinishing());
    }

    @Test public void exitOnThatLeaveRoomLeaves() {
        RoomPlayLayer layer = quietlyLost(false,1500);
        press(KeyEvent.KEYCODE_BACK,false);
        find(layer,"Leave Room").performClick();
        assertTrue(session.getClosed());
        assertTrue(screen.isFinishing());
    }

    /** The link came back while Leave Room? was up: End for Everyone ends the room, as it says. */
    @Test public void endForEveryoneAskedWhileTheLinkWasOutEndsTheRoomOnceItIsBack() {
        RoomPlayLayer layer = quietlyLost(true,1500);
        press(KeyEvent.KEYCODE_BACK,false);
        tick(1300);
        getLink().grant();
        getLink().welcome(9);
        getLink().view(1,1);
        getLink().receive("HOST","\"member\":1,\"term\":2,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE","\"g\":1,\"seq\":9,\"members\":[[1,\"Jo\",\"watching\",true,true],[2,\"Jo\",\"watching\",true,true]]");
        getLink().receive("STATE","\"g\":1,\"rev\":7,\"mode\":\"paused\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"pause\"");
        for (int i=0;i<5;i++) { if (i>0) tick(150); getLink().pong(7); }
        assertEquals(RoomExit.Layer.BASE,session.getExit().getState().getLayer());
        assertNotNull("the question is still up",find(layer,"End for Everyone"));
        find(layer,"End for Everyone").performClick();
        assertEquals(1,sent("END").size());
    }

    /** Play in those four seconds did nothing, with nothing shown: the press is answered by saying the link is out. */
    @Test public void playWhileALostLinkIsNotYetSaidSaysItAtOnce() { saidAtOnce(false); }
    @Test public void okOverThePictureWhileALostLinkIsNotYetSaidSaysItAtOnce() { saidAtOnce(true); }

    private void saidAtOnce(boolean ok) {
        RoomPlayLayer layer = quietlyLost(true,1500);
        // OK over the picture is Play too. Its release finds the card up (this bare screen has no window to give it to).
        if (ok) assertTrue(screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER)));
        else press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,false);
        assertEquals(Link.LOST,playUI.getState().getLink());
        backOnLost(true);
        assertFalse("a Back right behind it does not leave",session.getClosed());
        assertNotNull("it asks",find(layer,"Leave Room?"));
        // Said once: the hold's own clock does not say it again or change the card.
        RoomPlay said = playUI.getState();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3000));
        assertSame(said,playUI.getState());
    }

    /** Pass 13: a Back in the first second of Connection Lost was swallowed. It asks Leave Room?, whenever it comes: with the
     *  card up at once (a film that was playing), or the moment it comes up after the four seconds. Host and guest. */
    @Test public void backRightBehindConnectionLostAsksLeaveRoom() {
        RoomPlayLayer layer = quietlyLost(false,3900);
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200));
        assertEquals(Link.LOST,playUI.getState().getLink());
        backOnLost(true);
        for (String words : List.of("Leave Room?","Stay","Leave Room","Continue Alone")) assertNotNull(words,find(layer,words));
        assertTrue("the remote on Stay",find(layer,"Stay").isFocused());
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
    }

    @Test public void backTheMomentAPlayingHostsLinkIsLostAsksLeaveRoom() {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        tick(1000);
        getLink().lose();
        assertEquals("a playing film's lost link is said at once",Link.LOST,playUI.getState().getLink());
        backOnLost(true);
        for (String words : List.of("Leave Room?","Stay","Leave Room","Continue Alone","End for Everyone"))
            assertNotNull(words,find(layer,words));
        assertTrue(find(layer,"Stay").isFocused());
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
    }

    /** Review of exp15: Back on Couldn't Reconnect (the link given up on) left the room at once. It asks Leave Room?, as the
     *  Reconnecting… pill does, with the remote on Stay. */
    @Test public void backOnCouldntReconnectAsksLeaveRoom() {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        tick(1000);
        getLink().lose();
        tick(32000);
        assertEquals(Link.FAILED,playUI.getState().getLink());
        assertEquals(RoomExit.Layer.CLOSED,((RoomExit)getField(screen,"roomExit")).getState().getLayer());
        press(KeyEvent.KEYCODE_BACK,false);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        for (String words : List.of("Leave Room?","Stay","Leave Room","Continue Alone")) assertNotNull(words,find(layer,words));
        // Pass 14, report item 5: this TV was the host. The room may have a new host by now and nothing can be sent: no End for
        // Everyone, and no host line.
        assertTrue(((RoomPlay)playUI.getState()).getCanSeek());
        assertNull("no End for Everyone",find(layer,"End for Everyone"));
        assertNull("no host line",find(layer,"After 30 seconds, the longest-joined guest still here will host."));
        assertNotNull(find(layer,"Everyone else can keep watching."));
        assertTrue("the remote on Stay",find(layer,"Stay").isFocused());
        assertNotNull("not out of the room",getField(screen,"roomExit"));
        assertFalse(screen.isFinishing());
        // Back again is Stay; then a stray OK over the picture takes nobody out of the room either.
        int sentBefore = getLink().getSent().size();
        press(KeyEvent.KEYCODE_BACK,false);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNull("Stay",find(layer,"Leave Room?"));
        assertTrue(screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER)));
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals("nothing sent",sentBefore,getLink().getSent().size());
        assertNotNull("still not out of the room",getField(screen,"roomExit"));
        assertFalse(screen.isFinishing());
    }

    /** Pass 14, report item 5: the host's Leave Room?, open while the link is out, is asked again without End for Everyone
     *  and the host line once the link is given up on (Couldn't Reconnect). */
    @Test public void aHostsLeaveRoomLosesEndForEveryoneWhenTheLinkIsGivenUp() {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        tick(1000);
        getLink().lose();
        backOnLost(false);
        assertNotNull(find(layer,"End for Everyone"));
        tick(32000);
        assertEquals(Link.FAILED,playUI.getState().getLink());
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNotNull(find(layer,"Leave Room?"));
        for (String words : List.of("Stay","Leave Room","Continue Alone")) assertNotNull(words,find(layer,words));
        assertNull(find(layer,"End for Everyone"));
        assertNull(find(layer,"After 30 seconds, the longest-joined guest still here will host."));
        assertFalse(screen.isFinishing());
    }

    /** Connection Lost said with no card over it (the card answered, or a screen that says it without one): Back reaches the
     *  player, which asks Leave Room? as the card's own Back does. It left the room at once. */
    @Test public void backOnThePlayerWhileConnectionLostIsSaidAsksLeaveRoom() {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        tick(1000);
        getLink().lose();
        android.os.Looper main = android.os.Looper.getMainLooper();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(50));
        android.app.Dialog card = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        if (card != null) card.dismiss(); // this build has no card here: the pill says it
        shadowOf(main).idle();
        assertFalse("no card",layer.getOpen());
        assertEquals(Link.LOST,playUI.getState().getLink());
        backOnLost(false);
        for (String words : List.of("Leave Room?","Stay","Leave Room","Continue Alone","End for Everyone"))
            assertNotNull(words,find(layer,words));
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
    }

    /** Pass 13: the film had been paused by a TV that had since left the room. It has no "Paused by" line, and its lost link
     *  was said at once, with the remote on Continue Alone: the tester's Back was swallowed and the OK after it left the room. */
    @Test public void aFilmPausedBySomeoneWhoHasLeftWaitsItsFourSecondsToo() {
        playFilm();
        RoomPlayLayer layer = mountLayer();
        timeline(7,"paused","pause",0,1,1,3,now()+1000,"watching",true);
        assertNull("nobody here paused it",playUI.getState().getPausedBy());
        RoomPlay paused = playUI.getState();
        getLink().lose();
        android.os.Looper main = android.os.Looper.getMainLooper();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(300));
        assertSame("nothing said yet",paused,playUI.getState());
        // The tester's keys: Back 0.3 s after the loss, Right three times, OK.
        press(KeyEvent.KEYCODE_BACK,false);
        assertNotNull(find(layer,"Leave Room?"));
        assertTrue(find(layer,"Stay").isFocused());
        find(layer,"End for Everyone").performClick();
        assertEquals("End for Everyone says the link is out",Link.LOST,playUI.getState().getLink());
        assertTrue(sent("END").isEmpty());
        assertFalse(session.getClosed());
        assertFalse(screen.isFinishing());
    }

    @Test public void thatFilmsLostLinkIsSaidAtFourSeconds() {
        playFilm();
        timeline(7,"paused","pause",0,1,1,3,now()+1000,"watching",true);
        getLink().lose();
        android.os.Looper main = android.os.Looper.getMainLooper();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(3900));
        assertNull(playUI.getState().getLink());
        shadowOf(main).idleFor(java.time.Duration.ofMillis(200));
        assertEquals(Link.LOST,playUI.getState().getLink());
    }

    /** Pass 13: a seek the room cannot take must not say the lost link before its four seconds: only Play and End for Everyone do. */
    @Test public void aSeekWhileALostLinkIsNotYetSaidDoesNotSayIt() {
        quietlyLost(true,1500);
        RoomPlay paused = playUI.getState();
        screen.getWindow().getDecorView(); // Left and Right go on to the player's own window
        for (int code : List.of(KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                KeyEvent.KEYCODE_MEDIA_REWIND,KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD)) {
            screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));
            screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));
            assertSame(KeyEvent.keyCodeToString(code),paused,playUI.getState());
        }
        assertTrue(sent("SEEK").isEmpty() && sent("SKIP").isEmpty());
        android.os.Looper main = android.os.Looper.getMainLooper();
        shadowOf(main).idleFor(java.time.Duration.ofMillis(2300));
        assertNull("still its four seconds",playUI.getState().getLink());
        shadowOf(main).idleFor(java.time.Duration.ofMillis(300));
        assertEquals(Link.LOST,playUI.getState().getLink());
        assertFalse(session.getClosed());
    }

    @Test public void endedRoomLeavesRecoveryOnScreenUntilExit() {
        RoomPlayerBridge actions = playFilm();
        getLink().receive("CLOSED","\"reason\":\"ended\"");
        assertTrue(playUI.getState().getClosed());
        assertFalse(playing);
        assertFalse(screen.isFinishing());
        actions.leave();
        assertTrue(screen.isFinishing());
        assertNull(playUI.getState());
    }

    private ActivityController<MovieFinishedActivity> finishMovie() {
        host();
        timeline(5, "running", "play", 0, 1, 1, 1, now()+1000, "watching", true);
        screen.setIntent(shadowOf(lobby.get()).getNextStartedActivity());
        adapter.bind(screen,adapter.take(screen));
        RoomExit old = session.getExit();
        session.getSocial().safeAreas(false, true);
        getLink().receive("REACTION", "\"seq\":11,\"member\":2,\"name\":\"Pat\",\"emoji\":2");
        getLink().receive("REACTION", "\"seq\":12,\"member\":1,\"name\":\"Jo\",\"emoji\":2");
        tick(1500);
        assertTrue(session.getSocial().getReactions().isEmpty());
        getLink().receive("STATE", "\"g\":1,\"rev\":6,\"mode\":\"finished\",\"media\":80000,\"at\":0,\"until\":600000,\"actor\":1,\"cause\":\"finish\"");
        assertTrue(screen.isFinishing());
        old.exit(); // destruction of the old player after ownership has passed
        assertFalse(session.getClosed());
        assertFalse(playing);
        assertEquals(1,released);
        assertEquals(List.of(new kotlin.Pair<>(2, 2)), ui.getState().getFinished().getReactions());
        Intent done = shadowOf(screen).getNextStartedActivity();
        assertEquals(MovieFinishedActivity.class.getName(), done.getComponent().getClassName());
        ActivityController<MovieFinishedActivity> page = Robolectric.buildActivity(MovieFinishedActivity.class, done).setup();
        lobby.pause().stop().destroy();
        lobby = null;
        assertFalse(getLink().getStopped());
        return page;
    }

    @Test public void finishedHostCanCancelThenCommitOnlyThePreparedNextMovie() throws Exception {
        ActivityController<MovieFinishedActivity> page = finishMovie();
        page.get().getWindow().getDecorView().findViewWithTag("again").performClick();
        assertEquals(RoomMoviePicker.Step.INPUT, ui.getPicker().getStep());
        adapter.cancelPicker();
        assertNull(ui.getPicker());
        Meta second = new Meta(new org.json.JSONObject().put("id","tt1234568").put("type","movie")
            .put("name","Two").put("releaseInfo","2010"), null);
        session.getExit().openPicker((query, done) -> {
            done.invoke(List.of(second));
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        });
        adapter.findMovie("Two");
        adapter.pickMovie(ui.getPicker(),0);
        adapter.movieFiles(ui.getPicker());
        Intent list = shadowOf(page.get()).getNextStartedActivity();
        assertEquals(StreamsActivity.class.getName(), list.getComponent().getClassName());
        assertEquals("tt1234568",list.getStringExtra("id"));
        adapter.useFile(source("Second").getStream());
        assertEquals(RoomMoviePicker.Step.PREPARING, ui.getPicker().getStep());
        adapter.pickerBack();
        complete.invoke(prepared());
        assertEquals(2, released);
        assertTrue(sent("SET_TITLE").isEmpty());
        adapter.useFile(source("Second").getStream());
        complete.invoke(null);
        assertEquals(RoomMoviePicker.Step.FAILED, ui.getPicker().getStep());
        adapter.useFile(source("Second").getStream());
        RoomFile next = new RoomFile(new RoomMovie("tt1234568","Two",null,List.of(),null,null),
            source("Second"),new Opened("", Map.of(), null, 8000, () -> { released++; return Unit.INSTANCE; }),
            getField(screen,"player"),new DialogueAudioProcessor(),null,true,new RoomTiming(90000,23976),null);
        complete.invoke(next);
        assertEquals(RoomMoviePicker.Step.CONFIRM, ui.getPicker().getStep());
        assertTrue(sent("SET_TITLE").isEmpty());
        adapter.useMovie(ui.getPicker());
        assertEquals(1,sent("SET_TITLE").size());
        assertEquals(RoomMoviePicker.Step.SENDING, ui.getPicker().getStep());
        getLink().receive("TITLE", "\"movie\":\"tt1234568\",\"g\":2,\"duration\":90000,\"fpsMilli\":23976");
        getLink().receive("HOST", "\"member\":1,\"term\":1,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":6,\"members\":[[1,\"Jo\",\"fileReady\",true,false],[2,\"Pat\",\"joined\",false,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":7,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":1,\"cause\":\"title\"");
        assertSame(next, getField(adapter, "file"));
        assertNull(ui.getPicker());
        assertNull(ui.getState().getFinished());
        assertTrue(session.getSocial().tally().isEmpty());
        assertEquals(RoomLobby.Change.MOVIE,ui.getState().getChange());
        assertEquals("Two",ui.getState().getTitle());
        assertEquals(LobbyActivity.class.getName(),shadowOf(page.get()).getNextStartedActivity().getComponent().getClassName());
        lobby = Robolectric.buildActivity(LobbyActivity.class).setup();
        page.pause().stop().destroy();
        assertFalse(getLink().getStopped());
        tick(5000);
        assertNull(ui.getState().getChange());
        assertEquals(2,released);
    }

    @Test public void activePlayerFollowsANewTitleWithoutTheFirstFilmsProgress() throws Exception {
        ActivityController<MovieFinishedActivity> page = finishMovie();
        getLink().receive("TITLE", "\"movie\":\"tt1234568\",\"g\":2,\"duration\":90000,\"fpsMilli\":23976");
        getLink().receive("HOST", "\"member\":2,\"term\":2,\"previous\":1,\"until\":0");
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":5,\"members\":[[1,\"Jo\",\"joined\",false,false],[2,\"Jo\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":7,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":2,\"cause\":\"title\"");
        lobby = Robolectric.buildActivity(LobbyActivity.class,shadowOf(page.get()).getNextStartedActivity()).setup();
        page.pause().stop().destroy();
        decoder();
        RoomMovie second = new RoomMovie("tt1234568","Two",null,List.of(),null,null);
        decoderDuration = 90000L;
        RoomFile fresh = new RoomFile(second, source("Second"), new Opened("",Map.of(),null,8000,
            () -> { released++; return Unit.INSTANCE; }), getField(screen,"player"),new DialogueAudioProcessor(),null,
            true,new RoomTiming(90000, 23976), null);
        complete.invoke(fresh);
        assertNull(session.getPlayback());
        assertTrue(sent("READY").isEmpty());
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":6,\"members\":[[1,\"Jo\",\"fileReady\",false,false],[2,\"Jo\",\"fileReady\",true,false]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":7,\"mode\":\"lobby\",\"at\":0,\"media\":0,\"until\":80000,\"actor\":2,\"cause\":\"title\"");
        adapter.toggleReady(ui.getState());
        assertEquals(2,sent("READY").get(0).getLong("g"));
        getLink().receive("PEOPLE", "\"g\":2,\"seq\":7,\"members\":[[1,\"Jo\",\"fileReady\",true,true],[2,\"Jo\",\"fileReady\",true,true]]");
        getLink().receive("STATE", "\"g\":2,\"rev\":8,\"mode\":\"paused\",\"at\":0,\"media\":0,\"until\":0,\"actor\":2,\"cause\":\"pause\"");
        assertFalse(playing);
        screen.setIntent(shadowOf(lobby.get()).getNextStartedActivity());
        adapter.bind(screen,adapter.take(screen));
        assertNotNull(session.getPlayback());
        assertSame(fresh.getSource(), ((List<?>)getField(screen,"sources")).get(0));
        assertEquals(second.getId(),screen.getIntent().getStringExtra("id"));
        assertEquals(second.getId(),screen.getIntent().getStringExtra("videoId"));
        assertEquals("Two",ui.getState().getTitle());
        press(KeyEvent.KEYCODE_MEDIA_STOP,false);
        assertEquals(2,released);
    }
}
