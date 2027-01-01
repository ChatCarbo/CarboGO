package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Onglets des résultats (retour de ChatCarbo du 18/12). */
class TabsTest {
    private fun leg(kind: LegType, depart: Int, arrive: Int, line: UInt? = null) = LegInfo(
        kind = kind,
        line = line,
        fromStation = null,
        toStation = null,
        direction = null,
        depart = depart.toUInt(),
        arrive = arrive.toUInt(),
        stops = 0u,
        path = emptyList(),
        stations = emptyList(),
        times = emptyList(),
        distanceM = 0u,
        co2G = 0u,
    )

    /** Trajet : marche initiale, puis une étape par ligne, `co2` grammes. */
    private fun plan(depart: Int, walk: Int, lines: List<Pair<UInt, Int>>, co2: Int): PlanInfo {
        val legs = mutableListOf<LegInfo>()
        var t = depart
        if (walk > 0) legs += leg(LegType.WALK, t, t + walk).also { t += walk }
        lines.forEach { (l, m) -> legs += leg(LegType.RIDE, t, t + m, l).also { t += m } }
        return PlanInfo(depart.toUInt(), t.toUInt(), (lines.size - 1).coerceAtLeast(0).toUInt(), legs, co2.toUInt(), 1000u, 0u)
    }

    private val at = 8 * 60

    @Test
    fun confortAbsentQuandRienNeDiffereDeRapide() {
        // Ligne 13 directe : la plus rapide, et aucune n'a moins de correspondances ou de marche.
        val l13 = plan(at, 2, listOf(13u to 10), 40)
        val bus = plan(at, 4, listOf(277u to 14), 300)
        val tabs = resultTabs(listOf(l13, bus), at = at)
        assertTrue(tabs.confort.isEmpty())
        assertEquals(listOf(0, 1), tabs.rapide.map { it.first().index })
        assertEquals(0, tabs.top?.index)
    }

    @Test
    fun chaqueTrajetDansUnSeulOnglet() {
        val rapide = plan(at, 2, listOf(1u to 5, 2u to 5), 40) // 12 min, 1 correspondance
        val direct = plan(at, 3, listOf(3u to 14), 30) // 17 min, direct : plus confortable
        val marche = plan(at, 10, listOf(4u to 5, 5u to 5), 50) // plus lent, pas plus confortable
        val plans = listOf(rapide, direct, marche)
        val tabs = resultTabs(plans, at = at)
        assertEquals(listOf(1), tabs.confort.map { it.first().index })
        assertEquals(listOf(0, 2), tabs.rapide.map { it.first().index })
        val all = (tabs.rapide + tabs.confort).flatten().map { it.index }
        assertEquals(all.distinct().size, all.size)
        assertEquals(plans.indices.toSet(), all.toSet())
    }

    /** Retour du 31/12 : Paris Gare de Lyon → Lyon Part Dieu, demandé à 7 h 52. */
    @Test
    fun rapideCommenceParLeTgvPartiPlusTard() {
        val ask = 7 * 60 + 52
        val ter = plan(ask + 3, 0, listOf(14u to 87, 100u to 320), 5000) // 7 h 55 → 14 h 42
        val inoui = plan(9 * 60, 0, listOf(200u to 116), 1000) // 9 h 00 → 10 h 56
        val trenitalia = plan(9 * 60 + 30, 0, listOf(201u to 116), 1100) // 9 h 30 → 11 h 26
        val plans = listOf(inoui, trenitalia, ter)
        val tabs = resultTabs(plans, at = ask)
        assertEquals(listOf(0, 1, 2), tabs.rapide.map { it.first().index })
        assertEquals(0, tabs.top?.index)
        assertTrue(tabs.confort.isEmpty())
        // TGV interrompus : ils ne prennent pas la place du TER.
        val cut = resultTabs(plans, at = ask, blocked = { p -> p.legs.any { it.line == 200u || it.line == 201u } })
        assertEquals(2, cut.top?.index)
    }

    /** « Arriver à » 14 h 45 : le TGV arrivé à 10 h 56 part après le TER. */
    @Test
    fun rapideCommenceParLeTgvEnArriverA() {
        val ter = plan(7 * 60 + 55, 0, listOf(14u to 87, 100u to 320), 5000)
        val tgv = plan(9 * 60, 0, listOf(200u to 116), 1000)
        assertEquals(1, resultTabs(listOf(ter, tgv), arriveBy = true, at = 14 * 60 + 45).top?.index)
    }

    /** Un trajet plus court mais arrivé plus tard ne passe pas devant un départ proche. */
    @Test
    fun rapideGardeLeDepartProcheArriveAvant() {
        val proche = plan(at + 5, 0, listOf(1u to 40), 40) // arrive à 8 h 45
        val court = plan(at + 30, 0, listOf(2u to 20), 40) // arrive à 8 h 50
        assertEquals(0, resultTabs(listOf(proche, court), at = at).top?.index)
    }

    /** Retour du 31/12 : « Correspondance 6 min » à Bercy, puis 1 h 19 sans rien dire. */
    @Test
    fun attenteAffichee() {
        fun plan(leave: Int) = PlanInfo(
            475u, (leave + 320).toUInt(), 1u,
            listOf(leg(LegType.RIDE, 475, 477, 14u), leg(LegType.TRANSFER, 477, 483), leg(LegType.RIDE, leave, leave + 320, 100u)),
            40u, 1000u, 0u,
        )
        assertEquals(listOf<Int?>(null, 79, null), plan(562).legs.indices.map { waitAfter(plan(562), it) })
        assertNull(waitAfter(plan(492), 1))
    }

    @Test
    fun moinsDeMarcheSeulementSiNettementMoins() {
        val rapide = plan(at, 6, listOf(1u to 10), 40)
        val peu = plan(at, 4, listOf(2u to 13), 40) // 2 min de moins : pas assez
        val net = plan(at, 2, listOf(3u to 16), 40) // 4 min de moins : Confort
        val tabs = resultTabs(listOf(rapide, peu, net), at = at)
        assertEquals(listOf(2), tabs.confort.map { it.first().index })
    }

    @Test
    fun feuilleSurLeMoinsEmetteur() {
        val rapide = plan(at, 2, listOf(1u to 10), 40)
        val sobre = plan(at, 2, listOf(2u to 14), 15)
        val bus = plan(at, 2, listOf(3u to 12), 300)
        assertEquals(1, resultTabs(listOf(rapide, sobre, bus), at = at).greenest)
        // Le plus rapide peut aussi porter la feuille.
        val both = resultTabs(listOf(sobre.copy(co2G = 50u), rapide.copy(co2G = 10u)), at = at)
        assertEquals(1, both.top?.index)
        assertEquals(1, both.greenest)
        // Tous égaux, ou un seul trajet : pas de feuille.
        assertNull(resultTabs(listOf(rapide, sobre.copy(co2G = 40u)), at = at).greenest)
        assertNull(resultTabs(listOf(rapide), at = at).greenest)
    }

    @Test
    fun ligneInterrompueNiReferenceNiFeuille() {
        val coupe = plan(at, 1, listOf(277u to 8), 5)
        val ok = plan(at, 2, listOf(13u to 12), 40)
        val autre = plan(at, 2, listOf(14u to 14), 60)
        val blocked = { p: PlanInfo -> p.legs.any { it.line == 277u } }
        val tabs = resultTabs(listOf(coupe, ok, autre), at = at, blocked = blocked)
        assertEquals(1, tabs.top?.index)
        assertEquals(1, tabs.greenest)
        // Le trajet interrompu passe à la fin de Rapide et ne va jamais dans Confort.
        assertEquals(0, tabs.rapide.last().first().index)
        assertTrue(tabs.confort.none { g -> g.any { it.index == 0 } })
    }

    @Test
    fun ecoloSansRepeterRapide() {
        val transit = plan(at, 5, listOf(1u to 10), 40)
        val marcheMemeLigne = plan(at, 8, listOf(1u to 10), 40)
        val velo = PlanInfo(
            at.toUInt(), (at + 20).toUInt(), 0u,
            listOf(leg(LegType.BIKE, at, at + 8), leg(LegType.RIDE, at + 8, at + 20, 1u)), 40u, 1000u, 0u,
        )
        val extras = soberExtras(listOf(marcheMemeLigne, velo), listOf(transit))
        assertEquals(listOf(1), extras.map { it.index })
    }

    @Test
    fun ancienOngletSobreDevientEcolo() {
        assertEquals(SortMode.ECOLO, sortModeOf("SOBRE"))
        assertEquals(SortMode.CONFORT, sortModeOf("CONFORT"))
        assertNull(sortModeOf(null))
        assertNull(sortModeOf("INCONNU"))
    }

    /** CO2-04 : marche, vélo et Vélib mécanique économisent autant. */
    @Test
    fun memeEconomiePourMarcheEtVelo() {
        for (car in listOf(505.0, 504.9, 495.0, 1234.5)) {
            assertEquals(savedCo2G(car, 0.0), savedCo2G(car, 0.6))
            assertEquals(savedCo2G(car, 0.0), savedCo2G(car, 4.9))
        }
        assertEquals(30, savedCo2G(505.0, 0.0) - savedCo2G(505.0, 33.0))
        assertEquals(0, savedCo2G(100.0, 200.0))
        assertEquals(0, savedCo2G(Double.NaN, 0.0))
    }

    /** TRJ-01 : 12 km/h et 2 min pour détacher et attacher le vélo. */
    @Test
    fun veloPersonnelA12KmH() {
        // Les Grésillons -> Porte de Saint-Ouen : 49 min à pied, 22 min à vélo pour Citymapper.
        val a = GeoPoint(48.9200, 2.3142)
        val b = GeoPoint(48.8975, 2.3290)
        val p = BikePlanner.ownBike(a, b, at, false, 0.17, 500.0, ::savedCo2G, null, null)
        val minutes = (p.arrive - p.depart).toInt()
        assertTrue("vélo : $minutes min", minutes in 18..23)
        assertEquals(savedCo2G(500.0, 0.0), p.savedCo2G.toInt())
    }
}
