package com.widgets.gallery

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.SizeF
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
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
