package dev.pitcrew.app.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.ui.components.FactRow
import dev.pitcrew.app.ui.components.IconBadge
import dev.pitcrew.app.ui.components.PillKind
import dev.pitcrew.app.ui.components.PitcrewCard
import dev.pitcrew.app.ui.components.NumberedStep
import dev.pitcrew.app.ui.components.SecondaryButton
import dev.pitcrew.app.ui.components.StatusPill
import dev.pitcrew.app.ui.format.formatRamMb
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing
import dev.pitcrew.core.settings.CarDevice

private const val SMARTER_THINKER_RAM_MB = 1_600

/** The body of one onboarding step. Each step scrolls on its own, since small screens and large fonts need it. */
@Composable
internal fun OnboardingStepContent(step: OnboardingStep, state: OnboardingUiState, actions: OnboardingActions) {
    when (step) {
        OnboardingStep.Welcome -> WelcomeStep()
        OnboardingStep.Crew -> CrewStep(state.crew, actions)
        OnboardingStep.Microphone -> PermissionStep(
            icon = R.drawable.ic_mic,
            title = R.string.mic_title,
            reason = R.string.mic_reason,
            without = R.string.mic_without,
            granted = AppPermission.Microphone in state.permissions.granted,
        )
        OnboardingStep.Notifications -> PermissionStep(
            icon = R.drawable.ic_notifications,
            title = R.string.notifications_title,
            reason = R.string.notifications_reason,
            without = R.string.notifications_without,
            granted = AppPermission.Notifications in state.permissions.granted,
        )
        OnboardingStep.NotificationAccess -> PermissionStep(
            icon = R.drawable.ic_chat,
            title = R.string.access_title,
            reason = R.string.access_reason,
            without = R.string.access_without,
            granted = AppPermission.NotificationAccess in state.permissions.granted,
        ) {
            RestrictedSettingsHelp(onOpenAppInfo = actions.onOpenAppInfo)
        }
        OnboardingStep.Calls -> PermissionStep(
            icon = R.drawable.ic_phone,
            title = R.string.calls_title,
            reason = R.string.calls_reason,
            without = R.string.calls_without,
            granted = AppPermission.Calls in state.permissions.granted,
        ) {
            ContactsCard(
                granted = AppPermission.Contacts in state.permissions.granted,
                blocked = AppPermission.Contacts in actions.blocked,
                onAllow = { actions.onRequest(AppPermission.Contacts) },
            )
        }
        OnboardingStep.Car -> PermissionStep(
            icon = R.drawable.ic_directions_car,
            title = R.string.car_title,
            reason = R.string.car_reason,
            without = R.string.car_without,
            granted = AppPermission.Bluetooth in state.permissions.granted,
        ) {
            if (AppPermission.Bluetooth in state.permissions.granted) {
                CarPicker(state.pairedDevices, state.selectedCars.mapTo(mutableSetOf()) { it.address }, actions.onToggleCar)
            }
        }
        OnboardingStep.Done -> DoneStep(state, actions)
    }
}

/** The frame every step shares: a picture, a title, one sentence and whatever the step adds. */
@Composable
private fun StepFrame(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    content: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.L, vertical = Spacing.M),
        verticalArrangement = Arrangement.spacedBy(Spacing.M),
    ) {
        IconBadge(icon, size = 64.dp)
        Text(title, style = MaterialTheme.typography.headlineMedium)
        if (body != null) {
            Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
private fun WelcomeStep() {
    StepFrame(
        icon = R.drawable.ic_directions_car,
        title = stringResource(R.string.welcome_title),
        body = stringResource(R.string.welcome_body),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.M)) {
            FactRow(R.drawable.ic_shield, stringResource(R.string.welcome_promise_offline_title), stringResource(R.string.welcome_promise_offline_body))
            FactRow(R.drawable.ic_code, stringResource(R.string.welcome_promise_open_title), stringResource(R.string.welcome_promise_open_body))
            FactRow(R.drawable.ic_lock, stringResource(R.string.welcome_promise_private_title), stringResource(R.string.welcome_promise_private_body))
        }
    }
}

@Composable
private fun CrewStep(crew: StarterCrew, actions: OnboardingActions) {
    StepFrame(
        icon = R.drawable.ic_group,
        title = stringResource(R.string.crew_step_title),
        body = stringResource(R.string.crew_step_body),
    ) {
        SectionLabel(stringResource(R.string.crew_step_listener_title))
        Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
            crew.listenerOptions.forEachIndexed { index, option ->
                ListenerOption(
                    item = option,
                    selected = option.id == crew.selection.listenerId,
                    recommended = index == 0 && option.id == StarterIds.MOONSHINE,
                    onSelect = { actions.onSelectListener(option.id) },
                )
            }
        }
        SectionLabel(stringResource(R.string.model_slot_thinker))
        crew.items.firstOrNull { it.id == StarterIds.FUNCTION_GEMMA }?.let { ModelLine(it) }
        crew.smarterThinker?.let { SmarterCard(it, crew.selection.smarterThinker, actions.onSmarterThinker) }
        SectionLabel(stringResource(R.string.crew_step_also_included))
        crew.items.filter { it.id in AlsoIncluded }.forEach { ModelLine(it) }
        DownloadSummary(crew.download)
    }
}

private val AlsoIncluded = setOf(StarterIds.PIPER_AMY, StarterIds.SILERO, StarterIds.WAKE_WORD)

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ListenerOption(item: StarterItem, selected: Boolean, recommended: Boolean, onSelect: () -> Unit) {
    PitcrewCard(
        modifier = Modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 64.dp).padding(horizontal = Spacing.S, vertical = Spacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(Spacing.Xs))
            Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.Xs)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.Xs), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                    if (recommended) StatusPill(stringResource(R.string.crew_step_recommended), PillKind.Good)
                }
                Text(item.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(item.size, style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ModelLine(item: StarterItem) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.S),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.model_slot_line, item.slot.label, item.description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.installed) {
            Icon(painterResource(R.drawable.ic_check_circle), contentDescription = stringResource(R.string.crew_step_installed), tint = MaterialTheme.colorScheme.primary)
        }
        Text(item.size, style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SmarterCard(item: StarterItem, enabled: Boolean, onChange: (Boolean) -> Unit) {
    PitcrewCard(
        modifier = Modifier.fillMaxWidth().toggleable(value = enabled, onValueChange = onChange, role = Role.Switch),
    ) {
        Row(
            modifier = Modifier.heightIn(min = 64.dp).padding(horizontal = Spacing.M, vertical = Spacing.S),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.S),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.crew_step_smarter_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(R.string.crew_step_smarter_body, item.name, formatRamMb(SMARTER_THINKER_RAM_MB)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("+${item.size}", style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = null)
        }
    }
}

@Composable
private fun DownloadSummary(download: StarterDownload) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        when (download) {
            is StarterDownload.Idle -> Unit
            is StarterDownload.InProgress -> {
                LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
                Text(
                    text = stringResource(R.string.crew_step_downloading, download.percent, download.done, download.total),
                    style = PitcrewTheme.mono,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            StarterDownload.Done -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.crew_step_done), style = MaterialTheme.typography.bodyLarge)
            }
            is StarterDownload.Failed -> Column {
                Text(stringResource(R.string.crew_step_failed_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(download.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        if (download is StarterDownload.Idle || download is StarterDownload.Failed) {
            Text(stringResource(R.string.crew_step_wifi), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A permission step: why, what is lost without it, and the state once granted. */
@Composable
private fun PermissionStep(
    @DrawableRes icon: Int,
    title: Int,
    reason: Int,
    without: Int,
    granted: Boolean,
    extra: @Composable () -> Unit = {},
) {
    StepFrame(icon = icon, title = stringResource(title), body = stringResource(reason)) {
        if (granted) {
            StatusPill(stringResource(R.string.onboarding_allowed), PillKind.Good)
        } else {
            WithoutIt(stringResource(without))
        }
        extra()
    }
}

@Composable
private fun WithoutIt(text: String) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(Spacing.M), horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = PitcrewTheme.colors.warning, modifier = Modifier.size(24.dp))
            Column {
                Text(stringResource(R.string.onboarding_without_it), style = MaterialTheme.typography.labelLarge, color = PitcrewTheme.colors.warning)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun RestrictedSettingsHelp(onOpenAppInfo: () -> Unit) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Text(stringResource(R.string.access_blocked_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.access_blocked_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            NumberedStep(1, stringResource(R.string.access_blocked_step1))
            NumberedStep(2, stringResource(R.string.access_blocked_step2))
            NumberedStep(3, stringResource(R.string.access_blocked_step3))
            NumberedStep(4, stringResource(R.string.access_blocked_step4))
            SecondaryButton(stringResource(R.string.access_open_app_info), onClick = onOpenAppInfo, modifier = Modifier.fillMaxWidth(), icon = R.drawable.ic_open_in_new)
        }
    }
}

@Composable
private fun ContactsCard(granted: Boolean, blocked: Boolean, onAllow: () -> Unit) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
                Icon(painterResource(R.drawable.ic_contacts), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.contacts_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (granted) StatusPill(stringResource(R.string.onboarding_allowed), PillKind.Good)
            }
            Text(stringResource(R.string.contacts_reason), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!granted) {
                SecondaryButton(
                    text = stringResource(if (blocked) R.string.onboarding_open_app_settings else R.string.contacts_allow),
                    onClick = onAllow,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun CarPicker(
    paired: List<CarDevice>,
    selected: Set<String>,
    onToggle: (CarDevice) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        SectionLabel(stringResource(R.string.car_pick))
        if (paired.isEmpty()) {
            Text(stringResource(R.string.car_none_paired), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        paired.forEach { device ->
            val isSelected = device.address in selected
            PitcrewCard(
                modifier = Modifier.fillMaxWidth().toggleable(value = isSelected, onValueChange = { onToggle(device) }, role = Role.Checkbox),
                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = Spacing.M),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.S),
                ) {
                    Icon(painterResource(R.drawable.ic_bluetooth), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(device.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Checkbox(checked = isSelected, onCheckedChange = null)
                }
            }
        }
    }
}

@Composable
private fun DoneStep(state: OnboardingUiState, actions: OnboardingActions) {
    var tileResult by rememberSaveable { mutableStateOf<Boolean?>(null) }
    StepFrame(icon = R.drawable.ic_check_circle, title = stringResource(R.string.done_title)) {
        Text(stringResource(R.string.done_how_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            NumberedStep(1, stringResource(R.string.done_how_start))
            NumberedStep(2, stringResource(R.string.done_how_talk))
            NumberedStep(3, stringResource(R.string.done_how_stop))
        }
        PitcrewCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                Text(stringResource(R.string.done_examples_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                listOf(R.string.done_example_1, R.string.done_example_2, R.string.done_example_3).forEach {
                    Text(stringResource(it), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        TileCard(result = tileResult, onAdd = { actions.onAddTile { tileResult = it } })
        Text(stringResource(R.string.done_checklist_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        listOf(
            AppPermission.Microphone to R.string.permission_microphone,
            AppPermission.NotificationAccess to R.string.permission_notification_access,
            AppPermission.Notifications to R.string.permission_notifications,
            AppPermission.Calls to R.string.permission_calls,
            AppPermission.Contacts to R.string.permission_contacts,
            AppPermission.Bluetooth to R.string.permission_bluetooth,
        ).forEach { (permission, label) ->
            val granted = permission in state.permissions.granted
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                StatusPill(
                    text = stringResource(if (granted) R.string.done_checklist_set else R.string.done_checklist_later),
                    kind = if (granted) PillKind.Good else PillKind.Neutral,
                )
            }
        }
    }
}

@Composable
private fun TileCard(result: Boolean?, onAdd: () -> Unit) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Text(stringResource(R.string.done_tile_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.done_tile_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (result) {
                true -> StatusPill(stringResource(R.string.done_tile_added), PillKind.Good)
                false -> Text(stringResource(R.string.done_tile_failed), style = MaterialTheme.typography.bodyMedium, color = PitcrewTheme.colors.warning)
                null -> Unit
            }
            if (result != true) SecondaryButton(stringResource(R.string.done_tile_add), onClick = onAdd, modifier = Modifier.fillMaxWidth(), icon = R.drawable.ic_add)
        }
    }
}
