package com.knightindustries.knighttraining

import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import androidx.glance.appwidget.updateAll
import androidx.room.Room
import com.knightindustries.knighttraining.coach.WeeklyCoachTipGenerator
import com.knightindustries.knighttraining.coach.WeeklyTipService
import com.knightindustries.knighttraining.core.analytics.Analytics
import com.knightindustries.knighttraining.core.analytics.AnalyticsDevice
import com.knightindustries.knighttraining.core.analytics.AnalyticsEvent
import com.knightindustries.knighttraining.core.analytics.FantasmaTransport
import com.knightindustries.knighttraining.core.analytics.OkHttpFantasmaTransport
import com.knightindustries.knighttraining.core.lichess.LichessClient
import com.knightindustries.knighttraining.core.lichess.LichessSync
import com.knightindustries.knighttraining.core.model.LichessActivityBatch
import com.knightindustries.knighttraining.core.net.BookLookupService
import com.knightindustries.knighttraining.core.net.CatalogSync
import com.knightindustries.knighttraining.core.net.LinkMetadataService
import com.knightindustries.knighttraining.core.net.ResourceEnricher
import com.knightindustries.knighttraining.core.net.YouTubeService
import com.knightindustries.knighttraining.core.persistence.AppDatabase
import com.knightindustries.knighttraining.core.persistence.AppDatabase.Companion.configure
import com.knightindustries.knighttraining.core.store.GoalCompletionSnapshot
import com.knightindustries.knighttraining.core.store.LoggedLichessBatch
import com.knightindustries.knighttraining.core.store.TrainingStore
import com.knightindustries.knighttraining.core.store.importLichessActivityAutomatically
import com.knightindustries.knighttraining.core.store.observeWeeklySurface
import com.knightindustries.knighttraining.data.AppPreferences
import com.knightindustries.knighttraining.data.InstallIdentity
import com.knightindustries.knighttraining.debug.Diagnostics
import com.knightindustries.knighttraining.debug.FeatureFlags
import com.knightindustries.knighttraining.feature.resources.youTubeService
import com.knightindustries.knighttraining.feedback.Feedback
import com.knightindustries.knighttraining.feedback.FeedbackEvent
import com.knightindustries.knighttraining.lichess.LichessAuth
import com.knightindustries.knighttraining.lichess.LichessCredentials
import com.knightindustries.knighttraining.reminders.StretchGoalNudgeScheduler
import com.knightindustries.knighttraining.session.SessionNotifier
import com.knightindustries.knighttraining.session.SessionRepository
import com.knightindustries.knighttraining.widget.WidgetStyle
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * The app's object graph, built by hand: one maintainer, no DI framework (AGENTS.md). Screens reach
 * it through [AppContainer.from].
 */
class KnightTrainingApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        container.track(AnalyticsEvent.SESSION_START)
        container.appScope.launch {
            container.store.seedPresetsIfNeeded()
            container.preferences.firstLaunch()
            container.catalogSync.syncIfNeeded()
        }
        // The widgets redraw whenever the week changes, like iOS's widget writer off the same
        // surface. Every way a goal moves lands here too, so this is where a goal is heard
        // crossing its target, and where the "add more" nudge is armed or called off.
        container.appScope.launch {
            val firstLaunch = container.preferences.firstLaunch()
            var lastCompletion: GoalCompletionSnapshot? = null
            container.store.observeWeeklySurface(firstLaunch = firstLaunch).collect { surface ->
                val completion = GoalCompletionSnapshot.of(surface)
                if (GoalCompletionSnapshot.isMoment(lastCompletion, completion)) container.feedback.playSound(FeedbackEvent.GoalCompleted)
                lastCompletion = completion
                WidgetStyle.updateAll(this@KnightTrainingApplication)
                StretchGoalNudgeScheduler.refresh(this@KnightTrainingApplication, surface)
            }
        }
    }

    private var nightMode = 0

    /**
     * The widgets' ring and grid are bitmaps drawn for one light/dark mode, so a switch redraws
     * them. (Their Glance colors switch on their own.)
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val mode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (mode != nightMode) {
            nightMode = mode
            container.appScope.launch { WidgetStyle.updateAll(this@KnightTrainingApplication) }
        }
    }
}

class AppContainer(val application: Application) {
    val appScope = CoroutineScope(SupervisorJob())

    /** The file-backed database, like iOS's `AppDatabase.shared`. */
    val database: AppDatabase = Room.databaseBuilder(application, AppDatabase::class.java, AppDatabase.FILE_NAME)
        .configure()
        .build()

    val store = TrainingStore(database)

    val preferences = AppPreferences(application)

    /** Haptics and sounds, and their two switches. */
    val feedback = Feedback(application, preferences, appScope)

    /** The practice session in progress, if any, and its notification. */
    val sessions = SessionRepository(application, SessionNotifier(application))

    /** What a shared link can tell the share import. */
    val enricher = ResourceEnricher()

    /** A page's title, author and image: Add Article/Book/Course's link, Add Video and Add Study's preview. */
    val linkMetadata = LinkMetadataService()

    /** Books by ISBN or title (Find a book, a link's ISBN). One instance, so Google's 429 backoff holds across lookups. */
    val bookLookup = BookLookupService()

    /** The YouTube Data API: unconfigured until `youtube.apiKey` is set (see `youTubeService`). */
    val youTube: YouTubeService by lazy { youTubeService(application) }

    /** The course catalog, re-fetched with its ETag (a cheap 304 when unchanged). */
    val catalogSync = CatalogSync(store, preferences.catalogEtags)

    /** The Lichess login, kept out of the database (see `LichessCredentials`). */
    val lichessCredentials = LichessCredentials(application)

    val lichessClient = LichessClient(
        token = { lichessCredentials.token() },
        onUnauthorized = { lichessAuth.loginRejected() },
    )

    val lichessSync = LichessSync(store, lichessClient, log = { message, failure -> Log.w("Lichess", message, failure) }, track = ::track)

    val lichessAuth: LichessAuth by lazy { LichessAuth(application, lichessCredentials, lichessClient, lichessSync, store) }

    /** Fantasma, iOS's analytics: event names only, queued on disk until sent. */
    val analytics = Analytics(
        queueFile = File(application.noBackupFilesDir, "analytics/events.jsonl"),
        installId = { InstallIdentity.analytics(application) },
        device = AnalyticsDevice(
            device = if (application.resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone",
            appVersion = BuildConfig.VERSION_NAME,
            osVersion = Build.VERSION.RELEASE,
            locale = application.resources.configuration.locales[0]?.toLanguageTag(),
        ),
        // Device tests drive the real app; their taps stay out of the real numbers.
        transport = if (isInstrumented()) FantasmaTransport { _, _, _ -> null } else OkHttpFantasmaTransport(),
        log = { Log.w("Analytics", it) },
    )

    /** The test runner is only on the classpath of an instrumented run. */
    private fun isInstrumented(): Boolean = runCatching { Class.forName("androidx.test.platform.app.InstrumentationRegistry") }.isSuccess

    /** Fire and forget (iOS `AnalyticsService.track`): analytics never holds anything up or fails it. */
    fun track(event: String) {
        appScope.launch { runCatching { analytics.track(event) }.onFailure { Log.w("Analytics", "track($event) failed", it) } }
    }

    /** Sends whatever earlier launches left queued; on every return to the foreground. */
    fun flushAnalytics() {
        appScope.launch { runCatching { analytics.flush() } }
    }

    /** iOS's feature flags, overridable from the debug menu. */
    val featureFlags = FeatureFlags(application)

    /** Reports to Cerberus: debug builds' diagnostics and coach runs. */
    val diagnostics: Diagnostics by lazy { Diagnostics(application, this) }

    /** The weekly coach on Gemini Nano (debug builds only for now). */
    val weeklyTipService: WeeklyTipService by lazy { WeeklyTipService(this) }

    /** Writes each reviewed week's tip in the background, for Plan This Week to show. */
    val weeklyCoachTipGenerator: WeeklyCoachTipGenerator by lazy { WeeklyCoachTipGenerator(this, application) }

    private val coachModelPrefetched = AtomicBoolean(false)

    /** Once per launch, in the foreground: lets AICore fetch Gemini Nano before the first review. */
    fun prefetchCoachModelOnce() {
        if (coachModelPrefetched.compareAndSet(false, true)) appScope.launch { weeklyTipService.prefetchModel() }
    }

    private val lichessSyncLock = Mutex()
    private var lastLichessSync: Instant? = null
    private var lastLichessActivitySync: Instant? = null

    /**
     * While a sync that imports automatically runs, Home hides the offers it's about to log, so no
     * banner flashes up only to vanish (iOS `isHoldingAutomaticImports`).
     */
    val holdingLichessImports = MutableStateFlow(false)

    /** The last automatic import, for Home's Undo; cleared once it's shown or undone. */
    val lastLichessImport = MutableStateFlow<List<LoggedLichessBatch>?>(null)

    /**
     * Ratings, every activity kind, then new studies, one request at a time, whenever the app comes
     * to the foreground (iOS's `scenePhase == .active` hook), so offers reach Home without opening
     * Profile. Never two runs at once. Activity at most every five minutes, a clock moved back
     * allowed (iOS `shouldSync`); ratings and studies at most every two.
     */
    fun syncLichessSoon() {
        appScope.launch {
            if (!lichessSyncLock.tryLock()) return@launch
            try {
                if (lichessCredentials.token() == null) return@launch
                val now = Instant.now()
                val other = lastLichessSync?.let { Duration.between(it, now) < Duration.ofMinutes(2) && !now.isBefore(it) } != true
                val activity = LichessActivityBatch.shouldSync(lastLichessActivitySync, now)
                if (other) lastLichessSync = now
                if (activity) lastLichessActivitySync = now
                if (other) lichessSync.syncRatings()
                if (activity) syncLichessActivity()
                if (other) lichessSync.syncStudies()
            } finally {
                lichessSyncLock.unlock()
            }
        }
    }

    private suspend fun syncLichessActivity() {
        val automatic = preferences.lichessAddsActivityAutomatically.first()
        holdingLichessImports.value = automatic
        try {
            lichessSync.syncActivity()
            if (!automatic) return
            val logged = store.importLichessActivityAutomatically(preferences.firstLaunch())
            logged.forEach { _ -> track(AnalyticsEvent.LICHESS_ACTIVITY_BATCH_TRACKED) }
            if (logged.isNotEmpty()) lastLichessImport.value = logged
        } finally {
            holdingLichessImports.value = false
        }
    }

    companion object {
        fun from(application: Application): AppContainer = (application as KnightTrainingApplication).container
    }
}
