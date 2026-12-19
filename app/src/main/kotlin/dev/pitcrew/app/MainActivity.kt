package dev.pitcrew.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.pitcrew.app.ui.PitcrewApp
import dev.pitcrew.app.ui.theme.PitcrewTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as PitcrewApplication).container
        setContent {
            PitcrewTheme {
                PitcrewApp(container)
            }
        }
    }
}
