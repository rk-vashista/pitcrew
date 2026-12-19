package dev.pitcrew.app.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.components.PitcrewCard
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing

/**
 * The GPL-3.0 notice, the credits the notices file does not cover, and THIRD_PARTY_NOTICES.md itself.
 * [notices] is null when the file could not be read.
 */
@Composable
fun LicencesScreen(notices: List<NoticeBlock>?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    SubPage(stringResource(R.string.licences_title), onBack, modifier) {
        item { Text(stringResource(R.string.licences_lead), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item {
            PitcrewCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                    Text(stringResource(R.string.about_license_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.about_license_body), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item { SectionTitle(stringResource(R.string.licences_credits_title)) }
        item { Credit(stringResource(R.string.licences_credit_clip_title), stringResource(R.string.licences_credit_clip_body)) }
        item { Credit(stringResource(R.string.licences_credit_icons_title), stringResource(R.string.licences_credit_icons_body)) }
        item { SectionTitle(stringResource(R.string.licences_notices_title)) }
        if (notices == null) {
            item { Text(stringResource(R.string.licences_notices_missing), color = MaterialTheme.colorScheme.error) }
        } else {
            // The file opens with its own title and licence line, which the page already shows.
            val shown = notices.dropWhile { it is NoticeBlock.Heading && it.level == 1 }
            shown.forEach { block ->
                item {
                    when (block) {
                        is NoticeBlock.Heading -> Text(
                            block.text,
                            modifier = Modifier.padding(top = Spacing.S).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        is NoticeBlock.Paragraph -> Text(block.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        is NoticeBlock.Entry -> EntryCard(block)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, modifier = Modifier.padding(top = Spacing.S).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun Credit(title: String, body: String) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EntryCard(entry: NoticeBlock.Entry) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            entry.fields.forEach { (label, value) ->
                Column {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 1400)
@Composable
private fun LicencesPreview() {
    PitcrewTheme {
        LicencesScreen(
            parseNotices(
                """
                # Third-party notices

                This file lists the components.

                ## Libraries

                | Component | Version | Licence |
                |---|---|---|
                | OkHttp | 5.5.1 | Apache-2.0 |
                | Kotlin | 2.5.0 | Apache-2.0 |
                """.trimIndent(),
            ),
            onBack = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 700)
@Composable
private fun LicencesMissingPreview() {
    PitcrewTheme { LicencesScreen(notices = null, onBack = {}) }
}
