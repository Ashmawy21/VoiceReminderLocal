package com.voicereminder.local.data.remote

import android.util.Base64
import com.voicereminder.local.domain.model.ParsedReminderDraft
import com.voicereminder.local.domain.parser.GeminiDraftNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Lightweight, zero-SDK REST client calling Google Gemini API directly from the Android device
 * using the user's own API key (stored locally in SharedPreferences).
 *
 * Uses `x-goog-api-key` header so secrets never appear in URLs.
 */
class GeminiApiClient {

    sealed interface ApiOutcome<out T> {
        data class Success<T>(val data: T) : ApiOutcome<T>
        data class Failure(val message: String, val httpCode: Int? = null) : ApiOutcome<Nothing>
    }

    suspend fun transcribeAndParseAudio(
        wavBytes: ByteArray,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int,
        apiKey: String,
        modelId: String
    ): ApiOutcome<ParsedReminderDraft> = withContext(Dispatchers.IO) {
        val base64Audio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val systemPrompt = buildSystemPrompt(now, zoneId, defaultAdvanceMinutes, isAudio = true)

        val parts = JSONArray()
            .put(
                JSONObject().put(
                    "text",
                    "Listen carefully to this Egyptian Arabic / MSA / English voice reminder, transcribe it accurately, and extract the structured reminder JSON."
                )
            )
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "audio/wav")
                        .put("data", base64Audio)
                )
            )

        executeStructuredRequest(
            systemPrompt = systemPrompt,
            userParts = parts,
            fallbackRawText = "",
            now = now,
            zoneId = zoneId,
            defaultAdvanceMinutes = defaultAdvanceMinutes,
            apiKey = apiKey,
            modelId = modelId
        )
    }

    suspend fun parseTextCommand(
        rawText: String,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int,
        apiKey: String,
        modelId: String
    ): ApiOutcome<ParsedReminderDraft> = withContext(Dispatchers.IO) {
        val systemPrompt = buildSystemPrompt(now, zoneId, defaultAdvanceMinutes, isAudio = false)
        val parts = JSONArray().put(
            JSONObject().put("text", "Parse this reminder command:\n$rawText")
        )

        executeStructuredRequest(
            systemPrompt = systemPrompt,
            userParts = parts,
            fallbackRawText = rawText,
            now = now,
            zoneId = zoneId,
            defaultAdvanceMinutes = defaultAdvanceMinutes,
            apiKey = apiKey,
            modelId = modelId
        )
    }

    suspend fun testConnection(apiKey: String, modelId: String): ApiOutcome<String> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext ApiOutcome.Failure("Please enter your Gemini API key first.")

        var conn: HttpURLConnection? = null
        try {
            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", "Reply with OK"))
                        )
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject().put("maxOutputTokens", 8).put("temperature", 0)
                )

            conn = openPostConnection(modelId, key)
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
                it.flush()
            }

            val code = conn.responseCode
            if (code in 200..299) {
                ApiOutcome.Success("Connected to $modelId successfully!")
            } else {
                val errBody = readStream(conn.errorStream)
                ApiOutcome.Failure(parseApiErrorMessage(code, errBody), code)
            }
        } catch (e: Exception) {
            ApiOutcome.Failure("Connection failed: ${e.message ?: "check internet connection"}")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Synthesizes natural Egyptian Arabic / multilingual speech using Gemini 3.8 TTS
     * via the Interactions API (`POST /v1beta/interactions`).
     *
     * Always pinned to `v1beta` as required for `speech_config` and Gemini 3.8 TTS models.
     * Unary requests return complete WAV bytes (`audio/wav`, 24 kHz mono 16-bit PCM with RIFF header).
     */
    suspend fun synthesizeSpeech(
        text: String,
        apiKey: String,
        modelId: String = "gemini-3.8-flash-lite-tts",
        voice: String = "Kore",
        style: String = "warm and friendly"
    ): ApiOutcome<ByteArray> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) return@withContext ApiOutcome.Failure("Gemini API key is not configured.")
        val transcript = text.trim()
        if (transcript.isEmpty()) return@withContext ApiOutcome.Failure("Text to speak cannot be empty.")

        var conn: HttpURLConnection? = null
        try {
            val contentItem = JSONObject()
                .put("type", "text")
                .put("text", transcript)
            if (style.isNotBlank()) {
                contentItem.put(
                    "annotations",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "speech_metadata")
                            .put("style", style.trim())
                    )
                )
            }

            val payload = JSONObject()
                .put("model", modelId.trim().ifBlank { "gemini-3.8-flash-lite-tts" })
                .put(
                    "input",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "user_input")
                            .put("content", JSONArray().put(contentItem))
                    )
                )
                .put("response_format", JSONObject().put("type", "audio"))
                .put(
                    "generation_config",
                    JSONObject().put(
                        "speech_config",
                        JSONArray().put(JSONObject().put("voice", voice.trim().ifBlank { "Kore" }))
                    )
                )

            val url = URL("https://generativelanguage.googleapis.com/v1beta/interactions")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", key)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
                it.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = readStream(conn.errorStream)
                return@withContext ApiOutcome.Failure(parseApiErrorMessage(code, errBody), code)
            }

            val body = readStream(conn.inputStream)
            val base64Audio = extractInteractionAudioBase64(body)
                ?: return@withContext ApiOutcome.Failure("Gemini TTS returned no audio data.")

            val wavBytes = Base64.decode(base64Audio, Base64.DEFAULT)
            if (wavBytes.size < 44) {
                return@withContext ApiOutcome.Failure("Gemini TTS audio response was empty or invalid.")
            }
            ApiOutcome.Success(wavBytes)
        } catch (e: Exception) {
            ApiOutcome.Failure("Gemini TTS failed: ${e.message ?: "check internet connection"}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractInteractionAudioBase64(responseBody: String): String? {
        return runCatching {
            val root = JSONObject(responseBody)
            var lastAudio: String? = null
            val steps = root.optJSONArray("steps")
            if (steps != null) {
                for (i in 0 until steps.length()) {
                    val content = steps.getJSONObject(i).optJSONArray("content") ?: continue
                    for (j in 0 until content.length()) {
                        val item = content.getJSONObject(j)
                        val type = item.optString("type")
                        val data = item.optString("data")
                        if (data.isNotBlank() && (type == "audio" || item.optString("mime_type").startsWith("audio"))) {
                            lastAudio = data
                        }
                    }
                }
            }
            if (lastAudio.isNullOrBlank()) {
                lastAudio = root.optJSONObject("output_audio")?.optString("data")?.takeIf { it.isNotBlank() }
            }
            lastAudio
        }.getOrNull()
    }

    private fun executeStructuredRequest(
        systemPrompt: String,
        userParts: JSONArray,
        fallbackRawText: String,
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int,
        apiKey: String,
        modelId: String
    ): ApiOutcome<ParsedReminderDraft> {
        val key = apiKey.trim()
        if (key.isEmpty()) return ApiOutcome.Failure("Gemini API key is not configured.")

        var conn: HttpURLConnection? = null
        return try {
            val responseSchema = JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties",
                    JSONObject()
                        .put("transcript", JSONObject().put("type", "STRING").put("description", "Exact natural transcription in the spoken language (Egyptian Arabic / MSA / English)."))
                        .put("title", JSONObject().put("type", "STRING").put("description", "Clean, concise reminder action title without filler words like 'فكرني' or 'remind me to' or time phrases."))
                        .put("mode", JSONObject().put("type", "STRING").put("enum", JSONArray().put("SCHEDULED").put("UNTIMED_NOTE")))
                        .put("dueAtIso", JSONObject().put("type", "STRING").put("nullable", true).put("description", "ISO-8601 timestamp with timezone offset (e.g. 2026-12-28T17:00:00+02:00) ONLY if a time/date/period is stated or clearly implied; otherwise null."))
                        .put("advanceMinutes", JSONObject().put("type", "INTEGER").put("nullable", true).put("description", "Pre-alert lead minutes if mentioned (e.g. 'قبلها بنص ساعة' -> 30). Null to use default."))
                        .put("recurrence", JSONObject().put("type", "STRING").put("description", "One of NONE, HOURLY, DAILY, WEEKLY, WEEKLY:MONDAY..WEEKLY:SUNDAY."))
                )
                .put("required", JSONArray().put("transcript").put("title").put("mode").put("recurrence"))

            val payload = JSONObject()
                .put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                .put(
                    "contents",
                    JSONArray().put(JSONObject().put("role", "user").put("parts", userParts))
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.1)
                        .put("responseMimeType", "application/json")
                        .put("responseSchema", responseSchema)
                )

            conn = openPostConnection(modelId, key)
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
                it.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = readStream(conn.errorStream)
                return ApiOutcome.Failure(parseApiErrorMessage(code, errBody), code)
            }

            val body = readStream(conn.inputStream)
            val text = extractCandidateText(body)
                ?: return ApiOutcome.Failure("Gemini returned an empty response.")

            val cleanedJson = GeminiDraftNormalizer.stripCodeFences(text)
            val obj = JSONObject(cleanedJson)

            val rawDraft = GeminiDraftNormalizer.RawAiDraft(
                transcript = obj.optString("transcript").takeIf { it.isNotBlank() && it != "null" },
                title = obj.optString("title").takeIf { it.isNotBlank() && it != "null" },
                mode = obj.optString("mode").takeIf { it.isNotBlank() && it != "null" },
                dueAtIso = if (obj.isNull("dueAtIso")) null else obj.optString("dueAtIso").takeIf { it.isNotBlank() },
                advanceMinutes = if (obj.isNull("advanceMinutes")) null else obj.optInt("advanceMinutes"),
                recurrence = obj.optString("recurrence").takeIf { it.isNotBlank() && it != "null" }
            )

            val draft = GeminiDraftNormalizer.toParsedDraft(
                raw = rawDraft,
                fallbackRawText = fallbackRawText,
                now = now,
                zoneId = zoneId,
                defaultAdvanceMinutes = defaultAdvanceMinutes
            )
            ApiOutcome.Success(draft)
        } catch (e: Exception) {
            ApiOutcome.Failure("Gemini request failed: ${e.message ?: "unknown error"}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun openPostConnection(modelId: String, apiKey: String): HttpURLConnection {
        val safeModel = modelId.trim().ifBlank { "gemini-2.5-flash" }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent")
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12_000
            readTimeout = 25_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
    }

    private fun extractCandidateText(responseBody: String): String? {
        return runCatching {
            val root = JSONObject(responseBody)
            val candidates = root.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
            val parts = content.optJSONArray("parts") ?: return null
            for (i in 0 until parts.length()) {
                val partText = parts.getJSONObject(i).optString("text")
                if (partText.isNotBlank()) return partText
            }
            null
        }.getOrNull()
    }

    private fun parseApiErrorMessage(code: Int, errorBody: String): String {
        val apiMsg = runCatching {
            JSONObject(errorBody).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() }

        return when (code) {
            400 -> "Invalid request or API key (${apiMsg ?: "HTTP 400"})"
            401, 403 -> "Gemini API key rejected — check your key in Settings."
            404 -> "Selected Gemini model was not found. Try gemini-2.5-flash."
            429 -> "Gemini rate limit reached — falling back offline."
            else -> apiMsg ?: "Gemini server error (HTTP $code)"
        }
    }

    private fun readStream(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }

    private fun buildSystemPrompt(
        now: Instant,
        zoneId: ZoneId,
        defaultAdvanceMinutes: Int,
        isAudio: Boolean
    ): String {
        val nowZdt = now.atZone(zoneId)
        val isoNow = nowZdt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val dayName = nowZdt.dayOfWeek.name

        return """
            You are a smart Egyptian Arabic, MSA Arabic, and English reminder assistant.
            Current local date/time: $isoNow ($dayName, timezone: ${zoneId.id}).
            Default advance pre-alert (if scheduled and user did not specify): $defaultAdvanceMinutes minutes.

            Rules:
            1. ${if (isAudio) "Transcribe the audio accurately in the speaker's natural Egyptian Arabic / English code-switching." else "Keep 'transcript' equal to the user's input text."}
            2. Extract a clean, neat 'title' containing ONLY the action to remember (e.g., "أكلم أحمد", "ابعت التقرير لمحمد", "Call Ahmed"). Remove filler phrases like "فكرني", "متنساش", "remind me to", and remove extracted time/date/pre-alert words. Fix obvious spelling or speech typos while preserving the user's language (keep Egyptian Arabic natural; keep English words in English).
            3. CRITICAL: If NO time, date, period, or recurrence is mentioned or implied, set mode = "UNTIMED_NOTE", dueAtIso = null, advanceMinutes = null, recurrence = "NONE". NEVER invent a fake clock time!
            4. When a time/date/period IS stated:
               - Convert Egyptian expressions accurately: "بكرة" = tomorrow, "بعد بكرة" = day after tomorrow, "النهاردة" = today, "أول الأسبوع الجاي" = next Sunday, "الساعة 5 بالليل" = 17:00 or 21:00 (infer sensibly), "الساعة 6 ونص" = 18:30, "الساعة 5 إلا ربع" = 16:45.
               - Implicit periods without hour: "الصبح" = 09:00, "الظهر" = 13:00, "العصر" = 16:00, "المغرب" = 18:00, "بالليل/بليل" = 21:00.
               - Past-time rollover: if the user gives a clock hour with no date and it already passed today, schedule for tomorrow.
               - Format dueAtIso as a valid ISO-8601 timestamp WITH the local offset from $isoNow.
            5. Pre-alerts: "قبلها بربع ساعة" = 15, "قبلها بنص ساعة" = 30, "قبلها بساعة" = 60, "قبلها بـ 10 دقايق" = 10. Otherwise null.
            6. Recurrence: NONE, HOURLY, DAILY, WEEKLY, or WEEKLY:<DAY_OF_WEEK> (e.g. "كل جمعة" -> WEEKLY:FRIDAY).
        """.trimIndent()
    }
}
