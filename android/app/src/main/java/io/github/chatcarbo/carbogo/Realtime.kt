package io.github.chatcarbo.carbogo

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Un passage à une zone d'arrêt : heures en secondes depuis 1970 (UTC). */
data class Visit(
    val line: String?,
    val destination: String,
    val aimedS: Long?,
    val expectedS: Long,
    val status: String?,
    val platform: String?,
    /** « long » ou « court » quand l'exploitant l'indique, sinon null. */
    val length: String? = null,
    /** Référence SIRI de la course (DatedVehicleJourneyRef), si PRIM la donne (C16). */
    val journey: String? = null,
) {
    val cancelled: Boolean get() = status == "cancelled" || status == "missed" || status == "notexpected"
    /** Retard en minutes, si l'heure prévue est connue. */
    val delayMin: Int? get() = aimedS?.let { ((expectedS - it) / 60).toInt() }
}

enum class Severity { INFO, DISTURBED, BLOCKING }

data class Disruption(
    val id: String,
    val severity: Severity,
    val cause: String?,
    val title: String,
    val message: String,
    /** Périodes au format PRIM, heure de Paris : « 20261214T221500 ». */
    val periods: List<Pair<String, String>>,
    /** Tronçons touchés, ligne par ligne et dans chaque sens, quand PRIM les donne. */
    val sections: List<PrimSection> = emptyList(),
) {
    /** En cours à ce moment (« 20261214T221500 »). */
    fun activeAt(stamp: String): Boolean = periods.any { (b, e) -> b <= stamp && stamp <= e }
}

/** Tronçon d'une ligne donné par PRIM (« impactedSections »), de la gare [from] vers la gare [to]. */
data class PrimSection(val lineId: String, val from: PrimStop, val to: PrimStop)

/** Numéro IDFM et nom d'une gare, sans la commune que PRIM ajoute (« Le Guichet (Orsay) »). */
data class PrimStop(val area: String?, val name: String)

/**
 * Perturbation d'une ligne : toute la ligne, ou seulement des arrêts (numéros IDFM
 * de zones d'arrêt ou de quais), avec leurs noms tels que PRIM les donne
 * (« Gabriel Péri ») : PRIM vise souvent les quais (stop_point), que le paquet ne
 * relie pas encore aux gares, et le nom permet alors de retrouver la gare.
 */
data class LineImpact(
    val disruptionId: String,
    val whole: Boolean,
    val stops: List<String>,
    val names: List<String> = emptyList(),
    /** PRIM vise aussi des arrêts, en plus de la ligne entière. */
    val alsoStops: Boolean = false,
)

data class Traffic(
    val updatedMs: Long,
    val disruptions: Map<String, Disruption>,
    /** Clé : identifiant GTFS de la ligne, « IDFM:C01742 ». */
    val lines: Map<String, List<LineImpact>>,
) {
    /** Perturbations en cours sur une ligne, les plus graves d'abord (info seule exclue). */
    fun active(
        lineId: String,
        now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE),
        includeInfo: Boolean = false,
    ): List<Pair<Disruption, LineImpact>> {
        val stamp = now.format(STAMP)
        return lines[lineId].orEmpty().mapNotNull { impact ->
            val d = disruptions[impact.disruptionId] ?: return@mapNotNull null
            if (d.severity == Severity.INFO && !includeInfo) return@mapNotNull null
            if (!d.activeAt(stamp)) return@mapNotNull null
            d to impact
        }.sortedByDescending { it.first.severity }
    }

    companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    }
}

/** Réponses PRIM et du relais transformées en [Visit] et [Traffic] (même logique que relay/src/prim.js). */
object PrimParse {
    private fun value(x: Any?): String? = when (x) {
        null, JSONObject.NULL -> null
        is JSONArray -> if (x.length() > 0) value(x.opt(0)) else null
        is JSONObject -> x.optString("value").ifEmpty { null }
        else -> x.toString()
    }

    fun lineId(ref: String?): String? = ref?.let { Regex("C\\d{5}").find(it)?.value }?.let { "IDFM:$it" }

    fun areaNumber(id: String?): String? = id?.trimEnd(':')?.substringAfterLast(':')?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

    /** Horodatage de période PRIM lisible (« 20261214T221500 »), sinon null. */
    fun periodStamp(s: String?): String? = s?.trim()?.takeIf { Regex("\\d{8}T\\d{6}").matches(it) }

    private fun seconds(iso: String?): Long? = iso?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }

    /** Train long ou court (VehicleFeatureRef ou JourneyNote), quand l'exploitant l'indique. */
    fun trainLength(j: JSONObject): String? {
        val texts = listOf("VehicleFeatureRef", "JourneyNote").flatMap { k ->
            when (val x = j.opt(k)) {
                is JSONArray -> (0 until x.length()).mapNotNull { value(x.opt(it)) }
                null -> emptyList()
                else -> listOfNotNull(value(x))
            }
        }.map { it.lowercase() }
        return when {
            texts.any { Regex("\\blong").containsMatchIn(it) } -> "long"
            texts.any { "court" in it || "short" in it } -> "court"
            else -> null
        }
    }

    /** Réponse SIRI stop-monitoring de PRIM. */
    fun stopMonitoring(json: JSONObject, nowS: Long = System.currentTimeMillis() / 1000): List<Visit> {
        val visits = json.optJSONObject("Siri")?.optJSONObject("ServiceDelivery")
            ?.optJSONArray("StopMonitoringDelivery")?.optJSONObject(0)?.optJSONArray("MonitoredStopVisit") ?: return emptyList()
        val out = ArrayList<Visit>()
        for (i in 0 until visits.length()) {
            val j = visits.optJSONObject(i)?.optJSONObject("MonitoredVehicleJourney") ?: continue
            val c = j.optJSONObject("MonitoredCall") ?: continue
            val aimed = seconds(c.optString("AimedDepartureTime").ifEmpty { c.optString("AimedArrivalTime") }.ifEmpty { null })
            val expected = seconds(c.optString("ExpectedDepartureTime").ifEmpty { c.optString("ExpectedArrivalTime") }.ifEmpty { null }) ?: aimed ?: continue
            if (expected < nowS - 60) continue
            out += Visit(
                line = lineId(value(j.opt("LineRef"))),
                destination = value(c.opt("DestinationDisplay")) ?: value(j.opt("DestinationName")) ?: "",
                aimedS = aimed,
                expectedS = expected,
                status = (c.optString("DepartureStatus").ifEmpty { c.optString("ArrivalStatus") }).lowercase().ifEmpty { null },
                platform = value(c.opt("ArrivalPlatformName")) ?: value(c.opt("DeparturePlatformName")),
                length = trainLength(j),
                journey = value(j.optJSONObject("FramedVehicleJourneyRef")?.opt("DatedVehicleJourneyRef"))
                    ?: value(j.opt("DatedVehicleJourneyRef")),
            )
        }
        return out.sortedBy { it.expectedS }.take(30)
    }

    /** Passages au format réduit du relais : [{ l, d, a, e, s, q }]. */
    fun relayVisits(arr: JSONArray?): List<Visit> {
        arr ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Visit(
                line = o.optString("l").ifEmpty { null }.takeUnless { o.isNull("l") },
                destination = o.optString("d"),
                aimedS = if (o.isNull("a")) null else o.optLong("a"),
                expectedS = o.optLong("e"),
                status = if (o.isNull("s")) null else o.optString("s").lowercase(),
                platform = if (o.isNull("q")) null else o.optString("q"),
                length = o.optString("t").takeIf { it == "long" || it == "court" },
                journey = if (o.isNull("j")) null else o.optString("j").ifEmpty { null },
            )
        }
    }

    private fun severity(s: String?): Severity {
        val u = s.orEmpty().uppercase()
        return when {
            u.startsWith("BLOCK") || u.startsWith("BLOQU") -> Severity.BLOCKING
            u.startsWith("DISTURB") || u.startsWith("PERTURB") -> Severity.DISTURBED
            else -> Severity.INFO
        }
    }

    fun plainText(html: String?): String = html.orEmpty()
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p>"), "\n")
        // Une vraie balise : « Antony <> Le Guichet » reste écrit.
        .replace(Regex("</?[a-zA-Z!][^>]*>"), "")
        .let(::decodeEntities)
        .replace(Regex("[ \\t\u00A0]+"), " ")
        .replace(Regex("\\n\\s*\\n+"), "\n")
        .trim()
        .take(1500)

    private val ENTITY = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});")
    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "agrave" to "à", "acirc" to "â", "ccedil" to "ç", "egrave" to "è", "eacute" to "é", "ecirc" to "ê", "euml" to "ë",
        "icirc" to "î", "iuml" to "ï", "ocirc" to "ô", "ugrave" to "ù", "ucirc" to "û", "uuml" to "ü", "oelig" to "œ",
        "Agrave" to "À", "Acirc" to "Â", "Ccedil" to "Ç", "Egrave" to "È", "Eacute" to "É", "Ecirc" to "Ê",
        "Icirc" to "Î", "Ocirc" to "Ô", "OElig" to "Œ",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "laquo" to "«", "raquo" to "»",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "bull" to "•", "middot" to "·", "deg" to "°", "euro" to "€",
        "rarr" to "→", "larr" to "←", "harr" to "↔",
    )

    /** « d&#233;placements » -> « déplacements », en une passe : « &amp;lt; » donne « &lt; ». Un code inconnu reste tel quel. */
    private fun decodeEntities(s: String): String = ENTITY.replace(s) { m ->
        val code = m.groupValues[1]
        val point = when {
            code.startsWith("#x", ignoreCase = true) -> code.drop(2).toIntOrNull(16)
            code.startsWith("#") -> code.drop(1).toIntOrNull()
            else -> return@replace NAMED[code] ?: m.value
        }
        if (point == null || point == 0 || !Character.isValidCodePoint(point)) m.value else String(Character.toChars(point))
    }

    /** Info trafic globale brute de PRIM (disruptions_bulk v2), clé personnelle. */
    /** Info trafic du relais : la réponse PRIM brute, ou l'ancien format réduit (« v »). */
    fun anyTraffic(json: JSONObject, updatedMs: Long): Traffic =
        if (json.has("v")) relayTraffic(json) else bulkDisruptions(json, updatedMs = updatedMs)

    fun bulkDisruptions(
        json: JSONObject,
        now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE),
        updatedMs: Long = System.currentTimeMillis(),
    ): Traffic {
        val stamp = now.format(Traffic.STAMP)
        val disruptions = HashMap<String, Disruption>()
        val ds = json.optJSONArray("disruptions") ?: JSONArray()
        for (i in 0 until ds.length()) {
            val d = ds.optJSONObject(i) ?: continue
            val id = d.optString("id")
            if (id.isEmpty()) continue
            val ps = d.optJSONArray("applicationPeriods") ?: JSONArray()
            val periods = (0 until ps.length()).mapNotNull { k ->
                val p = ps.optJSONObject(k) ?: return@mapNotNull null
                // Même règle que relay/src/prim.js (C40) : début illisible, déjà
                // commencée ; fin absente, vide ou illisible, pas encore finie.
                (periodStamp(p.optString("begin")) ?: "") to (periodStamp(p.optString("end")) ?: "99991231T235959")
            }.filter { it.second >= stamp }
            if (periods.isEmpty()) continue
            disruptions[id] = Disruption(
                id, severity(d.optString("severity")), d.optString("cause").ifEmpty { null },
                plainText(d.optString("title")).take(200), plainText(d.optString("message")), periods,
                sections(d.optJSONArray("impactedSections")),
            )
        }
        return Traffic(updatedMs, disruptions, linesFrom(json.optJSONArray("lines"), disruptions.keys))
    }

    private fun sections(arr: JSONArray?): List<PrimSection> {
        arr ?: return emptyList()
        fun stop(o: JSONObject?) = o?.let {
            PrimStop(areaNumber(it.optString("id")), it.optString("name").replace(Regex("\\s*\\([^()]*\\)$"), "").trim())
        }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val line = lineId(o.optString("lineId")) ?: return@mapNotNull null
            PrimSection(line, stop(o.optJSONObject("from")) ?: return@mapNotNull null, stop(o.optJSONObject("to")) ?: return@mapNotNull null)
        }.distinct()
    }

    /** Fichier traffic.json du relais. */
    fun relayTraffic(json: JSONObject): Traffic {
        val disruptions = HashMap<String, Disruption>()
        val ds = json.optJSONObject("disruptions") ?: JSONObject()
        ds.keys().forEach { id ->
            val d = ds.getJSONObject(id)
            val ps = d.optJSONArray("periods") ?: JSONArray()
            val periods = (0 until ps.length()).mapNotNull { k ->
                ps.optJSONArray(k)?.let { it.optString(0) to it.optString(1) }
            }
            val sev = when (d.optString("sev")) {
                "blocking" -> Severity.BLOCKING
                "disturbed" -> Severity.DISTURBED
                else -> Severity.INFO
            }
            disruptions[id] = Disruption(id, sev, d.optString("cause").ifEmpty { null }, d.optString("title"), d.optString("msg"), periods)
        }
        val updated = runCatching { Instant.parse(json.optString("updated")).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        val lines = HashMap<String, List<LineImpact>>()
        val ls = json.optJSONObject("lines") ?: JSONObject()
        ls.keys().forEach { lineId ->
            val arr = ls.getJSONArray(lineId)
            lines[lineId] = (0 until arr.length()).map { k ->
                val o = arr.getJSONObject(k)
                val st = o.optJSONArray("stops") ?: JSONArray()
                LineImpact(o.optString("d"), o.optBoolean("whole"), (0 until st.length()).map { st.optString(it) })
            }
        }
        return Traffic(updated, disruptions, lines)
    }

    private fun linesFrom(ls: JSONArray?, keep: Set<String>): Map<String, List<LineImpact>> {
        val out = HashMap<String, List<LineImpact>>()
        ls ?: return out
        for (i in 0 until ls.length()) {
            val l = ls.optJSONObject(i) ?: continue
            val id = lineId(l.optString("id")) ?: continue
            val byD = LinkedHashMap<String, Pair<Boolean, MutableList<String>>>()
            val names = HashMap<String, MutableList<String>>()
            val withStops = HashSet<String>()
            val objs = l.optJSONArray("impactedObjects") ?: continue
            for (k in 0 until objs.length()) {
                val o = objs.optJSONObject(k) ?: continue
                val type = o.optString("type").lowercase()
                val ids = o.optJSONArray("disruptionIds") ?: continue
                for (m in 0 until ids.length()) {
                    val did = ids.optString(m)
                    if (did !in keep) continue
                    val (whole, stops) = byD.getOrPut(did) { false to mutableListOf() }
                    val n = areaNumber(o.optString("id"))
                    if (type.startsWith("stop")) withStops += did
                    val isWhole = whole || type == "line" || type == "route" || type == "network" || n == null
                    // Quai (stop_point) : son numéro n'est pas celui d'une zone d'arrêt et pourrait
                    // désigner une autre gare ; la gare est retrouvée par le nom.
                    if (!isWhole && n != null && type != "stop_point" && n !in stops) stops += n
                    if (!isWhole) {
                        val name = o.optString("name").trim()
                        val list = names.getOrPut(did) { mutableListOf() }
                        if (name.isNotEmpty() && name !in list) list += name
                    }
                    byD[did] = isWhole to stops
                }
            }
            if (byD.isNotEmpty()) out[id] = byD.map { (d, v) -> LineImpact(d, v.first, v.second, if (v.first) emptyList() else names[d].orEmpty(), v.first && d in withStops) }
        }
        return out
    }
}

/**
 * Clé PRIM personnelle (secours) : chiffrée par une clé de l'Android Keystore,
 * jamais envoyée ailleurs qu'à PRIM, exclue des sauvegardes.
 */
class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences("secret", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    fun get(): String? = runCatching {
        val data = prefs.getString("prim", null) ?: return null
        val bytes = Base64.decode(data, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.getOrNull()

    fun set(value: String?) {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) {
            prefs.edit().remove("prim").apply()
            return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(v.toByteArray(Charsets.UTF_8))
        prefs.edit().putString("prim", Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    companion object {
        private const val ALIAS = "carbogo-prim"
    }
}

/** Résultat pour une zone d'arrêt ou une gare : passages, ou raison de l'échec (voir [Outage]). */
data class StopLive(
    val visits: List<Visit>,
    val error: String? = null,
    /** Lignes régionales dont le réseau n'a pas de temps réel. */
    val without: Set<String> = emptySet(),
    /** Lignes régionales dont le temps réel est en panne. */
    val failed: Set<String> = emptySet(),
)

/** Panne du temps réel (relais, quota PRIM, clé, réseau) : raisons et messages affichés. */
object Outage {
    const val OFFLINE = "hors ligne"
    const val UNREACHABLE = "injoignable"
    const val QUOTA = "quota"
    const val KEY = "clé refusée"
    const val UNREADABLE = "réponse illisible"
    /** Le relais répond, mais ne reçoit plus l'info trafic de PRIM. */
    const val STALE = "info ancienne"

    /**
     * Le relais recopie l'info trafic au moins une fois par heure, même inchangée
     * (REWRITE_MS dans relay/src/index.js) : au-delà, PRIM ne lui répond plus.
     */
    const val STALE_MS = 90 * 60_000L

    /** Raison de la panne si aucune des zones demandées n'a répondu, sinon null. */
    fun of(lives: Collection<StopLive>): String? =
        if (lives.isNotEmpty() && lives.all { it.error != null }) lives.first().error else null

    /** Au-dessus des trajets : pourquoi, ce qui reste valable, et quoi faire. */
    fun arrivals(reason: String, personalKey: Boolean): String =
        tr("Temps réel indisponible", "Real time unavailable") + cause(reason, personalKey) + tr(" Les horaires prévus restent valables.", " Scheduled times still apply.") + advice(reason, personalKey)

    /** Écran « État du trafic ». */
    fun traffic(reason: String, personalKey: Boolean): String =
        tr("Info trafic indisponible", "Traffic info unavailable") + cause(reason, personalKey) +
            tr(" Les horaires prévus restent valables, mais une perturbation récente peut manquer.", " Scheduled times still apply, but a recent disruption may be missing.") + advice(reason, personalKey)

    private fun cause(reason: String, personalKey: Boolean): String = when {
        reason == OFFLINE -> tr(" : pas de connexion Internet.", ": no Internet connection.")
        !personalKey -> tr(" pour le moment.", " at the moment.")
        reason == QUOTA -> tr(" : le quota de ta clé PRIM est atteint.", ": your PRIM key's quota has been reached.")
        reason == KEY -> tr(" : ta clé PRIM est refusée.", ": your PRIM key is refused.")
        else -> tr(" : PRIM ne répond pas.", ": PRIM is not responding.")
    }

    private fun advice(reason: String, personalKey: Boolean): String = when {
        reason == OFFLINE -> ""
        !personalKey -> tr(" Tu peux saisir ta propre clé PRIM (gratuite) dans Réglages → Temps réel.", " You can enter your own PRIM key (free) in Settings → Real time.")
        reason == KEY -> tr(" Vérifie-la dans Réglages → Temps réel.", " Check it in Settings → Real time.")
        else -> ""
    }
}

/**
 * Temps réel d'Île-de-France : prochains passages et info trafic, par le relais CarboGO ou,
 * si l'utilisateur a saisi sa clé, directement chez PRIM. Appels bloquants, à
 * lancer hors du fil principal. Caches : 30 s par zone d'arrêt, 2 min pour
 * l'info trafic (3 min avec la clé personnelle), dernière info trafic gardée
 * sur le téléphone pour l'afficher sans réseau.
 */
class RealtimeClient(
    context: Context,
    private val relayUrl: String = BuildConfig.RELAY_URL,
) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val vault = KeyVault(context)
    private val trafficFile = File(context.filesDir, "trafic.json")
    private val etagFile = File(context.filesDir, "trafic.etag")
    private val stopCache = HashMap<String, Pair<Long, StopLive>>()
    private var traffic: Traffic? = null
    /** Pourquoi la dernière lecture de l'info trafic a échoué (voir [Outage] ; null = réussie). */
    @Volatile var trafficError: String? = null
        private set
    /**
     * Dernière lecture de l'info trafic. Gardée entre deux lancements (date du
     * fichier) : rouvrir l'app ne relit pas le bucket R2 avant le délai.
     */
    private var trafficAt = trafficFile.takeIf { it.exists() }?.lastModified() ?: 0L
    private var etag: String? = runCatching { etagFile.readText().trim().ifEmpty { null } }.getOrNull()

    @Volatile
    private var personal: String? = vault.get()

    val relayConfigured: Boolean get() = relayUrl.isNotEmpty()
    val hasPersonalKey: Boolean get() = !personal.isNullOrEmpty()
    val available: Boolean get() = relayConfigured || hasPersonalKey

    fun setPersonalKey(key: String?) {
        vault.set(key)
        personal = vault.get()
        synchronized(stopCache) { stopCache.clear() }
        trafficAt = 0
    }

    /** Dernière info trafic gardée sur le téléphone. */
    fun cachedTraffic(): Traffic? {
        traffic?.let { return it }
        return runCatching { PrimParse.anyTraffic(JSONObject(trafficFile.readText()), trafficFile.lastModified()) }
            .getOrNull()?.also { traffic = it }
    }

    /** Prochains passages de zones d'arrêt (numéros IDFM). */
    fun arrivals(areas: Collection<String>): Map<String, StopLive> {
        val now = System.currentTimeMillis()
        val out = HashMap<String, StopLive>()
        val todo = ArrayList<String>()
        synchronized(stopCache) {
            for (a in areas.distinct()) {
                val hit = stopCache[a]
                if (hit != null && hit.first > now) out[a] = hit.second else todo += a
            }
        }
        if (todo.isEmpty()) return out
        val key = personal
        val fresh: Map<String, StopLive> = when {
            !key.isNullOrEmpty() -> todo.associateWith { direct(it, key) }
            relayConfigured -> todo.chunked(10).flatMap { relay(it).entries }.associate { it.key to it.value }
            else -> emptyMap()
        }
        synchronized(stopCache) {
            fresh.forEach { (a, live) -> stopCache[a] = (now + if (live.error == null) 30_000 else 10_000) to live }
        }
        return out + fresh
    }

    private fun direct(area: String, key: String): StopLive {
        val ref = URLEncoder.encode("STIF:StopArea:SP:$area:", "UTF-8")
        return when (val r = get("$PRIM/stop-monitoring?MonitoringRef=$ref", mapOf("apikey" to key))) {
            is Http.Ok -> runCatching { StopLive(PrimParse.stopMonitoring(JSONObject(r.body))) }
                .getOrElse { StopLive(emptyList(), Outage.UNREADABLE) }
            is Http.Fail -> StopLive(emptyList(), r.reason)
            is Http.NotModified -> StopLive(emptyList(), Outage.UNREADABLE)
        }
    }

    private fun relay(areas: List<String>): Map<String, StopLive> {
        val r = get("$relayUrl/arrivals?stops=${areas.joinToString(",")}")
        if (r !is Http.Ok) {
            val reason = (r as? Http.Fail)?.reason ?: Outage.UNREADABLE
            return areas.associateWith { StopLive(emptyList(), reason) }
        }
        // Page d'erreur ou portail Wi-Fi à la place du relais : une panne, pas un plantage.
        val stops = runCatching { JSONObject(r.body).optJSONObject("stops") }.getOrNull()
            ?: return areas.associateWith { StopLive(emptyList(), Outage.UNREADABLE) }
        return areas.associateWith { a ->
            val o = stops.optJSONObject(a) ?: return@associateWith StopLive(emptyList(), "absent")
            if (o.has("error")) StopLive(emptyList(), o.optString("error"))
            else StopLive(PrimParse.relayVisits(o.optJSONArray("visits")))
        }
    }

    /**
     * Info trafic, relue au plus toutes les 5 min (lecture automatique) ou
     * toutes les 2 min (bouton « Actualiser »), jamais en arrière-plan (l'app
     * ne l'appelle qu'au premier plan). Le relais la met à jour toutes les
     * 2 min : avec If-None-Match, une info inchangée ne se retélécharge pas.
     * Chaque relecture compte comme une requête du Worker (100 000 par jour dans
     * l'offre gratuite) : moins on relit, plus elle couvre d'utilisateurs.
     */
    fun traffic(force: Boolean = false): Traffic? {
        val now = System.currentTimeMillis()
        val ttl = if (force) MIN_TRAFFIC_MS else AUTO_TRAFFIC_MS
        if (now - trafficAt < ttl) return cachedTraffic()
        trafficAt = now
        val key = personal
        var error: String? = null
        val fresh: Traffic? = when {
            !key.isNullOrEmpty() -> when (val r = get("$PRIM/disruptions_bulk/disruptions/v2", mapOf("apikey" to key))) {
                is Http.Ok -> runCatching { PrimParse.bulkDisruptions(JSONObject(r.body)) }
                    .onFailure { trafficError = Outage.UNREADABLE }.getOrNull()
                is Http.Fail -> null.also { trafficError = r.reason }
                is Http.NotModified -> null
            }
            relayConfigured -> {
                // Lu par le Worker, jamais par un lien R2 public : aucun risque de facturation.
                val headers = etag?.let { mapOf("If-None-Match" to it) }.orEmpty()
                when (val r = get("$relayUrl/traffic", headers)) {
                    is Http.Ok -> runCatching {
                        val t = PrimParse.anyTraffic(JSONObject(r.body), now - r.staleMs)
                        etag = r.etag
                        runCatching { etagFile.writeText(r.etag.orEmpty()) }
                        trafficFile.writeText(r.body)
                        if (r.staleMs > 0) {
                            error = Outage.STALE
                            trafficFile.setLastModified(now - r.staleMs)
                        }
                        t
                    }.onFailure { trafficError = Outage.UNREADABLE }.getOrNull()
                    is Http.NotModified -> {
                        if (r.staleMs > 0) error = Outage.STALE
                        runCatching { trafficFile.setLastModified(now - r.staleMs) }
                        cachedTraffic()?.copy(updatedMs = now - r.staleMs)
                    }
                    is Http.Fail -> null.also {
                        trafficError = r.reason
                    }
                }
            }
            else -> null
        }
        if (fresh != null) {
            traffic = fresh
            trafficError = error
        }
        return fresh ?: cachedTraffic()
    }

    private sealed interface Http {
        /** [staleMs] : âge de la réponse quand il dépasse [Outage.STALE_MS], sinon 0. */
        data class Ok(val body: String, val etag: String?, val staleMs: Long) : Http
        data class NotModified(val staleMs: Long) : Http
        data class Fail(val reason: String) : Http
    }

    private fun get(url: String, headers: Map<String, String> = emptyMap()): Http = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "CarboGO")
            conn.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            when (val code = conn.responseCode) {
                200 -> Http.Ok(conn.inputStream.bufferedReader().use { it.readText() }, conn.getHeaderField("ETag"), staleMs(conn))
                304 -> Http.NotModified(staleMs(conn))
                429 -> Http.Fail(Outage.QUOTA)
                401, 403 -> Http.Fail(Outage.KEY)
                else -> Http.Fail(tr("erreur $code", "error $code"))
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        Http.Fail(if (online()) Outage.UNREACHABLE else Outage.OFFLINE)
    }

    /** Pas d'accès à Internet : aucun réseau ne peut répondre. */
    val offline: Boolean get() = !online()

    private fun online(): Boolean =
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    /** Âge d'après les en-têtes du serveur : l'heure du téléphone peut être fausse. */
    private fun staleMs(conn: HttpURLConnection): Long {
        if (conn.date == 0L || conn.lastModified == 0L) return 0
        return (conn.date - conn.lastModified).takeIf { it > Outage.STALE_MS } ?: 0
    }

    companion object {
        private const val PRIM = "https://prim.iledefrance-mobilites.fr/marketplace"
        /** Lecture automatique de l'info trafic : au plus toutes les 5 min. */
        const val AUTO_TRAFFIC_MS = 5 * 60_000L
        /** Bouton « Actualiser » : au plus toutes les 2 min, le rythme du relais. */
        const val MIN_TRAFFIC_MS = 2 * 60_000L
    }
}
