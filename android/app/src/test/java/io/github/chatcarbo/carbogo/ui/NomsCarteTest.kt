package io.github.chatcarbo.carbogo.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.style.expressions.Expression
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Noms de la carte en français : « 5e Arrondissement », pas « 5th Arrondissement » (retour du 28/12). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class NomsCarteTest {
    /** Champ de texte du style Liberty, tel quel. */
    private fun liberty(name: String) =
        """["case",["has","name:nonlatin"],["concat",["get","name:latin"],"\n",["get","name:nonlatin"]],["coalesce",["get","$name"],["get","name"]]]"""

    @Test
    fun `le nom anglais laisse la place au nom français`() {
        val read = Expression.raw(liberty("name_en"))
        val french = Expression.raw(frenchNames(read.toString()))
        assertArrayEquals(Expression.raw(liberty("name:fr")).toArray(), french.toArray())
    }

    @Test
    fun `un numéro de route ne change pas`() {
        val ref = """["to-string", ["get", "ref"]]"""
        assertEquals(ref, frenchNames(ref))
    }
}
