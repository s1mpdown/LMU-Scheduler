package dev.jett.lmuschedule.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ScheduleRepository
import dev.jett.lmuschedule.model.Race
import dev.jett.lmuschedule.ui.MainActivity
import dev.jett.lmuschedule.util.ClassImage
import dev.jett.lmuschedule.util.TimeFmt

/**
 * 4x2 home-screen widget: big local clock (a system TextClock), the next
 * race with a SMALL pre-scaled class thumbnail, and a Chronometer that
 * counts DOWN to the start and flips to a stopwatch at the start
 * (elapsed + remaining, since LMU races are timed). TextClock and
 * Chronometer are rendered by the launcher itself — they tick every
 * second without waking the app. A one-shot alarm at the next start/end
 * boundary wakes the provider to flip modes; the 30-minute
 * updatePeriodMillis is only a backstop. The clock is schedule-based
 * (start + duration), not telemetry.
 *
 * v1.1 RELIABILITY REWRITE — v1.0's widget failed to render on One UI
 * ("Couldn't add widget"). Hardening applied on every front:
 *  - Rendering is SYNCHRONOUS inside onUpdate (local JSON parse only).
 *    v1.0 used goAsync() + a worker thread; if the process was killed or
 *    stalled before updateAppWidget, the launcher showed its error view.
 *  - EVERY step is guarded: a data-load failure degrades to the no-data
 *    state, and any remaining failure degrades to a minimal text-only
 *    fallback layout, so the widget always renders SOMETHING.
 *  - The photo is a pre-scaled ~336px thumbnail (wimg_*), never the
 *    1280px card image — the v1.0 widget made the launcher decode a
 *    full-size bitmap for an 84dp slot.
 *  - The layout uses only views from the documented RemoteViews
 *    whitelist (the rainbow strip is an ImageView, not a plain View).
 */
class ScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        renderAll(context, appWidgetManager, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_BOUNDARY) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(
                ComponentName(context, ScheduleWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) renderAll(context, mgr, ids)
        }
    }

    companion object {
        const val ACTION_BOUNDARY = "dev.jett.lmuschedule.action.RACE_BOUNDARY"

        /** Safe to call from any thread (used by RefreshWorker). */
        fun updateAll(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(
                    ComponentName(context, ScheduleWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) renderAll(context, mgr, ids)
            } catch (t: Throwable) {
                // A background refresh must never crash the worker.
            }
        }

        private data class State(
            val race: Race?,
            val liveStart: Long?,
            val nextStart: Long?,
            val boundaryMs: Long?
        )

        private fun computeState(context: Context, now: Long): State {
            // Guarded: corrupt cache or parse trouble must degrade to
            // the no-data widget, never to a dead widget.
            val all = try {
                ScheduleRepository.load(context).allRaces()
            } catch (t: Throwable) {
                return State(null, null, null, null)
            }
            val live = all.mapNotNull { r ->
                r.liveStart(now)?.let { s -> r to s }
            }.minByOrNull { it.second }
            if (live != null) {
                return State(live.first, live.second, null, live.first.endOf(live.second))
            }
            val next = all.mapNotNull { r ->
                r.nextStart(now)?.let { s -> r to s }
            }.minByOrNull { it.second }
            return State(next?.first, null, next?.second, next?.second)
        }

        private fun renderAll(
            context: Context,
            mgr: AppWidgetManager,
            ids: IntArray
        ) {
            val now = System.currentTimeMillis()
            val state = try {
                computeState(context, now)
            } catch (t: Throwable) {
                State(null, null, null, null)
            }
            for (id in ids) {
                try {
                    mgr.updateAppWidget(id, buildViews(context, state, now))
                } catch (t: Throwable) {
                    try {
                        mgr.updateAppWidget(id, fallbackViews(context))
                    } catch (t2: Throwable) {
                        // Nothing more we can do for this id.
                    }
                }
            }
            try {
                scheduleBoundaryAlarm(context, state.boundaryMs)
            } catch (t: Throwable) {
                // Alarm is an optimisation; the 30-min period still runs.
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

        private fun buildViews(context: Context, state: State, now: Long): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            val rt = SystemClock.elapsedRealtime()

            views.setTextViewText(R.id.widget_date, TimeFmt.day(now))
            views.setOnClickPendingIntent(R.id.widget_root, launchIntent(context))

            val race = state.race
            if (race == null) {
                views.setTextViewText(R.id.widget_tier, "LMU")
                views.setTextViewText(R.id.widget_series, "No upcoming races")
                views.setTextViewText(R.id.widget_track, "Open the app to refresh")
                views.setTextViewText(R.id.widget_startinfo, "")
                views.setImageViewResource(R.id.widget_photo, ClassImage.widgetFallback())
                views.setTextViewText(R.id.widget_state_label, "NO DATA")
                views.setChronometer(R.id.widget_chrono_main, rt, null, false)
                views.setViewVisibility(R.id.widget_state_label2, View.GONE)
                views.setViewVisibility(R.id.widget_chrono_second, View.GONE)
                return views
            }

            views.setImageViewResource(R.id.widget_photo, ClassImage.forWidget(race))
            views.setTextViewText(R.id.widget_series, race.series)
            views.setTextViewText(R.id.widget_track, race.track)

            val tierColor = ContextCompat.getColor(
                context,
                when (race.tier) {
                    "Bronze" -> R.color.bronze
                    "Silver" -> R.color.silver
                    "Gold" -> R.color.gold
                    else -> R.color.special
                }
            )

            if (state.liveStart != null) {
                val end = race.endOf(state.liveStart)
                views.setTextViewText(
                    R.id.widget_tier, (race.tier + " · LIVE").uppercase()
                )
                views.setTextColor(
                    R.id.widget_tier,
                    ContextCompat.getColor(context, R.color.live_red)
                )
                views.setTextViewText(
                    R.id.widget_startinfo, "Ends ${TimeFmt.time(end)}"
                )
                views.setTextViewText(R.id.widget_state_label, "ELAPSED")
                views.setChronometer(
                    R.id.widget_chrono_main, rt - (now - state.liveStart), null, true
                )
                views.setChronometerCountDown(R.id.widget_chrono_main, false)
                views.setViewVisibility(R.id.widget_state_label2, View.VISIBLE)
                views.setViewVisibility(R.id.widget_chrono_second, View.VISIBLE)
                views.setChronometer(
                    R.id.widget_chrono_second, rt + (end - now), null, true
                )
                views.setChronometerCountDown(R.id.widget_chrono_second, true)
            } else if (state.nextStart != null) {
                views.setTextViewText(R.id.widget_tier, race.tier.uppercase())
                views.setTextColor(R.id.widget_tier, tierColor)
                views.setTextViewText(
                    R.id.widget_startinfo, "Starts ${TimeFmt.dayTime(state.nextStart)}"
                )
                views.setTextViewText(R.id.widget_state_label, "STARTS IN")
                views.setChronometer(
                    R.id.widget_chrono_main, rt + (state.nextStart - now), null, true
                )
                views.setChronometerCountDown(R.id.widget_chrono_main, true)
                views.setViewVisibility(R.id.widget_state_label2, View.GONE)
                views.setViewVisibility(R.id.widget_chrono_second, View.GONE)
            }
            return views
        }

        private fun scheduleBoundaryAlarm(context: Context, boundaryMs: Long?) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ScheduleWidgetProvider::class.java)
                .setAction(ACTION_BOUNDARY)
            val pi = PendingIntent.getBroadcast(
                context, 7, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (boundaryMs == null) {
                am.cancel(pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, boundaryMs, pi)
            }
        }
    }
}
