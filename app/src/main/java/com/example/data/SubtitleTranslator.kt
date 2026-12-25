package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.example.core.LanguageCatalog
import com.example.core.OcrScript
import com.example.core.OnDeviceText
import com.example.core.OverlaySettings
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException

private const val TAG = "SubtitleTranslator"

/** Below this, the phone has probably misread the subtitle. */
private const val MIN_CONFIDENCE = 0.5f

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
    private val fallbackRequests = AtomicInteger()
    private val unclearLines = AtomicInteger()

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
        ).mapValues { (engine, api) -> ApiSubtitleTranslator(engine, api) { keys.get(engine) } },
        hasKey = { it in keys.saved.value },
        onHint = onHint,
    )

    /** Starts a new count of automatic API requests and unclear lines. */
    fun onNewVideo() {
        fallbackRequests.set(0)
        unclearLines.set(0)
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

    /** [manual] is true when the user asked for this scan instead of it running automatically. */
    suspend fun translateFrame(
        frame: Bitmap,
        settings: OverlaySettings,
        manual: Boolean = false,
    ): TranslationResult {
        val source = settings.sourceLanguageCode
        val scripts = OnDeviceText.scriptsFor(source)
        if (scripts.isEmpty()) return translateUnreadable(frame, settings, manual)

        val reading = reader.read(frame, scripts) ?: return nothingFound(source)
        val unclear = reading.confidence < MIN_CONFIDENCE
        if (source == "auto") suggestLanguageIfUnclear(unclear)

        if (unclear && settings.sendImagesToApi) {
            val api = apis[settings.translationEngine] ?: fallback(settings)
            if (api != null) return sendImage(api, frame, reading, settings, manual)
        }
        return translate(reading.text, settings, reading.script.fallbackLanguage, fromFrame = true)
    }

    private suspend fun translate(
        text: String,
        settings: OverlaySettings,
        assumedLanguage: String?,
        fromFrame: Boolean,
    ): TranslationResult {
        val target = settings.target()
        apis[settings.translationEngine]?.let { return it.translateText(text, target, fromFrame) }
        return try {
            onDevice.translate(text, target.sourceCode, target.targetCode, assumedLanguage, fromFrame)
        } catch (e: OnDeviceException) {
            val api = fallback(settings) ?: throw e
            Log.i(TAG, "On-device translation failed; using the API", e)
            api.translateText(text, target, fromFrame, beforeRequest = ::countFallback)
        }
    }

    /** The source language uses letters the phone can't read, so only a picture can help. */
    private suspend fun translateUnreadable(
        frame: Bitmap,
        settings: OverlaySettings,
        manual: Boolean,
    ): TranslationResult {
        val name = LanguageCatalog.findSource(settings.sourceLanguageCode).englishName
        val api = apis[settings.translationEngine] ?: fallback(settings)
            ?: throw OnDeviceException(
                "This phone can't read $name from the screen. Use a subtitle file, or set up an API key in the Style tab."
            )
        if (!settings.sendImagesToApi) {
            throw OnDeviceException(
                "This phone can't read $name. Turn on \"Send subtitle images\" in the Style tab, or use a subtitle file."
            )
        }
        // The Latin reader still finds where the letters are, though it misreads them.
        val located = reader.read(frame, listOf(OcrScript.LATIN))
        if (located == null && !manual) return nothingFound(settings.sourceLanguageCode)
        return sendImage(api, frame, located, settings, manual)
    }

    private suspend fun sendImage(
        api: ApiSubtitleTranslator,
        frame: Bitmap,
        located: SubtitleReading?,
        settings: OverlaySettings,
        manual: Boolean,
    ): TranslationResult {
        val crop = located?.let { cropTo(frame, it.bounds) } ?: frame
        val isFallback = settings.translationEngine == TranslationEngine.ON_DEVICE
        return try {
            api.translateImage(crop, located?.text, settings.target()) {
                if (isFallback && !manual) countFallback()
            }
        } finally {
            if (crop !== frame) crop.recycle()
        }
    }

    private fun fallback(settings: OverlaySettings): ApiSubtitleTranslator? =
        settings.fallbackEngine?.takeIf(hasKey)?.let(apis::get)

    private fun countFallback() {
        if (fallbackRequests.incrementAndGet() > MAX_FALLBACK_REQUESTS) {
            throw ApiException(
                "Stopped using your API key after $MAX_FALLBACK_REQUESTS automatic requests for this video."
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
        const val MAX_FALLBACK_REQUESTS = 300

        /** Cuts out the text plus a small margin, as the reader can clip accents and descenders. */
        fun cropTo(frame: Bitmap, text: Rect): Bitmap {
            val margin = maxOf(8, text.height() / 4)
            val area = Rect(text).apply {
                inset(-margin, -margin)
                if (!intersect(0, 0, frame.width, frame.height)) set(0, 0, frame.width, frame.height)
            }
            return Bitmap.createBitmap(frame, area.left, area.top, area.width(), area.height())
        }
    }
}
