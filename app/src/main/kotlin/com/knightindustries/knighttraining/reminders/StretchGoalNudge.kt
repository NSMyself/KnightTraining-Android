package com.knightindustries.knighttraining.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.KnightTrainingApplication
import com.knightindustries.knighttraining.MainActivity
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.model.StretchGoalNudgeDecision
import com.knightindustries.knighttraining.core.model.StretchGoalNudgePolicy
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.core.store.WeeklySurface
import com.knightindustries.knighttraining.core.store.weeklySurface
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * "You crushed this week's goals" (iOS `StretchGoalNudgeScheduler`): the opposite of the behind
 * reminder. Two days after every goal is done, if a day of the week is still left, one
 * notification offers to add more.
 *
 * Like iOS it follows the reminders switch only, not the picked weekdays: it fires at one instant
 * derived from the data, so it needs no days. It needs no "already offered" latch either: once the
 * instant passes, [StretchGoalNudgePolicy] stops offering it.
 *
 * Refreshed on every weekly-surface change (the app-wide observer in `KnightTrainingApplication`),
 * whenever the reminder settings change, and after a reboot or clock change. A change that makes
 * the offer moot (a goal added, the week rolled over) cancels it on that same refresh. The alarm
 * carries its plan's id, so [StretchGoalNudgeReceiver] stays quiet if the week changed under it.
 */
object StretchGoalNudgeScheduler {
    private const val REQUEST_CODE = 43

    /** Reads the surface itself: for callers that don't hold one (settings, boot). */
    suspend fun refresh(context: Context) {
        val container = container(context)
        val surface = container.store.weeklySurface(Instant.now(), container.preferences.firstLaunch(), WeekCalendar.system())
        refresh(context, surface)
    }

    suspend fun refresh(context: Context, surface: WeeklySurface, now: Instant = Instant.now()) {
        val schedule = container(context).preferences.reminderSchedule.first()
        val decision = if (schedule.isEnabled && NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            StretchGoalNudgePolicy.decide(surface.plan, now, WeekCalendar.system())
        } else {
            StretchGoalNudgeDecision.None
        }
        val alarms = context.getSystemService(AlarmManager::class.java)
        val planId = surface.plan?.id
        if (decision !is StretchGoalNudgeDecision.Offer || planId == null) {
            cancel(context)
            return
        }
        // Setting the same intent again replaces the alarm, so an unchanged offer just re-sets it.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, decision.fireAt.toEpochMilli(), alarmIntent(context, planId.toString()))
    }

    fun cancel(context: Context) {
        val pending = PendingIntent.getBroadcast(
            context, REQUEST_CODE, baseIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    /**
     * One alarm at a time: the plan id rides in the extras rather than the data URI, so a new plan's
     * offer replaces an old one's instead of standing beside it.
     */
    private fun alarmIntent(context: Context, planId: String): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_CODE, baseIntent(context).putExtra(StretchGoalNudgeReceiver.EXTRA_PLAN_ID, planId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun baseIntent(context: Context) = Intent(context, StretchGoalNudgeReceiver::class.java)
        .setAction(StretchGoalNudgeReceiver.ACTION_FIRE)
        .setData(Uri.parse("knighttraining://stretch-goal-nudge"))

    internal fun container(context: Context) = AppContainer.from(context.applicationContext as KnightTrainingApplication)
}

class StretchGoalNudgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val planId = intent.getStringExtra(EXTRA_PLAN_ID) ?: return
        val result = goAsync()
        val container = StretchGoalNudgeScheduler.container(context)
        container.appScope.launch {
            try {
                val now = Instant.now()
                val calendar = WeekCalendar.system()
                val plan = container.store.weeklySurface(now, container.preferences.firstLaunch(), calendar).plan
                // Still this week's plan, still all done, still a day to act on it.
                val stillDue = plan != null && plan.id.toString() == planId && plan.allGoalsCompletedAt != null &&
                    now <= calendar.startOf(plan.nextWeekStart) - StretchGoalNudgePolicy.minimumRunwayBeforeDeadline
                if (stillDue && container.preferences.reminderSchedule.first().isEnabled) post(context)
            } finally {
                result.finish()
            }
        }
    }

    private fun post(context: Context) {
        // The behind reminder's channel: both are "Training reminders" under the same switch.
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_session)
            .setContentTitle(context.getString(R.string.stretch_nudge_title))
            .setContentText(context.getString(R.string.stretch_nudge_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.stretch_nudge_body)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (denied: SecurityException) {
            // Notifications are off; nothing to do.
        }
    }

    companion object {
        const val ACTION_FIRE = "com.knightindustries.knighttraining.STRETCH_GOAL_NUDGE"
        const val EXTRA_PLAN_ID = "planId"
        private const val CHANNEL_ID = "training_reminders"
        private const val NOTIFICATION_ID = 3
    }
}
