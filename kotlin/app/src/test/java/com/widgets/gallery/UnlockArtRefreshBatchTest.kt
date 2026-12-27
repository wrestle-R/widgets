package com.widgets.gallery

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.SizeF
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnlockArtRefreshBatchTest {
    private data class Request(
        val size: SizeF,
        val design: Design,
        val reading: Reading,
        val appearance: Appearance,
    )

    @Test
    fun reusesOnlyIdenticalStaticArtwork() {
        val batch = UnlockArt.RefreshBatch()
        val size = SizeF(72f, 72f)
        val design = Design("classic", "Classic", "sample", 0xff60bbff.toInt())
        val reading = Reading.sample
        val appearance = Appearance(design = "classic")
        val rendered = mutableListOf<Bitmap>()
        try {
            val first = batch.render(size, design, reading, appearance).also(rendered::add)
            val duplicate = batch.render(size, design.copy(), reading, appearance.copy())
            assertSame(first, duplicate)
            assertFalse(first.isMutable)

            val direct = UnlockArt.bitmap(size, design, reading, appearance).also(rendered::add)
            assertArrayEquals(pixels(direct), pixels(first))

            val changedSize = batch.render(SizeF(73f, 72f), design, reading, appearance).also(rendered::add)
            assertNotSame(first, changedSize)
            val changedTheme = batch.render(size, design, reading, appearance.copy(light = true)).also(rendered::add)
            assertNotSame(changedSize, changedTheme)
            val changedReading = batch.render(size, design, reading.copy(count = 86), appearance).also(rendered::add)
            assertNotSame(changedTheme, changedReading)

            val signal = design.copy(id = "signal")
            val signalFirst = batch.render(size, signal, reading, appearance).also(rendered::add)
            val signalSecond = batch.render(size, signal, reading, appearance).also(rendered::add)
            assertNotSame(signalFirst, signalSecond)

            val water = Water(1250)
            val waterReading = water.reading()
            val waterDesign = design.copy(id = "ocean")
            val pour = Pour(water, Water(1500), started = SystemClock.uptimeMillis() + 5000)
            val frameOne = batch.render(size, waterDesign, waterReading, appearance, pour).also(rendered::add)
            val frameTwo = batch.render(size, waterDesign, waterReading, appearance, pour).also(rendered::add)
            assertNotSame(frameOne, frameTwo)
        } finally {
            rendered.forEach(Bitmap::recycle)
        }
    }

    private val classic = Request(
        SizeF(108f, 108f),
        Design("classic", "Classic", "sample", 0xff60bbff.toInt()),
        Reading.sample,
        Appearance(design = "classic"),
    )

    private fun UnlockArt.RefreshBatch.draw(request: Request): Bitmap =
        render(request.size, request.design, request.reading, request.appearance)

    @Test
    fun interleavedRequestsReuseOnlyMatchingArtwork() {
        val batch = UnlockArt.RefreshBatch()
        val requests = listOf(
            classic,
            classic.copy(size = SizeF(248f, 138f)),
            classic.copy(appearance = classic.appearance.copy(light = true)),
            classic.copy(design = classic.design.copy(accent = 0xffff0000.toInt())),
            classic.copy(reading = classic.reading.copy()),
            // Same output dimensions, opposite sides of the compact layout threshold.
            classic.copy(size = SizeF(93.99f, 100f)),
            classic.copy(size = SizeF(94f, 100f)),
        )
        val images = requests.map { batch.draw(it) }
        try {
            requests.forEachIndexed { i, request ->
                for (j in 0 until i) assertNotSame(images[j], images[i])
                assertSame(images[i], batch.draw(request))
                val direct = render(request)
                try {
                    assertArrayEquals(pixels(direct), pixels(images[i]))
                } finally {
                    direct.recycle()
                }
            }
        } finally {
            images.forEach(Bitmap::recycle)
        }
    }

    @Test
    fun repeatedSizeListsReuseTheTailWithinBothCacheLimits() {
        fun checkReuse(sizes: List<SizeF>, retained: Int) {
            val batch = UnlockArt.RefreshBatch()
            fun draw() = sizes.map { size ->
                batch.render(size, classic.design, classic.reading, classic.appearance, requestedSizes = sizes)
            }
            val first = draw()
            val second = draw()
            try {
                for (i in sizes.indices) {
                    if (i < sizes.size - retained) assertNotSame(first[i], second[i])
                    else assertSame(first[i], second[i])
                    assertArrayEquals(pixels(first[i]), pixels(second[i]))
                }
            } finally {
                (first + second).distinct().forEach(Bitmap::recycle)
            }
        }
        checkReuse(List(16) { SizeF(60f + it, 72f) }, retained = 8)
        checkReuse(List(3) { SizeF(200f + it, 200f + it) }, retained = 2)
    }

    @Test
    fun byteBudgetEvictsLeastRecentWithoutRecyclingRemoteViewsArtwork() {
        val batch = UnlockArt.RefreshBatch()
        fun large(side: Float) = classic.copy(size = SizeF(side, side))
        // Each 440 x 440 allocation needs 774,400 bytes. Only two fit within 2 MiB.
        val first = batch.draw(large(200f))
        val second = batch.draw(large(210f))
        val original = pixels(second)
        assertSame(first, batch.draw(large(200f)))
        val third = batch.draw(large(220f))
        assertSame(first, batch.draw(large(200f)))
        val replacement = batch.draw(large(210f))
        try {
            assertNotSame(second, replacement)
            assertArrayEquals(original, pixels(second))
            assertArrayEquals(original, pixels(replacement))
        } finally {
            listOf(first, second, third, replacement).forEach(Bitmap::recycle)
        }
    }

    @Test
    fun tinySizesAreAlsoBoundedByEntryCount() {
        val batch = UnlockArt.RefreshBatch()
        val requests = (32..40).map { classic.copy(size = SizeF(it.toFloat(), 32f)) }
        val images = requests.map { batch.draw(it) }
        val replacement = batch.draw(requests.first())
        try {
            assertNotSame(images.first(), replacement)
            assertSame(images.last(), batch.draw(requests.last()))
        } finally {
            images.forEach(Bitmap::recycle)
            replacement.recycle()
        }
    }

    @Test
    @Config(sdk = [28, 35])
    fun damagedOrRecycledArtworkIsRenderedAgain() {
        val batch = UnlockArt.RefreshBatch()
        val first = batch.draw(classic)
        val expected = pixels(first)
        if (first.isMutable) first.eraseColor(0) else first.recycle()
        val replacement = batch.draw(classic)
        assertArrayEquals(expected, pixels(replacement))
        replacement.recycle()
        val last = batch.draw(classic)
        try {
            assertArrayEquals(expected, pixels(last))
        } finally {
            if (!first.isRecycled) first.recycle()
            last.recycle()
        }
    }

    @Test
    fun sleepLabelsFollowTimeZoneAndLocaleWithinOneBatch() {
        val previous = TimeZone.getDefault()
        val format = Locale.getDefault(Locale.Category.FORMAT)
        val batch = UnlockArt.RefreshBatch()
        val sleep = classic.copy(
            design = classic.design.copy(id = "sleep"),
            reading = classic.reading.copy(isSleep = true, sleep = SleepEstimate(0L, 28_800_000L)),
        )
        val images = mutableListOf<Bitmap>()
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US)
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val first = batch.draw(sleep).also(images::add)
            assertSame(first, batch.draw(sleep))
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
            val updated = batch.draw(sleep).also(images::add)
            assertNotSame(first, updated)
            assertArrayEquals(pixels(render(sleep).also(images::add)), pixels(updated))
            Locale.setDefault(Locale.Category.FORMAT, Locale.FRANCE)
            val localized = batch.draw(sleep).also(images::add)
            assertNotSame(updated, localized)
            assertArrayEquals(pixels(render(sleep).also(images::add)), pixels(localized))
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, format)
            TimeZone.setDefault(previous)
            images.forEach(Bitmap::recycle)
        }
    }

    @Test
    fun concurrentDuplicatesShareUnmodifiedPixels() {
        val request = Request(
            SizeF(72f, 72f),
            Design("classic", "Classic", "sample", 0xff60bbff.toInt()),
            Reading.sample,
            Appearance(design = "classic"),
        )
        val expectedBitmap = render(request)
        val expected = pixels(expectedBitmap)
        expectedBitmap.recycle()
        val batch = UnlockArt.RefreshBatch()
        val ready = CountDownLatch(4)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (0 until 4).map {
                pool.submit<List<Bitmap>> {
                    ready.countDown()
                    start.await()
                    List(8) { batch.render(request.size, request.design, request.reading, request.appearance) }
                }
            }
            ready.await()
            start.countDown()
            val results = jobs.flatMap { it.get() }
            results.forEach { assertArrayEquals(expected, pixels(it)) }
            results.forEach { assertSame(results.first(), it) }
            results.first().recycle()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun render(request: Request): Bitmap =
        UnlockArt.bitmap(request.size, request.design, request.reading, request.appearance)

    private fun pixels(bitmap: Bitmap): IntArray =
        IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
}
