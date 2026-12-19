package dev.pitcrew.app.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing

/** Licence, languages, memory and size of a model. The licence links to its text when the manifest has one. */
@Composable
internal fun ModelDetailsView(item: ModelItem, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(top = Spacing.S), verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
        val details = item.details
        DetailLine(stringResource(R.string.detail_license)) {
            val url = details.licenseUrl
            if (url == null) {
                Text(details.license, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    text = buildAnnotatedString {
                        withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)),
                            ),
                        ) { append(details.license) }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        DetailLine(stringResource(R.string.detail_languages)) {
            val languages = details.languages
            val text = when {
                languages.names.isEmpty() -> stringResource(R.string.languages_any)
                languages.more > 0 -> stringResource(R.string.languages_more, languages.names.joinToString(", "), languages.more)
                else -> languages.names.joinToString(", ")
            }
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
        DetailLine(stringResource(R.string.detail_memory)) { Text(details.ramNeed, style = PitcrewTheme.mono) }
        DetailLine(stringResource(R.string.detail_size)) { Text(item.size, style = PitcrewTheme.mono) }
        DetailLine(stringResource(R.string.detail_format)) { Text(item.quantization, style = PitcrewTheme.mono) }
    }
}

@Composable
private fun DetailLine(label: String, value: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
        Text(
            text = label,
            modifier = Modifier.padding(end = 0.dp).weight(0.32f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(0.68f)) { value() }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ModelDetailsPreview() {
    PitcrewTheme {
        ModelCard(Modifier.padding(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(PreviewItems.installedDefault.name, style = MaterialTheme.typography.titleMedium)
                ModelDetailsView(PreviewItems.installedDefault)
            }
        }
    }
}
