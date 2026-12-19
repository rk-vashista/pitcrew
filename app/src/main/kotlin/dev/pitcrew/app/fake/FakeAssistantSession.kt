package dev.pitcrew.app.fake

import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.ActionSummary
import dev.pitcrew.core.assistant.AssistantSession
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.CrewMember
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.core.assistant.Turn
import dev.pitcrew.core.assistant.TurnRole
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A scripted [AssistantSession] for exercising the UI before the real pipeline is wired in.
 *
 * After [begin] it loads a fake crew, then plays one realistic exchange: an incoming message from
 * Rahul is announced, the user dictates a reply, and Pitcrew asks for confirmation. Push-to-talk,
 * [submitText], [confirm] and [cancel] all work on top of that. Nothing here touches the
 * microphone, a model or the network.
 */
class FakeAssistantSession(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AssistantSession {
    private val _state = MutableStateFlow<AssistantState>(AssistantState.Idle)
    private val _transcript = MutableStateFlow<List<Turn>>(emptyList())
    private val _crew = MutableStateFlow(CrewStatus.Empty)
    private var script: Job? = null
    private var nextId = 1L

    override val state: StateFlow<AssistantState> = _state.asStateFlow()
    override val transcript: StateFlow<List<Turn>> = _transcript.asStateFlow()
    override val crewStatus: StateFlow<CrewStatus> = _crew.asStateFlow()

    /** Called when driving starts: loads the fake crew, then plays the demo exchange. */
    fun begin() {
        replaceScript {
            _transcript.value = emptyList()
            _crew.value = CrewStatus(
                listener = CrewMember("Moonshine tiny", LoadState.LOADING),
                thinker = CrewMember("FunctionGemma 270M", LoadState.LOADING),
                voice = CrewMember("Piper Amy", LoadState.LOADING),
            )
            delay(900)
            _crew.update { it.copy(listener = it.listener.copy(state = LoadState.LOADED)) }
            delay(700)
            _crew.update { it.copy(thinker = it.thinker.copy(state = LoadState.LOADED)) }
            delay(500)
            _crew.update { it.copy(voice = it.voice.copy(state = LoadState.LOADED)) }
            delay(2_500)
            announce()
        }
    }

    /** Called when driving stops. */
    fun end() {
        script?.cancel()
        _state.value = AssistantState.Idle
        _crew.value = CrewStatus.Empty
    }

    override suspend fun start() = Unit

    override fun stop() = end()

    override fun pushToTalkDown() {
        replaceScript { listen(forMillis = Long.MAX_VALUE) }
    }

    override fun pushToTalkUp() {
        if (_state.value !is AssistantState.Listening) return
        replaceScript { finishUtterance("What's the time") }
    }

    override fun cancel() {
        script?.cancel()
        _state.value = AssistantState.Idle
    }

    override fun confirm(accepted: Boolean) {
        val pending = _state.value as? AssistantState.AwaitingConfirmation ?: return
        val reply = pending.action as PendingAction.SendReply
        replaceScript {
            if (accepted) {
                speak("Sent.", ActionSummary("Replied to ${reply.conversation}", ActionKind.REPLIED))
            } else {
                speak("Okay, not sent.")
            }
        }
    }

    override fun submitText(text: String) {
        if (text.isBlank()) return
        replaceScript {
            addTurn(TurnRole.USER, text.trim())
            _state.value = AssistantState.Thinking
            delay(900)
            val lower = text.lowercase()
            when {
                "message" in lower -> speak("One new message, from Rahul. Where are you.", ActionSummary("Read 1 message", ActionKind.READ_MESSAGES))
                "next" in lower -> speak("Skipped to the next song.", ActionSummary("Skipped to next song", ActionKind.MEDIA))
                "play" in lower || "pause" in lower -> speak("Paused.", ActionSummary("Paused the music", ActionKind.MEDIA))
                else -> speak("It is ten past six.")
            }
        }
    }

    private suspend fun announce() {
        addTurn(TurnRole.SYSTEM_EVENT, "Rahul says: where are you")
        speakText("Rahul says: where are you")
        delay(1_200)
        listen(forMillis = 3_000)
        finishUtterance("Tell him I'm ten minutes away", then = {
            val reply = PendingAction.SendReply("fake-key", "com.whatsapp", "Rahul", "I'm ten minutes away")
            _state.value = AssistantState.AwaitingConfirmation("Send “${reply.text}” to ${reply.conversation}?", reply)
        })
    }

    private suspend fun listen(forMillis: Long) {
        var elapsed = 0L
        while (elapsed < forMillis) {
            val t = elapsed / 1000f
            // Syllable-like bursts: a fast sine under a slower envelope, with a floor of room noise.
            val level = (0.08f + 0.7f * abs(sin(t * 3.1f)) * abs(sin(t * 11f))).coerceIn(0f, 1f)
            _state.value = AssistantState.Listening(level)
            delay(FRAME_MILLIS)
            elapsed += FRAME_MILLIS
        }
    }

    private suspend fun finishUtterance(text: String, then: suspend () -> Unit = { answerTime() }) {
        _state.value = AssistantState.Transcribing
        delay(600)
        addTurn(TurnRole.USER, text)
        _state.value = AssistantState.Thinking
        delay(1_100)
        then()
    }

    private suspend fun answerTime() = speak("It is ten past six.")

    private suspend fun speak(text: String, action: ActionSummary? = null) {
        addTurn(TurnRole.ASSISTANT, text, action)
        speakText(text)
    }

    private suspend fun speakText(text: String) {
        _state.value = AssistantState.Speaking(text)
        delay(1_800)
        _state.value = AssistantState.Idle
    }

    private fun addTurn(role: TurnRole, text: String, action: ActionSummary? = null) {
        _transcript.update { it + Turn(nextId++, role, text, System.currentTimeMillis(), action) }
    }

    private fun replaceScript(block: suspend () -> Unit) {
        script?.cancel()
        script = scope.launch { block() }
    }

    private companion object {
        const val FRAME_MILLIS = 50L
    }
}
