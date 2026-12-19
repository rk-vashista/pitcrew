package dev.pitcrew.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.ui.navigation.PitcrewNavHost
import dev.pitcrew.app.ui.onboarding.OnboardingRoute
import dev.pitcrew.app.ui.theme.PitcrewTheme

/** Root of the UI: first-run onboarding until it is finished, then the main navigation graph. */
@Composable
fun PitcrewApp(container: AppContainer, modifier: Modifier = Modifier) {
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle()
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Crossfade(
            targetState = settings.onboardingComplete,
            animationSpec = PitcrewTheme.motion.micro(),
            label = "onboarding",
        ) { complete ->
            if (complete) PitcrewNavHost(container) else OnboardingRoute(container)
        }
    }
}
