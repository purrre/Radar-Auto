package com.example.overlays

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/**
 * Compact teal ALPR privacy-awareness marker shared by the phone and Android Auto OSMDroid maps.
 * The license-plate glyph and teal/dark-navy palette are deliberately distinct from enforcement
 * camera violet/crimson/amber markers and subordinate in size to active hazard icons.
 */
object AlprCameraMarkerDrawables {
    const val TEAL_ACCENT_ARGB: Int = 0xFF14B8A6.toInt()
    const val DARK_CONTRAST_ARGB: Int = WzSabreMarkerDrawables.OUTER_CONTRAST_HALO_COLOR_ARGB
    const val PLATE_FILL_ARGB: Int = 0xFFE6FFFA.toInt()
    private const val MAX_CACHE_ENTRIES = 24

    private data class CacheKey(val sizePx: Int)

    private val bitmapCache = LinkedHashMap<CacheKey, Bitmap>(MAX_CACHE_ENTRIES, 0.75f, true)

    fun recommendedAlprCameraSizeDp(
        hazardIconScale: Float = WzSabreMarkerDrawables.DEFAULT_HAZARD_ICON_SCALE
    ): Float {
        val normalized = WzSabreMarkerDrawables.normalizeHazardIconScale(hazardIconScale).coerceIn(1.0f, 2.5f)
        return (WzSabreMarkerDrawables.BASE_MARKER_SIZE_DP * normalized * 0.68f).coerceIn(20f, 44f)
    }

    fun recommendedAlprCameraSizePx(
        hazardIconScale: Float = WzSabreMarkerDrawables.DEFAULT_HAZARD_ICON_SCALE,
        density: Float = 1.5f
    ): Int {
        val safeDensity = density.coerceAtLeast(1f)
        return (recommendedAlprCameraSizeDp(hazardIconScale) * safeDensity).roundToInt().coerceIn(24, 180)
    }

    fun createAlprCameraMarkerDrawable(
        context: Context,
        sizeDp: Float,
        density: Float = context.resources.displayMetrics.density.coerceAtLeast(1f)
    ): Drawable {
        val sizePx = (sizeDp * density).roundToInt().coerceIn(24, 180)
        return BitmapDrawable(context.resources, createAlprCameraBitmap(sizePx))
    }

    fun createAlprCameraBitmap(sizePx: Int): Bitmap {
        val safeSize = sizePx.coerceIn(24, 180)
        val key = CacheKey(safeSize)
        synchronized(bitmapCache) {
            bitmapCache[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
        val bmp = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = safeSize / 2f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = DARK_CONTRAST_ARGB
        canvas.drawCircle(c, c, safeSize * 0.49f, paint)

        paint.color = TEAL_ACCENT_ARGB
        canvas.drawCircle(c, c, safeSize * 0.425f, paint)

        paint.color = DARK_CONTRAST_ARGB
        canvas.drawCircle(c, c, safeSize * 0.335f, paint)

        val plateWidth = safeSize * 0.62f
        val plateHeight = safeSize * 0.34f
        val plateRect = RectF(
            c - plateWidth / 2f,
            c - plateHeight / 2f,
            c + plateWidth / 2f,
            c + plateHeight / 2f
        )
        paint.color = PLATE_FILL_ARGB
        canvas.drawRoundRect(plateRect, safeSize * 0.055f, safeSize * 0.055f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (safeSize * 0.025f).coerceAtLeast(1f)
        paint.color = TEAL_ACCENT_ARGB
        canvas.drawRoundRect(plateRect, safeSize * 0.055f, safeSize * 0.055f, paint)

        paint.style = Paint.Style.FILL
        paint.color = DARK_CONTRAST_ARGB
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = safeSize * 0.145f
        val baseline = c - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText("ALPR", c, baseline, paint)

        paint.typeface = Typeface.DEFAULT
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(210, 20, 184, 166)
        canvas.drawCircle(c + safeSize * 0.275f, c - safeSize * 0.275f, safeSize * 0.055f, paint)

        synchronized(bitmapCache) {
            bitmapCache[key] = bmp
            while (bitmapCache.size > MAX_CACHE_ENTRIES) {
                val eldest = bitmapCache.keys.firstOrNull() ?: break
                bitmapCache.remove(eldest)
            }
        }
        return bmp
    }
}
