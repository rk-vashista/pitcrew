package dev.pitcrew.app.ui.drive

import dev.pitcrew.core.wake.WakePhrase
import androidx.compose.runtime.Immutable
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.TurnRole

/**
 * What the orb looks like. One shape and one colour per phase, always with a text caption, so
 * colour is never the only signal.
 */
enum class OrbPhase { Off, Ready, Listening, Working, Speaking, Confirming, Error }

/** The large line under the orb. Resolved to text in the UI; [Error] carries its own message. */
enum class Caption { NotDriving, Starting, OnCall, Loading, ReadyWakeWord, ReadyPushToTalk, Listening, Transcribing, Thinking, Speaking, Confirming, Error }

/** How far the crew has got while a start is in progress: [ready] of [total] members loaded. */
@Immutable
data class StartProgress(val ready: Int, val total: Int)

/** The orb and its caption for one moment. */
data class VoiceVisual(val orb: OrbPhase, val caption: Caption)

/** How far a crew member is on its way to being usable, as the status chips show it. */
/** [Optional] is an empty slot that nothing depends on: the thinker. */
enum class ChipStatus { Missing, Optional, Ready, Loading, Loaded, Failed }

/** One status chip: a crew slot, its model and how ready it is. */
@Immutable
data class CrewChip(val slot: ModelSlot, val name: String?, val status: ChipStatus)

/** The single most important problem to show above the orb, with a fix-it action. */
enum class DriveWarning { MicrophoneOff, CrewMissing, NotificationAccessOff }

/** A line of the live transcript. [text] is already cut to what fits. */
@Immutable
data class TurnLine(val id: Long, val role: TurnRole, val text: String, val action: ActionLine?)

@Immutable
data class ActionLine(val description: String, val kind: ActionKind)

/** A reply waiting for "Send" or "Cancel". [text] is the exact message. */
@Immutable
data class Confirmation(val conversation: String, val text: String)

/** Something went wrong. A recoverable error offers "Try again"; otherwise the user must fix something in Crew. */
@Immutable
data class DriveError(val message: String, val recoverable: Boolean)

/** Everything the Drive screen shows. The microphone level is separate, because it changes 20 times a second. */
@Immutable
data class DriveUiState(
    val active: Boolean = false,
    /** A start was accepted and the crew is loading: the Start control is disabled and says "Starting". */
    val starting: Boolean = false,
    val startProgress: StartProgress? = null,
    /** A phone call is in progress: the talk controls give way to End call, and Pitcrew does not listen. */
    val callActive: Boolean = false,
    val visual: VoiceVisual = VoiceVisual(OrbPhase.Off, Caption.NotDriving),
    val turns: List<TurnLine> = emptyList(),
    val confirmation: Confirmation? = null,
    val error: DriveError? = null,
    val crew: List<CrewChip> = emptyList(),
    val warning: DriveWarning? = null,
    /** The wake phrase the idle caption tells the user to say. */
    val wakePhrase: String = WakePhrase.DEFAULT,
    /**
     * The saved wake phrase when it is another assistant's hotword and the user has not dismissed the notice, else null.
     * The phrase is never changed for them; the banner explains and offers to change it.
     */
    val reservedPhrase: String? = null,
)

/**
 * The quick actions below the push-to-talk control, each sending a fixed phrase through the session. The
 * phrases are ones the rule-based router matches with full confidence (see `QuickActionTest`).
 */
enum class QuickAction {
    ReadMessages,
    Music,
    Next;

    /** What to say to the session. Music pauses when something is playing and plays otherwise. */
    fun utterance(mediaPlaying: Boolean): String = when (this) {
        ReadMessages -> "read my messages"
        Music -> if (mediaPlaying) "pause music" else "play music"
        Next -> "next song"
    }
}
