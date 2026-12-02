package dev.jett.lmuschedule.data

import android.content.Context
import dev.jett.lmuschedule.model.Schedule
import java.io.File

/**
 * Loads the schedule from (in priority order) the last successful fetch
 * cached in filesDir, or the bundled sample in assets. Special Events come
 * from the hand-seeded assets file: Studio 397 does not publish official
 * specials on the public RaceControl site (in-game only, checked
 * 2026-12-02), so the fetcher never provides them.
 */
object ScheduleRepository {
    private const val CACHE_FILE = "schedule_cache.json"
    private const val ASSET_SCHEDULE = "schedule.json"
    private const val ASSET_SPECIALS = "specials_seed.json"

    @Volatile
    private var cached: Schedule? = null

    fun load(context: Context): Schedule {
        cached?.let { return it }
        val mainJson = readCache(context) ?: readAsset(context, ASSET_SCHEDULE)
        val seedJson = readAsset(context, ASSET_SPECIALS)
        return Schedule.parse(mainJson, seedJson).also { cached = it }
    }

    fun saveFetched(context: Context, json: String) {
        File(context.filesDir, CACHE_FILE).writeText(json)
        cached = null // force re-parse with the seed merged
    }

    fun isStale(context: Context, maxAgeMs: Long): Boolean {
        val s = load(context)
        if (s.generatedAtMs == 0L) return true
        return System.currentTimeMillis() - s.generatedAtMs > maxAgeMs
    }

    private fun readCache(context: Context): String? {
        val f = File(context.filesDir, CACHE_FILE)
        return if (f.exists()) f.readText() else null
    }

    private fun readAsset(context: Context, name: String): String =
        context.assets.open(name).bufferedReader().use { it.readText() }
}
