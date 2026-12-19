/**
 * Phone tools: the Android implementations of [dev.pitcrew.core.tools.MessagesTool],
 * [dev.pitcrew.core.tools.MediaTool], [dev.pitcrew.core.tools.CallTool] and
 * [dev.pitcrew.core.tools.ToolAvailability].
 *
 * This module will hold the notification listener service, the media-session controller, the call
 * handling and the permission checks behind them. It depends only on `core`, so it can be built and
 * tested without the speech and language-model runtimes, and `driving` consumes it through the
 * interfaces in `core` rather than through this module.
 *
 * See `docs/CONTRACTS.md`.
 */
package dev.pitcrew.tools
