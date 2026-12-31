package io.github.chatcarbo.carbogo

/**
 * Trajets sans escaliers : le moteur ne garde que les métros et les trains pris dans une gare dont
 * le réseau annonce l'accès sans escalier, de la rue au quai. Ces textes disent ce qui reste inconnu.
 */
object Steps {
    /** Dans « À éviter », sous le choix. */
    fun setting(on: Boolean, known: Boolean): String? = when {
        !known -> "Bientôt possible : tes horaires ne disent pas encore quelles gares ont des escaliers."
        on -> "Métros et trains : seulement les gares annoncées sans escalier de la rue au quai, souvent par ascenseur. " +
            "Hors d'Île-de-France, l'accès aux trains est inconnu : ils ne sont pas proposés. " +
            "Les escaliers dans les rues ne sont pas connus."
        else -> null
    }

    /** Quand rien n'est trouvé. */
    const val NO_TRIP = "Sans escaliers, les gares à l'accès inconnu sont écartées, comme pour tous les trains hors d'Île-de-France."

    /** Au-dessus des trajets. */
    fun results(known: Boolean): String =
        if (known) {
            "Accès sans escalier d'après les réseaux. CarboGO ne sait pas si un ascenseur est en panne."
        } else {
            "Tes horaires ne disent pas encore quelles gares ont des escaliers : aucun métro ni train n'est proposé."
        }
}
