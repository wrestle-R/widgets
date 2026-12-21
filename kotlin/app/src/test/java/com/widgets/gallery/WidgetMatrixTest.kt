package com.widgets.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.util.SizeF
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetMatrixTest {
    @Test fun everyDesignRendersAllSixteenCellSizes() {
        val output = File("build/widget-matrix").apply { mkdirs() }
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            for (kind in WidgetKind.entries) {
                val reading = activity.sample(kind)
                for (design in kind.designs(activity)) {
                    val style = Appearance(design = design.id, light = kind == WidgetKind.Water)
                    val sheet = Bitmap.createBitmap(1320, 1320, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(sheet)
                    canvas.drawColor(0xff919598.toInt())
                    var y = 0f
                    for (rows in 1..4) {
                        var x = 0f
                        for (cols in 1..4) {
                            val size = SizeF(62f * cols, 62f * rows)
                            val bitmap = UnlockArt.bitmap(size, design, reading, style)
                            val data = IntArray(bitmap.width * bitmap.height)
                            bitmap.getPixels(data, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                            val background = if (design.id == "ocean") 0xfff6df48.toInt() else style.background
                            assertTrue("${design.id} $cols × $rows is blank",
                                data.count { it != background && it ushr 24 == 255 } > data.size / 200)
                            canvas.drawBitmap(bitmap, null, RectF(x+10, y+10, x+10+124*cols, y+10+124*rows), null)
                            x += 124 * cols + 20
                            bitmap.recycle()
                        }
                        y += 124 * rows + 20
                    }
                    File(output, "${kind.name}-${design.id}.png").outputStream().use {
                        assertTrue(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    sheet.recycle()
                }
            }
        }
    }
}
