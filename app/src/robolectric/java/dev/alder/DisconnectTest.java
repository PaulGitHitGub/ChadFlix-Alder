package dev.alder;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class, qualifiers="en-rUS")
public class DisconnectTest {
    @Test public void fullSearchPoolDoesNotQueueDisconnect() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor)Executors.newFixedThreadPool(8);
        Handler main = new Handler(Looper.getMainLooper());
        List<AiSection> sections = new ArrayList<>();
        List<Socket> clients = new ArrayList<>();
        AtomicInteger deliveries = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0,16,InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(4000);
            Addon addon = new Addon(new JSONObject().put("transportUrl","http://127.0.0.1:"+server.getLocalPort()));
            for(int i=0;i<8;i++) {
                AiSection row = new AiSection(new Addon.Catalog(addon,"movie","fixture"+i,"Fixture",false,List.of(),Map.of()), null);
                sections.add(row);
                row.load(main,pool,"fixture",items -> { deliveries.incrementAndGet(); return kotlin.Unit.INSTANCE; });
                Socket client = server.accept();
                clients.add(client);
                client.setSoTimeout(3000);
                var in = new BufferedReader(new InputStreamReader(client.getInputStream()));
                while(!in.readLine().isEmpty()) {}
            }
            assertEquals(8,pool.getActiveCount());
            for (AiSection row : sections) {
                row.cancel();
                assertFalse(row.getLoading());
            }
            assertTrue(pool.getQueue().isEmpty());
            for (Socket client : clients) assertEquals(-1,client.getInputStream().read());
        } finally {
            for (Socket client : clients) client.close();
            pool.shutdownNow();
        }
        assertTrue(pool.awaitTermination(5,TimeUnit.SECONDS));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0,deliveries.get());
    }
}
