package dev.pitcrew.app.ui.models

import androidx.compose.runtime.Stable

/** What the user can do to a model; each callback receives the model id. */
@Stable
class ModelActions(
    val onDownload: (String) -> Unit,
    val onRetry: (String) -> Unit,
    val onCancel: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onSetDefault: (String) -> Unit,
    /** Downloads the recommended crew: every id in the list. */
    val onDownloadRecommended: (List<String>) -> Unit = {},
) {
    companion object {
        /** Ignores every action, for previews. */
        val None = ModelActions({}, {}, {}, {}, {})
    }
}
