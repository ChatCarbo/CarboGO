package io.github.chatcarbo.carbogo

import androidx.core.view.WindowCompat
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** L'app est claire : l'heure et la batterie restent lisibles quand le téléphone est en thème sombre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-night-xhdpi")
class BarreEtatTest {
    @Test
    fun `heure et batterie en sombre même en thème sombre`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertTrue(WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightStatusBars)
    }
}
