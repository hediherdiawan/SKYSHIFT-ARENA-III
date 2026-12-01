package com.example.game.net

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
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
import kotlinx.coroutines.tasks.await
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
    val isHuman: Boolean,
    val isBotBoss: Boolean = false,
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
    val shieldActive: Boolean = false,
    val boostActive: Boolean = false,
    val divineRemainingMs: Long,
    val evilBossRemainingMs: Long,
    val nampanSuperShotRemainingMs: Long = 0L,
    val badakTransformRemainingMs: Long = 0L,
    val transformForm: String,
    val team: Int,
)

/**
 * OkHttp WebSocket client for real-time 20Hz arena synchronization.
 * Authenticates via Firebase Auth ID Token on every connection/reconnect and synchronizes
 * players, bots, shots/missiles, HP, score, item drops, Divine/Evil 3,000ms events, and reconnects.
 */
class MultiplayerSocketClient {

    private val client = OkHttpClient.Builder()
        .pingInterval(10, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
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
    private var lastIsHost: Boolean = false
    private var lastModeId: String = "DEATHMATCH"
    private var lastTeamBased: Boolean = false
    private var lastPreferredTeam: Int? = null
    private var lastMaxPlayers: Int = 8
    private var intentionalClose = false
    private var reconnectAttempts = 0
    private var forceRefreshToken = false

    private val _connectionState = MutableStateFlow("OFFLINE")
    val connectionState: StateFlow<String> = _connectionState.asStateFlow()

    private val _remotePilots = MutableStateFlow<Map<String, RemotePilotState>>(emptyMap())
    val remotePilots: StateFlow<Map<String, RemotePilotState>> = _remotePilots.asStateFlow()

    private val _remoteBots = MutableStateFlow<Map<String, RemotePilotState>>(emptyMap())
    val remoteBots: StateFlow<Map<String, RemotePilotState>> = _remoteBots.asStateFlow()

    private val _serverHostUserId = MutableStateFlow<String?>(null)
    val serverHostUserId: StateFlow<String?> = _serverHostUserId.asStateFlow()

    private val _localAssignedTeam = MutableStateFlow<Int?>(null)
    val localAssignedTeam: StateFlow<Int?> = _localAssignedTeam.asStateFlow()

    var onServerEvent: ((JSONObject) -> Unit)? = null

    fun connect(
        endpoint: String,
        roomCode: String,
        userId: String,
        callsign: String,
        aircraftId: String,
        isHost: Boolean,
        modeId: String = "DEATHMATCH",
        teamBased: Boolean = false,
        preferredTeam: Int? = null,
        maxPlayers: Int = 8,
    ) {
        val clean = endpoint.trim()
        if (clean.isBlank() || roomCode.isBlank() || (!clean.startsWith("ws://") && !clean.startsWith("wss://"))) {
            _connectionState.value = "NO_SERVER_URL"
            return
        }
        lastEndpoint = clean
        lastRoomCode = roomCode
        lastUserId = userId
        lastCallsign = callsign
        lastAircraftId = aircraftId
        lastIsHost = isHost
        lastModeId = modeId
        lastTeamBased = teamBased
        lastPreferredTeam = preferredTeam
        lastMaxPlayers = maxPlayers.coerceIn(2, 16)
        _localAssignedTeam.value = preferredTeam
        intentionalClose = false
        reconnectAttempts = 0
        forceRefreshToken = false
        openSocketAsync()
    }

    private fun isPrivateLanUrl(url: String): Boolean {
        val host = url.removePrefix("ws://").removePrefix("wss://").substringBefore("/").substringBefore(":")
        return host == "localhost" ||
            host == "127.0.0.1" ||
            host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            host.startsWith("172.")
    }

    private fun openSocketAsync() {
        scope.launch {
            _connectionState.value = "CONNECTING"
            val idToken = try {
                val tokenResult = Firebase.auth.currentUser?.getIdToken(forceRefreshToken)?.await()
                forceRefreshToken = false
                tokenResult?.token.orEmpty()
            } catch (e: Exception) {
                Log.w("MultiplayerWS", "Failed to fetch Firebase ID token: ${e.message}")
                ""
            }.ifBlank {
                if (isPrivateLanUrl(lastEndpoint)) "LAN_TOKEN:$lastUserId" else ""
            }

            if (idToken.isBlank()) {
                _connectionState.value = "AUTH_REQUIRED"
                return@launch
            }

            webSocket?.cancel()
            try {
                val request = Request.Builder()
                    .url(lastEndpoint)
                    .header("Authorization", "Bearer $idToken")
                    .build()

                webSocket = client.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        reconnectAttempts = 0
                        _connectionState.value = "CONNECTED"
                        val joinMsg = JSONObject().apply {
                            put("type", "join")
                            put("roomCode", lastRoomCode)
                            put("userId", lastUserId)
                            put("idToken", idToken)
                            put("callsign", lastCallsign)
                            put("aircraftId", lastAircraftId)
                            put("isHost", lastIsHost)
                            put("isHuman", true)
                            put("modeId", lastModeId)
                            put("teamBased", lastTeamBased)
                            put("maxPlayers", lastMaxPlayers)
                            lastPreferredTeam?.let { put("team", it) }
                        }
                        webSocket.send(joinMsg.toString())
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        try {
                            val json = JSONObject(text)
                            when (json.optString("type")) {
                                "state_snapshot" -> parseSnapshot(json)
                                "joined_ack", "reconnect_restored" -> {
                                    json.optString("hostUserId").takeIf { it.isNotBlank() }?.let {
                                        _serverHostUserId.value = it
                                    }
                                    if (json.has("assignedTeam")) {
                                        _localAssignedTeam.value = json.optInt("assignedTeam", 0)
                                    } else {
                                        json.optJSONObject("player")?.takeIf { it.has("team") }?.let {
                                            _localAssignedTeam.value = it.optInt("team", 0)
                                        }
                                    }
                                    json.optJSONObject("snapshot")?.let { parseSnapshot(it) }
                                    onServerEvent?.invoke(json)
                                }
                                "team_assigned" -> {
                                    if (json.optString("userId") == lastUserId && json.has("team")) {
                                        _localAssignedTeam.value = json.optInt("team", 0)
                                    }
                                    onServerEvent?.invoke(json)
                                }
                                "auth_error" -> {
                                    forceRefreshToken = true
                                    _connectionState.value = "RECONNECTING"
                                    if (!intentionalClose) scheduleReconnect()
                                }
                                "remote_fire", "divine_granted", "evil_boss_started",
                                "event_cleared", "damage_validated", "item_spawned",
                                "item_collected", "player_respawned", "pickup_rejected",
                                "player_joined", "bot_evicted", "nampan_mbg_activated" -> {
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
                _connectionState.value = "ERROR"
                if (!intentionalClose) scheduleReconnect()
            }
        }
    }

    private fun parseSnapshot(json: JSONObject) {
        json.optString("hostUserId").takeIf { it.isNotBlank() }?.let {
            _serverHostUserId.value = it
        }
        val playersArr = json.optJSONArray("players") ?: JSONArray()
        val updatedPlayers = HashMap<String, RemotePilotState>()
        for (i in 0 until playersArr.length()) {
            val p = playersArr.getJSONObject(i)
            val uid = p.optString("userId")
            if (uid.isBlank() || uid == lastUserId) continue
            updatedPlayers[uid] = parseEntity(p, isHumanDefault = true)
        }
        _remotePilots.value = updatedPlayers

        val botsArr = json.optJSONArray("bots") ?: JSONArray()
        val updatedBots = HashMap<String, RemotePilotState>()
        for (i in 0 until botsArr.length()) {
            val b = botsArr.getJSONObject(i)
            val bid = b.optString("userId")
            if (bid.isBlank()) continue
            updatedBots[bid] = parseEntity(b, isHumanDefault = false)
        }
        _remoteBots.value = updatedBots
    }

    private fun parseEntity(p: JSONObject, isHumanDefault: Boolean): RemotePilotState {
        return RemotePilotState(
            userId = p.optString("userId"),
            callsign = p.optString("callsign", "Pilot"),
            aircraftId = p.optString("aircraftId", "GUNDAM_STRIKER"),
            isHuman = p.optBoolean("isHuman", isHumanDefault),
            isBotBoss = p.optBoolean("isBotBoss", false),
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
            shieldActive = p.optBoolean("shieldActive", false),
            boostActive = p.optBoolean("boostActive", false),
            divineRemainingMs = p.optLong("divineRemainingMs", 0L),
            evilBossRemainingMs = p.optLong("evilBossRemainingMs", 0L),
            nampanSuperShotRemainingMs = p.optLong("nampanSuperShotRemainingMs", 0L),
            badakTransformRemainingMs = p.optLong("badakTransformRemainingMs", 0L),
            transformForm = p.optString("transformForm", "NONE"),
            team = p.optInt("team", 0),
        )
    }

    fun sendTelemetryFrame(
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        headingDeg: Float,
        shieldActive: Boolean,
        boostActive: Boolean,
        transformForm: String,
    ) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "telemetry")
            put("roomCode", lastRoomCode)
            put("x", x.toDouble())
            put("y", y.toDouble())
            put("vx", vx.toDouble())
            put("vy", vy.toDouble())
            put("headingDeg", headingDeg.toDouble())
            put("shieldActive", shieldActive)
            put("boostActive", boostActive)
            put("transformForm", transformForm)
        }
        ws.send(msg.toString())
    }

    fun sendWeaponFire(
        ownerId: String,
        weaponType: String,
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        headingDeg: Float,
        damage: Float,
        targetId: String?,
        isMissile: Boolean,
        isSpecial: Boolean,
    ) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "fire_weapon")
            put("roomCode", lastRoomCode)
            put("ownerId", ownerId)
            put("weaponType", weaponType)
            put("x", x.toDouble())
            put("y", y.toDouble())
            put("vx", vx.toDouble())
            put("vy", vy.toDouble())
            put("headingDeg", headingDeg.toDouble())
            put("damage", damage.toDouble())
            if (targetId != null) put("targetId", targetId)
            put("isMissile", isMissile)
            put("isSpecial", isSpecial)
        }
        ws.send(msg.toString())
    }

    fun sendBotSnapshot(botsJson: JSONArray) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "bot_snapshot")
            put("roomCode", lastRoomCode)
            put("bots", botsJson)
        }
        ws.send(msg.toString())
    }

    fun sendItemSpawn(itemId: Long, itemType: String, x: Float, y: Float) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "item_spawn")
            put("roomCode", lastRoomCode)
            put("itemId", itemId)
            put("itemType", itemType)
            put("x", x.toDouble())
            put("y", y.toDouble())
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

    fun sendHitClaim(attackerId: String, targetId: String, damage: Float, weaponType: String) {
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "damage_claim")
            put("roomCode", lastRoomCode)
            put("attackerId", attackerId)
            put("targetId", targetId)
            put("damage", damage.toDouble())
            put("weaponType", weaponType)
        }
        ws.send(msg.toString())
    }

    fun sendSelectTeam(team: Int) {
        val safeTeam = team.coerceIn(0, 4)
        lastPreferredTeam = safeTeam
        _localAssignedTeam.value = safeTeam
        val ws = webSocket ?: return
        val msg = JSONObject().apply {
            put("type", "select_team")
            put("roomCode", lastRoomCode)
            put("team", safeTeam)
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
                openSocketAsync()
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
        _remoteBots.value = emptyMap()
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
