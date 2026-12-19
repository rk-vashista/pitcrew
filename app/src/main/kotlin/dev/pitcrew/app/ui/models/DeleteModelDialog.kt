package dev.pitcrew.app.ui.models

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R

/** Asks the user to confirm before an installed model is removed from the device. */
@Composable
internal fun DeleteModelDialog(modelName: String, onConfirm: () -> Unit, onDismiss: () -> Unit, warning: String? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_title, modelName)) },
        text = {
            Column {
                Text(stringResource(R.string.delete_message))
                if (warning != null) Text(warning, modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}
