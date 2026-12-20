package com.crashreplay.ai.stt

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 16-bit PCM audio read from a WAV file. */
class WavAudio(val samples: ShortArray, val sampleRateHz: Int, val channels: Int)

/**
 * Reads 16-bit PCM WAV files.
 *
 * For re-running transcription on a known recording -- the debug hook uses it to feed
 * whisper.cpp's own reference sample through the app, so "does the model work on this
 * phone" can be answered without anyone speaking into it. Walks the RIFF chunks rather
 * than assuming a 44-byte header, because many WAV writers add LIST or fact chunks.
 */
object WavPcm {

    fun read(bytes: ByteArray): WavAudio {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && tag(bytes, 0) == "RIFF" && tag(bytes, 8) == "WAVE") {
            "Not a WAV file"
        }

        var channels = 0
        var rate = 0
        var bits = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = tag(bytes, pos)
            val size = buf.getInt(pos + 4)
            val body = pos + 8
            require(size >= 0 && body + size <= bytes.size || id == "data") { "Truncated $id chunk" }

            when (id) {
                "fmt " -> {
                    val format = buf.getShort(body).toInt()
                    require(format == 1) { "Only uncompressed PCM is supported, got format $format" }
                    channels = buf.getShort(body + 2).toInt()
                    rate = buf.getInt(body + 4)
                    bits = buf.getShort(body + 14).toInt()
                }
                "data" -> {
                    require(bits == 16) { "Only 16-bit PCM is supported, got $bits-bit" }
                    val length = minOf(size, bytes.size - body) / 2
                    val samples = ShortArray(length) { buf.getShort(body + it * 2) }
                    return WavAudio(samples, rate, channels)
                }
            }
            // Chunks are padded to an even length.
            pos = body + size + (size and 1)
        }
        error("No audio data in WAV file")
    }

    private fun tag(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
}
