package com.example.game.model

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.example.R

data class AircraftSpec(
    val id: AircraftId,
    @DrawableRes val drawableRes: Int,
    val baseRotationOffsetDeg: Float,
    val maxHp: Float,
    val maxArmor: Float,
    val maxEnergy: Float,
    val baseSpeed: Float,
    val turnRateDegPerSec: Float,
    val primaryWeapon: WeaponType,
    val secondaryWeapon: WeaponType,
    val specialWeapon: WeaponType,
    val accentColor: Color,
    val voicePitch: Float,
    val voiceRate: Float,
    val enTagline: String,
    val idTagline: String,
)

object AircraftCatalog {
    val specs: Map<AircraftId, AircraftSpec> = mapOf(
        AircraftId.GUNDAM_STRIKER to AircraftSpec(
            id = AircraftId.GUNDAM_STRIKER,
            drawableRes = R.drawable.aircraft_gundam,
            baseRotationOffsetDeg = 0f,
            maxHp = 130f,
            maxArmor = 80f,
            maxEnergy = 100f,
            baseSpeed = 430f,
            turnRateDegPerSec = 260f,
            primaryWeapon = WeaponType.LASER,
            secondaryWeapon = WeaponType.HOMING_MISSILE,
            specialWeapon = WeaponType.MEGA_LASER,
            accentColor = Color(0xFF00E5FF),
            voicePitch = 1.0f,
            voiceRate = 1.05f,
            enTagline = "Striker systems online!",
            idTagline = "Saya akan lawan!",
        ),
        AircraftId.ICE_PHANTOM to AircraftSpec(
            id = AircraftId.ICE_PHANTOM,
            drawableRes = R.drawable.aircraft_ice,
            baseRotationOffsetDeg = 0f,
            maxHp = 110f,
            maxArmor = 65f,
            maxEnergy = 120f,
            baseSpeed = 490f,
            turnRateDegPerSec = 290f,
            primaryWeapon = WeaponType.PLASMA_CANNON,
            secondaryWeapon = WeaponType.GUIDED_MISSILE,
            specialWeapon = WeaponType.EMP,
            accentColor = Color(0xFF80D8FF),
            voicePitch = 1.15f,
            voiceRate = 1.10f,
            enTagline = "Cryo stealth engaged!",
            idTagline = "Ayo, hadapi saya!",
        ),
        AircraftId.MBG_FLYING_CAFETERIA to AircraftSpec(
            id = AircraftId.MBG_FLYING_CAFETERIA,
            drawableRes = R.drawable.aircraft_mbg,
            baseRotationOffsetDeg = 0f,
            maxHp = 175f,
            maxArmor = 120f,
            maxEnergy = 110f,
            baseSpeed = 360f,
            turnRateDegPerSec = 210f,
            primaryWeapon = WeaponType.PLASMA_CANNON,
            secondaryWeapon = WeaponType.CLUSTER_MISSILE,
            specialWeapon = WeaponType.ORBITAL_STRIKE,
            accentColor = Color(0xFFFFD54F),
            voicePitch = 0.92f,
            voiceRate = 1.0f,
            enTagline = "Full nutrition firepower ready!",
            idTagline = "Saya belum menyerah!",
        ),
        AircraftId.PINK_CAT to AircraftSpec(
            id = AircraftId.PINK_CAT,
            drawableRes = R.drawable.aircraft_pink,
            baseRotationOffsetDeg = 0f,
            maxHp = 105f,
            maxArmor = 55f,
            maxEnergy = 115f,
            baseSpeed = 475f,
            turnRateDegPerSec = 340f,
            primaryWeapon = WeaponType.GATLING,
            secondaryWeapon = WeaponType.ROCKET,
            specialWeapon = WeaponType.LIGHTNING,
            accentColor = Color(0xFFFF80AB),
            voicePitch = 1.28f,
            voiceRate = 1.12f,
            enTagline = "Starlight agility ready!",
            idTagline = "Ayo, hadapi saya!",
        ),
        AircraftId.ROMULAN_NIGHTMARE to AircraftSpec(
            id = AircraftId.ROMULAN_NIGHTMARE,
            drawableRes = R.drawable.aircraft_romulan,
            // Romulan PNG nose faces bottom; rotate 180 deg so prow points along heading
            baseRotationOffsetDeg = 180f,
            maxHp = 145f,
            maxArmor = 95f,
            maxEnergy = 105f,
            baseSpeed = 445f,
            turnRateDegPerSec = 245f,
            primaryWeapon = WeaponType.PLASMA_CANNON,
            secondaryWeapon = WeaponType.HOMING_MISSILE,
            specialWeapon = WeaponType.BLACK_HOLE,
            accentColor = Color(0xFFFF2E54),
            voicePitch = 0.78f,
            voiceRate = 0.95f,
            enTagline = "Nightmare wings unleashed!",
            idTagline = "Saya akan lawan!",
        ),
        AircraftId.SKY_PIRATE to AircraftSpec(
            id = AircraftId.SKY_PIRATE,
            drawableRes = R.drawable.aircraft_sky_ship,
            baseRotationOffsetDeg = 0f,
            maxHp = 165f,
            maxArmor = 110f,
            maxEnergy = 100f,
            baseSpeed = 385f,
            turnRateDegPerSec = 215f,
            primaryWeapon = WeaponType.MACHINE_GUN,
            secondaryWeapon = WeaponType.CLUSTER_MISSILE,
            specialWeapon = WeaponType.NUCLEAR_MISSILE,
            accentColor = Color(0xFFFFAB40),
            voicePitch = 0.85f,
            voiceRate = 0.98f,
            enTagline = "Broadside cannons loaded!",
            idTagline = "Saya belum menyerah!",
        ),
    )

    fun get(id: AircraftId): AircraftSpec = specs[id] ?: specs.getValue(AircraftId.GUNDAM_STRIKER)
    fun byName(raw: String): AircraftSpec =
        get(AircraftId.entries.firstOrNull { it.name == raw } ?: AircraftId.GUNDAM_STRIKER)
}

data class AutoControlSettings(
    val autoAim: Boolean = false,
    val aimAssistPercent: Float = 75f,
    val autoRoam: Boolean = false,
    val autoEvade: Boolean = false,
    val autoShoot: Boolean = false,
    val shootIntensityPercent: Float = 85f,
)

data class ContinuousPlayConfig(
    val unlimitedTime: Boolean = true,
    val unlimitedScore: Boolean = true,
    val continuousSpawn: Boolean = true,
    val autoRespawn: Boolean = true,
    val infiniteWaves: Boolean = true,
    val endlessEnemy: Boolean = true,
    val bossSpawn: Boolean = true,
    val randomItemDrop: Boolean = true,
)

data class MatchSetupConfig(
    val mode: GameMode = GameMode.SURVIVAL,
    val arena: ArenaId = ArenaId.MOUNTAIN_WARFARE,
    val gameLevel: Int = 1,
    val playerAircraft: AircraftId = AircraftId.GUNDAM_STRIKER,
    val selectedSkinId: String = "DEFAULT",
    val weaponTier: Int = 1,
    val botCount: Int = 5,
    val botDifficulty: BotDifficulty = BotDifficulty.NORMAL,
    val maxPlayers: Int = 8,
    val durationMinutes: Int = 5,
    val respawnEnabled: Boolean = true,
    val itemsEnabled: Boolean = true,
    val continuousPlay: Boolean = false,
    val continuousConfig: ContinuousPlayConfig = ContinuousPlayConfig(),
    val isMultiplayer: Boolean = false,
    val isRoomHost: Boolean = true,
    val roomCode: String = "",
    val wsEndpoint: String = "",
    val preferredTeam: Int? = null,
)

data class FlightCommand(
    val moveX: Float = 0f,
    val moveY: Float = 0f,
    val aimX: Float = 0f,
    val aimY: Float = 0f,
    val hasAimInput: Boolean = false,
    val firePrimary: Boolean = false,
    val fireMissile: Boolean = false,
    val triggerBoost: Boolean = false,
    val triggerShield: Boolean = false,
    val triggerSpecial: Boolean = false,
    val triggerTransform: Boolean = false,
    val triggerBarrelRoll: Boolean = false,
    val overrideWeapon: WeaponType? = null,
)

data class PlaneEntity(
    val id: String,
    val callsign: String,
    val isHuman: Boolean,
    val isLocalPlayer: Boolean,
    val team: Int, // 0 = Solo/FFA, 1 = Blue, 2 = Red
    val aircraftId: AircraftId,
    val x: Float,
    val y: Float,
    val vx: Float = 0f,
    val vy: Float = 0f,
    val headingDeg: Float = 0f,
    val hp: Float,
    val maxHp: Float,
    val armor: Float,
    val maxArmor: Float,
    val energy: Float,
    val maxEnergy: Float,
    val ammo: Int = 999,
    val missiles: Int = 8,
    val maxMissiles: Int = 12,
    val shieldRemainingMs: Long = 0L,
    val boostRemainingMs: Long = 0L,
    val barrelRollRemainingMs: Long = 0L,
    val doubleDamageRemainingMs: Long = 0L,
    val tripleShotRemainingMs: Long = 0L,
    val rapidFireRemainingMs: Long = 0L,
    val tempInvincibleRemainingMs: Long = 0L,
    val droneRemainingMs: Long = 0L,
    val empStunRemainingMs: Long = 0L,
    val timeFreezeRemainingMs: Long = 0L,
    val transformForm: TransformForm = TransformForm.NONE,
    val transformRemainingMs: Long = 0L,
    val nampanSuperShotRemainingMs: Long = 0L,
    val badakTransformRemainingMs: Long = 0L,
    val divineRemainingMs: Long = 0L,
    val evilBossRemainingMs: Long = 0L,
    val savedPreBossHp: Float = 0f,
    val savedPreBossArmor: Float = 0f,
    val score: Long = 0L,
    val kills: Int = 0,
    val deaths: Int = 0,
    val killStreak: Int = 0,
    val respawnRemainingMs: Long = 0L,
    val alive: Boolean = true,
    val isBotBoss: Boolean = false,
    val skinId: String = "DEFAULT",
    val weaponTier: Int = 1,
    val primaryCooldownMs: Long = 0L,
    val missileCooldownMs: Long = 0L,
    val specialCooldownMs: Long = 0L,
    val storedRareWeapon: WeaponType? = null,
    val storedAnomaly: TransformForm? = null,
    val roamTargetX: Float = 1600f,
    val roamTargetY: Float = 1600f,
    val roamRetargetMs: Long = 0L,
    val lockedTargetId: String? = null,
) {
    val damageStage: DamageStage
        get() = when {
            !alive || hp <= 0f -> DamageStage.DESTROYED
            hp / maxHp < 0.25f -> DamageStage.CRITICAL
            hp / maxHp < 0.60f -> DamageStage.DAMAGED
            else -> DamageStage.HEALTHY
        }

    val isCosmicBoss: Boolean
        get() = evilBossRemainingMs > 0L

    val isDivineActive: Boolean
        get() = divineRemainingMs > 0L

    val isBadakTarget: Boolean
        get() = badakTransformRemainingMs > 0L

    val isNampanSuperActive: Boolean
        get() = nampanSuperShotRemainingMs > 0L

    val radius: Float
        get() {
            val base = 32f
            return when {
                isCosmicBoss -> base * TransformForm.COSMIC_BOSS.scaleMultiplier
                isBadakTarget -> base * 1.25f
                transformForm != TransformForm.NONE -> base * transformForm.scaleMultiplier
                isBotBoss -> base * 1.75f
                else -> base
            }
        }
}

data class ProjectileEntity(
    val id: Long,
    val ownerId: String,
    val ownerTeam: Int,
    val weaponType: WeaponType,
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val headingDeg: Float,
    val damage: Float,
    val radius: Float,
    val remainingLifeMs: Long,
    val targetId: String? = null,
    val colorArgb: Long,
    val splitOnExpire: Boolean = false,
)

data class HazardZoneEntity(
    val id: Long,
    val ownerId: String,
    val ownerTeam: Int,
    val type: WeaponType,
    val x: Float,
    val y: Float,
    val radius: Float,
    val remainingMs: Long,
    val totalMs: Long,
    val damagePerSecond: Float,
    val pullForce: Float = 0f,
)

data class ItemDropEntity(
    val id: Long,
    val type: ItemType,
    val x: Float,
    val y: Float,
    val pulsePhase: Float = 0f,
    val remainingLifeMs: Long = 28_000L,
)

data class ObstacleEntity(
    val id: Int,
    val x: Float,
    val y: Float,
    val radius: Float,
    val height: Float,
    val label: String,
)

data class ShockwaveEffect(
    var active: Boolean = false,
    var x: Float = 0f,
    var y: Float = 0f,
    var maxRadius: Float = 120f,
    var progress: Float = 0f,
    var durationSec: Float = 0.45f,
    var colorArgb: Long = 0xFFFFFFFFL,
    var strokeWidth: Float = 6f,
)

data class ArenaUiSnapshot(
    val mode: GameMode = GameMode.SURVIVAL,
    val arena: ArenaId = ArenaId.MOUNTAIN_WARFARE,
    val playerHp: Float = 100f,
    val playerMaxHp: Float = 100f,
    val playerArmor: Float = 50f,
    val playerMaxArmor: Float = 50f,
    val playerEnergy: Float = 100f,
    val playerMaxEnergy: Float = 100f,
    val ammo: Int = 999,
    val missiles: Int = 8,
    val maxMissiles: Int = 12,
    val missileCooldownRemainingMs: Long = 0L,
    val score: Long = 0L,
    val kills: Int = 0,
    val deaths: Int = 0,
    val gameLevel: Int = 1,
    val levelKillsProgress: Int = 0,
    val levelTargetKills: Int = 5,
    val playerTeam: Int = 0,
    val wave: Int = 1,
    val timeRemainingSec: Int = 300,
    val unlimitedTime: Boolean = false,
    val divineRemainingMs: Long = 0L,
    val evilRemainingMs: Long = 0L,
    val nampanRemainingMs: Long = 0L,
    val activeBossName: String? = null,
    val badakBotName: String? = null,
    val transformForm: TransformForm = TransformForm.NONE,
    val storedRareWeapon: WeaponType? = null,
    val storedAnomaly: TransformForm? = null,
    val lockedTargetCallsign: String? = null,
    val damageStage: DamageStage = DamageStage.HEALTHY,
    val boostActive: Boolean = false,
    val shieldActive: Boolean = false,
    val autoControls: AutoControlSettings = AutoControlSettings(),
    val killFeed: List<String> = emptyList(),
    val alertBanner: String? = null,
    val matchEnded: Boolean = false,
    val victory: Boolean = false,
    val isRespawning: Boolean = false,
    val respawnRemainingMs: Long = 0L,
    val wsConnectionState: String = "OFFLINE",
    val battleRoyaleRadius: Float = 1600f,
)
