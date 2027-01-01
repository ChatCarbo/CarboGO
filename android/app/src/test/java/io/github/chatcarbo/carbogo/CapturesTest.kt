package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Captures d'écran du README, sans émulateur : l'app tourne sous Robolectric avec
 * le vrai cœur Rust (compilé pour l'ordinateur) et le paquet horaires de out/.
 * La carte MapLibre ne peut pas s'afficher ici : sa zone reste transparente, et
 * docs/captures/carte.mjs y peint ensuite la carte hors ligne et le trajet.
 *
 *   cd android && ./gradlew testDebugUnitTest -x cargoNdk -Pcarbogo.captures --tests '*CapturesTest*'
 *
 * Avec -Pcarbogo.lang=en, les écrans sont en anglais, réglages compris.
 *
 * Sans -Pcarbogo.captures, le test est ignoré (CI).
 */
// SDK 34 : Robolectric demande Java 21 pour les SDK 35 et plus, la CI est en Java 17.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class CapturesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val out: File? = System.getProperty("carbogo.captures")?.let(::File)

    private var vmRef: PlannerViewModel? = null

    private fun waitFor(what: String, timeoutMs: Long = 120_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) {
                val st = vmRef?.state?.value
                throw AssertionError("délai dépassé : $what ; loading=${st?.loading} error=${st?.error} searching=${st?.searching} suggestions=${st?.suggestions?.take(5)?.map { it.name }}")
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        rule.waitForIdle()
    }

    private fun shot(name: String, vm: PlannerViewModel) {
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()
        // Deux captures, sur fond noir puis blanc : carte.mjs en déduit la
        // transparence de la zone de carte (et des ombres du panneau).
        for ((suffix, color) in listOf("noir" to android.graphics.Color.BLACK, "blanc" to android.graphics.Color.WHITE)) {
            rule.activity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(color))
            rule.waitForIdle()
            rule.onRoot().captureRoboImage(File(out, "$name.$suffix.png").path)
        }
        // Trajet affiché sur la carte, pour docs/captures/carte.mjs.
        val rides = vm.state.value.selectedPlan?.legs.orEmpty().mapNotNull(::rideKey)
        if (vm.state.value.screen == Screen.RESULTS || vm.state.value.screen == Screen.DETAIL) waitFor("tracés") { rides.all { it in vm.state.value.rideShapes } }
        val s = vm.state.value
        val plan = when (s.screen) {
            Screen.RESULTS, Screen.DETAIL -> s.mapPlan
            else -> null
        }
        val legs = JSONArray()
        plan?.legs?.filter { it.path.size >= 2 }?.forEach { leg ->
            val line = leg.line?.let { s.lines[it] }
            legs.put(
                JSONObject()
                    .put("ride", leg.kind == io.github.chatcarbo.carbogo.core.LegType.RIDE)
                    .put("walk", leg.kind == io.github.chatcarbo.carbogo.core.LegType.WALK)
                    .put("color", line?.let { "#%06X".format(it.color.toInt() and 0xFFFFFF) } ?: "#1F6B35")
                    .put("path", JSONArray(leg.path.map { JSONArray(listOf(it.lon, it.lat)) })),
            )
        }
        val fraction = when (s.screen) {
            Screen.HOME -> 0.4
            Screen.RESULTS -> if (s.resultsExpanded) 0.94 else 0.66
            Screen.DETAIL -> 0.64
            Screen.SETTINGS -> 0.86
            Screen.PICK -> 0.5
            else -> 1.0
        }
        val info = JSONObject().put("legs", legs).put("sheet", fraction)
        if (s.screen == Screen.HOME) s.location?.let { info.put("here", JSONArray(listOf(it.lon, it.lat))) }
        File(out, "$name.json").writeText(info.toString())
    }

    private fun find(vm: PlannerViewModel, name: String, field: Field = Field.TO): StationInfo {
        // Champ vidé d'abord : « Ma position » s'y trouve peut-être déjà.
        vm.edit(field, "")
        vm.edit(field, name)
        var found: StationInfo? = null
        waitFor("recherche $name", 20_000) {
            found = vm.state.value.suggestions.firstOrNull { name in it.name }
            found != null
        }
        return found!!
    }

    /** Historique d'exemple pour les écrans CO₂ et Succès (aucune donnée réelle). */
    private fun seedLedger(app: Application) {
        // Choix déjà fait : la fenêtre du premier lancement ne couvre pas les captures.
        Prefs(app).offlineMap = false
        val ledger = Co2Ledger(app)
        val today = LocalDate.now(PARIS)
        val rnd = java.util.Random(7)
        for (back in 200 downTo 1) {
            val day = today.minusDays(back.toLong())
            if (day.dayOfWeek == DayOfWeek.SUNDAY || rnd.nextInt(10) < 3) continue
            val saved = 600 + rnd.nextInt(1600)
            ledger.add(
                TripRecord(
                    day = day.toEpochDay(), minute = 8 * 60 + 40, savedG = saved,
                    carG = saved + 150, tripG = 150, eco = rnd.nextBoolean(),
                    active = rnd.nextInt(8) == 0, worst = false,
                    label = "Gare de Lyon → La Défense", lines = listOf("A"),
                ),
            )
        }
    }

    @Test
    fun captures() {
        assumeTrue("captures désactivées (-Pcarbogo.captures)", out != null)
        out!!.mkdirs()
        val app = ApplicationProvider.getApplicationContext<Application>()
        seedLedger(app)
        val t0 = System.currentTimeMillis()
        try {
            Prefs(app).regions = setOf(CarboData.IDFM)
            CarboData.open(app)?.close()
            println("CAPTURES open ok en ${System.currentTimeMillis() - t0} ms")
        } catch (e: Throwable) {
            throw AssertionError("ouverture des horaires", e)
        }
        val lang = LangChoice.entries.firstOrNull { it.code == System.getProperty("carbogo.lang") }
        lang?.let { Prefs(app).lang = it }
        val vm = PlannerViewModel(app)
        vmRef = vm
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                CarboGoTheme { CarboApp(vm) }
            }
        }
        waitFor("chargement des horaires") { !vm.state.value.loading }
        check(!vm.state.value.noData) { "paquet horaires absent de out/" }

        val home = find(vm, "Gare de Lyon")
        val work = find(vm, "La Défense")
        vm.addPlace("Maison", home.idx)
        vm.addPlace("Travail", work.idx)
        vm.clearAll()
        vm.back()
        waitFor("accueil") { vm.state.value.screen == Screen.HOME }
        // Place de la Nation : « Autour de toi » et le guidage ont besoin d'une position.
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.POST_NOTIFICATIONS)
        val lm = org.robolectric.Shadows.shadowOf(app.getSystemService(android.location.LocationManager::class.java))
        lm.setProviderEnabled(android.location.LocationManager.GPS_PROVIDER, true)
        vm.onLocationPermission(true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        lm.simulateLocation(
            android.location.Location(android.location.LocationManager.GPS_PROVIDER).apply {
                latitude = 48.8483; longitude = 2.3959; accuracy = 8f
                time = System.currentTimeMillis(); elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            },
        )
        waitFor("autour de toi") { vm.state.value.nearby.isNotEmpty() }
        shot("01-accueil", vm)

        // Lundi prochain, 8 h 40 : un jour de semaine ordinaire.
        val today = LocalDate.now(PARIS)
        var offset = 1
        while (today.plusDays(offset.toLong()).dayOfWeek != DayOfWeek.MONDAY) offset++
        val from = System.getProperty("carbogo.from") ?: "Nation"
        val to = System.getProperty("carbogo.to") ?: "Trocadéro"
        vm.startSearch(Field.FROM)
        val a = find(vm, from, Field.FROM)
        vm.choose(a)
        val b = find(vm, to)
        vm.choose(b)
        waitFor("trajets") { !vm.state.value.searching }
        vm.reopenSearch()
        shot("10-recherche", vm)
        vm.setWhen(offset, 8 * 60 + 40)
        waitFor("itinéraires", 300_000) { !vm.state.value.searching && vm.state.value.plans.isNotEmpty() }
        waitFor("Écolo", 300_000) { vm.state.value.soberPlans.isNotEmpty() || true }
        Thread.sleep(2000)
        rule.waitForIdle()
        val s = vm.state.value
        val tabs = vm.tabs()
        println("CAPTURES ${a.name} -> ${b.name} plans=${s.plans.size} rapide=${tabs.rapide.size} confort=${tabs.confort.size} sober=${s.soberPlans.size}")
        (tabs.confort.flatten().map { it.value } + s.plans).forEach { p -> println("  ${p.depart}-${p.arrive} tr=${p.transfers} co2=${p.co2G} lignes=${p.legs.mapNotNull { l -> l.line?.let { s.lines[it]?.shortName } }}") }
        vm.chooseSort(SortMode.RAPIDE)
        shot("02-rapide", vm)
        if (tabs.confort.isNotEmpty()) {
            vm.chooseSort(SortMode.CONFORT)
            shot("03-confort", vm)
        }
        vm.chooseSort(SortMode.ECOLO)
        shot("04-ecolo", vm)
        vm.chooseSort(SortMode.RAPIDE)
        vm.select(tabs.rapide.first().first().index)
        waitFor("détail") { vm.state.value.screen == Screen.DETAIL }
        shot("05-detail", vm)
        rule.onAllNodes(androidx.compose.ui.test.hasText(tr("arrêts ·", "stops ·"), substring = true))[0].performClick()
        rule.waitForIdle()
        Thread.sleep(1000)
        shot("05-detail-etape", vm)
        vm.startFollowing()
        waitFor("guidage") { vm.state.value.guide != null }
        shot("09-y-aller", vm)
        vm.stopFollowing()
        vm.back()

        // Départ maintenant, avec un relais injoignable (-Pcarbogo.relayUrl=http://127.0.0.1:9).
        if (BuildConfig.RELAY_URL.isNotEmpty()) {
            vm.setWhen(0, minuteOfDay())
            waitFor("temps réel indisponible") { !vm.state.value.searching && vm.state.value.liveError != null }
            shot("08-panne", vm)
        }

        vm.openCo2()
        shot("06-co2", vm)
        vm.openAchievements()
        shot("07-succes", vm)
        if (lang != null) {
            vm.open(Screen.PREFS)
            shot("11-reglages", vm)
        }
    }
}
