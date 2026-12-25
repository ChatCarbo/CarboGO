package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.RandomAccessFile

/**
 * Réouverture sans revérifier tous les horaires (25/12), avec le vrai cœur Rust et les
 * horaires de out/. Ignoré sans eux.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OuvertureTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val data = File(app.filesDir, "data")
    private val mark = File(data, "verifie")
    private val timetable = File(data, "timetable.bin")

    /** Ouvre comme au lancement de l'app, et donne l'identifiant des horaires. */
    private fun launch(): ULong = CarboData.open(app)!!.use { it.datasetId() }

    @Test
    fun `les horaires sont vérifiés en entier une fois, puis après chaque changement`() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        assertFalse("rien d'installé", CarboData.opensFast(app))
        val id = launch()
        assertTrue("vérifié", CarboData.opensFast(app))
        val first = mark.readText()
        assertEquals("réouverture", id, launch())
        assertEquals(first, mark.readText())

        // Fichier touché : tout est vérifié de nouveau.
        assertTrue(timetable.setLastModified(timetable.lastModified() - 60_000))
        assertFalse("fichier touché", CarboData.opensFast(app))
        assertEquals(id, launch())
        assertNotEquals(first, mark.readText())

        // Fichier abîmé, même avec une marque à jour : refusé, puis réinstallé depuis l'APK.
        timetable.writeBytes(timetable.readBytes().copyOf(1_000))
        val network = File(data, "network.sqlite")
        val stale = "${BuildConfig.VERSION_CODE} ${network.length()}/${network.lastModified()} ${timetable.length()}/${timetable.lastModified()}"
        mark.writeText(stale)
        assertEquals(id, launch())
        assertNotEquals(stale, mark.readText())
        assertFalse(timetable.length() == 1_000L)
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("délai dépassé : $what")
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
    }

    @Test
    fun `l'accueil sert avant l'ouverture des horaires, et rien de ce qu'on y fait n'est perdu`() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        Prefs(app).regions = setOf(CarboData.IDFM)
        assertFalse("premier lancement : écran d'attente", PlannerViewModel(app).state.value.opensFast)
        launch()

        // Frappe commencée avant l'ouverture : les propositions arrivent ensuite.
        val typing = PlannerViewModel(app)
        assertTrue(typing.state.value.run { opensFast && loading })
        typing.startSearch(Field.TO)
        typing.edit(Field.TO, "chatelet")
        assertTrue(typing.state.value.suggestions.isEmpty())
        waitFor("propositions") { typing.state.value.suggestions.isNotEmpty() }
        val station = typing.state.value.suggestions.first()

        // Favori touché avant l'ouverture : il devient l'arrivée.
        val tapping = PlannerViewModel(app)
        assertTrue(tapping.state.value.loading)
        tapping.goTo(FavPlace("Maison", station.idx))
        waitFor("favori") { !tapping.state.value.loading && tapping.state.value.to != null }
        assertEquals(Endpoint.At(station), tapping.state.value.to)
    }

    /** Abîme la seconde moitié de [f] sans en changer la taille ni la date. */
    private fun damage(f: File) {
        val date = f.lastModified()
        RandomAccessFile(f, "rw").use {
            val half = it.length() / 2
            it.seek(half)
            it.write(ByteArray((it.length() - half).toInt()) { -1 })
        }
        assertTrue(f.setLastModified(date))
    }

    @Test
    fun `horaires abîmés sans que la date change, une recherche qui échoue les reconstruit`() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        Prefs(app).regions = setOf(CarboData.IDFM)
        launch()
        damage(timetable)
        assertTrue("dégât invisible à l'ouverture", CarboData.opensFast(app))
        val vm = PlannerViewModel(app)
        waitFor("chargement") { !vm.state.value.loading }
        for ((field, name) in listOf(Field.FROM to "nation", Field.TO to "chatelet")) {
            vm.edit(field, name)
            waitFor(name) { vm.state.value.suggestions.isNotEmpty() }
            vm.choose(vm.state.value.suggestions.first())
        }
        vm.plan()
        waitFor("itinéraires après reconstruction") { vm.state.value.plans.isNotEmpty() }
        assertNull(vm.state.value.error)
        assertFalse("horaires sains", CarboData.forgetIfDamaged(app))
    }

    @Test
    fun `base des gares abîmée, retrouvée puis refaite`() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        Prefs(app).regions = setOf(CarboData.IDFM)
        launch()
        assertFalse("horaires sains", CarboData.forgetIfDamaged(app))
        damage(File(data, "network.sqlite"))
        assertTrue("dégât retrouvé", CarboData.forgetIfDamaged(app))
        assertFalse(CarboData.opensFast(app))
        launch()
        assertFalse("horaires refaits", CarboData.forgetIfDamaged(app))
    }
}
