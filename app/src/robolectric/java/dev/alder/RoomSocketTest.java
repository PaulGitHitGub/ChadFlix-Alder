package dev.alder;

import android.app.Application;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import kotlin.Lazy;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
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
        RoomSocket link = new RoomSocket(RoomSocket.Companion.client(RuntimeEnvironment.getApplication()), "https://fixture.invalid",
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
        Lazy<OkHttpClient> http = RoomSocket.Companion.client(app);
        RoomSocket link = new RoomSocket(http, "https://fixture.invalid", new RoomLink.Events() {
            public void upgraded() { fail(); }
            public void lost() { fail(); }
            public void text(String text) { fail(); }
        });
        try {
            assertFalse(http.isInitialized());
            OkHttpClient client = CompletableFuture.supplyAsync(http::getValue).get(5, TimeUnit.SECONDS);
            assertEquals(List.of(Protocol.HTTP_1_1), client.protocols());
            assertFalse(client.followRedirects());
            assertFalse(client.retryOnConnectionFailure());
            assertEquals(10000, client.callTimeoutMillis());
            assertNull(client.cache());
            // No cookies or domain lookups. The interceptor returns before DNS.
            Request req = new Request.Builder().url("https://tv.example.org/open").build();
            assertSame(okhttp3.CookieJar.NO_COOKIES, client.cookieJar());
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

    // A newer TV must not send an older service a field it drops the seat for.
    @Test public void theOpenReplySaysWhatTheServiceTakesAndAnOlderOneSaysNothing() throws Exception {
        OkHttpClient base = RoomSocket.Companion.client(RuntimeEnvironment.getApplication()).getValue();
        for (String header : new String[]{ "2", null, "new" }) {
            OkHttpClient client = base.newBuilder().addInterceptor(chain -> {
                Response.Builder reply = new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(null, "{}"));
                return (header == null ? reply : reply.header("Wire-Level", header)).build();
            }).build();
            CompletableFuture<String> body = new CompletableFuture<>();
            RoomSocket link = new RoomSocket(kotlin.LazyKt.lazyOf(client), "https://fixture.invalid", new RoomLink.Events() {
                public void upgraded() { fail(); }
                public void lost() { body.complete("lost"); }
                public void text(String text) { body.complete(text); }
            });
            try {
                assertEquals(1, link.getLevel());
                link.post("{}");
                assertEquals("{}", body.get(5, TimeUnit.SECONDS));
                assertEquals("2".equals(header) ? 2 : 1, link.getLevel());
            } finally {
                link.stop(false);
            }
        }
    }

    @Test public void webSocketOpensWithoutPublicSuffixAsset() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        assertFalse(List.of(app.getAssets().list("")).contains("PublicSuffixDatabase.list"));
        OkHttpClient client = RoomSocket.Companion.client(app).getValue();
        CompletableFuture<Integer> opened = new CompletableFuture<>();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(5000);
            Request request = new Request.Builder().url("ws://127.0.0.1:" + server.getLocalPort() + "/socket").build();
            WebSocket socket = client.newWebSocket(request, new WebSocketListener() {
                @Override public void onOpen(WebSocket ws, Response response) { opened.complete(response.code()); }
                @Override public void onFailure(WebSocket ws, Throwable error, Response response) {
                    opened.completeExceptionally(error);
                }
            });
            try (var peer = server.accept()) {
                peer.setSoTimeout(5000);
                var reader = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                String line, key = null;
                while ((line = reader.readLine()) != null && !line.isEmpty()) {
                    if (line.startsWith("Sec-WebSocket-Key: ")) key = line.substring(19);
                }
                assertNotNull(key);
                String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
                peer.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\n" +
                    "Upgrade: websocket\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                assertEquals(Integer.valueOf(101), opened.get(5, TimeUnit.SECONDS));
            } finally {
                socket.cancel();
            }
        }
    }

    @Test public void immediateLeaveAndDropCloseOffMainAndReuseSessionClient() throws Exception {
        Thread main = Thread.currentThread();
        Lazy<OkHttpClient> http = RoomSocket.Companion.client(RuntimeEnvironment.getApplication());
        OkHttpClient client = CompletableFuture.supplyAsync(http::getValue).get(5, TimeUnit.SECONDS);
        for (boolean leave : new boolean[]{true, false}) {
            RoomSocket link = new RoomSocket(http, "https://fixture.invalid", new RoomLink.Events() {
                public void upgraded() {}
                public void lost() { fail(); }
                public void text(String text) { fail(); }
            });
            CompletableFuture<String> closed = new CompletableFuture<>();
            WebSocket ws = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class[]{WebSocket.class}, (proxy, method, args) -> {
                    closed.complete(Thread.currentThread() == main ? "main" : method.getName());
                    return true;
                });
            Field socket = RoomSocket.class.getDeclaredField("socket");
            socket.setAccessible(true);
            socket.set(link, ws);
            try (Response response = new Response.Builder().request(new Request.Builder()
                    .url("https://fixture.invalid/socket").build()).protocol(Protocol.HTTP_1_1)
                    .code(101).message("OK").header("Sec-WebSocket-Protocol", "wt1").build()) {
                link.onOpen(ws, response);
                link.stop(leave);
            }
            assertEquals(leave ? "close" : "cancel", closed.get(5, TimeUnit.SECONDS));
            assertSame(client, http.getValue());
            assertFalse(client.dispatcher().executorService().isShutdown());
        }
    }
}
