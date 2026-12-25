package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import com.example.core.LanguageCatalog
import com.example.core.OcrScript
import com.example.core.OnDeviceText
import com.example.core.OverlaySettings
import com.example.core.SubtitleShape
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import com.example.data.local.SubGlassDatabase
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException

private const val TAG = "SubtitleTranslator"

/** Unclear lines in a row before suggesting to choose the language. */
private const val UNCLEAR_LINES_BEFORE_HINT = 4

/**
 * Reads and translates subtitles. The phone always does the reading. Its text is then translated
 * on the phone or by the user's chosen API, and a picture only leaves the phone when
 * [OverlaySettings.sendImagesToApi] is on and the phone couldn't read it.
 */
class SubtitleTranslators(
    private val reader: SubtitleReader,
    private val onDevice: TextTranslator,
    private val apis: Map<TranslationEngine, ApiSubtitleTranslator>,
    private val hasKey: (TranslationEngine) -> Boolean,
    private val onHint: (String) -> Unit,
) : AutoCloseable {
    private val automaticRequests = AtomicInteger()
    private val unclearLines = AtomicInteger()
    private val lines = LineMemory()
    private val repeats = RepeatDetector()

    constructor(
        context: Context,
        onWaitingForDownload: (String) -> Unit,
        onHint: (String) -> Unit,
        keys: ApiKeyStore = ApiKeyStore.shared(context),
    ) : this(
        reader = MlKitSubtitleReader(),
        onDevice = OnDeviceTextTranslator(LanguagePacks.shared, onWaitingForDownload),
        apis = mapOf(
            TranslationEngine.GEMINI to GeminiApi(),
            TranslationEngine.CLAUDE to ClaudeApi(),
        ).mapValues { (engine, api) ->
            ApiSubtitleTranslator(engine, api, SubGlassDatabase.getInstance(context).translationCacheDao()) {
                keys.get(engine)
            }
        },
        hasKey = { it in keys.saved.value },
        onHint = onHint,
    )

    /** Starts a new count of automatic API requests and unclear lines. */
    fun onNewVideo() {
        automaticRequests.set(0)
        unclearLines.set(0)
        lines.clear()
        repeats.reset()
    }

    /** Forgets every saved translation, in memory and on the phone. */
    suspend fun clearCache() {
        lines.clear()
        repeats.reset()
        apis.values.forEach { it.clearCache() }
    }

    /** Returns an already translated or prefetched line without doing any work. */
    fun cached(text: String, settings: OverlaySettings): TranslationResult? {
        val target = settings.target()
        apis[settings.translationEngine]?.let { return it.cached(text, target) }
        return onDevice.cached(text, target.sourceCode, target.targetCode)
            ?: fallback(settings)?.cached(text, target)
    }

    suspend fun translateText(text: String, settings: OverlaySettings): TranslationResult =
        translate(text, settings, assumedLanguage = null, fromFrame = false)

    /** Translates an upcoming line early. Never spends automatic fallback requests. */
    suspend fun prefetch(text: String, settings: OverlaySettings) {
        if (text.isBlank()) return
        try {
            translateText(text, settings.copy(fallbackEngine = null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Prefetch skipped for upcoming cue", e)
        }
    }

    /** Translates a line again with an API because the user asked for a better version. */
    suspend fun retranslate(result: TranslationResult, engine: TranslationEngine, settings: OverlaySettings) =
        apis.getValue(engine).translateText(result.originalText, settings.target(), result.fromFrameVision)

    /**
     * [manual] is true when the user asked for this scan instead of it running automatically.
     * [onNewLine] is called, on any thread, when a line was found that takes time to translate.
     */
    suspend fun translateFrame(
        frame: Bitmap,
        settings: OverlaySettings,
        manual: Boolean = false,
        onNewLine: () -> Unit = {},
    ): TranslationResult {
        val source = settings.sourceLanguageCode
        val scripts = OnDeviceText.scriptsFor(source)
        val canReadSource = scripts.isNotEmpty()
        if (!canReadSource) requireImagesFor(settings)

        val context = listOf(
            settings.target(), settings.translationEngine, settings.fallbackEngine, settings.sendImagesToApi,
            settings.scanBandTopPercent, settings.scanBandHeightPercent,
        )
        val shape = SubtitleShape.of(frame).takeIf { it.isPresent }
        if (shape != null && !manual) lines.find(shape, context)?.let { return it.copy(latencyMs = 0L) }

        // Readers for other scripts still find where unknown letters are, though not what they say.
        val reading = reader.read(frame, scripts.ifEmpty { OcrScript.entries })
            ?.let { if (canReadSource) it else it.copy(isLegible = false) }
            // Readers overlook unknown letters now and then, but the shape shows where they are.
            ?: shape?.let { SubtitleReading("", OcrScript.LATIN, 0f, it.bounds(), isLegible = false) }
        if (reading == null) {
            // The user can see a subtitle that the phone can't find, so let the API look for it.
            val api = imageApi(settings).takeIf { manual && !canReadSource }
            return api?.translateImage(frame, null, settings.target())
                ?: repeats.findAfterMiss(context, SystemClock.elapsedRealtime())?.copy(latencyMs = 0L)
                ?: nothingFound(source)
        }
        val api = if (reading.isUnclear) imageApi(settings) else null
        if (source == "auto") suggestLanguageIfUnclear(reading.isUnclear && api == null)

        // Place alone can't tell two unknown lines apart, so it only counts when there is no shape.
        if (!manual && (reading.isLegible || shape == null)) {
            repeats.find(reading, context, SystemClock.elapsedRealtime())?.let { return it.copy(latencyMs = 0L) }
        }
        val result = when {
            api != null -> sendImage(api, frame, reading, shape, settings, manual, onNewLine)
            reading.isLegible ->
                translate(reading.text, settings, reading.script.fallbackLanguage, fromFrame = true, onNewLine)
            manual -> throw OnDeviceException(
                "This phone doesn't know these letters. Add an API key and turn on \"Send subtitle images\" in the Style tab."
            )
            else -> nothingFound(source)
        }
        if (shape != null && (result.detected || api != null)) lines.remember(shape, context, result)
        if (shape != null && !reading.isLegible) {
            repeats.reset() // The shape tells reliably when this line is gone.
        } else {
            repeats.remember(reading, context, result, SystemClock.elapsedRealtime())
        }
        return result
    }

    private suspend fun translate(
        text: String,
        settings: OverlaySettings,
        assumedLanguage: String?,
        fromFrame: Boolean,
        onNewLine: () -> Unit = {},
    ): TranslationResult {
        val target = settings.target()
        apis[settings.translationEngine]?.let { return it.translateText(text, target, fromFrame, onNewLine) }
        if (onDevice.cached(text, target.sourceCode, target.targetCode) == null) onNewLine()
        return try {
            onDevice.translate(text, target.sourceCode, target.targetCode, assumedLanguage, fromFrame)
        } catch (e: OnDeviceException) {
            val api = fallback(settings) ?: throw e
            Log.i(TAG, "On-device translation failed; using the API", e)
            api.translateText(text, target, fromFrame, beforeRequest = ::countAutomaticRequest)
        }
    }

    /** The API to send a picture to, if the user allows that. */
    private fun imageApi(settings: OverlaySettings): ApiSubtitleTranslator? =
        if (settings.sendImagesToApi) apis[settings.translationEngine] ?: fallback(settings) else null

    /** The source language uses letters the phone can't read, so only a picture can help. */
    private fun requireImagesFor(settings: OverlaySettings) {
        val name = LanguageCatalog.findSource(settings.sourceLanguageCode).englishName
        if (apis[settings.translationEngine] == null && fallback(settings) == null) {
            throw OnDeviceException(
                "This phone can't read $name from the screen. Use a subtitle file, or set up an API key in the Style tab."
            )
        }
        if (!settings.sendImagesToApi) {
            throw OnDeviceException(
                "This phone can't read $name. Turn on \"Send subtitle images\" in the Style tab, or use a subtitle file."
            )
        }
    }

    private suspend fun sendImage(
        api: ApiSubtitleTranslator,
        frame: Bitmap,
        reading: SubtitleReading,
        shape: SubtitleShape?,
        settings: OverlaySettings,
        manual: Boolean,
        onNewLine: () -> Unit,
    ): TranslationResult {
        val area = Rect(reading.bounds).apply { if (shape != null) union(shape.bounds()) }
        val crop = cropTo(frame, area, isPartial = !reading.isLegible && shape == null)
        return try {
            api.translateImage(crop, reading.text.takeIf { reading.isLegible }, settings.target()) {
                if (!manual) countAutomaticRequest()
                onNewLine()
            }
        } finally {
            if (crop !== frame) crop.recycle()
        }
    }

    private fun fallback(settings: OverlaySettings): ApiSubtitleTranslator? =
        settings.fallbackEngine?.takeIf(hasKey)?.let(apis::get)

    private fun countAutomaticRequest() {
        if (automaticRequests.incrementAndGet() > MAX_AUTOMATIC_REQUESTS) {
            throw ApiException(
                "Stopped using your API key after $MAX_AUTOMATIC_REQUESTS automatic requests for this video."
            )
        }
    }

    private fun suggestLanguageIfUnclear(unclear: Boolean) {
        if (!unclear) {
            unclearLines.set(0)
        } else if (unclearLines.incrementAndGet() == UNCLEAR_LINES_BEFORE_HINT) {
            onHint("These subtitles are hard to read. Try choosing the source language.")
        }
    }

    private fun nothingFound(source: String) = TranslationResult(
        detected = false,
        sourceLanguageCode = source,
        originalText = "",
        translatedText = "",
        modelUsed = "",
        latencyMs = 0L,
        fromFrameVision = true,
    )

    private fun OverlaySettings.target() = TranslationTarget(
        sourceLanguageCode, targetLanguageCode, translationTone, ClaudeOptions(claudeModel, claudeEffort),
    )

    override fun close() {
        reader.close()
        onDevice.close()
    }

    companion object {
        const val MAX_AUTOMATIC_REQUESTS = 300

        /**
         * Cuts out the text plus a small margin, as the reader can clip accents and descenders. With
         * [isPartial] it may have found only some of the words, so the cut-out is made wider, and
         * symmetrical because subtitles are centred.
         */
        fun cropTo(frame: Bitmap, text: Rect, isPartial: Boolean = false): Bitmap {
            val margin = maxOf(8, text.height() / if (isPartial) 2 else 4)
            val area = Rect(text).apply {
                inset(-margin, -margin)
                if (isPartial) {
                    val edge = minOf(left, frame.width - right) - frame.width / 10
                    left = edge
                    right = frame.width - edge
                }
                if (!intersect(0, 0, frame.width, frame.height)) set(0, 0, frame.width, frame.height)
            }
            return Bitmap.createBitmap(frame, area.left, area.top, area.width(), area.height())
        }
    }
}
