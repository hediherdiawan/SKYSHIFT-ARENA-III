package com.example.game.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RemotePilotState(
    val userId: String,
    val callsign: String,
    val aircraftId: String,
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val headingDeg: Float,
    val hp: Float,
    val maxHp: Float,
    val armor: Float,
    val score: Long,
    val kills: Int,
    val alive: Boolean,
    val divineRemainingMs: Long,
    val evilBossRemainingMs: Long,
    val transformForm: String,
    val team: Int,
)

/**
 * OkHttp WebSocket client for real-time 20-30Hz arena synchronization.
 * Firestore is NEVER used for frame-by-frame movement; WebSocket handles all
 * position, rotation, projectile, damage, item pickup, Divine/Evil, and reconnect sync.
 */
class MultiplayerSocketClient {

    private val client = OkHttpClient.Builder()
        .pingInterval(10, TimeUnit.SECONDS)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var webSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var lastEndpoint: String = ""
    private var lastRoomCode: String = ""
    private var lastUserId: String = ""
    private var lastCallsign: String = ""
    private var lastAircraftId: String = ""
    private var intentionalClose = false
    private var reconnectAttempts = 0

    private val _connectionState = MutableStateFlow("OFFLINE")
    val connectionState: StateFlow<String> = _connectionState.asStateFlow()

    private val _remotePilots = MutableStateFlow<Map<String, RemotePilotState>>(emptyMap())
    val remotePilots: StateFlow<Map<String, RemotePilotState>> = _remotePilots.asStateFlow()

    var onServerEvent: ((JSONObject) -> Unit)? = null

    fun connect(
        endpoint: String,
        roomCode: String,
        userId: String,
        callsign: String,
        aircraftId: String,
    ) {
        if (endpoint.isBlank() || roomCode.isBlank()) {
            _connectionState.value = "LOCAL_SOLO"
            return
        }
        lastEndpoint = endpoint.trim()
        lastRoomCode = roomCode
        lastUserId = userId
        lastCallsign = callsign
        lastAircraftId = aircraftId
        intentionalClose = false
        reconnectAttempts = 0
        openSocket()
    }

    private fun openSocket() {
        webSocket?.cancel()
        _connectionState.value = "CONNECTING"
        try {
            val request = Request.Builder().url(lastEndpoint).build()
            webSocket = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    reconnectAttempts = 0
                    _connectionState.value = "CONNECTED"
                    val joinMsg = JSONObject().apply {
                        put("type", "join")
                        put("roomCode", lastRoomCode)
                        put("userId", lastUserId)
                        put("callsign", lastCallsign)
                        put("aircraftId", lastAircraftId)
                        put("isHuman", true)
                    }
                    webSocket.send(joinMsg.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val json = JSONObject(text)
                        when (json.optString("type")) {
                            "state_snapshot" -> parseSnapshot(json)
                            "divine_granted", "evil_boss_started", "event_cleared",
                            "damage_validated", "item_spawned", "pickup_rejected" -> {
                                onServerEvent?.invoke(json)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("MultiplayerWS", "Malformed message: ${e.message}")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    _connectionState.value = if (intentionalClose) "OFFLINE" else "DISCONNECTED"
                    if (!intentionalClose) scheduleReconnect()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w("MultiplayerWS", "WebSocket failure: ${t.message}")
                    _connectionState.value = "RECONNECTING"
                    if (!intentionalClose) scheduleReconnect()
                }
            })
        } catch (e: Exception) {
            Log.w("MultiplayerWS", "Invalid WS endpoint: ${e.message}")
            _connectionState.value = "LOCAL_FALLBACK"
        }
    }

    private fun parseSnapshot(json: JSONObject) {
        val arr = json.optJSONArray("players") ?: JSONArray()
        val updated = HashMap<String, RemotePilotState>()
        for (i in 0 until arr.length()) {
            val p = arr.getJSONObject(i)
            val uid = p.optString("userId")
            if (uid.isBlank() || uid == lastUserId) continue
            updated[uid] = RemotePilotState(
                userId = uid,
                callsign = p.optString("callsign", "Pilot"),
                aircraftId = p.optString("aircraftId", "GUNDAM_STRIKER"),
                x = p.optDouble("x", 1600.0).toFloat(),
                y = p.optDouble("y", 1600.0).toFloat(),
                vx = p.optDouble("vx", 0.0).toFloat(),
                vy = p.optDouble("vy", 0.0).toFloat(),
                headingDeg = p.optDouble("headingDeg", 0.0).toFloat(),
                hp = p.optDouble("hp", 100.0).toFloat(),
                maxHp = p.optDouble("maxHp", 100.0).toFloat(),
                armor = p.optDouble("armor", 50.0).toFloat(),
                score = p.optLong("score", 0L),
                kills = p.optInt("kills", 0),
                alive = p.optBoolean("alive", true),
                divineRemainingMs = p.optLong("divineRemainingMs", 0L),
                evilBossRemainingMs = p.optLong("evilBossRemainingMs", 0L),
                transformForm = p.optString("transformForm", "NONE"),
                team = p.optInt("team", 0),
            )
        }
        _remotePilots.value = updated
    }

    fun sendTelemetryFrame(
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        headingDeg: Float,
        hp: Float,
        armor: Float,
        score: Long,
        kills: Int,
        alive: Boolean,
        firing: Boolean,
        transformForm: String,
    ) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "telemetry")
            put("roomCode", lastRoomCode)
            put("userId", lastUserId)
            put("x", x.toDouble())
            put("y", y.toDouble())
            put("vx", vx.toDouble())
            put("vy", vy.toDouble())
            put("headingDeg", headingDeg.toDouble())
            put("hp", hp.toDouble())
            put("armor", armor.toDouble())
            put("score", score)
            put("kills", kills)
            put("alive", alive)
            put("firing", firing)
            put("transformForm", transformForm)
        }
        ws.send(msg.toString())
    }

    fun sendItemPickupRequest(itemId: Long, itemType: String, isHuman: Boolean) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "pickup_request")
            put("roomCode", lastRoomCode)
            put("userId", lastUserId)
            put("itemId", itemId)
            put("itemType", itemType)
            put("isHuman", isHuman)
        }
        ws.send(msg.toString())
    }

    fun sendHitClaim(targetId: String, damage: Float, weaponType: String) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "damage_claim")
            put("roomCode", lastRoomCode)
            put("attackerId", lastUserId)
            put("targetId", targetId)
            put("damage", damage.toDouble())
            put("weaponType", weaponType)
        }
        ws.send(msg.toString())
    }

    private fun scheduleReconnect() {
        if (reconnectJob?.isActive == true || intentionalClose) return
        reconnectJob = scope.launch {
            val backoffMs = (1000L * (1 shl reconnectAttempts.coerceAtMost(4)))
            reconnectAttempts++
            delay(backoffMs)
            if (!intentionalClose && lastEndpoint.isNotBlank()) {
                openSocket()
            }
        }
    }

    fun disconnect() {
        intentionalClose = true
        reconnectJob?.cancel()
        webSocket?.close(1000, "Leaving match")
        webSocket = null
        _connectionState.value = "OFFLINE"
        _remotePilots.value = emptyMap()
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
