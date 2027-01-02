package com.clawchat.android.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.DefaultNavTransitions
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.clawchat.android.R
import com.clawchat.android.core.data.WorkspaceMode
import com.clawchat.android.core.data.model.ReviewSubjectType
import com.clawchat.android.core.data.repository.SearchType
import com.clawchat.android.core.notification.PushStatus
import com.clawchat.android.core.ui.ClawMenu
import com.clawchat.android.core.ui.ClawMotion
import com.clawchat.android.core.ui.ClawPushDrawer
import com.clawchat.android.core.ui.ClawTab
import com.clawchat.android.core.ui.ClawTabBar
import com.clawchat.android.core.ui.LocalClawMenu
import com.clawchat.android.core.ui.LocalFloatingBarSpace
import com.clawchat.android.core.ui.LocalPrimaryActionHost
import com.clawchat.android.core.ui.PrimaryAction
import com.clawchat.android.core.ui.PrimaryActionHost
import com.clawchat.android.core.ui.TaskCreateSheet
import com.clawchat.android.core.ui.icons.ClawIcons
import com.clawchat.android.feature.chat.ChatScreen
import com.clawchat.android.feature.devices.DevicesScreen
import com.clawchat.android.feature.home.HomeIcons
import com.clawchat.android.feature.home.HomePlace
import com.clawchat.android.feature.home.HomeScreen
import com.clawchat.android.feature.home.HomeViewModel
import com.clawchat.android.feature.inbox.InboxScreen
import com.clawchat.android.feature.onboarding.OnboardingScreen
import com.clawchat.android.feature.planner.PlannerPage
import com.clawchat.android.feature.planner.PlannerScreen
import com.clawchat.android.feature.progress.ProgressScreen
import com.clawchat.android.feature.review.ReviewInboxScreen
import com.clawchat.android.feature.runs.AgentRunsScreen
import com.clawchat.android.feature.runs.SessionsScreen
import com.clawchat.android.feature.search.SearchScreen
import com.clawchat.android.feature.settings.SettingsScreen
import com.clawchat.android.feature.tasks.ProjectPlanScreen
import com.clawchat.android.feature.tasks.TasksScreen
import kotlinx.coroutines.launch
import com.clawchat.android.feature.home.R as HomeR

/**
 * Today is the start destination of a configured workspace and every other
 * screen is pushed on top of it. The floating tab bar holds the places used
 * most; the drawer behind the menu button lists them all.
 */
@Composable
fun ClawChatNavGraph(
    isLoggedIn: Boolean,
    onboardingSkipped: Boolean = false,
    workspaceMode: WorkspaceMode = when {
        isLoggedIn -> WorkspaceMode.SERVER
        onboardingSkipped -> WorkspaceMode.LOCAL
        else -> WorkspaceMode.UNCONFIGURED
    },
    /** Destination a tapped notification asked for, or null. */
    deepLinkRoute: String? = null,
    onDeepLinkHandled: () -> Unit = {},
    pushStatus: PushStatus = PushStatus.NOT_CONFIGURED,
) {
    val navController = rememberNavController()
    val startDestination = NavigationCapabilities.startRoute(workspaceMode)
    val primaryActions = remember { PrimaryActionHost() }
    var plannerPage by rememberSaveable { mutableStateOf(PlannerPage.TODAY) }

    val openConnectionSetup = {
        navController.navigate(NavRoute.Onboarding.route) { launchSingleTop = true }
    }

    // Onboarding owns the screen until there is a session, so a reminder that
    // arrives before then is dropped rather than queued behind the setup flow.
    LaunchedEffect(deepLinkRoute, workspaceMode) {
        val route = deepLinkRoute ?: return@LaunchedEffect
        if (!NavigationCapabilities.canOpen(workspaceMode, route)) {
            onDeepLinkHandled()
            return@LaunchedEffect
        }
        when (route.substringBefore('?')) {
            NavRoute.Today.route -> plannerPage = PlannerPage.TODAY
            NavRoute.Calendar.route -> plannerPage = PlannerPage.MONTH
            else -> Unit
        }
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id)
            launchSingleTop = true
        }
        onDeepLinkHandled()
    }

    val pullDownBack = rememberPullDownBack()
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // Owned here, not by the drawer, so the menu button can say that something waits.
    val homeViewModel: HomeViewModel = hiltViewModel()
    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(workspaceMode) { homeViewModel.refresh() }

    /** Today stays at the bottom of the stack, so Back from any place returns to it. */
    val openPlace: (String) -> Unit = { route ->
        if (NavigationCapabilities.canOpen(workspaceMode, route)) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id)
                launchSingleTop = true
            }
        }
    }
    val openPlanner: (PlannerPage) -> Unit = { page ->
        plannerPage = page
        openPlace(NavRoute.Today.route)
    }
    val open: (String) -> Unit = { route ->
        if (NavigationCapabilities.canOpen(workspaceMode, route)) {
            navController.navigate(route) { launchSingleTop = true }
        }
    }
    val navigateToReview: (String?) -> Unit = { reviewId ->
        if (NavigationCapabilities.canOpen(workspaceMode, NavRoute.Review.route)) {
            navController.navigate(NavRoute.Review.destination(reviewId))
        }
    }
    val navigateToRuns: () -> Unit = {
        if (NavigationCapabilities.canOpen(workspaceMode, NavRoute.Runs.route)) {
            navController.navigate(NavRoute.Runs.destination())
        }
    }
    val navigateToSearch: () -> Unit = {
        navController.navigate(NavRoute.Search.route)
    }
    val openTask: (String) -> Unit = { todoId ->
        navController.navigate(NavRoute.Tasks.destination(todoId)) { launchSingleTop = true }
    }
    val openRun: (String) -> Unit = { runId ->
        // Review and Runs link to each other; keep one of each on the stack.
        navController.navigate(NavRoute.Runs.destination(runId)) {
            launchSingleTop = true
            popUpTo(NavRoute.Runs.routePattern) { inclusive = true }
        }
    }

    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val currentTab = NavigationCapabilities.tabOf(workspaceMode, currentRoute)
    // A list registers what + adds and its detail does not, so the bar leaves with the list.
    // Progress opens its details elsewhere and adds nothing of its own, so + makes a task there.
    val onProgress = currentTab == NavRoute.Progress.route
    val showTabs = currentTab != null && (onProgress || primaryActions.action != null)
    var creatingTask by rememberSaveable { mutableStateOf(false) }
    val newTaskLabel = stringResource(HomeR.string.home_cd_new_task)
    val menu = ClawMenu(hasNews = homeState.checkCount > 0) { scope.launch { drawerState.open() } }
    val closeMenuThen: (() -> Unit) -> Unit = { go ->
        scope.launch { drawerState.close() }
        go()
    }

    CompositionLocalProvider(
        LocalClawMenu provides menu.takeIf { workspaceMode != WorkspaceMode.UNCONFIGURED },
        LocalPrimaryActionHost provides primaryActions,
        LocalFloatingBarSpace provides if (showTabs) TAB_BAR_SPACE else 0.dp,
    ) {
    ClawPushDrawer(
        drawerState = drawerState,
        drawerContent = {
            HomeScreen(
                showServerFeatures = workspaceMode == WorkspaceMode.SERVER,
                isLocalOnly = workspaceMode == WorkspaceMode.LOCAL,
                selected = homePlace(currentRoute, plannerPage),
                onOpenInbox = { closeMenuThen { openPlace(NavRoute.Inbox.route) } },
                onOpenToday = { closeMenuThen { openPlanner(PlannerPage.TODAY) } },
                onOpenSchedule = { closeMenuThen { openPlanner(PlannerPage.MONTH) } },
                onOpenTasks = { closeMenuThen { openPlace(NavRoute.Tasks.route) } },
                onOpenProgress = { closeMenuThen { openPlace(NavRoute.Progress.route) } },
                onOpenSessions = { closeMenuThen { open(NavRoute.Sessions.route) } },
                onOpenProject = { id -> closeMenuThen { openPlace(NavRoute.Projects.forProject(id)) } },
                onOpenAllProjects = { closeMenuThen { openPlace(NavRoute.Projects.route) } },
                onOpenChat = { closeMenuThen { openPlace(NavRoute.Chat.route) } },
                onOpenSettings = { closeMenuThen { open(NavRoute.Settings.route) } },
                onOpenSearch = { closeMenuThen(navigateToSearch) },
                viewModel = homeViewModel,
            )
        },
    ) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Box {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize(),
            // The screen under a pull-down page stays as it is while the page comes and goes.
            enterTransition = { if (targetState.closesByPullDown) ClawMotion.pageEnter() else ClawMotion.navEnter() },
            exitTransition = {
                if (targetState.closesByPullDown) ExitTransition.KeepUntilTransitionsFinished else ClawMotion.navExit()
            },
            popEnterTransition = {
                if (initialState.closesByPullDown) EnterTransition.None else ClawMotion.navPopEnter()
            },
            popExitTransition = {
                if (initialState.closesByPullDown) ClawMotion.pageExit() else ClawMotion.navPopExit()
            },
            predictivePopEnterTransition = { edge ->
                if (pullDownBack.isPulling) {
                    EnterTransition.None
                } else {
                    DefaultNavTransitions.predictivePopEnterTransition(this, edge)
                }
            },
            predictivePopExitTransition = { edge ->
                if (pullDownBack.isPulling) {
                    ExitTransition.KeepUntilTransitionsFinished
                } else {
                    DefaultNavTransitions.predictivePopExitTransition(this, edge)
                }
            },
        ) {
            composable(NavRoute.Onboarding.route) {
                val toToday = {
                    navController.navigate(NavRoute.Today.route) {
                        popUpTo(NavRoute.Onboarding.route) { inclusive = true }
                        launchSingleTop = true
                    }
                }
                OnboardingScreen(onComplete = toToday, onSkip = toToday)
            }
            composable(NavRoute.Today.route) {
                PlannerScreen(
                    initialPage = plannerPage,
                    showAgentFeatures = workspaceMode == WorkspaceMode.SERVER,
                    onNavigateToReview = { navigateToReview(null) },
                    onNavigateToRuns = navigateToRuns,
                    onNavigateToProgress = { openPlace(NavRoute.Progress.route) },
                    onNavigateToSearch = navigateToSearch,
                    onOpenTask = openTask,
                    onPageChanged = { plannerPage = it },
                )
            }
            composable(NavRoute.Search.route) {
                PullDownDestination(pullDownBack) {
                    SearchScreen(
                        availableTypes = if (workspaceMode == WorkspaceMode.LOCAL) {
                            listOf(SearchType.Tasks, SearchType.Events)
                        } else {
                            SearchType.entries
                        },
                        onBack = { navController.popBackStack() },
                        onOpenHit = { hit ->
                            searchHitRoute(hit.type, hit.id, hit.conversationId)?.let { route ->
                                if (!NavigationCapabilities.canOpen(workspaceMode, route)) return@let
                                if (route == NavRoute.Calendar.route) plannerPage = PlannerPage.MONTH
                                // Pushed on top of Search, so Back returns to the results.
                                navController.navigate(route) { launchSingleTop = true }
                            }
                        },
                    )
                }
            }
            composable(NavRoute.Calendar.route) {
                PlannerScreen(
                    initialPage = plannerPage,
                    showAgentFeatures = workspaceMode == WorkspaceMode.SERVER,
                    onNavigateToReview = { navigateToReview(null) },
                    onNavigateToRuns = navigateToRuns,
                    onNavigateToProgress = { openPlace(NavRoute.Progress.route) },
                    onNavigateToSearch = navigateToSearch,
                    onOpenTask = openTask,
                    onPageChanged = { plannerPage = it },
                )
            }
            composable(NavRoute.Inbox.route) {
                ServerOnlyDestination(
                    workspaceMode = workspaceMode,
                    onConnectWorkspace = openConnectionSetup,
                ) {
                    InboxScreen(
                        onBack = { navController.popBackStack() },
                        onTaskClick = { navController.navigate(NavRoute.Tasks.destination(it)) },
                    )
                }
            }
            composable(
                route = NavRoute.Chat.routePattern,
                arguments = listOf(
                    navArgument(NavRoute.Chat.ARG_CONVERSATION_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(NavRoute.Chat.ARG_TITLE) { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument(NavRoute.Chat.ARG_PROJECT_PLAN) { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                ServerOnlyDestination(
                    workspaceMode = workspaceMode,
                    onConnectWorkspace = openConnectionSetup,
                ) {
                    ChatScreen(
                        showProjectPlanReturn = entry.arguments?.getBoolean(NavRoute.Chat.ARG_PROJECT_PLAN) == true,
                        contextTitle = entry.arguments?.getString(NavRoute.Chat.ARG_TITLE),
                        onReturnToSource = { if (!navController.popBackStack()) navController.navigate(NavRoute.Tasks.route) },
                        onOpenSearch = navigateToSearch,
                        initialConversationId = entry.arguments?.getString(
                            NavRoute.Chat.ARG_CONVERSATION_ID,
                        ),
                    )
                }
            }
            composable(
                route = NavRoute.Devices.routePattern,
                arguments = listOf(
                    navArgument(NavRoute.Devices.ARG_HOST_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                PullDownDestination(pullDownBack) {
                    ServerOnlyDestination(
                        workspaceMode = workspaceMode,
                        onConnectWorkspace = openConnectionSetup,
                    ) {
                        DevicesScreen(
                            onBack = { navController.popBackStack() },
                            initialHostId = entry.arguments?.getString(NavRoute.Devices.ARG_HOST_ID),
                        )
                    }
                }
            }
            composable(NavRoute.Sessions.route) {
                PullDownDestination(pullDownBack) {
                    ServerOnlyDestination(
                        workspaceMode = workspaceMode,
                        onConnectWorkspace = openConnectionSetup,
                    ) {
                        SessionsScreen(
                            onClose = { navController.popBackStack() },
                            onOpenRun = openRun,
                            onOpenReview = { runId -> navController.navigate(NavRoute.Review.forRun(runId)) },
                            onOpenComputer = { hostId -> navController.navigate(NavRoute.Devices.forHost(hostId)) },
                        )
                    }
                }
            }
            composable(NavRoute.Progress.route) {
                ServerOnlyDestination(
                    workspaceMode = workspaceMode,
                    onConnectWorkspace = openConnectionSetup,
                ) {
                    ProgressScreen(
                        onBackToToday = { openPlanner(PlannerPage.TODAY) },
                        onOpenSearch = navigateToSearch,
                        onOpenReview = { reviewId -> navigateToReview(reviewId) },
                        onOpenRun = openRun,
                        onOpenTask = openTask,
                    )
                }
            }
            composable(
                route = NavRoute.Tasks.routePattern,
                arguments = listOf(
                    navArgument(NavRoute.Tasks.ARG_TODO_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                TasksScreen(
                    allowTaskNotes = workspaceMode == WorkspaceMode.SERVER,
                    onOpenProjects = if (workspaceMode == WorkspaceMode.SERVER) {
                        { navController.navigate(NavRoute.Projects.route) { launchSingleTop = true } }
                    } else null,
                    onOpenSearch = navigateToSearch,
                    initialTodoId = entry.arguments?.getString(NavRoute.Tasks.ARG_TODO_ID),
                    onOpenConversation = { conversationId ->
                        if (NavigationCapabilities.canOpen(workspaceMode, NavRoute.Chat.route)) {
                            navController.navigate(NavRoute.Chat.destination(conversationId)) {
                                launchSingleTop = true
                            }
                        }
                    },
                )
            }
            composable(
                route = NavRoute.Review.routePattern,
                arguments = listOf(
                    navArgument(NavRoute.Review.ARG_REVIEW_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(NavRoute.Review.ARG_RUN_ID) { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                ServerOnlyDestination(
                    workspaceMode = workspaceMode,
                    onConnectWorkspace = openConnectionSetup,
                ) {
                    ReviewInboxScreen(
                        initialRunId = entry.arguments?.getString(NavRoute.Review.ARG_RUN_ID),
                        onBack = { navController.popBackStack() },
                        initialReviewId = entry.arguments?.getString(NavRoute.Review.ARG_REVIEW_ID),
                        onOpenSubject = { review ->
                            val destination = when (review.subjectType) {
                                ReviewSubjectType.AGENT_RUN -> NavRoute.Runs.destination(review.subjectId)
                                ReviewSubjectType.PLAN_PROPOSAL -> NavRoute.Inbox.route
                                else -> NavRoute.Tasks.route
                            }
                            navController.navigate(destination) { launchSingleTop = true }
                        },
                        onOpenRun = openRun,
                    )
                }
            }
            composable(
                route = NavRoute.Runs.routePattern,
                arguments = listOf(
                    navArgument(NavRoute.Runs.ARG_RUN_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                ServerOnlyDestination(
                    workspaceMode = workspaceMode,
                    onConnectWorkspace = openConnectionSetup,
                ) {
                    AgentRunsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenReview = { run ->
                            navController.navigate(NavRoute.Review.forRun(run.id)) {
                                launchSingleTop = true
                                popUpTo(NavRoute.Review.routePattern) { inclusive = true }
                            }
                        },
                        initialRunId = entry.arguments?.getString(NavRoute.Runs.ARG_RUN_ID),
                    )
                }
            }
            composable(NavRoute.Projects.routePattern, arguments = listOf(
                navArgument(NavRoute.Projects.ARG_PROJECT_ID) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(NavRoute.Projects.ARG_TASK_ID) { type = NavType.StringType; nullable = true; defaultValue = null },
            )) { entry ->
                if (workspaceMode == WorkspaceMode.SERVER) {
                    var projectThreadId by rememberSaveable { mutableStateOf<String?>(null) }
                    var projectThreadTitle by rememberSaveable { mutableStateOf<String?>(null) }
                    var projectThreadFocus by rememberSaveable { mutableStateOf(false) }
                    ProjectPlanScreen(
                        initialProjectId = entry.arguments?.getString(NavRoute.Projects.ARG_PROJECT_ID),
                        initialTaskId = entry.arguments?.getString(NavRoute.Projects.ARG_TASK_ID),
                        onBack = { navController.popBackStack() },
                        onOpenTask = { navController.navigate(NavRoute.Tasks.destination(it)) },
                        onOpenConversation = { id, title, _, focusInput ->
                            projectThreadTitle = title
                            projectThreadFocus = focusInput
                            projectThreadId = id
                        },
                        onOpenRun = { navController.navigate(NavRoute.Runs.destination(it)) },
                    )
                    projectThreadId?.let { id ->
                        ProjectAgentSheet(
                            conversationId = id,
                            title = projectThreadTitle,
                            focusInput = projectThreadFocus,
                            onDismiss = { projectThreadId = null },
                        )
                    }
                }
            }
            composable(NavRoute.Settings.route) {
                PullDownDestination(pullDownBack) {
                    SettingsScreen(
                        onBack = { navController.popBackStack() },
                        onLoggedOut = {
                            navController.navigate(NavRoute.Onboarding.route) {
                                popUpTo(0) { inclusive = true }
                            }
                        },
                        onSetupServer = openConnectionSetup,
                        onOpenDevices = { open(NavRoute.Devices.route) },
                        pushStatus = pushStatus,
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = showTabs,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(ClawMotion.EnterMillis)) + slideInVertically(tween(ClawMotion.EnterMillis)) { it / 2 },
            exit = fadeOut(tween(ClawMotion.ExitMillis)) + slideOutVertically(tween(ClawMotion.ExitMillis)) { it / 2 },
        ) {
            val tabs = NavigationCapabilities.tabRoutes(workspaceMode)
            ClawTabBar(
                tabs = tabs.map { tabFor(it, hasNews = homeState.checkCount > 0) },
                selectedIndex = tabs.indexOf(currentTab),
                onSelect = { index ->
                    when (val route = tabs[index]) {
                        NavRoute.Today.route -> openPlanner(PlannerPage.TODAY)
                        currentTab -> Unit
                        else -> openPlace(route)
                    }
                },
                action = if (onProgress) PrimaryAction(newTaskLabel) { creatingTask = true } else primaryActions.action,
            )
        }
        if (creatingTask) {
            TaskCreateSheet(
                onDismiss = { creatingTask = false },
                onCreate = { data ->
                    homeViewModel.createTask(data)
                    creatingTask = false
                },
            )
        }
    }
    }
    }
    }
}

/** What the tab bar covers at the bottom of a list, for snackbars to stay above. */
private val TAB_BAR_SPACE = 80.dp

@Composable
private fun tabFor(route: String, hasNews: Boolean): ClawTab = when (route) {
    NavRoute.Tasks.route -> ClawTab(stringResource(HomeR.string.home_tasks), HomeIcons.List)
    NavRoute.Progress.route -> ClawTab(stringResource(HomeR.string.home_progress), HomeIcons.Clock, hasNews)
    NavRoute.Chat.route -> ClawTab(stringResource(HomeR.string.home_chat), HomeIcons.Chat)
    else -> ClawTab(stringResource(HomeR.string.home_today), HomeIcons.StarOutline)
}

/** The drawer row for what is on screen, or null for a screen that is not one of its rows. */
private fun homePlace(route: String?, plannerPage: PlannerPage): HomePlace? = when (route?.substringBefore('?')) {
    NavRoute.Inbox.route -> HomePlace.INBOX
    NavRoute.Today.route, NavRoute.Calendar.route ->
        if (plannerPage == PlannerPage.TODAY) HomePlace.TODAY else HomePlace.SCHEDULE
    NavRoute.Tasks.route -> HomePlace.TASKS
    NavRoute.Progress.route -> HomePlace.PROGRESS
    NavRoute.Projects.route -> HomePlace.PROJECTS
    NavRoute.Chat.route -> HomePlace.CHAT
    else -> null
}

/** A server screen reached by deep link in a local workspace: offer the connection instead. */
@Composable
private fun ServerOnlyDestination(
    workspaceMode: WorkspaceMode,
    onConnectWorkspace: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (workspaceMode == WorkspaceMode.SERVER) {
        content()
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = ClawIcons.Cloud,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(R.string.server_feature_requires_workspace_title),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.server_feature_requires_workspace_description),
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onConnectWorkspace,
            modifier = Modifier.padding(top = 20.dp),
        ) {
            Text(stringResource(R.string.server_feature_connect_action))
        }
    }
}
