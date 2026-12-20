package com.crashreplay.app.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.crashreplay.app.R
import com.crashreplay.app.ui.about.AboutScreen
import com.crashreplay.app.ui.incidents.IncidentsScreen
import com.crashreplay.app.ui.theme.LegendStripe
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.crashreplay.feature.live.LiveScreen
import com.crashreplay.feature.evidence.EvidenceScreen
import com.crashreplay.feature.replay.ReplayScreen
import com.crashreplay.feature.replay.learn.LearnScreen
import com.crashreplay.feature.replay.match.MatchScreen
import com.crashreplay.feature.replay.learn.RideReviewScreen
import com.crashreplay.feature.report.ReportScreen
import com.crashreplay.feature.statement.StatementScreen

/**
 * Top-level destinations shown in the bottom bar.
 *
 * Live and Incidents are placeholders in Phase 0; they move to :feature:live and
 * :feature:replay in later phases. About is real from day one because the
 * "no INTERNET permission" proof point is a demo requirement (DESIGN.md).
 */
enum class TopLevelDestination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
) {
    LIVE("live", R.string.nav_live, Icons.Filled.FiberManualRecord),
    INCIDENTS("incidents", R.string.nav_incidents, Icons.Filled.Report),

    /** Ride review for learners and driving schools: the everyday use of the recorder. */
    LEARN("learn", R.string.nav_learn, Icons.Filled.School),
    ABOUT("about", R.string.nav_about, Icons.Filled.PrivacyTip),
}

@Composable
fun CrashReplayRoot(
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        // The racing stripe sits just under the status bar on every screen.
        topBar = { LegendStripe(Modifier.windowInsetsPadding(WindowInsets.statusBars)) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy
                        ?.any { it.route == destination.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navController.navigateToTopLevel(destination) },
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(stringResource(destination.labelRes)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                            indicatorColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelDestination.LIVE.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(TopLevelDestination.LIVE.route) {
                LiveScreen(onOpenIncident = { id -> navController.navigate("replay/$id") })
            }
            composable(TopLevelDestination.INCIDENTS.route) {
                IncidentsScreen(
                    onOpenIncident = { id -> navController.navigate("replay/$id") },
                )
            }
            composable(
                route = "replay/{incidentId}",
                arguments = listOf(navArgument("incidentId") { type = NavType.StringType }),
            ) {
                ReplayScreen(
                    onAddEvidence = { id -> navController.navigate("evidence/$id") },
                    onAddStatement = { id -> navController.navigate("statement/$id") },
                    onOpenReport = { id -> navController.navigate("report/$id") },
                    onOpenMatch = { id -> navController.navigate("match/$id") },
                )
            }
            composable(
                route = "evidence/{incidentId}",
                arguments = listOf(navArgument("incidentId") { type = NavType.StringType }),
            ) {
                EvidenceScreen()
            }
            composable(
                route = "statement/{incidentId}",
                arguments = listOf(navArgument("incidentId") { type = NavType.StringType }),
            ) {
                StatementScreen()
            }
            composable(
                route = "report/{incidentId}",
                arguments = listOf(navArgument("incidentId") { type = NavType.StringType }),
            ) {
                ReportScreen()
            }
            composable(
                route = "match/{incidentId}",
                arguments = listOf(navArgument("incidentId") { type = NavType.StringType }),
            ) {
                MatchScreen()
            }
            composable(TopLevelDestination.LEARN.route) {
                LearnScreen(onOpenRide = { id -> navController.navigate("ride/$id") })
            }
            composable(
                route = "ride/{incidentId}",
                arguments = listOf(navArgument("incidentId") { type = NavType.StringType }),
            ) {
                RideReviewScreen(onOpenReplay = { id -> navController.navigate("replay/$id") })
            }
            composable(TopLevelDestination.ABOUT.route) { AboutScreen() }
        }
    }
}

private fun NavHostController.navigateToTopLevel(destination: TopLevelDestination) {
    navigate(destination.route) {
        // Single-top tabs that keep their own state, standard bottom-nav behaviour.
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
