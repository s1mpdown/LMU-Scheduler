package dev.jett.lmuschedule.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * ============================================================
 *  ISOLATED SITE MODULE — every racecontrol.gg-specific
 *  assumption in the app lives in this one file (twins:
 *  fetcher/fetch_schedule.py, windows/fetcher.go).
 *
 *  The current RaceControl portal (verified signed-out
 *  2026-12-09) is a client-rendered SPA. Its public homepage
 *  preview shows six daily cards and four special-event
 *  cards; each card anchors to /event/daily/<uuid> or
 *  /event/special/<uuid> (older: specialevent) and its rendered leaf text runs
 *  tier, [DLC warning], series/event, track, layout,
 *  duration, relative countdown. No machine-readable
 *  timestamp or public API is exposed, so starts are derived
 *  from the countdown at fetch time, rounded to the minute;
 *  far-out specials are approximate until seen nearer.
 *
 *  Rendering: a hidden WebView loads the signed-out public
 *  homepage, polls the DOM (bounded) for the event anchors,
 *  extracts href + leaf-text sequence, and is destroyed.
 *  No login, no cookies, no profile/rating data — ever.
 *
 *  Fetch posture (deliberate): polite cadence (~1 h periodic
 *  + refresh-on-open when stale >15 min + manual refresh),
 *  matching the ~1 h public daily horizon. The fetcher
 *  identifies itself honestly and never polls the site
 *  beyond the one bounded render.
 * ============================================================
 */
object SiteFetcher {

    private const val HOME_URL = "https://racecontrol.gg/"
    // A bare custom UA can be bot-walled by the SPA host; present as a
    // normal Android WebView with the app token appended honestly.
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36 " +
            "LMU-Schedule-Widget/2.2"
    private const val RENDER_TIMEOUT_MS = 20_000L
    private const val WATCHDOG_MS = 25_000L
    private const val POLL_INTERVAL_MS = 750L

    private val TIER_MAP = mapOf(
        "beginner" to "Bronze",
        "intermediate" to "Silver",
        "advanced" to "Gold"
    )
    private val EVENT_HREF_RE =
        Regex("""/event/(daily|special(?:event)?)/[^/?#]+""", RegexOption.IGNORE_CASE)
    private val DURATION_RE =
        Regex("""^(?:(\d+)\s*H)?\s*(?:(\d+)\s*M)?$""", RegexOption.IGNORE_CASE)
    private val COUNTDOWN_RE =
        Regex("""^(?:(\d+)\s*D)?\s*(?:(\d+)\s*H)?\s*(?:(\d+)\s*M)?$""",
            RegexOption.IGNORE_CASE)
    private val SPACE_RE = Regex("""\s+""")

    /** Extract rendered event anchors: href + leaf text sequence. */
    private val EXTRACT_JS = """
        (function() {
          var anchors = document.querySelectorAll(
            'a[href*="/event/daily/"], a[href*="/event/special/"] , a[href*="/event/specialevent/"]');
          var cards = [];
          anchors.forEach(function(a) {
            var leaves = [];
            a.querySelectorAll('*').forEach(function(el) {
              if (el.children.length === 0) {
                var t = (el.textContent || '').replace(/\s+/g, ' ').trim();
                if (t) leaves.push(t);
              }
            });
            var lines = (a.innerText || '').split(/\n+/).map(function(x){
              return x.replace(/\s+/g, ' ').trim();
            }).filter(function(x){ return x; });
            if (lines.length >= 5) leaves = lines;
            if (leaves.length === 0) {
              var t = (a.textContent || '').replace(/\s+/g, ' ').trim();
              if (t) leaves.push(t);
            }
            cards.push({href: a.getAttribute('href') || a.href, leaves: leaves});
          });
          var body = document.body ? (document.body.innerText || '') : '';
          return JSON.stringify({cards: cards, body: body.slice(0, 500)});
        })()
    """.trimIndent()

    private data class RenderedCard(val href: String, val leaves: List<String>)

    private data class ParsedCard(
        val kind: String,
        val tier: String,
        val tierRaw: String,
        val series: String,
        val track: String,
        val durationMin: Int,
        val startMs: Long,
        val url: String,
        val dlcRequired: Boolean
    )

    /**
     * Render the public homepage in a hidden WebView and return the
     * schedule in the stable JSON contract. Fails cleanly (throws) on
     * maintenance / no cards / render errors so RefreshWorker keeps
     * the last good cache.
     */
    suspend fun fetchScheduleJson(context: Context): String =
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            var webView: WebView? = null
            var finished = false
            var pageFinished = false
            var maintenancePolls = 0
            val startedAt = System.currentTimeMillis()

            fun cleanup() {
                handler.removeCallbacksAndMessages(null)
                webView?.let { wv ->
                    try {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.removeAllViews()
                        wv.destroy()
                    } catch (_: Exception) {
                        // Destruction is best-effort; the render is over.
                    }
                }
                webView = null
            }

            fun succeed(json: String) {
                if (finished) return
                finished = true
                cleanup()
                if (cont.isActive) cont.resume(json)
            }

            fun fail(message: String) {
                if (finished) return
                finished = true
                cleanup()
                if (cont.isActive) {
                    cont.resumeWithException(IllegalStateException(message))
                }
            }

            cont.invokeOnCancellation {
                handler.post {
                    finished = true
                    cleanup()
                }
            }

            // Hard watchdog: the poll timeout only runs inside the
            // evaluateJavascript callback, and a detached WebView can
            // stall that callback indefinitely (v2.0 field report:
            // stuck on REFRESHING). This timer is independent of the
            // WebView and guarantees the worker always settles.
            handler.postDelayed({
                fail(
                    "RaceControl public preview did not render in time " +
                        "— keeping the last schedule"
                )
            }, WATCHDOG_MS)

            handler.post {
                if (finished) return@post
                try {
                    // Signed-out only. Site cookies stay inside the
                    // app WebView (never a user login); refusing them
                    // can stall the SPA/edge checks.
                    CookieManager.getInstance().setAcceptCookie(true)
                    val wv = WebView(context.applicationContext)
                    webView = wv
                    // Give the detached WebView a real viewport and
                    // resume its timers, or SPA rendering can stall.
                    wv.layoutParams = android.view.ViewGroup.LayoutParams(
                        1080, 1920
                    )
                    wv.measure(
                        android.view.View.MeasureSpec.makeMeasureSpec(
                            1080, android.view.View.MeasureSpec.EXACTLY
                        ),
                        android.view.View.MeasureSpec.makeMeasureSpec(
                            1920, android.view.View.MeasureSpec.EXACTLY
                        )
                    )
                    wv.layout(0, 0, 1080, 1920)
                    wv.onResume()
                    wv.resumeTimers()
                    @SuppressLint("SetJavaScriptEnabled")
                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = false
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        loadsImagesAutomatically = true
                        userAgentString = USER_AGENT
                    }
                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            pageFinished = true
                        }

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: WebResourceError
                        ) {
                            if (request.isForMainFrame) {
                                fail(
                                    "Could not load the RaceControl public " +
                                        "homepage (${error.description})"
                                )
                            }
                        }
                    }
                    wv.loadUrl(HOME_URL)
                } catch (e: Exception) {
                    fail("Could not start the RaceControl homepage render: ${e.message}")
                    return@post
                }

                lateinit var poll: Runnable
                poll = Runnable {
                    if (finished) return@Runnable
                    val elapsed = System.currentTimeMillis() - startedAt
                    val wv = webView
                    if (wv == null) {
                        fail("RaceControl homepage render was interrupted")
                        return@Runnable
                    }
                    // Nudge lazy sections/carousels to render.
                    wv.evaluateJavascript(
                        "window.scrollBy(0, 700);" +
                            "if (window.innerHeight + window.scrollY >=" +
                            " document.body.scrollHeight - 50)" +
                            " window.scrollTo(0, 0);", null
                    )
                    wv.evaluateJavascript(EXTRACT_JS) { raw ->
                        if (finished) return@evaluateJavascript
                        try {
                            val payload = unwrapJsString(raw)
                            val root = JSONObject(payload)
                            val cards = parseRenderedCards(root.optJSONArray("cards"))
                            val body = root.optString("body")
                            val daily = cards.count {
                                it.href.contains("/event/daily/", ignoreCase = true)
                            }
                            val parsedDaily = try {
                                parseCards(cards, System.currentTimeMillis()).first.size
                            } catch (_: Exception) { 0 }
                            val nowMs = System.currentTimeMillis()
                            when {
                                // SPA rendered: enough cards to trust it.
                                parsedDaily >= 3 || (parsedDaily >= 1 && elapsed >= 8_000L) ->
                                    succeed(buildScheduleJson(cards, nowMs))
                                body.contains("UNDERGOING MAINTENANCE", true) &&
                                    cards.isEmpty() && pageFinished -> {
                                    maintenancePolls++
                                    if (maintenancePolls >= 3) {
                                        fail(
                                            "RaceControl is showing its " +
                                                "maintenance page"
                                        )
                                    } else {
                                        handler.postDelayed(poll, POLL_INTERVAL_MS)
                                    }
                                }
                                elapsed >= RENDER_TIMEOUT_MS -> {
                                    if (parsedDaily >= 1) {
                                        succeed(buildScheduleJson(cards, nowMs))
                                    } else {
                                        fail(
                                            "No daily race cards parsed " +
                                                "(raw cards ${cards.size}, " +
                                                "daily links $daily). " +
                                                "Page starts: " +
                                                body.take(90)
                                        )
                                    }
                                }
                                else -> handler.postDelayed(poll, POLL_INTERVAL_MS)
                            }
                        } catch (e: Exception) {
                            if (elapsed >= RENDER_TIMEOUT_MS) {
                                fail(
                                    "Could not read the RaceControl public " +
                                        "homepage cards: ${e.message}"
                                )
                            } else {
                                handler.postDelayed(poll, POLL_INTERVAL_MS)
                            }
                        }
                    }
                }
                handler.postDelayed(poll, POLL_INTERVAL_MS)
            }
        }

    /** evaluateJavascript hands back a JSON-encoded string (or "null"). */
    private fun unwrapJsString(raw: String?): String {
        if (raw.isNullOrEmpty() || raw == "null") return "{}"
        return JSONObject("{\"v\":$raw}").optString("v", "{}")
    }

    private fun parseRenderedCards(arr: JSONArray?): List<RenderedCard> {
        if (arr == null) return emptyList()
        val out = ArrayList<RenderedCard>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val leavesArr = o.optJSONArray("leaves")
            val leaves = ArrayList<String>()
            if (leavesArr != null) {
                for (j in 0 until leavesArr.length()) {
                    leaves.add(leavesArr.optString(j))
                }
            }
            out.add(RenderedCard(o.optString("href"), leaves))
        }
        return out
    }

    // ---- shared card parser (twin of the Go/Python logic) ---------------

    private fun buildScheduleJson(cards: List<RenderedCard>, nowMs: Long): String {
        val (races, specials) = parseCards(cards, nowMs)
        if (races.isEmpty()) {
            throw IllegalStateException(
                "No daily race cards found on the RaceControl public homepage"
            )
        }
        val fmt = DateTimeFormatter.ISO_INSTANT
        fun raceJson(c: ParsedCard, starts: List<Long>): JSONObject = JSONObject()
            .put("tier", c.tier)
            .put("tier_raw", c.tierRaw)
            .put("series", c.series)
            .put("track", c.track)
            .put(
                "duration_min", c.durationMin
            )
            .put(
                "starts_utc",
                JSONArray(starts.map {
                    fmt.format(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC))
                })
            )
            .put("url", c.url)
            .put("dlc_required", c.dlcRequired)

        fun groupedJson(cardsIn: List<ParsedCard>): JSONArray {
            val arr = JSONArray()
            for ((card, starts) in groupCards(cardsIn)) {
                arr.put(raceJson(card, starts))
            }
            return arr
        }

        return JSONObject()
            .put(
                "generated_at_utc",
                fmt.format(Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC))
            )
            .put("source", "$HOME_URL (signed-out public preview cards)")
            .put(
                "countdown_note",
                "Starts are derived from the public cards' relative " +
                    "countdowns at fetch time, rounded to the minute; " +
                    "far-out specials are approximate."
            )
            .put("races", groupedJson(races))
            .put("specials", groupedJson(specials))
            .toString()
    }

    private fun parseCards(
        cards: List<RenderedCard>,
        nowMs: Long
    ): Pair<List<ParsedCard>, List<ParsedCard>> {
        val seen = HashSet<String>()
        val daily = ArrayList<ParsedCard>()
        val specials = ArrayList<ParsedCard>()
        for (card in cards) {
            val url = absoluteUrl(card.href)
            if (!seen.add(url)) continue
            val parsed = parseCard(card.href, card.leaves, nowMs) ?: continue
            if (parsed.kind.startsWith("special")) specials.add(parsed)
            else daily.add(parsed)
        }
        return daily to specials
    }

    private fun parseCard(
        href: String,
        rawLeaves: List<String>,
        nowMs: Long
    ): ParsedCard? {
        val kind = EVENT_HREF_RE.find(href)?.groupValues?.get(1)?.lowercase()
            ?: return null
        val allLeaves = dedupeRepeated(
            rawLeaves.map { cleanText(it) }.filter { it.isNotEmpty() }
        )
        val tierIdx = allLeaves.indexOfFirst {
            it.lowercase() in TIER_MAP
        }
        if (tierIdx < 0) return null
        val leaves = allLeaves.subList(tierIdx, allLeaves.size)
        if (leaves.size < 6) return null
        val tierRaw = leaves[0].lowercase()
        val mappedTier = TIER_MAP[tierRaw] ?: return null
        var dlc = leaves.any { it.contains("DLC", ignoreCase = true) }
        // Duration/countdown are the last two time-like leaves; extra
        // badges after them must not break the parse.
        var countdownIdx = -1
        for (i in leaves.size - 1 downTo 2) {
            if (parseCountdownMin(leaves[i]) != null &&
                parseDurationMin(leaves[i - 1]) != null
            ) { countdownIdx = i; break }
        }
        if (countdownIdx < 0) return null
        val durationMin = parseDurationMin(leaves[countdownIdx - 1]) ?: return null
        val countdownMin = parseCountdownMin(leaves[countdownIdx]) ?: return null
        val rest = leaves.subList(1, countdownIdx - 1)
            .filter { !it.contains("DLC", ignoreCase = true) }
        if (rest.size < 3) return null
        val trackParts = ArrayList<String>()
        for (part in rest.subList(1, rest.size)) {
            if (part.contains("DLC", ignoreCase = true)) {
                dlc = true
            } else if (part !in trackParts) {
                trackParts.add(part)
            }
        }
        val startMs = roundToMinute(nowMs + countdownMin * 60_000L)
        return ParsedCard(
            kind = kind,
            tier = if (kind.startsWith("special")) "Special" else mappedTier,
            tierRaw = tierRaw,
            series = rest[0],
            track = trackParts.joinToString(" · "),
            durationMin = durationMin,
            startMs = startMs,
            url = absoluteUrl(href),
            dlcRequired = dlc
        )
    }

    /** Merge repeated runnings; earliest first, URL stays earliest. */
    private fun groupCards(
        cards: List<ParsedCard>
    ): List<Pair<ParsedCard, List<Long>>> {
        val sorted = cards.sortedBy { it.startMs }
        val groups = LinkedHashMap<String, Pair<ParsedCard, MutableList<Long>>>()
        for (card in sorted) {
            val key = "${card.tier}|${card.series.lowercase()}|" +
                "${card.track.lowercase()}|${card.durationMin}"
            val existing = groups[key]
            if (existing == null) {
                groups[key] = card to mutableListOf(card.startMs)
            } else {
                if (card.startMs !in existing.second) {
                    existing.second.add(card.startMs)
                    existing.second.sort()
                }
                if (card.dlcRequired && !existing.first.dlcRequired) {
                    groups[key] = existing.first.copy(dlcRequired = true) to
                        existing.second
                }
            }
        }
        return groups.values.sortedBy { it.second.first() }
    }

    private fun cleanText(s: String): String =
        SPACE_RE.replace(s, " ").trim()

    /** Collapse responsive variants repeating the whole leaf sequence. */
    private fun dedupeRepeated(leaves: List<String>): List<String> {
        val n = leaves.size
        for (period in 5..n / 2) {
            if (n % period != 0) continue
            val first = leaves.subList(0, period)
            var same = true
            var i = period
            while (i < n && same) {
                if (leaves.subList(i, i + period) != first) same = false
                i += period
            }
            if (same) return first
        }
        return leaves
    }

    private fun parseDurationMin(text: String): Int? {
        val m = DURATION_RE.matchEntire(cleanText(text)) ?: return null
        val h = m.groupValues[1].toIntOrNull()
        val mins = m.groupValues[2].toIntOrNull()
        if (h == null && mins == null) return null
        return (h ?: 0) * 60 + (mins ?: 0)
    }

    private fun parseCountdownMin(text: String): Int? {
        val m = COUNTDOWN_RE.matchEntire(cleanText(text)) ?: return null
        val d = m.groupValues[1].toIntOrNull()
        val h = m.groupValues[2].toIntOrNull()
        val mins = m.groupValues[3].toIntOrNull()
        if (d == null && h == null && mins == null) return null
        return (d ?: 0) * 24 * 60 + (h ?: 0) * 60 + (mins ?: 0)
    }

    private fun roundToMinute(ms: Long): Long = ((ms + 30_000L) / 60_000L) * 60_000L

    private fun absoluteUrl(href: String): String {
        val h = href.trim()
        return if (h.startsWith("/")) "https://racecontrol.gg$h" else h
    }
}
