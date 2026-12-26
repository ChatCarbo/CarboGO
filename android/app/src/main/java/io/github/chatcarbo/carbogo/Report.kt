package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.lineLabel
import io.github.chatcarbo.carbogo.ui.terRoute
import io.github.chatcarbo.carbogo.ui.tgvRoute
import java.net.URLEncoder
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Nom donné à l'Île-de-France, dont les lignes n'ont pas de réseau (regions.rs, IDFM_NETWORK). */
private const val IDFM_NETWORK = "Île-de-France"

fun networkName(l: LineInfo): String = l.network.ifBlank { IDFM_NETWORK }

/**
 * Confiance dans les horaires d'un trajet, dates prêtes à afficher : [verified], réseaux ou lignes pris
 * à bord ; sinon [compared], réseaux comparés au calculateur officiel ; sinon « au mieux » ([bestEffort]),
 * c'est-à-dire repris des horaires publiés sans contrôle. Les listes viennent de regions.toml.
 */
data class NetworkTrust(val verified: Map<String, String>, val compared: Map<String, String>, val bestEffort: List<String>) {
    companion object {
        private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)

        fun of(plan: PlanInfo, s: PlannerState): NetworkTrust {
            val verified = linkedMapOf<String, String>()
            val compared = linkedMapOf<String, String>()
            val others = linkedSetOf<String>()
            plan.legs.mapNotNull { leg -> leg.line?.let(s.lines::get) }.forEach { l ->
                val network = networkName(l)
                when {
                    network in s.verified -> verified[network] = s.verified.getValue(network).format(DAY)
                    l.id in s.verifiedLines -> verified[lineName(l)] = s.verifiedLines.getValue(l.id)
                    network in s.compared -> compared[network] = s.compared.getValue(network).format(DAY)
                    else -> others += network
                }
            }
            return NetworkTrust(verified, compared, others.toList())
        }

        /** Mention d'une seule ligne, pour un signalement. */
        fun label(l: LineInfo, s: PlannerState): String = when {
            networkName(l) in s.verified || l.id in s.verifiedLines -> "vérifié"
            networkName(l) in s.compared -> "comparé"
            else -> "au mieux"
        }

        /** Tout ce qui est vérifié dans les horaires installés : réseaux, puis lignes. */
        fun allVerified(s: PlannerState): Map<String, String> =
            days(s.verified) + s.lines.values.filter { it.id in s.verifiedLines }.associate { lineName(it) to s.verifiedLines.getValue(it.id) }

        fun days(networks: Map<String, LocalDate>): Map<String, String> = networks.mapValues { it.value.format(DAY) }

        /** « 2026-12-20 » → « 20/12/2026 » ; « 2026-12 », sans jour connu → « décembre 2026 ». */
        fun date(s: String): String = if (s.length == 7) YearMonth.parse(s).format(MONTH) else LocalDate.parse(s).format(DAY)

        /** « Île-de-France (20/12/2026), RER C (décembre 2026) ». */
        fun names(dated: Map<String, String>): String = dated.entries.joinToString(", ") { (name, day) -> "$name ($day)" }
    }
}

/** « RER C », « TER Paris - Chartres ». */
private fun lineName(l: LineInfo): String = listOfNotNull(lineLabel(l), terRoute(l) ?: tgvRoute(l)).joinToString(" ")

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
            val name = lineName(line)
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
