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

    /** Langue de l'app ; par défaut, celle du téléphone. */
    var lang: LangChoice
        get() = LangChoice.entries.firstOrNull { it.code == sp.getString("lang", null) } ?: LangChoice.AUTO
        set(v) = sp.edit().putString("lang", v.code).apply()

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

    /** Dernière vérification des horaires de la semaine (ms depuis 1970). */
    var dataCheckedAt: Long
        get() = sp.getLong("data_checked_at", 0L)
        set(v) = sp.edit().putLong("data_checked_at", v).apply()

    /** Garder sur le téléphone la carte autour de la position et des trajets : jamais avant d'avoir choisi. */
    var offlineMap: Boolean
        get() = sp.getBoolean("offline_auto", false)
        set(v) = sp.edit().putBoolean("offline_auto", v).apply()

    /** Régions dont la carte entière est gardée (identifiants de regions-carte.json). */
    var mapRegions: Set<String>
        get() = sp.getStringSet("map_regions", null).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("map_regions", v).apply()

    /** Le choix ci-dessus a été présenté et fait. */
    val offlineMapChosen: Boolean get() = sp.contains("offline_auto")

    /** De nouveaux horaires attendent le Wi-Fi : inutile d'attendre la vérification suivante quand il revient. */
    var dataWaiting: Boolean
        get() = sp.getBoolean("data_waiting", false)
        set(v) = sp.edit().putBoolean("data_waiting", v).apply()

    /** Télécharger les nouveaux horaires aussi sur réseau mobile, sauf si le voyageur le coupe. */
    var dataMobile: Boolean
        get() = sp.getBoolean("data_mobile", true)
        set(v) = sp.edit().putBoolean("data_mobile", v).apply()

    /** Télécharger les fichiers temps réel des réseaux hors Île-de-France ([RegionalFeeds]). */
    var regionalLive: Boolean
        get() = sp.getBoolean("regional_live", true)
        set(v) = sp.edit().putBoolean("regional_live", v).apply()

    /** Demander à Open-Meteo s'il va pleuvoir sur les trajets ([Rain]). */
    var rain: Boolean
        get() = sp.getBoolean("rain", true)
        set(v) = sp.edit().putBoolean("rain", v).apply()

    /** Allure de marche des recherches. */
    var walkPace: WalkPace
        get() = WalkPace.of(sp.getString("walk_pace", null)) ?: WalkPace.NORMALE
        set(v) = sp.edit().putString("walk_pace", v.name).apply()

    /** Éviter les gares à escaliers, ou dont l'accès est inconnu ([Steps]). */
    var avoidSteps: Boolean
        get() = sp.getBoolean("avoid_steps", false)
        set(v) = sp.edit().putBoolean("avoid_steps", v).apply()

    /** Type de vélo voulu en Vélib et en Vélo'v. */
    var bikeKind: BikeKind
        get() = BikeKind.of(sp.getString("bike_kind", null))
        set(v) = sp.edit().putString("bike_kind", v.name).apply()

    /** Fuseau du dernier lieu de départ ([Territory]). */
    var zone: String?
        get() = sp.getString("zone", null)
        set(v) = sp.edit().putString("zone", v).apply()

    /** Régions ajoutées au premier besoin (identifiants de paquets), installées et mises à jour avec le reste. */
    var regions: Set<String>
        get() = sp.getStringSet("regions", null).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("regions", v).apply()

    /** Passage de la V1 ou de la V2 à la V2.5 fait ([CarboData.open]). */
    var idfmChecked: Boolean
        get() = sp.getBoolean("idfm_checked", false)
        set(v) = sp.edit().putBoolean("idfm_checked", v).apply()

    var places: List<FavPlace>
        get() = array("places").map { o -> FavPlace(o.getString("label"), o.getLong("station").toUInt()) }
        set(v) = sp.edit().putString("places", placesJson(v)).apply()

    var trips: List<FavTrip>
        get() = array("trips").map { o ->
            FavTrip(if (o.has("from")) o.getLong("from").toUInt() else null, o.getLong("to").toUInt())
        }
        set(v) = sp.edit().putString("trips", tripsJson(v)).apply()

    /** Favoris et évitements notés sans numéros internes, le temps qu'un réseau les ait ([Choices]). */
    val choices: String? get() = sp.getString("choices", null)

    /** Écrit tout de suite, contrairement aux autres réglages ; faux en cas d'échec. */
    fun noteChoices(json: String): Boolean = sp.edit().putString("choices", json).commit()

    /** Numéros du nouveau réseau, et ce qu'il n'a pas : en une fois, pour qu'une coupure ne les sépare pas. */
    fun applyChoices(places: List<FavPlace>, trips: List<FavTrip>, avoidStations: Set<UInt>, avoidLines: Set<UInt>, rest: String?) {
        sp.edit()
            .putString("places", placesJson(places)).putString("trips", tripsJson(trips))
            .putString("avoid_stations", avoidStations.joinToString(",")).putString("avoid_lines", avoidLines.joinToString(","))
            .putString("choices", rest)
            .commit()
    }

    private fun placesJson(v: List<FavPlace>): String =
        JSONArray(v.map { JSONObject().put("label", it.label).put("station", it.station.toLong()) }).toString()

    private fun tripsJson(v: List<FavTrip>): String =
        JSONArray(v.map { t -> JSONObject().put("to", t.to.toLong()).apply { t.from?.let { put("from", it.toLong()) } } }).toString()

    private fun uints(key: String): Set<UInt> =
        sp.getString(key, "").orEmpty().split(',').mapNotNull { it.toUIntOrNull() }.toSet()

    private fun putUints(key: String, v: Set<UInt>) = sp.edit().putString(key, v.joinToString(",")).apply()

    private fun array(key: String): List<JSONObject> = try {
        val a = JSONArray(sp.getString(key, "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }
    } catch (e: Exception) {
        emptyList()
    }
}
