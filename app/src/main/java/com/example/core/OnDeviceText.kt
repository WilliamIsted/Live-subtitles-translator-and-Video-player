package com.example.core

/** Writing systems the on-device text recognizer ships a model for. */
enum class OcrScript(val fallbackLanguage: String?) {
    JAPANESE("ja"),
    KOREAN("ko"),
    CHINESE("zh"),
    DEVANAGARI("hi"),
    LATIN(null),
}

/** A downloadable translation model, identified by its ML Kit tag. */
data class LanguagePack(
    val tag: String,
    val name: String,
    val flagEmoji: String,
    val readableOnScreen: Boolean,
)

data class OcrCandidate(val script: OcrScript, val text: String)

/** Pure text and language rules used by the on-device engine. */
object OnDeviceText {
    const val BUILT_IN_LANGUAGE = "en"
    const val PACK_SIZE_MB = 30

    private const val MIN_NATIVE_LETTERS = 2
    private const val MIN_NATIVE_RATIO = 0.4f

    private val whitespace = Regex("\\s+")
    private val dialogueDash = Regex("^[-–—]")
    private val languagesWithoutOcr = setOf("ru", "uk", "el", "ar", "he", "th")

    /** Maps catalog and language-ID tags to the tags ML Kit Translate uses; null when undetermined. */
    fun toMlKitTag(code: String): String? {
        val lower = code.lowercase()
        // Language ID reports romanised text as e.g. "ja-Latn", which the translator cannot read.
        if (lower == "auto" || lower == "und" || lower.endsWith("-latn")) return null
        return when (val base = lower.substringBefore('-')) {
            "fil" -> "tl"
            "iw" -> "he"
            "in" -> "id"
            else -> base
        }
    }

    /** Every language that needs a download. Both Chinese variants share one model. */
    val LANGUAGE_PACKS: List<LanguagePack> by lazy {
        LanguageCatalog.TARGET_LANGUAGES
            .groupBy { requireNotNull(toMlKitTag(it.code)) }
            .minus(BUILT_IN_LANGUAGE)
            .map { (tag, variants) ->
                LanguagePack(
                    tag = tag,
                    name = variants.first().englishName.substringBefore(" ("),
                    flagEmoji = variants.first().flagEmoji,
                    readableOnScreen = scriptsFor(tag).isNotEmpty(),
                )
            }
            .sortedBy { it.name }
    }

    fun downloadingMessage(tags: List<String>): String {
        val names = tags.joinToString(" and ") { tag ->
            LANGUAGE_PACKS.firstOrNull { it.tag == tag }?.name ?: tag
        }
        return "Downloading $names… (one time, about ${tags.size * PACK_SIZE_MB} MB)"
    }

    /** Recognizers to try for a source language; empty when its script cannot be read on-device. */
    fun scriptsFor(sourceCode: String): List<OcrScript> = when (val tag = toMlKitTag(sourceCode)) {
        null -> OcrScript.entries
        "ja" -> listOf(OcrScript.JAPANESE)
        "ko" -> listOf(OcrScript.KOREAN)
        "zh" -> listOf(OcrScript.CHINESE)
        "hi" -> listOf(OcrScript.DEVANAGARI)
        else -> if (tag in languagesWithoutOcr) emptyList() else listOf(OcrScript.LATIN)
    }

    /**
     * Picks the recognizer output that best matches its own script. Every recognizer also reads
     * Latin, so a non-Latin one only wins when much of its text is in its native script.
     */
    fun pickBest(candidates: List<OcrCandidate>): OcrCandidate? {
        val readable = candidates.filter { c -> c.text.any(Char::isLetter) }
        return readable
            .filter { it.script != OcrScript.LATIN }
            .map { it to nativeLetters(it) }
            .filter { (candidate, native) ->
                native >= MIN_NATIVE_LETTERS &&
                    native >= candidate.text.count(Char::isLetter) * MIN_NATIVE_RATIO
            }
            .maxByOrNull { (_, native) -> native }
            ?.first
            ?: readable.firstOrNull { it.script == OcrScript.LATIN }
            ?: readable.singleOrNull()
    }

    private fun nativeLetters(candidate: OcrCandidate): Int {
        val text = candidate.text
        return when (candidate.script) {
            // Kanji alone is ambiguous with Chinese, so Japanese needs at least one kana.
            OcrScript.JAPANESE -> if (text.any(::isKana)) text.count { isKana(it) || isHan(it) } else 0
            OcrScript.KOREAN -> text.count { it in '\uAC00'..'\uD7A3' }
            OcrScript.CHINESE -> text.count(::isHan)
            OcrScript.DEVANAGARI -> text.count { it.isLetter() && it in '\u0900'..'\u097F' }
            OcrScript.LATIN -> 0
        }
    }

    // Excludes the long-vowel mark, which recognizers confuse with a dash.
    private fun isKana(c: Char) = c in '\u3041'..'\u3096' || c in '\u30A1'..'\u30FA'

    private fun isHan(c: Char) = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'

    /** Rejoins a sentence wrapped over several lines, keeping "- Hi" / "- Hello" speakers apart. */
    fun joinWrappedLines(text: String): String {
        val out = StringBuilder()
        for (raw in text.lines()) {
            val line = raw.trim().replace(whitespace, " ")
            if (line.isEmpty()) continue
            if (out.isNotEmpty()) {
                when {
                    dialogueDash.containsMatchIn(line) -> out.append('\n')
                    isUnspaced(out.last()) && isUnspaced(line.first()) -> Unit
                    else -> out.append(' ')
                }
            }
            out.append(line)
        }
        return out.toString()
    }

    private fun isUnspaced(c: Char) =
        isKana(c) || isHan(c) || c == 'ー' || c in '\u3001'..'\u301F' || c in '\uFF01'..'\uFF1F'
}
