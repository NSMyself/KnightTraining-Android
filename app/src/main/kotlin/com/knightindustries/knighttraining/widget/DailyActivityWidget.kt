package com.knightindustries.knighttraining.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.KnightTrainingApplication
import com.knightindustries.knighttraining.MainActivity
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.core.store.WeeklySurface
import com.knightindustries.knighttraining.core.store.weeklySurface
import java.time.Instant

/**
 * The last 36 days, day by day (iOS `DailyActivityWidget`): 4 rows of 9 like Profile's grid, each
 * day tinted by its tracked time; "No training yet" until any of them has time.
 */
class DailyActivityWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = AppContainer.from(context.applicationContext as KnightTrainingApplication)
        val surface = container.store.weeklySurface(firstLaunch = container.preferences.firstLaunch())
        provideContent {
            GlanceTheme(colors = WidgetStyle.colors) { DailyActivityContent(context, surface, LocalSize.current) }
        }
    }
}

@Composable
internal fun DailyActivityContent(context: Context, surface: WeeklySurface, size: DpSize) {
    val padding = 16.dp
    val density = context.resources.displayMetrics.density
    val width = ((size.width - padding * 2).value * density).toInt()
    val height = ((size.height - padding * 2).value * density).toInt()
    val calendar = WeekCalendar.system()
    val today = calendar.localDate(Instant.now())
    val days = surface.recentDailyDurationSeconds
    Box(
        GlanceModifier.fillMaxSize().background(GlanceTheme.colors.background).cornerRadius(20.dp).padding(padding)
            .clickable(actionStartActivity<MainActivity>()),
        contentAlignment = Alignment.Center,
    ) {
        if (WidgetStyle.hasActivity(today, days)) {
            val bitmap = WidgetStyle.grid(width, height, 6 * density, 0.5f * density, today, days, WidgetStyle.palette(context))
            Image(ImageProvider(bitmap), contentDescription = context.getString(R.string.daily_activity), contentScale = ContentScale.Fit, modifier = GlanceModifier.fillMaxSize())
        } else {
            DailyActivityEmpty(context)
        }
    }
}

/** iOS's empty state: a grid symbol, "No training yet", and what will fill it. */
@Composable
private fun DailyActivityEmpty(context: Context) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
        Image(
            ImageProvider(R.drawable.ic_widget_grid),
            contentDescription = null,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
            modifier = GlanceModifier.size(26.dp),
        )
        Spacer(GlanceModifier.height(6.dp))
        Text(
            context.getString(R.string.widget_daily_empty_title),
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium),
        )
        Spacer(GlanceModifier.height(6.dp))
        Text(
            context.getString(R.string.widget_daily_empty_body),
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center),
        )
    }
}

class DailyActivityWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DailyActivityWidget()
}
