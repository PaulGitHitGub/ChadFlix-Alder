package dev.alder

import android.content.Context
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttp
import okhttp3.OkHttpClient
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
    fun post(body: String)
    fun upgrade(route: String, slot: String)
    fun send(text: String): Boolean
    fun stop(leave: Boolean)
}

/** Owned by one connection attempt. Callbacks never forward HTTP bodies on error or exception details. */
internal class RoomSocket(context: Context, origin: String, private val events: RoomLink.Events) :
    WebSocketListener(), RoomLink {
    private val base = origin.toHttpUrl().also {
        require(it.isHttps && it.encodedPath == "/" && it.query == null && it.fragment == null &&
            it.username.isEmpty() && it.password.isEmpty())
    }
    private val client: OkHttpClient
    private var call: Call? = null
    private var socket: WebSocket? = null

    init {
        OkHttp.initialize(context.applicationContext)
        client = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(10, TimeUnit.SECONDS).webSocketCloseTimeout(1, TimeUnit.SECONDS)
            .build()
    }

    private fun request(path: String) = Request.Builder().url(base.newBuilder().addPathSegment(path).build())
        .header("User-Agent", "TV/1").header("Cache-Control", "no-store")

    override fun post(body: String) {
        check(call == null && socket == null)
        val req = request("open").post(body.toRequestBody("application/json".toMediaType())).build()
        call = client.newCall(req).also { it.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = events.lost()
            override fun onResponse(call: Call, response: Response) {
                val text = try {
                    response.use {
                        val source = it.body.source()
                        if (it.code != 200 || source.request(RoomWire.LIMIT + 1L)) return events.lost()
                        source.readByteArray().decodeToString(throwOnInvalidSequence = true)
                    }
                } catch (_: IOException) { return events.lost() }
                events.text(text)
            }
        }) }
    }

    override fun upgrade(route: String, slot: String) {
        check(call != null && socket == null)
        call = null
        val req = request("socket").header("Sec-WebSocket-Protocol", "wt1, $route, $slot").build()
        socket = client.newWebSocket(req, this)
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
        call?.cancel()
        val ws = socket
        if (!leave || ws?.close(1000, null) != true) ws?.cancel()
        call = null
        socket = null
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }
}
