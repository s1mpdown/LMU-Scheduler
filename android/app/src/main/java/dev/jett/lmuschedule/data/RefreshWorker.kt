package dev.jett.lmuschedule.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.jett.lmuschedule.widget.ScheduleWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Background schedule refresh. Cadence is deliberately gentle (see the
 * fetch-posture note in SiteFetcher): one periodic pull every 6 hours,
 * plus a one-time pull when the app is opened with data older than
 * 3 hours, and the manual REFRESH button. Nothing polls per-minute.
 *
 * BOUNDARY CHAIN (v1.4): racecontrol.gg's homepage only ever lists the
 * remainder of the CURRENT UTC day — every series' starts stop at the
 * UTC day boundary, so the data bleeds out every morning (the last
 * JST-morning starts are gone hours before the next slate exists).
 * A one-time job is therefore armed for just after each UTC midnight
 * (00:05 UTC, once the new slate is live); when it runs it re-arms
 * the next day's job BEFORE fetching, so the chain survives a failed
 * fetch. WorkManager timing is inexact (doze/battery), so the 6 h
 * periodic and the on-open stale check remain as backstops — the
 * boundary job just makes the common case land minutes after the
 * slate drops instead of hours later.
 */
class RefreshWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // Boundary jobs re-arm the chain first: even if this fetch
        // fails, tomorrow's boundary pull is already scheduled.
        if (inputData.getBoolean(KEY_BOUNDARY, false)) {
            scheduleNextBoundary(applicationContext)
        }
        try {
            val json = SiteFetcher.fetchScheduleJson()
            ScheduleRepository.saveFetched(applicationContext, json)
            ScheduleWidgetProvider.updateAll(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val PERIODIC_NAME = "schedule-refresh-periodic"
        const val ONETIME_NAME = "schedule-refresh-now"
        private const val BOUNDARY_NAME = "schedule-refresh-boundary"
        private const val KEY_BOUNDARY = "boundary"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        /** Arm the one-time job for just after the next UTC midnight. */
        fun scheduleNextBoundary(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(constraints)
                .setInitialDelay(
                    nextBoundaryDelayMs(System.currentTimeMillis()),
                    TimeUnit.MILLISECONDS
                )
                .setInputData(workDataOf(KEY_BOUNDARY to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                BOUNDARY_NAME, ExistingWorkPolicy.REPLACE, request
            )
        }

        /** Ms until the next 00:05 UTC (today's if still ahead, else
         *  tomorrow's). 00:05, not 00:00: the new slate must be live
         *  before we pull it. */
        internal fun nextBoundaryDelayMs(nowMs: Long): Long {
            val now = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC)
            var candidate = now.toLocalDate()
                .atTime(0, 5).atZone(ZoneOffset.UTC)
            if (!candidate.isAfter(now)) candidate = candidate.plusDays(1)
            return Duration.between(now, candidate).toMillis()
        }

        /**
         * Enqueue an immediate refresh and return the work request's
         * id, so the caller can observe THIS request's WorkInfo —
         * observing the unique-work list instead can hand back a
         * previous run's terminal state and fake a completion.
         */
        fun refreshNow(context: Context): UUID {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONETIME_NAME, ExistingWorkPolicy.REPLACE, request
            )
            return request.id
        }
    }
}
