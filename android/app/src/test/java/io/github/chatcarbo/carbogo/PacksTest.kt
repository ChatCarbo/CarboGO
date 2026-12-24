package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Manifeste des paquets régionaux (V2) et choix des régions. */
class PacksTest {
    private fun file(name: String) =
        """{"name":"x","size":10,"compressed_name":"$name","compressed_size":4,"sha256":"aa","compressed_sha256":"bb"}"""

    private fun pack(id: String, required: Boolean = false, needs: String = "", format: Int = 3, from: String = "2027-01-11", net: String = "n.zst") =
        """{"id":"$id","name":"$id","required":$required,"depends_on":[$needs],"format":$format,"version":"v",
            "dataset_id":"1","valid_from":"$from","valid_until":"2027-01-24","files":{"network":${file(net)},
            "timetable":${file("t.zst")}},"size_bytes":8,"attribution":["Source $id"]}"""

    private fun manifest(vararg packs: String, schema: Int = 2) =
        DataManifest.parse("""{"version":"1","schema_version":$schema,"generated_at":"2027-01-10T08:00:00Z","packs":[${packs.joinToString(",")}]}""")

    private val all = manifest(pack("fr-trains"), pack("fr-cvl", needs = "\"fr-trains\""), pack("fr-idfm", required = true))!!

    @Test
    fun `le socle d'abord, une region amene ses dependances`() {
        assertEquals(listOf("fr-idfm"), CarboData.wantedIds(all.packs, emptySet()))
        assertEquals(listOf("fr-idfm", "fr-trains"), CarboData.wantedIds(all.packs, setOf("fr-trains")))
        assertEquals(listOf("fr-idfm", "fr-trains", "fr-cvl"), CarboData.wantedIds(all.packs, setOf("fr-cvl")))
        // Région disparue du manifeste : ignorée.
        assertEquals(listOf("fr-idfm"), CarboData.wantedIds(all.packs, setOf("fr-xx")))
    }

    @Test
    fun `un manifeste relu garde tout, date de construction comprise`() {
        val again = DataManifest.parse(all.toJson())!!
        assertEquals(all.packs.map { it.copy(raw = "") }, again.packs.map { it.copy(raw = "") })
        assertEquals("2027-01-10T08:00:00Z", again.base!!.generatedAt)
        assertEquals(8L, again.base!!.downloadSize)
    }

    @Test
    fun `le plus recent gagne`() {
        val newer = manifest(pack("fr-idfm", from = "2027-01-18"))!!.packs[0]
        assertTrue(newer.newerThan(all.base))
        assertFalse(all.base!!.newerThan(all.base))
        assertTrue(newer.newerThan(null))
    }

    @Test
    fun `une region absente ou perimee se telecharge avant d'etre ajoutee`() {
        val ids = listOf("fr-idfm", "fr-trains", "fr-cvl")
        val last = LocalDate.parse("2027-01-24")
        assertFalse(CarboData.mustDownload(ids, all.packs, last))
        assertTrue(CarboData.mustDownload(ids, all.packs, last.plusDays(1)))
        assertTrue(CarboData.mustDownload(ids, all.packs.filter { it.id != "fr-cvl" }, last))
        // L'Île-de-France périmée n'empêche pas de choisir ses régions.
        assertFalse(CarboData.mustDownload(listOf("fr-idfm"), all.packs, last.plusDays(1)))
    }

    @Test
    fun `format inconnu et noms de fichier dangereux refuses`() {
        assertEquals(emptyList<PackInfo>(), manifest(pack("fr-idfm", format = 4))!!.packs)
        assertNull(manifest(pack("fr-idfm"), schema = 1))
        assertNull(manifest(pack("fr-idfm", net = "../data/n.zst")))
        assertNull(manifest(pack("../data")))
        assertNull(DataManifest.parse("pas du JSON"))
    }
}
