package dev.pitcrew.eval

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** What a completion produced: the text and the probability of each generated token. */
class Completion(val text: String, val tokenProbs: List<Pair<String, Double>>, val millis: Long, val promptTokens: Int, val cachedTokens: Int)

/**
 * A llama.cpp `llama-server`, built from the same llama.cpp commit as the app (runtime-llama/src/main/cpp/llama.cpp).
 * The prompt is tokenised by the server with special tokens parsed and no BOS added, as the app does.
 */
class LlmClient(private val base: String) {
    private val http = HttpClient.newHttpClient()

    private fun post(path: String, body: JsonObject): JsonObject {
        val request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200) { "llama-server $path answered ${response.statusCode()}: ${response.body().take(300)}" }
        return Json.parseToJsonElement(response.body()).jsonObject
    }

    fun tokenize(text: String): JsonArray = post("/tokenize", buildJsonObject {
        put("content", text)
        put("add_special", false)
        put("parse_special", true)
    })["tokens"]!!.jsonArray

    private val seen = HashMap<String, Completion>()

    /** Greedy completion of [prompt]. [grammar] is GBNF. A repeated request is answered from memory, so thresholds can be swept. */
    fun complete(prompt: String, maxTokens: Int, stop: List<String> = emptyList(), grammar: String? = null): Completion {
        val key = "$maxTokens|$stop|$grammar|$prompt"
        seen[key]?.let { return it }
        val started = System.nanoTime()
        val tokens = tokenize(prompt)
        val reply = post("/completion", buildJsonObject {
            put("prompt", tokens)
            put("n_predict", maxTokens)
            put("temperature", 0.0)
            put("top_k", 1)
            put("cache_prompt", true)
            put("n_probs", 1)
            put("stop", buildJsonArray { stop.forEach { add(JsonPrimitive(it)) } })
            if (grammar != null) put("grammar", grammar)
        })
        val probs = ArrayList<Pair<String, Double>>()
        (reply["completion_probabilities"] as? JsonArray)?.forEach { e ->
            val o = e.jsonObject
            val token = (o["token"] ?: o["content"])?.jsonPrimitive?.contentOrNull.orEmpty()
            val logprob = o["logprob"]?.jsonPrimitive?.doubleOrNull
            val p = if (logprob != null) Math.exp(logprob) else o["probs"]?.jsonArray?.firstOrNull()?.jsonObject?.get("prob")?.jsonPrimitive?.doubleOrNull ?: 0.0
            probs += token to p
        }
        val timings = reply["timings"] as? JsonObject
        val promptN = timings?.get("prompt_n")?.jsonPrimitive?.doubleOrNull?.toInt() ?: 0
        val cached = timings?.get("cache_n")?.jsonPrimitive?.doubleOrNull?.toInt() ?: 0
        return Completion(reply["content"]!!.jsonPrimitive.content, probs, (System.nanoTime() - started) / 1_000_000, promptN, cached)
            .also { seen[key] = it }
    }
}

@Suppress("unused")
private fun JsonElement.bool() = jsonPrimitive.booleanOrNull
