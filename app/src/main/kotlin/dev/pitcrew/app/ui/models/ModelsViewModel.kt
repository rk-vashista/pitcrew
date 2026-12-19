package dev.pitcrew.app.ui.models

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.pitcrew.models.ModelRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val STOP_TIMEOUT_MILLIS = 5_000L

/** Presents the model catalogue grouped by crew slot and forwards user actions to [repository]. */
class ModelsViewModel(private val repository: ModelRepository) : ViewModel() {
    val uiState: StateFlow<ModelsUiState> =
        combine(repository.models, repository.device, ::buildModelsUiState)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ModelsUiState.Loading)

    fun download(id: String) {
        viewModelScope.launch { repository.download(id) }
    }

    /** Asks for every model of [ids] one after another; the repository ignores those already running. */
    fun downloadAll(ids: List<String>) {
        viewModelScope.launch { ids.forEach { repository.download(it) } }
    }

    /** Retrying a failed install is the same request as downloading it. */
    fun retry(id: String) = download(id)

    fun cancel(id: String) {
        viewModelScope.launch { repository.cancel(id) }
    }

    fun delete(id: String) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun setDefault(id: String) {
        viewModelScope.launch { repository.setDefault(id) }
    }

    companion object {
        fun factory(repository: ModelRepository) = viewModelFactory {
            initializer { ModelsViewModel(repository) }
        }
    }
}
