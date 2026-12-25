package com.mumble.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRailDefaults
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mumble.app.AppContainer
import com.mumble.app.R
import com.mumble.app.ui.components.Symbol
import com.mumble.app.ui.dictate.DictateScreen
import com.mumble.app.ui.history.HistoryScreen
import com.mumble.app.ui.settings.CloudScreen
import com.mumble.app.ui.settings.ModelsScreen
import com.mumble.app.ui.settings.SettingsScreen
import com.mumble.app.ui.settings.VocabularyScreen
import com.mumble.app.ui.stats.StatsScreen

private enum class Tab(val label: String, @DrawableRes val icon: Int) {
    DICTATE("dictate", R.drawable.ic_mic),
    HISTORY("history", R.drawable.ic_history),
    STATS("stats", R.drawable.ic_bar_chart),
    SETTINGS("settings", R.drawable.ic_settings);

    val route = name.lowercase()
}

private const val MODELS = "settings/models"
private const val VOCABULARY = "settings/vocabulary"
private const val CLOUD = "settings/cloud"

/** Bottom bar when folded, side rail when unfolded; NavigationSuiteScaffold picks. */
@Composable
fun MumbleRoot(container: AppContainer) {
    val navigation = rememberNavController()
    val route = navigation.currentBackStackEntryAsState().value?.destination?.route ?: Tab.DICTATE.route
    val colors = MaterialTheme.colorScheme
    val suite = NavigationSuiteScaffoldDefaults.navigationSuiteType(currentWindowAdaptiveInfo())
    val rail = suite == NavigationSuiteType.WideNavigationRailCollapsed || suite == NavigationSuiteType.NavigationRail
    val tint = ShortNavigationBarItemDefaults.colors(
        selectedIconColor = colors.primary,
        selectedTextColorTopIconPosition = colors.onSurface,
        selectedIndicatorColor = colors.primary.copy(alpha = 0.12f),
        unselectedIconColor = colors.onSurfaceVariant,
        unselectedTextColor = colors.onSurfaceVariant,
    )
    NavigationSuiteScaffold(
        navigationSuiteType = suite,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            shortNavigationBarContainerColor = colors.surface,
            wideNavigationRailColors = WideNavigationRailDefaults.colors(containerColor = colors.surface),
            navigationBarContainerColor = colors.surface,
            navigationRailContainerColor = colors.surface,
        ),
        navigationItemVerticalArrangement = Arrangement.Center,
        navigationItems = {
            Tab.entries.forEach { tab ->
                NavigationSuiteItem(
                    selected = route.substringBefore('/') == tab.route,
                    onClick = { navigation.openTab(tab) },
                    icon = { Symbol(tab.icon, null) },
                    label = { Text(tab.label) },
                    navigationSuiteType = suite,
                    colors = tint,
                )
            }
        },
    ) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Box(
                // A hairline where the page meets the navigation.
                Modifier.drawWithContent {
                    drawContent()
                    val width = 1.dp.toPx()
                    if (rail) {
                        drawRect(colors.outlineVariant, size = Size(width, size.height))
                    } else {
                        drawRect(colors.outlineVariant, Offset(0f, size.height - width), Size(size.width, width))
                    }
                },
            ) { Screens(container, navigation) }
        }
    }
}

@Composable
private fun Screens(container: AppContainer, navigation: NavHostController) {
    val motion = MaterialTheme.motionScheme
    fun isSubpage(route: String?) = route?.contains('/') == true
    NavHost(
        navController = navigation,
        startDestination = Tab.DICTATE.route,
        // Tabs fade through; settings pages slide in from the side they lead to.
        enterTransition = {
            if (isSubpage(targetState.destination.route)) {
                slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 } + fadeIn(motion.defaultEffectsSpec())
            } else {
                scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f) + fadeIn(motion.defaultEffectsSpec())
            }
        },
        exitTransition = { fadeOut(motion.fastEffectsSpec()) },
        popEnterTransition = { fadeIn(motion.defaultEffectsSpec()) },
        popExitTransition = {
            if (isSubpage(initialState.destination.route)) {
                slideOutHorizontally(motion.defaultSpatialSpec()) { it / 4 } + fadeOut(motion.fastEffectsSpec())
            } else {
                fadeOut(motion.fastEffectsSpec())
            }
        },
    ) {
        composable(Tab.DICTATE.route) { DictateScreen(container, onOpenModels = { navigation.navigate(MODELS) }) }
        composable(Tab.HISTORY.route) { HistoryScreen(container) }
        composable(Tab.STATS.route) { StatsScreen(container) }
        composable(Tab.SETTINGS.route) {
            SettingsScreen(
                container,
                onModels = { navigation.navigate(MODELS) },
                onVocabulary = { navigation.navigate(VOCABULARY) },
                onCloud = { navigation.navigate(CLOUD) },
            )
        }
        composable(MODELS) { ModelsScreen(container, navigation::popBackStack) }
        composable(VOCABULARY) { VocabularyScreen(container, navigation::popBackStack) }
        composable(CLOUD) { CloudScreen(container, navigation::popBackStack) }
    }
}

private fun NavHostController.openTab(tab: Tab) = navigate(tab.route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}
