package com.n4r.earpilot.companion

internal enum class LostEarbudRisk { LEFT, RIGHT, BOTH }

internal fun lostEarbudRisk(
    enabled: Boolean,
    wasReady: Boolean,
    connectionFailed: Boolean,
    disconnectWasRequested: Boolean,
    bluetoothAvailable: Boolean,
    leftOutsideCase: Boolean,
    rightOutsideCase: Boolean,
): LostEarbudRisk? {
    if (!enabled || !wasReady || !connectionFailed || disconnectWasRequested || !bluetoothAvailable) return null
    return when {
        leftOutsideCase && rightOutsideCase -> LostEarbudRisk.BOTH
        leftOutsideCase -> LostEarbudRisk.LEFT
        rightOutsideCase -> LostEarbudRisk.RIGHT
        else -> null
    }
}
