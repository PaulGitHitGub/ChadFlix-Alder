package dev.alder

import android.content.Context
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.util.concurrent.TimeUnit

internal interface RoomLink {
    interface Events {
        fun text(value: String)
        fun upgraded()
        fun lost()
    }
    /** What the service said it accepts on its reply to POST /open. An older one says nothing. */
    val level: Int get() = 1
    fun post(body: String)
    fun upgrade(route: String, slot: String)
    fun send(text: String): Boolean
    fun stop(leave: Boolean)
    /** POST /recap with [body] ([RoomSession.recapPost]); [done], on a network thread, hears the recap or null. */
    fun recap(body: String, done: (String?) -> Unit) = done(null)
}

/** Owned by one connection attempt. Callbacks never forward HTTP bodies on error or exception details. */
internal class RoomSocket(private val http: Lazy<OkHttpClient>, origin: String, private val events: RoomLink.Events) :
    WebSocketListener(), RoomLink {
    private val base = origin.toHttpUrl().also {
        require(it.isHttps && it.encodedPath == "/" && it.query == null && it.fragment == null &&
            it.username.isEmpty() && it.password.isEmpty())
    }
    @Volatile private var stopped = false
    @Volatile private var call: Call? = null
    private var socket: WebSocket? = null
    @Volatile override var level = 1
        private set

    companion object {
        private const val RECAP_REPLY = 8192L
        fun client(app: Context) = lazy {
            OkHttp.initialize(app.applicationContext)
            OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1)).connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(10, TimeUnit.SECONDS).webSocketCloseTimeout(1, TimeUnit.SECONDS)
                .build()
        }
    }

    private fun request(path: String) = Request.Builder().url(base.newBuilder().addPathSegment(path).build())
        .header("User-Agent", "TV/1").header("Cache-Control", "no-store")

    override fun post(body: String) {
        Screen.pool.execute {
            if (!stopped) try { open(body) } catch (_: Exception) { events.lost() }
        }
    }

    private fun open(body: String) {
        val req = request("open").post(body.toRequestBody("application/json".toMediaType())).build()
        val opening = http.value.newCall(req)
        call = opening
        if (stopped) return opening.cancel()
        opening.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = events.lost()
            override fun onResponse(call: Call, response: Response) {
                val text = try {
                    response.use {
                        val source = it.body.source()
                        if (it.code != 200 || source.request(RoomWire.LIMIT + 1L)) return events.lost()
                        level = it.header("Wire-Level")?.toIntOrNull() ?: 1
                        source.readByteArray().decodeToString(throwOnInvalidSequence = true)
                    }
                } catch (_: IOException) { return events.lost() }
                events.text(text)
            }
        })
    }

    // The model may take 20 s: this one call waits 25. Its reply is 700 characters at most, up to 4 bytes each, in JSON.
    override fun recap(body: String, done: (String?) -> Unit) {
        val req = request("recap").post(body.toRequestBody("application/json".toMediaType())).build()
        http.value.newBuilder().callTimeout(25, TimeUnit.SECONDS).build().newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done(null)
            override fun onResponse(call: Call, response: Response) = done(try {
                response.use {
                    val source = it.body.source()
                    if (it.code != 200 || source.request(RECAP_REPLY + 1L)) null
                    else org.json.JSONObject(source.readByteArray().decodeToString(throwOnInvalidSequence = true))
                        .opt("recap").let { r -> r as? String }?.trim()
                        ?.takeIf { r -> r.isNotEmpty() && r.codePointCount(0, r.length) <= RecapText.MAX_RECAP_CHARS }
                }
            } catch (_: Exception) { null })
        })
    }

    override fun upgrade(route: String, slot: String) {
        check(call != null && socket == null)
        call = null
        val req = request("socket").header("Sec-WebSocket-Protocol", "wt1, $route, $slot").build()
        socket = http.value.newWebSocket(req, this)
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (response.headers.values("Sec-WebSocket-Protocol") == listOf("wt1")) events.upgraded()
        else events.lost()
    }
    override fun onMessage(webSocket: WebSocket, text: String) {
        if (text.length > RoomWire.LIMIT || text.toByteArray().size > RoomWire.LIMIT) events.lost()
        else events.text(text)
    }
    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = events.lost()
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = events.lost()
    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = events.lost()
    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = events.lost()
    override fun send(text: String) = socket?.send(text) == true

    override fun stop(leave: Boolean) {
        stopped = true
        val opening = call
        val ws = socket
        call = null
        socket = null
        if (opening == null && ws == null) return
        // Cancellation itself can close a TLS socket. Never run it on the activity thread.
        http.value.dispatcher.executorService.execute {
            opening?.cancel()
            if (!leave || ws?.close(1000, null) != true) ws?.cancel()
        }
    }
}
