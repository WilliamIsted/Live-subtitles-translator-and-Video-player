package com.example.data

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.core.OcrCandidate
import com.example.core.OcrScript
import com.example.core.OnDeviceText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

// Inputs below this size are unreadable to ML Kit, which rejects them with an exception.
private const val MIN_IMAGE_SIDE_PX = 32

/** Text found in a picture. [confidence] is 0..1; [bounds] encloses all of the text. */
data class SubtitleReading(
    val text: String,
    val script: OcrScript,
    val confidence: Float,
    val bounds: Rect,
)

interface SubtitleReader : AutoCloseable {
    /** Returns null when no text is found. */
    suspend fun read(bitmap: Bitmap, scripts: List<OcrScript>): SubtitleReading?
}

/** Reads subtitles on the phone with ML Kit's bundled models; nothing is sent anywhere. */
class MlKitSubtitleReader : SubtitleReader {
    private val recognizers = ConcurrentHashMap<OcrScript, TextRecognizer>()

    override suspend fun read(bitmap: Bitmap, scripts: List<OcrScript>): SubtitleReading? {
        if (minOf(bitmap.width, bitmap.height) < MIN_IMAGE_SIDE_PX) return null
        // Not cancellable: callers recycle the bitmap on cancellation while ML Kit may still read it.
        val readings = withContext(NonCancellable) {
            val image = InputImage.fromBitmap(bitmap, 0)
            coroutineScope { scripts.map { async { recognize(image, it) } }.awaitAll() }.filterNotNull()
        }
        val best = OnDeviceText.pickBest(readings.map { OcrCandidate(it.script, it.text) }) ?: return null
        return readings.first { it.script == best.script }
    }

    private suspend fun recognize(image: InputImage, script: OcrScript): SubtitleReading? {
        val blocks = recognizerFor(script).process(image).await().textBlocks
        val text = blocks
            .map { OnDeviceText.joinWrappedLines(it.text) }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (text.isEmpty()) return null

        val lines = blocks.flatMap { it.lines }
        val letters = lines.sumOf { it.text.length }.coerceAtLeast(1)
        val bounds = Rect()
        blocks.forEach { block -> block.boundingBox?.let(bounds::union) }
        return SubtitleReading(
            text = text,
            script = script,
            confidence = lines.sumOf { (it.confidence * it.text.length).toDouble() }.toFloat() / letters,
            bounds = bounds,
        )
    }

    private fun recognizerFor(script: OcrScript): TextRecognizer = recognizers.getOrPut(script) {
        TextRecognition.getClient(
            when (script) {
                OcrScript.JAPANESE -> JapaneseTextRecognizerOptions.Builder().build()
                OcrScript.KOREAN -> KoreanTextRecognizerOptions.Builder().build()
                OcrScript.CHINESE -> ChineseTextRecognizerOptions.Builder().build()
                OcrScript.DEVANAGARI -> DevanagariTextRecognizerOptions.Builder().build()
                OcrScript.LATIN -> TextRecognizerOptions.DEFAULT_OPTIONS
            }
        )
    }

    override fun close() = recognizers.values.forEach { it.close() }
}
