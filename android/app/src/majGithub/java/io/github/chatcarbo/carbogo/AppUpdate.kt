package io.github.chatcarbo.carbogo

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Numéro d'une version stable : « 2.1.0 ». Les préversions n'en ont pas. */
internal data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val FORM = Regex("""(\d{1,6})\.(\d{1,6})\.(\d{1,6})""")
        fun of(s: String?): AppVersion? = s?.let(FORM::matchEntire)?.destructured?.let { (a, b, c) -> AppVersion(a.toInt(), b.toInt(), c.toInt()) }
    }
}

/**
 * Version GitHub : dernière version publiée, lue dans les tags du dépôt (publier une version crée
 * le sien). Au plus une lecture par 20 h ; seule l'adresse IP est vue par GitHub.
 */
internal class AppUpdate(context: Context) {
    private val sp = context.getSharedPreferences("maj", Context.MODE_PRIVATE)

    /** Version à proposer maintenant, ou null. Bloquant. */
    fun toOffer(current: String, now: Long = System.currentTimeMillis()): AppVersion? {
        val mine = AppVersion.of(current) ?: return null
        if (now - sp.getLong("checked_at", 0L) > AGAIN_MS) {
            // Sans réseau, la réponse précédente sert encore.
            runCatching { latest(fetch()) }.getOrNull()?.let {
                sp.edit().putString("latest", it.toString()).putLong("checked_at", now).apply()
            }
        }
        return AppVersion.of(sp.getString("latest", null))?.takeIf { it > mine && now - sp.getLong("asked_at", 0L) > AGAIN_MS }
    }

    /** Proposée : pas de nouveau message avant 20 h. */
    fun asked(now: Long = System.currentTimeMillis()) = sp.edit().putLong("asked_at", now).apply()

    private fun fetch(): String {
        val conn = URL(tagsUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "CarboGO")
            return conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val AGAIN_MS = 20 * 3_600_000L

        /** Les tests la remplacent par un serveur local. */
        @androidx.annotation.VisibleForTesting
        internal var tagsUrl = "https://api.github.com/repos/ChatCarbo/CarboGO/git/matching-refs/tags/v"

        /** La plus haute version stable de la liste des tags. */
        fun latest(json: String): AppVersion? {
            val refs = JSONArray(json)
            return (0 until refs.length()).mapNotNull { AppVersion.of(refs.getJSONObject(it).getString("ref").removePrefix("refs/tags/v")) }.maxOrNull()
        }

        fun page(v: AppVersion) = "https://github.com/ChatCarbo/CarboGO/releases/tag/v$v"
    }
}

/** À l'ouverture : message vers la page de la nouvelle version. */
@Composable
fun AppUpdatePrompt(ready: Boolean) {
    val context = LocalContext.current
    val updates = remember { AppUpdate(context.applicationContext) }
    var offer by remember { mutableStateOf<AppVersion?>(null) }
    LaunchedEffect(Unit) { offer = withContext(Dispatchers.IO) { updates.toOffer(BuildConfig.VERSION_NAME) } }
    val v = offer ?: return
    if (!ready) return
    val close = {
        updates.asked()
        offer = null
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(tr("Nouvelle version de CarboGO", "New version of CarboGO")) },
        text = {
            Text(
                tr("La version $v est sortie, tu as la ${BuildConfig.VERSION_NAME}. ", "Version $v is out, you have ${BuildConfig.VERSION_NAME}. ") +
                    tr("Télécharge-la sur GitHub, puis ouvre le fichier : tes favoris et tes réglages sont gardés.", "Download it from GitHub, then open the file: your favourites and settings are kept."),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                close()
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdate.page(v)))) }
            }) { Text(tr("Mettre à jour", "Update")) }
        },
        dismissButton = { TextButton(onClick = close) { Text(tr("Plus tard", "Later")) } },
    )
}
