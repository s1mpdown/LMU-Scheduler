package dev.jett.lmuschedule.util

/**
 * Track-layout art for the v1.7 split-photo cards.
 *
 * A layout is the game's own track-presentation outline for a circuit,
 * bundled as a light-line-on-transparent PNG named layout_<key> in
 * drawable-nodpi. A race whose track has a bundled layout gets the
 * split card (see [SplitPhoto]); a track with none returns 0 here and
 * its card falls back to the full car photo — never a hand-drawn or
 * third-party-redrawn outline.
 *
 * v1.7 ships the registry and the compositor with NO layout assets:
 * no publicly published game-presentation outline could be verified
 * (the game's track maps live inside the game installation; the
 * rf2-ui-images CDN the game art is served from publishes scenic
 * event card art only). Dropping a verified layout_<key>.png into
 * drawable-nodpi and adding its row below lights the split up with
 * no other code change. The Windows client mirrors this registry in
 * windows/tracklayout.go — keep the two in step.
 */
object TrackLayout {

    /** Normalised track key → layout drawable id. Empty in v1.7. */
    private val LAYOUTS: Map<String, Int> = mapOf(
        // "fuji" to R.drawable.layout_fuji,
        // "imola" to R.drawable.layout_imola,
        // "interlagos" to R.drawable.layout_interlagos,
        // "paul_ricard" to R.drawable.layout_paul_ricard,
        // "portimao" to R.drawable.layout_portimao,
        // "road_atlanta" to R.drawable.layout_road_atlanta,
        // "sebring" to R.drawable.layout_sebring,
        // "silverstone" to R.drawable.layout_silverstone,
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
        return t.trim()
            .replace(Regex("[\\s-]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
    }

    /** Layout drawable for a track name, or 0 when none is bundled. */
    fun forTrack(track: String): Int = LAYOUTS[keyOf(track)] ?: 0
}
