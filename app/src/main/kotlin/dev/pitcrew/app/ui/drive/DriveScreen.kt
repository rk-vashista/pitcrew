package dev.pitcrew.app.ui.drive

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.TurnRole

/** Font scales above this make the fixed Drive layout too tall for one screen, so it scrolls instead. */
private const val ScrollingFontScale = 1.3f
private val CompactOrbSize = 200.dp
private val MinOrbSize = 96.dp

/** What the user can do on Drive. */
@Stable
class DriveActions(
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    /** Ends the call in progress. Only offered while one is. */
    val onEndCall: () -> Unit = {},
    val onTalkDown: () -> Unit,
    val onTalkUp: () -> Unit,
    val onConfirm: (Boolean) -> Unit,
    val onQuickAction: (QuickAction) -> Unit,
    val onDismissError: () -> Unit,
    val onOpenCrew: () -> Unit,
    val onFixWarning: (DriveWarning) -> Unit,
    /** Opens Settings, where the wake phrase is changed. */
    val onChangePhrase: () -> Unit = {},
    /** Hides the reserved wake phrase banner for good. */
    val onDismissReservedNotice: () -> Unit = {},
) {
    companion object {
        val None = DriveActions(onStart = {}, onStop = {}, onTalkDown = {}, onTalkUp = {}, onConfirm = {}, onQuickAction = {}, onDismissError = {}, onOpenCrew = {}, onFixWarning = {})
    }
}

/**
 * The hero screen. Top to bottom: session control, crew status, a warning if something needs fixing,
 * the orb with its caption, then either the live transcript, a reply waiting for confirmation or an
 * error, and the talk and quick-action controls. At normal font sizes it never scrolls.
 *
 * @param level microphone level in 0..1, read only when the orb draws.
 */
@Composable
fun DriveScreen(state: DriveUiState, level: () -> Float, actions: DriveActions, modifier: Modifier = Modifier) {
    val scrolling = LocalDensity.current.fontScale > ScrollingFontScale
    val content = @Composable { fill: Boolean ->
        DriveContent(state, level, actions, fillHeight = fill)
    }
    Column(modifier = modifier.fillMaxSize().statusBarsPadding().padding(horizontal = Spacing.M)) {
        if (scrolling) {
            Column(Modifier.verticalScroll(rememberScrollState())) { content(false) }
        } else {
            content(true)
        }
    }
}

@Composable
private fun DriveContent(state: DriveUiState, level: () -> Float, actions: DriveActions, fillHeight: Boolean) {
    val motion = PitcrewTheme.motion
    Column(modifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
        DriveHeader(state.active, onStop = actions.onStop)
        state.warning?.let { WarningBanner(it, onFix = { actions.onFixWarning(it) }) }
        state.reservedPhrase?.let { ReservedPhraseBanner(it, onChange = actions.onChangePhrase, onDismiss = actions.onDismissReservedNotice) }
        CrewChips(state.crew, onClick = actions.onOpenCrew)
        val orbModifier = if (fillHeight) Modifier.weight(1f).fillMaxWidth() else Modifier.height(CompactOrbSize).fillMaxWidth()
        BoxWithConstraints(modifier = orbModifier, contentAlignment = Alignment.Center) {
            // With a warning and a long reply on screen the orb would shrink to a speck; the caption says the state.
            if (maxHeight >= MinOrbSize) {
                VoiceOrb(
                    phase = state.visual.orb,
                    level = level,
                    description = stringResource(R.string.cd_orb, captionText(state)),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        CaptionText(state)
        Column(modifier = Modifier.animateContentSize(motion.standard())) {
            AnimatedContent(
                targetState = state.panel(),
                transitionSpec = { fadeIn(motion.micro()) togetherWith fadeOut(motion.micro()) },
                label = "drive-panel",
            ) { panel ->
                when (panel) {
                    Panel.Start -> StartPanel(onStart = actions.onStart, starting = state.starting, progress = state.startProgress, onCancel = actions.onStop)
                    Panel.Confirm -> state.confirmation?.let { ConfirmationCard(it, onConfirm = actions.onConfirm) }
                    Panel.Error -> state.error?.let { ErrorPanel(it, duringCall = state.callActive, onTryAgain = actions.onDismissError, onOpenCrew = actions.onOpenCrew) }
                    Panel.Transcript -> TranscriptPanel(state.turns)
                }
            }
        }
        if (state.active) {
            if (state.callActive) {
                // Pitcrew does not listen during a call, so the talk controls give way to the one thing that is useful.
                EndCallPanel(onEndCall = actions.onEndCall)
            } else {
                HoldToTalk(
                    listening = state.visual.orb == OrbPhase.Listening,
                    onDown = actions.onTalkDown,
                    onUp = actions.onTalkUp,
                )
                QuickActions(onAction = actions.onQuickAction)
            }
        }
        Box(Modifier.height(Spacing.Xxs))
    }
}

private enum class Panel { Start, Transcript, Confirm, Error }

private fun DriveUiState.panel(): Panel = when {
    !active -> Panel.Start
    confirmation != null -> Panel.Confirm
    error != null -> Panel.Error
    else -> Panel.Transcript
}

@Composable
private fun captionText(state: DriveUiState): String = when (state.visual.caption) {
    Caption.NotDriving -> stringResource(R.string.caption_not_driving)
    Caption.Starting -> stringResource(R.string.caption_starting)
    Caption.OnCall -> stringResource(R.string.caption_on_call)
    Caption.Loading -> stringResource(R.string.caption_loading)
    Caption.ReadyWakeWord -> stringResource(R.string.caption_wake_word, state.wakePhrase)
    Caption.ReadyPushToTalk -> stringResource(R.string.caption_push_to_talk)
    Caption.Listening -> stringResource(R.string.caption_listening)
    Caption.Transcribing -> stringResource(R.string.caption_transcribing)
    Caption.Thinking -> stringResource(R.string.caption_thinking)
    Caption.Speaking -> stringResource(R.string.caption_speaking)
    Caption.Confirming -> stringResource(R.string.caption_confirming)
    Caption.Error -> state.error?.message ?: stringResource(R.string.caption_error)
}

@Composable
private fun CaptionText(state: DriveUiState) {
    val motion = PitcrewTheme.motion
    AnimatedContent(
        targetState = captionText(state),
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(motion.micro()) togetherWith fadeOut(motion.micro()) },
        label = "caption",
    ) { text ->
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            style = PitcrewTheme.text.driveCaption,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

private val previewCrew = listOf(
    CrewChip(ModelSlot.LISTENER, "Moonshine tiny", ChipStatus.Loaded),
    CrewChip(ModelSlot.THINKER, "Gemma 3 1B", ChipStatus.Loaded),
    CrewChip(ModelSlot.VOICE, "Piper Amy", ChipStatus.Loaded),
)

private fun previewState(
    orb: OrbPhase,
    caption: Caption,
    turns: List<TurnLine> = emptyList(),
    active: Boolean = true,
    confirmation: Confirmation? = null,
    error: DriveError? = null,
    warning: DriveWarning? = null,
    crew: List<CrewChip> = previewCrew,
) = DriveUiState(active = active, visual = VoiceVisual(orb, caption), turns = turns, confirmation = confirmation, error = error, crew = crew, warning = warning)

private val previewTurns = listOf(
    TurnLine(1, TurnRole.SYSTEM_EVENT, "Rahul says: where are you", null),
    TurnLine(2, TurnRole.ASSISTANT, "Sent.", ActionLine("Replied to Rahul", ActionKind.REPLIED)),
)

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveNotDrivingPreview() {
    PitcrewTheme {
        DriveScreen(
            previewState(OrbPhase.Off, Caption.NotDriving, active = false, crew = previewCrew.map { it.copy(status = ChipStatus.Ready) }),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveNoThinkerPreview() {
    PitcrewTheme {
        DriveScreen(
            previewState(
                OrbPhase.Off,
                Caption.NotDriving,
                active = false,
                crew = listOf(
                    previewCrew[0].copy(status = ChipStatus.Ready),
                    CrewChip(ModelSlot.THINKER, null, ChipStatus.Optional),
                    previewCrew[2].copy(status = ChipStatus.Ready),
                ),
            ),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveStartingPreview() {
    PitcrewTheme {
        DriveScreen(
            DriveUiState(
                active = false,
                starting = true,
                startProgress = StartProgress(ready = 1, total = 3),
                visual = VoiceVisual(OrbPhase.Working, Caption.Starting),
                crew = listOf(previewCrew[0], previewCrew[1].copy(status = ChipStatus.Loading), previewCrew[2].copy(status = ChipStatus.Ready)),
            ),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveOnCallPreview() {
    PitcrewTheme {
        DriveScreen(
            DriveUiState(active = true, callActive = true, visual = VoiceVisual(OrbPhase.Off, Caption.OnCall), crew = previewCrew, turns = previewTurns),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveListeningPreview() {
    PitcrewTheme { DriveScreen(previewState(OrbPhase.Listening, Caption.Listening, previewTurns), level = { 0.55f }, actions = DriveActions.None) }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveConfirmPreview() {
    PitcrewTheme {
        DriveScreen(
            previewState(OrbPhase.Confirming, Caption.Confirming, previewTurns, confirmation = Confirmation("Rahul", "I'm ten minutes away")),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveWarningPreview() {
    PitcrewTheme {
        DriveScreen(
            previewState(OrbPhase.Off, Caption.NotDriving, active = false, warning = DriveWarning.NotificationAccessOff),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

/** What the phone shows before the real tools are wired in: driving, with notification access still off. */
@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveWarningWhileDrivingPreview() {
    PitcrewTheme {
        DriveScreen(
            previewState(
                OrbPhase.Confirming, Caption.Confirming, previewTurns,
                confirmation = Confirmation("Rahul", "I'm ten minutes away, stuck behind a bus on the ring road, will call you when I park"),
                warning = DriveWarning.NotificationAccessOff,
            ),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveErrorPreview() {
    PitcrewTheme {
        DriveScreen(
            previewState(OrbPhase.Error, Caption.Error, error = DriveError("Could not hear you. Try again.", recoverable = true)),
            level = { 0f },
            actions = DriveActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveSpeakingPreview() {
    PitcrewTheme {
        DriveScreen(previewState(OrbPhase.Speaking, Caption.Speaking, previewTurns), level = { 0f }, actions = DriveActions.None)
    }
}

/** Names far longer than a chip: each stays on one line and the three chips keep the same height and top edge. */
@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun DriveLongModelNamesPreview() {
    val crew = listOf(
        CrewChip(ModelSlot.LISTENER, "Whisper large v3 turbo (multilingual)", ChipStatus.Loaded),
        CrewChip(ModelSlot.THINKER, "Gemma 3 1B instruct Q4_K_M", ChipStatus.Loading),
        CrewChip(ModelSlot.VOICE, null, ChipStatus.Missing),
    )
    PitcrewTheme {
        DriveScreen(previewState(OrbPhase.Ready, Caption.ReadyWakeWord, previewTurns, crew = crew), level = { 0f }, actions = DriveActions.None)
    }
}
