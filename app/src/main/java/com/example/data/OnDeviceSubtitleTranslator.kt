package com.example.data

import android.graphics.Bitmap
import android.icu.text.Transliterator
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.example.core.LanguageCatalog
import com.example.core.OcrCandidate
import com.example.core.OcrScript
import com.example.core.OnDeviceText
import com.example.core.TranslationResult
import com.example.core.TranslationTone
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "OnDeviceTranslator"
private const val MODEL_NAME = "on-device"
private const val DOWNLOAD_TIMEOUT_MS = 180_000L

// Inputs below this size are unreadable to ML Kit, which rejects them with an exception.
private const val MIN_IMAGE_SIDE_PX = 32

/**
 * Reads and translates subtitles on the phone with ML Kit. Images and text never leave the
 * device; the network is only used once per language to download its translation model.
 */
class OnDeviceSubtitleTranslator(
    private val onLanguageDownload: (String) -> Unit,
) : SubtitleTranslator, AutoCloseable {
    private val cache = LruCache<String, TranslationResult>(400)
    private val recognizers = ConcurrentHashMap<OcrScript, TextRecognizer>()
    private val translators = ConcurrentHashMap<String, Translator>()
    private val readyPairs = ConcurrentHashMap.newKeySet<String>()
    private val announcedLanguages = ConcurrentHashMap.newKeySet<String>()
    private val identifierDelegate = lazy { LanguageIdentification.getClient() }
    private val identifier: LanguageIdentifier by identifierDelegate

    /** Short lines such as "No!" are often unidentifiable, so reuse what the video last spoke. */
    @Volatile
    private var lastDetectedTag: String? = null

    private fun cacheKey(text: String, source: String, target: String) = "$source|$target|$text"

    override fun getCachedTranslation(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    ): TranslationResult? =
        cache.get(
            cacheKey(OnDeviceText.joinWrappedLines(text), sourceLanguageCode, targetLanguageCode)
        )?.copy(latencyMs = 0L, fromFrameVision = false)

    override suspend fun translateSubtitleText(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        preferFastModel: Boolean,
    ): TranslationResult {
        val cleaned = OnDeviceText.joinWrappedLines(text)
        require(cleaned.isNotEmpty()) { "Subtitle text is empty." }
        return translate(
            text = cleaned,
            sourceCode = sourceLanguageCode,
            targetCode = targetLanguageCode,
            fallbackTag = null,
            startMs = SystemClock.elapsedRealtime(),
            fromFrame = false,
        )
    }

    override suspend fun prefetchSubtitleText(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    ) {
        if (text.isBlank()) return
        try {
            translateSubtitleText(text, sourceLanguageCode, targetLanguageCode, tone)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Prefetch skipped for upcoming cue", e)
        }
    }

    override suspend fun translateSubtitleFrame(
        frameBitmap: Bitmap,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        fullImageScan: Boolean,
    ): TranslationResult {
        val startMs = SystemClock.elapsedRealtime()
        val scripts = OnDeviceText.scriptsFor(sourceLanguageCode)
        if (scripts.isEmpty()) {
            val name = LanguageCatalog.findSource(sourceLanguageCode).englishName
            throw IllegalStateException(
                "On-device mode can't read $name from the screen. Use a subtitle file or the Gemini engine."
            )
        }
        val best = if (minOf(frameBitmap.width, frameBitmap.height) < MIN_IMAGE_SIDE_PX) {
            null
        } else {
            OnDeviceText.pickBest(recognize(frameBitmap, scripts))
        } ?: return TranslationResult(
            detected = false,
            sourceLanguageCode = sourceLanguageCode,
            originalText = "",
            translatedText = "",
            modelUsed = MODEL_NAME,
            latencyMs = SystemClock.elapsedRealtime() - startMs,
            fromFrameVision = true,
        )
        return translate(
            text = best.text,
            sourceCode = sourceLanguageCode,
            targetCode = targetLanguageCode,
            fallbackTag = best.script.fallbackLanguage,
            startMs = startMs,
            fromFrame = true,
        )
    }

    /** Not cancellable: callers recycle the bitmap on cancellation while ML Kit may still read it. */
    private suspend fun recognize(bitmap: Bitmap, scripts: List<OcrScript>): List<OcrCandidate> =
        withContext(NonCancellable) {
            val image = InputImage.fromBitmap(bitmap, 0)
            coroutineScope {
                scripts.map { script ->
                    async {
                        val result = recognizerFor(script).process(image).await()
                        val text = result.textBlocks
                            .map { OnDeviceText.joinWrappedLines(it.text) }
                            .filter { it.isNotEmpty() }
                            .joinToString("\n")
                        OcrCandidate(script, text)
                    }
                }.awaitAll()
            }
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

    private suspend fun translate(
        text: String,
        sourceCode: String,
        targetCode: String,
        fallbackTag: String?,
        startMs: Long,
        fromFrame: Boolean,
    ): TranslationResult {
        val key = cacheKey(text, sourceCode, targetCode)
        cache.get(key)?.let { return it.copy(latencyMs = 0L, fromFrameVision = fromFrame) }

        val source = OnDeviceText.toMlKitTag(sourceCode) ?: detectLanguage(text, fallbackTag)
        val target = requireNotNull(OnDeviceText.toMlKitTag(targetCode)) { "Choose a target language." }

        val translated = if (source == target) {
            text
        } else {
            val translator = readyTranslator(source, target)
            text.split('\n').map { translator.translate(it).await() }.joinToString("\n")
        }

        val result = TranslationResult(
            detected = translated.isNotBlank(),
            sourceLanguageCode = source,
            originalText = text,
            translatedText = if (targetCode == "zh-Hant") toTraditional(translated) else translated,
            modelUsed = MODEL_NAME,
            latencyMs = SystemClock.elapsedRealtime() - startMs,
            fromFrameVision = fromFrame,
        )
        if (result.detected) cache.put(key, result)
        return result
    }

    private suspend fun detectLanguage(text: String, fallbackTag: String?): String {
        val detected = OnDeviceText.toMlKitTag(identifier.identifyLanguage(text).await())
            ?.takeIf { TranslateLanguage.fromLanguageTag(it) != null }
        if (detected != null) {
            lastDetectedTag = detected
            return detected
        }
        return fallbackTag
            ?: lastDetectedTag
            ?: throw IllegalStateException("Couldn't tell which language this is. Choose the source language.")
    }

    private suspend fun readyTranslator(source: String, target: String): Translator {
        val sourceLanguage = requireSupported(source)
        val targetLanguage = requireSupported(target)
        val pair = "$source>$target"
        val translator = translators.getOrPut(pair) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(sourceLanguage)
                    .setTargetLanguage(targetLanguage)
                    .build()
            )
        }
        if (pair !in readyPairs) {
            announceDownloads(listOf(sourceLanguage, targetLanguage))
            // ML Kit keeps downloading if this wait is cancelled, so the next line picks it up.
            val finished = try {
                withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                    translator.downloadModelIfNeeded().await()
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Language download failed for $pair", e)
                null
            }
            if (finished == null) {
                announcedLanguages.removeAll(setOf(sourceLanguage, targetLanguage))
                throw IllegalStateException(
                    "Couldn't download the language pack. Check your connection and free space, then try again."
                )
            }
            readyPairs.add(pair)
        }
        return translator
    }

    private fun requireSupported(tag: String): String =
        TranslateLanguage.fromLanguageTag(tag)
            ?: throw IllegalStateException("On-device mode doesn't support this language ($tag).")

    private suspend fun announceDownloads(languages: List<String>) {
        val manager = RemoteModelManager.getInstance()
        val missing = languages.filter { language ->
            // English is built in to every translator.
            language != TranslateLanguage.ENGLISH &&
                !manager.isModelDownloaded(TranslateRemoteModel.Builder(language).build()).await() &&
                announcedLanguages.add(language)
        }
        if (missing.isNotEmpty()) {
            val names = missing.joinToString(" and ") { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
            onLanguageDownload("Downloading $names for offline use (about 30 MB each)…")
        }
    }

    /** ML Kit only outputs Simplified Chinese; Android can convert the characters from API 29. */
    private fun toTraditional(text: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Transliterator.getInstance("Hans-Hant").transliterate(text)
        } else {
            text
        }

    override fun close() {
        recognizers.values.forEach { it.close() }
        translators.values.forEach { it.close() }
        if (identifierDelegate.isInitialized()) identifier.close()
    }
}
