package dev.pitcrew.app.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.pitcrew.app.ui.components.IconBadge
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.PitcrewTheme

/** The Models tab: every crew slot with its installed and available models. */
@Composable
fun ModelsList(state: ModelsUiState, actions: ModelActions, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (slot in state.slots) {
            item(key = "slot-${slot.slot}") { SlotHeader(slot) }
            if (slot.installed.isNotEmpty()) {
                item(key = "installed-${slot.slot}") {
                    SectionHeader(
                        title = stringResource(R.string.section_installed),
                        detail = stringResource(R.string.storage_used, slot.usedStorage),
                    )
                }
                items(slot.installed, key = { it.id }) { item ->
                    InstalledModelRow(
                        item = item,
                        onSetDefault = { actions.onSetDefault(item.id) },
                        onDelete = { actions.onDelete(item.id) },
                    )
                }
            }
            if (slot.available.isNotEmpty()) {
                item(key = "available-${slot.slot}") {
                    SectionHeader(
                        title = stringResource(R.string.section_available),
                        detail = stringResource(R.string.storage_free, state.freeStorage),
                    )
                }
                items(slot.available, key = { it.id }) { item ->
                    AvailableModelRow(
                        item = item,
                        onDownload = { actions.onDownload(item.id) },
                        onCancel = { actions.onCancel(item.id) },
                        onRetry = { actions.onRetry(item.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SlotHeader(slot: SlotUi, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(slot.slot.iconRes, size = 48.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(slot.slot.titleRes),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(slot.slot.roleRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = slot.onDuty?.let { stringResource(R.string.slot_on_duty, it) } ?: stringResource(R.string.slot_nobody),
                style = MaterialTheme.typography.labelLarge,
                color = if (slot.onDuty != null) MaterialTheme.colorScheme.primary else PitcrewTheme.colors.warning,
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, detail: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = detail, style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
