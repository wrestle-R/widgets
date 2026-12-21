package com.widgets.gallery

import android.content.Context
import android.content.res.ColorStateList
import androidx.core.graphics.ColorUtils
import android.graphics.drawable.RippleDrawable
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

    private fun icon(kind: WidgetKind) = ImageView(context).apply {
        setImageResource(when (kind) {
            WidgetKind.Unlocks -> R.drawable.ic_lock_keyhole
            WidgetKind.Sleep -> R.drawable.ic_moon
            WidgetKind.Away -> R.drawable.ic_away
            WidgetKind.Feed -> R.drawable.ic_panels_top_left
            WidgetKind.Water -> R.drawable.ic_water
        })
        setColorFilter(ink(kind))
    }

    private fun title(kind: WidgetKind, label: String, link: Boolean) = with(ui) {
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(kind), LinearLayout.LayoutParams(dp(19), dp(19)))
            addView(text(label, 14, ink(kind), heading = true),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
            if (link) addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_chevron_right)
                setColorFilter(ink(kind))
            }, LinearLayout.LayoutParams(dp(15), dp(15)))
        }
    }

    fun tile(kind: WidgetKind, value: String?, detail: String, wide: Boolean, data: Reading, action: () -> Unit) = with(ui) {
        val inset = dp(if (value == null) 12 else if (wide) 17 else 13)
        val content = column().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            place(title(kind, kind.title, true))
            if (value != null) place(text(value, if (wide) 34 else 23, heading = true), top = 8)
            place(text(detail, 13, muted), top = if (value == null) 10 else 2)
            data.water?.let { place(meter(kind, it.fraction), top = 8, height = 5) }
            if (wide && kind == WidgetKind.Unlocks && data.buckets.count { it != null } > 1) {
                place(LinearLayout(context).apply {
                    gravity = Gravity.BOTTOM
                    val peak = data.buckets.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
                    data.buckets.forEachIndexed { index, count ->
                        val color = if (index == data.buckets.lastIndex) ink(kind)
                            else ColorUtils.blendARGB(surface(kind), ink(kind), .46f)
                        addView(View(context).apply { background = shape(color, 5) },
                            LinearLayout.LayoutParams(0, if (count == null) 0 else dp(2) + dp(30) * count / peak, 1f)
                                .apply { marginEnd = dp(4) })
                    }
                }, top = 8, height = 32)
                place(text("Last 7 days", 12, muted), top = 4)
            }
        }
        column().apply {
            identify(this, "row:${kind.title}")
            minimumHeight = dp(if (value == null) 76 else if (wide) 114 else 124)
            setPadding(inset, inset, inset, inset)
            background = RippleDrawable(ColorStateList.valueOf(0x23696969), shape(surface(kind), 22), null)
            place(content)
            buttonSemantics(this, listOfNotNull(kind.title, value, detail).joinToString(", "))
            setOnClickListener { action() }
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
            place(title(kind, label, false))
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
        select(values.indexOfLast { it != null })
        column().apply {
            background = shape(if (dark) panel else android.graphics.Color.WHITE, 22)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            place(text(if (kind == WidgetKind.Feed) "Reels · Last 7 days" else "Last 7 days", 17, heading = true))
            val peak = requireNotNull(summary.peak)
            val insight = if (summary.count > 1)
                "Average ${format(summary.average)} across ${summary.count} days\nHigh of ${format(peak.value)} on ${peak.date.format(date)}"
                else "1 day recorded"
            place(text(insight, 14, muted), top = 5)
            if (goal != null) place(text("Dashed line · Current goal ${format(goal)}", 13, ink(kind)), top = 6)
            place(chart, height = 140, top = 8)
            place(result, top = 10)
            if (summary.count < 7) place(text("Dashes mark missing days. Dots are zero.", 12, muted), top = 5)
        }
    }
}
