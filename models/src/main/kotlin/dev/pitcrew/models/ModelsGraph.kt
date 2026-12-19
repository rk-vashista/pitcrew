package dev.pitcrew.models

import android.content.Context
import java.io.File
import okhttp3.OkHttpClient

/** The long-lived objects that make up the models module, wired by hand. */
internal class ModelsGraph(context: Context) {
    val store = ModelStore(File(context.filesDir, "models"))
    val defaults = ModelDefaults(context.getSharedPreferences("pitcrew_models", Context.MODE_PRIVATE))
    val installer = ModelInstaller(store, FileFetcher(httpClient))

    private companion object {
        /** Redirects from https to http are refused so a download cannot be downgraded. */
        val httpClient: OkHttpClient by lazy { OkHttpClient.Builder().followSslRedirects(false).build() }
    }
}
