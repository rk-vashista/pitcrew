package dev.pitcrew.app.ui.models

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pitcrew.app.ui.permission.rememberNotificationPermissionPrompt

/**
 * Connects [ModelsScreen] to its [ModelsViewModel]. The first download also asks for the
 * notification permission; the download starts regardless of the answer.
 */
@Composable
fun ModelsRoute(viewModel: ModelsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val promptForNotifications = rememberNotificationPermissionPrompt()
    val actions = remember(viewModel, promptForNotifications) {
        ModelActions(
            onDownload = { id ->
                viewModel.download(id)
                promptForNotifications()
            },
            onRetry = viewModel::retry,
            onCancel = viewModel::cancel,
            onDelete = viewModel::delete,
            onSetDefault = viewModel::setDefault,
            onDownloadRecommended = { ids ->
                viewModel.downloadAll(ids)
                promptForNotifications()
            },
        )
    }
    ModelsScreen(state, actions, modifier)
}
