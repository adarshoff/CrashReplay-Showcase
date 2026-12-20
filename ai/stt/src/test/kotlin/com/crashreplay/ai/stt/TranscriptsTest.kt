package com.crashreplay.ai.stt

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TranscriptsTest {

    @Test
    fun `whisper's non-speech tags are removed and nothing else is`() {
        val raw = " [BLANK_AUDIO] I was going about thirty, (wind blowing) I braked before it hit me."

        assertThat(TranscriptCleaner.clean(raw))
            .isEqualTo("I was going about thirty, I braked before it hit me.")
    }

    @Test
    fun `the rider's words are never corrected or paraphrased`() {
        // "thirty" stays "thirty". The transcript is evidence; tidying numbers is the
        // claim extractor's job, and it quotes the rider verbatim.
        val raw = " um I was going like about thirty I think"

        assertThat(TranscriptCleaner.clean(raw)).isEqualTo("um I was going like about thirty I think")
    }

    @Test
    fun `leading spaces and runs of whitespace collapse`() {
        assertThat(TranscriptCleaner.clean("  It came\n  from   the left ")).isEqualTo("It came from the left")
    }

    @Test
    fun `a transcript of only tags is empty`() {
        assertThat(TranscriptCleaner.clean(" [BLANK_AUDIO] [Music] ")).isEmpty()
    }

    @Test
    fun `Hindi and Tamil text passes through unchanged`() {
        assertThat(TranscriptCleaner.clean(" मैंने ब्रेक लगाया")).isEqualTo("मैंने ब्रेक लगाया")
        assertThat(TranscriptCleaner.clean(" நான் பிரேக் போட்டேன்")).isEqualTo("நான் பிரேக் போட்டேன்")
    }

    @Test
    fun `pcm is scaled into minus one to one`() {
        val f = AudioPcm.toFloat(shortArrayOf(0, 16_384, -32_768, 32_767))

        assertThat(f[0]).isEqualTo(0f)
        assertThat(f[1]).isWithin(1e-4f).of(0.5f)
        assertThat(f[2]).isEqualTo(-1f)
        assertThat(f[3]).isLessThan(1f)
    }

    @Test
    fun `peak level tells silence from speech`() {
        assertThat(AudioPcm.peakLevel(ShortArray(16_000))).isEqualTo(0f)
        assertThat(AudioPcm.peakLevel(shortArrayOf(0, 3_277, -100))).isWithin(1e-3f).of(0.1f)
    }

    @Test
    fun `the most negative sample does not overflow the peak`() {
        // abs(Short.MIN_VALUE) does not fit a Short; it must count as full scale.
        assertThat(AudioPcm.peakLevel(shortArrayOf(Short.MIN_VALUE))).isWithin(1e-4f).of(1f)
    }

    @Test
    fun `sixteen thousand samples is one second`() {
        assertThat(AudioPcm.seconds(48_000)).isEqualTo(3f)
    }
}
