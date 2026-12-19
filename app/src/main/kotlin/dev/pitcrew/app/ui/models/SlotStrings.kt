package dev.pitcrew.app.ui.models

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dev.pitcrew.app.R
import dev.pitcrew.core.ModelSlot

/** The crew name of a slot, as a string resource so it can be translated. */
@get:StringRes
val ModelSlot.titleRes: Int
    get() = when (this) {
        ModelSlot.LISTENER -> R.string.slot_listener
        ModelSlot.THINKER -> R.string.slot_thinker
        ModelSlot.VOICE -> R.string.slot_voice
        ModelSlot.VAD -> R.string.slot_vad
        ModelSlot.WAKE -> R.string.slot_wake
    }

/** What the slot does, in a few words. */
@get:StringRes
val ModelSlot.roleRes: Int
    get() = when (this) {
        ModelSlot.LISTENER -> R.string.slot_listener_role
        ModelSlot.THINKER -> R.string.slot_thinker_role
        ModelSlot.VOICE -> R.string.slot_voice_role
        ModelSlot.VAD -> R.string.slot_vad_role
        ModelSlot.WAKE -> R.string.slot_wake_role
    }

@get:DrawableRes
val ModelSlot.iconRes: Int
    get() = when (this) {
        ModelSlot.LISTENER -> R.drawable.ic_hearing
        ModelSlot.THINKER -> R.drawable.ic_psychology
        ModelSlot.VOICE -> R.drawable.ic_record_voice_over
        ModelSlot.VAD -> R.drawable.ic_graphic_eq
        ModelSlot.WAKE -> R.drawable.ic_mic
    }
