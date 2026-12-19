package dev.pitcrew.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.ui.navigation.PitcrewNavHost

/** Root of the UI: the themed surface that hosts the navigation graph. */
@Composable
fun PitcrewApp(container: AppContainer, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        PitcrewNavHost(container)
    }
}
