package com.voicereminder.local.domain.parser

import java.io.ByteArrayOutputStream

/**
 * Pure Kotlin utility to wrap raw 16-bit mono PCM audio samples into a standard WAV container
 * suitable for sending directly to multimodal speech APIs (e.g., Gemini `inline_data`).
 */
object WavEncoder {

    fun encodePcm16Mono(pcmSamples: ShortArray, sampleRate: Int = 16_000): ByteArray {
        val dataSize = pcmSamples.size * 2
        val totalSize = 36 + dataSize
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)

        val out = ByteArrayOutputStream(44 + dataSize)

        // RIFF header
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, totalSize)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))

        // fmt sub-chunk
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, 16) // PCM chunk size
        writeShortLE(out, 1) // AudioFormat = 1 (PCM)
        writeShortLE(out, channels)
        writeIntLE(out, sampleRate)
        writeIntLE(out, byteRate)
        writeShortLE(out, blockAlign)
        writeShortLE(out, bitsPerSample)

        // data sub-chunk
        out.write("data".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, dataSize)
        for (sample in pcmSamples) {
            writeShortLE(out, sample.toInt())
        }

        return out.toByteArray()
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }
}
