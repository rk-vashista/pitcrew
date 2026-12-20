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
import dev.pitcrew.core.intent.Confirmation
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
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
    private var releaseRequested = false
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

    /** What the phone is doing about calls. The runtime releases the microphone while this is [CallPhase.OFFHOOK]. */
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

        /** "Call from Rahul. Answer?" [attempts] counts replies that were neither answer nor decline. */
        data class CallOffer(val attempts: Int = 0) : Awaiting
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
            releaseRequested = false
            startTurn { listenTurn(Source.PUSH_TO_TALK) }
        }
    }

    override fun pushToTalkUp() {
        scope.launch {
            releaseRequested = true
            activeCapture?.finish()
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
                    is Awaiting.ReplyText -> {
                        clearAwaiting()
                        say(Phrases.CANCELLED)
                    }
                }
            }
        }
    }

    override fun submitText(text: String) {
        val spoken = text.trim()
        if (spoken.isEmpty()) return
        scope.launch {
            startTurn {
                append(TurnRole.USER, spoken)
                handleText(spoken, userSpokeAt = clock.elapsedMillis(), transcribeMillis = 0, source = null)
            }
        }
    }

    // ---------------------------------------------------------------- turn plumbing

    private suspend fun <T> onScope(block: suspend () -> T): T = withContext(scope.coroutineContext.minusKey(Job)) { block() }

    /** Cancels whatever is running and runs [block] as the one turn. */
    private fun startTurn(block: suspend () -> Unit) {
        turnJob?.cancel()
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

    private suspend fun listenTurn(source: Source, noSpeechSeconds: Float? = null) {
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
        if (releaseRequested) handle.finish()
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
        handleText(text, userSpokeAt = endOfSpeech, transcribeMillis = transcribed - endOfSpeech, source = source)
    }

    /** A yes or no ends sooner than a command. Only the wake word may include the audio just before it. */
    private fun captureOptions(source: Source): CaptureOptions = when {
        source == Source.WAKE_WORD -> CaptureOptions.AfterWakeWord.copy(
            preRollSeconds = wakePreRollSeconds ?: CaptureOptions.AfterWakeWord.preRollSeconds,
        )
        source == Source.FOLLOW_UP && awaiting.let { it is Awaiting.Confirm || it is Awaiting.ReadOffer || it is Awaiting.CallOffer } -> CaptureOptions.Answer
        else -> CaptureOptions.Command
    }

    /** Listens once more after Pitcrew asked something, without needing the wake word. */
    private suspend fun followUpIfWanted() {
        if (!drivingMode || settings.value.followUpSeconds <= 0) return
        delay(SETTLE_MILLIS)
        listenTurn(Source.FOLLOW_UP)
    }

    // ---------------------------------------------------------------- understanding

    private suspend fun handleText(text: String, userSpokeAt: Long, transcribeMillis: Long, source: Source?) {
        setActive(AssistantState.Thinking)
        val routeStart = clock.elapsedMillis()
        openTiming(userSpokeAt, transcribeMillis)

        val handled = awaiting?.let { handleAwaiting(it, text, source) } ?: false
        if (handled) return

        val context = routerContext()
        val result = engines.router.route(text, context)
        routeMillis = clock.elapsedMillis() - routeStart
        routeSource = result.source
        execute(result.intent, text)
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
                val reply = CallReply.parse(text)
                PitcrewLog.i(PitcrewLog.CALLS, "reply to the call question: $reply (${text.length} characters)")
                when (reply) {
                    CallReply.ANSWER -> answerCall()
                    CallReply.DECLINE -> rejectCall()
                    CallReply.UNKNOWN -> {
                        // A clear command the rules know ("answer the call", "hang up") still counts.
                        when (engines.fastRouter.route(text, routerContext()).takeIf { it.confidence >= CONFIDENT }?.intent) {
                            VoiceIntent.AnswerCall -> answerCall()
                            VoiceIntent.RejectCall -> rejectCall()
                            else -> {
                                // The ringtone can swamp a word. Ask once more while the call still rings, instead of dropping the offer.
                                if (pending.attempts < 1 && phase == CallPhase.RINGING) {
                                    awaiting = pending.copy(attempts = pending.attempts + 1)
                                    say(Phrases.ASK_CALL_AGAIN, expectAnswer = true)
                                } else {
                                    clearAwaiting()
                                    return false
                                }
                            }
                        }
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
        when (intent) {
            is VoiceIntent.ReadMessages -> readMessages(intent.from)
            is VoiceIntent.Reply -> reply(intent)
            is VoiceIntent.SendMessage -> sendMessage(intent)
            VoiceIntent.MediaPlay -> media("Playing.") { tools.media.play() }
            VoiceIntent.MediaPause -> media("Paused.") { tools.media.pause() }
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

    private suspend fun media(ok: String, call: suspend () -> ToolResult) {
        when (val result = call()) {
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
        say(plan.text, plan.action, expectAnswer = plan.expectAnswer || plan.offer != null)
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
        say("Who should I reply to, $options?", expectAnswer = true)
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
            say("I can't reply to ${Phrases.who(target)} from here.")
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
        say(prompt, expectAnswer = true, keepState = true)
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
        when (val result = tools.calls.reject()) {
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

    // -- free form

    private suspend fun freeForm(text: String) {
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
    private fun onCallPhase(next: CallPhase) {
        val before = phase
        phase = next
        _callPhase.value = next
        PitcrewLog.i(PitcrewLog.CALLS, "call state $before -> $next")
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
        if (!started || turnJob != null || queue.isEmpty()) return
        // In a call the speaker is the call's. Messages wait; there is nothing to say about a call that is already answered.
        if (phase == CallPhase.OFFHOOK) return
        val next = queue.first()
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
                awaiting = Awaiting.CallOffer()
                val text = Phrases.incomingCall(a.call.displayName, a.call.number)
                val summary = text.substringBefore(". Answer?")
                append(TurnRole.SYSTEM_EVENT, summary, ActionSummary(summary, ActionKind.CALL))
                PitcrewLog.i(PitcrewLog.CALLS, "asking whether to answer (${text.length} characters)")
                say(text, recordTurn = false)
                // The ringtone goes on long after one short window, so keep listening for the answer for as long as it rings.
                var windows = 0
                while (awaiting is Awaiting.CallOffer && ringingCall != null && phase != CallPhase.OFFHOOK && windows < MAX_CALL_WINDOWS && drivingMode) {
                    if (windows == 0) delay(SETTLE_MILLIS)
                    windows++
                    PitcrewLog.i(PitcrewLog.CALLS, "listening for the answer (window $windows of $MAX_CALL_WINDOWS)")
                    listenTurn(Source.FOLLOW_UP, noSpeechSeconds = maxOf(settings.value.followUpSeconds.toFloat(), CALL_WINDOW_SECONDS))
                }
                // Nobody answered through Pitcrew: the phone carries on ringing, and the question lapses quietly.
                if (awaiting is Awaiting.CallOffer) clearAwaiting()
            }
            Announcement.Messages -> announceMessages()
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
    ) {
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
        confirmTimer?.cancel()
        confirmTimer = scope.launch {
            delay(CONFIRM_TIMEOUT_MILLIS)
            if (awaiting === a && !isBusy) {
                clearAwaiting()
                log.log("confirmation timed out")
                // A call that nobody answered through Pitcrew just rings on; "Okay" over the ringtone would be noise.
                if (a !is Awaiting.CallOffer) startTurn { say(if (a is Awaiting.Confirm) Phrases.NOT_SENT else Phrases.OKAY) }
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

        /** How many listening windows a ringing call gets, and how long each waits for the user to start speaking. */
        const val MAX_CALL_WINDOWS = 4
        const val CALL_WINDOW_SECONDS = 7f
        private val SPOKEN_MEDIA_FAILURES = setOf(FailureReason.FAILED, FailureReason.NOT_SUPPORTED)
    }
}
