package com.n4r.earpilot.companion

internal const val FAST_DISCOVERY_COOLDOWN_MS = 60_000L

internal fun shouldShowFastDiscovery(
    pending: Boolean,
    enabled: Boolean,
    freshBatteryData: Boolean,
    snapshot: HeadsetCompanionSnapshot,
    elapsedRealtimeMs: Long,
    lastShownAtMs: Long,
): Boolean = pending &&
    enabled &&
    freshBatteryData &&
    snapshot.connected &&
    listOf(snapshot.leftBattery, snapshot.caseBattery, snapshot.rightBattery).any { it != null } &&
    elapsedRealtimeMs - lastShownAtMs >= FAST_DISCOVERY_COOLDOWN_MS
