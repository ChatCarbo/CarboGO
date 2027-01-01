package io.github.chatcarbo.carbogo

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Réglage de la langue ; [AUTO] suit le téléphone : français s'il est en français, sinon anglais. */
enum class LangChoice(val code: String) { AUTO("auto"), FR("fr"), EN("en") }

/**
 * Langue de l'app. Chaque texte est écrit dans les deux langues là où il s'affiche, avec [tr] :
 * beaucoup sont composés hors des écrans (guidage, notifications, erreurs), sans ressources Android.
 */
object Lang {
    /** Lu par les écrans : un changement de langue les redessine. Français par défaut. */
    var en: Boolean by mutableStateOf(false)
        private set

    fun isEnglish(choice: LangChoice, phoneLanguage: String): Boolean = when (choice) {
        LangChoice.FR -> false
        LangChoice.EN -> true
        LangChoice.AUTO -> phoneLanguage != "fr"
    }

    /** Applique le réglage enregistré ; vrai si la langue a changé. */
    fun apply(context: Context): Boolean {
        val app = context.applicationContext ?: context
        val now = isEnglish(Prefs(app).lang, app.resources.configuration.locales[0].language)
        return (now != en).also { en = now }
    }

    /** Contexte dans la langue de l'app, pour les fenêtres d'Android (choix de l'heure et du jour). */
    fun wrap(base: Context): Context {
        val phone = base.resources.configuration.locales[0]
        val want = if (isEnglish(Prefs(base).lang, phone.language)) "en" else "fr"
        if (phone.language == want) return base
        val conf = Configuration(base.resources.configuration)
        conf.setLocale(Locale.Builder().setLanguage(want).setRegion(phone.country.takeIf { it.length == 2 } ?: "FR").build())
        return base.createConfigurationContext(conf)
    }

    /** Pour les nombres : virgule en français, point en anglais. */
    val numbers: Locale get() = if (en) Locale.UK else Locale.FRANCE
}

/** Le texte dans la langue de l'app. */
fun tr(fr: String, en: String): String = if (Lang.en) en else fr

private val EN_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** « 05/01 », ou « 5 Jan » en anglais, où 05/01 peut se lire « 1er mai ». */
fun shortDate(d: LocalDate): String =
    if (Lang.en) d.format(EN_DAY) else "%02d/%02d".format(d.dayOfMonth, d.monthValue)

private val FULL_DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val FULL_DAY_EN = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** « 05/01/2027 », ou « 5 Jan 2027 ». */
fun fullDate(d: LocalDate): String = d.format(if (Lang.en) FULL_DAY_EN else FULL_DAY)

/** Nom d'un lieu favori : les deux noms proposés par l'app suivent la langue, les autres restent tels quels. */
fun placeLabel(label: String): String = when (label) {
    "Maison", "Home" -> tr("Maison", "Home")
    "Travail", "Work" -> tr("Travail", "Work")
    else -> label
}

fun isHomePlace(label: String): Boolean = label == "Maison" || label == "Home"
