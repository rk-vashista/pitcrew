package dev.pitcrew.app.ui.format

import java.util.Locale

private const val SHOWN_LANGUAGES = 3

/**
 * The languages a model supports, as names ready to join. An empty [names] means the model works in any
 * language, such as a voice detector. [more] counts the languages left out after the first three.
 */
data class LanguageSummary(val names: List<String>, val more: Int)

fun summarizeLanguages(tags: List<String>): LanguageSummary {
    val names = tags.map { Locale.forLanguageTag(it).getDisplayName(Locale.ENGLISH).ifEmpty { it } }.distinct()
    return LanguageSummary(names.take(SHOWN_LANGUAGES), (names.size - SHOWN_LANGUAGES).coerceAtLeast(0))
}
