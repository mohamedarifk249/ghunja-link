package com.ghunja.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The server answered and said no. [code] is its short reason, e.g. "full". */
class Refused(val code: String) : Exception(code)

object Net {
    private val json = "application/json".toMediaType()
    private val binary = "application/octet-stream".toMediaType()

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Film parts on a slow network may take minutes; only a stalled connection counts as failed. */
    private val slow = http.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS).writeTimeout(45, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build()

    suspend fun rpc(name: String, args: JSONObject): JSONObject = post("${BuildConfig.SERVER}/rest/v1/rpc/$name", args)
    suspend fun film(args: JSONObject): JSONObject = post("${BuildConfig.SERVER}/functions/v1/film", args)

    private suspend fun post(url: String, body: JSONObject): JSONObject {
        val req = Request.Builder().url(url).header("apikey", BuildConfig.SERVER_KEY).post(body.toString().toRequestBody(json)).build()
        return http.newCall(req).send().use { res ->
            val out = runCatching { JSONObject(res.body?.string().orEmpty()) }.getOrNull()
            val error = out?.optString("error").orEmpty()
            when {
                error.isNotEmpty() && res.code < 500 -> throw Refused(error)
                !res.isSuccessful || out == null -> throw IOException("HTTP ${res.code}")
                else -> out
            }
        }
    }

    suspend fun putPart(url: String, bytes: ByteArray) {
        val req = Request.Builder().url(url).header("x-upsert", "true").put(bytes.toRequestBody(binary)).build()
        slow.newCall(req).send().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}") }
    }

    suspend fun getPart(url: String): ByteArray =
        slow.newCall(Request.Builder().url(url).build()).send().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body?.bytes() ?: throw IOException("empty")
        }

    /** A small picture from the web, or null. It is decoration, so failing is fine. */
    suspend fun picture(url: String): Bitmap? = try {
        val bytes = getPart(url)
        withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
    } catch (_: IOException) {
        null
    }

    private suspend fun Call.send(): Response = suspendCancellableCoroutine { c ->
        c.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (c.isActive) c.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) { if (c.isActive) c.resume(response) else response.close() }
        })
    }
}

/**
 * Live messages for one session. Reconnects by itself until [stop].
 * Losing it is not fatal: the app also polls, so this only makes things instant.
 */
class Live(
    private val scope: CoroutineScope,
    private val channel: String,
    private val onUp: () -> Unit,
    private val onEvent: (String, JSONObject) -> Unit,
) {
    @Volatile var up = false; private set
    private var job: Job? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var dead = false

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var wait = 1000L
            while (isActive) {
                dead = false
                open()
                var beats = 0
                while (isActive && !dead) {
                    delay(500)
                    if (up) wait = 1000L
                    if (++beats % 40 == 0) send("phoenix", "heartbeat", JSONObject())
                }
                up = false
                socket?.cancel()
                delay(wait)
                wait = (wait * 2).coerceAtMost(10_000)
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        up = false
        socket?.cancel(); socket = null
    }

    /** Says something to the other phone in this session. Silently lost while the connection is down. */
    fun cast(event: String, payload: JSONObject) {
        if (up) send("realtime:$channel", "broadcast", JSONObject().put("type", "broadcast").put("event", event).put("payload", payload))
    }

    private fun send(topic: String, event: String, payload: JSONObject) {
        val ok = socket?.send(
            JSONObject().put("topic", topic).put("event", event).put("payload", payload).put("ref", "1").put("join_ref", "1").toString()
        )
        if (ok != true) dead = true
    }

    private fun open() {
        val url = "${BuildConfig.SERVER}/realtime/v1/websocket?vsn=1.0.0&apikey=${BuildConfig.SERVER_KEY}"
        // A socket may be silent for a while, so no read limit here; protocol pings notice a dead network.
        val client = Net.http.newBuilder().readTimeout(0, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS)
            .pingInterval(10, TimeUnit.SECONDS).build()
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            private fun mine(ws: WebSocket) = ws === socket

            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                val config = JSONObject()
                    .put("broadcast", JSONObject().put("ack", false).put("self", false))
                    .put("presence", JSONObject().put("enabled", false))
                    .put("private", false)
                send("realtime:$channel", "phx_join", JSONObject().put("config", config))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!mine(webSocket)) return
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                val p = m.optJSONObject("payload") ?: return
                when (m.optString("event")) {
                    "phx_reply" -> if (m.optString("topic") == "realtime:$channel") {
                        if (p.optString("status") == "ok") { if (!up) { up = true; onUp() } } else dead = true
                    }
                    "broadcast" -> p.optJSONObject("payload")?.let { onEvent(p.optString("event"), it) }
                    "phx_error", "phx_close" -> dead = true
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (mine(webSocket)) dead = true }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (mine(webSocket)) dead = true }
        })
    }
}
