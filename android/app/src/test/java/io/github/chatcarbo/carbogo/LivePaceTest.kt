package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Test

/** Rythme des demandes de temps réel (idée de ChatCarbo, 26/12). */
class LivePaceTest {
    /** Minutes des demandes, l'app étant relancée toutes les 30 s de [from] à [to] (en minutes). */
    private fun demandes(from: Int, to: Int, depart: Int, before: IntRange? = null): List<Double> {
        val out = ArrayList<Double>()
        var asked: Long? = null
        for (now in from * 60L..to * 60L step 30) {
            if (!LivePace.due(now, asked, depart * 60L, before?.let { it.first * 60L..it.last * 60L })) continue
            asked = now
            out += now / 60.0
        }
        return out
    }

    @Test
    fun une_heure_de_train_puis_une_correspondance() {
        // Train de 0 à 60 min, correspondance à 75 min.
        val d = demandes(0, 74, 75, 0..60)
        // À l'ouverture, à la moitié, puis toutes les 2 min à partir de 10 min avant l'arrivée.
        assertEquals(listOf(0.0, 30.0, 50.0, 52.0, 54.0), d.take(5))
        // Toutes les 30 s dans les 10 dernières minutes.
        assertEquals((130..148).map { it / 2.0 }, d.filter { it >= 65 })
    }

    @Test
    fun premier_depart() {
        assertEquals(listOf(0.0, 10.0, 20.0, 30.0, 40.0, 42.0), demandes(0, 43, 100))
        assertEquals(listOf(0.0, 0.5, 1.0), demandes(0, 1, 5))
    }

    @Test
    fun depart_passe() {
        // 30 s jusqu'à 2 min après l'heure, 2 min ensuite, plus rien après 10 min.
        assertEquals(listOf(0.0, 0.5, 1.0, 1.5, 2.0, 4.0, 6.0, 8.0, 10.0), demandes(0, 60, 0))
    }

    @Test
    fun trajet_court_avant_la_correspondance() {
        // 8 min de métro : la correspondance est déjà proche.
        assertEquals(listOf(0.0, 2.0, 4.0, 4.5, 5.0), demandes(0, 5, 14, 0..8))
    }
}
