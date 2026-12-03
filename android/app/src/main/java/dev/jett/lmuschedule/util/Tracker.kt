package dev.jett.lmuschedule.util

import android.content.Context
import dev.jett.lmuschedule.model.Race
import org.json.JSONObject
import kotlin.math.hypot

/**
 * The Special Event tracker (v1.8) — Ari's "| ∆ |" sketch.
 *
 * An outline is the JETT Garage trackmap centreline for a circuit
 * (see [TrackLayout] for provenance), normalised at asset prep by
 * assets-img/make_layouts.py into "unit space": x in [0,1], y in
 * [0, boundsH/boundsW], y already flipped to screen orientation
 * (north up). Distances in this space are proportional to real
 * metres, so arc-length math is honest. Bundled as
 * assets/outlines/<key>.json: {"points": [[x,y],…], "lap_ms": …}.
 *
 * The tracker is AMBIENT: a marker lapping the outline at Ari's
 * real pace (Silverstone: one lap per 2:01 of wall clock), its
 * position a pure function of the clock — no live telemetry exists
 * or is fetched; the fetcher and the no-profile doctrine are
 * untouched. The Windows client mirrors this math in
 * windows/tracker.go — keep the two in step.
 */
class TrackOutlineData(
    val xs: DoubleArray,
    val ys: DoubleArray,
    /** Real-time lap duration for the ambient loop. */
    val lapMs: Long
) {
    private val cum: DoubleArray // cumulative arc length, size n+1

    /** Total loop length in unit space. */
    val total: Double

    init {
        val n = xs.size
        cum = DoubleArray(n + 1)
        for (i in 0 until n) {
            val j = (i + 1) % n
            cum[i + 1] = cum[i] + hypot(xs[j] - xs[i], ys[j] - ys[i])
        }
        total = cum[n]
    }

    val size: Int get() = xs.size

    fun pointX(i: Int): Double = xs[i]
    fun pointY(i: Int): Double = ys[i]

    data class Sample(val x: Double, val y: Double, val headingRad: Double)

    /** Point + true heading (outline tangent, screen orientation) at
     *  arc-length fraction [fraction] of the loop. */
    fun sample(fraction: Double): Sample {
        val n = xs.size
        if (n == 0 || total <= 0) return Sample(0.0, 0.0, 0.0)
        var target = fraction % 1.0
        if (target < 0) target += 1.0
        target *= total
        for (i in 0 until n) {
            if (cum[i + 1] >= target) {
                val seg = cum[i + 1] - cum[i]
                val t = if (seg > 0) (target - cum[i]) / seg else 0.0
                val j = (i + 1) % n
                val dx = xs[j] - xs[i]
                val dy = ys[j] - ys[i]
                return Sample(
                    xs[i] + dx * t,
                    ys[i] + dy * t,
                    kotlin.math.atan2(dy, dx)
                )
            }
        }
        return Sample(xs[0], ys[0], 0.0)
    }
}

object TrackOutlines {
    const val DEFAULT_LAP_MS = 120_000L

    private val cache = HashMap<String, TrackOutlineData?>()

    /** Bundled outline for a track name, or null when none exists
     *  (the tracker surfaces then simply don't appear). */
    fun load(context: Context, track: String): TrackOutlineData? {
        val key = TrackLayout.keyOf(track)
        if (key.isEmpty()) return null
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
        }
        val parsed = try {
            val text = context.assets.open("outlines/$key.json")
                .bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val arr = root.getJSONArray("points")
            val xs = DoubleArray(arr.length())
            val ys = DoubleArray(arr.length())
            for (i in 0 until arr.length()) {
                val p = arr.getJSONArray(i)
                xs[i] = p.getDouble(0)
                ys[i] = p.getDouble(1)
            }
            val lap = root.optLong("lap_ms", DEFAULT_LAP_MS)
            if (xs.size >= 10) {
                TrackOutlineData(xs, ys, if (lap > 0) lap else DEFAULT_LAP_MS)
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
        synchronized(cache) { cache[key] = parsed }
        return parsed
    }
}

enum class TrackerState { COUNTDOWN, LIVE, FINISHED }

object Tracker {

    /**
     * The start the tracker anchors to: the seed's featured start
     * when the event names one (the running Ari is entered in);
     * otherwise the live start, else the next, else the last.
     */
    fun anchorStart(race: Race, nowMs: Long): Long? {
        race.featuredStartMs?.let { return it }
        race.liveStart(nowMs)?.let { return it }
        race.nextStart(nowMs)?.let { return it }
        return race.startsMs.lastOrNull()
    }

    fun state(race: Race, nowMs: Long): TrackerState? {
        val anchor = anchorStart(race, nowMs) ?: return null
        return when {
            nowMs < anchor -> TrackerState.COUNTDOWN
            nowMs < race.endOf(anchor) -> TrackerState.LIVE
            else -> TrackerState.FINISHED
        }
    }

    /**
     * Lap phase in [0,1) as a pure function of the wall clock: laps
     * align to the anchor, so phase is 0 at lights-out and every
     * lapMs after (and counts continuously before the start, so the
     * countdown state's marker is mid-lap, never reset). A finished
     * event parks: phase 0, marker at the start/finish point.
     */
    fun phase(race: Race, outline: TrackOutlineData, nowMs: Long): Double {
        val anchor = anchorStart(race, nowMs) ?: return 0.0
        if (nowMs >= race.endOf(anchor)) return 0.0
        val lap = outline.lapMs
        var m = (nowMs - anchor) % lap
        if (m < 0) m += lap
        return m.toDouble() / lap.toDouble()
    }
}
