package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.badgeLines
import io.github.chatcarbo.carbogo.ui.badgeText
import io.github.chatcarbo.carbogo.ui.bookingSite
import io.github.chatcarbo.carbogo.ui.lineLabel
import io.github.chatcarbo.carbogo.ui.lineTitle
import io.github.chatcarbo.carbogo.ui.networkLabel
import io.github.chatcarbo.carbogo.ui.terRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** « TER P13 » à Épernon ne disait rien au voyageur (ChatCarbo, 23/12) : « TER » et le parcours. */
class NomsTerTest {
    private fun ligne(idx: UInt, court: String, long: String, mode: UInt, reseau: String = "TER") =
        LineInfo(idx, "l$idx", court, long, mode, 0u, 0u, false, reseau, false)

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

    /** Trenitalia, FlixBus et Corsica Linea se réservent chacun sur leur site, pas sur SNCF Connect. */
    @Test
    fun les_autres_compagnies_ont_leur_site() {
        val train = ligne(1u, "Trenitalia", "Paris-Gare-de-Lyon - Marseille-St-Charles", MODE_TGV, "Trenitalia")
        assertEquals("Trenitalia", badgeText(train))
        assertEquals("Trenitalia", bookingSite(train)?.first)
        val car = ligne(2u, "FlixBus 710", "Paris-Lyon-Marseille", 8u, "FlixBus")
        assertEquals("FlixBus 710", badgeText(car))
        assertEquals("FlixBus 710", lineLabel(car))
        assertEquals("FlixBus", bookingSite(car)?.first)
        val bateau = ligne(3u, "Corsica Linea", "Lignes Corse <--> Continent DSP", 10u, "Corsica Linea")
        assertEquals("Corsica Linea", badgeText(bateau))
        assertEquals("Corsica Linea", bookingSite(bateau)?.first)
        assertEquals("SNCF Connect", bookingSite(ligne(4u, "OUIGO", "Paris - Lyon", MODE_TGV, "OUIGO"))?.first)
        assertNull(bookingSite(ligne(5u, "2.10", "Vendôme - Paris", 8u, "Rémi")))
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
    fun noms_des_bateaux() {
        val navibus = ligne(1u, "N1", "Trentemoult Sablières - Gare Maritime", 10u, "Naolib")
        assertEquals("Bateau N1", badgeText(navibus))
        assertEquals("Bateau N1", lineLabel(navibus))
        assertEquals("Le Passeur", badgeText(ligne(2u, "PASSEUR", "Le Passeur", 10u, "Yélo")))
        assertEquals("Calypso", badgeText(ligne(3u, "Calypso", "Navette Calypso", 10u, "Astuce")))
    }
}
