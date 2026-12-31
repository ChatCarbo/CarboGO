package io.github.chatcarbo.carbogo

import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Premier démarrage : préparer les horaires prend plusieurs secondes sur un téléphone lent
 * (Meizu Note21, 24/12). La fenêtre doit se dessiner sans les attendre, sinon Android
 * affiche « L'application ne répond pas ».
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DemarrageTest {
    @Test
    fun `la fenêtre se dessine pendant la préparation des horaires`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertTrue("horaires en préparation", ViewModelProvider(activity)[PlannerViewModel::class.java].state.value.loading)
        // Vrai si quelque chose (l'écran de démarrage) retient la première image.
        val held = activity.findViewById<android.view.View>(android.R.id.content).viewTreeObserver.dispatchOnPreDraw()
        assertFalse("première image retenue", held)
    }

    /** L'app est toujours claire : icônes du système blanches illisibles, vu sur le téléphone le 24/12. */
    @Test
    @Config(sdk = [34], qualifiers = "fr-rFR-night")
    fun `heure et batterie lisibles quand le téléphone est en thème sombre`() {
        val window = Robolectric.buildActivity(MainActivity::class.java).create().get().window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        assertTrue("barre d'état", bars.isAppearanceLightStatusBars)
        assertTrue("barre de navigation", bars.isAppearanceLightNavigationBars)
    }
}
