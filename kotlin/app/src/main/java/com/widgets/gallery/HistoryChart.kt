package com.widgets.gallery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import android.util.TypedValue
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal class HistoryChart(
    context: Context,
    private val ink: Int,
    private val muted: Int,
    private val selection: Int,
    private val goal: Int? = null,
) : View(context) {
    private companion object {
        val shortDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val interTypeface by lazy { resources.getFont(R.font.inter) }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var dashPixel = -1f
    private var dashEffect: android.graphics.DashPathEffect? = null
    private var values = emptyList<Int?>()
    private var dates = emptyList<LocalDate>()
    private var selected = 0
    private var peak = 1
    private val pixel get() = resources.displayMetrics.density
    private val left get() = maxOf(38 * pixel, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics) * 4.5f)
    private val right get() = width - 8 * pixel
    var formatAxis: (Int) -> String = java.text.NumberFormat.getIntegerInstance()::format
    private var downX = 0f
    private var downY = 0f
    private var scrubbing = false
    var onDaySelected: ((Int) -> Unit)? = null

    fun show(values: List<Int?>, dates: List<LocalDate>, selected: Int) {
        this.values = values
        this.dates = dates
        this.selected = selected
        peak = chartPeak(values, goal)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (values.isEmpty() || right <= left) return
        val slot = (right - left) / values.size
        val bar = minOf(slot * .55f, 22 * pixel)
        paint.typeface = interTypeface
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        paint.strokeWidth = pixel
        val metrics = paint.fontMetrics
        val textHeight = metrics.bottom - metrics.top
        val top = maxOf(16 * pixel, -metrics.top + 6 * pixel)
        val floor = height - maxOf(30 * pixel, textHeight + 14 * pixel)
        val chartHeight = (floor - top).coerceAtLeast(0f)
        for (tick in chartTicks(peak)) {
            val y = floor - chartHeight * tick / peak
            paint.color = selection
            canvas.drawLine(left, y, right, y, paint)
            paint.color = muted
            paint.textAlign = Paint.Align.RIGHT
            val label = formatAxis(tick)
            canvas.drawText(label, left - 8 * pixel, y - (metrics.ascent + metrics.descent) / 2, paint)
        }
        if (goal != null) {
            val y = floor - chartHeight * goal / peak
            paint.color = ink
            if (dashPixel != pixel || dashEffect == null) {
                dashPixel = pixel
                dashEffect = android.graphics.DashPathEffect(floatArrayOf(5 * pixel, 4 * pixel), 0f)
            }
            paint.pathEffect = dashEffect
            canvas.drawLine(left, y, right, y, paint)
            paint.pathEffect = null
        }
        paint.color = selection
        // Mark selection below its date so the highlight cannot be mistaken for a value bar.
        canvas.drawRoundRect(left + slot * (selected + .2f), height - 3 * pixel,
            left + slot * (selected + .8f), height.toFloat(), pixel, pixel, paint)
        values.forEachIndexed { index, value ->
            val x = left + slot * (index + .5f)
            paint.color = if (index == selected) ink else muted
            when {
                value == null -> {
                    paint.textAlign = Paint.Align.CENTER
                    if (slot >= paint.measureText("–") + pixel) canvas.drawText("–", x, floor - 5 * pixel, paint)
                }
                value == 0 -> canvas.drawCircle(x, floor, minOf(2 * pixel, maxOf(pixel, slot * .2f)), paint)
                else -> {
                    val barHeight = chartHeight * (chartFraction(value, peak) ?: 0f)
                    val radius = minOf(bar / 2, 3 * pixel, barHeight / 2)
                    canvas.drawRoundRect(x - bar / 2, floor - barHeight, x + bar / 2, floor, radius, radius, paint)
                }
            }
            val date = dates.getOrNull(index) ?: return@forEachIndexed
            if (values.size <= 7 || index == 0 || index == values.lastIndex || index == values.size / 2) {
                val label = if (values.size <= 7) date.dayOfWeek.getDisplayName(if (slot < paint.measureText("Wed") + 4 * pixel) TextStyle.NARROW else TextStyle.SHORT, Locale.getDefault())
                    else date.format(shortDateFormat)
                paint.color = if (index == selected) ink else muted
                paint.textAlign = when {
                    values.size <= 7 -> Paint.Align.CENTER
                    index == 0 -> Paint.Align.LEFT
                    index == values.lastIndex -> Paint.Align.RIGHT
                    else -> Paint.Align.CENTER
                }
                canvas.drawText(label, x, height - maxOf(8 * pixel, metrics.descent + 4 * pixel), paint)
            }
        }
    }

    private fun selectAt(x: Float) {
        val start = left
        val span = right - start
        if (span <= 0 || values.isEmpty()) return
        val index = ((x - start) / span * values.size).toInt().coerceIn(values.indices)
        if (index != selected) onDaySelected?.invoke(index)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            downX = event.x
            downY = event.y
            scrubbing = false
            true
        }
        MotionEvent.ACTION_MOVE -> {
            if (!scrubbing && abs(event.x - downX) > touchSlop && abs(event.x - downX) > abs(event.y - downY)) {
                scrubbing = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            if (scrubbing) selectAt(event.x)
            true
        }
        MotionEvent.ACTION_UP -> {
            performClick()
            selectAt(event.x)
            parent?.requestDisallowInterceptTouchEvent(false)
            true
        }
        MotionEvent.ACTION_CANCEL -> {
            scrubbing = false
            parent?.requestDisallowInterceptTouchEvent(false)
            true
        }
        else -> super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
