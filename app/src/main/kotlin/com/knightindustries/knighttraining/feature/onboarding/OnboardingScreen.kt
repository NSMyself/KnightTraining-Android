package com.knightindustries.knighttraining.feature.onboarding

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.designsystem.KnightTrainingTheme
import com.knightindustries.knighttraining.designsystem.Palette
import com.knightindustries.knighttraining.lichess.LichessAuth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the onboarding's last page leads (iOS `OnboardingScreen.Destination`). */
enum class OnboardingDestination {
    /** "Create a Training Plan": Home, with the plan builder open for this week. */
    CreatePlan,

    /** "Not now": Home. */
    Explore,
}

/** The six pages, in order (iOS `OnboardingScreen.Page`). [tag] names the page in test tags, as iOS's identifiers do. */
private enum class Page(val tag: String) {
    Knight("knight"), Welcome("welcome"), Plan("plan"), Lichess("lichess"), Resources("resources"), FirstPlan("firstPlan");

    companion object {
        /** Every page but the knight splash, which has no dots. */
        val content = entries.drop(1)
    }
}

/**
 * The intro (iOS `OnboardingScreen`): a knight splash, then five pages, each an illustration
 * above a title and a line of detail. Every page carries its own header, footer and background,
 * so a tapped Next slides all of it sideways together, exactly like a swipe.
 *
 * - Skip, on the plan page only, jumps to the resources page, past Lichess, and never leaves.
 * - Lichess is offered, never required: "Not now" sits right under Connect.
 * - The only ways out are the last page's two buttons; [onFinished] marks onboarding complete
 *   then, never at the start, so quitting halfway shows it again.
 * - The knight page is always dark and hides the status bar while it shows; the others follow
 *   the system setting.
 */
@Composable
fun OnboardingScreen(onFinished: (OnboardingDestination) -> Unit) {
    val pager = rememberPagerState { Page.entries.size }
    val scope = rememberCoroutineScope()
    val current = Page.entries[pager.currentPage]
    val animationsOff = rememberAnimationsOff()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val lichess = rememberLichessConnection(onLichessPage = current == Page.Lichess) {
        scope.launch { pager.animateScrollToPage(Page.Resources.ordinal) }
    }

    fun show(page: Page) {
        scope.launch { pager.animateScrollToPage(page.ordinal) }
    }
    fun advance() {
        Page.entries.getOrNull(pager.currentPage + 1)?.let(::show)
    }

    // Back steps through the pages before it leaves the app, as a pager's back does.
    BackHandler(enabled = pager.currentPage > 0) { show(Page.entries[pager.currentPage - 1]) }
    HideStatusBar(current == Page.Knight && pager.settledPage == Page.Knight.ordinal)

    // A Surface, so text takes the theme's content color; outside one it defaults to black.
    Surface(color = Palette.background) {
        HorizontalPager(pager, Modifier.fillMaxSize().testTag("onboarding-pager"), key = { Page.entries[it].tag }) { index ->
            when (val page = Page.entries[index]) {
                Page.Knight -> KnightTrainingTheme(darkTheme = true) {
                    Surface(color = Palette.background) {
                        Box(Modifier.fillMaxSize()) {
                            OnboardingKnightField(
                                active = current == Page.Knight && lifecycle.isAtLeast(Lifecycle.State.RESUMED),
                                animationsOff = animationsOff,
                            )
                            Column(Modifier.fillMaxSize().windowInsetsPadding(steadySafeDrawing)) {
                                OnboardingKnightPage(Modifier.weight(1f))
                                KnightFooter(onNext = ::advance)
                            }
                        }
                    }
                }
                else -> FeaturePage(page, pager, animationsOff, onSkip = { show(Page.Resources) }) {
                    when (page) {
                        Page.Welcome -> PrimaryButton(stringResource(R.string.onboarding_get_started), ::advance)
                        Page.Plan, Page.Resources -> PrimaryButton(stringResource(R.string.continue_action), ::advance)
                        Page.Lichess -> if (lichess.connected) {
                            PrimaryButton(stringResource(R.string.continue_action), ::advance)
                        } else {
                            PrimaryButton(stringResource(R.string.onboarding_connect_lichess), lichess.connect, enabled = !lichess.working)
                            // Right under Connect, so nobody reads Lichess as required to use the app.
                            SecondaryButton(stringResource(R.string.review_tip_not_now), "onboarding-skip-lichess", ::advance)
                        }
                        Page.FirstPlan -> {
                            PrimaryButton(stringResource(R.string.onboarding_create_plan), { onFinished(OnboardingDestination.CreatePlan) })
                            SecondaryButton(stringResource(R.string.review_tip_not_now), "onboarding-skip-first-plan") { onFinished(OnboardingDestination.Explore) }
                        }
                        Page.Knight -> Unit
                    }
                }
            }
        }
    }

    if (lichess.showsError) {
        AlertDialog(
            onDismissRequest = lichess.dismissError,
            confirmButton = { TextButton(onClick = lichess.dismissError) { Text(stringResource(android.R.string.ok)) } },
            title = { Text(stringResource(R.string.onboarding_lichess_error_title)) },
            text = { Text(stringResource(R.string.onboarding_lichess_error_body)) },
        )
    }
}

/**
 * One content page (iOS `featurePage`): a header (Skip on the plan page, else a spacer keeping
 * the illustrations level), the illustration, title and detail in a scrolling column at most
 * 420dp wide, and the footer with the page dots over its buttons.
 */
@Composable
private fun FeaturePage(page: Page, pager: PagerState, animationsOff: Boolean, onSkip: () -> Unit, buttons: @Composable () -> Unit) {
    val isCurrent = pager.currentPage == page.ordinal
    Column(Modifier.fillMaxSize().background(Palette.background)) {
        when (page) {
            // Skipping the tour still shows the resources pitch and the last page.
            Page.Plan -> SkipHeader(onSkip)
            Page.Welcome -> Spacer(Modifier.windowInsetsPadding(steadyStatusBar))
            else -> Spacer(Modifier.windowInsetsPadding(steadyStatusBar).height(56.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 420.dp)
                    .padding(start = 24.dp, end = 24.dp, top = if (page == Page.Welcome) 16.dp else 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                when (page) {
                    Page.Welcome -> WelcomeIllustration()
                    Page.Plan -> FeatureCard { PlanExample() }
                    Page.Lichess -> FeatureCard(minHeight = 340.dp) {
                        RatingExample(isVisible = isCurrent, animationsOff = animationsOff)
                    }
                    Page.Resources -> FeatureCard { LibraryExample() }
                    Page.FirstPlan -> FeatureCard(padding = PaddingValues(horizontal = 4.dp, vertical = 20.dp)) { FirstWeekExample() }
                    Page.Knight -> Unit
                }
                PageText(page, isCurrent)
            }
        }
        Box(
            Modifier.fillMaxWidth().background(Palette.background).navigationBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 116.dp).padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(if (page == Page.Welcome) 20.dp else 8.dp, Alignment.Bottom),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PageDots(page)
                buttons()
            }
        }
    }
}

@Composable
private fun PageText(page: Page, isCurrent: Boolean) {
    val (title, detail) = when (page) {
        Page.Welcome -> R.string.onboarding_welcome_title to R.string.onboarding_welcome_detail
        Page.Plan -> R.string.onboarding_plan_title to R.string.onboarding_plan_detail
        Page.Lichess -> R.string.onboarding_lichess_title to R.string.onboarding_lichess_detail
        Page.Resources -> R.string.onboarding_resources_title to R.string.onboarding_resources_detail
        Page.FirstPlan -> R.string.onboarding_first_plan_title to R.string.onboarding_first_plan_detail
        Page.Knight -> return
    }
    // TalkBack moves to the new page's title, as VoiceOver does on iOS: input focus on the
    // heading, which TalkBack follows. Only with TalkBack on, so the page doesn't scroll to it
    // for everyone else.
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    LaunchedEffect(isCurrent) {
        val touchExploration = context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        if (isCurrent && touchExploration) runCatching { focus.requestFocus() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold),
            color = Palette.textPrimary,
            modifier = Modifier
                .semantics { heading() }
                .testTag("onboarding-${page.tag}-title")
                .focusRequester(focus)
                .focusable(),
        )
        Text(
            stringResource(detail),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 28.sp),
            color = Palette.textSecondary,
        )
    }
}

/** A plan page's Skip at the top end (iOS `skipHeader`): 44dp tall under 12dp, so 56dp like the other pages' spacer. */
@Composable
private fun SkipHeader(onSkip: () -> Unit) {
    Box(Modifier.fillMaxWidth().windowInsetsPadding(steadyStatusBar), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = onSkip,
                modifier = Modifier.heightIn(min = 44.dp).testTag("onboarding-skip-plan"),
            ) {
                Text(stringResource(R.string.skip), color = Palette.textSecondary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** An illustration's card (iOS `featureCard`): surface, 24dp corners, a hairline; hidden from TalkBack. */
@Composable
private fun FeatureCard(
    minHeight: Dp = 0.dp,
    padding: PaddingValues = PaddingValues(20.dp),
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .background(Palette.surface, shape)
            .border(1.dp, Palette.border, shape)
            .padding(padding)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** One capsule per content page, the current one long (iOS `pageIndicator`); read as "Page 2 of 5". */
@Composable
private fun PageDots(page: Page) {
    val number = Page.content.indexOf(page) + 1
    val label = stringResource(R.string.onboarding_page_of, number, Page.content.size)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Page.content.forEach { item ->
            Box(
                Modifier
                    .size(width = if (item == page) 18.dp else 6.dp, height = 6.dp)
                    .background(if (item == page) Palette.accentText else Palette.border, CircleShape),
            )
        }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).alpha(if (enabled) 1f else 0.6f),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun SecondaryButton(text: String, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag(tag)) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

/** The knight page's only control: a round forward arrow at the end (iOS `knightFooter`). */
@Composable
private fun KnightFooter(onNext: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 116.dp).padding(horizontal = 24.dp, vertical = 8.dp), contentAlignment = Alignment.BottomEnd) {
        OutlinedIconButton(
            onClick = onNext,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).size(48.dp).testTag("onboarding-knight-next"),
            shape = CircleShape,
            border = BorderStroke(1.dp, Palette.accentText.copy(alpha = 0.55f)),
            colors = IconButtonDefaults.outlinedIconButtonColors(containerColor = Palette.surfaceRaised, contentColor = Palette.textPrimary),
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = stringResource(R.string.next))
        }
    }
}

/** The Lichess page's state: whether a login is stored, a sign-in under way, its error. */
private class LichessConnection(
    val connected: Boolean,
    val working: Boolean,
    val connect: () -> Unit,
    val showsError: Boolean,
    val dismissError: () -> Unit,
)

/**
 * Connect runs Profile's sign-in (a Custom Tab, PKCE). The redirect brings the app back to this
 * same activity, so the pager keeps its page; once the token is stored, the onboarding moves on
 * by itself if it's still on the Lichess page ([onConnected]). A refused consent comes back as
 * nothing happening, like iOS's cancel; any other failure says so.
 */
@Composable
private fun rememberLichessConnection(onLichessPage: Boolean, onConnected: () -> Unit): LichessConnection {
    val context = LocalContext.current
    val container = remember { AppContainer.from(context.applicationContext as android.app.Application) }
    val signIn by container.lichessAuth.signInState.collectAsStateWithLifecycle()
    var connected by remember { mutableStateOf(false) }
    // Survives the trip to the browser: the activity may be recreated meanwhile.
    var connecting by rememberSaveable { mutableStateOf(false) }
    var showsError by remember { mutableStateOf(false) }

    LaunchedEffect(signIn, onLichessPage) {
        // The token is stored partway through the sign-in, before its first sync: look for it
        // while that runs, so the page moves on as soon as it's there.
        while (true) {
            val wasConnected = connected
            connected = container.lichessCredentials.token() != null
            if (connected && !wasConnected && connecting) {
                connecting = false
                if (onLichessPage) onConnected()
            }
            if (signIn != LichessAuth.State.Working || connected) break
            delay(300)
        }
        if (signIn == LichessAuth.State.Failed && connecting) {
            connecting = false
            if (onLichessPage) showsError = true
        }
    }
    return LichessConnection(
        connected = connected,
        working = signIn == LichessAuth.State.Working,
        connect = {
            connecting = true
            context.findActivity()?.let(container.lichessAuth::beginSignIn) ?: container.lichessAuth.beginSignIn(context)
        },
        showsError = showsError,
        dismissError = { showsError = false },
    )
}

/**
 * The status bar's room whether it shows or not: it hides on the knight page, and pages mid-swipe
 * mustn't jump when it comes back.
 */
@OptIn(ExperimentalLayoutApi::class)
private val steadyStatusBar: WindowInsets
    @Composable get() = WindowInsets.statusBarsIgnoringVisibility.only(WindowInsetsSides.Top)

/** The knight page's safe area, likewise steady as the status bar hides and shows. */
@OptIn(ExperimentalLayoutApi::class)
private val steadySafeDrawing: WindowInsets
    @Composable get() = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).union(WindowInsets.ime)

/** Hides the status bar while [hidden]: on the dark knight page the system's dark icons would sit on navy (iOS d5af0e8). */
@Composable
private fun HideStatusBar(hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(hidden) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (hidden) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.statusBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.statusBars()) }
    }
}

/**
 * Developer options' or Accessibility's "Remove animations" (Android's Reduce Motion): the tile
 * field rests and the chart shows complete. Re-read on every resume.
 */
@Composable
private fun rememberAnimationsOff(): Boolean {
    val context = LocalContext.current
    var off by remember { mutableStateOf(animationsOff(context)) }
    LifecycleResumeEffect(context) {
        off = animationsOff(context)
        onPauseOrDispose { }
    }
    return off
}

private fun animationsOff(context: Context) =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
