package com.voicereminder.local.domain.result

sealed interface ReminderError {
    val message: String

    data class EmptyTranscript(
        override val message: String = "No speech was detected. Please try speaking again or type your reminder."
    ) : ReminderError

    data class MicrophonePermissionDenied(
        override val message: String = "Microphone permission is required for voice capture."
    ) : ReminderError

    data class SpeechEngineUnavailable(
        override val message: String = "No offline speech engine is currently available on this device."
    ) : ReminderError

    data class StorageInsufficient(
        val requiredBytes: Long,
        val availableBytes: Long,
        override val message: String = "Not enough free storage space to download the offline speech model."
    ) : ReminderError

    data class ModelDownloadFailed(
        override val message: String
    ) : ReminderError

    data class ModelVerificationFailed(
        override val message: String = "Downloaded model failed integrity verification and was cleaned up."
    ) : ReminderError

    data class ValidationError(
        override val message: String
    ) : ReminderError

    data class DatabaseError(
        override val message: String,
        val cause: Throwable? = null
    ) : ReminderError

    data class AlarmSchedulingError(
        override val message: String,
        val cause: Throwable? = null
    ) : ReminderError

    data class UnknownError(
        override val message: String,
        val cause: Throwable? = null
    ) : ReminderError
}

sealed interface AppResult<out T> {
    data class Success<out T>(val data: T) : AppResult<T>
    data class Failure(val error: ReminderError) : AppResult<Nothing>

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.data
    fun errorOrNull(): ReminderError? = (this as? Failure)?.error
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(data))
    is AppResult.Failure -> this
}

inline fun <T, R> AppResult<T>.flatMap(transform: (T) -> AppResult<R>): AppResult<R> = when (this) {
    is AppResult.Success -> transform(data)
    is AppResult.Failure -> this
}

inline fun <T> AppResult<T>.onSuccess(action: (T) -> Unit): AppResult<T> {
    if (this is AppResult.Success) action(data)
    return this
}

inline fun <T> AppResult<T>.onFailure(action: (ReminderError) -> Unit): AppResult<T> {
    if (this is AppResult.Failure) action(error)
    return this
}
