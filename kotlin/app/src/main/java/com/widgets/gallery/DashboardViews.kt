package com.widgets.gallery

import android.content.Context
import androidx.core.graphics.ColorUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import java.time.format.DateTimeFormatter

internal class DashboardViews(private val context: Context, private val ui: GalleryStyle) {
    private fun ink(kind: WidgetKind) = when (kind) {
        WidgetKind.Unlocks -> if (ui.dark) 0xff8ee2c2 else 0xff09644f
        WidgetKind.Sleep -> if (ui.dark) 0xffcab7ff else 0xff63429d
        WidgetKind.Away -> if (ui.dark) 0xffffbb83 else 0xff99430d
        WidgetKind.Feed -> if (ui.dark) 0xffffa9c8 else 0xffa22c5b
        WidgetKind.Water -> if (ui.dark) 0xff90ceff else 0xff1261a2
    }.toInt()

    private fun surface(kind: WidgetKind) =
        ColorUtils.blendARGB(ui.background, ink(kind), if (ui.dark) .12f else .09f)

    fun iconResource(kind: WidgetKind) = when (kind) {
            WidgetKind.Unlocks -> R.drawable.ic_lock_keyhole
            WidgetKind.Sleep -> R.drawable.ic_moon
            WidgetKind.Away -> R.drawable.ic_away
            WidgetKind.Feed -> R.drawable.ic_panels_top_left
            WidgetKind.Water -> R.drawable.ic_water
    }

    private fun icon(kind: WidgetKind) = ImageView(context).apply {
        setImageResource(iconResource(kind))
        setColorFilter(ink(kind))
    }

    private fun title(kind: WidgetKind, label: String) = with(ui) {
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(kind), LinearLayout.LayoutParams(dp(19), dp(19)))
            addView(text(label, 14, ink(kind), heading = true),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        }
    }

    fun meter(kind: WidgetKind, fraction: Float) = with(ui) {
        LinearLayout(context).apply {
            background = shape(ColorUtils.blendARGB(surface(kind), ink(kind), .15f), 6)
            weightSum = 1f
            addView(View(context).apply { background = shape(ink(kind), 6) },
                LinearLayout.LayoutParams(0, -1, fraction.coerceIn(0f, 1f)))
        }
    }

    fun hero(kind: WidgetKind, label: String, value: String?, detail: String?) = with(ui) {
        column().apply {
            background = shape(surface(kind), 24)
            setPadding(dp(20), dp(18), dp(20), dp(20))
            place(title(kind, label))
            if (value != null) place(text(value, 40, heading = true), top = 8)
            if (detail != null) place(text(detail, 14, muted), top = 6)
        }
    }

    fun week(kind: WidgetKind, summary: DashboardWeek, goal: Int?, format: (Int?) -> String) = with(ui) {
        val dates = summary.days.map { it.date }
        val values = summary.days.map { it.value }
        val date = DateTimeFormatter.ofPattern("EEE, d MMM")
        val result = text("", 14, ink(kind), heading = true).apply {
            isAccessibilityHeading = false
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val chart = HistoryChart(context, ink(kind), muted, line, goal).apply {
            if (kind == WidgetKind.Sleep || kind == WidgetKind.Away) formatAxis = { minutes ->
                "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
            }
            contentDescription = summary.days.joinToString(". ") { "${it.date.format(date)}, ${format(it.value)}" }
        }
        fun select(index: Int) {
            result.text = listOf(dates[index].format(date), format(values[index])).joinToString("  ·  ")
            chart.show(values, dates, index)
        }
        chart.onDaySelected = ::select
        select(values.indexOfLast { it != null }.takeIf { it >= 0 } ?: values.lastIndex)
        column().apply {
            background = shape(if (dark) panel else android.graphics.Color.WHITE, 22)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            place(text(if (kind == WidgetKind.Feed) "Reels · Last 7 days" else "Last 7 days", 17, heading = true))
            val peak = summary.peak
            val insight = if (peak == null) "No readings yet" else if (summary.count > 1)
                "Average ${format(summary.average)} across ${summary.count} days\nHigh of ${format(peak.value)} on ${peak.date.format(date)}"
                else "1 day recorded"
            place(text(insight, 14, muted), top = 5)
            if (goal != null) place(text("Dashed line · Current goal ${format(goal)}", 13, ink(kind)), top = 6)
            place(chart, height = 162, top = 8)
            place(result, top = 10)
            if (summary.count in 1..6) place(text("Dashes mark missing days. Dots are zero.", 12, muted), top = 5)
        }
    }
}
