package com.personal.fitcoach

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.personal.fitcoach.ui.coach.CoachScreen
import com.personal.fitcoach.ui.debug.DebugScreen
import com.personal.fitcoach.ui.detail.DetailScreen
import com.personal.fitcoach.ui.feed.FeedScreen
import com.personal.fitcoach.ui.progress.ProgressScreen
import com.personal.fitcoach.ui.settings.SettingsScreen
import com.personal.fitcoach.ui.theme.FitCoachTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FitCoachTheme {
                FitCoachNavHost()
            }
        }
    }
}

/**
 * Bottom tabs: Feed, Progress, Coach and Settings. The detail screen opens from a Feed card
 * or from a running record on the Progress tab.
 * The Stage 1 debug report stays reachable from the Feed top bar.
 */
@Composable
private fun FitCoachNavHost() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute == Routes.FEED ||
        currentRoute == Routes.PROGRESS ||
        currentRoute == Routes.COACH ||
        currentRoute == Routes.SETTINGS

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentRoute == Routes.FEED,
                        onClick = { navController.navigateToTab(Routes.FEED) },
                        icon = { Icon(Icons.Default.Home, contentDescription = null) },
                        label = { Text("Feed") }
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.PROGRESS,
                        onClick = { navController.navigateToTab(Routes.PROGRESS) },
                        icon = { Icon(Icons.Default.BarChart, contentDescription = null) },
                        label = { Text("Progress") }
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.COACH,
                        onClick = { navController.navigateToTab(Routes.COACH) },
                        icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                        label = { Text("Coach") }
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SETTINGS,
                        onClick = { navController.navigateToTab(Routes.SETTINGS) },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Settings") }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.FEED,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Routes.FEED) {
                FeedScreen(
                    onOpenDetail = { id -> navController.navigate(Routes.detail(id)) },
                    onOpenDebug = { navController.navigate(Routes.DEBUG) }
                )
            }
            composable(
                route = Routes.DETAIL,
                arguments = listOf(navArgument(Routes.ARG_ID) { type = NavType.LongType })
            ) {
                DetailScreen(
                    onBack = { navController.popBackStack() },
                    onAnalyseRun = { navController.navigateToTab(Routes.COACH) }
                )
            }
            composable(Routes.PROGRESS) {
                ProgressScreen(onOpenDetail = { id -> navController.navigate(Routes.detail(id)) })
            }
            composable(Routes.COACH) {
                CoachScreen(onOpenSettings = { navController.navigateToTab(Routes.SETTINGS) })
            }
            composable(Routes.SETTINGS) {
                SettingsScreen()
            }
            composable(Routes.DEBUG) { DebugScreen() }
        }
    }
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

object Routes {
    const val FEED = "feed"
    const val DETAIL = "detail/{id}"
    const val ARG_ID = "id"
    const val PROGRESS = "progress"
    const val COACH = "coach"
    const val SETTINGS = "settings"
    const val DEBUG = "debug"

    fun detail(id: Long): String = "detail/$id"
}
