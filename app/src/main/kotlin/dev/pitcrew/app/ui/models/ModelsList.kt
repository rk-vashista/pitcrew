package dev.pitcrew.app.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.app.ui.components.PitcrewCard
import dev.pitcrew.app.ui.components.PrimaryButton
import dev.pitcrew.app.ui.onboarding.StarterDownload
import dev.pitcrew.models.CrewModels
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.pitcrew.app.ui.components.IconBadge
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.PitcrewTheme

/** The Models tab: the recommended crew banner, the three main crew members, and the collapsible support crew. */
@Composable
fun ModelsList(state: ModelsUiState, actions: ModelActions, modifier: Modifier = Modifier) {
    var supportOpen by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.recommended.download != StarterDownload.Done) {
            item(key = "recommended") { RecommendedBanner(state.recommended, onDownload = { actions.onDownloadRecommended(state.recommended.toRequest) }) }
        }
        for (slot in state.slots) slotItems(slot, state.freeStorage, actions)
        item(key = "support-header") {
            SupportHeader(open = supportOpen, onToggle = { supportOpen = !supportOpen })
        }
        if (supportOpen) {
            state.support.voiceDetector?.let { slotItems(it, state.freeStorage, actions) }
            state.support.wakePhrase?.let { wake -> wakePhraseItems(wake, actions) }
        }
    }
}

private fun LazyListScope.slotItems(slot: SlotUi, freeStorage: String, actions: ModelActions) {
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
                deleteWarning = if (item.id == CrewModels.WAKE_DETECTOR) stringResource(R.string.delete_wake_warning) else null,
            )
        }
    }
    if (slot.available.isNotEmpty()) {
        item(key = "available-${slot.slot}") {
            SectionHeader(
                title = stringResource(R.string.section_available),
                detail = stringResource(R.string.storage_free, freeStorage),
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

/** The wake phrase: one row for Moonshine base, which is the same download as the listener of that name. */
private fun LazyListScope.wakePhraseItems(wake: ModelItem, actions: ModelActions) {
    item(key = "wake-header") {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.support_wake_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.support_wake_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    item(key = "wake-row") {
        val shown = wake.copy(isDefault = false, description = stringResource(R.string.support_wake_row))
        if (wake.status == ModelStatus.Installed) {
            InstalledModelRow(
                item = shown,
                onSetDefault = {},
                onDelete = { actions.onDelete(wake.id) },
                canSetDefault = false,
                deleteWarning = stringResource(R.string.delete_wake_warning),
            )
        } else {
            AvailableModelRow(
                item = shown,
                onDownload = { actions.onDownload(wake.id) },
                onCancel = { actions.onCancel(wake.id) },
                onRetry = { actions.onRetry(wake.id) },
            )
        }
    }
}

@Composable
private fun RecommendedBanner(recommended: RecommendedCrewUi, onDownload: () -> Unit, modifier: Modifier = Modifier) {
    PitcrewCard(modifier = modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.recommended_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.recommended_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (val download = recommended.download) {
                is StarterDownload.InProgress -> {
                    LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
                    Text(
                        text = stringResource(R.string.crew_step_downloading, download.percent, download.done, download.total),
                        style = PitcrewTheme.mono,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                is StarterDownload.Failed -> {
                    Text(download.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    PrimaryButton(stringResource(R.string.crew_step_retry, download.remaining), onClick = onDownload, modifier = Modifier.fillMaxWidth())
                }
                is StarterDownload.Idle -> {
                    PrimaryButton(stringResource(R.string.crew_step_download, download.remaining), onClick = onDownload, modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(R.string.crew_step_wifi),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StarterDownload.Done -> Unit
            }
        }
    }
}

@Composable
private fun SupportHeader(open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 24.dp)
            .heightIn(min = 48.dp)
            .toggleable(value = open, role = Role.Button, onValueChange = { onToggle() })
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.support_title), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(R.string.support_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_expand_more),
            contentDescription = stringResource(if (open) R.string.cd_collapse else R.string.cd_expand),
            modifier = Modifier.rotate(if (open) 180f else 0f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
                text = slot.onDuty?.let { stringResource(R.string.slot_on_duty, it) }
                    ?: stringResource(if (slot.slot == ModelSlot.THINKER) R.string.slot_nobody_thinker else R.string.slot_nobody),
                style = MaterialTheme.typography.labelLarge,
                // An empty thinker slot is a choice, not a fault.
                color = when {
                    slot.onDuty != null -> MaterialTheme.colorScheme.primary
                    slot.slot == ModelSlot.THINKER -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> PitcrewTheme.colors.warning
                },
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
