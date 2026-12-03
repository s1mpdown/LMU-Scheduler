package dev.jett.lmuschedule.ui

import android.content.Context
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import dev.jett.lmuschedule.model.Race
import dev.jett.lmuschedule.util.TrackOutlineData
import dev.jett.lmuschedule.util.Tracker
import dev.jett.lmuschedule.util.TrackerRender

/**
 * The in-app Special tracker (v1.8): the smooth version of the
 * widget slide's stepped rendering — a real animated canvas on the
 * Special event card. The marker laps in real time (2:01 for
 * Silverstone) with true heading off the outline tangent, the
 * camera window following at the fixed zoom; position is recomputed
 * from the wall clock on every frame, so the animation can pause
 * and resume without ever drifting.
 *
 * The frame loop runs only while the view is attached; each frame
 * checks isShown, so a page covered by the Event History overlay
 * (or a neighbouring pager page) idles instead of drawing.
 */
class TrackerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var race: Race? = null
    private var outline: TrackOutlineData? = null

    private val handler = Handler(Looper.getMainLooper())
    private val frameLoop = object : Runnable {
        override fun run() {
            if (isShown && race != null) invalidate()
            handler.postDelayed(this, FRAME_MS)
        }
    }

    fun bind(race: Race?, outline: TrackOutlineData?) {
        this.race = race
        this.outline = outline
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        handler.removeCallbacks(frameLoop)
        handler.post(frameLoop)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(frameLoop)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = race ?: return
        val o = outline ?: return
        val now = System.currentTimeMillis()
        TrackerRender.draw(canvas, o, Tracker.phase(r, o, now), width, height)
    }

    companion object {
        private const val FRAME_MS = 33L // ~30 fps
    }
}
