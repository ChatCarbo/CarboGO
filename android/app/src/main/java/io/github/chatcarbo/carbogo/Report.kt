package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.lineLabel
import io.github.chatcarbo.carbogo.ui.terRoute
import io.github.chatcarbo.carbogo.ui.tgvRoute
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Nom donné à l'Île-de-France, dont les lignes n'ont pas de réseau (regions.rs, IDFM_NETWORK). */
private const val IDFM_NETWORK = "Île-de-France"

fun networkName(l: LineInfo): String = l.network.ifBlank { IDFM_NETWORK }

/**
 * Réseaux d'un trajet : [verified] par un vrai trajet, avec sa date ; sinon [compared] au calculateur
 * officiel, avec la date de la comparaison ; sinon « au mieux » ([bestEffort]), c'est-à-dire repris
 * des horaires publiés sans contrôle. Les listes viennent de regions.toml.
 */
data class NetworkTrust(val verified: Map<String, LocalDate>, val compared: Map<String, LocalDate>, val bestEffort: List<String>) {
    companion object {
        private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")

        fun of(
            plan: PlanInfo,
            lines: Map<UInt, LineInfo>,
            verified: Map<String, LocalDate>,
            compared: Map<String, LocalDate>,
        ): NetworkTrust {
            val used = plan.legs.mapNotNull { leg -> leg.line?.let(lines::get) }.map(::networkName).distinct()
            val (known, others) = used.partition { it in verified }
            val (checked, rest) = others.partition { it in compared }
            return NetworkTrust(known.associateWith(verified::getValue), checked.associateWith(compared::getValue), rest)
        }

        /** Mention d'un seul réseau, pour un signalement. */
        fun label(network: String, verified: Map<String, LocalDate>, compared: Map<String, LocalDate>): String = when (network) {
            in verified -> "vérifié"
            in compared -> "comparé"
            else -> "au mieux"
        }

        /** « Île-de-France (20/12/2026), TER (21/12/2026) ». */
        fun names(networks: Map<String, LocalDate>): String =
            networks.entries.joinToString(", ") { (name, day) -> "$name (${day.format(DAY)})" }
    }
}

enum class ReportKind(val label: String) {
    TIME("Horaire faux"),
    STOP("Arrêt mal placé ou fermé"),
    LINE("Ligne ou passage manquant"),
    OTHER("Autre erreur"),
}

/**
 * Signalement d'une erreur : un ticket GitHub prérempli. [text] est montré en entier avant
 * tout envoi, et rien ne part sans un geste. Jamais la position ni une adresse.
 */
data class Report(val title: String, val text: String) {
    /** L'adresse porte le texte : GitHub le reçoit dès l'ouverture, mais ne le publie qu'à la validation. */
    val url: String get() = "$NEW_ISSUE?title=${encode(title)}&body=${encode(text)}"

    companion object {
        private const val NEW_ISSUE = "https://github.com/ChatCarbo/CarboGO/issues/new"

        private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** [ride] : arrêts, date et heure, seulement si le voyageur a choisi de les joindre. */
        fun of(kind: ReportKind, line: LineInfo, trust: String, appVersion: String, dataVersion: String?, ride: String?): Report {
            val name = listOfNotNull(lineLabel(line), terRoute(line) ?: tgvRoute(line)).joinToString(" ")
            val network = networkName(line)
            val text = listOfNotNull(
                "Erreur : ${kind.label}",
                "Réseau : $network ($trust)",
                "Ligne : $name",
                ride?.let { "Passage : $it" },
                "CarboGO $appVersion, horaires ${dataVersion ?: "inconnus"}",
            ).joinToString("\n")
            return Report("$network, $name : ${kind.label.replaceFirstChar(Char::lowercase)}", text)
        }
    }
}
