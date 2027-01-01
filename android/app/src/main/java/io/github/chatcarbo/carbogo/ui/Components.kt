package io.github.chatcarbo.carbogo.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Achievement
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.R
import io.github.chatcarbo.carbogo.RegionAdd
import io.github.chatcarbo.carbogo.Severity
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.formatLitres
import io.github.chatcarbo.carbogo.formatPets
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.tr

/** Le « C » du logo, en couleurs. */
@Composable
fun LogoMark(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Image(
        painter = painterResource(R.drawable.logo_mark),
        contentDescription = description,
        modifier = modifier.height(size).width(size * 234f / 256f),
    )
}

/** Pastille de ligne aux couleurs officielles : ronde pour métro et tram, sinon rectangle. */
@Composable
fun LineBadge(l: LineInfo, large: Boolean = false) {
    val text = badgeText(l)
    val urban = l.mode == 0u || l.mode == 3u
    // « T14 » ou « T3a » ne tient pas dans un cercle : bords arrondis, largeur du texte.
    val round = urban && text.length <= 2
    val h = if (large) 28.dp else 22.dp
    val shape = if (urban && text.length <= 3) CircleShape else RoundedCornerShape(5.dp)
    val alert = LocalLineAlerts.current[l.idx]
    // La pastille « i » déborde de 8 dp : place réservée, pour ne pas toucher la ligne suivante.
    Box(Modifier.padding(end = if (alert != null) 8.dp else 0.dp)) {
    Box(
        Modifier
            .heightIn(min = h)
            .then(if (round) Modifier.size(h) else Modifier)
            .background(lineColor(l), shape)
            .padding(horizontal = if (round) 0.dp else 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = lineTextColor(l),
            fontWeight = FontWeight.Bold,
            fontSize = if (large) 14.sp else 12.sp,
            // Hauteur de ligne serrée : le chiffre reste centré dans le rond, même en grande police.
            lineHeight = if (large) 14.sp else 12.sp,
            maxLines = 1,
        )
    }
    // Pastille « i » : perturbation (orange) ou interruption (rouge) en cours, à côté du nom de la ligne.
    alert?.let { AlertDot(it, Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-7).dp)) }
    }
}

/**
 * Panneau du bas posé sur la carte. `fraction` null = hauteur du contenu.
 * Avec `onResize`, la poignée devient active : un appui bascule la taille, un
 * glissé vers le haut agrandit (true), vers le bas réduit (false). `header` : haut
 * du panneau sous la poignée, lui aussi sensible au glissé (la poignée seule était
 * trop fine pour être attrapée en marchant, retour du 23/12).
 */
@Composable
fun BoxScope.Sheet(
    fraction: Float?,
    onResize: ((Boolean?) -> Unit)? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 12.dp,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .then(if (fraction != null) Modifier.fillMaxHeight(fraction) else Modifier),
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().then(if (onResize != null) Modifier.resizeDrag(onResize) else Modifier).padding(horizontal = 20.dp)) {
                if (onResize != null) {
                    val resize by androidx.compose.runtime.rememberUpdatedState(onResize)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .semantics { contentDescription = tr("Agrandir ou réduire le panneau", "Expand or collapse the panel") }
                            .pointerInput(Unit) { detectTapGestures(onTap = { resize(null) }) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(width = 48.dp, height = 5.dp).background(Muted.copy(alpha = 0.5f), RoundedCornerShape(3.dp)))
                    }
                } else {
                    Box(
                        Modifier
                            .padding(top = 10.dp, bottom = 8.dp)
                            .align(Alignment.CenterHorizontally)
                            .size(width = 40.dp, height = 4.dp)
                            .background(Hairline, RoundedCornerShape(2.dp)),
                    )
                }
                header?.invoke(this)
            }
            Column(Modifier.padding(horizontal = 20.dp)) { content() }
        }
    }
}

/** Glissé vertical qui agrandit (true) ou réduit (false) le panneau, au lâcher du doigt. */
@Composable
private fun Modifier.resizeDrag(onResize: (Boolean?) -> Unit): Modifier {
    val resize by androidx.compose.runtime.rememberUpdatedState(onResize)
    var drag by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    return pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = { drag = 0f },
            onVerticalDrag = { _, dy -> drag += dy },
            onDragEnd = { if (drag < -24f) resize(true) else if (drag > 24f) resize(false) },
        )
    }
}

/** Bouton rond flottant sur la carte. */
@Composable
fun FloatingRound(description: String, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.White,
        shadowElevation = 6.dp,
        modifier = modifier.size(48.dp).semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy)
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Hint(AnnotatedString(text), modifier)

@Composable
fun Hint(text: AnnotatedString, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Le nuage vert de la vache, sans la vache : « CO₂ » écrit dedans. */
@Composable
fun Co2Icon(size: Dp, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier.size(size).semantics { contentDescription = "CO₂" }) {
        val u = this.size.minDimension / 24f
        val cloud = androidx.compose.ui.graphics.Path()
        fun add(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
            val part = androidx.compose.ui.graphics.Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left * u, top * u, right * u, bottom * u, androidx.compose.ui.geometry.CornerRadius(radius * u),
                    ),
                )
            }
            cloud.op(cloud, part, androidx.compose.ui.graphics.PathOperation.Union)
        }
        add(1f, 9.6f, 23f, 20f, 5.2f)
        add(4.4f, 5.4f, 13.6f, 14.6f, 4.6f)
        add(11.4f, 6.8f, 19.4f, 14.8f, 4f)
        drawPath(cloud, Color(0xFFCDE8C2))
        drawPath(cloud, Color(0xFF5E9E52), style = Stroke(1.1f * u))
        // Taille liée à l'icône, pas au réglage de police du téléphone.
        val text = measurer.measure("CO₂", TextStyle(color = Forest, fontSize = (8.2f * u).toSp(), fontWeight = FontWeight.Bold), softWrap = false)
        drawText(text, topLeft = Offset((this.size.width - text.size.width) / 2f, 13.6f * u - text.size.height / 2f))
    }
}

/**
 * Lignes touchées de l'accueil : une rangée « Interrompu », une rangée « Perturbé ». Le mot dit
 * l'état de toute la rangée, donc pas de pastille « i » sur chaque ligne (retour de testeur).
 */
@Composable
fun AlertRows(alerts: Map<LineInfo, Severity>, modifier: Modifier = Modifier) {
    val rows = listOf(Severity.BLOCKING, Severity.DISTURBED).mapNotNull { level ->
        alerts.filterValues { it == level }.keys
            .sortedWith(compareBy({ it.mode }, { it.shortName }))
            .takeIf { it.isNotEmpty() }?.let { level to it }
    }
    CompositionLocalProvider(LocalLineAlerts provides emptyMap()) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { (level, lines) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AlertDot(level, Modifier.clearAndSetSemantics { })
                    Spacer(Modifier.width(6.dp))
                    Text(severityLabel(level), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, modifier = Modifier.widthIn(min = 76.dp))
                    Spacer(Modifier.width(6.dp))
                    AlertedLines(lines.take(6), lines.size, Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Lignes perturbées de l'accueil, sur une seule rangée : autant de pastilles que la largeur le
 * permet (6 au plus), puis « +8 » pour les autres, jamais coupé (retour du 24/12). Sans place
 * pour une seule pastille (grande police), le nombre seul.
 */
@Composable
fun AlertedLines(lines: List<LineInfo>, total: Int, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 13.sp)
    SubcomposeLayout(modifier) { constraints ->
        val gap = 4.dp.roundToPx()
        val free = Constraints(maxHeight = constraints.maxHeight)
        val badges = subcompose("lignes") { lines.forEach { LineBadge(it) } }.map { it.measure(free) }
        fun width(n: Int): Int =
            badges.take(n).sumOf { it.width + gap } + if (total > n) measurer.measure("+${total - n}", style).size.width else 0
        val shown = (badges.size downTo 1).firstOrNull { width(it) <= constraints.maxWidth } ?: 0
        val more = if (total > shown) {
            subcompose("autres") { Text("+${total - shown}", fontSize = 13.sp, color = Muted, maxLines = 1, softWrap = false) }.map { it.measure(free) }
        } else {
            emptyList()
        }
        val placed = badges.take(shown) + more
        val height = placed.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            var x = 0
            placed.forEach { p ->
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width + gap
            }
        }
    }
}

/** Région en cours d'ajout, ou qui n'a pas pu l'être : ce qui manque, et comment reprendre. */
@Composable
fun RegionBanner(add: RegionAdd?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    add ?: return
    val names = add.names.joinToString(", ")
    val busy = add.status == RegionAdd.Status.BUSY
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        modifier = modifier.fillMaxWidth().border(1.dp, if (busy) Hairline else AlertOrange, RoundedCornerShape(14.dp)),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (busy) tr("Ajout des horaires : $names", "Adding timetables: $names") else tr("Horaires pas encore ajoutés : $names", "Timetables not added yet: $names"),
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                )
                Text(
                    when (add.status) {
                        RegionAdd.Status.BUSY -> tr("Quelques secondes. Les trajets se mettront à jour tout seuls.", "A few seconds. The trips will update by themselves.")
                        RegionAdd.Status.WAITING_WIFI ->
                            tr("${megabytes(add.size)} à télécharger : au prochain Wi-Fi, ou maintenant.", "${megabytes(add.size)} to download: on next Wi-Fi, or now.")
                        RegionAdd.Status.FAILED ->
                            if (add.reason == tr("hors ligne", "offline")) tr("Tu es hors ligne. Sans eux, il peut manquer des bus et des cars ; les trains sont là.", "You are offline. Without them, some buses and coaches may be missing; the trains are all here.")
                            else tr("Ajout impossible : ${add.reason}. Il peut manquer des bus et des cars ; les trains sont là.", "Could not add them: ${add.reason}. Some buses and coaches may be missing; the trains are all here.")
                    },
                    fontSize = 13.sp, color = Muted,
                )
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Forest)
            } else {
                TextButton(onClick = onRetry) {
                    Text(if (add.status == RegionAdd.Status.FAILED) tr("Réessayer", "Try again") else tr("Ajouter", "Add"), color = Forest)
                }
            }
        }
    }
}

/** « 1,6 Mo » */
private fun megabytes(bytes: Long): String = String.format(Lang.numbers, "%.1f ", bytes / 1e6) + tr("Mo", "MB")

/** Texte de la Licence Mobilités (version du 03/02/2021). */
internal const val LICENCE_MOBILITES = "https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf"

/** Jeu de données des horaires d'Île-de-France Mobilités, sur le point d'accès national. */
const val IDFM_TIMETABLES = "https://transport.data.gouv.fr/datasets/reseau-urbain-et-interurbain-dile-de-france-mobilites"

/** Portail des API d'Île-de-France Mobilités (temps réel et info trafic). */
const val IDFM_PRIM = "https://prim.iledefrance-mobilites.fr"

/**
 * Mention demandée par la Licence Mobilités (article 5.4) : la base d'origine et la
 * licence, chacune avec son lien.
 */
@Composable
fun LicenceMobilitesHint(label: String, source: String, sourceUrl: String, suffix: String = "") {
    val links = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        append(tr("$label : contient des informations de ", "$label: contains information from "))
        withLink(LinkAnnotation.Url(sourceUrl, links)) { append(source) }
        append(tr(", mises à disposition aux conditions de la ", ", made available under the terms of the "))
        withLink(LinkAnnotation.Url(LICENCE_MOBILITES, links)) { append("Licence Mobilités") }
        append("$suffix.")
    }
    Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * La vache vue de dos qui lâche un prout (d'après l'image de ChatCarbo), devant
 * chaque compte de prout, jamais un emoji : croupe tachetée, pattes, pis
 * rose, queue levée et petit nuage vert. `animated` fait gonfler le nuage
 * (grand format, écran « Compteur de prout »).
 */
@Composable
fun CowIcon(size: Dp = 16.dp, modifier: Modifier = Modifier, animated: Boolean = false) {
    val puff = if (animated) {
        val t = rememberInfiniteTransition(label = "prout")
        t.animateFloat(
            initialValue = 0.75f,
            targetValue = 1.15f,
            animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "nuage",
        ).value
    } else {
        1f
    }
    Canvas(modifier.size(size).semantics { contentDescription = tr("vache qui pète", "farting cow") }) {
        val u = this.size.minDimension / 24f
        fun o(x: Float, y: Float) = Offset(x * u, y * u)
        fun sz(w: Float, h: Float) = androidx.compose.ui.geometry.Size(w * u, h * u)
        val line = 1.1f * u
        // Nuage de prout, à droite.
        val cloud = Color(0xFFCDE8C2)
        val cloudEdge = Color(0xFF5E9E52)
        listOf(Triple(18.6f, 11.2f, 2.3f), Triple(21.0f, 9.4f, 1.7f), Triple(21.4f, 12.8f, 1.6f)).forEach { (x, y, r) ->
            drawCircle(cloud, r * u * puff, o(x, y))
            drawCircle(cloudEdge, r * u * puff, o(x, y), style = Stroke(0.7f * u))
        }
        // Petits traits de mouvement.
        drawLine(cloudEdge, o(17.2f, 6.6f), o(18.4f, 5.6f), strokeWidth = 0.8f * u, cap = StrokeCap.Round)
        drawLine(cloudEdge, o(17.8f, 15.6f), o(19.0f, 16.4f), strokeWidth = 0.8f * u, cap = StrokeCap.Round)
        // Pattes et sabots.
        for (x in listOf(4.6f, 11.4f)) {
            drawRoundRect(Color.White, topLeft = o(x, 14.5f), size = sz(2.8f, 6.5f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8f * u))
            drawRoundRect(Ink, topLeft = o(x, 14.5f), size = sz(2.8f, 6.5f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.8f * u), style = Stroke(line))
            drawRoundRect(Ink, topLeft = o(x, 19.6f), size = sz(2.8f, 1.6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(0.5f * u))
        }
        // Croupe.
        drawRoundRect(Color.White, topLeft = o(2.6f, 3.6f), size = sz(13.6f, 12.6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * u))
        // Taches.
        drawOval(Ink, topLeft = o(4.2f, 6.0f), size = sz(4.0f, 3.0f))
        drawOval(Ink, topLeft = o(10.8f, 9.8f), size = sz(3.6f, 3.4f))
        drawOval(Ink, topLeft = o(6.2f, 12.4f), size = sz(2.2f, 1.6f))
        drawRoundRect(Ink, topLeft = o(2.6f, 3.6f), size = sz(13.6f, 12.6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * u), style = Stroke(line))
        // Pis rose entre les pattes.
        drawOval(CowPink, topLeft = o(7.6f, 14.8f), size = sz(3.6f, 2.6f))
        drawOval(Ink, topLeft = o(7.6f, 14.8f), size = sz(3.6f, 2.6f), style = Stroke(0.7f * u))
        // Queue levée sur le côté, avec sa touffe.
        val tail = androidx.compose.ui.graphics.Path().apply {
            moveTo(9.4f * u, 3.8f * u)
            quadraticTo(11.5f * u, 0.6f * u, 15.6f * u, 2.0f * u)
        }
        drawPath(tail, Ink, style = Stroke(line, cap = StrokeCap.Round))
        drawCircle(Ink, 1.2f * u, o(16.3f, 2.3f))
    }
}

internal fun transfersLabel(n: UInt): String = when (n.toInt()) {
    0 -> "Direct"
    1 -> tr("1 correspondance", "1 change")
    else -> tr("$n correspondances", "$n changes")
}

@Composable
internal fun Segment(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(15.dp), color = if (on) Color.White else Color.Transparent, modifier = modifier) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
            color = if (on) Forest else Muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/** « 22 L de prout » avec la vache qui pète, ou « 350 g de CO₂ ». */
@Composable
fun Amount(
    grams: Int,
    s: PlannerState,
    prefix: String = "",
    suffix: String = "",
    color: Color = Co2Green,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    weight: FontWeight = FontWeight.SemiBold,
    short: Boolean = false,
) {
    if (s.cowUnit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CowIcon((fontSize.value + 6).dp)
            Spacer(Modifier.width(4.dp))
            Text(
                prefix + (if (short) formatLitres(grams, s.fartLitre) else formatPets(grams, s.fartLitre)) + suffix,
                fontSize = fontSize,
                fontWeight = weight,
                color = color,
            )
        }
    } else {
        Text(prefix + formatCo2(grams) + (if (short) " CO₂" else tr(" de CO₂", " of CO₂")) + suffix, fontSize = fontSize, fontWeight = weight, color = color)
    }
}

@Composable
fun Co2Bar(label: String, grams: Int, max: Int, color: Color, s: PlannerState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Ink, modifier = Modifier.width(90.dp))
        Box(Modifier.weight(1f).height(10.dp).background(Color.White, RoundedCornerShape(5.dp))) {
            val f = if (max == 0) 0f else (grams.toFloat() / max).coerceIn(0.02f, 1f)
            Box(Modifier.fillMaxWidth(f).height(10.dp).background(color, RoundedCornerShape(5.dp)))
        }
        Row(Modifier.width(84.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.cowUnit) {
                CowIcon(14.dp)
                Spacer(Modifier.width(3.dp))
                Text(formatLitres(grams, s.fartLitre), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1)
            } else {
                Text(formatCo2(grams), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1)
            }
        }
    }
}

/** Bannière « Succès débloqué », avec une petite animation d'entrée. */
@Composable
fun AchievementBanner(a: Achievement, vm: PlannerViewModel) {
    val scale = remember { Animatable(0.6f) }
    LaunchedEffect(a) { scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 300f)) }
    Surface(
        onClick = vm::openAchievements,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFFFFF4E0),
        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = scale.value; scaleY = scale.value },
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(CarboIcons.Trophy, null, tint = Color(0xFF8A4B00), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(tr("Succès débloqué : ${a.title}", "Achievement unlocked: ${a.title}"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(a.condition, fontSize = 12.sp, color = Muted)
            }
        }
    }
}

/** Quatre points, remplis selon le niveau d'affluence (orange au-delà de « normale »). */
@Composable
fun CrowdDots(level: Int) {
    val on = if (level >= 3) Orange else Forest
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(4) { i ->
            Box(Modifier.size(7.dp).background(if (i < level) on else Hairline, CircleShape))
        }
    }
}

@Composable
internal fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = Ink, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Forest))
    }
}
