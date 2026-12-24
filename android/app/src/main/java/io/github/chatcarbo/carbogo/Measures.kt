package io.github.chatcarbo.carbogo

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import java.io.File

/** Mesures affichées dans les réglages de l'APK d'essai seulement (BuildConfig.ESSAI) ; rien n'est envoyé. */
data class Measures(
    val phone: String,
    val ramMb: Long,
    /** Part de mémoire de l'app en ce moment (PSS). */
    val nowMb: Long,
    /** Plus haut depuis le lancement (VmHWM), fusion des paquets comprise. */
    val peakMb: Long,
    val storageMb: Long,
    val prepareMs: Long?,
    val openMs: Long?,
    /** Dernier plantage ou arrêt forcé par Android, pour savoir pourquoi l'app s'est fermée. */
    val stopped: String?,
) {
    fun text(regions: List<String>): String = listOfNotNull(
        "$phone, $ramMb Mo de mémoire",
        "Horaires : Île-de-France, trains" + regions.joinToString("") { ", $it" },
        "Mémoire en ce moment : $nowMb Mo",
        "Mémoire au plus haut depuis le lancement : $peakMb Mo",
        "Place des horaires sur le téléphone : $storageMb Mo",
        prepareMs?.let { "Préparation des horaires : ${"%.1f".format(java.util.Locale.FRENCH, it / 1000.0)} s" },
        openMs?.let { "Ouverture des horaires : ${"%.1f".format(java.util.Locale.FRENCH, it / 1000.0)} s" },
        stopped,
    ).joinToString("\n")

    companion object {
        /** Durées de la dernière préparation et de la dernière ouverture depuis le lancement ([CarboData]). */
        @Volatile var prepareMs: Long? = null

        @Volatile var openMs: Long? = null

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
            val at = java.time.Instant.ofEpochMilli(e.timestamp).atZone(PARIS).toLocalDateTime().withNano(0)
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
                peakMb = peakKb / 1000,
                storageMb = stored / 1_000_000,
                prepareMs = prepareMs,
                openMs = openMs,
                stopped = listOfNotNull(lastExit(context), crashFile(context).takeIf { it.exists() }?.readText()).joinToString("\n").ifEmpty { null },
            )
        }
    }
}
