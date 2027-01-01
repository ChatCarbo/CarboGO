package io.github.chatcarbo.carbogo

import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** CO₂ économisé, succès, gares visitées et sauvegarde. */
internal class RecordsPart(ctx: PlannerContext) : PlannerPart(ctx) {
    fun openCo2() {
        val today = LocalDate.now(LOCAL_ZONE)
        state.update { it.copy(screen = Screen.CO2, co2 = ledger.stats(today), today = ledger.day(today), achievements = ledger.achievements(today), visited = visited.all()) }
    }

    fun setCo2YearView(year: Boolean) = state.update { it.copy(co2YearView = year) }

    fun resetCo2() {
        ledger.clear()
        val today = LocalDate.now(LOCAL_ZONE)
        state.update { it.copy(co2 = ledger.stats(today), today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    fun clearVisited() {
        visited.clear()
        state.update { it.copy(visited = emptyList()) }
    }

    /** Écran « Compteur de prout » : bilan du jour, avec l'unité ludique seulement. */
    fun openPets() {
        val today = LocalDate.now(LOCAL_ZONE)
        state.update { it.copy(screen = Screen.PETS, today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    fun openAchievements() {
        val today = LocalDate.now(LOCAL_ZONE)
        ledger.unlockNew(today)
        state.update { it.copy(screen = Screen.ACHIEVEMENTS, achievements = ledger.achievements(today)) }
    }

    /** Ouverture depuis un rappel de départ, ou une notification de succès (sans l'unité ludique, « Mon CO₂ » seulement). */
    fun openFromNotification(target: String?) {
        if (target?.startsWith(Reminders.OPEN) == true) return reminders.open(target.removePrefix(Reminders.OPEN))
        if (target == Notifier.OPEN_ACHIEVEMENTS) {
            if (prefs.cowUnit) openAchievements() else openCo2()
        }
    }

    /** Écrit la sauvegarde dans le fichier choisi par l'utilisateur. */
    fun exportData(uri: android.net.Uri) {
        val c = core ?: return
        scope.launch {
            val note = withContext(Dispatchers.IO) {
                try {
                    val text = Backup.export(c, prefs, ledger, visited)
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                        ?: throw java.io.IOException(tr("fichier inaccessible", "file not accessible"))
                    tr("Données exportées", "Data exported")
                } catch (e: Exception) {
                    tr("Export impossible : ${e.message ?: e}", "Export failed: ${e.message ?: e}")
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
                            if (buf.size() > Backup.MAX_BYTES) throw IllegalArgumentException(tr("fichier trop gros", "file too large"))
                        }
                        buf.toByteArray()
                    } ?: throw java.io.IOException(tr("fichier inaccessible", "file not accessible"))
                    val text = String(bytes)
                    // Les favoris d'une région ne se retrouvent qu'une fois ses horaires installés.
                    val regionsReady = withContext(Dispatchers.Main) {
                        state.update { it.copy(backupNote = tr("Import en cours…", "Importing…")) }
                        regions.addForAreas(Backup.areas(text))
                    }
                    val c = core ?: throw IllegalStateException(tr("horaires absents", "timetables missing"))
                    Backup.import(c, prefs, ledger, visited, text, today).text() +
                        if (regionsReady) "" else tr(" Une région n'a pas pu être ajoutée : connecte-toi à Internet et recommence l'import.", " A region could not be added: connect to the Internet and import again.")
                } catch (e: Exception) {
                    tr("Import impossible : ${e.message ?: e}", "Import failed: ${e.message ?: e}")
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
                    bikeKind = prefs.bikeKind,
                    achievementNotif = prefs.achievementNotif,
                    dataMobile = prefs.dataMobile,
                    regionalLive = prefs.regionalLive,
                    rainOn = prefs.rain,
                    walkPace = prefs.walkPace,
                    avoidSteps = prefs.avoidSteps,
                    co2 = ledger.stats(today),
                    today = ledger.day(today),
                    achievements = ledger.achievements(today),
                    visited = visited.all(),
                )
            }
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
}
