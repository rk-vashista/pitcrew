package dev.pitcrew.models

import android.content.Context
import java.io.File

/** The long-lived objects that make up the models module, wired by hand. */
internal class ModelsGraph(context: Context) {
    val store = ModelStore(File(context.filesDir, "models"))
    val defaults = ModelDefaults(context.getSharedPreferences("pitcrew_models", Context.MODE_PRIVATE))
    val installer = ModelInstaller(store, FileFetcher(httpClient))

    private companion object {
        val httpClient by lazy { downloadClient() }
    }
}
