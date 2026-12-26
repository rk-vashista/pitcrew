package dev.pitcrew.app.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.components.IconBadge
import dev.pitcrew.app.ui.components.PitcrewCard
import dev.pitcrew.app.ui.components.SecondaryButton
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing

/** Who made Pitcrew, which version this is, and under which licence. */
@Composable
fun AboutScreen(
    versionName: String,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenLicences: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val githubUrl = stringResource(R.string.about_github_url)
    val gplUrl = stringResource(R.string.about_license_url)
    SubPage(stringResource(R.string.about_title), onBack, modifier) {
        item {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.M), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
                IconBadge(R.drawable.ic_directions_car, size = 72.dp)
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.about_version, versionName), style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(R.string.about_tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        item { SecondaryButton(stringResource(R.string.about_github), onClick = { onOpenUrl(githubUrl) }, modifier = Modifier.fillMaxWidth(), height = 52.dp, icon = R.drawable.ic_code) }
        item {
            PitcrewCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
                    Text(stringResource(R.string.about_license_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.about_license_body), style = MaterialTheme.typography.bodyMedium)
                    SecondaryButton(stringResource(R.string.about_license_full), onClick = { onOpenUrl(gplUrl) }, modifier = Modifier.fillMaxWidth(), height = 48.dp, icon = R.drawable.ic_open_in_new)
                }
            }
        }
        item { SecondaryButton(stringResource(R.string.settings_privacy_link), onClick = onOpenPrivacy, modifier = Modifier.fillMaxWidth(), height = 48.dp, icon = R.drawable.ic_lock) }
        item { SecondaryButton(stringResource(R.string.settings_licences_link), onClick = onOpenLicences, modifier = Modifier.fillMaxWidth(), height = 48.dp, icon = R.drawable.ic_description) }
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 860)
@Composable
private fun AboutPreview() {
    PitcrewTheme { AboutScreen("0.1.0-beta.3", {}, {}, {}, {}) }
}
