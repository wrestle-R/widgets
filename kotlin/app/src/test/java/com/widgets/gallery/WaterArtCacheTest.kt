package com.widgets.gallery

import android.graphics.Bitmap
import android.util.SizeF
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaterArtCacheTest {
    private data class Request(val size: SizeF, val water: Water)

    @Test
    fun concurrentCacheReplacementPreservesRenderedPixels() {
        val sizes = listOf(SizeF(72f, 72f), SizeF(138f, 138f), SizeF(248f, 138f))
        val waters = listOf(Water(1250), Water(1750), Water(2000))
        val requests = waters.flatMap { water -> sizes.map { Request(it, water) } }
        val expected = requests.map { render(it) }
        val ready = CountDownLatch(4)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (0 until 4).map {
                pool.submit {
                    ready.countDown()
                    start.await()
                    repeat(8) {
                        requests.forEachIndexed { index, request ->
                            assertArrayEquals(expected[index], render(request))
                        }
                    }
                }
            }
            ready.await()
            start.countDown()
            jobs.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun render(request: Request): IntArray {
        val bitmap = UnlockArt.bitmap(
            request.size,
            Design("ocean", "Pixel Ocean", "sample", 0xff60bbff.toInt()),
            request.water.reading(),
            Appearance(light = true, design = "ocean"),
        )
        return try {
            IntArray(bitmap.width * bitmap.height).also {
                bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
