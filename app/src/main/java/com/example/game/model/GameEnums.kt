package com.example.game.model

enum class ArenaId(
    val title: String,
    val subtitle: String,
    val worldWidth: Float = 3200f,
    val worldHeight: Float = 3200f,
) {
    MOUNTAIN_WARFARE("Mountain Warfare", "Alpine ridges, cliffs, rivers & forest valleys"),
    TROPICAL_ISLAND("Tropical Island", "Turquoise reefs, breaking surf, beaches & jungle"),
    NEON_MEGACITY("Neon Megacity", "Skyscraper canyons, highway bridges & industrial grid"),
    VOLCANIC_HELL("Volcanic Hell", "Caldera craters, molten magma rivers & ash smoke"),
    ARCTIC_STORM("Arctic Storm", "Glacial crevasses, icebergs & howling blizzard"),
    DESERT_WARZONE("Desert Warzone", "Barchan sand dunes, red canyons & dust storms"),
    GRAVITY_ANOMALY("Gravity Anomaly", "Fractured asteroids, warp portals & void distortion"),
}

enum class AircraftId(
    val displayName: String,
    val role: String,
    val unlockCost: Long,
) {
    GUNDAM_STRIKER("GUNDAM STRIKER", "Balanced Interceptor", 0L),
    ICE_PHANTOM("ICE PHANTOM", "High-Speed Stealth Cryo-Jet", 800L),
    MBG_FLYING_CAFETERIA("MBG FLYING CAFETERIA", "Armored Support Fortress", 1200L),
    PINK_CAT("PINK CAT", "Ultra-Agile Striker", 0L),
    ROMULAN_NIGHTMARE("ROMULAN NIGHTMARE", "Aggressive Predator", 1500L),
    SKY_PIRATE("SKY PIRATE", "Heavy Aerial Galleon", 1800L),
}

enum class WeaponType(
    val displayName: String,
    val baseDamage: Float,
    val cooldownMs: Long,
    val projectileSpeed: Float,
    val isMissile: Boolean = false,
    val isSpecial: Boolean = false,
) {
    MACHINE_GUN("Machine Gun", 11f, 95L, 1280f),
    LASER("Laser", 18f, 160L, 1750f),
    PLASMA_CANNON("Plasma Cannon", 28f, 260L, 1080f),
    GATLING("Gatling", 8f, 55L, 1340f),
    ROCKET("Rocket", 36f, 5000L, 860f, isMissile = true),
    GUIDED_MISSILE("Guided Missile", 46f, 5000L, 760f, isMissile = true),
    HOMING_MISSILE("Homing Missile", 54f, 5000L, 800f, isMissile = true),
    CLUSTER_MISSILE("Cluster Missile", 32f, 5000L, 720f, isMissile = true),
    EMP("EMP Pulse", 22f, 2400L, 0f, isSpecial = true),
    NUCLEAR_MISSILE("Nuclear Missile", 140f, 5000L, 620f, isMissile = true, isSpecial = true),
    MEGA_LASER("Mega Laser", 95f, 3200L, 0f, isSpecial = true),
    ORBITAL_STRIKE("Orbital Strike", 110f, 4200L, 0f, isSpecial = true),
    BLACK_HOLE("Black Hole", 65f, 4800L, 420f, isSpecial = true),
    LIGHTNING("Lightning Arc", 70f, 2200L, 0f, isSpecial = true),
    NAMPAN_MBG_CANNON("Nampan MBG Super", 88f, 75L, 1480f),
}

enum class ItemCategory { REGULAR, RARE, ANOMALY, DIVINE, EVIL }

enum class ItemType(
    val displayName: String,
    val category: ItemCategory,
) {
    // Regular (10)
    HEALTH_REPAIR("Health Repair", ItemCategory.REGULAR),
    ENERGY_SHIELD("Energy Shield", ItemCategory.REGULAR),
    SPEED_BOOST("Speed Boost", ItemCategory.REGULAR),
    DOUBLE_DAMAGE("Double Damage", ItemCategory.REGULAR),
    TRIPLE_SHOT("Triple Shot", ItemCategory.REGULAR),
    RAPID_FIRE("Rapid Fire", ItemCategory.REGULAR),
    MISSILE_REFILL("Missile Refill", ItemCategory.REGULAR),
    ARMOR_UPGRADE("Armor Upgrade", ItemCategory.REGULAR),
    DRONE_COMPANION("Drone Companion", ItemCategory.REGULAR),
    TEMP_INVINCIBILITY("Temp Invincibility", ItemCategory.REGULAR),

    // Rare (8)
    NUCLEAR_PICKUP("Nuclear Missile", ItemCategory.RARE),
    MEGA_LASER_PICKUP("Mega Laser", ItemCategory.RARE),
    BLACK_HOLE_PICKUP("Black Hole", ItemCategory.RARE),
    TIME_FREEZE("Time Freeze", ItemCategory.RARE),
    LIGHTNING_STORM("Lightning Storm", ItemCategory.RARE),
    METEOR_SHOWER("Meteor Shower", ItemCategory.RARE),
    PHANTOM_CLONE("Phantom Clone", ItemCategory.RARE),
    GRAVITY_BOMB("Gravity Bomb", ItemCategory.RARE),

    // Anomaly Transformations (9)
    TRANSFORM_MBG("MBG Transformation", ItemCategory.ANOMALY),
    TRANSFORM_BOAT("Boat Transformation", ItemCategory.ANOMALY),
    TRANSFORM_UFO("UFO Transformation", ItemCategory.ANOMALY),
    TRANSFORM_FLYING_FISH("Flying Fish", ItemCategory.ANOMALY),
    TRANSFORM_CAT("Cat Mode", ItemCategory.ANOMALY),
    TRANSFORM_GIANT("Giant Mode", ItemCategory.ANOMALY),
    TRANSFORM_MINI("Mini Mode", ItemCategory.ANOMALY),
    TRANSFORM_RUBBER("Rubber Plane", ItemCategory.ANOMALY),
    TRANSFORM_CHAOS("Chaos Mode", ItemCategory.ANOMALY),
    NAMPAN_MBG("Nampan MBG", ItemCategory.ANOMALY),

    // Legendary Human-Only Drops (2)
    DIVINE_DROP("DIVINE DROP", ItemCategory.DIVINE),
    EVIL_DROP("EVIL DROP", ItemCategory.EVIL),
}

enum class TransformForm(val label: String, val scaleMultiplier: Float) {
    NONE("Normal", 1.0f),
    MBG_FORM("MBG Fortress", 1.25f),
    BOAT_FORM("Sky Galleon Boat", 1.2f),
    UFO_FORM("Quantum UFO", 1.05f),
    FLYING_FISH_FORM("Aero Fish", 0.9f),
    CAT_FORM("Hyper Cat", 0.95f),
    GIANT_FORM("Colossus Giant", 1.65f),
    MINI_FORM("Micro Drone", 0.62f),
    RUBBER_FORM("Rubber Elastic", 1.05f),
    CHAOS_FORM("Chaos Overdrive", 1.15f),
    COSMIC_BOSS("COSMIC BOSS", 1.85f),
}

enum class DamageStage {
    HEALTHY,
    DAMAGED,
    CRITICAL,
    DESTROYED,
}

enum class BotDifficulty(
    val label: String,
    val reactionRate: Float,
    val aimAccuracy: Float,
    val evadeSkill: Float,
    val fireAggression: Float,
) {
    BEGINNER("Beginner", 0.35f, 0.35f, 0.25f, 0.40f),
    NORMAL("Normal", 0.55f, 0.58f, 0.48f, 0.60f),
    ADVANCED("Advanced", 0.75f, 0.76f, 0.68f, 0.78f),
    ELITE("Elite", 0.90f, 0.88f, 0.84f, 0.90f),
    NIGHTMARE("Nightmare", 1.00f, 0.96f, 0.94f, 0.98f),
}

enum class GameMode(
    val title: String,
    val isMultiplayer: Boolean,
    val isTeamBased: Boolean = false,
) {
    // Single Player
    FREE_FLIGHT("Free Flight", false),
    TRAINING("Training", false),
    SURVIVAL("Survival", false),
    BOSS_BATTLE("Boss Battle", false),
    CAMPAIGN("Campaign", false),

    // Multiplayer
    DEATHMATCH("Deathmatch", true),
    TEAM_BATTLE("Team Battle", true, isTeamBased = true),
    COOP_SURVIVAL("Cooperative Survival", true, isTeamBased = true),
    BOSS_RAID("Boss Raid", true, isTeamBased = true),
    CAPTURE_THE_CORE("Capture the Core", true, isTeamBased = true),
    BATTLE_ROYALE("Battle Royale", true),
    CONTINUOUS_PLAY("Continuous Play", true),
}

enum class GraphicsQuality(
    val label: String,
    val terrainTexSize: Int,
    val maxParticles: Int,
    val enableBloom: Boolean,
    val enableFog: Boolean,
) {
    LOW("LOW", 512, 160, false, false),
    MEDIUM("MEDIUM", 768, 300, true, false),
    HIGH("HIGH", 1024, 450, true, true),
    ULTRA("ULTRA", 1408, 650, true, true),
}

enum class GameLevel(
    val levelNumber: Int,
    val title: String,
    val recommendedArena: ArenaId,
    val defaultBots: Int,
    val statMultiplier: Float,
    val targetKills: Int,
    val hasBoss: Boolean,
) {
    LEVEL_1(1, "Lvl 1: Recon Skirmish", ArenaId.MOUNTAIN_WARFARE, 4, 0.85f, 5, false),
    LEVEL_2(2, "Lvl 2: Alpine Ambush", ArenaId.MOUNTAIN_WARFARE, 6, 0.95f, 7, false),
    LEVEL_3(3, "Lvl 3: Coastal Raid", ArenaId.TROPICAL_ISLAND, 8, 1.05f, 9, true),
    LEVEL_4(4, "Lvl 4: Neon Lockdown", ArenaId.NEON_MEGACITY, 10, 1.15f, 11, false),
    LEVEL_5(5, "Lvl 5: Magma Gauntlet", ArenaId.VOLCANIC_HELL, 12, 1.25f, 13, true),
    LEVEL_6(6, "Lvl 6: Blizzard Storm", ArenaId.ARCTIC_STORM, 14, 1.36f, 15, false),
    LEVEL_7(7, "Lvl 7: Sandstorm Siege", ArenaId.DESERT_WARZONE, 16, 1.48f, 17, true),
    LEVEL_8(8, "Lvl 8: Void Anomaly", ArenaId.GRAVITY_ANOMALY, 17, 1.60f, 19, false),
    LEVEL_9(9, "Lvl 9: Omega Armada", ArenaId.NEON_MEGACITY, 19, 1.74f, 22, true),
    LEVEL_10(10, "Lvl 10: Final Overlord", ArenaId.GRAVITY_ANOMALY, 20, 1.90f, 25, true);

    companion object {
        fun forNumber(num: Int): GameLevel =
            entries.firstOrNull { it.levelNumber == num } ?: LEVEL_1
    }
}
