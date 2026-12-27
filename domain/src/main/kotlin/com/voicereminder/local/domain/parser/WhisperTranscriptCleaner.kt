package com.voicereminder.local.domain.parser

/**
 * Pure Kotlin sanitizer for raw Whisper transcripts.
 * Removes non-speech tags (e.g., [BLANK_AUDIO], (music), <|ar|>), collapses whitespace,
 * and trims stray punctuation artifacts.
 */
object WhisperTranscriptCleaner {

    private val specialTokenRegex = Regex("<\\|[^|]*\\|>")
    private val bracketTagRegex = Regex("\\[[^\\]]*]")
    private val parenTagRegex = Regex(
        "\\(\\s*(?:music|applause|laughter|silence|blank audio|inaudible|noise|sighs?|cough|foreign|speaking|موسيقى|تصفيق|ضحك|صمت)[^)]*\\)",
        RegexOption.IGNORE_CASE
    )
    private val multiSpaceRegex = Regex("\\s+")
    private val edgePunctuationChars = charArrayOf('.', ',', '،', '؛', ':', '-', '—', '–', '!', '?', '؟', '"', '\'', '…')

    fun clean(raw: String): String {
        if (raw.isBlank()) return ""
        var cleaned = specialTokenRegex.replace(raw, " ")
        cleaned = bracketTagRegex.replace(cleaned, " ")
        cleaned = parenTagRegex.replace(cleaned, " ")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        cleaned = cleaned.trim(*edgePunctuationChars).trim()
        // If only punctuation/symbols remain, treat as empty transcript
        if (cleaned.none { it.isLetterOrDigit() }) return ""
        return cleaned
    }
}
