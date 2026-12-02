package dev.jett.lmuschedule.util

import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.model.Race

/**
 * Maps a race to its bundled class photo (Wikimedia Commons, credited in
 * assets/IMAGE_CREDITS.txt). Class is read from the series name; anything
 * without an explicit class token gets the multiclass grid shot rather
 * than a misleading single-class photo.
 */
object ClassImage {

    fun forRace(race: Race): Int {
        if (race.tier == "Special") return R.drawable.img_grid
        return forClassText(race.series)
    }

    /** Keyword lookup for free text (series name, or a result's class). */
    fun forClassText(s: String): Int = when {
        s.contains("LMP3", ignoreCase = true) -> R.drawable.img_lmp3
        s.contains("LMP2", ignoreCase = true) -> R.drawable.img_lmp2
        s.contains("Hypercar", ignoreCase = true) ||
            s.contains("WEC-Xperience", ignoreCase = true) -> R.drawable.img_hypercar
        s.contains("LMGT3", ignoreCase = true) ||
            s.contains("GT3", ignoreCase = true) -> R.drawable.img_lmgt3
        s.contains("GTE", ignoreCase = true) -> R.drawable.img_gte
        else -> R.drawable.img_grid
    }
}
