/**
 * Driving mode: the session that runs the voice pipeline.
 *
 * This module will hold the implementation of [dev.pitcrew.core.assistant.AssistantSession]: the
 * foreground service that owns the microphone, push-to-talk and headset-button triggers, the
 * pipeline from voice activity detection through transcription, intent routing and tools to the
 * language model and speech, the confirmation flow and the driving-session notification. It also
 * holds the [dev.pitcrew.core.intent.IntentRouter] implementation.
 *
 * It depends on `core` for the contracts, `models` to find the installed crew, and `runtime-sherpa`
 * and `runtime-llama` for the engines. It must not depend on `app`. Tools arrive as a
 * [dev.pitcrew.core.tools.Toolbox], so this module never touches notification or telephony APIs.
 *
 * See `docs/CONTRACTS.md` and `docs/ARCHITECTURE.md`.
 */
package dev.pitcrew.driving
