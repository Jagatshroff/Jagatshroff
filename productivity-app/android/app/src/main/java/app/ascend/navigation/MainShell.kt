package app.ascend.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.ascend.feature.attention.AttentionScreen
import app.ascend.feature.challenges.ChallengesScreen
import app.ascend.feature.cycle.CycleScreen
import app.ascend.feature.discipline.DisciplineScreen
import app.ascend.feature.goals.GoalsScreen
import app.ascend.feature.habits.HabitsScreen
import app.ascend.feature.leaderboard.LeaderboardScreen
import app.ascend.feature.more.MoreScreen
import app.ascend.feature.plan.PlanScreen
import app.ascend.feature.reports.ReportsScreen
import app.ascend.feature.routines.RoutinesScreen
import app.ascend.feature.premium.PremiumScreen
import app.ascend.feature.premium.RedeemCodeScreen
import app.ascend.feature.settings.SettingsScreen
import app.ascend.feature.tasks.TasksScreen
import app.ascend.feature.today.TodayScreen
import app.ascend.focus.ui.FocusScreen

enum class TopLevel(val route: String, val label: String, val icon: ImageVector) {
    Today("today", "Today", Icons.Outlined.WbSunny),
    Tasks("tasks", "Tasks", Icons.Outlined.CheckCircle),
    Habits("habits", "Habits", Icons.Outlined.Repeat),
    Focus("focus", "Focus", Icons.Outlined.Timer),
    More("more", "More", Icons.Outlined.Menu),
}

object Routes {
    const val ROUTINES = "routines"
    const val GOALS = "goals"
    const val CYCLE = "cycle"
    const val ATTENTION = "attention"
    const val DISCIPLINE = "discipline"
    const val CHALLENGES = "challenges"
    const val LEADERBOARD = "leaderboard"
    const val REPORTS = "reports"
    const val SETTINGS = "settings"
    const val PLAN = "plan"
    const val PREMIUM = "premium"
    const val REDEEM = "premium/redeem"
    const val FOCUS_FOR_TASK = "focus?task={task}&title={title}"
}

/** The signed-in app: a bottom bar on phones, a navigation rail on tablets and unfolded foldables. */
@Composable
fun MainShell(
    displayName: String?,
    requestedRoute: String?,
    onRouteHandled: () -> Unit,
    onSignedOut: () -> Unit,
    onPlanChanged: () -> Unit,
) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route?.substringBefore('?')

    LaunchedEffect(requestedRoute) {
        if (requestedRoute != null) {
            nav.navigateTop(requestedRoute)
            onRouteHandled()
        }
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            TopLevel.entries.forEach { dest ->
                item(
                    selected = current == dest.route,
                    onClick = { nav.navigateTop(dest.route) },
                    icon = { Icon(dest.icon, contentDescription = null) },
                    label = { Text(dest.label) },
                )
            }
        },
    ) {
        NavHost(nav, startDestination = TopLevel.Today.route) {
            composable(TopLevel.Today.route) {
                TodayScreen(
                    displayName = displayName,
                    onOpen = { route -> nav.navigate(route) },
                    onStartFocus = { id, title -> nav.navigate(focusRoute(id, title)) },
                )
            }
            composable(TopLevel.Tasks.route) {
                TasksScreen(onStartFocus = { id, title -> nav.navigate(focusRoute(id, title)) })
            }
            composable(TopLevel.Habits.route) { HabitsScreen() }
            composable(
                Routes.FOCUS_FOR_TASK,
                arguments = listOf(
                    navArgument("task") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("title") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { backStack ->
                FocusScreen(
                    taskInstanceId = backStack.arguments?.getString("task"),
                    taskTitle = backStack.arguments?.getString("title"),
                )
            }
            composable(TopLevel.More.route) { MoreScreen(onOpen = { nav.navigate(it) }) }
            composable(Routes.ROUTINES) { RoutinesScreen(onBack = nav::popBackStack) }
            composable(Routes.GOALS) { GoalsScreen(onBack = nav::popBackStack) }
            composable(Routes.CYCLE) { CycleScreen(onBack = nav::popBackStack) }
            composable(Routes.ATTENTION) { AttentionScreen(onBack = nav::popBackStack, onStartFocus = { nav.navigateTop(TopLevel.Focus.route) }) }
            composable(Routes.DISCIPLINE) { DisciplineScreen(onBack = nav::popBackStack) }
            composable(Routes.CHALLENGES) { ChallengesScreen(onBack = nav::popBackStack) }
            composable(Routes.LEADERBOARD) { LeaderboardScreen(onBack = nav::popBackStack) }
            composable(Routes.REPORTS) { ReportsScreen(onBack = nav::popBackStack) }
            composable(Routes.SETTINGS) { SettingsScreen(onBack = nav::popBackStack, onSignedOut = onSignedOut, onOpenPremium = { nav.navigate(Routes.PREMIUM) }) }
            composable(Routes.PREMIUM) { PremiumScreen(onBack = nav::popBackStack, onRedeem = { nav.navigate(Routes.REDEEM) }) }
            composable(Routes.REDEEM) { RedeemCodeScreen(onBack = nav::popBackStack, onDone = { nav.popBackStack() }) }
            composable(Routes.PLAN) {
                PlanScreen(firstPlan = false, onApproved = { onPlanChanged(); nav.popBackStack() }, onBack = { nav.popBackStack() })
            }
        }
    }
}

private fun focusRoute(taskId: String, title: String) =
    "focus?task=${android.net.Uri.encode(taskId)}&title=${android.net.Uri.encode(title)}"

private fun NavHostController.navigateTop(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
