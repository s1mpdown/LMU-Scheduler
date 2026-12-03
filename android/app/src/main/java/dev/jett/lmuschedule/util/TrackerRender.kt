package dev.jett.lmuschedule.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws one tracker frame (v1.8): a zoomed follow-window on the
 * outline — the heading triangle (∆) pinned at the centre, roughly
 * a hand's breadth of track sliding past on either side, the full
 * circuit NEVER in frame. The window spans [WINDOW_FRACTION] of the
 * lap's arc length across the frame's width; orientation is fixed
 * (north up, the Garage convention) and the camera pans so the
 * marker stays centred.
 *
 * Shared by the in-app TrackerView (smooth, draws straight onto its
 * canvas) and the widget's Special slide (stepped: renders a bitmap
 * per refresh, the position always the true wall-clock point).
 * Mirrored by renderTrackerImage in windows/tracker.go.
 */
object TrackerRender {

    /** Lap fraction visible across the frame width. */
    const val WINDOW_FRACTION = 0.12

    private val BG = 0xFF0D1117.toInt() // the split panel colour
    private const val LINE = 0xFFE9EEF5.toInt()
    private val MARKER = 0xFFBF5AF2.toInt() // Special purple

    fun draw(canvas: Canvas, outline: TrackOutlineData, phase: Double, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        canvas.drawColor(BG)
        val s = outline.sample(phase)
        val winW = WINDOW_FRACTION * outline.total
        if (winW <= 0) return
        val scale = w / winW

        fun px(x: Double): Float = ((x - s.x) * scale + w / 2.0).toFloat()
        fun py(y: Double): Float = ((y - s.y) * scale + h / 2.0).toFloat()

        val path = Path()
        val n = outline.size
        for (i in 0 until n) {
            val x = px(outline.pointX(i))
            val y = py(outline.pointY(i))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()

        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LINE
            alpha = 60
            style = Paint.Style.STROKE
            strokeWidth = h * 0.055f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LINE
            style = Paint.Style.STROKE
            strokeWidth = h * 0.026f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, glow)
        canvas.drawPath(path, core)

        // The ∆ marker: a heading triangle pinned at the centre.
        val cx = w / 2.0
        val cy = h / 2.0
        val len = h * 0.17
        val wid = h * 0.11
        val dx = cos(s.headingRad)
        val dy = sin(s.headingRad)
        val tipX = cx + dx * len * 0.62
        val tipY = cy + dy * len * 0.62
        val backX = cx - dx * len * 0.38
        val backY = cy - dy * len * 0.38
        val tri = Path().apply {
            moveTo(tipX.toFloat(), tipY.toFloat())
            lineTo((backX - dy * wid / 2).toFloat(), (backY + dx * wid / 2).toFloat())
            lineTo((backX + dy * wid / 2).toFloat(), (backY - dx * wid / 2).toFloat())
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MARKER
            style = Paint.Style.FILL
        }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (h * 0.008f).coerceAtLeast(1.5f)
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(tri, fill)
        canvas.drawPath(tri, edge)
    }

    /** A standalone frame bitmap (the widget's stepped rendering). */
    fun renderBitmap(
        outline: TrackOutlineData,
        phase: Double,
        w: Int,
        h: Int,
        config: Bitmap.Config = Bitmap.Config.RGB_565
    ): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, config)
        draw(Canvas(bmp), outline, phase, w, h)
        return bmp
    }
}
