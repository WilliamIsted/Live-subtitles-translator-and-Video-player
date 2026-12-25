package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.example.core.SubtitleShape
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SubtitleShapeTest {
    companion object {
        /** A subtitle band with random scenery behind an optional white, black-edged line. */
        fun band(text: String?, scenery: Int, width: Int = 1040): Bitmap {
            val height = width * 158 / 1280
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val random = Random(scenery)
            canvas.drawColor(Color.rgb(90, 130, 60))
            repeat(60) {
                val paint = Paint().apply { color = Color.rgb(random.nextInt(230), random.nextInt(230), random.nextInt(230)) }
                canvas.drawCircle(random.nextFloat() * width, random.nextFloat() * height, width * 0.04f, paint)
            }
            if (text != null) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = width * 0.034f
                    typeface = Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                    strokeWidth = width * 0.005f
                    style = Paint.Style.STROKE
                    color = Color.BLACK
                }
                canvas.drawText(text, width / 2f, height * 0.85f, paint)
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                canvas.drawText(text, width / 2f, height * 0.85f, paint)
            }
            return bitmap
        }
    }

    private fun shape(text: String?, scenery: Int, width: Int = 1040) = SubtitleShape.of(band(text, scenery, width))

    @Test
    fun `a line is recognised over different scenery and at different sizes`() {
        val line = shape("Good morning my friend", scenery = 1)
        assertTrue(line.isPresent)
        for (scenery in 2..12) {
            val similarity = line.similarity(shape("Good morning my friend", scenery))
            assertTrue("$similarity", similarity >= SubtitleShape.SAME_LINE)
        }
        assertTrue(line.similarity(shape("Good morning my friend", 3, width = 1280)) >= SubtitleShape.SAME_LINE)
    }

    @Test
    fun `different lines in the same place are told apart`() {
        val line = shape("Good morning my friend", scenery = 1)
        listOf("Where did the butterfly", "Good evening your friend", "Who stole all my nuts").forEach {
            val similarity = line.similarity(shape(it, scenery = 1))
            assertTrue("$it $similarity", similarity < SubtitleShape.SAME_LINE)
        }
    }

    @Test
    fun `scenery has no lettering, and bounds enclose the line`() {
        for (scenery in 1..12) assertFalse(shape(null, scenery).isPresent)
        val bounds = shape("Good morning my friend", scenery = 1).bounds()
        assertTrue(bounds.toShortString(), bounds.left in 200..420 && bounds.right in 620..840)
    }
}
