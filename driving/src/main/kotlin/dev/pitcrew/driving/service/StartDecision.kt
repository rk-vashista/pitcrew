package dev.pitcrew.driving.service

/** Whether a driving session may start, decided before Android is asked for a foreground service. */
internal object StartDecision {
    /** Why a start is refused, as the message the user sees, or null when it may go ahead. */
    fun refusal(microphoneGranted: Boolean, alreadyActive: Boolean): String? = when {
        alreadyActive -> null
        !microphoneGranted -> MIC_DENIED
        else -> null
    }

    const val MIC_DENIED = "Pitcrew needs the microphone. Allow it in settings."
}
