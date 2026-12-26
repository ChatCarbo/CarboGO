package io.github.chatcarbo.carbogo

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LONG_DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)

/** « 1er janvier », « 3 janvier ». */
private fun longDay(d: LocalDate): String = d.format(LONG_DAY).let { if (d.dayOfMonth == 1) "1er" + it.drop(1) else it }

/**
 * Pourquoi rien ne peut être proposé le jour [day] : les horaires du téléphone vont du jour [first]
 * au jour [last]. Null si [day] est couvert, ou si les dates sont inconnues.
 */
fun dataEndText(first: LocalDate?, last: LocalDate?, day: LocalDate, today: LocalDate): String? = when {
    last != null && day.isAfter(last) ->
        "Horaires non disponibles après le ${longDay(last)}. De nouveaux horaires sont publiés chaque lundi : " +
            "touchez « Vérifier maintenant » dans Réglages" +
            // Déjà expirés : aucune date utile ne marcherait.
            if (last.isBefore(today)) "." else ", ou choisissez une date plus proche."
    first != null && day.isBefore(first) -> "Horaires non disponibles avant le ${longDay(first)}."
    else -> null
}
