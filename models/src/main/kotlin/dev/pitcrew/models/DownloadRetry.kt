package dev.pitcrew.models

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.random.Random

/**
 * How [FileFetcher] retries a transfer that failed in a transient way: up to [maxAttempts]
 * consecutive failures without any new bytes, waiting an exponentially growing, jittered delay
 * (capped at [maxDelayMs]) in between. Both the clock and the randomness are injectable for tests.
 */
internal class RetryPolicy(
    val maxAttempts: Int = 5,
    private val baseDelayMs: Long = 2_000,
    private val maxDelayMs: Long = 30_000,
    private val random: Random = Random.Default,
    val sleep: (Long) -> Unit = Thread::sleep,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
    }

    /** The wait before the retry that follows the [failures]th consecutive failure (1-based). */
    fun delayMs(failures: Int): Long {
        val exponential = baseDelayMs.coerceAtLeast(0) shl (failures - 1).coerceIn(0, 20)
        val capped = exponential.coerceIn(0, maxDelayMs)
        // "Equal jitter": half fixed, half random, so waiting never collapses to nothing.
        return if (capped <= 1) capped else capped / 2 + random.nextLong(capped / 2 + 1)
    }

    companion object {
        /** No retries at all: the first failure is final. */
        val NONE = RetryPolicy(maxAttempts = 1)
    }
}

/** Whether the download timed out waiting for data, as opposed to failing to connect at all. */
internal fun IOException.isStall(): Boolean =
    this is SocketTimeoutException || (this is InterruptedIOException && message == "timeout")

/** Whether the server or the connection dropped the transfer before it was complete. */
private fun IOException.isDroppedTransfer(): Boolean = this is FetchException.Truncated ||
    this is EOFException ||
    this is ProtocolException ||
    (this is SocketException && this !is ConnectException) ||
    message.orEmpty().let { "unexpected end of stream" in it || "stream was reset" in it }

/**
 * Whether the server's certificate was rejected, which no retry will fix. This is OkHttp's own
 * rule: a handshake that failed because of a certificate problem, or a peer that could not be
 * verified. A handshake cut short by a dropping connection is also an [SSLHandshakeException] but
 * has no certificate error in its cause chain, so it counts as a transient failure.
 */
internal fun IOException.isSecureConnectionFailure(): Boolean =
    this is SSLPeerUnverifiedException ||
        (this is SSLHandshakeException && generateSequence<Throwable>(this) { it.cause }.any { it is CertificateException })

/**
 * Whether trying again can plausibly succeed: the network misbehaved (timeouts, resets, a flapping
 * connection, a server hiccup). Checksum mismatches, 4xx answers (except 408 and 429), full
 * storage, unreadable archives and certificate problems are final.
 */
internal fun IOException.isTransient(): Boolean = when {
    this is FetchException.Http -> code == 408 || code == 429 || code in 500..599
    this is FetchException.Corrupt || this is FetchException.OutOfStorage || this is ArchiveException -> false
    isOutOfStorage() -> false
    isSecureConnectionFailure() -> false
    // A thread interrupt (the work was stopped) surfaces as an InterruptedIOException; do not fight it.
    this is InterruptedIOException && !isStall() -> false
    isStall() || this is UnknownHostException || this is ConnectException || isDroppedTransfer() -> true
    // A TLS error in the middle of a transfer (for example a connection cut) is worth another go.
    this is SSLException -> true
    else -> false
}

/** What the worker should do about a failed install. */
internal sealed interface InstallOutcome {
    /** Let WorkManager run the install again later, with backoff, once the network allows. */
    data object Retry : InstallOutcome

    /** Give up; [message] is for the user. */
    data class Fail(val message: String) : InstallOutcome
}

/**
 * Decides what to do with a failed install: retry later when the failure is transient and this was
 * run number [runAttemptCount] (0-based, as WorkManager counts) of at most [maxRuns]; otherwise fail
 * with a message that says what went wrong.
 */
internal fun IOException.toOutcome(runAttemptCount: Int, hasNetwork: Boolean, maxRuns: Int = MAX_INSTALL_RUNS): InstallOutcome =
    if (isTransient() && runAttemptCount + 1 < maxRuns) {
        InstallOutcome.Retry
    } else {
        InstallOutcome.Fail(toUserMessage(gaveUp = true, hasNetwork = hasNetwork))
    }

/** How many times WorkManager runs one install before it is reported as failed. */
internal const val MAX_INSTALL_RUNS = 5
