package dev.pitcrew.models

import java.io.IOException

private const val NO_SPACE = "No space left on device"

/** Turns a failure of an install into a short sentence that is fine to show to the user. */
internal fun IOException.toUserMessage(): String = when {
    this is FetchException.Http -> "The download server returned an error (HTTP $code). Try again later."
    this is FetchException.Corrupt -> "The download was corrupted (checksum mismatch). Try again."
    isOutOfStorage() -> "Not enough free storage. Free up some space and try again."
    this is ArchiveException -> "The downloaded model could not be unpacked."
    else -> "No network connection. Check it and try again; the download will resume."
}

internal fun IOException.isOutOfStorage(): Boolean =
    this is FetchException.OutOfStorage || message.orEmpty().let { NO_SPACE in it || "ENOSPC" in it }
