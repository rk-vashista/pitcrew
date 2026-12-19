package dev.pitcrew.app.ui.benchmark

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Connects [BenchmarkScreen] to its [BenchmarkViewModel]. */
@Composable
fun BenchmarkRoute(viewModel: BenchmarkViewModel, onOpenCrew: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel, onOpenCrew) {
        BenchmarkActions(
            onRunAll = viewModel::runAll,
            onRun = viewModel::run,
            onCancel = viewModel::cancel,
            onDismissMessage = viewModel::dismissMessage,
            onOpenCrew = onOpenCrew,
        )
    }
    BenchmarkScreen(state, actions, modifier)
}
