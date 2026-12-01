package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.firebase.SkyShiftRepository
import com.example.data.firebase.authStateFlow
import com.example.data.firebase.signOutUser
import com.example.game.audio.AudioEngine
import com.example.game.audio.VoiceDirector
import com.example.ui.AppScreen
import com.example.ui.AuthScreen
import com.example.ui.GameScreen
import com.example.ui.HangarScreen
import com.example.ui.InventoryScreen
import com.example.ui.LeaderboardScreen
import com.example.ui.MainMenuScreen
import com.example.ui.MainViewModel
import com.example.ui.MissionsScreen
import com.example.ui.MultiplayerLobbyScreen
import com.example.ui.SettingsScreen
import com.example.ui.SinglePlayerSetupScreen
import com.example.ui.UiState
import com.example.ui.theme.SkyShiftTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SkyShiftTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedSkyShiftApp(
                currentUserId = user.uid,
                defaultCallsign = user.displayName ?: "SkyPilot",
            )
        }
    }
}

@Composable
fun AuthenticatedSkyShiftApp(
    currentUserId: String,
    defaultCallsign: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val audioEngine = remember { AudioEngine() }
    val voiceDirector = remember(context) { VoiceDirector(context) }
    DisposableEffect(Unit) {
        onDispose {
            audioEngine.release()
            voiceDirector.release()
        }
    }

    val viewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                MainViewModel(
                    repository = SkyShiftRepository(db),
                    currentUserId = currentUserId,
                    defaultCallsign = defaultCallsign,
                    audioEngine = audioEngine,
                    voiceDirector = voiceDirector,
                )
            }
        }
    )

    val screen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val matchConfig by viewModel.matchConfig.collectAsStateWithLifecycle()
    val activeRoom by viewModel.activeRoom.collectAsStateWithLifecycle()
    val lanHostUrl by viewModel.lanHostUrl.collectAsStateWithLifecycle()

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val missionsState by viewModel.missionsState.collectAsStateWithLifecycle()
    val matchHistoryState by viewModel.matchHistoryState.collectAsStateWithLifecycle()
    val leaderboardState by viewModel.leaderboardState.collectAsStateWithLifecycle()
    val publicRoomsState by viewModel.publicRoomsState.collectAsStateWithLifecycle()

    val profile = (profileState as? UiState.Success)?.data
    val missions = (missionsState as? UiState.Success)?.data ?: emptyList()

    when (screen) {
        AppScreen.MAIN_MENU -> MainMenuScreen(
            profileState = profileState,
            statusMessage = statusMessage,
            onDismissStatus = viewModel::clearStatusMessage,
            onQuickPlay = viewModel::quickPlay,
            onNavigate = viewModel::navigateTo,
            onClaimDaily = viewModel::claimDailyReward,
            onSignOut = {
                signOutUser(credentialManager, scope)
            },
        )
        AppScreen.SINGLE_PLAYER_SETUP -> SinglePlayerSetupScreen(
            profile = profile,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
            onLaunch = { mode, arena, gameLevel, bots, diff, dur, respawn, items, cont, contCfg, prefTeam ->
                viewModel.launchSinglePlayer(profile, mode, arena, gameLevel, bots, diff, dur, respawn, items, cont, contCfg, prefTeam)
            },
        )
        AppScreen.MULTIPLAYER_LOBBY -> MultiplayerLobbyScreen(
            profile = profile,
            activeRoom = activeRoom,
            publicRoomsState = publicRoomsState,
            defaultWsEndpoint = settings.wsEndpoint,
            lanHostUrl = lanHostUrl,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
            onCreateRoom = { arena, mode, isPub, maxP, dur, resp, bots, diff, items, cont, gameLevel, ws ->
                if (profile != null) {
                    viewModel.createMultiplayerRoom(profile, arena, mode, isPub, maxP, dur, resp, bots, diff, items, cont, gameLevel, ws)
                }
            },
            onJoinByCode = viewModel::joinRoomByCode,
            onLaunchRoom = { room, contCfg, prefTeam -> viewModel.launchMultiplayerRoom(profile, room, contCfg, prefTeam) },
            onLeaveRoom = viewModel::leaveActiveRoom,
            onHostLan = { arena, mode, gameLevel, bots, diff, maxP, dur, resp, items, cont, contCfg, prefTeam ->
                viewModel.startAndLaunchLanHost(
                    profile = profile,
                    arena = arena,
                    mode = mode,
                    gameLevel = gameLevel,
                    botCount = bots,
                    difficulty = diff,
                    maxPlayers = maxP,
                    durationMin = dur,
                    respawn = resp,
                    itemsEnabled = items,
                    continuousPlay = cont,
                    continuousConfig = contCfg,
                    preferredTeam = prefTeam,
                )
            },
            onJoinLan = { rawIp, prefTeam, mode, arena, gameLevel ->
                viewModel.joinLanMatch(profile, rawIp, prefTeam, mode, arena, gameLevel)
            },
        )
        AppScreen.HANGAR -> HangarScreen(
            profile = profile,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
            onSelectOrUnlock = viewModel::selectOrUnlockAircraft,
        )
        AppScreen.INVENTORY -> InventoryScreen(
            profile = profile,
            matchHistoryState = matchHistoryState,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
            onSkinAction = viewModel::unlockOrSelectSkin,
            onUpgradeWeapon = viewModel::upgradeWeaponTier,
        )
        AppScreen.MISSIONS -> MissionsScreen(
            profile = profile,
            missionsState = missionsState,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
            onClaimDaily = viewModel::claimDailyReward,
            onClaimMission = viewModel::claimMission,
        )
        AppScreen.LEADERBOARD -> LeaderboardScreen(
            leaderboardState = leaderboardState,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
        )
        AppScreen.SETTINGS -> SettingsScreen(
            settings = settings,
            onUpdateSettings = viewModel::updateSettings,
            onBack = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
        )
        AppScreen.IN_GAME -> GameScreen(
            currentUserId = currentUserId,
            callsign = profile?.callsign ?: defaultCallsign,
            config = matchConfig,
            settings = settings,
            audioEngine = viewModel.audioEngine,
            voiceDirector = viewModel.voiceDirector,
            onMatchFinished = { score, kills, deaths, dur, win, boss ->
                viewModel.recordFinishedMatch(profile, missions, score, kills, deaths, dur, win, boss)
            },
            onExitArena = { viewModel.navigateTo(AppScreen.MAIN_MENU) },
        )
    }
}
