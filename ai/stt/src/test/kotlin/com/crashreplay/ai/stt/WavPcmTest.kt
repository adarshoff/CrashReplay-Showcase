package com.crashreplay.ai.stt

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavPcmTest {

    private fun wav(
        samples: ShortArray,
        rate: Int = 16_000,
        extraChunk: Boolean = false,
        format: Short = 1,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun le(n: Int, bytes: Int) =
            ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
                if (bytes == 4) putInt(n) else putShort(n.toShort())
            }.array()

        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            .apply { samples.forEach { putShort(it) } }.array()

        out.write("RIFF".toByteArray()); out.write(le(0, 4)); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); out.write(le(16, 4))
        out.write(le(format.toInt(), 2)); out.write(le(1, 2)); out.write(le(rate, 4))
        out.write(le(rate * 2, 4)); out.write(le(2, 2)); out.write(le(16, 2))
        if (extraChunk) {
            // An odd-sized LIST chunk, padded -- the case a fixed 44-byte header breaks on.
            out.write("LIST".toByteArray()); out.write(le(3, 4)); out.write(byteArrayOf(1, 2, 3, 0))
        }
        out.write("data".toByteArray()); out.write(le(data.size, 4)); out.write(data)
        return out.toByteArray()
    }

    @Test
    fun `reads samples and format`() {
        val audio = WavPcm.read(wav(shortArrayOf(1, -2, 300)))

        assertThat(audio.samples.toList()).containsExactly(1.toShort(), (-2).toShort(), 300.toShort()).inOrder()
        assertThat(audio.sampleRateHz).isEqualTo(16_000)
        assertThat(audio.channels).isEqualTo(1)
    }

    @Test
    fun `skips extra chunks instead of assuming a 44-byte header`() {
        val audio = WavPcm.read(wav(shortArrayOf(7, 8), extraChunk = true))

        assertThat(audio.samples.toList()).containsExactly(7.toShort(), 8.toShort()).inOrder()
    }

    @Test
    fun `refuses compressed audio rather than decoding noise`() {
        assertThrows(IllegalArgumentException::class.java) {
            WavPcm.read(wav(shortArrayOf(1), format = 3))
        }
    }

    @Test
    fun `refuses a file that is not a WAV`() {
        assertThrows(IllegalArgumentException::class.java) {
            WavPcm.read("not audio at all".toByteArray())
        }
    }

    @Test
    fun `reads whisper's own reference sample`() {
        // jfk.wav from the pinned submodule: 11 s, 16 kHz, mono.
        val file = File("../../third_party/whisper.cpp/samples/jfk.wav")
        val audio = WavPcm.read(file.readBytes())

        assertThat(audio.sampleRateHz).isEqualTo(16_000)
        assertThat(audio.channels).isEqualTo(1)
        assertThat(AudioPcm.seconds(audio.samples.size)).isWithin(0.05f).of(11f)
    }
}
