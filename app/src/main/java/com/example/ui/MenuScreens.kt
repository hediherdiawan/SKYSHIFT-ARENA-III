package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.data.firebase.MultiplayerRoom
import com.example.data.firebase.UserProfile
import com.example.game.model.AircraftCatalog
import com.example.game.model.ArenaId
import com.example.game.model.BotDifficulty
import com.example.game.model.ContinuousPlayConfig
import com.example.game.model.GameLevel
import com.example.game.model.GameMode
import com.example.game.net.LanWebSocketServer
import com.example.ui.theme.CrimsonBoss
import com.example.ui.theme.DeepOrbit
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldShield
import com.example.ui.theme.OutlineTactical
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.PanelSurface
import com.example.ui.theme.SolarGold
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainMenuScreen(
    profileState: UiState<UserProfile?>,
    statusMessage: String?,
    onDismissStatus: () -> Unit,
    onQuickPlay: (UserProfile?) -> Unit,
    onNavigate: (AppScreen) -> Unit,
    onClaimDaily: (UserProfile) -> Unit,
    onSignOut: () -> Unit,
) {
    val profile = (profileState as? UiState.Success)?.data
    val equippedSpec = AircraftCatalog.byName(profile?.selectedAircraftId ?: "GUNDAM_STRIKER")
    val scroll = rememberScrollState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(DeepOrbit, PanelSurface, DeepOrbit)))
            .safeDrawingPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 880.dp)
                .align(Alignment.TopCenter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Pilot Status Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "SKYSHIFT ARENA III",
                        style = MaterialTheme.typography.headlineLarge,
                        color = ElectricCyan,
                    )
                    Text(
                        text = "PILOT ${profile?.callsign ?: "LOADING..."}  •  LVL ${profile?.level ?: 1}  •  ${profile?.coins ?: 0} COINS",
                        style = MaterialTheme.typography.labelMedium,
                        color = SolarGold,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (profile != null) {
                        OutlinedButton(
                            onClick = { onClaimDaily(profile) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SolarGold),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("daily_reward_button"),
                        ) {
                            Icon(Icons.Default.Star, contentDescription = "Daily Reward", tint = SolarGold)
                            Spacer(Modifier.width(6.dp))
                            Text("DAILY", style = MaterialTheme.typography.labelLarge, color = SolarGold)
                        }
                    }
                    IconButton(
                        onClick = onSignOut,
                        modifier = Modifier.size(48.dp).testTag("sign_out_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "Sign Out",
                            tint = CrimsonBoss,
                        )
                    }
                }
            }

            // Hero Equipped Aircraft Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ElectricCyan.copy(alpha = 0.4f), RoundedCornerShape(16.dp)),
                colors = CardDefaults.cardColors(containerColor = PanelElevated.copy(alpha = 0.85f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Image(
                        painter = painterResource(equippedSpec.drawableRes),
                        contentDescription = equippedSpec.id.displayName,
                        modifier = Modifier.size(96.dp),
                        contentScale = ContentScale.Fit,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = equippedSpec.id.displayName,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${equippedSpec.id.role}  •  Primary: ${equippedSpec.primaryWeapon.displayName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Best Score: ${profile?.highScore ?: 0}  •  Kills: ${profile?.totalKills ?: 0}  •  Tier ${profile?.weaponTier ?: 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan,
                        )
                    }
                    Button(
                        onClick = { onQuickPlay(profile) },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = DeepOrbit),
                        modifier = Modifier.heightIn(min = 52.dp).testTag("menu_play_button"),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Play")
                        Spacer(Modifier.width(4.dp))
                        Text("PLAY", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // 8 Primary Navigation Actions
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                maxItemsInEachRow = 3,
            ) {
                MenuTile("SINGLE PLAYER", "5 Modes • 7 Arenas", Icons.Default.FlightTakeoff, "menu_single_player") {
                    onNavigate(AppScreen.SINGLE_PLAYER_SETUP)
                }
                MenuTile("MULTIPLAYER", "Rooms & WebSocket", Icons.Default.Groups, "menu_multiplayer") {
                    onNavigate(AppScreen.MULTIPLAYER_LOBBY)
                }
                MenuTile("AIRCRAFT HANGAR", "6 Authentic Jets", Icons.Default.RocketLaunch, "menu_hangar") {
                    onNavigate(AppScreen.HANGAR)
                }
                MenuTile("INVENTORY", "Skins & Upgrades", Icons.Default.Inventory2, "menu_inventory") {
                    onNavigate(AppScreen.INVENTORY)
                }
                MenuTile("MISSIONS", "Tasks & Rewards", Icons.Default.EmojiEvents, "menu_missions") {
                    onNavigate(AppScreen.MISSIONS)
                }
                MenuTile("LEADERBOARD", "Global Pilot Ranks", Icons.Default.Leaderboard, "menu_leaderboard") {
                    onNavigate(AppScreen.LEADERBOARD)
                }
                MenuTile("SETTINGS", "Audio, GFX & Controls", Icons.Default.Settings, "menu_settings") {
                    onNavigate(AppScreen.SETTINGS)
                }
            }
        }

        if (statusMessage != null) {
            Snackbar(
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                containerColor = PanelElevated,
                contentColor = TextPrimary,
                action = {
                    OutlinedButton(
                        onClick = onDismissStatus,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                    ) { Text("OK", color = ElectricCyan) }
                },
            ) {
                Text(statusMessage, color = TextPrimary)
            }
        }
    }
}

@Composable
private fun MenuTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .widthIn(min = 165.dp, max = 260.dp)
            .heightIn(min = 88.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = title, tint = ElectricCyan, modifier = Modifier.size(26.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun skyShiftChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
    containerColor = PanelSurface,
    labelColor = TextPrimary,
    selectedContainerColor = ElectricCyan,
    selectedLabelColor = DeepOrbit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamSelectionRow(
    selectedTeam: Int?,
    includeAuto: Boolean = true,
    onSelectTeam: (Int?) -> Unit,
) {
    val chipColors = skyShiftChipColors()
    val options = buildList {
        if (includeAuto) add(null to "Auto (Default / Server)")
        add(0 to "FFA")
        add(1 to "Team 1 (Blue)")
        add(2 to "Team 2 (Red)")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (teamVal, label) ->
            FilterChip(
                selected = selectedTeam == teamVal,
                onClick = { onSelectTeam(teamVal) },
                colors = chipColors,
                label = { Text(label) },
                modifier = Modifier.testTag("team_chip_${teamVal?.toString() ?: "auto"}"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SinglePlayerSetupScreen(
    profile: UserProfile?,
    onBack: () -> Unit,
    onLaunch: (
        mode: GameMode,
        arena: ArenaId,
        gameLevel: Int,
        botCount: Int,
        difficulty: BotDifficulty,
        durationMin: Int,
        respawn: Boolean,
        itemsEnabled: Boolean,
        continuousPlay: Boolean,
        continuousConfig: ContinuousPlayConfig,
        preferredTeam: Int?,
    ) -> Unit,
) {
    BackHandler { onBack() }
    var selectedMode by remember { mutableStateOf(GameMode.SURVIVAL) }
    var selectedLevel by remember { mutableStateOf(GameLevel.LEVEL_1) }
    var selectedArena by remember { mutableStateOf(ArenaId.MOUNTAIN_WARFARE) }
    var selectedDiff by remember { mutableStateOf(BotDifficulty.NORMAL) }
    var preferredTeam by remember { mutableStateOf<Int?>(null) }
    var botCount by remember { mutableIntStateOf(5) }
    var durationMin by remember { mutableIntStateOf(5) }
    var respawn by remember { mutableStateOf(true) }
    var itemsEnabled by remember { mutableStateOf(true) }
    var continuousPlay by remember { mutableStateOf(false) }
    var contConfig by remember { mutableStateOf(ContinuousPlayConfig()) }
    val chipColors = skyShiftChipColors()

    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("SINGLE PLAYER SORTIE", onBack)

        Text("GAME LEVEL (STAGE 1 - 10)", style = MaterialTheme.typography.labelLarge, color = SolarGold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GameLevel.entries.forEach { lvl ->
                FilterChip(
                    selected = selectedLevel == lvl,
                    onClick = {
                        selectedLevel = lvl
                        selectedArena = lvl.recommendedArena
                        botCount = lvl.defaultBots.coerceIn(0, 20)
                    },
                    colors = chipColors,
                    label = { Text("LVL ${lvl.levelNumber}") },
                )
            }
        }
        Text(
            text = "${selectedLevel.title} • Enemy x${selectedLevel.statMultiplier} • Target: ${selectedLevel.targetKills} Kills" +
                if (selectedLevel.hasBoss) " • STAGE BOSS" else "",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )

        Text("GAME MODE", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GameMode.entries.filter { !it.isMultiplayer }.forEach { mode ->
                FilterChip(
                    selected = selectedMode == mode,
                    onClick = { selectedMode = mode },
                    colors = chipColors,
                    label = { Text(mode.title) },
                )
            }
        }

        Text("ARENA (7 REALISTIC 2D TOP-DOWN MAPS)", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ArenaId.entries.forEach { arena ->
                FilterChip(
                    selected = selectedArena == arena,
                    onClick = { selectedArena = arena },
                    colors = chipColors,
                    label = { Text(arena.title) },
                )
            }
        }
        Text(selectedArena.subtitle, style = MaterialTheme.typography.bodyMedium, color = SolarGold)

        Text("BOT AI DIFFICULTY & COUNT ($botCount / 20 BOTS)", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BotDifficulty.entries.forEach { diff ->
                FilterChip(
                    selected = selectedDiff == diff,
                    onClick = { selectedDiff = diff },
                    colors = chipColors,
                    label = { Text(diff.label) },
                )
            }
        }
        Slider(
            value = botCount.toFloat(),
            onValueChange = { botCount = it.toInt().coerceIn(0, 20) },
            valueRange = 0f..20f,
            steps = 19,
            colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan),
        )

        Text("MATCH DURATION: $durationMin MIN", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        Slider(
            value = durationMin.toFloat(),
            onValueChange = { durationMin = it.toInt().coerceAtLeast(1) },
            valueRange = 1f..20f,
            steps = 18,
            colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan),
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Respawn", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Switch(checked = respawn, onCheckedChange = { respawn = it })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Item Drops (Regular, Rare, Anomaly, Divine, Evil)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Switch(checked = itemsEnabled, onCheckedChange = { itemsEnabled = it })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Continuous Play (Unranked Endless)", style = MaterialTheme.typography.titleMedium, color = SolarGold)
            Switch(checked = continuousPlay, onCheckedChange = { continuousPlay = it })
        }

        Text("TEAM SELECTION", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        TeamSelectionRow(selectedTeam = preferredTeam, includeAuto = true) { preferredTeam = it }

        if (continuousPlay) {
            ContinuousPlayPanel(contConfig) { contConfig = it }
        }

        Button(
            onClick = {
                onLaunch(
                    selectedMode,
                    selectedArena,
                    selectedLevel.levelNumber,
                    botCount,
                    selectedDiff,
                    durationMin,
                    respawn,
                    itemsEnabled,
                    continuousPlay,
                    contConfig,
                    preferredTeam,
                )
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("launch_single_player_button"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = DeepOrbit),
        ) {
            Text("DEPLOY INTO ARENA", style = MaterialTheme.typography.labelLarge, color = DeepOrbit)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiplayerLobbyScreen(
    profile: UserProfile?,
    activeRoom: MultiplayerRoom?,
    publicRoomsState: UiState<List<MultiplayerRoom>>,
    defaultWsEndpoint: String,
    lanHostUrl: String = "",
    onBack: () -> Unit,
    onCreateRoom: (
        arena: ArenaId,
        mode: GameMode,
        isPublic: Boolean,
        maxPlayers: Int,
        durationMin: Int,
        respawn: Boolean,
        botCount: Int,
        difficulty: BotDifficulty,
        itemsEnabled: Boolean,
        continuousPlay: Boolean,
        gameLevel: Int,
        wsEndpoint: String,
    ) -> Unit,
    onJoinByCode: (String) -> Unit,
    onLaunchRoom: (MultiplayerRoom, ContinuousPlayConfig, Int?) -> Unit,
    onLeaveRoom: () -> Unit,
    onHostLan: (
        arena: ArenaId,
        mode: GameMode,
        gameLevel: Int,
        botCount: Int,
        difficulty: BotDifficulty,
        maxPlayers: Int,
        durationMin: Int,
        respawn: Boolean,
        itemsEnabled: Boolean,
        continuousPlay: Boolean,
        continuousConfig: ContinuousPlayConfig,
        preferredTeam: Int?,
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onJoinLan: (
        rawIpOrUrl: String,
        preferredTeam: Int?,
        mode: GameMode,
        arena: ArenaId,
        gameLevel: Int,
    ) -> Unit = { _, _, _, _, _ -> },
) {
    BackHandler { onBack() }
    var selectedMode by remember { mutableStateOf(GameMode.DEATHMATCH) }
    var selectedArena by remember { mutableStateOf(ArenaId.NEON_MEGACITY) }
    var selectedGameLevel by remember { mutableIntStateOf(1) }
    var preferredTeam by remember { mutableStateOf<Int?>(null) }
    var isPublic by remember { mutableStateOf(true) }
    var maxPlayers by remember { mutableIntStateOf(8) }
    var durationMin by remember { mutableIntStateOf(5) }
    var respawn by remember { mutableStateOf(true) }
    var botCount by remember { mutableIntStateOf(4) }
    var diff by remember { mutableStateOf(BotDifficulty.NORMAL) }
    var itemsEnabled by remember { mutableStateOf(true) }
    var continuousPlay by remember { mutableStateOf(false) }
    var contConfig by remember { mutableStateOf(ContinuousPlayConfig()) }
    var joinCode by remember { mutableStateOf("") }
    var lanIpInput by remember { mutableStateOf("") }
    val localLanIp = remember { LanWebSocketServer.getLocalLanIpAddress() }
    val resolvedEndpoint = defaultWsEndpoint.trim()
    val hasServerEndpoint = resolvedEndpoint.startsWith("wss://") || resolvedEndpoint.startsWith("ws://")
    val chipColors = skyShiftChipColors()

    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("MULTIPLAYER COMMAND", onBack)

        if (activeRoom != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.5.dp, EmeraldShield, RoundedCornerShape(14.dp)),
                colors = CardDefaults.cardColors(containerColor = PanelElevated),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ACTIVE ROOM: ${activeRoom.roomCode}", style = MaterialTheme.typography.headlineMedium, color = EmeraldShield)
                    Text(
                        "Host: ${activeRoom.hostCallsign}  •  Mode: ${activeRoom.modeId}  •  Map: ${activeRoom.arenaId}  •  Lvl ${activeRoom.gameLevel}",
                        color = TextPrimary,
                    )
                    Text(
                        "Pilots: ${activeRoom.playerCount}/${activeRoom.maxPlayers}  •  Bots: ${activeRoom.botCount} (${activeRoom.botDifficulty})",
                        color = TextSecondary,
                    )
                    val roomWs = activeRoom.wsEndpoint.ifBlank { resolvedEndpoint }
                    Text(
                        text = if (roomWs.isNotBlank()) "Server: Auto-Connected ($roomWs)" else "Server: Cloud Run deployment pending",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (roomWs.isNotBlank()) ElectricCyan else SolarGold,
                    )
                    Text("TEAM ASSIGNMENT", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                    TeamSelectionRow(selectedTeam = preferredTeam, includeAuto = true) { preferredTeam = it }
                    if (activeRoom.continuousPlay) {
                        ContinuousPlayPanel(contConfig) { contConfig = it }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { onLaunchRoom(activeRoom, contConfig, preferredTeam) },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldShield, contentColor = DeepOrbit),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("launch_mp_match_button"),
                        ) {
                            Text("START COMBAT", color = DeepOrbit)
                        }
                        OutlinedButton(
                            onClick = onLeaveRoom,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("LEAVE", color = TextPrimary)
                        }
                    }
                }
            }
        }

        // Universal Team Selection (available to any user for Cloud or LAN)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PILIH TEAM KAMU (UNTUK SEMUA PEMAIN)", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                TeamSelectionRow(selectedTeam = preferredTeam, includeAuto = true) { preferredTeam = it }
            }
        }

        // LAN Multiplayer Card (Offline Wi-Fi / Hotspot — Join Anytime + Random BOT Eviction)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.5.dp, SolarGold.copy(alpha = 0.55f), RoundedCornerShape(14.dp)),
            colors = CardDefaults.cardColors(containerColor = PanelElevated),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("LAN MULTIPLAYER (WI-FI • MASUK KAPAN SAJA)", style = MaterialTheme.typography.labelLarge, color = SolarGold)
                Text(
                    text = "IP Perangkat Ini: $localLanIp:${LanWebSocketServer.DEFAULT_LAN_PORT}" +
                        (if (lanHostUrl.isNotBlank()) " • Aktif: $lanHostUrl" else ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan,
                )
                Text(
                    text = "Pemain LAN bisa bergabung kapan saja meski game sudah berjalan. Jika room penuh, 1 BOT dipilih acak & dikeluarkan otomatis.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Button(
                    onClick = {
                        onHostLan(
                            selectedArena,
                            selectedMode,
                            selectedGameLevel,
                            botCount,
                            diff,
                            maxPlayers,
                            durationMin,
                            respawn,
                            itemsEnabled,
                            continuousPlay,
                            contConfig,
                            preferredTeam,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldShield, contentColor = DeepOrbit),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("host_lan_button"),
                ) {
                    Text("HOST LAN MATCH ($localLanIp)", style = MaterialTheme.typography.labelLarge, color = DeepOrbit)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = lanIpInput,
                        onValueChange = { lanIpInput = it },
                        label = { Text("IP LAN Host (misal: 192.168.1.10)", color = TextSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = SolarGold,
                            unfocusedBorderColor = OutlineTactical,
                            focusedLabelColor = SolarGold,
                            unfocusedLabelColor = TextSecondary,
                            cursorColor = SolarGold,
                        ),
                        modifier = Modifier.weight(1f).testTag("lan_ip_input"),
                    )
                    Button(
                        onClick = {
                            onJoinLan(lanIpInput, preferredTeam, selectedMode, selectedArena, selectedGameLevel)
                        },
                        enabled = lanIpInput.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SolarGold,
                            contentColor = DeepOrbit,
                            disabledContainerColor = PanelSurface,
                            disabledContentColor = TextSecondary,
                        ),
                        modifier = Modifier.heightIn(min = 52.dp).testTag("join_lan_button"),
                    ) {
                        Text("JOIN LAN", color = if (lanIpInput.trim().isNotEmpty()) DeepOrbit else TextSecondary)
                    }
                }
            }
        }

        // Join by Room Code
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = joinCode,
                onValueChange = { joinCode = it.uppercase().take(6) },
                label = { Text("Join Code (6 chars)", color = TextSecondary) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = OutlineTactical,
                    focusedLabelColor = ElectricCyan,
                    unfocusedLabelColor = TextSecondary,
                    cursorColor = ElectricCyan,
                ),
                modifier = Modifier.weight(1f).testTag("join_room_code_input"),
            )
            Button(
                onClick = { onJoinByCode(joinCode) },
                enabled = joinCode.length == 6,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = DeepOrbit,
                    disabledContainerColor = PanelSurface,
                    disabledContentColor = TextSecondary,
                ),
                modifier = Modifier.heightIn(min = 52.dp).testTag("join_room_button"),
            ) {
                Text("JOIN", color = if (joinCode.length == 6) DeepOrbit else TextSecondary)
            }
        }

        // Public Rooms List
        Text("PUBLIC ROOMS", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        when (publicRoomsState) {
            is UiState.Loading -> Text("Scanning frequencies...", color = TextSecondary)
            is UiState.Error -> Text(publicRoomsState.message, color = CrimsonBoss)
            is UiState.Success -> {
                if (publicRoomsState.data.isEmpty()) {
                    Text("No active public rooms yet. Create one below!", color = TextSecondary)
                } else {
                    publicRoomsState.data.forEach { room ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { onJoinByCode(room.roomCode) },
                            colors = CardDefaults.cardColors(containerColor = PanelSurface),
                        ) {
                            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text("${room.roomCode} • ${room.modeId} • Lvl ${room.gameLevel}", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                                    Text("${room.arenaId} • Host: ${room.hostCallsign} (${room.playerCount}/${room.maxPlayers})", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                }
                                Text("JOIN", style = MaterialTheme.typography.labelLarge, color = SolarGold)
                            }
                        }
                    }
                }
            }
        }

        // Create Custom Room
        Text("CREATE CUSTOM ROOM", style = MaterialTheme.typography.labelLarge, color = SolarGold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GameMode.entries.filter { it.isMultiplayer }.forEach { mode ->
                FilterChip(
                    selected = selectedMode == mode,
                    onClick = {
                        selectedMode = mode
                        if (mode == GameMode.CONTINUOUS_PLAY) continuousPlay = true
                    },
                    colors = chipColors,
                    label = { Text(mode.title) },
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ArenaId.entries.forEach { arena ->
                FilterChip(
                    selected = selectedArena == arena,
                    onClick = { selectedArena = arena },
                    colors = chipColors,
                    label = { Text(arena.title) },
                )
            }
        }

        Text("ROOM GAME LEVEL (LVL $selectedGameLevel)", style = MaterialTheme.typography.labelMedium, color = SolarGold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GameLevel.entries.forEach { lvl ->
                FilterChip(
                    selected = selectedGameLevel == lvl.levelNumber,
                    onClick = { selectedGameLevel = lvl.levelNumber },
                    colors = chipColors,
                    label = { Text("L${lvl.levelNumber}") },
                )
            }
        }

        Text("BOT DIFFICULTY", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BotDifficulty.entries.forEach { d ->
                FilterChip(
                    selected = diff == d,
                    onClick = { diff = d },
                    colors = chipColors,
                    label = { Text(d.label) },
                )
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (hasServerEndpoint) EmeraldShield.copy(alpha = 0.6f) else SolarGold.copy(alpha = 0.6f),
                    RoundedCornerShape(12.dp),
                ),
            colors = CardDefaults.cardColors(containerColor = PanelSurface),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (hasServerEndpoint) "CLOUD RUN MULTIPLAYER: AUTO-CONFIGURED" else "CLOUD RUN SERVER PENDING",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (hasServerEndpoint) EmeraldShield else SolarGold,
                )
                Text(
                    text = if (hasServerEndpoint) {
                        "Endpoint terhubung otomatis ($resolvedEndpoint) + Firebase Auth token aktif."
                    } else {
                        "Tidak perlu input URL manual. Deploy backend/deploy-cloud-run.sh ke Google Cloud Run agar endpoint WSS aktif otomatis."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Public Room (visible in lobby)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Switch(checked = isPublic, onCheckedChange = { isPublic = it })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Continuous Play (No time/score cap)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Switch(checked = continuousPlay, onCheckedChange = { continuousPlay = it })
        }
        Text("Max Players: $maxPlayers  •  Bots: $botCount / 20 (${diff.label})", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
        Slider(
            value = maxPlayers.toFloat(),
            onValueChange = { maxPlayers = it.toInt() },
            valueRange = 2f..16f,
            steps = 13,
            colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan),
        )
        Slider(
            value = botCount.toFloat(),
            onValueChange = { botCount = it.toInt().coerceIn(0, 20) },
            valueRange = 0f..20f,
            steps = 19,
            colors = SliderDefaults.colors(thumbColor = SolarGold, activeTrackColor = SolarGold),
        )

        Button(
            onClick = {
                onCreateRoom(
                    selectedArena,
                    selectedMode,
                    isPublic,
                    maxPlayers,
                    durationMin,
                    respawn,
                    botCount,
                    diff,
                    itemsEnabled,
                    continuousPlay,
                    selectedGameLevel,
                    resolvedEndpoint,
                )
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("create_room_button"),
            colors = ButtonDefaults.buttonColors(containerColor = SolarGold, contentColor = DeepOrbit),
        ) {
            Text("CREATE ROOM", style = MaterialTheme.typography.labelLarge, color = DeepOrbit)
        }
    }
}

@Composable
fun ContinuousPlayPanel(
    config: ContinuousPlayConfig,
    onChange: (ContinuousPlayConfig) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().border(1.dp, SolarGold.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = PanelSurface),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("CONTINUOUS PLAY OPTIONS (UNRANKED)", style = MaterialTheme.typography.labelLarge, color = SolarGold)
            ToggleLine("Unlimited Time", config.unlimitedTime) { onChange(config.copy(unlimitedTime = it)) }
            ToggleLine("Unlimited Score", config.unlimitedScore) { onChange(config.copy(unlimitedScore = it)) }
            ToggleLine("Continuous Spawn", config.continuousSpawn) { onChange(config.copy(continuousSpawn = it)) }
            ToggleLine("Auto Respawn", config.autoRespawn) { onChange(config.copy(autoRespawn = it)) }
            ToggleLine("Infinite Waves", config.infiniteWaves) { onChange(config.copy(infiniteWaves = it)) }
            ToggleLine("Endless Enemy", config.endlessEnemy) { onChange(config.copy(endlessEnemy = it)) }
            ToggleLine("Boss Spawn", config.bossSpawn) { onChange(config.copy(bossSpawn = it)) }
            ToggleLine("Random Item Drop", config.randomItemDrop) { onChange(config.copy(randomItemDrop = it)) }
        }
    }
}

@Composable
private fun ToggleLine(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}

@Composable
fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = ElectricCyan)
        }
        Text(title, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }
}
