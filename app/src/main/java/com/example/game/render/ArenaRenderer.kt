package com.example.game.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.game.engine.GameEngine
import com.example.game.engine.ParticleKind
import com.example.game.engine.TerrainBundle
import com.example.game.model.AircraftCatalog
import com.example.game.model.ArenaId
import com.example.game.model.DamageStage
import com.example.game.model.GameMode
import com.example.game.model.GraphicsQuality
import com.example.game.model.ItemCategory
import com.example.game.model.ItemDropEntity
import com.example.game.model.ItemType
import com.example.game.model.PlaneEntity
import com.example.game.model.TransformForm
import com.example.game.model.WeaponType
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

object ArenaRenderer {

    fun DrawScope.renderArena(
        engine: GameEngine,
        terrain: TerrainBundle,
        atlas: AircraftSpriteAtlas,
        quality: GraphicsQuality,
        animTimeSec: Float,
    ) {
        val viewW = size.width
        val viewH = size.height
        val shakeX = if (engine.cameraShake > 0.2f) (Random.nextFloat() - 0.5f) * engine.cameraShake else 0f
        val shakeY = if (engine.cameraShake > 0.2f) (Random.nextFloat() - 0.5f) * engine.cameraShake else 0f
        val camLeft = engine.cameraX - viewW * 0.5f + shakeX
        val camTop = engine.cameraY - viewH * 0.5f + shakeY

        // Layer 1: Deep parallax backdrop
        drawRect(color = Color(0xFF040812))

        withTransform({
            translate(left = -camLeft, top = -camTop)
        }) {
            // Layer 2: High-resolution heightmap + normal-shaded terrain stretched across arena world
            drawImage(
                image = terrain.imageBitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(terrain.texSize, terrain.texSize),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(engine.worldW.toInt(), engine.worldH.toInt()),
            )

            // Layer 3: Animated biome details (waves, lava glow, neon grid, portal distortion)
            drawArenaAtmosphericDetails(engine.config.arena, engine.worldW, engine.worldH, animTimeSec)

            // Layer 4: Arena border & Battle Royale storm ring
            drawRect(
                color = Color(0x8800E5FF),
                topLeft = Offset(12f, 12f),
                size = Size(engine.worldW - 24f, engine.worldH - 24f),
                style = Stroke(width = 6f),
            )
            if (engine.config.mode == GameMode.BATTLE_ROYALE) {
                drawCircle(
                    color = Color(0xAAFF2E54),
                    radius = engine.battleRoyaleRadius,
                    center = Offset(engine.worldW * 0.5f, engine.worldH * 0.5f),
                    style = Stroke(width = 8f),
                )
            }

            // Layer 5: Obstacles with directional cast shadows & topographic rings
            for (obs in engine.obstacles) {
                if (!isVisible(obs.x, obs.y, obs.radius + 80f, camLeft, camTop, viewW, viewH)) continue
                drawCircle(
                    color = Color(0x55000000),
                    radius = obs.radius * 1.12f,
                    center = Offset(obs.x + 22f, obs.y + 24f),
                )
                val obsColor = when (engine.config.arena) {
                    ArenaId.MOUNTAIN_WARFARE -> Color(0xFF607078)
                    ArenaId.TROPICAL_ISLAND -> Color(0xFF3E6B48)
                    ArenaId.NEON_MEGACITY -> Color(0xFF1F2B47)
                    ArenaId.VOLCANIC_HELL -> Color(0xFF2B1C1E)
                    ArenaId.ARCTIC_STORM -> Color(0xFFCDE9F8)
                    ArenaId.DESERT_WARZONE -> Color(0xFFB57249)
                    ArenaId.GRAVITY_ANOMALY -> Color(0xFF53408C)
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(obsColor.copy(alpha = 0.98f), obsColor.copy(alpha = 0.72f), Color(0xFF0A0F1A)),
                        center = Offset(obs.x - obs.radius * 0.25f, obs.y - obs.radius * 0.25f),
                        radius = obs.radius * 1.2f,
                    ),
                    radius = obs.radius,
                    center = Offset(obs.x, obs.y),
                )
                drawCircle(
                    color = if (engine.config.arena == ArenaId.NEON_MEGACITY || engine.config.arena == ArenaId.GRAVITY_ANOMALY) {
                        Color(0xAA00E5FF)
                    } else {
                        Color(0x44FFFFFF)
                    },
                    radius = obs.radius * 0.72f,
                    center = Offset(obs.x, obs.y),
                    style = Stroke(width = 2.5f),
                )
            }

            // Layer 6: Hazard zones (Black Hole, Orbital Strike, EMP, Lightning)
            for (hz in engine.hazards) {
                if (!isVisible(hz.x, hz.y, hz.radius + 60f, camLeft, camTop, viewW, viewH)) continue
                when (hz.type) {
                    WeaponType.BLACK_HOLE -> {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF000000), Color(0xCC6200EA), Color(0x0000E5FF)),
                                center = Offset(hz.x, hz.y),
                                radius = hz.radius,
                            ),
                            radius = hz.radius,
                            center = Offset(hz.x, hz.y),
                        )
                        rotate(degrees = animTimeSec * 160f, pivot = Offset(hz.x, hz.y)) {
                            drawCircle(
                                color = Color(0xAAB388FF),
                                radius = hz.radius * 0.65f,
                                center = Offset(hz.x, hz.y),
                                style = Stroke(width = 4f),
                            )
                        }
                    }
                    WeaponType.EMP, WeaponType.LIGHTNING -> {
                        drawCircle(
                            color = Color(0x4400E5FF),
                            radius = hz.radius,
                            center = Offset(hz.x, hz.y),
                        )
                        drawCircle(
                            color = Color(0xFF80D8FF),
                            radius = hz.radius,
                            center = Offset(hz.x, hz.y),
                            style = Stroke(width = 5f),
                        )
                    }
                    else -> {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xEEFFFFFF), Color(0xBB00E5FF), Color.Transparent),
                                center = Offset(hz.x, hz.y),
                                radius = hz.radius,
                            ),
                            radius = hz.radius,
                            center = Offset(hz.x, hz.y),
                        )
                    }
                }
            }

            // Layer 7: Item Drops (Regular, Rare, Anomaly, NAMPAN_MBG Magnetic, DIVINE, EVIL)
            for (item in engine.items) {
                if (!isVisible(item.x, item.y, 70f, camLeft, camTop, viewW, viewH)) continue
                drawItemDrop(item, atlas, animTimeSec)
            }

            // Layer 8: Shockwaves & Pooled Particles
            for (sw in engine.particlePool.shockwaves) {
                if (!sw.active) continue
                if (!isVisible(sw.x, sw.y, sw.maxRadius, camLeft, camTop, viewW, viewH)) continue
                val r = sw.maxRadius * sw.progress
                val alpha = (1f - sw.progress).coerceIn(0f, 1f)
                drawCircle(
                    color = Color(sw.colorArgb).copy(alpha = alpha),
                    radius = r,
                    center = Offset(sw.x, sw.y),
                    style = Stroke(width = sw.strokeWidth * (1f - sw.progress * 0.5f)),
                )
            }

            val pLimit = engine.particlePool.activeLimit.coerceAtMost(engine.particlePool.capacity)
            for (i in 0 until pLimit) {
                val p = engine.particlePool.particles[i]
                if (!p.active) continue
                if (!isVisible(p.x, p.y, 40f, camLeft, camTop, viewW, viewH)) continue
                val t = (p.lifeSec / p.maxLifeSec).coerceIn(0f, 1f)
                val curSize = p.size + (p.endSize - p.size) * t
                val alpha = (1f - t).coerceIn(0f, 1f)
                val col = Color(p.colorArgb).copy(alpha = alpha)
                if (p.kind == ParticleKind.DEBRIS) {
                    rotate(degrees = p.rotationDeg, pivot = Offset(p.x, p.y)) {
                        drawRect(
                            color = col,
                            topLeft = Offset(p.x - curSize * 0.5f, p.y - curSize * 0.5f),
                            size = Size(curSize, curSize * 0.55f),
                        )
                    }
                } else {
                    drawCircle(
                        color = col,
                        radius = curSize.coerceAtLeast(1f),
                        center = Offset(p.x, p.y),
                    )
                }
            }

            // Layer 9: Projectiles & Weapon Glare
            for (proj in engine.projectiles) {
                if (!isVisible(proj.x, proj.y, 50f, camLeft, camTop, viewW, viewH)) continue
                val col = Color(proj.colorArgb)
                if (quality.enableBloom) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(col.copy(alpha = 0.65f), Color.Transparent),
                            center = Offset(proj.x, proj.y),
                            radius = proj.radius * 3.2f,
                        ),
                        radius = proj.radius * 3.2f,
                        center = Offset(proj.x, proj.y),
                        blendMode = BlendMode.Plus,
                    )
                }
                if (proj.weaponType == WeaponType.NAMPAN_MBG_CANNON) {
                    val trayBmp = atlas.getMbgTraySprite()
                    val traySize = 42
                    val halfTray = traySize / 2
                    rotate(degrees = proj.headingDeg + 90f, pivot = Offset(proj.x, proj.y)) {
                        if (trayBmp != null) {
                            drawImage(
                                image = trayBmp,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(trayBmp.width, trayBmp.height),
                                dstOffset = IntOffset((proj.x - halfTray).toInt(), (proj.y - halfTray).toInt()),
                                dstSize = IntSize(traySize, traySize),
                            )
                        } else {
                            drawCircle(color = Color(0xFFFFD54F), radius = proj.radius, center = Offset(proj.x, proj.y))
                        }
                    }
                } else if (proj.weaponType == WeaponType.LASER || proj.weaponType == WeaponType.MEGA_LASER) {
                    val rad = Math.toRadians(proj.headingDeg.toDouble())
                    val tailX = proj.x - cos(rad).toFloat() * 34f
                    val tailY = proj.y - sin(rad).toFloat() * 34f
                    drawLine(
                        color = col,
                        start = Offset(tailX, tailY),
                        end = Offset(proj.x, proj.y),
                        strokeWidth = proj.radius * 0.9f,
                    )
                } else {
                    drawCircle(
                        color = col,
                        radius = proj.radius,
                        center = Offset(proj.x, proj.y),
                    )
                }
            }

            // Layer 10: Aircraft Shadows + Authentic Sprites + Divine/Evil/Transform Auras + HP Bars
            for (plane in engine.planes) {
                if (!plane.alive) continue
                if (!isVisible(plane.x, plane.y, 140f, camLeft, camTop, viewW, viewH)) continue
                drawPlane(plane, atlas, quality, animTimeSec)
            }

            // Target Lock reticle for local player
            val local = engine.planes.firstOrNull { it.isLocalPlayer }
            val locked = local?.lockedTargetId?.let { id -> engine.planes.firstOrNull { it.id == id && it.alive } }
            if (locked != null) {
                rotate(degrees = animTimeSec * 90f, pivot = Offset(locked.x, locked.y)) {
                    drawCircle(
                        color = Color(0xCCFF2E54),
                        radius = locked.radius + 18f,
                        center = Offset(locked.x, locked.y),
                        style = Stroke(width = 3f),
                    )
                }
            }
        }

        // Layer 11: Parallax Atmospheric Clouds / Fog / Weather Overlay (screen space)
        if (quality.enableFog) {
            drawWeatherAndFogOverlay(engine.config.arena, viewW, viewH, camLeft, camTop, animTimeSec)
        }
    }

    private fun DrawScope.drawPlane(
        plane: PlaneEntity,
        atlas: AircraftSpriteAtlas,
        quality: GraphicsQuality,
        animTimeSec: Float,
    ) {
        val spec = AircraftCatalog.get(plane.aircraftId)
        val spriteSize = (plane.radius * 2.35f).toInt().coerceAtLeast(48)
        val half = spriteSize / 2f

        // 1. Directional ground shadow
        drawCircle(
            color = Color(0x50000000),
            radius = plane.radius * 0.85f,
            center = Offset(plane.x + 24f, plane.y + 28f),
        )

        // 2. Divine Golden Aura + Energy Wings
        if (plane.isDivineActive) {
            val pulse = 1f + sin(animTimeSec * 18f) * 0.14f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xBBFFD54F), Color(0x66FFEA00), Color.Transparent),
                    center = Offset(plane.x, plane.y),
                    radius = plane.radius * 2.6f * pulse,
                ),
                radius = plane.radius * 2.6f * pulse,
                center = Offset(plane.x, plane.y),
                blendMode = if (quality.enableBloom) BlendMode.Plus else BlendMode.SrcOver,
            )
            // Radiant divine wings
            rotate(degrees = plane.headingDeg + 90f, pivot = Offset(plane.x, plane.y)) {
                val wingPath = Path().apply {
                    moveTo(plane.x - plane.radius * 2.1f, plane.y + 10f)
                    lineTo(plane.x, plane.y - plane.radius * 0.6f)
                    lineTo(plane.x + plane.radius * 2.1f, plane.y + 10f)
                }
                drawPath(wingPath, color = Color(0xDDFFE57F), style = Stroke(width = 6f))
            }
        }

        // 3. EVIL COSMIC BOSS Black-Crimson Aura + Red Lightning
        if (plane.isCosmicBoss) {
            val pulse = 1f + sin(animTimeSec * 22f) * 0.18f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xDD140005), Color(0xAAFF1744), Color.Transparent),
                    center = Offset(plane.x, plane.y),
                    radius = plane.radius * 2.5f * pulse,
                ),
                radius = plane.radius * 2.5f * pulse,
                center = Offset(plane.x, plane.y),
            )
            rotate(degrees = -animTimeSec * 150f, pivot = Offset(plane.x, plane.y)) {
                drawCircle(
                    color = Color(0xEEFF1744),
                    radius = plane.radius * 1.45f,
                    center = Offset(plane.x, plane.y),
                    style = Stroke(width = 5f),
                )
            }
        }

        // 4. Anomaly transformation distinct visual overlays
        if (plane.transformForm != TransformForm.NONE) {
            val auraColor = when (plane.transformForm) {
                TransformForm.UFO_FORM -> Color(0xAA00E5FF)
                TransformForm.BOAT_FORM -> Color(0xAA40C4FF)
                TransformForm.CAT_FORM -> Color(0xAAFF80AB)
                TransformForm.CHAOS_FORM -> Color.hsv((animTimeSec * 260f) % 360f, 0.9f, 1f).copy(alpha = 0.7f)
                else -> Color(0xAAB388FF)
            }
            drawCircle(
                color = auraColor,
                radius = plane.radius * 1.35f,
                center = Offset(plane.x, plane.y),
                style = Stroke(width = 4f),
            )
        }

        // 4b. Badak Target Bot Highlight Ring (when BOT picked up Nampan MBG)
        if (plane.isBadakTarget) {
            val pulse = 1f + sin(animTimeSec * 20f) * 0.14f
            drawCircle(
                color = Color(0xCCFF6D00),
                radius = plane.radius * 1.55f * pulse,
                center = Offset(plane.x, plane.y),
                style = Stroke(width = 5f),
            )
        }

        // 5. Authentic PNG Aircraft Sprite (or Badak Jet when transformed by Nampan MBG)
        val bitmap = if (plane.isBadakTarget) {
            atlas.getBadakSprite() ?: atlas.get(plane.aircraftId)
        } else {
            atlas.get(plane.aircraftId)
        }
        val rollSquash = if (plane.barrelRollRemainingMs > 0L) {
            0.35f + 0.65f * abs(cos(plane.barrelRollRemainingMs / 45f))
        } else 1f

        val tintFilter = when {
            plane.isCosmicBoss -> ColorFilter.tint(Color(0x66FF1744), BlendMode.SrcAtop)
            plane.isDivineActive -> ColorFilter.tint(Color(0x44FFD54F), BlendMode.SrcAtop)
            plane.skinId == "CRIMSON_ACE" -> ColorFilter.tint(Color(0x33FF5252), BlendMode.SrcAtop)
            plane.skinId == "COBALT_STEALTH" -> ColorFilter.tint(Color(0x3300B0FF), BlendMode.SrcAtop)
            plane.skinId == "GOLD_ELITE" -> ColorFilter.tint(Color(0x33FFD740), BlendMode.SrcAtop)
            else -> null
        }

        val rotOffset = if (plane.isBadakTarget) 0f else spec.baseRotationOffsetDeg
        withTransform({
            rotate(degrees = plane.headingDeg + 90f + rotOffset, pivot = Offset(plane.x, plane.y))
            scale(scaleX = rollSquash, scaleY = 1f, pivot = Offset(plane.x, plane.y))
        }) {
            if (bitmap != null) {
                drawImage(
                    image = bitmap,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bitmap.width, bitmap.height),
                    dstOffset = IntOffset((plane.x - half).toInt(), (plane.y - half).toInt()),
                    dstSize = IntSize(spriteSize, spriteSize),
                    colorFilter = tintFilter,
                )
            } else {
                drawCircle(color = spec.accentColor, radius = plane.radius, center = Offset(plane.x, plane.y))
            }
        }

        // 6. Energy Shield Bubble
        if (plane.shieldRemainingMs > 0L) {
            drawCircle(
                color = Color(0x5500E676),
                radius = plane.radius * 1.35f,
                center = Offset(plane.x, plane.y),
            )
            drawCircle(
                color = Color(0xEE00E676),
                radius = plane.radius * 1.35f,
                center = Offset(plane.x, plane.y),
                style = Stroke(width = 3.5f),
            )
        }

        // 7. Drone Companion
        if (plane.droneRemainingMs > 0L) {
            val dx = plane.x + cos(animTimeSec * 4.5f) * (plane.radius + 26f)
            val dy = plane.y + sin(animTimeSec * 4.5f) * (plane.radius + 26f)
            drawCircle(color = Color(0xFF00E5FF), radius = 8f, center = Offset(dx, dy))
        }

        // 8. Overhead Compact Health & Armor Bar
        val barW = 58f
        val barX = plane.x - barW * 0.5f
        val barY = plane.y - plane.radius - 18f
        drawRect(color = Color(0xAA0A0F1A), topLeft = Offset(barX - 1f, barY - 1f), size = Size(barW + 2f, 8f))
        val hpFrac = (plane.hp / plane.maxHp).coerceIn(0f, 1f)
        val hpColor = when (plane.damageStage) {
            DamageStage.HEALTHY -> if (plane.isLocalPlayer) Color(0xFF00E676) else Color(0xFF40C4FF)
            DamageStage.DAMAGED -> Color(0xFFFFD54F)
            DamageStage.CRITICAL, DamageStage.DESTROYED -> Color(0xFFFF2E54)
        }
        drawRect(color = hpColor, topLeft = Offset(barX, barY), size = Size(barW * hpFrac, 6f))
    }

    private fun DrawScope.drawItemDrop(
        item: ItemDropEntity,
        atlas: AircraftSpriteAtlas,
        animTimeSec: Float,
    ) {
        val pulse = 1f + sin(animTimeSec * 6f + item.pulsePhase) * 0.16f
        if (item.type == ItemType.NAMPAN_MBG) {
            // Magnetic Nampan MBG Drop with pulsing magnetic rings + authentic MBG tray icon
            val magPulse = (animTimeSec * 1.8f) % 1f
            drawCircle(
                color = Color(0x88FFD54F).copy(alpha = 1f - magPulse),
                radius = 24f + magPulse * 38f,
                center = Offset(item.x, item.y),
                style = Stroke(width = 3f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xBBFFD54F), Color(0x44FF9100), Color.Transparent),
                    center = Offset(item.x, item.y),
                    radius = 38f * pulse,
                ),
                radius = 38f * pulse,
                center = Offset(item.x, item.y),
            )
            val trayBmp = atlas.getMbgTraySprite()
            if (trayBmp != null) {
                val sz = (46f * pulse).toInt()
                val h = sz / 2
                drawImage(
                    image = trayBmp,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(trayBmp.width, trayBmp.height),
                    dstOffset = IntOffset((item.x - h).toInt(), (item.y - h).toInt()),
                    dstSize = IntSize(sz, sz),
                )
            } else {
                drawCircle(color = Color(0xFFFFD54F), radius = 14f * pulse, center = Offset(item.x, item.y))
            }
            return
        }

        val color = when (item.type.category) {
            ItemCategory.REGULAR -> Color(0xFF00E676)
            ItemCategory.RARE -> Color(0xFF00E5FF)
            ItemCategory.ANOMALY -> Color(0xFFB388FF)
            ItemCategory.DIVINE -> Color(0xFFFFD54F)
            ItemCategory.EVIL -> Color(0xFFFF1744)
        }
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.85f), color.copy(alpha = 0.25f), Color.Transparent),
                center = Offset(item.x, item.y),
                radius = 34f * pulse,
            ),
            radius = 34f * pulse,
            center = Offset(item.x, item.y),
        )
        drawCircle(
            color = color,
            radius = 14f * pulse,
            center = Offset(item.x, item.y),
            style = Stroke(width = if (item.type.category == ItemCategory.DIVINE || item.type.category == ItemCategory.EVIL) 4.5f else 2.5f),
        )
        drawCircle(color = Color.White, radius = 6f, center = Offset(item.x, item.y))
    }

    private fun DrawScope.drawArenaAtmosphericDetails(
        arena: ArenaId,
        worldW: Float,
        worldH: Float,
        animTimeSec: Float,
    ) {
        when (arena) {
            ArenaId.TROPICAL_ISLAND -> {
                val r = 780f + sin(animTimeSec * 1.4f) * 28f
                drawCircle(
                    color = Color(0x33FFFFFF),
                    radius = r,
                    center = Offset(worldW * 0.5f, worldH * 0.5f),
                    style = Stroke(width = 6f),
                )
            }
            ArenaId.GRAVITY_ANOMALY -> {
                rotate(degrees = animTimeSec * 25f, pivot = Offset(worldW * 0.5f, worldH * 0.5f)) {
                    drawCircle(
                        color = Color(0x44B388FF),
                        radius = 480f,
                        center = Offset(worldW * 0.5f, worldH * 0.5f),
                        style = Stroke(width = 8f),
                    )
                }
            }
            ArenaId.VOLCANIC_HELL -> {
                val glowAlpha = 0.14f + 0.06f * sin(animTimeSec * 3f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFF6D00).copy(alpha = glowAlpha), Color.Transparent),
                        center = Offset(worldW * 0.5f, worldH * 0.5f),
                        radius = 600f,
                    ),
                    radius = 600f,
                    center = Offset(worldW * 0.5f, worldH * 0.5f),
                )
            }
            else -> {}
        }
    }

    private fun DrawScope.drawWeatherAndFogOverlay(
        arena: ArenaId,
        viewW: Float,
        viewH: Float,
        camLeft: Float,
        camTop: Float,
        animTimeSec: Float,
    ) {
        // Subtle parallax drifting cloud wisps / weather haze
        val fogColor = when (arena) {
            ArenaId.ARCTIC_STORM -> Color(0x28E1F5FE)
            ArenaId.DESERT_WARZONE -> Color(0x24FFE0B2)
            ArenaId.VOLCANIC_HELL -> Color(0x22FF5722)
            ArenaId.NEON_MEGACITY -> Color(0x1800E5FF)
            ArenaId.GRAVITY_ANOMALY -> Color(0x20B388FF)
            else -> Color(0x1CFFFFFF)
        }
        for (i in 0..4) {
            val px = ((i * 520f + animTimeSec * (28f + i * 7f) - camLeft * 0.35f) % (viewW + 400f)) - 200f
            val py = ((i * 340f - camTop * 0.35f) % (viewH + 300f)) - 150f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(fogColor, Color.Transparent),
                    center = Offset(px, py),
                    radius = 220f,
                ),
                radius = 220f,
                center = Offset(px, py),
            )
        }
    }

    private fun isVisible(
        x: Float,
        y: Float,
        margin: Float,
        camLeft: Float,
        camTop: Float,
        viewW: Float,
        viewH: Float,
    ): Boolean {
        return x + margin >= camLeft &&
            x - margin <= camLeft + viewW &&
            y + margin >= camTop &&
            y - margin <= camTop + viewH
    }

    fun DrawScope.renderRadarMinimap(engine: GameEngine) {
        val w = size.width
        val h = size.height
        drawRect(color = Color(0xBB071022))
        drawRect(color = Color(0x8800E5FF), style = Stroke(width = 2f))

        val sx = w / engine.worldW
        val sy = h / engine.worldH

        for (obs in engine.obstacles) {
            drawCircle(
                color = Color(0x6678909C),
                radius = (obs.radius * sx).coerceAtLeast(2f),
                center = Offset(obs.x * sx, obs.y * sy),
            )
        }
        for (item in engine.items) {
            val col = when (item.type.category) {
                ItemCategory.DIVINE -> Color(0xFFFFD54F)
                ItemCategory.EVIL -> Color(0xFFFF1744)
                ItemCategory.ANOMALY -> Color(0xFFB388FF)
                ItemCategory.RARE -> Color(0xFF00E5FF)
                ItemCategory.REGULAR -> Color(0xFF00E676)
            }
            drawCircle(color = col, radius = 2.4f, center = Offset(item.x * sx, item.y * sy))
        }
        for (p in engine.planes) {
            if (!p.alive) continue
            val col = when {
                p.isLocalPlayer -> Color(0xFF00E5FF)
                p.isCosmicBoss || p.isBotBoss -> Color(0xFFFF1744)
                p.team == 1 -> Color(0xFF40C4FF)
                else -> Color(0xFFFF9100)
            }
            drawCircle(
                color = col,
                radius = if (p.isLocalPlayer || p.isCosmicBoss) 4.2f else 3f,
                center = Offset(p.x * sx, p.y * sy),
            )
        }
    }

    private fun abs(v: Float): Float = if (v < 0f) -v else v
}
