package io.github.chatcarbo.carbogo

import androidx.test.core.app.ApplicationProvider
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.ui.bikesNote
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Vélib et Vélo'v : même standard GBFS, deux versions différentes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VelosTest {
    private val rouville = GeoPoint(45.7697, 4.8246)
    private val partDieu = GeoPoint(45.7605, 4.8596)
    private val nation = GeoPoint(48.8483, 2.3959)
    private val louvre = GeoPoint(48.8606, 2.3376)

    @Test
    fun service_selon_la_ville() {
        assertEquals(BikeShare.VELOV, BikeShare.between(rouville, partDieu))
        assertEquals(BikeShare.VELIB, BikeShare.between(nation, louvre))
        assertNull(BikeShare.between(nation, partDieu))
        assertNull(BikeShare.between(GeoPoint(47.2173, -1.5421), GeoPoint(47.2, -1.55)))
    }

    /** Flux de Lyon du 24/12/2026 (GBFS 2.3), réduit : une station fermée y reste, sans nom, à la position 0, 0. */
    @Test
    fun velov() {
        val stations = VelibClient.parseStations(
            JSONObject(
                """{"version":"2.3","data":{"stations":[
                {"station_id":"1024","name":"ROUVILLE","lat":45.769684,"lon":4.824607,"capacity":17},
                {"station_id":"3001","name":"PART-DIEU","lat":45.7606,"lon":4.8590,"capacity":30},
                {"station_id":"2","name":"","lat":0.0,"lon":0.0,"capacity":0}]}}""",
            ),
        )
        assertEquals(listOf("1024", "3001"), stations.map { it.id })
        val status = VelibClient.parseStatus(
            JSONObject(
                """{"version":"2.3","data":{"stations":[
                {"station_id":"1024","num_bikes_available":8,"vehicle_types_available":[{"vehicle_type_id":"mechanical","count":3},{"vehicle_type_id":"electrical","count":5}],
                 "num_docks_available":9,"is_installed":true,"is_renting":true,"is_returning":true},
                {"station_id":"3001","num_bikes_available":0,"vehicle_types_available":[],"num_docks_available":30,"is_installed":true,"is_renting":true,"is_returning":true},
                {"station_id":"2","num_bikes_available":0,"num_docks_available":0,"is_installed":false,"is_renting":false,"is_returning":false}]}}""",
            ),
        )
        assertEquals(VelibStatus(3, 5, 9, renting = true, returning = true), status["1024"])
        assertEquals(VelibStatus(0, 0, 0, renting = false, returning = false), status["2"])

        val trip = BikePlanner.velib(rouville, partDieu, 600, false, stations, status, 0.17, 11.0, 500.0, ::savedCo2G, null, null, BikeShare.VELOV)!!
        assertEquals("ROUVILLE" to "PART-DIEU", trip.from.name to trip.to.name)
        assertEquals("Vélo'v", trip.service.label)
        assertTrue(!trip.electric)
    }

    /** Flux de Paris (GBFS 1) : identifiants en nombres, 0 ou 1. */
    @Test
    fun velib() {
        val stations = VelibClient.parseStations(JSONObject("""{"data":{"stations":[{"station_id":213688169,"name":"Nation","lat":48.848,"lon":2.396,"capacity":35}]}}"""))
        val status = VelibClient.parseStatus(
            JSONObject(
                """{"data":{"stations":[{"station_id":213688169,"num_bikes_available":7,"num_bikes_available_types":[{"mechanical":4},{"ebike":3}],
                "num_docks_available":20,"is_installed":1,"is_renting":1,"is_returning":0}]}}""",
            ),
        )
        assertEquals(VelibStatus(4, 3, 20, renting = true, returning = false), status[stations.single().id])
    }

    private fun station(id: String, lat: Double, lon: Double) = VelibStation(id, id, lat, lon, 30)
    private fun status(mechanical: Int, ebike: Int) = VelibStatus(mechanical, ebike, 10, renting = true, returning = true)

    private val nearNation = station("mécaniques", 48.8485, 2.3957)
    private val fartherNation = station("électriques", 48.8500, 2.3930)
    private val atLouvre = station("louvre", 48.8607, 2.3378)

    private fun ride(kind: BikeKind, status: Map<String, VelibStatus>) = BikePlanner.velib(
        nation, louvre, 600, false, listOf(nearNation, fartherNation, atLouvre), status, 0.17, 11.0, 800.0, ::savedCo2G, null, null, kind = kind,
    )

    private val VelibTrip.bike get() = plan.legs.single { it.kind == LegType.BIKE }

    /** Le type voulu décide de la station, de la durée, du CO₂ et du nombre de vélos affiché. */
    @Test
    fun type_de_velo() {
        val live = mapOf("mécaniques" to status(6, 0), "électriques" to status(0, 4), "louvre" to status(1, 1))
        val mechanical = ride(BikeKind.MECHANICAL, live)!!
        assertEquals("mécaniques", mechanical.from.name)
        assertFalse(mechanical.electric)
        assertEquals("6 vélos mécaniques", bikesNote(mechanical))
        val electric = ride(BikeKind.ELECTRIC, live)!!
        assertEquals("électriques", electric.from.name)
        assertTrue(electric.electric)
        assertEquals("4 vélos électriques", bikesNote(electric))
        assertTrue(electric.bike.co2G > mechanical.bike.co2G)
    }

    /** Même station, même distance : l'électrique va plus vite. */
    @Test
    fun electrique_plus_rapide() {
        val live = mapOf("mécaniques" to status(5, 5), "louvre" to status(1, 1))
        val any = ride(BikeKind.ANY, live)!!
        val electric = ride(BikeKind.ELECTRIC, live)!!
        assertFalse(any.electric)
        assertEquals("10 vélos", bikesNote(any))
        assertEquals(any.bike.distanceM, electric.bike.distanceM)
        assertTrue(electric.bike.arrive < any.bike.arrive)
    }

    /** Rien du type voulu : pas de trajet. Sans réseau, le type voulu est supposé là. */
    @Test
    fun type_absent_ou_inconnu() {
        val live = mapOf("mécaniques" to status(6, 0), "louvre" to status(1, 1))
        assertNull(ride(BikeKind.ELECTRIC, live))
        assertNotNull(ride(BikeKind.ANY, live))
        val offline = ride(BikeKind.ELECTRIC, emptyMap())!!
        assertTrue(offline.electric)
        assertNull(bikesNote(offline))
    }

    @Test
    fun type_garde() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        assertEquals(BikeKind.ANY, Prefs(app).bikeKind)
        Prefs(app).bikeKind = BikeKind.ELECTRIC
        assertEquals(BikeKind.ELECTRIC, Prefs(app).bikeKind)
        assertEquals(BikeKind.ANY, BikeKind.of("inconnu"))
    }
}
