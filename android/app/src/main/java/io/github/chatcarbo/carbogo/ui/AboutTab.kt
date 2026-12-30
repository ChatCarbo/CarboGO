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
            "Horaires et temps réel",
            if (regions.isEmpty()) "Île-de-France Mobilités, SNCF" else "Île-de-France Mobilités, SNCF, régions",
            CarboIcons.Bus,
            listOfNotNull(
                AboutItem(
                    "Horaires d'Île-de-France",
                    s.dataVersion?.let { "Version $it." } ?: "",
                    listOf(Licence.MOBILITES),
                    "Réseau urbain et interurbain d'Île-de-France Mobilités" to IDFM_TIMETABLES,
                ),
                AboutItem("Temps réel et info trafic", "", listOf(Licence.MOBILITES), "PRIM, Île-de-France Mobilités" to IDFM_PRIM),
                AboutItem(
                    "Affluence estimée",
                    "Validations sur le réseau ferré publiées par Île-de-France Mobilités" +
                        (s.crowdPeriod?.let { p -> ", comptages du ${p.replace("/", " au ")}" } ?: "") + ".",
                    listOf(Licence.ODBL, Licence.OUVERTE),
                ),
                trains.firstOrNull()?.let {
                    AboutItem("Trains", "SNCF, via transport.data.gouv.fr.", listOfNotNull(Licence.of(it.licence)))
                },
                regions.takeIf { it.isNotEmpty() }?.let { all ->
                    AboutItem(
                        "Réseaux des régions",
                        "Horaires et temps réel, via transport.data.gouv.fr. Les paquets tirés de sources ODbL restent sous cette licence.",
                        all.mapNotNull { Licence.of(it.licence) }.distinct().sorted(),
                        networks = all,
                    )
                },
            ),
        ),
        AboutTheme(
            "Vélos en libre-service", BikeShare.entries.joinToString(", ") { it.label }, CarboIcons.Bike,
            BikeShare.entries.map { AboutItem(it.label, "${it.operator}.", listOfNotNull(Licence.of(it.licence))) },
        ),
        AboutTheme(
            "Carte et adresses", "OpenStreetMap, IGN, INSEE", CarboIcons.Map,
            listOf(
                AboutItem("Fond de carte", "OpenFreeMap, © contributeurs OpenStreetMap.", listOf(Licence.ODBL)),
                AboutItem(
                    "Carte hors ligne",
                    "© contributeurs OpenStreetMap, schéma OpenMapTiles (CC-BY 4.0), tuiles construites avec Planetiler, style Liberty d'OpenFreeMap.",
                    listOf(Licence.ODBL),
                ),
                AboutItem("Tracé des trains et des bateaux", "© contributeurs OpenStreetMap.", listOf(Licence.ODBL)),
                AboutItem("Ville de chaque arrêt", "Contours Admin Express (IGN, 2018) et noms de l'INSEE.", listOf(Licence.OUVERTE)),
                AboutItem("Adresses et chemins à pied", "Géoplateforme de l'IGN (Base Adresse Nationale et service d'itinéraire)."),
            ),
        ),
        AboutTheme(
            "Météo", "Open-Meteo", CarboIcons.Rain,
            listOf(AboutItem("Pluie probable", "Prévisions d'Open-Meteo.com, à partir des modèles de services météo nationaux, dont Météo-France.", listOf(Licence.CC_BY))),
        ),
        AboutTheme(
            "CO₂", "ADEME", CarboIcons.Leaf,
            listOf(
                AboutItem(
                    "Facteurs et équivalents",
                    "ADEME : Base Empreinte et Impact CO₂, données de décembre 2026.",
                    listOf(Licence.OUVERTE),
                ),
            ),
        ),
        AboutTheme(
            "Application", "CarboGO, logiciel libre", CarboIcons.Code,
            listOf(AboutItem("CarboGO", "Logiciel libre, développé par ChatCarbo.", listOf(Licence.AGPL))),
        ),
    )
}

/** Ce qui n'est pas une licence : méthodes de calcul et vie privée. */
internal fun aboutNotes(s: PlannerState): List<AboutTheme> = listOf(
    AboutTheme(
        "Comment c'est calculé", "Affluence, placement, abonnements, unité ludique", Icons.Filled.Info,
        listOf(
            AboutItem(
                "Affluence",
                "Ce sont les entrées en gare, moyennées par heure (semaine hors vacances, samedi, dimanche et fêtes), pas l'occupation des trains.",
            ),
            AboutItem("Conseil de placement", "Il compare la position des quais de la correspondance ; il ne connaît pas les sorties."),
            AboutItem(
                "Abonnements d'un trajet",
                "Navigo vaut jusqu'à la dernière gare d'Île-de-France. Ailleurs, l'app nomme l'abonnement de la région pour les trains, celui du réseau pour les bus, trams et cars, sans connaître leurs tarifs ni leurs conditions.",
            ),
            AboutItem(
                "1 litre de prout de vache = ${s.fartLitre.roundToInt()} g de CO₂e",
                "Convention de jeu : le prout compte comme du méthane pur (0,668 g de méthane par litre à 20 °C × PRG100 27,0, GIEC AR6). " +
                    "Aucune source ne mesure le volume d'un pet de vache. Les seuils des succès sont aussi des choix de jeu.",
            ),
        ),
    ),
    AboutTheme(
        "Vie privée", "Ce qui reste sur le téléphone, ce qui est envoyé", Icons.Filled.Lock,
        listOf(
            AboutItem(
                "Aucune statistique, aucun compte",
                "Favoris, réglages, compteur de CO₂ et succès restent sur ce téléphone, sauf dans le fichier que tu exportes toi-même.",
            ),
            AboutItem("Recherche d'adresses", "Seul le texte saisi est envoyé à l'IGN."),
            AboutItem("Météo", "Open-Meteo reçoit le secteur du trajet, à environ 10 km près. Tu peux la couper dans Réglages."),
            AboutItem(
                "Chemins à pied",
                "Seuls les points de début et de fin de chaque marche sont envoyés à l'IGN ; les 200 derniers chemins restent en cache sur le téléphone.",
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
    Hint("Tes trajets en Île-de-France et dans les régions, CO₂ économisé. Version ${BuildConfig.VERSION_NAME}, logiciel libre (AGPL-3.0), développé par ChatCarbo.")
    Button(onClick = { open(GITHUB_ISSUES) }, colors = ButtonDefaults.buttonColors(containerColor = Forest), modifier = Modifier.fillMaxWidth()) {
        Text("M'écrire / signaler un problème")
    }
    Hint("Ouvre la page des tickets du projet sur GitHub (compte GitHub gratuit nécessaire pour écrire).")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { open(GITHUB_REPO) }) { Text("Code source", color = Navy) }
        OutlinedButton(onClick = { open(GITHUB_PROFILE) }) { Text("ChatCarbo sur GitHub", color = Navy) }
    }
    OutlinedButton(onClick = { open(PRIVACY_POLICY) }) { Text("Règles de confidentialité", color = Navy) }
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    AboutHeading("Sources et licences")
    aboutSources(s).forEach { ThemeCard(it) }
    AboutHeading("Bon à savoir", Modifier.padding(top = 8.dp))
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
                append("Contient des informations de ")
                withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = Forest, textDecoration = TextDecoration.Underline)))) { append(name) }
                append(", mises à disposition aux conditions de la licence ci-dessous. ")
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
    val label = if (all.size == 1) "le réseau" else "les ${all.size} réseaux"
    Row(
        Modifier.clickable(role = Role.Button) { open = !open }.heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (open) "Masquer $label" else "Voir $label", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Forest)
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
private const val GITHUB_PROFILE = "https://github.com/ChatCarbo"
