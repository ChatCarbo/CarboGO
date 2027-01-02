package io.github.chatcarbo.carbogo

import android.location.Location
import android.location.LocationListener
import android.os.Bundle

/** Pourquoi la position manque, à dire sur l'accueil. */
enum class LocationIssue {
    /** Localisation coupée dans les réglages d'Android. */
    OFF,

    /** Pas de localisation par le réseau : le GPS seul met jusqu'à quelques minutes. */
    GPS_ONLY,

    NOT_FOUND,
}

/** Recherche d'une position : assez pour un premier calage du GPS sans aide du réseau. */
internal const val SEARCH_MS = 3 * 60_000L

/** Après une première réponse, le temps d'en avoir une plus précise. */
internal const val REFINE_MS = 20_000L

/** Assez précis pour ne plus chercher. */
internal const val GOOD_M = 20f

/** Une position reste meilleure qu'une plus vague arrivée dans ce délai et qui ne la contredit pas. */
internal const val PRECISE_MS = 2 * 60_000L

/** Écart entre la position utilisée et la position relue qui fait refaire la recherche. */
internal const val MOVED_M = 100.0

/**
 * Écoute des positions. Avant Android 11, les autres méthodes n'ont pas de corps par défaut :
 * une simple lambda planterait quand Android les appelle (GPS coupé ou perdu).
 */
internal class FixListener(private val onFix: (Location) -> Unit) : LocationListener {
    override fun onLocationChanged(location: Location) = onFix(location)

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    @Deprecated("Appelée par Android 9 et moins")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
}
