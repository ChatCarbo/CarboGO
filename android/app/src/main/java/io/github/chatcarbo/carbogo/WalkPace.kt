package io.github.chatcarbo.carbogo

/** Allure de marche choisie dans les réglages : adresses, correspondances et trajets à pied. */
enum class WalkPace(private val fr: String, private val en: String, private val kmh: String, val metersPerMinute: Double) {
    LENTE("Lente", "Slow", "3,5 km/h", 3500.0 / 60),
    NORMALE("Normale", "Normal", "4,5 km/h", 75.0),
    RAPIDE("Rapide", "Fast", "5,5 km/h", 5500.0 / 60);

    val label: String get() = tr(fr, en)
    val speed: String get() = if (Lang.en) kmh.replace(',', '.') else kmh

    /** Minutes pour une distance à vol d'oiseau, rues comprises (× 1,3), arrondies au-dessus. */
    fun minutes(crowM: Double): Int = kotlin.math.ceil(crowM * 1.3 / metersPerMinute).toInt()

    companion object {
        fun of(name: String?): WalkPace? = entries.find { it.name == name }
    }
}
