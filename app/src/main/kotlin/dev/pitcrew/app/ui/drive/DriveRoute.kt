package dev.pitcrew.app.ui.drive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.SystemIntents
import dev.pitcrew.app.ui.permission.rememberPermissionActions

/**
 * Connects [DriveScreen] to its [DriveViewModel]: asks for the microphone before starting a session,
 * keeps the screen on while driving, and sends each warning's "fix" to the right place.
 */
@Composable
fun DriveRoute(viewModel: DriveViewModel, onOpenCrew: () -> Unit, onOpenSettings: () -> Unit = {}, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val level = viewModel.micLevel.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var startWhenAllowed by remember { mutableStateOf(false) }
    val permissions = rememberPermissionActions(
        onChanged = {
            viewModel.refreshPermissions()
            // Start only for the tap that asked, and only if the dialog ended in "allow". A permission
            // granted later in system settings must never start a session by itself.
            if (startWhenAllowed) {
                startWhenAllowed = false
                if (viewModel.microphoneGranted()) viewModel.startDriving()
            }
        },
    )
    val micAllowed = state.warning != DriveWarning.MicrophoneOff

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermissions() }
    val view = LocalView.current
    DisposableEffect(state.active) {
        view.keepScreenOn = state.active
        onDispose { view.keepScreenOn = false }
    }

    val actions = remember(viewModel, permissions, context, micAllowed, onOpenCrew, onOpenSettings) {
        DriveActions(
            onStart = {
                if (micAllowed) {
                    viewModel.startDriving()
                } else {
                    // A blocked permission opens App info instead of a dialog, so there is no answer to wait for.
                    startWhenAllowed = !permissions.isBlocked(AppPermission.Microphone)
                    permissions.request(AppPermission.Microphone)
                }
            },
            onStop = viewModel::stopDriving,
            onTalkDown = viewModel::pushToTalkDown,
            onTalkUp = viewModel::pushToTalkUp,
            onConfirm = viewModel::confirm,
            onQuickAction = viewModel::quickAction,
            onDismissError = viewModel::dismissError,
            onOpenCrew = onOpenCrew,
            onChangePhrase = onOpenSettings,
            onDismissReservedNotice = viewModel::dismissReservedNotice,
            onFixWarning = { warning ->
                when (warning) {
                    DriveWarning.MicrophoneOff -> permissions.request(AppPermission.Microphone)
                    DriveWarning.CrewMissing -> onOpenCrew()
                    DriveWarning.NotificationAccessOff -> SystemIntents.openNotificationAccess(context)
                }
            },
        )
    }
    DriveScreen(state = state, level = { level.value }, actions = actions, modifier = modifier)
}
