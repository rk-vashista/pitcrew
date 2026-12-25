package dev.pitcrew.driving.session

import dev.pitcrew.core.Speaker
import dev.pitcrew.core.Transcriber
import dev.pitcrew.core.assistant.CrewMember
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.IntentRouter
import dev.pitcrew.core.intent.RouteResult
import dev.pitcrew.core.intent.RouteSource
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.tools.CallPhase
import dev.pitcrew.core.tools.CallTool
import dev.pitcrew.core.tools.FailureReason
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.MediaTool
import dev.pitcrew.core.tools.MessagesTool
import dev.pitcrew.core.tools.NowPlaying
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolAvailability
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.core.tools.Toolbox
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeoutOrNull

internal class FakeClock(private val scheduler: TestCoroutineScheduler) : SessionClock {
    override fun elapsedMillis(): Long = scheduler.currentTime
    override fun wallMillis(): Long = BASE + scheduler.currentTime

    companion object {
        /** 2026-12-19 15:45:00 UTC. */
        const val BASE = 1_797_695_100_000L
    }
}

/** Scripted microphone: each call to [begin] takes the next item, or hears nothing. */
internal class FakeCapturer : Capturer {
    sealed interface Item {
        data class Heard(val text: String, val durationMillis: Long = 1500) : Item
        data class Held(val text: String) : Item
        data object Silence : Item

        /** The capture ended as it began: 50 ms and no speech. */
        data object Micro : Item
    }

    val queue = ArrayDeque<Item>()
    val noSpeechTimeouts = mutableListOf<Float?>()
    val options = mutableListOf<CaptureOptions>()
    val texts = mutableMapOf<Float, String>()
    private var nextId = 1f

    fun hear(text: String, durationMillis: Long = 1500) = queue.addLast(Item.Heard(text, durationMillis))
    fun hold(text: String) = queue.addLast(Item.Held(text))
    fun micro() = queue.addLast(Item.Micro)

    val begins: Int get() = noSpeechTimeouts.size

    /** The captures (counted from 1, in the order they began) that were ended early with [CaptureHandle.finish]. */
    val finished = mutableListOf<Int>()

    /** Whether the car microphone was allowed, for each [prepare], in order. */
    val prepares = mutableListOf<Boolean>()
    var cancelledPrepares = 0

    override suspend fun prepare(allowCarMic: Boolean) {
        prepares += allowCarMic
    }

    override fun cancelPrepared() {
        cancelledPrepares++
    }

    override fun begin(scope: CoroutineScope, noSpeechTimeoutSeconds: Float?, options: CaptureOptions): CaptureHandle {
        noSpeechTimeouts += noSpeechTimeoutSeconds
        this.options += options
        val item = queue.removeFirstOrNull() ?: Item.Silence
        val release = CompletableDeferred<Unit>()
        val finishedEarly = CompletableDeferred<Unit>()
        val number = begins
        val level = MutableStateFlow(0f)
        // What a real capture does when it is finished before anybody spoke: it ends at once, with nothing in it.
        val tooEarly = Captured(FloatArray(1_600), speech = false)
        return object : CaptureHandle {
            override val level: StateFlow<Float> = level
            override fun finish() {
                finished += number
                finishedEarly.complete(Unit)
                release.complete(Unit)
            }
            override fun cancel() {
                release.complete(Unit)
            }
            override suspend fun await(): Captured = when (item) {
                is Item.Heard -> if (withTimeoutOrNull(item.durationMillis) { finishedEarly.await() } != null) tooEarly else captured(item.text)
                is Item.Held -> {
                    release.await()
                    captured(item.text)
                }
                Item.Silence -> if (withTimeoutOrNull(((noSpeechTimeoutSeconds ?: 6f) * 1000).toLong()) { finishedEarly.await() } != null) {
                    tooEarly
                } else {
                    // A real capture of nobody speaking is the whole recording, seconds of it.
                    Captured(FloatArray(((noSpeechTimeoutSeconds ?: 6f) * 16_000).toInt()), speech = false)
                }
                Item.Micro -> {
                    delay(50)
                    Captured(FloatArray(800), speech = false)
                }
            }
        }
    }

    private fun captured(text: String): Captured {
        val id = nextId++
        texts[id] = text
        return Captured(floatArrayOf(id), speech = true)
    }
}

internal class FakeTranscriber(private val capturer: FakeCapturer) : Transcriber {
    var failWith: Throwable? = null
    var delayMillis: Long = 250
    override suspend fun load(modelDir: File) = Unit
    override suspend fun transcribe(pcm: FloatArray): String {
        failWith?.let { throw it }
        delay(delayMillis)
        return capturer.texts[pcm.first()] ?: ""
    }
    override fun release() = Unit
}

internal class FakeSpeaker : Speaker {
    val spoken = mutableListOf<String>()
    var speakMillis: Long = 800
    var stops = 0
    override suspend fun load(modelDir: File) = Unit
    override suspend fun speak(text: String) {
        spoken += text
        delay(speakMillis)
    }
    override fun stop() {
        stops++
    }
    override fun release() = Unit
}

internal class FakeModelLoader : ModelLoader {
    var loaded = false
    var unloaded = false
    override val canSpeak: Boolean get() = loaded
    override suspend fun describe(): CrewStatus = CrewStatus.Empty
    override suspend fun load(report: (CrewStatus) -> Unit) {
        report(READY)
        loaded = true
    }
    override fun unload(report: (CrewStatus) -> Unit) {
        loaded = false
        unloaded = true
    }

    companion object {
        val READY = CrewStatus(
            CrewMember("Whisper", LoadState.LOADED),
            CrewMember("FunctionGemma", LoadState.LOADED),
            CrewMember("Piper", LoadState.LOADED),
        )
    }
}

internal class FakeChatter(var available: Boolean = true, var sentences: List<String> = listOf("Paris is the capital.", "It is lovely.")) : Chatter {
    val questions = mutableListOf<String>()
    override suspend fun isAvailable(): Boolean = available
    override fun answer(question: String): Flow<String> = flow {
        questions += question
        for (s in sentences) emit(s)
    }
}

/** A stand-in for the model router: records calls and answers with a fixed intent. */
internal class FakeModelRouter(var intent: Intent = Intent.FreeForm("")) : IntentRouter {
    val utterances = mutableListOf<String>()
    override suspend fun route(utterance: String, context: RouterContext): RouteResult {
        utterances += utterance
        delay(1800)
        return RouteResult(if (intent is Intent.FreeForm) Intent.FreeForm(utterance) else intent, 0.8f, RouteSource.MODEL)
    }
}

internal class FakeAvailability(missing: Set<Requirement> = emptySet()) : ToolAvailability {
    override val missing = MutableStateFlow(missing)
}

internal class FakeMessages : MessagesTool {
    val incomingFlow = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 16)
    override val incoming: Flow<IncomingMessage> = incomingFlow
    override val requires = setOf(Requirement.NOTIFICATION_ACCESS)
    val unreadList = mutableListOf<IncomingMessage>()
    val replies = mutableListOf<Pair<String, String>>()
    var replyResult: ToolResult = ToolResult.Success
    /** Keys the user has dismissed or read in the app since they arrived. */
    val dismissed = mutableSetOf<String>()
    override suspend fun unread(): List<IncomingMessage> = unreadList.toList()
    override suspend fun isShowing(messageKey: String): Boolean = messageKey !in dismissed
    override suspend fun reply(messageKey: String, text: String): ToolResult {
        replies += messageKey to text
        return replyResult
    }
    override suspend fun markRead(messageKey: String): ToolResult = ToolResult.Success
}

internal class FakeMedia : MediaTool {
    override val requires = setOf(Requirement.NOTIFICATION_ACCESS)
    val calls = mutableListOf<String>()
    var playing = false
    var result: ToolResult = ToolResult.Success
    override suspend fun play(): ToolResult = result.also { calls += "play" }
    override suspend fun pause(): ToolResult = result.also { calls += "pause" }
    override suspend fun next(): ToolResult = result.also { calls += "next" }
    override suspend fun previous(): ToolResult = result.also { calls += "previous" }
    override suspend fun playFromSearch(query: String): ToolResult = result.also { calls += "search:$query" }
    override suspend fun changeVolume(change: dev.pitcrew.core.intent.VolumeChange): ToolResult = result.also { calls += "volume:$change" }
    override suspend fun nowPlaying(): NowPlaying? = if (playing) NowPlaying("com.spotify", "Spotify", "Song", "Artist") else null
    override suspend fun isPlaying(): Boolean = playing
}

internal class FakeCalls : CallTool {
    override val requires = setOf(Requirement.READ_PHONE_STATE, Requirement.ANSWER_PHONE_CALLS)
    val changes = MutableSharedFlow<IncomingCall?>(extraBufferCapacity = 8)
    override val ringingChanges: Flow<IncomingCall?> = changes
    val phaseChanges = MutableSharedFlow<CallPhase>(replay = 1, extraBufferCapacity = 8)
    override val phases: Flow<CallPhase> = phaseChanges
    var ringing: IncomingCall? = null
    val actions = mutableListOf<String>()
    var answerResult: ToolResult = ToolResult.Success
    override suspend fun ringing(): IncomingCall? = ringing
    override suspend fun answer(): ToolResult = answerResult.also { actions += "answer" }
    var rejectResult: ToolResult = ToolResult.Success
    override suspend fun reject(): ToolResult = rejectResult.also { actions += "reject" }
    override suspend fun hangUp(): ToolResult {
        actions += "hangup"
        if (hangUpMillis > 0) delay(hangUpMillis)
        return hangUpResult
    }
    var hangUpResult: ToolResult = ToolResult.Success

    /** How long a hang-up takes to be verified, so a second tap can arrive while the first is still working. */
    var hangUpMillis: Long = 0
}

internal fun message(
    sender: String = "Rahul",
    text: String = "where are you?",
    key: String = "k1",
    app: String = "com.whatsapp",
    label: String = "WhatsApp",
    canReply: Boolean = true,
    title: String? = null,
    conversation: String? = null,
) = IncomingMessage(key, app, label, sender, title, text, 0L, canReply, conversation)

internal fun notFound() = ToolResult.Failure(FailureReason.NOT_FOUND, "gone")

internal fun toolbox(messages: FakeMessages, media: FakeMedia, calls: FakeCalls, availability: ToolAvailability = FakeAvailability()) =
    Toolbox(messages, media, calls, availability)
