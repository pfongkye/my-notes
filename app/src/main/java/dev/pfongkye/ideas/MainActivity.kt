package dev.pfongkye.ideas

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.pfongkye.ideas.ui.IdeasTheme
import dev.pfongkye.ideas.ui.MainScreen

class MainActivity : ComponentActivity() {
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
