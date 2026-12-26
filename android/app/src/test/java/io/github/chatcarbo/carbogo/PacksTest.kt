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

    private fun pack(id: String, required: Boolean = false, needs: String = "", format: Int = 3, from: String = "2027-01-11", net: String = "n.zst", stops: Boolean = false, name: String = id) =
        """{"id":"$id","name":"$name","required":$required,"depends_on":[$needs],"format":$format,"version":"v",
            "dataset_id":"1","valid_from":"$from","valid_until":"2027-01-24","files":{"network":${file(net)},
            "timetable":${file("t.zst")}${if (stops && !required) ""","stops":${file("s.zst")}""" else ""}}${if (stops && required) ""","stops":${file("i.zst")}""" else ""},"size_bytes":8,"attribution":["Source $id"]}"""

    private fun manifest(vararg packs: String, schema: Int = 2) =
        DataManifest.parse("""{"version":"1","schema_version":$schema,"generated_at":"2027-01-10T08:00:00Z","packs":[${packs.joinToString(",")}]}""")

    private val all = manifest(pack("fr-trains"), pack("fr-cvl", needs = "\"fr-trains\"", stops = true, name = "Hauts-de-France, villes (Lille…)"), pack("fr-idfm", required = true, stops = true))!!

    @Test
    fun `les trains toujours, une region seulement si elle a servi`() {
        val ids = { regions: Set<String> -> CarboData.wanted(all.packs, regions).map { it.id } }
        assertEquals(listOf("fr-trains"), ids(emptySet()))
        assertEquals(listOf("fr-trains", "fr-cvl"), ids(setOf("fr-cvl", "fr-nor")))
        // L'Île-de-France est une région, mais la fusion part d'elle.
        assertEquals(listOf("fr-idfm", "fr-trains", "fr-cvl"), ids(setOf("fr-cvl", "fr-idfm")))
        assertEquals("i.zst", all.pack("fr-idfm")!!.stops!!.compressedName)
        assertEquals(emptyList<PackInfo>(), CarboData.wanted(all.packs.filter { it.onDemand }, setOf("fr-cvl")))
        assertEquals("Hauts-de-France", all.pack("fr-cvl")!!.regionName)
    }

    @Test
    fun `une region qui n'est plus publiee finit par disparaitre`() {
        val used = setOf("fr-cvl", "fr-idfm")
        val base = manifest(pack("fr-trains", from = "2027-01-24"))!!.packs[0]
        val regions = all.packs.filter { it.onDemand }
        assertEquals(3, CarboData.wanted(regions + base, used).size)
        val later = manifest(pack("fr-trains", from = "2027-01-25"))!!.packs[0]
        assertEquals(listOf("fr-trains"), CarboData.wanted(regions + later, used).map { it.id })
    }

    @Test
    fun `un manifeste relu garde tout, date de construction comprise`() {
        val again = DataManifest.parse(all.toJson())!!
        assertEquals(all.packs.map { it.copy(raw = "") }, again.packs.map { it.copy(raw = "") })
        assertEquals("2027-01-10T08:00:00Z", again.base!!.generatedAt)
        assertEquals(8L, again.base!!.downloadSize)
    }

    @Test
    fun `seuls les reseaux du manifeste sont verifies`() {
        assertEquals(emptyMap<String, LocalDate>(), all.base!!.verified)
        val m = manifest(pack("fr-trains").replace("\"size_bytes\"", "\"verified\":{\"TER\":\"2026-12-20\"},\"compared\":{\"OUIGO\":\"2026-12-26\"},\"verified_lines\":{\"a\":\"2026-12\",\"b\":\"2026-12-20\"},\"size_bytes\""))!!
        val ter = mapOf("TER" to LocalDate.of(2026, 12, 20))
        assertEquals(ter, m.base!!.verified)
        assertEquals(ter, DataManifest.parse(m.toJson())!!.base!!.verified)
        assertEquals(mapOf("a" to "décembre 2026", "b" to "20/12/2026"), DataManifest.parse(m.toJson())!!.base!!.verifiedLines)
        assertEquals(emptyMap<String, LocalDate>(), all.base!!.compared)
        assertEquals(mapOf("OUIGO" to LocalDate.of(2026, 12, 26)), DataManifest.parse(m.toJson())!!.base!!.compared)
    }

    @Test
    fun `le plus recent gagne`() {
        val newer = manifest(pack("fr-idfm", from = "2027-01-18"))!!.packs[0]
        assertTrue(newer.newerThan(all.base))
        assertFalse(all.base!!.newerThan(all.base))
        assertTrue(newer.newerThan(null))
    }

    @Test
    fun `format inconnu et noms de fichier dangereux refuses`() {
        assertEquals(emptyList<PackInfo>(), manifest(pack("fr-idfm", format = 4))!!.packs)
        assertNull(manifest(pack("fr-idfm"), schema = 1))
        assertNull(manifest(pack("fr-idfm", net = "../data/n.zst")))
        assertNull(manifest(pack("../data")))
        assertNull(DataManifest.parse("pas du JSON"))
    }

    @Test
    fun `un reseau sans horaires apres une date est nomme`() {
        val m = manifest(pack("fr-trains").replace("\"size_bytes\"", "\"ended\":{\"DK'Bus\":\"2026-12-31\"},\"size_bytes\""))!!
        val dk = m.base!!.ended
        assertEquals(mapOf("DK'Bus" to LocalDate.of(2026, 12, 31)), dk)
        assertNull(endedNote(dk, LocalDate.of(2026, 12, 31)))
        val gone = LocalDate.of(2027, 1, 1)
        assertEquals("DK'Bus : horaires non disponibles après le 31/12/2026. Le réseau n'a pas encore publié la suite.", endedNote(dk, gone))
        assertEquals(
            "Baïa, DK'Bus : horaires non disponibles après le 31/12/2026. Ces réseaux n'ont pas encore publié la suite.",
            endedNote(dk + ("Baïa" to LocalDate.of(2026, 12, 31)) + ("Tadao" to LocalDate.of(2027, 1, 3)), gone),
        )
        assertEquals(emptyMap<String, LocalDate>(), all.base!!.ended)
    }
}
