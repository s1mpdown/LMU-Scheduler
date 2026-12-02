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
}
