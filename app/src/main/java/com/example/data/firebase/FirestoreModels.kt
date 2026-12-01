package com.example.data.firebase

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val callsign: String = "Pilot",
    val level: Long = 1L,
    val xp: Long = 0L,
    val coins: Long = 500L,
    val highScore: Long = 0L,
    val totalKills: Long = 0L,
    val totalMatches: Long = 0L,
    val selectedAircraftId: String = "GUNDAM_STRIKER",
    val unlockedAircraftIds: List<String> = listOf("GUNDAM_STRIKER"),
    val unlockedSkinIds: List<String> = listOf("DEFAULT"),
    val selectedSkinId: String = "DEFAULT",
    val weaponTier: Long = 1L,
    val dailyStreak: Long = 0L,
    val lastDailyClaimDay: Long = 0L,
    val achievementIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class UserMission(
    @DocumentId val id: String = "",
    val missionKey: String = "",
    val title: String = "",
    val progress: Long = 0L,
    val target: Long = 1L,
    val rewardCoins: Long = 100L,
    val rewardXp: Long = 50L,
    val claimed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class MatchRecord(
    @DocumentId val id: String = "",
    val modeId: String = "",
    val arenaId: String = "",
    val aircraftId: String = "",
    val score: Long = 0L,
    val kills: Long = 0L,
    val deaths: Long = 0L,
    val durationSeconds: Long = 0L,
    val victory: Boolean = false,
    val continuousMode: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class LeaderboardEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val callsign: String = "Pilot",
    val aircraftId: String = "GUNDAM_STRIKER",
    val level: Long = 1L,
    val highScore: Long = 0L,
    val totalKills: Long = 0L,
    val publicVisible: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class MultiplayerRoom(
    @DocumentId val id: String = "",
    val roomCode: String = "",
    val hostUserId: String = "",
    val hostCallsign: String = "",
    val arenaId: String = "MOUNTAIN_WARFARE",
    val modeId: String = "DEATHMATCH",
    val visibility: String = "PUBLIC",
    val status: String = "WAITING",
    val maxPlayers: Long = 8L,
    val playerCount: Long = 1L,
    val durationMinutes: Long = 5L,
    val respawnEnabled: Boolean = true,
    val botCount: Long = 4L,
    val botDifficulty: String = "NORMAL",
    val itemsEnabled: Boolean = true,
    val continuousPlay: Boolean = false,
    val gameLevel: Long = 1L,
    val wsEndpoint: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)
