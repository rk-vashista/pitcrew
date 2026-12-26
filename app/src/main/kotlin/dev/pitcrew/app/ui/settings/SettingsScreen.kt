package dev.pitcrew.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import dev.pitcrew.app.R
import dev.pitcrew.app.system.AppPermission
import dev.pitcrew.app.system.PermissionsState
import dev.pitcrew.app.ui.components.PillKind
import dev.pitcrew.app.ui.components.QuietButton
import dev.pitcrew.app.ui.components.ScreenHeader
import dev.pitcrew.app.ui.components.SecondaryButton
import dev.pitcrew.app.ui.components.StatusPill
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing
import dev.pitcrew.core.settings.CarDevice
import dev.pitcrew.core.settings.MessageReadMode
import dev.pitcrew.core.settings.PitcrewSettings

/** Everything Settings can do. */
@Stable
class SettingsActions(
    val onWakeWord: (Boolean) -> Unit,
    val onSensitivity: (Float) -> Unit,
    val onAnnounce: (Boolean) -> Unit,
    val onReadMode: (MessageReadMode) -> Unit,
    val onFollowUp: (Int) -> Unit,
    val onSpeechRate: (Float) -> Unit,
    val onSystemVoice: (Boolean) -> Unit,
    val onUseThinker: (Boolean) -> Unit,
    val onAddCar: (CarDevice) -> Unit,
    val onRemoveCar: (String) -> Unit,
    /** Turns one car device's microphone on or off for commands, by address. */
    val onCarMicrophone: (String, Boolean) -> Unit,
    val onPromptOnConnect: (Boolean) -> Unit,
    val onStopOnDisconnect: (Boolean) -> Unit,
    val onFixPermission: (AppPermission) -> Unit,
    val onOpenCrew: () -> Unit,
    val onOpenAbout: () -> Unit,
    val onOpenPrivacy: () -> Unit,
    val onOpenLicences: () -> Unit,
    val onResetOnboarding: () -> Unit,
    /** Saves a valid wake phrase; invalid text is ignored. */
    val onWakePhrase: (String) -> Unit = {},
    /** Listens once and compares what it heard with the phrase being edited. */
    val onTestWake: (String) -> Unit = {},
    val onDismissWakeTest: () -> Unit = {},
) {
    companion object {
        val None = SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {}, {})
    }
}

/** Every setting, grouped, each with a line of help. */
@Composable
fun SettingsScreen(state: SettingsUiState, versionName: String, actions: SettingsActions, modifier: Modifier = Modifier) {
    val settings = state.settings
    LazyColumn(
        modifier = modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(horizontal = Spacing.M, vertical = Spacing.S),
        verticalArrangement = Arrangement.spacedBy(Spacing.S),
    ) {
        item { ScreenHeader(stringResource(R.string.settings_title), subtitle = stringResource(R.string.settings_subtitle)) }
        item {
            SettingsSection(stringResource(R.string.settings_section_listening)) {
                SwitchRow(stringResource(R.string.setting_wake_word), stringResource(R.string.setting_wake_word_summary), settings.wakeWordEnabled, actions.onWakeWord)
                WakePhraseRow(
                    phrase = settings.wakePhrase,
                    test = state.wakeTest,
                    microphoneAllowed = state.permissions.isGranted(AppPermission.Microphone),
                    onCommit = actions.onWakePhrase,
                    onTest = actions.onTestWake,
                    onDismissTest = actions.onDismissWakeTest,
                    onAllowMicrophone = { actions.onFixPermission(AppPermission.Microphone) },
                    onOpenCrew = actions.onOpenCrew,
                )
                SliderRow(
                    title = stringResource(R.string.setting_sensitivity),
                    summary = stringResource(R.string.setting_sensitivity_summary),
                    value = settings.wakeWordSensitivity,
                    valueRange = PitcrewSettings.SensitivityRange,
                    steps = 19,
                    valueLabel = ::formatSensitivity,
                    onValueChangeFinished = { actions.onSensitivity(snapSensitivity(it)) },
                    enabled = settings.wakeWordEnabled,
                )
                val off = stringResource(R.string.setting_off)
                SliderRow(
                    title = stringResource(R.string.setting_follow_up),
                    summary = stringResource(R.string.setting_follow_up_summary),
                    value = settings.followUpSeconds.toFloat(),
                    valueRange = PitcrewSettings.FollowUpRange.first.toFloat()..PitcrewSettings.FollowUpRange.last.toFloat(),
                    steps = PitcrewSettings.FollowUpRange.last - 1,
                    valueLabel = { if (it.roundToInt() == 0) off else formatSeconds(it.roundToInt()) },
                    onValueChangeFinished = { actions.onFollowUp(it.roundToInt()) },
                )
            }
        }
        item {
            SettingsSection(stringResource(R.string.settings_section_messages)) {
                SwitchRow(stringResource(R.string.setting_announce), stringResource(R.string.setting_announce_summary), settings.announceMessages, actions.onAnnounce)
                ReadModeRow(settings.readMessageBody, enabled = settings.announceMessages, onSelect = actions.onReadMode)
            }
        }
        item {
            SettingsSection(stringResource(R.string.settings_section_voice)) {
                SliderRow(
                    title = stringResource(R.string.setting_speech_rate),
                    summary = stringResource(R.string.setting_speech_rate_summary),
                    value = settings.speechRate,
                    valueRange = PitcrewSettings.SpeechRateRange,
                    steps = 15,
                    valueLabel = ::formatSpeechRate,
                    onValueChangeFinished = { actions.onSpeechRate(snapSpeechRate(it)) },
                )
                SwitchRow(stringResource(R.string.setting_system_voice), stringResource(R.string.setting_system_voice_summary), settings.preferSystemVoice, actions.onSystemVoice)
                SwitchRow(stringResource(R.string.setting_use_thinker), stringResource(R.string.setting_use_thinker_summary), settings.useThinker, actions.onUseThinker)
            }
        }
        item {
            SettingsSection(stringResource(R.string.settings_section_car)) {
                CarDevicesRow(
                    devices = settings.carDevices.sortedBy { it.name.lowercase() },
                    candidates = state.pairedCandidates,
                    bluetoothGranted = state.permissions.isGranted(AppPermission.Bluetooth),
                    onAdd = actions.onAddCar,
                    onRemove = actions.onRemoveCar,
                    onMicrophone = actions.onCarMicrophone,
                    onFixBluetooth = { actions.onFixPermission(AppPermission.Bluetooth) },
                )
                SwitchRow(stringResource(R.string.setting_car_prompt), stringResource(R.string.setting_car_prompt_summary), settings.promptOnCarConnect, actions.onPromptOnConnect)
                SwitchRow(stringResource(R.string.setting_car_stop), stringResource(R.string.setting_car_stop_summary), settings.stopOnCarDisconnect, actions.onStopOnDisconnect)
            }
        }
        item {
            SettingsSection(stringResource(R.string.settings_section_permissions)) {
                AppPermission.entries.forEach { permission ->
                    PermissionRow(permission, state.permissions.isGranted(permission), onFix = { actions.onFixPermission(permission) })
                }
            }
        }
        item {
            SettingsSection(stringResource(R.string.settings_section_crew)) {
                LinkRow(R.drawable.ic_group, stringResource(R.string.settings_crew_link), stringResource(R.string.settings_crew_link_summary), actions.onOpenCrew)
            }
        }
        item {
            SettingsSection(stringResource(R.string.settings_section_about)) {
                LinkRow(R.drawable.ic_lock, stringResource(R.string.settings_privacy_link), stringResource(R.string.settings_privacy_link_summary), actions.onOpenPrivacy)
                LinkRow(R.drawable.ic_info, stringResource(R.string.settings_about_link), stringResource(R.string.about_version, versionName), actions.onOpenAbout)
                LinkRow(R.drawable.ic_description, stringResource(R.string.settings_licences_link), stringResource(R.string.settings_licences_link_summary), actions.onOpenLicences)
            }
        }
        item { ResetOnboarding(actions.onResetOnboarding) }
    }
}

@Composable
private fun ReadModeRow(selected: MessageReadMode, enabled: Boolean, onSelect: (MessageReadMode) -> Unit) {
    val options = listOf(
        MessageReadMode.ALWAYS to R.string.setting_read_mode_always,
        MessageReadMode.ASK_FIRST to R.string.setting_read_mode_ask,
        MessageReadMode.SENDER_ONLY to R.string.setting_read_mode_sender,
    )
    val summary = when (selected) {
        MessageReadMode.ALWAYS -> R.string.setting_read_mode_always_summary
        MessageReadMode.ASK_FIRST -> R.string.setting_read_mode_ask_summary
        MessageReadMode.SENDER_ONLY -> R.string.setting_read_mode_sender_summary
    }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.M, vertical = Spacing.S), verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        Text(
            stringResource(R.string.setting_read_mode),
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (mode, label) ->
                SegmentedButton(
                    selected = mode == selected,
                    onClick = { onSelect(mode) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(label), maxLines = 1) }
            }
        }
        Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CarDevicesRow(
    devices: List<CarDevice>,
    candidates: List<CarDevice>,
    bluetoothGranted: Boolean,
    onAdd: (CarDevice) -> Unit,
    onRemove: (String) -> Unit,
    onMicrophone: (String, Boolean) -> Unit,
    onFixBluetooth: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.M, vertical = Spacing.S), verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
        RowText(stringResource(R.string.setting_car_devices), stringResource(R.string.setting_car_devices_summary))
        if (devices.isEmpty()) {
            Text(stringResource(R.string.setting_car_none), style = MaterialTheme.typography.bodyMedium, color = PitcrewTheme.colors.textLow)
        }
        devices.forEach { device ->
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bluetooth), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(device.name, modifier = Modifier.weight(1f).padding(start = Spacing.S), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { onRemove(device.address) }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.setting_car_remove, device.name))
                }
            }
            val micDescription = stringResource(R.string.setting_car_microphone_cd, device.name)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = Spacing.L),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.setting_car_microphone), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.setting_car_microphone_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = device.useMicrophone,
                    onCheckedChange = { onMicrophone(device.address, it) },
                    modifier = Modifier.semantics { contentDescription = micDescription },
                )
            }
        }
        SecondaryButton(
            text = stringResource(R.string.setting_car_add),
            onClick = { picking = true },
            modifier = Modifier.padding(top = Spacing.Xs),
            height = 48.dp,
            icon = R.drawable.ic_add,
        )
    }
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.car_dialog_title)) },
            text = {
                Column(modifier = Modifier.selectableGroup()) {
                    when {
                        !bluetoothGranted -> Text(stringResource(R.string.car_dialog_needs_permission))
                        candidates.isEmpty() -> Text(stringResource(R.string.car_dialog_empty))
                        else -> candidates.forEach { device ->
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected = false, role = Role.Button, onClick = {
                                    onAdd(device)
                                    picking = false
                                }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(painterResource(R.drawable.ic_bluetooth), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(device.name, modifier = Modifier.padding(start = Spacing.S), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (!bluetoothGranted) TextButton(onClick = onFixBluetooth) { Text(stringResource(R.string.car_dialog_allow)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.car_dialog_close)) } },
        )
    }
}

@Composable
private fun PermissionRow(permission: AppPermission, granted: Boolean, onFix: () -> Unit) {
    val (name, why) = when (permission) {
        AppPermission.Microphone -> R.string.permission_microphone to R.string.permission_microphone_why
        AppPermission.Notifications -> R.string.permission_notifications to R.string.permission_notifications_why
        AppPermission.NotificationAccess -> R.string.permission_notification_access to R.string.permission_notification_access_why
        AppPermission.Calls -> R.string.permission_calls to R.string.permission_calls_why
        AppPermission.Contacts -> R.string.permission_contacts to R.string.permission_contacts_why
        AppPermission.Bluetooth -> R.string.permission_bluetooth to R.string.permission_bluetooth_why
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = Spacing.M, end = Spacing.Xs, top = Spacing.Xs, bottom = Spacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.S),
    ) {
        RowText(stringResource(name), stringResource(why), Modifier.weight(1f))
        if (granted) {
            StatusPill(stringResource(R.string.permission_row_allowed), PillKind.Good, Modifier.padding(end = Spacing.S))
        } else {
            StatusPill(stringResource(if (permission.required) R.string.permission_row_off else R.string.permission_row_optional), PillKind.Warning)
            QuietButton(stringResource(R.string.permission_fix), onClick = onFix)
        }
    }
}

@Composable
private fun ResetOnboarding(onConfirm: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    SecondaryButton(
        text = stringResource(R.string.settings_reset_onboarding),
        onClick = { asking = true },
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.S),
        height = 48.dp,
        icon = R.drawable.ic_refresh,
    )
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.reset_dialog_title)) },
            text = { Text(stringResource(R.string.reset_dialog_body)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onConfirm()
                }) { Text(stringResource(R.string.reset_dialog_confirm)) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

private val previewSettings = PitcrewSettings(
    carDevices = setOf(CarDevice("AA:BB", "Mazda Connect")),
    followUpSeconds = 6,
)

@Preview(showBackground = true, widthDp = 411, heightDp = 2600)
@Composable
private fun SettingsPreview() {
    PitcrewTheme {
        SettingsScreen(
            state = SettingsUiState(
                settings = previewSettings,
                permissions = PermissionsState(setOf(AppPermission.Microphone, AppPermission.Notifications)),
            ),
            versionName = "0.1.0-beta.3",
            actions = SettingsActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 1500)
@Composable
private fun SettingsQuietPreview() {
    PitcrewTheme {
        SettingsScreen(
            state = SettingsUiState(
                settings = previewSettings.copy(wakeWordEnabled = false, announceMessages = false, readMessageBody = MessageReadMode.SENDER_ONLY, followUpSeconds = 0, carDevices = emptySet()),
                permissions = PermissionsState(AppPermission.entries.toSet()),
            ),
            versionName = "0.1.0-beta.3",
            actions = SettingsActions.None,
        )
    }
}
