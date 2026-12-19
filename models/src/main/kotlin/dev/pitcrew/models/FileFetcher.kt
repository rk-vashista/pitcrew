package dev.pitcrew.models

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private const val BUFFER_SIZE = 64 * 1024
private val CONTENT_RANGE_START = Regex("""bytes (\d+)-""")

/** Receives updates while a [FileFetcher] works. */
internal interface FetchListener {
    /** [bytesOnDisk] bytes of the file are now safely stored, including any resumed part. */
    fun onProgress(bytesOnDisk: Long)

    /** Bytes already on disk are being hashed, or the finished file is being checked. */
    fun onVerifying()

    /**
     * A transfer failed in a transient way and is about to be retried from [bytesOnDisk] after
     * [delayMs]. [attempt] counts consecutive failures without progress, out of [maxAttempts].
     */
    fun onRetrying(attempt: Int, maxAttempts: Int, delayMs: Long, cause: IOException) {}
}

/** Why a fetch failed in a way that is not a plain I/O error. */
internal sealed class FetchException(message: String) : IOException(message) {
    /** The server answered with an unsuccessful HTTP [code]. */
    class Http(val code: Int) : FetchException("HTTP $code")

    /** The downloaded bytes do not match the expected size or SHA-256; they have been discarded. */
    class Corrupt(path: String) : FetchException("Checksum or size mismatch for $path")

    /** There is not enough free space for the remaining download. */
    class OutOfStorage : FetchException("Not enough free storage")

    /** The server closed the connection before sending all the bytes it promised. */
    class Truncated : FetchException("Connection closed before the download finished")
}

/**
 * Downloads one [ModelFile] to disk, resuming where a previous attempt stopped.
 *
 * Bytes go to `<target>.part`, are hashed on the way in, and the part file is renamed to the target
 * only after its size and SHA-256 match the manifest. Calls block, so run them off the main thread;
 * interrupting the thread aborts the transfer and keeps the part file for the next attempt.
 *
 * A transfer that fails in a transient way (see [isTransient]) is resumed from the part file with a
 * Range request, up to [RetryPolicy.maxAttempts] failures in a row without new bytes; the count
 * starts over whenever an attempt got further than the one before.
 */
internal class FileFetcher(
    private val client: OkHttpClient,
    private val retry: RetryPolicy = RetryPolicy(),
    private val log: (String) -> Unit = {},
) {
    /** Makes [target] a verified copy of [file]. Does nothing if it already is one. */
    fun fetch(file: ModelFile, target: File, listener: FetchListener) {
        if (target.isFile && target.length() == file.sizeBytes) {
            listener.onProgress(file.sizeBytes)
            return
        }
        val part = File(target.path + PART_SUFFIX)
        part.parentFile?.mkdirs()
        try {
            transfer(file, part, listener)
        } catch (e: FetchException.Corrupt) {
            part.delete()
            throw e
        }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Downloads [file] into [part] and checks it, resuming after transient failures. */
    private fun transfer(file: ModelFile, part: File, listener: FetchListener) {
        var failures = 0
        var quiet = false
        while (true) {
            val digest = MessageDigest.getInstance("SHA-256")
            var startedAt = 0L
            try {
                var size = hashExisting(part, file, digest, listener, announce = !quiet)
                startedAt = size
                if (size < file.sizeBytes) size = download(file, part, size, digest, listener)
                listener.onVerifying()
                if (size != file.sizeBytes || digest.digest().toHex() != file.sha256) throw FetchException.Corrupt(file.path)
                return
            } catch (e: IOException) {
                if (!e.isTransient() || Thread.currentThread().isInterrupted) throw e
                val progressed = part.length() > startedAt
                failures = if (progressed) 1 else failures + 1
                if (failures >= retry.maxAttempts) throw e
                val delay = retry.delayMs(failures)
                log("Download interrupted (${e.javaClass.simpleName}: ${e.message}); retry $failures/${retry.maxAttempts} in ${delay}ms")
                listener.onRetrying(failures, retry.maxAttempts, delay, e)
                retry.sleep(delay)
                quiet = true
            }
        }
    }

    /** Feeds the bytes of an earlier attempt into [digest]; returns how many there were. */
    private fun hashExisting(part: File, file: ModelFile, digest: MessageDigest, listener: FetchListener, announce: Boolean): Long {
        val length = if (part.isFile) part.length() else 0
        if (length > file.sizeBytes) {
            part.delete()
            return 0
        }
        if (length == 0L) return 0
        if (announce) listener.onVerifying()
        part.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        listener.onProgress(length)
        return length
    }

    private fun download(file: ModelFile, part: File, resumeFrom: Long, digest: MessageDigest, listener: FetchListener): Long {
        var offset = resumeFrom
        if ((part.parentFile?.usableSpace ?: Long.MAX_VALUE) < file.sizeBytes - offset) throw FetchException.OutOfStorage()

        var response = client.newCall(request(file.url, offset)).execute()
        if (response.code == 416 && offset > 0) {
            response.close()
            offset = restart(part, digest, listener)
            response = client.newCall(request(file.url, offset)).execute()
        }
        response.use { r ->
            if (!r.isSuccessful) throw FetchException.Http(r.code)
            if (offset > 0 && !r.continuesAt(offset)) offset = restart(part, digest, listener)
            FileOutputStream(part, offset > 0).use { out ->
                val buffer = ByteArray(BUFFER_SIZE)
                val input = r.body.byteStream()
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    offset += read
                    if (offset > file.sizeBytes) throw FetchException.Corrupt(file.path)
                    listener.onProgress(offset)
                }
            }
        }
        if (offset < file.sizeBytes) throw FetchException.Truncated()
        return offset
    }

    /** Throws away the part file because the server cannot continue it. */
    private fun restart(part: File, digest: MessageDigest, listener: FetchListener): Long {
        part.delete()
        digest.reset()
        listener.onProgress(0)
        return 0
    }

    private fun request(url: String, offset: Long): Request = Request.Builder()
        .url(url)
        // A compressed response would make byte offsets meaningless for resuming.
        .header("Accept-Encoding", "identity")
        .apply { if (offset > 0) header("Range", "bytes=$offset-") }
        .build()

    /** Whether this is a 206 response whose body starts exactly at [offset]. */
    private fun Response.continuesAt(offset: Long): Boolean =
        code == 206 &&
            header("Content-Range")?.let { CONTENT_RANGE_START.find(it)?.groupValues?.get(1)?.toLongOrNull() } == offset

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
