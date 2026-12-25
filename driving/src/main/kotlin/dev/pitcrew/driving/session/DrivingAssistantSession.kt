package dev.pitcrew.driving.session

import dev.pitcrew.core.assistant.ActionKind
import dev.pitcrew.core.assistant.ActionSummary
import dev.pitcrew.core.assistant.AssistantSession
import dev.pitcrew.core.assistant.AssistantState
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.PendingAction
import dev.pitcrew.core.assistant.Turn
import dev.pitcrew.core.assistant.TurnRole
import dev.pitcrew.core.intent.CallReply
import dev.pitcrew.core.intent.CommandText
import dev.pitcrew.core.intent.Confirmation
import dev.pitcrew.core.intent.RouteResult
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.intent.VolumeChange
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.log.Redact
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.core.tools.Toolbox
import dev.pitcrew.driving.announce.AnnouncementPlanner
import dev.pitcrew.driving.announce.Plan
import dev.pitcrew.driving.announce.ReadOffer
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.pitcrew.core.intent.Intent as VoiceIntent
import dev.pitcrew.core.intent.OpenQuestion

/**
 * The assistant. One turn runs at a time: capture, transcribe, route, act, speak, and then an
 * optional follow-up listen without a wake word. Everything the user says, by voice or typed, goes
 * through [handleText], so `submitText` behaves exactly like speech.
 *
 * The class never touches Android. The microphone, the voice, the models and the clock arrive as
 * [SessionEngines], which is how the tests run it on virtual time.
 *
 * Threading: commands may be called from any thread. Each one hops onto [scope], which must be
 * single threaded (the production scope is), so the state below needs no locks.
 *
 * Safety invariant: [MessagesTool.reply][dev.pitcrew.core.tools.MessagesTool.reply] is called from
 * exactly one place, [resolveConfirmation], and only with a [PendingAction] that is in [awaiting]
 * when the user said yes or tapped confirm. A timeout, a no, anything unclear or a new command
 * discards it.
 */
internal class DrivingAssistantSession(
    private val scope: CoroutineScope,
    private val settings: StateFlow<PitcrewSettings>,
    private val tools: Toolbox,
    private val engines: SessionEngines,
    private val clock: SessionClock,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val log: SessionLog = SessionLog.None,
    private val onStopDriving: () -> Unit = {},
    /** How long a burst of messages is collected before it is announced as one. */
    private val messageSettleMillis: Long = MESSAGE_SETTLE_MILLIS,
    /** True for Pitcrew's own debug test messages, the only message text that may reach a (debug) log. */
    private val isOwnTestMessage: (IncomingMessage) -> Boolean = { false },
) : AssistantSession {
    private val _state = MutableStateFlow<AssistantState>(AssistantState.Idle)
    private val _transcript = MutableStateFlow<List<Turn>>(emptyList())
    private val _crew = MutableStateFlow(CrewStatus.Empty)

    override val state: StateFlow<AssistantState> = _state.asStateFlow()
    override val transcript: StateFlow<List<Turn>> = _transcript.asStateFlow()
    override val crewStatus: StateFlow<CrewStatus> = _crew.asStateFlow()

    // --- Mutable session state. Only touched on [scope]. ---
    private var started = false
    private var drivingMode = false
    private var turnJob: Job? = null
    private var toolJobs: List<Job> = emptyList()
    private var awaiting: Awaiting? = null
    private var confirmTimer: Job? = null
    private var activeCapture: CaptureHandle? = null

    // A push-to-talk release belongs to the capture its press opened and to nothing else. [heldPress] is the press whose control is
    // down now; [capturePress] is the press that opened [activeCapture] (NO_PRESS for a wake, a talk or a follow-up capture).
    // Neither outlives the capture or the session, so one press can never shorten a later capture.
    private var pressSeq = 0L
    private var heldPress = NO_PRESS
    private var capturePress = NO_PRESS
    private var nextTurnId = 1L
    private var lastSpoken: String? = null
    private var lastMessage: IncomingMessage? = null
    private var notifiedMissing = emptySet<Requirement>()
    private val queue = ArrayDeque<Announcement>()
    private val planner = AnnouncementPlanner(engines.summarizer)

    // New messages wait here for the settle window, so a burst is announced once. Not part of any turn.
    private val pendingMessages = ArrayList<IncomingMessage>()
    private var settleJob: Job? = null
    private var burstStartedAt = 0L

    // What the phone is doing about calls. A call owns the microphone and the speaker, so while one rings or runs
    // nothing but the call question is said, and from the moment it is answered nothing is said or heard at all.
    private val _callPhase = MutableStateFlow(CallPhase.IDLE)
    private var phase = CallPhase.IDLE
    private var ringingCall: IncomingCall? = null
    private var answeringCall = false

    // How many replies to the call question made no sense, so that it is asked again only every other time.
    private var callUnknowns = 0

    /** True while a call rings and nobody has taken it. Then every utterance is about the call, and nothing else is routed. */
    private val callRinging: Boolean
        get() = phase == CallPhase.RINGING || (ringingCall != null && phase != CallPhase.OFFHOOK)

    /**
     * What the phone is doing about calls. The runtime releases the microphone while this is [CallPhase.OFFHOOK], which it
     * stays while a second call waits.
     */
    val callPhase: StateFlow<CallPhase> = _callPhase.asStateFlow()

    // Who the last read-out covered when it covered several conversations, so "reply" asks instead of guessing.
    private var replyAmbiguity: List<String> = emptyList()
    private var loggableContext = false

    /** Latency of the most recent turn, for the diagnostics and the device tests. */
    @Volatile
    var lastTiming: TurnTiming? = null
        private set

    /** True when a wake word detection would start a turn: driving, started and nothing running. */
    val acceptsWake: Boolean
        get() = started && drivingMode && turnJob == null && phase == CallPhase.IDLE

    /** True while a turn (listening, thinking or speaking) is running. */
    val isBusy: Boolean
        get() = turnJob != null

    private sealed interface Awaiting {
        /** A drafted reply the user must confirm. [attempts] counts unclear answers. */
        data class Confirm(val action: PendingAction.SendReply, val prompt: String, val attempts: Int = 0) : Awaiting

        /** "Reply to Rahul" was said without text; the next utterance is the text. */
        data class ReplyText(val target: IncomingMessage) : Awaiting

        /** "Message from Rahul. Read it?", "Want me to read it all?", "Keep going?" */
        data class ReadOffer(val offer: dev.pitcrew.driving.announce.ReadOffer) : Awaiting

        /** "Call from Rahul. Answer?" Stays open for as long as the phone rings. */
        data object CallOffer : Awaiting

        /** "Skip to the next track?" for something only the language model thought it heard. Runs [intent] on a yes. */
        data class ActionConfirm(val intent: VoiceIntent, val prompt: String) : Awaiting
    }

    private sealed interface Announcement {
        /** The messages collected in [pendingMessages], announced together. */
        data object Messages : Announcement

        data class Call(val call: IncomingCall) : Announcement
    }

    /**
     * What started the listen. Only [WAKE_WORD] may pull audio from just before the capture: after the wake
     * word nothing of Pitcrew's own is playing, whereas [TALK] can interrupt its speech and [FOLLOW_UP]
     * starts right after it.
     */
    private enum class Source { PUSH_TO_TALK, WAKE_WORD, TALK, FOLLOW_UP }

    /** Times for one turn, in milliseconds. */
    data class TurnTiming(
        val transcribeMillis: Long,
        val routeMillis: Long,
        /** From the end of the capture to the moment the voice was asked to speak. */
        val captureEndToSpeakMillis: Long,
        val source: RouteSource?,
    )

    // ---------------------------------------------------------------- lifecycle

    override suspend fun start() {
        onScope {
            if (started) return@onScope
            started = true
            _crew.value = engines.loader.describe()
            engines.loader.load { _crew.value = it }
            subscribeToTools()
        }
    }

    override fun stop() {
        scope.launch { shutDown() }
    }

    /** Stops everything and frees the models. Also used by the controller. */
    suspend fun shutDown() {
        onScope {
            drivingMode = false
            started = false
            turnJob?.cancel()
            turnJob = null
            heldPress = NO_PRESS
            capturePress = NO_PRESS
            toolJobs.forEach { it.cancel() }
            toolJobs = emptyList()
            clearAwaiting()
            queue.clear()
            ringingCall = null
            phase = CallPhase.IDLE
            _callPhase.value = CallPhase.IDLE
            settleJob?.cancel()
            settleJob = null
            pendingMessages.clear()
            activeCapture?.cancel()
            engines.speaker.stop()
            engines.loader.unload { _crew.value = it }
            _state.value = AssistantState.Idle
        }
    }

    /** Called by the service when the foreground session begins or ends. */
    fun setDrivingMode(on: Boolean) {
        scope.launch {
            drivingMode = on
            if (on) pump()
        }
    }

    /** Shows [message] as the session state, for failures outside a turn such as a missing permission. */
    fun reportError(message: String, recoverable: Boolean) {
        PitcrewLog.w(PitcrewLog.SESSION, "error shown to the user: $message")
        scope.launch { _state.value = AssistantState.Error(message, recoverable) }
    }

    /** Clears an [reportError] or turn error once the cause is gone. */
    fun clearError() {
        scope.launch { if (_state.value is AssistantState.Error) _state.value = restingState() }
    }

    /** Publishes a crew status change that happened outside [start], such as a voice reload. */
    fun publishCrew(status: CrewStatus) {
        _crew.value = status
    }

    /** Refreshes [crewStatus] from what is installed, without loading. */
    suspend fun refreshCrew() {
        if (!started) _crew.value = engines.loader.describe()
    }

    // ---------------------------------------------------------------- commands

    override fun pushToTalkDown() {
        scope.launch {
            val press = ++pressSeq
            heldPress = press
            PitcrewLog.i(PitcrewLog.SESSION, "push to talk down (press $press)")
            startTurn { listenTurn(Source.PUSH_TO_TALK, press = press) }
        }
    }

    override fun pushToTalkUp() {
        scope.launch {
            val press = heldPress
            heldPress = NO_PRESS
            // Only the capture this press opened is ended by its release. A release that comes late, twice, or with nothing held
            // (a wake capture, a follow-up window, a call question) must leave whatever is listening alone.
            val ends = press != NO_PRESS && capturePress == press
            PitcrewLog.i(PitcrewLog.SESSION, "push to talk up (press $press), ${if (ends) "ending its capture" else "no capture of this press is open"}")
            if (ends) activeCapture?.finish()
        }
    }

    /** The wake word, the headset button or the notification's Talk action. Ignored while a turn runs. */
    fun onWake(preRollSeconds: Float? = null) {
        scope.launch {
            if (started && turnJob == null) {
                wakePreRollSeconds = preRollSeconds
                startTurn { listenTurn(Source.WAKE_WORD) }
            }
        }
    }

    /** How much audio from before the capture to keep after the wake phrase; null for the default. Set by [onWake]. */
    private var wakePreRollSeconds: Float? = null

    /** Talk pressed on a notification or headset: starts a turn, interrupting speech. */
    fun onTalk() {
        scope.launch { startTurn { listenTurn(Source.TALK) } }
    }

    override fun cancel() {
        scope.launch {
            turnJob?.cancel()
            turnJob = null
            clearAwaiting()
            engines.speaker.stop()
            _state.value = AssistantState.Idle
            pump()
        }
    }

    override fun confirm(accepted: Boolean) {
        scope.launch {
            val pending = awaiting
            if (pending == null) return@launch
            startTurn {
                when (pending) {
                    is Awaiting.Confirm -> resolveConfirmation(accepted)
                    is Awaiting.ReadOffer -> if (accepted) acceptOffer(pending.offer) else declineOffer(pending.offer)
                    is Awaiting.CallOffer -> if (accepted) answerCall() else rejectCall()
                    is Awaiting.ActionConfirm -> {
                        clearAwaiting()
                        if (accepted) execute(pending.intent, "") else say(Phrases.OKAY)
                    }
                    is Awaiting.ReplyText -> {
                        clearAwaiting()
                        say(Phrases.CANCELLED)
                    }
                }
            }
        }
    }

    override fun submitText(text: String) = submit(text, TRIGGER_TEXT)

    /** What came after the wake phrase in the same breath: the command, already transcribed. */
    fun submitWakeCommand(text: String, burst: FloatArray? = null, heard: String = text) = submit(text, TRIGGER_WAKE_INLINE, burst, heard)

    private fun submit(text: String, trigger: String, audio: FloatArray? = null, heard: String = text) {
        val spoken = text.trim()
        if (spoken.isEmpty()) return
        scope.launch {
            startTurn {
                // The audio of a command said in the wake phrase's own breath never passes through a capture; keep it for the debug store.
                if (audio != null) engines.utterances.record(audio, heard)
                append(TurnRole.USER, spoken)
                handleText(spoken, userSpokeAt = clock.elapsedMillis(), transcribeMillis = 0, source = null, trigger = trigger)
            }
        }
    }

    // ---------------------------------------------------------------- turn plumbing

    private suspend fun <T> onScope(block: suspend () -> T): T = withContext(scope.coroutineContext.minusKey(Job)) { block() }

    /** Cancels whatever is running and runs [block] as the one turn. */
    private fun startTurn(block: suspend () -> Unit) {
        turnJob?.cancel()
        // The notes of a turn belong beside the audio of that turn. A typed command or an announcement has none.
        engines.utterances.nextTurn()
        engines.speaker.stop()
        confirmTimer?.cancel()
        val job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                log.log("turn failed: ${e::class.simpleName}")
                _state.value = AssistantState.Error(errorText(e), recoverable = true)
            }
        }
        turnJob = job
        job.invokeOnCompletion {
            scope.launch {
                if (turnJob === job) {
                    turnJob = null
                    val current = _state.value
                    if (current !is AssistantState.Error) _state.value = restingState()
                    armConfirmTimer()
                    pump()
                }
            }
        }
    }

    /**
     * Shows [next], except while a reply is waiting for yes or no: then the confirmation prompt stays on
     * screen, with its two buttons, whatever the microphone or the voice is doing.
     */
    private fun setActive(next: AssistantState) {
        if (awaiting is Awaiting.Confirm) return
        _state.value = next
    }

    private fun restingState(): AssistantState {
        val a = awaiting
        return if (a is Awaiting.Confirm) AssistantState.AwaitingConfirmation(a.prompt, a.action) else AssistantState.Idle
    }

    private fun errorText(e: Throwable): String = when (e) {
        is SecurityException -> "Pitcrew needs the microphone. Allow it in settings."
        is IllegalStateException -> e.message?.takeIf { it.startsWith("Microphone") } ?: "Something went wrong."
        else -> "Something went wrong."
    }

    // ---------------------------------------------------------------- listening

    private suspend fun listenTurn(source: Source, noSpeechSeconds: Float? = null, press: Long = NO_PRESS) {
        if (phase == CallPhase.OFFHOOK) {
            // In a call the microphone is the call's.
            PitcrewLog.i(PitcrewLog.SESSION, "not listening ($source): a call is in progress")
            return
        }
        val followUp = settings.value.followUpSeconds
        val noSpeech = noSpeechSeconds ?: if (source == Source.FOLLOW_UP) followUp.toFloat() else null
        val options = captureOptions(source)
        PitcrewLog.i(PitcrewLog.SESSION, "listening ($source, silence ${options.silenceSeconds} s, pre-roll ${options.preRollSeconds} s, phone ${phase.name.lowercase()})")
        // The car's microphone takes a moment to open: wait for it before the tone, or the user speaks into the gap.
        // While a call rings or runs it owns the Bluetooth link, so the phone's own microphone is used.
        try {
            engines.capturer.prepare(allowCarMic = phase == CallPhase.IDLE && ringingCall == null)
        } catch (e: CancellationException) {
            engines.capturer.cancelPrepared()
            throw e
        }
        setActive(AssistantState.Listening(0f))
        engines.cues.listeningStarted()
        val handle = engines.capturer.begin(scope, noSpeech, options)
        activeCapture = handle
        capturePress = press
        // Let go before the microphone was open: this capture, and only this one, ends at once.
        if (press != NO_PRESS && heldPress != press) handle.finish()
        val levels = scope.launch {
            handle.level.collect { level ->
                if (_state.value is AssistantState.Listening) setActive(AssistantState.Listening(level))
            }
        }
        val heard = try {
            handle.await()
        } catch (e: CancellationException) {
            handle.cancel()
            throw e
        } finally {
            levels.cancel()
            activeCapture = null
            capturePress = NO_PRESS
            engines.cues.listeningEnded()
        }
        val endOfSpeech = clock.elapsedMillis()
        if (!heard.speech && heard.pcm.size < MICRO_CAPTURE_SAMPLES) {
            // A capture that ended almost as it began (a button bounce, a microphone that just changed route): nothing was asked.
            PitcrewLog.i(PitcrewLog.SESSION, "ignored a micro-capture of ${heard.pcm.size * 1000 / 16_000} ms with no speech ($source)")
            return
        }
        if (!heard.speech) {
            PitcrewLog.i(PitcrewLog.SESSION, "no speech heard ($source)")
            engines.utterances.record(heard.pcm, "")
            // A follow-up that nobody answers is normal. Anything the user started on purpose deserves a word.
            if (source != Source.FOLLOW_UP) say(Phrases.NOT_UNDERSTOOD)
            return
        }
        setActive(AssistantState.Transcribing)
        val text = engines.transcriber.transcribe(heard.pcm).trim()
        val transcribed = clock.elapsedMillis()
        PitcrewLog.i(PitcrewLog.SESSION, "transcribed ${"%.1f".format(heard.pcm.size / 16_000f)} s of audio in ${transcribed - endOfSpeech} ms, ${text.length} characters")
        PitcrewLog.user(PitcrewLog.SESSION) { "heard: \"$text\"" }
        engines.utterances.record(heard.pcm, text)
        if (text.isEmpty()) {
            if (source != Source.FOLLOW_UP) say(Phrases.NOT_UNDERSTOOD)
            return
        }
        append(TurnRole.USER, text)
        handleText(text, userSpokeAt = endOfSpeech, transcribeMillis = transcribed - endOfSpeech, source = source, trigger = source.name)
    }

    /** A yes or no ends sooner than a command. Only the wake word may include the audio just before it. */
    private fun captureOptions(source: Source): CaptureOptions = when {
        source == Source.WAKE_WORD -> CaptureOptions.AfterWakeWord.copy(
            preRollSeconds = wakePreRollSeconds ?: CaptureOptions.AfterWakeWord.preRollSeconds,
        )
        source == Source.FOLLOW_UP && awaiting.let { it is Awaiting.Confirm || it is Awaiting.ReadOffer || it is Awaiting.CallOffer || it is Awaiting.ActionConfirm } -> CaptureOptions.Answer
        else -> CaptureOptions.Command
    }

    /** Listens once more after Pitcrew asked something, without needing the wake word. */
    private suspend fun followUpIfWanted() {
        if (!drivingMode || settings.value.followUpSeconds <= 0) return
        delay(SETTLE_MILLIS)
        listenTurn(Source.FOLLOW_UP)
    }

    // ---------------------------------------------------------------- understanding

    private suspend fun handleText(text: String, userSpokeAt: Long, transcribeMillis: Long, source: Source?, trigger: String) {
        setActive(AssistantState.Thinking)
        val routeStart = clock.elapsedMillis()
        openTiming(userSpokeAt, transcribeMillis)
        val turn = ++turnSeq
        trace { "turn $turn: trigger=$trigger heard=\"$text\" phone=${phase.name.lowercase()} waiting-for=${awaiting?.let { it::class.simpleName } ?: "nothing"}" }

        // A ringing phone owns the conversation: whatever is said is an answer to the call, or nothing. It is never music or messages.
        if (callRinging) {
            handleRingingReply(text, turn)
            return
        }

        val handled = awaiting?.let { handleAwaiting(it, text, source) } ?: false
        if (handled) {
            trace { "turn $turn: handled as the answer to ${awaiting?.let { it::class.simpleName } ?: "the open question"}" }
            return
        }

        // What follows the wake phrase and any filler ("okay, we will pause") is the command.
        val command = CommandText.strip(text, settings.value.wakePhrase)
        trace { "turn $turn: command=\"$command\"${if (command == text) " (nothing to strip)" else ""}" }
        if (command.isEmpty()) {
            // Only the wake phrase or a filler was said: nothing was asked.
            if (source != Source.FOLLOW_UP) say(Phrases.NOT_UNDERSTOOD)
            return
        }
        val context = routerContext()
        val result = engines.router.route(command, context)
        routeMillis = clock.elapsedMillis() - routeStart
        routeSource = result.source
        trace { "turn $turn: routed ${describe(result)} in $routeMillis ms" }
        if (result.source == RouteSource.MODEL && needsConfirmation(result.intent)) {
            // The model's guess is not trusted with anything that is hard to take back: ask first.
            val prompt = Phrases.confirmAction(result.intent)
            trace { "turn $turn: gate: ${result.intent::class.simpleName} came from the model, asking \"$prompt\" first" }
            awaiting = Awaiting.ActionConfirm(result.intent, prompt)
            say(prompt, expectAnswer = true)
            return
        }
        execute(result.intent, command)
    }

    private fun describe(result: RouteResult): String = "${result.intent} (${result.source}, ${"%.2f".format(result.confidence)})"

    /** Intents that, coming from the language model alone, are confirmed before they run. Resume and pause are low risk. */
    private fun needsConfirmation(intent: VoiceIntent): Boolean = when (intent) {
        VoiceIntent.MediaNext, VoiceIntent.MediaPrevious, VoiceIntent.Stop, VoiceIntent.AnswerCall, VoiceIntent.RejectCall -> true
        else -> false
    }

    /**
     * The phone is ringing and the user said something. It answers, declines, or is ignored; the call question stays open and is
     * asked again only every other time it makes no sense, so a driver is not nagged over a ringtone.
     */
    private suspend fun handleRingingReply(text: String, turn: Long) {
        val wake = settings.value.wakePhrase
        var reply = CallReply.parse(text, wake)
        if (reply == CallReply.UNKNOWN) {
            // A clear command the rules know ("get the phone") still counts, but only as an answer or a decline.
            val peek = engines.fastRouter.route(CommandText.strip(text, wake).ifBlank { text }, routerContext())
            if (peek.confidence >= CONFIDENT) {
                reply = when (peek.intent) {
                    VoiceIntent.AnswerCall -> CallReply.ANSWER
                    VoiceIntent.RejectCall -> CallReply.DECLINE
                    else -> CallReply.UNKNOWN
                }
            }
        }
        trace { "turn $turn: call reply $reply (the phone is ringing, so nothing else is routed)" }
        when (reply) {
            CallReply.ANSWER -> answerCall()
            CallReply.DECLINE -> rejectCall()
            CallReply.UNKNOWN -> {
                callUnknowns++
                val ask = awaiting is Awaiting.CallOffer && callUnknowns % 2 == 1
                trace { "turn $turn: not an answer or a decline (#$callUnknowns), ${if (ask) "asking again" else "ignored"}" }
                if (ask) say(Phrases.ASK_CALL_AGAIN)
            }
        }
    }

    // The number of the turn in the debug trace, so the lines of one turn can be followed in the log.
    private var turnSeq = 0L

    /** One line of the per-turn debug trace. Debug builds only, and the only place text the user said is written. */
    private inline fun trace(message: () -> String) {
        if (!PitcrewLog.debug) return
        val line = message()
        PitcrewLog.d(PitcrewLog.TURN, line)
        // The same lines go beside the saved audio, so a recorded utterance carries what became of it.
        engines.utterances.annotate(line)
    }

    private fun describe(result: ToolResult): String = when (result) {
        ToolResult.Success -> "Success"
        is ToolResult.Failure -> "Failure(${result.reason}, \"${result.message}\")"
    }

    // Latency bookkeeping for one turn: set when the text is known, closed when the voice is first asked to speak.
    private var timingOpen = false
    private var spokeAt = 0L
    private var transcribeMillis = 0L
    private var routeMillis = 0L
    private var routeSource: RouteSource? = null

    private fun openTiming(userSpokeAt: Long, transcribed: Long) {
        timingOpen = true
        spokeAt = userSpokeAt
        transcribeMillis = transcribed
        routeMillis = 0
        routeSource = null
    }

    private fun markReplyStart() {
        if (!timingOpen) return
        timingOpen = false
        lastTiming = TurnTiming(transcribeMillis, routeMillis, clock.elapsedMillis() - spokeAt, routeSource)
    }

    /** Returns true when [text] answered the open question and nothing more is needed. */
    private suspend fun handleAwaiting(pending: Awaiting, text: String, source: Source?): Boolean {
        // Pitcrew's own question ends in "Send it?", "Read it?" or "Answer?". Over a car speaker its tail can still
        // be in the air when the follow-up microphone opens, and the bare verb would read as a yes. Ignore an
        // utterance that is only the question's own last words, heard straight after it.
        // A call question is not guarded: the user's own "answer" is exactly the question's last word, and over a ringing
        // phone a missed answer costs the call, while a stray one costs a hang-up.
        val guarded = pending !is Awaiting.CallOffer && (pending !is Awaiting.ReadOffer || pending.offer.echoGuard)
        if (guarded && source == Source.FOLLOW_UP && echoesQuestion(text) && Confirmation.parse(text, verbOf(pending)) == Confirmation.YES) {
            log.log("ignored an echo of the question")
            if (pending is Awaiting.Confirm) {
                if (pending.attempts >= 1) {
                    clearAwaiting()
                    say(Phrases.NOT_SENT)
                } else {
                    awaiting = pending.copy(attempts = pending.attempts + 1)
                    say(Phrases.ASK_YES_NO, expectAnswer = true)
                }
            }
            return true
        }
        when (pending) {
            is Awaiting.Confirm -> {
                when (Confirmation.parse(text, "send")) {
                    Confirmation.YES -> resolveConfirmation(true)
                    Confirmation.NO -> resolveConfirmation(false)
                    Confirmation.UNKNOWN -> {
                        // A clear new command replaces the draft; anything else asks again, then gives up. Never sends.
                        val peek = engines.fastRouter.route(text, routerContext())
                        if (peek.confidence >= CONFIDENT && peek.intent !is VoiceIntent.FreeForm) {
                            clearAwaiting()
                            return false
                        }
                        if (pending.attempts >= 1) {
                            clearAwaiting()
                            say(Phrases.NOT_SENT)
                        } else {
                            awaiting = pending.copy(attempts = pending.attempts + 1)
                            say(Phrases.ASK_YES_NO, expectAnswer = true)
                        }
                    }
                }
                return true
            }
            is Awaiting.ReplyText -> {
                if (isCancelWord(text)) {
                    clearAwaiting()
                    say(Phrases.CANCELLED)
                    return true
                }
                clearAwaiting()
                draftReply(pending.target, text.trim().trimEnd('.').trim())
                return true
            }
            is Awaiting.ReadOffer -> {
                val answer = Confirmation.parse(text, "read")
                when {
                    answer == Confirmation.YES || pending.offer.accepts(text) -> acceptOffer(pending.offer)
                    answer == Confirmation.NO -> declineOffer(pending.offer)
                    else -> {
                        clearAwaiting()
                        return false
                    }
                }
                return true
            }
            is Awaiting.CallOffer -> {
                // While the phone rings handleText never gets here (see handleRingingReply). The call is gone: forget the question.
                clearAwaiting()
                return false
            }
            is Awaiting.ActionConfirm -> {
                when (Confirmation.parse(text, "do")) {
                    Confirmation.YES -> {
                        clearAwaiting()
                        execute(pending.intent, text)
                    }
                    Confirmation.NO -> {
                        clearAwaiting()
                        say(Phrases.OKAY)
                    }
                    // Anything else is a new command, and the guess is dropped unrun.
                    Confirmation.UNKNOWN -> {
                        clearAwaiting()
                        return false
                    }
                }
                return true
            }
        }
    }

    private fun verbOf(pending: Awaiting): String = when (pending) {
        is Awaiting.Confirm -> "send"
        is Awaiting.ReadOffer -> "read"
        is Awaiting.CallOffer -> "answer"
        is Awaiting.ActionConfirm -> "do"
        is Awaiting.ReplyText -> "send"
    }

    /** True when [text] is just the last few words of what Pitcrew most recently said. */
    private fun echoesQuestion(text: String): Boolean {
        val heard = words(text)
        val said = words(lastSpoken ?: return false)
        if (heard.isEmpty() || heard.size > MAX_ECHO_WORDS || heard.size > said.size) return false
        return said.takeLast(heard.size) == heard
    }

    private fun words(text: String): List<String> =
        text.lowercase().replace(Regex("""[^a-z0-9' ]"""), " ").split(' ').filter { it.isNotEmpty() }

    private fun isCancelWord(text: String): Boolean {
        val n = text.lowercase().replace(Regex("""[^a-z' ]"""), " ").trim().replace(Regex("""\s+"""), " ")
        return n in setOf("cancel", "never mind", "nevermind", "forget it", "abort", "stop", "cancel that", "cancel it", "no don't", "don't")
    }

    private suspend fun routerContext(): RouterContext {
        val unread = runCatching { tools.messages.unread() }.getOrDefault(emptyList())
        val call = runCatching { tools.calls.ringing() }.getOrNull()
        val playing = runCatching { tools.media.isPlaying() }.getOrDefault(false)
        val now = if (playing) runCatching { tools.media.nowPlaying() }.getOrNull() else null
        return RouterContext(
            incomingCall = call,
            lastMessageRead = lastMessage,
            unreadCount = unread.size,
            mediaPlaying = playing,
            nowPlaying = now,
        )
    }

    // ---------------------------------------------------------------- acting

    private suspend fun execute(intent: VoiceIntent, original: String) {
        trace { "turn $turnSeq: act $intent" }
        when (intent) {
            is VoiceIntent.ReadMessages -> readMessages(intent.from)
            is VoiceIntent.Reply -> reply(intent)
            is VoiceIntent.SendMessage -> sendMessage(intent)
            VoiceIntent.MediaPlay -> media("Playing.") { tools.media.play() }
            VoiceIntent.MediaPause -> media("Paused.") { tools.media.pause() }
            is VoiceIntent.Volume -> volume(intent.change)
            VoiceIntent.MediaNext -> media("Next.") { tools.media.next() }
            VoiceIntent.MediaPrevious -> media("Previous.") { tools.media.previous() }
            is VoiceIntent.MediaPlayQuery -> media("Playing ${intent.query}.") { tools.media.playFromSearch(intent.query) }
            VoiceIntent.AnswerCall -> answerCall()
            VoiceIntent.RejectCall -> rejectCall()
            VoiceIntent.WhatTime -> say(Phrases.time(clock.wallMillis(), zone))
            VoiceIntent.Stop -> {
                say(Phrases.STOPPING, ActionSummary("Stopped driving mode", ActionKind.OTHER))
                onStopDriving()
            }
            VoiceIntent.Repeat -> say(lastSpoken ?: Phrases.NOTHING_TO_REPEAT, recordRepeat = false)
            VoiceIntent.Help -> say(Phrases.HELP)
            is VoiceIntent.FreeForm -> freeForm(original)
        }
    }

    private suspend fun volume(change: VolumeChange) {
        val ok = when (change) {
            VolumeChange.UP -> "Volume up."
            VolumeChange.DOWN -> "Volume down."
            VolumeChange.MUTE -> "Muted."
            VolumeChange.UNMUTE -> "Unmuted."
        }
        media(ok) { tools.media.changeVolume(change) }
    }

    private suspend fun media(ok: String, call: suspend () -> ToolResult) {
        val result = call()
        trace { "turn $turnSeq: result ${describe(result)}" }
        when (result) {
            ToolResult.Success -> say(ok, ActionSummary(ok.trimEnd('.'), ActionKind.MEDIA))
            // The media tool words its own failures ("Apple Music didn't respond."), because only it knows which app and why.
            is ToolResult.Failure -> say(
                result.message.takeIf { it.isNotBlank() && result.reason in SPOKEN_MEDIA_FAILURES } ?: failureText(result, "media"),
            )
        }
    }

    private fun failureText(result: ToolResult.Failure, what: String): String = when (result.reason) {
        FailureReason.PERMISSION_MISSING -> when (what) {
            "call", "decline" -> Phrases.NEED_CALL_PERMISSION
            else -> Phrases.NEED_NOTIFICATION_ACCESS
        }
        FailureReason.NOT_FOUND -> when (what) {
            "call", "decline" -> Phrases.NO_CALL
            "media" -> "Nothing is playing."
            else -> "I couldn't find that."
        }
        FailureReason.NOT_SUPPORTED -> when (what) {
            "call" -> Phrases.CANNOT_ANSWER
            "decline" -> Phrases.CANNOT_DECLINE
            "media" -> "That app can't do that."
            else -> "I can't do that here."
        }
        FailureReason.FAILED -> when (what) {
            "call" -> Phrases.CANNOT_ANSWER
            "decline" -> Phrases.CANNOT_DECLINE
            else -> Phrases.FAILED
        }
    }

    // -- messages

    private suspend fun readMessages(from: String?) {
        if (Requirement.NOTIFICATION_ACCESS in tools.availability.missing.value) {
            say(Phrases.NEED_NOTIFICATION_ACCESS)
            return
        }
        val all = tools.messages.unread()
        loggableContext = all.isNotEmpty() && all.all(isOwnTestMessage)
        val plan = planner.onDemand(all, from)
        if (plan != null) {
            speakPlan(plan)
            return
        }
        // "What did he say" with nothing unread: fall back to the last message heard.
        val last = lastMessage?.takeIf { from == null || it.matches(from) }
        if (last != null && last.text.isNotBlank() && from == null) {
            speakPlan(planner.again(last))
            return
        }
        say(if (from == null) Phrases.NO_MESSAGES else "No new messages from $from.")
    }

    private fun IncomingMessage.matches(name: String): Boolean =
        sender.contains(name, ignoreCase = true) || conversationTitle?.contains(name, ignoreCase = true) == true

    /** Speaks [plan]: remembers what "reply" now refers to, holds its question open, and listens for the answer. */
    private suspend fun speakPlan(plan: Plan) {
        lastMessage = plan.focus
        replyAmbiguity = if (plan.focus == null) plan.ambiguous else emptyList()
        plan.offer?.let { awaiting = Awaiting.ReadOffer(it) }
        // Only Pitcrew's own debug test messages may be logged, and only in a debuggable build.
        if (loggableContext) PitcrewLog.d(PitcrewLog.SESSION, "spoke: ${plan.text}")
        say(plan.text, plan.action, expectAnswer = plan.expectAnswer || plan.offer != null, loggable = loggableContext)
    }

    private suspend fun acceptOffer(offer: ReadOffer) {
        clearAwaiting()
        speakPlan(offer.accept())
    }

    private suspend fun declineOffer(offer: ReadOffer) {
        clearAwaiting()
        val next = offer.decline
        if (next == null) say(Phrases.OKAY) else speakPlan(next())
    }

    private suspend fun dismissOffer() {
        clearAwaiting()
        say(Phrases.OKAY)
    }

    private suspend fun reply(intent: VoiceIntent.Reply) {
        if (intent.to == null && replyAmbiguity.isNotEmpty()) {
            askWhoToReply()
            return
        }
        val target = replyTarget(intent.to)
        if (target == null) {
            say(Phrases.NO_MESSAGE_TO_REPLY)
            return
        }
        beginReply(target, intent.text)
    }

    /** The last read-out covered several chats, and a reply to the wrong one would go to the wrong person. */
    private suspend fun askWhoToReply() {
        val names = replyAmbiguity
        val options = if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " or " + names.last()
        say("Who should I reply to, $options?", expectAnswer = true, loggable = false)
    }

    private suspend fun sendMessage(intent: VoiceIntent.SendMessage) {
        // Android offers no way to start a message to a contact, so this only works as a reply.
        val target = replyTarget(intent.contact)
        if (target == null) {
            say("I can only reply to messages for now.")
            return
        }
        beginReply(target, intent.text)
    }

    private suspend fun replyTarget(to: String?): IncomingMessage? {
        val unread = runCatching { tools.messages.unread() }.getOrDefault(emptyList())
        if (to != null) {
            return unread.lastOrNull { it.matches(to) && it.canReply } ?: unread.lastOrNull { it.matches(to) }
                ?: lastMessage?.takeIf { it.matches(to) }
        }
        val last = lastMessage
        if (last != null) return unread.lastOrNull { it.key == last.key } ?: last
        return unread.lastOrNull { it.canReply } ?: unread.lastOrNull()
    }

    private suspend fun beginReply(target: IncomingMessage, text: String) {
        if (!target.canReply) {
            say("I can't reply to ${Phrases.who(target)} from here.", loggable = false)
            return
        }
        if (text.isBlank()) {
            awaiting = Awaiting.ReplyText(target)
            say(Phrases.ASK_REPLY_TEXT, expectAnswer = true)
            return
        }
        draftReply(target, text)
    }

    private suspend fun draftReply(target: IncomingMessage, text: String) {
        if (text.isBlank()) {
            awaiting = Awaiting.ReplyText(target)
            say(Phrases.ASK_REPLY_TEXT, expectAnswer = true)
            return
        }
        val conversation = Phrases.conversation(target)
        val prompt = Phrases.confirmReply(conversation, text)
        val action = PendingAction.SendReply(target.key, target.app, conversation, text)
        awaiting = Awaiting.Confirm(action, prompt)
        _state.value = AssistantState.AwaitingConfirmation(prompt, action)
        say(prompt, expectAnswer = true, keepState = true, loggable = false)
    }

    /** The only path to [MessagesTool.reply][dev.pitcrew.core.tools.MessagesTool.reply]. */
    private suspend fun resolveConfirmation(accepted: Boolean) {
        val pending = awaiting as? Awaiting.Confirm ?: return
        clearAwaiting()
        if (!accepted) {
            say(Phrases.NOT_SENT)
            return
        }
        val action = pending.action
        _state.value = AssistantState.Thinking
        when (val result = tools.messages.reply(action.messageKey, action.text)) {
            ToolResult.Success -> say(Phrases.SENT, ActionSummary("Replied to ${action.conversation}", ActionKind.REPLIED))
            is ToolResult.Failure -> say(
                when (result.reason) {
                    FailureReason.PERMISSION_MISSING -> Phrases.NEED_NOTIFICATION_ACCESS
                    FailureReason.NOT_FOUND -> "I couldn't send that. The message is gone."
                    FailureReason.NOT_SUPPORTED -> "I can't reply to that one from here."
                    FailureReason.FAILED -> "I couldn't send that."
                },
            )
        }
    }

    // -- calls

    private suspend fun answerCall() {
        clearAwaiting()
        PitcrewLog.i(PitcrewLog.CALLS, "answering the call (phone ${phase.name.lowercase()})")
        // The phone going off-hook must not cancel this turn before the tool has said it worked.
        answeringCall = true
        val result = try {
            tools.calls.answer()
        } finally {
            answeringCall = false
        }
        trace { "turn $turnSeq: result ${describe(result)}" }
        when (result) {
            // Said nothing: from here the call has the speaker and the microphone, and a voice over it would be the assistant's, not the caller's.
            ToolResult.Success -> {
                PitcrewLog.i(PitcrewLog.CALLS, "the call was answered")
                append(TurnRole.SYSTEM_EVENT, "Answered call", ActionSummary("Answered call", ActionKind.CALL))
            }
            is ToolResult.Failure -> {
                PitcrewLog.w(PitcrewLog.CALLS, "could not answer the call: ${result.reason} (${result.message})")
                say(failureText(result, "call"))
            }
        }
    }

    private suspend fun rejectCall() {
        clearAwaiting()
        PitcrewLog.i(PitcrewLog.CALLS, "declining the call (phone ${phase.name.lowercase()})")
        val result = tools.calls.reject()
        trace { "turn $turnSeq: result ${describe(result)}" }
        when (result) {
            ToolResult.Success -> {
                PitcrewLog.i(PitcrewLog.CALLS, "the call was declined")
                say("Call declined.", ActionSummary("Declined call", ActionKind.CALL))
            }
            is ToolResult.Failure -> {
                PitcrewLog.w(PitcrewLog.CALLS, "could not decline the call: ${result.reason} (${result.message})")
                say(failureText(result, "decline"))
            }
        }
    }

    /**
     * The user tapped End call, on the Drive screen or in the notification. Only a call in progress ([CallPhase.OFFHOOK]) is ended:
     * a ringing call is answered or declined through the question, and with no call there is nothing to do. The tool presses
     * the platform's end-call and then the dialer's Hang up button, and says which worked, so a failure is shown, not hidden.
     * There is no voice route: during a call the microphone is the call's, so Pitcrew does not listen.
     */
    fun endCall() {
        scope.launch {
            if (!started || phase != CallPhase.OFFHOOK) {
                PitcrewLog.i(PitcrewLog.CALLS, "end call ignored: no call in progress (phone ${phase.name.lowercase()})")
                return@launch
            }
            if (endingCall) {
                PitcrewLog.i(PitcrewLog.CALLS, "end call ignored: already ending the call")
                return@launch
            }
            endingCall = true
            try {
                PitcrewLog.i(PitcrewLog.CALLS, "ending the call")
                when (val result = tools.calls.hangUp()) {
                    ToolResult.Success -> {
                        PitcrewLog.i(PitcrewLog.CALLS, "the call was ended")
                        append(TurnRole.SYSTEM_EVENT, "Ended call", ActionSummary("Ended call", ActionKind.CALL))
                    }
                    is ToolResult.Failure -> {
                        PitcrewLog.w(PitcrewLog.CALLS, "could not end the call: ${result.reason} (${result.message})")
                        append(TurnRole.SYSTEM_EVENT, "Could not end the call")
                        // Nothing is spoken over a call, so the failure goes on the screen and in the notification text.
                        _state.value = AssistantState.Error(
                            if (result.reason == FailureReason.PERMISSION_MISSING) Phrases.CANNOT_END_CALL_PERMISSION else Phrases.CANNOT_END_CALL,
                            recoverable = true,
                        )
                    }
                }
            } finally {
                endingCall = false
            }
        }
    }

    private var endingCall = false

    // -- free form

    private suspend fun freeForm(text: String) {
        if (!OpenQuestion.matches(text)) {
            // Not a command and not a question: say so rather than guess, and never act on it.
            say(Phrases.NOT_UNDERSTOOD)
            return
        }
        if (!settings.value.useThinker || !engines.chatter.isAvailable()) {
            say(Phrases.CANNOT_HELP)
            return
        }
        var turnId: Long? = null
        val spoken = StringBuilder()
        engines.chatter.answer(text).collect { sentence ->
            val piece = sentence.trim()
            if (piece.isEmpty()) return@collect
            if (spoken.isNotEmpty()) spoken.append(' ')
            spoken.append(piece)
            if (turnId == null) {
                turnId = append(TurnRole.ASSISTANT, spoken.toString())
                markReplyStart()
            } else {
                updateTurn(turnId, spoken.toString())
            }
            lastSpoken = spoken.toString()
            trace { "turn $turnSeq: say \"$piece\"" }
            speak(piece)
        }
        if (turnId == null) say(Phrases.CANNOT_HELP)
    }

    // ---------------------------------------------------------------- announcements

    private fun subscribeToTools() {
        val jobs = ArrayList<Job>()
        jobs += scope.launch {
            tools.messages.incoming.collect { message ->
                if (settings.value.announceMessages && drivingMode) collectMessage(message)
            }
        }
        jobs += scope.launch { tools.calls.phases.collect { onCallPhase(it) } }
        jobs += scope.launch {
            tools.calls.ringingChanges.collect { call ->
                if (call != null && phase == CallPhase.OFFHOOK) {
                    // Call waiting: nothing is said or asked over the call in progress.
                    PitcrewLog.i(PitcrewLog.CALLS, "a second call is waiting")
                    return@collect
                }
                ringingCall = call
                if (call == null) {
                    PitcrewLog.i(PitcrewLog.CALLS, "the call stopped ringing (phone ${phase.name.lowercase()})")
                    queue.removeAll { it is Announcement.Call }
                    if (awaiting is Awaiting.CallOffer) {
                        clearAwaiting()
                        // The question, and the capture waiting for its answer, are about a call that is gone.
                        if (!answeringCall) {
                            turnJob?.cancel()
                            activeCapture?.cancel()
                            engines.speaker.stop()
                        }
                    }
                    // What waited for the ringing to end (a message) may go now.
                    pump()
                } else {
                    PitcrewLog.i(PitcrewLog.CALLS, "a call is ringing: ${Redact.text(call.displayName)} ${Redact.number(call.number)}, driving=$drivingMode")
                    if (drivingMode) {
                        queue.addFirst(Announcement.Call(call))
                        pump()
                    }
                }
            }
        }
        toolJobs = jobs
    }

    /**
     * The phone's call state changed. Once a call is off-hook it owns the speaker and the microphone: whatever Pitcrew
     * was saying or listening to stops at once, the call question is forgotten, and nothing is spoken until it ends. When
     * a call stops ringing without being answered (the caller gave up, or it was declined) the question stops too.
     */
    private fun onCallPhase(reported: CallPhase) {
        val before = phase
        // Android calls a waiting call "ringing", over the call still in progress. Until the phone is idle or off-hook again
        // this stays a call in progress: the microphone and the speaker are that call's. The phone state does not say when
        // the first call ends with the second still ringing, so Pitcrew stays quiet then too.
        val next = if (before == CallPhase.OFFHOOK && reported == CallPhase.RINGING) CallPhase.OFFHOOK else reported
        phase = next
        _callPhase.value = next
        PitcrewLog.i(PitcrewLog.CALLS, "call state $before -> $reported${if (next != reported) " (call waiting, still in the call)" else ""}")
        if (next == before) return
        when (next) {
            CallPhase.OFFHOOK -> {
                queue.removeAll { it is Announcement.Call }
                if (awaiting is Awaiting.CallOffer) clearAwaiting()
                if (!answeringCall) {
                    turnJob?.cancel()
                    activeCapture?.cancel()
                }
                engines.speaker.stop()
                if (_state.value is AssistantState.Listening || _state.value is AssistantState.Speaking) _state.value = restingState()
            }
            CallPhase.IDLE -> {
                // A failed End call stays on screen only while the call is up.
                (_state.value as? AssistantState.Error)?.let { if (it.message == Phrases.CANNOT_END_CALL || it.message == Phrases.CANNOT_END_CALL_PERMISSION) _state.value = restingState() }
                queue.removeAll { it is Announcement.Call }
                if (awaiting is Awaiting.CallOffer) {
                    clearAwaiting()
                    // The question (and the capture waiting for its answer) is about a call that is gone.
                    if (!answeringCall) {
                        turnJob?.cancel()
                        activeCapture?.cancel()
                        engines.speaker.stop()
                    }
                }
                pump()
            }
            CallPhase.RINGING -> Unit
        }
    }

    /**
     * Holds [message] for the settle window, which restarts with each new message but never runs past
     * [MAX_BURST_MILLIS] from the first, then queues one announcement for everything collected. The timer is its own
     * job: pressing Talk cancels the running turn, not the burst.
     */
    private fun collectMessage(message: IncomingMessage) {
        val now = clock.elapsedMillis()
        if (pendingMessages.isEmpty()) burstStartedAt = now
        pendingMessages += message
        if (pendingMessages.size > MAX_PENDING) pendingMessages.removeAt(0)
        val wait = minOf(messageSettleMillis, maxOf(0L, burstStartedAt + MAX_BURST_MILLIS - now))
        settleJob?.cancel()
        settleJob = scope.launch {
            delay(wait)
            settleJob = null
            flushMessages()
        }
    }

    private fun flushMessages() {
        if (!started || !drivingMode) {
            pendingMessages.clear()
            return
        }
        if (pendingMessages.isEmpty()) return
        if (queue.none { it is Announcement.Messages }) queue.addLast(Announcement.Messages)
        pump()
    }

    /** Starts the next queued announcement when nothing else is happening. */
    private fun pump() {
        // A turn that interrupted the call question (Talk pressed) leaves it open: pick the listening up again while the phone rings.
        if (started && turnJob == null && drivingMode && awaiting is Awaiting.CallOffer && callRinging) {
            startTurn { listenForCallAnswer() }
            return
        }
        if (!started || turnJob != null || queue.isEmpty()) return
        // In a call the speaker is the call's. Messages wait; there is nothing to say about a call that is already answered.
        if (phase == CallPhase.OFFHOOK) return
        val next = queue.first()
        // A ringing phone owns the speaker too: a message waits for the ringing to end, even after the call question has lapsed.
        if (callRinging && next !is Announcement.Call) return
        // A pending reply confirmation waits for the user, except that a ringing call takes precedence.
        if (awaiting != null && next !is Announcement.Call) return
        queue.removeFirst()
        startTurn {
            if (next is Announcement.Call) clearAwaiting()
            announce(next)
        }
    }

    private suspend fun announce(a: Announcement) {
        when (a) {
            is Announcement.Call -> {
                awaiting = Awaiting.CallOffer
                callUnknowns = 0
                val text = Phrases.incomingCall(a.call.displayName, a.call.number)
                val summary = text.substringBefore(". Answer?")
                append(TurnRole.SYSTEM_EVENT, summary, ActionSummary(summary, ActionKind.CALL))
                PitcrewLog.i(PitcrewLog.CALLS, "asking whether to answer (${text.length} characters)")
                // The text names the caller, so it is never written to the log.
                say(text, recordTurn = false, loggable = false)
                listenForCallAnswer()
            }
            Announcement.Messages -> announceMessages()
        }
    }

    /**
     * Listens for the answer to the call question window after window for as long as the phone rings (up to
     * [MAX_CALL_QUESTION_MILLIS], long past the carrier's voicemail pickup). Every window is a new capture because one capture
     * is short and a ringtone can cover a word; nothing is said between windows unless the reply made no sense. It ends
     * when the call is answered, declined, taken elsewhere or has stopped, and a turn that replaces it (Talk) is followed by
     * [pump], which starts it again if the phone is still ringing.
     */
    private suspend fun listenForCallAnswer() {
        val startedAt = clock.elapsedMillis()
        var windows = 0
        while (awaiting is Awaiting.CallOffer && callRinging && drivingMode && clock.elapsedMillis() - startedAt < MAX_CALL_QUESTION_MILLIS) {
            delay(SETTLE_MILLIS)
            windows++
            PitcrewLog.i(PitcrewLog.CALLS, "listening for the answer (window $windows)")
            listenTurn(Source.FOLLOW_UP, noSpeechSeconds = maxOf(settings.value.followUpSeconds.toFloat(), CALL_WINDOW_SECONDS))
        }
        // Over: answered or declined (the question is gone already), the ringing stopped, or the cap passed. The phone carries on ringing and
        // the question lapses quietly; what is said while it still rings is still read as a reply to the call.
        if (awaiting is Awaiting.CallOffer) {
            PitcrewLog.i(PitcrewLog.CALLS, "the call question is over after $windows windows (ringing=$callRinging)")
            clearAwaiting()
        }
    }

    /** Announces what the settle window collected, as one: a burst, a group, several chats or a single message. */
    private suspend fun announceMessages() {
        val collected = pendingMessages.toList()
        pendingMessages.clear()
        // Drop what the user has dismissed or read in the app while it waited in the queue.
        val showing = collected.map { it.key }.distinct().filter { key -> runCatching { tools.messages.isShowing(key) }.getOrDefault(true) }.toSet()
        val batch = collected.filter { it.key in showing }
        if (batch.isEmpty()) return
        loggableContext = batch.all(isOwnTestMessage)
        setActive(AssistantState.Thinking)
        val plan = planner.announce(batch, settings.value.readMessageBody) ?: return
        speakPlan(plan)
    }

    // ---------------------------------------------------------------- speaking

    /**
     * Adds an assistant turn, speaks it and, when [expectAnswer], listens for the reply without the wake word.
     *
     * @param keepState leave the state alone while speaking (used for confirmations, which show their own state).
     */
    private suspend fun say(
        text: String,
        action: ActionSummary? = null,
        expectAnswer: Boolean = false,
        keepState: Boolean = false,
        recordTurn: Boolean = true,
        recordRepeat: Boolean = true,
        /** False for text that carries another person's name or words, which a log never holds. */
        loggable: Boolean = true,
    ) {
        trace { "turn $turnSeq: say ${if (loggable) "\"$text\"" else Redact.text(text)}" }
        if (recordTurn) append(TurnRole.ASSISTANT, text, action)
        if (recordRepeat) lastSpoken = text
        markReplyStart()
        speak(text, keepState)
        if (expectAnswer && started) {
            armConfirmTimer()
            followUpIfWanted()
        }
    }

    private suspend fun speak(text: String, keepState: Boolean = false) {
        if (phase == CallPhase.OFFHOOK) {
            // The text is in the transcript; a voice over the call would be heard by the caller too.
            PitcrewLog.i(PitcrewLog.SESSION, "not speaking: a call is in progress")
            return
        }
        if (!keepState) setActive(AssistantState.Speaking(text))
        try {
            engines.speaker.speak(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // No voice yet, or the engine failed: the text is still in the transcript.
            log.log("speak failed: ${e::class.simpleName}")
        }
    }

    // ---------------------------------------------------------------- confirmation timeout

    private fun clearAwaiting() {
        awaiting = null
        confirmTimer?.cancel()
        confirmTimer = null
        if (_state.value is AssistantState.AwaitingConfirmation) _state.value = AssistantState.Idle
    }

    /** A drafted reply that nobody answers is dropped, never sent. */
    private fun armConfirmTimer() {
        val a = awaiting ?: return
        // The call question lasts as long as the ringing, not twenty seconds.
        if (a is Awaiting.CallOffer) return
        confirmTimer?.cancel()
        confirmTimer = scope.launch {
            delay(CONFIRM_TIMEOUT_MILLIS)
            if (awaiting === a && !isBusy) {
                clearAwaiting()
                log.log("confirmation timed out")
                startTurn { say(if (a is Awaiting.Confirm) Phrases.NOT_SENT else Phrases.OKAY) }
            } else if (awaiting === a) {
                // A turn is running (the user is answering); look again afterwards.
                armConfirmTimer()
            }
        }
    }

    // ---------------------------------------------------------------- transcript

    private fun append(role: TurnRole, text: String, action: ActionSummary? = null): Long {
        val id = nextTurnId++
        val turn = Turn(id, role, text, clock.wallMillis(), action)
        _transcript.value = (_transcript.value + turn).takeLast(MAX_TURNS)
        return id
    }

    private fun updateTurn(id: Long, text: String) {
        _transcript.value = _transcript.value.map { if (it.id == id) it.copy(text = text) else it }
    }

    internal companion object {
        const val MAX_TURNS = 50
        const val MAX_READ = 3
        const val CONFIRM_TIMEOUT_MILLIS = 20_000L
        const val SETTLE_MILLIS = 250L

        /** How long after a message arrives to wait for the rest of a burst. */
        const val MESSAGE_SETTLE_MILLIS = 2_500L

        /** A burst is announced at the latest this long after its first message, however chatty the group. */
        const val MAX_BURST_MILLIS = 8_000L
        const val MAX_PENDING = 50
        const val CONFIDENT = 0.7f
        const val MAX_ECHO_WORDS = 3

        /** A capture with no speech that is shorter than this ended as it began and is ignored without a word. */
        const val MICRO_CAPTURE_SAMPLES = 16_000 * 3 / 10

        /** How long each window of the call question waits for the user to start speaking. */
        const val CALL_WINDOW_SECONDS = 7f

        /** The call question is asked for as long as the phone rings, but never longer than this (voicemail takes over well before). */
        const val MAX_CALL_QUESTION_MILLIS = 90_000L
        private const val NO_PRESS = 0L
        const val TRIGGER_TEXT = "TEXT"
        const val TRIGGER_WAKE_INLINE = "WAKE_INLINE"
        private val SPOKEN_MEDIA_FAILURES = setOf(FailureReason.FAILED, FailureReason.NOT_SUPPORTED)
    }
}
