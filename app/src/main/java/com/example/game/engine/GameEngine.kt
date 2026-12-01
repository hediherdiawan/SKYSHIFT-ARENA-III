package com.example.game.engine

import com.example.game.audio.SfxType
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId
import com.example.game.model.ArenaUiSnapshot
import com.example.game.model.AutoControlSettings
import com.example.game.model.BotDifficulty
import com.example.game.model.DamageStage
import com.example.game.model.FlightCommand
import com.example.game.model.GameLevel
import com.example.game.model.GameMode
import com.example.game.model.HazardZoneEntity
import com.example.game.model.ItemCategory
import com.example.game.model.ItemDropEntity
import com.example.game.model.ItemType
import com.example.game.model.MatchSetupConfig
import com.example.game.model.ObstacleEntity
import com.example.game.model.PlaneEntity
import com.example.game.model.ProjectileEntity
import com.example.game.model.TransformForm
import com.example.game.model.WeaponType
import com.example.game.net.RemotePilotState
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

interface EngineEventListener {
    fun onSfx(sfx: SfxType)
    fun onKillStreak(streak: Int)
    fun onTargetLocked()
    fun onMissileIncoming()
    fun onCriticalDamage()
    fun onDivineActivated()
    fun onEvilBossSpawned()
    fun onBattleCry(aircraftId: AircraftId)
    fun onPickupItem(itemId: Long, itemType: ItemType)
    fun onDamageDealt(attackerId: String, targetId: String, damage: Float, weapon: WeaponType)
    fun onWeaponFired(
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
    ) {}
    fun onItemSpawned(item: ItemDropEntity) {}
    fun onPlayerDied(deathCount: Int) {}
}

/**
 * Deterministic 60Hz 2D Top-Down Air Combat Simulation Engine.
 * Supports all 6 aircraft, 7 arenas, 15 weapons, regular/rare/anomaly drops,
 * magnetic Nampan MBG drop, exact 3,000ms human-only DIVINE & EVIL events,
 * 4 Auto Control priorities, 5 Bot AI tiers, Continuous Play, and overflow-safe scoring.
 */
class GameEngine(
    val config: MatchSetupConfig,
    val obstacles: List<ObstacleEntity>,
    val particlePool: ParticlePool,
    private val listener: EngineEventListener? = null,
) {
    companion object {
        const val DIVINE_DURATION_MS = 3_000L
        const val EVIL_DURATION_MS = 3_000L
        const val NAMPAN_MBG_DURATION_MS = 2_000L
        const val BADAK_DURATION_MS = 2_000L
        const val NAMPAN_MAGNET_RANGE = 540f
        const val MISSILE_COOLDOWN_MS = 5_000L
        const val MAX_BOT_COUNT = 20
        private const val MAX_SAFE_SCORE = Long.MAX_VALUE / 4L
    }

    val worldW = config.arena.worldWidth
    val worldH = config.arena.worldHeight

    var planes = mutableListOf<PlaneEntity>()
    val projectiles = mutableListOf<ProjectileEntity>()
    val hazards = mutableListOf<HazardZoneEntity>()
    val items = mutableListOf<ItemDropEntity>()
    val killFeed = ArrayDeque<String>(6)

    var autoControls = AutoControlSettings()
    var cameraX: Float = worldW * 0.5f
    var cameraY: Float = worldH * 0.5f
    var cameraShake: Float = 0f
    var battleRoyaleRadius: Float = worldW * 0.48f

    var elapsedMatchMs: Long = 0L
    var waveNumber: Int = 1
    var currentGameLevel: Int = config.gameLevel.coerceIn(1, 10)
    var levelKillsProgress: Int = 0
    var timeFreezeGlobalMs: Long = 0L
    var alertBanner: String? = null
    private var alertBannerMs: Long = 0L
    var matchEnded: Boolean = false
    var victory: Boolean = false
    var survivedBossEvent: Boolean = false

    private var nextEntityId: Long = 100L
    private var itemSpawnCooldownMs: Long = 2200L
    private var waveSpawnCooldownMs: Long = 8000L
    private var simTimeSec: Float = 0f
    private var lastCriticalAnnounced = false
    private var lastLockedTargetId: String? = null

    init {
        spawnInitialEntities()
    }

    private fun spawnInitialEntities() {
        val playerSpec = AircraftCatalog.get(config.playerAircraft)
        val tierBonus = 1f + (config.weaponTier - 1) * 0.08f
        val defaultTeam = if (config.mode.isTeamBased) 1 else 0
        val playerTeam = config.preferredTeam?.coerceIn(0, 4) ?: defaultTeam
        planes.add(
            PlaneEntity(
                id = "local_player",
                callsign = "YOU",
                isHuman = true,
                isLocalPlayer = true,
                team = playerTeam,
                aircraftId = config.playerAircraft,
                x = worldW * 0.5f,
                y = worldH * 0.5f,
                headingDeg = -90f,
                hp = playerSpec.maxHp * tierBonus,
                maxHp = playerSpec.maxHp * tierBonus,
                armor = playerSpec.maxArmor * tierBonus,
                maxArmor = playerSpec.maxArmor * tierBonus,
                energy = playerSpec.maxEnergy,
                maxEnergy = playerSpec.maxEnergy,
                skinId = config.selectedSkinId,
                weaponTier = config.weaponTier,
            )
        )

        val shouldSpawnLocalBots = !config.isMultiplayer || config.isRoomHost
        val clampedConfigBots = config.botCount.coerceIn(0, MAX_BOT_COUNT)
        val effectiveBots = when {
            !shouldSpawnLocalBots -> 0
            config.mode == GameMode.FREE_FLIGHT -> 0
            config.mode == GameMode.BOSS_BATTLE || config.mode == GameMode.BOSS_RAID -> clampedConfigBots.coerceAtLeast(1)
            else -> clampedConfigBots
        }

        val levelSpec = GameLevel.forNumber(currentGameLevel)
        val levelMult = levelSpec.statMultiplier
        val botNames = listOf(
            "Viper-AI", "Kestrel", "Ghost-7", "Ronin", "Valkyrie",
            "Spectre", "Garuda", "Raptor", "Titan", "Nova",
            "Cobalt", "Apex", "Falcon-X", "Tempest", "Mirage",
            "Banshee", "Phoenix", "Striker", "Zephyr", "Hornet",
        )
        val aircraftChoices = AircraftId.entries
        for (i in 0 until effectiveBots) {
            val isBossBot = ((config.mode == GameMode.BOSS_BATTLE || config.mode == GameMode.BOSS_RAID) && i == 0) ||
                (levelSpec.hasBoss && i == 0 && config.mode == GameMode.CAMPAIGN)
            val aId = if (isBossBot) AircraftId.ROMULAN_NIGHTMARE else aircraftChoices[i % aircraftChoices.size]
            val spec = AircraftCatalog.get(aId)
            val ang = (i.toFloat() / effectiveBots.coerceAtLeast(1)) * 6.28318f
            val spawnR = 640f + (i % 4) * 230f
            val sx = (worldW * 0.5f + cos(ang) * spawnR).coerceIn(240f, worldW - 240f)
            val sy = (worldH * 0.5f + sin(ang) * spawnR).coerceIn(240f, worldH - 240f)
            val team = when {
                config.mode == GameMode.COOP_SURVIVAL || config.mode == GameMode.BOSS_RAID -> 2
                config.mode.isTeamBased -> if (i % 2 == 0) 2 else 1
                else -> 0
            }
            val bossMult = (if (isBossBot) 3.0f else 1f) * levelMult
            planes.add(
                PlaneEntity(
                    id = "bot_$i",
                    callsign = if (isBossBot) "OMEGA BOSS L$currentGameLevel" else botNames[i % botNames.size],
                    isHuman = false,
                    isLocalPlayer = false,
                    team = team,
                    aircraftId = aId,
                    x = sx,
                    y = sy,
                    headingDeg = Random.nextFloat() * 360f,
                    hp = spec.maxHp * bossMult,
                    maxHp = spec.maxHp * bossMult,
                    armor = spec.maxArmor * bossMult,
                    maxArmor = spec.maxArmor * bossMult,
                    energy = spec.maxEnergy,
                    maxEnergy = spec.maxEnergy,
                    isBotBoss = isBossBot,
                    roamTargetX = Random.nextFloat() * (worldW - 600f) + 300f,
                    roamTargetY = Random.nextFloat() * (worldH - 600f) + 300f,
                )
            )
        }

        if (config.itemsEnabled && shouldSpawnLocalBots) {
            repeat(8) { spawnRandomItem(allowRareAndSpecial = false) }
        }
        pushAlert(levelSpec.title.uppercase())
        listener?.onBattleCry(config.playerAircraft)
    }

    fun step(
        dtMs: Long,
        manualInput: FlightCommand,
        remotePilots: Map<String, RemotePilotState> = emptyMap(),
        remoteBots: Map<String, RemotePilotState> = emptyMap(),
    ) {
        if (matchEnded) return
        val clampedDtMs = dtMs.coerceIn(1L, 50L)
        val dtSec = clampedDtMs / 1000f
        simTimeSec += dtSec
        elapsedMatchMs += clampedDtMs

        if (alertBannerMs > 0L) {
            alertBannerMs = (alertBannerMs - clampedDtMs).coerceAtLeast(0L)
            if (alertBannerMs == 0L) alertBanner = null
        }
        if (timeFreezeGlobalMs > 0L) {
            timeFreezeGlobalMs = (timeFreezeGlobalMs - clampedDtMs).coerceAtLeast(0L)
        }
        cameraShake = (cameraShake - dtSec * 38f).coerceAtLeast(0f)

        mergeRemotePilots(remotePilots, remoteBots)

        // Battle Royale zone contraction
        if (config.mode == GameMode.BATTLE_ROYALE) {
            battleRoyaleRadius = (battleRoyaleRadius - dtSec * 8f).coerceAtLeast(420f)
        }

        // Check active Cosmic Boss (human with evilBossRemainingMs > 0) and Badak-transformed BOT
        val activeCosmicBoss = planes.firstOrNull { it.alive && it.isCosmicBoss }
        val activeBadakBot = planes.firstOrNull { !it.isHuman && it.alive && it.isBadakTarget }

        // 1. Update planes
        val updatedPlanes = ArrayList<PlaneEntity>(planes.size)
        for (i in planes.indices) {
            var p = planes[i]
            if (p.id.startsWith("remote_") || (config.isMultiplayer && !config.isRoomHost && !p.isLocalPlayer)) {
                updatedPlanes.add(p)
                continue
            }
            if (!p.alive) {
                p = handleRespawnTick(p, clampedDtMs)
                updatedPlanes.add(p)
                continue
            }

            p = tickPlaneTimers(p, clampedDtMs)

            // Time freeze slows enemy bots
            val freezeScale = if (timeFreezeGlobalMs > 0L && !p.isLocalPlayer) 0.18f else 1f
            val cmd = when {
                p.isLocalPlayer -> AutoControlBrain.resolvePlayerCommand(
                    player = p,
                    manual = manualInput,
                    auto = autoControls,
                    planes = planes,
                    projectiles = projectiles,
                    items = items,
                    obstacles = obstacles,
                    worldW = worldW,
                    worldH = worldH,
                    cosmicBoss = activeCosmicBoss,
                    timeSec = simTimeSec,
                )
                !p.isHuman -> AutoControlBrain.resolveBotCommand(
                    bot = p,
                    difficulty = config.botDifficulty,
                    planes = planes,
                    projectiles = projectiles,
                    items = items,
                    obstacles = obstacles,
                    worldW = worldW,
                    worldH = worldH,
                    cosmicBoss = activeCosmicBoss,
                    timeSec = simTimeSec,
                    badakBot = activeBadakBot,
                )
                else -> FlightCommand()
            }

            p = applyFlightPhysics(p, cmd, dtSec * freezeScale, clampedDtMs)
            p = handleWeaponExecution(p, cmd, activeCosmicBoss, activeBadakBot)

            if (p.isLocalPlayer) {
                val target = AutoControlBrain.selectPriorityTarget(p, planes, activeCosmicBoss, activeBadakBot)
                p = p.copy(lockedTargetId = target?.id)
                if (target != null && target.id != lastLockedTargetId) {
                    lastLockedTargetId = target.id
                    if (autoControls.autoAim) listener?.onTargetLocked()
                } else if (target == null) {
                    lastLockedTargetId = null
                }
                if (p.damageStage == DamageStage.CRITICAL && !lastCriticalAnnounced) {
                    lastCriticalAnnounced = true
                    listener?.onCriticalDamage()
                    listener?.onSfx(SfxType.DAMAGE)
                } else if (p.damageStage != DamageStage.CRITICAL) {
                    lastCriticalAnnounced = false
                }
            }

            updatedPlanes.add(p)
        }
        planes = updatedPlanes

        // 2. Update projectiles & collisions
        updateProjectiles(clampedDtMs, dtSec)

        // 3. Update hazard zones (Black Hole, Orbital Strike, EMP, Lightning, Meteor)
        updateHazards(clampedDtMs, dtSec)

        // 4. Update item pickups (STRICT: Bots CANNOT pick up DIVINE_DROP or EVIL_DROP)
        updateItemDrops(clampedDtMs)

        // 5. Continuous Play / Waves / Item Spawner
        updateSpawners(clampedDtMs)

        // 6. Update particles
        particlePool.update(dtSec)

        // 7. Camera follow local player smoothly
        val local = planes.firstOrNull { it.isLocalPlayer }
        if (local != null) {
            cameraX += (local.x - cameraX) * (dtSec * 8f).coerceAtMost(1f)
            cameraY += (local.y - cameraY) * (dtSec * 8f).coerceAtMost(1f)
        }

        // 8. Check end conditions (ignored if Unlimited Time in Continuous Play)
        val unlimitedTime = config.mode == GameMode.FREE_FLIGHT ||
            (config.continuousPlay && config.continuousConfig.unlimitedTime)
        if (!unlimitedTime && elapsedMatchMs >= config.durationMinutes * 60_000L) {
            finishMatch()
        }
    }

    private fun mergeRemotePilots(
        remotePilots: Map<String, RemotePilotState>,
        remoteBots: Map<String, RemotePilotState>,
    ) {
        if (remotePilots.isEmpty() && remoteBots.isEmpty()) return
        val existingIds = planes.associateBy { it.id }.toMutableMap()
        for ((uid, remote) in remotePilots) {
            val id = "remote_$uid"
            val aId = AircraftId.entries.firstOrNull { it.name == remote.aircraftId } ?: AircraftId.GUNDAM_STRIKER
            val form = TransformForm.entries.firstOrNull { it.name == remote.transformForm } ?: TransformForm.NONE
            existingIds[id] = PlaneEntity(
                id = id,
                callsign = remote.callsign,
                isHuman = true,
                isLocalPlayer = false,
                team = remote.team,
                aircraftId = aId,
                x = remote.x,
                y = remote.y,
                vx = remote.vx,
                vy = remote.vy,
                headingDeg = remote.headingDeg,
                hp = remote.hp,
                maxHp = remote.maxHp,
                armor = remote.armor,
                maxArmor = 100f,
                energy = 100f,
                maxEnergy = 100f,
                score = remote.score,
                kills = remote.kills,
                alive = remote.alive,
                shieldRemainingMs = if (remote.shieldActive) 500L else 0L,
                boostRemainingMs = if (remote.boostActive) 300L else 0L,
                nampanSuperShotRemainingMs = remote.nampanSuperShotRemainingMs,
                divineRemainingMs = remote.divineRemainingMs,
                evilBossRemainingMs = remote.evilBossRemainingMs,
                transformForm = form,
            )
        }
        if (config.isMultiplayer && !config.isRoomHost) {
            // Non-host mirrors authoritative bots directly from server snapshot (removes any evicted bots)
            val botKeysToRemove = existingIds.keys.filter { !existingIds.getValue(it).isHuman && it !in remoteBots.keys }
            botKeysToRemove.forEach { existingIds.remove(it) }
            for ((botId, remoteBot) in remoteBots) {
                val aId = AircraftId.entries.firstOrNull { it.name == remoteBot.aircraftId } ?: AircraftId.ROMULAN_NIGHTMARE
                val form = TransformForm.entries.firstOrNull { it.name == remoteBot.transformForm } ?: TransformForm.NONE
                existingIds[botId] = PlaneEntity(
                    id = botId,
                    callsign = remoteBot.callsign,
                    isHuman = false,
                    isLocalPlayer = false,
                    team = remoteBot.team,
                    aircraftId = aId,
                    x = remoteBot.x,
                    y = remoteBot.y,
                    vx = remoteBot.vx,
                    vy = remoteBot.vy,
                    headingDeg = remoteBot.headingDeg,
                    hp = remoteBot.hp,
                    maxHp = remoteBot.maxHp,
                    armor = remoteBot.armor,
                    maxArmor = 100f,
                    energy = 100f,
                    maxEnergy = 100f,
                    score = remoteBot.score,
                    kills = remoteBot.kills,
                    alive = remoteBot.alive,
                    isBotBoss = remoteBot.isBotBoss,
                    badakTransformRemainingMs = remoteBot.badakTransformRemainingMs,
                    transformForm = form,
                )
            }
        }
        planes = existingIds.values.toMutableList()
        if (config.isMultiplayer && config.isRoomHost) {
            // Enforce LAN/Room maxPlayers by evicting a random BOT whenever humans + bots exceed room cap
            val maxCap = config.maxPlayers.coerceAtLeast(2)
            while (planes.size > maxCap) {
                val evicted = evictRandomBot() ?: break
                if (evicted.isBlank()) break
            }
        }
    }

    private fun tickPlaneTimers(p: PlaneEntity, dtMs: Long): PlaneEntity {
        val nextDivine = (p.divineRemainingMs - dtMs).coerceAtLeast(0L)
        val prevEvil = p.evilBossRemainingMs
        val nextEvil = (prevEvil - dtMs).coerceAtLeast(0L)

        var nextHp = p.hp
        var nextArmor = p.armor
        var nextMaxHp = p.maxHp
        var nextMaxArmor = p.maxArmor

        // Cleanly revert Cosmic Boss stats after exact 3,000ms expiration
        if (prevEvil > 0L && nextEvil == 0L) {
            val spec = AircraftCatalog.get(p.aircraftId)
            val tierBonus = 1f + (p.weaponTier - 1) * 0.08f
            nextMaxHp = spec.maxHp * tierBonus
            nextMaxArmor = spec.maxArmor * tierBonus
            nextHp = p.savedPreBossHp.coerceIn(1f, nextMaxHp)
            nextArmor = p.savedPreBossArmor.coerceIn(0f, nextMaxArmor)
            if (p.isLocalPlayer) {
                survivedBossEvent = true
                pushAlert("COSMIC BOSS FORM ENDED")
            }
        }

        val nextTransformMs = (p.transformRemainingMs - dtMs).coerceAtLeast(0L)
        val nextForm = if (nextTransformMs == 0L) TransformForm.NONE else p.transformForm

        // Passive energy regen
        val energyRegen = (dtMs / 1000f) * (if (p.isDivineActive) 40f else 14f)
        val nextEnergy = (p.energy + energyRegen).coerceAtMost(p.maxEnergy)

        // Update roam waypoint timer for bots / auto-roam
        var roamX = p.roamTargetX
        var roamY = p.roamTargetY
        var roamMs = (p.roamRetargetMs - dtMs).coerceAtLeast(0L)
        if (roamMs == 0L || hypot(roamX - p.x, roamY - p.y) < 120f) {
            roamX = Random.nextFloat() * (worldW - 500f) + 250f
            roamY = Random.nextFloat() * (worldH - 500f) + 250f
            roamMs = 4500L
        }

        return p.copy(
            hp = nextHp,
            maxHp = nextMaxHp,
            armor = nextArmor,
            maxArmor = nextMaxArmor,
            energy = nextEnergy,
            shieldRemainingMs = (p.shieldRemainingMs - dtMs).coerceAtLeast(0L),
            boostRemainingMs = (p.boostRemainingMs - dtMs).coerceAtLeast(0L),
            barrelRollRemainingMs = (p.barrelRollRemainingMs - dtMs).coerceAtLeast(0L),
            doubleDamageRemainingMs = (p.doubleDamageRemainingMs - dtMs).coerceAtLeast(0L),
            tripleShotRemainingMs = (p.tripleShotRemainingMs - dtMs).coerceAtLeast(0L),
            rapidFireRemainingMs = (p.rapidFireRemainingMs - dtMs).coerceAtLeast(0L),
            tempInvincibleRemainingMs = (p.tempInvincibleRemainingMs - dtMs).coerceAtLeast(0L),
            droneRemainingMs = (p.droneRemainingMs - dtMs).coerceAtLeast(0L),
            empStunRemainingMs = (p.empStunRemainingMs - dtMs).coerceAtLeast(0L),
            transformRemainingMs = nextTransformMs,
            transformForm = nextForm,
            nampanSuperShotRemainingMs = (p.nampanSuperShotRemainingMs - dtMs).coerceAtLeast(0L),
            badakTransformRemainingMs = (p.badakTransformRemainingMs - dtMs).coerceAtLeast(0L),
            divineRemainingMs = nextDivine,
            evilBossRemainingMs = nextEvil,
            primaryCooldownMs = (p.primaryCooldownMs - dtMs).coerceAtLeast(0L),
            missileCooldownMs = (p.missileCooldownMs - dtMs).coerceAtLeast(0L),
            specialCooldownMs = (p.specialCooldownMs - dtMs).coerceAtLeast(0L),
            roamTargetX = roamX,
            roamTargetY = roamY,
            roamRetargetMs = roamMs,
        )
    }

    private fun applyFlightPhysics(
        p: PlaneEntity,
        cmd: FlightCommand,
        dtSec: Float,
        dtMs: Long,
    ): PlaneEntity {
        val spec = AircraftCatalog.get(p.aircraftId)
        var boostMs = p.boostRemainingMs
        var rollMs = p.barrelRollRemainingMs
        var shieldMs = p.shieldRemainingMs
        var energy = p.energy
        var transformForm = p.transformForm
        var transformMs = p.transformRemainingMs
        var storedAnomaly = p.storedAnomaly

        if (cmd.triggerBoost && energy >= 12f && boostMs <= 0L) {
            boostMs = 650L
            energy = (energy - 16f).coerceAtLeast(0f)
            if (p.isLocalPlayer) listener?.onSfx(SfxType.ENGINE_BOOST)
        }
        if (cmd.triggerBarrelRoll && energy >= 15f && rollMs <= 0L) {
            rollMs = 450L
            energy = (energy - 18f).coerceAtLeast(0f)
            if (p.isLocalPlayer) listener?.onSfx(SfxType.ENGINE_BOOST)
        }
        if (cmd.triggerShield && energy >= 25f && shieldMs <= 0L) {
            shieldMs = 2600L
            energy = (energy - 28f).coerceAtLeast(0f)
        }
        if (cmd.triggerTransform && storedAnomaly != null) {
            transformForm = storedAnomaly
            transformMs = 9000L
            storedAnomaly = null
            if (p.isLocalPlayer) {
                listener?.onSfx(SfxType.TRANSFORM)
                pushAlert("TRANSFORM: ${transformForm.label.uppercase()}!")
            }
        }

        val stunMult = if (p.empStunRemainingMs > 0L) 0.35f else 1f
        val speedMult = when {
            p.isDivineActive -> 1.85f
            p.isCosmicBoss -> 1.25f
            transformForm == TransformForm.MINI_FORM -> 1.35f
            transformForm == TransformForm.GIANT_FORM -> 0.80f
            boostMs > 0L -> 1.65f
            else -> 1f
        }
        val maxSpeed = spec.baseSpeed * speedMult * stunMult

        // 360-degree movement
        val mag = hypot(cmd.moveX, cmd.moveY).coerceAtMost(1f)
        var targetVx = p.vx * (1f - 3.2f * dtSec)
        var targetVy = p.vy * (1f - 3.2f * dtSec)
        if (mag > 0.05f) {
            val nx = cmd.moveX / mag
            val ny = cmd.moveY / mag
            targetVx = nx * maxSpeed * mag
            targetVy = ny * maxSpeed * mag
        }

        // Critical damage instability wobble
        if (p.damageStage == DamageStage.CRITICAL) {
            targetVx += sin(simTimeSec * 14f + p.id.hashCode()) * 42f
            targetVy += cos(simTimeSec * 11f + p.id.hashCode()) * 42f
        }

        // Black hole pull force
        for (hz in hazards) {
            if (hz.pullForce > 0f) {
                val dx = hz.x - p.x
                val dy = hz.y - p.y
                val dist = hypot(dx, dy).coerceAtLeast(25f)
                if (dist < hz.radius * 1.8f) {
                    targetVx += (dx / dist) * hz.pullForce * dtSec
                    targetVy += (dy / dist) * hz.pullForce * dtSec
                }
            }
        }

        var nx = (p.x + targetVx * dtSec).coerceIn(80f, worldW - 80f)
        var ny = (p.y + targetVy * dtSec).coerceIn(80f, worldH - 80f)

        // Obstacle collision resolution (Rubber Plane bounces strongly!)
        for (obs in obstacles) {
            val dx = nx - obs.x
            val dy = ny - obs.y
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val minDist = obs.radius + p.radius
            if (dist < minDist) {
                val pushX = dx / dist
                val pushY = dy / dist
                nx = obs.x + pushX * (minDist + 2f)
                ny = obs.y + pushY * (minDist + 2f)
                if (transformForm == TransformForm.RUBBER_FORM) {
                    targetVx = pushX * maxSpeed * 1.3f
                    targetVy = pushY * maxSpeed * 1.3f
                }
            }
        }

        // Heading calculation (right joystick aim takes priority; else movement direction)
        var desiredHeading = p.headingDeg
        if (cmd.hasAimInput && hypot(cmd.aimX, cmd.aimY) > 0.1f) {
            desiredHeading = Math.toDegrees(atan2(cmd.aimY.toDouble(), cmd.aimX.toDouble())).toFloat()
        } else if (mag > 0.12f) {
            desiredHeading = Math.toDegrees(atan2(cmd.moveY.toDouble(), cmd.moveX.toDouble())).toFloat()
        }
        val heading = rotateTowards(p.headingDeg, desiredHeading, spec.turnRateDegPerSec * 2.4f * dtSec)

        // Engine thruster & damage smoke particles
        emitFlightParticles(p, nx, ny, heading, boostMs > 0L)

        // Battle Royale boundary hazard damage
        var hpAfterZone = p.hp
        if (config.mode == GameMode.BATTLE_ROYALE) {
            val dCenter = hypot(nx - worldW * 0.5f, ny - worldH * 0.5f)
            if (dCenter > battleRoyaleRadius && !p.isDivineActive) {
                hpAfterZone = (hpAfterZone - 12f * dtSec).coerceAtLeast(0f)
            }
        }

        return p.copy(
            x = nx,
            y = ny,
            vx = targetVx,
            vy = targetVy,
            headingDeg = heading,
            hp = hpAfterZone,
            energy = energy,
            boostRemainingMs = boostMs,
            barrelRollRemainingMs = rollMs,
            shieldRemainingMs = shieldMs,
            transformForm = transformForm,
            transformRemainingMs = transformMs,
            storedAnomaly = storedAnomaly,
        )
    }

    private fun handleWeaponExecution(
        p: PlaneEntity,
        cmd: FlightCommand,
        cosmicBoss: PlaneEntity?,
        badakBot: PlaneEntity? = null,
    ): PlaneEntity {
        // STRICT AUTO EVADE RULE: When Auto Evade is ON for local player (and Divine is not active),
        // ALL attacking is disabled!
        if (p.isLocalPlayer && autoControls.autoEvade && !p.isDivineActive) {
            return p
        }

        val spec = AircraftCatalog.get(p.aircraftId)
        var primaryCd = p.primaryCooldownMs
        var missileCd = p.missileCooldownMs
        var specialCd = p.specialCooldownMs
        var missiles = p.missiles
        var storedRare = p.storedRareWeapon

        val rad = Math.toRadians(p.headingDeg.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val dmgMult = (if (p.doubleDamageRemainingMs > 0L) 2f else 1f) *
            (if (p.isDivineActive) 1.75f else 1f) *
            (if (p.isCosmicBoss) 2.2f else 1f) *
            (1f + (p.weaponTier - 1) * 0.08f)

        val rapidMult = if (p.rapidFireRemainingMs > 0L || p.isDivineActive || p.transformForm == TransformForm.CHAOS_FORM) 0.52f else 1f

        // Primary Fire (with 2-second Human Nampan MBG Super-Tray Override!)
        val hasNampanSuper = p.isHuman && p.nampanSuperShotRemainingMs > 0L
        if ((cmd.firePrimary || hasNampanSuper) && primaryCd <= 0L) {
            val weapon = when {
                hasNampanSuper -> WeaponType.NAMPAN_MBG_CANNON
                cmd.overrideWeapon != null -> cmd.overrideWeapon
                else -> when (p.transformForm) {
                    TransformForm.MBG_FORM -> WeaponType.PLASMA_CANNON
                    TransformForm.BOAT_FORM -> WeaponType.ROCKET
                    TransformForm.UFO_FORM -> WeaponType.LASER
                    TransformForm.CAT_FORM -> WeaponType.GATLING
                    else -> spec.primaryWeapon
                }
            }
            primaryCd = if (hasNampanSuper) 75L else (weapon.cooldownMs * rapidMult).toLong().coerceAtLeast(38L)

            val spreadAngles = when {
                hasNampanSuper -> listOf(-14f, 0f, 14f)
                p.tripleShotRemainingMs > 0L || p.isCosmicBoss || p.isDivineActive -> listOf(-11f, 0f, 11f)
                else -> listOf(0f)
            }

            for (offsetDeg in spreadAngles) {
                val shotDeg = p.headingDeg + offsetDeg
                val sRad = Math.toRadians(shotDeg.toDouble())
                val sx = cos(sRad).toFloat()
                val sy = sin(sRad).toFloat()
                val color = when (weapon) {
                    WeaponType.NAMPAN_MBG_CANNON -> 0xFFFFD54FL
                    WeaponType.LASER -> 0xFF00E5FFL
                    WeaponType.PLASMA_CANNON -> 0xFFB388FFL
                    WeaponType.GATLING -> 0xFFFF80ABL
                    else -> 0xFFFFD54FL
                }
                val projX = p.x + sx * (p.radius + 14f)
                val projY = p.y + sy * (p.radius + 14f)
                val projVx = sx * weapon.projectileSpeed
                val projVy = sy * weapon.projectileSpeed
                val projDmg = weapon.baseDamage * dmgMult
                projectiles.add(
                    ProjectileEntity(
                        id = nextEntityId++,
                        ownerId = p.id,
                        ownerTeam = p.team,
                        weaponType = weapon,
                        x = projX,
                        y = projY,
                        vx = projVx,
                        vy = projVy,
                        headingDeg = shotDeg,
                        damage = projDmg,
                        radius = when (weapon) {
                            WeaponType.NAMPAN_MBG_CANNON -> 22f
                            WeaponType.PLASMA_CANNON -> 11f
                            else -> 7f
                        },
                        remainingLifeMs = 1500L,
                        colorArgb = if (p.isCosmicBoss) 0xFFFF2E54L else color,
                    )
                )
                if (config.isMultiplayer && (p.isLocalPlayer || (config.isRoomHost && !p.isHuman))) {
                    listener?.onWeaponFired(
                        ownerId = p.id,
                        weapon = weapon,
                        x = projX,
                        y = projY,
                        vx = projVx,
                        vy = projVy,
                        headingDeg = shotDeg,
                        damage = projDmg,
                        targetId = null,
                        isMissile = false,
                        isSpecial = false,
                    )
                }
            }

            // Muzzle flash particle
            particlePool.spawn(
                kind = ParticleKind.GLOW,
                x = p.x + dirX * (p.radius + 12f),
                y = p.y + dirY * (p.radius + 12f),
                vx = p.vx * 0.2f,
                vy = p.vy * 0.2f,
                size = 24f,
                endSize = 4f,
                maxLifeSec = 0.09f,
                colorArgb = if (p.isCosmicBoss) 0xFFFF2E54L else 0xFFFFEA00L,
            )

            if (p.isLocalPlayer) {
                listener?.onSfx(
                    when (weapon) {
                        WeaponType.LASER -> SfxType.LASER
                        WeaponType.PLASMA_CANNON, WeaponType.NAMPAN_MBG_CANNON -> SfxType.PLASMA
                        else -> SfxType.MACHINE_GUN
                    }
                )
            }
        }

        // Missile Fire (Strictly 5 seconds / 5,000 ms cooldown per shot)
        if (cmd.fireMissile && missileCd <= 0L && (missiles > 0 || p.isDivineActive)) {
            val weapon = spec.secondaryWeapon
            missileCd = MISSILE_COOLDOWN_MS
            if (!p.isDivineActive) missiles = (missiles - 1).coerceAtLeast(0)
            val target = AutoControlBrain.selectPriorityTarget(p, planes, cosmicBoss, badakBot)
            val mx = p.x + dirX * (p.radius + 18f)
            val my = p.y + dirY * (p.radius + 18f)
            val mvx = dirX * weapon.projectileSpeed
            val mvy = dirY * weapon.projectileSpeed
            val mdmg = weapon.baseDamage * dmgMult
            projectiles.add(
                ProjectileEntity(
                    id = nextEntityId++,
                    ownerId = p.id,
                    ownerTeam = p.team,
                    weaponType = weapon,
                    x = mx,
                    y = my,
                    vx = mvx,
                    vy = mvy,
                    headingDeg = p.headingDeg,
                    damage = mdmg,
                    radius = 12f,
                    remainingLifeMs = 3200L,
                    targetId = target?.id,
                    colorArgb = 0xFFFF9100L,
                    splitOnExpire = weapon == WeaponType.CLUSTER_MISSILE,
                )
            )
            if (config.isMultiplayer && (p.isLocalPlayer || (config.isRoomHost && !p.isHuman))) {
                listener?.onWeaponFired(
                    ownerId = p.id,
                    weapon = weapon,
                    x = mx,
                    y = my,
                    vx = mvx,
                    vy = mvy,
                    headingDeg = p.headingDeg,
                    damage = mdmg,
                    targetId = target?.id,
                    isMissile = true,
                    isSpecial = false,
                )
            }
            if (target?.isLocalPlayer == true) {
                listener?.onMissileIncoming()
            }
            if (p.isLocalPlayer) listener?.onSfx(SfxType.MISSILE)
        }

        // Special Weapon (Nuclear, Mega Laser, Orbital Strike, Black Hole, EMP, Lightning)
        if (cmd.triggerSpecial && specialCd <= 0L) {
            val special = storedRare ?: spec.specialWeapon
            storedRare = null
            specialCd = special.cooldownMs
            executeSpecialWeapon(p, special, dmgMult, dirX, dirY, cosmicBoss)
        }

        return p.copy(
            primaryCooldownMs = primaryCd,
            missileCooldownMs = missileCd,
            specialCooldownMs = specialCd,
            missiles = missiles,
            storedRareWeapon = storedRare,
        )
    }

    private fun executeSpecialWeapon(
        p: PlaneEntity,
        weapon: WeaponType,
        dmgMult: Float,
        dirX: Float,
        dirY: Float,
        cosmicBoss: PlaneEntity?,
    ) {
        val target = AutoControlBrain.selectPriorityTarget(p, planes, cosmicBoss)
        when (weapon) {
            WeaponType.NUCLEAR_MISSILE -> {
                projectiles.add(
                    ProjectileEntity(
                        id = nextEntityId++,
                        ownerId = p.id,
                        ownerTeam = p.team,
                        weaponType = weapon,
                        x = p.x + dirX * (p.radius + 20f),
                        y = p.y + dirY * (p.radius + 20f),
                        vx = dirX * weapon.projectileSpeed,
                        vy = dirY * weapon.projectileSpeed,
                        headingDeg = p.headingDeg,
                        damage = weapon.baseDamage * dmgMult,
                        radius = 20f,
                        remainingLifeMs = 3500L,
                        targetId = target?.id,
                        colorArgb = 0xFFFF3D00L,
                    )
                )
                if (p.isLocalPlayer) listener?.onSfx(SfxType.MISSILE)
            }
            WeaponType.BLACK_HOLE -> {
                hazards.add(
                    HazardZoneEntity(
                        id = nextEntityId++,
                        ownerId = p.id,
                        ownerTeam = p.team,
                        type = WeaponType.BLACK_HOLE,
                        x = p.x + dirX * 360f,
                        y = p.y + dirY * 360f,
                        radius = 220f,
                        remainingMs = 3800L,
                        totalMs = 3800L,
                        damagePerSecond = 34f * dmgMult,
                        pullForce = 680f,
                    )
                )
                if (p.isLocalPlayer) listener?.onSfx(SfxType.EVIL)
            }
            WeaponType.ORBITAL_STRIKE, WeaponType.MEGA_LASER -> {
                val tx = target?.x ?: (p.x + dirX * 420f)
                val ty = target?.y ?: (p.y + dirY * 420f)
                hazards.add(
                    HazardZoneEntity(
                        id = nextEntityId++,
                        ownerId = p.id,
                        ownerTeam = p.team,
                        type = weapon,
                        x = tx,
                        y = ty,
                        radius = 180f,
                        remainingMs = 1500L,
                        totalMs = 1500L,
                        damagePerSecond = 82f * dmgMult,
                    )
                )
                particlePool.spawnShockwave(tx, ty, 200f, 0.55f, 0xFF00E5FFL, 9f)
                if (p.isLocalPlayer) listener?.onSfx(SfxType.LASER)
            }
            WeaponType.EMP, WeaponType.LIGHTNING -> {
                hazards.add(
                    HazardZoneEntity(
                        id = nextEntityId++,
                        ownerId = p.id,
                        ownerTeam = p.team,
                        type = weapon,
                        x = p.x,
                        y = p.y,
                        radius = 310f,
                        remainingMs = 950L,
                        totalMs = 950L,
                        damagePerSecond = 45f * dmgMult,
                    )
                )
                particlePool.spawnShockwave(p.x, p.y, 310f, 0.45f, 0xFF80D8FFL, 8f)
                if (p.isLocalPlayer) listener?.onSfx(SfxType.PLASMA)
            }
            else -> {}
        }
    }

    private fun updateProjectiles(dtMs: Long, dtSec: Float) {
        val iter = projectiles.listIterator()
        val extraCluster = mutableListOf<ProjectileEntity>()
        while (iter.hasNext()) {
            var proj = iter.next()
            val nextLife = proj.remainingLifeMs - dtMs
            if (nextLife <= 0L) {
                if (proj.splitOnExpire) {
                    for (k in 0 until 5) {
                        val a = (k / 5f) * 6.28318f
                        extraCluster.add(
                            proj.copy(
                                id = nextEntityId++,
                                weaponType = WeaponType.ROCKET,
                                vx = cos(a) * 680f,
                                vy = sin(a) * 680f,
                                damage = proj.damage * 0.45f,
                                radius = 9f,
                                remainingLifeMs = 700L,
                                targetId = null,
                                splitOnExpire = false,
                            )
                        )
                    }
                }
                iter.remove()
                continue
            }

            var vx = proj.vx
            var vy = proj.vy
            var heading = proj.headingDeg

            // Homing / Guided steering
            if ((proj.weaponType == WeaponType.HOMING_MISSILE ||
                    proj.weaponType == WeaponType.GUIDED_MISSILE ||
                    proj.weaponType == WeaponType.NUCLEAR_MISSILE) &&
                proj.targetId != null
            ) {
                val tgt = planes.firstOrNull { it.id == proj.targetId && it.alive }
                if (tgt != null) {
                    val desired = Math.toDegrees(atan2((tgt.y - proj.y).toDouble(), (tgt.x - proj.x).toDouble())).toFloat()
                    heading = rotateTowards(heading, desired, 220f * dtSec)
                    val spd = hypot(vx, vy).coerceAtLeast(300f)
                    val r = Math.toRadians(heading.toDouble())
                    vx = cos(r).toFloat() * spd
                    vy = sin(r).toFloat() * spd
                }
            }

            val nx = proj.x + vx * dtSec
            val ny = proj.y + vy * dtSec

            // Missile smoke trail
            if (proj.weaponType.isMissile) {
                particlePool.spawn(
                    kind = ParticleKind.SMOKE,
                    x = nx,
                    y = ny,
                    vx = -vx * 0.08f,
                    vy = -vy * 0.08f,
                    size = 8f,
                    endSize = 20f,
                    maxLifeSec = 0.35f,
                    colorArgb = 0x88CFD8DCL,
                )
            }

            // Out of world bounds
            if (nx < 0f || nx > worldW || ny < 0f || ny > worldH) {
                iter.remove()
                continue
            }

            // Obstacle impact
            var hitObstacle = false
            for (obs in obstacles) {
                if (hypot(nx - obs.x, ny - obs.y) <= obs.radius + proj.radius) {
                    particlePool.emitSparks(nx, ny, 0xFFFFAB40L, 5)
                    hitObstacle = true
                    break
                }
            }
            if (hitObstacle) {
                iter.remove()
                continue
            }

            // Plane collision
            var hitPlane = false
            for (idx in planes.indices) {
                val target = planes[idx]
                if (!target.alive || target.id == proj.ownerId) continue
                if (proj.ownerTeam != 0 && target.team == proj.ownerTeam) continue
                if (hypot(nx - target.x, ny - target.y) <= target.radius + proj.radius) {
                    applyDamageToPlane(idx, proj.damage, proj.ownerId, proj.weaponType)
                    if (proj.weaponType == WeaponType.NUCLEAR_MISSILE) {
                        particlePool.emitExplosion(nx, ny, scale = 2.4f, crimson = false)
                        cameraShake = (cameraShake + 22f).coerceAtMost(28f)
                        listener?.onSfx(SfxType.EXPLOSION)
                    } else {
                        particlePool.emitSparks(nx, ny, proj.colorArgb, 8)
                    }
                    hitPlane = true
                    break
                }
            }
            if (hitPlane) {
                iter.remove()
                continue
            }

            iter.set(
                proj.copy(
                    x = nx,
                    y = ny,
                    vx = vx,
                    vy = vy,
                    headingDeg = heading,
                    remainingLifeMs = nextLife,
                )
            )
        }
        projectiles.addAll(extraCluster)
    }

    private fun updateHazards(dtMs: Long, dtSec: Float) {
        val iter = hazards.listIterator()
        while (iter.hasNext()) {
            val hz = iter.next()
            val rem = hz.remainingMs - dtMs
            if (rem <= 0L) {
                iter.remove()
                continue
            }
            for (idx in planes.indices) {
                val p = planes[idx]
                if (!p.alive || p.id == hz.ownerId) continue
                if (hz.ownerTeam != 0 && p.team == hz.ownerTeam) continue
                if (hypot(p.x - hz.x, p.y - hz.y) <= hz.radius + p.radius) {
                    applyDamageToPlane(idx, hz.damagePerSecond * dtSec, hz.ownerId, hz.type)
                    if (hz.type == WeaponType.EMP) {
                        planes[idx] = planes[idx].copy(empStunRemainingMs = 1500L)
                    }
                }
            }
            iter.set(hz.copy(remainingMs = rem))
        }
    }

    /**
     * Applies damage cleanly.
     * IMPORTANT: Auto Evade NEVER grants invulnerability! Damage always lands when hit.
     */
    fun applyDamageToPlane(
        targetIndex: Int,
        rawDamage: Float,
        attackerId: String,
        weaponType: WeaponType,
    ) {
        val target = planes.getOrNull(targetIndex) ?: return
        if (!target.alive) return

        // Only explicit Temporary Invincibility item grants brief invulnerability (NEVER Auto Evade!)
        if (target.tempInvincibleRemainingMs > 0L) return

        var remainingDmg = rawDamage
        if (target.shieldRemainingMs > 0L) {
            remainingDmg *= 0.25f
        }

        var nextArmor = target.armor
        var nextHp = target.hp
        if (nextArmor > 0f) {
            val absorbed = minOf(nextArmor, remainingDmg * 0.65f)
            nextArmor -= absorbed
            remainingDmg -= absorbed
        }
        nextHp = (nextHp - remainingDmg).coerceAtLeast(0f)

        if (config.isMultiplayer && (attackerId == "local_player" || (config.isRoomHost && (attackerId.startsWith("bot_") || attackerId.startsWith("wave_bot_"))))) {
            val remoteTargetId = target.id.removePrefix("remote_")
            listener?.onDamageDealt(attackerId, remoteTargetId, rawDamage, weaponType)
        }

        if (nextHp <= 0f) {
            // Destroyed!
            particlePool.emitExplosion(target.x, target.y, scale = if (target.isCosmicBoss || target.isBotBoss) 2.2f else 1.25f, crimson = target.isCosmicBoss)
            if (target.isLocalPlayer || attackerId == "local_player") {
                cameraShake = (cameraShake + 14f).coerceAtMost(24f)
                listener?.onSfx(SfxType.EXPLOSION)
            }
            val respawnAllowed = config.mode != GameMode.BATTLE_ROYALE &&
                (config.respawnEnabled || (config.continuousPlay && config.continuousConfig.autoRespawn))

            val nextDeaths = target.deaths + 1
            planes[targetIndex] = target.copy(
                hp = 0f,
                armor = 0f,
                alive = false,
                deaths = nextDeaths,
                killStreak = 0,
                nampanSuperShotRemainingMs = 0L,
                badakTransformRemainingMs = 0L,
                divineRemainingMs = 0L,
                evilBossRemainingMs = 0L,
                respawnRemainingMs = if (respawnAllowed) 2500L else Long.MAX_VALUE,
            )
            if (target.isLocalPlayer) {
                listener?.onPlayerDied(nextDeaths)
            }

            // Award kill & overflow-safe score to attacker
            val attackerIdx = planes.indexOfFirst { it.id == attackerId }
            if (attackerIdx >= 0) {
                val atk = planes[attackerIdx]
                val nextStreak = atk.killStreak + 1
                val bounty = if (target.isCosmicBoss || target.isBotBoss) 750L else 150L
                val safeScore = (atk.score + bounty).coerceAtMost(MAX_SAFE_SCORE)
                planes[attackerIdx] = atk.copy(
                    kills = atk.kills + 1,
                    killStreak = nextStreak,
                    score = safeScore,
                )
                if (atk.isLocalPlayer) {
                    listener?.onKillStreak(nextStreak)
                    advanceGameLevelProgress()
                }
                pushKillFeed("${atk.callsign} destroyed ${target.callsign}")
            }
        } else {
            planes[targetIndex] = target.copy(hp = nextHp, armor = nextArmor)
        }
    }

    private fun advanceGameLevelProgress() {
        val currentSpec = GameLevel.forNumber(currentGameLevel)
        levelKillsProgress++
        if (currentGameLevel < 10 && levelKillsProgress >= currentSpec.targetKills) {
            currentGameLevel++
            levelKillsProgress = 0
            val nextSpec = GameLevel.forNumber(currentGameLevel)
            val lIdx = planes.indexOfFirst { it.isLocalPlayer }
            if (lIdx >= 0) {
                val p = planes[lIdx]
                planes[lIdx] = p.copy(
                    hp = (p.hp + p.maxHp * 0.25f).coerceAtMost(p.maxHp),
                    energy = p.maxEnergy,
                )
            }
            pushAlert("LEVEL UP! ${nextSpec.title.uppercase()}")
            listener?.onSfx(SfxType.DIVINE)
            if (nextSpec.hasBoss && (!config.isMultiplayer || config.isRoomHost)) {
                val bossSpec = AircraftCatalog.get(AircraftId.ROMULAN_NIGHTMARE)
                val bossMult = 2.6f * nextSpec.statMultiplier
                planes.add(
                    PlaneEntity(
                        id = "wave_bot_${nextEntityId++}",
                        callsign = "STAGE $currentGameLevel BOSS",
                        isHuman = false,
                        isLocalPlayer = false,
                        team = if (config.mode.isTeamBased) 2 else 0,
                        aircraftId = AircraftId.ROMULAN_NIGHTMARE,
                        x = Random.nextFloat() * (worldW - 500f) + 250f,
                        y = Random.nextFloat() * (worldH - 500f) + 250f,
                        hp = bossSpec.maxHp * bossMult,
                        maxHp = bossSpec.maxHp * bossMult,
                        armor = bossSpec.maxArmor * bossMult,
                        maxArmor = bossSpec.maxArmor * bossMult,
                        energy = bossSpec.maxEnergy,
                        maxEnergy = bossSpec.maxEnergy,
                        isBotBoss = true,
                    )
                )
            }
        }
    }

    private fun updateItemDrops(dtMs: Long) {
        val dtSec = dtMs / 1000f
        val iter = items.listIterator()
        while (iter.hasNext()) {
            var item = iter.next()
            val rem = item.remainingLifeMs - dtMs
            if (rem <= 0L) {
                iter.remove()
                continue
            }

            // MAGNETIC NAMPAN MBG: Pulls smoothly toward nearest alive plane from long range!
            if (item.type == ItemType.NAMPAN_MBG) {
                val nearest = planes
                    .asSequence()
                    .filter { it.alive }
                    .minByOrNull { hypot(it.x - item.x, it.y - item.y) }
                if (nearest != null) {
                    val dx = nearest.x - item.x
                    val dy = nearest.y - item.y
                    val dist = hypot(dx, dy)
                    if (dist in 1f..NAMPAN_MAGNET_RANGE) {
                        val pullSpeed = 360f + (1f - (dist / NAMPAN_MAGNET_RANGE)) * 620f
                        val step = minOf(dist, pullSpeed * dtSec)
                        item = item.copy(
                            x = item.x + (dx / dist) * step,
                            y = item.y + (dy / dist) * step,
                        )
                    }
                }
            }

            var pickedByIndex = -1
            for (idx in planes.indices) {
                val p = planes[idx]
                if (!p.alive) continue
                // STRICT RULE: BOTs are NEVER allowed to pick up DIVINE_DROP or EVIL_DROP!
                if (!p.isHuman && (item.type == ItemType.DIVINE_DROP || item.type == ItemType.EVIL_DROP)) {
                    continue
                }
                val pickupRadius = if (item.type == ItemType.NAMPAN_MBG) p.radius + 78f else p.radius + 36f
                if (hypot(p.x - item.x, p.y - item.y) <= pickupRadius) {
                    pickedByIndex = idx
                    break
                }
            }

            if (pickedByIndex >= 0) {
                val picker = planes[pickedByIndex]
                if (config.isMultiplayer && (picker.isLocalPlayer || (config.isRoomHost && !picker.isHuman))) {
                    listener?.onPickupItem(item.id, item.type)
                }
                applyItemEffect(pickedByIndex, item.type)
                iter.remove()
            } else {
                iter.set(item.copy(pulsePhase = item.pulsePhase + dtMs / 400f, remainingLifeMs = rem))
            }
        }
    }

    /**
     * Applies item pickup effects. Enforces human-only rule for DIVINE_DROP and EVIL_DROP
     * with exact 3,000 ms duration, plus magnetic NAMPAN_MBG (2s Super Shot for Human, 2s Badak target for BOT).
     */
    fun applyItemEffect(planeIndex: Int, itemType: ItemType): Boolean {
        val p = planes.getOrNull(planeIndex) ?: return false
        if (!p.isHuman && (itemType == ItemType.DIVINE_DROP || itemType == ItemType.EVIL_DROP)) {
            return false // Strictly reject bot pickup of Divine/Evil!
        }

        val updated = when (itemType) {
            ItemType.HEALTH_REPAIR -> p.copy(hp = (p.hp + p.maxHp * 0.45f).coerceAtMost(p.maxHp))
            ItemType.ENERGY_SHIELD -> p.copy(shieldRemainingMs = 5500L, energy = p.maxEnergy)
            ItemType.SPEED_BOOST -> p.copy(boostRemainingMs = 4000L)
            ItemType.DOUBLE_DAMAGE -> p.copy(doubleDamageRemainingMs = 8000L)
            ItemType.TRIPLE_SHOT -> p.copy(tripleShotRemainingMs = 8000L)
            ItemType.RAPID_FIRE -> p.copy(rapidFireRemainingMs = 8000L)
            ItemType.MISSILE_REFILL -> p.copy(missiles = p.maxMissiles)
            ItemType.ARMOR_UPGRADE -> p.copy(armor = p.maxArmor, maxArmor = p.maxArmor + 20f)
            ItemType.DRONE_COMPANION -> p.copy(droneRemainingMs = 10000L)
            ItemType.TEMP_INVINCIBILITY -> p.copy(tempInvincibleRemainingMs = 3500L)

            ItemType.NUCLEAR_PICKUP -> p.copy(storedRareWeapon = WeaponType.NUCLEAR_MISSILE)
            ItemType.MEGA_LASER_PICKUP -> p.copy(storedRareWeapon = WeaponType.MEGA_LASER)
            ItemType.BLACK_HOLE_PICKUP -> p.copy(storedRareWeapon = WeaponType.BLACK_HOLE)
            ItemType.TIME_FREEZE -> {
                timeFreezeGlobalMs = 4000L
                p
            }
            ItemType.LIGHTNING_STORM -> {
                hazards.add(
                    HazardZoneEntity(nextEntityId++, p.id, p.team, WeaponType.LIGHTNING, p.x, p.y, 420f, 1600L, 1600L, 55f)
                )
                p
            }
            ItemType.METEOR_SHOWER -> {
                hazards.add(
                    HazardZoneEntity(nextEntityId++, p.id, p.team, WeaponType.ORBITAL_STRIKE, p.x + 150f, p.y - 120f, 340f, 2200L, 2200L, 65f)
                )
                p
            }
            ItemType.PHANTOM_CLONE -> p.copy(shieldRemainingMs = 4500L, tripleShotRemainingMs = 6000L)
            ItemType.GRAVITY_BOMB -> {
                hazards.add(
                    HazardZoneEntity(nextEntityId++, p.id, p.team, WeaponType.BLACK_HOLE, p.x, p.y, 290f, 3000L, 3000L, 45f, pullForce = 740f)
                )
                p
            }

            ItemType.TRANSFORM_MBG -> p.copy(storedAnomaly = TransformForm.MBG_FORM)
            ItemType.TRANSFORM_BOAT -> p.copy(storedAnomaly = TransformForm.BOAT_FORM)
            ItemType.TRANSFORM_UFO -> p.copy(storedAnomaly = TransformForm.UFO_FORM)
            ItemType.TRANSFORM_FLYING_FISH -> p.copy(storedAnomaly = TransformForm.FLYING_FISH_FORM)
            ItemType.TRANSFORM_CAT -> p.copy(storedAnomaly = TransformForm.CAT_FORM)
            ItemType.TRANSFORM_GIANT -> p.copy(storedAnomaly = TransformForm.GIANT_FORM)
            ItemType.TRANSFORM_MINI -> p.copy(storedAnomaly = TransformForm.MINI_FORM)
            ItemType.TRANSFORM_RUBBER -> p.copy(storedAnomaly = TransformForm.RUBBER_FORM)
            ItemType.TRANSFORM_CHAOS -> p.copy(storedAnomaly = TransformForm.CHAOS_FORM)
            ItemType.NAMPAN_MBG -> {
                if (p.isHuman) {
                    if (p.isLocalPlayer) {
                        listener?.onSfx(SfxType.DIVINE)
                        pushAlert("NAMPAN MBG SUPER SHOT! (2.0s)")
                    }
                    p.copy(nampanSuperShotRemainingMs = NAMPAN_MBG_DURATION_MS)
                } else {
                    listener?.onSfx(SfxType.TRANSFORM)
                    pushAlert("${p.callsign} JADI PESAWAT BADAK! SEMUA BOT SERANG!")
                    p.copy(badakTransformRemainingMs = BADAK_DURATION_MS)
                }
            }

            ItemType.DIVINE_DROP -> {
                if (p.isLocalPlayer) {
                    listener?.onSfx(SfxType.DIVINE)
                    listener?.onDivineActivated()
                    pushAlert("DIVINE POWER ACQUIRED! (3.0s)")
                }
                p.copy(
                    divineRemainingMs = DIVINE_DURATION_MS,
                    energy = p.maxEnergy,
                    shieldRemainingMs = maxOf(p.shieldRemainingMs, DIVINE_DURATION_MS),
                )
            }
            ItemType.EVIL_DROP -> {
                listener?.onSfx(SfxType.EVIL)
                listener?.onEvilBossSpawned()
                pushAlert("COSMIC ENEMY DETECTED! ALL UNITS ATTACK BOSS!")
                p.copy(
                    evilBossRemainingMs = EVIL_DURATION_MS,
                    savedPreBossHp = p.hp,
                    savedPreBossArmor = p.armor,
                    maxHp = p.maxHp * 2.5f,
                    hp = p.maxHp * 2.5f,
                    maxArmor = p.maxArmor * 2.5f,
                    armor = p.maxArmor * 2.5f,
                )
            }
        }
        planes[planeIndex] = updated
        if (updated.isLocalPlayer && itemType.category == ItemCategory.ANOMALY && itemType != ItemType.NAMPAN_MBG) {
            pushAlert("ANOMALY READY: TAP TRANSFORM")
        }
        return true
    }

    private fun handleRespawnTick(p: PlaneEntity, dtMs: Long): PlaneEntity {
        if (p.respawnRemainingMs == Long.MAX_VALUE) return p
        val rem = (p.respawnRemainingMs - dtMs).coerceAtLeast(0L)
        if (rem > 0L) return p.copy(respawnRemainingMs = rem)

        val spec = AircraftCatalog.get(p.aircraftId)
        val tierBonus = if (p.isHuman) 1f + (p.weaponTier - 1) * 0.08f else 1f
        val sx = Random.nextFloat() * (worldW - 600f) + 300f
        val sy = Random.nextFloat() * (worldH - 600f) + 300f
        return p.copy(
            x = sx,
            y = sy,
            vx = 0f,
            vy = 0f,
            hp = spec.maxHp * tierBonus,
            maxHp = spec.maxHp * tierBonus,
            armor = spec.maxArmor * tierBonus,
            maxArmor = spec.maxArmor * tierBonus,
            energy = spec.maxEnergy,
            missiles = 8,
            alive = true,
            respawnRemainingMs = 0L,
            transformForm = TransformForm.NONE,
            transformRemainingMs = 0L,
            divineRemainingMs = 0L,
            evilBossRemainingMs = 0L,
        )
    }

    private fun updateSpawners(dtMs: Long) {
        val isAuthoritativeSpawner = !config.isMultiplayer || config.isRoomHost
        if (!isAuthoritativeSpawner) return

        val randomDropsEnabled = config.itemsEnabled &&
            (!config.continuousPlay || config.continuousConfig.randomItemDrop)
        if (randomDropsEnabled) {
            itemSpawnCooldownMs -= dtMs
            if (itemSpawnCooldownMs <= 0L) {
                itemSpawnCooldownMs = 3400L
                if (items.size < 16) {
                    spawnRandomItem(allowRareAndSpecial = true)
                }
            }
        }

        if (config.mode == GameMode.SURVIVAL || config.mode == GameMode.COOP_SURVIVAL ||
            config.mode == GameMode.CAMPAIGN ||
            (config.continuousPlay && (config.continuousConfig.infiniteWaves || config.continuousConfig.endlessEnemy))
        ) {
            waveSpawnCooldownMs -= dtMs
            if (waveSpawnCooldownMs <= 0L) {
                waveSpawnCooldownMs = 14_000L
                waveNumber++
                val aliveBots = planes.count { !it.isHuman && it.alive }
                val baseCap = maxOf(8, config.botCount.coerceIn(0, MAX_BOT_COUNT))
                val botCap = if (config.isMultiplayer) {
                    val humanCount = planes.count { it.isHuman }
                    minOf(baseCap, (config.maxPlayers - humanCount).coerceAtLeast(0))
                } else {
                    baseCap
                }
                if (aliveBots < botCap) {
                    val idx = planes.size
                    val aId = AircraftId.entries[idx % AircraftId.entries.size]
                    val spec = AircraftCatalog.get(aId)
                    val levelMult = GameLevel.forNumber(currentGameLevel).statMultiplier
                    val isBoss = config.continuousPlay && config.continuousConfig.bossSpawn && (waveNumber % 3 == 0)
                    val mult = (if (isBoss) 2.5f else 1f) * levelMult
                    planes.add(
                        PlaneEntity(
                            id = "wave_bot_${nextEntityId++}",
                            callsign = if (isBoss) "WAVE BOSS W$waveNumber" else "Bandit-W$waveNumber",
                            isHuman = false,
                            isLocalPlayer = false,
                            team = if (config.mode.isTeamBased) 2 else 0,
                            aircraftId = aId,
                            x = Random.nextFloat() * (worldW - 500f) + 250f,
                            y = Random.nextFloat() * (worldH - 500f) + 250f,
                            hp = spec.maxHp * mult,
                            maxHp = spec.maxHp * mult,
                            armor = spec.maxArmor * mult,
                            maxArmor = spec.maxArmor * mult,
                            energy = spec.maxEnergy,
                            maxEnergy = spec.maxEnergy,
                            isBotBoss = isBoss,
                        )
                    )
                }
            }
        }
    }

    fun spawnRandomItem(allowRareAndSpecial: Boolean): ItemDropEntity {
        val roll = Random.nextFloat()
        val type = when {
            allowRareAndSpecial && roll < 0.045f -> ItemType.DIVINE_DROP
            allowRareAndSpecial && roll < 0.09f -> ItemType.EVIL_DROP
            roll < 0.17f -> ItemType.NAMPAN_MBG
            allowRareAndSpecial && roll < 0.30f -> ItemType.entries.filter { it.category == ItemCategory.ANOMALY && it != ItemType.NAMPAN_MBG }.random()
            allowRareAndSpecial && roll < 0.46f -> ItemType.entries.filter { it.category == ItemCategory.RARE }.random()
            else -> ItemType.entries.filter { it.category == ItemCategory.REGULAR }.random()
        }
        val drop = ItemDropEntity(
            id = nextEntityId++,
            type = type,
            x = Random.nextFloat() * (worldW - 480f) + 240f,
            y = Random.nextFloat() * (worldH - 480f) + 240f,
        )
        items.add(drop)
        if (config.isMultiplayer && config.isRoomHost) {
            listener?.onItemSpawned(drop)
        }
        return drop
    }

    fun setLocalPlayerTeam(team: Int) {
        val safeTeam = team.coerceIn(0, 4)
        val idx = planes.indexOfFirst { it.isLocalPlayer }
        if (idx >= 0) {
            planes[idx] = planes[idx].copy(team = safeTeam)
            pushAlert(if (safeTeam == 0) "TEAM: FREE FOR ALL" else "TEAM BERUBAH: TEAM $safeTeam")
        }
    }

    fun evictRandomBot(preferredBotId: String? = null): String? {
        val bots = planes.filter { !it.isHuman }
        if (bots.isEmpty()) return null
        val chosen = preferredBotId?.let { id -> bots.firstOrNull { it.id == id } } ?: bots.random()
        planes.removeAll { it.id == chosen.id }
        pushAlert("BOT ${chosen.callsign} KELUAR (DIGANTIKAN PEMAIN BARU)")
        return chosen.id
    }

    /**
     * Applies authoritative multiplayer events pushed by the Cloud Run WebSocket server.
     */
    fun applyRemoteServerEvent(event: JSONObject, localUserId: String) {
        when (event.optString("type")) {
            "remote_fire" -> {
                val rawOwner = event.optString("ownerId")
                val localOwnerId = if (rawOwner == localUserId) "local_player" else if (rawOwner.startsWith("bot_") || rawOwner.startsWith("wave_bot_")) rawOwner else "remote_$rawOwner"
                val wType = WeaponType.entries.firstOrNull { it.name == event.optString("weaponType") } ?: WeaponType.LASER
                val x = event.optDouble("x", 0.0).toFloat()
                val y = event.optDouble("y", 0.0).toFloat()
                val vx = event.optDouble("vx", 0.0).toFloat()
                val vy = event.optDouble("vy", 0.0).toFloat()
                val heading = event.optDouble("headingDeg", 0.0).toFloat()
                val dmg = event.optDouble("damage", wType.baseDamage.toDouble()).toFloat()
                val rawTarget = event.optString("targetId").takeIf { it.isNotBlank() }
                val mappedTarget = when {
                    rawTarget == null -> null
                    rawTarget == localUserId -> "local_player"
                    rawTarget.startsWith("bot_") || rawTarget.startsWith("wave_bot_") -> rawTarget
                    else -> "remote_$rawTarget"
                }
                projectiles.add(
                    ProjectileEntity(
                        id = nextEntityId++,
                        ownerId = localOwnerId,
                        ownerTeam = event.optInt("ownerTeam", 0),
                        weaponType = wType,
                        x = x,
                        y = y,
                        vx = vx,
                        vy = vy,
                        headingDeg = heading,
                        damage = dmg,
                        radius = if (wType.isMissile) 12f else 7f,
                        remainingLifeMs = if (wType.isMissile) 3200L else 1500L,
                        targetId = mappedTarget,
                        colorArgb = if (wType.isMissile) 0xFFFF9100L else 0xFF00E5FFL,
                        splitOnExpire = wType == WeaponType.CLUSTER_MISSILE,
                    )
                )
                if (mappedTarget == "local_player" && wType.isMissile) {
                    listener?.onMissileIncoming()
                }
            }
            "damage_validated" -> {
                val rawTarget = event.optString("targetId")
                val targetLocalId = if (rawTarget == localUserId) "local_player" else if (rawTarget.startsWith("bot_") || rawTarget.startsWith("wave_bot_")) rawTarget else "remote_$rawTarget"
                val idx = planes.indexOfFirst { it.id == targetLocalId }
                if (idx >= 0) {
                    val t = planes[idx]
                    val nextHp = event.optDouble("targetHp", t.hp.toDouble()).toFloat()
                    val nextArmor = event.optDouble("targetArmor", t.armor.toDouble()).toFloat()
                    val alive = event.optBoolean("targetAlive", t.alive)
                    if (!alive && t.alive) {
                        particlePool.emitExplosion(t.x, t.y, scale = if (t.isCosmicBoss) 2.2f else 1.3f, crimson = t.isCosmicBoss)
                    }
                    val nextDeaths = if (!alive && t.alive) t.deaths + 1 else t.deaths
                    planes[idx] = t.copy(
                        hp = nextHp,
                        armor = nextArmor,
                        alive = alive,
                        deaths = nextDeaths,
                        nampanSuperShotRemainingMs = if (!alive) 0L else t.nampanSuperShotRemainingMs,
                        badakTransformRemainingMs = if (!alive) 0L else t.badakTransformRemainingMs,
                        respawnRemainingMs = if (!alive) 2500L else 0L,
                    )
                    if (!alive && t.alive && t.isLocalPlayer) {
                        listener?.onPlayerDied(nextDeaths)
                    }
                }
                val rawAtk = event.optString("attackerId")
                if (rawAtk == localUserId) {
                    val lIdx = planes.indexOfFirst { it.isLocalPlayer }
                    if (lIdx >= 0) {
                        planes[lIdx] = planes[lIdx].copy(
                            score = event.optLong("attackerScore", planes[lIdx].score),
                            kills = event.optInt("attackerKills", planes[lIdx].kills),
                        )
                    }
                }
            }
            "divine_granted" -> {
                val uid = event.optString("userId")
                val dur = event.optLong("durationMs", DIVINE_DURATION_MS)
                val targetId = if (uid == localUserId) "local_player" else "remote_$uid"
                val idx = planes.indexOfFirst { it.id == targetId }
                if (idx >= 0) {
                    planes[idx] = planes[idx].copy(divineRemainingMs = dur)
                    pushAlert("${planes[idx].callsign} ACTIVATED DIVINE POWER!")
                    if (targetId == "local_player") listener?.onDivineActivated()
                }
            }
            "evil_boss_started" -> {
                val bossUid = event.optString("bossUserId")
                val dur = event.optLong("durationMs", EVIL_DURATION_MS)
                val targetId = if (bossUid == localUserId) "local_player" else "remote_$bossUid"
                val idx = planes.indexOfFirst { it.id == targetId }
                if (idx >= 0) {
                    val p = planes[idx]
                    planes[idx] = p.copy(
                        evilBossRemainingMs = dur,
                        maxHp = p.maxHp * 2.5f,
                        hp = p.maxHp * 2.5f,
                    )
                    listener?.onEvilBossSpawned()
                    pushAlert("COSMIC BOSS ${p.callsign} DETECTED!")
                }
            }
            "event_cleared" -> {
                val uid = event.optString("userId")
                val kind = event.optString("kind")
                val targetId = if (uid == localUserId) "local_player" else "remote_$uid"
                val idx = planes.indexOfFirst { it.id == targetId }
                if (idx >= 0) {
                    val p = planes[idx]
                    planes[idx] = when (kind) {
                        "DIVINE" -> p.copy(divineRemainingMs = 0L)
                        "EVIL", "DISCONNECT" -> p.copy(evilBossRemainingMs = 0L)
                        else -> p
                    }
                }
            }
            "item_spawned" -> {
                val id = event.optLong("itemId", 0L)
                val iType = ItemType.entries.firstOrNull { it.name == event.optString("itemType") }
                if (id > 0L && iType != null && items.none { it.id == id }) {
                    items.add(
                        ItemDropEntity(
                            id = id,
                            type = iType,
                            x = event.optDouble("x", worldW * 0.5).toFloat(),
                            y = event.optDouble("y", worldH * 0.5).toFloat(),
                        )
                    )
                }
            }
            "item_collected" -> {
                val id = event.optLong("itemId", 0L)
                items.removeAll { it.id == id }
            }
            "player_respawned" -> {
                val uid = event.optString("userId")
                val targetId = if (uid == localUserId) "local_player" else "remote_$uid"
                val idx = planes.indexOfFirst { it.id == targetId }
                if (idx >= 0) {
                    val p = planes[idx]
                    planes[idx] = p.copy(
                        alive = true,
                        hp = event.optDouble("hp", p.maxHp.toDouble()).toFloat(),
                        armor = event.optDouble("armor", p.maxArmor.toDouble()).toFloat(),
                        respawnRemainingMs = 0L,
                    )
                }
            }
            "joined_ack" -> {
                if (event.has("assignedTeam")) {
                    val serverTeam = event.optInt("assignedTeam", 0).coerceIn(0, 4)
                    val idx = planes.indexOfFirst { it.isLocalPlayer }
                    if (idx >= 0) {
                        planes[idx] = planes[idx].copy(team = serverTeam)
                        if (serverTeam > 0) {
                            pushAlert("SERVER ASSIGNED TEAM $serverTeam")
                        }
                    }
                }
            }
            "team_assigned" -> {
                val uid = event.optString("userId")
                val assignedTeam = event.optInt("team", 0).coerceIn(0, 4)
                val targetId = if (uid == localUserId) "local_player" else "remote_$uid"
                val idx = planes.indexOfFirst { it.id == targetId }
                if (idx >= 0) {
                    planes[idx] = planes[idx].copy(team = assignedTeam)
                    if (targetId == "local_player") {
                        pushAlert(if (assignedTeam > 0) "TEAM UPDATED: TEAM $assignedTeam" else "TEAM UPDATED: FFA")
                    }
                }
            }
            "bot_evicted" -> {
                val evictedId = event.optString("botId")
                if (evictedId.isNotBlank()) {
                    evictRandomBot(evictedId)
                }
            }
            "nampan_mbg_activated" -> {
                val uid = event.optString("userId")
                val isHuman = event.optBoolean("isHuman", true)
                val dur = event.optLong("durationMs", NAMPAN_MBG_DURATION_MS)
                val targetId = when {
                    uid == localUserId -> "local_player"
                    uid.startsWith("bot_") || uid.startsWith("wave_bot_") -> uid
                    else -> "remote_$uid"
                }
                val idx = planes.indexOfFirst { it.id == targetId }
                if (idx >= 0) {
                    val p = planes[idx]
                    planes[idx] = if (isHuman) {
                        p.copy(nampanSuperShotRemainingMs = dur)
                    } else {
                        p.copy(badakTransformRemainingMs = dur)
                    }
                    pushAlert(
                        if (isHuman) "${p.callsign}: NAMPAN MBG SUPER SHOT!" else "${p.callsign} JADI PESAWAT BADAK! SERANG!"
                    )
                }
            }
            "reconnect_restored" -> {
                val pObj = event.optJSONObject("player")
                if (pObj != null) {
                    val idx = planes.indexOfFirst { it.isLocalPlayer }
                    if (idx >= 0) {
                        val p = planes[idx]
                        planes[idx] = p.copy(
                            score = pObj.optLong("score", p.score),
                            kills = pObj.optInt("kills", p.kills),
                            hp = pObj.optDouble("hp", p.hp.toDouble()).toFloat(),
                            armor = pObj.optDouble("armor", p.armor.toDouble()).toFloat(),
                            alive = pObj.optBoolean("alive", p.alive),
                            team = pObj.optInt("team", p.team),
                        )
                        pushAlert("RECONNECTED • COMBAT STATE RESTORED")
                    }
                }
            }
        }
    }

    fun finishMatch() {
        if (matchEnded) return
        matchEnded = true
        val local = planes.firstOrNull { it.isLocalPlayer }
        val topOpponent = planes.filter { !it.isLocalPlayer }.maxOfOrNull { it.score } ?: 0L
        victory = (local?.score ?: 0L) >= topOpponent
        listener?.onSfx(if (victory) SfxType.VICTORY else SfxType.DEFEAT)
    }

    fun snapshotUi(wsState: String): ArenaUiSnapshot {
        val local = planes.firstOrNull { it.isLocalPlayer }
        val activeBoss = planes.firstOrNull { it.alive && (it.isCosmicBoss || it.isBotBoss) }
        val activeBadak = planes.firstOrNull { !it.isHuman && it.alive && it.isBadakTarget }
        val lockedTarget = local?.lockedTargetId?.let { id -> planes.firstOrNull { it.id == id } }
        val totalSec = config.durationMinutes * 60
        val remSec = (totalSec - (elapsedMatchMs / 1000L).toInt()).coerceAtLeast(0)
        val unlimited = config.mode == GameMode.FREE_FLIGHT ||
            (config.continuousPlay && config.continuousConfig.unlimitedTime)
        val levelSpec = GameLevel.forNumber(currentGameLevel)

        return ArenaUiSnapshot(
            mode = config.mode,
            arena = config.arena,
            playerHp = local?.hp ?: 0f,
            playerMaxHp = local?.maxHp ?: 100f,
            playerArmor = local?.armor ?: 0f,
            playerMaxArmor = local?.maxArmor ?: 50f,
            playerEnergy = local?.energy ?: 0f,
            playerMaxEnergy = local?.maxEnergy ?: 100f,
            ammo = local?.ammo ?: 0,
            missiles = local?.missiles ?: 0,
            maxMissiles = local?.maxMissiles ?: 12,
            missileCooldownRemainingMs = local?.missileCooldownMs ?: 0L,
            score = local?.score ?: 0L,
            kills = local?.kills ?: 0,
            deaths = local?.deaths ?: 0,
            gameLevel = currentGameLevel,
            levelKillsProgress = levelKillsProgress,
            levelTargetKills = levelSpec.targetKills,
            playerTeam = local?.team ?: 0,
            wave = waveNumber,
            timeRemainingSec = remSec,
            unlimitedTime = unlimited,
            divineRemainingMs = local?.divineRemainingMs ?: 0L,
            evilRemainingMs = activeBoss?.evilBossRemainingMs ?: 0L,
            nampanRemainingMs = local?.nampanSuperShotRemainingMs ?: 0L,
            activeBossName = activeBoss?.callsign,
            badakBotName = activeBadak?.callsign,
            transformForm = local?.transformForm ?: TransformForm.NONE,
            storedRareWeapon = local?.storedRareWeapon,
            storedAnomaly = local?.storedAnomaly,
            lockedTargetCallsign = lockedTarget?.callsign,
            damageStage = local?.damageStage ?: DamageStage.HEALTHY,
            boostActive = (local?.boostRemainingMs ?: 0L) > 0L,
            shieldActive = (local?.shieldRemainingMs ?: 0L) > 0L,
            autoControls = autoControls,
            killFeed = killFeed.toList(),
            alertBanner = alertBanner,
            matchEnded = matchEnded,
            victory = victory,
            isRespawning = local != null && !local.alive,
            respawnRemainingMs = local?.respawnRemainingMs ?: 0L,
            wsConnectionState = wsState,
            battleRoyaleRadius = battleRoyaleRadius,
        )
    }

    private fun emitFlightParticles(p: PlaneEntity, x: Float, y: Float, headingDeg: Float, boost: Boolean) {
        val backRad = Math.toRadians((headingDeg + 180f).toDouble())
        val bx = cos(backRad).toFloat()
        val by = sin(backRad).toFloat()
        val flameColor = when {
            p.isDivineActive -> 0xFFFFD54FL
            p.isCosmicBoss -> 0xFFFF1744L
            boost -> 0xFF00E5FFL
            else -> 0xFF40C4FFL
        }
        particlePool.spawn(
            kind = if (p.isDivineActive) ParticleKind.DIVINE_GOLD else ParticleKind.THRUSTER,
            x = x + bx * (p.radius * 0.85f),
            y = y + by * (p.radius * 0.85f),
            vx = bx * (if (boost) 240f else 120f) + (Random.nextFloat() - 0.5f) * 40f,
            vy = by * (if (boost) 240f else 120f) + (Random.nextFloat() - 0.5f) * 40f,
            size = if (boost) 11f else 7f,
            endSize = 1f,
            maxLifeSec = 0.22f,
            colorArgb = flameColor,
        )

        if (p.damageStage == DamageStage.DAMAGED || p.damageStage == DamageStage.CRITICAL) {
            particlePool.spawn(
                kind = ParticleKind.SMOKE,
                x = x + (Random.nextFloat() - 0.5f) * 14f,
                y = y + (Random.nextFloat() - 0.5f) * 14f,
                vx = bx * 55f,
                vy = by * 55f,
                size = 10f,
                endSize = 24f,
                maxLifeSec = 0.45f,
                colorArgb = if (p.damageStage == DamageStage.CRITICAL) 0xCC212121L else 0x88455A64L,
            )
            if (p.damageStage == DamageStage.CRITICAL && Random.nextFloat() < 0.45f) {
                particlePool.spawn(
                    kind = ParticleKind.FIRE,
                    x = x,
                    y = y,
                    vx = bx * 85f,
                    vy = by * 85f,
                    size = 9f,
                    endSize = 2f,
                    maxLifeSec = 0.24f,
                    colorArgb = 0xFFFF6D00L,
                )
            }
        }
    }

    private fun pushKillFeed(entry: String) {
        if (killFeed.size >= 5) killFeed.removeFirst()
        killFeed.addLast(entry)
    }

    private fun pushAlert(msg: String) {
        alertBanner = msg
        alertBannerMs = 2800L
    }

    private fun rotateTowards(currentDeg: Float, targetDeg: Float, maxDeltaDeg: Float): Float {
        var diff = ((targetDeg - currentDeg + 540f) % 360f) - 180f
        if (abs(diff) <= maxDeltaDeg) return targetDeg
        diff = diff.coerceIn(-maxDeltaDeg, maxDeltaDeg)
        return (currentDeg + diff + 360f) % 360f
    }
}
