package dev.alder;

import android.app.Application;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=29, application=Application.class)
public class RoomSocketTest {
    @Test public void requireExactProtocolAndRejectBinaryAndOversize() {
        List<String> events = new ArrayList<>();
        RoomSocket link = new RoomSocket(RuntimeEnvironment.getApplication(), "https://fixture.invalid",
            new RoomLink.Events() {
                public void upgraded() { events.add("up"); }
                public void lost() { events.add("lost"); }
                public void text(String text) { events.add("text"); }
            });
        WebSocket fake = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{ WebSocket.class }, (proxy, method, args) -> null);
        try {
            Response.Builder response = new Response.Builder().request(new Request.Builder()
                .url("https://fixture.invalid/socket").build()).protocol(Protocol.HTTP_1_1).code(101).message("OK");
            link.onOpen(fake, response.build());
            link.onOpen(fake, response.header("Sec-WebSocket-Protocol", "wt1").build());
            link.onOpen(fake, response.addHeader("Sec-WebSocket-Protocol", "other").build());
            link.onMessage(fake, "small");
            link.onMessage(fake, "界".repeat(700));
            link.onMessage(fake, okio.ByteString.EMPTY);
            assertEquals(List.of("lost", "up", "lost", "text", "lost", "lost"), events);
            assertNotNull(RoomWire.INSTANCE.decode("{\"v\":1,\"type\":\"ACK\",\"id\":1}"));
            assertNull(RoomWire.INSTANCE.decode("{\"v\":1,\"type\":\"ACK\",\"id\":1,\"id\":2}"));
        } finally {
            link.stop(false);
        }
    }

    @Test public void startupRemovedAndExplicitInitializationSupportsLocalRequests() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        assertNull(app.getPackageManager().resolveContentProvider(app.getPackageName() + ".androidx-startup", 0));
        RoomSocket link = new RoomSocket(app, "https://fixture.invalid", new RoomLink.Events() {
            public void upgraded() { fail(); }
            public void lost() { fail(); }
            public void text(String text) { fail(); }
        });
        try {
            Field field = RoomSocket.class.getDeclaredField("client");
            field.setAccessible(true);
            OkHttpClient client = (OkHttpClient) field.get(link);
            assertFalse(client.followRedirects());
            assertFalse(client.retryOnConnectionFailure());
            assertEquals(10000, client.callTimeoutMillis());
            assertNull(client.cache());
            // The interceptor returns before DNS. Exercise the Android asset path that needs a Context.
            Request req = new Request.Builder().url("https://tv.example.org/open").build();
            assertEquals("example.org", req.url().topPrivateDomain());
            OkHttpClient local = client.newBuilder().addInterceptor(chain ->
                new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                    .message("OK").body(ResponseBody.create(null, "local")).build()
            ).build();
            try (Response result = local.newCall(req).execute()) {
                assertEquals("local", result.body().string());
            }
        } finally {
            link.stop(false);
        }
    }
}
