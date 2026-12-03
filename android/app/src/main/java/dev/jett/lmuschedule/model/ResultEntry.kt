package dev.jett.lmuschedule.model

/**
 * One manually-entered past race result.
 *
 * HARD RULE: results history is exactly what the banned third-party
 * trackers scraped from RaceControl. This app therefore NEVER fetches
 * results — every entry here was typed in by the user, and the photo is
 * a screenshot from the user's own gallery. Stored on-device only.
 *
 * Two views of this data: a history-table list (in-game style) and a
 * detail card (RaceControl preview style). Places gained/lost is
 * COMPUTED from grid vs finish — the user never types the delta.
 */
data class ResultEntry(
    val id: String,
    val eventName: String,
    val dateMs: Long,
    /** Daily / Weekly / Special / Championship */
    val category: String = CAT_DAILY,
    val track: String,
    val car: String = "",
    val carClass: String,
    val gridPos: Int? = null,
    val finishPos: Int,
    /** Rating value after this race, as typed by the user, e.g. "S1". */
    val drValue: String = "",
    /** UP / DOWN / FLAT — what this race did to the rating. */
    val drDir: String = DIR_FLAT,
    /** How big the DR move was: 1–3 chevrons, LMU style (v1.5). */
    val drMag: Int = 1,
    val srValue: String = "",
    val srDir: String = DIR_FLAT,
    /** How big the SR move was: 1–3 chevrons, LMU style (v1.5). */
    val srMag: Int = 1,
    val photoFile: String? = null // filename inside filesDir/result_photos/
) {
    /** Places gained (positive) or lost (negative); null if grid unknown. */
    val placesDelta: Int?
        get() = gridPos?.let { it - finishPos }

    companion object {
        const val DIR_UP = "UP"
        const val DIR_DOWN = "DOWN"
        const val DIR_FLAT = "FLAT"

        const val CAT_DAILY = "Daily"
        const val CAT_WEEKLY = "Weekly"
        const val CAT_SPECIAL = "Special"
        const val CAT_CHAMPIONSHIP = "Championship"
        val CATEGORIES = listOf(CAT_DAILY, CAT_WEEKLY, CAT_SPECIAL, CAT_CHAMPIONSHIP)

        val CLASSES = listOf("Hypercar", "LMP2", "LMP3", "LMGT3", "GTE")

        fun dirArrow(dir: String): String = when (dir) {
            DIR_UP -> "▲"
            DIR_DOWN -> "▼"
            else -> "—"
        }

        /**
         * LMU's stacked racing chevrons for a rating move: the arrow
         * glyph repeated [mag] times (1–3) for UP/DOWN; FLAT keeps the
         * plain dash. Magnitudes outside 1–3 are clamped.
         */
        fun dirChevrons(dir: String, mag: Int): String = when (dir) {
            DIR_UP, DIR_DOWN -> dirArrow(dir).repeat(mag.coerceIn(1, 3))
            else -> "—"
        }

        /** Short class chip label, in-game style: HY / LMP2 / P3 / GT3 / GTE. */
        fun classBadge(carClass: String): String = when {
            carClass.contains("Hypercar", ignoreCase = true) -> "HY"
            carClass.contains("LMP2", ignoreCase = true) -> "LMP2"
            carClass.contains("LMP3", ignoreCase = true) -> "P3"
            carClass.contains("LMGT3", ignoreCase = true) ||
                carClass.contains("GT3", ignoreCase = true) -> "GT3"
            carClass.contains("GTE", ignoreCase = true) -> "GTE"
            else -> carClass.uppercase().take(4)
        }

        /** 1 -> "1ST", 2 -> "2ND", 8 -> "8TH", 23 -> "23RD" */
        fun ordinal(n: Int): String {
            val suffix = when {
                n % 100 in 11..13 -> "TH"
                n % 10 == 1 -> "ST"
                n % 10 == 2 -> "ND"
                n % 10 == 3 -> "RD"
                else -> "TH"
            }
            return "$n$suffix"
        }
    }
}
