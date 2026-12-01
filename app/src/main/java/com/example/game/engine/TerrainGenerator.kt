package com.example.game.engine

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.game.model.ArenaId
import com.example.game.model.ObstacleEntity
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class TerrainBundle(
    val arenaId: ArenaId,
    val imageBitmap: ImageBitmap,
    val obstacles: List<ObstacleEntity>,
    val texSize: Int,
)

object TerrainGenerator {

    fun generate(arenaId: ArenaId, texSize: Int): TerrainBundle {
        val size = texSize.coerceIn(256, 1536)
        val heights = FloatArray(size * size)
        val seed = arenaId.ordinal * 1337 + 42

        // Pass 1: Multi-octave heightmap + ridged multifractal for realistic aerial relief
        for (py in 0 until size) {
            val ny = py.toFloat() / size
            for (px in 0 until size) {
                val nx = px.toFloat() / size
                val h = computeArenaHeight(arenaId, nx, ny, seed)
                heights[py * size + px] = h
            }
        }

        // Pass 2: Compute surface normals & directional sun lighting + biome texture blending
        val pixels = IntArray(size * size)
        // Sun direction from NW with strong relief elevation
        val lx = -0.62f
        val ly = -0.58f
        val lz = 0.52f

        for (py in 0 until size) {
            val y0 = max(0, py - 1)
            val y1 = min(size - 1, py + 1)
            for (px in 0 until size) {
                val x0 = max(0, px - 1)
                val x1 = min(size - 1, px + 1)
                val h = heights[py * size + px]
                val hL = heights[py * size + x0]
                val hR = heights[py * size + x1]
                val hU = heights[y0 * size + px]
                val hD = heights[y1 * size + px]

                val reliefStrength = when (arenaId) {
                    ArenaId.MOUNTAIN_WARFARE -> 14.5f
                    ArenaId.DESERT_WARZONE -> 10.5f
                    ArenaId.VOLCANIC_HELL -> 13.0f
                    ArenaId.ARCTIC_STORM -> 11.5f
                    ArenaId.TROPICAL_ISLAND -> 9.0f
                    ArenaId.NEON_MEGACITY -> 16.0f
                    ArenaId.GRAVITY_ANOMALY -> 12.0f
                }

                val dx = (hR - hL) * reliefStrength
                val dy = (hD - hU) * reliefStrength
                val invLen = 1f / sqrt(dx * dx + dy * dy + 1f)
                val nxVec = -dx * invLen
                val nyVec = -dy * invLen
                val nzVec = 1f * invLen

                val dot = (nxVec * lx + nyVec * ly + nzVec * lz).coerceIn(0.08f, 1.15f)
                // Ambient occlusion in deep valleys/canyons
                val ao = (0.45f + 0.55f * h).coerceIn(0.38f, 1.08f)
                val shade = (dot * ao).coerceIn(0.22f, 1.28f)

                val nx = px.toFloat() / size
                val ny = py.toFloat() / size
                val micro = fbm(nx * 28f, ny * 28f, seed + 99, 2)
                pixels[py * size + px] = shadeBiomeColor(arenaId, h, shade, micro, nx, ny)
            }
        }

        val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        val obstacles = buildObstacles(arenaId, heights, size)
        return TerrainBundle(
            arenaId = arenaId,
            imageBitmap = bitmap.asImageBitmap(),
            obstacles = obstacles,
            texSize = size,
        )
    }

    private fun computeArenaHeight(arena: ArenaId, nx: Float, ny: Float, seed: Int): Float {
        return when (arena) {
            ArenaId.MOUNTAIN_WARFARE -> {
                val ridge1 = ridgedFbm(nx * 4.2f, ny * 4.2f, seed, 5)
                val valley = fbm(nx * 2.2f, ny * 2.2f, seed + 17, 3)
                val riverPath = abs(ny - (0.5f + 0.18f * sin(nx * 7.5f)))
                val riverCarve = if (riverPath < 0.045f) (1f - riverPath / 0.045f) * 0.42f else 0f
                (ridge1 * 0.72f + valley * 0.34f - riverCarve).coerceIn(0f, 1f)
            }

            ArenaId.TROPICAL_ISLAND -> {
                val dx = nx - 0.5f
                val dy = ny - 0.5f
                val distCenter = sqrt(dx * dx + dy * dy)
                val island1 = (1f - distCenter * 2.15f).coerceIn(0f, 1f)
                val secondaryDx = nx - 0.22f
                val secondaryDy = ny - 0.26f
                val island2 = (1f - sqrt(secondaryDx * secondaryDx + secondaryDy * secondaryDy) * 3.8f).coerceIn(0f, 1f)
                val noise = fbm(nx * 5.5f, ny * 5.5f, seed, 4)
                val ridge = ridgedFbm(nx * 6f, ny * 6f, seed + 5, 3)
                ((max(island1, island2) * 0.78f + noise * 0.35f + ridge * 0.15f) - 0.12f).coerceIn(0f, 1f)
            }

            ArenaId.NEON_MEGACITY -> {
                // City grid blocks + elevated highway + central canal
                val gx = (nx * 14f) % 1f
                val gy = (ny * 14f) % 1f
                val road = gx < 0.15f || gy < 0.15f
                val canal = abs(nx - 0.5f) < 0.04f
                if (canal) 0.08f
                else if (road) 0.18f
                else {
                    val blockHash = hash2d(floor(nx * 14f).toInt(), floor(ny * 14f).toInt(), seed)
                    val innerMargin = gx > 0.24f && gx < 0.90f && gy > 0.24f && gy < 0.90f
                    if (innerMargin && blockHash > 0.35f) 0.48f + blockHash * 0.48f else 0.26f
                }
            }

            ArenaId.VOLCANIC_HELL -> {
                val ridge = ridgedFbm(nx * 4.8f, ny * 4.8f, seed, 5)
                val lavaCrack = abs(fbm(nx * 5.2f, ny * 5.2f, seed + 31, 4) - 0.5f)
                val dx = nx - 0.5f
                val dy = ny - 0.5f
                val caldera = sqrt(dx * dx + dy * dy)
                val crater = if (caldera < 0.14f) 0.05f else 0f
                if (lavaCrack < 0.032f || crater > 0f) 0.06f else (0.28f + ridge * 0.68f).coerceIn(0f, 1f)
            }

            ArenaId.ARCTIC_STORM -> {
                val glacier = ridgedFbm(nx * 3.8f, ny * 3.8f, seed, 4)
                val drifts = fbm(nx * 7f + ny * 2f, ny * 4f, seed + 19, 3)
                val crevasse = abs(fbm(nx * 6f, ny * 6f, seed + 77, 3) - 0.5f)
                if (crevasse < 0.028f) 0.12f else (glacier * 0.58f + drifts * 0.42f).coerceIn(0f, 1f)
            }

            ArenaId.DESERT_WARZONE -> {
                val duneWave = sin((nx * 18f + fbm(nx * 3f, ny * 3f, seed, 3) * 4.5f)) * 0.5f + 0.5f
                val canyon = ridgedFbm(nx * 3.5f, ny * 3.5f, seed + 55, 4)
                (duneWave * 0.48f + canyon * 0.52f).coerceIn(0f, 1f)
            }

            ArenaId.GRAVITY_ANOMALY -> {
                val voidBase = fbm(nx * 4f, ny * 4f, seed, 4) * 0.35f
                val asteroid = ridgedFbm(nx * 5.2f, ny * 5.2f, seed + 12, 4)
                val dx = nx - 0.5f
                val dy = ny - 0.5f
                val warp = (1f - sqrt(dx * dx + dy * dy) * 2.2f).coerceIn(0f, 1f) * 0.25f
                (voidBase + (if (asteroid > 0.62f) asteroid else 0.12f) + warp).coerceIn(0f, 1f)
            }
        }
    }

    private fun shadeBiomeColor(
        arena: ArenaId,
        h: Float,
        shade: Float,
        micro: Float,
        nx: Float,
        ny: Float,
    ): Int {
        var r = 0f
        var g = 0f
        var b = 0f
        when (arena) {
            ArenaId.MOUNTAIN_WARFARE -> {
                when {
                    h < 0.22f -> { // Alpine river / deep gorge
                        r = 24f; g = 68f; b = 104f
                    }
                    h < 0.44f -> { // Dense valley forest
                        r = 34f + micro * 18f; g = 74f + micro * 26f; b = 42f
                    }
                    h < 0.68f -> { // Rocky slopes & pine ridges
                        r = 88f + micro * 24f; g = 86f + micro * 20f; b = 76f
                    }
                    h < 0.84f -> { // High granite cliffs
                        r = 128f; g = 126f; b = 124f
                    }
                    else -> { // Snow-capped peaks
                        r = 222f; g = 232f; b = 244f
                    }
                }
            }

            ArenaId.TROPICAL_ISLAND -> {
                when {
                    h < 0.24f -> { // Deep ocean trench
                        r = 10f; g = 52f; b = 104f
                    }
                    h < 0.34f -> { // Turquoise reef shallows
                        r = 18f; g = 138f; b = 158f
                    }
                    h < 0.41f -> { // Warm sand beach
                        r = 216f; g = 196f; b = 142f
                    }
                    h < 0.72f -> { // Tropical jungle canopy
                        r = 30f + micro * 22f; g = 112f + micro * 32f; b = 48f
                    }
                    else -> { // Volcanic island ridge
                        r = 96f; g = 92f; b = 82f
                    }
                }
            }

            ArenaId.NEON_MEGACITY -> {
                val gx = (nx * 14f) % 1f
                val gy = (ny * 14f) % 1f
                when {
                    h < 0.12f -> { // Illuminated river canal
                        r = 12f; g = 42f; b = 78f
                    }
                    h < 0.22f -> { // Asphalt highway + neon lane glow
                        val lane = abs(gx - 0.075f) < 0.015f || abs(gy - 0.075f) < 0.015f
                        if (lane) {
                            r = 0f; g = 210f; b = 245f
                        } else {
                            r = 24f; g = 28f; b = 42f
                        }
                    }
                    h < 0.45f -> { // Industrial deck
                        r = 40f; g = 48f; b = 68f
                    }
                    else -> { // Skyscraper rooftop with cyan/magenta edge lights
                        val edge = gx < 0.28f || gy < 0.28f
                        if (edge) {
                            r = 35f; g = 175f; b = 235f
                        } else {
                            r = 56f + h * 45f; g = 66f + h * 45f; b = 96f + h * 50f
                        }
                    }
                }
            }

            ArenaId.VOLCANIC_HELL -> {
                when {
                    h < 0.12f -> { // Glowing molten lava
                        r = 255f; g = 98f + micro * 80f; b = 16f
                        return Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
                    }
                    h < 0.35f -> { // Heated basalt crust
                        r = 88f; g = 34f; b = 24f
                    }
                    else -> { // Dark obsidian ridges & ash
                        r = 46f + h * 34f; g = 40f + h * 22f; b = 44f + h * 20f
                    }
                }
            }

            ArenaId.ARCTIC_STORM -> {
                when {
                    h < 0.16f -> { // Deep glacial fjord crevasse
                        r = 26f; g = 74f; b = 124f
                    }
                    h < 0.48f -> { // Packed blue-white ice shelf
                        r = 152f; g = 198f; b = 232f
                    }
                    else -> { // Crisp sunlit snow ridges
                        r = 224f; g = 238f; b = 250f
                    }
                }
            }

            ArenaId.DESERT_WARZONE -> {
                when {
                    h < 0.32f -> { // Dry canyon floor / red rock
                        r = 132f; g = 78f; b = 52f
                    }
                    h < 0.72f -> { // Golden sculpted sand dunes
                        r = 212f + micro * 16f; g = 168f + micro * 12f; b = 104f
                    }
                    else -> { // Sunlit mesa sandstone ridges
                        r = 232f; g = 194f; b = 132f
                    }
                }
            }

            ArenaId.GRAVITY_ANOMALY -> {
                when {
                    h < 0.26f -> { // Deep cosmic nebula void
                        r = 16f + micro * 24f; g = 12f + micro * 14f; b = 42f + micro * 45f
                    }
                    h < 0.60f -> { // Spatial distortion aura
                        r = 54f; g = 34f; b = 108f
                    }
                    else -> { // Crystalline asteroid rock
                        r = 108f + h * 45f; g = 114f + h * 40f; b = 138f + h * 50f
                    }
                }
            }
        }

        val rf = (r * shade).toInt().coerceIn(0, 255)
        val gf = (g * shade).toInt().coerceIn(0, 255)
        val bf = (b * shade).toInt().coerceIn(0, 255)
        return Color.rgb(rf, gf, bf)
    }

    private fun buildObstacles(arena: ArenaId, heights: FloatArray, size: Int): List<ObstacleEntity> {
        val list = mutableListOf<ObstacleEntity>()
        val worldW = arena.worldWidth
        val worldH = arena.worldHeight
        // Place 10 deterministic tactical terrain pillars/peaks/towers/asteroids
        val candidates = listOf(
            0.22f to 0.24f,
            0.78f to 0.24f,
            0.24f to 0.76f,
            0.76f to 0.76f,
            0.50f to 0.22f,
            0.50f to 0.78f,
            0.20f to 0.50f,
            0.80f to 0.50f,
            0.37f to 0.38f,
            0.63f to 0.62f,
        )
        candidates.forEachIndexed { index, (nx, ny) ->
            val sx = (nx * (size - 1)).toInt().coerceIn(0, size - 1)
            val sy = (ny * (size - 1)).toInt().coerceIn(0, size - 1)
            val h = heights[sy * size + sx]
            val radius = 58f + (index % 3) * 18f
            val label = when (arena) {
                ArenaId.MOUNTAIN_WARFARE -> "Granite Peak"
                ArenaId.TROPICAL_ISLAND -> "Volcanic Spire"
                ArenaId.NEON_MEGACITY -> "Skyscraper"
                ArenaId.VOLCANIC_HELL -> "Obsidian Cone"
                ArenaId.ARCTIC_STORM -> "Iceberg"
                ArenaId.DESERT_WARZONE -> "Sandstone Mesa"
                ArenaId.GRAVITY_ANOMALY -> if (index >= 8) "Warp Portal" else "Asteroid"
            }
            list.add(
                ObstacleEntity(
                    id = index,
                    x = nx * worldW,
                    y = ny * worldH,
                    radius = radius,
                    height = 0.6f + h * 0.4f,
                    label = label,
                )
            )
        }
        return list
    }

    private fun fbm(x: Float, y: Float, seed: Int, octaves: Int): Float {
        var value = 0f
        var amp = 0.5f
        var freq = 1f
        var norm = 0f
        for (i in 0 until octaves) {
            value += amp * valueNoise(x * freq, y * freq, seed + i * 37)
            norm += amp
            amp *= 0.5f
            freq *= 2.05f
        }
        return if (norm > 0f) value / norm else 0f
    }

    private fun ridgedFbm(x: Float, y: Float, seed: Int, octaves: Int): Float {
        var value = 0f
        var amp = 0.5f
        var freq = 1f
        var norm = 0f
        for (i in 0 until octaves) {
            val n = valueNoise(x * freq, y * freq, seed + i * 53)
            val ridge = 1f - abs(n * 2f - 1f)
            value += amp * ridge * ridge
            norm += amp
            amp *= 0.5f
            freq *= 2.1f
        }
        return if (norm > 0f) value / norm else 0f
    }

    private fun valueNoise(x: Float, y: Float, seed: Int): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)

        val a = hash2d(ix, iy, seed)
        val b = hash2d(ix + 1, iy, seed)
        val c = hash2d(ix, iy + 1, seed)
        val d = hash2d(ix + 1, iy + 1, seed)

        val ab = a + (b - a) * ux
        val cd = c + (d - c) * ux
        return ab + (cd - ab) * uy
    }

    private fun hash2d(x: Int, y: Int, seed: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 1442695041
        n = (n xor (n shr 13)) * 1274126177
        n = n xor (n shr 16)
        return ((n and 0x7fffffff).toFloat() / 0x7fffffff.toFloat())
    }
}
