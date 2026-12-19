package dev.pitcrew.models

import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.workDataOf

private const val KEY_PHASE = "phase"
private const val KEY_DOWNLOADED = "downloaded"
private const val KEY_TOTAL = "total"
private const val KEY_ERROR = "error"
private const val PHASE_DOWNLOADING = "downloading"
private const val PHASE_VERIFYING = "verifying"
private const val PHASE_EXTRACTING = "extracting"
private const val GENERIC_FAILURE = "The download failed. Try again."

/** Encodes a running install as WorkManager progress data. */
internal fun InstallState.toProgressData(): Data = when (this) {
    is InstallState.Downloading ->
        workDataOf(KEY_PHASE to PHASE_DOWNLOADING, KEY_DOWNLOADED to downloadedBytes, KEY_TOTAL to totalBytes)
    InstallState.Verifying -> workDataOf(KEY_PHASE to PHASE_VERIFYING)
    InstallState.Extracting -> workDataOf(KEY_PHASE to PHASE_EXTRACTING)
    else -> Data.EMPTY
}

/** The final data of a failed install, carrying the message for the user. */
internal fun failureData(message: String): Data = workDataOf(KEY_ERROR to message)

/**
 * The install state a work record stands for, or null when the record says nothing about the
 * model on disk (finished successfully or cancelled).
 */
internal fun WorkInfo.toInstallState(): InstallState? = when (state) {
    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> InstallState.Queued
    WorkInfo.State.RUNNING -> when (progress.getString(KEY_PHASE)) {
        PHASE_DOWNLOADING -> InstallState.Downloading(progress.getLong(KEY_DOWNLOADED, 0), progress.getLong(KEY_TOTAL, 0))
        PHASE_VERIFYING -> InstallState.Verifying
        PHASE_EXTRACTING -> InstallState.Extracting
        else -> InstallState.Queued
    }
    WorkInfo.State.FAILED -> InstallState.Failed(outputData.getString(KEY_ERROR) ?: GENERIC_FAILURE)
    WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED -> null
}
