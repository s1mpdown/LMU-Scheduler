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
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Background schedule refresh. Cadence matches the signed-out public
 * preview's ~1 h daily horizon (see SiteFetcher): one periodic pull
 * every hour, plus a one-time pull when the app is opened with data
 * older than 15 minutes, and the manual REFRESH button. Still polite:
 * one bounded homepage render per pull, nothing polls per-minute.
 *
 * The v1.4 UTC-midnight boundary chain is gone — the new portal's
 * preview rolls continuously, there is no daily slate drop to catch.
 * schedulePeriodic cancels any boundary job an older install left
 * enqueued so it cannot keep re-arming itself.
 */
class RefreshWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            // SiteFetcher renders on the main thread internally and
            // suspends until the cards are extracted (bounded).
            val json = SiteFetcher.fetchScheduleJson(applicationContext)
            ScheduleRepository.saveFetched(applicationContext, json)
            ScheduleWidgetProvider.updateAll(applicationContext)
            Result.success()
        } catch (e: Exception) {
            // Failure, not retry: retry backoff left the UI/worker in
            // limbo and hammered a struggling render. The hourly
            // periodic is the next attempt; manual refresh can retry
            // immediately by hand.
            Result.failure(
                workDataOf("error" to (e.message ?: "Refresh failed"))
            )
        }
    }

    companion object {
        private const val PERIODIC_NAME = "schedule-refresh-periodic"
        const val ONETIME_NAME = "schedule-refresh-now"
        private const val LEGACY_BOUNDARY_NAME = "schedule-refresh-boundary"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            val wm = WorkManager.getInstance(context)
            // UPDATE (not KEEP) so installs carrying the old 6 h
            // periodic actually move to the hourly cadence.
            wm.enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
            )
            wm.cancelUniqueWork(LEGACY_BOUNDARY_NAME)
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
