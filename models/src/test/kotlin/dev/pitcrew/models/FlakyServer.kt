package dev.pitcrew.models

import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer

/** What a [FlakyServer] does with one request. */
sealed interface Fault {
    /** Serves the file normally (honouring `Range`). */
    data object None : Fault

    /** Sends [afterBytes] of the body and then goes quiet for [forMs]. */
    data class Stall(val afterBytes: Int, val forMs: Long = 2_000) : Fault

    /** Sends about half of the body and then closes the connection. */
    data object Drop : Fault

    /** Never answers at all. */
    data object Silent : Fault

    /** Answers with only [code]. */
    data class Status(val code: Int) : Fault
}

/**
 * Serves one file at `/file`, honouring `Range`, but misbehaving as scripted: request number n gets
 * `faults[n]`, and requests after the script ends are served normally unless [repeatLast] is set.
 */
class FlakyServer(
    private val content: ByteArray,
    private val faults: List<Fault>,
    private val repeatLast: Boolean = false,
) : AutoCloseable {
    private val server = MockWebServer()
    val requests = mutableListOf<RecordedRequest>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val index = synchronized(requests) { requests.size.also { requests += request } }
                val fault = faults.getOrNull(index) ?: if (repeatLast) faults.lastOrNull() ?: Fault.None else Fault.None
                return respond(request, fault)
            }
        }
        server.start()
    }

    private fun respond(request: RecordedRequest, fault: Fault): MockResponse {
        if (fault is Fault.Status) return MockResponse().setResponseCode(fault.code)
        if (fault is Fault.Silent) return MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        val start = request.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull() ?: 0
        val response = MockResponse().setBody(Buffer().write(content, start, content.size - start))
        if (start > 0) {
            response.setResponseCode(206).setHeader("Content-Range", "bytes $start-${content.size - 1}/${content.size}")
        }
        when (fault) {
            is Fault.Stall -> response.throttleBody(fault.afterBytes.toLong(), fault.forMs, TimeUnit.MILLISECONDS)
            Fault.Drop -> response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            else -> Unit
        }
        return response
    }

    fun url(): String = server.url("/file").toString()

    fun rangeHeaders(): List<String?> = synchronized(requests) { requests.map { it.getHeader("Range") } }

    override fun close() {
        try {
            server.shutdown()
        } catch (_: java.io.IOException) {
            // A throttled response may still be sleeping; the test is over either way.
        }
    }
}
