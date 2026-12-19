package dev.pitcrew.app.benchmark

import java.io.File
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Keeps the latest [BenchmarkResult] of each model on this device. */
interface BenchmarkStore {
    /** Every saved result, by model id. Unreadable files are skipped. */
    suspend fun loadAll(): Map<String, BenchmarkResult>

    /** Saves [result], replacing the earlier result of the same model. */
    suspend fun save(result: BenchmarkResult)
}

/**
 * One small JSON file per model and device in [directory]. The device is part of the file name, so
 * results from another phone, for example after a restore, never show up as this phone's.
 */
class FileBenchmarkStore(private val directory: File, private val device: String) : BenchmarkStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    override suspend fun loadAll(): Map<String, BenchmarkResult> {
        val files = directory.listFiles { file -> file.isFile && file.name.startsWith(devicePrefix) && file.extension == "json" }
            ?: return emptyMap()
        return files.mapNotNull { file ->
            try {
                json.decodeFromString<BenchmarkResult>(file.readText())
            } catch (_: SerializationException) {
                null
            } catch (_: IOException) {
                null
            }
        }.filter { it.device == device }.associateBy { it.modelId }
    }

    override suspend fun save(result: BenchmarkResult) {
        directory.mkdirs()
        val target = fileFor(result.modelId)
        // Write beside the target and rename, so a crash cannot leave half a file.
        val temp = File(directory, "${target.name}.tmp")
        temp.writeText(json.encodeToString(BenchmarkResult.serializer(), result))
        if (!temp.renameTo(target)) {
            target.writeText(temp.readText())
            temp.delete()
        }
    }

    private val devicePrefix: String get() = "${slug(device)}__"

    private fun fileFor(modelId: String) = File(directory, "$devicePrefix${slug(modelId)}.json")

    private fun slug(text: String) = text.lowercase().replace(Regex("[^a-z0-9.-]+"), "-").trim('-')
}
