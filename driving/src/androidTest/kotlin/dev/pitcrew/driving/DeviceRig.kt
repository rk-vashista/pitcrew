package dev.pitcrew.driving

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.settings.PitcrewSettings
import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.tools.CallTool
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.MediaTool
import dev.pitcrew.core.tools.MessagesTool
import dev.pitcrew.core.tools.NowPlaying
import dev.pitcrew.core.tools.Requirement
import dev.pitcrew.core.tools.ToolAvailability
import dev.pitcrew.core.tools.ToolResult
import dev.pitcrew.core.tools.Toolbox
import dev.pitcrew.driving.engine.TestHooks
import dev.pitcrew.models.ArchiveType
import dev.pitcrew.models.DeviceInfo
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelEntry
import dev.pitcrew.models.ModelFile
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.models.ModelState
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * Shared set-up for the device tests. Models are pushed to the test app's external files directory by
 * `driving/scripts/push-test-models.sh`; whatever is missing is simply absent from the fake repository,
 * so a test that needs it fails with a clear message instead of a crash deep inside native code.
 */
object DeviceRig {
    val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val root: File get() = context.getExternalFilesDir(null)!!

    fun modelRoot(): File = File(root, "models")

    private val catalogue = listOf(
        Triple("whisper-tiny-en", ModelSlot.LISTENER, "Whisper tiny"),
        Triple("moonshine-tiny-en", ModelSlot.LISTENER, "Moonshine tiny"),
        Triple("piper-en-us-amy-medium", ModelSlot.VOICE, "Piper Amy"),
        Triple("silero-vad", ModelSlot.VAD, "Silero VAD"),
        Triple("kws-zipformer-gigaspeech-3.3m-int8", ModelSlot.WAKE, "Zipformer KWS"),
        Triple("functiongemma-270m-it-q4km", ModelSlot.THINKER, "FunctionGemma 270M"),
        Triple("gemma-3-1b-it-q4km", ModelSlot.THINKER, "Gemma 3 1B"),
    )

    /** Which listener to use: Moonshine when pushed, else Whisper. */
    private val preferred = mapOf(ModelSlot.LISTENER to "whisper-tiny-en", ModelSlot.THINKER to "functiongemma-270m-it-q4km")

    fun hasModel(id: String) = File(modelRoot(), id).isDirectory

    private fun entry(id: String, slot: ModelSlot, name: String) = ModelEntry(
        id = id, slot = slot, name = name, description = "", family = "test", quantization = "", languages = listOf("en"), minRamMb = 0,
        license = "", files = listOf(ModelFile("x", "https://example.invalid/x", 1, "0", ArchiveType.NONE)),
    )

    class PushedModels : ModelRepository {
        private val entries = catalogue.filter { hasModel(it.first) }.map { entry(it.first, it.second, it.third) }
        override val models: Flow<List<ModelState>> = flowOf(entries.map { ModelState(it, InstallState.Installed(1), isDefault = preferred[it.slot] == it.id || preferred[it.slot] == null) })
        override val device: Flow<DeviceInfo> = emptyFlow()
        override suspend fun download(id: String) = Unit
        override suspend fun cancel(id: String) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun setDefault(id: String) = Unit
        override suspend fun modelDir(id: String): File? = File(modelRoot(), id).takeIf { it.isDirectory }
        override suspend fun defaultModel(slot: ModelSlot): ModelEntry? =
            entries.firstOrNull { it.slot == slot && preferred[slot] == it.id } ?: entries.firstOrNull { it.slot == slot }
    }

    class MemorySettings(initial: PitcrewSettings = PitcrewSettings()) : SettingsStore {
        override val settings = MutableStateFlow(initial)
        override suspend fun update(transform: (PitcrewSettings) -> PitcrewSettings) {
            settings.value = transform(settings.value)
        }
    }

    class FakeMedia : MediaTool {
        override val requires = setOf(Requirement.NOTIFICATION_ACCESS)
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        override suspend fun play(): ToolResult = ToolResult.Success.also { calls += "play" }
        override suspend fun pause(): ToolResult = ToolResult.Success.also { calls += "pause" }
        override suspend fun next(): ToolResult = ToolResult.Success.also { calls += "next" }
        override suspend fun previous(): ToolResult = ToolResult.Success.also { calls += "previous" }
        override suspend fun playFromSearch(query: String): ToolResult = ToolResult.Success.also { calls += "search:$query" }
        override suspend fun nowPlaying(): NowPlaying? = null
        override suspend fun isPlaying(): Boolean = false
    }

    class FakeMessages : MessagesTool {
        override val requires = setOf(Requirement.NOTIFICATION_ACCESS)
        override val incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 4)
        override suspend fun unread(): List<IncomingMessage> = emptyList()
        override suspend fun reply(messageKey: String, text: String): ToolResult = ToolResult.Success
        override suspend fun markRead(messageKey: String): ToolResult = ToolResult.Success
    }

    class FakeCalls : CallTool {
        override val requires = setOf(Requirement.READ_PHONE_STATE)
        override val ringingChanges = MutableSharedFlow<IncomingCall?>(extraBufferCapacity = 4)
        override suspend fun ringing(): IncomingCall? = null
        override suspend fun answer(): ToolResult = ToolResult.Success
        override suspend fun reject(): ToolResult = ToolResult.Success
    }

    val media = FakeMedia()

    private val availability = object : ToolAvailability {
        override val missing = MutableStateFlow(emptySet<Requirement>())
    }

    /** One controller for the whole test process, as in the real app. */
    val controller by lazy {
        TestHooks.voiceVolume = 0f
        drivingController(context, DrivingDependencies(PushedModels(), MemorySettings(PitcrewSettings(followUpSeconds = 0)), Toolbox(FakeMessages(), media, FakeCalls(), availability)))
    }

    /** Reads a 16 kHz mono 16-bit WAV from the pushed test_wavs directory. */
    fun wav(name: String): FloatArray {
        val bytes = ByteBuffer.wrap(File(modelRoot(), "test_wavs/$name").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= bytes.limit()) {
            val id = String(bytes.array(), pos, 4)
            val len = bytes.getInt(pos + 4)
            if (id == "data") return FloatArray(minOf(len, bytes.limit() - pos - 8) / 2) { bytes.getShort(pos + 8 + it * 2) / 32768f }
            pos += 8 + len + (len and 1)
        }
        error("no data chunk in $name")
    }
}
