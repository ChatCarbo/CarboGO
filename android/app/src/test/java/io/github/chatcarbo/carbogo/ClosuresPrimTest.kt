package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

/** Extrait réel de l'info trafic PRIM du 19/12 (relais /traffic) : Gabriel Péri non desservie. */
class ClosuresPrimTest {
    private val now = ZonedDateTime.of(2026, 12, 19, 15, 0, 0, 0, PARIS)
    private val json = """
        {"disruptions":[{"id":"0d808552-f0f9-47e2-b99e-a95fffdd9fbf",
          "applicationPeriods":[{"begin":"20261219T100000","end":"20261220T043000"}],
          "lastUpdate":"20261219T100412","cause":"PERTURBATION","severity":"BLOQUANTE","tags":["Actualité"],
          "title":"Métro 13 : Mesures de sécurité demandées par la Préfecture de Police - Arrêt non desservi",
          "message":"<p>Le 19 décembre, l'arrêt n'est pas desservi à Gabriel Péri en raison de mesures de sécurité demandées par la Préfecture de Police</p>",
          "shortMessage":"Arrêt non desservi"}],
         "lines":[{"id":"line:IDFM:C01383","impactedObjects":[
           {"type":"stop_point","id":"stop_point:IDFM:462953","name":"Gabriel Péri","disruptionIds":["0d808552-f0f9-47e2-b99e-a95fffdd9fbf"]},
           {"type":"stop_point","id":"stop_point:IDFM:22234","name":"Gabriel Péri","disruptionIds":["0d808552-f0f9-47e2-b99e-a95fffdd9fbf"]}]}]}
    """.trimIndent()

    @Test
    fun arretNonDesserviLuDansPrim() {
        val t = PrimParse.bulkDisruptions(org.json.JSONObject(json), now)
        val closed = Closures.closedStops(t, now)
        assertEquals(1, closed.size)
        val c = closed.first()
        assertEquals("IDFM:C01383", c.lineId)
        // Quais : leurs numéros ne sont pas des zones d'arrêt, la gare est retrouvée par son nom.
        assertTrue(c.areas.isEmpty())
        assertEquals(listOf("Gabriel Péri"), c.names)
        assertEquals("20/12 à 4 h 30", Closures.untilLabel(c.until))
        // Une gare non desservie n'interrompt pas toute la 13.
        assertEquals(Severity.DISTURBED, Closures.lineSeverity(t, "IDFM:C01383", now))
    }

    @Test
    fun gareRetrouveeParSonNomSurLaBonneLigne() {
        val m13 = 13u
        val cands = listOf(
            Triple(1u, "Gabriel Péri", listOf(200u)), // homonyme sur une autre ligne
            Triple(2u, "Gabriel-Péri", listOf(m13, 54u)),
            Triple(3u, "Les Agnettes", listOf(m13)),
        )
        assertEquals(2u, Closures.matchStation("Gabriel Péri", m13, cands))
        assertNull(Closures.matchStation("Gabriel Péri", 99u, cands))
        assertEquals(3u, Closures.matchStation("les agnettes", m13, cands))
    }

    @Test
    fun formulesRatpReconnues() {
        fun d(msg: String) = Disruption("x", Severity.BLOCKING, null, "Métro 13", msg, emptyList())
        assertTrue(Closures.isClosure(d("Les trains ne marquent pas l'arrêt à Gabriel Péri.")))
        assertTrue(Closures.isClosure(d("Les trains ne s’arrêtent pas à Gabriel Péri.")))
        assertTrue(Closures.isClosure(d("L’arrêt n’est pas desservi à Gabriel Péri.")))
    }
}

/** Retour du 19/12 à Épernon : sur le quai, la marche est finie, place à la consigne du train. */
class ArriveeGareTest {
    private fun leg(kind: LegType, path: List<Pair<Double, Double>>) = LegInfo(
        kind = kind,
        line = if (kind == LegType.RIDE) 1u else null,
        fromStation = null,
        toStation = null,
        direction = null,
        depart = 0u,
        arrive = 0u,
        stops = 0u,
        path = path.map { LatLon(it.first, it.second) },
        stations = emptyList(),
        times = emptyList(),
        distanceM = 0u,
        co2G = 0u,
    )

    @Test
    fun quaiAtteintAvantLaFinDeLaMarche() {
        val gare = 48.6037 to 1.6922
        val walk = leg(LegType.WALK, listOf(48.6000 to 1.6950, 48.6040 to 1.6928))
        val ride = leg(LegType.RIDE, listOf(gare, 48.65 to 1.75))
        assertTrue(Guidance.atNextStation(listOf(walk, ride), 0, GeoPoint(48.6039, 1.6921)))
        assertFalse(Guidance.atNextStation(listOf(walk, ride), 0, GeoPoint(48.6000, 1.6950)))
        // Dernière marche, vers l'arrivée : pas de gare après.
        assertFalse(Guidance.atNextStation(listOf(ride, walk), 1, GeoPoint(48.6039, 1.6921)))
    }
}
