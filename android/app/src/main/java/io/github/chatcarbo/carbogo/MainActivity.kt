package io.github.chatcarbo.carbogo

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme

class MainActivity : ComponentActivity() {
    private val vm: PlannerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Écran de démarrage (logo) affiché jusqu'à l'ouverture des données.
        installSplashScreen().setKeepOnScreenCondition { vm.state.value.loading }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
