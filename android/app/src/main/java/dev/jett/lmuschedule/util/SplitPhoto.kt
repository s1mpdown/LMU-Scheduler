package dev.jett.lmuschedule.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache

/**
 * Split-photo composition (v1.7): ONE photo area cut by a bold "/"
 * diagonal — the LiveryHub car render on the left, the race's track
 * layout (light line on a dark panel) on the right.
 *
 * Built at runtime from the bundled drawables and cached for the
 * process. Cards whose track has no bundled layout never call this —
 * they keep the full car photo (see [TrackLayout]). The Windows
 * client mirrors this geometry in windows/photos.go
 * (composeSplitImage) — keep the two in step.
 *
 * Geometry (canvas 1200×470 ≈ the card photo area's aspect):
 * the "/" boundary runs from 62% of the width at the top edge to
 * 40% at the bottom edge; the car photo is cover-drawn with its
 * centre shifted to 36% of the width so the car sits in the left
 * region; the layout is contained, padded, in the right region.
 */
object SplitPhoto {

    private const val OUT_W = 1200
    private const val OUT_H = 470
    private const val TOP_X = 0.62f
    private const val BOT_X = 0.40f
    private const val CAR_CENTRE_X = 0.36f
    private val PANEL = 0xFF0D1117.toInt()
    private val SLASH_EDGE = 0xFF05070A.toInt()

    private val cache = LruCache<String, Bitmap>(24)

    /** The composed split bitmap, or null if a source fails to decode
     *  (the caller then falls back to the full car photo). */
    fun compose(context: Context, carRes: Int, layoutRes: Int): Bitmap? {
        val key = "$carRes:$layoutRes"
        cache.get(key)?.let { return it }
        val car = BitmapFactory.decodeResource(context.resources, carRes)
            ?: return null
        val layout = BitmapFactory.decodeResource(context.resources, layoutRes)
            ?: return null

        val out = Bitmap.createBitmap(OUT_W, OUT_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val w = OUT_W.toFloat()
        val h = OUT_H.toFloat()
        val topX = w * TOP_X
        val botX = w * BOT_X

        // 1. Car photo, cover-drawn, centre shifted into the left region.
        val scale = maxOf(w / car.width, h / car.height)
        val dw = car.width * scale
        val dh = car.height * scale
        val carDst = RectF(
            w * CAR_CENTRE_X - dw / 2f, h / 2f - dh / 2f,
            w * CAR_CENTRE_X + dw / 2f, h / 2f + dh / 2f
        )
        c.drawBitmap(car, null, carDst, Paint(Paint.FILTER_BITMAP_FLAG))

        // 2. Right panel + contained layout, clipped to the wedge.
        val wedge = Path().apply {
            moveTo(topX, 0f)
            lineTo(w, 0f)
            lineTo(w, h)
            lineTo(botX, h)
            close()
        }
        c.save()
        c.clipPath(wedge)
        c.drawColor(PANEL)
        // Layout box: the wedge's bounding region with padding,
        // centred on the wedge's visual centre.
        val boxL = botX + w * 0.06f
        val boxR = w * 0.97f
        val boxT = h * 0.08f
        val boxB = h * 0.92f
        val lScale = minOf(
            (boxR - boxL) / layout.width,
            (boxB - boxT) / layout.height
        )
        val lw = layout.width * lScale
        val lh = layout.height * lScale
        val cx = (boxL + boxR) / 2f + w * 0.03f
        val cy = (boxT + boxB) / 2f
        val layoutDst = RectF(cx - lw / 2f, cy - lh / 2f, cx + lw / 2f, cy + lh / 2f)
        c.drawBitmap(layout, null, layoutDst, Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()

        // 3. The bold "/" slash: dark edge under a white core.
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SLASH_EDGE
            strokeWidth = w * 0.020f
            style = Paint.Style.STROKE
        }
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = w * 0.011f
            style = Paint.Style.STROKE
        }
        val over = w * 0.03f
        c.drawLine(topX, -over, botX, h + over, edge)
        c.drawLine(topX, -over, botX, h + over, core)

        cache.put(key, out)
        return out
    }
}
