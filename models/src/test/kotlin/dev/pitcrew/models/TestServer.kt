package dev.pitcrew.models

import java.security.MessageDigest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer

/** A [ModelFile] pointing at [url] whose size and checksum describe [content]. */
fun modelFile(path: String, url: String, content: ByteArray, archive: ArchiveType = ArchiveType.NONE) =
    ModelFile(path, url, content.size.toLong(), sha256(content), archive)

fun sha256(content: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }

/** Serves [files] by request path, optionally honouring `Range` headers like a real file server. */
class FileServer(private val files: Map<String, ByteArray>, private val honorRange: Boolean = true) : AutoCloseable {
    private val server = MockWebServer()
    val requests = mutableListOf<RecordedRequest>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val content = files[request.path] ?: return MockResponse().setResponseCode(404)
                val start = request.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLongOrNull()
                return when {
                    start == null || !honorRange -> MockResponse().setBody(Buffer().write(content))
                    start >= content.size -> MockResponse().setResponseCode(416)
                    else -> MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-${content.size - 1}/${content.size}")
                        .setBody(Buffer().write(content, start.toInt(), content.size - start.toInt()))
                }
            }
        }
        server.start()
    }

    fun url(path: String): String = server.url(path).toString()

    override fun close() = server.shutdown()
}
