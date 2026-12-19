package com.n4r.earpilot.repository

sealed interface RecoveryDecision {
    data object Stop : RecoveryDecision
    data object WaitForBluetooth : RecoveryDecision
    data object WaitForHeadset : RecoveryDecision
    data class Retry(val delayMillis: Long, val attempt: Int) : RecoveryDecision
}

/** Pure reconnect policy kept separate so Bluetooth-loss behavior is unit-testable. */
object ReconnectPolicy {
    private val delays = longArrayOf(2_000, 5_000, 10_000, 20_000, 30_000)

    fun decide(
        attempt: Int,
        autoReconnect: Boolean,
        manualDisconnect: Boolean,
        rememberedAddress: String?,
        hasPermissions: Boolean,
        bluetoothEnabled: Boolean,
        headsetConnected: Boolean,
    ): RecoveryDecision {
        if (!autoReconnect || manualDisconnect || rememberedAddress.isNullOrBlank() || !hasPermissions) {
            return RecoveryDecision.Stop
        }
        if (!bluetoothEnabled) return RecoveryDecision.WaitForBluetooth
        if (!headsetConnected) return RecoveryDecision.WaitForHeadset
        val delay = delays.getOrNull(attempt) ?: return RecoveryDecision.Stop
        return RecoveryDecision.Retry(delay, attempt + 1)
    }

    fun shouldResumeAfterDeviceConnected(
        rememberedAddress: String?,
        connectedAddress: String?,
        autoReconnect: Boolean,
        manualDisconnect: Boolean,
        hasPermissions: Boolean,
        alreadyReady: Boolean,
    ): Boolean =
        autoReconnect &&
            !manualDisconnect &&
            hasPermissions &&
            !alreadyReady &&
            !rememberedAddress.isNullOrBlank() &&
            rememberedAddress.equals(connectedAddress, ignoreCase = true)
}
