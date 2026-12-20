package com.crashreplay.ai.stt

/** Audio conversions whisper needs. Pure, so they are tested without a phone. */
object AudioPcm {

    /** whisper.cpp only accepts 16 kHz mono. */
    const val SAMPLE_RATE_HZ = 16_000

    /** 16-bit PCM to floats in [-1, 1), the scale whisper expects. */
    fun toFloat(pcm16: ShortArray): FloatArray =
        FloatArray(pcm16.size) { pcm16[it] / 32_768f }

    /** Seconds of audio in [samples] at [SAMPLE_RATE_HZ]. */
    fun seconds(samples: Int): Float = samples.toFloat() / SAMPLE_RATE_HZ

    /**
     * Loudest sample as a fraction of full scale, 0..1.
     *
     * Used to tell "you said nothing" from "the model heard nothing": a statement with
     * no sound in it should say so, not come back as an empty transcript that looks
     * like a transcription failure.
     */
    fun peakLevel(pcm16: ShortArray): Float {
        var peak = 0
        for (s in pcm16) {
            val a = if (s.toInt() == Short.MIN_VALUE.toInt()) 32_767 else kotlin.math.abs(s.toInt())
            if (a > peak) peak = a
        }
        return peak / 32_767f
    }
}

/**
 * Turns whisper's raw output into the transcript the rider is shown.
 *
 * whisper marks non-speech with tags such as `[BLANK_AUDIO]`, `(wind blowing)` or
 * `[Music]`, and each segment starts with a space. None of that is the rider's words,
 * and the transcript goes into an evidence record, so it is removed -- nothing else is.
 * The words themselves are never corrected or paraphrased.
 */
object TranscriptCleaner {

    private val ANNOTATION = Regex("""\[[^\]]*]|\([^)]*\)|\*[^*]*\*""")
    private val SPACES = Regex("""\s+""")

    fun clean(raw: String): String = raw
        .replace(ANNOTATION, " ")
        .replace(SPACES, " ")
        .trim()
}
