package io.github.chatcarbo.carbogo

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Notifications locales : bilan du soir et succès débloqués. Rien ne passe
 * par un serveur ; l'alarme du soir n'est posée que le jour où un trajet a
 * été suivi jusqu'au bout.
 */
object Notifier {
    private const val CHANNEL = "bilan"
    const val EXTRA_OPEN = "open"
    const val OPEN_PETS = "pets"
    const val OPEN_ACHIEVEMENTS = "achievements"

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Bilan CO₂ et succès", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Bilan du soir et succès débloqués"
                },
            )
        }
    }

    private fun openApp(context: Context, target: String, code: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            code,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN, target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun post(context: Context, id: Int, title: String, text: String, target: String) {
        if (!allowed(context)) return
        channel(context)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context, target, id))
            .setAutoCancel(true)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(id, n)
        } catch (e: SecurityException) {
            // Permission retirée entre-temps : rien à faire.
        }
    }

    fun achievement(context: Context, a: Achievement) =
        post(context, 100 + a.ordinal, "Succès débloqué : ${a.title}", a.condition, OPEN_ACHIEVEMENTS)

    /** Pose l'alarme du bilan pour ce soir, si l'heure n'est pas passée. */
    fun scheduleEvening(context: Context) {
        val prefs = Prefs(context)
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, EveningReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (!prefs.evening) {
            am.cancel(pi)
            return
        }
        val at = LocalDateTime.of(LocalDate.now(LOCAL_ZONE), LocalTime.of(prefs.eveningHour, 0))
        if (!at.isAfter(LocalDateTime.now(LOCAL_ZONE))) return
        // Alarme inexacte : quelques minutes de retard ne gênent pas, et aucune permission n'est requise.
        am.set(AlarmManager.RTC, at.atZone(LOCAL_ZONE).toInstant().toEpochMilli(), pi)
    }

    /** Texte du bilan du soir, en kg ou en litres de prout selon le réglage. */
    fun eveningText(context: Context): String? {
        val day = Co2Ledger(context).day(LocalDate.now(LOCAL_ZONE))
        if (day.trips.isEmpty()) return null
        return if (Prefs(context).cowUnit) {
            "Aujourd'hui : ${formatPets(day.savedG)} évités. En voiture, la vache en aurait lâché ${formatLitres(day.carG)}."
        } else {
            "Aujourd'hui : ${formatCo2(day.savedG)} de CO₂ évités. En voiture, tu aurais émis ${formatCo2(day.carG)}."
        }
    }

    fun evening(context: Context) {
        val text = eveningText(context) ?: return
        post(context, 1, "Compteur de prout du jour", text, OPEN_PETS)
    }
}

class EveningReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs(context).evening) Notifier.evening(context)
    }
}
