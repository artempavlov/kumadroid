package org.kumadroid.app.data

import android.annotation.SuppressLint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

sealed class SocketEvent {
    data class Connected(val url: String) : SocketEvent()
    data class Event(val name: String, val args: JSONArray) : SocketEvent()
    data class Disconnected(val reason: String, val code: Int = 0) : SocketEvent()
    data class Error(val message: String) : SocketEvent()
}

/**
 * The insecure mode is an explicit, opt-in user choice for self-signed Kuma servers.
 * Keep the trust-all setup in one place so socket and HTTP clients behave the same.
 */
@SuppressLint("CustomX509TrustManager")
internal fun OkHttpClient.Builder.configureTls(insecure: Boolean): OkHttpClient.Builder {
    if (!insecure) return this
    val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val context = SSLContext.getInstance("TLS")
    context.init(null, arrayOf(trustAll), SecureRandom())
    sslSocketFactory(context.socketFactory, trustAll)
    hostnameVerifier { _, _ -> true }
    return this
}

/**
 * Minimal, dependency-free Socket.IO v4 / Engine.IO v4 WebSocket client.
 *
 * Uptime Kuma has no public REST management API, every action goes through
 * Socket.IO. We only need the websocket transport: Engine.IO open, Socket.IO
 * connect, events with acknowledgements, and ping/pong keepalive.
 */
class KumaSocket(private val scope: CoroutineScope) {

    // An unbounded channel guarantees login bursts on large servers (7+ events per monitor)
    // never evict monitorList, statusPageList, notificationList, or maintenanceList.
    private val _events = Channel<SocketEvent>(Channel.UNLIMITED)
    val events: Flow<SocketEvent> = _events.receiveAsFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var client: OkHttpClient? = null
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONArray>>()
    private val nextId = AtomicInteger(1)
    private val sendMutex = Mutex()

    /**
     * Guards the current connection (webSocket/client/socketConnected) and the
     * pending request table. Callback state transitions and closeInternal()
     * synchronize on this lock so a stale socket can never tear down or mark
     * connected a newer connection.
     */
    private val stateLock = Any()

    @Volatile
    private var socketConnected = false

    private var handshakeJob: Job? = null

    fun isConnected(): Boolean = socketConnected

    @Volatile
    private var closedByUser = false

    fun connect(baseUrl: String, allowInsecureTls: Boolean) {
        val wsUrl = buildWebSocketUrl(baseUrl)
        if (wsUrl == null) {
            closeInternal(notify = false)
            closedByUser = false
            // Report a terminal failure so the repository does not stay stuck in Connecting.
            _events.trySend(SocketEvent.Error("Invalid server URL"))
            _events.trySend(SocketEvent.Disconnected("Invalid server URL"))
            return
        }
        val okHttp = buildClient(allowInsecureTls)
        val request = Request.Builder()
            .url(wsUrl)
            .header("User-Agent", "KumaDroid/1.0")
            .build()
        val old = synchronized(stateLock) {
            val previous = detachLocked("Disconnected from the server")
            closedByUser = false
            client = okHttp
            webSocket = okHttp.newWebSocket(request, Listener(wsUrl))
            previous
        }
        disposeConnection(old)
    }

    fun disconnect() {
        closedByUser = true
        // The repository sets the visible connection state itself. Emitting a
        // disconnect event here can race with a deliberate reconnect (logout)
        // and schedule a second connection.
        closeInternal(notify = false)
    }

    private class DetachedConnection(
        val ws: WebSocket?,
        val client: OkHttpClient?,
        val wasConnected: Boolean,
    )

    /** Must be called while holding stateLock. */
    private fun detachLocked(reason: String): DetachedConnection {
        val old = DetachedConnection(webSocket, client, socketConnected)
        webSocket = null
        client = null
        socketConnected = false
        handshakeJob?.cancel()
        handshakeJob = null
        val entries = pending.values.toList()
        pending.clear()
        entries.forEach { it.completeExceptionally(KumaException(reason)) }
        return old
    }

    private fun disposeConnection(connection: DetachedConnection) {
        try {
            if (connection.wasConnected) {
                connection.ws?.close(1000, "client closing")
            } else {
                connection.ws?.cancel()
            }
        } catch (_: Exception) {
        }
        releaseClient(connection.client)
    }

    private fun releaseClient(oldClient: OkHttpClient?) {
        oldClient?.connectionPool?.evictAll()
        oldClient?.dispatcher?.executorService?.shutdown()
    }

    private fun closeInternal(notify: Boolean) {
        val old = synchronized(stateLock) {
            detachLocked("Disconnected from the server")
        }
        disposeConnection(old)
        if (notify) {
            _events.trySend(SocketEvent.Disconnected("Disconnected", 1000))
        }
    }

    suspend fun request(event: String, vararg args: Any?, timeoutMs: Long = 20_000): JSONArray {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONArray>()
        val ws = synchronized(stateLock) {
            val current = webSocket
            if (current == null || !socketConnected) {
                throw KumaException("Not connected to the server")
            }
            pending[id] = deferred
            current
        }
        val payload = JSONArray().put(event)
        args.forEach { payload.put(it ?: JSONObject.NULL) }
        val frame = "42$id$payload"
        try {
            sendMutex.withLock {
                // closeInternal() may have run between the initial check and the
                // registration above. Re-check under the send lock so a request can
                // never be registered after its pending entry was already cleared.
                val current = synchronized(stateLock) {
                    if (webSocket !== ws || !socketConnected) null else ws
                }
                if (current == null) {
                    throw KumaException("Not connected to the server")
                }
                if (!current.send(frame)) {
                    throw KumaException("Connection lost")
                }
            }
        } catch (e: Exception) {
            pending.remove(id)
            throw e
        }
        try {
            return withTimeoutOrNull(timeoutMs) { deferred.await() }
                // A request timeout is an ordinary failure, not coroutine cancellation.
                // Using withTimeoutOrNull ensures an outer TimeoutCancellationException
                // still propagates as cancellation instead of being swallowed here.
                ?: throw KumaException("Request timed out: $event")
        } finally {
            pending.remove(id)
        }
    }

    suspend fun requestObject(event: String, vararg args: Any?, timeoutMs: Long = 20_000): JSONObject {
        val ack = request(event, *args, timeoutMs = timeoutMs)
        return ack.optJSONObject(0) ?: JSONObject()
    }

    /** Fire-and-forget Socket.IO event for handlers that do not acknowledge. */
    suspend fun emit(event: String, vararg args: Any?) {
        val ws = synchronized(stateLock) {
            val current = webSocket
            if (current == null || !socketConnected) throw KumaException("Not connected to the server")
            current
        }
        val payload = JSONArray().put(event)
        args.forEach { payload.put(it ?: JSONObject.NULL) }
        sendMutex.withLock {
            val current = synchronized(stateLock) {
                if (webSocket !== ws || !socketConnected) null else ws
            }
            if (current == null) throw KumaException("Not connected to the server")
            if (!current.send("42$payload")) throw KumaException("Connection lost")
        }
    }

    private fun buildClient(insecure: Boolean): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .configureTls(insecure)
        .build()

    internal fun buildWebSocketUrl(baseUrl: String): String? {
        var input = baseUrl.trim()
        if (input.isEmpty()) return null
        input = when {
            input.startsWith("https://", ignoreCase = true) -> "https://" + input.substring(8)
            input.contains("://") -> return null
            else -> "https://$input"
        }
        val http = input.toHttpUrlOrNull() ?: return null
        if (!http.isHttps) return null
        val scheme = "wss"
        val basePath = http.encodedPath.trimEnd('/')
        val path = if (basePath.isEmpty()) "/socket.io/" else "$basePath/socket.io/"
        val isDefaultPort = http.port == 443
        val portPart = if (isDefaultPort) "" else ":${http.port}"
        val host = if (http.host.contains(':')) "[${http.host}]" else http.host
        return "$scheme://$host$portPart$path?EIO=4&transport=websocket"
    }

    private inner class Listener(private val url: String) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(stateLock) {
                if (this@KumaSocket.webSocket !== webSocket) return
                handshakeJob?.cancel()
                handshakeJob = scope.launch {
                    delay(15_000)
                    val shouldFail = synchronized(stateLock) {
                        this@KumaSocket.webSocket === webSocket && !socketConnected
                    }
                    if (shouldFail) {
                        val old = synchronized(stateLock) {
                            if (this@KumaSocket.webSocket !== webSocket || socketConnected) {
                                null
                            } else {
                                detachLocked("Connection timed out")
                            }
                        }
                        if (old != null) {
                            runCatching { webSocket.cancel() }
                            releaseClient(old.client)
                            _events.trySend(SocketEvent.Error("Connection timed out"))
                            _events.trySend(SocketEvent.Disconnected("Connection timed out"))
                        }
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (synchronized(stateLock) { this@KumaSocket.webSocket !== webSocket }) return
            // Engine.IO may batch packets using the record separator.
            for (packet in text.split('\u001e')) {
                if (packet.isNotEmpty()) handleEnginePacket(webSocket, packet)
            }
        }

        private fun handleEnginePacket(ws: WebSocket, packet: String) {
            when (packet[0]) {
                '0' -> {
                    // Engine.IO handshake completed. Start a Socket.IO namespace.
                    synchronized(stateLock) {
                        if (this@KumaSocket.webSocket === ws) ws.send("40")
                    }
                }
                '2' -> {
                    // ping -> pong
                    synchronized(stateLock) {
                        if (this@KumaSocket.webSocket === ws) ws.send("3" + packet.substring(1))
                    }
                }
                '1' -> serverClosed(
                    ws,
                    reason = "Server closed the connection",
                    code = 0,
                    closeReason = "server closed",
                    failReason = "Connection closed",
                    sessionClose = false,
                )
                '4' -> handleSocketPacket(ws, packet.substring(1))
                else -> Unit
            }
        }

        private fun serverClosed(
            ws: WebSocket,
            reason: String,
            code: Int,
            closeReason: String,
            failReason: String,
            sessionClose: Boolean,
        ) {
            val detached = synchronized(stateLock) {
                if (this@KumaSocket.webSocket !== ws) return
                val old = detachLocked(failReason)
                if (!closedByUser) {
                    val event = if (sessionClose) {
                        SocketEvent.Disconnected(reason, code)
                    } else {
                        SocketEvent.Disconnected(reason)
                    }
                    _events.trySend(event)
                }
                old
            }
            runCatching { ws.close(1000, closeReason) }
            releaseClient(detached.client)
        }

        private fun skipNamespace(body: String): String {
            if (!body.startsWith("/")) return body
            val comma = body.indexOf(',')
            return if (comma >= 0) body.substring(comma + 1) else body
        }

        private fun protocolError(ws: WebSocket, message: String) {
            val old = synchronized(stateLock) {
                if (this@KumaSocket.webSocket !== ws) return
                detachLocked(message)
            }
            disposeConnection(old)
            _events.trySend(SocketEvent.Error(message))
            _events.trySend(SocketEvent.Disconnected(message))
        }

        private fun handleSocketPacket(ws: WebSocket, packet: String) {
            if (packet.isEmpty()) return
            when (packet[0]) {
                '0' -> {
                    synchronized(stateLock) {
                        if (this@KumaSocket.webSocket !== ws) return
                        socketConnected = true
                        handshakeJob?.cancel()
                        handshakeJob = null
                        _events.trySend(SocketEvent.Connected(url))
                        _events.trySend(SocketEvent.Event("__connected", JSONArray()))
                    }
                }
                '1' -> serverClosed(
                    ws,
                    reason = "Server closed the session",
                    code = 1000,
                    closeReason = "session closed",
                    failReason = "Session closed",
                    sessionClose = true,
                )
                '2' -> {
                    val body = skipNamespace(packet.substring(1))
                    var arrayStart = 0
                    while (arrayStart < body.length && body[arrayStart].isDigit()) arrayStart++
                    val start = body.indexOf('[', arrayStart)
                    if (start < 0) return
                    val parsed = try {
                        JSONArray(body.substring(start))
                    } catch (_: Exception) {
                        return
                    }
                    val name = parsed.optString(0)
                    val args = JSONArray()
                    for (i in 1 until parsed.length()) args.put(parsed.opt(i))
                    synchronized(stateLock) {
                        if (this@KumaSocket.webSocket !== ws) return
                        _events.trySend(SocketEvent.Event(name, args))
                    }
                }
                '3' -> {
                    val body = skipNamespace(packet.substring(1))
                    var i = 0
                    while (i < body.length && body[i].isDigit()) i++
                    if (i == 0) return
                    val id = body.substring(0, i).toIntOrNull() ?: return
                    val arrayStart = body.indexOf('[', i)
                    val ack = if (arrayStart >= 0) {
                        try {
                            JSONArray(body.substring(arrayStart))
                        } catch (_: Exception) {
                            JSONArray()
                        }
                    } else JSONArray()
                    synchronized(stateLock) {
                        if (this@KumaSocket.webSocket !== ws) return
                        pending.remove(id)?.complete(ack)
                    }
                }
                '4' -> protocolError(ws, "Socket.IO error: ${packet.substring(1)}")
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val detached = synchronized(stateLock) {
                if (this@KumaSocket.webSocket !== webSocket) return
                val old = detachLocked(t.message ?: "Connection failed")
                if (!closedByUser) {
                    _events.trySend(SocketEvent.Disconnected(t.message ?: "Connection failed", 0))
                }
                old
            }
            releaseClient(detached.client)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            val detached = synchronized(stateLock) {
                if (this@KumaSocket.webSocket !== webSocket) return
                val old = detachLocked("Connection closed")
                if (!closedByUser) {
                    _events.trySend(SocketEvent.Disconnected(reason.ifBlank { "Connection closed" }, code))
                }
                old
            }
            releaseClient(detached.client)
        }
    }
}

class KumaException(message: String) : Exception(message)
