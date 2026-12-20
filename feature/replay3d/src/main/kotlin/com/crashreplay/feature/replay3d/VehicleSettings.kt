package com.crashreplay.feature.replay3d

import android.content.Context

/**
 * Remembers which vehicle the rider chose.
 *
 * The phone cannot tell a scooter from a car, so this is the rider's answer, kept so
 * they are not asked again on every incident. Stored the same way as Demo Mode:
 * app-private SharedPreferences, nothing leaves the device.
 */
class VehicleSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var vehicleType: VehicleType
        get() = prefs.getString(KEY, null)
            ?.let { runCatching { VehicleType.valueOf(it) }.getOrNull() }
            ?: VehicleType.TWO_WHEELER
        set(value) = prefs.edit().putString(KEY, value.name).apply()

    private companion object {
        const val PREFS = "crashreplay_replay3d"
        const val KEY = "vehicle_type"
    }
}
