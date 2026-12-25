package com.example.data

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.example.core.LanguageCatalog
import com.example.core.TranslationResult
import com.example.core.TranslationTone
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "AiSubtitleTranslator"
private const val FAST_MODEL_NAME = "gemini-3.5-flash-lite"
private const val FALLBACK_MODEL_NAME = "gemini-4-hydrogen"

// Tight split timeouts keep live video subtitles responsive when tail latency spikes.
private const val TEXT_PRIMARY_TIMEOUT_MS = 7_000L
private const val TEXT_FALLBACK_TIMEOUT_MS = 18_000L
private const val VISION_PRIMARY_TIMEOUT_MS = 10_000L
private const val VISION_FALLBACK_TIMEOUT_MS = 22_000L

private val WHITESPACE_REGEX = Regex("\\s+")
private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

// Compact schema for text-only translation: avoids echoing originalText/detected back from the model.
private val textOnlyResponseSchema = Schema.obj(
    properties = mapOf(
        "sourceLanguageCode" to Schema.string(description = "ISO 639-1 source code"),
        "translatedText" to Schema.string(description = "Translated subtitle text"),
    )
)

// Full OCR + translation schema for hardcoded/burned-in video frame strips.
private val visionSubtitleSchema = Schema.obj(
    properties = mapOf(
        "detected" to Schema.boolean(description = "True if readable subtitle dialogue is visible"),
        "sourceLanguageCode" to Schema.string(description = "ISO 639-1 source code or empty"),
        "originalText" to Schema.string(description = "Exact burned-in subtitle text or empty"),
        "translatedText" to Schema.string(description = "Target translation or empty"),
    )
)

class AiSubtitleTranslator : SubtitleTranslator {
    private val textCache = LruCache<String, TranslationResult>(400)
    private val prefetchInFlight = ConcurrentHashMap.newKeySet<String>()

    private fun buildConfig(schema: Schema, level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        // Shared with internal thinking tokens; keep 4096 to avoid ResponseStoppedException.
        maxOutputTokens = 4096
        temperature = 0.15f
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    // Text-only live subtitle models (ultra-fast MINIMAL thinking primary -> LOW thinking fallback)
    private val textPrimaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FAST_MODEL_NAME,
            generationConfig = buildConfig(textOnlyResponseSchema, ThinkingLevel.MINIMAL),
            systemInstruction = content { text(TEXT_SYSTEM_PROMPT) },
        )
    }

    private val textFallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL_NAME,
            generationConfig = buildConfig(textOnlyResponseSchema, ThinkingLevel.LOW),
            systemInstruction = content { text(TEXT_SYSTEM_PROMPT) },
        )
    }

    // Vision OCR + translation models for hardcoded video subtitles
    private val visionPrimaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FAST_MODEL_NAME,
            generationConfig = buildConfig(visionSubtitleSchema, ThinkingLevel.MINIMAL),
            systemInstruction = content { text(VISION_SYSTEM_PROMPT) },
        )
    }

    private val visionFallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL_NAME,
            generationConfig = buildConfig(visionSubtitleSchema, ThinkingLevel.LOW),
            systemInstruction = content { text(VISION_SYSTEM_PROMPT) },
        )
    }

    private fun buildCacheKey(
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        text: String,
    ): String {
        val trimmed = text.trim()
        val normalized = if (trimmed.contains("  ") || trimmed.contains('\n') || trimmed.contains('\t')) {
            trimmed.replace(WHITESPACE_REGEX, " ")
        } else {
            trimmed
        }
        return "$sourceLanguageCode|$targetLanguageCode|${tone.id}|$normalized"
    }

    /**
     * Returns an instant cached translation (0ms) if already translated or prefetched.
     */
    override fun getCachedTranslation(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    ): TranslationResult? {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return null
        val targetLang = LanguageCatalog.findTarget(targetLanguageCode)
        val sourceLang = LanguageCatalog.findSource(sourceLanguageCode)
        val key = buildCacheKey(sourceLang.code, targetLang.code, tone, cleaned)
        return textCache.get(key)?.copy(latencyMs = 0L, fromFrameVision = false)
    }

    private fun requireFirebase() {
        // getInstance() throws when the build has no google-services.json.
        if (runCatching { FirebaseApp.getInstance() }.isFailure) {
            throw IllegalStateException(
                "Gemini isn't set up in this build. Switch to the On-device engine in the Style tab."
            )
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun runWithFallback(
        primary: GenerativeModel,
        primaryName: String,
        fallback: GenerativeModel,
        fallbackName: String,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        prompt: Content,
    ): Pair<String, String> {
        try {
            val text = withTimeout(primaryTimeoutMs) {
                streamToText(primary, prompt)
            }
            return text to primaryName
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$primaryName timed out after ${primaryTimeoutMs}ms; failing over to $fallbackName", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "$primaryName hit transient error; failing over to $fallbackName", e)
        }

        val fallbackText = withTimeout(fallbackTimeoutMs) {
            streamToText(fallback, prompt)
        }
        return fallbackText to fallbackName
    }

    private suspend fun streamToText(
        model: GenerativeModel,
        prompt: Content,
    ): String {
        val buffer = StringBuilder(128)
        model.generateContentStream(prompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        return buffer.toString()
    }

    override suspend fun translateSubtitleText(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        preferFastModel: Boolean,
    ): TranslationResult {
        val cleaned = text.trim()
        require(cleaned.isNotEmpty()) { "Subtitle text is empty." }

        val targetLang = LanguageCatalog.findTarget(targetLanguageCode)
        val sourceLang = LanguageCatalog.findSource(sourceLanguageCode)
        val cacheKey = buildCacheKey(sourceLang.code, targetLang.code, tone, cleaned)
        return translateSubtitleTextResolved(
            cleaned = cleaned,
            sourceCode = sourceLang.code,
            targetCode = targetLang.code,
            targetEnglishName = targetLang.englishName,
            tone = tone,
            cacheKey = cacheKey,
            preferFastModel = preferFastModel,
        )
    }

    private suspend fun translateSubtitleTextResolved(
        cleaned: String,
        sourceCode: String,
        targetCode: String,
        targetEnglishName: String,
        tone: TranslationTone,
        cacheKey: String,
        preferFastModel: Boolean,
    ): TranslationResult {
        textCache.get(cacheKey)?.let { cached ->
            return cached.copy(latencyMs = 0L, fromFrameVision = false)
        }

        requireFirebase()
        val prompt = content {
            text(
                "To:$targetCode ($targetEnglishName) | From:$sourceCode | Style:${tone.instruction}\n$cleaned"
            )
        }

        val firstModel = if (preferFastModel) textPrimaryModel else textFallbackModel
        val firstName = if (preferFastModel) FAST_MODEL_NAME else FALLBACK_MODEL_NAME
        val secondModel = if (preferFastModel) textFallbackModel else textPrimaryModel
        val secondName = if (preferFastModel) FALLBACK_MODEL_NAME else FAST_MODEL_NAME

        val startMs = SystemClock.elapsedRealtime()
        val (jsonString, modelUsed) = runWithFallback(
            primary = firstModel,
            primaryName = firstName,
            fallback = secondModel,
            fallbackName = secondName,
            primaryTimeoutMs = TEXT_PRIMARY_TIMEOUT_MS,
            fallbackTimeoutMs = TEXT_FALLBACK_TIMEOUT_MS,
            prompt = prompt,
        )
        val latency = SystemClock.elapsedRealtime() - startMs

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI model returned an empty translation response.")
        }

        val parsed = parseTextResult(
            jsonString = jsonString,
            originalText = cleaned,
            modelUsed = modelUsed,
            latencyMs = latency,
        )
        if (parsed.detected && parsed.translatedText.isNotBlank()) {
            textCache.put(cacheKey, parsed)
        }
        return parsed
    }

    /**
     * Silently warms an upcoming subtitle line into the LRU cache without blocking playback.
     */
    override suspend fun prefetchSubtitleText(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        val targetLang = LanguageCatalog.findTarget(targetLanguageCode)
        val sourceLang = LanguageCatalog.findSource(sourceLanguageCode)
        val cacheKey = buildCacheKey(sourceLang.code, targetLang.code, tone, cleaned)
        if (textCache.get(cacheKey) != null) return
        if (!prefetchInFlight.add(cacheKey)) return
        try {
            translateSubtitleTextResolved(
                cleaned = cleaned,
                sourceCode = sourceLang.code,
                targetCode = targetLang.code,
                targetEnglishName = targetLang.englishName,
                tone = tone,
                cacheKey = cacheKey,
                preferFastModel = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Prefetch skipped for upcoming cue", e)
        } finally {
            prefetchInFlight.remove(cacheKey)
        }
    }

    /**
     * Multimodal OCR + real-time translation designed for both hardcoded / burned-in
     * video subtitle strips and full imported pictures (screenshots, stills, manga, memes).
     */
    override suspend fun translateSubtitleFrame(
        frameBitmap: Bitmap,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        fullImageScan: Boolean,
    ): TranslationResult {
        val targetLang = LanguageCatalog.findTarget(targetLanguageCode)
        val sourceLang = LanguageCatalog.findSource(sourceLanguageCode)
        val sourceHint = if (sourceLang.code == "auto") "auto-detect" else sourceLang.code

        val instruction = if (fullImageScan) {
            "Read ALL visible subtitle, caption, speech-bubble, or main overlay text in this picture (ignore tiny watermarks/UI chrome). "
        } else {
            "Read ONLY burned-in subtitle dialogue (ignore logos/scenery). "
        }

        requireFirebase()
        val prompt = content {
            image(frameBitmap)
            text(
                instruction +
                    "To:${targetLang.code} (${targetLang.englishName}) | From:$sourceHint | Style:${tone.instruction}. " +
                    "If none, detected=false and empty strings."
            )
        }

        val startMs = SystemClock.elapsedRealtime()
        val (jsonString, modelUsed) = runWithFallback(
            primary = visionPrimaryModel,
            primaryName = FAST_MODEL_NAME,
            fallback = visionFallbackModel,
            fallbackName = FALLBACK_MODEL_NAME,
            primaryTimeoutMs = VISION_PRIMARY_TIMEOUT_MS,
            fallbackTimeoutMs = VISION_FALLBACK_TIMEOUT_MS,
            prompt = prompt,
        )
        val latency = SystemClock.elapsedRealtime() - startMs

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI model returned an empty frame scan response.")
        }

        val parsed = parseVisionResult(
            jsonString = jsonString,
            modelUsed = modelUsed,
            latencyMs = latency,
        )
        if (parsed.detected && parsed.originalText.isNotBlank() && parsed.translatedText.isNotBlank()) {
            // Cross-populate text cache so language-back switches or matching soft tracks resolve in 0ms.
            val cacheKey = buildCacheKey(sourceLang.code, targetLang.code, tone, parsed.originalText)
            textCache.put(cacheKey, parsed)
        }
        return parsed
    }

    private fun parseTextResult(
        jsonString: String,
        originalText: String,
        modelUsed: String,
        latencyMs: Long,
    ): TranslationResult {
        val json = JSONObject(jsonString)
        val sourceCode = json.optString("sourceLanguageCode", "auto").ifBlank { "auto" }
        val translated = json.optString("translatedText", "").trim()
        return TranslationResult(
            detected = translated.isNotBlank(),
            sourceLanguageCode = sourceCode,
            originalText = originalText,
            translatedText = translated,
            modelUsed = modelUsed,
            latencyMs = latencyMs,
            fromFrameVision = false,
        )
    }

    private fun parseVisionResult(
        jsonString: String,
        modelUsed: String,
        latencyMs: Long,
    ): TranslationResult {
        val json = JSONObject(jsonString)
        val detected = json.optBoolean("detected", false)
        val sourceCode = json.optString("sourceLanguageCode", "auto").ifBlank { "auto" }
        val original = json.optString("originalText", "").trim()
        val translated = json.optString("translatedText", "").trim()
        return TranslationResult(
            detected = detected && (original.isNotBlank() || translated.isNotBlank()),
            sourceLanguageCode = sourceCode,
            originalText = original,
            translatedText = translated,
            modelUsed = modelUsed,
            latencyMs = latencyMs,
            fromFrameVision = true,
        )
    }

    companion object {
        private const val TEXT_SYSTEM_PROMPT =
            "SubGlass live subtitle translator. Keep punctuation and speaker dashes. Output JSON only."
        private const val VISION_SYSTEM_PROMPT =
            "SubGlass live subtitle OCR & translator. Extract burned-in dialogue captions only, ignore watermarks/UI/signs. Output JSON only."
    }
}
