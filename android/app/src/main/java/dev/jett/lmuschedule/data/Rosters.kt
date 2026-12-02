package dev.jett.lmuschedule.data

/**
 * Static LMU rosters for the Past Results entry form (dropdown-driven,
 * almost no typing). Verified 2026-12-03 against public LMU content
 * listings (OverTake.gg / simracercentral full content lists) and the
 * track names the schedule fetcher parses. Bundled — no network.
 */
object Rosters {

    const val CUSTOM = "Custom…"

    /** Circuit roster, with layout names where the game distinguishes them. */
    val TRACKS: List<String> = listOf(
        "Bahrain International Circuit",
        "Bahrain International Circuit (Endurance)",
        "Circuit de Barcelona-Catalunya",
        "Circuit de la Sarthe (Le Mans)",
        "Circuit de la Sarthe (Mulsanne, no chicanes)",
        "Circuit Paul Ricard",
        "Circuit of the Americas (COTA)",
        "Circuit of the Americas (COTA National)",
        "Daytona International Speedway",
        "Fuji Speedway",
        "Fuji Speedway (Classic)",
        "Imola",
        "Interlagos",
        "Laguna Seca",
        "Long Beach",
        "Lusail International Circuit",
        "Lusail International Circuit (Short)",
        "Monza",
        "Monza (Curva Grande)",
        "Portimão (Algarve)",
        "Road Atlanta",
        "Sebring International Raceway",
        "Sebring (School Circuit)",
        "Silverstone (WEC)",
        "Silverstone (National)",
        "Silverstone (International)",
        "Spa-Francorchamps",
        "Spa-Francorchamps (Endurance)"
    )

    data class CarEntry(val name: String, val carClass: String) {
        /** Spinner label, grouped by class. */
        val label: String get() = "$carClass · $name"
    }

    /** Car roster grouped by class; picking a car sets the class. */
    val CARS: List<CarEntry> = listOf(
        // Hypercar
        "Alpine A424",
        "Aston Martin Valkyrie AMR-LMH",
        "BMW M Hybrid V8",
        "Cadillac V-Series.R",
        "Ferrari 499P",
        "Genesis GMR-001",
        "Glickenhaus SCG 007",
        "Isotta Fraschini Tipo 6",
        "Lamborghini SC63",
        "Peugeot 9X8",
        "Peugeot 9X8 (2024)",
        "Porsche 963",
        "Toyota GR010 Hybrid",
        "Toyota TR010 Hybrid",
        "Vanwall Vandervell 680"
    ).map { CarEntry(it, "Hypercar") } + listOf(
        // LMP2
        "Oreca 07",
        "Oreca 07 (ELMS)"
    ).map { CarEntry(it, "LMP2") } + listOf(
        // LMP3
        "ADESS-03",
        "ADESS AD25",
        "Duqueine D09",
        "Ginetta G61-LT-P325 Evo",
        "Ligier JS P325"
    ).map { CarEntry(it, "LMP3") } + listOf(
        // LMGT3
        "Aston Martin Vantage AMR LMGT3",
        "BMW M4 LMGT3",
        "Chevrolet Corvette Z06 LMGT3.R",
        "Ferrari 296 LMGT3",
        "Ford Mustang LMGT3",
        "Lamborghini Huracán LMGT3 Evo 2",
        "Lexus RC F LMGT3",
        "McLaren 720S LMGT3 Evo",
        "Mercedes-AMG LMGT3 Evo",
        "Porsche 911 GT3 R (992)"
    ).map { CarEntry(it, "LMGT3") } + listOf(
        // GTE
        "Aston Martin Vantage GTE",
        "Chevrolet Corvette C8.R",
        "Ferrari 488 GTE Evo",
        "Porsche 911 RSR-19"
    ).map { CarEntry(it, "GTE") }

    val RATING_TIERS = listOf("Bronze", "Silver", "Gold", "Platinum")
    val RATING_NUMS = listOf("0", "1", "2", "3")

    /** "Silver" -> "S", "Platinum" -> "P" (first letter works for all four). */
    fun tierLetter(tierName: String): String =
        tierName.firstOrNull()?.uppercase() ?: ""
}
