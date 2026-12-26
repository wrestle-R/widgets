package com.widgets.gallery

import android.graphics.*
import androidx.core.graphics.ColorUtils
import java.util.Locale
import kotlin.math.*

// Keep drawn actions aligned with water_widget.xml at every aspect ratio.
// The top quarter is reserved for the two independent RemoteViews hit targets.
internal class WaterArt(
    private val c: Canvas, private val w: Float, private val h: Float,
    private val id: String, private val water: Water, private val style: Appearance,
    private val pour: Pour? = null,
) {
    private companion object {
        private data class HalftoneKey(
            val step: Int,
            val top: Int,
            val depth: Int,
            val waveShift: Int,
            val startJ: Int,
            val endJ: Int,
            val endI: Int,
            val color0: Int,
            val color1: Int,
            val color2: Int,
            val color3: Int,
        )

        val heavyTypeface: Typeface = Typeface.create(Typeface.DEFAULT, 950, false)
        val halftoneMatrix: FloatArray = intArrayOf(
            0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5
        ).let { raw -> FloatArray(raw.size) { raw[it] / 16f } }
        val fishGrid = listOf(
            "        rr  ", "r     rrrro ", "rr  rrooooor", " rrrooooobor",
            " rroooooooww", "rr  oowwwww ", "r     rr    "
        )
        private val halftoneCacheLock = Any()
        private var cachedHalftoneKey: HalftoneKey? = null
        private var cachedHalftone: Bitmap? = null
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val b = min(w, h)
    private val pixel = id == "ocean"
    private val classic = pixel && style.light && style.color == WidgetColor.Neutral && style.custom == null
    private val paper = if (classic) 0xfff6df48.toInt() else style.background
    private val ink = if (classic) 0xff0b2156.toInt() else style.ink
    private val sea = if (classic) 0xff204fba.toInt() else if (style.darkInk) 0xff0564be.toInt() else 0xff1169f5.toInt()
    private val foam = if (style.darkInk || classic) Color.WHITE else 0xff75f8ff.toInt()
    private val underwater = if (classic) paper else Color.WHITE
    private val t = pour?.progress() ?: 1f
    private val drain = pour?.undo == true
    private val amount = pour?.level(t)?.roundToInt() ?: water.ml
    private val fraction = (amount.toFloat() / water.goal).coerceAtMost(1f)
    private val phase = t * 18f
    private val energy = sin(min(1f, t * 2.5f) * 1.57f) * (1 - t)
    private val base = .91f - fraction * .545f
    private val compact = w < 112 || h < 90
    private val detailed = b >= 165f

    private fun text(label: String, x: Float, y: Float, size: Float, maxWidth: Float, color: Int, center: Boolean = false) {
        p.textSize = size
        p.textSize *= min(1f, maxWidth / p.measureText(label).coerceAtLeast(1f))
        p.color = color
        p.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        c.drawText(label, x, y - (p.ascent() + p.descent()) / 2, p)
    }

    fun draw() {
        val radius = b * .103f
        c.save()
        c.clipPath(Path().apply { addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW) })
        c.drawColor(ColorUtils.setAlphaComponent(paper, style.alpha))
        when (id) {
            "liquid", "ocean" -> waves()
            "glasses" -> glasses()
            "waterOrbit" -> orbit()
            else -> minimal()
        }
        text(if (compact) "Water" else "Today", w * .065f, h * (if (!detailed) .13f else .095f), b * (if (compact) .10f else .066f), w * .29f, ink)
        if (detailed) text(water.status, w * .065f, h * .175f, b * .049f, w * .31f, ink)
        val r = b * (if (compact) .088f else .068f)
        p.color = ColorUtils.setAlphaComponent(ink, if (water.ml == 0) 13 else 29)
        c.drawCircle(.465f * w, .128f * h, r, p)
        p.color = ColorUtils.setAlphaComponent(ink, if (water.ml == 0) 100 else 255)
        p.style = Paint.Style.STROKE
        p.strokeWidth = b * (if (compact) .015f else .009f)
        p.strokeCap = Paint.Cap.ROUND
        c.save()
        c.translate(.465f * w, .128f * h)
        c.drawPath(Path().apply {
            moveTo(-r*.38f, 0f); lineTo(-r*.11f, -r*.28f)
            moveTo(-r*.38f, 0f); lineTo(-r*.11f, r*.24f)
            moveTo(-r*.38f, 0f); lineTo(r*.12f, 0f)
            cubicTo(r*.52f, 0f, r*.48f, r*.46f, 0f, r*.46f)
        }, p)
        c.restore()
        p.style = Paint.Style.FILL
        p.color = ink
        c.drawRoundRect(.56f*w, .062f*h, .94f*w, .194f*h, r, r, p)
        text(if (compact) "+" else "+ ${water.serving} ml", .75f*w, .127f*h, b * (if (compact) .15f else .067f), .31f*w, paper, true)
        if (pixel && pour?.celebrate == true && t in .36f.. .94f) fish((t - .36f) / .58f)
        c.restore()
    }

    private fun surface(x: Float): Float {
        val d = x - .75f
        val ripple = sin(x * 7f - phase) * .07f + sin(x * 15f - phase * 1.4f) * .026f
        val vortex = if (drain) .39f * sin(PI.toFloat() * min(1f, t * 1.7f)) * exp(-abs(d) * 26f) else 0f
        return h * (base + vortex + energy * ripple + .009f * sin(x * 8f))
    }

    private fun waves() {
        val step = b / 86f
        val path = Path().apply {
            moveTo(0f, h)
            for (i in 0..ceil(w / step).toInt()) {
                val x = i * step
                val y = surface(x / w)
                if (pixel) {
                    val row = (y / step).roundToInt() * step
                    lineTo(x, row); lineTo(x + step, row)
                } else lineTo(x, y)
            }
            lineTo(w, h); close()
        }
        fun digits(color: Int) {
            val label = if (pixel) String.format(Locale.US, "%.2f", amount / 1000.0) else "${(fraction * 100).roundToInt()}%"
            val display = if (pixel) "$label L" else label
            val size = min(.26f * b, w * 1.04f / label.length)
            p.textSize = size
            p.typeface = heavyTypeface
            p.textAlign = Paint.Align.LEFT
            p.color = color
            var digitsWidth = 0f
            for (idx in label.indices) digitsWidth += p.measureText(label, idx, idx + 1)
            p.textSize = size * .38f
            val totalWidth = digitsWidth + if (pixel) p.measureText(" L") else 0f
            val center = if (pixel && detailed) .42f else .5f
            var x = (w * center - totalWidth / 2).coerceAtLeast(.025f * w)
            for (idx in display.indices) {
                val char = display[idx]
                val small = char == 'L' || char == ' '
                p.textSize = if (small) size * .38f else size
                val dx = p.measureText(display, idx, idx + 1)
                val y = surface((x + dx * .5f) / w).coerceIn(.31f * h, .885f * h)
                c.save()
                c.rotate(energy * 19 * sin(x / w * 8 - phase), x + dx * .5f, y)
                if (color == underwater) {
                    p.setShadowLayer(b * .012f, 0f, 0f, 0xff061b57.toInt())
                }
                c.drawText(display, idx, idx + 1, x, y + size * .35f, p)
                c.restore()
                p.clearShadowLayer()
                x += dx
            }
            p.typeface = Typeface.DEFAULT_BOLD
        }
        digits(ink)
        c.save()
        c.clipPath(path)
        val palette = intArrayOf(if (classic) 0xff4799e3.toInt() else 0xff81dffc.toInt(), sea, 0xff153995.toInt(), 0xff0b1c4c.toInt())
        val top = h * base
        val depth = max(.15f*h, h - top)
        if (pixel) {
            // Ordered halftone, offset in horizontal bands as the crest rolls.
            val startJ = max(0, ((top - .115f * h) / step).toInt())
            val endJ = ceil(h / step).toInt()
            val endI = ceil(w / step).toInt()
            val waveShift = phase * energy
            drawHalftone(startJ, endJ, endI, step, top, depth, waveShift, palette, pour == null)
        } else {
            p.shader = LinearGradient(0f, top, 0f, h, sea, palette.last(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
        }
        digits(underwater)
        c.restore()
        p.style = Paint.Style.STROKE
        p.strokeWidth = step * .95f
        p.color = foam
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        if (pixel && detailed) for (i in 1..8) {
            val y = h * (.91f - .545f * i / 8)
            val submerged = y >= surface(.92f)
            val color = if (submerged) underwater else ink
            if (submerged) p.setShadowLayer(b * .012f, 0f, 0f, 0xff061b57.toInt())
            p.color = color
            c.drawRect(w * (if (i%2 == 0) .897f else .923f), y-step*.35f, w*.96f, y+step*.35f, p)
            if (i%2 == 0) {
                val mark = (water.goal * i / 8000.0).toString().removeSuffix(".0")
                if (i == 8) {
                    p.clearShadowLayer()
                    p.color = paper
                    c.drawRoundRect(.755f*w, y-.032f*b, .895f*w, y+.032f*b, step, step, p)
                    text("$mark L", .825f*w, y, .055f*b, .135f*w, ink, true)
                } else text(mark, .825f*w, y, .052f*b, .135f*w, color, true)
            }
            p.clearShadowLayer()
        }
        if (pixel && !drain && t < .32f) {
            val end = surface(.75f)
            for (i in 0..30) {
                val f = i / 30f
                if (f > t * 11 || f < (t - .23f) * 12) continue
                val x = .75f*w + step * sin(i + phase * 6)
                val y = .19f*h + (end - .19f*h)*f
                p.color = foam
                c.drawRect(x-step*2, y, x+step*2, y + h*.03f, p)
                p.color = palette[i%2]
                c.drawRect(x-step, y, x+step, y+h*.03f, p)
            }
        }
        if (t in .08f.. .51f) repeat(42) { i ->
            val f = ((t - .08f)*3.5f - (i%9)*.041f).coerceIn(0f, 1f)
            val x = .75f*w + b * sin(i*17f) * f * .25f
            val y = surface(.75f) - b * f * (1-f) * (.27f + i%5 * .15f)
            p.color = if (i%3 == 0) foam else palette[i%2]
            if (f > 0 && f < 1) c.drawRect(x,y,x+step,y+step,p)
        }
    }

    private fun drawHalftone(
        startJ: Int,
        endJ: Int,
        endI: Int,
        step: Float,
        top: Float,
        depth: Float,
        waveShift: Float,
        palette: IntArray,
        cacheable: Boolean,
    ) {
        if (!cacheable) {
            val grid = createHalftoneBitmap(startJ, endJ, endI, step, top, depth, waveShift, palette)
            drawHalftoneBitmap(grid, startJ, endJ, endI, step, recycle = true)
            return
        }
        val key = HalftoneKey(
            step.toRawBits(), top.toRawBits(), depth.toRawBits(), waveShift.toRawBits(),
            startJ, endJ, endI, palette[0], palette[1], palette[2], palette[3],
        )
        synchronized(halftoneCacheLock) {
            if (key == cachedHalftoneKey) {
                drawHalftoneBitmap(requireNotNull(cachedHalftone), startJ, endJ, endI, step, recycle = false)
                return
            }
        }
        val created = createHalftoneBitmap(startJ, endJ, endI, step, top, depth, waveShift, palette)
        synchronized(halftoneCacheLock) {
            val grid = if (key == cachedHalftoneKey) {
                created.recycle()
                requireNotNull(cachedHalftone)
            } else {
                cachedHalftone?.recycle()
                cachedHalftoneKey = key
                created.also { cachedHalftone = it }
            }
            drawHalftoneBitmap(grid, startJ, endJ, endI, step, recycle = false)
        }
    }

    private fun createHalftoneBitmap(
        startJ: Int,
        endJ: Int,
        endI: Int,
        step: Float,
        top: Float,
        depth: Float,
        waveShift: Float,
        palette: IntArray,
    ): Bitmap {
        val cols = endI + 1
        val rows = (endJ - startJ + 1).coerceAtLeast(1)
        val pixels = IntArray(cols * rows)
        var offset = 0
        for (j in startJ..endJ) {
            val y = j * step
            val band = (y - top) / depth * 3.5f
            val jRow = (j and 3) shl 2
            val jSin1 = j * .07f + waveShift
            val jSin2 = j * .27f
            for (i in 0..endI) {
                val v = band + .52f * sin(i * .09f + jSin1) + .33f * sin(jSin2 - i * .16f)
                val index = (v + halftoneMatrix[(i and 3) + jRow]).toInt().coerceIn(0, 3)
                pixels[offset++] = palette[index]
            }
        }
        return Bitmap.createBitmap(pixels, cols, rows, Bitmap.Config.ARGB_8888)
    }

    private fun drawHalftoneBitmap(
        grid: Bitmap,
        startJ: Int,
        endJ: Int,
        endI: Int,
        step: Float,
        recycle: Boolean,
    ) {
        val cols = endI + 1
        val prevFilter = p.isFilterBitmap
        val prevAa = p.isAntiAlias
        try {
            p.isFilterBitmap = false
            p.isAntiAlias = false
            c.drawBitmap(grid, null, RectF(0f, startJ * step, cols * step, (endJ + 1) * step), p)
        } finally {
            p.isFilterBitmap = prevFilter
            p.isAntiAlias = prevAa
            if (recycle) grid.recycle()
        }
    }

    private fun fish(f: Float) {
        val s = b*.017f
        c.save()
        c.translate(w*(f*1.2f-.1f), h*(.68f - .51f*sin(f*PI).toFloat()))
        c.rotate(-65f*cos(f*PI).toFloat())
        fishGrid.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                p.color = when (ch) {
                    'r' -> 0xffd2311b.toInt()
                    'o' -> 0xffff6727.toInt()
                    'w' -> Color.WHITE
                    'b' -> Color.BLACK
                    else -> return@forEachIndexed
                }
                c.drawRect((x - 6) * s, (y - 3) * s, (x - 5) * s, (y - 2) * s, p)
            }
        }
        c.restore()
    }

    private fun minimal() {
        text("$amount ml", .5f*w, .535f*h, .29f*b, .86f*w, ink, true)
        p.color = ColorUtils.setAlphaComponent(ink, 45)
        c.drawRoundRect(.07f*w,.76f*h,.93f*w,.79f*h,b,b,p)
        p.color = ink
        c.drawRoundRect(.07f*w,.76f*h,(.07f+.86f*fraction)*w,.79f*h,b,b,p)
        if (!compact) text("of ${water.goal} ml", .5f*w, .88f*h, .067f*b, .86f*w, ink, true)
    }

    private fun orbit() {
        val r = b*.28f
        p.style = Paint.Style.STROKE
        p.strokeWidth = b*.055f
        p.color = ColorUtils.setAlphaComponent(ink, 40)
        c.drawCircle(w*.5f,h*.595f,r,p)
        p.color = if (style.custom != null) ink else sea
        p.strokeCap = Paint.Cap.ROUND
        c.drawArc(w*.5f-r,h*.595f-r,w*.5f+r,h*.595f+r,-90f,360*fraction,false,p)
        p.style = Paint.Style.FILL
        text("$amount ml", w*.5f,h*.595f,b*.12f,b*.45f,ink,true)
        if (h >= 2.9f * w) text("of ${water.goal} ml", w*.5f, h*.595f + b*.51f, b*.12f, w*.9f, ink, true)
        if (w >= 2.9f * h) {
            text("Goal", w*.25f, h*.59f, b*.13f, w*.3f, ink, true)
            text("${water.goal} ml", w*.75f, h*.59f, b*.13f, w*.3f, ink, true)
        }
    }

    private fun glasses() {
        val n = ceil(water.goal.toFloat()/water.serving).toInt()
        val cols = ceil(sqrt(n * w / h * 1.4f)).toInt().coerceIn(1,n)
        val rows = (n+cols-1)/cols
        val dx = w*.88f/cols
        val dy = h*.48f/rows
        val s = min(dx,dy)*.8f
        repeat(n) { i ->
            val rowSize = min(cols, n - i / cols * cols)
            val x = (w - rowSize * dx) / 2 + (i%cols+.5f)*dx
            val y = h*.26f + (i/cols+.5f)*dy
            val capacity = min(water.serving,water.goal-i*water.serving)
            val fill = ((amount-i*water.serving).toFloat()/capacity).coerceIn(0f,1f)
            val glass = Path().apply {
                moveTo(x-s*.42f,y-s*.5f); lineTo(x+s*.42f,y-s*.5f)
                lineTo(x+s*.3f,y+s*.5f); lineTo(x-s*.3f,y+s*.5f); close()
            }
            p.color = ColorUtils.setAlphaComponent(ink, 48)
            c.drawPath(glass,p)
            c.save()
            c.clipPath(glass)
            p.color = if (style.custom != null) ink else sea
            c.drawRect(x-s,y+s*(.5f-fill),x+s,y+s,p)
            c.restore()
        }
        text(if (compact) "$amount ml" else "$amount / ${water.goal} ml",w*.5f,h*.85f,b*.106f,w*.85f,ink,true)
    }
}
