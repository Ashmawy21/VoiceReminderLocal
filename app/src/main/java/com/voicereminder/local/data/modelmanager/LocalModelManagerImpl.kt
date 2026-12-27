package com.voicereminder.local.data.modelmanager

import android.content.Context
import android.os.StatFs
import com.voicereminder.local.domain.model.ModelFileSpec
import com.voicereminder.local.domain.model.ModelStatus
import com.voicereminder.local.domain.model.OfflineModelSpec
import com.voicereminder.local.domain.modelmanager.LocalModelManager
import com.voicereminder.local.domain.result.AppResult
import com.voicereminder.local.domain.result.ReminderError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.FileReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Manages one-time downloading, storage checking, redirect-safe streaming, integrity verification,
 * and cleanup of the complete 3-file Sherpa-ONNX Whisper Large-v3 Turbo int8 bundle inside
 * internal app storage (`filesDir/models/sherpa-whisper-turbo-int8/`).
 *
 * Bundle contents (~989 MB total):
 * - turbo-encoder.int8.onnx (~643 MB)
 * - turbo-decoder.int8.onnx (~344 MB)
 * - turbo-tokens.txt (~0.8 MB, 50k+ tokens)
 */
class LocalModelManagerImpl(
    private val context: Context
) : LocalModelManager {

    private val modelsRootDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    private val modelSpec = OfflineModelSpec(
        id = "sherpa-whisper-turbo-int8",
        displayName = "Whisper Large-v3 Turbo (Arabic / Egyptian / English)",
        description = "Highest-accuracy standalone offline Whisper model (encoder + decoder + vocab). " +
            "Runs 100% inside the app with no Xiaomi or Google speech packs needed.",
        files = listOf(
            ModelFileSpec(
                fileName = ENCODER_FILE,
                label = "Part 1/3: Large-v3 Audio Encoder (~643 MB)",
                downloadUrl = "$HF_BASE_URL/$ENCODER_FILE",
                expectedSizeBytes = 674_716_297L,
                minValidBytes = 640_000_000L
            ),
            ModelFileSpec(
                fileName = DECODER_FILE,
                label = "Part 2/3: Turbo Multilingual Decoder (~344 MB)",
                downloadUrl = "$HF_BASE_URL/$DECODER_FILE",
                expectedSizeBytes = 361_080_764L,
                minValidBytes = 340_000_000L
            ),
            ModelFileSpec(
                fileName = TOKENS_FILE,
                label = "Part 3/3: Arabic/English Vocabulary (~0.8 MB)",
                downloadUrl = "$HF_BASE_URL/$TOKENS_FILE",
                expectedSizeBytes = 816_730L,
                minValidBytes = 500_000L
            )
        ),
        expectedSizeBytes = 1_036_613_791L, // ~989 MB
        requiredFreeBytes = 1_800L * 1024L * 1024L, // 1.8 GB free headroom
        directoryName = BUNDLE_DIR_NAME
    )

    private val bundleDir: File
        get() = File(modelsRootDir, modelSpec.directoryName).apply { if (!exists()) mkdirs() }

    private val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.Checking)
    override val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

    init {
        refreshStatus()
    }

    override fun getModelSpec(): OfflineModelSpec = modelSpec

    override fun refreshStatus(): ModelStatus {
        cleanupLegacyModels()
        val dir = bundleDir
        val allPresentAndValid = isBundleComplete(dir)
        val status = if (allPresentAndValid) {
            val totalSize = modelSpec.files.sumOf { File(dir, it.fileName).length() }
            ModelStatus.Ready(
                modelName = modelSpec.displayName,
                sizeBytes = totalSize,
                localPath = dir.absolutePath
            )
        } else {
            cleanupTempFiles(dir)
            ModelStatus.NotDownloaded
        }
        _modelStatus.value = status
        return status
    }

    override fun getAvailableStorageBytes(): Long {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    override fun hasEnoughStorage(requiredBytes: Long): Boolean =
        getAvailableStorageBytes() >= requiredBytes

    override fun getModelDirectoryPath(): String? {
        val dir = File(modelsRootDir, modelSpec.directoryName)
        return if (isBundleComplete(dir)) dir.absolutePath else null
    }

    override fun downloadAndVerifyModel(): Flow<ModelStatus> = flow {
        cleanupLegacyModels()
        val dir = bundleDir

        val alreadyCompletedBytes = modelSpec.files.sumOf { spec ->
            val f = File(dir, spec.fileName)
            if (f.exists() && f.length() == spec.expectedSizeBytes) f.length() else 0L
        }
        val remainingNeeded = (modelSpec.requiredFreeBytes - alreadyCompletedBytes).coerceAtLeast(256L * 1024L * 1024L)
        val available = getAvailableStorageBytes()
        if (available < remainingNeeded) {
            val err = ModelStatus.Error(
                message = "Not enough free storage. Need at least ${formatMb(remainingNeeded)}, available: ${formatMb(available)}.",
                recoverable = true
            )
            _modelStatus.value = err
            emit(err)
            return@flow
        }

        cleanupTempFiles(dir)

        val totalBundleBytes = modelSpec.expectedSizeBytes
        var completedBytes = 0L
        var lastEmittedPercent = -1

        try {
            val initial = ModelStatus.Downloading(
                progressPercent = 0,
                downloadedBytes = 0L,
                totalBytes = totalBundleBytes,
                currentFileLabel = modelSpec.files.first().label
            )
            _modelStatus.value = initial
            emit(initial)

            for (fileSpec in modelSpec.files) {
                if (!coroutineContext.isActive) {
                    throw InterruptedException("Download cancelled")
                }

                val finalFile = File(dir, fileSpec.fileName)
                // Resumable retry: skip already-complete verified files
                if (finalFile.exists() && finalFile.length() == fileSpec.expectedSizeBytes) {
                    completedBytes += finalFile.length()
                    val pct = ((completedBytes * 100L) / totalBundleBytes).toInt().coerceIn(0, 99)
                    lastEmittedPercent = pct
                    val status = ModelStatus.Downloading(
                        progressPercent = pct,
                        downloadedBytes = completedBytes,
                        totalBytes = totalBundleBytes,
                        currentFileLabel = "${fileSpec.label} (cached)"
                    )
                    _modelStatus.value = status
                    emit(status)
                    continue
                }

                val tempFile = File(dir, "${fileSpec.fileName}.part")
                if (tempFile.exists()) tempFile.delete()

                var connection: HttpURLConnection? = null
                try {
                    connection = openFollowingRedirects(fileSpec.downloadUrl)
                    val responseCode = connection.responseCode
                    if (responseCode !in 200..299) {
                        throw IllegalStateException("${fileSpec.label} returned HTTP $responseCode")
                    }

                    val expectedFileBytes = connection.contentLengthLong.takeIf { it > 0L } ?: fileSpec.expectedSizeBytes
                    var fileDownloaded = 0L

                    BufferedInputStream(connection.inputStream).use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (!coroutineContext.isActive) {
                                    throw InterruptedException("Download cancelled")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                fileDownloaded += read

                                val totalSoFar = completedBytes + fileDownloaded
                                val pct = ((totalSoFar * 100L) / totalBundleBytes).toInt().coerceIn(0, 99)
                                if (pct != lastEmittedPercent) {
                                    lastEmittedPercent = pct
                                    val progress = ModelStatus.Downloading(
                                        progressPercent = pct,
                                        downloadedBytes = totalSoFar,
                                        totalBytes = totalBundleBytes,
                                        currentFileLabel = fileSpec.label
                                    )
                                    _modelStatus.value = progress
                                    emit(progress)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!tempFile.exists() || tempFile.length() < fileSpec.minValidBytes) {
                        tempFile.delete()
                        throw IllegalStateException(
                            "${fileSpec.label} download was incomplete (${formatMb(fileDownloaded)} of ${formatMb(expectedFileBytes)})."
                        )
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!tempFile.renameTo(finalFile)) {
                        tempFile.delete()
                        throw IllegalStateException("Failed to save ${fileSpec.fileName} into internal storage.")
                    }

                    completedBytes += finalFile.length()
                } finally {
                    connection?.disconnect()
                }
            }

            // Verification phase
            _modelStatus.value = ModelStatus.Verifying
            emit(ModelStatus.Verifying)

            if (!isBundleComplete(dir)) {
                val err = ModelStatus.Error("Model bundle verification failed. Please retry the download.")
                _modelStatus.value = err
                emit(err)
                return@flow
            }

            val tokensFile = File(dir, TOKENS_FILE)
            val tokenLineCount = countLinesAtLeast(tokensFile, MIN_TOKEN_LINES)
            if (tokenLineCount < MIN_TOKEN_LINES) {
                tokensFile.delete()
                val err = ModelStatus.Error("Vocabulary file appears corrupted and was removed. Please retry.")
                _modelStatus.value = err
                emit(err)
                return@flow
            }

            val totalActualBytes = modelSpec.files.sumOf { File(dir, it.fileName).length() }
            val ready = ModelStatus.Ready(
                modelName = modelSpec.displayName,
                sizeBytes = totalActualBytes,
                localPath = dir.absolutePath
            )
            _modelStatus.value = ready
            emit(ready)
        } catch (e: Exception) {
            // Keep verified completed files so retry resumes without losing progress; only wipe .part files
            cleanupTempFiles(dir)
            val err = ModelStatus.Error(
                message = "Offline model download failed: ${e.message ?: "Check Wi-Fi connection and retry."}",
                recoverable = true
            )
            _modelStatus.value = err
            emit(err)
        }
    }.flowOn(Dispatchers.IO)

    override fun deleteModel(): AppResult<Unit> = try {
        cleanupLegacyModels()
        val dir = File(modelsRootDir, modelSpec.directoryName)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        _modelStatus.value = ModelStatus.NotDownloaded
        AppResult.Success(Unit)
    } catch (e: Exception) {
        AppResult.Failure(ReminderError.UnknownError("Failed to delete offline model: ${e.message}", e))
    }

    private fun openFollowingRedirects(urlString: String, maxRedirects: Int = 8): HttpURLConnection {
        var currentUrl = URL(urlString)
        repeat(maxRedirects) {
            val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 25_000
                readTimeout = 90_000
                instanceFollowRedirects = false // Handle cross-host LFS redirects explicitly
                setRequestProperty("User-Agent", "VoiceReminderLocal/1.2.0-phase1")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect response missing Location header (HTTP $code)")
                }
                currentUrl = URL(currentUrl, location)
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects while downloading offline model")
    }

    private fun isBundleComplete(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        return modelSpec.files.all { spec ->
            val file = File(dir, spec.fileName)
            file.exists() && file.length() >= spec.minValidBytes
        }
    }

    private fun countLinesAtLeast(file: File, target: Int): Int {
        var lines = 0
        runCatching {
            BufferedReader(FileReader(file)).use { reader ->
                while (reader.readLine() != null) {
                    lines++
                    if (lines >= target) break
                }
            }
        }
        return lines
    }

    private fun cleanupTempFiles(dir: File) {
        dir.listFiles { file -> file.name.endsWith(".part") }?.forEach { it.delete() }
    }

    private fun cleanupLegacyModels() {
        val legacySingle = File(modelsRootDir, LEGACY_SINGLE_FILE)
        if (legacySingle.exists()) {
            legacySingle.delete()
        }
        val legacyBaseBundle = File(modelsRootDir, LEGACY_BASE_BUNDLE_DIR)
        if (legacyBaseBundle.exists()) {
            legacyBaseBundle.deleteRecursively()
        }
    }

    private fun formatMb(bytes: Long): String = "${bytes / (1024L * 1024L)} MB"

    companion object {
        const val BUNDLE_DIR_NAME = "sherpa-whisper-turbo-int8"
        const val ENCODER_FILE = "turbo-encoder.int8.onnx"
        const val DECODER_FILE = "turbo-decoder.int8.onnx"
        const val TOKENS_FILE = "turbo-tokens.txt"
        private const val HF_BASE_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo/resolve/main"
        private const val LEGACY_SINGLE_FILE = "whisper_base_multilingual_quantized.onnx"
        private const val LEGACY_BASE_BUNDLE_DIR = "sherpa-whisper-base-int8"
        private const val MIN_TOKEN_LINES = 10_000
    }
}
