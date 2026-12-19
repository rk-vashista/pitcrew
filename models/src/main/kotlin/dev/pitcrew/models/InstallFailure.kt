package dev.pitcrew.models

import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException

private const val NO_SPACE = "No space left on device"

/**
 * Turns a failure of an install into a short sentence that is fine to show to the user.
 *
 * [gaveUp] says that retrying has been exhausted, which changes the wording of a stall from a
 * promise ("will resume") to an instruction ("tap retry"). [hasNetwork] says whether the device has
 * an active network, which tells "no connection" apart from "server unreachable".
 */
internal fun IOException.toUserMessage(gaveUp: Boolean = true, hasNetwork: Boolean = true): String = when {
    this is FetchException.Http -> "The download server returned an error (HTTP $code). Try again later."
    this is FetchException.Corrupt -> "The download was corrupted (checksum mismatch). Try again."
    isOutOfStorage() -> "Not enough free storage. Free up some space and try again."
    this is ArchiveException -> "The downloaded model could not be unpacked."
    isSecureConnectionFailure() -> "Secure connection failed. Check the date and time on this device, or try another network."
    (this is UnknownHostException || this is ConnectException) && !hasNetwork ->
        "No network connection. Check it and try again; the download will resume."
    this is UnknownHostException || this is ConnectException ->
        "The download server could not be reached. Try again later."
    isStall() || this is FetchException.Truncated || isTransient() ->
        if (gaveUp) {
            "The download kept stalling. Tap retry to continue from where it stopped."
        } else {
            "The download stalled. It will resume automatically."
        }
    else -> "The download failed. Try again."
}

internal fun IOException.isOutOfStorage(): Boolean =
    this is FetchException.OutOfStorage || message.orEmpty().let { NO_SPACE in it || "ENOSPC" in it }
