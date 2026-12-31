package io.github.chatcarbo.carbogo

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LONG_DAY_EN = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
private val LONG_DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)

/** « 1er janvier », « 3 janvier ». */
private fun longDay(d: LocalDate): String =
    if (Lang.en) d.format(LONG_DAY_EN) else d.format(LONG_DAY).let { if (d.dayOfMonth == 1) "1er" + it.drop(1) else it }

/**
 * Pourquoi rien ne peut être proposé le jour [day] : les horaires du téléphone vont du jour [first]
 * au jour [last]. Null si [day] est couvert, ou si les dates sont inconnues.
 */
fun dataEndText(first: LocalDate?, last: LocalDate?, day: LocalDate, today: LocalDate): String? = when {
    last != null && day.isAfter(last) ->
        tr("Horaires non disponibles après le ${longDay(last)}. De nouveaux horaires sont publiés chaque lundi : ", "Timetables not available after ${longDay(last)}. New timetables are published every Monday: ") +
            tr("touchez « Vérifier maintenant » dans Réglages", "tap “Check now” in Settings") +
            // Déjà expirés : aucune date utile ne marcherait.
            if (last.isBefore(today)) "." else tr(", ou choisissez une date plus proche.", ", or choose an earlier date.")
    first != null && day.isBefore(first) -> tr("Horaires non disponibles avant le ${longDay(first)}.", "Timetables not available before ${longDay(first)}.")
    else -> null
}
