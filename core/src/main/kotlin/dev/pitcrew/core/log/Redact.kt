package dev.pitcrew.core.log

import java.security.MessageDigest

/**
 * Turns what belongs to other people (a caller's number or name, a message's text) into something a log can
 * carry: a short hash that tells two values apart, and how long the original was. The same value gives the same
 * tag within one install, so a line can be followed across the log without revealing it.
 *
 * What the user themself said into the microphone is not redacted in debug builds; see [PitcrewLog.user].
 */
public object Redact {
    /** `#` and six hex digits of SHA-256 for [text], or `none` when it is null or blank. */
    public fun tag(text: String?): String {
        if (text.isNullOrBlank()) return "none"
        val digest = MessageDigest.getInstance("SHA-256").digest(text.trim().lowercase().toByteArray(Charsets.UTF_8))
        return "#" + digest.take(3).joinToString("") { "%02x".format(it) }
    }

    /** [tag] for a phone number, ignoring spaces and punctuation, plus the digit count. */
    public fun number(number: String?): String {
        if (number.isNullOrBlank()) return "none"
        val digits = number.filter { it.isDigit() || it == '+' }
        return "${tag(digits)}(${digits.count { it.isDigit() }} digits)"
    }

    /** [tag] for a name or any text, plus its length. */
    public fun text(text: String?): String = if (text.isNullOrBlank()) "none" else "${tag(text)}(${text.length} chars)"
}
