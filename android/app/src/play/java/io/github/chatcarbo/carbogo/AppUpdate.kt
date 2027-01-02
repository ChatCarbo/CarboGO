package io.github.chatcarbo.carbogo

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability

/** Refusée, la mise à jour est proposée de nouveau à la première ouverture après ce délai. */
private const val AGAIN_MS = 20 * 3_600_000L

/**
 * Version Google Play : son écran de mise à jour, en plein écran, si une version plus récente est
 * proposée à ce compte. Le voyageur peut le refermer : sans réseau ou en route, l'app doit servir.
 */
@Composable
fun AppUpdatePrompt(ready: Boolean) {
    val activity = LocalActivity.current ?: return
    val prefs = remember { activity.getSharedPreferences("maj", Context.MODE_PRIVATE) }
    val manager = remember { AppUpdateManagerFactory.create(activity.applicationContext) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {}
    LifecycleResumeEffect(ready) {
        var active = ready
        if (ready) {
            manager.appUpdateInfo.addOnSuccessListener { info ->
                val now = System.currentTimeMillis()
                // Commencée, puis l'app a été quittée : Google demande de la reprendre.
                val started = info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                val offered = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                    info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) && now - prefs.getLong("asked_at", 0L) > AGAIN_MS
                if (active && (started || offered)) {
                    prefs.edit().putLong("asked_at", now).apply()
                    manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build())
                }
            }
        }
        onPauseOrDispose { active = false }
    }
}
