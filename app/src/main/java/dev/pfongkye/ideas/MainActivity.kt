package dev.pfongkye.ideas

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import dev.pfongkye.ideas.ui.IdeasTheme
import dev.pfongkye.ideas.ui.MainScreen

/** A [FragmentActivity] (a ComponentActivity) because BiometricPrompt, used by the lock of the saved details, needs one. */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IdeasTheme {
                MainScreen()
            }
        }
    }
}
