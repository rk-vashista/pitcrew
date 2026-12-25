package dev.pitcrew.eval

import dev.pitcrew.core.intent.Intent
import dev.pitcrew.core.intent.RouterContext
import dev.pitcrew.core.intent.VolumeChange
import dev.pitcrew.core.tools.IncomingCall
import dev.pitcrew.core.tools.IncomingMessage
import dev.pitcrew.core.tools.NowPlaying

/** The label an [Intent] has in the command files, or null for [Intent.FreeForm]. */
fun Intent.goldName(): String? = when (this) {
    is Intent.ReadMessages -> "read_messages"
    is Intent.Reply -> "reply"
    is Intent.SendMessage -> "send_message"
    Intent.MediaPlay -> "play"
    Intent.MediaPause -> "pause"
    Intent.MediaNext -> "next"
    Intent.MediaPrevious -> "previous"
    is Intent.MediaPlayQuery -> "play_query"
    is Intent.Volume -> when (change) {
        VolumeChange.UP -> "volume_up"
        VolumeChange.DOWN -> "volume_down"
        VolumeChange.MUTE -> "mute"
        VolumeChange.UNMUTE -> "unmute"
    }
    Intent.AnswerCall -> "answer"
    Intent.RejectCall -> "reject"
    Intent.WhatTime -> "time"
    Intent.Stop -> "stop_driving"
    Intent.Repeat -> "repeat"
    Intent.Help -> "help"
    is Intent.FreeForm -> null
}

/** The slots an intent carries, as the command files write them. */
fun Intent.slots(): Map<String, String> = when (this) {
    is Intent.ReadMessages -> listOfNotNull(from?.let { "from" to it }).toMap()
    is Intent.Reply -> listOfNotNull(to?.let { "to" to it }, "text" to text).toMap()
    is Intent.SendMessage -> mapOf("contact" to contact, "text" to text)
    is Intent.MediaPlayQuery -> mapOf("query" to query)
    else -> emptyMap()
}

fun parseSlots(text: String): Map<String, String> = text.split(';').map { it.trim() }.filter { '=' in it }
    .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

/** True when every slot the label names is there and no other slot is. An empty text slot is the same as a missing one. */
fun slotsMatch(expected: Map<String, String>, actual: Map<String, String>): Boolean {
    val keys = (expected.keys + actual.keys).toSet()
    return keys.all { k -> norm(expected[k].orEmpty()) == norm(actual[k].orEmpty()) }
}

/** The router context a row's context column stands for. */
fun contextOf(flags: String): RouterContext {
    val f = flags.split(',').map { it.trim() }.toSet()
    val message = IncomingMessage("k", "com.whatsapp", "WhatsApp", "Rahul", null, "are you coming", 0L, true)
    return RouterContext(
        incomingCall = if ("ring" in f) IncomingCall("+919876543210", "Rahul") else null,
        lastMessageRead = if ("unread" in f) message else null,
        unreadCount = if ("unread" in f) 3 else 0,
        mediaPlaying = "media" in f,
        nowPlaying = if ("media" in f) NowPlaying("com.spotify.music", "Spotify", "Kesariya", "Arijit Singh") else null,
    )
}

/** What the session does with an intent. The names are the gold labels. */
val riskyIntents = setOf("answer", "reject", "reply", "send_message")

/** Intents the session asks about first when only the language model suggested them (`needsConfirmation`). */
val confirmedWhenModelSourced = setOf("next", "previous", "stop_driving", "answer", "reject")

/** Gold label of a stage-2 model's command word, or null. */
fun intentOfWord(word: String, arg: String? = null): Intent? = when (word) {
    "pause" -> Intent.MediaPause
    "play" -> Intent.MediaPlay
    "next" -> Intent.MediaNext
    "previous" -> Intent.MediaPrevious
    "volume_up" -> Intent.Volume(VolumeChange.UP)
    "volume_down" -> Intent.Volume(VolumeChange.DOWN)
    "mute" -> Intent.Volume(VolumeChange.MUTE)
    "unmute" -> Intent.Volume(VolumeChange.UNMUTE)
    "time" -> Intent.WhatTime
    "read_messages" -> Intent.ReadMessages(arg?.takeIf { it.isNotBlank() })
    "answer" -> Intent.AnswerCall
    "reject" -> Intent.RejectCall
    "repeat" -> Intent.Repeat
    "help" -> Intent.Help
    "stop_driving" -> Intent.Stop
    "play_query" -> arg?.takeIf { it.isNotBlank() }?.let { Intent.MediaPlayQuery(it) }
    else -> null
}
