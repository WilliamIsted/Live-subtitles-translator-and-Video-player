package com.example.data

import android.graphics.Bitmap
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import com.example.core.TranslationTone

interface SubtitleTranslator {
    /** Returns an already translated or prefetched line without doing any work. */
    fun getCachedTranslation(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    ): TranslationResult?

    suspend fun translateSubtitleText(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        preferFastModel: Boolean = true,
    ): TranslationResult

    suspend fun prefetchSubtitleText(
        text: String,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    )

    suspend fun translateSubtitleFrame(
        frameBitmap: Bitmap,
        sourceLanguageCode: String,
        targetLanguageCode: String,
        tone: TranslationTone,
        fullImageScan: Boolean = false,
    ): TranslationResult
}

/** Holds one translator per engine so each keeps its own cache. */
class SubtitleTranslators(onWaitingForDownload: (String) -> Unit) : AutoCloseable {
    private val onDevice = OnDeviceSubtitleTranslator(LanguagePacks.shared, onWaitingForDownload)
    private val gemini = AiSubtitleTranslator()

    fun forEngine(engine: TranslationEngine): SubtitleTranslator = when (engine) {
        TranslationEngine.ON_DEVICE -> onDevice
        TranslationEngine.GEMINI -> gemini
    }

    override fun close() = onDevice.close()
}
