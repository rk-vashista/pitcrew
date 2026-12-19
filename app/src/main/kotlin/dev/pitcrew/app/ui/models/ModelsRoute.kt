package dev.pitcrew.app.ui.models

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Connects [ModelsScreen] to its [ModelsViewModel]. */
@Composable
fun ModelsRoute(viewModel: ModelsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) {
        ModelActions(
            onDownload = viewModel::download,
            onRetry = viewModel::retry,
            onCancel = viewModel::cancel,
            onDelete = viewModel::delete,
            onSetDefault = viewModel::setDefault,
        )
    }
    ModelsScreen(state, actions, modifier)
}
