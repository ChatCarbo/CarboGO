package io.github.chatcarbo.carbogo

/**
 * Trajets sans escaliers : le moteur ne garde que les métros et les trains pris dans une gare dont
 * le réseau annonce l'accès sans escalier, de la rue au quai. Ces textes disent ce qui reste inconnu.
 */
object Steps {
    /** Dans « À éviter », sous le choix. */
    fun setting(on: Boolean, known: Boolean): String? = when {
        !known -> tr("Bientôt possible : tes horaires ne disent pas encore quelles gares ont des escaliers.", "Coming soon: your timetables don't say yet which stations have stairs.")
        on -> tr(
            "Métros et trains : seulement les gares annoncées sans escalier de la rue au quai, souvent par ascenseur. " +
                "Hors d'Île-de-France, l'accès aux trains est inconnu : ils ne sont pas proposés. " +
                "Les escaliers dans les rues ne sont pas connus.",
            "Metros and trains: only stations listed as step-free from street to platform, often by lift. " +
                "Outside the Paris region, train access is unknown, so trains are not suggested. " +
                "Stairs in the streets are not known.",
        )
        else -> null
    }

    /** Quand rien n'est trouvé. */
    val NO_TRIP: String
        get() = tr(
            "Sans escaliers, les gares à l'accès inconnu sont écartées, comme pour tous les trains hors d'Île-de-France.",
            "Without stairs, stations with unknown access are left out, as are all trains outside the Paris region.",
        )

    /** Au-dessus des trajets. */
    fun results(known: Boolean): String =
        if (known) {
            tr("Accès sans escalier d'après les réseaux. CarboGO ne sait pas si un ascenseur est en panne.", "Step-free access as listed by the networks. CarboGO doesn't know if a lift is out of order.")
        } else {
            tr("Tes horaires ne disent pas encore quelles gares ont des escaliers : aucun métro ni train n'est proposé.", "Your timetables don't say yet which stations have stairs: no metro or train is suggested.")
        }
}
