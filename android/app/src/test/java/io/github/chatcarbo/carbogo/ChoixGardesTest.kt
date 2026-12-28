package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.chatcarbo.carbogo.core.CarboGo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Favoris et évitements gardés quand le réseau change (28/12, passage de la V1 à la V2), avec
 * le vrai cœur Rust et les horaires de out/. Ignoré sans eux.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChoixGardesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(app)

    /** Favoris et évitements par leurs noms : comparables d'un réseau à l'autre. */
    private fun names(core: CarboGo): List<String> {
        val name = { i: UInt -> core.stationAreas(i).sorted().joinToString() }
        val lines = core.lines().associate { it.idx to it.id }
        return prefs.places.map { "${it.label} ${name(it.station)}" } +
            prefs.trips.map { "${it.from?.let(name)} ${name(it.to)}" } +
            prefs.avoidStations.map(name).sorted() + prefs.avoidLines.map { lines[it].toString() }.sorted()
    }

    private fun launch(): List<String> = CarboData.open(app)!!.use(::names)

    /** Réseau d'Île-de-France avec des favoris et des évitements ; rend leurs noms. */
    private fun fill(): List<String> = CarboData.open(app)!!.use { core ->
        val find = { text: String -> core.search(text, 1u).first().idx }
        prefs.places = listOf(FavPlace("Maison", find("Vincennes")), FavPlace("Travail", find("La Défense")))
        prefs.trips = listOf(FavTrip(find("Vincennes"), find("La Défense")), FavTrip(null, find("Nation")))
        prefs.avoidStations = setOf(find("Châtelet"))
        prefs.avoidLines = setOf(core.lines().first { it.id == "IDFM:C01384" }.idx)
        names(core)
    }

    @Before
    fun needData() {
        val ids = CarboData.available(app).map { it.id }
        assumeTrue("paquets absents de out/", CarboData.BASE in ids && CarboData.IDFM in ids)
        prefs.regions = setOf(CarboData.IDFM)
    }

    @Test
    fun `une région absente un moment ne fait pas perdre les favoris`() {
        val before = fill()
        CarboData.open(app)!!.use { full ->
            // Comme une région que le téléphone n'a plus la place d'installer.
            prefs.regions = emptySet()
            CarboData.open(app, full, CarboData.prepare(app)!!)!!.use { assertNotEquals(before, names(it)) }
        }
        assertEquals(listOf(CarboData.BASE), CarboData.installed(app)!!.packs.map { it.id })
        prefs.regions = setOf(CarboData.IDFM)
        assertEquals(before, launch())
        assertNull("plus rien n'attend", prefs.choices)
    }

    @Test
    fun `une coupure pendant le changement de réseau ne change pas les favoris de gare`() {
        val before = fill()
        CarboData.open(app)!!.use { assertTrue(Choices.of(it, prefs).note(prefs)) }
        // Le nouveau réseau est en place, et les numéros des préférences sont encore ceux de l'ancien.
        prefs.places = prefs.places.map { it.copy(station = it.station + 7u) }
        prefs.avoidStations = setOf(3u)
        assertEquals(before, launch())
        assertNull(prefs.choices)
        // Un favori ajouté ensuite n'est pas défait au lancement suivant.
        prefs.places = prefs.places.take(1)
        assertEquals(before - before[1], launch())
    }

    @Test
    fun `le réseau de la V1, sans manifeste lisible, donne ses favoris au suivant`() {
        val before = fill()
        File(app.filesDir, "data/manifest.json").writeText("""{"format": 2, "version": "20261228-14"}""")
        prefs.regions = emptySet()
        prefs.idfmChecked = false
        assertEquals(before, launch())
        assertEquals(listOf(CarboData.IDFM, CarboData.BASE), CarboData.installed(app)!!.packs.map { it.id })
    }
}
