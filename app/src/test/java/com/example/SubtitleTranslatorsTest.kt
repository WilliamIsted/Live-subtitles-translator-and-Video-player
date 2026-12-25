package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.AiTranslationState
import com.example.core.OcrScript
import com.example.core.OverlaySettings
import com.example.core.TranslationEngine
import com.example.core.TranslationResult
import com.example.data.ApiException
import com.example.data.ApiKeyStore
import com.example.data.ApiPrompt
import com.example.data.ApiSubtitleTranslator
import com.example.data.ClaudeOptions
import com.example.data.OnDeviceException
import com.example.data.SubtitleReader
import com.example.data.SubtitleReading
import com.example.data.SubtitleTranslators
import com.example.data.TextTranslator
import com.example.data.TranslationApi
import com.example.ui.SubGlassViewModel
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SubtitleTranslatorsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val frame = Bitmap.createBitmap(768, 100, Bitmap.Config.ARGB_8888)

    private var reading: SubtitleReading? = reading("Hola", 0.9f)
    private var onDeviceFails = false
    private var savedKeys = setOf(TranslationEngine.CLAUDE)
    private val prompts = mutableListOf<ApiPrompt>()
    private val hints = mutableListOf<String>()

    private fun reading(text: String, confidence: Float) =
        SubtitleReading(text, OcrScript.LATIN, confidence, Rect(300, 40, 460, 80))

    private val api = object : TranslationApi {
        override suspend fun generate(key: String, prompt: ApiPrompt, options: ClaudeOptions): String {
            prompts += prompt
            return """{"detected":true,"sourceLanguageCode":"ru","originalText":"Привет","translatedText":"Hello"}"""
        }
        override suspend fun checkKey(key: String) = Unit
    }

    private val translators = SubtitleTranslators(
        reader = object : SubtitleReader {
            override suspend fun read(bitmap: Bitmap, scripts: List<OcrScript>) = reading
            override fun close() = Unit
        },
        onDevice = object : TextTranslator {
            override fun cached(text: String, sourceCode: String, targetCode: String): TranslationResult? = null
            override suspend fun translate(
                text: String, sourceCode: String, targetCode: String, fallbackTag: String?, fromFrame: Boolean,
            ): TranslationResult {
                if (onDeviceFails) throw OnDeviceException("unknown language")
                return TranslationResult(true, "es", text, "local", "on-device", 1, fromFrame)
            }
            override fun close() = Unit
        },
        apis = mapOf(TranslationEngine.CLAUDE to ApiSubtitleTranslator(TranslationEngine.CLAUDE, api) { "key" }),
        hasKey = { it in savedKeys },
        onHint = { hints += it },
    )

    private val withFallback = OverlaySettings(fallbackEngine = TranslationEngine.CLAUDE)

    private fun scan(settings: OverlaySettings, manual: Boolean = false) =
        runBlocking { translators.translateFrame(frame, settings, manual) }

    @Test
    fun `nothing is sent while the phone copes`() {
        assertEquals("local", scan(withFallback).translatedText)
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `fallback sends only the text and labels the result`() {
        onDeviceFails = true
        val result = scan(withFallback)
        assertEquals("Hello", result.translatedText)
        assertEquals(TranslationEngine.CLAUDE, result.sentTo)
        assertNull(prompts.single().jpegBase64)
        assertTrue("Hola" in prompts.single().text)
    }

    @Test
    fun `no fallback without the setting or a key`() {
        onDeviceFails = true
        assertThrows(OnDeviceException::class.java) { scan(OverlaySettings()) }
        savedKeys = emptySet()
        assertThrows(OnDeviceException::class.java) { scan(withFallback) }
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `choosing Claude still sends text only`() {
        reading = reading("Hola", 0.2f)
        scan(OverlaySettings(translationEngine = TranslationEngine.CLAUDE))
        assertNull(prompts.single().jpegBase64)
    }

    @Test
    fun `pictures need permission, are cropped, and are not sent twice`() {
        val russian = withFallback.copy(sourceLanguageCode = "ru")
        reading = reading("PyccKnn", 0.3f)
        assertThrows(OnDeviceException::class.java) { scan(russian) }
        assertTrue(prompts.isEmpty())

        val allowed = russian.copy(sendImagesToApi = true)
        assertEquals("Привет", scan(allowed).originalText)
        scan(allowed)
        assertNotNull(prompts.single().jpegBase64)

        val crop = SubtitleTranslators.cropTo(frame, Rect(300, 40, 460, 80))
        assertEquals(180, crop.width)
        assertEquals(60, crop.height)
    }

    @Test
    fun `a picture without visible text is only sent when asked to`() {
        reading = null
        val russian = withFallback.copy(sourceLanguageCode = "ru", sendImagesToApi = true)
        assertFalse(scan(russian).detected)
        assertTrue(prompts.isEmpty())
        scan(russian, manual = true)
        assertEquals(1, prompts.size)
    }

    @Test
    fun `automatic requests stop at the limit until the next video`() {
        onDeviceFails = true
        repeat(SubtitleTranslators.MAX_FALLBACK_REQUESTS) {
            reading = reading("Line $it", 0.9f)
            scan(withFallback)
        }
        reading = reading("One more", 0.9f)
        assertThrows(ApiException::class.java) { scan(withFallback) }
        assertEquals(SubtitleTranslators.MAX_FALLBACK_REQUESTS, prompts.size)
        translators.onNewVideo()
        assertEquals("Hello", scan(withFallback).translatedText)
    }

    @Test
    fun `prefetching never uses the fallback`() {
        onDeviceFails = true
        runBlocking { translators.prefetch("Hola", withFallback) }
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `repeated unclear lines suggest choosing the language once`() {
        reading = reading("xqz", 0.2f)
        repeat(10) { scan(OverlaySettings()) }
        assertEquals(1, hints.size)
    }

    @Test
    fun `an automatic scan that finds nothing does not block later scans`() {
        val viewModel = SubGlassViewModel(app, translators)
        fun autoScan(whiteWidth: Int, expected: (AiTranslationState) -> Boolean) {
            val picture = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            Canvas(picture).drawRect(0f, 0f, whiteWidth.toFloat(), 360f, Paint().apply { color = Color.WHITE })
            viewModel.scanHardcodedVideoFrame(picture, force = false)
            val end = System.currentTimeMillis() + 5_000
            while (!expected(viewModel.uiState.value.translationState) && System.currentTimeMillis() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            val state = viewModel.uiState.value.translationState
            assertTrue(state.toString(), expected(state))
        }
        autoScan(100) { it is AiTranslationState.Active }
        reading = null
        autoScan(300) { it is AiTranslationState.Idle }
        reading = reading("Hola", 0.9f)
        autoScan(500) { it is AiTranslationState.Active }
    }

    @Test
    fun `keys are stored encrypted and can be removed`() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        ApiKeyStore(app) { secret }.save(TranslationEngine.CLAUDE, "sk-test-123")

        val stored = app.getSharedPreferences("api_keys", 0).all.values.single().toString()
        assertFalse("sk-test" in stored || "sk-test" in String(android.util.Base64.decode(stored, 0)))

        val reopened = ApiKeyStore(app) { secret }
        assertEquals(setOf(TranslationEngine.CLAUDE), reopened.saved.value)
        assertEquals("sk-test-123", reopened.get(TranslationEngine.CLAUDE))

        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val unreadable = ApiKeyStore(app) { other }
        assertNull(unreadable.get(TranslationEngine.CLAUDE))
        assertTrue(unreadable.saved.value.isEmpty())
    }
}
