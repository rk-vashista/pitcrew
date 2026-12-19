package dev.pitcrew.app.ui.onboarding

import dev.pitcrew.app.system.AppPermission

/** What the main button of a step does. */
enum class PrimaryAction {
    GetStarted,
    DownloadCrew,
    RetryDownload,
    Continue,
    AllowPermission,
    OpenAppSettings,
    OpenNotificationAccess,
    Finish,
}

/**
 * The main button for the current step. A satisfied step offers "Continue"; otherwise the button
 * performs the fix. [blocked] holds permissions the system will no longer ask for, where only App
 * info can help.
 */
fun primaryActionFor(state: OnboardingUiState, blocked: Set<AppPermission>): PrimaryAction {
    val step = state.step
    return when (step) {
        OnboardingStep.Welcome -> PrimaryAction.GetStarted
        OnboardingStep.Done -> PrimaryAction.Finish
        OnboardingStep.Crew -> when (state.crew.download) {
            is StarterDownload.Idle -> PrimaryAction.DownloadCrew
            is StarterDownload.Failed -> PrimaryAction.RetryDownload
            is StarterDownload.InProgress, StarterDownload.Done -> PrimaryAction.Continue
        }
        else -> {
            val permission = checkNotNull(step.permission) { "$step has no permission" }
            when {
                step.isSatisfied(state.permissions) -> PrimaryAction.Continue
                permission == AppPermission.NotificationAccess -> PrimaryAction.OpenNotificationAccess
                permission in blocked -> PrimaryAction.OpenAppSettings
                else -> PrimaryAction.AllowPermission
            }
        }
    }
}

/**
 * Whether the step shows a "Skip" action. Nothing is mandatory, so every step the user has not
 * completed can be passed. Welcome and Done have nothing to skip.
 */
fun canSkip(state: OnboardingUiState): Boolean = when (state.step) {
    OnboardingStep.Welcome, OnboardingStep.Done -> false
    OnboardingStep.Crew -> state.crew.download is StarterDownload.Idle || state.crew.download is StarterDownload.Failed
    else -> !state.step.isSatisfied(state.permissions)
}
