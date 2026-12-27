package com.voicereminder.local.domain.model

data class OfflineModelSpec(
    val id: String,
    val displayName: String,
    val description: String,
    val downloadUrl: String,
    val expectedSizeBytes: Long,
    val requiredFreeBytes: Long,
    val fileName: String,
    val sha256: String? = null
)

sealed interface ModelStatus {
    data object NotDownloaded : ModelStatus
    data object Checking : ModelStatus
    data class Downloading(
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : ModelStatus
    data object Verifying : ModelStatus
    data class Ready(
        val modelName: String,
        val sizeBytes: Long,
        val localPath: String
    ) : ModelStatus
    data class Error(
        val message: String,
        val recoverable: Boolean = true
    ) : ModelStatus
}

sealed interface SpeechCaptureState {
    data object Idle : SpeechCaptureState
    data class Listening(
        val partialText: String = "",
        val engineName: String = "",
        val rmsDb: Float = 0f
    ) : SpeechCaptureState
    data class Processing(
        val engineName: String = ""
    ) : SpeechCaptureState
    data class Result(
        val transcript: String,
        val engineName: String
    ) : SpeechCaptureState
    data class Error(
        val error: com.voicereminder.local.domain.result.ReminderError
    ) : SpeechCaptureState
}

data class AlarmScheduleOutcome(
    val mainScheduled: Boolean,
    val advanceScheduled: Boolean,
    val usedExactAlarm: Boolean,
    val advanceSkippedBecausePast: Boolean
)
