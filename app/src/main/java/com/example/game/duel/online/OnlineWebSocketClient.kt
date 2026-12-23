package com.example.game.duel.online

import android.content.Context
import com.example.BuildConfig
import com.example.game.network.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Validates and persists the optional Global 1v1 Online WebSocket endpoint.
 * - Release builds strictly enforce wss:// with a valid host.
 * - Debug builds additionally permit ws:// loopback/emulator hosts for local integration tests.
 * - Zero fake production URLs or secrets are hardcoded.
 */
object OnlineServerConfig {
    private const val PREFS_NAME = "heliwar_online_config"
    private const val KEY_WS_URL = "ws_url"
    const val DEFAULT_ENDPOINT = "wss://heliwar-online-duel.fly.dev/ws"

    fun loadSavedEndpoint(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_WS_URL, "")?.trim().orEmpty()
        return saved.ifEmpty { DEFAULT_ENDPOINT }
    }

    fun saveEndpoint(context: Context, rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isNotEmpty() && !isValidEndpoint(trimmed, allowCleartextLocal = BuildConfig.DEBUG)) {
            return false
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_WS_URL, trimmed).apply()
        return true
    }

    fun isValidEndpoint(rawUrl: String, allowCleartextLocal: Boolean = BuildConfig.DEBUG): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            if (host.isBlank()) return false
            when (scheme) {
                "wss" -> true
                "ws" -> {
                    if (!allowCleartextLocal) return false
                    host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2" || host == "::1"
                }
                else -> false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun normalizeWebSocketUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        return if (trimmed.endsWith("/ws")) trimmed else "$trimmed/ws"
    }

    /**
     * Convenience normalizer for user-typed endpoints inside the lobby input box.
     * - Empty string stays empty.
     * - `https://host` or bare `host.fly.dev` becomes `wss://host/ws`.
     * - In debug builds, `http://127.0.0.1:8080` becomes `ws://127.0.0.1:8080/ws`.
     * - Preserves `ws://` / `wss://` scheme as-is so validation still rejects unsafe non-local `ws://`.
     */
    fun normalizeUserInput(rawInput: String, allowCleartextLocal: Boolean = BuildConfig.DEBUG): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = when {
            trimmed.startsWith("wss://", ignoreCase = true) -> trimmed
            trimmed.startsWith("ws://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> "wss://${trimmed.substring(8)}"
            trimmed.startsWith("http://", ignoreCase = true) -> {
                if (allowCleartextLocal) "ws://${trimmed.substring(7)}" else trimmed
            }
            trimmed.contains("://") -> trimmed
            else -> {
                val lower = trimmed.lowercase()
                val isLoopback = lower.startsWith("127.0.0.1") ||
                    lower.startsWith("localhost") ||
                    lower.startsWith("10.0.2.2")
                if (isLoopback && allowCleartextLocal) "ws://$trimmed" else "wss://$trimmed"
            }
        }
        return normalizeWebSocketUrl(withScheme)
    }

    /**
     * Maps a validated WebSocket endpoint (`wss://host/ws` or `ws://127.0.0.1:8080/ws`)
     * to its HTTP `/ready` health-check URL (`https://host/ready`).
     */
    fun toReadyCheckUrl(wsUrl: String): String? {
        val trimmed = wsUrl.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val uri = URI(trimmed)
            val httpScheme = when (uri.scheme?.lowercase()) {
                "wss" -> "https"
                "ws" -> "http"
                else -> return null
            }
            val host = uri.host ?: return null
            val portPart = if (uri.port != -1) ":${uri.port}" else ""
            "$httpScheme://$host$portPart/ready"
        } catch (_: Throwable) {
            null
        }
    }

    data class ServerProbeResult(
        val reachable: Boolean,
        val ready: Boolean,
        val latencyMs: Long,
        val message: String
    )

    fun probeServerReady(wsUrl: String, allowCleartextLocal: Boolean = BuildConfig.DEBUG): ServerProbeResult {
        if (!isValidEndpoint(wsUrl, allowCleartextLocal = allowCleartextLocal)) {
            return ServerProbeResult(false, false, 0L, "Invalid WebSocket URL.")
        }
        val readyUrl = toReadyCheckUrl(wsUrl)
            ?: return ServerProbeResult(false, false, 0L, "Could not derive /ready URL.")
        val client = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
        val startNs = System.nanoTime()
        return try {
            val request = Request.Builder().url(readyUrl).get().build()
            client.newCall(request).execute().use { response ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val body = response.body?.string().orEmpty()
                val authOk = body.contains("\"authConfigured\":true") || body.contains("\"authConfigured\": true")
                when {
                    response.isSuccessful && authOk -> ServerProbeResult(
                        reachable = true,
                        ready = true,
                        latencyMs = latencyMs,
                        message = "Server ONLINE & READY (${latencyMs}ms)"
                    )
                    response.isSuccessful -> ServerProbeResult(
                        reachable = true,
                        ready = false,
                        latencyMs = latencyMs,
                        message = "Server reached (${latencyMs}ms), awaiting Firebase Auth config."
                    )
                    else -> ServerProbeResult(
                        reachable = true,
                        ready = false,
                        latencyMs = latencyMs,
                        message = "Server returned HTTP ${response.code} (${latencyMs}ms)."
                    )
                }
            }
        } catch (t: Throwable) {
            ServerProbeResult(
                reachable = false,
                ready = false,
                latencyMs = 0L,
                message = "Cannot reach server: ${t.javaClass.simpleName}"
            )
        }
    }
}

sealed class OnlineSocketEvent {
    object SocketOpened : OnlineSocketEvent()
    data class Message(val payload: OnlineServerMessage) : OnlineSocketEvent()
    data class InvalidMessage(val reason: String) : OnlineSocketEvent()
    data class SocketClosed(val code: Int, val reason: String) : OnlineSocketEvent()
    data class SocketFailed(val errorSummary: String) : OnlineSocketEvent()
    data class RttMeasured(val rttMs: Long) : OnlineSocketEvent()
}

interface OnlineTransport {
    val events: SharedFlow<OnlineSocketEvent>
    val isConnected: StateFlow<Boolean>
    fun connect(url: String)
    fun sendText(json: String): Boolean
    fun nextInputSequence(): Long
    fun resetInputSequence()
    fun disconnect(code: Int = 1000, reason: String = "Client disconnect")
    fun shutdown()
}

/**
 * OkHttp WebSocket client with:
 * - TLS-first endpoint validation (wss:// enforced in release)
 * - Heartbeat PING/PONG + RTT tracking
 * - Monotonic input sequence numbers
 * - Safe bounded message logging (never logs Firebase ID tokens or raw secrets)
 */
class OnlineWebSocketClient(
    private val allowCleartextLocal: Boolean = BuildConfig.DEBUG,
    private val heartbeatIntervalMs: Long = 10_000L,
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()
) : OnlineTransport {

    companion object {
        private const val TAG = "OnlineWsClient"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<OnlineSocketEvent>(extraBufferCapacity = 128)
    override val events: SharedFlow<OnlineSocketEvent> = _events.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val inputSequence = AtomicLong(0L)
    private val isShutdown = AtomicBoolean(false)

    @Volatile
    private var activeSocket: WebSocket? = null
    private var heartbeatJob: Job? = null

    override fun connect(url: String) {
        if (isShutdown.get()) return
        if (!OnlineServerConfig.isValidEndpoint(url, allowCleartextLocal)) {
            _events.tryEmit(
                OnlineSocketEvent.SocketFailed("Invalid WebSocket endpoint. Use wss:// (or local loopback ws:// in debug).")
            )
            return
        }

        val normalizedUrl = OnlineServerConfig.normalizeWebSocketUrl(url)
        closeActiveSocket(code = 1000, reason = "Replacing socket")

        val request = try {
            Request.Builder().url(normalizedUrl).build()
        } catch (_: Throwable) {
            _events.tryEmit(OnlineSocketEvent.SocketFailed("Malformed WebSocket URL."))
            return
        }

        activeSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== activeSocket) {
                    webSocket.close(1000, "Stale socket")
                    return
                }
                _isConnected.value = true
                startHeartbeat()
                _events.tryEmit(OnlineSocketEvent.SocketOpened)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== activeSocket) return
                when (val parsed = OnlineProtocol.parseServerMessage(text)) {
                    is OnlineProtocol.ParseResult.Ok -> {
                        val msg = parsed.message
                        if (msg is OnlineServerMessage.Pong && msg.clientTimeMs > 0L) {
                            val rtt = (System.currentTimeMillis() - msg.clientTimeMs).coerceAtLeast(0L)
                            _events.tryEmit(OnlineSocketEvent.RttMeasured(rtt))
                        }
                        _events.tryEmit(OnlineSocketEvent.Message(msg))
                    }
                    is OnlineProtocol.ParseResult.Invalid -> {
                        SafeLog.w(TAG, "Dropped invalid server frame: ${parsed.reason}")
                        _events.tryEmit(OnlineSocketEvent.InvalidMessage(parsed.reason))
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== activeSocket) return
                stopHeartbeat()
                _isConnected.value = false
                activeSocket = null
                _events.tryEmit(OnlineSocketEvent.SocketClosed(code, reason))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== activeSocket) return
                stopHeartbeat()
                _isConnected.value = false
                activeSocket = null
                val summary = response?.code?.let { "HTTP $it connection failure" }
                    ?: SafeLog.safeThrowableSummary(t)
                SafeLog.w(TAG, "WebSocket failure: $summary")
                _events.tryEmit(OnlineSocketEvent.SocketFailed(summary))
            }
        })
    }

    override fun sendText(json: String): Boolean {
        val ws = activeSocket ?: return false
        return try {
            ws.send(json)
        } catch (t: Throwable) {
            SafeLog.w(TAG, "Failed to send WebSocket message (${SafeLog.safeThrowableSummary(t)})")
            false
        }
    }

    override fun nextInputSequence(): Long = inputSequence.incrementAndGet()

    override fun resetInputSequence() {
        inputSequence.set(0L)
    }

    override fun disconnect(code: Int, reason: String) {
        stopHeartbeat()
        closeActiveSocket(code, reason)
        _isConnected.value = false
    }

    override fun shutdown() {
        if (!isShutdown.compareAndSet(false, true)) return
        disconnect(1000, "Client shutdown")
        heartbeatJob?.cancel()
        okHttpClient.dispatcher.executorService.shutdown()
    }

    private fun closeActiveSocket(code: Int, reason: String) {
        val ws = activeSocket
        activeSocket = null
        ws?.close(code, reason)
    }

    private fun startHeartbeat() {
        stopHeartbeat()
        heartbeatJob = scope.launch {
            while (_isConnected.value && !isShutdown.get()) {
                delay(heartbeatIntervalMs)
                if (_isConnected.value) {
                    sendText(OnlineProtocol.encodePing(System.currentTimeMillis()))
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }
}
