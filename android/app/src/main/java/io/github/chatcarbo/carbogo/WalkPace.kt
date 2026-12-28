package io.github.chatcarbo.carbogo

/** Allure de marche choisie dans les réglages : adresses, correspondances et trajets à pied. */
enum class WalkPace(val label: String, val speed: String, val metersPerMinute: Double) {
    LENTE("Lente", "3,5 km/h", 3500.0 / 60),
    NORMALE("Normale", "4,5 km/h", 75.0),
    RAPIDE("Rapide", "5,5 km/h", 5500.0 / 60);

    /** Minutes pour une distance à vol d'oiseau, rues comprises (× 1,3), arrondies au-dessus. */
    fun minutes(crowM: Double): Int = kotlin.math.ceil(crowM * 1.3 / metersPerMinute).toInt()

    companion object {
        fun of(name: String?): WalkPace? = entries.find { it.name == name }
    }
}
