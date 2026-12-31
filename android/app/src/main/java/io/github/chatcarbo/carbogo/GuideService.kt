package io.github.chatcarbo.carbogo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Service au premier plan pendant « Y aller » : il garde le guidage vivant
 * écran éteint ou app en arrière-plan (position et minuterie), avec une
 * notification permanente qui donne la consigne en cours. Démarré seulement
 * depuis l'app ouverte, arrêté à l'arrivée ou par « Arrêter ». Le guidage
 * se calcule sur le téléphone ; seul un nouveau chemin à pied demande à l'IGN (WalkRouter).
 */
class GuideService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Lang.apply(this)
        val n = GuideNotes.ongoing(
            this,
            intent?.getStringExtra(EXTRA_TITLE) ?: tr("Trajet en cours", "Trip in progress"),
            intent?.getStringExtra(EXTRA_TEXT).orEmpty(),
        )
        // Toujours se déclarer d'abord : un service lancé par startForegroundService() et arrêté
        // avant startForeground() fait fermer l'app par Android (retour du 19/12 : « Y aller »
        // à 80 m de la station, arrivée constatée aussitôt, suivi arrêté dans la foulée).
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            ServiceCompat.startForeground(this, GuideNotes.ONGOING_ID, n, type)
        } catch (e: Exception) {
            // Démarrage refusé (permission de position retirée…) : le guidage reste dans l'app ouverte.
            pending = false
            stopSelf()
            return START_NOT_STICKY
        }
        pending = false
        // Arrêt demandé avant que le service ait pu se déclarer : il s'arrête maintenant, proprement.
        if (stopRequested) {
            stopRequested = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (wake == null) {
            // Processeur éveillé pendant le trajet (3 h au plus), pour que les alertes partent à l'heure écran éteint.
            wake = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "carbogo:guidage")
                ?.apply { acquire(3 * 3_600_000L) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"

        /** Démarrage demandé, service pas encore déclaré (startForeground pas encore appelé). */
        @Volatile private var pending = false
        /** Arrêt demandé pendant ce temps : le service s'arrêtera dès qu'il se sera déclaré. */
        @Volatile private var stopRequested = false

        fun start(context: Context, title: String, text: String) {
            val i = Intent(context, GuideService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text)
            stopRequested = false
            pending = runCatching { ContextCompat.startForegroundService(context, i) }.isSuccess
        }

        fun stop(context: Context) {
            if (pending) {
                // Ne jamais arrêter de l'extérieur un service qui ne s'est pas encore déclaré.
                stopRequested = true
            } else {
                runCatching { context.stopService(Intent(context, GuideService::class.java)) }
            }
            context.getSystemService(NotificationManager::class.java)?.cancel(GuideNotes.ONGOING_ID)
        }
    }
}

/** « Arrêter » dans la notification permanente. */
class StopGuideReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        GuideNotes.stopRequests.value += 1
        GuideService.stop(context)
    }
}

/** Notifications du guidage : consigne permanente (silencieuse) et alertes (qui sonnent). */
object GuideNotes {
    const val ONGOING_ID = 50
    private const val CH_ONGOING = "guidage"
    private const val CH_ALERT = "guidage-alertes"

    /** Incrémenté par « Arrêter » dans la notification : le ViewModel arrête alors le suivi. */
    val stopRequests = MutableStateFlow(0)

    /** Langue des canaux de notification (vrai = anglais) ; null avant le premier passage. */
    private var named: Boolean? = null

    private fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        // Un canal déjà créé garde ses réglages ; seuls son nom et sa description suivent la langue.
        val renamed = named != Lang.en
        named = Lang.en
        if (renamed || nm.getNotificationChannel(CH_ONGOING) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_ONGOING, tr("Guidage en cours", "Guidance in progress"), NotificationManager.IMPORTANCE_LOW).apply {
                    description = tr("Étape en cours pendant « Y aller »", "Current step while “Go” is on")
                    setShowBadge(false)
                },
            )
        }
        if (renamed || nm.getNotificationChannel(CH_ALERT) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERT, tr("Alertes du trajet", "Trip alerts"), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = tr("Départ imminent, « Descends à la prochaine », correspondances", "Departure soon, “Get off at the next stop”, changes")
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 300, 150, 300)
                },
            )
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        50,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun ongoing(context: Context, title: String, text: String): Notification {
        channels(context)
        val stop = PendingIntent.getBroadcast(
            context,
            51,
            Intent(context, StopGuideReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CH_ONGOING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .addAction(0, tr("Arrêter", "Stop"), stop)
            .build()
    }

    fun update(context: Context, title: String, text: String) {
        if (!Notifier.allowed(context)) return
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(ONGOING_ID, ongoing(context, title, text))
        } catch (e: SecurityException) {
            // Permission retirée entre-temps.
        }
    }

    fun alert(context: Context, a: GuideAlert) {
        if (!Notifier.allowed(context)) return
        channels(context)
        val n = NotificationCompat.Builder(context, CH_ALERT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(a.title)
            .setContentText(a.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(a.text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60_000L)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(1000 + (a.key.hashCode() and 0xFF), n)
        } catch (e: SecurityException) {
            // Permission retirée entre-temps.
        }
    }
}
