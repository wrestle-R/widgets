package com.widgets.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.SizeF
import java.time.ZoneId
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

internal object UnlockArt {
    fun bitmap(size: SizeF, design: Design, reading: Reading, appearance: Appearance, pour: Pour? = null): Bitmap {
        val scale = min(2.3f, 440f / maxOf(size.width, size.height))
        val bitmap = Bitmap.createBitmap(
            (size.width * scale).roundToInt().coerceAtLeast(1),
            (size.height * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap).apply {
            scale(bitmap.width / size.width, bitmap.height / size.height)
        }
        if (reading.water != null) {
            WaterArt(canvas, size.width, size.height, design.id, reading.water, appearance, pour).draw()
        } else Layout(canvas, size.width, size.height, design, reading, appearance).draw()
        return bitmap
    }

    // A refresh shares a reading snapshot across IDs, each of which can request several sizes.
    // RemoteViews can still own evicted bitmaps, so only drop references here.
    internal class RefreshBatch {
        private class Entry(
            val size: SizeF,
            val design: Design,
            val reading: Reading,
            val appearance: Appearance,
        ) {
            // Sleep labels are formatted with the system defaults at draw time.
            private val zone = reading.sleep?.let { ZoneId.systemDefault() }
            private val locale = reading.sleep?.let { Locale.getDefault(Locale.Category.FORMAT) }

            // RemoteViews copies mutable bitmaps for each widget. Share that snapshot across IDs.
            val bitmap = UnlockArt.bitmap(size, design, reading, appearance).let {
                if (Build.VERSION.SDK_INT >= 31) it.asShared() else it
            }
            val bytes = bitmap.allocationByteCount
            private val generation = bitmap.generationId

            fun matches(design: Design, reading: Reading, appearance: Appearance) =
                this.reading === reading && this.design == design && this.appearance == appearance

            fun valid() = !bitmap.isRecycled && bitmap.generationId == generation &&
                (reading.sleep == null ||
                    (zone == ZoneId.systemDefault() && locale == Locale.getDefault(Locale.Category.FORMAT)))
        }

        private val entries = ArrayList<Entry>(MAX_ENTRIES)
        private var bytes = 0

        @Synchronized
        fun render(
            size: SizeF,
            design: Design,
            reading: Reading,
            appearance: Appearance,
            pour: Pour? = null,
            requestedSizes: List<SizeF> = emptyList(),
        ): Bitmap {
            if (pour != null || design.id == "signal") {
                return bitmap(size, design, reading, appearance, pour)
            }

            for (i in entries.lastIndex downTo 0) {
                val entry = entries[i]
                if (entry.size != size || !entry.matches(design, reading, appearance)) continue
                if (!entry.valid()) {
                    bytes -= entries.removeAt(i).bytes
                    break
                }
                if (i != entries.lastIndex) entries.add(entries.removeAt(i))
                return entry.bitmap
            }

            val entry = Entry(size, design, reading, appearance)
            if (entry.bytes <= MAX_BYTES) {
                while (entries.size >= MAX_ENTRIES || bytes + entry.bytes > MAX_BYTES) {
                    // A long size list can evict its own later hits. Serve this miss uncached
                    // when the oldest matching bitmap is still due in this widget's size order.
                    val oldest = entries.first()
                    if (oldest.matches(design, reading, appearance) &&
                        requestedSizes.indexOf(oldest.size) > requestedSizes.indexOf(size)
                    ) return entry.bitmap
                    bytes -= entries.removeAt(0).bytes
                }
                entries.add(entry)
                bytes += entry.bytes
            }
            return entry.bitmap
        }

        private companion object {
            const val MAX_ENTRIES = 8
            const val MAX_BYTES = 2 * 1024 * 1024
        }
    }

    private val mediumTypeface: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    private val lightAccents = mapOf(
        "classic" to 0xff713b11.toInt(),
        "orbit" to 0xff224f8f.toInt(),
        "ticket" to 0xff852947.toInt(),
        "away" to 0xff2268b9.toInt(),
        "sleep" to 0xff553786.toInt(),
    )

    private class Layout(
        private val canvas: Canvas,
        private val width: Float,
        private val height: Float,
        private val design: Design,
        private val reading: Reading,
        appearance: Appearance,
    ) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val body = min(width, height)
        private val inset = (body * .13f).coerceIn(5f, 19f)
        private val light = appearance.light
        private val ink = appearance.ink
        private val accent = if (appearance.custom != null) ink else if (light) lightAccents[design.id] ?: 0xff494952.toInt() else design.accent
        private val quiet = accent
        private val background = appearance.background
        private val minimal = appearance.minimal
        private val alpha = appearance.alpha
        private val value = if (reading.isFeed) reading.countFor(design)?.toString() ?: "—" else reading.value
        private val wide = width / height >= 1.45f
        private val tall = height / width >= 1.45f

        fun draw() {
            val radius = (body * .22f).coerceIn(7f, 24f)
            round(0f, 0f, width, height, radius, tint(background, alpha))
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, width, height), radius, radius, Path.Direction.CW) })
            if (!minimal) drawPattern()
            when {
                minimal || body < 94f -> compact()
                design.id in listOf("city", "trails", "equalizer") -> scene()
                design.id == "horizon" -> { landscape(); away() }
                reading.isFeed -> feed()
                design.id == "away" -> away()
                design.id == "sleep" -> sleep()
                design.id == "orbit" -> orbit()
                design.id == "signal" -> signal()
                design.id == "ticket" -> ticket()
                design.id == "terminal" -> terminal()
                else -> classic()
            }
            canvas.restore()
        }

        private fun drawPattern() {
            val faint = tint(accent, alpha / 12)
            when (design.id) {
                "classic" -> circle(width * .92f, height * .09f, body * .39f, faint)
                "signal" -> {
                    for (index in 1..4) {
                        val y = height * index / 5
                        round(0f, y, width, y + .75f, 0f, faint)
                    }
                }
                "orbit" -> {
                    ring(width, 0f, body * .42f, faint)
                    ring(width, 0f, body * .56f, faint)
                }
                "ticket" -> if (wide) {
                    round(width * .68f, 0f, width, height, 0f, faint)
                } else round(0f, height * .68f, width, height, 0f, faint)
                "terminal" -> {
                    var y = 3f
                    while (y < height) {
                        round(0f, y, width, y + .65f, 0f, faint)
                        y += 4f
                    }
                }
            }
        }

        private fun landscape() {
            val day = reading.away ?: return
            val progress = (day.now - day.start).toFloat() / (day.end - day.start)
            val x = inset + progress * (width - 2 * inset)
            val y = height * (if (body < 94f) .12f else .45f)
            circle(x, y, body*.072f, tint(accent, 55))
            circle(x, y, body*.047f, tint(accent, 185))
            repeat(3) { layer ->
                val ridge = Path().apply {
                    moveTo(0f,height)
                    for (i in 0..32) {
                        val hill = kotlin.math.sin(i*.25f + layer*2.4f) + kotlin.math.cos(i*.53f)
                        lineTo(i*width/32, height*(.75f + layer*.095f + .052f*hill))
                    }
                    lineTo(width, height); close()
                }
                paint.color = tint(accent, 28 + 13*layer)
                canvas.drawPath(ridge, paint)
            }
        }

        private fun scene() {
            val label = when (design.id) {
                "city" -> "Unlocks today"
                "equalizer" -> "All feeds"
                else -> "Sleep estimate"
            }
            val left = body*.095f
            val space = width - 2*left
            val heading = if (value == "—") reading.label else if (reading.isSleep) "Sleep" else label
            val limit = if (design.id == "trails") space - .34f * body else space
            lineText(heading, width / 2, height*.19f, body*.115f, limit, ink, center = true)
            number(width / 2, height*.36f, body*.25f, space, center = true)
            if (design.id == "trails") {
                val x = width-left-body*.09f
                circle(x,height*.19f,body*.081f,accent)
                circle(x+body*.033f,height*.166f,body*.068f,tint(background,alpha))
                repeat(42) { i ->
                    circle((i*43%101)/101f*width, (.53f + (i*31%67)/150f)*height,
                        body*(.003f+i%3*.002f), tint(accent,120))
                }
                val sleep = reading.sleep ?: return
                val span = (sleep.wakeTime-sleep.bedtime).coerceAtLeast(1)
                for (period in sleep.periods) {
                    val start = (period.bedtime-sleep.bedtime).toFloat()/span
                    val end = (period.wakeTime-sleep.bedtime).toFloat()/span
                    repeat(3) { lane ->
                        val path = Path()
                        for (i in 0..50) {
                            val t = start + (end-start)*i/50
                            val px = left+space*t
                            val py = height*(.82f + lane*.055f - .25f*kotlin.math.sin(Math.PI*t).toFloat())
                            if (i == 0) path.moveTo(px,py) else path.lineTo(px,py)
                            if (i == 50) circle(px,py,body*.018f,accent)
                        }
                        paint.color = tint(accent,225-lane*67)
                        paint.strokeWidth = body*.012f
                        paint.style = Paint.Style.STROKE
                        canvas.drawPath(path,paint)
                        paint.style = Paint.Style.FILL
                    }
                }
                return
            }
            val city = design.id == "city"
            val values = reading.buckets
            val peak = (values.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1)
            val dx = space / values.size.coerceAtLeast(1)
            values.forEachIndexed { i, count ->
                if (count == null) return@forEachIndexed
                val x = left + dx*i
                val levels = kotlin.math.ceil(count*10f/peak).toInt()
                val dy = height*.039f
                val color = if (city) accent else FeedSource.entries[i].ink
                val floor = height*.92f
                if (city) {
                    round(x,floor-levels*dy,x+dx*.91f,height,0f,tint(ink,48))
                    repeat(levels) { j ->
                        repeat(3) { k ->
                            val window = x+dx*(.10f+k*.26f)
                            val y = floor-(j+1)*dy+dy*.18f
                            round(window,y,window+dx*.14f,y+dy*.53f,0f,
                                if ((count+j*7+k*3)%5 < 3) color else tint(background,190))
                        }
                    }
                } else {
                    repeat(levels) { j ->
                        val y = floor-(j+1)*dy
                        round(x,y,x+dx*.86f,y+dy*.74f,body*.005f,tint(color,255-j*9))
                    }
                }
                if (count == 0) round(x,floor,x+dx*.86f,floor+dy*.3f,0f,tint(ink,110))
            }
        }

        private fun feed() {
            val space = width - 2 * inset
            val labelSize = (body * .14f).coerceIn(6f, 14f)
            lineText(design.title, width / 2, height * .23f, labelSize, space, accent, center = true)
            number(width / 2, height * .49f, body * .39f, space, center = true)
            val source = FeedSource.entries.firstOrNull { it.name == design.id }
            val label = if (reading.label == "Tracking off") reading.label else "Seen today"
            lineText(label, width / 2, height * .79f, labelSize, space, ink, center = true)
            if (minimal) return
            val totals = reading.buckets
            val sum = totals.filterNotNull().sum()
            var left = inset
            FeedSource.entries.forEach { feed ->
                val fraction = if (sum == 0) 1f / FeedSource.entries.size else (totals.getOrNull(feed.ordinal) ?: 0).toFloat() / sum
                val end = left + fraction * space
                if (end - left > 1) {
                    val color = if (source == null || source == feed) feed.ink else tint(accent, 55)
                    round(left, height * .86f, end - 1f, height * .90f, 1f, if (sum == 0) tint(quiet, 50) else color)
                }
                left = end
            }
        }

        private fun away() {
            val pad = body * .09f
            val span = width - 2 * pad
            val day = reading.away
            val top = height * .09f
            val bottom = height * .30f
            val radius = body * .045f
            if (!minimal) {
                round(pad, top, width - pad, bottom, radius, tint(ink, 24))
                if (day != null) {
                    fun x(time: Long) = pad + span * ((time - day.start).toFloat() / (day.end - day.start))
                    canvas.save()
                    canvas.clipPath(Path().apply {
                        addRoundRect(RectF(pad, top, width - pad, bottom), radius, radius, Path.Direction.CW)
                    })
                    for (period in day.periods) {
                        val left = x(period.start)
                        val right = maxOf(left + body * .018f, x(period.end))
                        round(left, top, right, bottom, body * .03f, accent)
                    }
                    canvas.restore()
                    val marker = x(day.now)
                    if (day.periods.isNotEmpty() && design.id != "horizon") circle(marker, height * .45f, body * .023f, ink)
                }
                for (tick in 0..4) {
                    val x = pad + span * tick / 4
                    round(x - .6f, height * .34f, x + .6f, height * .38f, 0f, tint(ink, 130))
                }
            }
            val available = span
            lineText("Away", width / 2, height * .66f, body * .105f, available, tint(ink, 225), center = true)
            val baseline = height * (if (minimal) .70f else .88f)
            if (day == null) {
                lineText(reading.label, width / 2, baseline, body * .115f, available, ink, center = true)
            } else if (day.minutes > 0) {
                paint.typeface = Typeface.SERIF
                paint.textSize = body * (if (minimal) .26f else .18f)
                paint.color = ink
                val measured = paint.measureText(value)
                if (measured > available) paint.textSize *= available / measured
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(value, width / 2, baseline, paint)
            }
        }

        private fun sleep() {
            val labelSize = (body * .15f).coerceIn(6f, 13f)
            val mark = if (minimal) 0f else body * if (wide) .51f else .22f
            val x = if (wide) width - inset - mark else width - inset - mark * .8f
            val y = if (wide) (height - mark) / 2f else inset
            paint.color = accent
            val moon = Path().apply {
                moveTo(x + mark * .52f, y)
                cubicTo(x - mark * .28f, y + mark * .25f, x - mark * .03f, y + mark * 1.25f,
                    x + mark * .73f, y + mark * .92f)
                cubicTo(x + mark * .90f, y + mark * .85f, x + mark, y + mark * .75f,
                    x + mark, y + mark * .64f)
                cubicTo(x + mark * .57f, y + mark * .80f, x + mark * .24f, y + mark * .34f,
                    x + mark * .52f, y)
                close()
            }
            if (!minimal) canvas.drawPath(moon, paint)
            val available = width - 2 * inset - if (wide) mark + inset else 0f
            val middle = inset + available / 2
            val center = if (wide) height * .48f else height * .53f
            lineText(if (!wide && width < 210f) "Sleep" else "Sleep estimate", middle, height * .25f, labelSize,
                if (wide) available else available - 2 * mark, accent, center = true)
            number(middle, center, body * .29f, available, center = true)
            val periods = reading.sleep?.periods.orEmpty()
            if (periods.size > 1 && (wide || body >= 88f)) {
                periods.take(3).forEachIndexed { index, period ->
                    val baseline = height * .70f + index * labelSize * 1.2f
                    if (baseline <= height - 3f) lineText(period.interval, middle, baseline, labelSize * .88f, available, quiet, center = true)
                }
            } else {
                val label = when {
                    periods.isNotEmpty() && (wide || body >= 88f) -> periods.first().interval
                    periods.size > 1 -> "${periods.size} sleep periods"
                    periods.isNotEmpty() -> "Estimated"
                    reading.label == "Enable Usage Access" -> "Set up"
                    else -> reading.label
                }
                lineText(label, middle, height * .84f, labelSize * .88f, available, quiet, center = true)
            }
        }

        // Keep the primary reading and its identity together even on 1×4 and 4×1.
        private fun compact() {
            val label = when {
                value == "—" -> if (reading.label.startsWith("Enable")) "Set up" else reading.label
                reading.isSleep -> "Sleep"
                reading.isAway -> "Away"
                reading.isFeed -> when (design.id) {
                    "equalizer" -> "All feeds"
                    "InstagramPosts" -> "IG posts"
                    "Reddit" -> "Reddit"
                    else -> design.title
                }
                design.id == "terminal" -> "UNLOCKS"
                else -> "Unlocks"
            }
            val x = width / 2
            val y = height / 2
            val mono = design.id == "terminal"
            val span = width - inset * 2
            val ring = design.id == "orbit"
            val illustrated = design.id in listOf("city", "trails", "equalizer")
            if (illustrated && !minimal) {
                scene()
                return
            }
            if (design.id == "horizon" && !minimal) landscape()
            if (ring) orbitMark(x, y, body * .40f)
            val band = if (ring) body * .56f else span
            val size = if (ring) .31f else if (reading.isSleep || reading.isAway) .29f else .41f
            number(x, y - body * .09f, body * size, band, center = true, mono = mono)
            lineText(label, x, y + body * .24f, min(13f, body * .145f), band, accent, center = true, mono = mono)
            if (!minimal && value != "—" && maxOf(width, height) >= body * 2.9f) {
                val detail = when {
                    reading.isSleep -> reading.sleep?.interval
                    reading.isAway -> reading.away?.periods?.size?.let { if (it == 1) "1 break" else "$it breaks" }
                    reading.isFeed -> "Seen today"
                    mono -> "TODAY"
                    else -> null
                }
                if (detail != null) {
                    if (tall) lineText(detail, x, y + body * .51f, body * .12f, width * .91f, ink, center = true)
                    else lineText(detail, x, y + body * .405f, body * .12f, span, ink, center = true)
                }
            }
            if (!minimal && tall && design.id == "classic") lock(x - body * .12f, y - body * .66f, body * .24f)
            if (!minimal && design.id == "signal" && tall) chart(inset, width - inset, y + body * .34f, y + body * .70f)
            if (!minimal && design.id == "ticket") perforation(y + body * .11f, inset, width - inset, false)
        }

        private fun classic() {
            val iconSize = min(25f, body * .2f)
            lock((width - iconSize) / 2, inset, iconSize)
            val x = width / 2
            val bottom = height - inset
            val labelSize = min(12f, body * .14f)
            val numberTop = inset + iconSize + 3f
            val numberBottom = bottom - labelSize - 3f
            number(x, (numberTop + numberBottom) / 2f, min(body * .49f, numberBottom - numberTop), width - 2 * inset, center = true)
            readingLabel(x, bottom, labelSize, width - 2 * inset, quiet, center = true)
        }

        private fun orbit() {
            val cx = if (wide) width * .31f else width / 2f
            val cy = height / 2f
            val radius = body * .37f
            orbitMark(cx, cy, radius)
            number(cx, cy + if (wide) 0f else -body * .066f, body * .42f, body * .58f, center = true)
            val labelX = if (wide) width * .58f else cx
            val labelY = if (wide) cy + 4f else cy + body * .17f
            readingLabel(labelX, labelY, 10f, if (wide) width * .37f else radius * 1.6f, quiet, !wide)
        }

        private fun signal() {
            val plotRight = width - inset
            val plotLeft = if (wide) width * .51f else inset
            val plotBottom = height - inset - if (wide) 0f else 6f
            val plotTop = if (wide) inset else height * if (tall) .58f else .61f
            val numberX = if (wide) width * .26f else width / 2
            val labelSize = 10f
            val labelGap = 4f
            val readingBottom = if (wide) height - inset else plotTop - 5f
            val numberSize = min(body * .42f, readingBottom - inset - labelSize - labelGap)
            val readingTop = (inset + readingBottom - numberSize - labelSize - labelGap) / 2f
            val available = if (wide) width * .46f - inset else width - 2 * inset
            number(numberX, readingTop + numberSize / 2f, numberSize, available, center = true)
            readingLabel(numberX, readingTop + numberSize + labelGap + labelSize, labelSize, available, quiet, center = true)
            chart(plotLeft, plotRight, plotTop, plotBottom)
        }

        private fun ticket() {
            val split = if (wide) width * .68f else height * .72f
            round(0f, 0f, 4f, height, 2f, accent)
            perforation(split, inset, (if (wide) height else width) - inset, vertical = wide)
            number(if (wide) split / 2 else width / 2, height * if (wide) .54f else .39f, body * .57f,
                if (wide) split - 2 * inset else width - 2 * inset, center = true)
            readingLabel(if (wide) (split + width) / 2 else width / 2,
                if (wide) height * .61f else height - inset, 11f,
                if (wide) width - split - inset else width - 2 * inset, accent, center = true)
        }

        private fun terminal() {
            val labelSize = min(11f, body * .13f)
            lineText("UNLOCKS", width / 2, inset + labelSize, labelSize, width - 2 * inset, accent, center = true, mono = true)
            val centerY = if (tall) height * .58f else height * .53f
            number(width / 2, centerY, body * .45f, width - 2 * inset, center = true, mono = true)
            val label = if (reading.count == null) "SET UP" else "TODAY"
            lineText(label, width / 2, height - inset, labelSize, width - 2 * inset - 8f, quiet, center = true, mono = true)
            round(width - inset - 5f, height - inset - 7f, width - inset, height - inset, 1f, accent)
        }

        private fun orbitMark(cx: Float, cy: Float, radius: Float) {
            ring(cx, cy, radius, tint(accent, 140))
            ring(cx, cy, radius * .84f, tint(accent, 62))
            circle(cx, cy - radius, maxOf(1.5f, radius * .075f), accent)
        }

        private fun chart(left: Float, right: Float, top: Float, bottom: Float) {
            if (reading.buckets.isEmpty()) return
            val peak = maxOf(1, reading.buckets.filterNotNull().maxOrNull() ?: 1)
            val slot = (right - left) / reading.buckets.size
            val labelSize = min(7f, slot * .9f)
            val floor = bottom - labelSize - 3f
            val chartHeight = (floor - top).coerceAtLeast(0f)
            val today = java.time.LocalDate.now()
            val locale = java.util.Locale.getDefault()
            reading.buckets.forEachIndexed { i, count ->
                val x = left + i * slot
                val color = if (i == reading.buckets.lastIndex) ink else tint(accent, 150)
                when {
                    count == null -> lineText("–", x + slot * .34f, floor, labelSize, slot, tint(accent, 110), center = true)
                    count == 0 -> circle(x + slot * .34f, floor, .8f, color)
                    else -> {
                        val barHeight = chartHeight * (chartFraction(count, peak) ?: 0f)
                        round(x, floor - barHeight, x + slot * .68f, floor, min(1.5f, barHeight / 2), color)
                    }
                }
                val day = today.minusDays((reading.buckets.lastIndex - i).toLong())
                lineText(day.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, locale),
                    x + slot * .34f, bottom, labelSize, slot, color, center = true)
            }
        }

        private fun perforation(position: Float, start: Float, end: Float, vertical: Boolean) {
            paint.color = tint(accent, 130)
            paint.strokeWidth = 1f
            var offset = start
            while (offset < end) {
                val stop = min(offset + 3f, end)
                if (vertical) canvas.drawLine(position, offset, position, stop, paint)
                else canvas.drawLine(offset, position, stop, position, paint)
                offset += 6f
            }
        }

        private fun lock(x: Float, y: Float, size: Float) {
            circle(x + size / 2, y + size / 2, size / 2, tint(accent, 40))
            val left = x + size * .27f
            val top = y + size * .43f
            paint.color = accent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, size * .065f)
            canvas.drawRoundRect(left, top, left + size * .48f, top + size * .35f, 1.25f, 1.25f, paint)
            canvas.drawArc(left + size * .08f, y + size * .21f, left + size * .39f, y + size * .53f,
                180f, 185f, false, paint)
            paint.style = Paint.Style.FILL
        }

        private fun number(x: Float, y: Float, size: Float, maxWidth: Float, center: Boolean = false, mono: Boolean = false) {
            paint.typeface = if (mono) Typeface.MONOSPACE else mediumTypeface
            paint.color = ink
            paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
            paint.textSize = size
            val measured = paint.measureText(value)
            if (measured > maxWidth && measured > 0) paint.textSize *= maxWidth / measured
            canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
        }

        private fun readingLabel(x: Float, baseline: Float, size: Float, maxWidth: Float, color: Int,
            center: Boolean = false) {
            val fallback = when (reading.label) {
                "Enable Usage Access" -> "Set up"
                "Unlock count unavailable" -> "Unavailable"
                else -> "Unlocks"
            }
            lineText(reading.label, x, baseline, size, maxWidth, color, center, fallback = fallback)
        }

        private fun lineText(text: String, x: Float, baseline: Float, size: Float, maxWidth: Float, color: Int,
            center: Boolean = false, mono: Boolean = false, fallback: String = text) {
            paint.typeface = if (mono) Typeface.MONOSPACE else Typeface.DEFAULT
            paint.color = color
            paint.textSize = size
            paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
            val label = if (paint.measureText(text) <= maxWidth) text else fallback
            val measured = paint.measureText(label)
            if (measured > maxWidth && maxWidth > 0) paint.textSize *= maxWidth / measured
            canvas.drawText(label, x, baseline, paint)
        }

        private fun ring(x: Float, y: Float, radius: Float, color: Int) {
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.3f
            canvas.drawCircle(x, y, radius, paint)
            paint.style = Paint.Style.FILL
        }

        private fun circle(x: Float, y: Float, radius: Float, color: Int) {
            paint.color = color
            canvas.drawCircle(x, y, radius, paint)
        }

        private fun round(left: Float, top: Float, right: Float, bottom: Float, radius: Float, color: Int) {
            paint.color = color
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)
        }

        private fun tint(color: Int, alpha: Int) = (color and 0x00ffffff) or (alpha shl 24)
    }
}
