package com.crashreplay.feature.report

/**
 * The languages a report can be written in.
 *
 * DESIGN.md asks for English plus one Indian language. English is always present --
 * it is the language the fault-word check understands, and the one an insurer's
 * system is most likely to accept -- and the rider picks the second.
 */
enum class ReportLanguage(
    val tag: String,
    /** Shown in the picker, in the language itself. */
    val displayName: String,
) {
    ENGLISH("en", "English"),
    HINDI("hi", "हिन्दी"),
    TAMIL("ta", "தமிழ்"),
}
