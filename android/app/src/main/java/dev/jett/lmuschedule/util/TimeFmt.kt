package dev.jett.lmuschedule.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** All display times are device-local (Ari's phone lives in JST). */
object TimeFmt {

    private fun dayTimeFmt() = SimpleDateFormat("EEE d MMM · HH:mm", Locale.ENGLISH)
    private fun dayFmt() = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
    private fun timeFmt() = SimpleDateFormat("HH:mm", Locale.ENGLISH)

    fun dayTime(ms: Long): String = dayTimeFmt().format(Date(ms))
    fun day(ms: Long): String = dayFmt().format(Date(ms))
    fun time(ms: Long): String = timeFmt().format(Date(ms))

    /** "in 2 h 05 min" / "in 26 min" / "in 3 d 2 h" — target minus now. */
    fun untilText(targetMs: Long, nowMs: Long): String {
        var diff = targetMs - nowMs
        if (diff < 0) diff = 0
        val totalMin = diff / 60_000
        val days = totalMin / (24 * 60)
        val hours = (totalMin % (24 * 60)) / 60
        val mins = totalMin % 60
        return when {
            days > 0 -> "in $days d $hours h"
            hours > 0 -> "in $hours h %02d min".format(mins)
            else -> "in $mins min"
        }
    }

    /** "26 min left" style duration for a remaining span. */
    fun spanText(spanMs: Long): String {
        val totalMin = spanMs.coerceAtLeast(0) / 60_000
        val hours = totalMin / 60
        val mins = totalMin % 60
        return if (hours > 0) "$hours h %02d min".format(mins) else "$mins min"
    }

    /**
     * Seconds-precision countdown — Ari's rule (v1.1): "in 3m 20s",
     * never a rounded "in 3 min". Formats: "in 42s" / "in 3m 20s" /
     * "in 1h 04m 09s" / "in 2d 3h 04m" (seconds dropped past a day).
     */
    fun untilPrecise(targetMs: Long, nowMs: Long): String {
        val totalSec = (targetMs - nowMs).coerceAtLeast(0) / 1000
        val d = totalSec / 86_400
        val h = (totalSec % 86_400) / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            d > 0 -> "in %dd %dh %02dm".format(d, h, m)
            h > 0 -> "in %dh %02dm %02ds".format(h, m, s)
            m > 0 -> "in %dm %02ds".format(m, s)
            else -> "in ${s}s"
        }
    }

    /** "20 min" / "1 h" / "1 h 13 min" / "2 h 24 min". */
    fun durationText(minutes: Int): String {
        if (minutes < 60) return "$minutes min"
        val h = minutes / 60
        val m = minutes % 60
        return if (m == 0) "$h h" else "$h h $m min"
    }

    /**
     * Honest empty state for a series whose public-preview starts
     * have all run out. The signed-out homepage only ever shows the
     * next few races, so there is no slate-drop time to name — the
     * next hourly refresh refills it.
     */
    fun noMoreStartsText(nowMs: Long): String =
        "No more starts in the public preview · refreshes hourly"

    /** Bare seconds-precision span: "42s" / "3m 20s" / "1h 04m 09s". */
    fun spanPrecise(spanMs: Long): String {
        val totalSec = spanMs.coerceAtLeast(0) / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 -> "%dh %02dm %02ds".format(h, m, s)
            m > 0 -> "%dm %02ds".format(m, s)
            else -> "${s}s"
        }
    }
}
