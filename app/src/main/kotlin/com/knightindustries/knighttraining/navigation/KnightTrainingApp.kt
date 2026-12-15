package com.knightindustries.knighttraining.navigation

import com.knightindustries.knighttraining.feature.resources.ResourceShelfScreen
import androidx.compose.foundation.background
import com.knightindustries.knighttraining.feature.history.TrainingHistoryScreen
import com.knightindustries.knighttraining.feature.history.TrainingHistoryViewModel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.knightindustries.knighttraining.core.store.WeeklyPlanCompleted
import com.knightindustries.knighttraining.feature.celebration.WeekCompleteDialog
import com.knightindustries.knighttraining.feature.onboarding.OnboardingDestination
import com.knightindustries.knighttraining.feature.onboarding.OnboardingScreen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import com.knightindustries.knighttraining.core.store.previousWeeklyPlan
import com.knightindustries.knighttraining.feature.review.WeeklyReviewScreen
import com.knightindustries.knighttraining.feature.review.WeeklyReviewViewModel
import androidx.compose.runtime.saveable.rememberSaveable
import com.knightindustries.knighttraining.feature.resources.AddFormScreen
import com.knightindustries.knighttraining.feature.resources.AddFormViewModel
import com.knightindustries.knighttraining.feature.resources.AddStudyScreen
import com.knightindustries.knighttraining.feature.resources.AddStudyViewModel
import com.knightindustries.knighttraining.feature.resources.AddVideoScreen
import com.knightindustries.knighttraining.feature.resources.AddVideoViewModel
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.feature.resources.ResourceDetailScreen
import com.knightindustries.knighttraining.feature.resources.ResourceDetailViewModel
import com.knightindustries.knighttraining.feature.resources.ResourcesScreen
import com.knightindustries.knighttraining.feature.resources.ResourcesViewModel
import com.knightindustries.knighttraining.debug.DebugMenuScreen
import com.knightindustries.knighttraining.debug.ShakeToOpen
import com.knightindustries.knighttraining.feature.about.OpenSourceLicensesScreen
import com.knightindustries.knighttraining.feature.about.ThankYouScreen
import com.knightindustries.knighttraining.feature.profile.ProfileScreen
import com.knightindustries.knighttraining.feature.profile.ProfileViewModel
import com.knightindustries.knighttraining.ui.rememberWithNotificationPermission
import com.knightindustries.knighttraining.feature.plan.EditPlanScreen
import com.knightindustries.knighttraining.feature.plan.EditPlanViewModel
import com.knightindustries.knighttraining.feature.training.TrainingScreen
import com.knightindustries.knighttraining.feature.training.TrainingViewModel
import com.knightindustries.knighttraining.feature.training.WeekLogScreen
import com.knightindustries.knighttraining.feature.training.WeekLogViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.runtime.CompositionLocalProvider
import com.knightindustries.knighttraining.ui.LocalTabReselections
import java.time.LocalDate
import java.util.UUID
import androidx.compose.ui.platform.LocalContext
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.session.SessionNotifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.feature.home.HomeScreen
import com.knightindustries.knighttraining.feature.home.HomeViewModel
import com.knightindustries.knighttraining.feature.plan.CreatePlanScreen
import com.knightindustries.knighttraining.feature.plan.CreatePlanViewModel
import com.knightindustries.knighttraining.feature.plan.PlanThisWeekScreen
import com.knightindustries.knighttraining.feature.plan.PlanThisWeekViewModel
import com.knightindustries.knighttraining.feature.session.SessionScreen
import com.knightindustries.knighttraining.feature.session.SessionViewModel
import com.knightindustries.knighttraining.ui.appViewModel

private data class Tab(val route: TabRoute, val label: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab(HomeRoute, R.string.tab_home, Icons.Rounded.Home),
    Tab(TrainingRoute, R.string.tab_training, Icons.Rounded.CalendarMonth),
    Tab(ResourcesRoute, R.string.tab_resources, Icons.AutoMirrored.Rounded.LibraryBooks),
    Tab(ProfileRoute, R.string.tab_profile, Icons.Rounded.Person),
)

/**
 * One back stack. The bottom bar shows only on a tab's root; other tabs sit on top of Home, so
 * back from any tab returns Home before leaving the app (Material's navigation guidance).
 */
@Composable
fun KnightTrainingApp(pendingAction: String? = null, onActionHandled: () -> Unit = {}) {
    val application = LocalContext.current.applicationContext as Application
    val container = remember { AppContainer.from(application) }
    val onboarded by container.preferences.hasCompletedOnboarding.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    // "Create a Training Plan" on the onboarding's last page: Home opens the builder once.
    var opensPlanBuilder by rememberSaveable { mutableStateOf(false) }

    // Leaving onboarding crossfades to Home (iOS `RoutingScreen`); an ordinary launch just shows it.
    AnimatedContent(
        onboarded,
        transitionSpec = {
            if (initialState == false) fadeIn(tween(400)) togetherWith fadeOut(tween(400))
            else EnterTransition.None togetherWith ExitTransition.None
        },
        label = "onboarding",
    ) { state ->
        when (state) {
            null -> Unit // Not read yet: draw nothing rather than flash the wrong screen.
            // Only its knight page is pinned dark; the rest follows the system, as on iOS.
            false -> OnboardingScreen(
                onFinished = { destination ->
                    opensPlanBuilder = destination == OnboardingDestination.CreatePlan
                    scope.launch { container.preferences.completeOnboarding() }
                },
            )
            true -> MainContent(pendingAction, onActionHandled, opensPlanBuilder, onPlanBuilderOpened = { opensPlanBuilder = false })
        }
    }
}

@Composable
private fun MainContent(pendingAction: String?, onActionHandled: () -> Unit, opensPlanBuilder: Boolean = false, onPlanBuilderOpened: () -> Unit = {}) {
    val backStack = rememberNavBackStack(HomeRoute)
    // Debug builds: a shake opens the debug menu from anywhere, as on iOS.
    ShakeToOpen { if (backStack.lastOrNull() != DebugMenuRoute) backStack.add(DebugMenuRoute) }
    val top = backStack.lastOrNull()
    val application = LocalContext.current.applicationContext as Application

    // Straight from onboarding's "Create a Training Plan": the builder over Home, committing
    // this week (iOS presents `CreateTrainingPlanScreen` as a sheet over Home).
    LaunchedEffect(opensPlanBuilder) {
        if (opensPlanBuilder) {
            backStack.add(CreatePlanRoute(commit = true))
            onPlanBuilderOpened()
        }
    }

    // The week's last goal just completed, from wherever it was logged.
    var celebration by remember { mutableStateOf<WeeklyPlanCompleted?>(null) }
    LaunchedEffect(Unit) {
        AppContainer.from(application).store.weeklyPlanCompletedEvents.collect { celebration = it }
    }
    celebration?.let { WeekCompleteDialog(it) { celebration = null } }

    // Launch offers last week's review once (iOS `RoutingScreen`), but never over a session
    // waiting to be saved: that's real tracked time the user wants back first.
    LaunchedEffect(Unit) {
        val container = AppContainer.from(application)
        if (container.sessions.session.value != null) return@LaunchedEffect
        val previous = container.store.previousWeeklyPlan(firstLaunch = container.preferences.firstLaunch()) ?: return@LaunchedEffect
        if (container.preferences.lastReviewedWeekStart() != previous.weekStart) {
            backStack.add(WeeklyReviewRoute(previous.id.toString()))
        }
    }

    // The timer notification: tapping it opens the session; its Stop opens straight on the review.
    LaunchedEffect(pendingAction) {
        val sessions = AppContainer.from(application).sessions
        when (pendingAction) {
            SessionNotifier.ACTION_STOP -> sessions.session.value?.takeIf { it.isRunning }?.let { sessions.stop() }
            SessionNotifier.ACTION_OPEN -> Unit
            else -> return@LaunchedEffect
        }
        if (sessions.session.value != null) backStack.openSession()
        onActionHandled()
    }

    // Re-tapping the current tab: its root scrolls to the top.
    val reselections = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (top is TabRoute) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = top == tab.route,
                            onClick = {
                                if (top == tab.route) reselections.tryEmit(Unit) else backStack.selectTab(tab.route)
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.pop() },
            entryDecorators = listOf(rememberTabKeepingStateDecorator(), rememberViewModelStoreNavEntryDecorator()),
            modifier = Modifier.consumeWindowInsets(padding),
            entryProvider = entryProvider {
                // Each tab sits on the flat background (iOS's tabs left the glow on 2026-11-24);
                // only the tab showing hears its own reselection.
                @Composable fun TabRoot(route: TabRoute, content: @Composable () -> Unit) = Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                    CompositionLocalProvider(LocalTabReselections provides if (top == route) reselections else emptyFlow(), content = content)
                }

                entry<HomeRoute>(metadata = TabRootMetadata) {
                    TabRoot(HomeRoute) {
                        HomeScreen(
                            viewModel = appViewModel { HomeViewModel(it) },
                            onCreatePlan = { backStack.add(CreatePlanRoute(commit = true)) },
                            onPlanThisWeek = { backStack.add(PlanThisWeekRoute) },
                            onOpenSession = { backStack.openSession() },
                            onOpenHistory = { backStack.add(TrainingHistoryRoute) },
                            onEditPlan = { backStack.add(EditPlanRoute(it.planTemplateId.toString())) },
                            contentPadding = padding,
                        )
                    }
                }
                entry<TrainingHistoryRoute> { route ->
                    TrainingHistoryScreen(viewModel = appViewModel { TrainingHistoryViewModel(it) }, onBack = { backStack.close(route) })
                }
                entry<SessionRoute> { route ->
                    SessionScreen(
                        viewModel = appViewModel { SessionViewModel(it) },
                        onLeave = { backStack.close(route) },
                        onFinished = { backStack.close(route) },
                    )
                }
                entry<TrainingRoute>(metadata = TabRootMetadata) {
                    TabRoot(TrainingRoute) {
                        TrainingScreen(
                            viewModel = appViewModel { TrainingViewModel(it) },
                            onOpenWeek = { backStack.add(WeekLogRoute(it.toString())) },
                            onEditPlan = { backStack.add(EditPlanRoute(it.id.toString())) },
                            // An extra plan from here doesn't reassign the week: that's Plan this week's job.
                            onCreatePlan = { backStack.add(CreatePlanRoute(commit = false)) },
                            contentPadding = padding,
                        )
                    }
                }
                entry<WeekLogRoute> { route ->
                    WeekLogScreen(
                        viewModel = appViewModel(key = route.weekStart) { WeekLogViewModel(it, LocalDate.parse(route.weekStart)) },
                        onBack = { backStack.close(route) },
                        onReflect = { backStack.add(WeeklyReviewRoute(it.toString())) },
                    )
                }
                entry<WeeklyReviewRoute> { route ->
                    WeeklyReviewScreen(
                        viewModel = appViewModel(key = route.weeklyPlanId) { WeeklyReviewViewModel(it, UUID.fromString(route.weeklyPlanId)) },
                        onDone = { backStack.close(route) },
                        onOpenHistory = { backStack.add(TrainingHistoryRoute) },
                    )
                }
                entry<EditPlanRoute> { route ->
                    EditPlanScreen(
                        viewModel = appViewModel(key = route.templateId) { EditPlanViewModel(it, UUID.fromString(route.templateId)) },
                        onClose = { backStack.close(route) },
                    )
                }
                entry<ResourcesRoute>(metadata = TabRootMetadata) {
                    TabRoot(ResourcesRoute) {
                        ResourcesScreen(
                            viewModel = appViewModel { ResourcesViewModel(it) },
                            onOpen = { backStack.add(ResourceDetailRoute(it.toString())) },
                            onAdd = { backStack.add(AddResourceRoute(it)) },
                            contentPadding = padding,
                            onSeeAll = { backStack.add(ResourceKindRoute(it)) },
                        )
                    }
                }
                // Each Add screen is its own entry, so each opening starts blank (its ViewModel goes with it).
                entry<AddResourceRoute> { route ->
                    val close = { backStack.close(route) }
                    // "View in Library": the Add screen gives way to the library's own copy.
                    val openExisting = { resource: Resource ->
                        val index = backStack.lastIndexOf(route)
                        if (index > 0) backStack[index] = ResourceDetailRoute(resource.id.toString())
                    }
                    when (route.kindCode) {
                        ResourceKind.VIDEO -> AddVideoScreen(appViewModel { AddVideoViewModel(it) }, onClose = close, onOpenExisting = openExisting)
                        ResourceKind.LICHESS_STUDY -> AddStudyScreen(appViewModel { AddStudyViewModel(it) }, onClose = close, onOpenExisting = openExisting)
                        else -> AddFormScreen(appViewModel { AddFormViewModel(it, route.kindCode) }, onClose = close)
                    }
                }
                entry<ResourceKindRoute> { route ->
                    ResourceShelfScreen(
                        viewModel = appViewModel { ResourcesViewModel(it) },
                        kindCode = route.kindCode,
                        onOpen = { backStack.add(ResourceDetailRoute(it.toString())) },
                        onBack = { backStack.close(route) },
                    )
                }
                entry<ResourceDetailRoute> { route ->
                    ResourceDetailScreen(
                        viewModel = appViewModel(key = route.resourceId) { ResourceDetailViewModel(it, UUID.fromString(route.resourceId)) },
                        onBack = { backStack.close(route) },
                    )
                }
                entry<ProfileRoute>(metadata = TabRootMetadata) {
                    TabRoot(ProfileRoute) {
                        ProfileScreen(
                            viewModel = appViewModel { ProfileViewModel(it) },
                            onRequestNotifications = rememberWithNotificationPermission(),
                            contentPadding = padding,
                            onOpenThankYou = { backStack.add(ThankYouRoute) },
                            onOpenLicenses = { backStack.add(OpenSourceLicensesRoute) },
                            onOpenDebugMenu = { backStack.add(DebugMenuRoute) },
                        )
                    }
                }
                entry<ThankYouRoute> { route -> ThankYouScreen(onBack = { backStack.close(route) }) }
                entry<OpenSourceLicensesRoute> { route -> OpenSourceLicensesScreen(onBack = { backStack.close(route) }) }
                entry<DebugMenuRoute> { route ->
                    DebugMenuScreen(
                        onBack = { backStack.close(route) },
                        onOpenWeeklyReview = { backStack.add(WeeklyReviewRoute(it.toString())) },
                        onOpenPlanThisWeek = { backStack.add(PlanThisWeekRoute) },
                    )
                }
                entry<CreatePlanRoute> { route ->
                    CreatePlanScreen(
                        viewModel = appViewModel { CreatePlanViewModel(it, route.commit) },
                        onClose = { backStack.close(route) },
                        // A committing plan (from Home or "Plan this week") finishes both screens.
                        onSaved = { if (route.commit) backStack.popTo(HomeRoute) else backStack.close(route) },
                    )
                }
                entry<PlanThisWeekRoute> { route ->
                    PlanThisWeekScreen(
                        viewModel = appViewModel { PlanThisWeekViewModel(it) },
                        onBack = { backStack.close(route) },
                        onCreatePlan = { backStack.add(CreatePlanRoute(commit = true)) },
                        onCommitted = { backStack.popTo(HomeRoute) },
                        onOpenHistory = { backStack.add(TrainingHistoryRoute) },
                    )
                }
            },
        )
    }
}

/** At most one session screen on the stack. */
fun NavBackStack<NavKey>.openSession() {
    if (lastOrNull() != SessionRoute) {
        remove(SessionRoute)
        add(SessionRoute)
    }
}

private fun NavBackStack<NavKey>.selectTab(tab: TabRoute) {
    popTo(HomeRoute)
    if (tab != HomeRoute) add(tab)
}

/**
 * Closes [route]'s own screen, never the root. A screen's back button can be tapped again while it
 * animates out; popping the top instead would then pop the screen beneath, and finally empty the
 * stack, which crashes `NavDisplay` (found by the release build's random-tap run, 2026-11-28).
 */
private fun NavBackStack<NavKey>.close(route: NavKey) {
    val index = lastIndexOf(route)
    if (index > 0) removeAt(index)
}

/** System back: the top screen, never the root. */
private fun NavBackStack<NavKey>.pop() {
    if (size > 1) removeAt(lastIndex)
}

/** Pops back to [route], keeping it; to the root if it isn't on the stack. */
private fun NavBackStack<NavKey>.popTo(route: Route) {
    while (size > 1 && last() != route) removeAt(lastIndex)
}

@Composable
private fun Placeholder(title: Int, body: Int, padding: PaddingValues) {
    Column(
        Modifier.fillMaxSize().padding(padding).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}
