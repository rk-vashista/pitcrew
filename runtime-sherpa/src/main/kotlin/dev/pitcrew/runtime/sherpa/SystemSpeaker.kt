package dev.pitcrew.runtime.sherpa

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.pitcrew.core.Speaker
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Fallback voice that uses the phone's own text-to-speech engine, for when no Piper voice is
 * installed. Like [SherpaSpeaker] it holds ducking audio focus while speaking and plays as an
 * assistant. The engine runs in another process, so this class does no inference itself.
 *
 * @param context any context; only the application context is kept.
 */
public class SystemSpeaker(context: Context) : Speaker {
    private val appContext = context.applicationContext
    private val engine = AtomicReference<TextToSpeech?>(null)
    private val pending = AtomicReference<CompletableDeferred<Unit>?>(null)
    private val loadLock = Mutex()
    private val speakLock = Mutex()
    private val focus = SpeechAudioFocus(appContext) { stop() }

    /**
     * Starts the system engine. [modelDir] is ignored, since there is no model to load; it
     * only exists to satisfy [Speaker].
     *
     * @throws IllegalStateException if the device has no usable text-to-speech engine.
     */
    override suspend fun load(modelDir: File) {
        loadLock.withLock {
            val ready = CompletableDeferred<Boolean>()
            val created = TextToSpeech(appContext) { status ->
                // The listener can fire before the constructor returns, so go through ready.
                ready.complete(status == TextToSpeech.SUCCESS)
            }
            val ok = try {
                ready.await()
            } catch (e: CancellationException) {
                created.shutdown()
                throw e
            }
            if (!ok) {
                created.shutdown()
                throw IllegalStateException("No text-to-speech engine is available")
            }
            created.setAudioAttributes(SpeechAudioFocus.ATTRIBUTES)
            created.setOnUtteranceProgressListener(progressListener)
            engine.getAndSet(created)?.shutdown()
        }
    }

    override suspend fun speak(text: String) {
        val spoken = text.trim()
        if (spoken.isEmpty()) return
        speakLock.withLock {
            val tts = checkNotNull(engine.get()) { "Call load() before speak()" }
            val done = CompletableDeferred<Unit>()
            pending.set(done)
            focus.request()
            try {
                val queued = tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
                check(queued == TextToSpeech.SUCCESS) { "The text-to-speech engine rejected the text" }
                done.await()
            } finally {
                withContext(NonCancellable) {
                    if (!done.isCompleted) tts.stop()
                    pending.compareAndSet(done, null)
                    focus.abandon()
                }
            }
        }
    }

    override fun stop() {
        engine.get()?.stop()
        pending.get()?.complete(Unit)
    }

    override fun release() {
        stop()
        engine.getAndSet(null)?.shutdown()
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            pending.get()?.complete(Unit)
        }

        @Deprecated("Replaced by onError(String, Int)", ReplaceWith("onError(utteranceId, -1)"))
        override fun onError(utteranceId: String?) {
            pending.get()?.complete(Unit)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            pending.get()?.complete(Unit)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            pending.get()?.complete(Unit)
        }
    }
}
