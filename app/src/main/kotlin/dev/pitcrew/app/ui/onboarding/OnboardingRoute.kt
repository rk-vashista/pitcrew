package dev.pitcrew.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pitcrew.app.R
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.system.SystemIntents
import dev.pitcrew.app.ui.permission.rememberPermissionActions

/**
 * Connects [OnboardingScreen] to its [OnboardingViewModel]. Permissions are read again every time the
 * app resumes, so a trip to system settings is picked up on return.
 */
@Composable
fun OnboardingRoute(container: AppContainer, modifier: Modifier = Modifier) {
    val viewModel: OnboardingViewModel = viewModel(factory = OnboardingViewModel.factory(container))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionActions = rememberPermissionActions(onChanged = viewModel::refresh)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    BackHandler(enabled = !state.step.first, onBack = viewModel::back)

    val blocked = permissionActions.blocked
    val actions = remember(viewModel, permissionActions, context, blocked, container) {
        OnboardingActions(
            onBack = viewModel::back,
            onNext = viewModel::next,
            onRequest = permissionActions::request,
            onOpenAppInfo = { SystemIntents.openAppInfo(context) },
            onDownloadCrew = viewModel::downloadCrew,
            onCustomize = {
                container.startOnCrew = true
                viewModel.finish()
            },
            onToggleCar = viewModel::toggleCar,
            onAddTile = { onResult -> SystemIntents.requestTile(context, R.string.tile_label, R.drawable.ic_directions_car, onResult) },
            onFinish = viewModel::finish,
            blocked = blocked,
        )
    }
    OnboardingScreen(state, actions, modifier)
}
