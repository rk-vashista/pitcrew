package dev.pitcrew.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pitcrew.app.ui.permission.rememberPermissionActions

/** Connects [SettingsScreen] to its [SettingsViewModel] and re-reads permissions when the app resumes. */
@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onOpenCrew: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenLicences: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissions = rememberPermissionActions(onChanged = viewModel::refresh)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val versionName = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    val actions = remember(viewModel, permissions, onOpenCrew, onOpenAbout, onOpenPrivacy, onOpenLicences) {
        SettingsActions(
            onWakeWord = viewModel::setWakeWordEnabled,
            onSensitivity = viewModel::setWakeWordSensitivity,
            onAnnounce = viewModel::setAnnounceMessages,
            onReadMode = viewModel::setReadMessageBody,
            onFollowUp = viewModel::setFollowUpSeconds,
            onSpeechRate = viewModel::setSpeechRate,
            onSystemVoice = viewModel::setPreferSystemVoice,
            onUseThinker = viewModel::setUseThinker,
            onAddCar = viewModel::addCar,
            onRemoveCar = viewModel::removeCar,
            onCarMicrophone = viewModel::setCarMicrophone,
            onPromptOnConnect = viewModel::setPromptOnCarConnect,
            onStopOnDisconnect = viewModel::setStopOnCarDisconnect,
            onFixPermission = permissions::request,
            onOpenCrew = onOpenCrew,
            onOpenAbout = onOpenAbout,
            onOpenPrivacy = onOpenPrivacy,
            onOpenLicences = onOpenLicences,
            onResetOnboarding = viewModel::resetOnboarding,
            onWakePhrase = { viewModel.setWakePhrase(it) },
            onTestWake = viewModel::testWakePhrase,
            onDismissWakeTest = viewModel::dismissWakeTest,
        )
    }
    SettingsScreen(state, versionName, actions, modifier)
}
