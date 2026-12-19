package dev.pitcrew.app.fake

import dev.pitcrew.core.assistant.AssistantSession
import dev.pitcrew.core.assistant.DrivingController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stand-in for the real `DrivingController` until the `driving` module is wired in. Starting drive
 * runs a scripted conversation on a [FakeAssistantSession], so every Drive state can be seen
 * without a microphone or models.
 */
class FakeDrivingController(private val fake: FakeAssistantSession = FakeAssistantSession()) : DrivingController {
    override val session: AssistantSession = fake

    private val driving = MutableStateFlow(false)
    override val active: StateFlow<Boolean> = driving.asStateFlow()

    override fun startDriving() {
        if (driving.value) return
        driving.value = true
        fake.begin()
    }

    override fun stopDriving() {
        if (!driving.value) return
        driving.value = false
        fake.end()
    }
}
