package com.example.game.render

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId

/**
 * Cached Texture Atlas for all 6 authentic uploaded aircraft PNGs.
 * Preserves original RGBA alpha transparency, colors, and silhouette.
 */
class AircraftSpriteAtlas(context: Context) {

    private val sprites: Map<AircraftId, ImageBitmap>

    init {
        val res = context.resources
        val map = HashMap<AircraftId, ImageBitmap>(AircraftId.entries.size)
        for (id in AircraftId.entries) {
            val spec = AircraftCatalog.get(id)
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeResource(res, spec.drawableRes, opts)
            if (bmp != null) {
                map[id] = bmp.asImageBitmap()
            }
        }
        sprites = map
    }

    fun get(id: AircraftId): ImageBitmap? = sprites[id]
}
