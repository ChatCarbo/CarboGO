package io.github.chatcarbo.carbogo

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Optimisation de batterie : certains téléphones coupent le guidage quand
 * l'écran est éteint (téléphone dans la poche), malgré le service au premier
 * plan. Exclure CarboGO garde les alertes « Descends à la prochaine » à l'heure.
 */
object Battery {
    fun ignoring(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Demande d'exclusion (fenêtre du système), sinon la liste des applications. */
    @SuppressLint("BatteryLife")
    fun request(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        // Google Play réserve la demande directe à d'autres usages (src/play/AndroidManifest.xml).
        if (BuildConfig.PLAY) {
            runCatching { context.startActivity(list) }
            return
        }
        runCatching { context.startActivity(direct) }.onFailure { runCatching { context.startActivity(list) } }
    }
}
