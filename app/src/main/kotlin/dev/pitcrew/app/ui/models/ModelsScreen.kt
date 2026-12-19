package dev.pitcrew.app.ui.models

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.data.SampleDevice
import dev.pitcrew.app.data.SampleModelStates
import dev.pitcrew.app.ui.components.ScreenHeader
import dev.pitcrew.app.ui.theme.PitcrewTheme

private enum class ModelsTab(val titleRes: Int) {
    Models(R.string.tab_models),
    Add(R.string.tab_add),
}

/**
 * The crew: a header over a Models tab and an Add tab. Models are grouped by crew member, with
 * whoever is on duty named at the top of each group. Stateless apart from the selected tab.
 */
@Composable
fun ModelsScreen(state: ModelsUiState, actions: ModelActions, modifier: Modifier = Modifier) {
    var selectedTab by rememberSaveable { mutableIntStateOf(ModelsTab.Models.ordinal) }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(
            title = stringResource(R.string.crew_title),
            subtitle = stringResource(R.string.crew_subtitle),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        PrimaryTabRow(selectedTabIndex = selectedTab, containerColor = MaterialTheme.colorScheme.background) {
            ModelsTab.entries.forEach { tab ->
                Tab(
                    selected = selectedTab == tab.ordinal,
                    onClick = { selectedTab = tab.ordinal },
                    text = { Text(stringResource(tab.titleRes)) },
                )
            }
        }
        when (ModelsTab.entries[selectedTab]) {
            ModelsTab.Models -> if (state.isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                ModelsList(state, actions, Modifier.fillMaxSize())
            }
            ModelsTab.Add -> AddTab(Modifier.fillMaxSize())
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0B0D, heightDp = 1400)
@Composable
private fun ModelsScreenPreview() {
    PitcrewTheme {
        ModelsScreen(
            state = buildModelsUiState(SampleModelStates, SampleDevice),
            actions = ModelActions.None,
        )
    }
}
