package dev.alder;

import android.app.Application;
import android.content.Intent;
import android.os.Looper;
import android.widget.LinearLayout;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getStaticField;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, application = Application.class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
public class LetterboxdPosterTest {
    private final ThreadPoolExecutor pool = getStaticField(Images.class, "pool");

    private void await(BooleanSupplier ready) throws Exception {
        for (int i = 0; i < 300 && !ready.getAsBoolean(); i++) {
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertTrue(ready.getAsBoolean());
    }

    private void checkFront(LinearLayout grid, int index, int column) {
        LinearLayout row = (LinearLayout) grid.getChildAt(index);
        assertSame(row.getChildAt(column), grid.findFocus());
        Set<ImageVariant> tags = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < row.getChildCount(); i++)
            assertTrue(tags.add(((MediaCardView) row.getChildAt(i)).getPosterRequest()));
        assertSame(((MediaCardView) grid.findFocus()).getPosterRequest(), ((ImageJob) pool.getQueue().element()).getRequest());
        for (Runnable job : pool.getQueue()) {
            if (tags.isEmpty()) break;
            assertTrue(tags.remove(((ImageJob) job).getRequest()));
        }
        assertTrue(tags.isEmpty());
    }

    @Test public void entryRowChangePageAppendAndReversal() throws Exception {
        new android.app.Instrumentation().setInTouchMode(false);
        Application app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit();
        Http.INSTANCE.setSaved(new File(app.getCacheDir(), "answers"));
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(3000);
        String base = "http://127.0.0.1:" + server.getLocalPort();
        String url = base + "/manifest.json";
        var catalog = new JSONObject().put("id", "list").put("type", "movie").put("extraSupported", new JSONArray().put("skip"));
        var manifest = new JSONObject().put("id", "community.stremboxd").put("catalogs", new JSONArray().put(catalog));
        var addon = new JSONObject().put("transportUrl", url).put("manifest", manifest);
        Http.INSTANCE.keep("https://api.strem.io/api/addonCollectionGet",
            new JSONObject().put("type", "AddonCollectionGet").put("authKey", "fixture").put("update", true).toString(),
            new JSONObject().put("result", new JSONObject().put("addons", new JSONArray().put(addon))).toString());
        JSONArray first = new JSONArray(), next = new JSONArray();
        for (int i = 0; i < 108; i++) (i < 100 ? first : next).put(new JSONObject().put("id", "local" + i)
            .put("type", "movie").put("name", "Movie " + i).put("poster", base + "/art/" + i));
        Http.INSTANCE.keep(base + "/catalog/movie/list.json", null, new JSONObject().put("metas", first).toString());
        byte[] page = new JSONObject().put("metas", next).toString().getBytes();
        CountDownLatch busy = new CountDownLatch(Images.THREADS), release = new CountDownLatch(1);
        var intent = new Intent(app, LetterboxdListActivity.class).putExtra("addon", url)
            .putExtra("catalog", "list").putExtra("type", "movie").putExtra("name", "Fixture");
        try (server; var controller = Robolectric.buildActivity(LetterboxdListActivity.class, intent)) {
            for (int i = 0; i < Images.THREADS; i++) pool.execute(() -> {
                busy.countDown();
                try { release.await(15, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            assertTrue(busy.await(3, TimeUnit.SECONDS));
            LinearLayout grid = controller.setup().get().getResults();
            await(() -> grid.getChildCount() == 12);
            checkFront(grid, 0, 0);
            Object[] order = pool.getQueue().toArray();
            assertTrue(((LinearLayout) grid.getChildAt(0)).getChildAt(3).requestFocus());
            assertArrayEquals(order, pool.getQueue().toArray());
            for (int index : new int[]{1, 10, 9}) {
                assertTrue(((LinearLayout) grid.getChildAt(index)).getChildAt(3).requestFocus());
                checkFront(grid, index, 3);
                if (index == 10) {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    boolean sent = false;
                    while (!sent && System.nanoTime() < deadline) try (Socket client = server.accept()) {
                        client.setSoTimeout(3000);
                        var headers = new BufferedReader(new InputStreamReader(client.getInputStream()));
                        String request = headers.readLine();
                        if (request == null) continue;
                        while (!headers.readLine().isEmpty()) {}
                        var out = client.getOutputStream();
                        if (!request.startsWith("GET /catalog/movie/list/skip=100.json ")) {
                            out.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".getBytes());
                            continue;
                        }
                        out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: " + page.length + "\r\n\r\n").getBytes());
                        out.write(page);
                        sent = true;
                    }
                    assertTrue("Expected the second catalog page request", sent);
                    await(() -> ((LinearLayout) grid.getChildAt(11)).getChildCount() == 9);
                    checkFront(grid, index, 3);
                }
            }
        } finally {
            pool.getQueue().clear();
            release.countDown();
        }
    }
}
