package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import com.example.game.audio.AudioEngine
import com.example.game.audio.SfxType
import com.example.game.audio.VoiceDirector
import com.example.game.engine.EngineEventListener
import com.example.game.engine.GameEngine
import com.example.game.engine.ParticlePool
import com.example.game.engine.TerrainGenerator
import com.example.game.model.AircraftId
import com.example.game.model.ArenaUiSnapshot
import com.example.game.model.AutoControlSettings
import com.example.game.model.FlightCommand
import com.example.game.model.GraphicsQuality
import com.example.game.model.ItemDropEntity
import com.example.game.model.ItemType
import com.example.game.model.MatchSetupConfig
import com.example.game.model.TransformForm
import com.example.game.model.WeaponType
import com.example.game.net.MultiplayerSocketClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import com.example.game.render.AircraftSpriteAtlas
import com.example.game.render.ArenaRenderer.renderArena
import com.example.game.render.ArenaRenderer.renderRadarMinimap
import com.example.ui.theme.CrimsonBoss
import com.example.ui.theme.DeepOrbit
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldShield
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.PanelSurface
import com.example.ui.theme.PlasmaViolet
import com.example.ui.theme.SolarGold
import com.example.ui.theme.TextPrimary
import kotlin.math.hypot

@Composable
fun GameScreen(
    currentUserId: String,
    callsign: String,
    config: MatchSetupConfig,
    settings: GameSettingsState,
    audioEngine: AudioEngine,
    voiceDirector: VoiceDirector,
    onMatchFinished: (score: Long, kills: Int, deaths: Int, durationSec: Long, victory: Boolean, survivedBoss: Boolean) -> Unit,
    onExitArena: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusRequester = remember { FocusRequester() }
    var isPaused by remember { mutableStateOf(false) }
    var deathDefianceBanner by remember { mutableStateOf<String?>(null) }

    val spriteAtlas = remember(context) { AircraftSpriteAtlas(context) }
    val terrainBundle = remember(config.arena, settings.graphicsQuality) {
        TerrainGenerator.generate(config.arena, settings.graphicsQuality.terrainTexSize)
    }
    val particlePool = remember(settings.graphicsQuality) {
        ParticlePool(650).apply { activeLimit = settings.graphicsQuality.maxParticles }
    }
    val wsClient = remember { MultiplayerSocketClient() }
    val wsState by wsClient.connectionState.collectAsStateWithLifecycle()
    val remotePilots by wsClient.remotePilots.collectAsStateWithLifecycle()
    val remoteBots by wsClient.remoteBots.collectAsStateWithLifecycle()
    val pendingServerEvents = remember { ConcurrentLinkedQueue<JSONObject>() }

    LaunchedEffect(config.playerAircraft) {
        voiceDirector.setAircraftProfile(config.playerAircraft)
    }

    LaunchedEffect(deathDefianceBanner) {
        if (deathDefianceBanner != null) {
            delay(3600L)
            deathDefianceBanner = null
        }
    }

    val engine = remember(config, terrainBundle) {
        GameEngine(
            config = config,
            obstacles = terrainBundle.obstacles,
            particlePool = particlePool,
            listener = object : EngineEventListener {
                override fun onSfx(sfx: SfxType) = audioEngine.playSfx(sfx)
                override fun onKillStreak(streak: Int) = voiceDirector.announceKillStreak(streak)
                override fun onTargetLocked() = voiceDirector.announceTargetLocked()
                override fun onMissileIncoming() = voiceDirector.announceMissileIncoming()
                override fun onCriticalDamage() = voiceDirector.announceCriticalDamage()
                override fun onDivineActivated() = voiceDirector.announceDivineActivated()
                override fun onEvilBossSpawned() = voiceDirector.announceEvilBossSpawned()
                override fun onBattleCry(aircraftId: AircraftId) = voiceDirector.announceAircraftBattleCry(aircraftId)
                override fun onPlayerDied(deathCount: Int) {
                    val phrase = voiceDirector.announcePlayerDeathDefiance(deathCount)
                    if (phrase != null) {
                        deathDefianceBanner = phrase
                    }
                }
                override fun onPickupItem(itemId: Long, itemType: ItemType) {
                    wsClient.sendItemPickupRequest(itemId, itemType.name, isHuman = true)
                }
                override fun onDamageDealt(attackerId: String, targetId: String, damage: Float, weapon: WeaponType) {
                    val mappedAtk = if (attackerId == "local_player") currentUserId else attackerId.removePrefix("remote_")
                    val mappedTgt = if (targetId == "local_player") currentUserId else targetId.removePrefix("remote_")
                    wsClient.sendHitClaim(mappedAtk, mappedTgt, damage, weapon.name)
                }
                override fun onWeaponFired(
                    ownerId: String,
                    weapon: WeaponType,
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
                    val mappedOwner = if (ownerId == "local_player") currentUserId else ownerId.removePrefix("remote_")
                    val mappedTarget = targetId?.let { if (it == "local_player") currentUserId else it.removePrefix("remote_") }
                    wsClient.sendWeaponFire(
                        ownerId = mappedOwner,
                        weaponType = weapon.name,
                        x = x,
                        y = y,
                        vx = vx,
                        vy = vy,
                        headingDeg = headingDeg,
                        damage = damage,
                        targetId = mappedTarget,
                        isMissile = isMissile,
                        isSpecial = isSpecial,
                    )
                }
                override fun onItemSpawned(item: ItemDropEntity) {
                    wsClient.sendItemSpawn(item.id, item.type.name, item.x, item.y)
                }
            },
        ).apply {
            autoControls = settings.defaultAutoControls
        }
    }

    DisposableEffect(config.isMultiplayer, config.roomCode, engine) {
        if (config.isMultiplayer && config.roomCode.isNotBlank()) {
            wsClient.onServerEvent = { ev -> pendingServerEvents.add(ev) }
            wsClient.connect(
                endpoint = config.wsEndpoint.ifBlank { settings.wsEndpoint },
                roomCode = config.roomCode,
                userId = currentUserId,
                callsign = callsign,
                aircraftId = config.playerAircraft.name,
                isHost = config.isRoomHost,
                modeId = config.mode.name,
                teamBased = config.mode.isTeamBased,
                preferredTeam = config.preferredTeam,
                maxPlayers = config.maxPlayers,
            )
        }
        onDispose {
            wsClient.onServerEvent = null
            wsClient.disconnect()
        }
    }

    // Input states (Touch Joysticks + Action Buttons + Keyboard)
    var leftStick by remember { mutableStateOf(Offset.Zero) }
    var rightStick by remember { mutableStateOf(Offset.Zero) }
    var fireHeld by remember { mutableStateOf(false) }
    var missileTap by remember { mutableStateOf(false) }
    var boostTap by remember { mutableStateOf(false) }
    var shieldTap by remember { mutableStateOf(false) }
    var specialTap by remember { mutableStateOf(false) }
    var transformTap by remember { mutableStateOf(false) }
    var rollTap by remember { mutableStateOf(false) }

    // Keyboard state
    var pressedKeys by remember { mutableStateOf(setOf<Key>()) }

    var showAutoDrawer by remember { mutableStateOf(false) }
    var frameTick by remember { mutableLongStateOf(0L) }
    var uiSnapshot by remember { mutableStateOf(ArenaUiSnapshot()) }
    var matchRecorded by remember { mutableStateOf(false) }
    val pausedState by rememberUpdatedState(isPaused)

    // Keep screen always awake during active game, allow sleep when paused or match ended
    DisposableEffect(view, isPaused, uiSnapshot.matchEnded) {
        view.keepScreenOn = !isPaused && !uiSnapshot.matchEnded
        onDispose {
            view.keepScreenOn = false
        }
    }

    BackHandler {
        if (!uiSnapshot.matchEnded) {
            isPaused = !isPaused
        } else {
            engine.finishMatch()
        }
    }

    // 60Hz Frame Simulation Loop
    LaunchedEffect(engine) {
        focusRequester.requestFocus()
        var prevNanos = System.nanoTime()
        var lastWsSendMs = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dtMs = ((frameNanos - prevNanos) / 1_000_000L).coerceIn(1L, 40L)
                prevNanos = frameNanos

                while (true) {
                    val ev = pendingServerEvents.poll() ?: break
                    engine.applyRemoteServerEvent(ev, currentUserId)
                }

                if (pausedState) {
                    fireHeld = false
                    uiSnapshot = engine.snapshotUi(wsState)
                    return@withFrameNanos
                }

                val keyMoveX = (if (Key.D in pressedKeys || Key.DirectionRight in pressedKeys) 1f else 0f) -
                    (if (Key.A in pressedKeys || Key.DirectionLeft in pressedKeys) 1f else 0f)
                val keyMoveY = (if (Key.S in pressedKeys || Key.DirectionDown in pressedKeys) 1f else 0f) -
                    (if (Key.W in pressedKeys || Key.DirectionUp in pressedKeys) 1f else 0f)

                val moveX = if (keyMoveX != 0f) keyMoveX else leftStick.x
                val moveY = if (keyMoveY != 0f) keyMoveY else leftStick.y

                val manualCmd = FlightCommand(
                    moveX = moveX,
                    moveY = moveY,
                    aimX = rightStick.x,
                    aimY = rightStick.y,
                    hasAimInput = hypot(rightStick.x, rightStick.y) > 0.12f,
                    firePrimary = fireHeld || Key.Spacebar in pressedKeys || Key.J in pressedKeys,
                    fireMissile = missileTap || Key.K in pressedKeys,
                    triggerBoost = boostTap || Key.ShiftLeft in pressedKeys || Key.L in pressedKeys,
                    triggerShield = shieldTap || Key.E in pressedKeys,
                    triggerSpecial = specialTap || Key.Q in pressedKeys,
                    triggerTransform = transformTap || Key.R in pressedKeys,
                    triggerBarrelRoll = rollTap || Key.B in pressedKeys,
                )
                missileTap = false
                boostTap = false
                shieldTap = false
                specialTap = false
                transformTap = false
                rollTap = false

                engine.step(dtMs, manualCmd, remotePilots, remoteBots)
                frameTick++
                uiSnapshot = engine.snapshotUi(wsState)

                if (config.isMultiplayer && engine.elapsedMatchMs - lastWsSendMs >= 50L) {
                    lastWsSendMs = engine.elapsedMatchMs
                    val local = engine.planes.firstOrNull { it.isLocalPlayer }
                    if (local != null) {
                        wsClient.sendTelemetryFrame(
                            x = local.x,
                            y = local.y,
                            vx = local.vx,
                            vy = local.vy,
                            headingDeg = local.headingDeg,
                            shieldActive = local.shieldRemainingMs > 0L,
                            boostActive = local.boostRemainingMs > 0L,
                            transformForm = local.transformForm.name,
                        )
                    }
                    if (config.isRoomHost) {
                        val botsArr = JSONArray()
                        for (b in engine.planes) {
                            if (!b.isHuman) {
                                botsArr.put(
                                    JSONObject().apply {
                                        put("id", b.id)
                                        put("callsign", b.callsign)
                                        put("aircraftId", b.aircraftId.name)
                                        put("isBotBoss", b.isBotBoss)
                                        put("x", b.x.toDouble())
                                        put("y", b.y.toDouble())
                                        put("vx", b.vx.toDouble())
                                        put("vy", b.vy.toDouble())
                                        put("headingDeg", b.headingDeg.toDouble())
                                        put("hp", b.hp.toDouble())
                                        put("maxHp", b.maxHp.toDouble())
                                        put("armor", b.armor.toDouble())
                                        put("alive", b.alive)
                                        put("score", b.score)
                                        put("kills", b.kills)
                                        put("team", b.team)
                                        put("transformForm", b.transformForm.name)
                                    }
                                )
                            }
                        }
                        wsClient.sendBotSnapshot(botsArr)
                    }
                }

                if (engine.matchEnded && !matchRecorded) {
                    matchRecorded = true
                    onMatchFinished(
                        uiSnapshot.score,
                        uiSnapshot.kills,
                        uiSnapshot.deaths,
                        engine.elapsedMatchMs / 1000L,
                        uiSnapshot.victory,
                        engine.survivedBossEvent,
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        pressedKeys = pressedKeys + event.key
                        false
                    }
                    KeyEventType.KeyUp -> {
                        pressedKeys = pressedKeys - event.key
                        false
                    }
                    else -> false
                }
            },
    ) {
        // 2D Top-Down Realistic Arena Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Touch frameTick to ensure 60fps redraw
            val tickSec = (frameTick % 100000L) / 60f
            renderArena(
                engine = engine,
                terrain = terrainBundle,
                atlas = spriteAtlas,
                quality = settings.graphicsQuality,
                animTimeSec = tickSec,
            )
        }

        // Top HUD Layer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                // Left Telemetry Card (HP, Armor, Energy, Ammo)
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xB8081020)),
                    modifier = Modifier.border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                ) {
                    Column(Modifier.padding(10.dp).width(176.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "HP ${uiSnapshot.playerHp.toInt()}/${uiSnapshot.playerMaxHp.toInt()} • ${uiSnapshot.damageStage.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiSnapshot.playerHp / uiSnapshot.playerMaxHp < 0.25f) CrimsonBoss else EmeraldShield,
                        )
                        LinearProgressIndicator(
                            progress = { (uiSnapshot.playerHp / uiSnapshot.playerMaxHp.coerceAtLeast(1f)).coerceIn(0f, 1f) },
                            color = EmeraldShield,
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                        )
                        Text("ARMOR ${uiSnapshot.playerArmor.toInt()} • EN ${uiSnapshot.playerEnergy.toInt()}", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                        LinearProgressIndicator(
                            progress = { (uiSnapshot.playerEnergy / uiSnapshot.playerMaxEnergy.coerceAtLeast(1f)).coerceIn(0f, 1f) },
                            color = ElectricCyan,
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                        )
                        val teamLabel = when (uiSnapshot.playerTeam) {
                            1 -> "TEAM BLUE"
                            2 -> "TEAM RED"
                            0 -> "FFA"
                            else -> "TEAM ${uiSnapshot.playerTeam}"
                        }
                        Text(
                            "MSL ${uiSnapshot.missiles}/${uiSnapshot.maxMissiles} • LVL ${uiSnapshot.gameLevel} (${uiSnapshot.levelKillsProgress}/${uiSnapshot.levelTargetKills}) • $teamLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = SolarGold,
                        )
                    }
                }

                // Center Score / Timer / Divine & Evil Countdown
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xB8081020))) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("LVL ${uiSnapshot.gameLevel}", style = MaterialTheme.typography.labelLarge, color = EmeraldShield)
                            Text("SCR ${uiSnapshot.score}", style = MaterialTheme.typography.labelLarge, color = SolarGold)
                            Text("K ${uiSnapshot.kills}", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                            Text(
                                if (uiSnapshot.unlimitedTime) "∞ WAVE ${uiSnapshot.wave}" else "${uiSnapshot.timeRemainingSec}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                            if (config.isMultiplayer) {
                                Text(
                                    "WS:${uiSnapshot.wsConnectionState}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (uiSnapshot.wsConnectionState == "CONNECTED") EmeraldShield else SolarGold,
                                )
                            }
                        }
                    }

                    if (uiSnapshot.divineRemainingMs > 0L) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(SolarGold)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "DIVINE GOD MODE: ${"%.2f".format(uiSnapshot.divineRemainingMs / 1000f)}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = DeepOrbit,
                            )
                        }
                    }

                    if (uiSnapshot.evilRemainingMs > 0L) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(CrimsonBoss)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "COSMIC BOSS (${uiSnapshot.activeBossName ?: "BOSS"}): ${"%.2f".format(uiSnapshot.evilRemainingMs / 1000f)}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                        }
                    }

                    if (uiSnapshot.nampanRemainingMs > 0L) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFFFB300))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "NAMPAN MBG SUPER SHOT: ${"%.2f".format(uiSnapshot.nampanRemainingMs / 1000f)}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = DeepOrbit,
                            )
                        }
                    }

                    if (uiSnapshot.badakBotName != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFFF5722))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "PESAWAT BADAK (${uiSnapshot.badakBotName}) • SERANG SEMUA BOT!",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                        }
                    }

                    if (deathDefianceBanner != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(CrimsonBoss)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                deathDefianceBanner ?: "",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                        }
                    }

                    if (uiSnapshot.alertBanner != null) {
                        Text(
                            uiSnapshot.alertBanner ?: "",
                            style = MaterialTheme.typography.labelMedium,
                            color = SolarGold,
                        )
                    }
                }

                // Right Radar Minimap + Auto-Control Toggle + Pause + Exit
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    Canvas(
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    ) {
                        val tick = frameTick
                        if (tick >= 0L) renderRadarMinimap(engine)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = { showAutoDrawer = !showAutoDrawer },
                            modifier = Modifier
                                .size(48.dp)
                                .background(Color(0xAA0C1528), CircleShape)
                                .testTag("auto_controls_toggle_button"),
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = "Auto Controls", tint = ElectricCyan)
                        }
                        IconButton(
                            onClick = { isPaused = !isPaused },
                            modifier = Modifier
                                .size(48.dp)
                                .background(Color(0xAA0C1528), CircleShape)
                                .testTag("pause_button"),
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (isPaused) "Resume" else "Pause",
                                tint = SolarGold,
                            )
                        }
                        IconButton(
                            onClick = { engine.finishMatch() },
                            modifier = Modifier
                                .size(48.dp)
                                .background(Color(0xAA0C1528), CircleShape)
                                .testTag("exit_arena_button"),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "End Match", tint = CrimsonBoss)
                        }
                    }
                }
            }

            // Quick Auto-Control Pills Bar
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val ac = uiSnapshot.autoControls
                val hudChipColors = FilterChipDefaults.filterChipColors(
                    containerColor = Color(0xBB0C1528),
                    labelColor = TextPrimary,
                    selectedContainerColor = ElectricCyan,
                    selectedLabelColor = DeepOrbit,
                )
                FilterChip(
                    selected = ac.autoAim,
                    onClick = { engine.autoControls = ac.copy(autoAim = !ac.autoAim) },
                    colors = hudChipColors,
                    label = { Text("A-AIM", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("hud_auto_aim_chip"),
                )
                FilterChip(
                    selected = ac.autoRoam,
                    onClick = { engine.autoControls = ac.copy(autoRoam = !ac.autoRoam) },
                    colors = hudChipColors,
                    label = { Text("A-ROAM", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("hud_auto_roam_chip"),
                )
                FilterChip(
                    selected = ac.autoEvade,
                    onClick = { engine.autoControls = ac.copy(autoEvade = !ac.autoEvade) },
                    colors = hudChipColors,
                    label = { Text("A-EVADE", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("hud_auto_evade_chip"),
                )
                FilterChip(
                    selected = ac.autoShoot,
                    onClick = { engine.autoControls = ac.copy(autoShoot = !ac.autoShoot) },
                    colors = hudChipColors,
                    label = { Text("A-SHOOT", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("hud_auto_shoot_chip"),
                )
            }

            if (showAutoDrawer) {
                AutoControlOverlayCard(
                    auto = uiSnapshot.autoControls,
                    onChange = { engine.autoControls = it },
                )
            }
        }

        // Bottom Controls Layer: Dual Joysticks + 6 Combat Buttons + Barrel Roll
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            // Left Joystick: 360-degree Flight Movement
            VirtualJoystick(
                label = "MOVE",
                color = ElectricCyan,
                onVectorChange = { leftStick = it },
                modifier = Modifier.testTag("left_joystick"),
            )

            // Action Buttons Cluster
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CombatActionButton("BOOST", SolarGold, "btn_boost") { boostTap = true }
                    CombatActionButton("SHIELD", EmeraldShield, "btn_shield") { shieldTap = true }
                    CombatActionButton("ROLL", ElectricCyan, "btn_roll") { rollTap = true }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldFireButton(
                        enabled = !(uiSnapshot.autoControls.autoEvade && uiSnapshot.divineRemainingMs <= 0L),
                        onHoldChange = { fireHeld = it },
                    )
                    val mslCdMs = uiSnapshot.missileCooldownRemainingMs
                    val mslReady = mslCdMs <= 0L && uiSnapshot.missiles > 0
                    val mslLabel = if (mslCdMs > 0L) "MSL ${"%.1f".format(mslCdMs / 1000f)}s" else "MSL"
                    CombatActionButton(
                        label = mslLabel,
                        color = if (mslReady) Color(0xFFFF9100) else Color(0xFF90A4AE),
                        tag = "btn_missile",
                        enabled = mslReady,
                    ) { missileTap = true }
                    CombatActionButton("SPEC", PlasmaViolet, "btn_special") { specialTap = true }
                    CombatActionButton("XFRM", Color(0xFFFF80AB), "btn_transform") { transformTap = true }
                }
            }

            // Right Joystick: 360-degree Aim Direction
            VirtualJoystick(
                label = "AIM",
                color = SolarGold,
                onVectorChange = { rightStick = it },
                modifier = Modifier.testTag("right_joystick"),
            )
        }

        // Respawn Overlay
        if (uiSnapshot.isRespawning && !uiSnapshot.matchEnded) {
            Box(
                modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Color(0xCC0A1124)).padding(20.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "AIRCRAFT DESTROYED • RESPAWNING ${(uiSnapshot.respawnRemainingMs / 1000f).coerceAtLeast(0f).let { "%.1f".format(it) }}s",
                        style = MaterialTheme.typography.headlineMedium,
                        color = CrimsonBoss,
                    )
                    if (deathDefianceBanner != null) {
                        Text(
                            deathDefianceBanner ?: "",
                            style = MaterialTheme.typography.titleLarge,
                            color = SolarGold,
                        )
                    }
                }
            }
        }

        // Pause Overlay Modal (allows screen sleep & mid-match team selection)
        if (isPaused && !uiSnapshot.matchEnded) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0xBB040812)),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    modifier = Modifier.padding(24.dp).border(2.dp, SolarGold, RoundedCornerShape(18.dp)),
                    colors = CardDefaults.cardColors(containerColor = PanelElevated),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("GAME PAUSED", style = MaterialTheme.typography.headlineLarge, color = SolarGold)
                        Text(
                            "Layar tidak dikunci menyala saat Pause • Pilih Team kapan saja:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                0 to "FFA",
                                1 to "TEAM 1 (BLUE)",
                                2 to "TEAM 2 (RED)",
                            ).forEach { (teamVal, label) ->
                                FilterChip(
                                    selected = uiSnapshot.playerTeam == teamVal,
                                    onClick = {
                                        engine.setLocalPlayerTeam(teamVal)
                                        if (config.isMultiplayer) {
                                            wsClient.sendSelectTeam(teamVal)
                                        }
                                        uiSnapshot = engine.snapshotUi(wsState)
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = PanelSurface,
                                        labelColor = TextPrimary,
                                        selectedContainerColor = ElectricCyan,
                                        selectedLabelColor = DeepOrbit,
                                    ),
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("pause_team_$teamVal"),
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { isPaused = false },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldShield, contentColor = DeepOrbit),
                                modifier = Modifier.heightIn(min = 50.dp).testTag("resume_button"),
                            ) {
                                Text("RESUME", style = MaterialTheme.typography.labelLarge, color = DeepOrbit)
                            }
                            OutlinedButton(
                                onClick = {
                                    isPaused = false
                                    engine.finishMatch()
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonBoss),
                                modifier = Modifier.heightIn(min = 50.dp).testTag("pause_exit_button"),
                            ) {
                                Text("EXIT MATCH", style = MaterialTheme.typography.labelLarge, color = CrimsonBoss)
                            }
                        }
                    }
                }
            }
        }

        // Post-Match Debrief Modal
        if (uiSnapshot.matchEnded) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0xBB040812)),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    modifier = Modifier.padding(24.dp).border(2.dp, ElectricCyan, RoundedCornerShape(18.dp)),
                    colors = CardDefaults.cardColors(containerColor = PanelElevated),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (uiSnapshot.victory) "SORTIE VICTORY!" else "SORTIE COMPLETE",
                            style = MaterialTheme.typography.headlineLarge,
                            color = if (uiSnapshot.victory) EmeraldShield else SolarGold,
                        )
                        Text("Score: ${uiSnapshot.score}", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                        Text("Kills: ${uiSnapshot.kills}  •  Deaths: ${uiSnapshot.deaths}", style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = onExitArena,
                            modifier = Modifier.heightIn(min = 50.dp).testTag("debrief_return_menu_button"),
                        ) {
                            Text("RETURN TO BASE", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoControlOverlayCard(
    auto: AutoControlSettings,
    onChange: (AutoControlSettings) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xDD0B1426)),
        modifier = Modifier.fillMaxWidth().border(1.dp, ElectricCyan.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("AUTO CONTROL PRIORITY: EVADE > ROAM > AIM > SHOOT", style = MaterialTheme.typography.labelSmall, color = SolarGold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Auto Aim Assist: ${auto.aimAssistPercent.toInt()}%", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(checked = auto.autoAim, onCheckedChange = { onChange(auto.copy(autoAim = it)) })
            }
            Slider(value = auto.aimAssistPercent, onValueChange = { onChange(auto.copy(aimAssistPercent = it)) }, valueRange = 0f..100f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Auto Shoot Intensity: ${auto.shootIntensityPercent.toInt()}%", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(checked = auto.autoShoot, onCheckedChange = { onChange(auto.copy(autoShoot = it)) })
            }
            Slider(value = auto.shootIntensityPercent, onValueChange = { onChange(auto.copy(shootIntensityPercent = it)) }, valueRange = 0f..100f)
        }
    }
}

@Composable
private fun VirtualJoystick(
    label: String,
    color: Color,
    onVectorChange: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    var knobOffset by remember { mutableStateOf(Offset.Zero) }
    val maxRadiusPx = 68f

    Box(
        modifier = modifier
            .size(116.dp)
            .clip(CircleShape)
            .background(Color(0x660A1124))
            .border(2.dp, color.copy(alpha = 0.65f), CircleShape)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val delta = start - c
                        val d = hypot(delta.x, delta.y).coerceAtLeast(1f)
                        val clamped = if (d > maxRadiusPx) delta * (maxRadiusPx / d) else delta
                        knobOffset = clamped
                        onVectorChange(Offset(clamped.x / maxRadiusPx, clamped.y / maxRadiusPx))
                    },
                    onDragEnd = {
                        knobOffset = Offset.Zero
                        onVectorChange(Offset.Zero)
                    },
                    onDragCancel = {
                        knobOffset = Offset.Zero
                        onVectorChange(Offset.Zero)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val delta = change.position - c
                        val d = hypot(delta.x, delta.y).coerceAtLeast(1f)
                        val clamped = if (d > maxRadiusPx) delta * (maxRadiusPx / d) else delta
                        knobOffset = clamped
                        onVectorChange(Offset(clamped.x / maxRadiusPx, clamped.y / maxRadiusPx))
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(color = color.copy(alpha = 0.25f), radius = 26f, center = center + knobOffset)
            drawCircle(color = color, radius = 16f, center = center + knobOffset)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
    }
}

@Composable
private fun HoldFireButton(
    enabled: Boolean,
    onHoldChange: (Boolean) -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 68.dp, height = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) CrimsonBoss else Color(0xFF455A64))
            .border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .pointerInput(enabled) {
                detectTapGestures(
                    onPress = {
                        if (enabled) {
                            onHoldChange(true)
                            tryAwaitRelease()
                            onHoldChange(false)
                        }
                    }
                )
            }
            .testTag("btn_fire"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (enabled) "FIRE" else "EVADE",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
    }
}

@Composable
private fun CombatActionButton(
    label: String,
    color: Color,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color(0xAA0C1528),
            contentColor = color,
            disabledContainerColor = Color(0x77101824),
            disabledContentColor = Color(0xFF90A4AE),
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
