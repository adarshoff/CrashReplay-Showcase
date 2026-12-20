package com.crashreplay.core.storage

/**
 * When the impact happened, or null for a saved moment with no impact in it.
 *
 * Every screen that rebuilds an incident goes through this: passing the sentinel on
 * as a time would put a collision 1 ns into the clock's history.
 */
fun IncidentEntity.impactOrNull(): Long? = impactNanos.takeIf { it != IncidentEntity.NO_IMPACT }

/** True for a stretch of riding saved by hand or from a trace with no crash in it. */
val IncidentEntity.isMoment: Boolean get() = impactNanos == IncidentEntity.NO_IMPACT
