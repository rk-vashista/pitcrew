package dev.pitcrew.driving.announce

import java.util.Locale

/**
 * What one message says once it is fit to be spoken.
 *
 * @property text the words to speak. Empty only for [EMPTY].
 * @property sent true when [text] names a thing the sender sent ("a photo", "a thumbs up", "a link to youtube.com")
 *   rather than words they wrote, so the sentence is "Rahul sent a photo" and not "Rahul says: a photo".
 */
internal class Spoken(val text: String, val sent: Boolean) {
    override fun toString(): String = if (sent) "sent $text" else text

    companion object {
        /** A message with nothing readable in it. */
        val Unreadable = Spoken("a message I can't read", sent = true)
    }
}

/**
 * Turns a notification's message text into something worth saying aloud in a car: links become "a link", emoji
 * are dropped (or named, if the message is nothing else), phone numbers are read in groups of digits, the
 * app's own placeholders ("[image]", "Voice message") become "a photo" and "a voice message", and a quoted
 * reply prefix is cut off. Abbreviations such as "lol" and "brb" are left exactly as written.
 *
 * Pure and allocation-light; every rule has a test in `SpeechTextTest`.
 */
internal object SpeechText {
    /**
     * @param raw the text as the app posted it.
     * @param sender who wrote it, so a leading "Rahul: " that some apps add in group notifications is not read twice.
     */
    fun clean(raw: String, sender: String? = null): Spoken {
        var text = raw.replace('\u00a0', ' ').replace('\u200b', ' ').trim()
        if (text.isEmpty()) return Spoken.Unreadable

        text = trimQuote(text)
        text = stripSenderPrefix(text, sender)
        text = stripFormatting(text).trim()
        if (text.isEmpty()) return Spoken.Unreadable

        // An app's stand-in for an attachment, with or without a caption.
        attachment(text)?.let { (what, caption) ->
            val words = caption?.let { cleanBody(it) }.orEmpty()
            return Spoken(if (words.isEmpty()) what else "$what: $words", sent = true)
        }

        emojiOnly(text)?.let { return Spoken(it, sent = true) }
        // Nothing but a link: "sent a link to youtube.com".
        val linkOnly = URL.containsMatchIn(text) && URL.replace(text.trim(), "").isBlank()
        val body = cleanBody(text)
        if (body.isEmpty()) return Spoken.Unreadable
        return Spoken(body, sent = linkOnly)
    }

    // ---------------------------------------------------------------- body

    private fun cleanBody(input: String): String {
        var t = input
        t = replaceLinks(t)
        t = replacePhoneNumbers(t)
        t = ASCII_EMOTICON.replace(t, " ")
        t = removeEmoji(t)
        t = REPEATED_PUNCTUATION.replace(t) { it.value.last().toString() }
        t = LONG_ELLIPSIS.replace(t, "...")
        t = SPACE_BEFORE_PUNCT.replace(t) { it.groupValues[1] }
        t = WHITESPACE.replace(t, " ").trim()
        return t.trim('-', '–', '—', '|', ':', ' ').trim()
    }

    private fun stripFormatting(t: String): String = t
        .replace(Regex("""(?<!\w)[*~]+(\S(?:.*?\S)?)[*~]+(?!\w)"""), "$1")
        .replace(Regex("""(?<!\w)_(\S(?:.*?\S)?)_(?!\w)"""), "$1")
        .replace(Regex("""[*~]{1,}"""), "")

    // ---------------------------------------------------------------- quotes

    private val QUOTE_LEAD = Regex("""^\s*(?:[↪↩➦⤷↳>│|]+|replying to\b|in reply to\b|reply to\b)""", RegexOption.IGNORE_CASE)
    private val INLINE_QUOTE = Regex("""^\s*(?:replying to|in reply to|reply to)\b[^:]{1,60}:\s*(.+)$""", RegexOption.IGNORE_CASE)

    /** Cuts quoted lines ("> earlier text", "Replying to Rahul: ...") so only what the sender just wrote is read. */
    private fun trimQuote(text: String): String {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size >= 2) {
            val own = lines.filterNot { QUOTE_LEAD.containsMatchIn(it) }
            if (own.isNotEmpty()) return own.joinToString(" ")
            return lines.map { it.trimStart('>', '│', '|', '↪', '↩', ' ') }.lastOrNull { it.isNotEmpty() } ?: text
        }
        val one = lines.firstOrNull() ?: return text
        INLINE_QUOTE.find(one)?.let { return it.groupValues[1].trim() }
        return if (one.startsWith(">")) one.trimStart('>', ' ') else one
    }

    private fun stripSenderPrefix(text: String, sender: String?): String {
        if (sender.isNullOrBlank()) return text
        val prefix = Regex("""^\s*${Regex.escape(sender.trim())}\s*:\s+""", RegexOption.IGNORE_CASE)
        return prefix.replaceFirst(text, "").ifBlank { text }
    }

    // ---------------------------------------------------------------- attachments

    private class Kind(val phrase: String, val words: Regex)

    private val ATTACHMENTS = listOf(
        Kind("a voice message", Regex("""(?:voice (?:message|note|msg)|audio message|ptt|voice)""", RegexOption.IGNORE_CASE)),
        Kind("a sticker", Regex("""stickers?""", RegexOption.IGNORE_CASE)),
        Kind("a GIF", Regex("""gif""", RegexOption.IGNORE_CASE)),
        Kind("a video", Regex("""(?:video(?: message)?|clip)""", RegexOption.IGNORE_CASE)),
        Kind("a document", Regex("""(?:document|file|attachment|pdf|spreadsheet)""", RegexOption.IGNORE_CASE)),
        Kind("a contact", Regex("""(?:contact(?: card)?|vcard)""", RegexOption.IGNORE_CASE)),
        Kind("a location", Regex("""(?:live )?location""", RegexOption.IGNORE_CASE)),
        Kind("an audio clip", Regex("""audio""", RegexOption.IGNORE_CASE)),
        Kind("a photo", Regex("""(?:photo|image|picture|pic|selfie)""", RegexOption.IGNORE_CASE)),
    )

    private val PHOTO_COUNT = Regex("""^(\d+) (?:photos|images|pictures|pics)$""", RegexOption.IGNORE_CASE)

    /** Leading emoji that some apps use for the kind of attachment, with the caption that follows. */
    private val ICON_KINDS = mapOf(
        0x1F4F7 to "a photo", 0x1F4F8 to "a photo", 0x1F5BC to "a photo",
        0x1F3A4 to "a voice message", 0x1F399 to "a voice message",
        0x1F3A5 to "a video", 0x1F4F9 to "a video", 0x1F39E to "a video",
        0x1F4CD to "a location",
        0x1F4C4 to "a document", 0x1F4CE to "a document",
        0x1F3B5 to "an audio clip", 0x1F3A7 to "an audio clip",
    )

    /** Returns the spoken kind and any caption when [text] is only an attachment stand-in plus a caption. */
    private fun attachment(text: String): Pair<String, String?>? {
        val t = text.trim()
        // "📷 Photo", "📷 look at this", "🎤 Voice message (0:12)"
        val first = t.codePointAt(0)
        ICON_KINDS[first]?.let { phrase ->
            val rest = t.substring(Character.charCount(first)).trim().trimStart('\uFE0F').trim()
            val core = stripDecor(rest)
            val named = ATTACHMENTS.firstOrNull { it.words.matches(core) }
            return if (core.isEmpty() || named != null) phrase to null else phrase to rest
        }
        // "[image]", "(Photo)", "Photo", "Voice message (0:12)", "2 photos"
        val core = stripDecor(t)
        PHOTO_COUNT.find(core)?.let { return "${it.groupValues[1]} photos" to null }
        ATTACHMENTS.firstOrNull { it.words.matches(core) }?.let { return it.phrase to null }
        // "Photo: look at this", "[image] look at this"
        val m = Regex("""(?s)^[\[(]?([A-Za-z ]{3,16}?)[\])]?\s*[:\-–—]\s*(.+)$""").find(t)
        if (m != null) {
            val kind = ATTACHMENTS.firstOrNull { it.words.matches(m.groupValues[1].trim()) }
            if (kind != null) return kind.phrase to m.groupValues[2]
        }
        val bracket = Regex("""(?s)^[\[(]([A-Za-z ]{3,16})[\])]\s+(.+)$""").find(t)
        if (bracket != null) {
            val kind = ATTACHMENTS.firstOrNull { it.words.matches(bracket.groupValues[1].trim()) }
            if (kind != null) return kind.phrase to bracket.groupValues[2]
        }
        return null
    }

    /** Removes brackets, durations like "(0:12)", emoji and edge punctuation so "[image]" and "Photo" compare equal. */
    private fun stripDecor(s: String): String = removeEmoji(s)
        .replace(Regex("""\(?\b\d{1,2}:\d{2}\b\)?"""), " ")
        .replace(Regex("""[\[\]()]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.', ':', '-', ' ')

    // ---------------------------------------------------------------- links

    private val URL = Regex(
        """(?:(?:https?://|www\.)[^\s<>"]+|\b[a-z0-9][a-z0-9-]*(?:\.[a-z0-9-]+)*\.(?:com|org|net|io|in|co|me|app|ly|be|gl|to|dev|edu|gov|uk|us|ai|tv|fm|gg|xyz|info)\b(?:/[^\s<>"]*)?)""",
        RegexOption.IGNORE_CASE,
    )

    private val SHORTENERS = setOf("bit.ly", "t.co", "goo.gl", "tinyurl.com", "lnkd.in", "wa.me", "ow.ly", "is.gd", "buff.ly", "rb.gy", "cutt.ly", "shorturl.at", "t.me", "fb.me", "amzn.to", "g.co")
    private val ALIASES = mapOf("youtu.be" to "youtube.com", "m.youtube.com" to "youtube.com", "music.youtube.com" to "youtube.com", "open.spotify.com" to "spotify.com")

    private fun replaceLinks(text: String): String {
        var first = true
        return URL.replace(text) { m ->
            val host = hostOf(m.value)
            val phrase = if (first && host != null) "a link to $host" else "a link"
            first = false
            // Keep the sentence punctuation that was glued to the end of the address.
            phrase + m.value.takeLastWhile { it in ".,!?;:" }
        }
    }

    private fun hostOf(url: String): String? {
        val host = url.trim().replace(Regex("""^[a-z]+://""", RegexOption.IGNORE_CASE), "")
            .substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            .lowercase(Locale.ROOT).removePrefix("www.").trimEnd('.', ',', '!', ')', ';')
        if (host.isEmpty() || !host.contains('.')) return null
        val name = ALIASES[host] ?: host
        return name.takeIf { it !in SHORTENERS }
    }

    // ---------------------------------------------------------------- phone numbers

    private val PHONE = Regex("""(?<![\w.])\(?\+?\d(?:[\s().-]{0,2}\d){6,17}(?![\w])""")
    private val DATE_LIKE = Regex("""\d{1,4}[-/.]\d{1,2}[-/.]\d{1,4}""")

    private fun replacePhoneNumbers(text: String): String = PHONE.replace(text) { m ->
        val raw = m.value
        val digits = raw.count { it.isDigit() }
        val separated = raw.any { !it.isDigit() && it != '+' }
        when {
            digits < 7 -> raw
            digits > 15 -> "a long number"
            DATE_LIKE.matches(raw.trim()) -> raw
            // A bare run of digits is a phone number only when it is long enough or says "+".
            !separated && digits < 10 && !raw.startsWith("+") -> raw
            else -> spellNumber(raw)
        }
    }

    /** "+91 98765 43210" becomes "plus 9 1, 9 8 7 6 5, 4 3 2 1 0": digits one by one, a pause between the groups. */
    fun spellNumber(raw: String): String {
        val plus = raw.trim().startsWith("+")
        val groups = raw.split(Regex("""[\s().-]+""")).map { g -> g.filter { it.isDigit() } }.filter { it.isNotEmpty() }
        val chunks = if (groups.size > 1) groups else chunk(groups.firstOrNull().orEmpty())
        val spoken = chunks.joinToString(", ") { it.toCharArray().joinToString(" ") }
        return if (plus) "plus $spoken" else spoken
    }

    private fun chunk(digits: String): List<String> {
        val out = ArrayList<String>()
        var rest = digits
        while (rest.length > 6) {
            out += rest.take(3)
            rest = rest.drop(3)
        }
        when (rest.length) {
            6 -> out += listOf(rest.take(3), rest.drop(3))
            5 -> out += listOf(rest.take(2), rest.drop(2))
            0 -> Unit
            else -> out += rest
        }
        return out
    }

    // ---------------------------------------------------------------- punctuation

    private val ASCII_EMOTICON = Regex("""(?<!\S)(?:[:;=8xX][-^']?[)(DPpOo/\\|*3]|<3|</3)(?!\S)""")
    private val REPEATED_PUNCTUATION = Regex("""[!?]{2,}""")
    private val LONG_ELLIPSIS = Regex("""\.{4,}""")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([,.!?;:])""")
    private val WHITESPACE = Regex("""\s+""")

    // ---------------------------------------------------------------- emoji

    /** Splits [text] into emoji clusters and everything else. A cluster is one emoji with its modifiers and joined parts. */
    private class Piece(val text: String, val emoji: Boolean)

    private fun pieces(text: String): List<Piece> {
        val out = ArrayList<Piece>()
        val plain = StringBuilder()
        var i = 0
        fun flush() {
            if (plain.isNotEmpty()) {
                out += Piece(plain.toString(), false)
                plain.setLength(0)
            }
        }
        while (i < text.length) {
            val start = i
            val cp = text.codePointAt(i)
            val end = emojiEnd(text, i, cp)
            if (end > start) {
                flush()
                out += Piece(text.substring(start, end), true)
                i = end
            } else {
                plain.appendCodePoint(cp)
                i += Character.charCount(cp)
            }
        }
        flush()
        return out
    }

    /** End index of the emoji cluster that starts at [i], or [i] when none does. */
    private fun emojiEnd(text: String, i: Int, cp: Int): Int {
        var j = i
        val keycap = (cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code) &&
            (text.getOrNull(i + 1) == '\u20E3' || (text.getOrNull(i + 1) == '\uFE0F' && text.getOrNull(i + 2) == '\u20E3'))
        if (keycap) return i + (if (text[i + 1] == '\uFE0F') 3 else 2)
        if (cp in REGIONAL_INDICATORS) {
            j += 2
            if (j < text.length && text.codePointAt(j) in REGIONAL_INDICATORS) j += 2
            return j
        }
        if (!isEmojiBase(cp)) return i
        j += Character.charCount(cp)
        while (j < text.length) {
            val next = text.codePointAt(j)
            when {
                next == 0xFE0F || next in 0x1F3FB..0x1F3FF || next in 0xE0020..0xE007F || next == 0x20E3 -> j += Character.charCount(next)
                next == 0x200D && j + 1 < text.length && isEmojiBase(text.codePointAt(j + 1)) -> {
                    j += 1
                    j += Character.charCount(text.codePointAt(j))
                }
                else -> break
            }
        }
        return j
    }

    private val REGIONAL_INDICATORS = 0x1F1E6..0x1F1FF

    private fun isEmojiBase(cp: Int): Boolean = when (cp) {
        in 0x1F300..0x1FAFF -> true
        in 0x2600..0x27BF -> true
        in 0x1F000..0x1F2FF -> true
        in 0x2B05..0x2B07, 0x2B1B, 0x2B1C, 0x2B50, 0x2B55 -> true
        in 0x231A..0x231B, in 0x23E9..0x23F3, in 0x23F8..0x23FA -> true
        0x203C, 0x2049, 0x2194, 0x2195, 0x21A9, 0x21AA, 0x24C2, 0x25AA, 0x25AB, 0x25B6, 0x25C0, 0x2934, 0x2935, 0x3030, 0x303D, 0x3297, 0x3299 -> true
        in 0x25FB..0x25FE -> true
        else -> false
    }

    /** A sender's or group's name as it should be said: emoji and decoration removed. */
    fun name(raw: String): String = WHITESPACE.replace(removeEmoji(raw), " ").trim().trim('-', '|', ':', ' ')

    private fun removeEmoji(text: String): String =
        if (text.none { it.code >= 0x2000 || it.isSurrogate() || it.isDigit() }) text else pieces(text).joinToString("") { if (it.emoji) " " else it.text }

    private val NAMES: Map<Int, String> = mapOf(
        0x1F44D to "a thumbs up", 0x1F44E to "a thumbs down", 0x2764 to "a heart", 0x1F495 to "hearts", 0x1F496 to "a heart", 0x1F497 to "a heart",
        0x1F499 to "a heart", 0x1F49A to "a heart", 0x1F49B to "a heart", 0x1F49C to "a heart", 0x1F5A4 to "a heart", 0x1F90D to "a heart",
        0x1F602 to "a laughing face", 0x1F923 to "a laughing face", 0x1F606 to "a laughing face", 0x1F604 to "a smiling face", 0x1F603 to "a smiling face",
        0x1F600 to "a smiling face", 0x1F601 to "a grinning face", 0x1F60A to "a smiling face", 0x1F642 to "a smiling face", 0x263A to "a smiling face",
        0x1F609 to "a wink", 0x1F60D to "heart eyes", 0x1F970 to "a loving face", 0x1F618 to "a kiss", 0x1F617 to "a kiss", 0x1F48B to "a kiss",
        0x1F62D to "a crying face", 0x1F622 to "a sad face", 0x1F61E to "a sad face", 0x1F614 to "a sad face", 0x1F625 to "a sad face",
        0x1F621 to "an angry face", 0x1F620 to "an angry face", 0x1F624 to "an angry face", 0x1F62E to "a surprised face", 0x1F632 to "a surprised face",
        0x1F631 to "a shocked face", 0x1F60E to "a cool face", 0x1F914 to "a thinking face", 0x1F644 to "an eye roll", 0x1F605 to "a nervous laugh",
        0x1F972 to "a happy tear", 0x1F974 to "a dizzy face", 0x1F634 to "a sleeping face", 0x1F912 to "a sick face", 0x1F637 to "a masked face",
        0x1F64F to "folded hands", 0x1F64C to "raised hands", 0x1F44F to "applause", 0x1F44C to "an okay sign", 0x270C to "a peace sign",
        0x1F44B to "a wave", 0x1F4AA to "a flexed arm", 0x1F91D to "a handshake", 0x1F44A to "a fist bump", 0x270A to "a fist", 0x1F91E to "crossed fingers",
        0x1F525 to "fire", 0x1F4AF to "a hundred", 0x2705 to "a check mark", 0x2714 to "a check mark", 0x274C to "a cross", 0x2728 to "sparkles",
        0x1F389 to "a party popper", 0x1F38A to "confetti", 0x1F382 to "a birthday cake", 0x1F381 to "a gift", 0x1F37B to "cheers", 0x1F942 to "cheers",
        0x1F355 to "a pizza", 0x2615 to "a coffee", 0x1F37A to "a beer", 0x1F697 to "a car", 0x1F3E0 to "a house", 0x2600 to "the sun", 0x1F31E to "the sun",
        0x1F319 to "the moon", 0x2B50 to "a star", 0x1F31F to "a star", 0x1F436 to "a dog", 0x1F431 to "a cat", 0x1F4A9 to "a poop", 0x1F648 to "a monkey",
        0x1F649 to "a monkey", 0x1F64A to "a monkey", 0x1F926 to "a facepalm", 0x1F937 to "a shrug", 0x1F60F to "a smirk", 0x1F61C to "a silly face",
        0x1F61D to "a silly face", 0x1F61B to "a silly face", 0x1F917 to "a hug", 0x1F4A4 to "a sleeping sign", 0x23F0 to "an alarm clock", 0x1F4DE to "a phone",
        0x1F4F1 to "a phone", 0x1F44C to "an okay sign",
    )

    /** For a message made only of emoji, the name of the first: "a thumbs up". Null when there is other text. */
    private fun emojiOnly(text: String): String? {
        val bare = ASCII_EMOTICON.replace(text, " ").trim()
        if (bare.isEmpty() && text.isNotBlank()) return if (text.contains("<3")) "a heart" else "a smiley face"
        val parts = pieces(bare)
        val emoji = parts.filter { it.emoji }
        if (emoji.isEmpty()) return null
        if (parts.any { !it.emoji && it.text.any { c -> c.isLetterOrDigit() } }) return null
        val base = emoji.first().text.codePointAt(0)
        return NAMES[base] ?: "an emoji"
    }
}
