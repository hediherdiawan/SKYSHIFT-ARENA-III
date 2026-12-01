package com.example.game.render

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId

/**
 * Cached Texture Atlas for all 6 authentic uploaded aircraft PNGs + Badak target jet & MBG tray sprite.
 * Preserves original RGBA alpha transparency, colors, and silhouette.
 */
class AircraftSpriteAtlas(context: Context) {

    private val sprites: Map<AircraftId, ImageBitmap>
    private val badakSprite: ImageBitmap?
    private val mbgTraySprite: ImageBitmap?

    init {
        val res = context.resources
        val map = HashMap<AircraftId, ImageBitmap>(AircraftId.entries.size)
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        for (id in AircraftId.entries) {
            val spec = AircraftCatalog.get(id)
            val bmp = BitmapFactory.decodeResource(res, spec.drawableRes, opts)
            if (bmp != null) {
                map[id] = bmp.asImageBitmap()
            }
        }
        sprites = map
        badakSprite = BitmapFactory.decodeResource(res, R.drawable.img_aircraft_badak, opts)?.asImageBitmap()
        mbgTraySprite = sprites[AircraftId.MBG_FLYING_CAFETERIA]
    }

    fun get(id: AircraftId): ImageBitmap? = sprites[id]
    fun getBadakSprite(): ImageBitmap? = badakSprite
    fun getMbgTraySprite(): ImageBitmap? = mbgTraySprite
}
