package dev.pitcrew.app.ui.models

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.PitcrewTheme

/**
 * A row for a model that is not installed. Shows a download button, or, while an install is in
 * progress, its state with a cancel button; a failed install shows its message and a retry button.
 */
@Composable
fun AvailableModelRow(
    item: ModelItem,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ModelCard(modifier.animateContentSize()) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = item.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.size,
                        style = PitcrewTheme.mono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TrailingAction(item, onDownload, onCancel, onRetry)
            }
            Column(modifier = Modifier.padding(end = 12.dp)) {
                StatusDetails(item)
            }
        }
    }
}

@Composable
private fun TrailingAction(
    item: ModelItem,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val (icon, descriptionRes, onClick) = when (item.status) {
        ModelStatus.Available, ModelStatus.Installed -> Triple(R.drawable.ic_download, R.string.cd_download, onDownload)
        is ModelStatus.Failed -> Triple(R.drawable.ic_refresh, R.string.cd_retry, onRetry)
        ModelStatus.Queued, is ModelStatus.Downloading, ModelStatus.Verifying, ModelStatus.Extracting ->
            Triple(R.drawable.ic_close, R.string.cd_cancel, onCancel)
    }
    IconButton(onClick = onClick) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(descriptionRes, item.name),
            tint = if (item.status == ModelStatus.Available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusDetails(item: ModelItem) {
    when (val status = item.status) {
        ModelStatus.Available -> item.requiredRam?.let { RamWarning(it) }
        ModelStatus.Installed -> Unit
        ModelStatus.Queued -> StatusText(stringResource(R.string.status_queued))
        is ModelStatus.Downloading -> {
            LinearProgressIndicator(
                progress = { status.fraction },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(text = status.percent, style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.primary)
                Text(
                    text = status.bytes,
                    style = PitcrewTheme.mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        ModelStatus.Verifying -> IndeterminateStatus(stringResource(R.string.status_verifying))
        ModelStatus.Extracting -> IndeterminateStatus(stringResource(R.string.status_extracting))
        is ModelStatus.Failed -> Text(
            text = status.message,
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun StatusText(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun IndeterminateStatus(text: String) {
    StatusText(text)
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
}

@Composable
private fun RamWarning(requiredRam: String) {
    Row(
        modifier = Modifier.padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_warning),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            text = stringResource(R.string.ram_warning, requiredRam),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0B0D)
@Composable
private fun AvailableModelRowPreview() {
    PitcrewTheme {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                PreviewItems.available,
                PreviewItems.ramWarning,
                PreviewItems.queued,
                PreviewItems.downloading,
                PreviewItems.verifying,
                PreviewItems.failed,
            ).forEach { AvailableModelRow(it, onDownload = {}, onCancel = {}, onRetry = {}) }
        }
    }
}
