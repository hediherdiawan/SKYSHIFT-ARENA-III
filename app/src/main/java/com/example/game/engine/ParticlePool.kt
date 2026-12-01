package com.example.game.engine

import com.example.game.model.ShockwaveEffect
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class ParticleKind {
    THRUSTER,
    SMOKE,
    FIRE,
    SPARK,
    PLASMA,
    DEBRIS,
    GLOW,
    ELECTRIC,
    DIVINE_GOLD,
    EVIL_CRIMSON,
}

class PooledParticle {
    var active: Boolean = false
    var kind: ParticleKind = ParticleKind.SPARK
    var x: Float = 0f
    var y: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var size: Float = 4f
    var endSize: Float = 1f
    var lifeSec: Float = 0f
    var maxLifeSec: Float = 0.5f
    var colorArgb: Long = 0xFFFFFFFFL
    var rotationDeg: Float = 0f
    var spinDegPerSec: Float = 0f
}

class ParticlePool(val capacity: Int = 650) {
    val particles = Array(capacity) { PooledParticle() }
    val shockwaves = Array(32) { ShockwaveEffect() }
    private var nextIndex = 0
    private var nextShockwave = 0
    var activeLimit: Int = capacity

    fun clear() {
        for (p in particles) p.active = false
        for (s in shockwaves) s.active = false
    }

    fun spawn(
        kind: ParticleKind,
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        size: Float,
        endSize: Float,
        maxLifeSec: Float,
        colorArgb: Long,
        rotationDeg: Float = 0f,
        spinDegPerSec: Float = 0f,
    ) {
        val limit = activeLimit.coerceIn(32, capacity)
        val p = particles[nextIndex % limit]
        nextIndex = (nextIndex + 1) % limit
        p.active = true
        p.kind = kind
        p.x = x
        p.y = y
        p.vx = vx
        p.vy = vy
        p.size = size
        p.endSize = endSize
        p.lifeSec = 0f
        p.maxLifeSec = maxLifeSec.coerceAtLeast(0.05f)
        p.colorArgb = colorArgb
        p.rotationDeg = rotationDeg
        p.spinDegPerSec = spinDegPerSec
    }

    fun spawnShockwave(
        x: Float,
        y: Float,
        maxRadius: Float,
        durationSec: Float,
        colorArgb: Long,
        strokeWidth: Float = 6f,
    ) {
        val s = shockwaves[nextShockwave]
        nextShockwave = (nextShockwave + 1) % shockwaves.size
        s.active = true
        s.x = x
        s.y = y
        s.maxRadius = maxRadius
        s.progress = 0f
        s.durationSec = durationSec.coerceAtLeast(0.1f)
        s.colorArgb = colorArgb
        s.strokeWidth = strokeWidth
    }

    fun emitExplosion(x: Float, y: Float, scale: Float = 1f, crimson: Boolean = false) {
        val burstCount = (18 * scale).toInt().coerceIn(8, 36)
        for (i in 0 until burstCount) {
            val ang = Random.nextFloat() * 6.28318f
            val spd = (90f + Random.nextFloat() * 340f) * scale
            spawn(
                kind = if (i % 3 == 0) ParticleKind.DEBRIS else if (crimson) ParticleKind.EVIL_CRIMSON else ParticleKind.FIRE,
                x = x,
                y = y,
                vx = cos(ang) * spd,
                vy = sin(ang) * spd,
                size = (8f + Random.nextFloat() * 14f) * scale,
                endSize = 1f,
                maxLifeSec = 0.35f + Random.nextFloat() * 0.45f,
                colorArgb = when {
                    crimson -> if (i % 2 == 0) 0xFFFF1744L else 0xFF880E4FL
                    i % 3 == 0 -> 0xFFB0BEC5L
                    i % 2 == 0 -> 0xFFFF9100L
                    else -> 0xFFFFEA00L
                },
                rotationDeg = Random.nextFloat() * 360f,
                spinDegPerSec = (Random.nextFloat() - 0.5f) * 420f,
            )
        }
        val smokeCount = (10 * scale).toInt().coerceIn(4, 18)
        for (i in 0 until smokeCount) {
            val ang = Random.nextFloat() * 6.28318f
            val spd = (30f + Random.nextFloat() * 110f) * scale
            spawn(
                kind = ParticleKind.SMOKE,
                x = x + (Random.nextFloat() - 0.5f) * 18f,
                y = y + (Random.nextFloat() - 0.5f) * 18f,
                vx = cos(ang) * spd,
                vy = sin(ang) * spd,
                size = 16f * scale,
                endSize = 42f * scale,
                maxLifeSec = 0.7f + Random.nextFloat() * 0.6f,
                colorArgb = 0xAA263238L,
            )
        }
        spawnShockwave(
            x = x,
            y = y,
            maxRadius = 140f * scale,
            durationSec = 0.45f,
            colorArgb = if (crimson) 0xFFFF2E54L else 0xFFFFAB40L,
            strokeWidth = 7f * scale,
        )
    }

    fun emitSparks(x: Float, y: Float, colorArgb: Long = 0xFFFFD54FL, count: Int = 8) {
        for (i in 0 until count) {
            val ang = Random.nextFloat() * 6.28318f
            val spd = 120f + Random.nextFloat() * 260f
            spawn(
                kind = ParticleKind.SPARK,
                x = x,
                y = y,
                vx = cos(ang) * spd,
                vy = sin(ang) * spd,
                size = 3.5f + Random.nextFloat() * 3f,
                endSize = 0.5f,
                maxLifeSec = 0.2f + Random.nextFloat() * 0.25f,
                colorArgb = colorArgb,
            )
        }
    }

    fun update(dtSec: Float) {
        val limit = activeLimit.coerceIn(32, capacity)
        for (i in 0 until limit) {
            val p = particles[i]
            if (!p.active) continue
            p.lifeSec += dtSec
            if (p.lifeSec >= p.maxLifeSec) {
                p.active = false
                continue
            }
            p.x += p.vx * dtSec
            p.y += p.vy * dtSec
            p.vx *= (1f - 1.6f * dtSec).coerceAtLeast(0f)
            p.vy *= (1f - 1.6f * dtSec).coerceAtLeast(0f)
            p.rotationDeg += p.spinDegPerSec * dtSec
        }
        for (s in shockwaves) {
            if (!s.active) continue
            s.progress += dtSec / s.durationSec
            if (s.progress >= 1f) {
                s.active = false
            }
        }
    }
}
