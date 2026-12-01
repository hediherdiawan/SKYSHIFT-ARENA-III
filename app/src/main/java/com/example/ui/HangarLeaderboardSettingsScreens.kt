package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.data.firebase.LeaderboardEntry
import com.example.data.firebase.MatchRecord
import com.example.data.firebase.UserMission
import com.example.data.firebase.UserProfile
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId
import com.example.game.model.GraphicsQuality
import com.example.ui.theme.CrimsonBoss
import com.example.ui.theme.DeepOrbit
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldShield
import com.example.ui.theme.OutlineTactical
import com.example.ui.theme.PanelElevated
import com.example.ui.theme.PanelSurface
import com.example.ui.theme.PlasmaViolet
import com.example.ui.theme.SolarGold
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun HangarScreen(
    profile: UserProfile?,
    onBack: () -> Unit,
    onSelectOrUnlock: (UserProfile, AircraftId) -> Unit,
) {
    BackHandler { onBack() }
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("AIRCRAFT HANGAR", onBack)
        Text("AVAILABLE COINS: ${profile?.coins ?: 0}", style = MaterialTheme.typography.labelLarge, color = SolarGold)

        AircraftId.entries.forEach { id ->
            val spec = AircraftCatalog.get(id)
            val unlocked = profile != null && id.name in profile.unlockedAircraftIds
            val equipped = profile?.selectedAircraftId == id.name
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (equipped) 2.dp else 1.dp,
                        color = if (equipped) ElectricCyan else MaterialTheme.colorScheme.outline,
                        shape = RoundedCornerShape(14.dp),
                    ),
                colors = CardDefaults.cardColors(containerColor = if (equipped) PanelElevated else PanelSurface),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Image(
                        painter = painterResource(spec.drawableRes),
                        contentDescription = id.displayName,
                        modifier = Modifier.size(84.dp),
                        contentScale = ContentScale.Fit,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(id.displayName, style = MaterialTheme.typography.titleLarge, color = spec.accentColor)
                        Text(id.role, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        Text(
                            "HP ${spec.maxHp.toInt()} • ARM ${spec.maxArmor.toInt()} • SPD ${spec.baseSpeed.toInt()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary,
                        )
                        Text(
                            "Weapons: ${spec.primaryWeapon.displayName} / ${spec.secondaryWeapon.displayName} / ${spec.specialWeapon.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                        )
                    }
                    if (profile != null) {
                        Button(
                            onClick = { onSelectOrUnlock(profile, id) },
                            enabled = !equipped,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCyan,
                                contentColor = DeepOrbit,
                                disabledContainerColor = PanelElevated,
                                disabledContentColor = TextSecondary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("hangar_btn_${id.name}"),
                        ) {
                            Text(
                                when {
                                    equipped -> "EQUIPPED"
                                    unlocked -> "EQUIP"
                                    else -> "${id.unlockCost} C"
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InventoryScreen(
    profile: UserProfile?,
    matchHistoryState: UiState<List<MatchRecord>>,
    onBack: () -> Unit,
    onSkinAction: (UserProfile, String, Long) -> Unit,
    onUpgradeWeapon: (UserProfile) -> Unit,
) {
    BackHandler { onBack() }
    val scroll = rememberScrollState()
    val skins = listOf(
        "DEFAULT" to 0L,
        "CRIMSON_ACE" to 400L,
        "COBALT_STEALTH" to 600L,
        "GOLD_ELITE" to 1000L,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader("INVENTORY & UPGRADES", onBack)

        if (profile != null) {
            Card(
                modifier = Modifier.fillMaxWidth().border(1.dp, SolarGold.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
                colors = CardDefaults.cardColors(containerColor = PanelElevated),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("GLOBAL WEAPON TIER: ${profile.weaponTier} / 10", style = MaterialTheme.typography.titleLarge, color = SolarGold)
                        Text("+8% Hull, Armor & Weapon Damage per tier", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    Button(
                        onClick = { onUpgradeWeapon(profile) },
                        enabled = profile.weaponTier < 10L && profile.coins >= profile.weaponTier * 400L,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SolarGold,
                            contentColor = DeepOrbit,
                            disabledContainerColor = PanelSurface,
                            disabledContentColor = TextSecondary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("upgrade_weapon_button"),
                    ) {
                        Text(if (profile.weaponTier >= 10L) "MAX" else "${profile.weaponTier * 400L} C")
                    }
                }
            }

            Text("AIRCRAFT SKINS", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
            skins.forEach { (skinId, cost) ->
                val owned = skinId in profile.unlockedSkinIds
                val active = profile.selectedSkinId == skinId
                Card(colors = CardDefaults.cardColors(containerColor = PanelSurface)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(skinId.replace('_', ' '), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Button(
                            onClick = { onSkinAction(profile, skinId, cost) },
                            enabled = !active,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCyan,
                                contentColor = DeepOrbit,
                                disabledContainerColor = PanelElevated,
                                disabledContentColor = TextSecondary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(if (active) "ACTIVE" else if (owned) "SELECT" else "$cost C")
                        }
                    }
                }
            }

            Text("ACHIEVEMENTS (${profile.achievementIds.size})", style = MaterialTheme.typography.labelLarge, color = PlasmaViolet)
            if (profile.achievementIds.isEmpty()) {
                Text("Complete sorties to unlock pilot achievements!", color = TextSecondary)
            } else {
                Text(profile.achievementIds.joinToString("  •  "), style = MaterialTheme.typography.bodyMedium, color = EmeraldShield)
            }
        }

        Text("RECENT MATCH HISTORY", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        when (matchHistoryState) {
            is UiState.Loading -> Text("Loading combat logs...", color = TextSecondary)
            is UiState.Error -> Text(matchHistoryState.message, color = CrimsonBoss)
            is UiState.Success -> {
                if (matchHistoryState.data.isEmpty()) {
                    Text("No completed sorties recorded yet.", color = TextSecondary)
                } else {
                    matchHistoryState.data.take(10).forEach { m ->
                        Card(colors = CardDefaults.cardColors(containerColor = PanelSurface)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text("${m.modeId} • ${m.arenaId}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                    Text("${m.aircraftId} • K:${m.kills} D:${m.deaths} • ${m.durationSeconds}s", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                                }
                                Text(
                                    text = if (m.victory) "WIN ${m.score}" else "SCORE ${m.score}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (m.victory) EmeraldShield else SolarGold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MissionsScreen(
    profile: UserProfile?,
    missionsState: UiState<List<UserMission>>,
    onBack: () -> Unit,
    onClaimDaily: (UserProfile) -> Unit,
    onClaimMission: (UserProfile, UserMission) -> Unit,
) {
    BackHandler { onBack() }
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("MISSIONS & DAILY REWARDS", onBack)

        if (profile != null) {
            Card(
                modifier = Modifier.fillMaxWidth().border(1.dp, SolarGold.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                colors = CardDefaults.cardColors(containerColor = PanelElevated),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("DAILY LOGIN SUPPLY", style = MaterialTheme.typography.titleLarge, color = SolarGold)
                        Text("Current Streak: ${profile.dailyStreak} Days", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    Button(
                        onClick = { onClaimDaily(profile) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SolarGold,
                            contentColor = DeepOrbit,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("CLAIM")
                    }
                }
            }
        }

        when (missionsState) {
            is UiState.Loading -> Text("Syncing mission objectives...", color = TextSecondary)
            is UiState.Error -> Text(missionsState.message, color = CrimsonBoss)
            is UiState.Success -> {
                missionsState.data.forEach { m ->
                    val frac = (m.progress.toFloat() / m.target.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    Card(colors = CardDefaults.cardColors(containerColor = PanelSurface)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                    Text("${m.progress}/${m.target}  •  +${m.rewardCoins} C / +${m.rewardXp} XP", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                                }
                                if (profile != null) {
                                    Button(
                                        onClick = { onClaimMission(profile, m) },
                                        enabled = !m.claimed && m.progress >= m.target,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = EmeraldShield,
                                            contentColor = DeepOrbit,
                                            disabledContainerColor = PanelElevated,
                                            disabledContentColor = TextSecondary,
                                        ),
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(if (m.claimed) "CLAIMED" else "CLAIM")
                                    }
                                }
                            }
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LeaderboardScreen(
    leaderboardState: UiState<List<LeaderboardEntry>>,
    onBack: () -> Unit,
) {
    BackHandler { onBack() }
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenHeader("GLOBAL LEADERBOARD", onBack)
        when (leaderboardState) {
            is UiState.Loading -> Text("Loading top pilots...", color = TextSecondary)
            is UiState.Error -> Text(leaderboardState.message, color = CrimsonBoss)
            is UiState.Success -> {
                if (leaderboardState.data.isEmpty()) {
                    Text("No ranked pilots yet. Complete a ranked sortie!", color = TextSecondary)
                } else {
                    leaderboardState.data.forEachIndexed { idx, entry ->
                        Card(colors = CardDefaults.cardColors(containerColor = if (idx == 0) PanelElevated else PanelSurface)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("#${idx + 1}", style = MaterialTheme.typography.headlineMedium, color = if (idx < 3) SolarGold else ElectricCyan)
                                    Spacer(Modifier.width(14.dp))
                                    Column {
                                        Text(entry.callsign, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                        Text("LVL ${entry.level} • ${entry.aircraftId} • Kills: ${entry.totalKills}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                                    }
                                }
                                Text("${entry.highScore}", style = MaterialTheme.typography.headlineMedium, color = EmeraldShield)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: GameSettingsState,
    onUpdateSettings: (GameSettingsState) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler { onBack() }
    val scroll = rememberScrollState()
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = PanelSurface,
        labelColor = TextPrimary,
        selectedContainerColor = ElectricCyan,
        selectedLabelColor = DeepOrbit,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOrbit)
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("SYSTEM SETTINGS", onBack)

        Text("AUDIO MIXER", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        Text("Voice Announcement Volume: ${(settings.voiceVolume * 100).toInt()}%", color = TextPrimary)
        Slider(
            value = settings.voiceVolume,
            onValueChange = { onUpdateSettings(settings.copy(voiceVolume = it)) },
            colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan),
        )

        Text("Combat SFX Volume: ${(settings.sfxVolume * 100).toInt()}%", color = TextPrimary)
        Slider(
            value = settings.sfxVolume,
            onValueChange = { onUpdateSettings(settings.copy(sfxVolume = it)) },
            colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan),
        )

        Text("Music Volume: ${(settings.musicVolume * 100).toInt()}%", color = TextPrimary)
        Slider(
            value = settings.musicVolume,
            onValueChange = { onUpdateSettings(settings.copy(musicVolume = it)) },
            colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan),
        )

        Text("GRAPHICS QUALITY", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GraphicsQuality.entries.forEach { q ->
                FilterChip(
                    selected = settings.graphicsQuality == q,
                    onClick = { onUpdateSettings(settings.copy(graphicsQuality = q)) },
                    colors = chipColors,
                    label = { Text(q.label) },
                )
            }
        }

        Text("DEFAULT AUTO CONTROLS", style = MaterialTheme.typography.labelLarge, color = SolarGold)
        val auto = settings.defaultAutoControls
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Aim", color = TextPrimary)
            Switch(checked = auto.autoAim, onCheckedChange = { onUpdateSettings(settings.copy(defaultAutoControls = auto.copy(autoAim = it))) })
        }
        Text("Aim Assist: ${auto.aimAssistPercent.toInt()}%", color = TextSecondary)
        Slider(
            value = auto.aimAssistPercent,
            onValueChange = { onUpdateSettings(settings.copy(defaultAutoControls = auto.copy(aimAssistPercent = it))) },
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(thumbColor = SolarGold, activeTrackColor = SolarGold),
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Roam", color = TextPrimary)
            Switch(checked = auto.autoRoam, onCheckedChange = { onUpdateSettings(settings.copy(defaultAutoControls = auto.copy(autoRoam = it))) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Evade (Disables Weapons)", color = TextPrimary)
            Switch(checked = auto.autoEvade, onCheckedChange = { onUpdateSettings(settings.copy(defaultAutoControls = auto.copy(autoEvade = it))) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto Shoot", color = TextPrimary)
            Switch(checked = auto.autoShoot, onCheckedChange = { onUpdateSettings(settings.copy(defaultAutoControls = auto.copy(autoShoot = it))) })
        }
        Text("Fire Intensity: ${auto.shootIntensityPercent.toInt()}%", color = TextSecondary)
        Slider(
            value = auto.shootIntensityPercent,
            onValueChange = { onUpdateSettings(settings.copy(defaultAutoControls = auto.copy(shootIntensityPercent = it))) },
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(thumbColor = SolarGold, activeTrackColor = SolarGold),
        )

        OutlinedTextField(
            value = settings.wsEndpoint,
            onValueChange = { onUpdateSettings(settings.copy(wsEndpoint = it)) },
            label = { Text("Advanced: Custom WebSocket Override (Auto-synced from Cloud Run)", color = TextSecondary) },
            placeholder = { Text("Auto-configured via BuildConfig / Firestore app_config", color = TextSecondary) },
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
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
