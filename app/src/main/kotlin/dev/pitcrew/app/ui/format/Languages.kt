package dev.pitcrew.app.ui.format

import java.util.Locale

private const val SHOWN_LANGUAGES = 3

/**
 * Names the languages a model supports, for example "English" or "English, German, French and 4 more".
 * A model with no listed language works in any, such as a voice detector.
 */
fun formatLanguages(tags: List<String>): String {
    if (tags.isEmpty()) return "Any language"
    val names = tags.map { Locale.forLanguageTag(it).getDisplayName(Locale.ENGLISH).ifEmpty { it } }.distinct()
    val shown = names.take(SHOWN_LANGUAGES).joinToString(", ")
    return if (names.size > SHOWN_LANGUAGES) "$shown and ${names.size - SHOWN_LANGUAGES} more" else shown
}
