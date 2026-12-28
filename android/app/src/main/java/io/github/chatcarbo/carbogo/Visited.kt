package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gare de la collection, avec son nom : elle s'affiche même si sa région n'est plus installée.
 * Les zones d'arrêt la reconnaissent d'un paquet horaires à l'autre.
 */
data class VisitedStation(
    val areas: List<String>,
    /** « Paris · Nation » et « Paris », comme StationInfo. */
    val label: String,
    val city: String,
    /** Premier passage, en jours depuis 1970. */
    val day: Long,
)

/**
 * Gares où l'on est monté, a changé ou est descendu pendant « Y aller ». Gardées sur le
 * téléphone seulement, hors des sauvegardes Android (voir res/xml).
 */
class VisitedLog(context: Context) {
    private val sp = context.getSharedPreferences("carbogo_gares", Context.MODE_PRIVATE)

    /** La plus récente d'abord. */
    fun all(): List<VisitedStation> = read(stored()).sortedByDescending { it.day }

    /** Ajoute les gares nouvelles ; une gare déjà là garde sa première date. Renvoie leur nombre. */
    fun add(stations: List<VisitedStation>): Int {
        val list = read(stored()).toMutableList()
        var added = 0
        var changed = false
        for (v in stations) {
            if (v.areas.isEmpty()) continue
            val i = list.indexOfFirst { known -> known.areas.any { it in v.areas } }
            if (i < 0) {
                // En tête : le même jour, la dernière gare passe devant.
                list.add(0, v)
                added++
            } else if (v.day < list[i].day) {
                list[i] = list[i].copy(day = v.day)
            } else {
                continue
            }
            changed = true
        }
        if (changed) sp.edit().putString("stations", write(list).toString()).apply()
        return added
    }

    fun clear() = sp.edit().clear().apply()

    /** Toute la collection, pour la sauvegarde (voir [Backup]). */
    fun exportJson(): JSONArray = write(all())

    /** Réunit une sauvegarde et la collection du téléphone. Renvoie le nombre de gares ajoutées. */
    fun merge(a: JSONArray): Int = add(read(a).asReversed())

    private fun stored(): JSONArray = try {
        JSONArray(sp.getString("stations", "[]"))
    } catch (e: org.json.JSONException) {
        JSONArray()
    }

    private fun read(a: JSONArray): List<VisitedStation> = (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val areas = o.optJSONArray("areas") ?: return@mapNotNull null
        val label = o.optString("label").ifBlank { return@mapNotNull null }
        val day = o.optLong("day", -1L).takeIf { it in 0..MAX_DAY } ?: return@mapNotNull null
        VisitedStation((0 until areas.length()).map { areas.optString(it) }.filter { it.isNotEmpty() }, label, o.optString("city"), day)
    }

    private fun write(list: List<VisitedStation>) = JSONArray().also { a ->
        list.forEach { a.put(JSONObject().put("areas", JSONArray(it.areas)).put("label", it.label).put("city", it.city).put("day", it.day)) }
    }

    companion object {
        /** An 9999 : au-delà, la date d'un fichier abîmé ferait échouer l'affichage. */
        private const val MAX_DAY = 2_932_896L

        /** Bus, cars et bateaux s'arrêtent à un arrêt, pas dans une gare ou une station. */
        internal val NOT_STATIONS = setOf(4u, 8u, 10u)

        /** Gares où le trajet fait monter ou descendre, dans l'ordre. */
        fun stationsOf(plan: PlanInfo, lines: Map<UInt, LineInfo>): List<UInt> = plan.legs
            .filter { leg -> leg.kind == LegType.RIDE && leg.line?.let { lines[it] }?.let { it.mode !in NOT_STATIONS } == true }
            .flatMap { listOfNotNull(it.fromStation, it.toStation) }
            .distinct()
    }
}
