package com.example.data.model

import java.util.Locale

data class SwiftLanguageSpec(
    val code: String,
    val label: String,
    val nativeName: String,
    val wakeGreeting: String,
    val inputHint: String,
    val regionTag: String = ""
)

/**
 * Comprehensive world language catalog for SWIFT speaking (TTS), listening (STT), and typing/AI replies.
 * English (US) and English (UK) are pinned first as defaults, followed by major global languages.
 */
object SwiftLanguageCatalog {

    const val DEFAULT_LANGUAGE_CODE = "en-US"

    val PRIMARY_DEFAULTS = listOf(
        "en-US",
        "en-GB"
    )

    val ALL_LANGUAGES: List<SwiftLanguageSpec> = listOf(
        SwiftLanguageSpec(
            code = "en-US",
            label = "English (US)",
            nativeName = "English (United States)",
            wakeGreeting = "Hello, how can I help you?",
            inputHint = "Ask Swift or assign a task...",
            regionTag = "US · Default"
        ),
        SwiftLanguageSpec(
            code = "en-GB",
            label = "English (UK)",
            nativeName = "English (United Kingdom)",
            wakeGreeting = "Hello, how can I help you?",
            inputHint = "Ask Swift or assign a task...",
            regionTag = "UK · Default"
        ),
        SwiftLanguageSpec(
            code = "en-AU",
            label = "English (Australia)",
            nativeName = "English (Australia)",
            wakeGreeting = "Hello, how can I help you?",
            inputHint = "Ask Swift or assign a task...",
            regionTag = "AU"
        ),
        SwiftLanguageSpec(
            code = "en-CA",
            label = "English (Canada)",
            nativeName = "English (Canada)",
            wakeGreeting = "Hello, how can I help you?",
            inputHint = "Ask Swift or assign a task...",
            regionTag = "CA"
        ),
        SwiftLanguageSpec(
            code = "en-IN",
            label = "English (India)",
            nativeName = "English (India)",
            wakeGreeting = "Hello, how can I help you?",
            inputHint = "Ask Swift or assign a task...",
            regionTag = "IN"
        ),
        SwiftLanguageSpec(
            code = "tl-PH",
            label = "Filipino / Tagalog",
            nativeName = "Tagalog (Pilipinas)",
            wakeGreeting = "Kumusta! Paano kita matutulungan?",
            inputHint = "Magtanong kay Swift...",
            regionTag = "PH"
        ),
        SwiftLanguageSpec(
            code = "es-ES",
            label = "Spanish (Spain)",
            nativeName = "Español (España)",
            wakeGreeting = "¡Hola! ¿Cómo puedo ayudarte?",
            inputHint = "Pregúntale algo a Swift...",
            regionTag = "ES"
        ),
        SwiftLanguageSpec(
            code = "es-MX",
            label = "Spanish (Mexico)",
            nativeName = "Español (México)",
            wakeGreeting = "¡Hola! ¿Cómo te puedo ayudar?",
            inputHint = "Pregúntale algo a Swift...",
            regionTag = "MX"
        ),
        SwiftLanguageSpec(
            code = "fr-FR",
            label = "French",
            nativeName = "Français (France)",
            wakeGreeting = "Bonjour, comment puis-je vous aider ?",
            inputHint = "Demandez quelque chose à Swift...",
            regionTag = "FR"
        ),
        SwiftLanguageSpec(
            code = "de-DE",
            label = "German",
            nativeName = "Deutsch (Deutschland)",
            wakeGreeting = "Hallo, wie kann ich dir helfen?",
            inputHint = "Frag Swift etwas...",
            regionTag = "DE"
        ),
        SwiftLanguageSpec(
            code = "it-IT",
            label = "Italian",
            nativeName = "Italiano",
            wakeGreeting = "Ciao! Come posso aiutarti?",
            inputHint = "Chiedi qualcosa a Swift...",
            regionTag = "IT"
        ),
        SwiftLanguageSpec(
            code = "pt-BR",
            label = "Portuguese (Brazil)",
            nativeName = "Português (Brasil)",
            wakeGreeting = "Olá! Como posso ajudar você?",
            inputHint = "Pergunte algo ao Swift...",
            regionTag = "BR"
        ),
        SwiftLanguageSpec(
            code = "pt-PT",
            label = "Portuguese (Portugal)",
            nativeName = "Português (Portugal)",
            wakeGreeting = "Olá! Como posso ajudar?",
            inputHint = "Pergunte algo ao Swift...",
            regionTag = "PT"
        ),
        SwiftLanguageSpec(
            code = "ja-JP",
            label = "Japanese",
            nativeName = "日本語",
            wakeGreeting = "こんにちは！何かお手伝いできますか？",
            inputHint = "Swiftに質問してください...",
            regionTag = "JP"
        ),
        SwiftLanguageSpec(
            code = "ko-KR",
            label = "Korean",
            nativeName = "한국어",
            wakeGreeting = "안녕하세요! 무엇을 도와드릴까요?",
            inputHint = "Swift에게 물어보세요...",
            regionTag = "KR"
        ),
        SwiftLanguageSpec(
            code = "zh-CN",
            label = "Chinese (Simplified)",
            nativeName = "简体中文",
            wakeGreeting = "你好！有什么我可以帮你的吗？",
            inputHint = "向 Swift 提问...",
            regionTag = "CN"
        ),
        SwiftLanguageSpec(
            code = "zh-TW",
            label = "Chinese (Traditional)",
            nativeName = "繁體中文",
            wakeGreeting = "你好！有什麼我可以幫你的嗎？",
            inputHint = "向 Swift 提問...",
            regionTag = "TW"
        ),
        SwiftLanguageSpec(
            code = "ar-SA",
            label = "Arabic",
            nativeName = "العربية",
            wakeGreeting = "مرحباً! كيف يمكنني مساعدتك؟",
            inputHint = "اسأل Swift أي شيء...",
            regionTag = "SA"
        ),
        SwiftLanguageSpec(
            code = "hi-IN",
            label = "Hindi",
            nativeName = "हिन्दी",
            wakeGreeting = "नमस्ते! मैं आपकी क्या मदद कर सकता हूँ?",
            inputHint = "Swift से पूछें...",
            regionTag = "IN"
        ),
        SwiftLanguageSpec(
            code = "id-ID",
            label = "Indonesian",
            nativeName = "Bahasa Indonesia",
            wakeGreeting = "Halo! Ada yang bisa saya bantu?",
            inputHint = "Tanya Swift...",
            regionTag = "ID"
        ),
        SwiftLanguageSpec(
            code = "ms-MY",
            label = "Malay",
            nativeName = "Bahasa Melayu",
            wakeGreeting = "Hai! Apa yang boleh saya bantu?",
            inputHint = "Tanya Swift...",
            regionTag = "MY"
        ),
        SwiftLanguageSpec(
            code = "vi-VN",
            label = "Vietnamese",
            nativeName = "Tiếng Việt",
            wakeGreeting = "Xin chào! Tôi có thể giúp gì cho bạn?",
            inputHint = "Hỏi Swift bất cứ điều gì...",
            regionTag = "VN"
        ),
        SwiftLanguageSpec(
            code = "th-TH",
            label = "Thai",
            nativeName = "ไทย",
            wakeGreeting = "สวัสดีครับ มีอะไรให้ผมช่วยไหมครับ?",
            inputHint = "ถาม Swift ได้เลย...",
            regionTag = "TH"
        ),
        SwiftLanguageSpec(
            code = "ru-RU",
            label = "Russian",
            nativeName = "Русский",
            wakeGreeting = "Привет! Чем я могу помочь?",
            inputHint = "Спросите Swift...",
            regionTag = "RU"
        ),
        SwiftLanguageSpec(
            code = "uk-UA",
            label = "Ukrainian",
            nativeName = "Українська",
            wakeGreeting = "Привіт! Чим я можу допомогти?",
            inputHint = "Запитайте Swift...",
            regionTag = "UA"
        ),
        SwiftLanguageSpec(
            code = "nl-NL",
            label = "Dutch",
            nativeName = "Nederlands",
            wakeGreeting = "Hallo! Hoe kan ik je helpen?",
            inputHint = "Vraag Swift iets...",
            regionTag = "NL"
        ),
        SwiftLanguageSpec(
            code = "pl-PL",
            label = "Polish",
            nativeName = "Polski",
            wakeGreeting = "Cześć! W czym mogę pomóc?",
            inputHint = "Zapytaj Swift...",
            regionTag = "PL"
        ),
        SwiftLanguageSpec(
            code = "tr-TR",
            label = "Turkish",
            nativeName = "Türkçe",
            wakeGreeting = "Merhaba! Nasıl yardımcı olabilirim?",
            inputHint = "Swift'e sor...",
            regionTag = "TR"
        ),
        SwiftLanguageSpec(
            code = "sv-SE",
            label = "Swedish",
            nativeName = "Svenska",
            wakeGreeting = "Hej! Hur kan jag hjälpa dig?",
            inputHint = "Fråga Swift...",
            regionTag = "SE"
        ),
        SwiftLanguageSpec(
            code = "nb-NO",
            label = "Norwegian",
            nativeName = "Norsk",
            wakeGreeting = "Hei! Hvordan kan jeg hjelpe deg?",
            inputHint = "Spør Swift...",
            regionTag = "NO"
        ),
        SwiftLanguageSpec(
            code = "da-DK",
            label = "Danish",
            nativeName = "Dansk",
            wakeGreeting = "Hej! Hvordan kan jeg hjælpe dig?",
            inputHint = "Spørg Swift...",
            regionTag = "DK"
        ),
        SwiftLanguageSpec(
            code = "fi-FI",
            label = "Finnish",
            nativeName = "Suomi",
            wakeGreeting = "Hei! Miten voin auttaa sinua?",
            inputHint = "Kysy Swiftiltä...",
            regionTag = "FI"
        ),
        SwiftLanguageSpec(
            code = "el-GR",
            label = "Greek",
            nativeName = "Ελληνικά",
            wakeGreeting = "Γεια σου! Πώς μπορώ να σε βοηθήσω;",
            inputHint = "Ρώτα το Swift...",
            regionTag = "GR"
        ),
        SwiftLanguageSpec(
            code = "he-IL",
            label = "Hebrew",
            nativeName = "עברית",
            wakeGreeting = "שלום! איך אני יכול לעזור לך?",
            inputHint = "שאל את Swift...",
            regionTag = "IL"
        ),
        SwiftLanguageSpec(
            code = "cs-CZ",
            label = "Czech",
            nativeName = "Čeština",
            wakeGreeting = "Ahoj! Jak ti mohu pomoci?",
            inputHint = "Zeptejte se Swift...",
            regionTag = "CZ"
        ),
        SwiftLanguageSpec(
            code = "ro-RO",
            label = "Romanian",
            nativeName = "Română",
            wakeGreeting = "Salut! Cu ce te pot ajuta?",
            inputHint = "Întreabă Swift...",
            regionTag = "RO"
        ),
        SwiftLanguageSpec(
            code = "hu-HU",
            label = "Hungarian",
            nativeName = "Magyar",
            wakeGreeting = "Szia! Miben segíthetek?",
            inputHint = "Kérdezd a Swiftet...",
            regionTag = "HU"
        ),
        SwiftLanguageSpec(
            code = "bn-BD",
            label = "Bengali",
            nativeName = "বাংলা",
            wakeGreeting = "হ্যালো! আমি কীভাবে আপনাকে সাহায্য করতে পারি?",
            inputHint = "Swift-কে জিজ্ঞাসা করুন...",
            regionTag = "BD"
        ),
        SwiftLanguageSpec(
            code = "ta-IN",
            label = "Tamil",
            nativeName = "தமிழ்",
            wakeGreeting = "வணக்கம்! நான் உங்களுக்கு எப்படி உதவ முடியும்?",
            inputHint = "Swift-ஐ கேளுங்கள்...",
            regionTag = "IN"
        ),
        SwiftLanguageSpec(
            code = "ur-PK",
            label = "Urdu",
            nativeName = "اردو",
            wakeGreeting = "ہیلو! میں آپ کی کیا مدد کر سکتا ہوں؟",
            inputHint = "Swift سے پوچھیں...",
            regionTag = "PK"
        ),
        SwiftLanguageSpec(
            code = "sw-KE",
            label = "Swahili",
            nativeName = "Kiswahili",
            wakeGreeting = "Habari! Nawezaje kukusaidia?",
            inputHint = "Uliza Swift...",
            regionTag = "KE"
        )
    )

    fun findByCode(code: String?): SwiftLanguageSpec {
        val normalized = code.orEmpty().trim()
        if (normalized.isBlank()) return ALL_LANGUAGES.first()
        ALL_LANGUAGES.firstOrNull { it.code.equals(normalized, ignoreCase = true) }?.let { return it }
        val langPrefix = normalized.substringBefore('-').substringBefore('_')
        return ALL_LANGUAGES.firstOrNull {
            it.code.substringBefore('-').equals(langPrefix, ignoreCase = true)
        } ?: ALL_LANGUAGES.first()
    }

    fun wakeGreetingFor(code: String?): String = findByCode(code).wakeGreeting

    fun inputHintFor(code: String?): String = findByCode(code).inputHint

    fun toLocale(code: String?): Locale {
        val resolved = findByCode(code).code
        return Locale.forLanguageTag(resolved)
    }

    fun search(query: String): List<SwiftLanguageSpec> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return ALL_LANGUAGES
        return ALL_LANGUAGES.filter { spec ->
            spec.label.lowercase(Locale.ROOT).contains(q) ||
                spec.nativeName.lowercase(Locale.ROOT).contains(q) ||
                spec.code.lowercase(Locale.ROOT).contains(q)
        }
    }
}
