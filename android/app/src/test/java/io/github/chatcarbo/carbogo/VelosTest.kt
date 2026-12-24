package io.github.chatcarbo.carbogo

import org.json.JSONObject
import org.junit.Assert.assertEquals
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
}
