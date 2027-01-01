package io.github.chatcarbo.carbogo

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme

class MainActivity : ComponentActivity() {
    private val vm: PlannerViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Lang.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        // Le logo du système laisse la place dès la première image, sans attendre les horaires : tant
        // qu'il reste, la fenêtre ne se dessine pas, et Android propose de fermer l'app au bout de 5 s.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (Lang.apply(this)) vm.languageChanged()
        // L'app est toujours claire : heure et batterie en sombre, même si le téléphone est en thème sombre.
        val clear = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = clear, navigationBarStyle = clear)
        setContent {
            CarboGoTheme {
                CarboApp(vm)
            }
        }
        if (savedInstanceState == null) vm.openFromNotification(intent?.getStringExtra(Notifier.EXTRA_OPEN))
    }

    override fun onStart() {
        super.onStart()
        vm.setForeground(true)
    }

    override fun onStop() {
        vm.setForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.openFromNotification(intent.getStringExtra(Notifier.EXTRA_OPEN))
    }
}
