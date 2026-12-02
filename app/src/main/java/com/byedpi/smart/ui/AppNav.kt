package com.byedpi.smart.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.byedpi.smart.R
import com.byedpi.smart.ui.screens.HomeScreen
import com.byedpi.smart.ui.screens.MediaDiagnosticsScreen
import com.byedpi.smart.ui.screens.ProfilesScreen
import com.byedpi.smart.ui.screens.ResultsScreen
import com.byedpi.smart.ui.screens.SettingsScreen
import com.byedpi.smart.ui.screens.StatsScreen

private data class NavItem(
    val route: String,
    val labelRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

@Composable
fun AppNav(
    viewModel: AppViewModel,
    onConnectRequested: () -> Unit,
) {
    val navController = rememberNavController()
    val items = listOf(
        NavItem("home", R.string.nav_home, Icons.Outlined.Home),
        NavItem("stats", R.string.nav_stats, Icons.Outlined.DateRange),
        NavItem("results", R.string.nav_results, Icons.Outlined.List),
        NavItem("profiles", R.string.nav_profiles, Icons.Outlined.Person),
        NavItem("settings", R.string.nav_settings, Icons.Outlined.Settings),
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route
                items.forEach { item ->
                    NavigationBarItem(
                        selected = currentRoute == item.route,
                        onClick = {
                            if (currentRoute != item.route) {
                                navController.navigate(item.route) {
                                    popUpTo("home") { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                        label = { Text(stringResource(item.labelRes)) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = Modifier.padding(padding),
        ) {
            composable("home") {
                HomeScreen(viewModel = viewModel, onConnectRequested = onConnectRequested,
                    onDiagnostics = { navController.navigate("mediaDiagnostics") })
            }
            composable("mediaDiagnostics") { MediaDiagnosticsScreen(viewModel) }
            composable("stats") {
                StatsScreen(viewModel = viewModel)
            }
            composable("results") {
                ResultsScreen(viewModel = viewModel)
            }
            composable("profiles") {
                ProfilesScreen(viewModel = viewModel)
            }
            composable("settings") {
                SettingsScreen(viewModel = viewModel)
            }
        }
    }
}
