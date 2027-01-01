package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.BikeShare
import io.github.chatcarbo.carbogo.BuildConfig
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.tr
import kotlin.math.roundToInt

/** Licence d'une source : son nom sur l'étiquette, son texte officiel, ses couleurs. */
internal enum class Licence(val label: String, val url: String, val ink: Color, val fill: Color) {
    MOBILITES("Licence Mobilités", LICENCE_MOBILITES, Navy, Color(0xFFE1EAF7)),
    ODBL("ODbL", "https://opendatacommons.org/licenses/odbl/1-0/", Color(0xFF7A4700), Color(0xFFFCEBCF)),
    OUVERTE("Licence Ouverte", "https://www.etalab.gouv.fr/licence-ouverte-open-licence/", Forest, GreenSoft),
    CC_BY("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/deed.fr", Navy, Color(0xFFE1EAF7)),
    AGPL("AGPL-3.0", "https://www.gnu.org/licenses/agpl-3.0.html", Color(0xFF4B3B78), Color(0xFFECE8F5)),
    ;

    companion object {
        /** « Licence Ouverte 2.0 » donne [OUVERTE] ; null si le nom n'est pas connu. */
        fun of(name: String): Licence? = entries.firstOrNull { name.startsWith(it.label) }
    }
}

/**
 * Une source, ou une explication : un titre, un texte, ses licences. [link] est la base
 * d'origine, citée avec son lien (Licence Mobilités, article 5.4).
 */
internal data class AboutItem(
    val title: String,
    val text: String,
    val licences: List<Licence> = emptyList(),
    val link: Pair<String, String>? = null,
    val networks: List<AboutNetwork> = emptyList(),
)

/** Un réseau de la liste « Voir les réseaux », avec sa licence telle que publiée. */
internal data class AboutNetwork(val name: String, val licence: String) {
    companion object {
        /** « Chartres Métropole Transports, Licence Ouverte 2.0 » : la licence suit la dernière virgule. */
        fun of(attribution: String) = AboutNetwork(attribution.substringBeforeLast(", "), attribution.substringAfterLast(", ", ""))
    }
}

/** Thème replié de l'onglet « À propos ». */
internal data class AboutTheme(val title: String, val summary: String, val icon: ImageVector, val items: List<AboutItem>)

/** Sources et licences, par thème (présentation choisie par ChatCarbo le 25/12). */
internal fun aboutSources(s: PlannerState): List<AboutTheme> {
    // La première source est l'Île-de-France, décrite à part avec ses liens.
    val installed = s.attribution.drop(1).map(AboutNetwork::of)
    val (trains, regions) = installed.partition { it.name == "SNCF" }
    return listOf(
        AboutTheme(
            tr("Horaires et temps réel", "Timetables and real time"),
            if (regions.isEmpty()) "Île-de-France Mobilités, SNCF" else tr("Île-de-France Mobilités, SNCF, régions", "Île-de-France Mobilités, SNCF, regions"),
            CarboIcons.Bus,
            listOfNotNull(
                AboutItem(
                    tr("Horaires d'Île-de-France", "Paris region timetables"),
                    s.dataVersion?.let { "Version $it." } ?: "",
                    listOf(Licence.MOBILITES),
                    tr("Réseau urbain et interurbain d'Île-de-France Mobilités", "Île-de-France Mobilités urban and interurban network") to IDFM_TIMETABLES,
                ),
                AboutItem(tr("Temps réel et info trafic", "Real time and traffic info"), "", listOf(Licence.MOBILITES), "PRIM, Île-de-France Mobilités" to IDFM_PRIM),
                AboutItem(
                    tr("Affluence estimée", "Estimated crowding"),
                    tr("Validations sur le réseau ferré publiées par Île-de-France Mobilités", "Ticket validations on the rail network published by Île-de-France Mobilités") +
                        (s.crowdPeriod?.let { p -> tr(", comptages du ${p.replace("/", " au ")}", ", counts from ${p.replace("/", " to ")}") } ?: "") + ".",
                    listOf(Licence.ODBL, Licence.OUVERTE),
                ),
                trains.firstOrNull()?.let {
                    AboutItem("Trains", "SNCF, via transport.data.gouv.fr.", listOfNotNull(Licence.of(it.licence)))
                },
                regions.takeIf { it.isNotEmpty() }?.let { all ->
                    AboutItem(
                        tr("Réseaux des régions", "Regional networks"),
                        tr("Horaires et temps réel, via transport.data.gouv.fr. Les paquets tirés de sources ODbL restent sous cette licence.", "Timetables and real time, via transport.data.gouv.fr. Packages built from ODbL sources stay under that licence."),
                        all.mapNotNull { Licence.of(it.licence) }.distinct().sorted(),
                        networks = all,
                    )
                },
            ),
        ),
        AboutTheme(
            tr("Vélos en libre-service", "Bike sharing"), BikeShare.entries.joinToString(", ") { it.label }, CarboIcons.Bike,
            BikeShare.entries.map { AboutItem(it.label, "${it.operator}.", listOfNotNull(Licence.of(it.licence))) },
        ),
        AboutTheme(
            tr("Carte et adresses", "Map and addresses"), "OpenStreetMap, IGN, INSEE", CarboIcons.Map,
            listOf(
                AboutItem(tr("Fond de carte", "Base map"), tr("OpenFreeMap, © contributeurs OpenStreetMap.", "OpenFreeMap, © OpenStreetMap contributors."), listOf(Licence.ODBL)),
                AboutItem(
                    tr("Carte hors ligne", "Offline map"),
                    tr("© contributeurs OpenStreetMap, schéma OpenMapTiles (CC-BY 4.0), tuiles construites avec Planetiler, style Liberty d'OpenFreeMap.", "© OpenStreetMap contributors, OpenMapTiles schema (CC-BY 4.0), tiles built with Planetiler, Liberty style by OpenFreeMap."),
                    listOf(Licence.ODBL),
                ),
                AboutItem(tr("Tracé des trains et des bateaux", "Train and ferry routes"), tr("© contributeurs OpenStreetMap.", "© OpenStreetMap contributors."), listOf(Licence.ODBL)),
                AboutItem(tr("Ville de chaque arrêt", "Town of each stop"), tr("Contours Admin Express (IGN, 2018) et noms de l'INSEE.", "Admin Express boundaries (IGN, 2018) and INSEE names."), listOf(Licence.OUVERTE)),
                AboutItem(tr("Adresses et chemins à pied", "Addresses and walking routes"), tr("Géoplateforme de l'IGN (Base Adresse Nationale et service d'itinéraire).", "IGN Géoplateforme (French national address database and routing service).")),
            ),
        ),
        AboutTheme(
            tr("Météo", "Weather"), "Open-Meteo", CarboIcons.Rain,
            listOf(AboutItem(tr("Pluie probable", "Likely rain"), tr("Prévisions d'Open-Meteo.com, à partir des modèles de services météo nationaux, dont Météo-France.", "Forecasts from Open-Meteo.com, based on models from national weather services, including Météo-France."), listOf(Licence.CC_BY))),
        ),
        AboutTheme(
            "CO₂", "ADEME", CarboIcons.Leaf,
            listOf(
                AboutItem(
                    tr("Facteurs et équivalents", "Factors and equivalents"),
                    tr("ADEME : Base Empreinte et Impact CO₂, données de décembre 2026.", "ADEME: Base Empreinte and Impact CO₂, data from December 2026."),
                    listOf(Licence.OUVERTE),
                ),
            ),
        ),
        AboutTheme(
            "Application", tr("CarboGO, logiciel libre", "CarboGO, free software"), CarboIcons.Code,
            listOf(AboutItem("CarboGO", tr("Logiciel libre, développé par ChatCarbo.", "Free software, developed by ChatCarbo."), listOf(Licence.AGPL))),
        ),
    )
}

/** Ce qui n'est pas une licence : méthodes de calcul et vie privée. */
internal fun aboutNotes(s: PlannerState): List<AboutTheme> = listOf(
    AboutTheme(
        tr("Comment c'est calculé", "How it is calculated"), tr("Affluence, placement, abonnements, unité ludique", "Crowding, where to board, passes, fun unit"), Icons.Filled.Info,
        listOf(
            AboutItem(
                tr("Affluence", "Crowding"),
                tr("Ce sont les entrées en gare, moyennées par heure (semaine hors vacances, samedi, dimanche et fêtes), pas l'occupation des trains.", "These are station entries, averaged per hour (weekdays outside school holidays, Saturdays, Sundays and public holidays), not how full the trains are."),
            ),
            AboutItem(tr("Conseil de placement", "Where to board"), tr("Il compare la position des quais de la correspondance ; il ne connaît pas les sorties.", "It compares the positions of the platforms where you change; it does not know the exits.")),
            AboutItem(
                tr("Abonnements d'un trajet", "Passes for a trip"),
                tr("Navigo vaut jusqu'à la dernière gare d'Île-de-France. Ailleurs, l'app nomme l'abonnement de la région pour les trains, celui du réseau pour les bus, trams et cars, sans connaître leurs tarifs ni leurs conditions.", "Navigo is valid up to the last station in the Paris region. Elsewhere, the app names the regional pass for trains and the network's own pass for buses, trams and coaches, without knowing their prices or conditions."),
            ),
            AboutItem(
                tr("1 litre de prout de vache = ${s.fartLitre.roundToInt()} g de CO₂e", "1 litre of cow fart = ${s.fartLitre.roundToInt()} g of CO₂e"),
                tr("Convention de jeu : le prout compte comme du méthane pur (0,668 g de méthane par litre à 20 °C × PRG100 27,0, GIEC AR6). ", "Rule of the game: a fart counts as pure methane (0.668 g of methane per litre at 20 °C × GWP100 27.0, IPCC AR6). ") +
                    tr("Aucune source ne mesure le volume d'un pet de vache. Les seuils des succès sont aussi des choix de jeu.", "No source measures the volume of a cow fart. The achievement thresholds are also rules of the game."),
            ),
        ),
    ),
    AboutTheme(
        tr("Vie privée", "Privacy"), tr("Ce qui reste sur le téléphone, ce qui est envoyé", "What stays on the phone, what is sent"), Icons.Filled.Lock,
        listOf(
            AboutItem(
                tr("Aucune statistique, aucun compte", "No statistics, no account"),
                tr("Favoris, réglages, compteur de CO₂ et succès restent sur ce téléphone, sauf dans le fichier que tu exportes toi-même.", "Favourites, settings, CO₂ counter and achievements stay on this phone, except in the file you export yourself."),
            ),
            AboutItem(tr("Recherche d'adresses", "Address search"), tr("Seul le texte saisi est envoyé à l'IGN.", "Only the text you type is sent to IGN.")),
            AboutItem(tr("Météo", "Weather"), tr("Open-Meteo reçoit le secteur du trajet, à environ 10 km près. Tu peux la couper dans Réglages.", "Open-Meteo receives the area of the trip, to within about 10 km. You can turn it off in Settings.")),
            AboutItem(
                tr("Chemins à pied", "Walking routes"),
                tr("Seuls les points de début et de fin de chaque marche sont envoyés à l'IGN ; les 200 derniers chemins restent en cache sur le téléphone.", "Only the start and end points of each walk are sent to IGN; the last 200 routes stay cached on the phone."),
            ),
        ),
    ),
)

/** Onglet « À propos » : contact par GitHub, version, sources et licences. */
@Composable
internal fun AboutTab(s: PlannerState) {
    val context = LocalContext.current
    fun open(url: String) {
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }
    Text("CarboGO", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(tr("Tes trajets en Île-de-France et dans les régions, CO₂ économisé. Version ${BuildConfig.VERSION_NAME}, logiciel libre (AGPL-3.0), développé par ChatCarbo.", "Your trips in the Paris region and across France, CO₂ saved. Version ${BuildConfig.VERSION_NAME}, free software (AGPL-3.0), developed by ChatCarbo."))
    Button(onClick = { open(GITHUB_ISSUES) }, colors = ButtonDefaults.buttonColors(containerColor = Forest), modifier = Modifier.fillMaxWidth()) {
        Text(tr("M'écrire / signaler un problème", "Contact me / report a problem"))
    }
    Hint(tr("Ouvre la page des tickets du projet sur GitHub (compte GitHub gratuit nécessaire pour écrire).", "Opens the project's issues page on GitHub (a free GitHub account is needed to write)."))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { open(GITHUB_REPO) }) { Text(tr("Code source", "Source code"), color = Navy) }
        OutlinedButton(onClick = { open(GITHUB_PROFILE) }) { Text(tr("ChatCarbo sur GitHub", "ChatCarbo on GitHub"), color = Navy) }
    }
    OutlinedButton(onClick = { open(tr(PRIVACY_POLICY, PRIVACY_POLICY_EN)) }) { Text(tr("Règles de confidentialité", "Privacy policy"), color = Navy) }
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    AboutHeading(tr("Sources et licences", "Sources and licences"))
    aboutSources(s).forEach { ThemeCard(it) }
    AboutHeading(tr("Bon à savoir", "Good to know"), Modifier.padding(top = 8.dp))
    aboutNotes(s).forEach { ThemeCard(it) }
}

@Composable
private fun AboutHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
}

@Composable
private fun ThemeCard(theme: AboutTheme) {
    FoldCard(theme.title, theme.summary, theme.icon, padded = false) {
        theme.items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = Hairline)
            AboutRow(item)
        }
    }
}

@Composable
private fun AboutRow(item: AboutItem) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(item.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        val text = buildAnnotatedString {
            item.link?.let { (name, url) ->
                append(tr("Contient des informations de ", "Contains information from "))
                withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = Forest, textDecoration = TextDecoration.Underline)))) { append(name) }
                append(tr(", mises à disposition aux conditions de la licence ci-dessous. ", ", made available under the terms of the licence below. "))
            }
            append(item.text)
        }
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = Muted)
        if (item.licences.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { item.licences.forEach { LicenceChip(it) } }
        }
        if (item.networks.isNotEmpty()) Networks(item.networks)
    }
}

/** Étiquette de licence : on la touche pour lire son texte officiel. */
@Composable
private fun LicenceChip(licence: Licence, label: String = licence.label) {
    val uri = LocalUriHandler.current
    Surface(
        onClick = { runCatching { uri.openUri(licence.url) } },
        shape = RoundedCornerShape(9.dp),
        color = licence.fill,
        modifier = Modifier.semantics { role = Role.Button },
    ) {
        Text(
            label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = licence.ink,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

/** Réseaux installés, un par ligne, avec la licence de chacun. */
@Composable
private fun Networks(all: List<AboutNetwork>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = if (all.size == 1) tr("le réseau", "the network") else tr("les ${all.size} réseaux", "the ${all.size} networks")
    Row(
        Modifier.clickable(role = Role.Button) { open = !open }.heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (open) tr("Masquer $label", "Hide $label") else tr("Voir $label", "Show $label"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Forest)
        Arrow(open)
    }
    if (!open) return
    all.forEach { n ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(n.name, Modifier.weight(1f), fontSize = 13.sp, color = Ink)
            Licence.of(n.licence)?.let { LicenceChip(it, n.licence) } ?: Hint(n.licence)
        }
    }
}

private const val GITHUB_REPO = "https://github.com/ChatCarbo/CarboGO"
private const val GITHUB_ISSUES = "https://github.com/ChatCarbo/CarboGO/issues"
private const val PRIVACY_POLICY = "$GITHUB_REPO/blob/main/docs/CONFIDENTIALITE.md"
private const val PRIVACY_POLICY_EN = "$GITHUB_REPO/blob/main/docs/PRIVACY.md"
private const val GITHUB_PROFILE = "https://github.com/ChatCarbo"
