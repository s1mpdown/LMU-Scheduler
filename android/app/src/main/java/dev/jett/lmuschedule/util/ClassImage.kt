package dev.jett.lmuschedule.util

import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.model.Race

/**
 * Photo selection — TITLE-FIRST, per Ari's rule (v1.1):
 *
 * 1. If the series title names a car/marque (McLaren, Porsche, Toyota…),
 *    the photo MUST be that marque's car, preferring the class the series
 *    runs. A named marque we actually have is never substituted — the
 *    v1.0 regression was "Logitech McLaren G Challenge" wearing a Toyota
 *    Hypercar (wrong marque AND wrong class).
 * 2. Otherwise the photo comes from the pool of the class(es) the series
 *    runs (LMGT3 series → LMGT3 pool, multiclass ELMS → LMP2+LMP3+LMGT3…),
 *    rotating deterministically by series-name hash so a page doesn't
 *    show the same photo back-to-back (callers can pass the previous
 *    card's photo as [avoid] to guarantee neighbours differ).
 *
 * All photos are in-game renders from RaceControl's LiveryHub
 * (v1.7, per the project owner's decision), composited onto a
 * consistent studio backdrop and credited in
 * assets/IMAGE_CREDITS.txt.
 * Every pool photo also has two pre-scaled widget variants: a small
 * thumbnail (wimg_*) and an 800px background (wbg_*) for the v1.2
 * widget's full-bleed photo. The widget always references them by
 * resource id, so no bitmap ever crosses the RemoteViews transaction.
 */
object ClassImage {

    private const val HYPERCAR = "HYPERCAR"
    private const val LMGT3 = "LMGT3"
    private const val LMP2 = "LMP2"
    private const val LMP3 = "LMP3"
    private const val GTE = "GTE"

    private data class Photo(
        val full: Int,
        val thumb: Int,
        val bg: Int,
        val marque: String?,
        val carClass: String
    )

    private fun p(full: Int, thumb: Int, bg: Int, marque: String?, cls: String) =
        Photo(full, thumb, bg, marque, cls)

    private val POOL: List<Photo> = listOf(
        // ---- Hypercar ----
        p(R.drawable.img_hyp_toyota, R.drawable.wimg_hyp_toyota, R.drawable.wbg_hyp_toyota, "toyota", HYPERCAR),
        p(R.drawable.img_hyp_ferrari, R.drawable.wimg_hyp_ferrari, R.drawable.wbg_hyp_ferrari, "ferrari", HYPERCAR),
        p(R.drawable.img_hyp_peugeot, R.drawable.wimg_hyp_peugeot, R.drawable.wbg_hyp_peugeot, "peugeot", HYPERCAR),
        p(R.drawable.img_hyp_cadillac, R.drawable.wimg_hyp_cadillac, R.drawable.wbg_hyp_cadillac, "cadillac", HYPERCAR),
        p(R.drawable.img_hyp_alpine, R.drawable.wimg_hyp_alpine, R.drawable.wbg_hyp_alpine, "alpine", HYPERCAR),
        p(R.drawable.img_hyp_bmw, R.drawable.wimg_hyp_bmw, R.drawable.wbg_hyp_bmw, "bmw", HYPERCAR),
        p(R.drawable.img_hypercar, R.drawable.wimg_hypercar, R.drawable.wbg_hypercar, "porsche", HYPERCAR), // 963
        // ---- LMGT3 ----
        p(R.drawable.img_lmgt3, R.drawable.wimg_lmgt3, R.drawable.wbg_lmgt3, "mercedes", LMGT3), // AMG GT3
        p(R.drawable.img_gt3_porsche, R.drawable.wimg_gt3_porsche, R.drawable.wbg_gt3_porsche, "porsche", LMGT3),
        p(R.drawable.img_gt3_ferrari, R.drawable.wimg_gt3_ferrari, R.drawable.wbg_gt3_ferrari, "ferrari", LMGT3),
        p(R.drawable.img_gt3_lexus, R.drawable.wimg_gt3_lexus, R.drawable.wbg_gt3_lexus, "lexus", LMGT3),
        p(R.drawable.img_gt3_mclaren, R.drawable.wimg_gt3_mclaren, R.drawable.wbg_gt3_mclaren, "mclaren", LMGT3),
        p(R.drawable.img_gt3_bmw, R.drawable.wimg_gt3_bmw, R.drawable.wbg_gt3_bmw, "bmw", LMGT3),
        p(R.drawable.img_gt3_lambo, R.drawable.wimg_gt3_lambo, R.drawable.wbg_gt3_lambo, "lamborghini", LMGT3),
        p(R.drawable.img_gt3_aston, R.drawable.wimg_gt3_aston, R.drawable.wbg_gt3_aston, "aston", LMGT3),
        p(R.drawable.img_gt3_ford, R.drawable.wimg_gt3_ford, R.drawable.wbg_gt3_ford, "ford", LMGT3),
        p(R.drawable.img_gt3_corvette, R.drawable.wimg_gt3_corvette, R.drawable.wbg_gt3_corvette, "corvette", LMGT3),
        // ---- LMP2 (Oreca 07 is the only chassis) ----
        p(R.drawable.img_lmp2, R.drawable.wimg_lmp2, R.drawable.wbg_lmp2, null, LMP2),
        p(R.drawable.img_lmp2_idec, R.drawable.wimg_lmp2_idec, R.drawable.wbg_lmp2_idec, null, LMP2),
        p(R.drawable.img_lmp2_united, R.drawable.wimg_lmp2_united, R.drawable.wbg_lmp2_united, null, LMP2),
        // ---- LMP3 ----
        p(R.drawable.img_lmp3, R.drawable.wimg_lmp3, R.drawable.wbg_lmp3, "duqueine", LMP3),
        p(R.drawable.img_lmp3_ligier, R.drawable.wimg_lmp3_ligier, R.drawable.wbg_lmp3_ligier, "ligier", LMP3),
        p(R.drawable.img_lmp3_ligier325, R.drawable.wimg_lmp3_ligier325, R.drawable.wbg_lmp3_ligier325, "ligier", LMP3),
        p(R.drawable.img_lmp3_ginetta, R.drawable.wimg_lmp3_ginetta, R.drawable.wbg_lmp3_ginetta, "ginetta", LMP3),
        // ---- GTE ----
        p(R.drawable.img_gte, R.drawable.wimg_gte, R.drawable.wbg_gte, "porsche", GTE),
        p(R.drawable.img_gte_ferrari, R.drawable.wimg_gte_ferrari, R.drawable.wbg_gte_ferrari, "ferrari", GTE),
        p(R.drawable.img_gte_aston, R.drawable.wimg_gte_aston, R.drawable.wbg_gte_aston, "aston", GTE)
    )

    /** Last-resort fallback: a multiclass grid shot (Toyota GR010 at Spa). */
    private val GRID = p(R.drawable.img_grid, R.drawable.wimg_grid, R.drawable.wbg_grid, "toyota", "GRID")

    /** Marque keywords found in titles → canonical marque id. */
    private val MARQUES: List<Pair<String, List<String>>> = listOf(
        "mclaren" to listOf("mclaren"),
        "mercedes" to listOf("mercedes", "amg"),
        "lamborghini" to listOf("lamborghini", "huracan", "huracán"),
        "corvette" to listOf("corvette", "chevrolet"),
        "aston" to listOf("aston"),
        "peugeot" to listOf("peugeot"),
        "cadillac" to listOf("cadillac"),
        "alpine" to listOf("alpine"),
        "ginetta" to listOf("ginetta"),
        "ligier" to listOf("ligier"),
        "duqueine" to listOf("duqueine"),
        "porsche" to listOf("porsche"),
        "ferrari" to listOf("ferrari"),
        "lexus" to listOf("lexus"),
        "toyota" to listOf("toyota"),
        "ford" to listOf("ford", "mustang"),
        "bmw" to listOf("bmw"),
        "audi" to listOf("audi") // named in some titles; no photo in pool → class pool
    )

    private fun marqueOf(text: String): String? {
        val t = text.lowercase()
        return MARQUES.firstOrNull { (_, keys) -> keys.any { t.contains(it) } }?.first
    }

    /** Classes the series runs, inferred from its title (empty = open). */
    private fun classesOf(text: String, tier: String): List<String> {
        val t = text.lowercase()
        return when {
            t.contains("lmp3") -> listOf(LMP3)
            t.contains("lmp2") -> listOf(LMP2)
            t.contains("lmgt3") || t.contains("gt3") -> listOf(LMGT3)
            t.contains("gte") -> listOf(GTE)
            t.contains("hypercar") || t.contains("wec-xperience") -> listOf(HYPERCAR)
            t.contains("elms") -> listOf(LMP2, LMP3, LMGT3)
            t.contains("prototype") -> listOf(LMP2, LMP3)
            tier == "Special" -> listOf(HYPERCAR, LMGT3)
            else -> emptyList()
        }
    }

    private fun pick(text: String, tier: String, avoidFull: Int): Photo {
        val classes = classesOf(text, tier)
        val marque = marqueOf(text)
        if (marque != null) {
            val mine = POOL.filter { it.marque == marque }
            if (mine.isNotEmpty()) {
                // STRICT: a named marque we have is always the photo.
                // Prefer its car in the class the series runs.
                val inClass = mine.filter { it.carClass in classes }
                return choose(inClass.ifEmpty { mine }, text, avoidFull)
            }
            // Marque named but not photographed (e.g. Audi) → class pool.
        }
        val pool = if (classes.isEmpty()) POOL else POOL.filter { it.carClass in classes }
        return choose(pool.ifEmpty { POOL }, text, avoidFull)
    }

    /** Deterministic rotation by title hash; never returns [avoidFull]
     *  when the pool offers an alternative. */
    private fun choose(pool: List<Photo>, key: String, avoidFull: Int): Photo {
        if (pool.isEmpty()) return GRID
        var idx = Math.floorMod(key.hashCode(), pool.size)
        if (pool.size > 1 && pool[idx].full == avoidFull) {
            idx = (idx + 1) % pool.size
        }
        return pool[idx]
    }

    /** Full-size card photo for a race. Pass the previous card's photo as
     *  [avoid] so neighbouring cards never repeat an image. */
    fun forRace(race: Race, avoid: Int = 0): Int =
        pick(race.series, race.tier, avoid).full

    /** Small pre-scaled thumbnail of the same pick, for the widget. */
    fun forWidget(race: Race): Int = pick(race.series, race.tier, 0).thumb

    /** Widget thumbnail for the no-data state. */
    fun widgetFallback(): Int = GRID.thumb

    /** 800px background version of the same pick, for the v1.2 widget's
     *  full-bleed photo background (loaded by resource id in the
     *  launcher — never parceled as a bitmap). */
    fun forWidgetBg(race: Race): Int = pick(race.series, race.tier, 0).bg

    /** Background for a slide with no race to show. */
    fun widgetBgFallback(): Int = GRID.bg

    /** Keyword lookup for free text (a result's class + car + event). */
    fun forClassText(text: String): Int = pick(text, "", 0).full
}
