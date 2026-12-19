package dev.pitcrew.app.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.data.SampleStarterStates
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.app.ui.components.PrimaryButton
import dev.pitcrew.app.ui.components.QuietButton
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing
import dev.pitcrew.core.settings.CarDevice

/** What the onboarding screens can ask for. */
@Stable
class OnboardingActions(
    val onBack: () -> Unit,
    val onNext: () -> Unit,
    val onRequest: (AppPermission) -> Unit,
    val onOpenAppInfo: () -> Unit,
    val onSelectListener: (String) -> Unit,
    val onSmarterThinker: (Boolean) -> Unit,
    val onDownloadCrew: () -> Unit,
    val onToggleCar: (CarDevice) -> Unit,
    /** Asks the system to add the tile and reports whether it was added. */
    val onAddTile: (onResult: (Boolean) -> Unit) -> Unit,
    val onFinish: () -> Unit,
    /** Permissions the system will no longer ask for. */
    val blocked: Set<AppPermission> = emptySet(),
) {
    companion object {
        val None = OnboardingActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})
    }
}

/** The first-run flow: a progress header, the current step and its actions. */
@Composable
fun OnboardingScreen(state: OnboardingUiState, actions: OnboardingActions, modifier: Modifier = Modifier) {
    val motion = PitcrewTheme.motion
    Column(modifier = modifier.fillMaxSize().safeDrawingPadding()) {
        OnboardingHeader(state.step, onBack = actions.onBack)
        AnimatedContent(
            targetState = state.step,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { fadeIn(motion.micro()) togetherWith fadeOut(motion.micro()) },
            label = "onboarding-step",
        ) { step ->
            // The state is read live inside the animation so a step keeps updating while it fades out.
            OnboardingStepContent(step, state, actions)
        }
        OnboardingBottomBar(state, actions)
    }
}

@Composable
private fun OnboardingHeader(step: OnboardingStep, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val total = OnboardingStep.entries.size
    val progress by animateFloatAsState((step.ordinal + 1f) / total, PitcrewTheme.motion.micro(), label = "progress")
    Column(modifier = modifier.padding(horizontal = Spacing.M, vertical = Spacing.Xs)) {
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.Xs), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(48.dp)) {
                if (!step.first) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.onboarding_back))
                    }
                }
            }
            Text(
                text = stringResource(R.string.onboarding_step_count, step.ordinal + 1, total),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Box(modifier = Modifier.size(48.dp))
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth(),
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun OnboardingBottomBar(state: OnboardingUiState, actions: OnboardingActions, modifier: Modifier = Modifier) {
    val action = primaryActionFor(state, actions.blocked)
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.L, vertical = Spacing.S),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.Xxs),
    ) {
        PrimaryButton(
            text = primaryLabel(state, action),
            onClick = {
                when (action) {
                    PrimaryAction.GetStarted, PrimaryAction.Continue -> actions.onNext()
                    PrimaryAction.DownloadCrew, PrimaryAction.RetryDownload -> actions.onDownloadCrew()
                    PrimaryAction.AllowPermission, PrimaryAction.OpenNotificationAccess ->
                        actions.onRequest(checkNotNull(state.step.permission))
                    PrimaryAction.OpenAppSettings -> actions.onOpenAppInfo()
                    PrimaryAction.Finish -> actions.onFinish()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        // Keeps the button from jumping when a step has nothing to skip.
        Box(modifier = Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
            if (canSkip(state)) {
                QuietButton(
                    text = stringResource(if (state.step == OnboardingStep.Crew) R.string.crew_step_skip else R.string.onboarding_not_now),
                    onClick = actions.onNext,
                )
            }
        }
    }
}

@Composable
private fun primaryLabel(state: OnboardingUiState, action: PrimaryAction): String = when (action) {
    PrimaryAction.GetStarted -> stringResource(R.string.welcome_get_started)
    PrimaryAction.DownloadCrew -> stringResource(R.string.crew_step_download, (state.crew.download as? StarterDownload.Idle)?.remaining.orEmpty())
    PrimaryAction.RetryDownload -> stringResource(R.string.crew_step_retry, (state.crew.download as? StarterDownload.Failed)?.remaining.orEmpty())
    PrimaryAction.Continue -> stringResource(
        if (state.crew.download is StarterDownload.InProgress && state.step == OnboardingStep.Crew) R.string.crew_step_continue_background else R.string.onboarding_continue,
    )
    PrimaryAction.OpenAppSettings -> stringResource(R.string.onboarding_open_app_settings)
    PrimaryAction.OpenNotificationAccess -> stringResource(R.string.access_open)
    PrimaryAction.Finish -> stringResource(R.string.done_finish)
    PrimaryAction.AllowPermission -> stringResource(
        when (state.step) {
            OnboardingStep.Microphone -> R.string.mic_allow
            OnboardingStep.Notifications -> R.string.notifications_allow
            OnboardingStep.Calls -> R.string.calls_allow
            else -> R.string.car_allow
        },
    )
}

private fun previewState(
    step: OnboardingStep,
    permissions: Set<AppPermission> = emptySet(),
    crew: StarterCrew = buildStarterCrew(SampleStarterStates, StarterSelection()),
) = OnboardingUiState(
    step = step,
    permissions = PermissionsState(permissions),
    crew = crew,
    pairedDevices = listOf(CarDevice("AA:BB", "Mazda Connect"), CarDevice("CC:DD", "Pixel Buds Pro")),
    selectedCars = setOf(CarDevice("AA:BB", "Mazda Connect")),
)

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun OnboardingWelcomePreview() {
    PitcrewTheme { OnboardingScreen(previewState(OnboardingStep.Welcome), OnboardingActions.None) }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun OnboardingCrewPreview() {
    PitcrewTheme { OnboardingScreen(previewState(OnboardingStep.Crew), OnboardingActions.None) }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun OnboardingAccessPreview() {
    PitcrewTheme { OnboardingScreen(previewState(OnboardingStep.NotificationAccess), OnboardingActions.None) }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun OnboardingMicGrantedPreview() {
    PitcrewTheme {
        OnboardingScreen(previewState(OnboardingStep.Microphone, setOf(AppPermission.Microphone)), OnboardingActions.None)
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun OnboardingCarPreview() {
    PitcrewTheme {
        OnboardingScreen(previewState(OnboardingStep.Car, setOf(AppPermission.Bluetooth)), OnboardingActions.None)
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun OnboardingDonePreview() {
    PitcrewTheme {
        OnboardingScreen(
            previewState(OnboardingStep.Done, setOf(AppPermission.Microphone, AppPermission.Notifications)),
            OnboardingActions.None,
        )
    }
}
