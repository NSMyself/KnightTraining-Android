package com.knightindustries.knighttraining.feature.home

import com.knightindustries.knighttraining.core.store.undoLichessImport
import com.knightindustries.knighttraining.core.store.declineLichessActivityBatches
import com.knightindustries.knighttraining.core.store.LoggedLichessBatch
import kotlinx.coroutines.flow.combine
import com.knightindustries.knighttraining.core.analytics.AnalyticsEvent
import com.knightindustries.knighttraining.reminders.ActivityReminderScheduler
import com.knightindustries.knighttraining.core.store.deleteActivityReminder
import com.knightindustries.knighttraining.core.store.saveActivityReminder
import com.knightindustries.knighttraining.core.store.observeActivityReminders
import com.knightindustries.knighttraining.core.model.ActivityReminder
import kotlinx.coroutines.flow.first
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.core.model.LichessActivityBatch
import com.knightindustries.knighttraining.core.model.Milestone
import com.knightindustries.knighttraining.core.model.MilestonesSnapshot
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.core.model.WeeklyGoal
import com.knightindustries.knighttraining.core.model.WeeklyPlan
import com.knightindustries.knighttraining.core.model.WeeklyReview
import com.knightindustries.knighttraining.core.model.WeeklyTrainingStats
import com.knightindustries.knighttraining.core.session.PracticeSession
import com.knightindustries.knighttraining.core.store.WeeklySurface
import com.knightindustries.knighttraining.core.store.acceptLichessActivityBatch
import com.knightindustries.knighttraining.core.store.addBonusGoal
import com.knightindustries.knighttraining.core.store.completeMilestone
import com.knightindustries.knighttraining.core.store.declineLichessActivityBatch
import com.knightindustries.knighttraining.core.store.deleteMilestone
import com.knightindustries.knighttraining.core.store.increaseGoalTarget
import com.knightindustries.knighttraining.core.store.observeMilestonesSnapshot
import com.knightindustries.knighttraining.core.store.observePendingLichessActivityBatches
import com.knightindustries.knighttraining.core.store.observeWeeklySurface
import com.knightindustries.knighttraining.core.store.previousWeeklyPlan
import com.knightindustries.knighttraining.core.store.reopenMilestone
import com.knightindustries.knighttraining.core.store.resource
import com.knightindustries.knighttraining.core.store.saveMilestone
import com.knightindustries.knighttraining.core.store.weeklyReview
import com.knightindustries.knighttraining.feature.coach.CoachTipState
import com.knightindustries.knighttraining.feature.plan.DraftBlock
import com.knightindustries.knighttraining.feature.session.SessionStart
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LastWeek(val plan: WeeklyPlan, val review: WeeklyReview?)

sealed interface HomeState {
    data object Loading : HomeState

    /** [weekEnd] is the exclusive end of this week as Home sees it: 14 days for an extended first week. */
    data class Loaded(
        val surface: WeeklySurface,
        val stats: WeeklyTrainingStats,
        val weekEnd: LocalDate?,
        /** The week before this one, for the Last week tile; `null` when it had no plan. */
        val lastWeek: LastWeek? = null,
    ) : HomeState
}

/**
 * Home is the weekly surface, observed: any write anywhere updates it, nobody asks. [refresh]
 * covers the one thing a write can't: the clock crossing midnight or a week rollover while the app
 * sat in the background (iOS `MainScreen`'s `scenePhase` check).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val refreshes = MutableStateFlow(0)

    val state: StateFlow<HomeState> = refreshes
        .flatMapLatest {
            val firstLaunch = container.preferences.firstLaunch()
            container.store.observeWeeklySurface(firstLaunch = firstLaunch).map { surface ->
                val previous = container.store.previousWeeklyPlan(firstLaunch = firstLaunch)
                HomeState.Loaded(
                    surface = surface,
                    stats = WeeklyTrainingStats.from(surface.recentActivities),
                    weekEnd = surface.plan?.effectiveNextWeekStart(firstLaunch, WeekCalendar.system()),
                    lastWeek = previous?.let { LastWeek(it, container.store.weeklyReview(it.id)) },
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState.Loading)

    /**
     * The coach's tip about last week, under the Last week tile, when this week was committed
     * before the review ever showed (the app stayed open past midnight): Plan This Week, where the
     * tip normally shows, won't open again this week. Home reloads it when a week is committed.
     */
    val coachTip = CoachTipState(container, CoachTipState.Placement.COMMITTED_WEEK, viewModelScope)

    /** The session in progress, if any: Home shows a way back to it. */
    val session: StateFlow<PracticeSession?> = container.sessions.session

    /** Whether to ask "Want a nudge?" now: once, after a session saved from the timer. */
    val remindersOfferDue: StateFlow<Boolean> = container.preferences.remindersOfferDue
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Answers the offer: on turns reminders on with their defaults; either way, it's not asked again. */
    fun answerRemindersOffer(enable: Boolean, context: android.content.Context) {
        viewModelScope.launch {
            if (enable) {
                val current = container.preferences.reminderSchedule.first()
                container.preferences.setReminderSchedule(current.copy(isEnabled = true))
                com.knightindustries.knighttraining.reminders.ReminderScheduler.reschedule(context)
            }
            container.preferences.markRemindersOffered()
        }
    }

    /**
     * Pending Lichess offers, oldest first, for Home's one banner. While a sync is importing
     * automatically, the offers it's about to log stay out of sight (iOS 2bd92cc).
     */
    val lichessOffers: StateFlow<List<LichessActivityBatch>> = combine(
        container.store.observePendingLichessActivityBatches(),
        container.holdingLichessImports,
    ) { offers, holding -> if (holding) offers.filterNot { it.importsAutomatically } else offers }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val milestones: StateFlow<MilestonesSnapshot?> = container.store.observeMilestonesSnapshot()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What the last automatic import logged, for the "N Lichess sessions added" notice and its Undo. */
    val lichessImport: StateFlow<List<LoggedLichessBatch>?> = container.lastLichessImport

    val lichessAddsActivityAutomatically: StateFlow<Boolean> = container.preferences.lichessAddsActivityAutomatically
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setLichessAddsActivityAutomatically(on: Boolean) {
        viewModelScope.launch { container.preferences.setLichessAddsActivityAutomatically(on) }
    }

    /** Logs one offer. Counted only when it was logged: an answered offer can't be logged twice. */
    fun acceptOffer(batch: LichessActivityBatch, durationSeconds: Int, puzzleCount: Int?) {
        viewModelScope.launch {
            if (container.store.acceptLichessActivityBatch(batch, durationSeconds, puzzleCount, container.preferences.firstLaunch())) {
                container.track(AnalyticsEvent.LICHESS_ACTIVITY_BATCH_TRACKED)
            }
        }
    }

    /** "Add all": each offer with its own default time (and a Streak's best score), oldest first. */
    fun acceptAllOffers(batches: List<LichessActivityBatch>) {
        viewModelScope.launch {
            val firstLaunch = container.preferences.firstLaunch()
            batches.forEach { batch ->
                if (container.store.acceptLichessActivityBatch(batch, batch.defaultDurationSeconds, batch.defaultPuzzleCount, firstLaunch)) {
                    container.track(AnalyticsEvent.LICHESS_ACTIVITY_BATCH_TRACKED)
                }
            }
        }
    }

    /** Remembered: the same items are never offered again. */
    fun declineOffer(batch: LichessActivityBatch) {
        viewModelScope.launch { container.store.declineLichessActivityBatch(batch.id) }
    }

    /** The banner's dismiss: everything it stood for. */
    fun declineOffers(batches: List<LichessActivityBatch>) {
        viewModelScope.launch { container.store.declineLichessActivityBatches(batches.map { it.id }) }
    }

    /** The notice was shown and timed out: nothing left to undo. */
    fun clearLichessImport(logged: List<LoggedLichessBatch>) {
        container.lastLichessImport.compareAndSet(logged, null)
    }

    /** Takes the automatically logged sessions back, with their goal progress, and never offers them again. */
    fun undoLichessImport(logged: List<LoggedLichessBatch>) {
        clearLichessImport(logged)
        viewModelScope.launch { container.store.undoLichessImport(logged) }
    }

    fun toggleMilestone(milestone: Milestone) {
        viewModelScope.launch {
            if (milestone.isCompleted) {
                container.store.reopenMilestone(milestone.id)
            } else {
                container.store.completeMilestone(milestone.id)
                container.track(AnalyticsEvent.MILESTONE_COMPLETED)
            }
        }
    }

    fun saveMilestone(milestone: Milestone) {
        val isNew = milestones.value?.let { snapshot -> snapshot.milestones.none { it.id == milestone.id } } ?: true
        viewModelScope.launch {
            val completed = container.store.saveMilestone(milestone)
            if (isNew) container.track(AnalyticsEvent.MILESTONE_CREATED)
            // Already true when created (the rating is past the target): saving checks at once.
            if (completed.any { it.id == milestone.id }) container.track(AnalyticsEvent.MILESTONE_COMPLETED)
        }
    }

    fun deleteMilestone(milestone: Milestone) {
        viewModelScope.launch { container.store.deleteMilestone(milestone.id) }
    }

    val layout: StateFlow<HomeLayout> = container.preferences.homeLayout
        .map { ids -> ids?.let(HomeLayout::fromIds) ?: HomeLayout.DEFAULT }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeLayout.DEFAULT)

    fun setLayout(layout: HomeLayout) {
        viewModelScope.launch { container.preferences.setHomeLayout(layout.ids) }
    }

    fun resetLayout() {
        viewModelScope.launch { container.preferences.resetHomeLayout() }
    }

    fun refresh() {
        refreshes.value++
    }

    fun raiseTarget(goal: WeeklyGoal, target: Int) {
        viewModelScope.launch { container.store.increaseGoalTarget(goal.id, target) }
    }

    /** A one-week extra, never written back to the plan. */
    fun addBonus(weeklyPlanId: java.util.UUID, block: DraftBlock) {
        viewModelScope.launch {
            container.store.addBonusGoal(
                weeklyPlanId, container.store.activityType(block.activityTypeCode)!!, block.targetType, block.targetValue,
                name = block.name, resource = block.resourceId?.let { container.store.resource(it) }, timeControlLabel = block.timeControlLabel,
            )
        }
    }

    /** A goal's own reminders, live; none for a bonus goal, which has no block. */
    fun reminders(goalTemplateId: java.util.UUID?): kotlinx.coroutines.flow.Flow<List<ActivityReminder>> =
        goalTemplateId?.let { container.store.observeActivityReminders(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())

    /** Saves the reminder and sets (or clears) its alarm. */
    fun saveReminder(reminder: ActivityReminder) {
        viewModelScope.launch {
            container.store.saveActivityReminder(reminder)
            ActivityReminderScheduler.schedule(container.application, reminder)
        }
    }

    fun deleteReminder(reminder: ActivityReminder) {
        viewModelScope.launch {
            ActivityReminderScheduler.cancel(container.application, reminder.id)
            container.store.deleteActivityReminder(reminder.id)
        }
    }

    /** One session at a time: if one is already running, this only reopens it. */
    fun start(start: SessionStart) {
        if (container.sessions.session.value != null) return
        container.sessions.start(PracticeSession.start(Instant.now(), start.attribution, start.resourceId, start.availableGoalIds))
    }
}
