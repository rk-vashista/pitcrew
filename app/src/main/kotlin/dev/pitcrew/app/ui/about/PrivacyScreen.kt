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
import androidx.compose.ui.tooling.preview.Preview
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.components.FactRow
import dev.pitcrew.app.ui.components.PitcrewCard
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing

/**
 * The privacy promise, in plain words. [downloadHosts] are the servers the model catalogue downloads
 * from, read from the catalogue itself so this page cannot drift from what the app really contacts.
 */
@Composable
fun PrivacyScreen(downloadHosts: List<String>, onBack: () -> Unit, modifier: Modifier = Modifier) {
    SubPage(stringResource(R.string.privacy_title), onBack, modifier) {
        item {
            Text(
                stringResource(R.string.privacy_lead),
                modifier = Modifier.padding(vertical = Spacing.S),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        item {
            PitcrewCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.M)) {
                    FactRow(R.drawable.ic_shield, stringResource(R.string.privacy_local_title), stringResource(R.string.privacy_local_body))
                    FactRow(R.drawable.ic_mic, stringResource(R.string.privacy_mic_title), stringResource(R.string.privacy_mic_body))
                    FactRow(R.drawable.ic_chat, stringResource(R.string.privacy_messages_title), stringResource(R.string.privacy_messages_body))
                    FactRow(R.drawable.ic_lock, stringResource(R.string.privacy_no_analytics_title), stringResource(R.string.privacy_no_analytics_body))
                    FactRow(R.drawable.ic_memory, stringResource(R.string.privacy_stored_title), stringResource(R.string.privacy_stored_body))
                }
            }
        }
        item {
            PitcrewCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
                    Text(stringResource(R.string.privacy_network_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.privacy_network_body), style = MaterialTheme.typography.bodyMedium)
                    if (downloadHosts.isNotEmpty()) {
                        Text(
                            stringResource(R.string.privacy_network_hosts, downloadHosts.joinToString(", ")),
                            style = PitcrewTheme.mono,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 1000)
@Composable
private fun PrivacyPreview() {
    PitcrewTheme { PrivacyScreen(listOf("github.com", "huggingface.co"), onBack = {}) }
}
