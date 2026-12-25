package dev.pitcrew.app.ui.drive

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.components.PillKind
import dev.pitcrew.app.ui.components.PrimaryButton
import dev.pitcrew.app.ui.components.QuietButton
import dev.pitcrew.app.ui.components.SecondaryButton
import dev.pitcrew.app.ui.theme.PillShape
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing
import dev.pitcrew.app.ui.theme.TouchTarget
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.TurnRole

/** Session control: while driving a "Driving" label and an End drive pill; otherwise the brand. */
@Composable
internal fun DriveHeader(active: Boolean, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = TouchTarget.Driving),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                Box(Modifier.size(12.dp).background(PitcrewTheme.colors.listening, CircleShape))
                Text(stringResource(R.string.drive_driving), style = MaterialTheme.typography.titleLarge)
            }
            SecondaryButton(
                text = stringResource(R.string.drive_stop),
                onClick = onStop,
                height = TouchTarget.Driving,
                icon = R.drawable.ic_stop,
                contentColor = PitcrewTheme.colors.error,
                borderColor = PitcrewTheme.colors.error,
            )
        } else {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                Icon(painterResource(R.drawable.ic_lock), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(R.string.drive_private),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A message above the orb that says what to fix, with one button that does it. */
@Composable
internal fun WarningBanner(warning: DriveWarning, onFix: () -> Unit, modifier: Modifier = Modifier) {
    val (message, action) = when (warning) {
        DriveWarning.MicrophoneOff -> R.string.warning_mic to R.string.warning_fix_mic
        DriveWarning.CrewMissing -> R.string.warning_crew to R.string.warning_fix_crew
        DriveWarning.NotificationAccessOff -> R.string.warning_access to R.string.warning_fix_access
    }
    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = PitcrewTheme.colors.warning.copy(alpha = 0.14f)) {
        Row(
            modifier = Modifier.padding(start = Spacing.M, top = Spacing.Xs, bottom = Spacing.Xs, end = Spacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.S),
        ) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = PitcrewTheme.colors.warning, modifier = Modifier.size(24.dp))
            Text(
                text = stringResource(message),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Box(
                modifier = Modifier
                    .heightIn(min = TouchTarget.Driving)
                    .clickable(role = Role.Button, onClick = onFix)
                    .padding(horizontal = Spacing.S),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(action), style = MaterialTheme.typography.titleMedium, color = PitcrewTheme.colors.warning)
            }
        }
    }
}

/** The saved wake phrase is another assistant's hotword: say so once, and offer to change it. Never changes it itself. */
@Composable
internal fun ReservedPhraseBanner(phrase: String, onChange: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = PitcrewTheme.colors.warning.copy(alpha = 0.14f)) {
        Column(modifier = Modifier.padding(start = Spacing.M, top = Spacing.Xs, bottom = Spacing.Xxs, end = Spacing.Xs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
                Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = PitcrewTheme.colors.warning, modifier = Modifier.size(24.dp))
                Text(
                    text = stringResource(R.string.notice_reserved_phrase, phrase),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                listOf(R.string.notice_reserved_dismiss to onDismiss, R.string.notice_reserved_change to onChange).forEach { (label, click) ->
                    Box(
                        modifier = Modifier
                            .heightIn(min = TouchTarget.Driving)
                            .clickable(role = Role.Button, onClick = click)
                            .padding(horizontal = Spacing.S),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(label), style = MaterialTheme.typography.titleMedium, color = PitcrewTheme.colors.warning)
                    }
                }
            }
        }
    }
}

/** Listener, thinker and voice, each with its model and how ready it is. Tapping any opens Crew. */
@Composable
internal fun CrewChips(chips: List<CrewChip>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        chips.forEach { chip -> CrewChipView(chip, onClick, Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun CrewChipView(chip: CrewChip, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = PitcrewTheme.colors
    val dot = when (chip.status) {
        ChipStatus.Loaded -> colors.listening
        ChipStatus.Ready -> MaterialTheme.colorScheme.onSurfaceVariant
        ChipStatus.Loading -> colors.thinking
        ChipStatus.Missing -> colors.warning
        ChipStatus.Optional -> MaterialTheme.colorScheme.outline
        ChipStatus.Failed -> colors.error
    }
    val slot = stringResource(
        when (chip.slot) {
            ModelSlot.LISTENER -> R.string.chip_listener
            ModelSlot.THINKER -> R.string.chip_thinker
            else -> R.string.chip_voice
        },
    )
    val name = chip.name
        ?: stringResource(if (chip.status == ChipStatus.Optional) R.string.chip_optional else R.string.chip_missing)
    val shortName = chipDisplayName(name)
    val state = stringResource(
        when (chip.status) {
            ChipStatus.Missing -> R.string.chip_state_missing
            ChipStatus.Optional -> R.string.chip_state_optional
            ChipStatus.Ready -> R.string.chip_state_ready
            ChipStatus.Loading -> R.string.chip_state_loading
            ChipStatus.Loaded -> R.string.chip_state_loaded
            ChipStatus.Failed -> R.string.chip_state_failed
        },
    )
    val description = stringResource(R.string.chip_cd, slot, name, state)
    Surface(
        modifier = modifier.heightIn(min = TouchTarget.Driving).semantics { contentDescription = description },
        onClick = onClick,
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        // Top-aligned, two lines in every chip: the slot above, the model name below on one line.
        Column(
            modifier = Modifier.padding(horizontal = Spacing.Xs, vertical = Spacing.Xs).clearAndSetSemantics {},
            verticalArrangement = Arrangement.Top,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                Box(Modifier.size(8.dp).background(dot, CircleShape))
                Text(slot, style = PitcrewTheme.text.driveStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Text(
                text = shortName,
                style = PitcrewTheme.text.mono.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Shown while not driving: a short hint and the big Start button. From the tap until the session is live the button is disabled
 * and says "Starting", with how far the crew has loaded under it, and a Cancel that gives the start up. (A failed start's reason is
 * the caption above the orb.)
 */
@Composable
internal fun StartPanel(
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
    starting: Boolean = false,
    progress: StartProgress? = null,
    onCancel: () -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
        Text(
            text = when {
                starting && progress != null -> stringResource(R.string.drive_starting_progress, progress.ready, progress.total)
                starting -> stringResource(R.string.drive_starting_hint)
                else -> stringResource(R.string.drive_not_driving_hint)
            },
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (starting && progress != null && progress.total > 0) {
            LinearProgressIndicator(progress = { progress.ready.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
        } else if (starting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        PrimaryButton(
            text = stringResource(if (starting) R.string.drive_starting else R.string.drive_start),
            onClick = onStart,
            modifier = Modifier.fillMaxWidth(),
            height = 80.dp,
            icon = if (starting) null else R.drawable.ic_play_arrow,
            enabled = !starting,
        )
        if (starting) QuietButton(stringResource(R.string.drive_cancel_start), onClick = onCancel, modifier = Modifier.fillMaxWidth())
    }
}

/** What replaces the talk controls during a call: why Pitcrew is quiet, and a large End call button. */
@Composable
internal fun EndCallPanel(onEndCall: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
        Text(
            text = stringResource(R.string.drive_on_call_hint),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onEndCall()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            shape = PillShape,
            colors = ButtonDefaults.buttonColors(containerColor = PitcrewTheme.colors.error, contentColor = MaterialTheme.colorScheme.onError),
        ) {
            Icon(painterResource(R.drawable.ic_phone), contentDescription = null, modifier = Modifier.size(32.dp))
            Box(Modifier.size(Spacing.Xs))
            Text(stringResource(R.string.drive_end_call), style = PitcrewTheme.text.driveLabel.copy(color = Color.Unspecified))
        }
    }
}

/** The last two turns: the newest in full and the one before it dimmed. Never more than about six lines. */
@Composable
internal fun TranscriptPanel(turns: List<TurnLine>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth().heightIn(min = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        turns.forEachIndexed { index, turn ->
            val newest = index == turns.lastIndex
            TurnView(turn, newest)
        }
    }
}

@Composable
private fun TurnView(turn: TurnLine, newest: Boolean) {
    val colors = PitcrewTheme.colors
    val role = stringResource(
        when (turn.role) {
            TurnRole.USER -> R.string.role_you
            TurnRole.ASSISTANT -> R.string.role_pitcrew
            TurnRole.SYSTEM_EVENT -> R.string.role_event
        },
    )
    val tint = when (turn.role) {
        TurnRole.USER -> colors.listening
        TurnRole.ASSISTANT -> colors.speaking
        TurnRole.SYSTEM_EVENT -> colors.thinking
    }
    Column(modifier = Modifier.alpha(if (newest) 1f else 0.7f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
            Box(Modifier.size(8.dp).background(tint, CircleShape))
            Text(role, style = PitcrewTheme.text.driveStatus, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            text = turn.text,
            style = PitcrewTheme.text.driveBody,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = if (newest) 3 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        turn.action?.let { ActionChip(it, Modifier.padding(top = Spacing.Xxs)) }
    }
}

@Composable
private fun ActionChip(action: ActionLine, modifier: Modifier = Modifier) {
    @DrawableRes val icon = when (action.kind) {
        ActionKind.READ_MESSAGES -> R.drawable.ic_chat
        ActionKind.REPLIED -> R.drawable.ic_check_circle
        ActionKind.MEDIA -> R.drawable.ic_play_arrow
        ActionKind.CALL -> R.drawable.ic_phone
        ActionKind.OTHER -> R.drawable.ic_info
    }
    Surface(modifier = modifier, shape = PillShape, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.S, vertical = Spacing.Xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.Xs),
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(action.description, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The exact reply waiting to be sent, with two large buttons. Nothing is sent until "Send" is tapped or said. */
@Composable
internal fun ConfirmationCard(confirmation: Confirmation, onConfirm: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Surface(
        modifier = modifier.fillMaxWidth().border(2.dp, PitcrewTheme.colors.listening, MaterialTheme.shapes.large),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Text(
                text = stringResource(R.string.confirm_title, confirmation.conversation),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            // The whole message is shown, never cut, because the user is approving exactly this text.
            Text(
                text = "“${confirmation.text}”",
                modifier = Modifier.heightIn(max = 168.dp).verticalScroll(rememberScrollState()),
                style = PitcrewTheme.text.driveBody,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
                SecondaryButton(
                    text = stringResource(R.string.confirm_cancel),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onConfirm(false)
                    },
                    modifier = Modifier.weight(1f),
                    height = 72.dp,
                )
                PrimaryButton(
                    text = stringResource(R.string.confirm_send),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onConfirm(true)
                    },
                    modifier = Modifier.weight(1.3f),
                    height = 72.dp,
                    icon = R.drawable.ic_check,
                )
            }
        }
    }
}

/** An error from the session, with the one thing that can help. During a call the button only dismisses: End call is the retry. */
@Composable
internal fun ErrorPanel(error: DriveError, onTryAgain: () -> Unit, onOpenCrew: () -> Unit, modifier: Modifier = Modifier, duringCall: Boolean = false) {
    Column(modifier = modifier.fillMaxWidth().heightIn(min = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
        if (error.recoverable) {
            PrimaryButton(stringResource(if (duringCall) R.string.error_dismiss else R.string.error_try_again), onClick = onTryAgain, modifier = Modifier.fillMaxWidth(), height = TouchTarget.Driving, icon = if (duringCall) R.drawable.ic_close else R.drawable.ic_refresh)
        } else {
            PrimaryButton(stringResource(R.string.error_open_crew), onClick = onOpenCrew, modifier = Modifier.fillMaxWidth(), height = TouchTarget.Driving)
        }
    }
}

/**
 * The push-to-talk control: a full-width pill, 96 dp tall. Holding opens the microphone, releasing
 * sends. For TalkBack and switch access, a double tap starts and a second double tap stops.
 */
@Composable
internal fun HoldToTalk(listening: Boolean, onDown: () -> Unit, onUp: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    var toggledOn by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, PitcrewTheme.motion.standard(), label = "ptt-scale")
    val container by animateColorAsState(
        if (pressed || listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
        PitcrewTheme.motion.micro(),
        label = "ptt-colour",
    )
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val label = stringResource(if (listening || pressed) R.string.ptt_release else R.string.ptt_hold)
    val startDescription = stringResource(R.string.ptt_cd_start)
    val stopDescription = stringResource(R.string.ptt_cd_stop)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(96.dp)
            .scale(scale)
            .background(container, PillShape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDown()
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                            onUp()
                        }
                    },
                )
            }
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick(label = if (toggledOn) stopDescription else startDescription) {
                    toggledOn = !toggledOn
                    if (toggledOn) onDown() else onUp()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Icon(painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(36.dp), tint = onPrimary)
            Text(label, style = PitcrewTheme.text.driveLabel.copy(color = Color.Unspecified), color = onPrimary)
        }
    }
}

/** Read messages, music, next track: each sends its phrase through the session. Music pauses or plays, whichever applies. */
@Composable
internal fun QuickActions(onAction: (QuickAction) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        QuickActionTile(R.drawable.ic_chat, R.string.qa_messages, R.string.qa_messages_cd, Modifier.weight(1f)) { onAction(QuickAction.ReadMessages) }
        QuickActionTile(R.drawable.ic_play_arrow, R.string.qa_music, R.string.qa_music_cd, Modifier.weight(1f)) { onAction(QuickAction.Music) }
        QuickActionTile(R.drawable.ic_skip_next, R.string.qa_next, R.string.qa_next_cd, Modifier.weight(1f)) { onAction(QuickAction.Next) }
    }
}

@Composable
private fun QuickActionTile(
    @DrawableRes icon: Int,
    label: Int,
    description: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val contentDescription = stringResource(description)
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 80.dp).semantics { this.contentDescription = contentDescription },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.Xxs, vertical = Spacing.Xs).clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                text = stringResource(label),
                style = PitcrewTheme.text.driveLabel,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
