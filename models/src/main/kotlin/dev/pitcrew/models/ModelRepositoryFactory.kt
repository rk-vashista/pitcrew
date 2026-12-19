package dev.pitcrew.models

import android.content.Context
import android.util.Log
import androidx.work.WorkManager

private const val BUNDLED_MANIFEST = "manifest.json"
private const val TAG = "ModelRetire"

/**
 * Creates the [ModelRepository] for the bundled model catalogue.
 *
 * Hold on to the result, for example in the `Application`: each call creates an independent
 * repository, and changes made through one (such as a new default) are not seen by the others
 * until they are re-created.
 *
 * @throws IllegalArgumentException if the bundled manifest is invalid, which is a packaging bug.
 */
public fun createModelRepository(context: Context): ModelRepository {
    val app = context.applicationContext
    val manifest = app.assets.open(BUNDLED_MANIFEST).bufferedReader().use { ManifestParser.parse(it.readText()) }
    val graph = ModelsGraph(app)
    // Models an older version installed and the catalogue dropped: free the space, forget their defaults.
    val report = RetiredModels.cleanUp(graph.store.root, manifest, graph.store, graph.defaults) { Log.i(TAG, it) }
    if (report.deleted.isNotEmpty()) Log.i(TAG, "retired models removed: ${report.deleted}, ${report.freedBytes / 1_000_000} MB freed")
    return DefaultModelRepository(
        manifest = manifest,
        store = graph.store,
        defaults = graph.defaults,
        downloader = WorkManagerModelDownloader(WorkManager.getInstance(app), graph.store),
        capabilities = AndroidDeviceCapabilities(app),
    )
}
