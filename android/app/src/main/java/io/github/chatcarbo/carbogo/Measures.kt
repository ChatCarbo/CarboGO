package io.github.chatcarbo.carbogo

import android.app.ActivityManager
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
) {
    fun text(regions: List<String>): String = listOfNotNull(
        "$phone, $ramMb Mo de mémoire",
        "Horaires : Île-de-France, trains" + regions.joinToString("") { ", $it" },
        "Mémoire en ce moment : $nowMb Mo",
        "Mémoire au plus haut depuis le lancement : $peakMb Mo",
        "Place des horaires sur le téléphone : $storageMb Mo",
        prepareMs?.let { "Préparation des horaires : ${"%.1f".format(java.util.Locale.FRENCH, it / 1000.0)} s" },
        openMs?.let { "Ouverture des horaires : ${"%.1f".format(java.util.Locale.FRENCH, it / 1000.0)} s" },
    ).joinToString("\n")

    companion object {
        /** Durées de la dernière préparation et de la dernière ouverture depuis le lancement ([CarboData]). */
        @Volatile var prepareMs: Long? = null

        @Volatile var openMs: Long? = null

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
            )
        }
    }
}
