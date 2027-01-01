package io.github.chatcarbo.carbogo

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.DetailHeader
import io.github.chatcarbo.carbogo.ui.DetailSheet
import io.github.chatcarbo.carbogo.ui.ReminderRow
import io.github.chatcarbo.carbogo.ui.leadLabel
import io.github.chatcarbo.carbogo.ui.reminderTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Rappel de départ : quand il sonne, ce qu'il dit, et ce qui le garde (V2.5). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class RappelsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val notes get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
    private val day = LocalDate.of(2027, 1, 4)
    private val home = ReminderPlace("1 rue de la Paix", 48.87, 2.33)
    private val etampes = ReminderPlace("Étampes", 48.44, 2.16, listOf("zone-1"))

    private fun leg(kind: LegType, depart: Int, arrive: Int) = LegInfo(
        kind, if (kind == LegType.RIDE) 1u else null, 10u, 11u, null, depart.toUInt(), arrive.toUInt(), 1u,
        emptyList(), listOf(10u, 11u), listOf(depart.toUInt(), arrive.toUInt()), 0u, 0u,
    )

    private fun plan(vararg legs: LegInfo) = PlanInfo(legs.first().depart, legs.last().arrive, 0u, legs.toList(), 0u, 0u, 0u)
    private val walkThenRide = plan(leg(LegType.WALK, 482, 488), leg(LegType.RIDE, 490, 525))
    private val rideOnly = plan(leg(LegType.RIDE, 490, 525))

    private fun reminder(p: PlanInfo = walkThenRide, lead: Int = 10, zone: ZoneId = PARIS, on: LocalDate = day) =
        Reminder.of(p, on, zone, lead, home, etampes, { "Austerlitz" }) { "RER C" }

    private fun at(text: String, zone: ZoneId = PARIS) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun capture(name: String, dialog: Boolean = false) {
        System.getProperty("carbogo.captures")?.let { dir ->
            (if (dialog) rule.onNode(isDialog()) else rule.onRoot()).captureRoboImage(File(dir, "$name.png").path)
        }
    }

    @Test
    fun `le rappel dit quand partir, ou quand part le premier vehicule`() {
        reminder().let {
            assertEquals("Pars à 8:02" to "RER C à 8:10, Austerlitz. Arrivée à 8:45, Étampes.", it.title to it.text)
            assertEquals(at("2027-01-04T07:52"), it.at)
            assertEquals("1 rue de la Paix → Étampes", it.trip)
        }
        assertEquals("RER C à 8:10" to "Départ de RER C à 8:10, Austerlitz. Arrivée à 8:45, Étampes.", reminder(rideOnly).let { it.title to it.text })
        assertEquals("À pied. Arrivée à 8:08, Étampes.", reminder(plan(leg(LegType.WALK, 482, 488))).text)
    }

    @After
    fun `retour au francais`() {
        Prefs(app).lang = LangChoice.FR
        Lang.apply(app)
    }

    @Test
    fun `en anglais, le meme rappel`() {
        val key = reminder().key
        Prefs(app).lang = LangChoice.EN
        // Téléphone réveillé par l'alarme : l'app n'a pas encore lu la langue.
        ReminderReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals("Leave at 8:02" to "RER C at 8:10, Austerlitz. Arrival at 8:45, Étampes.", reminder().let { it.title to it.text })
        assertEquals("RER C leaves at 8:10, Austerlitz. Arrival at 8:45, Étampes.", reminder(rideOnly).text)
        assertEquals("tomorrow at 7:52", reminderTime(reminder(), day.minusDays(1)))
        assertEquals("on 4 Jan at 7:52", reminderTime(reminder(), day.minusDays(3)))
        val here = Reminder.of(walkThenRide, day, PARIS, 10, null, etampes, { "Austerlitz" }) { "RER C" }
        assertEquals("My location → Étampes", here.trip)
        // Demandé en français, il reste le rappel du même trajet.
        assertEquals(key, reminder().key)
    }

    @Test
    fun `apres minuit, a l'heure d'ete et outre-mer`() {
        val night = reminder(plan(leg(LegType.WALK, 1445, 1450), leg(LegType.RIDE, 1452, 1470)))
        assertEquals(at("2027-01-05T00:05"), night.departAt)
        assertEquals("Pars à 0:05", night.title)
        assertEquals("à 23:55", reminderTime(night, day))
        assertEquals(at("2027-03-28T08:02"), reminder(on = LocalDate.of(2027, 3, 28)).departAt)
        val reunion = ZoneId.of("Indian/Reunion")
        assertEquals(at("2027-01-04T08:02", reunion), reminder(zone = reunion).departAt)
    }

    @Test
    fun `seulement les avances encore possibles`() {
        val depart = at("2027-01-04T08:02")
        assertEquals(listOf(0, 5, 10), Reminder.leads(walkThenRide, depart, depart - 12 * 60_000L))
        // À la gare, prévenir quand le train part ne sert à rien.
        assertEquals(listOf(5, 10), Reminder.leads(rideOnly, depart, depart - 12 * 60_000L))
        assertEquals(emptyList<Int>(), Reminder.leads(walkThenRide, depart, depart))
        assertEquals(listOf("Au moment de partir", "5 min avant", "1 h avant"), listOf(0, 5, 60).map(::leadLabel))
        assertEquals("demain à 7:52", reminderTime(reminder(), day.minusDays(1)))
        assertEquals("le 04/01 à 7:52", reminderTime(reminder(), day.minusDays(3)))
    }

    @Test
    fun `relu tel quel, illisible ignore`() {
        assertEquals(reminder(), Reminder.parse(reminder().json().toString()))
        // Les noms des gares arrivent avec les horaires : le rappel reste celui du même trajet.
        val unnamed = Reminder.of(walkThenRide, day, PARIS, 5, home, etampes, { null }) { "Ligne" }
        assertEquals(reminder().key, unnamed.key)
        assertNull(Reminder.parse("{}"))
        assertNull(Reminder.parse("n'importe quoi"))
    }

    @Test
    fun `une alarme pour le prochain, puis la notification et la suivante`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val soon = reminder()
        val later = reminder(on = day.plusDays(1))
        Reminders.set(app, later)
        Reminders.set(app, soon)
        assertEquals(listOf(soon, later), Reminders.list.value)
        assertEquals(soon.at, alarms.scheduledAlarms.single().triggerAtTime)

        Reminders.sync(app, soon.at)
        val n = notes.single()
        assertEquals("Pars à 8:02", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(soon.departAt, n.`when`)
        assertTrue(n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(later.at, alarms.scheduledAlarms.single().triggerAtTime)
        val open = shadowOf(n.contentIntent).savedIntent.getStringExtra(Notifier.EXTRA_OPEN).orEmpty()
        assertEquals(soon, Reminder.parse(open.removePrefix(Reminders.OPEN)))

        // Une autre avance remplace la première ; le retirer efface l'alarme.
        Reminders.set(app, later.copy(lead = 30))
        assertEquals(30, Reminders.list.value.single().lead)
        Reminders.remove(app, later.key)
        assertEquals(emptyList<Any>(), alarms.scheduledAlarms)
    }

    @Test
    fun `telephone rallume, le rappel n'est dit que s'il sert encore`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val r = reminder()
        Reminders.set(app, r)
        Reminders.sync(app, r.departAt + 5 * 60_000L)
        assertEquals("Départ prévu à 8:02", notes.single().extras.getString(Notification.EXTRA_TITLE))
        Reminders.set(app, r)
        Reminders.sync(app, r.departAt + 60 * 60_000L)
        assertEquals(1, notes.size)
        assertEquals(emptyList<Reminder>(), Reminders.list.value)
    }

    @Test
    fun `le redemarrage reprogramme l'alarme`() {
        val r = reminder()
        Reminders.set(app, r)
        app.getSystemService(AlarmManager::class.java).cancelAll()
        ReminderReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(r.at, alarms.scheduledAlarms.single().triggerAtTime)
    }

    /** Fenêtre laissée à Android : 0 = à l'heure exacte, -1 = à son choix. */
    @Test
    fun `heure exacte seulement si Android l'accorde`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        Reminders.set(app, reminder())
        assertEquals(-1L, alarms.scheduledAlarms.single().windowLengthMs)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ReminderReceiver().onReceive(app, Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
        assertEquals(0L, alarms.scheduledAlarms.single().windowLengthMs)
    }

    @Test
    fun `la cloche regle et retire le rappel`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val vm = PlannerViewModel(app)
        val ctx = PlannerViewModel::class.java.getDeclaredField("ctx").apply { isAccessible = true }.get(vm) as PlannerContext
        ctx.state.value = ctx.state.value.copy(
            screen = Screen.DETAIL, plans = listOf(walkThenRide), selected = 0, dayOffset = 1,
            from = Endpoint.Here, to = Endpoint.Place(Address("Étampes", "", 48.44, 2.16)),
        )
        rule.setContent {
            val s by vm.state.collectAsState()
            CarboGoTheme {
                Column(Modifier.fillMaxSize()) {
                    s.reminders.forEach { ReminderRow(it, vm) }
                    DetailHeader(s, vm)
                    DetailSheet(s, vm) {}
                }
            }
        }
        rule.onNodeWithContentDescription("Me prévenir avant le départ").performClick()
        rule.onNodeWithText("10 min avant").performClick()
        rule.waitForIdle()
        capture("10-rappel-choix", dialog = true)
        rule.onNodeWithText("Rappel demain à 7:52, mais Android peut le retarder, parfois d'une heure.").assertExists()
        rule.onNodeWithText("Fermer").performClick()
        assertEquals("Ma position → Étampes", vm.state.value.reminders.single().trip)
        rule.onNodeWithContentDescription("Rappel demain à 7:52, modifier").performClick()
        rule.onNodeWithText("Retirer le rappel").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<Reminder>(), vm.state.value.reminders)
    }
}
