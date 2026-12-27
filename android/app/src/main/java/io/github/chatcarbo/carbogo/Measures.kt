package io.github.chatcarbo.carbogo

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.TrafficStats
import android.os.Build
import android.os.Debug
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Mesures affichées dans les réglages de l'APK d'essai seulement (BuildConfig.ESSAI) ; rien n'est envoyé. */
data class Measures(
    val phone: String,
    val ramMb: Long,
    /** Part de mémoire de l'app en ce moment (PSS). */
    val nowMb: Long,
    /** De quoi elle est faite, selon Android : (nom, Mo). */
    val parts: List<Pair<String, Long>>,
    /** Plus haut depuis le lancement (VmHWM), fusion des paquets comprise. */
    val peakMb: Long,
    val storageMb: Long,
    val prepareMs: Long?,
    val openMs: Long?,
    /** Octets reçus par l'app depuis son lancement, carte et horaires compris ; null si Android ne les compte pas. */
    val received: Long?,
    /** Part des fichiers temps réel des régions, même interrompus, et leur nombre. */
    val feedBytes: Long,
    val feedFiles: Int,
    val feedFailures: Int,
    /** Dernier plantage ou arrêt forcé par Android, pour savoir pourquoi l'app s'est fermée. */
    val stopped: String?,
) {
    fun text(regions: List<String>): String = listOfNotNull(
        "$phone, $ramMb Mo de mémoire",
        "Horaires : trains" + regions.joinToString("") { ", $it" },
        "Mémoire en ce moment : $nowMb Mo",
        parts.takeIf { it.isNotEmpty() }?.joinToString(", ", "dont ") { (name, mb) -> "$name $mb" },
        "Mémoire au plus haut depuis le lancement : $peakMb Mo",
        "Place des horaires sur le téléphone : $storageMb Mo",
        prepareMs?.let { "Préparation des horaires : ${"%.1f".format(java.util.Locale.FRENCH, it / 1000.0)} s" },
        openMs?.let { "Ouverture des horaires : ${"%.1f".format(java.util.Locale.FRENCH, it / 1000.0)} s" },
        received?.let { "Données reçues depuis le lancement : ${mb(it)} Mo" },
        "dont temps réel des régions : ${mb(feedBytes)} Mo, fichiers : $feedFiles" + if (feedFailures > 0) ", échecs : $feedFailures" else "",
        stopped,
    ).joinToString("\n")

    private fun mb(bytes: Long) = "%.2f".format(java.util.Locale.FRENCH, bytes / 1e6)

    companion object {
        /** Catégories d'Android (« App Summary » de dumpsys meminfo). */
        private val PARTS = listOf(
            "calcul et carte" to "summary.native-heap",
            "graphisme" to "summary.graphics",
            "code" to "summary.code",
            "Java" to "summary.java-heap",
            "autre" to "summary.private-other",
            "système" to "summary.system",
        )

        /** Durées de la dernière préparation et de la dernière ouverture depuis le lancement ([CarboData]). */
        @Volatile var prepareMs: Long? = null

        @Volatile var openMs: Long? = null

        private val feedBytes = AtomicLong()
        private val feedFiles = AtomicInteger()
        private val feedFailures = AtomicInteger()
        private var receivedAtStart: Long? = null

        /** Compte un fichier temps réel demandé à un réseau : [bytes] reçus, tels qu'ils sont passés sur le réseau. */
        fun countFeed(bytes: Long, ok: Boolean) {
            feedBytes.addAndGet(bytes)
            (if (ok) feedFiles else feedFailures).incrementAndGet()
        }

        private fun receivedBytes(): Long? =
            TrafficStats.getUidRxBytes(android.os.Process.myUid()).takeIf { it != TrafficStats.UNSUPPORTED.toLong() }

        /** Au lancement : Android compte depuis le démarrage du téléphone. */
        fun startCounting() {
            if (receivedAtStart == null) receivedAtStart = receivedBytes()
        }

        private fun crashFile(context: Context) = File(context.filesDir, "plantage.txt")

        /** Garde sur le téléphone la trace du dernier plantage, puis laisse Android fermer l'app. */
        fun recordCrashes(context: Context) {
            val before = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, e ->
                runCatching { crashFile(context).writeText("Plantage du ${java.time.LocalDateTime.now().withNano(0)} :\n" + e.stackTraceToString().take(3_000)) }
                before?.uncaughtException(thread, e)
            }
        }

        /** Dernière fermeture anormale selon Android (11 et plus), plantage natif et manque de mémoire compris. */
        private fun lastExit(context: Context): String? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            val why = mapOf(
                ApplicationExitInfo.REASON_CRASH to "plantage",
                ApplicationExitInfo.REASON_CRASH_NATIVE to "plantage natif",
                ApplicationExitInfo.REASON_ANR to "app bloquée",
                ApplicationExitInfo.REASON_LOW_MEMORY to "mémoire du téléphone insuffisante",
                ApplicationExitInfo.REASON_SIGNALED to "arrêtée par le système",
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "trop de ressources utilisées",
            )
            val e = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
                .firstOrNull { it.reason in why } ?: return null
            val at = java.time.Instant.ofEpochMilli(e.timestamp).atZone(LOCAL_ZONE).toLocalDateTime().withNano(0)
            return "Dernière fermeture anormale : $at, ${why[e.reason]} (signal ou code ${e.status}, importance ${e.importance}, ${e.pss / 1000} Mo) ${e.description.orEmpty()}".trim()
        }

        fun read(context: Context): Measures {
            val ram = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            val now = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            val peakKb = runCatching {
                File("/proc/self/status").readLines().first { it.startsWith("VmHWM") }.filter { it.isDigit() }.toLong()
            }.getOrDefault(0L)
            val stored = listOf("data", "packs", "stops").sumOf { d -> File(context.filesDir, d).walk().filter { it.isFile }.sumOf { it.length() } }
            return Measures(
                phone = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                ramMb = ram.totalMem / 1_000_000,
                nowMb = now.totalPss / 1000L,
                parts = PARTS.mapNotNull { (name, key) -> now.getMemoryStat(key)?.toLongOrNull()?.let { name to it / 1000 } },
                peakMb = peakKb / 1000,
                storageMb = stored / 1_000_000,
                prepareMs = prepareMs,
                openMs = openMs,
                received = receivedAtStart?.let { start -> receivedBytes()?.minus(start) },
                feedBytes = feedBytes.get(),
                feedFiles = feedFiles.get(),
                feedFailures = feedFailures.get(),
                stopped = listOfNotNull(lastExit(context), crashFile(context).takeIf { it.exists() }?.readText()).joinToString("\n").ifEmpty { null },
            )
        }
    }
}
