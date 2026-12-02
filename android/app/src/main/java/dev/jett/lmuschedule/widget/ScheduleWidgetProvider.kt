package dev.jett.lmuschedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ScheduleRepository
import dev.jett.lmuschedule.model.Race
import dev.jett.lmuschedule.ui.MainActivity
import dev.jett.lmuschedule.util.ClassImage
import dev.jett.lmuschedule.util.TimeFmt

/**
 * 4x2 home-screen widget — v1.2 redesign (Ari's verdict on v1.1: "widget
 * work but weird and only see one races at the time").
 *
 *  - The race photo is now the FULL-BLEED BACKGROUND of the card, with
 *    all text on top over a gradient scrim (bg_widget_scrim). The photo
 *    is an 800px pre-scaled variant (wbg_*) referenced BY RESOURCE ID —
 *    no bitmap ever crosses the RemoteViews transaction, keeping the
 *    payload as small as v1.1's.
 *  - The widget LOOPS through tiers: next Bronze race → next Silver →
 *    next Gold → repeat, ~9 s per slide. The local clock (a system
 *    TextClock) is pinned and never part of the rotation.
 *  - Each slide is ALWAYS a countdown to that tier's next FUTURE start.
 *    The widget never shows a live/stopwatch state (Ari's rule): the
 *    moment a start passes, the tier's slot advances to the following
 *    race in the same tier. No LIVE badge, no ELAPSED/LEFT here — the
 *    in-app cards keep the live behaviour, the widget does not.
 *  - Rotation engine: a self-rescheduling alarm chain. Every render
 *    arms the next tick (~9 s while the screen is interactive, 60 s
 *    while it is off, via setAndAllowWhileIdle — no exact-alarm
 *    permission needed). Each tick re-renders synchronously from the
 *    local cache with the next slide index. The chain re-arms on every
 *    system update and data refresh, and stops when no widgets remain.
 *    (ViewFlipper auto-flip was rejected: whether the One UI host
 *    honours autoStart is not verifiable from here, and a stalled
 *    flipper fails silently. The alarm chain is deterministic.)
 *  - Reliability rules from v1.1 all stand: synchronous render inside
 *    the broadcast, every step guarded, any failure degrades to the
 *    minimal text-only fallback layout.
 *  - v1.3 taps: widgets can't take swipes (the launcher owns the
 *    gesture), so tapping the CARD advances the loop to the next slide
 *    immediately. The tap goes through the same advance+render path as
 *    a rotation tick, and renderAll re-arms the alarm chain from that
 *    moment — the pending tick is the same PendingIntent, so it is
 *    replaced, never doubled (no advance-a-second-later surprise).
 *    The pinned CLOCK strip keeps the open-the-app tap; the card
 *    itself is advance-only.
 */
class ScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        renderAll(context, appWidgetManager, appWidgetIds, advance = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // ACTION_ROTATE is the alarm chain's tick; ACTION_ADVANCE is a
        // tap on the card. Both do the same thing: advance one slide,
        // re-render now, and re-arm the chain from this moment.
        if (intent.action == ACTION_ROTATE || intent.action == ACTION_ADVANCE) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(
                ComponentName(context, ScheduleWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) renderAll(context, mgr, ids, advance = true)
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(rotateIntent(context))
        } catch (t: Throwable) {
            // Nothing to clean up if this fails.
        }
    }

    companion object {
        const val ACTION_ROTATE = "dev.jett.lmuschedule.action.WIDGET_ROTATE"
        const val ACTION_ADVANCE = "dev.jett.lmuschedule.action.WIDGET_ADVANCE"

        private const val PREFS = "widget_state"
        private const val KEY_SLIDE = "slide_index"
        private const val ROTATE_MS = 9_000L
        private const val ROTATE_SLOW_MS = 60_000L

        /** The loop, in order. Specials are not part of the widget loop. */
        private val LOOP_TIERS = listOf("Bronze", "Silver", "Gold")

        /** Safe to call from any thread (used by RefreshWorker). */
        fun updateAll(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(
                    ComponentName(context, ScheduleWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) renderAll(context, mgr, ids, advance = false)
            } catch (t: Throwable) {
                // A background refresh must never crash the worker.
            }
        }

        /** One tier's slide: its next race with a FUTURE start, if any. */
        private data class Slide(val tier: String, val race: Race?, val startMs: Long?)

        private fun computeSlides(context: Context, now: Long): List<Slide> {
            // Guarded: corrupt cache or parse trouble must degrade to
            // empty slides, never to a dead widget.
            val schedule = try {
                ScheduleRepository.load(context)
            } catch (t: Throwable) {
                null
            }
            return LOOP_TIERS.map { tier ->
                val best = schedule?.racesForTier(tier)?.mapNotNull { r ->
                    // nextStart is strictly future: a race that has
                    // started is skipped for its NEXT occurrence, and a
                    // live race never occupies the slot.
                    r.nextStart(now)?.let { s -> r to s }
                }?.minByOrNull { it.second }
                Slide(tier, best?.first, best?.second)
            }
        }

        private fun renderAll(
            context: Context,
            mgr: AppWidgetManager,
            ids: IntArray,
            advance: Boolean
        ) {
            val now = System.currentTimeMillis()
            val slides = try {
                computeSlides(context, now)
            } catch (t: Throwable) {
                LOOP_TIERS.map { Slide(it, null, null) }
            }
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var index = prefs.getInt(KEY_SLIDE, 0)
            if (advance) index += 1
            index = Math.floorMod(index, slides.size)
            prefs.edit().putInt(KEY_SLIDE, index).apply()

            for (id in ids) {
                try {
                    mgr.updateAppWidget(id, buildViews(context, slides, index, now))
                } catch (t: Throwable) {
                    try {
                        mgr.updateAppWidget(id, fallbackViews(context))
                    } catch (t2: Throwable) {
                        // Nothing more we can do for this id.
                    }
                }
            }
            try {
                scheduleRotate(context)
            } catch (t: Throwable) {
                // The 30-minute updatePeriodMillis backstop still runs.
            }
        }

        private fun launchIntent(context: Context): PendingIntent {
            val launch = Intent(context, MainActivity::class.java)
            return PendingIntent.getActivity(
                context, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /** Minimal text-only views: clock + name, always inflatable. */
        private fun fallbackViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_fallback)
            views.setOnClickPendingIntent(R.id.widget_fallback_root, launchIntent(context))
            return views
        }

        private fun buildViews(
            context: Context,
            slides: List<Slide>,
            index: Int,
            now: Long
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            val rt = SystemClock.elapsedRealtime()
            val slide = slides[index]

            views.setTextViewText(R.id.widget_date, TimeFmt.day(now))
            // Tap targets (v1.3): the card advances the loop; the
            // pinned clock strip opens the app. The strip is a child of
            // the root, so its intent wins where the two overlap.
            views.setOnClickPendingIntent(R.id.widget_root, advanceIntent(context))
            views.setOnClickPendingIntent(R.id.widget_clock_strip, launchIntent(context))
            views.setTextViewText(
                R.id.widget_dots,
                slides.indices.joinToString("  ") { if (it == index) "●" else "○" }
            )

            val tierColor = ContextCompat.getColor(
                context,
                when (slide.tier) {
                    "Bronze" -> R.color.bronze
                    "Silver" -> R.color.silver
                    "Gold" -> R.color.gold
                    else -> R.color.special
                }
            )
            views.setTextViewText(R.id.widget_tier, slide.tier.uppercase())
            views.setTextColor(R.id.widget_tier, tierColor)

            val race = slide.race
            val start = slide.startMs
            if (race == null || start == null) {
                // Honest empty state (v1.4): this tier's published
                // starts have run out for the current UTC day — say
                // so, and when the new slate lands.
                views.setImageViewResource(R.id.widget_bg, ClassImage.widgetBgFallback())
                views.setTextViewText(R.id.widget_series, "No more starts in today's schedule")
                views.setTextViewText(R.id.widget_track, "")
                views.setTextViewText(
                    R.id.widget_startinfo,
                    "New slate at ${TimeFmt.nextSlateTime(now)}"
                )
                views.setTextViewText(R.id.widget_state_label, "")
                views.setChronometer(R.id.widget_chrono_main, rt, null, false)
                views.setTextViewText(R.id.widget_chrono_main, "--:--")
                return views
            }

            views.setImageViewResource(R.id.widget_bg, ClassImage.forWidgetBg(race))
            views.setTextViewText(R.id.widget_series, race.series)
            views.setTextViewText(R.id.widget_track, race.track)
            views.setTextViewText(
                R.id.widget_startinfo, "Starts ${TimeFmt.dayTime(start)}"
            )
            views.setTextViewText(R.id.widget_state_label, "STARTS IN")
            views.setChronometer(
                R.id.widget_chrono_main, rt + (start - now), null, true
            )
            views.setChronometerCountDown(R.id.widget_chrono_main, true)
            return views
        }

        private fun rotateIntent(context: Context): PendingIntent {
            val intent = Intent(context, ScheduleWidgetProvider::class.java)
                .setAction(ACTION_ROTATE)
            return PendingIntent.getBroadcast(
                context, 9, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /** Tap-to-advance broadcast (the card's click target). */
        private fun advanceIntent(context: Context): PendingIntent {
            val intent = Intent(context, ScheduleWidgetProvider::class.java)
                .setAction(ACTION_ADVANCE)
            return PendingIntent.getBroadcast(
                context, 10, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        /**
         * Arm the next rotation tick. ~9 s while the screen is
         * interactive; 60 s while it is off (the loop is invisible then,
         * so it idles slowly and self-corrects within a minute of the
         * screen coming back). Inexact + allow-while-idle: no
         * exact-alarm permission needed, and Doze may defer a tick —
         * the next one re-renders from fresh local data anyway.
         */
        private fun scheduleRotate(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val delay = if (pm.isInteractive) ROTATE_MS else ROTATE_SLOW_MS
            am.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + delay,
                rotateIntent(context)
            )
        }
    }
}
