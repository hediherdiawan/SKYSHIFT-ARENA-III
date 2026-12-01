package com.example.game.engine

import com.example.game.model.AutoControlSettings
import com.example.game.model.BotDifficulty
import com.example.game.model.FlightCommand
import com.example.game.model.ItemCategory
import com.example.game.model.ItemDropEntity
import com.example.game.model.ObstacleEntity
import com.example.game.model.PlaneEntity
import com.example.game.model.ProjectileEntity
import com.example.game.model.WeaponType
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Deterministic priority-ordered flight controller & Bot AI.
 *
 * Player control priority:
 * 1. DIVINE_OVERRIDE (3,000 ms human-only super-AI)
 * 2. AUTO_EVADE (dodges threats & obstacles; disables ALL attacks; no invulnerability)
 * 3. AUTO_ROAM (intelligent exploration, obstacle avoidance, regular item pickup, combat)
 * 4. AUTO_AIM (0-100% aim assist) + AUTO_SHOOT (0-100% firing intensity)
 * 5. Manual Control
 */
object AutoControlBrain {

    fun resolvePlayerCommand(
        player: PlaneEntity,
        manual: FlightCommand,
        auto: AutoControlSettings,
        planes: List<PlaneEntity>,
        projectiles: List<ProjectileEntity>,
        items: List<ItemDropEntity>,
        obstacles: List<ObstacleEntity>,
        worldW: Float,
        worldH: Float,
        cosmicBoss: PlaneEntity?,
        timeSec: Float,
    ): FlightCommand {
        // Priority 1: DIVINE POWER (3,000 ms) — Super-AI flight, evasion, best weapon, max auto-aim & auto-shoot
        if (player.isDivineActive) {
            return computeDivineCommand(
                player = player,
                planes = planes,
                projectiles = projectiles,
                obstacles = obstacles,
                worldW = worldW,
                worldH = worldH,
                cosmicBoss = cosmicBoss,
            )
        }

        // Priority 2: AUTO EVADE — Dodges threats & obstacles; disables ALL offensive actions!
        if (auto.autoEvade) {
            val evadeVec = computeEvadeVector(
                plane = player,
                planes = planes,
                projectiles = projectiles,
                obstacles = obstacles,
                worldW = worldW,
                worldH = worldH,
                skill = 1.0f,
                applyWeaveWhenSafe = true,
            )
            // Keep defensive utilities (boost/shield/barrel roll) allowed, block ALL attacking!
            return FlightCommand(
                moveX = evadeVec.first,
                moveY = evadeVec.second,
                aimX = evadeVec.first,
                aimY = evadeVec.second,
                hasAimInput = true,
                firePrimary = false,
                fireMissile = false,
                triggerBoost = manual.triggerBoost || evadeVec.third,
                triggerShield = manual.triggerShield,
                triggerSpecial = false,
                triggerTransform = manual.triggerTransform,
                triggerBarrelRoll = manual.triggerBarrelRoll || evadeVec.third,
            )
        }

        // Priority 3: AUTO ROAM — Intelligent autonomous arena exploration, item pickup & attack
        if (auto.autoRoam) {
            return computeSmartRoamCommand(
                plane = player,
                planes = planes,
                projectiles = projectiles,
                items = items,
                obstacles = obstacles,
                worldW = worldW,
                worldH = worldH,
                cosmicBoss = cosmicBoss,
                allowDivineOrEvil = true,
                skill = 0.85f,
                aimAssistFraction = if (auto.autoAim) auto.aimAssistPercent / 100f else 0.78f,
                shootIntensityFraction = if (auto.autoShoot) auto.shootIntensityPercent / 100f else 0.85f,
                timeSec = timeSec,
                manualExtras = manual,
            )
        }

        // Priority 4 & 5: Manual flight + optional Auto Aim (0-100%) + optional Auto Shoot (0-100%)
        val target = selectPriorityTarget(player, planes, cosmicBoss)
        var outAimX = manual.aimX
        var outAimY = manual.aimY
        var hasAim = manual.hasAimInput

        if (auto.autoAim && target != null && auto.aimAssistPercent > 0f) {
            val assist = (auto.aimAssistPercent / 100f).coerceIn(0f, 1f)
            val lead = leadVectorToTarget(player, target, 1250f)
            if (hasAim && hypot(outAimX, outAimY) > 0.1f) {
                val len = hypot(outAimX, outAimY).coerceAtLeast(0.001f)
                val mx = outAimX / len
                val my = outAimY / len
                val bx = mx * (1f - assist) + lead.first * assist
                val by = my * (1f - assist) + lead.second * assist
                val bLen = hypot(bx, by).coerceAtLeast(0.001f)
                outAimX = bx / bLen
                outAimY = by / bLen
            } else {
                val curRad = Math.toRadians(player.headingDeg.toDouble())
                val curX = cos(curRad).toFloat()
                val curY = sin(curRad).toFloat()
                val bx = curX * (1f - assist) + lead.first * assist
                val by = curY * (1f - assist) + lead.second * assist
                val bLen = hypot(bx, by).coerceAtLeast(0.001f)
                outAimX = bx / bLen
                outAimY = by / bLen
                hasAim = true
            }
        }

        var autoFire = false
        if (auto.autoShoot && target != null && auto.shootIntensityPercent > 0f) {
            val dist = hypot(target.x - player.x, target.y - player.y)
            val aimDirX = if (hasAim && hypot(outAimX, outAimY) > 0.1f) outAimX else cos(Math.toRadians(player.headingDeg.toDouble())).toFloat()
            val aimDirY = if (hasAim && hypot(outAimX, outAimY) > 0.1f) outAimY else sin(Math.toRadians(player.headingDeg.toDouble())).toFloat()
            val toTarget = leadVectorToTarget(player, target, 1250f)
            val alignment = aimDirX * toTarget.first + aimDirY * toTarget.second
            val intensity = (auto.shootIntensityPercent / 100f).coerceIn(0f, 1f)
            val requiredAlignment = 0.88f - intensity * 0.28f
            if (dist < 1050f && alignment >= requiredAlignment) {
                // Duty cycle scales cleanly with intensity (0-100%)
                val cycle = (timeSec * 12f) % 1f
                autoFire = intensity >= 0.98f || cycle <= intensity
            }
        }

        return manual.copy(
            aimX = outAimX,
            aimY = outAimY,
            hasAimInput = hasAim,
            firePrimary = manual.firePrimary || autoFire,
        )
    }

    /**
     * Dedicated BOT AI flight & combat solver.
     * Completely isolated from human player AutoControlSettings (autoAim/autoRoam/autoEvade/autoShoot).
     * Behavior & precision genuinely scale with BotDifficulty:
     * - BEGINNER: gentle patrol & slow turns, low lead, rare missiles/dodges
     * - NORMAL: solid dogfight tracking, heals when low, basic evasion
     * - ADVANCED: predictive lead, item collection, active obstacle & missile dodging
     * - ELITE / NIGHTMARE: crisp intercept dogfighting, boost/roll missile dodge, tactical shields & specials
     */
    fun resolveBotCommand(
        bot: PlaneEntity,
        difficulty: BotDifficulty,
        planes: List<PlaneEntity>,
        projectiles: List<ProjectileEntity>,
        items: List<ItemDropEntity>,
        obstacles: List<ObstacleEntity>,
        worldW: Float,
        worldH: Float,
        cosmicBoss: PlaneEntity?,
        timeSec: Float,
        badakBot: PlaneEntity? = null,
    ): FlightCommand {
        val target = selectPriorityTarget(bot, planes, cosmicBoss, badakBot)
        val evade = computeEvadeVector(
            plane = bot,
            planes = planes,
            projectiles = projectiles,
            obstacles = obstacles,
            worldW = worldW,
            worldH = worldH,
            skill = difficulty.evadeSkill,
            applyWeaveWhenSafe = false,
        )
        val hasThreat = hypot(evade.first, evade.second) > 0.08f
        val evadeWeight = when (difficulty) {
            BotDifficulty.BEGINNER -> 0.55f
            BotDifficulty.NORMAL -> 0.95f
            BotDifficulty.ADVANCED -> 1.30f
            BotDifficulty.ELITE -> 1.55f
            BotDifficulty.NIGHTMARE -> 1.80f
        }

        var steerX = evade.first * evadeWeight
        var steerY = evade.second * evadeWeight

        // Bots NEVER take DIVINE_DROP or EVIL_DROP; item-seeking IQ scales with difficulty
        val itemSeekRange = when (difficulty) {
            BotDifficulty.BEGINNER -> 0f
            BotDifficulty.NORMAL -> 420f
            BotDifficulty.ADVANCED -> 640f
            BotDifficulty.ELITE -> 780f
            BotDifficulty.NIGHTMARE -> 880f
        }
        val desiredItem = if (itemSeekRange > 0f) {
            items.asSequence()
                .filter { it.type.category != ItemCategory.DIVINE && it.type.category != ItemCategory.EVIL }
                .minByOrNull { hypot(it.x - bot.x, it.y - bot.y) }
                ?.takeIf { hypot(it.x - bot.x, it.y - bot.y) < itemSeekRange }
        } else null

        val prioritizeItem = desiredItem != null && (
            (bot.hp / bot.maxHp < 0.55f && desiredItem.type.name.contains("HEALTH")) ||
                (difficulty.ordinal >= BotDifficulty.ADVANCED.ordinal && desiredItem.type == com.example.game.model.ItemType.NAMPAN_MBG) ||
                target == null
            )

        when {
            prioritizeItem && desiredItem != null -> {
                val dx = desiredItem.x - bot.x
                val dy = desiredItem.y - bot.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                steerX += (dx / d) * 1.15f
                steerY += (dy / d) * 1.15f
            }
            target != null -> {
                val dx = target.x - bot.x
                val dy = target.y - bot.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                val nx = dx / d
                val ny = dy / d
                val orbitSign = if ((bot.id.hashCode() and 1) == 0) 1f else -1f
                // Smooth continuous radial control (no sudden velocity flip jitter)
                val idealRange = when {
                    target.isCosmicBoss || target.isBadakTarget -> 320f
                    difficulty == BotDifficulty.BEGINNER -> 460f
                    difficulty == BotDifficulty.NORMAL -> 390f
                    else -> 330f
                }
                val radial = ((d - idealRange) / 240f).coerceIn(-0.65f, 1.0f)
                val strafe = when (difficulty) {
                    BotDifficulty.BEGINNER -> 0.18f
                    BotDifficulty.NORMAL -> 0.35f
                    else -> 0.55f
                }
                steerX += nx * radial + (-ny * orbitSign) * strafe
                steerY += ny * radial + (nx * orbitSign) * strafe
            }
            else -> {
                val dx = bot.roamTargetX - bot.x
                val dy = bot.roamTargetY - bot.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                steerX += dx / d
                steerY += dy / d
            }
        }

        // Smooth obstacle avoidance (ahead-aware)
        for (obs in obstacles) {
            val dx = bot.x - obs.x
            val dy = bot.y - obs.y
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val safeR = obs.radius + bot.radius + 110f
            if (dist < safeR) {
                val push = ((safeR - dist) / safeR) * 2.4f
                steerX += (dx / dist) * push
                steerY += (dy / dist) * push
            }
        }

        // Soft arena border steering
        val margin = 240f
        if (bot.x < margin) steerX += ((margin - bot.x) / margin) * 2.2f
        if (bot.x > worldW - margin) steerX -= ((bot.x - (worldW - margin)) / margin) * 2.2f
        if (bot.y < margin) steerY += ((margin - bot.y) / margin) * 2.2f
        if (bot.y > worldH - margin) steerY -= ((bot.y - (worldH - margin)) / margin) * 2.2f

        val curRad = Math.toRadians(bot.headingDeg.toDouble())
        val curDirX = cos(curRad).toFloat()
        val curDirY = sin(curRad).toFloat()

        val rawLen = hypot(steerX, steerY).coerceAtLeast(0.001f)
        val rawMoveX = steerX / rawLen
        val rawMoveY = steerY / rawLen

        // Blend steering with current heading inversely to difficulty reactionRate for smooth natural flight curves
        val responsiveness = (0.35f + difficulty.reactionRate * 0.65f).coerceIn(0.35f, 1f)
        val blendedMoveX = curDirX * (1f - responsiveness) + rawMoveX * responsiveness
        val blendedMoveY = curDirY * (1f - responsiveness) + rawMoveY * responsiveness
        val blendedLen = hypot(blendedMoveX, blendedMoveY).coerceAtLeast(0.001f)
        val speedCap = when (difficulty) {
            BotDifficulty.BEGINNER -> 0.72f
            BotDifficulty.NORMAL -> 0.85f
            BotDifficulty.ADVANCED -> 0.94f
            BotDifficulty.ELITE, BotDifficulty.NIGHTMARE -> 1.0f
        }
        val finalMoveX = ((blendedMoveX / blendedLen) * speedCap).coerceIn(-1f, 1f)
        val finalMoveY = ((blendedMoveY / blendedLen) * speedCap).coerceIn(-1f, 1f)

        var aimX = finalMoveX
        var aimY = finalMoveY
        var shouldFire = false
        var shouldMissile = false
        var shouldSpecial = false

        if (target != null) {
            val leadFraction = when (difficulty) {
                BotDifficulty.BEGINNER -> 0.20f
                BotDifficulty.NORMAL -> 0.50f
                BotDifficulty.ADVANCED -> 0.78f
                BotDifficulty.ELITE -> 0.92f
                BotDifficulty.NIGHTMARE -> 1.00f
            }
            val directDx = target.x - bot.x
            val directDy = target.y - bot.y
            val directLen = hypot(directDx, directDy).coerceAtLeast(1f)
            val lead = leadVectorToTarget(bot, target, 1200f)
            val ix = (directDx / directLen) * (1f - leadFraction) + lead.first * leadFraction
            val iy = (directDy / directLen) * (1f - leadFraction) + lead.second * leadFraction

            // Difficulty-scaled subtle aim dispersion (Beginner sprays wide, Nightmare is razor sharp)
            val errorSpread = (1f - difficulty.aimAccuracy) * 0.22f
            val seedPhase = timeSec * 2.1f + (bot.id.hashCode() % 13)
            val ax = ix + sin(seedPhase) * errorSpread
            val ay = iy + cos(seedPhase * 1.17f) * errorSpread
            val aLen = hypot(ax, ay).coerceAtLeast(0.001f)
            aimX = ax / aLen
            aimY = ay / aLen

            val dist = hypot(directDx, directDy)
            val facingDot = curDirX * aimX + curDirY * aimY
            val maxEngRange = when (difficulty) {
                BotDifficulty.BEGINNER -> 740f
                BotDifficulty.NORMAL -> 860f
                else -> 1020f
            }
            val alignThreshold = if (difficulty == BotDifficulty.BEGINNER) 0.78f else 0.64f
            if (dist < maxEngRange && facingDot > alignThreshold) {
                val burstCycle = (timeSec * 4.5f + abs(bot.id.hashCode() % 9) * 0.17f) % 1f
                shouldFire = difficulty.fireAggression >= 0.95f || burstCycle <= difficulty.fireAggression
            }
            if (dist < 840f && bot.missiles > 0 && bot.missileCooldownMs <= 0L && difficulty.ordinal >= BotDifficulty.NORMAL.ordinal) {
                shouldMissile = Random.nextFloat() < (0.015f + difficulty.fireAggression * 0.045f)
            }
            if (dist < 620f && bot.specialCooldownMs <= 0L && difficulty.ordinal >= BotDifficulty.ADVANCED.ordinal) {
                shouldSpecial = Random.nextFloat() < (0.01f + difficulty.fireAggression * 0.02f)
            }
        }

        val useDefensiveUtility = difficulty.ordinal >= BotDifficulty.ADVANCED.ordinal
        return FlightCommand(
            moveX = finalMoveX,
            moveY = finalMoveY,
            aimX = aimX,
            aimY = aimY,
            hasAimInput = true,
            firePrimary = shouldFire,
            fireMissile = shouldMissile,
            triggerBoost = (hasThreat && evade.third && difficulty.ordinal >= BotDifficulty.ELITE.ordinal) ||
                (target != null && hypot(target.x - bot.x, target.y - bot.y) > 950f && difficulty.ordinal >= BotDifficulty.ADVANCED.ordinal),
            triggerShield = useDefensiveUtility && bot.hp / bot.maxHp < 0.48f && bot.energy > 35f,
            triggerSpecial = shouldSpecial,
            triggerTransform = false,
            triggerBarrelRoll = hasThreat && evade.third && difficulty.ordinal >= BotDifficulty.ELITE.ordinal,
        )
    }

    private fun computeDivineCommand(
        player: PlaneEntity,
        planes: List<PlaneEntity>,
        projectiles: List<ProjectileEntity>,
        obstacles: List<ObstacleEntity>,
        worldW: Float,
        worldH: Float,
        cosmicBoss: PlaneEntity?,
    ): FlightCommand {
        val target = selectPriorityTarget(player, planes, cosmicBoss)
        val evade = computeEvadeVector(player, planes, projectiles, obstacles, worldW, worldH, 1.0f, applyWeaveWhenSafe = false)
        val hasThreat = hypot(evade.first, evade.second) > 0.25f

        var moveX = evade.first
        var moveY = evade.second
        var aimX = cos(Math.toRadians(player.headingDeg.toDouble())).toFloat()
        var aimY = sin(Math.toRadians(player.headingDeg.toDouble())).toFloat()

        if (target != null) {
            val lead = leadVectorToTarget(player, target, 1400f)
            aimX = lead.first
            aimY = lead.second
            val dist = hypot(target.x - player.x, target.y - player.y)
            val chaseWeight = if (hasThreat) 0.45f else 1.0f
            val idealFactor = if (dist > 340f) 1f else if (dist < 180f) -0.5f else 0.25f
            moveX += lead.first * idealFactor * chaseWeight
            moveY += lead.second * idealFactor * chaseWeight
        }

        val len = hypot(moveX, moveY).coerceAtLeast(0.001f)
        val bestWeapon = if (target != null && hypot(target.x - player.x, target.y - player.y) < 520f) {
            WeaponType.PLASMA_CANNON
        } else {
            WeaponType.LASER
        }

        return FlightCommand(
            moveX = (moveX / len).coerceIn(-1f, 1f),
            moveY = (moveY / len).coerceIn(-1f, 1f),
            aimX = aimX,
            aimY = aimY,
            hasAimInput = true,
            firePrimary = target != null,
            fireMissile = target != null && player.missileCooldownMs <= 0L,
            triggerBoost = true,
            triggerShield = player.shieldRemainingMs <= 0L,
            triggerSpecial = target != null && player.specialCooldownMs <= 0L,
            triggerBarrelRoll = evade.third,
            overrideWeapon = bestWeapon,
        )
    }

    private fun computeSmartRoamCommand(
        plane: PlaneEntity,
        planes: List<PlaneEntity>,
        projectiles: List<ProjectileEntity>,
        items: List<ItemDropEntity>,
        obstacles: List<ObstacleEntity>,
        worldW: Float,
        worldH: Float,
        cosmicBoss: PlaneEntity?,
        allowDivineOrEvil: Boolean,
        skill: Float,
        aimAssistFraction: Float,
        shootIntensityFraction: Float,
        timeSec: Float,
        manualExtras: FlightCommand,
        evadeSkill: Float = skill,
    ): FlightCommand {
        val evade = computeEvadeVector(
            plane = plane,
            planes = planes,
            projectiles = projectiles,
            obstacles = obstacles,
            worldW = worldW,
            worldH = worldH,
            skill = evadeSkill,
            applyWeaveWhenSafe = false,
        )
        val target = selectPriorityTarget(plane, planes, cosmicBoss)

        // Regular item seeking when safe (bots ignore DIVINE_DROP and EVIL_DROP)
        val desiredItem = items
            .filter { item ->
                allowDivineOrEvil || (item.type.category != ItemCategory.DIVINE && item.type.category != ItemCategory.EVIL)
            }
            .minByOrNull { hypot(it.x - plane.x, it.y - plane.y) }
            ?.takeIf { hypot(it.x - plane.x, it.y - plane.y) < 760f }

        var steerX = evade.first * 1.45f
        var steerY = evade.second * 1.45f

        when {
            desiredItem != null && (plane.hp / plane.maxHp < 0.7f || target == null) -> {
                val dx = desiredItem.x - plane.x
                val dy = desiredItem.y - plane.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                steerX += (dx / d) * 1.1f
                steerY += (dy / d) * 1.1f
            }
            target != null -> {
                val dx = target.x - plane.x
                val dy = target.y - plane.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                val nx = dx / d
                val ny = dy / d
                val orbitSign = if ((plane.id.hashCode() and 1) == 0) 1f else -1f
                val radial = ((d - 340f) / 240f).coerceIn(-0.65f, 1.0f)
                steerX += nx * radial + (-ny * orbitSign) * 0.55f
                steerY += ny * radial + (nx * orbitSign) * 0.55f
            }
            else -> {
                val dx = plane.roamTargetX - plane.x
                val dy = plane.roamTargetY - plane.y
                val d = hypot(dx, dy).coerceAtLeast(1f)
                steerX += dx / d
                steerY += dy / d
            }
        }

        // Obstacle repulsion
        for (obs in obstacles) {
            val dx = plane.x - obs.x
            val dy = plane.y - obs.y
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val safeR = obs.radius + plane.radius + 95f
            if (dist < safeR) {
                val push = ((safeR - dist) / safeR) * 2.2f
                steerX += (dx / dist) * push
                steerY += (dy / dist) * push
            }
        }

        // Soft arena border steering
        val margin = 240f
        if (plane.x < margin) steerX += (margin - plane.x) / margin * 2f
        if (plane.x > worldW - margin) steerX -= (plane.x - (worldW - margin)) / margin * 2f
        if (plane.y < margin) steerY += (margin - plane.y) / margin * 2f
        if (plane.y > worldH - margin) steerY -= (plane.y - (worldH - margin)) / margin * 2f

        val steerLen = hypot(steerX, steerY).coerceAtLeast(0.001f)
        val finalMoveX = (steerX / steerLen).coerceIn(-1f, 1f)
        val finalMoveY = (steerY / steerLen).coerceIn(-1f, 1f)

        var aimX = finalMoveX
        var aimY = finalMoveY
        var shouldFire = false
        var shouldMissile = false
        var shouldSpecial = false

        if (target != null) {
            val lead = leadVectorToTarget(plane, target, 1180f)
            val jitter = (1f - aimAssistFraction) * 0.14f
            val jx = lead.first + sin(timeSec * 3.1f + plane.id.hashCode()) * jitter
            val jy = lead.second + cos(timeSec * 3.5f + plane.id.hashCode()) * jitter
            val jLen = hypot(jx, jy).coerceAtLeast(0.001f)
            aimX = jx / jLen
            aimY = jy / jLen

            val dist = hypot(target.x - plane.x, target.y - plane.y)
            val curRad = Math.toRadians(plane.headingDeg.toDouble())
            val facingDot = cos(curRad).toFloat() * aimX + sin(curRad).toFloat() * aimY
            if (dist < 980f && facingDot > 0.62f) {
                val cycle = (timeSec * 10f + abs(plane.id.hashCode() % 7) * 0.13f) % 1f
                shouldFire = shootIntensityFraction >= 0.95f || cycle <= shootIntensityFraction
            }
            if (dist < 820f && plane.missiles > 0 && plane.missileCooldownMs <= 0L && skill >= 0.45f) {
                shouldMissile = Random.nextFloat() < (0.04f + skill * 0.08f)
            }
            if (dist < 620f && plane.specialCooldownMs <= 0L && skill >= 0.65f) {
                shouldSpecial = Random.nextFloat() < 0.025f
            }
        }

        return FlightCommand(
            moveX = finalMoveX,
            moveY = finalMoveY,
            aimX = aimX,
            aimY = aimY,
            hasAimInput = true,
            firePrimary = manualExtras.firePrimary || shouldFire,
            fireMissile = manualExtras.fireMissile || shouldMissile,
            triggerBoost = manualExtras.triggerBoost || evade.third,
            triggerShield = manualExtras.triggerShield || (plane.hp / plane.maxHp < 0.45f && plane.energy > 35f),
            triggerSpecial = manualExtras.triggerSpecial || shouldSpecial,
            triggerTransform = manualExtras.triggerTransform,
            triggerBarrelRoll = manualExtras.triggerBarrelRoll || evade.third,
        )
    }

    /**
     * Returns Triple(avoidanceX, avoidanceY, urgentThreatDetected)
     */
    private fun computeEvadeVector(
        plane: PlaneEntity,
        planes: List<PlaneEntity>,
        projectiles: List<ProjectileEntity>,
        obstacles: List<ObstacleEntity>,
        worldW: Float,
        worldH: Float,
        skill: Float,
        applyWeaveWhenSafe: Boolean = true,
    ): Triple<Float, Float, Boolean> {
        var ax = 0f
        var ay = 0f
        var urgent = false

        // 1. Incoming enemy projectiles & missiles
        for (proj in projectiles) {
            if (proj.ownerId == plane.id) continue
            if (plane.team != 0 && proj.ownerTeam == plane.team) continue
            val dx = plane.x - proj.x
            val dy = plane.y - proj.y
            val dist = hypot(dx, dy)
            val detectRange = if (proj.weaponType.isMissile) 420f else 280f
            if (dist > detectRange) continue

            // Check if projectile is heading toward plane
            val pSpd = hypot(proj.vx, proj.vy).coerceAtLeast(1f)
            val pnx = proj.vx / pSpd
            val pny = proj.vy / pSpd
            val approach = (dx * pnx + dy * pny) / dist.coerceAtLeast(1f)
            if (approach > 0.35f) {
                val perpX = -pny
                val perpY = pnx
                val side = if (dx * perpX + dy * perpY >= 0f) 1f else -1f
                val weight = ((detectRange - dist) / detectRange) * (1.8f + skill)
                ax += perpX * side * weight + (dx / dist.coerceAtLeast(1f)) * 0.4f
                ay += perpY * side * weight + (dy / dist.coerceAtLeast(1f)) * 0.4f
                if (dist < 170f) urgent = true
            }
        }

        // 2. Plane-to-plane collision avoidance
        for (other in planes) {
            if (!other.alive || other.id == plane.id) continue
            val dx = plane.x - other.x
            val dy = plane.y - other.y
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val minSep = plane.radius + other.radius + 90f
            if (dist < minSep) {
                val w = (minSep - dist) / minSep * 1.7f
                ax += (dx / dist) * w
                ay += (dy / dist) * w
            }
        }

        // 3. Obstacle avoidance
        for (obs in obstacles) {
            val dx = plane.x - obs.x
            val dy = plane.y - obs.y
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val safeR = obs.radius + plane.radius + 115f
            if (dist < safeR) {
                val w = (safeR - dist) / safeR * 2.4f
                ax += (dx / dist) * w
                ay += (dy / dist) * w
                if (dist < obs.radius + plane.radius + 45f) urgent = true
            }
        }

        // 4. Arena bounds avoidance
        val pad = 210f
        if (plane.x < pad) ax += 1.6f
        if (plane.x > worldW - pad) ax -= 1.6f
        if (plane.y < pad) ay += 1.6f
        if (plane.y > worldH - pad) ay -= 1.6f

        val len = hypot(ax, ay)
        if (len < 0.05f) {
            if (applyWeaveWhenSafe) {
                val angle = atan2(worldH * 0.5f - plane.y, worldW * 0.5f - plane.x) + 0.85f
                ax = cos(angle)
                ay = sin(angle)
            } else {
                return Triple(0f, 0f, false)
            }
        } else {
            ax /= len
            ay /= len
        }
        return Triple(ax.coerceIn(-1f, 1f), ay.coerceIn(-1f, 1f), urgent)
    }

    fun selectPriorityTarget(
        self: PlaneEntity,
        planes: List<PlaneEntity>,
        cosmicBoss: PlaneEntity?,
        badakBot: PlaneEntity? = null,
    ): PlaneEntity? {
        // EVIL DROP RULE: During Cosmic Boss event, ALL other human players AND ALL bots MUST target the Boss!
        if (cosmicBoss != null && cosmicBoss.alive && cosmicBoss.id != self.id) {
            return cosmicBoss
        }
        // NAMPAN MBG BOT RULE: When a BOT picks up Nampan MBG, it turns into Badak Jet and ALL other BOTs target it!
        if (!self.isHuman && badakBot != null && badakBot.alive && badakBot.id != self.id) {
            return badakBot
        }
        return planes
            .asSequence()
            .filter { other ->
                other.alive &&
                    other.id != self.id &&
                    (self.team == 0 || other.team != self.team)
            }
            .minByOrNull { other ->
                hypot(other.x - self.x, other.y - self.y)
            }
    }

    private fun leadVectorToTarget(
        shooter: PlaneEntity,
        target: PlaneEntity,
        projSpeed: Float,
    ): Pair<Float, Float> {
        val dx = target.x - shooter.x
        val dy = target.y - shooter.y
        val dist = hypot(dx, dy).coerceAtLeast(1f)
        val t = (dist / projSpeed.coerceAtLeast(250f)).coerceAtMost(0.85f)
        val px = (target.x + target.vx * t) - shooter.x
        val py = (target.y + target.vy * t) - shooter.y
        val pLen = hypot(px, py).coerceAtLeast(1f)
        return (px / pLen) to (py / pLen)
    }
}
