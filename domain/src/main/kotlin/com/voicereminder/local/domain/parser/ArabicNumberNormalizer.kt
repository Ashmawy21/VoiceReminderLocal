package com.voicereminder.local.domain.parser

/**
 * Pure Kotlin utility for normalizing Arabic/Egyptian numerals, diacritics, and number words.
 */
object ArabicNumberNormalizer {

    private val arabicIndicMap = mapOf(
        '٠' to '0', '١' to '1', '٢' to '2', '٣' to '3', '٤' to '4',
        '٥' to '5', '٦' to '6', '٧' to '7', '٨' to '8', '٩' to '9',
        '۰' to '0', '۱' to '1', '۲' to '2', '۳' to '3', '۴' to '4',
        '۵' to '5', '۶' to '6', '۷' to '7', '۸' to '8', '۹' to '9'
    )

    private val diacriticsRegex = Regex("[\u064B-\u065F\u0670\u0640]")

    private val wordToNumber: Map<String, Int> = mapOf(
        // Arabic / Egyptian
        "واحد" to 1, "واحدة" to 1, "واحده" to 1,
        "اتنين" to 2, "اثنين" to 2, "اثنان" to 2,
        "تلاتة" to 3, "تلاته" to 3, "تلات" to 3, "ثلاثة" to 3, "ثلاثه" to 3, "ثلاث" to 3,
        "اربعة" to 4, "اربعه" to 4, "اربع" to 4, "أربعة" to 4, "أربعه" to 4, "أربع" to 4,
        "خمسة" to 5, "خمسه" to 5, "خمس" to 5,
        "ستة" to 6, "سته" to 6, "ست" to 6,
        "سبعة" to 7, "سبعه" to 7, "سبع" to 7,
        "تمانية" to 8, "تمانيه" to 8, "تمن" to 8, "ثمانية" to 8, "ثمانيه" to 8, "ثمان" to 8,
        "تسعة" to 9, "تسعه" to 9, "تسع" to 9,
        "عشرة" to 10, "عشره" to 10, "عشر" to 10,
        "حداشر" to 11, "احداشر" to 11, "أحد عشر" to 11,
        "اتناشر" to 12, "اثنا عشر" to 12,
        "خمسطاشر" to 15, "خمستاشر" to 15,
        "عشرين" to 20, "تلاتين" to 30, "ثلاثين" to 30, "اربعين" to 40, "أربعين" to 40, "خمسين" to 50,
        // English
        "one" to 1, "a" to 1, "an" to 1,
        "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20,
        "thirty" to 30, "forty" to 40, "forty-five" to 45, "fifty" to 50
    )

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(arabicIndicMap[ch] ?: ch)
        }
        return sb.toString()
    }

    fun stripDiacritics(input: String): String = diacriticsRegex.replace(input, "")

    /**
     * Normalizes Arabic letters for matching (keeping original text intact for display).
     */
    fun normalizeForMatching(input: String): String {
        val noDiacritics = stripDiacritics(normalizeDigits(input))
        return noDiacritics
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun parseNumberToken(token: String): Int? {
        val cleaned = normalizeForMatching(token).lowercase()
        cleaned.toIntOrNull()?.let { return it }
        return wordToNumber[cleaned]
    }
}
