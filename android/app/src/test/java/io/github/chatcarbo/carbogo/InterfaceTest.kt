package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.ExitInfo
import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.DetailHeader
import io.github.chatcarbo.carbogo.ui.DetailSheet
import io.github.chatcarbo.carbogo.ui.GuideBanner
import io.github.chatcarbo.carbogo.ui.WhenForm
import io.github.chatcarbo.carbogo.ui.liveSummary
import io.github.chatcarbo.carbogo.ui.mapSummary
import io.github.chatcarbo.carbogo.ui.PrefsScreen
import io.github.chatcarbo.carbogo.ui.ResultsSheet
import io.github.chatcarbo.carbogo.ui.MapChoice
import io.github.chatcarbo.carbogo.ui.tripNotices
import io.github.chatcarbo.carbogo.ui.whenLabel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Interface simplifiée de la V2 : une ligne par trajet, un seul avertissement, étapes repliées (26/12). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class InterfaceTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val metro = LineInfo(1u, "l1", "6", "6", 0u, 0x83DC73u, 0u, false, "", false)
    private val tgv = LineInfo(2u, "l2", "TGV INOUI", "Paris - Metz", MODE_TGV, 0u, 0xFFFFFFu, false, "", true)
    private val lines = listOf(metro, tgv).associateBy { it.idx }

    private fun ride(line: UInt, depart: Int, arrive: Int, crowd: Int = 0) = LegInfo(
        LegType.RIDE, line, 10u, 11u, null, depart.toUInt(), arrive.toUInt(), 3u,
        emptyList(), listOf(10u, 12u, 13u, 11u), listOf(depart, depart + 2, depart + 4, arrive).map { it.toUInt() }, 0u, 0u,
    ).copy(crowdPeak = crowd.toUByte())

    private fun plan(vararg legs: LegInfo, transfers: UInt = 0u) =
        PlanInfo(legs.first().depart, legs.last().arrive, transfers, legs.toList(), 40u, 1000u, 960u)

    private val simple = plan(ride(1u, 521, 546))

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `l'interruption passe avant les autres avertissements`() {
        val busy = plan(ride(1u, 521, 546, crowd = 4))
        val s = PlannerState(lines = lines, plans = listOf(busy))
        assertEquals(listOf("Trajet très chargé"), tripNotices(busy, s, { null }).map { it.text })
        val cut = s.copy(lineAlerts = mapOf(1u to Severity.BLOCKING))
        assertEquals("Métro 6 : trafic interrompu", tripNotices(busy, cut, { null }).first().text)
        assertEquals(emptyList<String>(), tripNotices(simple, s.copy(plans = listOf(simple)), { null }).map { it.text })
    }

    @Test
    fun `la reservation est dite quand un trajet la demande, son absence aussi`() {
        val train = plan(ride(2u, 480, 565))
        val s = PlannerState(lines = lines, plans = listOf(train, simple))
        assertEquals("Réservation obligatoire", tripNotices(train, s, { null }).single().text)
        assertEquals("Sans réservation", tripNotices(simple, s, { null }).single().text)
    }

    @Test
    fun `une ligne par trajet, les meilleurs d'abord, les interrompus a la fin`() {
        fun at(i: Int, line: UInt, depart: Int) = IndexedValue(i, plan(ride(line, depart, depart + 25)))
        val a = listOf(at(0, 1u, 521), at(3, 1u, 531), at(2, 1u, 526))
        val b = listOf(at(1, 2u, 522), at(4, 2u, 528))
        assertEquals(listOf(0, 1, 2, 4, 3), tripRows(listOf(a, b)).map { it.index })
        val blocked = { p: PlanInfo -> p.legs.first().line == 1u }
        assertEquals(listOf(1, 4, 0, 2, 3), tripRows(listOf(a, b), blocked = blocked).map { it.index })
        assertEquals(listOf(0, 1, 3, 4, 2), tripRows(listOf(a, b), arriveBy = true).map { it.index })
    }

    @Test
    fun `sans metro, le deuxieme train de l'heure suit le premier`() {
        fun at(i: Int, line: UInt, depart: Int) = IndexedValue(i, plan(ride(line, depart, depart + 25)))
        fun rows(vararg groups: List<IndexedValue<PlanInfo>>, arriveBy: Boolean = false, cut: Int? = null) =
            tripRows(groups.toList(), arriveBy, blocked = { it.depart.toInt() == cut }) { it.legs.first().line == 1u }.map { it.index }
        val bus = listOf(at(1, 2u, 522))
        assertEquals(listOf(0, 2, 1), rows(listOf(at(0, 1u, 521), at(2, 1u, 551)), bus))
        assertEquals(listOf(2, 0, 1), rows(listOf(at(2, 1u, 551), at(0, 1u, 521)), bus, arriveBy = true))
        // Trains fréquents, une heure plus tard ou interrompu : l'ordre ne change pas.
        assertEquals(listOf(0, 1, 2), rows(listOf(at(0, 1u, 521), at(2, 1u, 526)), bus))
        assertEquals(listOf(0, 1, 2), rows(listOf(at(0, 1u, 521), at(2, 1u, 581)), bus))
        assertEquals(listOf(0, 1, 2), rows(listOf(at(0, 1u, 521), at(2, 1u, 551)), bus, cut = 551))
    }

    @Test
    fun `un trajet en train avec du metro ou un TGV n'est pas un train sans metro`() {
        val modes = mapOf(1u to 1u, 2u to 6u, 3u to 0u, 4u to 9u, 5u to 4u)
        val byIdx = modes.mapValues { (i, m) -> lines.values.first().copy(idx = i, mode = m) }
        fun ok(vararg l: UInt) = trainWithoutMetro(plan(*l.map { ride(it, 480, 500) }.toTypedArray()), byIdx)
        assertEquals(listOf(true, true, true), listOf(ok(1u), ok(2u), ok(5u, 1u)))
        assertEquals(listOf(false, false, false), listOf(ok(1u, 3u), ok(2u, 4u), ok(5u)))
    }

    @Test
    fun `l'heure se lit en une phrase`() {
        val today = LocalDate.of(2026, 12, 26)
        assertEquals("Partir maintenant", whenLabel(PlannerState(), today))
        assertEquals("Demain, partir à 8:40", whenLabel(PlannerState(dayOffset = 1, minutes = 520), today))
        assertEquals("28/12, arriver à 18:00", whenLabel(PlannerState(dayOffset = 2, minutes = 1080, arriveBy = true), today))
    }

    @Test
    fun `panneau de l'heure, rien ne change avant de valider`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        var closed = 0
        rule.setContent { CarboGoTheme { WhenForm(PlannerState(dayOffset = 1, minutes = 520), vm) { closed++ } } }
        capture("08-heure")
        rule.onNodeWithContentDescription("15 minutes plus tard").performClick()
        rule.onNodeWithText("Arriver à").performClick()
        rule.onNodeWithText("8:55").assertIsDisplayed()
        assertEquals(null, vm.state.value.minutes)
        rule.onNodeWithText("Voir les trajets").performClick()
        assertEquals(Triple(1, 535, true), vm.state.value.let { Triple(it.dayOffset, it.minutes, it.arriveBy) })
        assertEquals(1, closed)
    }

    @Test
    fun `une etape est repliee, un appui montre le reste`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val s = PlannerState(lines = lines, plans = listOf(simple), selected = 0, dayOffset = 1)
        rule.setContent { CarboGoTheme { Column(Modifier.fillMaxSize()) { DetailSheet(s, vm) {} } } }
        rule.onAllNodesWithText("Éviter 6").assertCountEquals(0)
        rule.onNodeWithText("3 arrêts · 25 min").performClick()
        rule.onNodeWithText("Éviter 6").assertIsDisplayed()
        rule.onNodeWithText("Voir les 4").assertIsDisplayed()
        rule.onNodeWithText("960 g de CO₂ de moins qu'en voiture").performClick()
        rule.onNodeWithText("En voiture").assertExists()
        capture("05-etape-depliee")
    }

    @Test
    fun `y aller, une consigne en grand et la suite`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val walk = LegInfo(LegType.WALK, null, 11u, null, null, 546u, 550u, 0u, emptyList(), emptyList(), emptyList(), 0u, 0u)
        val trip = plan(ride(1u, 521, 546), walk)
        val names = mapOf(10u to "Nation", 11u to "Montparnasse", 12u to "Bel-Air", 13u to "Bercy")
        val guide = Guidance.compute(trip, 523, null, { names[it] ?: "?" }, { "Métro 6" }, emptySet())
        assertEquals("Descends dans 2 arrêts" to "Montparnasse", guide.headline to guide.place)
        val wait = Guidance.compute(trip, 518, null, { names[it] ?: "?" }, { "Métro 6" }, emptySet())
        assertEquals("Monte dans 3 min" to "Nation", wait.headline to wait.place)
        val s = PlannerState(lines = lines, plans = listOf(trip), selected = 0, following = true, guide = guide)
        rule.setContent {
            CarboGoTheme {
                Box(Modifier.fillMaxSize()) {
                    GuideBanner(guide, s)
                    Column(Modifier.align(Alignment.BottomCenter)) {
                        DetailHeader(s, vm)
                        DetailSheet(s, vm) {}
                    }
                }
            }
        }
        // Un départ lointain (trajet de demain) : l'heure plutôt que des centaines de minutes.
        assertEquals("Monte à 8:41", Guidance.compute(trip, -900, null, { "?" }, { "Métro 6" }, emptySet()).headline)
        rule.onNodeWithText("Descends dans 2 arrêts").assertIsDisplayed()
        rule.onNodeWithText("4 min à pied").assertExists()
        rule.onNodeWithText("Arrêter").assertExists()
    }

    private val toStreet = LegInfo(
        LegType.WALK, null, 11u, null, null, 546u, 550u, 0u,
        listOf(LatLon(48.8450, 2.3200), LatLon(48.8470, 2.3200)), emptyList(), emptyList(), 270u, 0u, exit = ExitInfo("4", "rue de Rennes"),
    )

    @Test
    fun `la sortie de la gare est dite dans le detail`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val s = PlannerState(lines = lines, plans = listOf(plan(ride(1u, 521, 546), toStreet)), selected = 0, dayOffset = 1)
        rule.setContent { CarboGoTheme { Column(Modifier.fillMaxSize()) { DetailSheet(s, vm) {} } } }
        rule.onNodeWithText("Sortie 4, rue de Rennes").assertIsDisplayed()
        capture("05-sortie")
    }

    @Test
    fun `y aller, la sortie est dite avant la descente puis dans la gare`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val trip = plan(ride(1u, 521, 546), toStreet)
        val guide = { now: Int -> Guidance.compute(trip, now, null, { if (it == 11u) "Montparnasse" else "?" }, { "Métro 6" }, emptySet()) }
        assertEquals("Montparnasse", guide(523).place)
        val near = guide(545)
        assertEquals("Descends à la prochaine" to "Montparnasse · sortie 4", near.headline to near.place)
        assertEquals("Montparnasse · sortie 4, rue de Rennes", near.alerts.single { it.key == "prochaine-0" }.text)
        val down = guide(547)
        assertEquals("Sortie 4, rue de Rennes" to "Environ 3 min · arrivée prévue à 9:10", down.headline to down.place)
        val s = PlannerState(lines = lines, plans = listOf(trip), selected = 0, following = true, guide = near)
        rule.setContent {
            CarboGoTheme {
                Box(Modifier.fillMaxSize()) {
                    GuideBanner(near, s)
                    Column(Modifier.align(Alignment.BottomCenter)) {
                        DetailHeader(s, vm)
                        DetailSheet(s, vm) {}
                    }
                }
            }
        }
        rule.onNodeWithText("Montparnasse · sortie 4").assertIsDisplayed()
        rule.onNodeWithText("Sortie 4, rue de Rennes").assertIsDisplayed()
        capture("06-sortie")
    }

    @Test
    fun `noms des sorties`() {
        assertEquals("Sortie 4", StationExit.label(ExitInfo("4", "")))
        assertEquals("Sortie place de la Gare", StationExit.label(ExitInfo("", "place de la Gare")))
        assertEquals("Sortie place de la Gare", StationExit.short(ExitInfo("", "place de la Gare")))
    }

    @Test
    fun `dans la gare, pas de chemin ni d'ecart avant la rue`() {
        val station = GeoPoint(48.8435, 2.3200)
        val path = toStreet.path.map { GeoPoint(it.lat, it.lon) }
        val inside = { p: GeoPoint, now: Int -> StationExit.inside(toStreet, station, path, p, now) }
        assertEquals(true, inside(station, 547))
        // Trop longtemps après la descente, devant la sortie, ou plus loin dans la rue : dehors.
        assertEquals(false, inside(station, 552))
        assertEquals(false, inside(GeoPoint(48.8451, 2.3200), 547))
        assertEquals(false, inside(GeoPoint(48.8460, 2.3200), 547))
        // Parti par une autre sortie, loin de la gare, ou chemin déjà recalculé.
        assertEquals(false, inside(GeoPoint(48.8400, 2.3200), 547))
        assertEquals(false, StationExit.inside(toStreet, station, listOf(GeoPoint(48.8430, 2.3190), path.last()), station, 547))
        assertEquals(false, StationExit.inside(toStreet.copy(exit = null), station, path, station, 547))
    }

    @Test
    fun `le type de velo se choisit dans les reglages`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        rule.setContent { CarboGoTheme { PrefsScreen(vm.state.collectAsState().value, vm) } }
        rule.onNodeWithText("Mécanique ou électrique").assertIsDisplayed()
        rule.onNodeWithText("Vélib et Vélo'v").performClick()
        rule.onNodeWithText("Électrique").performClick()
        rule.onNodeWithText("Vélo électrique seulement").assertIsDisplayed()
        rule.onNodeWithText("un peu plus rapide", substring = true).assertIsDisplayed()
        assertEquals(BikeKind.ELECTRIC, Prefs(ApplicationProvider.getApplicationContext<Application>()).bikeKind)
        capture("18-reglages-velo")
    }

    @Test
    fun `ecolo montre les velos du type voulu, ou dit qu'il n'y en a pas`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val nation = GeoPoint(48.8483, 2.3959)
        val louvre = GeoPoint(48.8606, 2.3376)
        val status = VelibStatus(6, 4, 10, renting = true, returning = true)
        val stations = listOf(VelibStation("1", "Nation", 48.8485, 2.3957, 30), VelibStation("2", "Louvre", 48.8607, 2.3378, 30))
        val trip = BikePlanner.velib(
            nation, louvre, 516, false, stations, mapOf("1" to status, "2" to status),
            0.17, 11.0, 800.0, ::savedCo2G, null, null, kind = BikeKind.ELECTRIC,
        )
        val bike = BikePlanner.ownBike(nation, louvre, 516, false, 0.17, 800.0, ::savedCo2G, null, null)
        var s by mutableStateOf(
            PlannerState(
                loading = false, lines = lines, plans = listOf(simple), minutes = 516, screen = Screen.RESULTS,
                sort = SortMode.ECOLO, bikeKind = BikeKind.ELECTRIC, tiles = Tiles(null, bike, velib = trip, velibChecked = true, bikeShare = BikeShare.VELIB),
            ),
        )
        rule.setContent { CarboGoTheme { Column(Modifier.fillMaxSize()) { ResultsSheet(s, vm) } } }
        rule.onNodeWithText("4 vélos électriques", substring = true).assertIsDisplayed()
        capture("19-ecolo-velo-electrique")
        s = s.copy(tiles = s.tiles?.copy(velib = null, velibOtherKind = true))
        rule.onNodeWithText("Vélib : pas de vélo électrique à proximité.").assertIsDisplayed()
        capture("20-ecolo-sans-electrique")
    }

    @Test
    fun `reglages, une carte fermee par theme avec son etat`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val s = PlannerState(
            lines = lines, relayConfigured = true, regionalLive = true, offlineOn = true, offlineBytes = 24_000_000,
            dataStart = LocalDate.of(2026, 12, 26), dataLast = LocalDate.of(2027, 1, 22), regions = listOf("Centre-Val de Loire", "Île-de-France"),
        )
        assertEquals("Activé partout", liveSummary(s))
        assertEquals("Île-de-France seulement", liveSummary(s.copy(regionalLive = false)))
        assertEquals("Autour de moi · 24 Mo", mapSummary(s))
        assertEquals("Aucune, carte avec du réseau seulement", mapSummary(PlannerState(offlineOn = false)))
        rule.setContent { CarboGoTheme { PrefsScreen(s, vm) } }
        rule.onNodeWithText("Valables jusqu'au 22 janv.").assertIsDisplayed()
        // Avec la carte « Langue », la dernière est sous le bord de l'écran.
        rule.onNodeWithText("Sauvegarde").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Langue · Language").performScrollTo().assertIsDisplayed()
        // Rien d'ouvert : ni texte d'aide, ni champ.
        rule.onNodeWithText("Ma clé PRIM (facultatif)").assertDoesNotExist()
        capture("11-reglages")
        rule.onNodeWithText("Temps réel").performClick()
        rule.onNodeWithText("Ma clé PRIM (facultatif)").assertExists()
        rule.onNodeWithText("Petit forfait ?", substring = true).assertExists()
        capture("12-reglages-temps-reel")
        rule.onNodeWithText("Temps réel").performClick()
        rule.onNodeWithText("Horaires").performClick()
        capture("13-reglages-horaires")
    }

    @Test
    fun `premier lancement, deux choix et le reste ferme`() {
        val regions = MapRegion.load(ApplicationProvider.getApplicationContext())
        rule.setContent { CarboGoTheme { MapChoice(regions) { _, _, _ -> } } }
        rule.onNodeWithText("Occitanie").assertDoesNotExist()
        rule.onNodeWithText("Continuer").assertIsDisplayed()
        // Ce que voit GitHub se lit avant tout choix (docs/CONFIDENTIALITE.md).
        rule.onNodeWithText("GitHub, qui l'héberge", substring = true).assertIsDisplayed()
        capture("14-premier-lancement")
    }

    @Test
    fun `train a reservation, le bouton dans l'etape`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val s = PlannerState(lines = lines, plans = listOf(plan(ride(2u, 480, 565))), selected = 0, dayOffset = 1)
        rule.setContent { CarboGoTheme { Column(Modifier.fillMaxSize()) { DetailSheet(s, vm) {} } } }
        rule.onNodeWithText("Pour réserver, connecte-toi à SNCF Connect.").assertExists()
        rule.onNodeWithText("Ouvrir SNCF Connect").assertExists()
        capture("15-reservation")
    }
}
