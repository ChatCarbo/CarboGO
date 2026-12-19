package io.github.chatcarbo.carbogo

/**
 * État d'un champ départ ou arrivée (retour terrain du 19/12) : vide, lieu
 * reconnu (champ vert, coche et nom exact du lieu), ou texte qui ne
 * correspond encore à aucun lieu (champ neutre, « Choisis dans la liste »).
 * La recherche ne part que lorsque les deux champs sont reconnus.
 */
sealed interface FieldStatus {
    data object Empty : FieldStatus
    data class Recognized(val name: String) : FieldStatus
    data object Unmatched : FieldStatus
}

/** `chosenName` : nom exact du lieu choisi dans la liste, null si aucun. */
fun fieldStatus(text: String, chosenName: String?): FieldStatus = when {
    chosenName != null -> FieldStatus.Recognized(chosenName)
    text.isBlank() -> FieldStatus.Empty
    else -> FieldStatus.Unmatched
}

/** La recherche d'itinéraires ne se lance que si départ et arrivée sont des lieux reconnus. */
fun canSearch(from: FieldStatus, to: FieldStatus): Boolean = from is FieldStatus.Recognized && to is FieldStatus.Recognized
