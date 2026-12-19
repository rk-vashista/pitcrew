package dev.pitcrew.models

import android.content.Context
import android.util.Log
import java.io.File

/** The long-lived objects that make up the models module, wired by hand. */
internal class ModelsGraph(context: Context) {
    val store = ModelStore(File(context.filesDir, "models"))
    val defaults = ModelDefaults(context.getSharedPreferences("pitcrew_models", Context.MODE_PRIVATE))
    val installer = ModelInstaller(store, FileFetcher(httpClient, log = { Log.w(TAG, it) }))

    private companion object {
        const val TAG = "ModelDownload"

        val httpClient by lazy { downloadClient() }
    }
}
