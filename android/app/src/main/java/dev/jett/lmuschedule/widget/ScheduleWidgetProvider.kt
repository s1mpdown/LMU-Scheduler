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
import dev.jett.lmuschedule.model.Schedule
import dev.jett.lmuschedule.ui.MainActivity
import dev.jett.lmuschedule.util.ClassImage
import dev.jett.lmuschedule.util.TimeFmt
import dev.jett.lmuschedule.util.TrackOutlines
import dev.jett.lmuschedule.util.Tracker
import dev.jett.lmuschedule.util.TrackerRender
import dev.jett.lmuschedule.util.TrackerState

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
 *  - Each tier slide is ALWAYS a countdown to that tier's next FUTURE
 *    start. The widget never shows a live/stopwatch state for the
 *    daily tiers (Ari's rule): the moment a start passes, the tier's
 *    slot advances to the following race in the same tier. No LIVE
 *    badge, no ELAPSED/LEFT here — the in-app cards keep the live
 *    behaviour, the widget does not. (The v1.8 Special slide below is
 *    the one designed exception: it is a tracker, not a stopwatch.)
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
 *  - v1.8 SPECIAL slide: when a Special event with a bundled track
 *    outline exists, the loop gains a fourth slide (Bronze → Silver →
 *    Gold → Special) carrying the TRACKER: a zoomed follow-window on
 *    the circuit ("| ∆ |" — the heading triangle pinned centre-frame,
 *    a hand's breadth of track either side, the full circuit never
 *    shown). Rendering is stepped, as RemoteViews demands: each tick
 *    re-renders the frame from the wall clock, so the marker is
 *    always at the true point of its real-time lap (2:01 for
 *    Silverstone). While the Special slide is on screen the chain
 *    tightens to ~3 s ticks (screen-on only; the slide still gets
 *    its full ~9 s — the extra ticks re-render WITHOUT advancing,
 *    gated on the slide's age). Lifecycle: before the race the
 *    tracker runs under the countdown; during the race window it
 *    keeps driving until the race is over; after the end it parks
 *    (marker at start/finish, FINISHED) and the slide drops out of
 *    the loop once a data refresh has landed since the finish. The
 *    tracker is ambient — Ari's pace around his own outline, never
 *    live telemetry.
 *  - v1.9 dwell rule: the Special slide counts DELIVERED in-place
 *    steps and cannot advance until at least two have landed (plus
 *    its ~9 s). v1.8 gated on slide age alone; because the chain's
 *    inexact alarms can be deferred past the whole 9 s window on
 *    One UI, the slide could advance on its first tick and the
 *    tracker never visibly moved (Ari's field report, 2026-12-04).
 *    Opening the app also re-arms the chain now
 *    (MainActivity.onResume → updateAll), so a chain killed or
 *    drifted while the app was away restarts from the one action
 *    the user demonstrably takes.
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
        // ACTION_ROTATE is the alarm chain's tick (advances only when
        // the current slide has had its ~9 s — the tightened tracker
        // ticks re-render in place); ACTION_ADVANCE is a tap on the
        // card and always advances immediately.
        if (intent.action == ACTION_ROTATE || intent.action == ACTION_ADVANCE) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(
                ComponentName(context, ScheduleWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) {
                renderAll(
                    context, mgr, ids,
                    advance = intent.action == ACTION_ROTATE,
                    forceAdvance = intent.action == ACTION_ADVANCE
                )
            }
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
        private const val KEY_SLIDE_SINCE = "slide_since_ms"
        private const val KEY_SPECIAL_STEPS = "special_steps"
        private const val KEY_FINISHED_GEN = "special_finished_gen"
        private const val ROTATE_MS = 9_000L
        private const val TRACKER_TICK_MS = 3_000L
        private const val ROTATE_SLOW_MS = 60_000L

        /** v1.9: in-place tracker steps that must be DELIVERED on
         *  the Special slide before it may advance (see renderAll). */
        private const val MIN_SPECIAL_STEPS = 2

        /** Tracker frame size for the widget background (3:2, RGB_565
         *  on the wire — small enough for the RemoteViews parcel). */
        private const val TRACKER_W = 512
        private const val TRACKER_H = 341

        /** The loop's fixed part, in order. The Special slide is
         *  appended by computeSlides when a tracked Special exists. */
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

        /** One slide: a tier's next race, or the tracked Special. */
        private data class Slide(
            val tier: String,
            val race: Race?,
            val startMs: Long?,
            val special: Boolean = false
        )

        private fun computeSlides(context: Context, now: Long): List<Slide> {
            // Guarded: corrupt cache or parse trouble must degrade to
            // empty slides, never to a dead widget.
            val schedule = try {
                ScheduleRepository.load(context)
            } catch (t: Throwable) {
                null
            }
            val slides = LOOP_TIERS.map { tier ->
                val best = schedule?.racesForTier(tier)?.mapNotNull { r ->
                    // nextStart is strictly future: a race that has
                    // started is skipped for its NEXT occurrence, and a
                    // live race never occupies the slot.
                    r.nextStart(now)?.let { s -> r to s }
                }?.minByOrNull { it.second }
                Slide(tier, best?.first, best?.second)
            }
            val special = schedule?.let { computeSpecialSlide(context, it, now) }
            return if (special != null) slides + special else slides
        }

        /**
         * The Special slide, when a Special event can be tracked:
         * its track has a bundled outline and it has an anchor start.
         * A finished event keeps its slide — parked, reading
         * FINISHED — until a schedule refresh lands (a newer
         * generatedAtMs than the data that first saw the finish);
         * then it drops out of the loop like any past event.
         */
        private fun computeSpecialSlide(
            context: Context,
            schedule: Schedule,
            now: Long
        ): Slide? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            for (race in schedule.specials) {
                val outline = try {
                    TrackOutlines.load(context, race.track)
                } catch (t: Throwable) {
                    null
                } ?: continue
                val anchor = Tracker.anchorStart(race, now) ?: continue
                val state = Tracker.state(race, now) ?: continue
                if (state == TrackerState.FINISHED) {
                    val seenGen = prefs.getLong(KEY_FINISHED_GEN, -1L)
                    if (seenGen < 0L) {
                        prefs.edit()
                            .putLong(KEY_FINISHED_GEN, schedule.generatedAtMs)
                            .apply()
                    } else if (schedule.generatedAtMs > seenGen) {
                        // A refresh has landed since the finish:
                        // the event leaves the loop.
                        prefs.edit().remove(KEY_FINISHED_GEN).apply()
                        continue
                    }
                } else if (prefs.contains(KEY_FINISHED_GEN)) {
                    prefs.edit().remove(KEY_FINISHED_GEN).apply()
                }
                return Slide(Schedule.TIER_SPECIAL, race, anchor, special = true)
            }
            return null
        }

        private fun renderAll(
            context: Context,
            mgr: AppWidgetManager,
            ids: IntArray,
            advance: Boolean,
            forceAdvance: Boolean = false
        ) {
            val now = System.currentTimeMillis()
            val slides = try {
                computeSlides(context, now)
            } catch (t: Throwable) {
                LOOP_TIERS.map { Slide(it, null, null) }
            }
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var index = prefs.getInt(KEY_SLIDE, 0)
            var since = prefs.getLong(KEY_SLIDE_SINCE, 0L)
            var steps = prefs.getInt(KEY_SPECIAL_STEPS, 0)
            // The slide on screen BEFORE this render decides.
            val current = slides[Math.floorMod(index, slides.size)]
            var arrived = false
            if (forceAdvance) {
                // A tap always advances immediately (v1.3 rule) —
                // the dwell below never overrides the user.
                index += 1
                since = now
                arrived = true
            } else if (advance && current.special) {
                // v1.9 — the frozen-widget-tracker fix. A rotation
                // tick on the Special slide delivers one in-place
                // step (this render pushes a fresh tracker frame,
                // phased from the wall clock). The slide may advance
                // only once MIN_SPECIAL_STEPS steps have actually
                // been delivered AND it has had its ~9 s. In v1.8
                // the age gate alone decided, and setAndAllowWhileIdle
                // makes no cadence promise — One UI defers these
                // alarms, so a first tick landing at ≥9 s advanced
                // the slide immediately and the Special showed one
                // static frame for its whole life while the loop
                // itself kept rotating, slower. Counting delivered
                // steps turns deferral into a longer slide life,
                // never into a frozen marker: the tracker visibly
                // moves before the slide is allowed to leave. With
                // punctual 3 s ticks the steps complete by ~6 s and
                // the ~9 s gate governs exactly as in v1.8.
                steps += 1
                if (steps > MIN_SPECIAL_STEPS && now - since >= ROTATE_MS) {
                    index += 1
                    since = now
                    arrived = true
                }
            } else if (advance && now - since >= ROTATE_MS) {
                // A plain tick advances only once the slide has had
                // its ~9 s.
                index += 1
                since = now
                arrived = true
            }
            if (since == 0L) since = now
            index = Math.floorMod(index, slides.size)
            // The arrival frame is not a step; a stale count must
            // never leak onto a non-Special slide or a fresh showing.
            if (arrived || !slides[index].special) steps = 0
            prefs.edit()
                .putInt(KEY_SLIDE, index)
                .putLong(KEY_SLIDE_SINCE, since)
                .putInt(KEY_SPECIAL_STEPS, steps)
                .apply()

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
                scheduleRotate(context, slides[index].special)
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
            if (slide.special && race != null && start != null) {
                return buildSpecialViews(context, views, race, start, now, rt)
            }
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

        /**
         * The Special slide: the tracker frame as the background
         * (rendered fresh from the wall clock at every refresh), the
         * event's name/track over it, and a state line — countdown
         * before the race, countdown to the end during it, FINISHED
         * (parked) after.
         */
        private fun buildSpecialViews(
            context: Context,
            views: RemoteViews,
            race: Race,
            anchor: Long,
            now: Long,
            rt: Long
        ): RemoteViews {
            val outline = try {
                TrackOutlines.load(context, race.track)
            } catch (t: Throwable) {
                null
            }
            val bmp = outline?.let {
                try {
                    TrackerRender.renderBitmap(
                        it, Tracker.phase(race, it, now), TRACKER_W, TRACKER_H
                    )
                } catch (t: Throwable) {
                    null
                }
            }
            if (bmp != null) {
                views.setImageViewBitmap(R.id.widget_bg, bmp)
            } else {
                views.setImageViewResource(R.id.widget_bg, ClassImage.forWidgetBg(race))
            }
            views.setTextViewText(R.id.widget_series, race.series)
            views.setTextViewText(R.id.widget_track, race.track)
            val end = race.endOf(anchor)
            when (Tracker.state(race, now)) {
                TrackerState.LIVE -> {
                    views.setTextViewText(
                        R.id.widget_startinfo, "Started ${TimeFmt.dayTime(anchor)}"
                    )
                    views.setTextViewText(R.id.widget_state_label, "ENDS IN")
                    views.setChronometer(
                        R.id.widget_chrono_main, rt + (end - now), null, true
                    )
                    views.setChronometerCountDown(R.id.widget_chrono_main, true)
                }
                TrackerState.FINISHED -> {
                    views.setTextViewText(
                        R.id.widget_startinfo, "Started ${TimeFmt.dayTime(anchor)}"
                    )
                    views.setTextViewText(R.id.widget_state_label, "FINISHED")
                    views.setChronometer(R.id.widget_chrono_main, rt, null, false)
                    views.setTextViewText(R.id.widget_chrono_main, "0:00")
                }
                else -> { // COUNTDOWN (and the impossible null)
                    views.setTextViewText(
                        R.id.widget_startinfo, "Starts ${TimeFmt.dayTime(anchor)}"
                    )
                    views.setTextViewText(R.id.widget_state_label, "STARTS IN")
                    views.setChronometer(
                        R.id.widget_chrono_main, rt + (anchor - now), null, true
                    )
                    views.setChronometerCountDown(R.id.widget_chrono_main, true)
                }
            }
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
         * interactive — tightened to ~3 s while the Special slide is
         * showing, so its tracker steps at a livelier cadence (the
         * slide-age gate in renderAll keeps the slide itself at
         * ~9 s); 60 s while the screen is off (the loop is invisible
         * then, so it idles slowly and self-corrects within a minute
         * of the screen coming back). Inexact + allow-while-idle: no
         * exact-alarm permission needed, and Doze may defer a tick —
         * the next one re-renders from fresh local data anyway.
         */
        private fun scheduleRotate(context: Context, currentIsSpecial: Boolean) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val delay = when {
                !pm.isInteractive -> ROTATE_SLOW_MS
                currentIsSpecial -> TRACKER_TICK_MS
                else -> ROTATE_MS
            }
            am.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + delay,
                rotateIntent(context)
            )
        }
    }
}
