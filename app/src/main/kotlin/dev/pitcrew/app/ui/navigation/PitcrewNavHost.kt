package dev.pitcrew.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.ui.models.ModelsRoute
import dev.pitcrew.app.ui.models.ModelsViewModel

/** Top-level screens. Add an entry here, and a `composable` below, for each new screen. */
enum class Destination(val route: String) {
    Models("models"),
}

/** The app's navigation graph, starting on the Models screen. */
@Composable
fun PitcrewNavHost(container: AppContainer, modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Destination.Models.route,
        modifier = modifier,
    ) {
        composable(Destination.Models.route) {
            val viewModel: ModelsViewModel = viewModel(factory = ModelsViewModel.factory(container.modelRepository))
            ModelsRoute(viewModel)
        }
    }
}
