package dev.jett.lmuschedule.data

import android.content.Context

/**
 * Self-set driver ratings for the header badge strip.
 *
 * HARD RULE (settled design): the app never fetches driver-profile or
 * rating data from RaceControl in any form — no login, no token, no
 * profile scraping. These values are typed in by the user, stored in
 * SharedPreferences, and used for local display only. Fresh install =
 * unset until the user enters them.
 */
object ProfileStore {

    data class Ratings(
        val drTier: String = "", // "", B, S, G, P
        val drNum: String = "",  // "", 1, 2, 3
        val srTier: String = "",
        val srNum: String = ""
    ) {
        fun drDisplay(): String = badge("DR", drTier, drNum)
        fun srDisplay(): String = badge("SR", srTier, srNum)

        private fun badge(label: String, tier: String, num: String): String =
            if (tier.isEmpty()) "$label —" else "$label $tier$num"
    }

    private const val PREFS = "profile"
    private const val KEY_NAME = "display_name"
    private const val KEY_DR_TIER = "dr_tier"
    private const val KEY_DR_NUM = "dr_num"
    private const val KEY_SR_TIER = "sr_tier"
    private const val KEY_SR_NUM = "sr_num"

    const val DEFAULT_NAME = "412I"

    /** Self-set display name for the header strip (default "412I"). */
    fun loadName(context: Context): String {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val n = p.getString(KEY_NAME, "")?.trim().orEmpty()
        return n.ifEmpty { DEFAULT_NAME }
    }

    fun saveName(context: Context, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NAME, name.trim())
            .apply()
    }

    val TIERS = listOf("", "B", "S", "G", "P")
    val NUMS = listOf("", "1", "2", "3")

    fun load(context: Context): Ratings {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Ratings(
            drTier = p.getString(KEY_DR_TIER, "") ?: "",
            drNum = p.getString(KEY_DR_NUM, "") ?: "",
            srTier = p.getString(KEY_SR_TIER, "") ?: "",
            srNum = p.getString(KEY_SR_NUM, "") ?: ""
        )
    }

    fun save(context: Context, ratings: Ratings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DR_TIER, ratings.drTier)
            .putString(KEY_DR_NUM, ratings.drNum)
            .putString(KEY_SR_TIER, ratings.srTier)
            .putString(KEY_SR_NUM, ratings.srNum)
            .apply()
    }
}
