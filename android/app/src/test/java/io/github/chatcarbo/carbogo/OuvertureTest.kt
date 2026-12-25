package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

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
        assumeTrue("paquet absent de out/", app.assets.list("data").orEmpty().contains("manifest.json"))
        val id = launch()
        val first = mark.readText()
        assertEquals("réouverture", id, launch())
        assertEquals(first, mark.readText())

        // Fichier touché : tout est vérifié de nouveau.
        assertTrue(timetable.setLastModified(timetable.lastModified() - 60_000))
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
}
