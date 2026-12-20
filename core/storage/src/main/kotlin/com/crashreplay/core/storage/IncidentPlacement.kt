package com.crashreplay.core.storage

import com.crashreplay.core.reconstruction.DevicePlacement

/**
 * How the phone sat on the vehicle for this incident, where that is known by design.
 *
 * Demo Mode's instructions put the phone flat on the vehicle, top edge forward, so a
 * Demo Mode incident can take "forward" from the phone's attitude. A road incident
 * assumes nothing: the phone may be in a pocket, a bag or a holder at any angle.
 */
fun IncidentEntity.placement(): DevicePlacement =
    if (detectorPreset == DEMO_PRESET) DevicePlacement.FLAT_TOP_FORWARD else DevicePlacement.UNKNOWN

private const val DEMO_PRESET = "DEMO"
