package com.voicereminder.local.platform.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import com.voicereminder.local.data.remote.GeminiApiClient
import com.voicereminder.local.domain.repository.PreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Plays natural Egyptian Arabic / English spoken reminders powered by Gemini 3.8 TTS
 * (`gemini-3.8-flash-lite-tts` / `gemini-3.8-flash-tts` via `/v1beta/interactions`).
 *
 * Local-first caching:
 * - Once synthesized, WAV audio (`audio/wav`, 24 kHz mono) is cached inside `filesDir/tts_cache/`
 *   so replaying a reminder card or speaking an alarm later works **100% offline with zero API calls**.
 * - Falls back cleanly to Android's built-in `TextToSpeech` if offline and uncached.
 */
class GeminiTtsAudioManager(
    private val context: Context,
    private val preferencesRepository: PreferencesRepository,
    private val geminiApiClient: GeminiApiClient
) {
    private val cacheDir: File
        get() = File(context.filesDir, "tts_cache").apply { if (!exists()) mkdirs() }

    private var activePlayer: MediaPlayer? = null
    private var fallbackTts: TextToSpeech? = null
    private var fallbackReady: Boolean = false

    sealed interface SpeakOutcome {
        data class PlayedGemini(val fromCache: Boolean) : SpeakOutcome
        data object PlayedFallbackTts : SpeakOutcome
        data class Failed(val message: String) : SpeakOutcome
    }

    suspend fun speakReminder(
        text: String,
        asAlarm: Boolean = false,
        style: String = "warm and friendly"
    ): SpeakOutcome {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return SpeakOutcome.Failed("Nothing to speak.")

        val modelId = preferencesRepository.getGeminiTtsModelId()
        val voice = preferencesRepository.getGeminiTtsVoice()
        val cachedFile = cacheFileFor(cleanText, modelId, voice)

        // 1. Instant offline playback if already cached locally
        if (cachedFile.exists() && cachedFile.length() > 44L) {
            return if (playWavFile(cachedFile, asAlarm)) {
                SpeakOutcome.PlayedGemini(fromCache = true)
            } else {
                cachedFile.delete()
                speakWithFallbackTts(cleanText)
            }
        }

        // 2. Synthesize with Gemini 3.8 TTS if enabled & API key configured
        if (preferencesRepository.isGeminiTtsReady()) {
            val outcome = geminiApiClient.synthesizeSpeech(
                text = cleanText,
                apiKey = preferencesRepository.getGeminiApiKey(),
                modelId = modelId,
                voice = voice,
                style = style
            )
            if (outcome is GeminiApiClient.ApiOutcome.Success) {
                withContext(Dispatchers.IO) {
                    runCatching { cachedFile.writeBytes(outcome.data) }
                }
                if (cachedFile.exists() && playWavFile(cachedFile, asAlarm)) {
                    return SpeakOutcome.PlayedGemini(fromCache = false)
                }
            }
        }

        // 3. Offline fallback to Android TextToSpeech
        return speakWithFallbackTts(cleanText)
    }

    /**
     * Pre-generates and caches the WAV file in the background when a reminder is created/updated,
     * so when the alarm fires later it plays instantaneously even if the phone is offline.
     */
    suspend fun preCacheReminder(title: String) {
        if (!preferencesRepository.isGeminiTtsReady()) return
        val spokenText = buildReminderAnnouncement(title)
        val modelId = preferencesRepository.getGeminiTtsModelId()
        val voice = preferencesRepository.getGeminiTtsVoice()
        val cachedFile = cacheFileFor(spokenText, modelId, voice)
        if (cachedFile.exists() && cachedFile.length() > 44L) return

        val outcome = geminiApiClient.synthesizeSpeech(
            text = spokenText,
            apiKey = preferencesRepository.getGeminiApiKey(),
            modelId = modelId,
            voice = voice,
            style = "clear, warm, and friendly"
        )
        if (outcome is GeminiApiClient.ApiOutcome.Success) {
            withContext(Dispatchers.IO) {
                runCatching { cachedFile.writeBytes(outcome.data) }
            }
        }
    }

    /**
     * Plays a reminder alarm if cached (or fetches if online). Never throws.
     */
    suspend fun playAlarmAnnouncement(title: String, isAdvance: Boolean, advanceMinutes: Int) {
        if (!preferencesRepository.isGeminiTtsEnabled()) return
        val text = if (isAdvance) {
            "تنبيه قبل الميعاد بـ $advanceMinutes دقيقة: $title"
        } else {
            buildReminderAnnouncement(title)
        }
        runCatching { speakReminder(text, asAlarm = true, style = "clear and attentive") }
    }

    fun buildReminderAnnouncement(title: String): String {
        val hasArabic = title.any { it in '\u0600'..'\u06FF' }
        return if (hasArabic) "تذكير: $title" else "Reminder: $title"
    }

    fun stopPlayback() {
        runCatching {
            activePlayer?.stop()
            activePlayer?.release()
        }
        activePlayer = null
        runCatching { fallbackTts?.stop() }
    }

    private suspend fun playWavFile(file: File, asAlarm: Boolean): Boolean = withContext(Dispatchers.Main) {
        stopPlayback()
        runCatching {
            val usage = if (asAlarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    runCatching { it.release() }
                    if (activePlayer === it) activePlayer = null
                }
                setOnErrorListener { mp, _, _ ->
                    runCatching { mp.release() }
                    if (activePlayer === mp) activePlayer = null
                    true
                }
                prepare()
                start()
            }
            activePlayer = player
            true
        }.getOrDefault(false)
    }

    private suspend fun speakWithFallbackTts(text: String): SpeakOutcome = withContext(Dispatchers.Main) {
        val hasArabic = text.any { it in '\u0600'..'\u06FF' }
        val targetLocale = if (hasArabic) Locale("ar", "EG") else Locale.getDefault()

        val tts = fallbackTts
        if (tts != null && fallbackReady) {
            runCatching {
                tts.language = targetLocale
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reminder_${System.currentTimeMillis()}")
            }
            return@withContext SpeakOutcome.PlayedFallbackTts
        }

        runCatching {
            fallbackTts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    fallbackReady = true
                    runCatching {
                        fallbackTts?.language = targetLocale
                        fallbackTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reminder_${System.currentTimeMillis()}")
                    }
                }
            }
            SpeakOutcome.PlayedFallbackTts
        }.getOrElse {
            SpeakOutcome.Failed("Speech playback unavailable on this device.")
        }
    }

    private fun cacheFileFor(text: String, modelId: String, voice: String): File {
        val key = "$modelId|$voice|$text"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val hex = digest.take(12).joinToString("") { "%02x".format(it) }
        return File(cacheDir, "tts_$hex.wav")
    }
}
