package io.github.chatcarbo.carbogo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Lieu favori : une gare avec un nom choisi (« Maison », « Travail »…). */
data class FavPlace(val label: String, val station: UInt)

/** Trajet favori ; `from == null` signifie « Ma position ». */
data class FavTrip(val from: UInt?, val to: UInt)

/**
 * Préférences locales : favoris, éléments à éviter et réglages. Rien ne
 * quitte le téléphone.
 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("carbogo", Context.MODE_PRIVATE)

    var avoidModes: Set<UInt>
        get() = uints("avoid_modes")
        set(v) = putUints("avoid_modes", v)

    var avoidLines: Set<UInt>
        get() = uints("avoid_lines")
        set(v) = putUints("avoid_lines", v)

    var avoidStations: Set<UInt>
        get() = uints("avoid_stations")
        set(v) = putUints("avoid_stations", v)

    var sort: String?
        get() = sp.getString("sort", null)
        set(v) = sp.edit().putString("sort", v).apply()

    /** Compter en « litres de prout » de vache au lieu des grammes de CO₂ (option, désactivée par défaut). */
    var cowUnit: Boolean
        get() = sp.getBoolean("cow_unit", false)
        set(v) = sp.edit().putBoolean("cow_unit", v).apply()

    /** Mode Écolo : retard accepté sur le plus tôt (20, 25 ou 30 min). */
    var ecoSlack: Int
        get() = sp.getInt("eco_slack", 20).coerceAtLeast(20)
        set(v) = sp.edit().putInt("eco_slack", v).apply()

    /** Exclusion de l'optimisation de batterie déjà proposée au premier « Y aller ». */
    var batteryAsked: Boolean
        get() = sp.getBoolean("battery_asked", false)
        set(v) = sp.edit().putBoolean("battery_asked", v).apply()

    /** Notification à chaque succès débloqué (désactivée par défaut). */
    var achievementNotif: Boolean
        get() = sp.getBoolean("achievement_notif", false)
        set(v) = sp.edit().putBoolean("achievement_notif", v).apply()

    /**
     * Nouveaux réglages par défaut du 17/12 (grammes de CO₂, Écolo à 20 min),
     * appliqués une fois aux installations existantes.
     */
    fun migrateDefaults() {
        if (sp.getInt("defaults_version", 1) >= 2) return
        sp.edit().putBoolean("cow_unit", false).putInt("eco_slack", maxOf(20, sp.getInt("eco_slack", 20))).putInt("defaults_version", 2).apply()
    }

    /** Bilan du soir en notification (désactivé par défaut), et son heure. */
    var evening: Boolean
        get() = sp.getBoolean("evening", false)
        set(v) = sp.edit().putBoolean("evening", v).apply()

    var eveningHour: Int
        get() = sp.getInt("evening_hour", 21)
        set(v) = sp.edit().putInt("evening_hour", v).apply()

    /** Régions ajoutées à l'Île-de-France (identifiants de paquets, « fr-cvl »). */
    var regions: Set<String>
        get() = sp.getStringSet("regions", null).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("regions", v).apply()

    /** Proposer aussi les lignes surtout scolaires des régions (non par défaut : elles ne roulent pas pendant les vacances). */
    var schoolLines: Boolean
        get() = sp.getBoolean("school_lines", false)
        set(v) = sp.edit().putBoolean("school_lines", v).apply()

    /** Proposer aussi les TGV et OUIGO (non par défaut : ils se paient et se réservent à part). */
    var tgv: Boolean
        get() = sp.getBoolean("tgv", false)
        set(v) = sp.edit().putBoolean("tgv", v).apply()

    /** Dernière vérification des horaires de la semaine (ms depuis 1970). */
    var dataCheckedAt: Long
        get() = sp.getLong("data_checked_at", 0L)
        set(v) = sp.edit().putLong("data_checked_at", v).apply()

    /** Zones dont la carte hors ligne est activée (téléchargée et utilisée à la place de la carte en ligne). */
    var offlineZones: Set<OfflineZone>
        get() {
            // Avant les régions, un seul réglage : la carte de l'Île-de-France.
            val ids = sp.getStringSet("offline_zones", null) ?: return if (sp.getBoolean("offline_map", false)) setOf(OfflineZone.IDF) else emptySet()
            return OfflineZone.entries.filter { it.id in ids }.toSet()
        }
        set(v) = sp.edit().putStringSet("offline_zones", v.map { it.id }.toSet()).apply()

    /** Dernière vérification de la carte d'une zone (ms depuis 1970). */
    fun offlineCheckedAt(zone: OfflineZone): Long = sp.getLong("offline_checked_at_${zone.id}", 0L)

    fun setOfflineCheckedAt(zone: OfflineZone, ms: Long) = sp.edit().putLong("offline_checked_at_${zone.id}", ms).apply()

    /** Télécharger les nouveaux horaires aussi sur réseau mobile (sinon Wi-Fi seulement). */
    var dataMobile: Boolean
        get() = sp.getBoolean("data_mobile", false)
        set(v) = sp.edit().putBoolean("data_mobile", v).apply()

    var places: List<FavPlace>
        get() = array("places").map { o -> FavPlace(o.getString("label"), o.getLong("station").toUInt()) }
        set(v) = putArray("places", v.map { JSONObject().put("label", it.label).put("station", it.station.toLong()) })

    var trips: List<FavTrip>
        get() = array("trips").map { o ->
            FavTrip(if (o.has("from")) o.getLong("from").toUInt() else null, o.getLong("to").toUInt())
        }
        set(v) = putArray(
            "trips",
            v.map { t -> JSONObject().put("to", t.to.toLong()).apply { t.from?.let { put("from", it.toLong()) } } },
        )

    private fun uints(key: String): Set<UInt> =
        sp.getString(key, "").orEmpty().split(',').mapNotNull { it.toUIntOrNull() }.toSet()

    private fun putUints(key: String, v: Set<UInt>) = sp.edit().putString(key, v.joinToString(",")).apply()

    private fun array(key: String): List<JSONObject> = try {
        val a = JSONArray(sp.getString(key, "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun putArray(key: String, v: List<JSONObject>) =
        sp.edit().putString(key, JSONArray(v).toString()).apply()
}
