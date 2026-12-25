package io.github.chatcarbo.carbogo

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Notifications locales : succès débloqués, avec l'unité ludique seulement. Rien ne passe
 * par un serveur.
 */
object Notifier {
    private const val CHANNEL = "bilan"
    const val EXTRA_OPEN = "open"
    const val OPEN_ACHIEVEMENTS = "achievements"

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Succès", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Succès débloqués"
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
}
