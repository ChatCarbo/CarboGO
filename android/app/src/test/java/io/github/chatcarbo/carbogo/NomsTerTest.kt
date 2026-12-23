package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.badgeLines
import io.github.chatcarbo.carbogo.ui.badgeText
import io.github.chatcarbo.carbogo.ui.lineLabel
import io.github.chatcarbo.carbogo.ui.lineTitle
import io.github.chatcarbo.carbogo.ui.networkLabel
import io.github.chatcarbo.carbogo.ui.sncfSearch
import io.github.chatcarbo.carbogo.ui.terRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** « TER P13 » à Épernon ne disait rien au voyageur (ChatCarbo, 23/12) : « TER » et le parcours. */
class NomsTerTest {
    private fun ligne(idx: UInt, court: String, long: String, mode: UInt, reseau: String = "TER") =
        LineInfo(idx, "l$idx", court, long, mode, 0u, 0u, false, reseau, false, false)

    @Test
    fun le_code_sncf_n_est_plus_le_nom_de_la_ligne() {
        val p13 = ligne(1u, "P13", "Paris - Chartres - Nogent le Rotrou", 6u)
        assertEquals("TER", badgeText(p13))
        assertEquals("TER", lineLabel(p13))
        assertEquals("TER Paris - Chartres - Nogent le Rotrou", lineTitle(p13))
        val car = ligne(2u, "P21", "Tours - Chinon", 8u)
        assertEquals("Car TER", badgeText(car))
        assertNull(networkLabel(car))
        assertEquals(listOf(p13, car), badgeLines(listOf(p13, ligne(3u, "C3", "Paris - Chartres", 6u), car)))
    }

    @Test
    fun parcours_lisibles() {
        fun nom(long: String) = terRoute(ligne(1u, "K1", long, 6u))
        assertEquals("Reims - Saint Dizier", nom("REIMS - SAINT DIZIER"))
        assertEquals("Caen - Coutances - Granville - Rennes", nom("CAEN- COUTANCES - GRANVILLE - RENNES"))
        assertEquals("Nancy - St Die des Vosges", nom("NANCY - ST DIE DES VOSGES"))
        assertEquals("Poitiers-Tours", nom("11. Poitiers-Tours"))
        assertEquals("CA TGV - Reims - Charleville - Sedan", nom("CA TGV - REIMS - CHARLEVILLE - SEDAN"))
        // Lignes d'Île-de-France Mobilités et cars sans nom : pas de parcours.
        assertNull(nom("TER Normandie"))
        assertNull(nom(""))
    }

    @Test
    fun les_autres_lignes_ne_changent_pas() {
        assertEquals("Transilien N", lineLabel(ligne(1u, "N", "N", 2u, "")))
        assertEquals("RER B", badgeText(ligne(1u, "B", "B", 1u, "")))
        val remi = ligne(1u, "2.10", "Vendôme - Paris", 8u, "Rémi")
        assertEquals("Car 2.10", badgeText(remi))
        assertEquals("Réseau Rémi", networkLabel(remi))
    }

    @Test
    fun les_tgv_portent_leur_marque_et_leur_parcours() {
        val metz = ligne(1u, "TGV INOUI", "Paris - Metz TGV", MODE_TGV, "TGV INOUI")
        assertEquals("TGV INOUI", badgeText(metz))
        assertEquals("TGV INOUI", lineLabel(metz))
        assertEquals("TGV INOUI Paris - Metz", lineTitle(metz))
        assertNull(networkLabel(metz))
        val ouigo = ligne(3u, "OUIGO", "Paris - Lyon", MODE_TGV, "OUIGO")
        val lille = ligne(2u, "TGV INOUI", "Paris - Lille", MODE_TGV, "TGV INOUI")
        assertEquals(listOf(metz, ouigo), badgeLines(listOf(metz, lille, ouigo)))
    }

    @Test
    fun phrase_pour_la_recherche_sncf_connect() {
        val lundi = LocalDate.of(2026, 12, 28)
        assertEquals("De Paris à Metz le 28 décembre à 18h40", sncfSearch("Gare de l'Est", "Metz", 0, 18 * 60 + 40, lundi))
        assertEquals("De Lyon Part Dieu à Paris le 1 janvier à 9h05", sncfSearch("Lyon Part Dieu", "Gare de Lyon", 4, 9 * 60 + 5, lundi))
        // Une course après minuit part le lendemain du jour de service.
        assertEquals("De Metz à Paris le 29 décembre à 0h10", sncfSearch("Metz", "Gare de l'Est", 0, 1450, lundi))
        assertNull(sncfSearch(null, "Metz", 0, 600, lundi))
    }
}
