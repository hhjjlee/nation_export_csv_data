package com.subtitlemaker.app.transcribe

object LanguageCodes {
    private val names = mapOf(
        "english" to "en", "korean" to "ko", "japanese" to "ja", "chinese" to "zh", "mandarin" to "zh",
        "cantonese" to "zh", "spanish" to "es", "french" to "fr", "german" to "de", "russian" to "ru",
        "vietnamese" to "vi", "thai" to "th", "indonesian" to "id", "portuguese" to "pt", "italian" to "it",
        "arabic" to "ar", "hindi" to "hi", "turkish" to "tr", "dutch" to "nl", "polish" to "pl",
        "ukrainian" to "uk", "malay" to "ms", "filipino" to "tl", "tagalog" to "tl",
    )

    /** "english"·"KO"·"zh-CN" 같은 값을 두 글자 ISO 639-1 코드로 바꾼다. 모르면 null. */
    fun normalize(raw: String?): String? {
        val v = raw?.trim()?.lowercase() ?: return null
        if (v.isEmpty()) return null
        names[v]?.let { return it }
        val base = v.substringBefore('-').substringBefore('_')
        return if (base.length == 2 && base.all { it in 'a'..'z' } && base in KNOWN) base else null
    }

    private val KNOWN = names.values.toSet() + setOf(
        "sv", "no", "da", "fi", "cs", "el", "he", "hu", "ro", "bg", "hr", "sr", "sk", "sl", "fa", "ur", "bn",
        "ta", "te", "mr", "gu", "kn", "ml", "pa", "sw", "af", "ca", "et", "lv", "lt", "is", "ga", "cy",
    )
}
