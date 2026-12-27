package io.github.chatcarbo.carbogo

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

/**
 * Info trafic réelle du 27/12 à 9 h 20 (relais /traffic, extrait) : RER B interrompu entre Antony et
 * Le Guichet, que l'app proposait encore, avec un message plein de « &#233; ».
 */
class InterruptionsTest {
    private val now = ZonedDateTime.of(2026, 12, 27, 9, 20, 0, 0, PARIS)
    private val traffic = PrimParse.bulkDisruptions(
        JSONObject(javaClass.getResource("/trafic-20261227.json")!!.readText()), now,
    )

    /** Lignes de l'extrait, et gares prises par leur nom. */
    private val lines = traffic.lines.keys.sorted().withIndex().associate { (i, id) -> id to i.toUInt() }
    private val names = ArrayList<String>()
    private val all = Interruptions.of(traffic, lines) { _, stop ->
        if (stop.name !in names) names += stop.name
        names.indexOf(stop.name).toUInt()
    }

    private fun effects(title: String): List<Effect> = traffic.lines.flatMap { (id, impacts) ->
        impacts.filter { title in traffic.disruptions.getValue(it.disruptionId).title }
            .map { Interruptions.effect(traffic.disruptions.getValue(it.disruptionId), it, id) }
    }

    private fun sections(lineId: String) = all.filter { it.line == lines[lineId] }.mapNotNull { it.section }
        .map { names[it.fromStation.toInt()] to names[it.toStation.toInt()] }.toSet()

    @Test
    fun `le RER B est coupé entre Antony et Le Guichet, et seulement là`() {
        assertEquals(listOf(Effect.SECTION), effects("Interruption Antony"))
        val b = all.filter { "Interruption Antony" in it.disruption.title }
        assertEquals(2, b.size)
        assertTrue(b.all { it.cut && !it.section!!.through })
        assertTrue(sections(RER_B).containsAll(listOf("Antony" to "Le Guichet", "Le Guichet" to "Antony")))
        // La ligne roule ailleurs : perturbée, pas interrompue.
        assertEquals(Severity.DISTURBED, Closures.lineSeverity(traffic, RER_B, now))
    }

    @Test
    fun `le tram T9 est coupé là où le texte le dit, pas là où il roule mal`() {
        assertEquals(listOf(Effect.NONE, Effect.SECTION), effects("Tram T9").sortedByDescending { it.name == "NONE" })
        assertEquals(setOf("Porte de Choisy" to "Musée MAC VAL", "Musée MAC VAL" to "Porte de Choisy"), sections("IDFM:C02317"))
        assertEquals(Severity.DISTURBED, Closures.lineSeverity(traffic, "IDFM:C02317", now))
    }

    @Test
    fun `une ligne entière interrompue l'est aux heures annoncées`() {
        assertEquals(listOf(Effect.LINE), effects("Bus 357"))
        assertEquals(listOf(Effect.LINE), effects("Tramway T14"))
        assertEquals(listOf(Effect.LINE), effects("Métro 12"))
        assertEquals(Severity.BLOCKING, Closures.lineSeverity(traffic, "IDFM:C02891", now))
        val t14 = all.single { "T14" in it.disruption.title }.disruption
        assertFalse(t14.activeAt("20261227T092000"))
        assertTrue(t14.activeAt("20261227T120000"))
    }

    @Test
    fun `un bus dévié passe encore, sans ses arrêts du milieu`() {
        assertEquals(setOf(Effect.DETOUR), effects("Bus 182").toSet())
        assertTrue(all.filter { "Bus 182" in it.disruption.title }.all { it.section!!.through && !it.cut })
        assertEquals(Severity.DISTURBED, Closures.lineSeverity(traffic, "IDFM:C01203", now))
        // Un arrêt reporté ou une déviation n'interrompent pas la ligne.
        assertEquals(listOf(Effect.NONE), effects("Arrêt Reporté"))
        assertEquals(setOf(Effect.NONE), effects("Licorne").toSet())
    }

    @Test
    fun `les travaux déjà dans les horaires et l'offre réduite ne coupent rien`() {
        assertEquals(listOf(Effect.NONE), effects("Ligne J : Conflans"))
        assertEquals(setOf(Effect.NONE), effects("adaptation de l’offre").toSet())
    }

    @Test
    fun `les accents du message sont lisibles`() {
        val d = traffic.disruptions.values.single { "Interruption Antony" in it.title }
        assertTrue(d.message, d.message.startsWith("Trafic interrompu entre Antony et Le Guichet et perturbé sur le reste de la ligne jusqu'à nouvel ordre."))
        assertEquals("RER B: Interruption Antony <> Le Guichet et perturbations", d.title)
        assertTrue("La Croix de Berny <> Massy-Palaiseau" in d.message)
        assertTrue(traffic.disruptions.values.none { Regex("&#?\\w+;").containsMatchIn(it.title + it.message) })
        assertEquals("L’été à Orsay… 5 € « œuvre » & <b>", PrimParse.plainText("<p>L&#8217;&#xE9;t&eacute; &agrave; Orsay&hellip;&nbsp;5 &euro; &laquo; &oelig;uvre &raquo; &amp; &lt;b&gt;</p>"))
        assertEquals("&inconnu; &lt;", PrimParse.plainText("&inconnu; &amp;lt;"))
    }

    @Test
    fun `texte des interruptions`() {
        fun d(sev: Severity, msg: String, vararg s: Pair<String, String>) = Disruption(
            "x", sev, null, "", msg, emptyList(), s.map { (a, b) -> PrimSection(RER_B, PrimStop(null, a), PrimStop(null, b)) },
        )
        val whole = LineImpact("x", true, emptyList())
        fun effect(d: Disruption) = Interruptions.effect(d, whole, RER_B)
        val ab = "Antony" to "Le Guichet"
        assertEquals(Effect.NONE, effect(d(Severity.DISTURBED, "Trafic perturbé entre Antony et Le Guichet.", ab)))
        assertEquals(Effect.NONE, effect(d(Severity.DISTURBED, "Le trafic, interrompu entre Antony et Le Guichet, reprend progressivement.", ab)))
        assertEquals(Effect.SECTION, effect(d(Severity.DISTURBED, "Le trafic est interrompu entre :\n- Antony <> Le Guichet", ab)))
        // Tronçon annoncé sans gares reconnues par PRIM : la ligne reste, son trajet passe à la fin.
        val partly = d(Severity.BLOCKING, "Trafic interrompu entre Antony et Le Guichet.")
        assertEquals(Effect.NONE, effect(partly))
        assertTrue(Interruptions.partlyCut(partly))
        assertFalse(Interruptions.partlyCut(d(Severity.BLOCKING, "Trafic interrompu entre 11h10 et 13h00.")))
    }

    private companion object {
        const val RER_B = "IDFM:C01743"
    }
}
