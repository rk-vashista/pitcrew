package dev.pitcrew.driving.engine

import android.content.Context
import dev.pitcrew.core.log.PitcrewLog
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.assistant.CrewMember
import dev.pitcrew.core.assistant.CrewStatus
import dev.pitcrew.core.assistant.LoadState
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.driving.session.ModelLoader
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.sherpa.SherpaSpeaker
import dev.pitcrew.runtime.sherpa.SherpaTranscriber
import dev.pitcrew.runtime.sherpa.SystemSpeaker
import java.io.File
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Loads the listener and the voice from the models the user installed. The thinker is not loaded here:
 * it loads the first time a request needs it (see `ThinkerHost`), then stays.
 *
 * Reported states: `LOADED` with a detail "Not loaded" means installed and ready to load, and for the
 * thinker `LOADED` with "Loads on first use" means the same, so `CrewStatus.isReady` means "ready to
 * go" rather than "everything is in memory". The thinker is `MISSING` with "Turned off" when the user
 * disabled it.
 */
internal class AndroidModelLoader(
    private val context: Context,
    private val repository: ModelRepository,
    private val settings: StateFlow<PitcrewSettings>,
    val transcriber: SherpaTranscriber,
    val speaker: DelegatingSpeaker,
) : ModelLoader {
    private val lock = Mutex()
    private var loadedStatus: CrewStatus? = null

    @Volatile
    private var voiceLoaded = false

    override val canSpeak: Boolean get() = voiceLoaded

    /** The Silero voice-activity model, once installed. */
    @Volatile
    var vadModel: File? = null
        private set

    override suspend fun describe(): CrewStatus {
        loadedStatus?.let { return it }
        return CrewStatus(
            listener = member(ModelSlot.LISTENER, LoadState.LOADED, "Not loaded"),
            thinker = thinkerMember(),
            voice = voiceMember(LoadState.LOADED, "Not loaded"),
        )
    }

    override suspend fun load(report: (CrewStatus) -> Unit) {
        lock.withLock {
        var status = CrewStatus(
            listener = member(ModelSlot.LISTENER, LoadState.LOADING),
            thinker = thinkerMember(),
            voice = voiceMember(LoadState.LOADING),
        )
        fun publish() {
            loadedStatus = status
            report(status)
        }
        publish()

        vadModel = resolve(ModelSlot.VAD)?.let { File(it.second, "silero_vad.onnx") }?.takeIf { it.isFile }

        status = status.copy(listener = loadListener())
        publish()
        status = status.copy(voice = loadVoice())
        publish()
        }
    }

    private suspend fun loadListener(): CrewMember {
        val (entry, dir) = resolve(ModelSlot.LISTENER) ?: return CrewMember.Missing
        return try {
            transcriber.load(dir)
            PitcrewLog.i(TAG, "listener loaded: ${entry.id}")
            CrewMember(entry.name, LoadState.LOADED)
        } catch (e: Exception) {
            PitcrewLog.w(TAG, "listener failed to load", e)
            CrewMember(entry.name, LoadState.FAILED, e.message?.take(120))
        }
    }

    private suspend fun loadVoice(): CrewMember {
        val s = settings.value
        val piper = if (s.preferSystemVoice) null else resolve(ModelSlot.VOICE)
        if (piper != null) {
            try {
                val voice = SherpaSpeaker(context, speed = s.speechRate)
                voice.playbackVolume = TestHooks.voiceVolume
                voice.load(piper.second)
                speaker.install(voice)
                voiceLoaded = true
                return CrewMember(piper.first.name, LoadState.LOADED)
            } catch (e: Exception) {
                PitcrewLog.w(TAG, "voice failed to load, using the phone's voice", e)
            }
        }
        return try {
            val system = SystemSpeaker(context)
            system.load(File(""))
            speaker.install(system)
            voiceLoaded = true
            CrewMember("Phone voice", LoadState.LOADED, if (s.preferSystemVoice) null else "No voice installed")
        } catch (e: Exception) {
            PitcrewLog.w(TAG, "no voice is available", e)
            CrewMember(null, LoadState.FAILED, "No text-to-speech engine")
        }
    }

    /** Swaps the voice after the user changes the speaking rate or the voice preference. */
    suspend fun reloadVoice(report: (CrewStatus) -> Unit) {
        lock.withLock {
            if (!voiceLoaded) return
            val voice = loadVoice()
            val current = loadedStatus ?: return
            loadedStatus = current.copy(voice = voice).also(report)
        }
    }

    override fun unload(report: (CrewStatus) -> Unit) {
        transcriber.release()
        speaker.release()
        voiceLoaded = false
        vadModel = null
        val status = CrewStatus(
            listener = loadedStatus?.listener?.let { it.copy(state = stateIfInstalled(it), detail = "Not loaded") } ?: CrewMember.Missing,
            thinker = loadedStatus?.thinker ?: CrewMember.Missing,
            voice = loadedStatus?.voice?.let { it.copy(state = stateIfInstalled(it), detail = "Not loaded") } ?: CrewMember.Missing,
        )
        loadedStatus = status
        report(status)
    }

    private fun stateIfInstalled(member: CrewMember) = if (member.state == LoadState.MISSING) LoadState.MISSING else LoadState.LOADED

    private suspend fun resolve(slot: ModelSlot): Pair<dev.pitcrew.models.ModelEntry, File>? {
        val entry = repository.defaultModel(slot) ?: return null
        val dir = repository.modelDir(entry.id) ?: return null
        return entry to dir
    }

    private suspend fun member(slot: ModelSlot, state: LoadState, detail: String? = null): CrewMember {
        val entry = repository.defaultModel(slot) ?: return CrewMember.Missing
        return CrewMember(entry.name, state, detail)
    }

    private suspend fun voiceMember(state: LoadState, detail: String? = null): CrewMember {
        val entry = repository.defaultModel(ModelSlot.VOICE)
        return if (entry != null && !settings.value.preferSystemVoice) CrewMember(entry.name, state, detail)
        else CrewMember("Phone voice", state, detail)
    }

    private suspend fun thinkerMember(): CrewMember {
        if (!settings.value.useThinker) return CrewMember(null, LoadState.MISSING, "Turned off")
        val entry = repository.defaultModel(ModelSlot.THINKER) ?: return CrewMember.Missing
        return CrewMember(entry.name, LoadState.LOADED, "Loads on first use")
    }

    private companion object {
        const val TAG = "PitcrewModels"
    }
}
