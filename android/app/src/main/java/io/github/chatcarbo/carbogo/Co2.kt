package io.github.chatcarbo.carbogo

import android.content.Context
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/** « 1,7 kg » ou « 350 g ». */
fun formatCo2(grams: Int): String =
    if (grams >= 1000) {
        val kg = grams / 1000.0
        if (kg >= 100) "${kg.roundToInt()} kg" else "%.1f kg".format(java.util.Locale.FRANCE, kg)
    } else {
        "$grams g"
    }

/**
 * Équivalents du quotidien (ADEME, Impact CO₂, relevés le 14/12/2026),
 * en kg CO₂e par unité.
 */
enum class Co2Equivalent(val kgPerUnit: Double, private val one: String, private val many: String) {
    CAR_KM(0.142, "km en voiture évité", "km en voiture évités"),
    BEEF_MEAL(4.97, "repas avec du bœuf", "repas avec du bœuf"),
    VEGGIE_MEAL(0.85, "repas végétarien", "repas végétariens"),
    TGV_PARIS_MARSEILLE(4.4, "aller-retour Paris-Marseille en TGV", "allers-retours Paris-Marseille en TGV"),
    JEAN(25.09, "jean fabriqué", "jeans fabriqués"),
    SMARTPHONE(80.16, "smartphone fabriqué", "smartphones fabriqués"),
    FLIGHT_NEW_YORK(2060.0, "aller-retour Paris-New York en avion", "allers-retours Paris-New York en avion"),
    ;

    fun text(grams: Int): String {
        val n = (grams / 1000.0 / kgPerUnit).roundToInt()
        return "$n ${if (n > 1) many else one}"
    }

    companion object {
        /** Pour un trajet : toujours les km en voiture. */
        fun forTrip(grams: Int): String = CAR_KM.text(grams)

        /** Pour un total : le plus gros équivalent qui donne au moins 2 unités, sinon les km en voiture. */
        fun forTotal(grams: Int): String {
            val kg = grams / 1000.0
            val pick = entries.filter { it != CAR_KM && kg / it.kgPerUnit >= 2 && kg / it.kgPerUnit <= 100 }
                .maxByOrNull { it.kgPerUnit }
            return (pick ?: CAR_KM).text(grams)
        }
    }
}

/** Économies d'un mois (année, mois 1-12). */
data class MonthTotal(val year: Int, val month: Int, val grams: Int)

data class Co2Stats(
    val week: Int,
    val month: Int,
    val total: Int,
    /** Les 12 derniers mois, du plus ancien au mois en cours. */
    val last12: List<MonthTotal>,
    val years: List<Pair<Int, Int>>,
    val bestMonth: MonthTotal?,
    /** Semaines d'affilée (jusqu'à cette semaine ou la précédente) avec au moins un trajet suivi. */
    val streakWeeks: Int,
    val ranking: List<MonthTotal>,
) {
    val isEmpty: Boolean get() = total == 0
}

/**
 * Compteur de CO₂ économisé, gardé sur le téléphone seulement : pour chaque
 * jour, la somme des grammes économisés par les trajets suivis jusqu'à
 * l'arrivée. Ni gare, ni ligne, ni heure, ni position. Exclu des
 * sauvegardes Android (voir res/xml).
 */
class Co2Ledger(context: Context) {
    private val sp = context.getSharedPreferences("carbogo_co2", Context.MODE_PRIVATE)

    private fun days(): Map<Long, Int> = try {
        val o = JSONObject(sp.getString("days", "{}") ?: "{}")
        o.keys().asSequence().associate { it.toLong() to o.getInt(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    fun add(day: LocalDate, grams: Int) {
        if (grams <= 0) return
        val d = days().toMutableMap()
        d[day.toEpochDay()] = (d[day.toEpochDay()] ?: 0) + grams
        val o = JSONObject()
        d.forEach { (k, v) -> o.put(k.toString(), v) }
        sp.edit().putString("days", o.toString()).apply()
    }

    fun clear() = sp.edit().remove("days").apply()

    fun stats(today: LocalDate): Co2Stats {
        val d = days().mapKeys { LocalDate.ofEpochDay(it.key) }
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val week = d.filterKeys { !it.isBefore(monday) && !it.isAfter(today) }.values.sum()
        val byMonth = d.entries.groupBy({ it.key.year to it.key.monthValue }, { it.value })
            .map { (k, v) -> MonthTotal(k.first, k.second, v.sum()) }
        val month = byMonth.firstOrNull { it.year == today.year && it.month == today.monthValue }?.grams ?: 0
        val last12 = (11 downTo 0).map { back ->
            val m = today.minusMonths(back.toLong())
            byMonth.firstOrNull { it.year == m.year && it.month == m.monthValue } ?: MonthTotal(m.year, m.monthValue, 0)
        }
        val years = d.entries.groupBy({ it.key.year }, { it.value }).map { (y, v) -> y to v.sum() }.sortedBy { it.first }
        val weeks = d.keys.map { it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }.toSet()
        var cursor = if (monday in weeks) monday else monday.minusWeeks(1)
        var streak = 0
        while (cursor in weeks) {
            streak++
            cursor = cursor.minusWeeks(1)
        }
        val ranking = byMonth.filter { it.grams > 0 }.sortedByDescending { it.grams }
        return Co2Stats(
            week = week,
            month = month,
            total = d.values.sum(),
            last12 = last12,
            years = years,
            bestMonth = ranking.firstOrNull(),
            streakWeeks = streak,
            ranking = ranking.take(3),
        )
    }
}

private val MONTHS = listOf(
    "janvier", "février", "mars", "avril", "mai", "juin",
    "juillet", "août", "septembre", "octobre", "novembre", "décembre",
)

fun monthName(m: Int): String = MONTHS[(m - 1).coerceIn(0, 11)]

fun monthShort(m: Int): String = listOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc.")[(m - 1).coerceIn(0, 11)]
