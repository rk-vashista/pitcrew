package dev.pitcrew.app.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.pitcrew.app.R
import dev.pitcrew.app.di.AppContainer
import dev.pitcrew.app.ui.about.AboutRoute
import dev.pitcrew.app.ui.about.LicencesRoute
import dev.pitcrew.app.ui.about.PrivacyRoute
import dev.pitcrew.app.ui.benchmark.BenchmarkRoute
import dev.pitcrew.app.ui.benchmark.BenchmarkViewModel
import dev.pitcrew.app.ui.drive.DriveRoute
import dev.pitcrew.app.ui.drive.DriveViewModel
import dev.pitcrew.app.ui.models.ModelsRoute
import dev.pitcrew.app.ui.models.ModelsViewModel
import dev.pitcrew.app.ui.settings.SettingsRoute
import dev.pitcrew.app.ui.settings.SettingsViewModel
import dev.pitcrew.app.ui.theme.PitcrewTheme

/** The four top-level screens, in bottom-bar order. */
enum class Destination(
    val route: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    Drive("drive", R.string.nav_drive, R.drawable.ic_directions_car),
    Crew("crew", R.string.nav_crew, R.drawable.ic_group),
    Benchmark("benchmark", R.string.nav_benchmark, R.drawable.ic_speed),
    Settings("settings", R.string.nav_settings, R.drawable.ic_settings),
}

/** Pages reached from Settings. They hide the bottom bar and return with back. */
private object SettingsPages {
    const val About = "settings/about"
    const val Privacy = "settings/privacy"
    const val Licences = "settings/licences"
}

/** Switches to a top-level screen, keeping each one's state and never stacking copies. */
fun NavHostController.navigateTopLevel(destination: Destination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** The app's navigation graph with its bottom bar. Drive is the start screen. */
@Composable
fun PitcrewNavHost(container: AppContainer, modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    // Onboarding's "Customize" asks to start on Crew; it is read once, when this graph is first composed.
    val start = remember {
        (if (container.startOnCrew) Destination.Crew else Destination.Drive).also { container.startOnCrew = false }
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val showBottomBar = Destination.entries.any { top -> currentDestination?.hierarchy?.any { it.route == top.route } == true }

    Scaffold(
        modifier = modifier,
        // Each screen handles the status bar itself; the bottom bar handles the navigation bar.
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBottomBar) {
                PitcrewBottomBar(
                    selected = Destination.entries.firstOrNull { top -> currentDestination?.hierarchy?.any { it.route == top.route } == true },
                    onSelect = navController::navigateTopLevel,
                )
            }
        },
    ) { innerPadding ->
        val bottomPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding())
        val motion = PitcrewTheme.motion
        NavHost(
            navController = navController,
            startDestination = start.route,
            modifier = Modifier.padding(bottomPadding).consumeWindowInsets(bottomPadding),
            enterTransition = { fadeIn(motion.micro()) },
            exitTransition = { fadeOut(motion.micro()) },
        ) {
            composable(Destination.Drive.route) {
                val viewModel: DriveViewModel = viewModel(factory = DriveViewModel.factory(container))
                DriveRoute(viewModel, onOpenCrew = { navController.navigateTopLevel(Destination.Crew) })
            }
            composable(Destination.Crew.route) {
                val viewModel: ModelsViewModel = viewModel(factory = ModelsViewModel.factory(container.modelRepository))
                ModelsRoute(viewModel)
            }
            composable(Destination.Benchmark.route) {
                val viewModel: BenchmarkViewModel = viewModel(factory = BenchmarkViewModel.factory(container))
                BenchmarkRoute(viewModel, onOpenCrew = { navController.navigateTopLevel(Destination.Crew) })
            }
            composable(Destination.Settings.route) {
                val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(container))
                SettingsRoute(
                    viewModel,
                    onOpenCrew = { navController.navigateTopLevel(Destination.Crew) },
                    onOpenAbout = { navController.navigate(SettingsPages.About) },
                    onOpenPrivacy = { navController.navigate(SettingsPages.Privacy) },
                    onOpenLicences = { navController.navigate(SettingsPages.Licences) },
                )
            }
            composable(SettingsPages.About) {
                AboutRoute(
                    onBack = navController::popBackStack,
                    onOpenPrivacy = { navController.navigate(SettingsPages.Privacy) },
                    onOpenLicences = { navController.navigate(SettingsPages.Licences) },
                )
            }
            composable(SettingsPages.Privacy) { PrivacyRoute(container.modelRepository, onBack = navController::popBackStack) }
            composable(SettingsPages.Licences) { LicencesRoute(onBack = navController::popBackStack) }
        }
    }
}

@Preview(showBackground = true, widthDp = 411)
@Composable
private fun BottomBarPreview() {
    PitcrewTheme { PitcrewBottomBar(selected = Destination.Drive, onSelect = {}) }
}

@Composable
private fun PitcrewBottomBar(selected: Destination?, onSelect: (Destination) -> Unit) {
    NavigationBar {
        Destination.entries.forEach { destination ->
            val label = stringResource(destination.label)
            NavigationBarItem(
                selected = destination == selected,
                onClick = { onSelect(destination) },
                icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                label = { Text(label) },
            )
        }
    }
}
