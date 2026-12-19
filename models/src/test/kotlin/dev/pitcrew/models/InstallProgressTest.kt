package dev.pitcrew.models

import androidx.work.Data
import androidx.work.WorkInfo
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallProgressTest {
    private fun info(state: WorkInfo.State, progress: Data = Data.EMPTY, output: Data = Data.EMPTY) =
        WorkInfo(UUID.randomUUID(), state, emptySet(), output, progress)

    @Test
    fun `queued work maps to queued`() {
        assertEquals(InstallState.Queued, info(WorkInfo.State.ENQUEUED).toInstallState())
        assertEquals(InstallState.Queued, info(WorkInfo.State.BLOCKED).toInstallState())
    }

    @Test
    fun `running work maps back to the state the worker reported`() {
        listOf(
            InstallState.Downloading(123, 456),
            InstallState.Verifying,
            InstallState.Extracting,
        ).forEach { reported ->
            val record = info(WorkInfo.State.RUNNING, progress = reported.toProgressData())
            assertEquals(reported, record.toInstallState())
        }
    }

    @Test
    fun `running work that has not reported yet is still queued`() {
        assertEquals(InstallState.Queued, info(WorkInfo.State.RUNNING).toInstallState())
    }

    @Test
    fun `failed work carries the user message`() {
        val record = info(WorkInfo.State.FAILED, output = failureData("Not enough free storage."))

        assertEquals(InstallState.Failed("Not enough free storage."), record.toInstallState())
    }

    @Test
    fun `failed work without a message still fails`() {
        val state = info(WorkInfo.State.FAILED).toInstallState()

        assertTrue(state is InstallState.Failed)
    }

    @Test
    fun `finished or cancelled work says nothing about the disk`() {
        assertNull(info(WorkInfo.State.SUCCEEDED).toInstallState())
        assertNull(info(WorkInfo.State.CANCELLED).toInstallState())
    }

    @Test
    fun `dismissing one model's records leaves another model's failure alone`() {
        val failedX = info(WorkInfo.State.FAILED, output = failureData("x failed"))
        val failedY = info(WorkInfo.State.FAILED, output = failureData("y failed"))
        val dismissed = setOf(failedX.id)

        assertEquals(InstallState.NotInstalled, installStateOf(listOf(failedX), dismissed))
        assertEquals(InstallState.Failed("y failed"), installStateOf(listOf(failedY), dismissed))
    }

    @Test
    fun `a new attempt after a dismissed failure shows again`() {
        val oldFailure = info(WorkInfo.State.FAILED, output = failureData("old"))
        val newFailure = info(WorkInfo.State.FAILED, output = failureData("new"))

        val state = installStateOf(listOf(oldFailure, newFailure), dismissed = setOf(oldFailure.id))

        assertEquals(InstallState.Failed("new"), state)
    }

    @Test
    fun `an unfinished record wins over finished ones`() {
        val failed = info(WorkInfo.State.FAILED, output = failureData("old"))
        val running = info(WorkInfo.State.RUNNING, progress = InstallState.Verifying.toProgressData())

        assertEquals(InstallState.Verifying, installStateOf(listOf(failed, running), dismissed = emptySet()))
    }

    @Test
    fun `no visible records means not installed`() {
        assertEquals(InstallState.NotInstalled, installStateOf(emptyList(), dismissed = emptySet()))
    }
}
