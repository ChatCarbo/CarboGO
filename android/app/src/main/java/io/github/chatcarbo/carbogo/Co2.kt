package io.github.chatcarbo.carbogo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/** « 1,7 kg » ou « 350 g ». */
fun formatCo2(grams: Int): String =
    if (grams >= 1000) {
        val kg = grams / 1000.0
        if (kg >= 100) "${kg.roundToInt()} kg" else "%.1f kg".format(Lang.numbers, kg)
    } else {
        "$grams g"
    }

/**
 * Valeur par défaut d'un litre de prout de vache (g CO₂e), si le paquet ne la
 * donne pas. Convention de jeu : le prout compte comme du méthane pur, soit
 * 0,668 g de CH₄ par litre à 20 °C × PRG100 27,0 (GIEC AR6) ≈ 18 g de CO₂e.
 * Aucune source ne mesure le volume d'un pet de vache ; la convention est
 * annoncée dans À propos.
 */
const val FART_LITRE_G = 18.0

/** « 2,4 L », « 22 L », « 1 400 L », « moins de 0,1 L ». */
fun formatLitres(grams: Int, fartG: Double = FART_LITRE_G): String {
    val litres = grams / fartG
    return when {
        grams > 0 && litres < 0.05 -> tr("moins de 0,1 L", "less than 0.1 L")
        litres < 9.95 -> String.format(Lang.numbers, "%.1f L", litres).replace(Regex("[,.]0 L"), " L")
        else -> String.format(Lang.numbers, "%,d L", litres.roundToInt()).replace('\u202f', ' ').replace('\u00a0', ' ')
    }
}

/** « 22 L de prout », « moins de 0,1 L de prout ». */
fun formatPets(grams: Int, fartG: Double = FART_LITRE_G): String = formatLitres(grams, fartG) + tr(" de prout", " of cow fart")

/**
 * Équivalents du quotidien (ADEME, Impact CO₂, relevés le 14/12/2026),
 * en kg CO₂e par unité. Voiture : Base Carbone, 26/12/2026.
 */
enum class Co2Equivalent(
    val kgPerUnit: Double,
    private val one: String,
    private val many: String,
    private val oneEn: String,
    private val manyEn: String,
) {
    CAR_KM(0.16, "km en voiture évité", "km en voiture évités", "km of driving avoided", "km of driving avoided"),
    BEEF_MEAL(4.97, "repas avec du bœuf", "repas avec du bœuf", "meal with beef", "meals with beef"),
    VEGGIE_MEAL(0.85, "repas végétarien", "repas végétariens", "vegetarian meal", "vegetarian meals"),
    TGV_PARIS_MARSEILLE(4.4, "aller-retour Paris-Marseille en TGV", "allers-retours Paris-Marseille en TGV", "Paris-Marseille return trip by TGV", "Paris-Marseille return trips by TGV"),
    JEAN(25.09, "jean fabriqué", "jeans fabriqués", "pair of jeans made", "pairs of jeans made"),
    SMARTPHONE(80.16, "smartphone fabriqué", "smartphones fabriqués", "smartphone made", "smartphones made"),
    FLIGHT_NEW_YORK(2060.0, "aller-retour Paris-New York en avion", "allers-retours Paris-New York en avion", "Paris-New York return flight", "Paris-New York return flights"),
    ;

    fun text(grams: Int): String {
        val n = (grams / 1000.0 / kgPerUnit).roundToInt()
        return "$n " + if (n > 1) tr(many, manyEn) else tr(one, oneEn)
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

/** Un trajet suivi jusqu'au bout, gardé sur le téléphone pour le bilan du jour et les succès. */
data class TripRecord(
    val day: Long,
    /** Minutes depuis minuit à l'arrivée. */
    val minute: Int,
    val savedG: Int,
    val carG: Int,
    val tripG: Int,
    /** Recherché en mode Écolo ou Sobre. */
    val eco: Boolean,
    /** Entièrement à pied ou à vélo. */
    val active: Boolean,
    /** C'était le trajet le plus émetteur de la liste. */
    val worst: Boolean,
    /** « Montparnasse → Porte de Saint-Ouen ». */
    val label: String,
    /** Lignes empruntées (noms courts), vide à pied. */
    val lines: List<String>,
)

enum class Achievement(
    val id: String,
    private val titleFr: String,
    private val conditionFr: String,
    private val titleEn: String,
    private val conditionEn: String,
) {
    PETITE_VACHE("petite_vache", "Petite vache", "Premier trajet Écolo ou Sobre suivi jusqu'au bout", "Little cow", "First Green trip followed to the end"),
    VACHE_VERTE("vache_verte", "Vache verte", "1 kg de CO₂ évité au total", "Green cow", "1 kg of CO₂ avoided in total"),
    REINE_DES_PRES("reine_des_pres", "Reine des prés", "100 kg de CO₂ évités au total", "Queen of the meadows", "100 kg of CO₂ avoided in total"),
    TROUPEAU("troupeau", "Troupeau", "7 jours d'affilée avec un trajet Écolo ou Sobre", "The herd", "7 days in a row with a Green trip"),
    PATURAGE("paturage_sans_moteur", "Pâturage sans moteur", "10 trajets entièrement à pied ou à vélo", "Engine-free pasture", "10 trips entirely on foot or by bike"),
    MOIS_AU_VERT("mois_au_vert", "Mois au vert", "Un mois entier sans prendre le trajet le plus émetteur", "Green month", "A whole month without taking the highest-emission trip"),
    ;

    val title: String get() = tr(titleFr, titleEn)
    val condition: String get() = tr(conditionFr, conditionEn)
}

/** Avancement d'un succès : `unlocked` = jour du déblocage. */
data class AchievementState(
    val achievement: Achievement,
    val unlocked: LocalDate?,
    /** Entre 0 et 1. */
    val progress: Float,
    /** « 38 kg sur 100 », « 3 jours sur 7 »… */
    val progressText: String,
)

/** Bilan d'une journée : trajets suivis, CO₂ émis et ce qu'aurait émis la voiture. */
data class DayTotals(val trips: List<TripRecord>, val tripG: Int, val carG: Int, val savedG: Int)

/**
 * Compteur de CO₂ économisé, gardé sur le téléphone seulement : la somme
 * par jour, les trajets suivis (pour le bilan du jour et les succès) et les
 * succès débloqués. Rien n'est envoyé ; exclu des sauvegardes Android (voir
 * res/xml).
 */
class Co2Ledger(context: Context) {
    private val sp = context.getSharedPreferences("carbogo_co2", Context.MODE_PRIVATE)

    private fun days(): Map<Long, Int> = try {
        val o = JSONObject(sp.getString("days", "{}") ?: "{}")
        o.keys().asSequence().associate { it.toLong() to o.getInt(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    fun trips(): List<TripRecord> = try {
        val a = JSONArray(sp.getString("trips", "[]") ?: "[]")
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val l = o.optJSONArray("lines") ?: JSONArray()
            TripRecord(
                day = o.getLong("day"),
                minute = o.optInt("minute"),
                savedG = o.optInt("saved"),
                carG = o.optInt("car"),
                tripG = o.optInt("trip"),
                eco = o.optBoolean("eco"),
                active = o.optBoolean("active"),
                worst = o.optBoolean("worst"),
                label = o.optString("label"),
                lines = (0 until l.length()).map { l.getString(it) },
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun unlockedMap(): Map<String, Long> = try {
        val o = JSONObject(sp.getString("achievements", "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.getLong(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    /**
     * Ajoute un trajet arrivé au bout, puis renvoie les succès qu'il vient de
     * débloquer.
     */
    fun add(t: TripRecord): List<Achievement> {
        val d = days().toMutableMap()
        if (t.savedG > 0) d[t.day] = (d[t.day] ?: 0) + t.savedG
        val o = JSONObject()
        d.forEach { (k, v) -> o.put(k.toString(), v) }
        val a = try { JSONArray(sp.getString("trips", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
        a.put(
            JSONObject()
                .put("day", t.day).put("minute", t.minute)
                .put("saved", t.savedG).put("car", t.carG).put("trip", t.tripG)
                .put("eco", t.eco).put("active", t.active).put("worst", t.worst)
                .put("label", t.label).put("lines", JSONArray(t.lines)),
        )
        sp.edit().putString("days", o.toString()).putString("trips", a.toString()).apply()
        return unlockNew(LocalDate.ofEpochDay(t.day))
    }

    /** Débloque les succès atteints (y compris « Mois au vert », vérifié au début du mois suivant). */
    fun unlockNew(today: LocalDate): List<Achievement> {
        val done = unlockedMap().toMutableMap()
        val fresh = achievements(today).filter { it.unlocked == null && it.progress >= 1f }.map { it.achievement }
        if (fresh.isEmpty()) return emptyList()
        fresh.forEach { done[it.id] = today.toEpochDay() }
        val o = JSONObject()
        done.forEach { (k, v) -> o.put(k, v) }
        sp.edit().putString("achievements", o.toString()).apply()
        return fresh
    }

    fun clear() = sp.edit().remove("days").remove("trips").remove("achievements").apply()

    /** Tout le compteur, pour la sauvegarde (voir [Backup]). */
    fun exportJson(): JSONObject = JSONObject()
        .put("days", JSONObject().also { o -> days().forEach { (k, v) -> o.put(k.toString(), v) } })
        .put("trips", try { JSONArray(sp.getString("trips", "[]") ?: "[]") } catch (e: Exception) { JSONArray() })
        .put("achievements", JSONObject().also { o -> unlockedMap().forEach { (k, v) -> o.put(k, v) } })

    /**
     * Fusionne une sauvegarde : trajets réunis (sans doublon), chaque jour garde
     * le plus grand des deux totaux (ou la somme de ses trajets si elle est plus
     * grande), chaque succès sa date de déblocage la plus ancienne. Renvoie le
     * nombre de trajets ajoutés.
     */
    fun merge(o: JSONObject, today: LocalDate): Int {
        fun key(t: JSONObject) = listOf(t.optLong("day"), t.optInt("minute"), t.optInt("saved"), t.optInt("trip"), t.optString("label")).joinToString("|")
        val mine = try { JSONArray(sp.getString("trips", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
        val keys = (0 until mine.length()).mapNotNull { mine.optJSONObject(it)?.let(::key) }.toMutableSet()
        var added = 0
        o.optJSONArray("trips")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optJSONObject(i) ?: continue
                if (!t.has("day") || t.optInt("saved") < 0) continue
                if (keys.add(key(t))) {
                    mine.put(t)
                    added++
                }
            }
        }
        val d = days().toMutableMap()
        o.optJSONObject("days")?.let { f ->
            f.keys().forEach { k ->
                val day = k.toLongOrNull() ?: return@forEach
                val g = f.optInt(k).coerceAtLeast(0)
                d[day] = maxOf(d[day] ?: 0, g)
            }
        }
        val fromTrips = (0 until mine.length()).mapNotNull { mine.optJSONObject(it) }
            .filter { it.optInt("saved") > 0 }
            .groupBy { it.optLong("day") }
            .mapValues { (_, ts) -> ts.sumOf { it.optInt("saved") } }
        fromTrips.forEach { (day, g) -> d[day] = maxOf(d[day] ?: 0, g) }
        val done = unlockedMap().toMutableMap()
        o.optJSONObject("achievements")?.let { f ->
            f.keys().forEach { id ->
                if (Achievement.entries.none { it.id == id }) return@forEach
                val day = f.optLong(id, -1L).takeIf { it >= 0 } ?: return@forEach
                done[id] = minOf(done[id] ?: day, day)
            }
        }
        sp.edit()
            .putString("trips", mine.toString())
            .putString("days", JSONObject().also { j -> d.forEach { (k, v) -> j.put(k.toString(), v) } }.toString())
            .putString("achievements", JSONObject().also { j -> done.forEach { (k, v) -> j.put(k, v) } }.toString())
            .apply()
        unlockNew(today)
        return added
    }

    fun day(date: LocalDate): DayTotals {
        val t = trips().filter { it.day == date.toEpochDay() }
        return DayTotals(t, t.sumOf { it.tripG }, t.sumOf { it.carG }, t.sumOf { it.savedG })
    }

    fun achievements(today: LocalDate): List<AchievementState> {
        val done = unlockedMap()
        val trips = trips()
        val total = days().values.sum()
        val ecoDays = trips.filter { it.eco }.map { it.day }.toSortedSet()
        // Plus longue suite de jours d'affilée avec un trajet Écolo ou Sobre.
        var best = 0
        var run = 0
        var prev: Long? = null
        for (d in ecoDays) {
            run = if (prev != null && d == prev + 1) run + 1 else 1
            best = maxOf(best, run)
            prev = d
        }
        val active = trips.count { it.active }
        // Mois civils terminés avec au moins un trajet suivi, jamais le plus émetteur.
        val thisMonth = today.withDayOfMonth(1)
        val greenMonth = trips.groupBy { LocalDate.ofEpochDay(it.day).withDayOfMonth(1) }
            .any { (m, ts) -> m.isBefore(thisMonth) && ts.none { it.worst } }
        val monthSoFar = trips.filter { !LocalDate.ofEpochDay(it.day).isBefore(thisMonth) }
        fun state(a: Achievement, p: Float, text: String) =
            AchievementState(a, done[a.id]?.let { LocalDate.ofEpochDay(it) }, if (done[a.id] != null) 1f else p.coerceIn(0f, 1f), text)
        return listOf(
            state(Achievement.PETITE_VACHE, if (ecoDays.isNotEmpty()) 1f else 0f, if (ecoDays.isNotEmpty()) tr("1 sur 1", "1 of 1") else tr("0 sur 1", "0 of 1")),
            state(Achievement.VACHE_VERTE, total / 1000f, tr("${formatCo2(minOf(total, 1000))} sur 1 kg", "${formatCo2(minOf(total, 1000))} of 1 kg")),
            state(Achievement.REINE_DES_PRES, total / 100_000f, tr("${minOf(total / 1000, 100)} kg sur 100", "${minOf(total / 1000, 100)} kg of 100")),
            state(Achievement.TROUPEAU, best / 7f, tr("${minOf(best, 7)} jour${if (best > 1) "s" else ""} sur 7", "${minOf(best, 7)} day${if (best > 1) "s" else ""} of 7")),
            state(Achievement.PATURAGE, active / 10f, tr("${minOf(active, 10)} sur 10", "${minOf(active, 10)} of 10")),
            state(
                Achievement.MOIS_AU_VERT,
                if (greenMonth) 1f else 0f,
                when {
                    greenMonth -> tr("Fait", "Done")
                    monthSoFar.isEmpty() -> tr("Ce mois-ci : aucun trajet suivi", "This month: no trip followed")
                    monthSoFar.any { it.worst } -> tr("Raté ce mois-ci", "Missed this month")
                    else -> tr("En bonne voie ce mois-ci", "On track this month")
                },
            ),
        )
    }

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

private val MONTHS_EN = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

fun monthName(m: Int): String = (if (Lang.en) MONTHS_EN else MONTHS)[(m - 1).coerceIn(0, 11)]

fun monthShort(m: Int): String = if (Lang.en) monthName(m).take(3) else listOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc.")[(m - 1).coerceIn(0, 11)]
