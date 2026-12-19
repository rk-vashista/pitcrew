package dev.pitcrew.app.ui.about

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pitcrew.app.system.SystemIntents
import dev.pitcrew.models.ModelRepository
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private const val NOTICES_ASSET = "THIRD_PARTY_NOTICES.md"

@Composable
fun AboutRoute(onBack: () -> Unit, onOpenPrivacy: () -> Unit, onOpenLicences: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val versionName = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    AboutScreen(versionName, onBack, onOpenUrl = { SystemIntents.openUrl(context, it) }, onOpenPrivacy, onOpenLicences, modifier)
}

/** Lists the hosts models download from, taken from the catalogue so the page matches what the app contacts. */
@Composable
fun PrivacyRoute(models: ModelRepository, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val hosts by remember(models) {
        models.models.map { list ->
            list.flatMap { it.entry.files }.mapNotNull { Uri.parse(it.url).host }.distinct().sorted()
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    PrivacyScreen(hosts, onBack, modifier)
}

/** Reads the notices file that the build copies into the app's assets. */
@Composable
fun LicencesRoute(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val notices by produceState<List<NoticeBlock>?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) {
            try {
                parseNotices(context.assets.open(NOTICES_ASSET).bufferedReader().use { it.readText() })
            } catch (_: IOException) {
                null
            }
        }
    }
    LicencesScreen(notices, onBack, modifier)
}
