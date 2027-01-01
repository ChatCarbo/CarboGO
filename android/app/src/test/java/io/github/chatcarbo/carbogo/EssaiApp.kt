package io.github.chatcarbo.carbogo

import android.app.Application

/**
 * App de tous les essais (robolectric.properties) : rien n'est téléchargé chez GitHub. Sinon, les vrais
 * horaires publiés arrivaient en plein essai, et un essai fini pouvait encore interroger le serveur
 * local du suivant. Un essai qui télécharge donne son propre serveur à [DataUpdater.dataUrl].
 */
class EssaiApp : Application() {
    init {
        DataUpdater.dataUrl = ""
    }
}
