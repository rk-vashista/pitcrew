package dev.pitcrew.app.ui.drive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
    // The dialog's answer continues the tap that asked for it (the view model keeps that across a rotation). A permission
    // granted later in system settings must never start a session by itself.
    val permissions = rememberPermissionActions(onChanged = viewModel::permissionDialogClosed)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermissions() }
    val view = LocalView.current
    DisposableEffect(state.active) {
        view.keepScreenOn = state.active
        onDispose { view.keepScreenOn = false }
    }

    val actions = remember(viewModel, permissions, context, onOpenCrew, onOpenSettings) {
        DriveActions(
            onStart = {
                if (viewModel.startTapped(permissionBlocked = permissions.isBlocked(AppPermission.Microphone))) {
                    permissions.request(AppPermission.Microphone)
                }
            },
            onStop = viewModel::stopDriving,
            onEndCall = viewModel::endCall,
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
