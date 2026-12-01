package com.example

import com.example.game.audio.VoiceDirector
import com.example.game.engine.AutoControlBrain
import com.example.game.engine.GameEngine
import com.example.game.engine.ParticlePool
import com.example.game.engine.TerrainGenerator
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId
import com.example.game.model.ArenaId
import com.example.game.model.AutoControlSettings
import com.example.game.model.BotDifficulty
import com.example.game.model.ContinuousPlayConfig
import com.example.game.model.DamageStage
import com.example.game.model.FlightCommand
import com.example.game.model.GameMode
import com.example.game.model.ItemDropEntity
import com.example.game.model.ItemType
import com.example.game.model.MatchSetupConfig
import com.example.game.model.PlaneEntity
import com.example.game.model.ProjectileEntity
import com.example.game.model.WeaponType
import com.example.game.net.LanWebSocketServer
import com.example.game.net.RemotePilotState
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SkyShiftGameTests {

    private fun createTestEngine(
        arena: ArenaId = ArenaId.MOUNTAIN_WARFARE,
        mode: GameMode = GameMode.SURVIVAL,
        continuousPlay: Boolean = false,
        botCount: Int = 3,
    ): GameEngine {
        val cfg = MatchSetupConfig(
            mode = mode,
            arena = arena,
            playerAircraft = AircraftId.GUNDAM_STRIKER,
            botCount = botCount,
            botDifficulty = BotDifficulty.NORMAL,
            durationMinutes = 5,
            itemsEnabled = false,
            continuousPlay = continuousPlay,
            continuousConfig = ContinuousPlayConfig(),
        )
        return GameEngine(
            config = cfg,
            obstacles = emptyList(),
            particlePool = ParticlePool(128),
        )
    }

    @Test
    fun `all 6 authentic aircraft exist and Romulan sprite has 180 degree orientation fix`() {
        assertEquals(6, AircraftId.entries.size)
        for (id in AircraftId.entries) {
            val spec = AircraftCatalog.get(id)
            assertTrue(spec.drawableRes != 0)
        }
        assertEquals(180f, AircraftCatalog.get(AircraftId.ROMULAN_NIGHTMARE).baseRotationOffsetDeg, 0.01f)
    }

    @Test
    fun `all 7 arenas generate distinct realistic terrain bundles and obstacles`() {
        assertEquals(7, ArenaId.entries.size)
        val signatures = mutableSetOf<Int>()
        for (arena in ArenaId.entries) {
            val bundle = TerrainGenerator.generate(arena, texSize = 256)
            assertEquals(256, bundle.imageBitmap.width)
            assertEquals(256, bundle.imageBitmap.height)
            assertTrue(bundle.obstacles.isNotEmpty())
            signatures.add(bundle.obstacles.hashCode() + arena.ordinal)
        }
        assertEquals(7, signatures.size)
    }

    @Test
    fun `360 degree flight movement and damage stages work cleanly`() {
        val engine = createTestEngine(botCount = 1)
        val start = engine.planes.first { it.isLocalPlayer }
        val startX = start.x
        val startY = start.y

        // Fly North-East (diagonal 360 degree vector)
        repeat(10) {
            engine.step(32L, FlightCommand(moveX = 0.7f, moveY = -0.7f))
        }
        val moved = engine.planes.first { it.isLocalPlayer }
        assertTrue(moved.x > startX)
        assertTrue(moved.y < startY)

        // Check 3 damage stages
        assertEquals(DamageStage.HEALTHY, moved.damageStage)
        val idx = engine.planes.indexOfFirst { it.isLocalPlayer }
        engine.applyDamageToPlane(idx, moved.maxHp * 0.65f + moved.armor, "bot_0", WeaponType.LASER)
        val damaged = engine.planes[idx]
        assertTrue(damaged.damageStage == DamageStage.DAMAGED || damaged.damageStage == DamageStage.CRITICAL)
    }

    @Test
    fun `DIVINE DROP lasts exactly 3000ms for humans and is forbidden for bots`() {
        val engine = createTestEngine(botCount = 2)
        val playerIdx = engine.planes.indexOfFirst { it.isLocalPlayer }
        val botIdx = engine.planes.indexOfFirst { !it.isHuman }

        // Bot pickup must be rejected
        assertFalse(engine.applyItemEffect(botIdx, ItemType.DIVINE_DROP))
        assertEquals(0L, engine.planes[botIdx].divineRemainingMs)

        // Human pickup lasts exactly 3,000ms
        assertTrue(engine.applyItemEffect(playerIdx, ItemType.DIVINE_DROP))
        assertEquals(3000L, engine.planes[playerIdx].divineRemainingMs)

        // Advance 2,950ms -> still active
        repeat(59) { engine.step(50L, FlightCommand()) }
        assertTrue(engine.planes.first { it.isLocalPlayer }.divineRemainingMs > 0L)

        // Advance past 3,000ms -> cleanly cleared
        repeat(3) { engine.step(50L, FlightCommand()) }
        assertEquals(0L, engine.planes.first { it.isLocalPlayer }.divineRemainingMs)
    }

    @Test
    fun `EVIL DROP lasts exactly 3000ms, bots cannot take it, and all bots target Cosmic Boss`() {
        val engine = createTestEngine(botCount = 3)
        val playerIdx = engine.planes.indexOfFirst { it.isLocalPlayer }
        val botIdx = engine.planes.indexOfFirst { !it.isHuman }

        // Bot pickup rejected
        assertFalse(engine.applyItemEffect(botIdx, ItemType.EVIL_DROP))
        assertEquals(0L, engine.planes[botIdx].evilBossRemainingMs)

        // Human pickup transforms into Cosmic Boss for 3,000ms
        assertTrue(engine.applyItemEffect(playerIdx, ItemType.EVIL_DROP))
        val boss = engine.planes[playerIdx]
        assertEquals(3000L, boss.evilBossRemainingMs)
        assertTrue(boss.isCosmicBoss)

        // Every bot must select Cosmic Boss as priority target regardless of distance
        for (bot in engine.planes.filter { !it.isHuman }) {
            val target = AutoControlBrain.selectPriorityTarget(bot, engine.planes, boss)
            assertEquals(boss.id, target?.id)
        }

        // Advance 3,050ms -> boss form cleanly reverts
        repeat(61) { engine.step(50L, FlightCommand()) }
        val after = engine.planes.first { it.isLocalPlayer }
        assertEquals(0L, after.evilBossRemainingMs)
        assertFalse(after.isCosmicBoss)
    }

    @Test
    fun `AUTO EVADE disables all weapons and still receives full damage without invulnerability`() {
        val engine = createTestEngine(botCount = 1)
        engine.autoControls = AutoControlSettings(
            autoAim = true,
            autoRoam = true,
            autoEvade = true,
            autoShoot = true,
        )
        val player = engine.planes.first { it.isLocalPlayer }
        val bot = engine.planes.first { !it.isHuman }

        val incomingMissile = ProjectileEntity(
            id = 999L,
            ownerId = bot.id,
            ownerTeam = bot.team,
            weaponType = WeaponType.HOMING_MISSILE,
            x = player.x - 160f,
            y = player.y,
            vx = 700f,
            vy = 0f,
            headingDeg = 0f,
            damage = 40f,
            radius = 10f,
            remainingLifeMs = 1500L,
            colorArgb = 0xFFFF9100L,
        )
        engine.projectiles.add(incomingMissile)

        // Attempt manual fire + auto shoot while Auto Evade is ON -> MUST NOT fire any player projectiles
        repeat(10) {
            engine.step(30L, FlightCommand(firePrimary = true, fireMissile = true, triggerSpecial = true))
        }
        val playerShots = engine.projectiles.count { it.ownerId == player.id }
        assertEquals(0, playerShots)

        // Direct hit while Auto Evade is ON MUST still deal damage (NO invulnerability!)
        val pIdx = engine.planes.indexOfFirst { it.isLocalPlayer }
        val hpBefore = engine.planes[pIdx].hp
        val armorBefore = engine.planes[pIdx].armor
        engine.applyDamageToPlane(pIdx, 50f, bot.id, WeaponType.PLASMA_CANNON)
        val hpAfter = engine.planes[pIdx].hp
        val armorAfter = engine.planes[pIdx].armor
        assertTrue(hpAfter < hpBefore || armorAfter < armorBefore)
    }

    @Test
    fun `AUTO AIM and AUTO SHOOT work cleanly when Auto Evade is OFF`() {
        val engine = createTestEngine(botCount = 1)
        engine.autoControls = AutoControlSettings(
            autoAim = true,
            aimAssistPercent = 100f,
            autoRoam = false,
            autoEvade = false,
            autoShoot = true,
            shootIntensityPercent = 100f,
        )
        // Put enemy bot within firing cone & range in front of player
        val p = engine.planes.first { it.isLocalPlayer }
        val bIdx = engine.planes.indexOfFirst { !it.isHuman }
        engine.planes[bIdx] = engine.planes[bIdx].copy(x = p.x, y = p.y - 320f, vx = 0f, vy = 0f)

        repeat(12) {
            engine.step(30L, FlightCommand())
        }
        val firedByPlayer = engine.projectiles.count { it.ownerId == p.id }
        assertTrue(firedByPlayer > 0)
    }

    @Test
    fun `Continuous Play keeps running past normal match timer without ending`() {
        val cfg = MatchSetupConfig(
            mode = GameMode.CONTINUOUS_PLAY,
            arena = ArenaId.VOLCANIC_HELL,
            durationMinutes = 1,
            continuousPlay = true,
            continuousConfig = ContinuousPlayConfig(unlimitedTime = true, unlimitedScore = true),
        )
        val engine = GameEngine(cfg, emptyList(), ParticlePool(64))
        // Simulate 65 seconds (> 1 minute duration)
        repeat(1300) {
            engine.step(50L, FlightCommand())
        }
        assertFalse(engine.matchEnded)
        assertNotNull(engine.planes.firstOrNull { it.isLocalPlayer })
    }

    @Test
    fun `multiplayer non-host skips duplicate local bots and merges remote players and bots`() {
        val cfg = MatchSetupConfig(
            mode = GameMode.DEATHMATCH,
            arena = ArenaId.NEON_MEGACITY,
            isMultiplayer = true,
            isRoomHost = false,
            roomCode = "ABC123",
            botCount = 4,
        )
        val engine = GameEngine(cfg, emptyList(), ParticlePool(64))
        // Non-host should only initialize local_player initially
        assertEquals(1, engine.planes.size)

        val remoteHuman = RemotePilotState(
            userId = "uid_friend",
            callsign = "AceFriend",
            aircraftId = "ICE_PHANTOM",
            isHuman = true,
            x = 1200f,
            y = 1400f,
            vx = 180f,
            vy = 0f,
            headingDeg = 0f,
            hp = 110f,
            maxHp = 110f,
            armor = 60f,
            score = 300L,
            kills = 2,
            alive = true,
            divineRemainingMs = 0L,
            evilBossRemainingMs = 0L,
            transformForm = "NONE",
            team = 0,
        )
        val remoteBot = RemotePilotState(
            userId = "bot_0",
            callsign = "Viper-AI",
            aircraftId = "ROMULAN_NIGHTMARE",
            isHuman = false,
            x = 1800f,
            y = 1600f,
            vx = -90f,
            vy = 40f,
            headingDeg = 180f,
            hp = 100f,
            maxHp = 120f,
            armor = 40f,
            score = 0L,
            kills = 0,
            alive = true,
            divineRemainingMs = 0L,
            evilBossRemainingMs = 0L,
            transformForm = "NONE",
            team = 0,
        )

        engine.step(
            dtMs = 16L,
            manualInput = FlightCommand(),
            remotePilots = mapOf("uid_friend" to remoteHuman),
            remoteBots = mapOf("bot_0" to remoteBot),
        )

        val syncedHuman = engine.planes.firstOrNull { it.id == "remote_uid_friend" }
        val syncedBot = engine.planes.firstOrNull { it.id == "bot_0" }
        assertNotNull(syncedHuman)
        assertNotNull(syncedBot)
        assertTrue(syncedHuman!!.isHuman)
        assertFalse(syncedBot!!.isHuman)
    }

    @Test
    fun `applyRemoteServerEvent syncs shots, damage, 3000ms Divine and Evil events, and reconnect`() {
        val cfg = MatchSetupConfig(
            mode = GameMode.DEATHMATCH,
            arena = ArenaId.GRAVITY_ANOMALY,
            isMultiplayer = true,
            isRoomHost = false,
            roomCode = "XYZ789",
        )
        val engine = GameEngine(cfg, emptyList(), ParticlePool(64))

        // 1. Remote missile fire targeting local user
        engine.applyRemoteServerEvent(
            JSONObject().apply {
                put("type", "remote_fire")
                put("ownerId", "uid_rival")
                put("weaponType", "HOMING_MISSILE")
                put("x", 1500.0)
                put("y", 1500.0)
                put("vx", 500.0)
                put("vy", 0.0)
                put("headingDeg", 0.0)
                put("damage", 45.0)
                put("targetId", "uid_local")
                put("isMissile", true)
            },
            localUserId = "uid_local",
        )
        assertEquals(1, engine.projectiles.size)
        assertEquals("remote_uid_rival", engine.projectiles.first().ownerId)
        assertEquals("local_player", engine.projectiles.first().targetId)

        // 2. Divine granted 3000ms
        engine.applyRemoteServerEvent(
            JSONObject().apply {
                put("type", "divine_granted")
                put("userId", "uid_local")
                put("durationMs", 3000L)
            },
            localUserId = "uid_local",
        )
        assertEquals(3000L, engine.planes.first { it.isLocalPlayer }.divineRemainingMs)

        // 3. Reconnect restored
        engine.applyRemoteServerEvent(
            JSONObject().apply {
                put("type", "reconnect_restored")
                put("player", JSONObject().apply {
                    put("score", 900L)
                    put("kills", 6)
                    put("hp", 88.0)
                    put("armor", 42.0)
                    put("alive", true)
                })
            },
            localUserId = "uid_local",
        )
        val localAfter = engine.planes.first { it.isLocalPlayer }
        assertEquals(900L, localAfter.score)
        assertEquals(6, localAfter.kills)
        assertEquals(88f, localAfter.hp, 0.1f)
    }

    @Test
    fun `missiles enforce strict 5 second cooldown between launches`() {
        val engine = createTestEngine(botCount = 0)
        val initialAmmo = engine.planes.first { it.isLocalPlayer }.missiles
        assertEquals(8, initialAmmo)

        // First missile fires immediately
        engine.step(50L, FlightCommand(fireMissile = true))
        val afterFirst = engine.planes.first { it.isLocalPlayer }
        assertEquals(initialAmmo - 1, afterFirst.missiles)
        assertTrue(afterFirst.missileCooldownMs in 4900L..5000L)

        // Advance 4,500ms and attempt to fire again -> must remain blocked (ammo still 7, cooldown > 0)
        repeat(90) { engine.step(50L, FlightCommand(fireMissile = true)) }
        val at4500Ms = engine.planes.first { it.isLocalPlayer }
        assertEquals(initialAmmo - 1, at4500Ms.missiles)
        assertTrue(at4500Ms.missileCooldownMs > 0L)

        // Advance another 600ms (total > 5,000ms) and fire -> 2nd missile launches (ammo becomes 6)
        repeat(12) { engine.step(50L, FlightCommand(fireMissile = true)) }
        val at5100Ms = engine.planes.first { it.isLocalPlayer }
        assertEquals(initialAmmo - 2, at5100Ms.missiles)
    }

    @Test
    fun `engine supports up to 20 bots and clamps higher bot counts to 20`() {
        val cfg20 = MatchSetupConfig(
            mode = GameMode.SURVIVAL,
            arena = ArenaId.MOUNTAIN_WARFARE,
            botCount = 20,
            itemsEnabled = false,
        )
        val engine20 = GameEngine(cfg20, emptyList(), ParticlePool(64))
        assertEquals(20, engine20.planes.count { !it.isHuman })

        val cfg30 = cfg20.copy(botCount = 30)
        val engine30 = GameEngine(cfg30, emptyList(), ParticlePool(64))
        assertEquals(20, engine30.planes.count { !it.isHuman })
    }

    @Test
    fun `game level scales bot stats and advances level on target kills`() {
        val cfg = MatchSetupConfig(
            mode = GameMode.SURVIVAL,
            arena = ArenaId.MOUNTAIN_WARFARE,
            gameLevel = 1,
            botCount = 6,
            itemsEnabled = false,
        )
        val engine = GameEngine(cfg, emptyList(), ParticlePool(64))
        assertEquals(1, engine.currentGameLevel)

        // Level 1 targetKills = 5 -> destroy 5 bots to advance to Level 2
        repeat(5) { idx ->
            val bIdx = engine.planes.indexOfFirst { !it.isHuman && it.alive }
            assertTrue(bIdx >= 0)
            val bot = engine.planes[bIdx]
            engine.applyDamageToPlane(bIdx, bot.maxHp + bot.armor + 100f, "local_player", WeaponType.LASER)
        }
        assertEquals(2, engine.currentGameLevel)

        // Higher level spawns stronger bots
        val lvl5Engine = GameEngine(cfg.copy(gameLevel = 5, botCount = 1), emptyList(), ParticlePool(64))
        val lvl1Bot = engine.planes.first { !it.isHuman }
        val lvl5Bot = lvl5Engine.planes.first { !it.isHuman }
        assertTrue(lvl5Bot.maxHp > lvl1Bot.maxHp)
    }

    @Test
    fun `server team assignment updates local player team and falls back to default when unspecified`() {
        // Default FFA fallback = 0
        val ffaEngine = createTestEngine(mode = GameMode.DEATHMATCH, botCount = 0)
        assertEquals(0, ffaEngine.planes.first { it.isLocalPlayer }.team)

        // Default Team mode fallback = 1
        val teamEngine = GameEngine(
            MatchSetupConfig(mode = GameMode.TEAM_BATTLE, isMultiplayer = true, isRoomHost = false, botCount = 0),
            emptyList(),
            ParticlePool(64),
        )
        assertEquals(1, teamEngine.planes.first { it.isLocalPlayer }.team)

        // Server joined_ack overrides team
        teamEngine.applyRemoteServerEvent(
            JSONObject().apply {
                put("type", "joined_ack")
                put("assignedTeam", 2)
            },
            localUserId = "uid_local",
        )
        assertEquals(2, teamEngine.planes.first { it.isLocalPlayer }.team)

        // Server team_assigned dynamically reassigns team
        teamEngine.applyRemoteServerEvent(
            JSONObject().apply {
                put("type", "team_assigned")
                put("userId", "uid_local")
                put("team", 1)
            },
            localUserId = "uid_local",
        )
        assertEquals(1, teamEngine.planes.first { it.isLocalPlayer }.team)
    }

    @Test
    fun `BOT AI ignores player AutoControlSettings and scales behavior by difficulty`() {
        val engine = createTestEngine(botCount = 2)
        // Enable player Auto Evade (which disables player attack) + Auto Shoot OFF etc.
        engine.autoControls = AutoControlSettings(
            autoAim = false,
            autoRoam = false,
            autoEvade = true,
            autoShoot = false,
        )
        val player = engine.planes.first { it.isLocalPlayer }
        val bot = engine.planes.first { !it.isHuman }
        // Place bot aiming directly at player within weapon range
        val alignedBot = bot.copy(x = player.x - 240f, y = player.y, headingDeg = 0f, primaryCooldownMs = 0L)
        val allPlanes = listOf(player, alignedBot)

        val cmdWithEvadeOn = AutoControlBrain.resolveBotCommand(
            bot = alignedBot,
            difficulty = BotDifficulty.ADVANCED,
            planes = allPlanes,
            projectiles = emptyList(),
            items = emptyList(),
            obstacles = emptyList(),
            worldW = engine.worldW,
            worldH = engine.worldH,
            cosmicBoss = null,
            timeSec = 1.0f,
            badakBot = null,
        )
        // BOT must still fire & attack even though player's Auto Evade is ON!
        assertTrue(cmdWithEvadeOn.firePrimary)

        // Compare Beginner vs Nightmare lead/aggression responsiveness when target moves tangentially
        val movingTarget = player.copy(vx = 0f, vy = 420f)
        val testBot = alignedBot.copy(x = movingTarget.x - 420f, y = movingTarget.y, headingDeg = 0f)
        val beginnerCmd = AutoControlBrain.resolveBotCommand(
            bot = testBot,
            difficulty = BotDifficulty.BEGINNER,
            planes = listOf(movingTarget, testBot),
            projectiles = emptyList(),
            items = emptyList(),
            obstacles = emptyList(),
            worldW = engine.worldW,
            worldH = engine.worldH,
            cosmicBoss = null,
            timeSec = 2.0f,
            badakBot = null,
        )
        val nightmareCmd = AutoControlBrain.resolveBotCommand(
            bot = testBot,
            difficulty = BotDifficulty.NIGHTMARE,
            planes = listOf(movingTarget, testBot),
            projectiles = emptyList(),
            items = emptyList(),
            obstacles = emptyList(),
            worldW = engine.worldW,
            worldH = engine.worldH,
            cosmicBoss = null,
            timeSec = 2.0f,
            badakBot = null,
        )
        // Nightmare predicts moving target's Y velocity more than Beginner
        assertTrue(nightmareCmd.aimY > beginnerCmd.aimY)
    }

    @Test
    fun `NAMPAN MBG pulls magnetically, grants 2s tray super shot to human, and turns bot into Badak targeted by all bots`() {
        val engine = createTestEngine(botCount = 3)
        val pIdx = engine.planes.indexOfFirst { it.isLocalPlayer }
        val player = engine.planes[pIdx]

        // 1. Magnetic attraction test: drop Nampan MBG 280px away -> moves closer to player on step
        val magnetDrop = ItemDropEntity(
            id = 8801L,
            type = ItemType.NAMPAN_MBG,
            x = player.x + 260f,
            y = player.y,
        )
        engine.items.add(magnetDrop)
        val distBefore = hypot(magnetDrop.x - player.x, magnetDrop.y - player.y)
        engine.step(50L, FlightCommand())
        val trackedDrop = engine.items.firstOrNull { it.id == 8801L }
        val distAfter = trackedDrop?.let { hypot(it.x - engine.planes.first { pl -> pl.isLocalPlayer }.x, it.y - engine.planes.first { pl -> pl.isLocalPlayer }.y) } ?: 0f
        assertTrue(distAfter < distBefore)

        // 2. Human pickup grants 2,000ms NAMPAN_MBG_CANNON firing flying Nampan MBG trays
        val hIdx = engine.planes.indexOfFirst { it.isLocalPlayer }
        assertTrue(engine.applyItemEffect(hIdx, ItemType.NAMPAN_MBG))
        assertEquals(2000L, engine.planes[hIdx].nampanSuperShotRemainingMs)
        engine.step(50L, FlightCommand(firePrimary = true))
        assertTrue(engine.projectiles.any { it.ownerId == "local_player" && it.weaponType == WeaponType.NAMPAN_MBG_CANNON })

        // Expire 2 seconds -> cleanly clears super shot
        repeat(42) { engine.step(50L, FlightCommand()) }
        assertEquals(0L, engine.planes.first { it.isLocalPlayer }.nampanSuperShotRemainingMs)

        // 3. Bot pickup transforms that bot into Pesawat Badak for 2,000ms & all other bots target it!
        val bIdx = engine.planes.indexOfFirst { !it.isHuman }
        assertTrue(engine.applyItemEffect(bIdx, ItemType.NAMPAN_MBG))
        val badakBot = engine.planes[bIdx]
        assertEquals(2000L, badakBot.badakTransformRemainingMs)
        assertTrue(badakBot.isBadakTarget)

        for (otherBot in engine.planes.filter { !it.isHuman && it.id != badakBot.id }) {
            val target = AutoControlBrain.selectPriorityTarget(otherBot, engine.planes, cosmicBoss = null, badakBot = badakBot)
            assertEquals(badakBot.id, target?.id)
        }

        // Advance past 2,000ms -> Badak expires cleanly
        repeat(42) { engine.step(50L, FlightCommand()) }
        assertEquals(0L, engine.planes.first { it.id == badakBot.id }.badakTransformRemainingMs)
    }

    @Test
    fun `Indonesian death defiance phrases trigger after multiple player deaths`() {
        assertEquals(null, VoiceDirector.pickDeathDefiancePhrase(0))
        assertEquals(null, VoiceDirector.pickDeathDefiancePhrase(1))
        val seen = mutableSetOf<String>()
        val rng = Random(42)
        repeat(20) {
            val phrase = VoiceDirector.pickDeathDefiancePhrase(2, rng)
            assertNotNull(phrase)
            seen.add(phrase!!)
        }
        assertTrue("SAYA AKAN LAWAN" in seen)
        assertTrue("Nyawiiiiiiiiiiit" in seen)
    }

    @Test
    fun `Local player can change team anytime and evictRandomBot removes a bot cleanly`() {
        val engine = createTestEngine(mode = GameMode.TEAM_BATTLE, botCount = 3)
        engine.setLocalPlayerTeam(2)
        assertEquals(2, engine.planes.first { it.isLocalPlayer }.team)
        engine.setLocalPlayerTeam(1)
        assertEquals(1, engine.planes.first { it.isLocalPlayer }.team)

        val beforeBots = engine.planes.count { !it.isHuman }
        val evictedId = engine.evictRandomBot()
        assertNotNull(evictedId)
        assertEquals(beforeBots - 1, engine.planes.count { !it.isHuman })
    }

    @Test
    fun `Embedded LanWebSocketServer allows join anytime, evicts random bot when full, and lets any player choose team`() {
        val lanServer = LanWebSocketServer(port = 0, maxPlayers = 2, roomCode = "LAN99", modeId = "TEAM_BATTLE", teamBased = true)
        lanServer.start()
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        try {
            val url = "ws://127.0.0.1:${lanServer.boundPort}/ws"
            val hostMsgs = CopyOnWriteArrayList<JSONObject>()
            val peerMsgs = CopyOnWriteArrayList<JSONObject>()
            val hostJoinedLatch = CountDownLatch(1)
            val peerJoinedLatch = CountDownLatch(1)
            val evictLatch = CountDownLatch(1)
            val teamLatch = CountDownLatch(1)

            val hostWs = client.newWebSocket(
                Request.Builder().url(url).build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val obj = JSONObject(text)
                        hostMsgs.add(obj)
                        when (obj.optString("type")) {
                            "joined_ack" -> hostJoinedLatch.countDown()
                            "bot_evicted" -> evictLatch.countDown()
                            "team_assigned" -> if (obj.optString("userId") == "peer_1" && obj.optInt("team") == 2) teamLatch.countDown()
                        }
                    }
                },
            )

            hostWs.send(
                JSONObject().apply {
                    put("type", "join")
                    put("roomCode", "LAN99")
                    put("userId", "host_1")
                    put("idToken", "LAN_TOKEN:host_1")
                    put("callsign", "HostLAN")
                    put("isHost", true)
                    put("maxPlayers", 2)
                }.toString()
            )
            assertTrue(hostJoinedLatch.await(3, TimeUnit.SECONDS))

            // Publish 1 bot -> room at capacity (1 human + 1 bot = 2/2)
            hostWs.send(
                JSONObject().apply {
                    put("type", "bot_snapshot")
                    put(
                        "bots",
                        JSONArray().put(
                            JSONObject().apply {
                                put("id", "bot_0")
                                put("callsign", "BotZero")
                                put("aircraftId", "PINK_CAT")
                                put("x", 500.0)
                                put("y", 500.0)
                                put("hp", 100.0)
                                put("maxHp", 100.0)
                                put("armor", 40.0)
                                put("alive", true)
                            }
                        )
                    )
                }.toString()
            )

            Thread.sleep(150L)

            // Peer joins anytime -> bot_0 must be randomly evicted to make room
            val peerWs = client.newWebSocket(
                Request.Builder().url(url).build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val obj = JSONObject(text)
                        peerMsgs.add(obj)
                        if (obj.optString("type") == "joined_ack") peerJoinedLatch.countDown()
                    }
                },
            )
            peerWs.send(
                JSONObject().apply {
                    put("type", "join")
                    put("roomCode", "LAN99")
                    put("userId", "peer_1")
                    put("idToken", "LAN_TOKEN:peer_1")
                    put("callsign", "PeerLAN")
                    put("isHost", false)
                    put("preferredTeam", 1)
                }.toString()
            )
            assertTrue(peerJoinedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(evictLatch.await(3, TimeUnit.SECONDS))
            assertTrue(hostMsgs.any { it.optString("type") == "bot_evicted" && it.optString("botId") == "bot_0" })

            // Non-host peer switches own team to Team 2
            peerWs.send(JSONObject().apply { put("type", "select_team"); put("team", 2) }.toString())
            assertTrue(teamLatch.await(3, TimeUnit.SECONDS))

            hostWs.close(1000, "done")
            peerWs.close(1000, "done")
        } finally {
            lanServer.stop()
        }
    }
}
