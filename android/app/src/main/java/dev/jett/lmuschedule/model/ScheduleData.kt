package dev.jett.lmuschedule.model

import org.json.JSONObject
import java.time.Instant

/**
 * The stable internal schedule contract.
 *
 * Everything upstream (the Python fetcher in /fetcher, the in-app
 * SiteFetcher) produces JSON in exactly this shape; everything downstream
 * (tier pages, home-screen widget) consumes only this model. When
 * RaceControl's site changes, only the producers change.
 *
 * JSON shape:
 * {
 *   "generated_at_utc": "2026-12-02T17:48:11Z",
 *   "races":   [ {tier, series, track, duration_min, starts_utc[]}, ... ],
 *   "specials":[ ...same race objects... ]
 * }
 */
data class Race(
    val series: String,
    val track: String,
    val tier: String, // Bronze | Silver | Gold | Special
    val durationMin: Int,
    val startsMs: List<Long>, // UTC epoch millis, ascending
    /** The one start that matters for a hand-seeded Special (the
     *  running the user is actually entered in), from the seed's
     *  optional featured_start_utc; null for everything else. The
     *  Special tracker (util/Tracker.kt) anchors to it. */
    val featuredStartMs: Long? = null
) {
    fun endOf(startMs: Long): Long = startMs + durationMin * 60_000L

    /** Start of the race running right now, if any. */
    fun liveStart(nowMs: Long): Long? =
        startsMs.firstOrNull { s -> nowMs >= s && nowMs < endOf(s) }

    /** First start strictly in the future. */
    fun nextStart(nowMs: Long): Long? = startsMs.firstOrNull { it > nowMs }

    /**
     * The app card's headline start: the first start whose entry window
     * is still open. A session stays the headline until
     * [ENTERABLE_GRACE_MS] after it begins; once it is 5 s in, nobody
     * can enter any more (registration closes at the start), so the
     * card rolls forward to the next round. Ari's rule (v1.3) — the
     * widget's strictly-future logic, plus his 5 s grace.
     */
    fun enterableStart(nowMs: Long): Long? =
        startsMs.firstOrNull { nowMs < it + ENTERABLE_GRACE_MS }

    /** All starts whose entry window is still open, ascending. */
    fun enterableStarts(nowMs: Long): List<Long> =
        startsMs.filter { nowMs < it + ENTERABLE_GRACE_MS }

    /** Starts not yet finished (live one first, then upcoming). */
    fun relevantStarts(nowMs: Long): List<Long> =
        startsMs.filter { endOf(it) > nowMs }

    companion object {
        /** Grace after a start before the card rolls to the next round. */
        const val ENTERABLE_GRACE_MS = 5_000L
    }
}

data class Schedule(
    val generatedAtMs: Long,
    val races: List<Race>,
    val specials: List<Race>
) {
    fun racesForTier(tier: String): List<Race> =
        if (tier == TIER_SPECIAL) specials else races.filter { it.tier == tier }

    fun allRaces(): List<Race> = races + specials

    companion object {
        const val TIER_SPECIAL = "Special"
        val TIERS = listOf("Bronze", "Silver", "Gold", TIER_SPECIAL)

        private fun parseRace(o: JSONObject): Race {
            val arr = o.getJSONArray("starts_utc")
            val starts = ArrayList<Long>(arr.length())
            for (i in 0 until arr.length()) {
                starts.add(Instant.parse(arr.getString(i)).toEpochMilli())
            }
            val featured = o.optString("featured_start_utc", "")
            return Race(
                series = o.optString("series"),
                track = o.optString("track"),
                tier = o.optString("tier"),
                durationMin = o.optInt("duration_min"),
                startsMs = starts.sorted(),
                featuredStartMs = if (featured.isEmpty()) null else try {
                    Instant.parse(featured).toEpochMilli()
                } catch (e: Exception) {
                    null
                }
            )
        }

        private fun parseRaceArray(root: JSONObject, key: String): List<Race> {
            val arr = root.optJSONArray(key) ?: return emptyList()
            val out = ArrayList<Race>(arr.length())
            for (i in 0 until arr.length()) out.add(parseRace(arr.getJSONObject(i)))
            return out
        }

        /** Parse the main schedule JSON (races; specials in it are ignored in
         *  favour of the hand-seeded specials file, which is merged here). */
        fun parse(mainJson: String, specialsSeedJson: String?): Schedule {
            val root = JSONObject(mainJson)
            val generated = root.optString("generated_at_utc")
            val generatedMs = try {
                Instant.parse(generated).toEpochMilli()
            } catch (e: Exception) {
                0L
            }
            val specials = if (specialsSeedJson != null) {
                parseRaceArray(JSONObject(specialsSeedJson), "specials")
            } else {
                parseRaceArray(root, "specials")
            }
            return Schedule(generatedMs, parseRaceArray(root, "races"), specials)
        }
    }
}
