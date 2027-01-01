package io.github.chatcarbo.carbogo

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.formatTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Départ ou arrivée d'un rappel : sans numéro de gare, qui change avec les horaires. */
data class ReminderPlace(val label: String, val lat: Double, val lon: Double, val areas: List<String> = emptyList())

/** « Préviens-moi 10 min avant » : un trajet choisi, et de quoi le rouvrir depuis la notification. */
data class Reminder(
    /** Départ et arrivée (ms depuis 1970), puis jour et minute du départ dans l'heure du lieu. */
    val departAt: Long,
    val arriveAt: Long,
    val day: Long,
    val minute: Int,
    /** Minutes avant le départ ; 0 = au moment de partir. */
    val lead: Int,
    /** « Pars à 8:02 » ou « RER C à 8:10 ». */
    val title: String,
    val text: String,
    /** null = « Ma position ». */
    val from: ReminderPlace?,
    val to: ReminderPlace,
) {
    val at: Long get() = departAt - lead * 60_000L

    /** « Austerlitz → Étampes ». */
    val trip: String get() = "${from?.label ?: PlannerViewModel.HERE_LABEL} → ${to.label}"

    /** Le même trajet, quelles que soient l'avance et la langue ; sans [text], dont les noms suivent les horaires installés. */
    val key: String get() = "$departAt|$arriveAt|${from?.label.orEmpty()}|${to.label}"

    fun json(): JSONObject = JSONObject()
        .put("depart", departAt).put("arrive", arriveAt).put("day", day).put("minute", minute).put("lead", lead)
        .put("title", title).put("text", text)
        .put("to", placeJson(to)).apply { from?.let { put("from", placeJson(it)) } }

    companion object {
        /** Avances proposées, en minutes. */
        val LEADS = listOf(0, 5, 10, 15, 30, 60)

        private fun placeJson(p: ReminderPlace) =
            JSONObject().put("label", p.label).put("lat", p.lat).put("lon", p.lon).put("areas", JSONArray(p.areas))

        private fun place(o: JSONObject) = ReminderPlace(
            o.getString("label"), o.getDouble("lat"), o.getDouble("lon"),
            o.optJSONArray("areas")?.let { a -> List(a.length(), a::getString) }.orEmpty(),
        )

        /** null si le texte est illisible. */
        fun parse(o: JSONObject): Reminder? = try {
            Reminder(
                o.getLong("depart"), o.getLong("arrive"), o.getLong("day"), o.getInt("minute"), o.getInt("lead"),
                o.getString("title"), o.getString("text"),
                o.optJSONObject("from")?.let(::place), place(o.getJSONObject("to")),
            )
        } catch (e: JSONException) {
            null
        }

        fun parse(text: String): Reminder? = try {
            parse(JSONObject(text))
        } catch (e: JSONException) {
            null
        }

        /** Le trajet commence-t-il à pied ou à vélo ? Sinon, son heure de départ est celle du premier véhicule. */
        fun startsOutside(plan: PlanInfo): Boolean = plan.legs.firstOrNull()?.kind != LegType.RIDE

        /**
         * Avances encore possibles. Prévenir à l'instant où le train part ne servirait à rien :
         * « au moment de partir » demande un trajet qui commence à pied ou à vélo.
         */
        fun leads(plan: PlanInfo, departAt: Long, now: Long): List<Int> =
            LEADS.filter { departAt - it * 60_000L > now && (it > 0 || startsOutside(plan)) }

        /** Instant du départ : [minutes] depuis minuit du jour [day], au-delà de 1440 le lendemain. */
        fun instant(day: LocalDate, minutes: Int, zone: ZoneId): Long =
            day.plusDays(minutes / 1440L).atTime(minutes % 1440 / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli()

        fun of(
            plan: PlanInfo,
            day: LocalDate,
            zone: ZoneId,
            lead: Int,
            from: ReminderPlace?,
            to: ReminderPlace,
            name: (UInt?) -> String?,
            line: (UInt?) -> String,
        ): Reminder {
            fun clock(m: UInt) = formatTime(m % 1440u)
            val depart = plan.depart.toInt()
            val ride = plan.legs.firstOrNull { it.kind == LegType.RIDE }
            val arrival = tr("Arrivée à ${clock(plan.arrive)}, ${to.label}.", "Arrival at ${clock(plan.arrive)}, ${to.label}.")
            val first = when {
                ride == null -> if (plan.legs.any { it.kind == LegType.BIKE }) tr("À vélo.", "By bike.") else tr("À pied.", "On foot.")
                !startsOutside(plan) -> (name(ride.fromStation) ?: from?.label ?: "?").let { tr("Départ de ${line(ride.line)} à ${clock(ride.depart)}, $it.", "${line(ride.line)} leaves at ${clock(ride.depart)}, $it.") }
                else -> (name(ride.fromStation) ?: "?").let { tr("${line(ride.line)} à ${clock(ride.depart)}, $it.", "${line(ride.line)} at ${clock(ride.depart)}, $it.") }
            }
            return Reminder(
                departAt = instant(day, depart, zone),
                arriveAt = instant(day, plan.arrive.toInt(), zone),
                day = day.toEpochDay() + depart / 1440,
                minute = depart % 1440,
                lead = lead,
                title = if (startsOutside(plan)) tr("Pars à ${clock(plan.depart)}", "Leave at ${clock(plan.depart)}") else tr("${line(ride?.line)} à ${clock(plan.depart)}", "${line(ride?.line)} at ${clock(plan.depart)}"),
                text = "$first $arrival",
                from = from,
                to = to,
            )
        }
    }
}

/**
 * Rappels de départ. Une seule alarme d'Android à la fois, pour le prochain : à son réveil, l'app
 * affiche les rappels échus et programme le suivant. Rien ne passe par un serveur, et rien ne
 * tourne entre-temps.
 */
object Reminders {
    /** Début de la cible d'ouverture ([Notifier.EXTRA_OPEN]), suivi du rappel. */
    const val OPEN = "rappel:"
    private const val CHANNEL = "depart"
    private const val KEY = "list"

    /** Téléphone éteint à l'heure dite : le rappel reste utile jusqu'à 15 min après le départ. */
    private const val LATE_MS = 15 * 60_000L

    private val current = MutableStateFlow<List<Reminder>>(emptyList())
    val list: StateFlow<List<Reminder>> = current

    private fun store(context: Context) = context.getSharedPreferences("carbogo_rappels", Context.MODE_PRIVATE)

    private fun load(context: Context): List<Reminder> = try {
        val a = JSONArray(store(context).getString(KEY, "[]"))
        List(a.length(), a::getJSONObject).mapNotNull(Reminder::parse)
    } catch (e: JSONException) {
        emptyList()
    }

    @Synchronized
    fun set(context: Context, r: Reminder) = save(context, load(context).filter { it.key != r.key } + r)

    @Synchronized
    fun remove(context: Context, key: String) = save(context, load(context).filter { it.key != key })

    private fun save(context: Context, all: List<Reminder>, now: Long = System.currentTimeMillis()) {
        store(context).edit().putString(KEY, JSONArray(all.map { it.json() }).toString()).commit()
        sync(context, now)
    }

    /** Affiche les rappels échus et programme le prochain : à l'alarme, au démarrage du téléphone et à l'ouverture de l'app. */
    @Synchronized
    fun sync(context: Context, now: Long = System.currentTimeMillis()) {
        val all = load(context)
        val (due, rest) = all.partition { it.at <= now }
        if (due.isNotEmpty()) {
            store(context).edit().putString(KEY, JSONArray(rest.map { it.json() }).toString()).commit()
            due.filter { now < it.departAt + LATE_MS }.forEach { notify(context, it, now) }
        }
        current.value = rest.sortedBy { it.at }
        schedule(context, current.value.firstOrNull()?.at)
    }

    /**
     * Android laisse-t-il choisir l'heure exacte ? Toujours avant Android 12 ; refusé d'office depuis
     * Android 14, sauf si l'app est exclue de l'optimisation de batterie.
     */
    fun exact(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true ||
            Battery.ignoring(context)

    /** Réglage « Alarmes et rappels » de CarboGO. */
    fun askExact(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        val i = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName))
        runCatching { context.startActivity(i) }
    }

    private fun schedule(context: Context, at: Long?) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val i = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) return am.cancel(i)
        if (exact(context)) {
            try {
                return am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, i)
            } catch (e: SecurityException) {
                // Autorisation retirée entre-temps : à peu près à l'heure.
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, i)
    }

    private fun notify(context: Context, r: Reminder, now: Long) {
        if (!Notifier.allowed(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        // Recréé à chaque rappel, ce qui est rare : le nom suit la langue, les réglages du téléphone restent.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Rappels de départ", "Departure reminders"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = tr("Quand partir, pour les trajets où tu l'as demandé", "When to leave, for the trips you chose")
                enableVibration(true)
            },
        )
        val id = 2000 + (r.key.hashCode() and 0xFFFF)
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java)
                .putExtra(Notifier.EXTRA_OPEN, OPEN + r.json())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (now > r.departAt) tr("Départ prévu à ${formatTime(r.minute.toUInt())}", "Planned departure at ${formatTime(r.minute.toUInt())}") else r.title)
            .setContentText(r.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.text + tr("\nHeures prévues : touche pour voir les retards.", "\nPlanned times: tap to see delays.")))
            // Compte à rebours tenu par Android : juste même si la notification est lue plus tard.
            .setWhen(r.departAt)
            .setShowWhen(true)
            .setUsesChronometer(now < r.departAt)
            .setChronometerCountDown(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(r.departAt + LATE_MS - now)
            .build()
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) {
            // Permission retirée entre-temps : rien à faire.
        }
    }
}

/** Heure d'un rappel, téléphone redémarré, app mise à jour ou autorisation accordée. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Réveil sans écran ouvert : la langue n'est pas encore lue.
        Lang.apply(context)
        Reminders.sync(context)
    }
}
