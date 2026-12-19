package dev.pitcrew.driving.router

import android.content.Context
import dev.pitcrew.core.ModelSlot
import dev.pitcrew.core.Reasoner
import dev.pitcrew.models.InstallState
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.runtime.llama.LlamaConfig
import dev.pitcrew.runtime.llama.LlamaReasoner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    private val loaded = HashMap<String, LoadedThinker>()

    private suspend fun choice(): ThinkerChoice {
        val installed = repository.models.first()
            .filter { it.entry.slot == ModelSlot.THINKER && it.install is InstallState.Installed }
            .map { ThinkerModel(it.entry.id) }
        return ThinkerChoice.select(installed, repository.defaultModel(ModelSlot.THINKER)?.id)
    }

    override suspend fun canChat(): Boolean = choice().chat != null

    override suspend fun router(): LoadedThinker? = choice().router?.let { load(it) }

    override suspend fun chat(): LoadedThinker? = choice().chat?.let { load(it) }

    private suspend fun load(model: ThinkerModel): LoadedThinker? = lock.withLock {
        loaded[model.id]?.let { return it }
        val dir = repository.modelDir(model.id) ?: return null
        val reasoner = create()
        reasoner.load(dir)
        LoadedThinker(reasoner, model.id).also { loaded[model.id] = it }
    }

    override fun release() {
        val all = synchronized(this) { loaded.values.toList().also { loaded.clear() } }
        all.forEach { it.reasoner.release() }
    }
}
