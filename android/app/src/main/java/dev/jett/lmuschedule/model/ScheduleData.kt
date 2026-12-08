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
 *   "races":   [ {tier, series, track, duration_min, starts_utc[],
 *                  url, dlc_required}, ... ],
 *   "specials":[ ...same race objects... ]
 * }
 *
 * url / dlc_required are additive (v2.0 public-preview cards); older
 * JSON without them parses with empty/false values.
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
    val featuredStartMs: Long? = null,
    /** Official RaceControl event page from the public-preview card;
     *  empty for hand-seeded/bundled entries. */
    val url: String = "",
    /** The card carried a DLC warning label. */
    val dlcRequired: Boolean = false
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
                },
                url = o.optString("url"),
                dlcRequired = o.optBoolean("dlc_required", false)
            )
        }

        private fun parseRaceArray(root: JSONObject, key: String): List<Race> {
            val arr = root.optJSONArray(key) ?: return emptyList()
            val out = ArrayList<Race>(arr.length())
            for (i in 0 until arr.length()) out.add(parseRace(arr.getJSONObject(i)))
            return out
        }

        /**
         * Parse the main schedule JSON. Fetched specials (the public
         * homepage preview now lists them) are merged with the
         * hand-seeded seed: a fetched card matching a seeded event
         * folds its starts into the seed entry, whose
         * featured_start_utc (the tracker anchor) always wins;
         * unmatched fetched specials are appended.
         */
        fun parse(mainJson: String, specialsSeedJson: String?): Schedule {
            val root = JSONObject(mainJson)
            val generated = root.optString("generated_at_utc")
            val generatedMs = try {
                Instant.parse(generated).toEpochMilli()
            } catch (e: Exception) {
                0L
            }
            val fetched = parseRaceArray(root, "specials")
            val specials = if (specialsSeedJson != null) {
                mergeSpecials(
                    fetched,
                    parseRaceArray(JSONObject(specialsSeedJson), "specials")
                )
            } else {
                fetched
            }
            return Schedule(generatedMs, parseRaceArray(root, "races"), specials)
        }

        /**
         * Fold fetched specials into the seeded list. A match is the
         * same event URL, or the same series name (case-insensitive).
         * Seeded starts are exact and win: a fetched start within two
         * minutes of a seeded start is the same running seen through
         * a rounded countdown, so it is dropped, not duplicated.
         * featuredStartMs is deliberately untouched.
         */
        private fun mergeSpecials(
            fetched: List<Race>,
            seeded: List<Race>
        ): List<Race> {
            val out = seeded.toMutableList()
            for (f in fetched) {
                val idx = out.indexOfFirst { s ->
                    (f.url.isNotEmpty() && f.url == s.url) ||
                        f.series.equals(s.series, ignoreCase = true)
                }
                if (idx < 0) {
                    out.add(f)
                    continue
                }
                val s = out[idx]
                val starts = s.startsMs.toMutableList()
                for (start in f.startsMs) {
                    if (starts.none { kotlin.math.abs(it - start) <= 120_000L }) {
                        starts.add(start)
                    }
                }
                starts.sort()
                out[idx] = s.copy(
                    startsMs = starts,
                    url = s.url.ifEmpty { f.url },
                    dlcRequired = s.dlcRequired || f.dlcRequired,
                    durationMin = if (s.durationMin == 0) f.durationMin
                    else s.durationMin,
                    track = s.track.ifEmpty { f.track }
                )
            }
            return out
        }
    }
}
