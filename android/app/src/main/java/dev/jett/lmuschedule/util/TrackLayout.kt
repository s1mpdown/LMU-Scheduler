package dev.jett.lmuschedule.util

import dev.jett.lmuschedule.R

/**
 * Track-layout art for the split-photo cards.
 *
 * A layout is a clean line rendering of a circuit, bundled as a
 * light-line-on-transparent PNG named layout_<key> in drawable-nodpi.
 * A race whose track has a bundled layout gets the split card (see
 * [SplitPhoto]); a track with none returns 0 here and its card falls
 * back to the full car photo — never an invented outline.
 *
 * v1.8: Silverstone and Daytona ship. Their source is the JETT
 * Garage trackmap data (~/workspace/lmu-builder-repo/<track>_outline.json):
 * Silverstone's centreline is GPS-derived from Ari's own laps by the
 * Garage's outline learner; Daytona's is the centreline he traced.
 * assets-img/make_layouts.py renders the PNGs (and the tracker data
 * in assets/outlines/) from those files unchanged in shape. Other
 * tracks join as the Garage learner captures them from future laps.
 * The Windows client mirrors this registry in
 * windows/tracklayout.go — keep the two in step.
 */
object TrackLayout {

    /** Normalised track key → layout drawable id. */
    private val LAYOUTS: Map<String, Int> = mapOf(
        "silverstone" to R.drawable.layout_silverstone,
        "daytona" to R.drawable.layout_daytona,
    )

    /**
     * Normalise a schedule track name to its layout key:
     * "Silverstone (WEC)" → "silverstone", "Fuji Wec 2023" → "fuji",
     * "Interlagos 2024" → "interlagos", "Paul Ricard 2025" →
     * "paul_ricard". Mirrored by layoutKeyOf in the Windows client.
     */
    fun keyOf(track: String): String {
        var t = track.lowercase()
        t = t.replace(Regex("\\(.*?\\)"), " ")
        t = t.replace(Regex("\\b(19|20)\\d{2}\\b"), " ")
        t = t.replace(Regex("\\bwec\\b"), " ")
        val key = t.trim()
            .replace(Regex("[\\s-]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        // "Daytona International Speedway" and friends are the same
        // circuit the Garage outline covers.
        return if (key.startsWith("daytona")) "daytona" else key
    }

    /** Layout drawable for a track name, or 0 when none is bundled. */
    fun forTrack(track: String): Int = LAYOUTS[keyOf(track)] ?: 0
}
