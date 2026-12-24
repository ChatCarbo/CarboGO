package io.github.chatcarbo.carbogo

import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** CO₂ économisé, succès, bilan du soir et sauvegarde. */
internal class RecordsPart(ctx: PlannerContext) : PlannerPart(ctx) {
    fun openCo2() {
        val today = LocalDate.now(LOCAL_ZONE)
        state.update { it.copy(screen = Screen.CO2, co2 = ledger.stats(today), today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    fun setCo2YearView(year: Boolean) = state.update { it.copy(co2YearView = year) }

    fun resetCo2() {
        ledger.clear()
        val today = LocalDate.now(LOCAL_ZONE)
        state.update { it.copy(co2 = ledger.stats(today), today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    /** Écran « Compteur de prout » : bilan du jour. */
    fun openPets() {
        val today = LocalDate.now(LOCAL_ZONE)
        state.update { it.copy(screen = Screen.PETS, today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    fun openAchievements() {
        val today = LocalDate.now(LOCAL_ZONE)
        ledger.unlockNew(today)
        state.update { it.copy(screen = Screen.ACHIEVEMENTS, achievements = ledger.achievements(today)) }
    }

    /** Ouverture depuis une notification (bilan du soir ou succès). */
    fun openFromNotification(target: String?) {
        when (target) {
            Notifier.OPEN_PETS -> openPets()
            Notifier.OPEN_ACHIEVEMENTS -> openAchievements()
        }
    }

    /** Écrit la sauvegarde dans le fichier choisi par l'utilisateur. */
    fun exportData(uri: android.net.Uri) {
        val c = core ?: return
        scope.launch {
            val note = withContext(Dispatchers.IO) {
                try {
                    val text = Backup.export(c, prefs, ledger)
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                        ?: throw java.io.IOException("fichier inaccessible")
                    "Données exportées"
                } catch (e: Exception) {
                    "Export impossible : ${e.message ?: e}"
                }
            }
            state.update { it.copy(backupNote = note) }
        }
    }

    /** Fusionne la sauvegarde choisie avec les données du téléphone. */
    fun importData(uri: android.net.Uri) {
        if (core == null) return
        scope.launch {
            val today = LocalDate.now(LOCAL_ZONE)
            val note = withContext(Dispatchers.IO) {
                try {
                    val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            buf.write(chunk, 0, n)
                            if (buf.size() > Backup.MAX_BYTES) throw IllegalArgumentException("fichier trop gros")
                        }
                        buf.toByteArray()
                    } ?: throw java.io.IOException("fichier inaccessible")
                    val text = String(bytes)
                    // Les favoris d'une région ne se retrouvent qu'une fois ses horaires installés.
                    val regionsReady = withContext(Dispatchers.Main) {
                        state.update { it.copy(backupNote = "Import en cours…") }
                        regions.addForAreas(Backup.areas(text))
                    }
                    val c = core ?: throw IllegalStateException("horaires absents")
                    Backup.import(c, prefs, ledger, text, today).text() +
                        if (regionsReady) "" else " Une région n'a pas pu être ajoutée : connectez-vous à Internet et recommencez l'import."
                } catch (e: Exception) {
                    "Import impossible : ${e.message ?: e}"
                }
            }
            state.update {
                it.copy(
                    backupNote = note,
                    places = prefs.places,
                    trips = prefs.trips,
                    avoidModes = prefs.avoidModes,
                    avoidLines = prefs.avoidLines,
                    avoidStations = prefs.avoidStations,
                    sort = sortModeOf(prefs.sort) ?: it.sort,
                    cowUnit = prefs.cowUnit,
                    evening = prefs.evening,
                    eveningHour = prefs.eveningHour,
                    achievementNotif = prefs.achievementNotif,
                    dataMobile = prefs.dataMobile,
                    co2 = ledger.stats(today),
                    today = ledger.day(today),
                    achievements = ledger.achievements(today),
                )
            }
            Notifier.scheduleEvening(app)
        }
    }

    fun setCowUnit(on: Boolean) {
        prefs.cowUnit = on
        state.update { it.copy(cowUnit = on) }
    }

    fun setAchievementNotif(on: Boolean) {
        prefs.achievementNotif = on
        state.update { it.copy(achievementNotif = on) }
    }

    fun setEvening(on: Boolean) {
        prefs.evening = on
        state.update { it.copy(evening = on) }
        Notifier.scheduleEvening(app)
    }

    fun setEveningHour(hour: Int) {
        prefs.eveningHour = hour
        state.update { it.copy(eveningHour = hour) }
        if (ledger.day(LocalDate.now(LOCAL_ZONE)).trips.isNotEmpty()) Notifier.scheduleEvening(app)
    }
}
