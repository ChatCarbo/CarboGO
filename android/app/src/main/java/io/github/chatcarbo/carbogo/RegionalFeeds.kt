package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.CancelledTrip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

/**
 * Où trouver le temps réel de chaque réseau hors Île-de-France (crates/carbogo-builder/temps-reel.json,
 * que le manifeste des horaires apporte chaque semaine).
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
 * courses du trajet. Rien ne passe par un serveur de CarboGO. Appels bloquants, à lancer hors
 * du fil principal.
 */
class RegionalFeeds(private val load: () -> FeedList?) {
    constructor(context: Context) : this({ CarboData.realtimeFeeds(context) })

    private class Kept(val untilMs: Long, val body: ByteArray?, val error: String?)
    /** Contenu décompressé, et octets vraiment reçus. */
    private class Received(val body: ByteArray, val wireBytes: Long)

    private val kept = HashMap<String, Kept>()
    /** Suppressions lues dans chaque fichier, par adresse et préfixe, et l'heure de lecture. */
    private val dropped = HashMap<Pair<String, String>, Pair<Long, Set<CancelledTrip>>>()
    private var list: FeedList? = null
    private var listUntilMs = 0L

    /** Relue chaque heure : un nouveau manifeste a pu arriver. */
    @Synchronized
    private fun feeds(nowMs: Long): FeedList? {
        if (nowMs >= listUntilMs) {
            list = load()
            listUntilMs = nowMs + 3600_000
        }
        return list
    }

    /** État des courses [ids] (identifiants des horaires de l'app). */
    fun trips(ids: Collection<String>, nowMs: Long = System.currentTimeMillis()): Map<String, TripLive> {
        val feeds = feeds(nowMs)
        val places = ids.distinct().associateWith { feeds?.locate(it) }
        val byUrl = HashMap<String, MutableMap<String, FeedList.Place>>()
        for ((trip, p) in places) p?.urls?.forEach { byUrl.getOrPut(it) { HashMap() }[trip] = p }
        val answers = runBlocking(Dispatchers.IO) {
            byUrl.map { (url, wanted) -> async { read(url, wanted, nowMs) } }.awaitAll()
        }
        return places.mapValues { (trip, p) ->
            if (p == null) return@mapValues TripLive(none = true)
            // Réseau en plusieurs fichiers (Rouen) : la course n'est que dans l'un d'eux, et la panne
            // d'un autre ne compte que si elle n'est trouvée nulle part.
            val found = answers.mapNotNull { it[trip] }
            found.firstOrNull { it.runs.isNotEmpty() } ?: found.firstOrNull { it.error != null } ?: TripLive()
        }
    }

    /**
     * Courses que les réseaux lus depuis un quart d'heure annoncent supprimées : pour un bus, toutes
     * celles du réseau, pas seulement celles des trajets affichés.
     */
    fun cancelled(nowMs: Long = System.currentTimeMillis()): Set<CancelledTrip> = synchronized(dropped) {
        dropped.values.removeAll { (at, _) -> nowMs - at > STALE_S * 1000L }
        dropped.values.flatMapTo(HashSet()) { it.second }
    }

    private fun keepCancelled(url: String, wanted: Map<String, FeedList.Place>, feed: GtfsRtFeed, nowMs: Long) {
        fun trip(id: String, day: String?) = CancelledTrip(
            id,
            day?.let { runCatching { LocalDate.parse(it, DateTimeFormatter.BASIC_ISO_DATE).toEpochDay().toUInt() }.getOrNull() },
        )
        val found = HashMap<String, Set<CancelledTrip>>()
        for ((prefix, places) in wanted.entries.groupBy { it.value.prefix }) {
            // Un train n'a pas le même identifiant dans les horaires de l'app : seuls les trains demandés sont reconnus.
            found[prefix] = if (places.first().value.train != null) {
                places.flatMapTo(HashSet()) { (id, p) -> feed.runs[p.train].orEmpty().filter { it.cancelled && it.day != null }.map { trip(id, it.day) } }
            } else {
                feed.cancelled.mapTo(HashSet()) { (id, day) -> trip(prefix + id, day) }
            }
        }
        synchronized(dropped) {
            for ((prefix, trips) in found) {
                // Trains écartés du calcul : ils ne sont plus demandés, mais restent supprimés.
                val key = url to if (wanted.values.first().train != null) wanted.keys.sorted().joinToString() else prefix
                dropped[key] = nowMs to trips
            }
        }
    }

    private fun read(url: String, wanted: Map<String, FeedList.Place>, nowMs: Long): Map<String, TripLive> {
        val file = file(url, nowMs)
        val body = file.body ?: return wanted.mapValues { TripLive(error = file.error) }
        val trains = wanted.values.first().train != null
        val keys = wanted.values.mapTo(HashSet()) { it.train ?: it.id }
        val feed = runCatching {
            GtfsRt.read(body) { id -> (if (trains) FeedList.trainNumber(id) else id)?.takeIf { it in keys } }
        }.getOrElse { return wanted.mapValues { TripLive(error = Outage.UNREADABLE) } }
        // Un fichier figé annoncerait des retards périmés.
        if (feed.timeS != null && nowMs / 1000 - feed.timeS > STALE_S) return wanted.mapValues { TripLive(error = Outage.STALE) }
        keepCancelled(url, wanted, feed, nowMs)
        return wanted.mapValues { (_, p) ->
            // Deux réseaux peuvent partager un fichier, avec chacun son préfixe dans l'app.
            TripLive(feed.runs[p.train ?: p.id].orEmpty().map { r -> r.copy(stops = r.stops.map { it.copy(stop = p.prefix + it.stop) }) })
        }
    }

    /**
     * Fichier d'un réseau, gardé 30 s, ou 2 min s'il est lourd à recevoir, pour ménager le forfait mobile.
     * Un peu moins, en fait : les demandes viennent au même rythme ([LivePace]), et une demande arrivée
     * juste avant la fin relirait l'ancien fichier, qui servirait alors deux fois plus longtemps.
     */
    private fun file(url: String, nowMs: Long): Kept {
        synchronized(kept) {
            kept.values.removeAll { it.untilMs <= nowMs }
            kept[url]?.let { return it }
        }
        val r = download(url)
        val k = if (r != null) Kept(nowMs + if (r.wireBytes > BIG_BYTES) 115_000 else 25_000, r.body, null)
        else Kept(nowMs + 10_000, null, Outage.UNREACHABLE)
        synchronized(kept) { kept[url] = k }
        return k
    }

    /** Fichier à cette adresse ; null si elle ne répond pas correctement. */
    private fun download(url: String): Received? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        var wire: Counted? = null
        var received: Received? = null
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "CarboGO")
            // Demandée ici et non par Android, qui cacherait la taille reçue.
            conn.setRequestProperty("Accept-Encoding", "gzip")
            if (conn.responseCode != 200) return@runCatching null
            val counted = Counted(conn.inputStream).also { wire = it }
            val gzip = conn.contentEncoding.equals("gzip", ignoreCase = true)
            received = (if (gzip) GZIPInputStream(counted) else counted).use(::readAll)?.let { Received(it, counted.bytes) }
            received
        } finally {
            Measures.countFeed(wire?.bytes ?: 0, received != null)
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

    private class Counted(input: InputStream) : FilterInputStream(input) {
        var bytes = 0L
        override fun read(): Int = super.read().also { if (it >= 0) bytes++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) bytes += it }
    }

    companion object {
        /** Au-delà, les retards annoncés sont périmés. */
        private const val STALE_S = 15 * 60
        private const val BIG_BYTES = 100_000
        /** Au-delà, ce n'est plus un fichier de courses. */
        private const val MAX_BYTES = 8 * 1024 * 1024
    }
}
