package io.github.chatcarbo.carbogo.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import io.github.chatcarbo.carbogo.Address
import io.github.chatcarbo.carbogo.Endpoint
import io.github.chatcarbo.carbogo.core.StationInfo

private fun italic(text: String, start: Int, end: Int) =
    AnnotatedString(text, listOf(AnnotatedString.Range(SpanStyle(fontStyle = FontStyle.Italic), start, end)))

/**
 * « Ville · Arrêt », la ville en italique. Le nom reste droit quand la ville en fait
 * partie (« Lille Flandres »).
 */
internal fun cityLabel(label: String, city: String): AnnotatedString =
    if (city.isNotBlank() && label.startsWith("$city · ")) italic(label, 0, city.length) else AnnotatedString(label)

internal fun cityLabel(st: StationInfo) = cityLabel(st.label, st.city)

/** Code postal et ville d'une adresse, la ville en italique. */
internal fun cityContext(a: Address): AnnotatedString =
    if (a.city.isNotBlank() && a.context.endsWith(a.city)) {
        italic(a.context, a.context.length - a.city.length, a.context.length)
    } else {
        AnnotatedString(a.context)
    }

internal fun endpointCity(e: Endpoint?): String = when (e) {
    is Endpoint.At -> e.station.city
    is Endpoint.Place -> e.address.city
    else -> ""
}

/** Même italique dans un champ de saisie, sans changer le texte ni la place du curseur. */
internal fun cityTransformation(city: String) = VisualTransformation { TransformedText(cityLabel(it.text, city), OffsetMapping.Identity) }
