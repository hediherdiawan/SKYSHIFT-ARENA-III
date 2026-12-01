package com.example.data.firebase

import android.content.Context
import com.example.BuildConfig
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class SkyShiftRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun observeProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        UserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.GET, path, userId)
                }
        )
    }

    fun observeMissions(userId: String): Flow<List<UserMission>> = flow {
        val path = "users/$userId/missions"
        emitAll(
            db.collection("users").document(userId).collection("missions")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserMission::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                }
        )
    }

    fun observeMatchHistory(userId: String): Flow<List<MatchRecord>> = flow {
        val path = "users/$userId/matches"
        emitAll(
            db.collection("users").document(userId).collection("matches")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(30)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MatchRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                }
        )
    }

    fun observeLeaderboard(): Flow<List<LeaderboardEntry>> = flow {
        val uid = requireUserId()
        val path = "leaderboard"
        emitAll(
            db.collection("leaderboard")
                .whereEqualTo("publicVisible", true)
                .orderBy("highScore", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        LeaderboardEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observePublicRooms(): Flow<List<MultiplayerRoom>> = flow {
        val uid = requireUserId()
        val path = "rooms"
        emitAll(
            db.collection("rooms")
                .whereEqualTo("visibility", "PUBLIC")
                .limit(25)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MultiplayerRoom::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).filter { it.status != "ENDED" }
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun ensureUserInitialized(defaultCallsign: String): Result<UserProfile> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val userRef = db.collection("users").document(uid)
            path = userRef.path
            val snap = userRef.get().await()
            if (snap.exists()) {
                val existing = snap.toObject(
                    UserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                if (existing != null) return Result.success(existing)
            }
            val safeCallsign = defaultCallsign.trim().ifBlank { "SkyPilot" }.take(24).let {
                if (it.length < 3) it.padEnd(3, '1') else it
            }
            val initialPayload = mapOf(
                "userId" to uid,
                "callsign" to safeCallsign,
                "level" to 1L,
                "xp" to 0L,
                "coins" to 1000L,
                "highScore" to 0L,
                "totalKills" to 0L,
                "totalMatches" to 0L,
                "selectedAircraftId" to "GUNDAM_STRIKER",
                "unlockedAircraftIds" to listOf("GUNDAM_STRIKER", "PINK_CAT"),
                "unlockedSkinIds" to listOf("DEFAULT"),
                "selectedSkinId" to "DEFAULT",
                "weaponTier" to 1L,
                "dailyStreak" to 0L,
                "lastDailyClaimDay" to 0L,
                "achievementIds" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            userRef.set(initialPayload).await()
            seedDefaultMissions(uid)
            syncLeaderboardEntry(uid, safeCallsign, "GUNDAM_STRIKER", 1L, 0L, 0L)
            val created = userRef.get().await().toObject(
                UserProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: UserProfile(id = uid, userId = uid, callsign = safeCallsign)
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    private suspend fun seedDefaultMissions(uid: String) {
        val defaults = listOf(
            Triple("m_first_blood", "Score 10 Confirmed Kills", 10L) to (300L to 150L),
            Triple("m_ace_sorties", "Complete 3 Combat Sorties", 3L) to (400L to 200L),
            Triple("m_high_scorer", "Reach 5,000 Match Score", 5000L) to (600L to 300L),
            Triple("m_boss_hunter", "Survive Cosmic Boss Event", 1L) to (500L to 250L),
        )
        val col = db.collection("users").document(uid).collection("missions")
        for ((meta, rewards) in defaults) {
            val (key, title, target) = meta
            val (coins, xp) = rewards
            val docRef = col.document(key)
            if (!docRef.get().await().exists()) {
                docRef.set(
                    mapOf(
                        "missionKey" to key,
                        "title" to title,
                        "progress" to 0L,
                        "target" to target,
                        "rewardCoins" to coins,
                        "rewardXp" to xp,
                        "claimed" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
        }
    }

    suspend fun selectAircraft(aircraftId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "selectedAircraftId" to aircraftId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun unlockAircraft(
        profile: UserProfile,
        aircraftId: String,
        costCoins: Long,
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(profile.coins >= costCoins) { "Not enough coins." }
            val updatedUnlocked = (profile.unlockedAircraftIds + aircraftId).distinct()
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "coins" to (profile.coins - costCoins).coerceAtLeast(0L),
                    "unlockedAircraftIds" to updatedUnlocked,
                    "selectedAircraftId" to aircraftId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun unlockOrSelectSkin(
        profile: UserProfile,
        skinId: String,
        costCoins: Long,
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val alreadyUnlocked = skinId in profile.unlockedSkinIds
            if (!alreadyUnlocked) {
                require(profile.coins >= costCoins) { "Not enough coins." }
            }
            val updatedSkins = (profile.unlockedSkinIds + skinId).distinct()
            val newCoins = if (alreadyUnlocked) profile.coins else (profile.coins - costCoins).coerceAtLeast(0L)
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "coins" to newCoins,
                    "unlockedSkinIds" to updatedSkins,
                    "selectedSkinId" to skinId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun upgradeWeaponTier(profile: UserProfile): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(profile.weaponTier < 10L) { "Weapon tier is already maxed." }
            val cost = profile.weaponTier * 400L
            require(profile.coins >= cost) { "Need $cost coins to upgrade." }
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "coins" to (profile.coins - cost).coerceAtLeast(0L),
                    "weaponTier" to (profile.weaponTier + 1L).coerceAtMost(10L),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun claimDailyReward(profile: UserProfile): Result<Long> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val todayEpochDay = (System.currentTimeMillis() / 86_400_000L).coerceIn(1L, 999999L)
            require(profile.lastDailyClaimDay < todayEpochDay) { "Daily reward already claimed today." }
            val nextStreak = if (profile.lastDailyClaimDay == todayEpochDay - 1L) {
                (profile.dailyStreak + 1L).coerceAtMost(3650L)
            } else {
                1L
            }
            val bonusCoins = 250L + (nextStreak.coerceAtMost(7L) * 75L)
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "coins" to (profile.coins + bonusCoins),
                    "dailyStreak" to nextStreak,
                    "lastDailyClaimDay" to todayEpochDay,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(bonusCoins)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun claimMissionReward(profile: UserProfile, mission: UserMission): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(!mission.claimed && mission.progress >= mission.target) { "Mission not claimable." }
            val missionRef = db.collection("users").document(uid).collection("missions").document(mission.id)
            path = missionRef.path
            missionRef.update(
                mapOf(
                    "claimed" to true,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            val newXp = profile.xp + mission.rewardXp
            val newLevel = (1L + newXp / 500L).coerceIn(1L, 9999L)
            db.collection("users").document(uid).update(
                mapOf(
                    "coins" to (profile.coins + mission.rewardCoins),
                    "xp" to newXp,
                    "level" to newLevel,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordMatchResult(
        profile: UserProfile,
        modeId: String,
        arenaId: String,
        aircraftId: String,
        score: Long,
        kills: Long,
        deaths: Long,
        durationSeconds: Long,
        victory: Boolean,
        continuousMode: Boolean,
        survivedBossEvent: Boolean,
        missions: List<UserMission>,
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val safeScore = score.coerceAtLeast(0L)
            val safeKills = kills.coerceIn(0L, 100_000L)
            val safeDeaths = deaths.coerceIn(0L, 100_000L)
            val safeDuration = durationSeconds.coerceIn(0L, 864_000L)

            val matchId = "m_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val matchRef = db.collection("users").document(uid).collection("matches").document(matchId)
            path = matchRef.path
            matchRef.set(
                mapOf(
                    "modeId" to modeId.take(40),
                    "arenaId" to arenaId.take(40),
                    "aircraftId" to aircraftId.take(40),
                    "score" to safeScore,
                    "kills" to safeKills,
                    "deaths" to safeDeaths,
                    "durationSeconds" to safeDuration,
                    "victory" to victory,
                    "continuousMode" to continuousMode,
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            val earnedXp = (safeKills * 25L + (if (victory) 120L else 40L) + (safeScore / 50L)).coerceAtLeast(20L)
            val earnedCoins = (safeKills * 20L + (if (victory) 150L else 50L)).coerceAtLeast(25L)
            val newXp = profile.xp + earnedXp
            val newLevel = (1L + newXp / 500L).coerceIn(1L, 9999L)
            val newHighScore = if (continuousMode) profile.highScore else maxOf(profile.highScore, safeScore)
            val newTotalKills = profile.totalKills + safeKills
            val newMatches = profile.totalMatches + 1L

            val achievements = profile.achievementIds.toMutableSet()
            if (newTotalKills >= 1L) achievements.add("FIRST_BLOOD")
            if (newTotalKills >= 25L) achievements.add("ACE_HUNTER")
            if (safeScore >= 5000L) achievements.add("SKY_LEGEND")
            if (survivedBossEvent) achievements.add("BOSS_SLAYER")

            db.collection("users").document(uid).update(
                mapOf(
                    "xp" to newXp,
                    "level" to newLevel,
                    "coins" to (profile.coins + earnedCoins),
                    "highScore" to newHighScore,
                    "totalKills" to newTotalKills,
                    "totalMatches" to newMatches,
                    "achievementIds" to achievements.toList().take(50),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            // Update mission progress safely
            val missionCol = db.collection("users").document(uid).collection("missions")
            for (mission in missions) {
                val nextProgress = when (mission.missionKey) {
                    "m_first_blood" -> (mission.progress + safeKills).coerceAtMost(mission.target)
                    "m_ace_sorties" -> (mission.progress + 1L).coerceAtMost(mission.target)
                    "m_high_scorer" -> maxOf(mission.progress, safeScore).coerceAtMost(mission.target)
                    "m_boss_hunter" -> if (survivedBossEvent) mission.target else mission.progress
                    else -> mission.progress
                }
                if (nextProgress != mission.progress) {
                    missionCol.document(mission.id).update(
                        mapOf(
                            "progress" to nextProgress,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
                }
            }

            if (!continuousMode) {
                syncLeaderboardEntry(uid, profile.callsign, aircraftId, newLevel, newHighScore, newTotalKills)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private suspend fun syncLeaderboardEntry(
        uid: String,
        callsign: String,
        aircraftId: String,
        level: Long,
        highScore: Long,
        totalKills: Long,
    ) {
        val ref = db.collection("leaderboard").document(uid)
        val snap = ref.get().await()
        if (!snap.exists()) {
            ref.set(
                mapOf(
                    "userId" to uid,
                    "callsign" to callsign,
                    "aircraftId" to aircraftId,
                    "level" to level,
                    "highScore" to highScore,
                    "totalKills" to totalKills,
                    "publicVisible" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        } else {
            ref.update(
                mapOf(
                    "callsign" to callsign,
                    "aircraftId" to aircraftId,
                    "level" to level,
                    "highScore" to highScore,
                    "totalKills" to totalKills,
                    "publicVisible" to true,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        }
    }

    suspend fun createRoom(
        hostCallsign: String,
        arenaId: String,
        modeId: String,
        isPublic: Boolean,
        maxPlayers: Int,
        durationMinutes: Int,
        respawnEnabled: Boolean,
        botCount: Int,
        botDifficulty: String,
        itemsEnabled: Boolean,
        continuousPlay: Boolean,
        gameLevel: Int = 1,
        wsEndpoint: String,
    ): Result<MultiplayerRoom> {
        var path = "rooms"
        return try {
            val uid = requireUserId()
            val code = generateRoomCode()
            val docRef = db.collection("rooms").document(code)
            path = docRef.path
            val visibility = if (isPublic) "PUBLIC" else "PRIVATE"
            val payload = mapOf(
                "roomCode" to code,
                "hostUserId" to uid,
                "hostCallsign" to hostCallsign.take(24).ifBlank { "HostPilot" },
                "arenaId" to arenaId,
                "modeId" to modeId,
                "visibility" to visibility,
                "status" to "WAITING",
                "maxPlayers" to maxPlayers.toLong().coerceIn(2L, 16L),
                "playerCount" to 1L,
                "durationMinutes" to durationMinutes.toLong().coerceIn(1L, 60L),
                "respawnEnabled" to respawnEnabled,
                "botCount" to botCount.toLong().coerceIn(0L, 20L),
                "botDifficulty" to botDifficulty,
                "itemsEnabled" to itemsEnabled,
                "continuousPlay" to continuousPlay,
                "gameLevel" to gameLevel.toLong().coerceIn(1L, 10L),
                "wsEndpoint" to wsEndpoint.take(200),
                "memberUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            val room = docRef.get().await().toObject(
                MultiplayerRoom::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: MultiplayerRoom(id = code, roomCode = code, hostUserId = uid)
            Result.success(room)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinRoomByCode(rawCode: String): Result<MultiplayerRoom> {
        val code = rawCode.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        var path = "rooms/$code"
        return try {
            val uid = requireUserId()
            require(code.length == 6) { "Room code must be 6 alphanumeric characters." }
            val docRef = db.collection("rooms").document(code)
            path = docRef.path
            val snap = docRef.get().await()
            val room = snap.toObject(
                MultiplayerRoom::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: throw IllegalStateException("Room $code not found.")
            require(room.status != "ENDED") { "Match in room $code has already ended." }
            if (uid !in room.memberUids) {
                require(room.memberUids.size < room.maxPlayers.toInt()) { "Room $code is full." }
                val updatedMembers = (room.memberUids + uid).distinct()
                docRef.update(
                    mapOf(
                        "memberUids" to updatedMembers,
                        "playerCount" to updatedMembers.size.toLong(),
                        "joinCodeProof" to code,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            val refreshed = docRef.get().await().toObject(
                MultiplayerRoom::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: room
            Result.success(refreshed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateRoomStatus(roomId: String, status: String): Result<Unit> {
        var path = "rooms/$roomId"
        return try {
            requireUserId()
            val ref = db.collection("rooms").document(roomId)
            path = ref.path
            ref.update(
                mapOf(
                    "status" to status,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchMultiplayerEndpoint(): String {
        val rawBuildDefault = BuildConfig.SKYSHIFT_WS_URL.trim()
        val buildDefault = if (rawBuildDefault.startsWith("wss://") || rawBuildDefault.startsWith("ws://")) {
            rawBuildDefault
        } else {
            ""
        }
        return try {
            requireUserId()
            val snap = db.collection("app_config").document("multiplayer").get().await()
            val remoteUrl = snap.getString("wsEndpoint")?.trim().orEmpty()
            if (remoteUrl.startsWith("wss://") || remoteUrl.startsWith("ws://")) {
                remoteUrl
            } else {
                buildDefault
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            buildDefault
        }
    }

    private fun generateRoomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars.random() }.joinToString("")
    }

    private fun unwrapAndLog(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String,
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }
}
