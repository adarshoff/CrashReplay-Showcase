package com.crashreplay.feature.report

/**
 * What a light reading is consistent with. Only the clear ends get words: under
 * 10 lux is darker than a lit street at night, over 1,000 lux is daylight. In
 * between, the report states the number and draws no conclusion.
 */
enum class LightLevel {
    DARK,
    DIM,
    DAYLIGHT;

    companion object {
        fun of(lux: Float): LightLevel = when {
            lux < 10f -> DARK
            lux > 1_000f -> DAYLIGHT
            else -> DIM
        }
    }
}
