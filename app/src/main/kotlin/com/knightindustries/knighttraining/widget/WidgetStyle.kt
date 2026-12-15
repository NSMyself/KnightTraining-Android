package com.knightindustries.knighttraining.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.glance.appwidget.updateAll
import androidx.glance.color.ColorProvider
import androidx.glance.unit.ColorProvider
import androidx.glance.material3.ColorProviders
import com.knightindustries.knighttraining.core.model.DailyTrainingIntensity
import com.knightindustries.knighttraining.designsystem.DarkPalette
import com.knightindustries.knighttraining.designsystem.LightPalette
import com.knightindustries.knighttraining.designsystem.PaletteColors
import com.knightindustries.knighttraining.designsystem.colorScheme
import java.time.LocalDate

/**
 * Shared look for the widgets. They follow the system's light/dark setting through the app's
 * palette, like iOS's since 2026-11-23: Glance colors resolve per mode on their own, and the two
 * bitmaps (ring, grid) are drawn for the mode they're drawn in ([palette]); the app redraws every
 * widget when the mode changes.
 */
internal object WidgetStyle {
    val colors = ColorProviders(light = colorScheme(LightPalette), dark = colorScheme(DarkPalette))

    /** The palette for [context]'s current light/dark mode, for what's drawn into a bitmap. */
    fun palette(context: Context): PaletteColors =
        if (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) DarkPalette else LightPalette

    /** Behind a goal row on the medium widget: the text color at 8% (iOS `.primary`), per mode. */
    val rowBackground: ColorProvider = ColorProvider(day = Color.Black.copy(alpha = 0.08f), night = Color.White.copy(alpha = 0.08f))

    /** The stat widget's piece, a faint silhouette in the text color at 8%, like iOS's. */
    val silhouette: ColorProvider = rowBackground

    /**
     * The goals ring as a bitmap: Glance's own circular indicator is indeterminate only, and a
     * widget can't draw. [sizePx] square, track and arc [strokePx] wide.
     */
    fun ring(sizePx: Int, strokePx: Float, progress: Float, palette: PaletteColors): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val inset = strokePx / 2
        val rect = RectF(inset, inset, sizePx - inset, sizePx - inset)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            // iOS: a border-colored track, filled with the solid accent.
            color = palette.border.toArgb()
        }
        canvas.drawOval(rect, paint)
        val fraction = progress.coerceIn(0f, 1f)
        if (fraction > 0f) {
            val center = sizePx / 2f
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = palette.accent.toArgb()
            canvas.save()
            canvas.rotate(-90f, center, center)
            canvas.drawArc(rect, 0f, 360f * fraction, false, paint)
            canvas.restore()
        }
        return bitmap
    }

    /** The heatmap step for a day (iOS `DailyTrainingIntensity.color`), the same as the app's grid. */
    fun intensityColor(seconds: Int, palette: PaletteColors): Color = palette.heatmap[
        when (DailyTrainingIntensity.ofSeconds(seconds)) {
            null -> 0
            DailyTrainingIntensity.LIGHT -> 2
            DailyTrainingIntensity.MODERATE -> 4
            DailyTrainingIntensity.INTENSE -> 5
        },
    ]

    /** The daily widget's window: the last 36 days, 4 rows of 9, like Profile's grid. */
    const val GRID_ROWS = 4
    const val GRID_COLUMNS = 9
    const val GRID_DAYS = GRID_ROWS * GRID_COLUMNS

    /** Whether any of the grid's days has tracked time; if none, the widget shows its empty state. */
    fun hasActivity(today: LocalDate, dailySeconds: Map<LocalDate, Int>): Boolean =
        (0 until GRID_DAYS).any { (dailySeconds[today.minusDays(it.toLong())] ?: 0) > 0 }

    /**
     * The daily grid as a bitmap (iOS `DailyActivityWidget`): the last 36 days in reading order,
     * top-left 35 days ago, bottom-right today, square cells centered in the space, each with a
     * hairline outline so empty days stay legible. One image is far lighter than 36 Glance boxes.
     */
    fun grid(widthPx: Int, heightPx: Int, spacingPx: Float, outlinePx: Float, today: LocalDate, dailySeconds: Map<LocalDate, Int>, palette: PaletteColors): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cell = maxOf(2f, minOf((widthPx - spacingPx * (GRID_COLUMNS - 1)) / GRID_COLUMNS, (heightPx - spacingPx * (GRID_ROWS - 1)) / GRID_ROWS))
        val left0 = (widthPx - (cell * GRID_COLUMNS + spacingPx * (GRID_COLUMNS - 1))) / 2
        val top0 = (heightPx - (cell * GRID_ROWS + spacingPx * (GRID_ROWS - 1))) / 2
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = outlinePx
            color = palette.textPrimary.copy(alpha = 0.1f).toArgb()
        }
        val radius = maxOf(1f, cell * 0.15f)
        val inset = outlinePx / 2
        for (row in 0 until GRID_ROWS) {
            for (column in 0 until GRID_COLUMNS) {
                val daysAgo = GRID_DAYS - 1 - (row * GRID_COLUMNS + column)
                val seconds = dailySeconds[today.minusDays(daysAgo.toLong())] ?: 0
                val left = left0 + column * (cell + spacingPx)
                val top = top0 + row * (cell + spacingPx)
                fill.color = intensityColor(seconds, palette).toArgb()
                canvas.drawRoundRect(left, top, left + cell, top + cell, radius, radius, fill)
                canvas.drawRoundRect(left + inset, top + inset, left + cell - inset, top + cell - inset, radius, radius, outline)
            }
        }
        return bitmap
    }

    /** Redraws every widget: the app calls this whenever the weekly surface changes. */
    suspend fun updateAll(context: Context) {
        WeekWidget().updateAll(context)
        DailyActivityWidget().updateAll(context)
        StatWidget().updateAll(context)
    }
}
