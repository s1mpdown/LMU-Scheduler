package dev.jett.lmuschedule.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * ============================================================
 *  ISOLATED SITE MODULE — every racecontrol.gg-specific
 *  assumption in the app lives in this one file.
 *
 *  Studio 397 announced a new RaceControl portal replacing
 *  this site during December 2026. When it lands, THIS file
 *  (and its twin, fetcher/fetch_schedule.py) gets rewritten;
 *  the JSON contract it emits (see model/ScheduleData) and
 *  everything downstream of it stay untouched.
 *
 *  Fetch posture (deliberate): Studio 397 is rate-limiting
 *  and IP-banning abusive third-party traffic. This fetcher
 *  sips: it is called at most a few times per day by
 *  RefreshWorker (6 h periodic + refresh-on-open when stale),
 *  identifies itself honestly, and never polls.
 * ============================================================
 */
object SiteFetcher {

    private const val HOME_URL = "https://racecontrol.gg/"
    private const val USER_AGENT =
        "LMU-Schedule-Widget/1.0 (personal schedule cache; a few fetches/day)"

    private val TIER_MAP = mapOf(
        "beginner" to "Bronze",
        "intermediate" to "Silver",
        "advanced" to "Gold"
    )

    private val CARD_RE = Regex("scheduled-race-card.*?</li>", RegexOption.DOT_MATCHES_ALL)
    private val TIER_RE = Regex(
        "tier-badge.*?>\\s*(beginner|intermediate|advanced)",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val NAME_RE = Regex("<h4[^>]*>([^<]+)</h4>")
    private val TRACK_RE = Regex(
        "fa-route.*?</span>\\s*<hr[^>]*>\\s*<span[^>]*>\\s*([^<]+)",
        RegexOption.DOT_MATCHES_ALL
    )
    private val DURATION_ROW_RE = Regex(
        "fa-timer.*?</span>\\s*<hr[^>]*>\\s*<span[^>]*>\\s*([^<]+)",
        RegexOption.DOT_MATCHES_ALL
    )
    private val HOURS_RE = Regex("(\\d+)\\s*h(?:ours?)?\\s*(?:(\\d+)\\s*m(?:inutes?)?)?")
    private val MINUTES_RE = Regex("(\\d+)\\s*minutes?")
    private val BADGE_RE = Regex(
        "(\\d{1,2})\\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\\s+at\\s+" +
            "(\\d{1,2}):(\\d{2})\\s*(am|pm)",
        RegexOption.IGNORE_CASE
    )
    private val MONTHS = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    /** Fetch the homepage and return the schedule in the stable JSON contract. */
    fun fetchScheduleJson(): String {
        val conn = URL(HOME_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        val html = conn.inputStream.bufferedReader().use { it.readText() }
        return parseHome(html)
    }

    internal fun parseHome(html: String): String {
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        val races = JSONArray()
        for (cardMatch in CARD_RE.findAll(html)) {
            val card = cardMatch.value
            val tierRaw = TIER_RE.find(card)?.groupValues?.get(1)?.lowercase() ?: continue
            val series = NAME_RE.find(card)?.groupValues?.get(1)?.trim() ?: continue
            val track = TRACK_RE.find(card)?.groupValues?.get(1)?.trim() ?: ""
            val starts = parseBadges(card, now)
            val race = JSONObject()
                .put("tier", TIER_MAP[tierRaw])
                .put("tier_raw", tierRaw)
                .put("series", series)
                .put("track", track)
                .put("duration_min", parseDurationMin(card) ?: 0)
                .put("starts_utc", JSONArray(starts))
            races.put(race)
        }
        return JSONObject()
            .put(
                "generated_at_utc",
                DateTimeFormatter.ISO_INSTANT.format(now.toInstant())
            )
            .put("source", "$HOME_URL (Upcoming Daily Races section)")
            .put("races", races)
            .put("specials", JSONArray())
            .toString()
    }

    private fun parseDurationMin(card: String): Int? {
        val text = DURATION_ROW_RE.find(card)?.groupValues?.get(1) ?: card
        HOURS_RE.find(text)?.let {
            return it.groupValues[1].toInt() * 60 +
                (it.groupValues[2].toIntOrNull() ?: 0)
        }
        return MINUTES_RE.find(text)?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * Badge times on the site read as UTC (verified empirically against the
     * live site 2026-12-02: the first badge on each card lands minutes after
     * fetch time when read as UTC). Badges are listed in start order; dates
     * roll forward whenever a badge would precede the previous one.
     */
    private fun parseBadges(card: String, nowUtc: ZonedDateTime): List<String> {
        val out = ArrayList<String>()
        var prev: LocalDateTime? = null
        for (m in BADGE_RE.findAll(card)) {
            val day = m.groupValues[1].toInt()
            val month = MONTHS.indexOf(
                m.groupValues[2].replaceFirstChar { it.uppercase() }
            ) + 1
            var hh = m.groupValues[3].toInt()
            val mm = m.groupValues[4].toInt()
            val pm = m.groupValues[5].equals("pm", ignoreCase = true)
            if (pm && hh != 12) hh += 12
            if (!pm && hh == 12) hh = 0
            var dt = LocalDateTime.of(nowUtc.year, month, day, hh, mm)
            if (prev == null) {
                val anchor = nowUtc.toLocalDateTime().minusHours(12)
                while (dt.isBefore(anchor)) dt = dt.plusDays(1)
            } else {
                while (!dt.isAfter(prev)) dt = dt.plusDays(1)
            }
            out.add(DateTimeFormatter.ISO_INSTANT.format(dt.toInstant(ZoneOffset.UTC)))
            prev = dt
        }
        return out
    }
}
