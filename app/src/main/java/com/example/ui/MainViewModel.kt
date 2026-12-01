package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.firebase.LeaderboardEntry
import com.example.data.firebase.MatchRecord
import com.example.data.firebase.MultiplayerRoom
import com.example.data.firebase.SkyShiftRepository
import com.example.data.firebase.UserMission
import com.example.data.firebase.UserProfile
import com.example.game.audio.AudioEngine
import com.example.game.audio.MusicTrack
import com.example.game.audio.VoiceDirector
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId
import com.example.game.model.ArenaId
import com.example.game.model.AutoControlSettings
import com.example.game.model.BotDifficulty
import com.example.game.model.ContinuousPlayConfig
import com.example.game.model.GameMode
import com.example.game.model.GraphicsQuality
import com.example.game.model.MatchSetupConfig
import com.example.game.net.LanWebSocketServer
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AppScreen {
    MAIN_MENU,
    SINGLE_PLAYER_SETUP,
    MULTIPLAYER_LOBBY,
    HANGAR,
    INVENTORY,
    MISSIONS,
    LEADERBOARD,
    SETTINGS,
    IN_GAME,
}

data class GameSettingsState(
    val voiceVolume: Float = 0.85f,
    val sfxVolume: Float = 0.80f,
    val musicVolume: Float = 0.45f,
    val graphicsQuality: GraphicsQuality = GraphicsQuality.HIGH,
    val wsEndpoint: String = BuildConfig.SKYSHIFT_WS_URL.trim()
        .takeIf { it.startsWith("wss://") || it.startsWith("ws://") }
        .orEmpty(),
    val defaultAutoControls: AutoControlSettings = AutoControlSettings(),
)

class MainViewModel(
    private val repository: SkyShiftRepository,
    private val currentUserId: String,
    private val defaultCallsign: String,
    val audioEngine: AudioEngine,
    val voiceDirector: VoiceDirector,
) : ViewModel() {

    private val _currentScreen = MutableStateFlow(AppScreen.MAIN_MENU)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _settings = MutableStateFlow(GameSettingsState())
    val settings: StateFlow<GameSettingsState> = _settings.asStateFlow()

    private val _matchConfig = MutableStateFlow(MatchSetupConfig())
    val matchConfig: StateFlow<MatchSetupConfig> = _matchConfig.asStateFlow()

    private val _activeRoom = MutableStateFlow<MultiplayerRoom?>(null)
    val activeRoom: StateFlow<MultiplayerRoom?> = _activeRoom.asStateFlow()

    private var lanServer: LanWebSocketServer? = null
    private val _lanHostUrl = MutableStateFlow("")
    val lanHostUrl: StateFlow<String> = _lanHostUrl.asStateFlow()

    val profileState: StateFlow<UiState<UserProfile?>> = repository.observeProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Profile stream error", root)
            emit(UiState.Error(root.message ?: "Failed to load profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val missionsState: StateFlow<UiState<List<UserMission>>> = repository.observeMissions(currentUserId)
        .map<List<UserMission>, UiState<List<UserMission>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(UiState.Error((firestoreError ?: error).message ?: "Failed to load missions"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val matchHistoryState: StateFlow<UiState<List<MatchRecord>>> = repository.observeMatchHistory(currentUserId)
        .map<List<MatchRecord>, UiState<List<MatchRecord>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(UiState.Error((firestoreError ?: error).message ?: "Failed to load match history"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val leaderboardState: StateFlow<UiState<List<LeaderboardEntry>>> = repository.observeLeaderboard()
        .map<List<LeaderboardEntry>, UiState<List<LeaderboardEntry>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(UiState.Error((firestoreError ?: error).message ?: "Failed to load leaderboard"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val publicRoomsState: StateFlow<UiState<List<MultiplayerRoom>>> = repository.observePublicRooms()
        .map<List<MultiplayerRoom>, UiState<List<MultiplayerRoom>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(UiState.Error((firestoreError ?: error).message ?: "Failed to load public rooms"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    init {
        viewModelScope.launch {
            repository.ensureUserInitialized(defaultCallsign)
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
        viewModelScope.launch {
            val resolved = repository.fetchMultiplayerEndpoint()
            if (resolved.isNotBlank() && _settings.value.wsEndpoint.isBlank()) {
                _settings.value = _settings.value.copy(wsEndpoint = resolved)
            } else if (resolved.startsWith("wss://") && _settings.value.wsEndpoint != resolved) {
                _settings.value = _settings.value.copy(wsEndpoint = resolved)
            }
        }
        audioEngine.startMusic(MusicTrack.MENU)
    }

    fun navigateTo(screen: AppScreen) {
        if (_currentScreen.value == AppScreen.IN_GAME && screen != AppScreen.IN_GAME) {
            stopLanHost()
        }
        _currentScreen.value = screen
        if (screen == AppScreen.IN_GAME) {
            audioEngine.startMusic(MusicTrack.BATTLE)
        } else {
            audioEngine.startMusic(MusicTrack.MENU)
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun updateSettings(updated: GameSettingsState) {
        _settings.value = updated
        audioEngine.sfxVolume = updated.sfxVolume
        audioEngine.musicVolume = updated.musicVolume
        voiceDirector.volume = updated.voiceVolume
    }

    fun quickPlay(profile: UserProfile?) {
        val aircraft = AircraftCatalog.byName(profile?.selectedAircraftId ?: "GUNDAM_STRIKER").id
        _matchConfig.value = MatchSetupConfig(
            mode = GameMode.SURVIVAL,
            arena = ArenaId.MOUNTAIN_WARFARE,
            gameLevel = 1,
            playerAircraft = aircraft,
            selectedSkinId = profile?.selectedSkinId ?: "DEFAULT",
            weaponTier = (profile?.weaponTier ?: 1L).toInt(),
            botCount = 5,
            botDifficulty = BotDifficulty.NORMAL,
            durationMinutes = 5,
            respawnEnabled = true,
            itemsEnabled = true,
            continuousPlay = false,
            isMultiplayer = false,
        )
        navigateTo(AppScreen.IN_GAME)
    }

    fun launchSinglePlayer(
        profile: UserProfile?,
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
        preferredTeam: Int? = null,
    ) {
        val aircraft = AircraftCatalog.byName(profile?.selectedAircraftId ?: "GUNDAM_STRIKER").id
        _matchConfig.value = MatchSetupConfig(
            mode = mode,
            arena = arena,
            gameLevel = gameLevel.coerceIn(1, 10),
            playerAircraft = aircraft,
            selectedSkinId = profile?.selectedSkinId ?: "DEFAULT",
            weaponTier = (profile?.weaponTier ?: 1L).toInt(),
            botCount = botCount.coerceIn(0, 20),
            botDifficulty = difficulty,
            durationMinutes = durationMin,
            respawnEnabled = respawn,
            itemsEnabled = itemsEnabled,
            continuousPlay = continuousPlay,
            continuousConfig = continuousConfig,
            isMultiplayer = false,
            preferredTeam = preferredTeam,
        )
        navigateTo(AppScreen.IN_GAME)
    }

    fun selectOrUnlockAircraft(profile: UserProfile, aircraftId: AircraftId) {
        viewModelScope.launch {
            if (aircraftId.name in profile.unlockedAircraftIds) {
                repository.selectAircraft(aircraftId.name)
                    .onSuccess { _statusMessage.value = "${aircraftId.displayName} equipped." }
                    .onFailure { _statusMessage.value = it.localizedMessage }
            } else {
                val spec = AircraftCatalog.get(aircraftId)
                repository.unlockAircraft(profile, aircraftId.name, spec.id.unlockCost)
                    .onSuccess { _statusMessage.value = "Unlocked & equipped ${aircraftId.displayName}!" }
                    .onFailure { _statusMessage.value = it.localizedMessage }
            }
        }
    }

    fun unlockOrSelectSkin(profile: UserProfile, skinId: String, costCoins: Long) {
        viewModelScope.launch {
            repository.unlockOrSelectSkin(profile, skinId, costCoins)
                .onSuccess { _statusMessage.value = "Skin $skinId equipped." }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun upgradeWeaponTier(profile: UserProfile) {
        viewModelScope.launch {
            repository.upgradeWeaponTier(profile)
                .onSuccess { _statusMessage.value = "Weapon tier upgraded to Tier ${profile.weaponTier + 1}!" }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun claimDailyReward(profile: UserProfile) {
        viewModelScope.launch {
            repository.claimDailyReward(profile)
                .onSuccess { coins -> _statusMessage.value = "Daily Reward claimed: +$coins Coins!" }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun claimMission(profile: UserProfile, mission: UserMission) {
        viewModelScope.launch {
            repository.claimMissionReward(profile, mission)
                .onSuccess { _statusMessage.value = "Mission claimed: +${mission.rewardCoins} Coins, +${mission.rewardXp} XP!" }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun createMultiplayerRoom(
        profile: UserProfile,
        arena: ArenaId,
        mode: GameMode,
        isPublic: Boolean,
        maxPlayers: Int,
        durationMinutes: Int,
        respawnEnabled: Boolean,
        botCount: Int,
        botDifficulty: BotDifficulty,
        itemsEnabled: Boolean,
        continuousPlay: Boolean,
        gameLevel: Int,
        wsEndpoint: String,
    ) {
        viewModelScope.launch {
            val resolvedWs = wsEndpoint.trim()
                .ifBlank { _settings.value.wsEndpoint.trim() }
                .ifBlank { repository.fetchMultiplayerEndpoint().trim() }
            repository.createRoom(
                hostCallsign = profile.callsign,
                arenaId = arena.name,
                modeId = mode.name,
                isPublic = isPublic,
                maxPlayers = maxPlayers,
                durationMinutes = durationMinutes,
                respawnEnabled = respawnEnabled,
                botCount = botCount.coerceIn(0, 20),
                botDifficulty = botDifficulty.name,
                itemsEnabled = itemsEnabled,
                continuousPlay = continuousPlay || mode == GameMode.CONTINUOUS_PLAY,
                gameLevel = gameLevel.coerceIn(1, 10),
                wsEndpoint = resolvedWs,
            ).onSuccess { room ->
                _activeRoom.value = room
                _statusMessage.value = if (resolvedWs.isBlank()) {
                    "Room ${room.roomCode} created, but Cloud Run WSS endpoint is not deployed yet."
                } else {
                    "Room ${room.roomCode} created! Cloud Run WSS ready."
                }
            }.onFailure {
                _statusMessage.value = it.localizedMessage
            }
        }
    }

    fun joinRoomByCode(code: String) {
        viewModelScope.launch {
            repository.joinRoomByCode(code)
                .onSuccess { room ->
                    _activeRoom.value = room
                    _statusMessage.value = "Joined room ${room.roomCode}!"
                }
                .onFailure {
                    _statusMessage.value = it.localizedMessage
                }
        }
    }

    fun leaveActiveRoom() {
        _activeRoom.value = null
    }

    fun launchMultiplayerRoom(
        profile: UserProfile?,
        room: MultiplayerRoom,
        continuousConfig: ContinuousPlayConfig,
        preferredTeam: Int? = null,
    ) {
        val mode = GameMode.entries.firstOrNull { it.name == room.modeId } ?: GameMode.DEATHMATCH
        val arena = ArenaId.entries.firstOrNull { it.name == room.arenaId } ?: ArenaId.MOUNTAIN_WARFARE
        val diff = BotDifficulty.entries.firstOrNull { it.name == room.botDifficulty } ?: BotDifficulty.NORMAL
        val aircraft = AircraftCatalog.byName(profile?.selectedAircraftId ?: "GUNDAM_STRIKER").id

        viewModelScope.launch {
            if (room.hostUserId == currentUserId) {
                repository.updateRoomStatus(room.roomCode, "ACTIVE")
            }
        }

        _matchConfig.value = MatchSetupConfig(
            mode = mode,
            arena = arena,
            gameLevel = room.gameLevel.toInt().coerceIn(1, 10),
            playerAircraft = aircraft,
            selectedSkinId = profile?.selectedSkinId ?: "DEFAULT",
            weaponTier = (profile?.weaponTier ?: 1L).toInt(),
            botCount = room.botCount.toInt().coerceIn(0, 20),
            botDifficulty = diff,
            maxPlayers = room.maxPlayers.toInt().coerceIn(2, 16),
            durationMinutes = room.durationMinutes.toInt(),
            respawnEnabled = room.respawnEnabled,
            itemsEnabled = room.itemsEnabled,
            continuousPlay = room.continuousPlay,
            continuousConfig = continuousConfig,
            isMultiplayer = true,
            isRoomHost = (room.hostUserId == currentUserId),
            roomCode = room.roomCode,
            wsEndpoint = room.wsEndpoint.ifBlank { _settings.value.wsEndpoint },
            preferredTeam = preferredTeam,
        )
        navigateTo(AppScreen.IN_GAME)
    }

    fun startAndLaunchLanHost(
        profile: UserProfile?,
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
        preferredTeam: Int? = null,
    ) {
        stopLanHost()
        val safeMaxPlayers = maxPlayers.coerceIn(2, 16)
        val server = LanWebSocketServer(
            port = LanWebSocketServer.DEFAULT_LAN_PORT,
            maxPlayers = safeMaxPlayers,
            roomCode = "LAN01",
            modeId = mode.name,
            teamBased = mode.isTeamBased,
        )
        server.start()
        lanServer = server
        val lanIp = LanWebSocketServer.getLocalLanIpAddress()
        val shareUrl = "ws://$lanIp:${server.boundPort}/ws"
        _lanHostUrl.value = shareUrl
        _statusMessage.value = "LAN Match aktif di $shareUrl (Pemain lain bisa masuk kapan saja!)"

        val aircraft = AircraftCatalog.byName(profile?.selectedAircraftId ?: "GUNDAM_STRIKER").id
        _matchConfig.value = MatchSetupConfig(
            mode = mode,
            arena = arena,
            gameLevel = gameLevel.coerceIn(1, 10),
            playerAircraft = aircraft,
            selectedSkinId = profile?.selectedSkinId ?: "DEFAULT",
            weaponTier = (profile?.weaponTier ?: 1L).toInt(),
            botCount = botCount.coerceIn(0, 20),
            botDifficulty = difficulty,
            maxPlayers = safeMaxPlayers,
            durationMinutes = durationMin,
            respawnEnabled = respawn,
            itemsEnabled = itemsEnabled,
            continuousPlay = continuousPlay || mode == GameMode.CONTINUOUS_PLAY,
            continuousConfig = continuousConfig,
            isMultiplayer = true,
            isRoomHost = true,
            roomCode = "LAN01",
            wsEndpoint = "ws://127.0.0.1:${server.boundPort}/ws",
            preferredTeam = preferredTeam,
        )
        navigateTo(AppScreen.IN_GAME)
    }

    fun joinLanMatch(
        profile: UserProfile?,
        rawIpOrUrl: String,
        preferredTeam: Int? = null,
        mode: GameMode = GameMode.DEATHMATCH,
        arena: ArenaId = ArenaId.NEON_MEGACITY,
        gameLevel: Int = 1,
    ) {
        val normalizedWs = normalizeLanEndpoint(rawIpOrUrl)
        if (normalizedWs.isBlank()) {
            _statusMessage.value = "Masukkan IP LAN host (contoh: 192.168.1.10)"
            return
        }
        val aircraft = AircraftCatalog.byName(profile?.selectedAircraftId ?: "GUNDAM_STRIKER").id
        _matchConfig.value = MatchSetupConfig(
            mode = mode,
            arena = arena,
            gameLevel = gameLevel.coerceIn(1, 10),
            playerAircraft = aircraft,
            selectedSkinId = profile?.selectedSkinId ?: "DEFAULT",
            weaponTier = (profile?.weaponTier ?: 1L).toInt(),
            botCount = 0,
            botDifficulty = BotDifficulty.NORMAL,
            maxPlayers = 16,
            durationMinutes = 10,
            respawnEnabled = true,
            itemsEnabled = true,
            continuousPlay = true,
            continuousConfig = ContinuousPlayConfig(),
            isMultiplayer = true,
            isRoomHost = false,
            roomCode = "LAN01",
            wsEndpoint = normalizedWs,
            preferredTeam = preferredTeam,
        )
        navigateTo(AppScreen.IN_GAME)
    }

    fun stopLanHost() {
        lanServer?.stop()
        lanServer = null
        _lanHostUrl.value = ""
    }

    private fun normalizeLanEndpoint(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val withScheme = if (trimmed.startsWith("ws://") || trimmed.startsWith("wss://")) {
            trimmed
        } else {
            val hostPort = if (trimmed.contains(":")) trimmed else "$trimmed:${LanWebSocketServer.DEFAULT_LAN_PORT}"
            "ws://$hostPort/ws"
        }
        return if (withScheme.endsWith("/ws")) withScheme else "${withScheme.trimEnd('/')}/ws"
    }

    fun recordFinishedMatch(
        profile: UserProfile?,
        missions: List<UserMission>,
        score: Long,
        kills: Int,
        deaths: Int,
        durationSeconds: Long,
        victory: Boolean,
        survivedBossEvent: Boolean,
    ) {
        val cfg = _matchConfig.value
        val activeProfile = profile ?: return
        viewModelScope.launch {
            repository.recordMatchResult(
                profile = activeProfile,
                modeId = cfg.mode.name,
                arenaId = cfg.arena.name,
                aircraftId = cfg.playerAircraft.name,
                score = score,
                kills = kills.toLong(),
                deaths = deaths.toLong(),
                durationSeconds = durationSeconds,
                victory = victory,
                continuousMode = cfg.continuousPlay,
                survivedBossEvent = survivedBossEvent,
                missions = missions,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopLanHost()
        audioEngine.startMusic(MusicTrack.NONE)
    }

    private companion object {
        const val TAG = "MainViewModel"
    }
}
