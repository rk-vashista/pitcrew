package dev.pitcrew.driving.router

import android.content.Context
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.Reasoner
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.llama.LlamaConfig
import dev.pitcrew.runtime.llama.LlamaReasoner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A loaded model and what it is. */
internal class LoadedThinker(val reasoner: Reasoner, val id: String) {
    val isFunctionGemma: Boolean get() = ThinkerChoice.isFunctionGemma(id)
}

/** Loads the thinker on first need and keeps it until [release]. */
internal interface ThinkerHost {
    /** The model that turns fuzzy speech into an intent, or null if no thinker is installed. */
    suspend fun router(): LoadedThinker?

    /** The model that answers free-form questions, or null. */
    suspend fun chat(): LoadedThinker?

    /** Whether a chat thinker is installed, without loading it. */
    suspend fun canChat(): Boolean

    /** Unloads everything. */
    fun release()
}

/** [ThinkerHost] over [LlamaReasoner]. Loading happens once per model, under a lock, off the main thread. */
internal class LlamaThinkerHost(
    context: Context,
    private val repository: ModelRepository,
    private val create: () -> Reasoner = { LlamaReasoner(context.applicationContext, LlamaConfig(contextSize = 1024)) },
) : ThinkerHost {
    private val lock = Mutex()
    private val loaded = java.util.concurrent.ConcurrentHashMap<String, LoadedThinker>()

    @Volatile
    private var generation = 0

    private suspend fun choice(): ThinkerChoice {
        val installed = repository.models.first()
            .filter { it.entry.slot == ModelSlot.THINKER && it.install is InstallState.Installed }
            .map { ThinkerModel(it.entry.id) }
        return ThinkerChoice.select(installed, repository.defaultModel(ModelSlot.THINKER)?.id)
    }

    override suspend fun canChat(): Boolean = choice().chat != null

    override suspend fun router(): LoadedThinker? = choice().router?.let { load(it) }

    override suspend fun chat(): LoadedThinker? = choice().chat?.let { load(it) }

    /**
     * Loads once, under the lock. The load itself is not cancellable: if the user presses Talk or a
     * budget runs out halfway, the model still finishes loading and is kept for next time, instead of
     * being dropped with its native memory unreleased.
     */
    private suspend fun load(model: ThinkerModel): LoadedThinker? = withContext(NonCancellable) {
        lock.withLock {
            loaded[model.id]?.let { return@withLock it }
            val dir = repository.modelDir(model.id) ?: return@withLock null
            val startedIn = generation
            val reasoner = create()
            try {
                reasoner.load(dir)
            } catch (e: Throwable) {
                reasoner.release()
                throw e
            }
            if (startedIn != generation) {
                // release() ran while we loaded: the session is over, do not keep a model nobody will free.
                reasoner.release()
                return@withLock null
            }
            LoadedThinker(reasoner, model.id).also { loaded[model.id] = it }
        }
    }

    override fun release() {
        generation++
        val all = loaded.values.toList()
        loaded.clear()
        all.forEach { it.reasoner.release() }
    }
}
