package com.example.core

data class SubtitleLanguage(
    val code: String,
    val englishName: String,
    val nativeName: String,
    val flagEmoji: String,
    val isRtl: Boolean = false,
    val regionGroup: String = "Popular",
)

enum class TranslationTone(
    val id: String,
    val label: String,
    val shortLabel: String,
    val instruction: String,
) {
    CINEMATIC(
        id = "cinematic",
        label = "Natural & Cinematic",
        shortLabel = "Cinema",
        instruction = "Translate idiomatically like a professional film subtitle translator. Preserve emotion, pacing, speaker tone, and cultural nuance.",
    ),
    CONCISE(
        id = "concise",
        label = "Concise (Fast Reading)",
        shortLabel = "Concise",
        instruction = "Keep the translation tight, punchy, and easy to read on screen within 2 seconds. Trim filler words while preserving full meaning.",
    ),
    LITERAL(
        id = "literal",
        label = "Literal (Language Learning)",
        shortLabel = "Study",
        instruction = "Translate closely and clearly to help a language learner map words and sentence structure accurately.",
    ),
    CASUAL(
        id = "casual",
        label = "Casual & Conversational",
        shortLabel = "Casual",
        instruction = "Use everyday spoken language, natural contractions, and relaxed slang where appropriate.",
    );

    companion object {
        fun fromId(id: String): TranslationTone =
            entries.firstOrNull { it.id == id } ?: CINEMATIC
    }
}

object LanguageCatalog {
    val AUTO_DETECT = SubtitleLanguage(
        code = "auto",
        englishName = "Auto Detect",
        nativeName = "Any subtitle",
        flagEmoji = "🌐",
        regionGroup = "Auto",
    )

    val TARGET_LANGUAGES: List<SubtitleLanguage> = listOf(
        SubtitleLanguage("en", "English", "English", "🇺🇸", regionGroup = "Popular"),
        SubtitleLanguage("es", "Spanish", "Español", "🇪🇸", regionGroup = "Popular"),
        SubtitleLanguage("ja", "Japanese", "日本語", "🇯🇵", regionGroup = "Popular"),
        SubtitleLanguage("ko", "Korean", "한국어", "🇰🇷", regionGroup = "Popular"),
        SubtitleLanguage("zh-Hans", "Chinese (Simplified)", "简体中文", "🇨🇳", regionGroup = "Popular"),
        SubtitleLanguage("zh-Hant", "Chinese (Traditional)", "繁體中文", "🇹🇼", regionGroup = "Popular"),
        SubtitleLanguage("fr", "French", "Français", "🇫🇷", regionGroup = "Popular"),
        SubtitleLanguage("de", "German", "Deutsch", "🇩🇪", regionGroup = "Popular"),
        SubtitleLanguage("pt", "Portuguese", "Português", "🇧🇷", regionGroup = "Americas & Europe"),
        SubtitleLanguage("it", "Italian", "Italiano", "🇮🇹", regionGroup = "Americas & Europe"),
        SubtitleLanguage("ru", "Russian", "Русский", "🇷🇺", regionGroup = "Americas & Europe"),
        SubtitleLanguage("uk", "Ukrainian", "Українська", "🇺🇦", regionGroup = "Americas & Europe"),
        SubtitleLanguage("pl", "Polish", "Polski", "🇵🇱", regionGroup = "Americas & Europe"),
        SubtitleLanguage("nl", "Dutch", "Nederlands", "🇳🇱", regionGroup = "Americas & Europe"),
        SubtitleLanguage("sv", "Swedish", "Svenska", "🇸🇪", regionGroup = "Americas & Europe"),
        SubtitleLanguage("el", "Greek", "Ελληνικά", "🇬🇷", regionGroup = "Americas & Europe"),
        SubtitleLanguage("tr", "Turkish", "Türkçe", "🇹🇷", regionGroup = "Middle East & Asia"),
        SubtitleLanguage("ar", "Arabic", "العربية", "🇸🇦", isRtl = true, regionGroup = "Middle East & Asia"),
        SubtitleLanguage("he", "Hebrew", "עברית", "🇮🇱", isRtl = true, regionGroup = "Middle East & Asia"),
        SubtitleLanguage("hi", "Hindi", "हिन्दी", "🇮🇳", regionGroup = "Middle East & Asia"),
        SubtitleLanguage("th", "Thai", "ไทย", "🇹🇭", regionGroup = "Middle East & Asia"),
        SubtitleLanguage("vi", "Vietnamese", "Tiếng Việt", "🇻🇳", regionGroup = "Middle East & Asia"),
        SubtitleLanguage("id", "Indonesian", "Bahasa Indonesia", "🇮🇩", regionGroup = "Middle East & Asia"),
        SubtitleLanguage("fil", "Filipino", "Tagalog", "🇵🇭", regionGroup = "Middle East & Asia"),
    )

    val SOURCE_LANGUAGES: List<SubtitleLanguage> = listOf(AUTO_DETECT) + TARGET_LANGUAGES

    val QUICK_CHIPS: List<String> = listOf("en", "es", "ja", "ko", "fr", "zh-Hans", "de", "ar", "hi")

    private val targetByCode: Map<String, SubtitleLanguage> =
        TARGET_LANGUAGES.associateBy { it.code.lowercase() }

    private val sourceByCode: Map<String, SubtitleLanguage> =
        SOURCE_LANGUAGES.associateBy { it.code.lowercase() }

    fun findTarget(code: String): SubtitleLanguage =
        targetByCode[code.lowercase()] ?: TARGET_LANGUAGES.first()

    fun findSource(code: String): SubtitleLanguage =
        sourceByCode[code.lowercase()] ?: AUTO_DETECT
}
