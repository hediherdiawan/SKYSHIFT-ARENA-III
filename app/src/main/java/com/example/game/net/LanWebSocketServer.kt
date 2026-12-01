package com.example.game.net

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Self-contained embedded RFC 6455 LAN WebSocket server on-device.
 * Allows nearby players on the same Wi-Fi/hotspot to join an ongoing LAN match anytime,
 * supports mid-match team selection by any player, Nampan MBG / Divine / Evil sync,
 * and automatically evicts a random BOT whenever a new human joins a full room.
 */
class LanWebSocketServer(
    private val port: Int = DEFAULT_LAN_PORT,
    val maxPlayers: Int = 8,
    val roomCode: String = "LAN001",
    val modeId: String = "DEATHMATCH",
    val teamBased: Boolean = false,
) {
    private data class LanPlayer(
        val userId: String,
        var callsign: String,
        var aircraftId: String,
        var team: Int,
        var x: Double = 1600.0,
        var y: Double = 1600.0,
        var vx: Double = 0.0,
        var vy: Double = 0.0,
        var headingDeg: Double = 0.0,
        var hp: Double = 130.0,
        var maxHp: Double = 130.0,
        var armor: Double = 80.0,
        var maxArmor: Double = 80.0,
        var score: Long = 0L,
        var kills: Int = 0,
        var alive: Boolean = true,
        var shieldActive: Boolean = false,
        var boostActive: Boolean = false,
        var transformForm: String = "NONE",
        var divineExpiresAt: Long = 0L,
        var evilBossExpiresAt: Long = 0L,
        var nampanExpiresAt: Long = 0L,
        var respawnAt: Long = 0L,
        var connected: Boolean = true,
    )

    private data class LanBot(
        val userId: String,
        var callsign: String,
        var aircraftId: String,
        var isBotBoss: Boolean = false,
        var x: Double = 1600.0,
        var y: Double = 1600.0,
        var vx: Double = 0.0,
        var vy: Double = 0.0,
        var headingDeg: Double = 0.0,
        var hp: Double = 120.0,
        var maxHp: Double = 120.0,
        var armor: Double = 60.0,
        var alive: Boolean = true,
        var score: Long = 0L,
        var kills: Int = 0,
        var team: Int = 0,
        var transformForm: String = "NONE",
        var badakExpiresAt: Long = 0L,
    )

    private class ClientConn(
        val socket: Socket,
        val output: OutputStream,
    ) {
        var userId: String? = null
        private val writeLock = Any()

        fun sendText(text: String) {
            synchronized(writeLock) {
                try {
                    val payload = text.toByteArray(Charsets.UTF_8)
                    val len = payload.size
                    val out = ByteArrayOutputStream(len + 10)
                    out.write(0x81)
                    when {
                        len < 126 -> out.write(len)
                        len < 65536 -> {
                            out.write(126)
                            out.write((len ushr 8) and 0xFF)
                            out.write(len and 0xFF)
                        }
                        else -> {
                            out.write(127)
                            val l = len.toLong()
                            for (shift in 56 downTo 0 step 8) {
                                out.write(((l ushr shift) and 0xFFL).toInt())
                            }
                        }
                    }
                    out.write(payload)
                    output.write(out.toByteArray())
                    output.flush()
                } catch (_: Exception) {
                }
            }
        }
    }

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var tickExecutor: ScheduledExecutorService? = null

    @Volatile
    private var running = false

    @Volatile
    var hostUserId: String? = null
        private set

    private val clients = CopyOnWriteArrayList<ClientConn>()
    private val players = ConcurrentHashMap<String, LanPlayer>()
    private val bots = ConcurrentHashMap<String, LanBot>()
    private val teamAssignments = ConcurrentHashMap<String, Int>()
    private val stateLock = Any()

    val boundPort: Int
        get() = serverSocket?.localPort ?: port

    fun start(): Boolean {
        if (running) return true
        return try {
            val srv = ServerSocket(port)
            serverSocket = srv
            running = true
            acceptThread = thread(isDaemon = true, name = "LanWsAccept") {
                while (running) {
                    try {
                        val sock = srv.accept()
                        thread(isDaemon = true, name = "LanWsClient") {
                            handleClientSocket(sock)
                        }
                    } catch (_: Exception) {
                        if (!running) break
                    }
                }
            }
            tickExecutor = Executors.newSingleThreadScheduledExecutor().also { exec ->
                exec.scheduleAtFixedRate({
                    try {
                        broadcastSnapshotLoop()
                    } catch (_: Exception) {
                    }
                }, 50L, 50L, TimeUnit.MILLISECONDS)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start LAN WebSocket server on port $port: ${e.message}")
            stop()
            false
        }
    }

    fun stop() {
        running = false
        try {
            tickExecutor?.shutdownNow()
        } catch (_: Exception) {
        }
        tickExecutor = null
        for (c in clients) {
            try {
                c.socket.close()
            } catch (_: Exception) {
            }
        }
        clients.clear()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handleClientSocket(socket: Socket) {
        var conn: ClientConn? = null
        try {
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            val reqHead = readHttpHeaders(input) ?: run {
                socket.close()
                return
            }
            val wsKeyLine = reqHead.lines().firstOrNull {
                it.startsWith("sec-websocket-key:", ignoreCase = true)
            } ?: run {
                socket.close()
                return
            }
            val clientKey = wsKeyLine.substringAfter(":").trim()
            val digest = MessageDigest.getInstance("SHA-1")
                .digest((clientKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
            val accept = Base64.getEncoder().encodeToString(digest)
            val handshakeResp = (
                "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII)
            output.write(handshakeResp)
            output.flush()

            conn = ClientConn(socket, output)
            clients.add(conn)

            while (running && !socket.isClosed) {
                val frame = readWsFrame(input) ?: break
                val (opcode, text) = frame
                if (opcode == 0x08) break
                if (opcode == 0x09) {
                    // Pong
                    synchronized(conn) {
                        output.write(byteArrayOf(0x8A.toByte(), 0))
                        output.flush()
                    }
                    continue
                }
                if (opcode == 0x01 && text != null) {
                    val json = try {
                        JSONObject(text)
                    } catch (_: Exception) {
                        null
                    }
                    if (json != null) {
                        handleJsonMessage(conn, json)
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            if (conn != null) {
                clients.remove(conn)
                val uid = conn.userId
                if (uid != null) {
                    players[uid]?.connected = false
                    broadcast(
                        JSONObject().apply {
                            put("type", "event_cleared")
                            put("kind", "DISCONNECT")
                            put("userId", uid)
                        }
                    )
                }
            }
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleJsonMessage(conn: ClientConn, msg: JSONObject) {
        val type = msg.optString("type")
        val now = System.currentTimeMillis()
        when (type) {
            "ping" -> {
                conn.sendText(JSONObject().apply {
                    put("type", "pong")
                    put("serverTimeMs", now)
                }.toString())
            }
            "join" -> {
                val uid = msg.optString("userId").ifBlank { "lan_${Random.nextInt(1000, 9999)}" }
                var evictedBotId: String? = null
                val playerState: LanPlayer
                val reconnected: Boolean
                synchronized(stateLock) {
                    val existing = players[uid]
                    reconnected = existing != null && !existing.connected
                    if (hostUserId == null || msg.optBoolean("isHost", false)) {
                        if (hostUserId == null) hostUserId = uid
                    }
                    // LAN ANYTIME JOIN + RANDOM BOT EVICTION WHEN FULL
                    val effectiveMax = maxPlayers.coerceIn(2, 16)
                    if (existing == null) {
                        while (players.size + bots.size >= effectiveMax && bots.isNotEmpty()) {
                            val botKeys = bots.keys.toList()
                            if (botKeys.isEmpty()) break
                            val chosen = botKeys[Random.nextInt(botKeys.size)]
                            bots.remove(chosen)
                            evictedBotId = chosen
                        }
                    }

                    val assignedTeam = when {
                        teamAssignments.containsKey(uid) -> teamAssignments.getValue(uid)
                        msg.has("team") && !msg.isNull("team") -> msg.optInt("team", 0).coerceIn(0, 4)
                        msg.has("preferredTeam") && !msg.isNull("preferredTeam") -> msg.optInt("preferredTeam", 0).coerceIn(0, 4)
                        existing != null -> existing.team
                        teamBased -> {
                            val t1 = players.values.count { it.team == 1 }
                            val t2 = players.values.count { it.team == 2 }
                            if (t1 <= t2) 1 else 2
                        }
                        else -> 0
                    }
                    teamAssignments[uid] = assignedTeam

                    playerState = existing?.apply {
                        connected = true
                        team = assignedTeam
                        callsign = msg.optString("callsign", callsign).take(24)
                        aircraftId = msg.optString("aircraftId", aircraftId).take(40)
                    } ?: LanPlayer(
                        userId = uid,
                        callsign = msg.optString("callsign", "LANPilot").take(24),
                        aircraftId = msg.optString("aircraftId", "GUNDAM_STRIKER").take(40),
                        team = assignedTeam,
                    )
                    players[uid] = playerState
                    conn.userId = uid
                }

                if (evictedBotId != null) {
                    broadcast(
                        JSONObject().apply {
                            put("type", "bot_evicted")
                            put("botId", evictedBotId)
                            put("joinedUserId", uid)
                        }
                    )
                }

                val ack = JSONObject().apply {
                    put("type", if (reconnected) "reconnect_restored" else "joined_ack")
                    put("roomCode", roomCode)
                    put("userId", uid)
                    put("hostUserId", hostUserId ?: uid)
                    put("isHost", hostUserId == uid)
                    put("assignedTeam", playerState.team)
                    put("evictedBotId", evictedBotId ?: JSONObject.NULL)
                    put("player", JSONObject().apply {
                        put("userId", playerState.userId)
                        put("score", playerState.score)
                        put("kills", playerState.kills)
                        put("hp", playerState.hp)
                        put("armor", playerState.armor)
                        put("alive", playerState.alive)
                        put("team", playerState.team)
                    })
                    put("snapshot", buildSnapshot(now))
                }
                conn.sendText(ack.toString())
                broadcast(
                    JSONObject().apply {
                        put("type", "player_joined")
                        put("userId", uid)
                        put("callsign", playerState.callsign)
                        put("team", playerState.team)
                    },
                    exclude = conn,
                )
            }
            "telemetry" -> {
                val uid = conn.userId ?: return
                val p = players[uid] ?: return
                p.x = msg.optDouble("x", p.x)
                p.y = msg.optDouble("y", p.y)
                p.vx = msg.optDouble("vx", 0.0)
                p.vy = msg.optDouble("vy", 0.0)
                p.headingDeg = msg.optDouble("headingDeg", 0.0)
                p.shieldActive = msg.optBoolean("shieldActive", false)
                p.boostActive = msg.optBoolean("boostActive", false)
                p.transformForm = msg.optString("transformForm", "NONE").take(32)
            }
            "select_team" -> {
                val uid = conn.userId ?: return
                val nextTeam = msg.optInt("team", 0).coerceIn(0, 4)
                teamAssignments[uid] = nextTeam
                players[uid]?.team = nextTeam
                broadcast(
                    JSONObject().apply {
                        put("type", "team_assigned")
                        put("userId", uid)
                        put("team", nextTeam)
                        put("teamSource", "PLAYER")
                    }
                )
            }
            "fire_weapon" -> {
                val uid = conn.userId ?: return
                val rawOwner = msg.optString("ownerId", uid)
                val ownerId = if ((rawOwner.startsWith("bot_") || rawOwner.startsWith("wave_bot_")) && hostUserId == uid) {
                    rawOwner
                } else uid
                val ownerTeam = players[ownerId]?.team ?: bots[ownerId]?.team ?: 0
                broadcast(
                    JSONObject().apply {
                        put("type", "remote_fire")
                        put("ownerId", ownerId)
                        put("ownerTeam", ownerTeam)
                        put("weaponType", msg.optString("weaponType", "LASER"))
                        put("x", msg.optDouble("x", 0.0))
                        put("y", msg.optDouble("y", 0.0))
                        put("vx", msg.optDouble("vx", 0.0))
                        put("vy", msg.optDouble("vy", 0.0))
                        put("headingDeg", msg.optDouble("headingDeg", 0.0))
                        put("damage", msg.optDouble("damage", 15.0))
                        if (msg.has("targetId") && !msg.isNull("targetId")) {
                            put("targetId", msg.optString("targetId"))
                        }
                        put("isMissile", msg.optBoolean("isMissile", false))
                        put("isSpecial", msg.optBoolean("isSpecial", false))
                    },
                    exclude = conn,
                )
            }
            "bot_snapshot" -> {
                val uid = conn.userId ?: return
                if (hostUserId != uid) return
                val arr = msg.optJSONArray("bots") ?: return
                synchronized(stateLock) {
                    val effectiveMax = maxPlayers.coerceIn(2, 16)
                    val botAllowed = (effectiveMax - players.size).coerceIn(0, 20)
                    val nextMap = HashMap<String, LanBot>()
                    val limit = minOf(arr.length(), botAllowed)
                    for (i in 0 until limit) {
                        val b = arr.optJSONObject(i) ?: continue
                        val bid = b.optString("id")
                        if (!bid.startsWith("bot_") && !bid.startsWith("wave_bot_")) continue
                        val prev = bots[bid]
                        nextMap[bid] = LanBot(
                            userId = bid,
                            callsign = b.optString("callsign", "Bot").take(24),
                            aircraftId = b.optString("aircraftId", "ROMULAN_NIGHTMARE").take(40),
                            isBotBoss = b.optBoolean("isBotBoss", false),
                            x = b.optDouble("x", 1600.0),
                            y = b.optDouble("y", 1600.0),
                            vx = b.optDouble("vx", 0.0),
                            vy = b.optDouble("vy", 0.0),
                            headingDeg = b.optDouble("headingDeg", 0.0),
                            hp = prev?.hp ?: b.optDouble("hp", 120.0),
                            maxHp = b.optDouble("maxHp", 120.0),
                            armor = prev?.armor ?: b.optDouble("armor", 60.0),
                            alive = b.optBoolean("alive", true),
                            score = prev?.score ?: b.optLong("score", 0L),
                            kills = prev?.kills ?: b.optInt("kills", 0),
                            team = b.optInt("team", 0).coerceIn(0, 4),
                            transformForm = b.optString("transformForm", "NONE").take(32),
                            badakExpiresAt = prev?.badakExpiresAt ?: 0L,
                        )
                    }
                    bots.clear()
                    bots.putAll(nextMap)
                }
            }
            "item_spawn" -> {
                val uid = conn.userId ?: return
                if (hostUserId != uid) return
                broadcast(
                    JSONObject().apply {
                        put("type", "item_spawned")
                        put("itemId", msg.optLong("itemId", now))
                        put("itemType", msg.optString("itemType", "HEALTH_REPAIR"))
                        put("x", msg.optDouble("x", 1600.0))
                        put("y", msg.optDouble("y", 1600.0))
                    },
                    exclude = conn,
                )
            }
            "pickup_request" -> {
                val itemType = msg.optString("itemType")
                val uid = msg.optString("userId").ifBlank { conn.userId.orEmpty() }
                val isHuman = msg.optBoolean("isHuman", true) && !uid.startsWith("bot_") && !uid.startsWith("wave_bot_")
                if (!isHuman && (itemType == "DIVINE_DROP" || itemType == "EVIL_DROP")) {
                    conn.sendText(JSONObject().apply {
                        put("type", "pickup_rejected")
                        put("reason", "BOT_FORBIDDEN_LEGENDARY_DROP")
                    }.toString())
                    return
                }
                when (itemType) {
                    "DIVINE_DROP" -> {
                        players[uid]?.divineExpiresAt = now + 3000L
                        broadcast(JSONObject().apply {
                            put("type", "divine_granted")
                            put("userId", uid)
                            put("durationMs", 3000L)
                        })
                    }
                    "EVIL_DROP" -> {
                        players[uid]?.evilBossExpiresAt = now + 3000L
                        broadcast(JSONObject().apply {
                            put("type", "evil_boss_started")
                            put("bossUserId", uid)
                            put("durationMs", 3000L)
                        })
                    }
                    "NAMPAN_MBG" -> {
                        if (isHuman) players[uid]?.nampanExpiresAt = now + 2000L
                        else bots[uid]?.badakExpiresAt = now + 2000L
                        broadcast(JSONObject().apply {
                            put("type", "nampan_mbg_activated")
                            put("userId", uid)
                            put("isHuman", isHuman)
                            put("durationMs", 2000L)
                        })
                    }
                    else -> {
                        val itemId = msg.optLong("itemId", 0L)
                        if (itemId > 0L) {
                            broadcast(JSONObject().apply {
                                put("type", "item_collected")
                                put("itemId", itemId)
                                put("collectorId", uid)
                                put("itemType", itemType)
                            })
                        }
                    }
                }
            }
            "damage_claim" -> {
                val atkId = msg.optString("attackerId")
                val tgtId = msg.optString("targetId")
                val dmg = msg.optDouble("damage", 0.0).coerceIn(0.0, 250.0)
                val targetP = players[tgtId]
                val targetB = bots[tgtId]
                var hp = targetP?.hp ?: targetB?.hp ?: return
                var armor = targetP?.armor ?: targetB?.armor ?: 0.0
                var alive = targetP?.alive ?: targetB?.alive ?: return
                if (!alive) return

                var rem = dmg
                if (armor > 0.0) {
                    val abs = minOf(armor, rem * 0.65)
                    armor -= abs
                    rem -= abs
                }
                hp = (hp - rem).coerceAtLeast(0.0)
                if (hp <= 0.0) {
                    alive = false
                    players[atkId]?.let {
                        it.kills++
                        it.score += 150L
                    }
                    targetP?.respawnAt = now + 2500L
                }
                targetP?.let { it.hp = hp; it.armor = armor; it.alive = alive }
                targetB?.let { it.hp = hp; it.armor = armor; it.alive = alive }

                broadcast(
                    JSONObject().apply {
                        put("type", "damage_validated")
                        put("attackerId", atkId)
                        put("targetId", tgtId)
                        put("targetHp", hp)
                        put("targetArmor", armor)
                        put("targetAlive", alive)
                        put("attackerScore", players[atkId]?.score ?: 0L)
                        put("attackerKills", players[atkId]?.kills ?: 0)
                    }
                )
            }
        }
    }

    private fun broadcastSnapshotLoop() {
        if (clients.isEmpty()) return
        val now = System.currentTimeMillis()
        for (p in players.values) {
            if (!p.alive && p.respawnAt > 0L && now >= p.respawnAt) {
                p.alive = true
                p.respawnAt = 0L
                p.hp = p.maxHp
                p.armor = p.maxArmor
                broadcast(JSONObject().apply {
                    put("type", "player_respawned")
                    put("userId", p.userId)
                    put("hp", p.hp)
                    put("armor", p.armor)
                })
            }
        }
        broadcast(buildSnapshot(now))
    }

    private fun buildSnapshot(now: Long): JSONObject {
        val pArr = JSONArray()
        for (p in players.values) {
            pArr.put(JSONObject().apply {
                put("userId", p.userId)
                put("callsign", p.callsign)
                put("aircraftId", p.aircraftId)
                put("isHuman", true)
                put("x", p.x)
                put("y", p.y)
                put("vx", p.vx)
                put("vy", p.vy)
                put("headingDeg", p.headingDeg)
                put("hp", p.hp)
                put("maxHp", p.maxHp)
                put("armor", p.armor)
                put("score", p.score)
                put("kills", p.kills)
                put("alive", p.alive)
                put("shieldActive", p.shieldActive)
                put("boostActive", p.boostActive)
                put("nampanSuperShotRemainingMs", (p.nampanExpiresAt - now).coerceAtLeast(0L))
                put("divineRemainingMs", (p.divineExpiresAt - now).coerceAtLeast(0L))
                put("evilBossRemainingMs", (p.evilBossExpiresAt - now).coerceAtLeast(0L))
                put("transformForm", p.transformForm)
                put("team", p.team)
            })
        }
        val bArr = JSONArray()
        for (b in bots.values) {
            bArr.put(JSONObject().apply {
                put("userId", b.userId)
                put("callsign", b.callsign)
                put("aircraftId", b.aircraftId)
                put("isHuman", false)
                put("isBotBoss", b.isBotBoss)
                put("x", b.x)
                put("y", b.y)
                put("vx", b.vx)
                put("vy", b.vy)
                put("headingDeg", b.headingDeg)
                put("hp", b.hp)
                put("maxHp", b.maxHp)
                put("armor", b.armor)
                put("score", b.score)
                put("kills", b.kills)
                put("alive", b.alive)
                put("badakTransformRemainingMs", (b.badakExpiresAt - now).coerceAtLeast(0L))
                put("transformForm", b.transformForm)
                put("team", b.team)
            })
        }
        return JSONObject().apply {
            put("type", "state_snapshot")
            put("serverTimeMs", now)
            put("roomCode", roomCode)
            put("hostUserId", hostUserId ?: "")
            put("players", pArr)
            put("bots", bArr)
        }
    }

    private fun broadcast(obj: JSONObject, exclude: ClientConn? = null) {
        val str = obj.toString()
        for (c in clients) {
            if (c !== exclude) {
                c.sendText(str)
            }
        }
    }

    private fun readHttpHeaders(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (buf.size() < 8192) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return buf.toString(Charsets.US_ASCII.name())
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun readWsFrame(input: InputStream): Pair<Int, String?>? {
        val b0 = input.read()
        if (b0 == -1) return null
        val b1 = input.read()
        if (b1 == -1) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi == -1 || lo == -1) return null
            len = ((hi shl 8) or lo).toLong()
        } else if (len == 127L) {
            len = 0L
            for (i in 0 until 8) {
                val x = input.read()
                if (x == -1) return null
                len = (len shl 8) or x.toLong()
            }
        }
        if (len < 0L || len > 131072L) return null
        val maskKey = if (masked) {
            ByteArray(4) {
                val m = input.read()
                if (m == -1) return null
                m.toByte()
            }
        } else null
        val payload = ByteArray(len.toInt())
        var readTotal = 0
        while (readTotal < payload.size) {
            val n = input.read(payload, readTotal, payload.size - readTotal)
            if (n <= 0) return null
            readTotal += n
        }
        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return if (opcode == 0x01) {
            opcode to payload.toString(Charsets.UTF_8)
        } else {
            opcode to null
        }
    }

    companion object {
        private const val TAG = "LanWsServer"
        const val DEFAULT_LAN_PORT = 8765

        fun getLocalLanIpAddress(): String {
            return try {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                    ?.hostAddress
                    ?: "127.0.0.1"
            } catch (_: Exception) {
                "127.0.0.1"
            }
        }
    }
}
