package io.github.chatcarbo.carbogo

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Où trouver le temps réel de chaque réseau hors Île-de-France (assets/temps-reel.json).
 * Clé d'un réseau : le préfixe de ses identifiants dans les horaires de l'app.
 */
class FeedList(json: JSONObject) {
    /** Où lire une course : adresses, préfixe à retirer, et numéro s'il s'agit d'un train. */
    class Place(val urls: List<String>, val prefix: String, val id: String, val train: String? = null)

    private val trains: String = json.getString("trains")
    private val byPrefix: Map<String, List<String>> = json.getJSONObject("reseaux").let { o ->
        o.keys().asSequence().associateWith { strings(o.getJSONObject(it).getJSONArray("flux")) }
    }
    private val byStart: List<Pair<Regex, List<String>>> = json.getJSONArray("debuts").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { Regex(it.getString("debut")) to strings(it.getJSONArray("flux")) }
    }
    /** Gros fichiers que leur réseau envoie sans les compresser : le relais les compresse au passage. */
    val viaRelay: Set<String> = strings(json.getJSONArray("relais")).toSet()

    /** null : ce réseau n'a pas de temps réel. */
    fun locate(trip: String): Place? {
        TRAIN.find(trip)?.let { return Place(listOf(trains), "", trip, it.groupValues[1]) }
        byStart.firstOrNull { it.first.matchesAt(trip, 0) }?.let { return Place(it.second, "", trip) }
        val key = trip.substringBefore(':', "")
        return byPrefix[key]?.let { Place(it, "$key:", trip.substring(key.length + 1)) }
    }

    companion object {
        /**
         * « OCESN876550F1187_F:TER:…:20270531 » : l'identifiant entier change à chaque version des
         * horaires, mais le numéro du train est unique pour un jour donné dans le fichier.
         */
        private val TRAIN = Regex("^OCE[A-Z]+(\\d+)")

        fun trainNumber(id: String): String? = TRAIN.find(id)?.groupValues?.get(1)

        private fun strings(a: JSONArray) = (0 until a.length()).map(a::getString)
    }
}

/**
 * Temps réel hors Île-de-France : le téléphone télécharge le fichier public du réseau et y lit les
 * courses du trajet. Rien ne passe par un serveur de CarboGO, sauf les gros fichiers non
 * compressés ([FeedList.viaRelay]). Appels bloquants, à lancer hors du fil principal.
 */
class RegionalFeeds(
    /** Relais qui sait compresser les gros fichiers (relay-essai/), vide s'il n'y en a pas. */
    private val relayUrl: String = BuildConfig.TRIPS_RELAY_URL,
    list: () -> FeedList,
) {
    constructor(context: Context) : this(
        list = { FeedList(JSONObject(context.assets.open("temps-reel.json").bufferedReader().use { it.readText() })) },
    )

    private class Kept(val untilMs: Long, val body: ByteArray?, val error: String?)

    private val kept = HashMap<String, Kept>()
    private val feeds by lazy(list)

    /** État des courses [ids] (identifiants des horaires de l'app). */
    fun trips(ids: Collection<String>, nowMs: Long = System.currentTimeMillis()): Map<String, TripLive> {
        val places = ids.distinct().associateWith(feeds::locate)
        val byUrl = HashMap<String, MutableMap<String, FeedList.Place>>()
        for ((trip, p) in places) p?.urls?.forEach { byUrl.getOrPut(it) { HashMap() }[trip] = p }
        val answers = runBlocking(Dispatchers.IO) {
            byUrl.map { (url, wanted) -> async { read(url, url in feeds.viaRelay, wanted, nowMs) } }.awaitAll()
        }
        return places.mapValues { (trip, p) ->
            if (p == null) return@mapValues TripLive(none = true)
            // Réseau en plusieurs fichiers (Rouen) : la course n'est que dans l'un d'eux, et la panne
            // d'un autre ne compte que si elle n'est trouvée nulle part.
            val found = answers.mapNotNull { it[trip] }
            found.firstOrNull { it.runs.isNotEmpty() } ?: found.firstOrNull { it.error != null } ?: TripLive()
        }
    }

    private fun read(url: String, big: Boolean, wanted: Map<String, FeedList.Place>, nowMs: Long): Map<String, TripLive> {
        val file = file(url, big, nowMs)
        val body = file.body ?: return wanted.mapValues { TripLive(error = file.error) }
        val trains = wanted.values.first().train != null
        val keys = wanted.values.mapTo(HashSet()) { it.train ?: it.id }
        val feed = runCatching {
            GtfsRt.read(body) { id -> (if (trains) FeedList.trainNumber(id) else id)?.takeIf { it in keys } }
        }.getOrElse { return wanted.mapValues { TripLive(error = Outage.UNREADABLE) } }
        // Un fichier figé annoncerait des retards périmés.
        if (feed.timeS != null && nowMs / 1000 - feed.timeS > STALE_S) return wanted.mapValues { TripLive(error = Outage.STALE) }
        return wanted.mapValues { (_, p) ->
            // Deux réseaux peuvent partager un fichier, avec chacun son préfixe dans l'app.
            TripLive(feed.runs[p.train ?: p.id].orEmpty().map { r -> r.copy(stops = r.stops.map { it.copy(stop = p.prefix + it.stop) }) })
        }
    }

    /** Fichier d'un réseau, gardé 30 s, ou 1 min s'il est gros, pour ménager le forfait mobile. */
    private fun file(url: String, big: Boolean, nowMs: Long): Kept {
        synchronized(kept) {
            kept.values.removeAll { it.untilMs <= nowMs }
            kept[url]?.let { return it }
        }
        val relayed = if (big && relayUrl.isNotEmpty()) "$relayUrl/flux?u=" + URLEncoder.encode(url, "UTF-8") else null
        // Le relais en panne ou à sa limite du jour n'empêche pas de demander à la ville.
        val body = runCatching { relayed?.let(::download) ?: download(url) }.getOrNull()
        val k = if (body != null) Kept(nowMs + if (body.size > BIG_BYTES) 60_000 else 30_000, body, null)
        else Kept(nowMs + 10_000, null, Outage.UNREACHABLE)
        synchronized(kept) { kept[url] = k }
        return k
    }

    /** Contenu de l'adresse, décompressé ; null si elle ne répond pas correctement. */
    private fun download(url: String): ByteArray? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "CarboGO")
            // Compression gzip : demandée et défaite par Android.
            if (conn.responseCode == 200) conn.inputStream.use(::readAll) else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun readAll(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val part = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(part)
            if (n < 0) return out.toByteArray()
            out.write(part, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
    }

    companion object {
        /** Au-delà, les retards annoncés sont périmés. */
        private const val STALE_S = 15 * 60
        private const val BIG_BYTES = 400_000
        /** Au-delà, ce n'est plus un fichier de courses. */
        private const val MAX_BYTES = 8 * 1024 * 1024
    }
}
