package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Manifeste des paquets régionaux (V2) et choix des régions. */
class PacksTest {
    private fun file(name: String) =
        """{"name":"x","size":10,"compressed_name":"$name","compressed_size":4,"sha256":"aa","compressed_sha256":"bb"}"""

    private fun pack(id: String, required: Boolean = false, needs: String = "", format: Int = 3, from: String = "2027-01-11", net: String = "n.zst", stops: Boolean = false, name: String = id) =
        """{"id":"$id","name":"$name","required":$required,"depends_on":[$needs],"format":$format,"version":"v",
            "dataset_id":"1","valid_from":"$from","valid_until":"2027-01-24","files":{"network":${file(net)},
            "timetable":${file("t.zst")}${if (stops) ""","stops":${file("s.zst")}""" else ""}},"size_bytes":8,"attribution":["Source $id"]}"""

    private fun manifest(vararg packs: String, schema: Int = 2) =
        DataManifest.parse("""{"version":"1","schema_version":$schema,"generated_at":"2027-01-10T08:00:00Z","packs":[${packs.joinToString(",")}]}""")

    private val all = manifest(pack("fr-trains"), pack("fr-cvl", needs = "\"fr-trains\"", stops = true, name = "Hauts-de-France, villes (Lille…)"), pack("fr-idfm", required = true))!!

    @Test
    fun `le socle et les trains toujours, une region seulement si elle a servi`() {
        assertEquals(listOf("fr-idfm", "fr-trains"), CarboData.wanted(all.packs, emptySet()).map { it.id })
        assertEquals(listOf("fr-idfm", "fr-trains", "fr-cvl"), CarboData.wanted(all.packs, setOf("fr-cvl", "fr-nor")).map { it.id })
        assertEquals(emptyList<PackInfo>(), CarboData.wanted(all.packs.filter { !it.required }, setOf("fr-cvl")))
        assertEquals("Hauts-de-France", all.pack("fr-cvl")!!.regionName)
    }

    @Test
    fun `une region qui n'est plus publiee finit par disparaitre`() {
        val base = manifest(pack("fr-idfm", required = true, from = "2027-01-24"))!!.packs[0]
        val regions = all.packs.filter { !it.required }
        assertEquals(3, CarboData.wanted(regions + base, setOf("fr-cvl")).size)
        val later = manifest(pack("fr-idfm", required = true, from = "2027-01-25"))!!.packs[0]
        assertEquals(listOf("fr-idfm"), CarboData.wanted(regions + later, setOf("fr-cvl")).map { it.id })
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
    fun `format inconnu et noms de fichier dangereux refuses`() {
        assertEquals(emptyList<PackInfo>(), manifest(pack("fr-idfm", format = 4))!!.packs)
        assertNull(manifest(pack("fr-idfm"), schema = 1))
        assertNull(manifest(pack("fr-idfm", net = "../data/n.zst")))
        assertNull(manifest(pack("../data")))
        assertNull(DataManifest.parse("pas du JSON"))
    }
}
