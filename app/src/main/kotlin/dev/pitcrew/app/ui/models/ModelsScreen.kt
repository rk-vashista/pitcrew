package dev.pitcrew.app.ui.models

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.pitcrew.app.R
import dev.pitcrew.app.data.SampleDevice
import dev.pitcrew.app.data.SampleModelStates
import dev.pitcrew.app.ui.theme.PitcrewTheme

private enum class ModelsTab(val titleRes: Int) {
    Models(R.string.tab_models),
    Add(R.string.tab_add),
}

/** The model manager: a "Crew" top bar over a Models tab and an Add tab. Stateless apart from the selected tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(state: ModelsUiState, actions: ModelActions, modifier: Modifier = Modifier) {
    var selectedTab by rememberSaveable { mutableIntStateOf(ModelsTab.Models.ordinal) }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.crew_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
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
