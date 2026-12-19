package com.n4r.earpilot.repository

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal data class ReconnectSnapshot(
    val autoReconnect: Boolean,
    val manualDisconnect: Boolean,
    val rememberedAddress: String?,
    val hasPermissions: Boolean,
    val bluetoothEnabled: Boolean,
    val headsetConnected: Boolean,
) {
    val eligible: Boolean
        get() = autoReconnect &&
            !manualDisconnect &&
            !rememberedAddress.isNullOrBlank() &&
            hasPermissions

    val canConnectNow: Boolean get() = eligible && bluetoothEnabled && headsetConnected
}

internal enum class ReconnectRunResult {
    CONNECTED,
    STOPPED,
    EXHAUSTED,
}

internal data class ReconnectCallbacks(
    val onWaitingForBluetooth: (String?) -> Unit = {},
    val onWaitingForHeadset: (String) -> Unit = {},
    val onBluetoothResumed: () -> Unit = {},
    val onRetryScheduled: (address: String, attempt: Int, delayMillis: Long) -> Unit = { _, _, _ -> },
    val onConnected: (afterBluetoothResume: Boolean) -> Unit = {},
    val onExhausted: (address: String) -> Unit = {},
)

/**
 * Owns retry progress while the repository supplies fresh environment snapshots
 * and performs the actual serialized connection attempt.
 */
internal class ReconnectRunner(
    private val snapshot: () -> ReconnectSnapshot,
    private val awaitBluetoothOn: suspend () -> Unit,
    private val awaitHeadsetConnected: suspend (String) -> Unit,
    private val waitBeforeRetry: suspend (Long) -> Unit,
    private val connect: suspend (String) -> Result<Unit>,
    private val callbacks: ReconnectCallbacks = ReconnectCallbacks(),
) {
    suspend fun run(): ReconnectRunResult {
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            when (val iteration = runIteration(attempt)) {
                is IterationResult.Continue -> attempt = iteration.attempt
                is IterationResult.Finished -> return iteration.result
            }
        }
        return ReconnectRunResult.STOPPED
    }

    private suspend fun runIteration(attempt: Int): IterationResult {
        val before = snapshot()
        return when (
            val decision = ReconnectPolicy.decide(
                attempt = attempt,
                autoReconnect = before.autoReconnect,
                manualDisconnect = before.manualDisconnect,
                rememberedAddress = before.rememberedAddress,
                hasPermissions = before.hasPermissions,
                bluetoothEnabled = before.bluetoothEnabled,
                headsetConnected = before.headsetConnected,
            )
        ) {
            RecoveryDecision.Stop -> finishStopped(before)
            RecoveryDecision.WaitForBluetooth -> waitForBluetooth(before, attempt)
            RecoveryDecision.WaitForHeadset -> waitForHeadset(before, attempt)
            is RecoveryDecision.Retry -> retryAfterDelay(before, attempt, decision)
        }
    }

    private fun finishStopped(before: ReconnectSnapshot): IterationResult.Finished {
        val address = before.rememberedAddress
        return if (before.eligible && before.bluetoothEnabled && address != null) {
            callbacks.onExhausted(address)
            IterationResult.Finished(ReconnectRunResult.EXHAUSTED)
        } else {
            IterationResult.Finished(ReconnectRunResult.STOPPED)
        }
    }

    private suspend fun waitForBluetooth(
        before: ReconnectSnapshot,
        attempt: Int,
    ): IterationResult {
        callbacks.onWaitingForBluetooth(before.rememberedAddress)
        awaitBluetoothOn()
        val ready = snapshot()
        staleTransition(before, ready, attempt)?.let { return it }

        callbacks.onBluetoothResumed()
        return connectOrContinue(
            address = ready.rememberedAddress.orEmpty(),
            attempt = attempt,
            afterBluetoothResume = true,
        )
    }

    private suspend fun retryAfterDelay(
        before: ReconnectSnapshot,
        attempt: Int,
        decision: RecoveryDecision.Retry,
    ): IterationResult {
        val address = before.rememberedAddress.orEmpty()
        callbacks.onRetryScheduled(address, decision.attempt, decision.delayMillis)
        waitBeforeRetry(decision.delayMillis)
        val ready = snapshot()
        staleTransition(before, ready, attempt)?.let { return it }
        return connectOrContinue(
            address = address,
            attempt = attempt,
            afterBluetoothResume = false,
        )
    }

    private suspend fun waitForHeadset(
        before: ReconnectSnapshot,
        attempt: Int,
    ): IterationResult {
        val address = before.rememberedAddress.orEmpty()
        callbacks.onWaitingForHeadset(address)
        awaitHeadsetConnected(address)
        val ready = snapshot()
        staleTransition(before, ready, attempt)?.let { return it }
        return connectOrContinue(
            address = address,
            attempt = attempt,
            afterBluetoothResume = false,
        )
    }

    private suspend fun connectOrContinue(
        address: String,
        attempt: Int,
        afterBluetoothResume: Boolean,
    ): IterationResult {
        if (connect(address).isSuccess) {
            callbacks.onConnected(afterBluetoothResume)
            return IterationResult.Finished(ReconnectRunResult.CONNECTED)
        }
        val nextAttempt = if (snapshot().canConnectNow) attempt + 1 else attempt
        return IterationResult.Continue(nextAttempt)
    }

    private fun staleTransition(
        before: ReconnectSnapshot,
        ready: ReconnectSnapshot,
        attempt: Int,
    ): IterationResult.Continue? {
        if (ready.matches(before) && ready.canConnectNow) return null
        val nextAttempt = if (ready.rememberedAddress == before.rememberedAddress) attempt else 0
        return IterationResult.Continue(nextAttempt)
    }

    private fun ReconnectSnapshot.matches(previous: ReconnectSnapshot): Boolean =
        autoReconnect == previous.autoReconnect &&
            manualDisconnect == previous.manualDisconnect &&
            rememberedAddress.equals(previous.rememberedAddress, ignoreCase = true) &&
            hasPermissions == previous.hasPermissions

    private sealed interface IterationResult {
        data class Continue(val attempt: Int) : IterationResult
        data class Finished(val result: ReconnectRunResult) : IterationResult
    }
}
